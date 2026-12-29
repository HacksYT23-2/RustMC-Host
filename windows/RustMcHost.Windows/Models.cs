using System.Text.Json.Serialization;

namespace RustMcHost.Windows;

public sealed class ServerProfile
{
    public string Id { get; set; } = "default";
    public string Name { get; set; } = "RustMC Server";
    public string MinecraftVersion { get; set; } = "1.21.4";
    public string Software { get; set; } = "VANILLA";
    public string ForgeBuild { get; set; } = "";
    public string FabricLoaderVersion { get; set; } = "";
    public string JavaPath { get; set; } = "";
    public int JavaMajor { get; set; } = 21;
    public string InitialHeap { get; set; } = "512M";
    public string MaximumHeap { get; set; } = "2G";
    public string JvmFlags { get; set; } = "-XX:+UseG1GC";
    public int Port { get; set; } = 25565;
    public string GameMode { get; set; } = "survival";
    public string Difficulty { get; set; } = "normal";
    public int MaxPlayers { get; set; } = 20;
    public int ViewDistance { get; set; } = 10;
    public int SimulationDistance { get; set; } = 10;
    public bool OnlineMode { get; set; } = true;
    public bool Pvp { get; set; } = true;
    public bool CommandBlocks { get; set; }
    public bool EulaAccepted { get; set; }
    public bool AutoRestart { get; set; }
    public bool AutoStartOnLaunch { get; set; }
    public string LevelName { get; set; } = "world";
    public DateTime CreatedUtc { get; set; } = DateTime.UtcNow;

    [JsonIgnore]
    public string DisplaySoftware => Software switch
    {
        "VANILLA" => "Vanilla",
        "PAPER" => "Paper",
        "PURPUR" => "Purpur",
        "FABRIC" => "Fabric",
        "FORGE" => "Forge",
        "CUSTOM" => "Custom JAR",
        _ => Software
    };
}

public sealed record JavaRuntime(int Major, string Version, string JavaPath, string Source);

public sealed record ModrinthProject(
    string Id,
    string Slug,
    string Title,
    string Description,
    string ProjectType,
    long Downloads);

public sealed record ModrinthFile(
    string VersionId,
    string VersionNumber,
    string FileName,
    string DownloadUrl,
    string Sha1,
    long Size,
    IReadOnlyList<string> GameVersions,
    IReadOnlyList<string> Loaders);

public sealed record ServerLogEntry(DateTime Timestamp, string Text);
