# RustMC Host 0.4.4 Beta 1

PaperMC version-catalog compatibility and unsupported-version handling hotfix.

## Fixes

- Parses PaperMC's current Fill API catalog, including version objects and legacy grouped-array responses.
- Checks a Minecraft version against PaperMC's published version list before requesting build metadata.
- Avoids raw PaperMC 404 errors for versions that Paper does not publish.
- Gives a specific explanation when Paper 1.8.9 is requested: the legacy Paper archive has 1.8.8, not 1.8.9.
- Directs users to select a Paper-published version or use another server provider for their desired Minecraft version.

## Testing boundary

GitHub Actions validates Android compilation, APK metadata and packaged native libraries for ARM64, ARM32, x86 and x86_64. It does not prove live PaperMC API behavior on the Nokia C110 or that a server JAR boots and accepts player connections. Physical-device testing remains necessary.
