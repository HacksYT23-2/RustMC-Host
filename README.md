# RustMC Host

Android Minecraft server manager with a Rust profile/lifecycle scaffold and a Termux-backed Java server process bridge.

## Implemented manager workflow
- Save server profile name, Minecraft version, server type/loader, port and Java heap size
- Import a server JAR using Android's document picker into a selected shared-storage folder
- Generate `server.properties`, `eula.txt` (only after user accepts), and Termux start/stop shell scripts
- Start and stop the Java server through Termux's `RunCommandService`
- Read the server's shared `server.log` and inspect a PID file
- Rust core profile validation and GitHub Actions Android/Rust CI

## Real process requirements
This Android app does **not** bundle a JVM. To run a server:
1. Install Termux from its official F-Droid/GitHub distribution.
2. In Termux run `termux-setup-storage`, then `pkg update && pkg install openjdk-21`.
3. Create `/storage/emulated/0/Download/RustMCHost` (Termux shared path: `~/storage/downloads/RustMCHost`).
4. In RustMC Host choose that exact folder in the folder picker, then import a compatible server JAR.
5. Accept the server EULA in app settings, set heap memory/port, and Start.
6. If Termux rejects the command, allow its external RunCommand service/permission in Termux settings.

The server's Java process runs inside Termux, not inside the Android app. Server stdout/stderr is redirected to `server.log`. The app can send a stop signal via the generated PID file. A PID file is not a definitive live-process health check; use the log or Termux process view to confirm.

## Limitations / honest status
- This is a manager plus a Termux Java-process bridge, **not a Rust reimplementation of the Minecraft server protocol or game engine**.
- Java server JARs, Java versions, plugin APIs, mod loaders, CPU architecture and available RAM vary. Universal compatibility with every Minecraft version/plugin/mod is not promised.
- Termux command integration, Android SAF folder selection, actual server boot, network reachability and graceful shutdown still require device testing. Do not label it device-tested until those tests pass.
- Android-hosted servers may have background execution, thermal, storage and inbound networking limitations. Android Wi-Fi/mobile carrier routing may prevent external players connecting even when the server starts.

## Build
Open in Android Studio, or push to `main` and visit **Actions → Android APK Build**. Download the `rustmc-host-debug-apk` artifact from a successful run.

Local: `gradle assembleDebug`

## Layout
- `app/`: Android manager and Termux bridge
- `rust-core/`: Rust profile/state validation scaffold
- `.github/workflows/android.yml`: CI APK build and Rust tests
