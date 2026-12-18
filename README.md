# RustMC Host

Android app for importing, configuring, and running Minecraft Java server JARs directly on-device. No Termux or external terminal app is used.

## Current implementation
- Import server JAR, configure server name/version, port, Java heap, and EULA
- Selectable Java runtime profile: Java 8, 17, 21, 22, or 25
- In-app Android ARM64 JRE downloads for Java 8, 17, 21, and 25
- Java 22 can be selected and launched if a compatible runtime is manually placed in app-private `files/runtime/java-22-openjdk/`; a maintained Android Java 22 release archive was not found, so no fake download URL is configured
- App-private server storage and app-owned foreground process service
- Console log, start/stop controls, and basic server.properties generation
- Rust profile/state validation scaffold and GitHub Actions build/test workflow

## Runtime source
Java 8, 17, 21, and 25 ARM64 archives use HostCraft Android OpenJDK release assets. Downloads are not bundled in the APK. The installer checks HTTP status and archive path traversal, but does not currently pin release checksums.

## Verification and limitations
- This is a Java server runner with a Rust profile-validation component, not a Rust Minecraft server engine.
- Java selection is manual; server JAR compatibility is not automatically detected.
- Java 22 runtime installation requires a compatible manually supplied runtime.
- Runtime install, process launch, server boot, stop, and player connectivity still require device testing. APK CI alone does not prove a Minecraft server boots.
- Android background limits, OEM battery controls, RAM pressure, thermal throttling, inbound networking, and port forwarding can affect uptime.

## Build
Download `rustmc-host-debug-apk` from a successful GitHub Actions run. Local: `gradle assembleDebug`.

## Layout
- `app/`: Android manager, runtime installer, foreground process service
- `rust-core/`: Rust profile/state validation scaffold
- `.github/workflows/android.yml`: Android APK and Rust CI
