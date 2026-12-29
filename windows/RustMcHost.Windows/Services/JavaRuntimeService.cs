using System.Diagnostics;
using System.IO.Compression;
using System.Text.RegularExpressions;

namespace RustMcHost.Windows.Services;

public static class JavaRuntimeService
{
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(12) };
    private static readonly object CacheLock = new();
    private static List<JavaRuntime>? _cache;

    public static string ResolveJava(ServerProfile profile)
    {
        if (!string.IsNullOrWhiteSpace(profile.JavaPath) && File.Exists(profile.JavaPath) &&
            ReadMajor(profile.JavaPath) == profile.JavaMajor)
            return Path.GetFullPath(profile.JavaPath);

        var runtime = GetInstalled().FirstOrDefault(r => r.Major == profile.JavaMajor);
        if (runtime is not null) return runtime.JavaPath;
        return "";
    }

    public static IReadOnlyList<JavaRuntime> GetInstalled(bool refresh = false)
    {
        lock (CacheLock)
        {
            if (!refresh && _cache is not null) return _cache;
        }

        var candidates = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        void Add(string? path)
        {
            if (!string.IsNullOrWhiteSpace(path))
            {
                var full = path.Trim().Trim('"');
                if (full.EndsWith("javaw.exe", StringComparison.OrdinalIgnoreCase))
                    full = Path.Combine(Path.GetDirectoryName(full)!, "java.exe");
                if (full.EndsWith("java.exe", StringComparison.OrdinalIgnoreCase) && File.Exists(full))
                    candidates.Add(Path.GetFullPath(full));
            }
        }

        Add(Environment.GetEnvironmentVariable("JAVA_HOME") is { Length: > 0 } home ? Path.Combine(home, "bin", "java.exe") : null);
        foreach (var directory in (Environment.GetEnvironmentVariable("PATH") ?? "").Split(Path.PathSeparator))
            Add(Path.Combine(directory.Trim().Trim('"'), "java.exe"));

        RunWhere(candidates);
        foreach (var basePath in new[]
        {
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "RustMC Host", "Runtimes"),
            Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),
            Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "Oracle", "Java")
        })
        {
            if (!Directory.Exists(basePath)) continue;
            try
            {
                foreach (var file in Directory.EnumerateFiles(basePath, "java.exe", SearchOption.AllDirectories).Take(100))
                    Add(file);
            }
            catch { }
        }

        var found = candidates.Select(path =>
        {
            var major = ReadMajor(path);
            return major > 0 ? new JavaRuntime(major, ReadVersion(path), path, "Installed on this PC") : null;
        }).Where(x => x is not null).Cast<JavaRuntime>()
          .GroupBy(x => x.Major).Select(g => g.OrderByDescending(x => x.JavaPath, StringComparer.OrdinalIgnoreCase).First())
          .OrderBy(x => x.Major).ToList();

        lock (CacheLock) _cache = found;
        return found;
    }

    private static void RunWhere(HashSet<string> candidates)
    {
        try
        {
            using var process = Process.Start(new ProcessStartInfo("where.exe", "java.exe")
            {
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            });
            if (process is null) return;
            var output = process.StandardOutput.ReadToEnd();
            process.WaitForExit(3000);
            foreach (var path in output.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
                if (File.Exists(path.Trim())) candidates.Add(Path.GetFullPath(path.Trim()));
        }
        catch { }
    }

    private static int ReadMajor(string javaPath)
    {
        var text = ReadVersion(javaPath);
        var match = Regex.Match(text, @"(?:version\s+""|openjdk\s+)(?:1\.)?(\d+)");
        return match.Success && int.TryParse(match.Groups[1].Value, out var major) ? major : 0;
    }

    private static string ReadVersion(string javaPath)
    {
        try
        {
            using var process = Process.Start(new ProcessStartInfo(javaPath, "-version")
            {
                UseShellExecute = false,
                RedirectStandardError = true,
                RedirectStandardOutput = true,
                CreateNoWindow = true
            });
            if (process is null) return "Unknown";
            var stderr = process.StandardError.ReadToEnd();
            var stdout = process.StandardOutput.ReadToEnd();
            process.WaitForExit(5000);
            return (stderr + " " + stdout).Trim();
        }
        catch { return "Unknown"; }
    }

    public static async Task<JavaRuntime> InstallAsync(int major, ProfileStore store, IProgress<string>? progress = null, CancellationToken cancellationToken = default)
    {
        if (major is not (8 or 17 or 21 or 25))
            throw new InvalidOperationException("The Windows runtime installer currently supports Java 8, 17, 21 and 25.");
        var uri = new Uri($"https://api.adoptium.net/v3/binary/latest/{major}/ga/windows/x64/jre/hotspot/normal/eclipse");
        var zipPath = Path.Combine(store.RuntimesPath, $"temurin-{major}-{Guid.NewGuid():N}.zip");
        var stage = Path.Combine(store.RuntimesPath, $"staging-{major}-{Guid.NewGuid():N}");
        var target = Path.Combine(store.RuntimesPath, $"java-{major}");
        try
        {
            progress?.Report($"Downloading a Windows x64 Java {major} runtime from Eclipse Temurin…");
            using (var response = await Http.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead, cancellationToken))
            {
                response.EnsureSuccessStatusCode();
                if (response.RequestMessage?.RequestUri?.Scheme != Uri.UriSchemeHttps)
                    throw new InvalidOperationException("Java provider redirected to a non-HTTPS URL.");
                await using var input = await response.Content.ReadAsStreamAsync(cancellationToken);
                await using var output = new FileStream(zipPath, FileMode.CreateNew, FileAccess.Write, FileShare.None, 128 * 1024, true);
                await input.CopyToAsync(output, cancellationToken);
            }

            progress?.Report("Extracting Java runtime…");
            Directory.CreateDirectory(stage);
            ZipFile.ExtractToDirectory(zipPath, stage, overwriteFiles: false);
            var java = Directory.EnumerateFiles(stage, "java.exe", SearchOption.AllDirectories)
                .FirstOrDefault(file => Path.GetFileName(Path.GetDirectoryName(file))?.Equals("bin", StringComparison.OrdinalIgnoreCase) == true);
            if (java is null)
                throw new InvalidOperationException("The downloaded archive did not contain bin\\java.exe.");

            var old = target + ".old";
            if (Directory.Exists(old)) Directory.Delete(old, true);
            if (Directory.Exists(target)) Directory.Move(target, old);
            Directory.Move(stage, target);
            if (Directory.Exists(old)) Directory.Delete(old, true);
            var installed = Directory.EnumerateFiles(target, "java.exe", SearchOption.AllDirectories)
                .FirstOrDefault(file => Path.GetFileName(Path.GetDirectoryName(file))?.Equals("bin", StringComparison.OrdinalIgnoreCase) == true)
                ?? throw new InvalidOperationException("Java executable was not found after installing the runtime.");
            var detected = ReadMajor(installed);
            if (detected != major)
                throw new InvalidOperationException($"The downloaded runtime reports Java {detected}, not Java {major}.");
            lock (CacheLock) _cache = null;
            progress?.Report($"Java {major} installed successfully.");
            return new JavaRuntime(major, ReadVersion(installed), installed, "Installed by RustMC Host");
        }
        finally
        {
            try { if (File.Exists(zipPath)) File.Delete(zipPath); } catch { }
            try { if (Directory.Exists(stage)) Directory.Delete(stage, true); } catch { }
        }
    }
}
