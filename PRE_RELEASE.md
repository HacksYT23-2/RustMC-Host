# RustMC Host 0.4.3 Beta 1

A dedicated server file browser and usability update.

## File manager

- Dedicated full-height browser for the active server profile.
- Folder navigation with parent-folder navigation.
- Search within the current folder.
- Folder and file counts, file sizes and file-type hints.
- Create new text files and folders.
- Import individual files from Android's document picker into the current folder.
- View and edit supported text files up to 1 MB.
- Export, rename and delete files and folders.
- Imports use a temporary file and are moved into place only after a successful copy.
- Existing files are never silently overwritten.
- File imports are blocked while a server is running to avoid changing live server data.

## Server software download reliability

- HTTPS redirect handling and longer provider download timeouts.
- More informative API and HTTP errors for Paper, Purpur, Fabric and Forge.
- Download progress and final response host reporting.
- Validate downloaded JAR/ZIP integrity before replacing the active server file.
- Discard empty, incomplete, HTML or invalid provider responses.

## Testing boundary

GitHub Actions validates Android compilation, APK metadata and packaged native runtime libraries for ARM64, ARM32, x86 and x86_64. It does not prove live provider downloads, file operations on a Nokia C110, Minecraft server startup or player connectivity. Physical-device testing is still required.
