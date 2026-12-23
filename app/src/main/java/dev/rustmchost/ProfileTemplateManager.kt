package dev.rustmchost

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.widget.EditText
import java.io.File
import org.json.JSONObject

internal fun MainActivity.showProfileTemplateManager() {
    val options = arrayOf(
        "Create from built-in template",
        "Export active profile as JSON template",
        "Import JSON template as new profile"
    )
    AlertDialog.Builder(this).setTitle("Profile template library")
        .setMessage("Share portable server configuration without copying worlds, server JARs, runtime binaries or private files.")
        .setItems(options) { _, which ->
            when (which) {
                0 -> createProfile()
                1 -> exportActiveProfileTemplate()
                2 -> startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/json"
                    },
                    16
                )
            }
        }
        .setNegativeButton("Close", null)
        .show()
}

private fun MainActivity.exportActiveProfileTemplate() {
    val profile = prefs
    val template = JSONObject().apply {
        put("format", "rustmc-profile-template-v1")
        put("profileName", profile.getString("name", serverName) ?: serverName)
        put("minecraftVersion", profile.getString("version", version) ?: version)
        put("software", profile.getString("software", "CUSTOM") ?: "CUSTOM")
        put("javaMajor", profile.getInt("javaMajor", javaMajor))
        put("heap", profile.getString("heap", heap) ?: heap)
        put("xms", profile.getString("xms", "512M") ?: "512M")
        put("gamemode", profile.getString("gamemode", "survival") ?: "survival")
        put("difficulty", profile.getString("difficulty", "normal") ?: "normal")
        put("maxPlayers", profile.getString("maxPlayers", "20") ?: "20")
        put("viewDistance", profile.getString("viewDistance", "8") ?: "8")
        put("simulationDistance", profile.getString("simulationDistance", "6") ?: "6")
        put("onlineMode", profile.getBoolean("onlineMode", true))
        put("pvp", profile.getBoolean("pvp", true))
        put("commandBlocks", profile.getBoolean("commandBlocks", false))
        put("jvmFlags", safeTemplateJvmFlags(profile.getString("jvmFlags", "-XX:+UseG1GC") ?: "-XX:+UseG1GC"))
    }
    val file = File(cacheDir, "rustmc-template-$activeProfileId.json")
    try {
        file.writeText(template.toString(2), Charsets.UTF_8)
        exportPendingFile = file
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, file.name)
        }, 11)
    } catch (e: Exception) {
        exportPendingFile = null
        file.delete()
        console.text = "Could not prepare profile template: " + e.message
    }
}

private fun safeTemplateJvmFlags(raw: String): String {
    val tokens = raw.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    val safe = tokens.filter {
        it.matches(Regex("-XX:[A-Za-z0-9:+_=.,-]{1,96}")) &&
            !it.contains("OnError", true) &&
            !it.contains("OnOutOfMemoryError", true) &&
            !it.contains("JavaAgent", true)
    }
    return safe.joinToString(" ").ifBlank { "-XX:+UseG1GC" }
}

internal fun MainActivity.importProfileTemplateUri(uri: android.net.Uri) {
    Thread {
        try {
            val bytes = java.io.ByteArrayOutputStream()
            contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 128 * 1024) throw IllegalStateException("Template JSON exceeds the 128 KB size limit")
                    bytes.write(buffer, 0, count)
                }
            } ?: throw IllegalStateException("Could not read the selected template")
            val template = JSONObject(bytes.toString("UTF-8"))
            if (template.optString("format") != "rustmc-profile-template-v1") {
                throw IllegalStateException("This file is not a RustMC Host profile template")
            }
            val templateName = template.optString("profileName", "Shared server template").trim().take(48)
            val gameVersion = template.optString("minecraftVersion").trim()
            val software = template.optString("software", "CUSTOM").uppercase()
            val javaMajor = template.optInt("javaMajor", 21)
            val heapValue = template.optString("heap", "2G").uppercase()
            val xmsValue = template.optString("xms", "512M").uppercase()
            val gameMode = template.optString("gamemode", "survival")
            val difficulty = template.optString("difficulty", "normal")
            val maxPlayers = template.optString("maxPlayers", "20").toIntOrNull()
            val viewDistance = template.optString("viewDistance", "8").toIntOrNull()
            val simulationDistance = template.optString("simulationDistance", "6").toIntOrNull()
            val jvmFlags = safeTemplateJvmFlags(template.optString("jvmFlags", "-XX:+UseG1GC"))
            val allowedSoftware = setOf("CUSTOM", "VANILLA", "PAPER", "PURPUR", "FABRIC", "FORGE")
            val memoryPattern = Regex("[1-9][0-9]*(M|G)")
            if (gameVersion.isBlank() || !gameVersion.matches(Regex("[0-9A-Za-z._-]{1,32}")) ||
                software !in allowedSoftware || javaMajor !in RuntimeInstaller.supportedMajors ||
                !heapValue.matches(memoryPattern) || !xmsValue.matches(memoryPattern) ||
                gameMode !in setOf("survival", "creative", "adventure", "spectator") ||
                difficulty !in setOf("peaceful", "easy", "normal", "hard") ||
                maxPlayers == null || maxPlayers !in 1..1000 ||
                viewDistance == null || viewDistance !in 2..32 ||
                simulationDistance == null || simulationDistance !in 2..32) {
                throw IllegalStateException("Template contains invalid game, Java, memory or gameplay settings")
            }
            runOnUiThread {
                val nameInput = EditText(this).apply {
                    hint = "New profile name"
                    setText("$templateName Copy")
                    setSingleLine(true)
                    setTextColor(Color.WHITE)
                }
                AlertDialog.Builder(this).setTitle("Import profile template")
                    .setMessage("This creates a new profile with settings only. Download server software and review the EULA before starting it.")
                    .setView(nameInput)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Create profile") { _, _ ->
                        val displayName = nameInput.text.toString().trim().take(48)
                        val id = displayName.lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(32)
                        val ids = profileRegistry.getStringSet("ids", setOf("default"))?.toMutableSet() ?: mutableSetOf("default")
                        if (displayName.isBlank() || id.isBlank() || ids.contains(id) ||
                            File(filesDir, "servers/$id").exists()) {
                            console.text = "Choose a unique profile name with no existing server data."
                            return@setPositiveButton
                        }
                        val reservedPorts = ids.mapNotNull { existingId ->
                            getSharedPreferences("profile_$existingId", android.content.Context.MODE_PRIVATE)
                                .getString("port", null)?.toIntOrNull()
                        }.toSet()
                        val selectedPort = (25565..65535).firstOrNull { it !in reservedPorts }
                        if (selectedPort == null) {
                            console.text = "No unused Minecraft port is available for this profile."
                            return@setPositiveButton
                        }
                        val directory = File(filesDir, "servers/$id")
                        if (!directory.mkdirs()) {
                            console.text = "Could not create the new profile directory."
                            return@setPositiveButton
                        }
                        try {
                            getSharedPreferences("profile_$id", android.content.Context.MODE_PRIVATE).edit()
                                .putString("name", displayName)
                                .putString("version", gameVersion)
                                .putString("software", software)
                                .putInt("javaMajor", javaMajor)
                                .putString("heap", heapValue)
                                .putString("xms", xmsValue)
                                .putString("jvmFlags", jvmFlags)
                                .putString("gamemode", gameMode)
                                .putString("difficulty", difficulty)
                                .putString("maxPlayers", maxPlayers.toString())
                                .putString("viewDistance", viewDistance.toString())
                                .putString("simulationDistance", simulationDistance.toString())
                                .putString("port", selectedPort.toString())
                                .putBoolean("onlineMode", template.optBoolean("onlineMode", true))
                                .putBoolean("pvp", template.optBoolean("pvp", true))
                                .putBoolean("commandBlocks", template.optBoolean("commandBlocks", false))
                                .putBoolean("eula", false)
                                .putBoolean("autoRestart", false)
                                .putBoolean("autoStartOnLaunch", false)
                                .putBoolean("autoBackup", false)
                                .putBoolean("autoCloudBackup", false)
                                .apply()
                            ids.add(id)
                            profileRegistry.edit().putStringSet("ids", ids).putString("active", id).apply()
                            activeProfileId = id
                            console.text = "Created profile $id from template on port $selectedPort. Download server software and review its EULA before starting."
                            recreate()
                        } catch (e: Exception) {
                            directory.deleteRecursively()
                            getSharedPreferences("profile_$id", android.content.Context.MODE_PRIVATE).edit().clear().apply()
                            console.text = "Could not create the template profile: " + e.message
                        }
                    }
                    .show()
            }
        } catch (e: Exception) {
            runOnUiThread {
                console.text = "Profile template import failed: " + e.message
            }
        }
    }.start()
}
