using System.Collections.Concurrent;
using System.Diagnostics;
using System.Text;

namespace RustMcHost.Windows.Services;

public sealed class ServerProcessManager
{
    private readonly ConcurrentDictionary<string, Process> _processes = new();
    private readonly ConcurrentDictionary<string, int> _restartAttempts = new();
    private readonly ConcurrentDictionary<string, CancellationTokenSource> _restartDelays = new();
    private readonly ConcurrentDictionary<string, byte> _stopRequested = new();
    private readonly ProfileStore _store;

    public event Action<string, string>? OutputReceived;
    public event Action<string, string>? StatusChanged;

    public ServerProcessManager(ProfileStore store) => _store = store;

    public bool IsRunning(string profileId) =>
        _processes.TryGetValue(profileId, out var process) && !process.HasExited;

    public IReadOnlyCollection<string> RunningProfileIds =>
        _processes.Where(pair => !pair.Value.HasExited).Select(pair => pair.Key).ToArray();

    public async Task StartAsync(ServerProfile profile)
    {
        CancelPendingRestart(profile.Id);
        _stopRequested.TryRemove(profile.Id, out _);
        _restartAttempts[profile.Id] = 0;
        await StartProcessAsync(profile);
    }

    private async Task StartProcessAsync(ServerProfile profile)
    {
        if (IsRunning(profile.Id)) throw new InvalidOperationException("This server is already running.");
        if (!profile.EulaAccepted)
            throw new InvalidOperationException("Accept the Minecraft EULA in Settings before starting the server.");

        var directory = _store.GetServerDirectory(profile);
        var java = JavaRuntimeService.ResolveJava(profile);
        if (string.IsNullOrWhiteSpace(java) || !File.Exists(java))
            throw new InvalidOperationException("Java " + profile.JavaMajor + " was not found. Install it or choose java.exe in Java Runtimes.");

        var forge = profile.Software.Equals("FORGE", StringComparison.OrdinalIgnoreCase);
        var jar = Path.Combine(directory, "server.jar");
        if (!forge && !File.Exists(jar))
            throw new InvalidOperationException("server.jar is missing. Download or import server software first.");

        var argsFile = Path.Combine(directory, "libraries", "net", "minecraftforge", "forge",
            profile.ForgeBuild, "win_args.txt");
        if (forge && !File.Exists(argsFile))
            throw new InvalidOperationException("Forge win_args.txt is missing. Reinstall the Forge server using the Windows installer.");

        var eulaPath = Path.Combine(directory, "eula.txt");
        File.WriteAllText(eulaPath, "eula=" + (profile.EulaAccepted ? "true" : "false") + Environment.NewLine);

        var start = new ProcessStartInfo
        {
            FileName = java,
            WorkingDirectory = directory,
            UseShellExecute = false,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            CreateNoWindow = true,
            StandardOutputEncoding = Encoding.UTF8,
            StandardErrorEncoding = Encoding.UTF8
        };
        start.ArgumentList.Add("-Xms" + NormalizeHeap(profile.InitialHeap));
        start.ArgumentList.Add("-Xmx" + NormalizeHeap(profile.MaximumHeap));
        start.ArgumentList.Add("-Djava.awt.headless=true");
        foreach (var flag in SplitArguments(profile.JvmFlags))
            start.ArgumentList.Add(flag);

        if (forge)
        {
            start.ArgumentList.Add("@" + argsFile);
            start.ArgumentList.Add("nogui");
        }
        else
        {
            start.ArgumentList.Add("-jar");
            start.ArgumentList.Add(jar);
            start.ArgumentList.Add("nogui");
        }

        var runtimeHome = Directory.GetParent(Path.GetDirectoryName(java)!)?.FullName;
        if (!string.IsNullOrWhiteSpace(runtimeHome))
            start.Environment["JAVA_HOME"] = runtimeHome;
        start.Environment["RUSTMC_PROFILE_ID"] = profile.Id;

        var process = new Process { StartInfo = start, EnableRaisingEvents = true };
        if (!_processes.TryAdd(profile.Id, process))
            throw new InvalidOperationException("A process is already registered for this profile.");

        try
        {
            if (!process.Start())
                throw new InvalidOperationException("Windows could not start the Java process.");
            process.OutputDataReceived += (_, e) =>
            {
                if (e.Data is not null) AppendLog(profile, e.Data);
            };
            process.ErrorDataReceived += (_, e) =>
            {
                if (e.Data is not null) AppendLog(profile, "[stderr] " + e.Data);
            };
            process.Exited += (_, _) =>
            {
                var exitCode = -1;
                try { exitCode = process.ExitCode; } catch { }
                _processes.TryRemove(profile.Id, out _);

                if (_stopRequested.TryRemove(profile.Id, out _))
                {
                    _restartAttempts.TryRemove(profile.Id, out _);
                    AppendLog(profile, "[Host] Server stopped.");
                    StatusChanged?.Invoke(profile.Id, "STOPPED");
                    return;
                }

                if (profile.AutoRestart && exitCode != 0)
                {
                    var attempt = _restartAttempts.AddOrUpdate(profile.Id, 1, (_, previous) => previous + 1);
                    if (attempt <= 3)
                    {
                        AppendLog(profile, $"[Host] Server crashed with exit code {exitCode}. Automatic restart {attempt}/3 in 5 seconds.");
                        StatusChanged?.Invoke(profile.Id, "RESTARTING");
                        var delay = new CancellationTokenSource();
                        if (_restartDelays.TryAdd(profile.Id, delay))
                            _ = RestartAfterDelayAsync(profile, delay);
                        else
                            delay.Dispose();
                        return;
                    }
                    AppendLog(profile, "[Host] Automatic restart limit reached (3 attempts).");
                }

                _restartAttempts.TryRemove(profile.Id, out _);
                var finalStatus = exitCode == 0 ? "STOPPED" : "CRASHED";
                AppendLog(profile, "[Host] Server process exited with code " + exitCode);
                StatusChanged?.Invoke(profile.Id, finalStatus);
            };
            process.BeginOutputReadLine();
            process.BeginErrorReadLine();
            AppendLog(profile, "[Host] Starting " + profile.DisplaySoftware + " for Minecraft " + profile.MinecraftVersion);
            AppendLog(profile, "[Host] Java: " + java);
            AppendLog(profile, "[Host] Profile directory: " + directory);
            StatusChanged?.Invoke(profile.Id, "STARTING");
            await Task.Delay(250);
            if (process.HasExited)
                throw new InvalidOperationException("The Java process exited immediately. Check the server log for details.");
            StatusChanged?.Invoke(profile.Id, "RUNNING");
        }
        catch
        {
            _processes.TryRemove(profile.Id, out _);
            try { if (!process.HasExited) process.Kill(true); } catch { }
            process.Dispose();
            throw;
        }
    }

    public async Task StopAsync(string profileId)
    {
        CancelPendingRestart(profileId);
        if (!_processes.TryGetValue(profileId, out var process) || process.HasExited)
        {
            _restartAttempts.TryRemove(profileId, out _);
            return;
        }
        _stopRequested[profileId] = 0;
        StatusChanged?.Invoke(profileId, "STOPPING");
        try
        {
            await process.StandardInput.WriteLineAsync("stop");
            await process.StandardInput.FlushAsync();
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(12));
            try { await process.WaitForExitAsync(timeout.Token); }
            catch (OperationCanceledException)
            {
                AppendLogForId(profileId, "[Host] Graceful stop timed out. Terminating the Java process tree.");
                process.Kill(entireProcessTree: true);
                await process.WaitForExitAsync();
            }
        }
        catch (InvalidOperationException) { }
        finally
        {
            _processes.TryRemove(profileId, out _);
            _stopRequested.TryRemove(profileId, out _);
            _restartAttempts.TryRemove(profileId, out _);
            try { process.Dispose(); } catch { }
        }
    }

    public async Task StopAllAsync()
    {
        var ids = _processes.Keys.Concat(_restartDelays.Keys).Distinct().ToArray();
        foreach (var id in ids)
            await StopAsync(id);
    }

    public void SendCommand(string profileId, string command)
    {
        if (!_processes.TryGetValue(profileId, out var process) || process.HasExited)
            throw new InvalidOperationException("That server is not running.");
        var clean = command.Trim();
        if (clean.Length is 0 or > 256 || clean.Any(c => c is '\r' or '\n' or '\0'))
            throw new InvalidOperationException("Enter one command, up to 256 characters.");
        process.StandardInput.WriteLine(clean);
        process.StandardInput.Flush();
    }

    public string GetStatus(ServerProfile profile)
    {
        if (IsRunning(profile.Id)) return "RUNNING";
        if (_restartDelays.ContainsKey(profile.Id)) return "RESTARTING";
        var log = Path.Combine(_store.GetServerDirectory(profile), "server.log");
        if (!File.Exists(log)) return File.Exists(Path.Combine(_store.GetServerDirectory(profile), "server.jar")) ? "READY" : "NOT SET UP";
        var text = File.ReadAllText(log);
        if (text.Contains("[Host] Server process exited with code")) return "STOPPED";
        return "STOPPED";
    }

    private void CancelPendingRestart(string profileId)
    {
        if (_restartDelays.TryRemove(profileId, out var pending))
        {
            try { pending.Cancel(); } catch { }
            try { pending.Dispose(); } catch { }
        }
    }

    private async Task RestartAfterDelayAsync(ServerProfile profile, CancellationTokenSource delay)
    {
        try
        {
            await Task.Delay(TimeSpan.FromSeconds(5), delay.Token);
            if (delay.IsCancellationRequested) return;
            if (_restartDelays.TryGetValue(profile.Id, out var current) && ReferenceEquals(current, delay))
                _restartDelays.TryRemove(profile.Id, out _);
            if (delay.IsCancellationRequested) return;
            await StartProcessAsync(profile);
        }
        catch (OperationCanceledException) { }
        catch (Exception ex)
        {
            AppendLog(profile, "[Host] Automatic restart could not start: " + ex.Message);
            _restartAttempts.TryRemove(profile.Id, out _);
            StatusChanged?.Invoke(profile.Id, "CRASHED");
        }
        finally
        {
            if (_restartDelays.TryGetValue(profile.Id, out var current) && ReferenceEquals(current, delay))
                _restartDelays.TryRemove(profile.Id, out _);
            try { delay.Dispose(); } catch { }
        }
    }

    private void AppendLog(ServerProfile profile, string line)
    {
        try
        {
            var file = Path.Combine(_store.GetServerDirectory(profile), "server.log");
            File.AppendAllText(file, line + Environment.NewLine);
        }
        catch { }
        OutputReceived?.Invoke(profile.Id, line);
    }

    private void AppendLogForId(string profileId, string line)
    {
        try
        {
            var profile = _store.Load().FirstOrDefault(p => p.Id == profileId);
            if (profile is not null) AppendLog(profile, line);
        }
        catch { }
    }

    private static string NormalizeHeap(string value)
    {
        var clean = value.Trim().ToUpperInvariant();
        if (!System.Text.RegularExpressions.Regex.IsMatch(clean, @"^[1-9]\d{0,3}[MG]$"))
            throw new InvalidOperationException("Heap values must look like 512M, 2G or 4G.");
        return clean;
    }

    private static IEnumerable<string> SplitArguments(string text)
    {
        // Supports ordinary quoted JVM arguments without invoking cmd.exe or a shell.
        var matches = System.Text.RegularExpressions.Regex.Matches(text, @"""([^""]*)""|(\S+)");
        foreach (System.Text.RegularExpressions.Match match in matches)
            yield return match.Groups[1].Success ? match.Groups[1].Value : match.Groups[2].Value;
    }
}
