# RustMC Host

Android app for importing, configuring, and running Minecraft Java server JARs directly on-device. No Termux or external terminal app is used.

## Current implementation
- Android manager UI: import server JAR, configure server name/version, port, Java heap, EULA
- App-private server storage under `filesDir/server`
- In-app Android OpenJDK 21 ARM64 runtime download and XZ/TAR extraction
- App-owned foreground service starts a Java server process with `java -Xmx... -jar server.jar nogui`
- Process stdout/stderr is written to `server/server.log`; console refresh reads it
- Start/stop controls and basic server properties generation
- Rust profile/state validation scaffold and GitHub Actions build/test workflow

## Runtime
The app downloads an Android-specific OpenJDK 21 ARM64 archive from AngelAuraMC's Android OpenJDK build releases on first runtime install. This is a third-party Android OpenJDK port, not desktop Oracle Java. Runtime download/extraction is not bundled into the APK.

## Current limits / verification
- This is a Java server runner with a Rust profile-validation component, not a Rust reimplementation of Minecraft's protocol or server engine.
- The app currently runs Java 21 only. Older/newer Minecraft releases and server loader requirements may need Java 8/17/21/25 selection in future.
- Server JARs, plugins, mods, Java runtime compatibility and phone hardware vary; universal compatibility is not promised.
- Android background limits, OEM battery controls, RAM pressure, thermal throttling, inbound network access, and port forwarding can affect uptime/connectivity.
- Runtime install, process launch, server boot, graceful stop and player connectivity must be device-tested. A successful APK build alone is not proof a Minecraft server boots.

## Build
Android Studio or GitHub Actions → Android APK Build → download `rustmc-host-debug-apk` artifact from a successful run.

Local build: `gradle assembleDebug`

## Layout
- `app/`: Android manager, runtime installer, foreground process service
- `rust-core/`: Rust profile/state validation scaffold
- `.github/workflows/android.yml`: Android APK and Rust CI
