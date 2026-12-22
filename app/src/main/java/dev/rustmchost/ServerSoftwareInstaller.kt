package dev.rustmchost

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipFile

object ServerSoftwareInstaller {
    data class Result(val software: String, val minecraftVersion: String, val forgeId: String? = null)

    private const val MOJANG_MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    private const val PAPER_API = "https://fill.papermc.io/v3"
    private const val PURPUR_API = "https://api.purpurmc.org/v2/purpur"
    private const val FABRIC_META = "https://meta.fabricmc.net/v2"
    private const val FORGE_MAVEN_METADATA = "https://maven.minecraftforge.net/net/minecraftforge/forge/maven-metadata.xml"
    private const val USER_AGENT =
        "RustMC-Host/0.4.2 (https://github.com/HacksYT23-2/RustMC-Host)"
    private const val CONNECT_TIMEOUT_MS = 30000
    private const val METADATA_TIMEOUT_MS = 90000
    private const val DOWNLOAD_TIMEOUT_MS = 300000
    private const val MAX_SERVER_ARTIFACT_BYTES = 1024L * 1024L * 1024L

    private fun openConnection(url: String, accept: String, readTimeout: Int): HttpURLConnection {
        require(url.startsWith("https://")) { "Refusing non-HTTPS server software URL: " + url }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            this.readTimeout = readTimeout
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", accept)
        }
    }

    private fun errorDetails(connection: HttpURLConnection): String {
        val code = try { connection.responseCode } catch (_: Exception) { -1 }
        val finalUrl = try { connection.url.toString() } catch (_: Exception) { "unknown URL" }
        val contentType = try { connection.contentType ?: "unknown content type" } catch (_: Exception) { "unknown content type" }
        val body = try {
            val stream = connection.errorStream ?: connection.inputStream
            stream.bufferedReader().use { it.readText().take(1800) }
        } catch (_: Exception) {
            try { connection.responseMessage ?: "No response body" } catch (_: Exception) { "No response body" }
        }
        return "HTTP " + code + " from " + finalUrl + " (" + contentType + "): " + body
    }

    private fun getText(url: String): String {
        val connection = openConnection(url, "application/json, application/xml, text/xml;q=0.9, */*;q=0.8", METADATA_TIMEOUT_MS)
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Server software catalog request failed: " + errorDetails(connection))
            }
            val finalUrl = connection.url.toString()
            if (!finalUrl.startsWith("https://")) {
                throw SecurityException("Provider redirected the catalog request to a non-HTTPS URL")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun getArray(url: String, provider: String): JSONArray {
        val response = getText(url)
        try {
            return JSONArray(response)
        } catch (arrayError: Exception) {
            try {
                val error = JSONObject(response)
                val message = error.optString("message").ifBlank {
                    error.optString("error").ifBlank { response.take(1200) }
                }
                throw IllegalStateException(provider + " API returned an error: " + message, arrayError)
            } catch (objectError: IllegalStateException) {
                throw objectError
            } catch (_: Exception) {
                throw IllegalStateException(
                    provider + " API returned an unexpected response: " + response.take(1200),
                    arrayError
                )
            }
        }
    }

    private fun paperSupportedVersions(): Set<String> {
        val root = JSONObject(getText("$PAPER_API/projects/paper"))
        val groups = root.optJSONObject("versions")
            ?: throw IllegalStateException("PaperMC version catalog has no versions field")
        val supported = linkedSetOf<String>()
        val keys = groups.keys()
        while (keys.hasNext()) {
            val group = groups.optJSONArray(keys.next()) ?: continue
            for (index in 0 until group.length()) {
                val item = group.optJSONObject(index)
                val id = item?.optJSONObject("version")?.optString("id")
                    ?: item?.optString("id")
                    ?: group.optString(index)
                if (id.isNotBlank() && id != "null") supported.add(id)
            }
        }
        if (supported.isEmpty()) throw IllegalStateException("PaperMC returned an empty version catalog")
        return supported
    }

    private fun requirePaperVersionAvailable(version: String) {
        val supported = paperSupportedVersions()
        if (version in supported) return
        if (version == "1.8.9") {
            throw IllegalStateException(
                "PaperMC does not publish a Paper server build for Minecraft 1.8.9. " +
                    "The legacy Paper archive contains 1.8.8, not 1.8.9. " +
                    "Choose Paper 1.8.8 if that version suits your server, or use Vanilla/another provider for 1.8.9."
            )
        }
        throw IllegalStateException(
            "PaperMC does not list Minecraft " + version + " as a supported Paper build version. " +
                "Use Browse all Minecraft versions to select a version published by Paper."
        )
    }

    private fun isValidJar(file: File): Boolean {
        if (!file.isFile || file.length() < 4L) return false
        return try {
            ZipFile(file).use { zip -> zip.entries().hasMoreElements() }
        } catch (_: Exception) {
            false
        }
    }

    private fun download(url: String, destination: File, progress: (String) -> Unit) {
        require(url.startsWith("https://")) { "Refusing non-HTTPS server software download URL" }
        destination.parentFile?.let {
            if (!it.exists() && !it.mkdirs()) throw IllegalStateException("Cannot create server directory: " + it.absolutePath)
        }
        val partial = File(destination.parentFile, destination.name + ".part")
        partial.delete()
        val connection = openConnection(url, "application/java-archive, application/octet-stream, */*;q=0.8", DOWNLOAD_TIMEOUT_MS)
        try {
            progress("Connecting to " + URL(url).host + "…")
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Server software download failed: " + errorDetails(connection))
            }
            val finalUrl = connection.url.toString()
            if (!finalUrl.startsWith("https://")) {
                throw SecurityException("Provider redirected the download to a non-HTTPS URL: " + finalUrl)
            }
            val contentType = connection.contentType?.lowercase().orEmpty()
            if (contentType.contains("text/html")) {
                throw IllegalStateException(
                    "Provider returned an HTML page instead of a server JAR (" + contentType +
                        "). Final URL: " + finalUrl
                )
            }
            val total = connection.contentLengthLong
            if (total > MAX_SERVER_ARTIFACT_BYTES) {
                throw IllegalStateException("Server artifact is unexpectedly large: " + total + " bytes")
            }

            var copied = 0L
            var lastReported = 0L
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        copied += count
                        if (copied > MAX_SERVER_ARTIFACT_BYTES) {
                            throw IllegalStateException("Server software download exceeded the 1 GiB safety limit")
                        }
                        output.write(buffer, 0, count)
                        if (copied - lastReported >= 1024L * 1024L) {
                            lastReported = copied
                            val percent = if (total > 0L) (copied * 100L / total).toInt().coerceIn(0, 100) else -1
                            progress(
                                if (percent >= 0) "Downloading… " + percent + "% (" +
                                    (copied / (1024 * 1024)) + " MB)" else
                                    "Downloading… " + (copied / (1024 * 1024)) + " MB"
                            )
                        }
                    }
                }
            }
            if (copied == 0L) throw IllegalStateException("Provider returned an empty server download")
            if (total > 0L && copied != total) {
                throw IllegalStateException(
                    "Incomplete server download: received " + copied + " of " + total + " bytes"
                )
            }
            progress("Validating downloaded server JAR…")
            if (!isValidJar(partial)) {
                val prefix = try {
                    partial.inputStream().use { input ->
                        val bytes = ByteArray(160)
                        val count = input.read(bytes)
                        if (count > 0) String(bytes, 0, count, Charsets.UTF_8).replace(Regex("[\\r\\n\\t]+"), " ").take(120)
                        else "empty response"
                    }
                } catch (_: Exception) { "unreadable response" }
                throw IllegalStateException(
                    "Provider response was not a valid JAR/ZIP file. Content-Type: " + contentType +
                        "; final URL: " + finalUrl + "; response begins: " + prefix
                )
            }
            if (destination.exists() && !destination.delete()) {
                throw IllegalStateException("Cannot replace existing server JAR")
            }
            if (!partial.renameTo(destination)) {
                throw IllegalStateException("Cannot move validated server JAR into place")
            }
            progress("Download and JAR validation complete")
        } catch (e: Exception) {
            partial.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    private fun safeSegment(value: String, allowSpaces: Boolean = false): String {
        val clean = value.trim()
        val pattern = if (allowSpaces) Regex("[A-Za-z0-9 ._-]{1,64}") else Regex("[A-Za-z0-9._-]{1,64}")
        require(clean.matches(pattern)) { "Invalid version or build: " + value }
        return clean
    }

    private fun encodePathSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun compareForgeBuilds(left: String, right: String): Int {
        val leftParts = Regex("""\d+|[A-Za-z]+""").findAll(left).map { it.value }.toList()
        val rightParts = Regex("""\d+|[A-Za-z]+""").findAll(right).map { it.value }.toList()
        for (index in 0 until maxOf(leftParts.size, rightParts.size)) {
            val a = leftParts.getOrNull(index) ?: return -1
            val b = rightParts.getOrNull(index) ?: return 1
            val aNumber = a.toLongOrNull()
            val bNumber = b.toLongOrNull()
            val compared = when {
                aNumber != null && bNumber != null -> aNumber.compareTo(bNumber)
                aNumber != null -> 1
                bNumber != null -> -1
                else -> a.compareTo(b, ignoreCase = true)
            }
            if (compared != 0) return compared
        }
        return 0
    }

    private fun resolveForgeBuild(minecraftVersion: String): String {
        val metadata = getText(FORGE_MAVEN_METADATA)
        val pattern = Regex(
            """<version>\\s*${Regex.escape(minecraftVersion)}-([^<\\s]+)\\s*</version>"""
        )
        val builds = pattern.findAll(metadata)
            .map { it.groupValues[1].trim() }
            .filter { it.matches(Regex("[0-9][A-Za-z0-9._+-]{0,48}")) }
            .distinct()
            .toList()
        val selected = builds.reduceOrNull { current, candidate ->
            if (compareForgeBuilds(candidate, current) > 0) candidate else current
        } ?: throw IllegalStateException(
            "Forge has no published installer build for Minecraft $minecraftVersion. " +
                "Enter a Forge build manually or choose another Minecraft version."
        )
        return safeSegment(selected)
    }

    fun installFabricWithLoaderVersion(
        minecraftVersion: String,
        loaderVersionInput: String,
        serverDirectory: File,
        progress: (String) -> Unit
    ): Result {
        val version = safeSegment(minecraftVersion, allowSpaces = true)
        val loaderVersion = safeSegment(loaderVersionInput)
        val encodedVersion = encodePathSegment(version)
        progress("Validating Fabric loader " + loaderVersion + " for Minecraft " + version + "…")
        val compatible = getArray("$FABRIC_META/versions/loader/$encodedVersion/$loaderVersion", "Fabric")
        if (compatible.length() == 0) {
            throw IllegalStateException("Fabric loader " + loaderVersion + " is not compatible with Minecraft " + version)
        }
        val installers = getArray("$FABRIC_META/versions/installer", "Fabric")
        var installerVersion = ""
        for (index in 0 until installers.length()) {
            val item = installers.getJSONObject(index)
            if (item.optBoolean("stable", false)) {
                installerVersion = item.getString("version")
                break
            }
        }
        if (installerVersion.isBlank() && installers.length() > 0) {
            installerVersion = installers.getJSONObject(0).optString("version")
        }
        if (installerVersion.isBlank()) throw IllegalStateException("Fabric did not publish an installer version")
        val url = "$FABRIC_META/versions/loader/$encodedVersion/$loaderVersion/$installerVersion/server/jar"
        download(url, File(serverDirectory, "server.jar"), progress)
        return Result("FABRIC", version)
    }

    fun install(
        context: Context,
        software: String,
        minecraftVersion: String,
        forgeBuild: String,
        serverDirectory: File,
        javaBinary: File?,
        progress: (String) -> Unit
    ): Result {
        val version = safeSegment(minecraftVersion, allowSpaces = software == "FABRIC")
        val target = File(serverDirectory, "server.jar")
        when (software) {
            "VANILLA" -> {
                progress("Looking up official Minecraft server " + version + "…")
                val manifest = JSONObject(getText(MOJANG_MANIFEST))
                val versions = manifest.getJSONArray("versions")
                val metadataUrl = (0 until versions.length()).map { versions.getJSONObject(it) }
                    .firstOrNull { it.optString("id") == version }?.optString("url")
                    ?: throw IllegalStateException("Minecraft version " + version + " is not in the official manifest")
                val metadata = JSONObject(getText(metadataUrl))
                val serverUrl = metadata.optJSONObject("downloads")?.optJSONObject("server")?.optString("url")
                if (serverUrl.isNullOrBlank()) {
                    throw IllegalStateException(
                        "Minecraft " + version + " is listed by Mojang, but Mojang does not publish a dedicated server JAR for this version."
                    )
                }
                download(serverUrl, target, progress)
                return Result(software, version)
            }
            "PAPER" -> {
                progress("Checking whether PaperMC publishes a build for " + version + "…")
                requirePaperVersionAvailable(version)
                progress("Looking up Paper builds for " + version + "…")
                val encodedVersion = encodePathSegment(version)
                val builds = getArray("$PAPER_API/projects/paper/versions/$encodedVersion/builds", "PaperMC")
                var stableUrl: String? = null
                var fallbackUrl: String? = null
                for (index in 0 until builds.length()) {
                    val build = builds.getJSONObject(index)
                    val candidate = build.optJSONObject("downloads")
                        ?.optJSONObject("server:default")?.optString("url")
                    if (!candidate.isNullOrBlank()) {
                        if (fallbackUrl == null) fallbackUrl = candidate
                        if (build.optString("channel") == "STABLE") {
                            stableUrl = candidate
                            break
                        }
                    }
                }
                val selectedUrl = stableUrl ?: fallbackUrl
                    ?: throw IllegalStateException("Paper has no downloadable build for Minecraft " + version)
                progress(
                    if (stableUrl != null) "Downloading stable Paper " + version + "…"
                    else "No stable Paper build exists for " + version + ". Downloading its available preview build…"
                )
                download(selectedUrl, target, progress)
                return Result(software, version)
            }
            "PURPUR" -> {
                progress("Downloading latest Purpur build for " + version + "…")
                download(PURPUR_API + "/" + encodePathSegment(version) + "/latest/download", target, progress)
                return Result(software, version)
            }
            "FABRIC" -> {
                progress("Looking up Fabric loader for " + version + "…")
                val encodedVersion = encodePathSegment(version)
                val loaders = getArray("$FABRIC_META/versions/loader/$encodedVersion", "Fabric")
                if (loaders.length() == 0) throw IllegalStateException("No Fabric loader found for Minecraft " + version)
                val loaderVersion = loaders.getJSONObject(0).getJSONObject("loader").getString("version")
                val installers = getArray("$FABRIC_META/versions/installer", "Fabric")
                var installerVersion = ""
                for (index in 0 until installers.length()) {
                    val item = installers.getJSONObject(index)
                    if (item.optBoolean("stable", false)) {
                        installerVersion = item.getString("version")
                        break
                    }
                }
                if (installerVersion.isBlank() && installers.length() > 0) {
                    installerVersion = installers.getJSONObject(0).optString("version")
                }
                if (installerVersion.isBlank()) throw IllegalStateException("Fabric did not publish an installer version")
                val url = "$FABRIC_META/versions/loader/$encodedVersion/$loaderVersion/$installerVersion/server/jar"
                download(url, target, progress)
                return Result(software, version)
            }
            "FORGE" -> {
                val build = if (forgeBuild.isBlank()) {
                    progress("Finding the latest Forge build for Minecraft $version…")
                    resolveForgeBuild(version)
                } else {
                    safeSegment(forgeBuild)
                }
                require(javaBinary != null && javaBinary.isFile) { "Install the selected Java runtime before installing Forge" }
                val forgeId = "$version-$build"
                val installer = File(serverDirectory, "forge-installer.jar")
                val installerUrl = "https://maven.minecraftforge.net/net/minecraftforge/forge/$forgeId/forge-$forgeId-installer.jar"
                progress("Downloading Forge installer " + forgeId + "…")
                download(installerUrl, installer, progress)
                progress("Running Forge server installer. This may take a while…")
                val installLog = File(serverDirectory, "forge-install.log")
                val processBuilder = RuntimeInstaller.javaProcessBuilder(
                    context, javaBinary, listOf("-jar", installer.absolutePath, "--installServer"), serverDirectory
                )
                val process = processBuilder.start()
                val output = java.util.concurrent.atomic.AtomicReference("")
                val reader = Thread {
                    try {
                        installLog.outputStream().bufferedWriter().use { writer ->
                            process.inputStream.bufferedReader().forEachLine { line ->
                                writer.write(line)
                                writer.newLine()
                                writer.flush()
                                progress(line.take(180))
                            }
                        }
                    } catch (e: Exception) {
                        output.set(e.message ?: "Failed to read Forge installer output")
                    }
                }.apply { isDaemon = true; name = "RustMC-Forge-installer-output"; start() }
                val exit = if (process.waitFor(15, java.util.concurrent.TimeUnit.MINUTES)) {
                    reader.join(5000)
                    process.exitValue()
                } else {
                    process.destroy()
                    if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
                    reader.join(2000)
                    -1
                }
                if (exit == -1) {
                    throw IllegalStateException("Forge installer timed out after 15 minutes. Log: ${installLog.absolutePath}")
                }
                if (output.get().isNotBlank()) progress(output.get())
                installer.delete()
                val argsFile = File(serverDirectory, "libraries/net/minecraftforge/forge/$forgeId/unix_args.txt")
                if (exit != 0 || !argsFile.isFile) {
                    val tail = try { installLog.readLines().takeLast(30).joinToString("\n") } catch (_: Exception) { "No installer log available" }
                    throw IllegalStateException("Forge install failed (exit " + exit + "). " + tail)
                }
                return Result(software, version, forgeId)
            }
            else -> throw IllegalArgumentException("Unsupported server software: " + software)
        }
    }
}
