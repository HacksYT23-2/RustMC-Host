using System.IO.Compression;

namespace RustMcHost.Windows.Services;

public sealed class WorldArchiveService(ProfileStore store)
{
    private const int MaxEntries = 100_000;
    private const long MaxExpandedBytes = 4L * 1024 * 1024 * 1024;

    public string Export(ServerProfile profile, string worldName, string destinationPath)
    {
        ValidateWorldName(worldName);
        var root = store.GetServerDirectory(profile);
        var world = SafeWorldPath(root, worldName);
        if (!Directory.Exists(world) || !File.Exists(Path.Combine(world, "level.dat")))
            throw new InvalidOperationException("The selected folder is not a Minecraft world (level.dat is missing).");
        var destination = Path.GetFullPath(destinationPath);
        Directory.CreateDirectory(Path.GetDirectoryName(destination)!);
        var partial = destination + ".part";
        try
        {
            long total = 0;
            var count = 0;
            using (var file = new FileStream(partial, FileMode.Create, FileAccess.Write, FileShare.None))
            using (var archive = new ZipArchive(file, ZipArchiveMode.Create))
            {
                foreach (var path in EnumerateSafe(world))
                {
                    if (++count > MaxEntries) throw new InvalidOperationException("World contains too many filesystem entries to export.");
                    var attributes = File.GetAttributes(path);
                    var relative = Path.GetRelativePath(world, path).Replace('\\', '/');
                    if ((attributes & FileAttributes.Directory) != 0)
                    {
                        archive.CreateEntry(relative.TrimEnd('/') + "/");
                        continue;
                    }

                    var info = new FileInfo(path);
                    total += info.Length;
                    if (total > MaxExpandedBytes) throw new InvalidOperationException("World export exceeds the 4 GB safety limit.");
                    archive.CreateEntryFromFile(path, relative, CompressionLevel.Optimal);
                }
            }
            File.Move(partial, destination, true);
            return destination;
        }
        catch
        {
            try { if (File.Exists(partial)) File.Delete(partial); } catch { }
            throw;
        }
    }

    public string Import(ServerProfile profile, string archivePath, string worldName)
    {
        ValidateWorldName(worldName);
        var root = store.GetServerDirectory(profile);
        var destination = SafeWorldPath(root, worldName);
        if (Directory.Exists(destination) || File.Exists(destination))
            throw new InvalidOperationException("A world with that name already exists.");

        var staging = Path.Combine(root, ".world-import-staging-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(staging);
        try
        {
            using (var archive = ZipFile.OpenRead(archivePath))
            {
                if (archive.Entries.Count > MaxEntries) throw new InvalidOperationException("World ZIP contains too many entries.");
                long expanded = 0;
                foreach (var entry in archive.Entries)
                {
                    var relative = entry.FullName.Replace('\\', '/').TrimEnd('/');
                    if (string.IsNullOrWhiteSpace(relative) || relative.StartsWith('/') || relative.Contains(':') ||
                        relative.Contains('\0') || relative.Split('/').Any(part => part is "." or ".." or ""))
                        throw new InvalidOperationException("Unsafe world ZIP path: " + entry.FullName);
                    var target = SafeArchiveTarget(staging, relative);
                    if (entry.FullName.EndsWith('/'))
                    {
                        Directory.CreateDirectory(target);
                        continue;
                    }

                    Directory.CreateDirectory(Path.GetDirectoryName(target)!);
                    using var input = entry.Open();
                    using var output = new FileStream(target, FileMode.CreateNew, FileAccess.Write, FileShare.None);
                    var buffer = new byte[64 * 1024];
                    while (true)
                    {
                        var read = input.Read(buffer, 0, buffer.Length);
                        if (read <= 0) break;
                        expanded += read;
                        if (expanded > MaxExpandedBytes)
                            throw new InvalidOperationException("Expanded world exceeds the 4 GB safety limit.");
                        output.Write(buffer, 0, read);
                    }
                }
            }

            var levelFiles = Directory.EnumerateFiles(staging, "level.dat", SearchOption.AllDirectories).Take(2).ToArray();
            if (levelFiles.Length == 0) throw new InvalidOperationException("World ZIP does not contain level.dat.");
            if (levelFiles.Length > 1) throw new InvalidOperationException("World ZIP contains more than one world. Export a single world at a time.");
            var sourceWorld = Path.GetDirectoryName(levelFiles[0])!;
            Directory.Move(sourceWorld, destination);
            return worldName;
        }
        finally
        {
            try { if (Directory.Exists(staging)) Directory.Delete(staging, true); } catch { }
        }
    }

    private static IEnumerable<string> EnumerateSafe(string root)
    {
        var pending = new Stack<string>();
        pending.Push(root);
        while (pending.Count > 0)
        {
            var directory = pending.Pop();
            foreach (var path in Directory.EnumerateFileSystemEntries(directory))
            {
                var attributes = File.GetAttributes(path);
                if ((attributes & FileAttributes.ReparsePoint) != 0) continue;
                yield return path;
                if ((attributes & FileAttributes.Directory) != 0) pending.Push(path);
            }
        }
    }

    private static string SafeWorldPath(string root, string name)
    {
        var fullRoot = Path.GetFullPath(root);
        var target = Path.GetFullPath(Path.Combine(fullRoot, name));
        if (!string.Equals(Path.GetDirectoryName(target), fullRoot, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("World path is outside the active server directory.");
        return target;
    }

    private static string SafeArchiveTarget(string root, string relativePath)
    {
        var fullRoot = Path.GetFullPath(root);
        var target = Path.GetFullPath(Path.Combine(fullRoot, relativePath.Replace('/', Path.DirectorySeparatorChar)));
        var prefix = fullRoot.TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar;
        if (!target.StartsWith(prefix, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("World ZIP entry escapes the staging directory.");
        return target;
    }

    private static void ValidateWorldName(string name)
    {
        if (!System.Text.RegularExpressions.Regex.IsMatch(name, @"^[A-Za-z0-9._-]{1,48}$") || name is "." or "..")
            throw new InvalidOperationException("World folder names may use letters, numbers, dots, underscores and hyphens.");
    }
}
