# RustMC Host 0.4.1 Beta 1

Java runtime download compatibility hotfix for RustMC Host 0.4.0 Beta 1.

## Java runtime changes

- Read the installed Android system's supported ABI list and select the matching runtime archive.
- Show the architecture, supported ABIs, Android release and API level in the runtime manager.
- Resolve package names from HostCraft's latest GitHub release metadata rather than assuming an asset URL.
- Cache the release catalog for 12 hours.
- Stream downloads to a temporary file with a 10-minute read timeout and byte-progress updates.
- Verify the expected file size and publisher-provided SHA-256 digest before extraction.
- Extract into a unique staging folder, validate archive paths/symlinks, and replace old runtimes with rollback.
- Run the extracted Java binary with -version and the app's native library paths before marking installation complete.
- Return stage-specific error details for catalog lookup, download, checksum, extraction and linker/startup failures.

## Testing boundary

GitHub Actions verifies Kotlin compilation, APK metadata and packaged libc++ libraries for ARM64, ARM32, x86 and x86_64. It does not execute a runtime on a Nokia C110. Actual Java runtime download and Java startup testing on the Nokia C110 are still required.
