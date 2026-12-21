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
- Import a backup as a separate, isolated server profile. The migration screen lets you choose the profile name, Minecraft version, server software and Java selection; it resets EULA acceptance and disables scheduled backups until reviewed.
- Optionally sync a daily backup to a folder selected through Android's Storage Access Framework. This works with document providers that support create, write and rename operations. Uploads are staged under a temporary name and renamed only after the transfer completes.
- Schedule a daily local backup per profile with Android WorkManager. Scheduled backups wait until the server process is stopped; manual backup and restore also require a stopped server for safer world consistency.
- Local backup archives exclude console/task logs, transient scheduled-command queues, caches, partial downloads and symlinks.
- Import, export, duplicate, switch and delete individual world folders. The manager detects worlds using `level.dat` and updates `level-name` in `server.properties` when a world is selected.

## Modrinth browser

- Search Modrinth mods, plugins, modpacks, datapacks and resource packs.
- Filter version results by Minecraft version and loader where the project exposes that metadata.
- Download selected compatible files into the active server profile's mods, plugins, modpacks, datapacks or resourcepacks directory.
- Downloads require HTTPS, reject duplicate names, enforce a 250 MB size limit, verify the advertised file size and verify Modrinth SHA-1 hashes when supplied.
- Install server-side `.mrpack` modpacks for Fabric and Forge. The installer reads pack dependencies, installs the declared server loader, downloads required server files, skips client-only and optional entries, verifies file SHA-1 hashes, and applies `overrides/` and `server-overrides/` safely. NeoForge and Quilt packs are detected but not installed automatically yet.
- Tracked Modrinth mods and plugins can be checked for newer compatible releases. Updates are downloaded to staging, verified, then installed only after the server is stopped; the prior file is preserved in app-private rollback history.
- The Mod rollback screen can restore a saved prior mod/plugin file and preserves the currently installed file before swapping it back.
- Resource packs are saved locally; the server's resource-pack URL still needs to be configured separately.

## Player tools and diagnostics

- Send common kick, ban, pardon, OP, de-OP and whitelist commands from a player-management form.
- Review device available RAM, total RAM, free storage, battery temperature and runtime ABI.
- Live performance monitor shows device RAM/load trends, device load average, app PSS, active profile/world storage and battery temperature. The service publishes each running server PID; where Android permits `/proc` reads, the panel also samples that Java child process RSS and CPU share. Restricted `/proc` values are reported as unavailable.
- Network diagnostics display the active transport, local addresses, the outbound public IP, NAT hints and whether the configured port can be bound locally when the server is stopped. This is not an external Minecraft connectivity test; UPnP forwarding is not configured automatically.
- Crash Analyzer ranks common memory, port, Java mismatch, native linker, Mixin, mod-loading, missing dependency, archive corruption, EULA and filesystem failure signatures, with evidence and suggested next steps. Findings are heuristic, not a guaranteed root-cause diagnosis.
- Player Activity scans the recent server log for join/leave events and shows each player's most recent event and counts within the scanned log window. Online counts are only estimated while the server is running; this is not UUID-based identity or exact playtime tracking.
- Performance Advisor evaluates available device RAM, configured Xms/Xmx, view/simulation distance, CPU core count and battery temperature, then suggests configuration changes. It never changes settings automatically.
- Server process launches, unexpected exits, start failures, and successful manual/automated local and cloud backups are written to a per-profile event log and shown as Android notifications when notification permission is available.
- Cloud backup uploads compare the local archive's SHA-256 digest with a reopened copy from the selected document provider before reporting success.

## Scheduled server tasks

- Create per-profile recurring console commands with a 1, 2, 4, 6, 12 or 24 hour interval. Examples include `save-all flush`, scheduled `say` announcements and the special `restart` action, which announces, saves, stops and relaunches the active server.
- Android WorkManager runs the scheduler in the background and may defer execution for battery and system policy reasons. It is not an exact-time scheduler.
- A task is queued only when its server is already running. RustMC Host never starts a stopped server just to execute a scheduled command.
- Queued commands are delivered by the server service on its next monitor cycle. Task history is written to a per-profile log.
- Commands run with the Minecraft server console's permissions. Only schedule commands you trust.
- Server lifecycle and crash events are recorded in the profile event history; Android notifications are best-effort and may be hidden when notification permission is denied.

## Profile migration and cloud backups

- Use Backups → Browse backups → Import as new profile to migrate a server backup without replacing an existing profile.
- For cloud/document sync, select a destination folder through Android's document picker. The selected document provider must grant read/write access and support temporary document creation and rename.
- Cloud sync runs on a best-effort daily WorkManager schedule with a connected-network constraint. Android may defer work. A server that is actively running is not snapshotted.
- A successful upload depends on the selected document provider. Keep a second backup for important worlds.

## Java runtimes

- Select Java 8, 17, 21, 22 or 25 per profile. The runtime manager shows which packages are actually published for the device ABI instead of advertising unavailable downloads.
- The current HostCraft Android catalog publishes Java 8, 17 and 21 for ARM32, ARM64, x86 and x86_64. Java 25 is published for ARM32, ARM64 and x86_64; there is no Java 25 x86 package. Java 22 is manual-only because no Java 22 package is published by HostCraft.
- Runtime paths are ABI-specific: `files/runtime/java-<major>-<abi>-openjdk/bin/java`. The legacy ARM64 `java-<major>-openjdk/bin/java` path is still detected for existing profiles.
- Java 8 uses an architecture-specific native-library layout (`lib/<abi>/server`); modern runtimes use `lib/server`. The app adds both layouts to `LD_LIBRARY_PATH` when checking a runtime, launching a Minecraft process, or running the Forge installer.
- Every downloaded runtime is checked against HostCraft's published SHA-256, extracted into staging, launched with `java -version`, and checked against the requested major before it is selected. An unsuccessful replacement restores the previous runtime.
- Existing/manual runtimes are also version-checked before selection and server launch. Minecraft's minimum Java requirement is checked at installation and startup, including background/multi-profile starts.
- Release guidance: Java 8 for common Minecraft 1.12–1.16.5 versions; Java 17 for 1.17–1.20.4; Java 21 for 1.20.5–1.21.x; Java 25 for Minecraft 26.x. Mojang confirms Java 21 for 1.20.5 and Java 25 for 26.1. Minecraft 1.17's minimum is Java 16, so the bundled Java 17 is the supported recommendation. Unknown future version families and snapshots are not guessed; choose Java manually. Modpacks, Forge builds and third-party forks can have their own requirements.
- Java 22 and unsupported Java 25 x86 profiles can only run if a compatible runtime is supplied manually. The app reports the missing package rather than silently trying another Java major.
- Apply low-memory, balanced and performance JVM presets, then adjust heap sizes and flags manually.

## Profile templates and console workflow

- Create blank, Vanilla Survival, Paper SMP, Purpur SMP, Fabric Modded or Forge Modded profile templates.
- Templates prefill software type, Minecraft version, Java recommendation and baseline gameplay/memory settings. Server software still needs to be downloaded and the EULA explicitly accepted.
- Export an active profile as a portable JSON template and import a shared JSON template as a new profile. Templates contain configuration only; they do not include worlds, server JARs, Java runtimes, port assignments, cloud destinations or EULA acceptance.
- Imported JVM flags are restricted to safe -XX option tokens; the importer validates software, Minecraft version, Java major, heap sizes, player limits and render distances. Each imported profile receives an unused local port.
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

- GitHub Actions runs the Java compatibility unit-test matrix, validates Android compilation and APK packaging, and verifies the four packaged native C++ runtime ABIs. It does not launch each downloaded JRE on every device ABI or prove server startup, cloud-provider compatibility, backup restoration on-device, or player connectivity.
- Runtime install, process launch, EULA acceptance, server boot, graceful stop, command input, and networking still require testing in Waydroid or on a physical Android device.
- The server-software installer does not currently pin all upstream download checksums. Modrinth downloads verify expected size and SHA-1 when the provider supplies them.
- Player and TPS metrics are parsed from console output. TPS is only available from server software that provides the `tps` command (currently requested for Paper and Purpur).
- Android background limits, battery controls, RAM pressure, thermal throttling, inbound networking, and port forwarding can affect uptime. Network diagnostics cannot distinguish ordinary router NAT from carrier-grade NAT in every topology and cannot prove external reachability.
- Cloud backup support depends on the Android document provider's implementation of create, write and rename operations. WorkManager scheduling is approximate, not a real-time clock.
- Remote SSH/agent management, a hosted web dashboard, friend/team permission sharing, public template marketplace, world map rendering and automatic UPnP mapping are not implemented in this build.
- This is a Java server runner with a Rust profile-validation component, not a Rust Minecraft server engine.

## Build

Download `rustmc-host-debug-apk` from a successful GitHub Actions run. For local builds, install Android NDK `27.2.12479018` with SDK Manager, then run `gradle testDebugUnitTest assembleDebug`. The build stages the NDK's ABI-matched `libc++_shared.so` into the APK and extracts it for child Java processes.

## Layout

- `app/`: Android manager, server software and runtime installers, foreground process service
- `rust-core/`: Rust profile/state validation scaffold
- `.github/workflows/android.yml`: Android APK and Rust CI
