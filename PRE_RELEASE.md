# RustMC Host 0.3.0 Beta 1

This branch is the release candidate source for GitHub pre-release `v0.3.0-beta.1`.

## Included in this beta

- Refreshed rounded dashboard and server controls.
- Isolated server profiles and app-private server directories.
- Java runtime manager with per-profile version selection and device ABI detection.
- Searchable live Minecraft version catalogs for Vanilla, Paper, Purpur, Fabric and Forge.
- Runtime downloads, server software installation, custom JAR import, console commands and server metrics parsing.
- ABI-matched Android `libc++_shared.so` packaged for the Java child process.

## Verification boundary

The pre-release workflow rebuilds the debug APK, validates the APK version name, verifies bundled C++ runtime libraries for all four Android ABIs, creates a SHA-256 checksum, and attaches both files to the GitHub pre-release.

This is not a claim of device compatibility. Runtime installation, server startup, stop/restart, storage, battery behavior and inbound player networking still need testing in Waydroid and on physical devices.
