# RustMC Host

Android-first Minecraft server manager prototype with a Rust configuration/lifecycle core.

## Current MVP
- Android dashboard and server profile preview
- Start/stop preview state and activity log
- Rust profile validation scaffold with unit tests
- GitHub Actions builds a debug APK and uploads it as an artifact

**This is not yet a functioning Minecraft server engine.** The APK does not launch Java server JARs yet. Universal support for every Minecraft version, plugin and mod is not realistic without a JVM and per-version/per-loader compatibility work.

## Build
Open in Android Studio, or push to `main` and visit **Actions → Android APK Build**. Download the `rustmc-host-debug-apk` artifact from a successful run.

Local: `gradle assembleDebug`

## Layout
- `app/`: Android manager UI
- `rust-core/`: Rust profile/state scaffold
- `.github/workflows/android.yml`: CI APK build

## Roadmap
JNI integration, Android-compatible JVM/runtime research, safe JAR import, real process lifecycle/logging, loader/version matrix, plugin/mod management and compatibility tests.
