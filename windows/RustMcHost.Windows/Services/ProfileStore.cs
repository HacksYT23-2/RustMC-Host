using System.Text.Json;

namespace RustMcHost.Windows.Services;

public sealed class ProfileStore
{
    private static readonly JsonSerializerOptions JsonOptions = new() { WriteIndented = true };
    public string RootPath { get; } = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "RustMC Host");
    public string ServersPath => Path.Combine(RootPath, "Servers");
    public string RuntimesPath => Path.Combine(RootPath, "Runtimes");
    public string BackupsPath => Path.Combine(RootPath, "Backups");
    private string ProfilesFile => Path.Combine(RootPath, "profiles.json");
    private string ActiveFile => Path.Combine(RootPath, "active-profile.txt");

    public ProfileStore()
    {
        Directory.CreateDirectory(RootPath);
        Directory.CreateDirectory(ServersPath);
        Directory.CreateDirectory(RuntimesPath);
        Directory.CreateDirectory(BackupsPath);
    }

    public List<ServerProfile> Load()
    {
        try
        {
            if (File.Exists(ProfilesFile))
            {
                var loaded = JsonSerializer.Deserialize<List<ServerProfile>>(File.ReadAllText(ProfilesFile), JsonOptions) ?? [];
                var valid = loaded.Where(p => IsValidId(p.Id)).GroupBy(p => p.Id, StringComparer.OrdinalIgnoreCase)
                    .Select(g => g.First()).ToList();
                if (valid.Count > 0)
                {
                    if (valid.All(p => p.Id != "default")) valid.Insert(0, new ServerProfile());
                    Save(valid);
                    return valid;
                }
            }
        }
        catch (JsonException)
        {
            var corrupt = ProfilesFile + ".corrupt-" + DateTime.UtcNow.ToString("yyyyMMdd-HHmmss");
            File.Move(ProfilesFile, corrupt, true);
        }

        var created = new List<ServerProfile> { new() };
        Save(created);
        return created;
    }

    public void Save(IEnumerable<ServerProfile> profiles)
    {
        var list = profiles.ToList();
        foreach (var profile in list)
        {
            if (!IsValidId(profile.Id)) throw new InvalidOperationException("Profile ID is invalid.");
            Directory.CreateDirectory(GetServerDirectory(profile));
        }
        var temporary = ProfilesFile + ".tmp";
        File.WriteAllText(temporary, JsonSerializer.Serialize(list, JsonOptions));
        File.Move(temporary, ProfilesFile, true);
    }

    public string GetActiveId()
    {
        try
        {
            var id = File.Exists(ActiveFile) ? File.ReadAllText(ActiveFile).Trim() : "default";
            return IsValidId(id) ? id : "default";
        }
        catch { return "default"; }
    }

    public void SetActive(string id)
    {
        if (!IsValidId(id)) throw new ArgumentException("Invalid profile ID.", nameof(id));
        File.WriteAllText(ActiveFile, id);
    }

    public string GetServerDirectory(ServerProfile profile)
    {
        if (!IsValidId(profile.Id)) throw new InvalidOperationException("Invalid profile ID.");
        var result = Path.GetFullPath(Path.Combine(ServersPath, profile.Id));
        var prefix = Path.GetFullPath(ServersPath) + Path.DirectorySeparatorChar;
        if (!result.StartsWith(prefix, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("Profile folder escapes the server data directory.");
        Directory.CreateDirectory(result);
        return result;
    }

    public string GetBackupDirectory(ServerProfile profile)
    {
        if (!IsValidId(profile.Id)) throw new InvalidOperationException("Invalid profile ID.");
        var result = Path.Combine(BackupsPath, profile.Id);
        Directory.CreateDirectory(result);
        return result;
    }

    public static bool IsValidId(string? id) =>
        !string.IsNullOrWhiteSpace(id) && id.Length <= 32 &&
        id.All(c => char.IsAsciiLetterLower(c) || char.IsAsciiDigit(c) || c is '_' or '-');

    public static string ServerDirectoryFor(ServerProfile profile) =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "RustMC Host", "Servers", profile.Id);
}
