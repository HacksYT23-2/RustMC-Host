package dev.rustmchost

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL

object ModrinthClient {
    data class Project(
        val id: String,
        val slug: String,
        val title: String,
        val description: String,
        val projectType: String,
        val downloads: Long
    )

    data class FileVersion(
        val name: String,
        val versionNumber: String,
        val gameVersions: List<String>,
        val loaders: List<String>,
        val fileName: String,
        val downloadUrl: String,
        val size: Long,
        val sha1: String? = null
    )

    private const val API = "https://api.modrinth.com/v2"
    private const val USER_AGENT = "HacksYT23/RustMC-Host/0.4.0 (https://github.com/HacksYT23-2/RustMC-Host)"

    private fun getText(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 45000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.setRequestProperty("Accept", "application/json")
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Modrinth API returned HTTP ${connection.responseCode}")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    fun search(query: String, projectType: String): List<Project> {
        val safeType = projectType.lowercase()
        require(safeType in setOf("mod", "plugin", "modpack", "datapack", "resourcepack"))
        val encoded = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        val facets = URLEncoder.encode("[[\"project_type:$safeType\"]]", "UTF-8")
        val root = JSONObject(getText("$API/search?query=$encoded&facets=$facets&limit=30&index=relevance"))
        val hits = root.getJSONArray("hits")
        return (0 until hits.length()).map { index ->
            val item = hits.getJSONObject(index)
            Project(
                id = item.getString("project_id"),
                slug = item.optString("slug"),
                title = item.optString("title", item.optString("slug")),
                description = item.optString("description"),
                projectType = item.optString("project_type", safeType),
                downloads = item.optLong("downloads")
            )
        }
    }

    fun project(identifier: String): Project {
        require(identifier.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid Modrinth project identifier" }
        val item = JSONObject(getText("$API/project/$identifier"))
        return Project(
            id = item.getString("id"),
            slug = item.optString("slug", identifier),
            title = item.optString("title", item.optString("slug", identifier)),
            description = item.optString("description"),
            projectType = item.optString("project_type", "mod"),
            downloads = item.optLong("downloads")
        )
    }

    fun versions(project: Project, gameVersion: String, loader: String): List<FileVersion> {
        val root = JSONArray(getText("$API/project/${project.id}/version"))
        val result = mutableListOf<FileVersion>()
        for (index in 0 until root.length()) {
            val item = root.getJSONObject(index)
            val gameVersions = stringArray(item.optJSONArray("game_versions"))
            val loaders = stringArray(item.optJSONArray("loaders"))
            if (gameVersion.isNotBlank() && gameVersion !in gameVersions) continue
            if (loader.isNotBlank() && loaders.none { it.equals(loader, true) }) continue
            val files = item.optJSONArray("files") ?: continue
            val primary = (0 until files.length()).map { files.getJSONObject(it) }
                .firstOrNull { it.optBoolean("primary", false) }
                ?: if (files.length() > 0) files.getJSONObject(0) else null
                ?: continue
            result.add(
                FileVersion(
                    name = item.optString("name", project.title),
                    versionNumber = item.optString("version_number"),
                    gameVersions = gameVersions,
                    loaders = loaders,
                    fileName = primary.optString("filename"),
                    downloadUrl = primary.optString("url"),
                    size = primary.optLong("size"),
                    sha1 = primary.optJSONObject("hashes")?.optString("sha1")
                        ?.takeIf { it.matches(Regex("[0-9a-fA-F]{40}")) }
                )
            )
        }
        return result
    }

    private fun stringArray(array: JSONArray?): List<String> =
        if (array == null) emptyList() else (0 until array.length()).map { array.optString(it) }

    fun download(version: FileVersion, destinationDirectory: File): File {
        val filename = version.fileName.substringAfterLast('/').substringAfterLast('\\')
        require(filename.matches(Regex("[A-Za-z0-9._+ -]{1,180}"))) { "Unsafe download filename" }
        require(version.downloadUrl.startsWith("https://")) { "Modrinth download URL must use HTTPS" }
        destinationDirectory.mkdirs()
        val destination = File(destinationDirectory, filename)
        val partial = File(destinationDirectory, filename + ".part")
        val connection = URL(version.downloadUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 120000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", USER_AGENT)
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Download failed with HTTP ${connection.responseCode}")
            }
            val declared = connection.contentLengthLong
            if (declared > 250L * 1024 * 1024) throw IllegalStateException("Download is larger than the 250 MB safety limit")
            var total = 0L
            val digest = java.security.MessageDigest.getInstance("SHA-1")
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        digest.update(buffer, 0, count)
                        if (total > 250L * 1024 * 1024) throw IllegalStateException("Download exceeded the 250 MB safety limit")
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (total == 0L) throw IllegalStateException("Downloaded file was empty")
            if (version.size > 0L && total != version.size) {
                throw IllegalStateException("Downloaded file size mismatch: expected ${version.size} bytes, received $total")
            }
            val actualSha1 = digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, "0") }
            if (version.sha1 != null && !actualSha1.equals(version.sha1, true)) {
                throw IllegalStateException("Modrinth SHA-1 verification failed; the downloaded file was discarded")
            }
            if (destination.exists()) throw IllegalStateException("A file named $filename is already installed")
            if (!partial.renameTo(destination)) throw IllegalStateException("Could not move downloaded file into place")
            return destination
        } catch (e: Exception) {
            partial.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }
}
