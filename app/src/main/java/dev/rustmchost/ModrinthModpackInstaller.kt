package dev.rustmchost

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipFile

object ModrinthModpackInstaller {
    data class Result(
        val packName: String,
        val minecraftVersion: String,
        val loaderId: String,
        val loaderVersion: String,
        val installedFiles: Int,
        val clientOnlySkipped: Int,
        val optionalSkipped: Int
    )

    private const val MAX_FILE_BYTES = 250L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 4L * 1024 * 1024 * 1024
    private const val USER_AGENT = "HacksYT23/RustMC-Host/0.4.0 (https://github.com/HacksYT23-2/RustMC-Host)"
    private val allowedHosts = setOf(
        "cdn.modrinth.com",
        "github.com",
        "raw.githubusercontent.com",
        "gitlab.com"
    )

    private fun safeTarget(root: File, relativePath: String): File {
        val normalized = relativePath.replace('\\', '/')
        if (normalized.isBlank() || normalized.startsWith("/") ||
            normalized.split('/').any { it == ".." } ||
            Regex("^[A-Za-z]:").containsMatchIn(normalized) ||
            normalized.contains('\u0000')) {
            throw SecurityException("Unsafe modpack path: " + relativePath)
        }
        val target = File(root, normalized)
        if (!target.canonicalPath.startsWith(root.canonicalPath + File.separator)) {
            throw SecurityException("Modpack path escapes the server directory: " + relativePath)
        }
        return target
    }

    private fun trustedDownloadUrl(value: String): String {
        val url = URL(value)
        if (url.protocol != "https" || url.host.lowercase() !in allowedHosts) {
            throw SecurityException("Modpack file URL is not from an approved HTTPS host: " + value)
        }
        return value
    }

    private fun sha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun downloadFile(
        urlValue: String,
        expectedSha1: String,
        expectedSize: Long,
        destination: File,
        totalDownloaded: LongArray,
        progress: (String) -> Unit
    ) {
        val url = trustedDownloadUrl(urlValue)
        if (expectedSha1.isBlank() || !expectedSha1.matches(Regex("[a-fA-F0-9]{40}"))) {
            throw IllegalStateException("Modrinth file does not include a valid SHA-1 hash: " + destination.name)
        }
        if (expectedSize > MAX_FILE_BYTES) {
            throw IllegalStateException("Modrinth file exceeds the 250 MB per-file limit: " + destination.name)
        }
        destination.parentFile?.mkdirs()
        val partial = File(destination.parentFile, destination.name + ".part")
        partial.delete()
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 120000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", USER_AGENT)
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Modrinth file download HTTP " + connection.responseCode)
            }
            val declared = connection.contentLengthLong
            if (declared > MAX_FILE_BYTES) throw IllegalStateException("Download exceeds the per-file safety limit")
            var copied = 0L
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        totalDownloaded[0] += count
                        if (copied > MAX_FILE_BYTES || totalDownloaded[0] > MAX_TOTAL_BYTES) {
                            throw IllegalStateException("Modpack download exceeds the safety size limit")
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (copied == 0L) throw IllegalStateException("Downloaded file was empty: " + destination.name)
            if (expectedSize > 0 && copied != expectedSize) {
                throw IllegalStateException("File size mismatch for " + destination.name)
            }
            if (!sha1(partial).equals(expectedSha1, true)) {
                throw SecurityException("SHA-1 checksum mismatch for " + destination.name)
            }
            if (destination.exists() && !destination.delete()) {
                throw IllegalStateException("Could not replace " + destination.name)
            }
            if (!partial.renameTo(destination)) throw IllegalStateException("Could not finalize " + destination.name)
        } catch (e: Exception) {
            partial.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    data class Metadata(
        val name: String,
        val minecraftVersion: String,
        val loaderId: String,
        val loaderVersion: String
    )

    fun inspect(archive: File): Metadata {
        require(archive.isFile && archive.extension.equals("mrpack", true)) {
            "Select a valid .mrpack Modrinth archive"
        }
        val root = JSONObject(
            ZipFile(archive).use { zip ->
                val index = zip.getEntry("modrinth.index.json")
                    ?: throw IllegalStateException("Modrinth pack is missing modrinth.index.json")
                zip.getInputStream(index).bufferedReader().use { it.readText() }
            }
        )
        if (root.optInt("formatVersion", -1) != 1 || root.optString("game") != "minecraft") {
            throw IllegalStateException("Unsupported Modrinth pack format or game")
        }
        val dependencies = root.optJSONObject("dependencies")
            ?: throw IllegalStateException("Modrinth pack does not specify dependencies")
        val minecraftVersion = dependencies.optString("minecraft")
        if (minecraftVersion.isBlank()) throw IllegalStateException("Modrinth pack does not specify a Minecraft version")
        val loaders = listOf("fabric-loader", "forge", "neoforge", "quilt-loader")
        val loaderId = loaders.firstOrNull { dependencies.optString(it).isNotBlank() }
            ?: throw IllegalStateException("Modrinth pack does not specify a supported server loader")
        val loaderVersion = dependencies.optString(loaderId)
        if (loaderVersion.isBlank()) throw IllegalStateException("Modrinth loader version is missing")
        if (loaderId == "neoforge" || loaderId == "quilt-loader") {
            throw IllegalStateException(
                "This pack requires " + loaderId + " " + loaderVersion +
                    ". RustMC Host does not yet install this loader automatically."
            )
        }
        return Metadata(
            name = root.optString("name", archive.nameWithoutExtension),
            minecraftVersion = minecraftVersion,
            loaderId = loaderId,
            loaderVersion = loaderVersion
        )
    }

    fun install(
        context: Context,
        archive: File,
        serverDirectory: File,
        progress: (String) -> Unit
    ): Result {
        require(archive.isFile && archive.extension.equals("mrpack", true)) {
            "Select a valid .mrpack Modrinth archive"
        }
        serverDirectory.mkdirs()
        val root = JSONObject(
            ZipFile(archive).use { zip ->
                val index = zip.getEntry("modrinth.index.json")
                    ?: throw IllegalStateException("Modrinth pack is missing modrinth.index.json")
                zip.getInputStream(index).bufferedReader().use { it.readText() }
            }
        )
        if (root.optInt("formatVersion", -1) != 1 || root.optString("game") != "minecraft") {
            throw IllegalStateException("Unsupported Modrinth pack format or game")
        }
        val dependencies = root.optJSONObject("dependencies")
            ?: throw IllegalStateException("Modrinth pack does not specify dependencies")
        val minecraftVersion = dependencies.optString("minecraft")
        if (minecraftVersion.isBlank()) throw IllegalStateException("Modrinth pack does not specify a Minecraft version")
        val loaders = listOf("fabric-loader", "forge", "neoforge", "quilt-loader")
        val loaderId = loaders.firstOrNull { !dependencies.optString(it).isNullOrBlank() }
            ?: throw IllegalStateException("Modrinth pack does not specify a supported server loader")
        val loaderVersion = dependencies.optString(loaderId)
        if (loaderId == "neoforge" || loaderId == "quilt-loader") {
            throw IllegalStateException(
                "This pack requires " + loaderId + " " + loaderVersion +
                    ". RustMC Host does not yet install this loader automatically."
            )
        }
        val files = root.optJSONArray("files") ?: throw IllegalStateException("Modrinth pack files list is missing")
        val totalDownloaded = longArrayOf(0L)
        var installed = 0
        var clientOnly = 0
        var optional = 0

        ZipFile(archive).use { zip ->
            for (index in 0 until files.length()) {
                val item = files.getJSONObject(index)
                val serverEnvironment = item.optJSONObject("env")?.optString("server", "required") ?: "required"
                if (serverEnvironment == "unsupported") {
                    clientOnly++
                    continue
                }
                if (serverEnvironment == "optional") {
                    optional++
                    continue
                }
                if (serverEnvironment != "required") {
                    throw IllegalStateException("Unknown Modrinth server environment: " + serverEnvironment)
                }
                val relativePath = item.optString("path")
                val destination = safeTarget(serverDirectory, relativePath)
                val hashes = item.optJSONObject("hashes")
                    ?: throw IllegalStateException("Missing hashes for " + relativePath)
                val sha = hashes.optString("sha1")
                val size = item.optLong("fileSize", 0L)
                val downloads = item.optJSONArray("downloads")
                    ?: throw IllegalStateException("No download URLs for " + relativePath)
                if (downloads.length() == 0) throw IllegalStateException("No download URLs for " + relativePath)
                var lastError: Exception? = null
                var downloaded = false
                for (urlIndex in 0 until downloads.length()) {
                    try {
                        progress("Downloading " + (index + 1) + "/" + files.length() + ": " + File(relativePath).name)
                        downloadFile(
                            downloads.getString(urlIndex), sha, size, destination,
                            totalDownloaded, progress
                        )
                        downloaded = true
                        break
                    } catch (e: Exception) {
                        lastError = e
                        destination.parentFile?.let { File(it, destination.name + ".part").delete() }
                    }
                }
                if (!downloaded) throw lastError ?: IllegalStateException("Could not download " + relativePath)
                installed++
            }

            fun applyOverrides(prefix: String) {
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.name.startsWith(prefix)) continue
                    val relative = entry.name.removePrefix(prefix)
                    if (relative.isBlank()) continue
                    val destination = safeTarget(serverDirectory, relative)
                    if (entry.isDirectory || relative.endsWith("/")) {
                        destination.mkdirs()
                    } else {
                        destination.parentFile?.mkdirs()
                        val partial = File(destination.parentFile, destination.name + ".part")
                        zip.getInputStream(entry).use { input ->
                            FileOutputStream(partial).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                var copied = 0L
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    copied += count
                                    totalDownloaded[0] += count
                                    if (copied > MAX_FILE_BYTES || totalDownloaded[0] > MAX_TOTAL_BYTES) {
                                        throw IllegalStateException("Modrinth overrides exceed the safety size limit")
                                    }
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        if (destination.exists() && !destination.delete()) {
                            partial.delete()
                            throw IllegalStateException("Could not replace override " + relative)
                        }
                        if (!partial.renameTo(destination)) {
                            partial.delete()
                            throw IllegalStateException("Could not install override " + relative)
                        }
                    }
                }
            }

            progress("Applying pack overrides…")
            applyOverrides("overrides/")
            applyOverrides("server-overrides/")
        }

        progress("Modrinth server files installed")
        return Result(
            packName = root.optString("name", archive.nameWithoutExtension),
            minecraftVersion = minecraftVersion,
            loaderId = loaderId,
            loaderVersion = loaderVersion,
            installedFiles = installed,
            clientOnlySkipped = clientOnly,
            optionalSkipped = optional
        )
    }
}
