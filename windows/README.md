# RustMC Host for Windows

This folder contains the native Windows desktop edition of RustMC Host.

## Target
- Windows 10/11 x64 desktop application
- WPF interface using .NET 10
- Self-contained single-file Windows executable built by GitHub Actions
- Per-user data stored under %LOCALAPPDATA%\RustMC Host

## Current Windows preview
- Persistent isolated server profiles, profile auto-start, and up to three automatic crash-restart attempts
- Windows Java runtime discovery and Temurin downloads (Java 8, 17, 21 and 25)
- Vanilla, Paper, Purpur, Fabric and Forge installation paths
- Direct Java process launch, live console output, commands, graceful stop
- Profile settings, player commands, file browser, world tools, portable backup and restore
- Modrinth search and compatible file download with SHA-1 verification

## Feature parity still in progress
The Android app still has more mature workflows than this first desktop preview. Fabric/Forge .mrpack server installation and world ZIP import/export are included, with path validation and extraction limits. Scheduled backups, richer metrics/TPS parsing, profile import/export, and the full import/export/edit/copy/move/rename file-manager workflow still need implementation and validation on Windows. Android-specific runtime management and foreground-service behavior are intentionally not reused.

## Build locally
Install the .NET 10 SDK, then run:

```powershell
dotnet publish windows/RustMcHost.Windows/RustMcHost.Windows.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o artifacts/windows-x64
```

The CI workflow publishes and uploads a zip artifact.
