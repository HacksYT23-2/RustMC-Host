# Modrinth server pack installation

The Windows desktop client accepts standard Modrinth `.mrpack` archives that target Minecraft and use Fabric Loader or Minecraft Forge.

The installer reads `modrinth.index.json`, validates the game and loader dependencies, installs the matching server loader first, then fetches required server-side files. Optional and client-unsupported entries are skipped. `overrides/` and `server-overrides/` are applied to the selected server profile.

Downloads must use HTTPS from Modrinth's CDN, GitHub, raw.githubusercontent.com or GitLab. The installer verifies every required file using the SHA-1 value in the index, enforces 250 MB per-file and 4 GB total extraction limits, validates archive paths against traversal, and stages files before merging them into the profile.

NeoForge and Quilt packs remain unsupported by the Windows preview, matching the current Android loader support.
