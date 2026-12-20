package dev.rustmchost

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object ServerSoftwareInstaller {
    data class Result(val software: String, val minecraftVersion: String, val forgeId: String? = null)

    private const val MOJANG_MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    private const val PAPER_API = "https://fill.papermc.io/v3"
    private const val PURPUR_API = "https://api.purpurmc.org/v2/purpur"
    private const val FABRIC_META = "https://meta.fabricmc.net/v2"

    private fun getText(url: String, userAgent: String = "RustMC-Host/0.1 (https://github.com/HacksYT23-2/RustMC-Host)"): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 30000
        connection.setRequestProperty("User-Agent", userAgent)
        connection.setRequestProperty("Accept", "application/json")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code from $url")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun download(url: String, destination: File, progress: (String) -> Unit) {
        destination.parentFile?.mkdirs()
        val partial = File(destination.parentFile, destination.name + ".part")
        partial.delete()
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 120000
        connection.setRequestProperty("User-Agent", "RustMC-Host/0.1 (https://github.com/HacksYT23-2/RustMC-Host)")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("Download failed: HTTP $code")
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    var copied = 0L
                    while (input.read(buffer).also { read = it } >= 0) {
                        if (read == 0) continue
                        output.write(buffer, 0, read)
                        copied += read
                        if (total > 0) progress("Downloading… ${(copied * 100 / total).toInt()}%")
                    }
                }
            }
            if (partial.length() == 0L) throw IllegalStateException("Downloaded file is empty")
            if (destination.exists() && !destination.delete()) throw IllegalStateException("Cannot replace existing server JAR")
            if (!partial.renameTo(destination)) throw IllegalStateException("Cannot move downloaded file into place")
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
        require(clean.matches(pattern)) { "Invalid version: $value" }
        return clean
    }

    private fun encodePathSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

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
        val compatible = JSONArray(getText("$FABRIC_META/versions/loader/$encodedVersion/$loaderVersion"))
        if (compatible.length() == 0) {
            throw IllegalStateException("Fabric loader " + loaderVersion + " is not compatible with Minecraft " + version)
        }
        val installers = JSONArray(getText("$FABRIC_META/versions/installer"))
        var installerVersion = "0.11.0"
        for (index in 0 until installers.length()) {
            val item = installers.getJSONObject(index)
            if (item.optBoolean("stable", false)) {
                installerVersion = item.getString("version")
                break
            }
        }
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
                progress("Looking up official Minecraft server $version…")
                val manifest = JSONObject(getText(MOJANG_MANIFEST))
                val versions = manifest.getJSONArray("versions")
                val metadataUrl = (0 until versions.length()).map { versions.getJSONObject(it) }
                    .firstOrNull { it.optString("id") == version }?.optString("url")
                    ?: throw IllegalStateException("Minecraft version $version is not in the official manifest")
                val metadata = JSONObject(getText(metadataUrl))
                val serverUrl = metadata.optJSONObject("downloads")?.optJSONObject("server")?.optString("url")
                if (serverUrl.isNullOrBlank()) {
                    throw IllegalStateException("Minecraft $version is listed by Mojang, but Mojang does not publish a dedicated server JAR for this version.")
                }
                download(serverUrl, target, progress)
                return Result(software, version)
            }
            "PAPER" -> {
                progress("Looking up Paper builds for $version…")
                val encodedVersion = encodePathSegment(version)
                val builds = JSONArray(getText("$PAPER_API/projects/paper/versions/$encodedVersion/builds"))
                var stableUrl: String? = null
                var fallbackUrl: String? = null
                for (i in 0 until builds.length()) {
                    val build = builds.getJSONObject(i)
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
                    ?: throw IllegalStateException("Paper has no downloadable build for Minecraft $version")
                progress(if (stableUrl != null) "Downloading stable Paper $version…" else "No stable Paper build exists for $version. Downloading its available preview build…")
                download(selectedUrl, target, progress)
                return Result(software, version)
            }
            "PURPUR" -> {
                progress("Downloading latest Purpur build for $version…")
                download("$PURPUR_API/${encodePathSegment(version)}/latest/download", target, progress)
                return Result(software, version)
            }
            "FABRIC" -> {
                progress("Looking up Fabric loader for $version…")
                val encodedVersion = encodePathSegment(version)
                val loaders = JSONArray(getText("$FABRIC_META/versions/loader/$encodedVersion"))
                if (loaders.length() == 0) throw IllegalStateException("No Fabric loader found for Minecraft $version")
                val loaderVersion = loaders.getJSONObject(0).getJSONObject("loader").getString("version")
                val installers = JSONArray(getText("$FABRIC_META/versions/installer"))
                var installerVersion = "0.11.0"
                for (i in 0 until installers.length()) {
                    val item = installers.getJSONObject(i)
                    if (item.optBoolean("stable", false)) {
                        installerVersion = item.getString("version")
                        break
                    }
                }
                val url = "$FABRIC_META/versions/loader/$encodedVersion/$loaderVersion/$installerVersion/server/jar"
                download(url, target, progress)
                return Result(software, version)
            }
            "FORGE" -> {
                val build = safeSegment(forgeBuild)
                require(javaBinary != null && javaBinary.isFile) { "Install the selected Java runtime before installing Forge" }
                val forgeId = "$version-$build"
                val installer = File(serverDirectory, "forge-installer.jar")
                val installerUrl = "https://maven.minecraftforge.net/net/minecraftforge/forge/$forgeId/forge-$forgeId-installer.jar"
                progress("Downloading Forge installer $forgeId…")
                download(installerUrl, installer, progress)
                progress("Running Forge server installer. This may take a while…")
                val installLog = File(serverDirectory, "forge-install.log")
                val processBuilder = ProcessBuilder(javaBinary.absolutePath, "-jar", installer.absolutePath, "--installServer")
                    .directory(serverDirectory).redirectErrorStream(true)
                val runtimeHome = javaBinary.parentFile?.parentFile
                    ?: throw IllegalStateException("Cannot determine selected Java runtime home")
                val nativeLibraryDir = context.applicationInfo.nativeLibraryDir
                val environment = processBuilder.environment()
                environment["LD_LIBRARY_PATH"] = listOf(
                    nativeLibraryDir,
                    File(runtimeHome, "lib").absolutePath,
                    File(runtimeHome, "lib/server").absolutePath,
                    environment["LD_LIBRARY_PATH"]
                ).filterNotNull().filter { it.isNotBlank() }.distinct().joinToString(File.pathSeparator)
                val process = processBuilder.start()
                installLog.outputStream().bufferedWriter().use { writer ->
                    process.inputStream.bufferedReader().forEachLine { line ->
                        writer.write(line); writer.newLine(); writer.flush()
                        progress(line.take(180))
                    }
                }
                val exit = process.waitFor()
                installer.delete()
                val argsFile = File(serverDirectory, "libraries/net/minecraftforge/forge/$forgeId/unix_args.txt")
                if (exit != 0 || !argsFile.isFile) {
                    throw IllegalStateException("Forge install failed (exit $exit). See forge-install.log")
                }
                return Result(software, version, forgeId)
            }
            else -> throw IllegalArgumentException("Unsupported server software: $software")
        }
    }
}
