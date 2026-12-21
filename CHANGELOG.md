# RustMC Host changelog

## 0.5.0 Beta 1

### Operations Center
- Add recurring per-profile server console tasks with 1, 2, 4, 6, 12 and 24 hour intervals.
- Add a special scheduled graceful restart action that announces to players, runs `save-all flush`, requests a stop and relaunches the server.
- Add per-profile scheduled task history and server lifecycle event history.
- Add Android notifications for server launch/failure/exit and successful backup operations.

### Java runtime compatibility
- Audit the HostCraft Android runtime package matrix for ARM32, ARM64, x86 and x86_64.
- Fix Java 8 native-library lookup by including the architecture-specific `lib/<abi>/server` and JLI directories in runtime checks, server launches and Forge installation.
- Show only downloadable Java versions for the current ABI, while retaining selected/manual-only versions as explicit manual choices.
- Correct Minecraft Java recommendations for 1.17–1.21.x and 26.1+; prevent profiles from starting with a Java major below the detected requirement.
- Automatically install/verify a compatible Java runtime while installing server software and Modrinth modpacks.
- Verify installed Java executables with `java -version`, check the actual major, and restore the previous runtime if a replacement fails validation.
- Add JVM compatibility matrix unit tests to the Android CI workflow.

### Diagnostics and performance
- Add Crash Analyzer rules for Java memory exhaustion, port conflicts, Java compatibility, Mixin/mod loading, missing classes, native linker failures, corrupt archives, EULA and filesystem problems.
- Add network diagnostics for local transport and addresses, outbound public IP, NAT hints and local port availability.
- Avoid a local bind probe while the selected server is already running.
- Add a performance advisor using available RAM, configured Java heap, view/simulation distance, CPU core count and battery temperature.
- Add a player activity screen that estimates recent join/leave activity from server logs.

### Mods and plugins
- Track installed Modrinth mods/plugins per profile.
- Check for compatible newer versions.
- Verify advertised download size and SHA-1 when Modrinth supplies it.
- Stage updates and replace installed files only while the server is stopped.
- Preserve prior mod/plugin files and add a rollback manager.

### Backups and portability
- Add optional daily cloud/document-provider backup sync.
- Upload cloud backups under a temporary name, verify byte count and reopened SHA-256, then finalize the remote filename.
- Notify when manual, scheduled local and cloud backups complete.
- Add backup migration into a new isolated profile with an unused port and fresh EULA acceptance.
- Exclude scheduled command queues and transient task logs from server backups.
- Add configuration-only JSON profile template export/import with strict validation and filtered JVM flags.

### Scope and testing notes
- WorkManager is best-effort; Android may defer scheduled work.
- Network diagnostics do not prove external inbound reachability and do not configure UPnP.
- Player activity is based on recent log text, not UUID-based identity or exact playtime.
- Cloud backup depends on document-provider support for create, write, rename and reopen.
- Remote host agent/SSH management, a hosted web dashboard, team permissions, live multi-device state sync, public template marketplace, world map rendering and automatic router UPnP mapping remain future integrations.
- CI validation does not replace physical-device, provider-specific restore, long-duration hosting or external player-connection testing.
