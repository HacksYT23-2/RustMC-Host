# RustMC Host 0.4.0 Beta 1

Release candidate source for v0.4.0-beta.1.

This beta adds multi-server profile sessions, templates and cloning, automatic crash recovery, opt-in auto-start, file management, atomic profile backup/restore, scheduled backups, world management, Modrinth browsing and server-side Fabric/Forge modpack installation, player administration, command history, Java guidance and JVM presets, device and per-server performance monitoring, and network diagnostics.

The automated release workflow rebuilds the APK, checks its package/version metadata, verifies the Android C++ runtime for ARM64, ARM32, x86 and x86_64, creates a SHA-256 checksum, and publishes the APK and checksum as a GitHub pre-release.

CI validation is not a substitute for real Android testing. Server startup, runtime downloads, multi-server resource use, background reliability and inbound connectivity still need validation in Waydroid and on physical devices.

Known limitations:
- NeoForge and Quilt modpack installations are detected but not installed automatically.
- UPnP router configuration and external port reachability checks are not implemented.
- TPS depends on server output and the server distribution's /tps command.
- Device /proc restrictions may make per-server RSS/CPU values unavailable.
