using System.Diagnostics;
using System.IO.Compression;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Xml.Linq;

namespace RustMcHost.Windows.Services;

public sealed class ServerSoftwareInstaller
{
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(8) };
    private const long MaxArtifactBytes = 1024L * 1024 * 1024;

    static ServerSoftwareInstaller()
    {
        Http.DefaultRequestHeaders.UserAgent.ParseAdd("RustMC-Host-Windows/0.1 (+https://github.com/HacksYT23-2/RustMC-Host)");
    }

    public async Task InstallAsync(ServerProfile profile, string directory, IProgress<string>? progress = null, CancellationToken cancellationToken = default)
    {
        Directory.CreateDirectory(directory);
        var version = SafeSegment(profile.MinecraftVersion);
        var target = Path.Combine(directory, "server.jar");
        switch (profile.Software.ToUpperInvariant())
        {
            case "VANILLA":
                progress?.Report($"Looking up official Minecraft server {version}…");
                using (var manifest = await GetJsonAsync("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json", cancellationToken))
                {
                    var metadataUrl = manifest.RootElement.GetProperty("versions").EnumerateArray()
                        .FirstOrDefault(v => v.GetProperty("id").GetString() == version);
                    if (metadataUrl.ValueKind == JsonValueKind.Undefined)
                        throw new InvalidOperationException($"Minecraft {version} is not in Mojang's version manifest.");
                    var metadataLink = metadataUrl.GetProperty("url").GetString()!;
                    using var metadata = await GetJsonAsync(metadataLink, cancellationToken);
                    if (!metadata.RootElement.TryGetProperty("downloads", out var downloads) ||
                        !downloads.TryGetProperty("server", out var server) ||
                        !server.TryGetProperty("url", out var url))
                        throw new InvalidOperationException($"Mojang does not publish a dedicated server JAR for {version}.");
                    await DownloadJarAsync(url.GetString()!, target, progress, cancellationToken);
                }
                break;

            case "PAPER":
                await InstallPaperAsync(version, target, progress, cancellationToken);
                break;

            case "PURPUR":
                await DownloadJarAsync($"https://api.purpurmc.org/v2/purpur/{Uri.EscapeDataString(version)}/latest/download",
                    target, progress, cancellationToken);
                break;

            case "FABRIC":
                await InstallFabricAsync(profile, version, target, progress, cancellationToken);
                break;

            case "FORGE":
                await InstallForgeAsync(profile, version, directory, progress, cancellationToken);
                break;

            case "CUSTOM":
                throw new InvalidOperationException("Use Import server JAR to add custom server software.");

            default:
                throw new InvalidOperationException("Unsupported server software: " + profile.Software);
        }
    }

    private static async Task InstallPaperAsync(string version, string target, IProgress<string>? progress, CancellationToken token)
    {
        progress?.Report($"Looking up PaperMC builds for {version}…");
        try
        {
            using var builds = await GetJsonAsync($"https://fill.papermc.io/v3/projects/paper/versions/{Uri.EscapeDataString(version)}/builds", token);
            var all = builds.RootElement.ValueKind == JsonValueKind.Array
                ? builds.RootElement.EnumerateArray().ToArray()
                : Array.Empty<JsonElement>();
            var selected = all.FirstOrDefault(b => b.TryGetProperty("channel", out var channel) && channel.GetString() == "STABLE");
            if (selected.ValueKind == JsonValueKind.Undefined && all.Length > 0) selected = all[0];
            if (selected.ValueKind != JsonValueKind.Undefined &&
                selected.TryGetProperty("downloads", out var downloads) &&
                downloads.TryGetProperty("server:default", out var application) &&
                application.TryGetProperty("url", out var url))
            {
                await DownloadJarAsync(url.GetString()!, target, progress, token);
                return;
            }
        }
        catch (HttpRequestException) { }
        catch (JsonException) { }

        // Keep a fallback to Paper's older public endpoint while its v3 response is unavailable.
        using var legacy = await GetJsonAsync($"https://api.papermc.io/v2/projects/paper/versions/{Uri.EscapeDataString(version)}/builds", token);
        var buildsArray = legacy.RootElement.GetProperty("builds").EnumerateArray().ToArray();
        if (buildsArray.Length == 0) throw new InvalidOperationException("PaperMC has no builds for Minecraft " + version);
        var build = buildsArray.Max(b => b.GetProperty("build").GetInt32());
        var urlLegacy = $"https://api.papermc.io/v2/projects/paper/versions/{Uri.EscapeDataString(version)}/builds/{build}/downloads/paper-{version}-{build}.jar";
        await DownloadJarAsync(urlLegacy, target, progress, token);
    }

    private static async Task InstallFabricAsync(ServerProfile profile, string version, string target, IProgress<string>? progress, CancellationToken token)
    {
        var encoded = Uri.EscapeDataString(version);
        progress?.Report("Checking available Fabric loaders…");
        using var loaders = await GetJsonAsync($"https://meta.fabricmc.net/v2/versions/loader/{encoded}", token);
        var loader = loaders.RootElement.EnumerateArray().FirstOrDefault();
        if (loader.ValueKind == JsonValueKind.Undefined) throw new InvalidOperationException("No Fabric loader is published for " + version);
        var loaderVersion = string.IsNullOrWhiteSpace(profile.FabricLoaderVersion)
            ? loader.GetProperty("loader").GetProperty("version").GetString()!
            : profile.FabricLoaderVersion;
        if (!loaders.RootElement.EnumerateArray().Any(item =>
            item.TryGetProperty("loader", out var details) &&
            details.TryGetProperty("version", out var value) &&
            string.Equals(value.GetString(), loaderVersion, StringComparison.OrdinalIgnoreCase)))
            throw new InvalidOperationException($"Fabric loader {loaderVersion} is not compatible with Minecraft {version}.");
        using var installers = await GetJsonAsync("https://meta.fabricmc.net/v2/versions/installer", token);
        var installer = installers.RootElement.EnumerateArray()
            .FirstOrDefault(v => v.TryGetProperty("stable", out var stable) && stable.GetBoolean());
        if (installer.ValueKind == JsonValueKind.Undefined)
            installer = installers.RootElement.EnumerateArray().FirstOrDefault();
        if (installer.ValueKind == JsonValueKind.Undefined) throw new InvalidOperationException("Fabric did not publish an installer.");
        var installerVersion = installer.GetProperty("version").GetString()!;
        var url = $"https://meta.fabricmc.net/v2/versions/loader/{encoded}/{Uri.EscapeDataString(loaderVersion)}/{Uri.EscapeDataString(installerVersion)}/server/jar";
        await DownloadJarAsync(url, target, progress, token);
    }

    private static async Task InstallForgeAsync(ServerProfile profile, string version, string directory, IProgress<string>? progress, CancellationToken token)
    {
        var java = JavaRuntimeService.ResolveJava(profile);
        if (string.IsNullOrWhiteSpace(java) || !File.Exists(java))
            throw new InvalidOperationException("Install the selected Java runtime before installing Forge.");

        progress?.Report("Reading Forge Maven metadata…");
        var xml = await Http.GetStringAsync("https://maven.minecraftforge.net/net/minecraftforge/forge/maven-metadata.xml", token);
        var forgeIds = XDocument.Parse(xml).Descendants("version").Select(x => x.Value.Trim())
            .Where(v => v.StartsWith(version + "-", StringComparison.OrdinalIgnoreCase)).ToArray();
        var forgeId = string.IsNullOrWhiteSpace(profile.ForgeBuild)
            ? forgeIds.LastOrDefault()
            : profile.ForgeBuild.StartsWith(version + "-", StringComparison.OrdinalIgnoreCase)
                ? profile.ForgeBuild
                : version + "-" + profile.ForgeBuild;
        if (string.IsNullOrWhiteSpace(forgeId))
            throw new InvalidOperationException("Forge does not publish an installer for Minecraft " + version);

        var installer = Path.Combine(directory, "forge-installer.jar");
        var url = $"https://maven.minecraftforge.net/net/minecraftforge/forge/{forgeId}/forge-{forgeId}-installer.jar";
        progress?.Report("Downloading Forge installer " + forgeId + "…");
        await DownloadJarAsync(url, installer, progress, token);
        progress?.Report("Running Forge's Windows server installer. This can take several minutes…");

        var start = new ProcessStartInfo(java)
        {
            WorkingDirectory = directory,
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            CreateNoWindow = true
        };
        start.ArgumentList.Add("-jar");
        start.ArgumentList.Add(installer);
        start.ArgumentList.Add("--installServer");
        using var process = Process.Start(start) ?? throw new InvalidOperationException("Could not start the Forge installer.");
        var stdout = process.StandardOutput.ReadToEndAsync(token);
        var stderr = process.StandardError.ReadToEndAsync(token);
        await process.WaitForExitAsync(token);
        var outText = await stdout;
        var errText = await stderr;
        File.WriteAllText(Path.Combine(directory, "forge-install.log"), outText + Environment.NewLine + errText);
        try { File.Delete(installer); } catch { }
        var argsPath = Path.Combine(directory, "libraries", "net", "minecraftforge", "forge", forgeId, "win_args.txt");
        if (process.ExitCode != 0 || !File.Exists(argsPath))
            throw new InvalidOperationException("Forge installer failed (exit " + process.ExitCode + "). Check forge-install.log. Some Forge builds may not provide win_args.txt.");
        profile.ForgeBuild = forgeId;
        progress?.Report("Forge server files installed.");
    }

    private static async Task DownloadJarAsync(string url, string destination, IProgress<string>? progress, CancellationToken token)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttps)
            throw new InvalidOperationException("Refusing a non-HTTPS software download URL.");

        var partial = destination + ".part";
        try
        {
            progress?.Report("Connecting to " + uri.Host + "…");
            using var response = await Http.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead, token);
            response.EnsureSuccessStatusCode();
            if (response.RequestMessage?.RequestUri?.Scheme != Uri.UriSchemeHttps)
                throw new InvalidOperationException("Provider redirected the download to a non-HTTPS URL.");
            if (response.Content.Headers.ContentLength is long length && length > MaxArtifactBytes)
                throw new InvalidOperationException("Server software artifact exceeds the 1 GiB safety limit.");

            await using (var input = await response.Content.ReadAsStreamAsync(token))
            await using (var output = new FileStream(partial, FileMode.Create, FileAccess.Write, FileShare.None, 128 * 1024, true))
            {
                var buffer = new byte[128 * 1024];
                long total = 0;
                while (true)
                {
                    var read = await input.ReadAsync(buffer, token);
                    if (read == 0) break;
                    total += read;
                    if (total > MaxArtifactBytes) throw new InvalidOperationException("Server download exceeded the 1 GiB safety limit.");
                    await output.WriteAsync(buffer.AsMemory(0, read), token);
                }
                if (total == 0) throw new InvalidOperationException("Provider returned an empty file.");
            }

            progress?.Report("Validating server archive…");
            using (var archive = ZipFile.OpenRead(partial))
            {
                if (archive.Entries.Count == 0)
                    throw new InvalidOperationException("The downloaded file is an empty ZIP/JAR archive.");
            }
            File.Move(partial, destination, true);
            progress?.Report("Download verified: " + Path.GetFileName(destination));
        }
        catch
        {
            try { if (File.Exists(partial)) File.Delete(partial); } catch { }
            throw;
        }
    }

    private static async Task<JsonDocument> GetJsonAsync(string url, CancellationToken token)
    {
        using var response = await Http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, token);
        response.EnsureSuccessStatusCode();
        if (response.RequestMessage?.RequestUri?.Scheme != Uri.UriSchemeHttps)
            throw new InvalidOperationException("Provider redirected to a non-HTTPS URL.");
        await using var stream = await response.Content.ReadAsStreamAsync(token);
        return await JsonDocument.ParseAsync(stream, cancellationToken: token);
    }

    private static string SafeSegment(string value)
    {
        var clean = value.Trim();
        if (!Regex.IsMatch(clean, @"^[A-Za-z0-9._+-]{1,64}$"))
            throw new InvalidOperationException("Minecraft version contains unsupported characters.");
        return clean;
    }
}
