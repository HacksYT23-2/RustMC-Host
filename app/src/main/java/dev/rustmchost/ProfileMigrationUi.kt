package dev.rustmchost

import android.app.AlertDialog
import android.graphics.Color
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import java.io.File

internal fun MainActivity.importBackupAsNewProfile(backup: File) {
    if (!backup.isFile || !backup.name.endsWith(".zip", true)) {
        console.text = "Select a valid RustMC Host backup ZIP."
        return
    }
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(20, 10, 20, 8)
    }
    val name = EditText(this).apply {
        hint = "New profile name"
        setSingleLine(true)
        setTextColor(Color.WHITE)
    }
    val gameVersion = EditText(this).apply {
        hint = "Minecraft version (example: 1.21.4)"
        setText(version)
        setSingleLine(true)
        setTextColor(Color.WHITE)
    }
    val softwareOptions = listOf("CUSTOM", "VANILLA", "PAPER", "PURPUR", "FABRIC", "FORGE")
    val software = Spinner(this).apply {
        adapter = ArrayAdapter(this@importBackupAsNewProfile, android.R.layout.simple_spinner_dropdown_item, softwareOptions)
    }
    val recommendedJava = JavaRuntimeSupport.recommendedMajor(gameVersion.text.toString()) ?: javaMajor
    val selectedJavaMajor = maxOf(javaMajor, recommendedJava)
    val javaOptions = RuntimeInstaller.selectableMajors(this, selectedJavaMajor)
    val java = Spinner(this).apply {
        adapter = ArrayAdapter(
            this@importBackupAsNewProfile,
            android.R.layout.simple_spinner_dropdown_item,
            javaOptions.map { major ->
                when {
                    major == 22 -> "Java 22 · manual"
                    !RuntimeInstaller.isDownloadableOn(this@importBackupAsNewProfile, major) ->
                        "Java $major · no package for ${RuntimeInstaller.runtimeArch(this@importBackupAsNewProfile)}"
                    else -> "Java $major"
                }
            }
        )
        setSelection(javaOptions.indexOf(selectedJavaMajor).coerceAtLeast(0))
    }
    form.addView(TextView(this).apply { text = "PROFILE NAME"; setTextColor(Color.LTGRAY) })
    form.addView(name)
    form.addView(TextView(this).apply { text = "MINECRAFT VERSION"; setTextColor(Color.LTGRAY); setPadding(0, 10, 0, 0) })
    form.addView(gameVersion)
    form.addView(TextView(this).apply { text = "SERVER SOFTWARE"; setTextColor(Color.LTGRAY); setPadding(0, 10, 0, 0) })
    form.addView(software)
    form.addView(TextView(this).apply { text = "JAVA RUNTIME"; setTextColor(Color.LTGRAY); setPadding(0, 10, 0, 0) })
    form.addView(java)
    form.addView(TextView(this).apply {
        text = "The backup restores server files, worlds, mods and configuration into a new isolated profile. EULA acceptance is reset and must be reviewed again. Install a matching Java runtime if it is not already present."
        textSize = 11f
        setTextColor(Color.rgb(170, 180, 196))
        setPadding(0, 12, 0, 0)
    })

    AlertDialog.Builder(this).setTitle("Import as a new server profile")
        .setView(form).setNegativeButton("Cancel", null)
        .setPositiveButton("Import") { _, _ ->
            val displayName = name.text.toString().trim()
            val id = displayName.lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(32)
            val mcVersion = gameVersion.text.toString().trim()
            val ids = profileRegistry.getStringSet("ids", setOf("default"))?.toMutableSet() ?: mutableSetOf("default")
            if (id.isBlank() || ids.contains(id) || File(filesDir, "servers/$id").exists()) {
                console.text = "Choose a valid profile name that is not already used and has no existing server data."
                return@setPositiveButton
            }
            if (!mcVersion.matches(Regex("[0-9A-Za-z._-]{1,32}"))) {
                console.text = "Enter a valid Minecraft version label."
                return@setPositiveButton
            }
            val selectedSoftware = softwareOptions[software.selectedItemPosition]
            val selectedJava = javaOptions[java.selectedItemPosition]
            val reservedPorts = ids.mapNotNull { existingId ->
                getSharedPreferences("profile_$existingId", android.content.Context.MODE_PRIVATE)
                    .getString("port", null)?.toIntOrNull()
            }.toSet()
            val selectedPort = (25565..65535).firstOrNull { it !in reservedPorts }
            if (selectedPort == null) {
                console.text = "No unused Minecraft port is available for the imported profile."
                return@setPositiveButton
            }
            status.text = "● IMPORTING PROFILE"
            Thread {
                try {
                    WorldBackupManager.restoreBackup(this, id, backup)
                    val forgeRoot = File(filesDir, "servers/$id/libraries/net/minecraftforge/forge")
                    val forgeId = forgeRoot.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name }?.name.orEmpty()
                    getSharedPreferences("profile_$id", android.content.Context.MODE_PRIVATE).edit()
                        .putString("name", displayName)
                        .putString("version", mcVersion)
                        .putString("software", selectedSoftware)
                        .putString("forgeId", forgeId)
                        .putInt("javaMajor", selectedJava)
                        .putString("heap", "2G")
                        .putString("xms", "512M")
                        .putString("jvmFlags", "-XX:+UseG1GC")
                        .putString("port", selectedPort.toString())
                        .putBoolean("eula", false)
                        .putBoolean("autoBackup", false)
                        .putBoolean("autoCloudBackup", false)
                        .apply()
                    runOnUiThread {
                        ids.add(id)
                        profileRegistry.edit().putStringSet("ids", ids).putString("active", id).apply()
                        activeProfileId = id
                        status.text = "● PROFILE MIGRATED"
                        console.text = "Imported " + backup.name + " as profile " + id + " on port " + selectedPort + ". Review Settings, Java and the EULA before starting."
                        recreate()
                    }
                } catch (e: Exception) {
                    File(filesDir, "servers/$id").deleteRecursively()
                    getSharedPreferences("profile_$id", android.content.Context.MODE_PRIVATE).edit().clear().apply()
                    runOnUiThread {
                        status.text = "● PROFILE IMPORT FAILED"
                        console.text = "Profile migration failed: " + e.message
                    }
                }
            }.start()
        }.show()
}
