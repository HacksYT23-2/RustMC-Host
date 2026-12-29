using System.Text.Json;
using System.Text.RegularExpressions;
using System.Xml.Linq;

namespace RustMcHost.Windows.Services;

public sealed class MinecraftCatalogService
{
    private static readonly HttpClient Http = CreateClient();

    private static HttpClient CreateClient()
    {
        var client = new HttpClient { Timeout = TimeSpan.FromSeconds(60) };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("RustMC-Host-Windows/0.1 (+https://github.com/HacksYT23-2/RustMC-Host)");
        return client;
    }

    public async Task<IReadOnlyList<string>> LoadVersionsAsync(string software, CancellationToken cancellationToken = default)
    {
        software = software.ToUpperInvariant();
        switch (software)
        {
            case "VANILLA":
            {
                using var json = await GetJsonAsync("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json", cancellationToken);
                return json.RootElement.GetProperty("versions").EnumerateArray()
                    .Select(v => v.GetProperty("id").GetString() ?? "")
                    .Where(v => v.Length > 0).ToArray();
            }
            case "PAPER":
            {
                using var json = await GetJsonAsync("https://fill.papermc.io/v3/projects/paper/versions", cancellationToken);
                var values = new List<string>();
                CollectVersionStrings(json.RootElement, values);
                if (values.Count == 0)
                    throw new InvalidOperationException("PaperMC returned an empty version catalog.");
                return values.Distinct(StringComparer.OrdinalIgnoreCase).ToArray();
            }
            case "PURPUR":
            {
                using var json = await GetJsonAsync("https://api.purpurmc.org/v2/purpur/", cancellationToken);
                return json.RootElement.GetProperty("versions").EnumerateArray()
                    .Select(v => v.GetString() ?? "").Where(v => v.Length > 0).Reverse().ToArray();
            }
            case "FABRIC":
            {
                using var json = await GetJsonAsync("https://meta.fabricmc.net/v2/versions/game", cancellationToken);
                return json.RootElement.EnumerateArray()
                    .Select(v => v.TryGetProperty("version", out var version) ? version.GetString() ?? "" : "")
                    .Where(v => v.Length > 0).ToArray();
            }
            case "FORGE":
            {
                var xml = await Http.GetStringAsync("https://maven.minecraftforge.net/net/minecraftforge/forge/maven-metadata.xml", cancellationToken);
                var versions = XDocument.Parse(xml).Descendants("version").Select(x => x.Value.Trim());
                return versions.Select(v => v.Split('-')[0])
                    .Where(v => Regex.IsMatch(v, @"^\d+(?:\.\d+)+$"))
                    .Distinct(StringComparer.OrdinalIgnoreCase).Reverse().ToArray();
            }
            default:
                throw new ArgumentException("Choose Vanilla, Paper, Purpur, Fabric or Forge.");
        }
    }

    private static async Task<JsonDocument> GetJsonAsync(string url, CancellationToken cancellationToken)
    {
        using var response = await Http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, cancellationToken);
        response.EnsureSuccessStatusCode();
        if (response.RequestMessage?.RequestUri?.Scheme != Uri.UriSchemeHttps)
            throw new InvalidOperationException("Provider redirected the request to a non-HTTPS URL.");
        await using var stream = await response.Content.ReadAsStreamAsync(cancellationToken);
        return await JsonDocument.ParseAsync(stream, cancellationToken: cancellationToken);
    }

    private static void CollectVersionStrings(JsonElement element, List<string> values)
    {
        if (element.ValueKind == JsonValueKind.String)
        {
            var text = element.GetString() ?? "";
            if (Regex.IsMatch(text, @"^\d+\.\d+(?:\.\d+)?(?:[-+][A-Za-z0-9.-]+)?$"))
                values.Add(text);
            return;
        }
        if (element.ValueKind == JsonValueKind.Array)
        {
            foreach (var item in element.EnumerateArray()) CollectVersionStrings(item, values);
            return;
        }
        if (element.ValueKind == JsonValueKind.Object)
        {
            foreach (var property in element.EnumerateObject())
                CollectVersionStrings(property.Value, values);
        }
    }
}
