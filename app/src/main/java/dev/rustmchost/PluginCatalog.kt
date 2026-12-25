package dev.rustmchost

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** Searches and downloads plugins and server mods from Modrinth. */
object PluginCatalog {
    private const val API = "https://api.modrinth.com/v2"
    private const val CDN = "https://cdn.modrinth.com/"
    private const val MAX_BYTES = 250L * 1024 * 1024
    const val PAGE_SIZE = 25

    data class Item(
        val id: String, val title: String, val author: String, val description: String,
        val iconUrl: String, val downloads: Long
    )

    data class Page(val items: List<Item>, val total: Int)

    data class Dependency(val projectId: String, val versionId: String)

    data class Release(
        val projectId: String, val number: String, val type: String, val fileName: String,
        val url: String, val sha1: String, val required: List<Dependency>
    )

    fun search(
        target: PluginRules.Target, query: String, category: String?, gameVersion: String?,
        sort: String, offset: Int
    ): Page {
        val root = JSONObject(
            getText(
                "$API/search?query=" + encode(query) +
                    "&facets=" + encode(PluginRules.facets(target, category, gameVersion)) +
                    "&index=" + encode(sort) + "&offset=" + offset + "&limit=" + PAGE_SIZE
            )
        )
        val hits = root.getJSONArray("hits")
        val items = (0 until hits.length()).map { index ->
            val hit = hits.getJSONObject(index)
            Item(
                id = hit.getString("project_id"),
                title = hit.optString("title"),
                author = hit.optString("author"),
                description = hit.optString("description"),
                iconUrl = if (hit.isNull("icon_url")) "" else hit.optString("icon_url"),
                downloads = hit.optLong("downloads")
            )
        }
        return Page(items, root.optInt("total_hits", items.size))
    }

    /** Compatible versions, newest first. */
    fun releases(projectId: String, target: PluginRules.Target, gameVersion: String?): List<Release> {
        var url = "$API/project/${encode(projectId)}/version?loaders=" +
            encode(PluginRules.jsonStrings(target.loaders))
        if (!gameVersion.isNullOrBlank()) url += "&game_versions=" + encode(PluginRules.jsonStrings(listOf(gameVersion)))
        val array = JSONArray(getText(url))
        return (0 until array.length()).mapNotNull { parse(array.getJSONObject(it)) }
    }

    private fun release(versionId: String): Release? =
        parse(JSONObject(getText("$API/version/${encode(versionId)}")))

    private fun parse(version: JSONObject): Release? {
        val files = version.optJSONArray("files") ?: return null
        val all = (0 until files.length()).map { files.getJSONObject(it) }
        val jars = all.filter { PluginRules.safeFileName(it.optString("filename")) }
        val file = jars.firstOrNull { it.optBoolean("primary") } ?: jars.firstOrNull() ?: return null
        val dependencies = version.optJSONArray("dependencies") ?: JSONArray()
        val required = (0 until dependencies.length()).map { dependencies.getJSONObject(it) }
            .filter { it.optString("dependency_type") == "required" }
            .map {
                Dependency(
                    if (it.isNull("project_id")) "" else it.optString("project_id"),
                    if (it.isNull("version_id")) "" else it.optString("version_id")
                )
            }
        return Release(
            projectId = version.optString("project_id"),
            number = version.optString("version_number"),
            type = version.optString("version_type"),
            fileName = file.optString("filename"),
            url = file.optString("url"),
            sha1 = file.optJSONObject("hashes")?.optString("sha1").orEmpty().lowercase(),
            required = required
        )
    }

    /**
     * The chosen release plus everything it requires, dependencies first.
     * Projects in [installed] are left as they are. Fails before anything is downloaded
     * if a requirement has no compatible version.
     */
    fun plan(chosen: Release, target: PluginRules.Target, gameVersion: String?, installed: Set<String>): List<Release> {
        val ordered = mutableListOf<Release>()
        val seen = mutableSetOf(chosen.projectId)
        fun visit(release: Release, depth: Int) {
            if (depth > 8) throw IOException("The dependency chain is too deep")
            for (dependency in release.required) {
                // A requirement naming neither is hosted outside Modrinth.
                if (dependency.projectId.isBlank() && dependency.versionId.isBlank()) continue
                if (dependency.projectId in seen || dependency.projectId in installed) continue
                val needed = (if (dependency.versionId.isNotBlank()) release(dependency.versionId)
                    else releases(dependency.projectId, target, gameVersion).let { preferred(it) })
                    ?: throw IOException("A required dependency has no compatible version (" +
                        dependency.projectId.ifBlank { dependency.versionId } + ")")
                if (needed.projectId in installed || !seen.add(needed.projectId)) continue
                visit(needed, depth + 1)
            }
            ordered.add(release)
        }
        visit(chosen, 0)
        return ordered
    }

    fun preferred(releases: List<Release>): Release? =
        releases.firstOrNull { it.type == "release" } ?: releases.firstOrNull()

    /** Matches jars by checksum to their Modrinth project, however they were added. */
    fun identify(folder: File): Map<String, String> {
        val jars = folder.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".jar", true) }
        if (jars.isEmpty()) return emptyMap()
        val byHash = jars.associateBy { sha1(it) }
        val body = JSONObject().put("algorithm", "sha1").put("hashes", JSONArray(byHash.keys.toList()))
        val connection = URL("$API/version_files").openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 60000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("User-Agent", "HacksYT23-2/RustMC-Host (https://github.com/HacksYT23-2/RustMC-Host)")
        return try {
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            if (connection.responseCode !in 200..299) throw IOException("Modrinth returned HTTP ${connection.responseCode}")
            val found = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            found.keys().asSequence().mapNotNull { hash ->
                val project = found.getJSONObject(hash).optString("project_id")
                byHash[hash]?.takeIf { project.isNotBlank() }?.let { project to it.name }
            }.toMap()
        } finally {
            connection.disconnect()
        }
    }

    /** Downloads into [folder], verifying the checksum. Never overwrites a different file. */
    fun download(release: Release, folder: File, ownedName: String?, checkStopped: () -> Unit): File {
        if (!release.url.startsWith(CDN)) throw IOException("Unexpected download address")
        if (!PluginRules.safeFileName(release.fileName)) throw IOException("Unsafe file name")
        if (!release.sha1.matches(Regex("[0-9a-f]{40}"))) throw IOException("No checksum for " + release.fileName)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create " + folder.name)
        val destination = File(folder, release.fileName)
        if (destination.exists()) {
            if (sha1(destination) == release.sha1) return destination
            if (release.fileName != ownedName) {
                throw IOException("A different file named ${release.fileName} already exists")
            }
        }
        val partial = File(folder, release.fileName + ".part")
        val connection = open(release.url)
        try {
            var total = 0L
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_BYTES) throw IOException("Download is larger than 250 MB")
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (sha1(partial) != release.sha1) throw IOException("Checksum mismatch for " + release.fileName)
            checkStopped()
            if (!partial.renameTo(destination)) throw IOException("Could not save " + release.fileName)
            return destination
        } finally {
            partial.delete()
            connection.disconnect()
        }
    }

    /** Small project icon, or null. */
    fun icon(url: String): ByteArray? {
        if (!url.startsWith(CDN)) return null
        val connection = open(url)
        return try {
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    if (output.size() > 2 * 1024 * 1024) return null
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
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

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 60000
        connection.setRequestProperty("User-Agent", "HacksYT23-2/RustMC-Host (https://github.com/HacksYT23-2/RustMC-Host)")
        val code = connection.responseCode
        if (code !in 200..299) {
            connection.disconnect()
            throw IOException(if (code == 429) "Modrinth is limiting requests. Wait a minute." else "Modrinth returned HTTP $code")
        }
        return connection
    }

    private fun getText(url: String): String {
        val connection = open(url)
        return try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
