namespace RustMcHost.Windows.Services;

public sealed class FileManagerService
{
    public IReadOnlyList<FileSystemInfo> List(string root, string directory)
    {
        var safe = Resolve(root, directory);
        return new DirectoryInfo(safe).EnumerateFileSystemInfos()
            .Where(item => (item.Attributes & FileAttributes.ReparsePoint) == 0)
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
        return full;
    }

    public void CreateFolder(string root, string directory, string name)
    {
        ValidateName(name);
        Directory.CreateDirectory(Path.Combine(Resolve(root, directory), name));
    }

    public void Delete(string root, string directory, FileSystemInfo entry)
    {
        var parent = Resolve(root, directory);
        var path = Resolve(root, Path.Combine(parent, entry.Name));
        var attributes = File.GetAttributes(path);
        if ((attributes & FileAttributes.ReparsePoint) != 0)
            throw new InvalidOperationException("Links and reparse points cannot be deleted from the file manager.");
        if ((attributes & FileAttributes.Directory) != 0) Directory.Delete(path, true);
        else File.Delete(path);
    }

    public void ValidateName(string name)
    {
        if (string.IsNullOrWhiteSpace(name) || name is "." or ".." || name.Length > 180 ||
            name.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0 ||
            name.StartsWith(".fm-tmp-", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("Enter a valid file or folder name.");
    }
}
