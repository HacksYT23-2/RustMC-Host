using System.IO.Compression;
using System.Text;

namespace RustMcHost.Windows.Services;

public sealed class BackupService(ProfileStore store)
{
    private const long MaxExpandedBytes = 4L * 1024 * 1024 * 1024;
    private const int MaxEntries = 100_000;

    public string CreateBackup(ServerProfile profile)
    {
        var source = store.GetServerDirectory(profile);
        var folder = store.GetBackupDirectory(profile);
        var stamp = DateTime.UtcNow.ToString("yyyyMMdd-HHmmss");
        var output = Path.Combine(folder, profile.Id + "-" + stamp + ".zip");
        var partial = output + ".part";
        try
        {
            using (var file = new FileStream(partial, FileMode.CreateNew, FileAccess.ReadWrite, FileShare.None))
            using (var archive = new ZipArchive(file, ZipArchiveMode.Create))
            {
                foreach (var path in Directory.EnumerateFileSystemEntries(source, "*", SearchOption.AllDirectories))
                {
                    var info = File.GetAttributes(path);
                    if ((info & FileAttributes.ReparsePoint) != 0) continue;
                    var relative = Path.GetRelativePath(source, path).Replace('\\', '/');
                    var segments = relative.Split('/');
                    if (segments.Any(s => s is "logs" or "crash-reports" or "backups" or "cache" || s.StartsWith(".restore-staging-", StringComparison.OrdinalIgnoreCase)))
                        continue;
                    if (Path.GetFileName(path).EndsWith(".log", StringComparison.OrdinalIgnoreCase) ||
                        Path.GetFileName(path).EndsWith(".part", StringComparison.OrdinalIgnoreCase))
                        continue;
                    if ((info & FileAttributes.Directory) != 0)
                    {
                        archive.CreateEntry(relative.TrimEnd('/') + "/");
                        continue;
                    }
                    archive.CreateEntryFromFile(path, relative, CompressionLevel.Optimal);
                }
                var meta = archive.CreateEntry("rustmc-backup.properties");
                using var writer = new StreamWriter(meta.Open(), new UTF8Encoding(false));
                writer.Write($"profile={profile.Id}\ncreated={stamp}\nformat=rustmc-backup-v1\n");
            }
            File.Move(partial, output, true);
            return output;
        }
        catch
        {
            try { if (File.Exists(partial)) File.Delete(partial); } catch { }
            throw;
        }
    }

    public IReadOnlyList<FileInfo> ListBackups(ServerProfile profile) =>
        new DirectoryInfo(store.GetBackupDirectory(profile)).GetFiles("*.zip")
            .OrderByDescending(f => f.LastWriteTimeUtc).ToArray();

    public void RestoreBackup(ServerProfile profile, string archivePath)
    {
        if (!File.Exists(archivePath) || !Path.GetExtension(archivePath).Equals(".zip", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("Select a valid RustMC backup ZIP.");

        var target = store.GetServerDirectory(profile);
        var parent = Path.GetDirectoryName(target)!;
        var stage = Path.Combine(parent, "." + profile.Id + "-restore-" + Guid.NewGuid().ToString("N"));
        var displaced = Path.Combine(parent, "." + profile.Id + "-before-restore-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(stage);
        try
        {
            using (var zipFile = ZipFile.OpenRead(archivePath))
            {
                if (zipFile.Entries.Count > MaxEntries)
                    throw new InvalidOperationException("Backup contains too many ZIP entries.");
                long expanded = 0;
                var foundMetadata = false;
                foreach (var entry in zipFile.Entries)
                {
                    var name = entry.FullName.Replace('\\', '/');
                    if (name.StartsWith('/') || name.Contains(':') || name.Contains('\0') ||
                        name.Split('/').Any(p => p == ".."))
                        throw new InvalidOperationException("Unsafe path in backup: " + name);

                    if (name == "rustmc-backup.properties")
                    {
                        using var reader = new StreamReader(entry.Open());
                        var metadata = reader.ReadToEnd();
                        if (!metadata.Contains("format=rustmc-backup-v1", StringComparison.Ordinal))
                            throw new InvalidOperationException("This ZIP is not a RustMC Host backup.");
                        foundMetadata = true;
                        continue;
                    }

                    var destination = Path.GetFullPath(Path.Combine(stage, name.Replace('/', Path.DirectorySeparatorChar)));
                    var root = Path.GetFullPath(stage) + Path.DirectorySeparatorChar;
                    if (!destination.StartsWith(root, StringComparison.OrdinalIgnoreCase) && destination != Path.GetFullPath(stage))
                        throw new InvalidOperationException("Backup entry escapes the restore folder.");

                    if (name.EndsWith('/'))
                    {
                        Directory.CreateDirectory(destination);
                        continue;
                    }
                    Directory.CreateDirectory(Path.GetDirectoryName(destination)!);
                    using var input = entry.Open();
                    using var output = new FileStream(destination, FileMode.CreateNew, FileAccess.Write, FileShare.None);
                    var buffer = new byte[64 * 1024];
                    int read;
                    while ((read = input.Read(buffer, 0, buffer.Length)) > 0)
                    {
                        expanded += read;
                        if (expanded > MaxExpandedBytes)
                            throw new InvalidOperationException("Backup exceeds the 4 GiB expanded-size safety limit.");
                        output.Write(buffer, 0, read);
                    }
                }
                if (!foundMetadata) throw new InvalidOperationException("This ZIP is missing RustMC Host backup metadata.");
            }

            if (Directory.Exists(target)) Directory.Move(target, displaced);
            try
            {
                Directory.Move(stage, target);
            }
            catch
            {
                if (Directory.Exists(displaced) && !Directory.Exists(target)) Directory.Move(displaced, target);
                throw;
            }
            if (Directory.Exists(displaced)) Directory.Delete(displaced, true);
        }
        finally
        {
            if (Directory.Exists(stage)) Directory.Delete(stage, true);
        }
    }
}
