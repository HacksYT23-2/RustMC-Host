# RustMC Host 0.4.2 Beta 1

Server-software download reliability hotfix for RustMC Host 0.4.1 Beta 1.

## Changes

- Explicit HTTPS redirect handling for Paper, Purpur, Fabric, Forge and Vanilla downloads.
- Longer connection and download timeouts for provider APIs and server artifacts.
- A current, identifiable RustMC Host user agent for provider API requests.
- Better parsing of PaperMC and Fabric API error responses.
- Provider hostname, HTTP status, content type and response details in download errors.
- Byte progress reporting during downloads.
- Validation that downloaded files are real JAR/ZIP archives before replacing the active server JAR.
- Incomplete, HTML, empty or invalid downloads are discarded, preserving the previous server file.
- Expanded Forge installer failure output, including the end of its install log.

## Testing boundary

GitHub Actions validates Android compilation, APK metadata and packaged native libraries for ARM64, ARM32, x86 and x86_64. It does not prove that provider downloads succeed from a Nokia C110 network or that Forge completes its installer on the device. Physical-device provider testing is still required.
