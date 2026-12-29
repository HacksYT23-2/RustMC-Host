using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.Json;

namespace RustMcHost.Windows.Services;

public sealed record ModrinthPackMetadata(string Name, string MinecraftVersion, string LoaderId, string LoaderVersion);
public sealed record ModrinthPackInstallResult(string Name, int FilesInstalled, int ClientOnlySkipped, int OptionalSkipped);

public sealed class ModrinthModpackInstaller
{
    private const long MaxFileBytes = 250L * 1024 * 1024;
    private const long MaxTotalBytes = 4L * 1024 * 1024 * 1024;
    private const int MaxEntries = 100_000;
    private static readonly HashSet<string> TrustedHosts = new(StringComparer.OrdinalIgnoreCase)
    {
        "cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com"
    };
    private static readonly HttpClient Http = CreateClient();

    private static HttpClient CreateClient()
    {
        var client = new HttpClient { Timeout = TimeSpan.FromMinutes(4) };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("RustMC-Host-Windows/0.1 (+https://github.com/HacksYT23-2/RustMC-Host)");
        return client;
    }

    public static ModrinthPackMetadata Inspect(string archivePath)
    {
        using var archive = ZipFile.OpenRead(archivePath);
        var root = ReadIndex(archive);
        return ReadMetadata(root, Path.GetFileNameWithoutExtension(archivePath));
    }

    public async Task<ModrinthPackInstallResult> InstallAsync(
        string archivePath,
        string serverDirectory,
        IProgress<string>? progress = null,
        CancellationToken cancellationToken = default)
    {
        Directory.CreateDirectory(serverDirectory);
        var staging = Path.Combine(serverDirectory, ".rustmc-modpack-stage-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(staging);
        try
        {
            using var archive = ZipFile.OpenRead(archivePath);
            if (archive.Entries.Count > MaxEntries)
                throw new InvalidOperationException("Modrinth pack contains too many ZIP entries.");
            var root = ReadIndex(archive);
            var metadata = ReadMetadata(root, Path.GetFileNameWithoutExtension(archivePath));
            var files = root.TryGetProperty("files", out var fileArray) && fileArray.ValueKind == JsonValueKind.Array
                ? fileArray.EnumerateArray().ToArray()
                : throw new InvalidOperationException("Modrinth pack file list is missing.");

            long downloadedTotal = 0;
            var installed = 0;
            var clientOnly = 0;
            var optional = 0;

            for (var index = 0; index < files.Length; index++)
            {
                cancellationToken.ThrowIfCancellationRequested();
                var item = files[index];
                var environment = "required";
                if (item.TryGetProperty("env", out var env) && env.ValueKind == JsonValueKind.Object &&
                    env.TryGetProperty("server", out var serverEnv) && serverEnv.ValueKind == JsonValueKind.String)
                    environment = serverEnv.GetString() ?? "required";

                if (environment == "unsupported") { clientOnly++; continue; }
                if (environment == "optional") { optional++; continue; }
                if (environment != "required")
                    throw new InvalidOperationException("Unknown Modrinth server environment: " + environment);

                var relativePath = item.GetProperty("path").GetString() ?? "";
                var destination = SafeTarget(staging, relativePath);
                if (!item.TryGetProperty("hashes", out var hashes) ||
                    !hashes.TryGetProperty("sha1", out var shaElement))
                    throw new InvalidOperationException("Modrinth file is missing SHA-1 metadata: " + relativePath);
                var sha1 = shaElement.GetString() ?? "";
                var size = item.TryGetProperty("fileSize", out var sizeElement) ? sizeElement.GetInt64() : 0L;
                if (!RegexIsSha1(sha1)) throw new InvalidOperationException("Modrinth file has an invalid SHA-1: " + relativePath);
                if (size > MaxFileBytes) throw new InvalidOperationException("Modrinth file exceeds 250 MB: " + relativePath);
                if (!item.TryGetProperty("downloads", out var downloads) || downloads.ValueKind != JsonValueKind.Array || downloads.GetArrayLength() == 0)
                    throw new InvalidOperationException("Modrinth file has no download URL: " + relativePath);

                Exception? lastError = null;
                var downloaded = false;
                foreach (var candidate in downloads.EnumerateArray())
                {
                    var url = candidate.GetString();
                    if (string.IsNullOrWhiteSpace(url)) continue;
                    try
                    {
                        progress?.Report($"Downloading {index + 1}/{files.Length}: {Path.GetFileName(relativePath)}");
                        downloadedTotal = await DownloadFileAsync(url, sha1, size, destination, downloadedTotal, cancellationToken);
                        downloaded = true;
                        break;
                    }
                    catch (Exception ex) when (ex is not OperationCanceledException)
                    {
                        lastError = ex;
                        try { if (File.Exists(destination + ".part")) File.Delete(destination + ".part"); } catch { }
                    }
                }
                if (!downloaded)
                    throw new InvalidOperationException("Could not download " + relativePath + ": " + (lastError?.Message ?? "No valid URL."));
                installed++;
            }

            progress?.Report("Applying Modrinth pack overrides…");
            ApplyOverrides(archive, "overrides/", staging, ref downloadedTotal);
            ApplyOverrides(archive, "server-overrides/", staging, ref downloadedTotal);
            progress?.Report("Installing modpack files into the server profile…");
            MergeStaging(staging, serverDirectory);
            progress?.Report("Modrinth server pack installation complete.");
            return new ModrinthPackInstallResult(metadata.Name, installed, clientOnly, optional);
        }
        finally
        {
            try { if (Directory.Exists(staging)) Directory.Delete(staging, true); } catch { }
        }
    }

    private static JsonElement ReadIndex(ZipArchive archive)
    {
        var index = archive.GetEntry("modrinth.index.json")
            ?? throw new InvalidOperationException("Modrinth archive is missing modrinth.index.json.");
        using var stream = index.Open();
        using var json = JsonDocument.Parse(stream);
        return json.RootElement.Clone();
    }

    private static ModrinthPackMetadata ReadMetadata(JsonElement root, string fallbackName)
    {
        if (!root.TryGetProperty("formatVersion", out var format) || format.GetInt32() != 1 ||
            !root.TryGetProperty("game", out var game) || game.GetString() != "minecraft")
            throw new InvalidOperationException("Unsupported Modrinth pack format or game.");
        if (!root.TryGetProperty("dependencies", out var dependencies) || dependencies.ValueKind != JsonValueKind.Object)
            throw new InvalidOperationException("Modrinth pack dependencies are missing.");
        var minecraft = StringValue(dependencies, "minecraft");
        if (string.IsNullOrWhiteSpace(minecraft))
            throw new InvalidOperationException("Modrinth pack does not specify a Minecraft version.");

        var supported = new[] { "fabric-loader", "forge" };
        var loaderId = supported.FirstOrDefault(id => !string.IsNullOrWhiteSpace(StringValue(dependencies, id)));
        if (loaderId is null)
        {
            var unsupported = new[] { "neoforge", "quilt-loader" }.FirstOrDefault(id => !string.IsNullOrWhiteSpace(StringValue(dependencies, id)));
            if (unsupported is not null)
                throw new InvalidOperationException("This pack requires " + unsupported + ". This Windows preview installs Fabric and Forge packs only.");
            throw new InvalidOperationException("Modrinth pack must declare a Fabric or Forge server loader.");
        }
        var loaderVersion = StringValue(dependencies, loaderId);
        var name = StringValue(root, "name");
        return new ModrinthPackMetadata(string.IsNullOrWhiteSpace(name) ? fallbackName : name, minecraft, loaderId, loaderVersion);
    }

    private static string StringValue(JsonElement parent, string name) =>
        parent.TryGetProperty(name, out var value) && value.ValueKind == JsonValueKind.String ? value.GetString() ?? "" : "";

    private static string SafeTarget(string root, string relativePath)
    {
        var normalized = relativePath.Replace('\\', '/').TrimEnd('/');
        if (string.IsNullOrWhiteSpace(normalized) || normalized.StartsWith('/') ||
            normalized.Contains(':') || normalized.Contains('\0') ||
            normalized.Split('/').Any(part => part is "" or "." or ".."))
            throw new InvalidOperationException("Unsafe Modrinth pack path: " + relativePath);
        var fullRoot = Path.GetFullPath(root);
        var target = Path.GetFullPath(Path.Combine(fullRoot, normalized.Replace('/', Path.DirectorySeparatorChar)));
        var prefix = fullRoot.TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar;
        if (!target.StartsWith(prefix, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("Modrinth pack path escapes the server directory.");
        return target;
    }

    private static bool RegexIsSha1(string value) =>
        value.Length == 40 && value.All(c => c is >= '0' and <= '9' or >= 'a' and <= 'f' or >= 'A' and <= 'F');

    private static Uri ValidateUrl(string value)
    {
        if (!Uri.TryCreate(value, UriKind.Absolute, out var uri) ||
            uri.Scheme != Uri.UriSchemeHttps || !TrustedHosts.Contains(uri.Host))
            throw new InvalidOperationException("Modrinth file URL is not from an approved HTTPS host.");
        return uri;
    }

    private static async Task<long> DownloadFileAsync(
        string urlValue, string expectedSha1, long expectedSize, string destination, long downloadedTotal,
        CancellationToken token)
    {
        var uri = ValidateUrl(urlValue);
        var partial = destination + ".part";
        Directory.CreateDirectory(Path.GetDirectoryName(destination)!);
        try
        {
            using var response = await Http.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead, token);
            response.EnsureSuccessStatusCode();
            var finalUri = response.RequestMessage?.RequestUri;
            if (finalUri is null || finalUri.Scheme != Uri.UriSchemeHttps || !TrustedHosts.Contains(finalUri.Host))
                throw new InvalidOperationException("Modrinth redirected to an untrusted download host.");
            if (response.Content.Headers.ContentLength is long declared && declared > MaxFileBytes)
                throw new InvalidOperationException("Modrinth download exceeds the 250 MB per-file limit.");

            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA1);
            long fileBytes = 0;
            await using (var input = await response.Content.ReadAsStreamAsync(token))
            await using (var output = new FileStream(partial, FileMode.Create, FileAccess.Write, FileShare.None, 64 * 1024, true))
            {
                var buffer = new byte[64 * 1024];
                while (true)
                {
                    var read = await input.ReadAsync(buffer, token);
                    if (read == 0) break;
                    fileBytes += read;
                    downloadedTotal += read;
                    if (fileBytes > MaxFileBytes || downloadedTotal > MaxTotalBytes)
                        throw new InvalidOperationException("Modrinth pack exceeds its download safety limits.");
                    hash.AppendData(buffer.AsSpan(0, read));
                    await output.WriteAsync(buffer.AsMemory(0, read), token);
                }
            }
            if (fileBytes == 0) throw new InvalidOperationException("Modrinth returned an empty file.");
            if (expectedSize > 0 && fileBytes != expectedSize)
                throw new InvalidOperationException("Modrinth file size did not match the index.");
            var actual = Convert.ToHexString(hash.GetHashAndReset());
            if (!actual.Equals(expectedSha1, StringComparison.OrdinalIgnoreCase))
                throw new InvalidOperationException("SHA-1 validation failed for " + Path.GetFileName(destination) + ".");
            File.Move(partial, destination, true);
            return downloadedTotal;
        }
        catch
        {
            try { if (File.Exists(partial)) File.Delete(partial); } catch { }
            throw;
        }
    }

    private static void ApplyOverrides(ZipArchive archive, string prefix, string staging, ref long totalBytes)
    {
        foreach (var entry in archive.Entries.Where(entry => entry.FullName.StartsWith(prefix, StringComparison.Ordinal)))
        {
            var relative = entry.FullName[prefix.Length..];
            if (string.IsNullOrWhiteSpace(relative)) continue;
            var destination = SafeTarget(staging, relative);
            if (entry.FullName.EndsWith('/'))
            {
                Directory.CreateDirectory(destination);
                continue;
            }
            Directory.CreateDirectory(Path.GetDirectoryName(destination)!);
            var partial = destination + ".part";
            using (var input = entry.Open())
            using (var output = new FileStream(partial, FileMode.Create, FileAccess.Write, FileShare.None))
            {
                var buffer = new byte[64 * 1024];
                int read;
                while ((read = input.Read(buffer, 0, buffer.Length)) > 0)
                {
                    totalBytes += read;
                    if (totalBytes > MaxTotalBytes) throw new InvalidOperationException("Modrinth overrides exceed the 4 GB download limit.");
                    output.Write(buffer, 0, read);
                }
            }
            File.Move(partial, destination, true);
        }
    }

    private static void MergeStaging(string staging, string target)
    {
        foreach (var file in Directory.EnumerateFiles(staging, "*", SearchOption.AllDirectories))
        {
            var relative = Path.GetRelativePath(staging, file);
            var destination = Path.Combine(target, relative);
            Directory.CreateDirectory(Path.GetDirectoryName(destination)!);
            File.Move(file, destination, true);
        }
    }
}
