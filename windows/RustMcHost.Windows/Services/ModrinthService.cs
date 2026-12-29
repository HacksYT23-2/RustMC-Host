using System.Security.Cryptography;
using System.Text.Json;

namespace RustMcHost.Windows.Services;

public sealed class ModrinthService
{
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(4) };

    static ModrinthService()
    {
        Http.DefaultRequestHeaders.UserAgent.ParseAdd("RustMC-Host-Windows/0.1 (+https://github.com/HacksYT23-2/RustMC-Host)");
    }

    public async Task<IReadOnlyList<ModrinthProject>> SearchAsync(string query, string type, CancellationToken token = default)
    {
        if (type is not ("mod" or "plugin" or "modpack" or "datapack" or "resourcepack"))
            throw new ArgumentException("Unsupported Modrinth project type.");
        var facets = Uri.EscapeDataString("[[\"project_type:" + type + "\"]]");
        var url = "https://api.modrinth.com/v2/search?query=" + Uri.EscapeDataString(query.Trim()) +
                  "&facets=" + facets + "&limit=30&index=relevance";
        using var response = await Http.GetAsync(url, token);
        response.EnsureSuccessStatusCode();
        using var stream = await response.Content.ReadAsStreamAsync(token);
        using var json = await JsonDocument.ParseAsync(stream, cancellationToken: token);
        return json.RootElement.GetProperty("hits").EnumerateArray().Select(item => new ModrinthProject(
            item.GetProperty("project_id").GetString() ?? "",
            item.TryGetProperty("slug", out var slug) ? slug.GetString() ?? "" : "",
            item.TryGetProperty("title", out var title) ? title.GetString() ?? "" : "",
            item.TryGetProperty("description", out var description) ? description.GetString() ?? "" : "",
            item.TryGetProperty("project_type", out var projectType) ? projectType.GetString() ?? type : type,
            item.TryGetProperty("downloads", out var downloads) ? downloads.GetInt64() : 0
        )).ToArray();
    }

    public async Task<IReadOnlyList<ModrinthFile>> GetVersionsAsync(ModrinthProject project, string gameVersion, string loader, CancellationToken token = default)
    {
        var url = "https://api.modrinth.com/v2/project/" + Uri.EscapeDataString(project.Id) + "/version";
        using var response = await Http.GetAsync(url, token);
        response.EnsureSuccessStatusCode();
        using var stream = await response.Content.ReadAsStreamAsync(token);
        using var json = await JsonDocument.ParseAsync(stream, cancellationToken: token);
        var results = new List<ModrinthFile>();
        foreach (var item in json.RootElement.EnumerateArray())
        {
            var gameVersions = item.GetProperty("game_versions").EnumerateArray().Select(v => v.GetString() ?? "").ToArray();
            var loaders = item.GetProperty("loaders").EnumerateArray().Select(v => v.GetString() ?? "").ToArray();
            if (!string.IsNullOrWhiteSpace(gameVersion) && !gameVersions.Contains(gameVersion, StringComparer.OrdinalIgnoreCase)) continue;
            if (!string.IsNullOrWhiteSpace(loader) && !loaders.Contains(loader, StringComparer.OrdinalIgnoreCase)) continue;
            if (!item.TryGetProperty("files", out var files) || files.GetArrayLength() == 0) continue;
            var file = files.EnumerateArray().FirstOrDefault(f => f.TryGetProperty("primary", out var p) && p.GetBoolean());
            if (file.ValueKind == JsonValueKind.Undefined) file = files[0];
            var hashes = file.GetProperty("hashes");
            results.Add(new ModrinthFile(
                item.GetProperty("id").GetString() ?? "",
                item.GetProperty("version_number").GetString() ?? "",
                file.GetProperty("filename").GetString() ?? "",
                file.GetProperty("url").GetString() ?? "",
                hashes.TryGetProperty("sha1", out var sha) ? sha.GetString() ?? "" : "",
                file.TryGetProperty("size", out var size) ? size.GetInt64() : 0,
                gameVersions, loaders
            ));
        }
        return results;
    }

    public async Task<string> DownloadAsync(ModrinthFile file, string destinationDirectory, CancellationToken token = default)
    {
        if (!Uri.TryCreate(file.DownloadUrl, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttps)
            throw new InvalidOperationException("Modrinth returned an invalid or non-HTTPS file URL.");
        if (file.Size > 250L * 1024 * 1024)
            throw new InvalidOperationException("This download is larger than the 250 MB safety limit.");
        var name = Path.GetFileName(file.FileName);
        if (name.Length is 0 or > 180 || name.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0)
            throw new InvalidOperationException("Modrinth returned an unsafe filename.");
        Directory.CreateDirectory(destinationDirectory);
        var destination = Path.Combine(destinationDirectory, name);
        if (File.Exists(destination)) throw new InvalidOperationException(name + " is already installed.");
        var partial = destination + ".part";
        try
        {
            using var response = await Http.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead, token);
            response.EnsureSuccessStatusCode();
            if (response.RequestMessage?.RequestUri?.Scheme != Uri.UriSchemeHttps)
                throw new InvalidOperationException("Modrinth redirected the download to a non-HTTPS URL.");
            if (response.Content.Headers.ContentLength is long length && length > 250L * 1024 * 1024)
                throw new InvalidOperationException("Download exceeds the 250 MB safety limit.");
            await using (var input = await response.Content.ReadAsStreamAsync(token))
            await using (var output = new FileStream(partial, FileMode.Create, FileAccess.Write, FileShare.None, 64 * 1024, true))
            {
                using var sha1 = IncrementalHash.CreateHash(HashAlgorithmName.SHA1);
                var buffer = new byte[64 * 1024];
                long total = 0;
                while (true)
                {
                    var read = await input.ReadAsync(buffer, token);
                    if (read == 0) break;
                    total += read;
                    if (total > 250L * 1024 * 1024) throw new InvalidOperationException("Download exceeded the 250 MB safety limit.");
                    sha1.AppendData(buffer.AsSpan(0, read));
                    await output.WriteAsync(buffer.AsMemory(0, read), token);
                }
                var actualHash = Convert.ToHexString(sha1.GetHashAndReset());
                if (!string.IsNullOrWhiteSpace(file.Sha1) &&
                    !actualHash.Equals(file.Sha1, StringComparison.OrdinalIgnoreCase))
                    throw new InvalidOperationException("SHA-1 verification failed. The downloaded file was discarded.");
            }
            File.Move(partial, destination);
            return destination;
        }
        catch
        {
            try { if (File.Exists(partial)) File.Delete(partial); } catch { }
            throw;
        }
    }

    public static string GetDestinationFolder(ServerProfile profile, string projectType) =>
        Path.Combine(ProfileStore.ServerDirectoryFor(profile), projectType switch
        {
            "mod" => "mods",
            "plugin" => "plugins",
            "modpack" => "modpacks",
            "datapack" => Path.Combine(profile.LevelName, "datapacks"),
            "resourcepack" => "resourcepacks",
            _ => "downloads"
        });
}
