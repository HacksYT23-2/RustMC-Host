# RustMC Host roadmap

This roadmap separates features that already exist in the app, features being added on the 0.5.0 development branch, and work that needs a separate host-side service or more device testing.

## 0.5.0 Operations Center (development branch)

### Implemented in the current branch, pending CI validation

- **Scheduled console tasks:** per-profile recurring commands at 1, 2, 4, 6, 12 or 24 hour intervals, including a special graceful save/stop/relaunch action. WorkManager may defer them; commands are only queued while the selected server is already running.
- **Crash Analyzer:** ranked log signatures for memory exhaustion, port conflicts, Java mismatch, native linker failures, mod/mixin problems, missing dependencies, corrupt archives, EULA and filesystem errors.
- **Modrinth update manager:** track installed Modrinth mods/plugins, query compatible releases, verify download size and SHA-1 where provided, replace files only while stopped, and preserve prior versions for rollback.
- **Network diagnostics:** show transport, local addresses, outbound public IP, NAT hints and local port binding. This is not an external reachability test and does not configure UPnP.
- **Cloud/document backup sync:** optional daily copy to an Android document-provider folder. Uploads use a temporary remote document and rename after transfer. Providers must support create, write and rename.
- **Profile migration:** import a RustMC Host backup as a new isolated profile without replacing a registered profile; EULA acceptance is reset.
- **Player activity:** parse recent join/leave lines from the current server log. Counts are limited to the scanned log window and are not UUID-based or exact playtime.
- **Portable profile templates:** export safe configuration-only JSON templates and import them as new profiles with validated settings and an unused port.
- **Performance Advisor:** offer RAM, heap, render-distance, CPU-core and battery-temperature suggestions without changing settings automatically.
- **Server event history and notifications:** record process launches, start failures, unexpected exits, and successful manual/local/cloud backups. Cloud uploads are reopened and checked against the local SHA-256 before success is reported. Android notifications depend on notification permission.

### Java runtime compatibility work

- Centralized Java-to-Minecraft compatibility guidance and device ABI package availability.
- Include Java 8's architecture-specific native library directory when running `java -version`, launching servers and running Forge's installer.
- Verify actual Java executable version before selecting/launching it, and transactionally restore a previous runtime if a replacement fails.
- Enforce minimum Java major at server start, including server manager and background service launch paths.
- Unit-test the supported Minecraft version-to-Java mapping and HostCraft package matrix in Android CI before APK packaging.

HostCraft currently publishes Java 8/17/21 for ARM32, ARM64, x86 and x86_64; Java 25 for ARM32, ARM64 and x86_64; no Java 22 archive is published (manual runtime only). Java 25 x86 remains unavailable.

### Existing capabilities retained

- Multiple isolated server profiles and a foreground Java server service.
- Vanilla, Paper, Purpur, Fabric and Forge install flows.
- Java runtime installation and per-profile JVM settings.
- In-app file manager, world tools, local ZIP backup/restore and built-in server templates.
- Modrinth search and server-side Fabric/Forge modpack installation.
- Player administration, command history, live console and device/server performance samples.

## Future work requiring additional architecture

- **Remote server agent / SSH management:** needs a separately deployed agent or SSH client workflow on each host, authenticated pairing, TLS, least-privilege commands, host-side process supervision and connection recovery. The Android app alone cannot manage arbitrary remote machines safely.
- **Web dashboard:** requires a host-side web service, secure account/session management and a documented API. It is not just an embedded WebView.
- **Friend/team access controls:** needs user identity, invitation/revocation, scoped roles and audit logs. Do not expose an unauthenticated server-control endpoint.
- **Multi-device control sync:** cloud ZIP backup is available, but live synchronized profiles, commands and state require a secure account/backend.
- **Public template marketplace:** built-in templates and portable JSON template sharing exist; public publishing, moderation, versioning, signatures and a catalog service are still future work.
- **World map viewer:** requires a supported map renderer or map-generation integration and storage/browser handling for large map tiles.
- **UPnP / external reachability tests:** local diagnostics are present. Router-specific UPnP/NAT-PMP mapping, firewall checks and an independent external connection probe remain future work.
- **Full player analytics:** log-derived player names are available. UUID identity, durable session history and accurate playtime across rotations require structured event persistence.
- **Advanced per-server performance metrics:** Android process RSS/CPU sampling is already best-effort; deeper TPS/MSPT, GC, network and per-world metrics require server-side telemetry or compatible plugins.

## Validation policy

An APK is considered **built** only after the Android build succeeds, **validated in CI** only after the packaging and ABI checks succeed, and **boot-tested on device** only after an actual supported Android device has run the app and server. CI does not prove server software downloads, world restoration, cloud-provider behavior, inbound player connectivity or long-term uptime.
