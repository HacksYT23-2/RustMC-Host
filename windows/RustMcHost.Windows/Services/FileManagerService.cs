using System.IO.Compression;
using System.Text;

namespace RustMcHost.Windows.Services;

public sealed class FileManagerService
{
    private const long MaxImportBytes = 1024L * 1024 * 1024;
    private const long MaxTextBytes = 1024L * 1024;
    private const long MaxUnzipBytes = 4L * 1024 * 1024 * 1024;
    private const int MaxUnzipEntries = 100_000;

    public IReadOnlyList<FileSystemInfo> List(string root, string directory)
    {
        var safe = Resolve(root, directory);
        RequireDirectory(safe);
        return new DirectoryInfo(safe).EnumerateFileSystemInfos()
            .Where(item => (item.Attributes & FileAttributes.ReparsePoint) == 0)
            .Where(item => !item.Name.StartsWith(".fm-tmp-", StringComparison.OrdinalIgnoreCase))
            .OrderBy(item => item is not DirectoryInfo)
            .ThenBy(item => item.Name, StringComparer.OrdinalIgnoreCase).ToArray();
    }

    public string Resolve(string root, string path)
    {
        var fullRoot = Path.GetFullPath(root);
        var full = Path.GetFullPath(path);
        var prefix = fullRoot.TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar;
        if (!full.Equals(fullRoot, StringComparison.OrdinalIgnoreCase) &&
            !full.StartsWith(prefix, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("That path is outside the active server directory.");
        EnsureNoReparsePoints(fullRoot, full);
        return full;
    }

    public void CreateFolder(string root, string directory, string name)
    {
        ValidateName(name);
        var parent = Resolve(root, directory);
        RequireDirectory(parent);
        var destination = Resolve(root, Path.Combine(parent, name));
        EnsureNotExists(destination);
        Directory.CreateDirectory(destination);
    }

    public void CreateFile(string root, string directory, string name)
    {
        ValidateName(name);
        var parent = Resolve(root, directory);
        RequireDirectory(parent);
        var destination = Resolve(root, Path.Combine(parent, name));
        EnsureNotExists(destination);
        using var stream = new FileStream(destination, FileMode.CreateNew, FileAccess.Write, FileShare.None);
    }

    public string Rename(string root, string directory, FileSystemInfo entry, string newName)
    {
        ValidateName(newName);
        var parent = Resolve(root, directory);
        var source = Resolve(root, Path.Combine(parent, entry.Name));
        EnsureExistingEntry(source);
        var destination = Resolve(root, Path.Combine(parent, newName));
        EnsureNotExists(destination);
        if (Directory.Exists(source)) Directory.Move(source, destination);
        else File.Move(source, destination);
        return destination;
    }

    public string Duplicate(string root, string directory, FileSystemInfo entry)
    {
        var parent = Resolve(root, directory);
        var source = Resolve(root, Path.Combine(parent, entry.Name));
        EnsureExistingEntry(source);
        var destination = GetFreePath(parent, Path.GetFileName(source), Directory.Exists(source));
        try
        {
            CopyTree(source, destination);
            return destination;
        }
        catch
        {
            try { if (Directory.Exists(destination)) Directory.Delete(destination, true); else if (File.Exists(destination)) File.Delete(destination); } catch { }
            throw;
        }
    }

    public string ImportFile(string root, string directory, string sourcePath)
    {
        var parent = Resolve(root, directory);
        RequireDirectory(parent);
        var source = Path.GetFullPath(sourcePath);
        if (!File.Exists(source)) throw new FileNotFoundException("The selected import file does not exist.", source);
        if (new FileInfo(source).Length > MaxImportBytes)
            throw new InvalidOperationException("Import files are limited to 1 GiB.");
        var name = Path.GetFileName(source);
        ValidateName(name);
        var destination = GetFreePath(parent, name, false);
        File.Copy(source, destination, false);
        return destination;
    }

    public void ExportFile(string root, string directory, FileInfo entry, string destinationPath)
    {
        var parent = Resolve(root, directory);
        var source = Resolve(root, Path.Combine(parent, entry.Name));
        EnsureExistingEntry(source);
        if (Directory.Exists(source)) throw new InvalidOperationException("Export one file at a time.");
        var destination = Path.GetFullPath(destinationPath);
        Directory.CreateDirectory(Path.GetDirectoryName(destination)!);
        File.Copy(source, destination, true);
    }

    public string? ReadText(string root, string path)
    {
        var safe = Resolve(root, path);
        EnsureExistingEntry(safe);
        if (Directory.Exists(safe)) throw new InvalidOperationException("Select a file, not a folder.");
        var info = new FileInfo(safe);
        if (info.Length > MaxTextBytes) return null;
        try { return new UTF8Encoding(false, true).GetString(File.ReadAllBytes(safe)); }
        catch (DecoderFallbackException) { return null; }
    }

    public void WriteText(string root, string path, string contents)
    {
        var safe = Resolve(root, path);
        EnsureExistingEntry(safe);
        if (Directory.Exists(safe)) throw new InvalidOperationException("Select a file, not a folder.");
        var bytes = new UTF8Encoding(false).GetBytes(contents);
        if (bytes.LongLength > MaxTextBytes) throw new InvalidOperationException("Edited text files are limited to 1 MiB.");
        var temporary = Path.Combine(Path.GetDirectoryName(safe)!, ".fm-tmp-" + Guid.NewGuid().ToString("N"));
        try
        {
            File.WriteAllBytes(temporary, bytes);
            File.Move(temporary, safe, true);
        }
        finally { try { if (File.Exists(temporary)) File.Delete(temporary); } catch { } }
    }

    public string Unzip(string root, string directory, FileInfo archiveFile)
    {
        var parent = Resolve(root, directory);
        RequireDirectory(parent);
        var archivePath = Resolve(root, Path.Combine(parent, archiveFile.Name));
        EnsureExistingEntry(archivePath);
        if (Directory.Exists(archivePath)) throw new InvalidOperationException("Select a ZIP file.");
        var name = Path.GetFileNameWithoutExtension(archivePath);
        ValidateName(name);
        var destination = GetFreePath(parent, name, true);
        var staging = Path.Combine(parent, ".fm-tmp-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(staging);
        try
        {
            using (var archive = ZipFile.OpenRead(archivePath))
            {
                if (archive.Entries.Count > MaxUnzipEntries)
                    throw new InvalidOperationException("ZIP contains too many entries.");
                long total = 0;
                foreach (var entry in archive.Entries)
                {
                    var relative = entry.FullName.Replace('\\', '/').TrimEnd('/');
                    if (string.IsNullOrWhiteSpace(relative) || relative.StartsWith('/') ||
                        relative.Contains(':') || relative.Contains('\0') ||
                        relative.Split('/').Any(part => part is "." or ".." or ""))
                        throw new InvalidOperationException("Unsafe ZIP entry: " + entry.FullName);
                    var unixType = (entry.ExternalAttributes >> 16) & 0xF000;
                    if (unixType == 0xA000)
                        throw new InvalidOperationException("ZIP symlink entries are not accepted.");
                    var target = SafeArchivePath(staging, relative);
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
                        total += read;
                        if (total > MaxUnzipBytes)
                            throw new InvalidOperationException("ZIP expanded size exceeds the 4 GiB safety limit.");
                        output.Write(buffer, 0, read);
                    }
                }
            }
            Directory.Move(staging, destination);
            return destination;
        }
        finally
        {
            try { if (Directory.Exists(staging)) Directory.Delete(staging, true); } catch { }
        }
    }

    public void Delete(string root, string directory, FileSystemInfo entry)
    {
        var parent = Resolve(root, directory);
        var path = Resolve(root, Path.Combine(parent, entry.Name));
        EnsureExistingEntry(path);
        DeleteTree(path);
    }

    public void ValidateName(string name)
    {
        if (string.IsNullOrWhiteSpace(name) || name is "." or ".." || name.Length > 180 ||
            name.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0 ||
            name.StartsWith(".fm-tmp-", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("Enter a valid file or folder name.");
    }

    private static void EnsureNoReparsePoints(string root, string path)
    {
        var current = path;
        while (!string.IsNullOrWhiteSpace(current) &&
               (current.Equals(root, StringComparison.OrdinalIgnoreCase) ||
                current.StartsWith(root.TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase)))
        {
            if (File.Exists(current) || Directory.Exists(current))
            {
                var attributes = File.GetAttributes(current);
                if ((attributes & FileAttributes.ReparsePoint) != 0)
                    throw new InvalidOperationException("Links and reparse points are not followed by the file manager.");
            }
            if (current.Equals(root, StringComparison.OrdinalIgnoreCase)) break;
            current = Path.GetDirectoryName(current)!;
        }
    }

    private static void EnsureExistingEntry(string path)
    {
        if (!File.Exists(path) && !Directory.Exists(path))
            throw new FileNotFoundException("The selected entry no longer exists.", path);
        if ((File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0)
            throw new InvalidOperationException("Links and reparse points cannot be modified.");
    }

    private static void EnsureNotExists(string path)
    {
        if (File.Exists(path) || Directory.Exists(path))
            throw new IOException("An entry with that name already exists.");
    }

    private static void RequireDirectory(string path)
    {
        if (!Directory.Exists(path)) throw new DirectoryNotFoundException(path);
        if ((File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0)
            throw new InvalidOperationException("Links and reparse points cannot be accessed.");
    }

    private string GetFreePath(string directory, string name, bool isDirectory)
    {
        var dot = isDirectory ? -1 : name.LastIndexOf('.');
        var stem = dot > 0 ? name[..dot] : name;
        var extension = dot > 0 ? name[dot..] : "";
        var candidate = Path.Combine(directory, name);
        var number = 2;
        while (File.Exists(candidate) || Directory.Exists(candidate))
        {
            candidate = Path.Combine(directory, stem + " (" + number++ + ")" + extension);
        }
        return candidate;
    }

    private static void CopyTree(string source, string destination)
    {
        var attributes = File.GetAttributes(source);
        if ((attributes & FileAttributes.ReparsePoint) != 0)
            throw new InvalidOperationException("Links and reparse points are not copied.");
        if ((attributes & FileAttributes.Directory) == 0)
        {
            File.Copy(source, destination, false);
            return;
        }

        Directory.CreateDirectory(destination);
        foreach (var child in Directory.EnumerateFileSystemEntries(source))
        {
            var name = Path.GetFileName(child);
            var childAttributes = File.GetAttributes(child);
            if ((childAttributes & FileAttributes.ReparsePoint) != 0) continue;
            CopyTree(child, Path.Combine(destination, name));
        }
    }

    private static void DeleteTree(string path)
    {
        var attributes = File.GetAttributes(path);
        if ((attributes & FileAttributes.ReparsePoint) != 0)
            throw new InvalidOperationException("Links and reparse points cannot be deleted.");
        if ((attributes & FileAttributes.Directory) == 0)
        {
            File.Delete(path);
            return;
        }

        foreach (var child in Directory.EnumerateFileSystemEntries(path))
        {
            var childAttributes = File.GetAttributes(child);
            if ((childAttributes & FileAttributes.ReparsePoint) != 0)
            {
                if ((childAttributes & FileAttributes.Directory) != 0) Directory.Delete(child, false);
                else File.Delete(child);
            }
            else DeleteTree(child);
        }
        Directory.Delete(path, false);
    }

    private static string SafeArchivePath(string root, string relative)
    {
        var fullRoot = Path.GetFullPath(root);
        var target = Path.GetFullPath(Path.Combine(fullRoot, relative.Replace('/', Path.DirectorySeparatorChar)));
        var prefix = fullRoot.TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar;
        if (!target.StartsWith(prefix, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("ZIP entry escapes the extraction folder.");
        return target;
    }
}
