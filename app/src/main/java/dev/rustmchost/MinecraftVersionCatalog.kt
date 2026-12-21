package dev.rustmchost

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Loads Minecraft versions published by each selected server-software provider.
 * The catalog is fetched when the user opens the version browser, so new releases
 * and snapshots appear without waiting for an app update.
 */
object MinecraftVersionCatalog {
    data class Entry(val id: String, val kind: String)

    private const val MOJANG_MANIFEST =
        "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    private const val PAPER_PROJECT = "https://fill.papermc.io/v3/projects/paper"
    private const val PURPUR_PROJECT = "https://api.purpurmc.org/v2/purpur/"
    private const val FABRIC_GAMES = "https://meta.fabricmc.net/v2/versions/game"
    private const val FORGE_METADATA =
        "https://maven.minecraftforge.net/net/minecraftforge/forge/maven-metadata.xml"

    private fun getText(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 60000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "RustMC-Host/0.1 (https://github.com/HacksYT23-2/RustMC-Host)")
        connection.setRequestProperty("Accept", "application/json, application/xml, text/xml")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("Version catalog HTTP $code")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    fun load(software: String): List<Entry> {
        val entries = when (software.uppercase()) {
            "VANILLA" -> loadVanilla()
            "PAPER" -> loadPaper()
            "PURPUR" -> loadPurpur()
            "FABRIC" -> loadFabric()
            "FORGE" -> loadForge()
            else -> throw IllegalArgumentException("Unknown server software: $software")
        }
        return entries.distinctBy { it.id }
    }

    private fun loadVanilla(): List<Entry> {
        val manifest = JSONObject(getText(MOJANG_MANIFEST))
        val versions = manifest.getJSONArray("versions")
        return (0 until versions.length()).map { index ->
            val item = versions.getJSONObject(index)
            Entry(item.getString("id"), item.optString("type", "version"))
        }
    }

    private fun loadPaper(): List<Entry> {
        val root = JSONObject(getText(PAPER_PROJECT))
        val versions = root.opt("versions")
            ?: throw IllegalStateException("PaperMC catalog has no versions field")
        val result = mutableListOf<Entry>()

        fun addVersion(item: Any?) {
            val id = when (item) {
                is JSONObject -> item.optJSONObject("version")?.optString("id")
                    ?: item.optString("id")
                else -> item?.toString()
            }?.trim().orEmpty()
            if (id.isBlank() || id == "null") return
            val preview = Regex("(?i)(-rc|-pre|-snapshot|snapshot)").containsMatchIn(id)
            result.add(Entry(id, if (preview) "Preview build" else "Paper build"))
        }

        when (versions) {
            is JSONArray -> {
                for (index in 0 until versions.length()) {
                    val item = versions.opt(index)
                    if (item is JSONArray) {
                        for (nested in 0 until item.length()) addVersion(item.opt(nested))
                    } else addVersion(item)
                }
            }
            is JSONObject -> {
                val keys = versions.keys()
                while (keys.hasNext()) {
                    val group = versions.opt(keys.next())
                    if (group is JSONArray) {
                        for (index in 0 until group.length()) addVersion(group.opt(index))
                    } else addVersion(group)
                }
            }
            else -> throw IllegalStateException("PaperMC returned an unsupported version catalog format")
        }
        if (result.isEmpty()) throw IllegalStateException("PaperMC returned no Minecraft versions")
        return result
    }

    private fun loadPurpur(): List<Entry> {
        val root = JSONObject(getText(PURPUR_PROJECT))
        val versions = root.getJSONArray("versions")
        return (versions.length() - 1 downTo 0).map { index ->
            Entry(versions.getString(index), "Purpur build")
        }
    }

    private fun loadFabric(): List<Entry> {
        val versions = JSONArray(getText(FABRIC_GAMES))
        return (0 until versions.length()).map { index ->
            val item = versions.getJSONObject(index)
            Entry(item.getString("version"), if (item.optBoolean("stable", false)) "Stable" else "Snapshot / preview")
        }
    }

    private fun loadForge(): List<Entry> {
        val xml = getText(FORGE_METADATA)
        val versions = Regex("<version>\\s*([^<]+?)\\s*</version>")
            .findAll(xml)
            .map { it.groupValues[1].trim() }
        // Forge artifact versions begin with the Minecraft version, followed by
        // the Forge build. Keep every Minecraft version with at least one artifact.
        return versions.mapNotNull { forgeVersion ->
            val minecraftVersion = forgeVersion.substringBefore('-')
            if (minecraftVersion.matches(Regex("[0-9]+(?:\\.[0-9A-Za-z]+)+"))) {
                Entry(minecraftVersion, "Forge build available")
            } else null
        }.distinctBy { it.id }.toList().asReversed()
    }
}
