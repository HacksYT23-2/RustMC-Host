using Microsoft.Win32;
using RustMcHost.Windows.Services;
using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;

namespace RustMcHost.Windows;

public partial class MainWindow : Window
{
    private readonly ProfileStore _store = new();
    private readonly ServerProcessManager _processes;
    private readonly ServerSoftwareInstaller _softwareInstaller = new();
    private readonly MinecraftCatalogService _catalog = new();
    private readonly BackupService _backups;
    private readonly WorldArchiveService _worldArchives;
    private readonly FileManagerService _fileManager = new();
    private readonly ModrinthService _modrinth = new();
    private readonly ModrinthModpackInstaller _modpackInstaller = new();
    private List<ServerProfile> _profiles;
    private ServerProfile _active;
    private string _page = "Dashboard";
    private string _currentDirectory = "";
    private TextBox? _consoleBox;
    private TextBox? _commandBox;
    private ListBox? _fileList;
    private ListBox? _worldList;
    private ListBox? _backupList;
    private ListBox? _modrinthList;
    private IReadOnlyList<ModrinthProject> _foundProjects = [];
    private readonly Dictionary<string, string> _statuses = new(StringComparer.OrdinalIgnoreCase);

    private static readonly Brush CardBrush = new SolidColorBrush(Color.FromRgb(23, 28, 39));
    private static readonly Brush CardBorder = new SolidColorBrush(Color.FromRgb(43, 53, 71));
    private static readonly Brush AccentBrush = new SolidColorBrush(Color.FromRgb(221, 70, 82));
    private static readonly Brush MutedBrush = new SolidColorBrush(Color.FromRgb(170, 180, 196));
    private static readonly Brush InputBrush = new SolidColorBrush(Color.FromRgb(17, 23, 34));

    public MainWindow()
    {
        InitializeComponent();
        _profiles = _store.Load();
        _active = _profiles.FirstOrDefault(p => p.Id == _store.GetActiveId()) ?? _profiles[0];
        _store.SetActive(_active.Id);
        _backups = new BackupService(_store);
        _worldArchives = new WorldArchiveService(_store);
        _processes = new ServerProcessManager(_store);
        _processes.OutputReceived += OnServerOutput;
        _processes.StatusChanged += OnStatusChanged;
        UpdateChrome();
        Navigate("Dashboard");
        Loaded += async (_, _) =>
        {
            if (_active.AutoStartOnLaunch)
                await StartServerAsync();
        };
    }

    private void Navigate_Click(object sender, RoutedEventArgs e)
    {
        if (sender is Button { Tag: string destination }) Navigate(destination);
    }

    private void Navigate(string destination)
    {
        _page = destination;
        PageHost.Content = destination switch
        {
            "Dashboard" => BuildDashboard(),
            "Servers" => BuildServers(),
            "Software" => BuildSoftware(),
            "Java" => BuildJava(),
            "Console" => BuildConsole(),
            "Files" => BuildFiles(),
            "Worlds" => BuildWorlds(),
            "Backups" => BuildBackups(),
            "Modrinth" => BuildModrinth(),
            "Players" => BuildPlayers(),
            "Settings" => BuildSettings(),
            _ => BuildDashboard()
        };
        PageTitle.Text = destination switch
        {
            "Servers" => "Server profiles",
            "Software" => "Server software",
            "Java" => "Java runtimes",
            "Console" => "Live console",
            "Files" => "File manager",
            "Worlds" => "World manager",
            "Backups" => "Backups & restore",
            "Modrinth" => "Mods & plugins",
            "Players" => "Player tools",
            "Settings" => "Profile settings",
            _ => "Dashboard"
        };
        PageSubtitle.Text = destination switch
        {
            "Servers" => "Manage isolated Minecraft server profiles",
            "Software" => "Install official and community server software",
            "Java" => "Find or install the Java runtime your server needs",
            "Console" => "Read server output and send commands",
            "Files" => "Browse the active profile without leaving the app",
            "Worlds" => "Switch, inspect and manage world folders",
            "Backups" => "Create portable backups and restore safely",
            "Modrinth" => "Find compatible mods, plugins, modpacks and packs",
            "Players" => "Run common moderation and whitelist commands",
            "Settings" => "Tune server properties, JVM memory and safety options",
            _ => "Your Minecraft server workspace"
        };
        UpdateChrome();
    }

    private StackPanel Page(string heading, string description)
    {
        var body = new StackPanel { Margin = new Thickness(28, 24, 28, 28) };
        body.Children.Add(Text(heading, 25, Brushes.White, true));
        body.Children.Add(Text(description, 12, MutedBrush));
        return body;
    }

    private Border Card(string title, UIElement content, string? subtitle = null)
    {
        var stack = new StackPanel();
        stack.Children.Add(Text(title, 15, Brushes.White, true));
        if (!string.IsNullOrWhiteSpace(subtitle))
            stack.Children.Add(Text(subtitle, 11, MutedBrush, false, new Thickness(0, 4, 0, 12)));
        stack.Children.Add(content);
        return new Border
        {
            Background = CardBrush,
            BorderBrush = CardBorder,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(18),
            Padding = new Thickness(18),
            Margin = new Thickness(0, 14, 0, 0),
            Child = stack
        };
    }

    private static TextBlock Text(string value, double size, Brush color, bool bold = false, Thickness? margin = null)
    {
        return new TextBlock
        {
            Text = value,
            FontSize = size,
            Foreground = color,
            FontWeight = bold ? FontWeights.SemiBold : FontWeights.Normal,
            TextWrapping = TextWrapping.Wrap,
            Margin = margin ?? new Thickness(0, 0, 0, 5)
        };
    }

    private static TextBox Input(string value = "", string? placeholder = null, double width = 240)
    {
        return new TextBox
        {
            Text = value,
            Width = width,
            MinHeight = 34,
            ToolTip = placeholder,
            Background = InputBrush,
            Foreground = Brushes.White,
            BorderBrush = CardBorder,
            Padding = new Thickness(9, 6, 9, 6),
            Margin = new Thickness(0, 0, 9, 9),
            VerticalContentAlignment = VerticalAlignment.Center
        };
    }

    private static ComboBox Combo(IEnumerable<string> values, string selected, double width = 190)
    {
        var combo = new ComboBox
        {
            ItemsSource = values.ToArray(),
            SelectedItem = selected,
            Width = width,
            MinHeight = 34,
            Margin = new Thickness(0, 0, 9, 9),
            Background = new SolidColorBrush(Color.FromRgb(31, 38, 52)),
            Foreground = Brushes.White
        };
        return combo;
    }

    private static Button Action(string title, RoutedEventHandler handler, bool primary = false)
    {
        var button = new Button
        {
            Content = title,
            Background = primary ? AccentBrush : new SolidColorBrush(Color.FromRgb(41, 51, 69)),
            BorderBrush = primary ? AccentBrush : CardBorder,
            Padding = new Thickness(15, 9, 15, 9),
            Margin = new Thickness(0, 0, 8, 8),
            MinHeight = 36
        };
        button.Click += handler;
        return button;
    }

    private static StackPanel Row(params UIElement[] items)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        foreach (var item in items) row.Children.Add(item);
        return row;
    }

    private ScrollViewer Scroll(UIElement content) => new()
    {
        Content = content,
        VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
        HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled
    };

    private UIElement BuildDashboard()
    {
        var root = Page("Your server command deck", "Run Java Edition servers directly on Windows. The Android edition remains unchanged.");
        var status = Status(_active);
        var heroContent = new StackPanel();
        heroContent.Children.Add(Text(_active.Name, 26, Brushes.White, true));
        heroContent.Children.Add(Text(_active.DisplaySoftware + "  ·  Minecraft " + _active.MinecraftVersion + "  ·  Port " + _active.Port, 12, MutedBrush));
        heroContent.Children.Add(Text(status, 12, status == "RUNNING" ? Brushes.LightGreen : new SolidColorBrush(Color.FromRgb(245, 190, 130)), true,
            new Thickness(0, 10, 0, 8)));
        heroContent.Children.Add(Row(
            Action("Start server", async (_, _) => await StartServerAsync(), true),
            Action("Stop server", async (_, _) => await StopServerAsync()),
            Action("Server settings", (_, _) => Navigate("Settings")),
            Action("Open console", (_, _) => Navigate("Console"))));
        root.Children.Add(Card("ACTIVE SERVER", heroContent, "The selected profile's process, Java runtime and world are managed independently."));

        var summary = new Grid { Margin = new Thickness(0, 14, 0, 0) };
        for (var i = 0; i < 3; i++) summary.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        AddStat(summary, 0, "PROFILE", _active.Id);
        AddStat(summary, 1, "JAVA", "Java " + _active.JavaMajor + (JavaRuntimeService.ResolveJava(_active) is { Length: > 0 } ? " · found" : " · not found"));
        AddStat(summary, 2, "DATA FOLDER", _store.GetServerDirectory(_active));
        root.Children.Add(summary);

        root.Children.Add(Card("QUICK ACCESS", Row(
            Action("Server profiles", (_, _) => Navigate("Servers")),
            Action("Download software", (_, _) => Navigate("Software"), true),
            Action("Java runtimes", (_, _) => Navigate("Java")),
            Action("Backups", (_, _) => Navigate("Backups")),
            Action("Mods & plugins", (_, _) => Navigate("Modrinth")))));

        var console = new TextBox
        {
            Text = ReadLogTail(),
            Height = 210,
            IsReadOnly = true,
            AcceptsReturn = true,
            TextWrapping = TextWrapping.NoWrap,
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Auto,
            Background = new SolidColorBrush(Color.FromRgb(8, 12, 19)),
            Foreground = new SolidColorBrush(Color.FromRgb(180, 224, 194)),
            FontFamily = new FontFamily("Cascadia Mono"),
            FontSize = 11,
            Padding = new Thickness(12)
        };
        _consoleBox = console;
        root.Children.Add(Card("LATEST SERVER OUTPUT", console, "Live output is also available in the dedicated console page."));
        return Scroll(root);
    }

    private static void AddStat(Grid grid, int column, string label, string value)
    {
        var stack = new StackPanel();
        stack.Children.Add(Text(label, 9, MutedBrush, true));
        stack.Children.Add(Text(value, 12, Brushes.White, true));
        var border = new Border { Background = CardBrush, BorderBrush = CardBorder, BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(13), Padding = new Thickness(13), Margin = new Thickness(0, 0, 10, 0), Child = stack };
        Grid.SetColumn(border, column);
        grid.Children.Add(border);
    }

    private UIElement BuildServers()
    {
        var root = Page("Profiles, separated cleanly", "Each profile owns its own server files, world, configuration, log and JVM settings.");
        root.Children.Add(Row(
            Action("＋ Create profile", (_, _) => CreateProfile(), true),
            Action("Clone active profile", (_, _) => CloneProfile()),
            Action("Delete active profile", (_, _) => DeleteProfile())));
        foreach (var profile in _profiles.OrderBy(p => p.Id))
        {
            var current = profile;
            var content = new StackPanel();
            content.Children.Add(Text(current.Name, 17, Brushes.White, true));
            content.Children.Add(Text(current.DisplaySoftware + " · Minecraft " + current.MinecraftVersion + " · Java " + current.JavaMajor + " · " + Status(current), 11, MutedBrush));
            content.Children.Add(Text(current.Id == _active.Id ? "CURRENT PROFILE" : "Click Select to make this profile active.", 9,
                current.Id == _active.Id ? new SolidColorBrush(Color.FromRgb(242, 157, 165)) : MutedBrush, true));
            content.Children.Add(Row(Action("Select", (_, _) => SelectProfile(current), current.Id != _active.Id),
                Action("Open folder", (_, _) => OpenFolder(_store.GetServerDirectory(current)))));
            root.Children.Add(Card(current.Id, content));
        }
        return Scroll(root);
    }

    private UIElement BuildSoftware()
    {
        var root = Page("Install server software", "Downloads are fetched from the upstream provider when you install. Existing worlds and configuration files are not deleted.");
        var software = Combo(["VANILLA", "PAPER", "PURPUR", "FABRIC", "FORGE"], _active.Software, 160);
        var version = Input(_active.MinecraftVersion, "Minecraft version", 150);
        var forgeBuild = Input(_active.ForgeBuild.StartsWith(_active.MinecraftVersion + "-", StringComparison.OrdinalIgnoreCase)
            ? _active.ForgeBuild[(_active.MinecraftVersion.Length + 1)..] : _active.ForgeBuild, "Forge build suffix (optional)", 175);
        var versions = new ComboBox { Width = 240, MinHeight = 34, Margin = new Thickness(0, 0, 9, 9), Background = new SolidColorBrush(Color.FromRgb(31, 38, 52)), Foreground = Brushes.White };
        var progress = Text("Choose a provider and version. Load versions to browse the provider catalog.", 11, MutedBrush);
        var controls = new StackPanel();
        controls.Children.Add(Row(Text("Software", 11, MutedBrush), software));
        controls.Children.Add(Row(Text("Minecraft version", 11, MutedBrush), version));
        controls.Children.Add(Row(Text("Available versions", 11, MutedBrush), versions,
            Action("Load catalog", async (_, _) => await RunUiTask(async () =>
            {
                progress.Text = "Loading provider catalog…";
                var loaded = await _catalog.LoadVersionsAsync(software.SelectedItem?.ToString() ?? "VANILLA");
                versions.ItemsSource = loaded;
                if (loaded.Contains(version.Text)) versions.SelectedItem = version.Text;
                progress.Text = "Loaded " + loaded.Count + " published versions.";
            }, progress))));
        controls.Children.Add(Row(Text("Forge build", 11, MutedBrush), forgeBuild));
        versions.SelectionChanged += (_, _) => { if (versions.SelectedItem is string selected) version.Text = selected; };
        controls.Children.Add(Row(
            Action("Install / replace server software", async (_, _) => await InstallSoftwareAsync(
                software.SelectedItem?.ToString() ?? "VANILLA",
                version.Text.Trim(), forgeBuild.Text.Trim(), progress), true),
            Action("Import server JAR", (_, _) => ImportServerJar())));
        controls.Children.Add(progress);
        controls.Children.Add(Text("Safety: downloads require HTTPS, are capped at 1 GiB and are checked as ZIP/JAR files before replacing server.jar. Forge installation is provider/version dependent.", 10, MutedBrush, false, new Thickness(0, 12, 0, 0)));
        root.Children.Add(Card("SOFTWARE INSTALLER", controls));
        return Scroll(root);
    }

    private UIElement BuildJava()
    {
        var root = Page("Java runtime manager", "The Windows build uses Windows x64 Java runtimes. Android ARM packages are not reused on Windows.");
        var list = new StackPanel();
        void Refresh()
        {
            list.Children.Clear();
            var runtimes = JavaRuntimeService.GetInstalled(true);
            if (runtimes.Count == 0) list.Children.Add(Text("No Java runtime was found. Install one below or select an existing java.exe.", 12, MutedBrush));
            foreach (var runtime in runtimes)
            {
                list.Children.Add(Card("Java " + runtime.Major, Text(runtime.Version + Environment.NewLine + runtime.JavaPath, 10, MutedBrush)));
                list.Children.Add(Action("Use Java " + runtime.Major + " for this profile", (_, _) =>
                {
                    _active.JavaMajor = runtime.Major;
                    _active.JavaPath = runtime.JavaPath;
                    SaveProfiles();
                    SetStatus("Selected Java " + runtime.Major + ".");
                    Navigate("Java");
                }));
            }
        }
        var progress = Text("Ready to check the runtimes installed on this PC.", 11, MutedBrush);
        var controls = new StackPanel();
        controls.Children.Add(Row(Action("Install Java 8", async (_, _) => await InstallJavaAsync(8, progress)),
            Action("Install Java 17", async (_, _) => await InstallJavaAsync(17, progress)),
            Action("Install Java 21", async (_, _) => await InstallJavaAsync(21, progress), true),
            Action("Install Java 25", async (_, _) => await InstallJavaAsync(25, progress))));
        controls.Children.Add(Row(Action("Choose java.exe…", (_, _) => ChooseJava()),
            Action("Refresh installed runtimes", (_, _) => Refresh())));
        controls.Children.Add(progress);
        controls.Children.Add(list);
        Refresh();
        root.Children.Add(Card("WINDOWS JAVA RUNTIMES", controls));
        return Scroll(root);
    }

    private UIElement BuildConsole()
    {
        var root = Page("Server console", "Output is saved to the active profile's server.log. Commands are sent to the Java process through standard input.");
        _consoleBox = new TextBox
        {
            Text = ReadLogTail(), Height = 430, IsReadOnly = true, AcceptsReturn = true,
            TextWrapping = TextWrapping.NoWrap, VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Auto, Background = new SolidColorBrush(Color.FromRgb(8, 12, 19)),
            Foreground = new SolidColorBrush(Color.FromRgb(180, 224, 194)), FontFamily = new FontFamily("Cascadia Mono"),
            FontSize = 11, Padding = new Thickness(12)
        };
        root.Children.Add(Card("LIVE OUTPUT", _consoleBox));
        _commandBox = Input("", "Type a server command", 470);
        _commandBox.KeyDown += (_, e) => { if (e.Key == Key.Enter) { SendConsoleCommand(); e.Handled = true; } };
        root.Children.Add(Card("COMMAND INPUT", Row(_commandBox, Action("Send command", (_, _) => SendConsoleCommand(), true),
            Action("Clear view", (_, _) => { if (_consoleBox != null) _consoleBox.Clear(); }))));
        return Scroll(root);
    }

    private UIElement BuildFiles()
    {
        var root = Page("Server file manager", "Manage files inside the active profile. Paths are confined to the server folder and reparse points are blocked.");
        var serverRoot = _store.GetServerDirectory(_active);
        if (string.IsNullOrWhiteSpace(_currentDirectory) || !_currentDirectory.StartsWith(serverRoot, StringComparison.OrdinalIgnoreCase))
            _currentDirectory = serverRoot;
        var pathText = Text(_currentDirectory, 10, MutedBrush);
        _fileList = new ListBox
        {
            Height = 380, Background = new SolidColorBrush(Color.FromRgb(9, 13, 20)),
            Foreground = Brushes.White, BorderBrush = CardBorder, Padding = new Thickness(8)
        };
        var controls = new StackPanel();
        controls.Children.Add(Row(
            Action("Up", (_, _) =>
            {
                var parent = Directory.GetParent(_currentDirectory)?.FullName;
                if (parent is not null && IsUnder(serverRoot, parent)) { _currentDirectory = parent; RefreshFiles(pathText); }
            }),
            Action("Refresh", (_, _) => RefreshFiles(pathText)),
            Action("New folder", (_, _) => CreateFileSystemEntry(true, pathText)),
            Action("New file", (_, _) => CreateFileSystemEntry(false, pathText)),
            Action("Import…", (_, _) => ImportFiles(pathText)),
            Action("Open in Explorer", (_, _) => OpenFolder(_currentDirectory))));
        controls.Children.Add(pathText);
        controls.Children.Add(_fileList);
        controls.Children.Add(Row(
            Action("Duplicate", (_, _) => DuplicateSelectedEntry(pathText)),
            Action("Rename", (_, _) => RenameSelectedEntry(pathText)),
            Action("Export…", (_, _) => ExportSelectedFile()),
            Action("Edit text", (_, _) => EditSelectedText()),
            Action("Extract ZIP", (_, _) => ExtractSelectedZip(pathText)),
            Action("Delete", (_, _) => DeleteSelectedEntry(pathText))));
        _fileList.MouseDoubleClick += (_, _) =>
        {
            if (_fileList.SelectedItem is DirectoryInfo directory)
            {
                _currentDirectory = directory.FullName;
                RefreshFiles(pathText);
            }
            else if (_fileList.SelectedItem is FileInfo file) OpenFile(file.FullName);
        };
        RefreshFiles(pathText);
        root.Children.Add(Card("BROWSER", controls, "Double-click folders to navigate. Text files up to 1 MB open in the built-in editor; other files use their Windows default app."));
        return Scroll(root);
    }

    private void CreateFileSystemEntry(bool folder, TextBlock pathText)
    {
        var name = Prompt(folder ? "New folder" : "New file", folder ? "Folder name" : "File name");
        if (string.IsNullOrWhiteSpace(name)) return;
        try
        {
            if (folder) _fileManager.CreateFolder(_store.GetServerDirectory(_active), _currentDirectory, name);
            else _fileManager.CreateFile(_store.GetServerDirectory(_active), _currentDirectory, name);
            RefreshFiles(pathText);
        }
        catch (Exception ex) { SetStatus(ex.Message); }
    }

    private void RenameSelectedEntry(TextBlock pathText)
    {
        if (_fileList?.SelectedItem is not FileSystemInfo entry) { SetStatus("Select a file or folder first."); return; }
        var name = Prompt("Rename", "New name", entry.Name);
        if (string.IsNullOrWhiteSpace(name)) return;
        try { _fileManager.Rename(_store.GetServerDirectory(_active), _currentDirectory, entry, name); RefreshFiles(pathText); }
        catch (Exception ex) { SetStatus(ex.Message); }
    }

    private void DuplicateSelectedEntry(TextBlock pathText)
    {
        if (_fileList?.SelectedItem is not FileSystemInfo entry) { SetStatus("Select a file or folder first."); return; }
        try
        {
            var duplicate = _fileManager.Duplicate(_store.GetServerDirectory(_active), _currentDirectory, entry);
            SetStatus("Created " + Path.GetFileName(duplicate));
            RefreshFiles(pathText);
        }
        catch (Exception ex) { SetStatus("Duplicate failed: " + ex.Message); }
    }

    private void ImportFiles(TextBlock pathText)
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the server before importing files."); return; }
        var dialog = new OpenFileDialog { Filter = "All files (*.*)|*.*", Multiselect = true };
        if (dialog.ShowDialog() != true) return;
        try
        {
            foreach (var file in dialog.FileNames)
                _fileManager.ImportFile(_store.GetServerDirectory(_active), _currentDirectory, file);
            SetStatus("Imported " + dialog.FileNames.Length + " file(s).");
            RefreshFiles(pathText);
        }
        catch (Exception ex) { SetStatus("Import failed: " + ex.Message); }
    }

    private void ExportSelectedFile()
    {
        if (_fileList?.SelectedItem is not FileInfo file) { SetStatus("Select a file to export."); return; }
        var dialog = new SaveFileDialog { FileName = file.Name, Filter = "All files (*.*)|*.*", OverwritePrompt = true };
        if (dialog.ShowDialog() != true) return;
        try { _fileManager.ExportFile(_store.GetServerDirectory(_active), _currentDirectory, file, dialog.FileName); SetStatus("Exported " + file.Name); }
        catch (Exception ex) { SetStatus("Export failed: " + ex.Message); }
    }

    private void EditSelectedText()
    {
        if (_fileList?.SelectedItem is not FileInfo file) { SetStatus("Select a text file first."); return; }
        try
        {
            var root = _store.GetServerDirectory(_active);
            var contents = _fileManager.ReadText(root, file.FullName);
            if (contents is null) { SetStatus("Only valid UTF-8 text files up to 1 MB can be edited here."); return; }
            var editor = new Window
            {
                Title = "Edit " + file.Name, Width = 850, Height = 620, MinWidth = 500, MinHeight = 350,
                Owner = this, WindowStartupLocation = WindowStartupLocation.CenterOwner,
                Background = new SolidColorBrush(Color.FromRgb(12, 15, 22)), Foreground = Brushes.White
            };
            var panel = new DockPanel { Margin = new Thickness(14) };
            var buttons = Row(new Button { Content = "Save", Padding = new Thickness(18, 8, 18, 8) },
                new Button { Content = "Cancel", Padding = new Thickness(18, 8, 18, 8) });
            DockPanel.SetDock(buttons, Dock.Bottom);
            panel.Children.Add(buttons);
            var textBox = new TextBox
            {
                Text = contents, AcceptsReturn = true, AcceptsTab = true,
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                HorizontalScrollBarVisibility = ScrollBarVisibility.Auto,
                TextWrapping = TextWrapping.NoWrap,
                FontFamily = new FontFamily("Cascadia Mono"), FontSize = 12,
                Background = new SolidColorBrush(Color.FromRgb(8, 12, 19)),
                Foreground = Brushes.White, Padding = new Thickness(10)
            };
            panel.Children.Add(textBox);
            var save = (Button)buttons.Children[0];
            var cancel = (Button)buttons.Children[1];
            save.Click += (_, _) =>
            {
                try
                {
                    _fileManager.WriteText(root, file.FullName, textBox.Text);
                    editor.DialogResult = true;
                    SetStatus("Saved " + file.Name);
                }
                catch (Exception ex) { MessageBox.Show(ex.Message, "File editor", MessageBoxButton.OK, MessageBoxImage.Warning); }
            };
            cancel.Click += (_, _) => editor.DialogResult = false;
            editor.Content = panel;
            editor.ShowDialog();
        }
        catch (Exception ex) { SetStatus("Edit failed: " + ex.Message); }
    }

    private void ExtractSelectedZip(TextBlock pathText)
    {
        if (_fileList?.SelectedItem is not FileInfo file || !file.Extension.Equals(".zip", StringComparison.OrdinalIgnoreCase))
        { SetStatus("Select a ZIP archive first."); return; }
        if (IsServerRunning(_active)) { SetStatus("Stop the server before extracting files."); return; }
        try
        {
            var folder = _fileManager.Unzip(_store.GetServerDirectory(_active), _currentDirectory, file);
            SetStatus("Extracted to " + Path.GetFileName(folder));
            RefreshFiles(pathText);
        }
        catch (Exception ex) { SetStatus("Extract failed: " + ex.Message); }
    }

    private void DeleteSelectedEntry(TextBlock pathText)
    {
        if (_fileList?.SelectedItem is not FileSystemInfo entry) { SetStatus("Select a file or folder first."); return; }
        if (MessageBox.Show("Delete " + entry.Name + "?", "RustMC Host", MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes) return;
        try
        {
            _fileManager.Delete(_store.GetServerDirectory(_active), _currentDirectory, entry);
            SetStatus("Deleted " + entry.Name);
            RefreshFiles(pathText);
        }
        catch (Exception ex) { SetStatus("Delete failed: " + ex.Message); }
    }

    private UIElement BuildWorlds()
    {
        var root = Page("World manager", "Switch, inspect, import, export and manage world folders. Stop the server before changing worlds.");
        _worldList = new ListBox { Height = 360, Background = new SolidColorBrush(Color.FromRgb(9, 13, 20)), Foreground = Brushes.White, BorderBrush = CardBorder };
        var actions = new StackPanel();
        actions.Children.Add(Row(
            Action("Import world ZIP…", (_, _) => ImportWorldZip()),
            Action("Export selected ZIP…", (_, _) => ExportSelectedWorld()),
            Action("Refresh", (_, _) => RefreshWorlds())));
        actions.Children.Add(Row(
            Action("Set selected as active", (_, _) => SetSelectedWorld(), true),
            Action("Duplicate", (_, _) => DuplicateSelectedWorld()),
            Action("Delete", (_, _) => DeleteSelectedWorld())));
        actions.Children.Add(_worldList);
        root.Children.Add(Card("WORLDS IN " + _active.Id, actions,
            "The active world is " + _active.LevelName + ". World ZIP import/export uses the same stopped-server safety rules as the Android edition."));
        RefreshWorlds();
        return Scroll(root);
    }

    private UIElement BuildBackups()
    {
        var root = Page("Portable server backups", "Backups use the same rustmc-backup-v1 ZIP metadata format as the Android app, so they can be moved between editions.");
        _backupList = new ListBox { Height = 340, Background = new SolidColorBrush(Color.FromRgb(9, 13, 20)), Foreground = Brushes.White, BorderBrush = CardBorder };
        var controls = new StackPanel();
        controls.Children.Add(Row(Action("Create backup now", (_, _) => CreateBackup(), true),
            Action("Refresh", (_, _) => RefreshBackups()),
            Action("Restore selected…", (_, _) => RestoreSelectedBackup())));
        controls.Children.Add(_backupList);
        controls.Children.Add(Action("Import backup ZIP…", (_, _) => ImportBackup()));
        root.Children.Add(Card("BACKUPS · " + _active.Name, controls, "Restore replaces this profile's server directory. A backup must contain RustMC Host metadata."));
        RefreshBackups();
        return Scroll(root);
    }

    private UIElement BuildModrinth()
    {
        var root = Page("Modrinth project browser", "Search Modrinth, then install a compatible release into the active profile's mods, plugins or pack folder.");
        var query = Input("", "Search Modrinth projects", 330);
        var type = Combo(["mod", "plugin", "modpack", "datapack", "resourcepack"], "mod", 150);
        var loader = Combo(["", "fabric", "forge", "neoforge", "quilt", "paper", "purpur", "vanilla"], _active.Software.ToLowerInvariant(), 150);
        var version = Input(_active.MinecraftVersion, "Minecraft version", 130);
        var status = Text("Search to load Modrinth projects.", 11, MutedBrush);
        _modrinthList = new ListBox
        {
            Height = 390, Background = new SolidColorBrush(Color.FromRgb(9, 13, 20)),
            Foreground = Brushes.White, BorderBrush = CardBorder, Padding = new Thickness(8)
        };
        var controls = new StackPanel();
        controls.Children.Add(Row(query, type, Action("Search", async (_, _) => await RunUiTask(async () =>
        {
            status.Text = "Searching Modrinth…";
            _foundProjects = await _modrinth.SearchAsync(query.Text, type.SelectedItem?.ToString() ?? "mod");
            _modrinthList.ItemsSource = _foundProjects.Select(p => p.Title + "  ·  " + p.ProjectType + "  ·  " + p.Downloads.ToString("N0") + " downloads").ToArray();
            status.Text = "Found " + _foundProjects.Count + " projects.";
        }, status), true)));
        controls.Children.Add(Row(Text("Loader", 11, MutedBrush), loader, Text("Minecraft", 11, MutedBrush), version));
        controls.Children.Add(_modrinthList);
        controls.Children.Add(Action("Install Modrinth .mrpack…", async (_, _) => await InstallModrinthPackAsync(status), true));
        controls.Children.Add(Action("Install latest compatible file", async (_, _) =>
        {
            if (_modrinthList.SelectedIndex < 0 || _modrinthList.SelectedIndex >= _foundProjects.Count)
            {
                status.Text = "Select a project first.";
                return;
            }
            await RunUiTask(async () =>
            {
                var project = _foundProjects[_modrinthList.SelectedIndex];
                var files = await _modrinth.GetVersionsAsync(project, version.Text.Trim(), loader.SelectedItem?.ToString() ?? "");
                var file = files.FirstOrDefault() ?? throw new InvalidOperationException("No release matched the selected Minecraft version and loader.");
                var folder = ModrinthService.GetDestinationFolder(_active, project.ProjectType);
                var installed = await _modrinth.DownloadAsync(file, folder);
                status.Text = "Installed " + Path.GetFileName(installed);
            }, status);
        }, true));
        controls.Children.Add(status);
        root.Children.Add(Card("MODRINTH", controls));
        return Scroll(root);
    }

    private async Task InstallModrinthPackAsync(TextBlock status)
    {
        if (IsServerRunning(_active))
        {
            status.Text = "Stop the server before installing a modpack.";
            return;
        }
        var dialog = new OpenFileDialog { Filter = "Modrinth modpack (*.mrpack)|*.mrpack|All files (*.*)|*.*" };
        if (dialog.ShowDialog() != true) return;
        try
        {
            var metadata = ModrinthModpackInstaller.Inspect(dialog.FileName);
            if (metadata.LoaderId == "fabric-loader")
            {
                _active.Software = "FABRIC";
                _active.FabricLoaderVersion = metadata.LoaderVersion;
                _active.ForgeBuild = "";
            }
            else
            {
                _active.Software = "FORGE";
                _active.FabricLoaderVersion = "";
                _active.ForgeBuild = metadata.MinecraftVersion + "-" + metadata.LoaderVersion;
            }
            _active.MinecraftVersion = metadata.MinecraftVersion;
            SaveProfiles();

            var directory = _store.GetServerDirectory(_active);
            var progress = new Progress<string>(message => status.Text = message);
            status.Text = "Installing " + metadata.Name + " server software…";
            await _softwareInstaller.InstallAsync(_active, directory, progress);
            var result = await _modpackInstaller.InstallAsync(dialog.FileName, directory, progress);
            SaveProfiles();
            status.Text = $"Installed {result.Name}: {result.FilesInstalled} server files, skipped {result.ClientOnlySkipped} client-only and {result.OptionalSkipped} optional files.";
            UpdateChrome();
        }
        catch (Exception ex)
        {
            status.Text = "Modpack install failed: " + ex.Message;
            MessageBox.Show(ex.ToString(), "Modrinth modpack installer", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private UIElement BuildPlayers()
    {
        var root = Page("Player administration", "These actions send standard Minecraft server commands. They require an active server process.");
        var player = Input("", "Minecraft player name", 230);
        var actions = Combo(["List online players", "Kick", "Ban", "Unban", "OP", "De-OP", "Whitelist add", "Whitelist remove", "Whitelist on", "Whitelist off", "Show whitelist"], "List online players", 220);
        var status = Text("Choose an action. Player names must use the normal Minecraft username format.", 11, MutedBrush);
        root.Children.Add(Card("PLAYER TOOLS", new StackPanel
        {
            Children =
            {
                Row(actions, player),
                Action("Run action", (_, _) =>
                {
                    var name = player.Text.Trim();
                    var action = actions.SelectedItem?.ToString() ?? "";
                    var command = action switch
                    {
                        "List online players" => "list",
                        "Whitelist on" => "whitelist on",
                        "Whitelist off" => "whitelist off",
                        "Show whitelist" => "whitelist list",
                        _ => PlayerCommand(action, name)
                    };
                    if (command is null) { status.Text = "Enter a valid player name (1–16 letters, numbers or underscores)."; return; }
                    try { _processes.SendCommand(_active.Id, command); status.Text = "Sent: " + command; }
                    catch (Exception ex) { status.Text = ex.Message; }
                }, true),
                status
            }
        }));
        return Scroll(root);
    }

    private UIElement BuildSettings()
    {
        var root = Page("Profile configuration", "Settings are saved per profile and written to server.properties when you apply them.");
        var name = Input(_active.Name, "Server name / MOTD", 330);
        var version = Input(_active.MinecraftVersion, "Minecraft version", 150);
        var software = Combo(["VANILLA", "PAPER", "PURPUR", "FABRIC", "FORGE", "CUSTOM"], _active.Software, 150);
        var port = Input(_active.Port.ToString(), "Server port", 110);
        var java = Combo(["8", "17", "21", "22", "25"], _active.JavaMajor.ToString(), 90);
        var xms = Input(_active.InitialHeap, "Initial heap", 110);
        var xmx = Input(_active.MaximumHeap, "Maximum heap", 110);
        var flags = Input(_active.JvmFlags, "Extra JVM flags", 390);
        var mode = Combo(["survival", "creative", "adventure", "spectator"], _active.GameMode, 150);
        var difficulty = Combo(["peaceful", "easy", "normal", "hard"], _active.Difficulty, 150);
        var players = Input(_active.MaxPlayers.ToString(), "Max players", 110);
        var view = Input(_active.ViewDistance.ToString(), "View distance", 110);
        var simulation = Input(_active.SimulationDistance.ToString(), "Simulation distance", 110);
        var online = new CheckBox { Content = "Online mode", IsChecked = _active.OnlineMode };
        var pvp = new CheckBox { Content = "Enable PvP", IsChecked = _active.Pvp };
        var blocks = new CheckBox { Content = "Command blocks", IsChecked = _active.CommandBlocks };
        var eula = new CheckBox { Content = "I accept the Minecraft EULA", IsChecked = _active.EulaAccepted };
        var restart = new CheckBox { Content = "Restart after unexpected exit (up to 3 retries)", IsChecked = _active.AutoRestart };
        var autoStart = new CheckBox { Content = "Start this profile when RustMC Host opens", IsChecked = _active.AutoStartOnLaunch };
        var status = Text("Saving settings does not start the server. EULA acceptance is explicit.", 11, MutedBrush);
        var form = new StackPanel();
        form.Children.Add(Labeled("Profile", Row(name)));
        form.Children.Add(Labeled("Server software / game version", Row(software, version)));
        form.Children.Add(Labeled("Network / Java", Row(port, java)));
        form.Children.Add(Labeled("JVM memory / flags", Row(xms, xmx, flags)));
        form.Children.Add(Labeled("Gameplay", Row(mode, difficulty, players, view, simulation)));
        form.Children.Add(new StackPanel { Children = { online, pvp, blocks, eula, restart, autoStart } });
        form.Children.Add(Action("Save profile settings", (_, _) =>
        {
            try
            {
                _active.Name = Required(name.Text, "Server name");
                _active.MinecraftVersion = Required(version.Text, "Minecraft version");
                _active.Software = software.SelectedItem?.ToString() ?? "VANILLA";
                _active.Port = ParseRange(port.Text, 1, 65535, "Port");
                _active.JavaMajor = int.Parse(java.SelectedItem?.ToString() ?? "21");
                _active.InitialHeap = ValidateHeap(xms.Text);
                _active.MaximumHeap = ValidateHeap(xmx.Text);
                _active.JvmFlags = flags.Text.Trim();
                _active.GameMode = mode.SelectedItem?.ToString() ?? "survival";
                _active.Difficulty = difficulty.SelectedItem?.ToString() ?? "normal";
                _active.MaxPlayers = ParseRange(players.Text, 1, 1000, "Max players");
                _active.ViewDistance = ParseRange(view.Text, 2, 32, "View distance");
                _active.SimulationDistance = ParseRange(simulation.Text, 2, 32, "Simulation distance");
                _active.OnlineMode = online.IsChecked == true;
                _active.Pvp = pvp.IsChecked == true;
                _active.CommandBlocks = blocks.IsChecked == true;
                _active.EulaAccepted = eula.IsChecked == true;
                _active.AutoRestart = restart.IsChecked == true;
                _active.AutoStartOnLaunch = autoStart.IsChecked == true;
                SaveProfiles();
                WriteServerProperties(_active);
                status.Text = "Profile saved. " + (IsServerRunning(_active) ? "Restart the server to apply server.properties changes." : "Ready.");
                UpdateChrome();
            }
            catch (Exception ex) { status.Text = ex.Message; }
        }, true));
        form.Children.Add(status);
        root.Children.Add(Card("SERVER SETTINGS", form));
        return Scroll(root);
    }

    private UIElement Labeled(string title, UIElement content)
    {
        var stack = new StackPanel { Margin = new Thickness(0, 8, 0, 3) };
        stack.Children.Add(Text(title, 11, MutedBrush, true));
        stack.Children.Add(content);
        return stack;
    }


    private void UpdateChrome()
    {
        SidebarProfile.Text = _active.Name;
        HeaderProfile.Text = _active.Name;
        SidebarStatus.Text = "● " + Status(_active);
        SidebarStatus.Foreground = Status(_active) == "RUNNING" ? Brushes.LightGreen : new SolidColorBrush(Color.FromRgb(240, 193, 141));
    }

    private string Status(ServerProfile profile)
    {
        if (_statuses.TryGetValue(profile.Id, out var status) && status is "STARTING" or "RUNNING" or "STOPPING")
            return status;
        return _processes?.IsRunning(profile.Id) == true ? "RUNNING" : _processes?.GetStatus(profile) ?? "STOPPED";
    }

    private bool IsServerRunning(ServerProfile profile) => _processes.IsRunning(profile.Id);

    private void OnServerOutput(string profileId, string line)
    {
        Dispatcher.Invoke(() =>
        {
            if (profileId != _active.Id) return;
            if (_consoleBox is not null)
            {
                _consoleBox.AppendText(line + Environment.NewLine);
                _consoleBox.ScrollToEnd();
            }
        });
    }

    private void OnStatusChanged(string profileId, string status)
    {
        Dispatcher.Invoke(() =>
        {
            _statuses[profileId] = status;
            UpdateChrome();
            if (profileId == _active.Id && _page == "Dashboard") Navigate("Dashboard");
        });
    }

    private async Task StartServerAsync()
    {
        try
        {
            SetStatus("Starting " + _active.Name + "…");
            if (string.IsNullOrWhiteSpace(JavaRuntimeService.ResolveJava(_active)))
            {
                SetStatus("Java " + _active.JavaMajor + " is missing. Install it from Java Runtimes.");
                Navigate("Java");
                return;
            }
            WriteServerProperties(_active);
            await _processes.StartAsync(_active);
            SetStatus("Server process started.");
            UpdateChrome();
        }
        catch (Exception ex) { SetStatus("Could not start server: " + ex.Message); MessageBox.Show(ex.Message, "RustMC Host", MessageBoxButton.OK, MessageBoxImage.Warning); }
    }

    private async Task StopServerAsync()
    {
        try
        {
            SetStatus("Stopping server…");
            await _processes.StopAsync(_active.Id);
            SetStatus("Server stopped.");
            UpdateChrome();
        }
        catch (Exception ex) { SetStatus("Stop failed: " + ex.Message); }
    }

    private async Task InstallSoftwareAsync(string software, string version, string forgeBuild, TextBlock status)
    {
        if (IsServerRunning(_active)) { status.Text = "Stop the server before changing its software."; return; }
        if (string.IsNullOrWhiteSpace(version)) { status.Text = "Choose a Minecraft version."; return; }
        try
        {
            _active.Software = software;
            _active.MinecraftVersion = version;
            _active.ForgeBuild = software == "FORGE" && !string.IsNullOrWhiteSpace(forgeBuild)
                ? (forgeBuild.StartsWith(version + "-", StringComparison.OrdinalIgnoreCase) ? forgeBuild : version + "-" + forgeBuild)
                : "";
            SaveProfiles();
            var progress = new Progress<string>(message => status.Text = message);
            await _softwareInstaller.InstallAsync(_active, _store.GetServerDirectory(_active), progress);
            SaveProfiles();
            status.Text = software + " server installation completed.";
            UpdateChrome();
        }
        catch (Exception ex)
        {
            status.Text = "Install failed: " + ex.Message;
            MessageBox.Show(ex.ToString(), "Server software installation", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private async Task InstallJavaAsync(int major, TextBlock status)
    {
        try
        {
            status.Text = "Preparing Java " + major + "…";
            var progress = new Progress<string>(message => status.Text = message);
            var runtime = await JavaRuntimeService.InstallAsync(major, _store, progress);
            _active.JavaMajor = major;
            _active.JavaPath = runtime.JavaPath;
            SaveProfiles();
            status.Text = "Java " + major + " is ready for this profile.";
            Navigate("Java");
        }
        catch (Exception ex) { status.Text = "Java installation failed: " + ex.Message; }
    }

    private async Task RunUiTask(Func<Task> action, TextBlock status)
    {
        try { await action(); }
        catch (Exception ex) { status.Text = ex.Message; }
    }

    private void CreateProfile()
    {
        var name = Prompt("Create server profile", "Profile name");
        if (string.IsNullOrWhiteSpace(name)) return;
        var id = Slug(name);
        if (_profiles.Any(p => p.Id.Equals(id, StringComparison.OrdinalIgnoreCase)))
            id += "-" + Guid.NewGuid().ToString("N")[..5];
        var profile = new ServerProfile { Id = id, Name = name.Trim(), CreatedUtc = DateTime.UtcNow };
        _profiles.Add(profile);
        _active = profile;
        _store.SetActive(profile.Id);
        SaveProfiles();
        Navigate("Servers");
    }

    private void CloneProfile()
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the profile before cloning it."); return; }
        var name = Prompt("Clone profile", "New profile name", _active.Name + " Copy");
        if (string.IsNullOrWhiteSpace(name)) return;
        var id = Slug(name);
        if (_profiles.Any(p => p.Id.Equals(id, StringComparison.OrdinalIgnoreCase)))
            id += "-" + Guid.NewGuid().ToString("N")[..5];
        var clone = System.Text.Json.JsonSerializer.Deserialize<ServerProfile>(
            System.Text.Json.JsonSerializer.Serialize(_active))!;
        clone.Id = id;
        clone.Name = name.Trim();
        clone.CreatedUtc = DateTime.UtcNow;
        _profiles.Add(clone);
        var source = _store.GetServerDirectory(_active);
        var target = _store.GetServerDirectory(clone);
        CopyDirectory(source, target, skipLogs: true);
        _active = clone;
        _store.SetActive(clone.Id);
        SaveProfiles();
        Navigate("Servers");
    }

    private void DeleteProfile()
    {
        if (_active.Id == "default") { SetStatus("The default profile cannot be deleted."); return; }
        if (IsServerRunning(_active)) { SetStatus("Stop the server before deleting its profile."); return; }
        if (MessageBox.Show("Delete profile " + _active.Name + " and its server files?", "Delete profile", MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes) return;
        var directory = _store.GetServerDirectory(_active);
        _profiles.Remove(_active);
        Directory.Delete(directory, true);
        _active = _profiles.First(p => p.Id == "default");
        _store.SetActive(_active.Id);
        SaveProfiles();
        Navigate("Servers");
    }

    private void SelectProfile(ServerProfile profile)
    {
        _active = profile;
        _store.SetActive(profile.Id);
        _currentDirectory = _store.GetServerDirectory(profile);
        Navigate("Dashboard");
    }

    private void SaveProfiles() => _store.Save(_profiles);

    private void WriteServerProperties(ServerProfile profile)
    {
        var path = Path.Combine(_store.GetServerDirectory(profile), "server.properties");
        var properties = new SortedDictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        if (File.Exists(path))
        {
            foreach (var line in File.ReadAllLines(path))
            {
                var trimmed = line.Trim();
                if (trimmed.Length == 0 || trimmed.StartsWith('#')) continue;
                var split = trimmed.IndexOf('=');
                if (split > 0) properties[trimmed[..split].Trim()] = trimmed[(split + 1)..].Trim();
            }
        }
        properties["motd"] = profile.Name.Replace("\r", " ").Replace("\n", " ");
        properties["server-port"] = profile.Port.ToString();
        properties["gamemode"] = profile.GameMode;
        properties["difficulty"] = profile.Difficulty;
        properties["max-players"] = profile.MaxPlayers.ToString();
        properties["view-distance"] = profile.ViewDistance.ToString();
        properties["simulation-distance"] = profile.SimulationDistance.ToString();
        properties["online-mode"] = profile.OnlineMode ? "true" : "false";
        properties["pvp"] = profile.Pvp ? "true" : "false";
        properties["enable-command-block"] = profile.CommandBlocks ? "true" : "false";
        properties["level-name"] = profile.LevelName;
        var temporary = path + ".tmp";
        File.WriteAllLines(temporary, properties.Select(p => p.Key + "=" + p.Value), new UTF8Encoding(false));
        File.Move(temporary, path, true);
        File.WriteAllText(Path.Combine(_store.GetServerDirectory(profile), "eula.txt"),
            "eula=" + (profile.EulaAccepted ? "true" : "false") + Environment.NewLine);
    }

    private static string Required(string value, string label) =>
        string.IsNullOrWhiteSpace(value) ? throw new InvalidOperationException(label + " is required.") : value.Trim();

    private static int ParseRange(string value, int min, int max, string label) =>
        int.TryParse(value, out var parsed) && parsed >= min && parsed <= max
            ? parsed : throw new InvalidOperationException($"{label} must be between {min} and {max}.");

    private static string ValidateHeap(string value)
    {
        var clean = value.Trim().ToUpperInvariant();
        return Regex.IsMatch(clean, @"^[1-9]\d{0,3}[MG]$") ? clean :
            throw new InvalidOperationException("Heap must look like 512M, 2G or 4G.");
    }

    private static string Slug(string value)
    {
        var text = Regex.Replace(value.ToLowerInvariant(), "[^a-z0-9_-]+", "-").Trim('-');
        if (text.Length == 0) text = "server";
        return text[..Math.Min(28, text.Length)];
    }

    private static string? PlayerCommand(string action, string name)
    {
        if (!Regex.IsMatch(name, @"^[A-Za-z0-9_]{1,16}$")) return null;
        return action switch
        {
            "Kick" => "kick " + name,
            "Ban" => "ban " + name,
            "Unban" => "pardon " + name,
            "OP" => "op " + name,
            "De-OP" => "deop " + name,
            "Whitelist add" => "whitelist add " + name,
            "Whitelist remove" => "whitelist remove " + name,
            _ => null
        };
    }

    private void SendConsoleCommand()
    {
        var command = _commandBox?.Text ?? "";
        if (command.Length == 0) return;
        try
        {
            _processes.SendCommand(_active.Id, command);
            AppendConsole("[You] " + command);
            if (_commandBox is not null) _commandBox.Clear();
        }
        catch (Exception ex) { SetStatus(ex.Message); }
    }

    private void AppendConsole(string line)
    {
        if (_consoleBox is null) return;
        _consoleBox.AppendText(line + Environment.NewLine);
        _consoleBox.ScrollToEnd();
    }

    private string ReadLogTail()
    {
        try
        {
            var path = Path.Combine(_store.GetServerDirectory(_active), "server.log");
            if (!File.Exists(path)) return "No server log yet. Start a server to see output here.";
            var text = File.ReadAllText(path);
            return text.Length > 30000 ? text[^30000..] : text;
        }
        catch (Exception ex) { return "Could not read server log: " + ex.Message; }
    }

    private void RefreshFiles(TextBlock pathText)
    {
        var root = _store.GetServerDirectory(_active);
        if (!Directory.Exists(_currentDirectory)) _currentDirectory = root;
        pathText.Text = _currentDirectory;
        if (_fileList is null) return;
        try
        {
            _fileList.ItemsSource = _fileManager.List(root, _currentDirectory);
            _fileList.DisplayMemberPath = "Name";
        }
        catch (Exception ex) { SetStatus(ex.Message); }
    }

    private void OpenFile(string path)
    {
        try
        {
            var info = new FileInfo(path);
            if (info.Length > 1_000_000) { SetStatus("File is larger than 1 MB. Opening it in the external editor."); }
            Process.Start(new ProcessStartInfo(path) { UseShellExecute = true });
        }
        catch (Exception ex) { SetStatus("Could not open file: " + ex.Message); }
    }

    private void ImportWorldZip()
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the server before importing a world."); return; }
        var dialog = new OpenFileDialog { Filter = "Minecraft world ZIP (*.zip)|*.zip|ZIP archives (*.zip)|*.zip" };
        if (dialog.ShowDialog() != true) return;
        var suggestedName = Path.GetFileNameWithoutExtension(dialog.FileName);
        var worldName = Prompt("Import world", "World folder name", Regex.Replace(suggestedName, @"[^A-Za-z0-9._-]", "-"));
        if (string.IsNullOrWhiteSpace(worldName)) return;
        try
        {
            var imported = _worldArchives.Import(_active, dialog.FileName, worldName);
            _active.LevelName = imported;
            SaveProfiles();
            WriteServerProperties(_active);
            SetStatus("Imported world " + imported + " and selected it for the next start.");
            RefreshWorlds();
        }
        catch (Exception ex)
        {
            SetStatus("World import failed: " + ex.Message);
            MessageBox.Show(ex.Message, "World import", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
    }

    private void ExportSelectedWorld()
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the server before exporting a world."); return; }
        var name = SelectedWorldName();
        if (string.IsNullOrWhiteSpace(name)) { SetStatus("Select a world first."); return; }
        var dialog = new SaveFileDialog
        {
            Filter = "Minecraft world ZIP (*.zip)|*.zip",
            FileName = name + "-" + DateTime.Now.ToString("yyyyMMdd-HHmm") + ".zip",
            AddExtension = true,
            DefaultExt = ".zip"
        };
        if (dialog.ShowDialog() != true) return;
        try
        {
            var output = _worldArchives.Export(_active, name, dialog.FileName);
            SetStatus("World exported to " + output);
        }
        catch (Exception ex)
        {
            SetStatus("World export failed: " + ex.Message);
            MessageBox.Show(ex.Message, "World export", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
    }

    private void RefreshWorlds()
    {
        if (_worldList is null) return;
        var root = _store.GetServerDirectory(_active);
        _worldList.ItemsSource = Directory.EnumerateDirectories(root)
            .Where(path => File.Exists(Path.Combine(path, "level.dat")))
            .Select(Path.GetFileName)
            .Where(name => !string.IsNullOrWhiteSpace(name))
            .Select(name => name + (name == _active.LevelName ? "  ·  ACTIVE" : ""))
            .ToArray();
    }

    private string? SelectedWorldName()
    {
        var selected = _worldList?.SelectedItem?.ToString();
        return selected?.Replace("  ·  ACTIVE", "", StringComparison.Ordinal);
    }

    private void SetSelectedWorld()
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the server before switching worlds."); return; }
        var name = SelectedWorldName();
        if (string.IsNullOrWhiteSpace(name)) { SetStatus("Select a world first."); return; }
        if (!File.Exists(Path.Combine(_store.GetServerDirectory(_active), name, "level.dat")))
        { SetStatus("That folder is not a Minecraft world."); return; }
        _active.LevelName = name;
        SaveProfiles();
        WriteServerProperties(_active);
        SetStatus("Active world is now " + name + ".");
        RefreshWorlds();
    }

    private void DuplicateSelectedWorld()
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the server before duplicating a world."); return; }
        var name = SelectedWorldName();
        if (string.IsNullOrWhiteSpace(name)) { SetStatus("Select a world first."); return; }
        var targetName = Prompt("Duplicate world", "New world name", name + "-copy");
        if (string.IsNullOrWhiteSpace(targetName)) return;
        if (!Regex.IsMatch(targetName, @"^[A-Za-z0-9._-]{1,48}$")) { SetStatus("Use letters, numbers, dots, underscores or hyphens."); return; }
        var root = _store.GetServerDirectory(_active);
        var source = Path.Combine(root, name);
        var target = Path.Combine(root, targetName);
        if (Directory.Exists(target)) { SetStatus("That world name already exists."); return; }
        CopyDirectory(source, target, skipLogs: false);
        RefreshWorlds();
    }

    private void DeleteSelectedWorld()
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the server before deleting a world."); return; }
        var name = SelectedWorldName();
        if (string.IsNullOrWhiteSpace(name)) { SetStatus("Select a world first."); return; }
        if (name == _active.LevelName) { SetStatus("Switch to another world before deleting the active world."); return; }
        if (MessageBox.Show("Permanently delete world " + name + "?", "Delete world", MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes) return;
        var target = Path.Combine(_store.GetServerDirectory(_active), name);
        if (!IsUnder(_store.GetServerDirectory(_active), target)) { SetStatus("World path was rejected."); return; }
        Directory.Delete(target, true);
        RefreshWorlds();
    }

    private void CreateBackup()
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the server before creating a consistent backup."); return; }
        try
        {
            var file = _backups.CreateBackup(_active);
            SetStatus("Backup created: " + Path.GetFileName(file));
            RefreshBackups();
        }
        catch (Exception ex) { SetStatus("Backup failed: " + ex.Message); }
    }

    private void RefreshBackups()
    {
        if (_backupList is null) return;
        _backupList.ItemsSource = _backups.ListBackups(_active).Select(x => x.FullName).ToArray();
    }

    private void RestoreSelectedBackup()
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the server before restoring a backup."); return; }
        var file = _backupList?.SelectedItem?.ToString();
        if (string.IsNullOrWhiteSpace(file)) { SetStatus("Select a backup first."); return; }
        if (MessageBox.Show("Restore this backup? The current server files will be replaced.", "Restore backup", MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes) return;
        try { _backups.RestoreBackup(_active, file); SetStatus("Backup restored."); Navigate("Dashboard"); }
        catch (Exception ex) { SetStatus("Restore failed: " + ex.Message); }
    }

    private void ImportBackup()
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the server before importing a backup."); return; }
        var dialog = new OpenFileDialog { Filter = "RustMC backup (*.zip)|*.zip|ZIP archives (*.zip)|*.zip" };
        if (dialog.ShowDialog() == true)
        {
            try
            {
                var target = Path.Combine(_store.GetBackupDirectory(_active), Path.GetFileName(dialog.FileName));
                if (!dialog.FileName.Equals(target, StringComparison.OrdinalIgnoreCase)) File.Copy(dialog.FileName, target, true);
                RefreshBackups();
                SetStatus("Backup imported. Select it and choose Restore.");
            }
            catch (Exception ex) { SetStatus(ex.Message); }
        }
    }

    private void OpenServerFolder_Click(object sender, RoutedEventArgs e) => OpenFolder(_store.GetServerDirectory(_active));

    private static void OpenFolder(string path)
    {
        Directory.CreateDirectory(path);
        Process.Start(new ProcessStartInfo("explorer.exe", "\"" + path + "\"") { UseShellExecute = true });
    }

    private void ImportServerJar()
    {
        if (IsServerRunning(_active)) { SetStatus("Stop the server before replacing its JAR."); return; }
        var dialog = new OpenFileDialog { Filter = "Java archives (*.jar)|*.jar|All files (*.*)|*.*" };
        if (dialog.ShowDialog() != true) return;
        try
        {
            using var archive = System.IO.Compression.ZipFile.OpenRead(dialog.FileName);
            if (archive.Entries.Count == 0) throw new InvalidOperationException("That file is not a valid JAR archive.");
            File.Copy(dialog.FileName, Path.Combine(_store.GetServerDirectory(_active), "server.jar"), true);
            _active.Software = "CUSTOM";
            SaveProfiles();
            SetStatus("Custom server JAR imported.");
            Navigate("Dashboard");
        }
        catch (Exception ex) { SetStatus("Import failed: " + ex.Message); }
    }

    private void ChooseJava()
    {
        var dialog = new OpenFileDialog { Filter = "Java executable (java.exe)|java.exe|Applications (*.exe)|*.exe" };
        if (dialog.ShowDialog() != true) return;
        _active.JavaPath = dialog.FileName;
        var versionText = ReadJavaVersion(dialog.FileName);
        var match = Regex.Match(versionText, @"(?:version\s+""|openjdk\s+)(?:1\.)?(\d+)");
        if (match.Success && int.TryParse(match.Groups[1].Value, out var major)) _active.JavaMajor = major;
        SaveProfiles();
        Navigate("Java");
    }

    private static string ReadJavaVersion(string path)
    {
        try
        {
            using var process = Process.Start(new ProcessStartInfo(path, "-version") { UseShellExecute = false, RedirectStandardError = true, RedirectStandardOutput = true, CreateNoWindow = true });
            if (process is null) return "";
            var output = process.StandardError.ReadToEnd() + process.StandardOutput.ReadToEnd();
            process.WaitForExit(5000);
            return output;
        }
        catch { return ""; }
    }

    private void SetStatus(string text)
    {
        FooterStatus.Text = text;
    }

    private static string Prompt(string title, string label, string defaultValue = "")
    {
        var dialog = new Window
        {
            Title = title, Width = 430, Height = 190, WindowStartupLocation = WindowStartupLocation.CenterOwner,
            ResizeMode = ResizeMode.NoResize, Owner = Application.Current.MainWindow,
            Background = new SolidColorBrush(Color.FromRgb(23, 28, 39)), Foreground = Brushes.White
        };
        var panel = new StackPanel { Margin = new Thickness(18) };
        panel.Children.Add(Text(label, 12, Brushes.White, true));
        var input = Input(defaultValue, label, 360);
        panel.Children.Add(input);
        var buttons = Row(new Button { Content = "Create", IsDefault = true }, new Button { Content = "Cancel", IsCancel = true });
        var ok = (Button)buttons.Children[0];
        ok.Click += (_, _) => dialog.DialogResult = true;
        panel.Children.Add(buttons);
        dialog.Content = panel;
        return dialog.ShowDialog() == true ? input.Text.Trim() : "";
    }

    private static bool IsUnder(string root, string path)
    {
        var basePath = Path.GetFullPath(root).TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar;
        var full = Path.GetFullPath(path);
        return full.StartsWith(basePath, StringComparison.OrdinalIgnoreCase);
    }

    private static void CopyDirectory(string source, string target, bool skipLogs)
    {
        Directory.CreateDirectory(target);
        foreach (var entry in Directory.EnumerateFileSystemEntries(source, "*", SearchOption.AllDirectories))
        {
            var attributes = File.GetAttributes(entry);
            if ((attributes & FileAttributes.ReparsePoint) != 0) continue;
            var relative = Path.GetRelativePath(source, entry);
            if (skipLogs && (relative.StartsWith("logs" + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase) ||
                             Path.GetFileName(entry).EndsWith(".log", StringComparison.OrdinalIgnoreCase))) continue;
            var destination = Path.Combine(target, relative);
            if ((attributes & FileAttributes.Directory) != 0) Directory.CreateDirectory(destination);
            else
            {
                Directory.CreateDirectory(Path.GetDirectoryName(destination)!);
                File.Copy(entry, destination, true);
            }
        }
    }

    private void RefreshWorldsFromUi()
    {
        if (_worldList is not null) RefreshWorlds();
    }

    private void RefreshFilesIfVisible()
    {
        // Navigation rebuilds the file browser so it never retains a path from another profile.
    }
}
