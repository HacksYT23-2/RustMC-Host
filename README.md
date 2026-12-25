# RustMC Host

Android app for downloading, importing, configuring, and running Minecraft Java server software directly on-device. No Termux or external terminal app is required.

## Server management

- Download official Vanilla server JARs from Mojang's version metadata.
- Download stable Paper builds, latest Purpur builds, and Fabric server launch JARs.
- Install Forge using its official installer; the app launches the generated Forge argument file.
- Import a custom server JAR for other server distributions.
- Create multiple isolated profiles and run more than one server process at the same time. The Server Manager shows per-profile state and lets you switch, start, stop, clone, or inspect server logs. Each profile has its own JAR, worlds, logs, EULA, properties, Java selection, JVM settings, and configuration.
- Configure initial and maximum heap, additional JVM flags, port, MOTD, game mode, difficulty, max players, view distance, simulation distance, online mode, PvP, and command blocks.
- Send commands to the running server from the in-app console.
- Monitor player counts from server output. Paper and Purpur profiles also receive periodic `tps` requests and display the 1m/5m/15m results when the server reports them.
- Runs server sessions inside an app-owned foreground service. Each profile has an independent child process, monitor, console log and bounded restart state. A persistent foreground notification displays the number of running servers.
- Optional automatic restart retries unexpected non-zero exits up to three times with increasing delays. Graceful stops do not restart.
- Optional automatic startup when RustMC Host opens. This setting is off by default.

## Minecraft version browser

- Browse the version catalog for the selected server software instead of memorizing version IDs.
- Vanilla uses Mojang's Java Edition manifest, including release, snapshot, old beta, and old alpha entries. A manifest entry may not have a server download published.
- Paper and Purpur list versions with builds available from their respective projects.
- Fabric lists supported stable and preview game versions.
- Forge lists Minecraft versions with Forge artifacts in Forge Maven metadata.
- The browser is searchable, displays version categories, and still allows manual version entry. Server software availability is controlled by each upstream provider.

## File manager and backups

- Open a full-screen file manager for the active server profile, with folder navigation, search and in-app back.
- Long-press to select several items, then copy, move or delete them. Name clashes are renamed, never overwritten.
- Create files and folders, rename, import several files at once, export a file, and unzip an archive into a new folder.
- View and edit supported UTF-8 text files up to 1 MB.
- Changes other than editing and exporting require the profile's server to be stopped.
- Create ZIP backups of server files, worlds, configuration, mods and plugins. Log files, cache folders and symlinks are excluded.
- Restore a ZIP backup through a separate staging directory with ZIP path-traversal checks and expanded-size limits, then atomically replace the profile. A safety backup is created before restore.
- Import and export RustMC Host backup ZIPs between devices. Imported archives are checked for backup metadata and unsafe paths.
- Schedule a daily automatic backup per profile with Android WorkManager. Scheduled backups wait until the server process is stopped; manual backup and restore also require a stopped server for safer world consistency.
- Import, export, duplicate, switch and delete individual world folders. The manager detects worlds using `level.dat` and updates `level-name` in `server.properties` when a world is selected.

## Modrinth browser

- Search Modrinth mods, plugins, modpacks, datapacks and resource packs.
- Filter version results by Minecraft version and loader where the project exposes that metadata.
- Download selected compatible files into the active server profile's mods, plugins, modpacks, datapacks or resourcepacks directory.
- Downloads require HTTPS, reject duplicate names, and have a 250 MB size limit.
- Install server-side `.mrpack` modpacks for Fabric and Forge. The installer reads pack dependencies, installs the declared server loader, downloads required server files, skips client-only and optional entries, verifies file SHA-1 hashes, and applies `overrides/` and `server-overrides/` safely. NeoForge and Quilt packs are detected but not installed automatically yet.
- Resource packs are saved locally; the server's resource-pack URL still needs to be configured separately.

## Player tools and diagnostics

- Send common kick, ban, pardon, OP, de-OP and whitelist commands from a player-management form.
- Review device available RAM, total RAM, free storage, battery temperature and runtime ABI.
- Live performance monitor shows device RAM/load trends, device load average, app PSS, active profile/world storage and battery temperature. The service publishes each running server PID; where Android permits `/proc` reads, the panel also samples that Java child process RSS and CPU share. Restricted `/proc` values are reported as unavailable.
- Network diagnostics display local network addresses and whether the configured port can be bound locally. A free local port does not prove router or internet reachability; UPnP forwarding and external reachability testing are not implemented yet.
- Scan the latest server log for common Java memory, port, native linker, Mixin, mod-loading, missing-class and permission errors.

## Java runtimes

- Select Java 8, 17, 21, 22, or 25 per profile.
- Get a Java recommendation based on the Minecraft version, with a manual override.
- Apply low-memory, balanced and performance JVM presets, then adjust heap sizes and flags manually.
- The installer selects ARM64, ARM32, x86, or x86_64 assets based on Android's reported ABI.
- HostCraft Android OpenJDK archives are downloaded on demand for Java 8, 17, 21, and 25 where a matching architecture asset exists.
- Java 22 currently requires a compatible runtime supplied manually under the app-private `files/runtime/java-22-<abi>-openjdk/` directory. On ARM64, the legacy `java-22-openjdk` path is also recognized.
- Java recommendations are version-based guidance, not a proof of compatibility for every modpack, Forge build or third-party server fork. The selected Java version remains manually overridable.

## Profile templates and console workflow

- Create blank, Vanilla Survival, Paper SMP, Purpur SMP, Fabric Modded or Forge Modded profile templates.
- Templates prefill software type, Minecraft version, Java recommendation and baseline gameplay/memory settings. Server software still needs to be downloaded and the EULA explicitly accepted.
- Console commands are saved per profile (last 50), can be recalled with keyboard up/down keys, and can be selected from command history.
- Quick commands include listing players and flushing world saves.

## Server software sources

- Vanilla: Mojang version manifest and per-version metadata.
- Paper: PaperMC Downloads Service v3, requesting stable builds with a descriptive User-Agent.
- Purpur: PurpurMC Downloads API.
- Fabric: Fabric Meta API server JAR endpoint.
- Forge: Forge Maven installer, run locally in the profile directory.

Downloads are performed at runtime and are not bundled into the APK. Software availability depends on the upstream project and Minecraft version. Forge installation can take longer because it downloads its required libraries.

## Verification and limitations

- GitHub Actions validates Android compilation and APK packaging only. It does not prove runtime downloads, server startup, server boot, or player connectivity.
- Runtime install, process launch, EULA acceptance, server boot, graceful stop, command input, and networking still require testing in Waydroid or on a physical Android device.
- The software installer does not currently pin all upstream download checksums.
- Player and TPS metrics are parsed from console output. TPS is only available from server software that provides the `tps` command (currently requested for Paper and Purpur).
- Android background limits, battery controls, RAM pressure, thermal throttling, inbound networking, and port forwarding can affect uptime.
- This is a Java server runner with a Rust profile-validation component, not a Rust Minecraft server engine.

## Build

Download `rustmc-host-debug-apk` from a successful GitHub Actions run. For local builds, install Android NDK `27.2.12479018` with SDK Manager, then run `gradle assembleDebug`. The build stages the NDK's ABI-matched `libc++_shared.so` into the APK and extracts it for child Java processes.

## Layout

- `app/`: Android manager, server software and runtime installers, foreground process service
- `rust-core/`: Rust profile/state validation scaffold
- `.github/workflows/android.yml`: Android APK and Rust CI

## Plugins, mods and app updates

- Tools → Plugins & mods browses Modrinth by category, filtered to the profile's server software and Minecraft version. It installs required add-ons too, verifies checksums and removes files.
- The Updates screen installs newer versioned releases from GitHub (nightlies are not offered). To publish one, raise `versionName` and `versionCode` in `app/build.gradle` and push to the `prerelease` branch.
- Updates install only if releases share a signing key. Create it once, keep it private, and never commit it:
  `keytool -genkeypair -keystore rustmc.keystore -alias rustmc -keyalg RSA -keysize 3072 -validity 10000`
  Add its base64 text as the repository secret `RUSTMC_KEYSTORE_BASE64` and its password as `RUSTMC_KEYSTORE_PASSWORD`.
