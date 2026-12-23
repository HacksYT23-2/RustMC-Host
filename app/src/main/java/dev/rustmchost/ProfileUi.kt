package dev.rustmchost

import android.content.Context
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.TextView
import java.io.File

internal fun MainActivity.manageProfiles() {
    val ids = profileRegistry.getStringSet("ids", setOf("default"))?.toList()?.sorted() ?: listOf("default")
    val running = ids.count { profileRuntimeState(it) == "RUNNING" || profileRuntimeState(it) == "RESTARTING" }
    val labels = ids.map { id ->
        val profilePrefs = getSharedPreferences("profile_" + id, Context.MODE_PRIVATE)
        val profileName = profilePrefs.getString("name", id) ?: id
        val profileVersion = profilePrefs.getString("version", "unknown") ?: "unknown"
        val profilePort = profilePrefs.getString("port", "25565") ?: "25565"
        val icon = when (profileRuntimeState(id)) {
            "RUNNING" -> "● RUNNING"
            "RESTARTING" -> "◌ RESTARTING"
            "ERROR" -> "✕ ERROR"
            "STOPPED" -> "○ STOPPED"
            "STALE" -> "⚠ STALE PROCESS MARKER"
            "READY" -> "◇ READY"
            else -> "? NOT SET UP"
        }
        icon + "   " + profileName + "\n" + id + "  ·  MC " + profileVersion + "  ·  Port " + profilePort
    }
    val summary = running.toString() + " server(s) running simultaneously. Select a profile to switch the dashboard. Other profiles keep running in the background."
    AlertDialog.Builder(this).setTitle("Server manager · " + ids.size + " profiles")
        .setMessage(summary)
        .setItems(labels.toTypedArray()) { _, which ->
            showProfileActions(ids[which])
        }
        .setPositiveButton("Create profile") { _, _ -> createProfile() }
        .setNeutralButton("Clone active") { _, _ -> cloneActiveProfile() }
        .setNegativeButton("Close", null).show()
}

internal fun MainActivity.showProfileActions(profileId: String) {
    val profilePrefs = getSharedPreferences("profile_" + profileId, Context.MODE_PRIVATE)
    val profileName = profilePrefs.getString("name", profileId) ?: profileId
    val state = profileRuntimeState(profileId)
    val options = arrayOf("Switch dashboard to this profile", "Start this server", "Stop this server", "View server log")
    AlertDialog.Builder(this).setTitle(profileName + " · " + state)
        .setItems(options) { _, which ->
            when (which) {
                0 -> {
                    activeProfileId = profileId
                    profileRegistry.edit().putString("active", profileId).apply()
                    recreate()
                }
                1 -> startServerForProfile(profileId)
                2 -> stopServerForProfile(profileId)
                3 -> {
                    val log = File(filesDir, "servers/" + profileId + "/server.log")
                    val preview = if (log.isFile) log.readText().takeLast(12000) else "No server log yet."
                    AlertDialog.Builder(this).setTitle(profileId + " · server.log")
                        .setMessage(preview).setPositiveButton("Close", null).show()
                }
            }
        }
        .setNegativeButton("Back") { _, _ -> manageProfiles() }
        .show()
}

internal fun MainActivity.startServerForProfile(profileId: String) {
    if (!profileId.matches(Regex("[a-z0-9_-]{1,32}"))) return
    val profilePrefs = getSharedPreferences("profile_" + profileId, Context.MODE_PRIVATE)
    val base = File(filesDir, "servers/" + profileId).apply { mkdirs() }
    val software = profilePrefs.getString("software", "CUSTOM") ?: "CUSTOM"
    val forgeId = profilePrefs.getString("forgeId", "") ?: ""
    val javaMajor = profilePrefs.getInt("javaMajor", 21)
    val runtime = RuntimeInstaller.runtimePath(this, javaMajor)
    val eulaAccepted = profilePrefs.getBoolean("eula", false)
    val jarFile = File(base, "server.jar")
    val argsFile = File(base, "libraries/net/minecraftforge/forge/" + forgeId + "/unix_args.txt")
    if (software == "FORGE") {
        if (forgeId.isBlank() || !argsFile.isFile) {
            console.text = "Forge server installation is incomplete for profile " + profileId
            return
        }
    } else if (!jarFile.isFile) {
        console.text = "Profile " + profileId + " has no server JAR. Download software or import a JAR first."
        return
    }
    val gameVersion = profilePrefs.getString("version", "1.21.4") ?: "1.21.4"
    val requiredJava = JavaRuntimeSupport.recommendedMajor(gameVersion)
    if (requiredJava != null && javaMajor < requiredJava) {
        console.text = "Profile " + profileId + " uses Minecraft " + gameVersion +
            " and needs Java " + requiredJava + " or newer. Selected Java: " + javaMajor
        return
    }
    if (!runtime.isFile || !runtime.canExecute()) {
        console.text = if (requiredJava != null && !RuntimeInstaller.isDownloadableOn(this, javaMajor)) {
            JavaRuntimeSupport.unavailablePackageMessage(javaMajor, RuntimeInstaller.runtimeArch(this))
        } else {
            "Java " + javaMajor + " is not installed or executable for profile " + profileId
        }
        return
    }
    if (!eulaAccepted) {
        console.text = "Accept the Minecraft EULA in settings for profile " + profileId + " before starting it."
        return
    }
    val intent = Intent(this, MinecraftServerService::class.java)
        .putExtra("profileId", profileId)
        .putExtra("software", software)
        .putExtra("forgeId", forgeId)
        .putExtra("javaMajor", javaMajor)
        .putExtra("heap", profilePrefs.getString("heap", "2G") ?: "2G")
        .putExtra("xms", profilePrefs.getString("xms", "512M") ?: "512M")
        .putExtra("jvmFlags", profilePrefs.getString("jvmFlags", "-XX:+UseG1GC") ?: "-XX:+UseG1GC")
        .putExtra("autoRestart", profilePrefs.getBoolean("autoRestart", false))
    try {
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        if (profileId == activeProfileId) {
            status.text = "● STARTING"
            startWatching()
            console.text = "Starting profile " + profileId + "…"
        } else {
            console.text = "Start requested for profile " + profileId
        }
    } catch (e: Exception) {
        console.text = "Could not start " + profileId + ": " + e.message
    }
}

internal fun MainActivity.stopServerForProfile(profileId: String) {
    startService(Intent(this, MinecraftServerService::class.java)
        .setAction("stop").putExtra("profileId", profileId))
    if (profileId == activeProfileId) {
        status.text = "● STOP REQUESTED"
        startWatching()
    } else {
        console.text = "Stop requested for profile " + profileId
    }
}

internal fun MainActivity.cloneActiveProfile() {
    if (profileRuntimeState(activeProfileId) in listOf("RUNNING", "RESTARTING") ||
        status.text.toString().contains("STARTING")) {
        AlertDialog.Builder(this).setTitle("Stop the server first")
            .setMessage("Stop the active server before cloning so the world files are not copied while Minecraft is writing them.")
            .setPositiveButton("OK", null).show()
        return
    }
    val input = EditText(this).apply {
        hint = "New profile name"
        setSingleLine(true)
        setTextColor(Color.WHITE)
    }
    AlertDialog.Builder(this).setTitle("Clone profile " + activeProfileId).setView(input)
        .setNegativeButton("Cancel", null).setPositiveButton("Clone") { _, _ ->
            val id = input.text.toString().trim().lowercase()
                .replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(32)
            val ids = profileRegistry.getStringSet("ids", setOf("default"))?.toMutableSet() ?: mutableSetOf("default")
            if (id.isBlank() || ids.contains(id)) {
                console.text = "Enter a new profile name that is not already in use."
                return@setPositiveButton
            }
            status.text = "● CLONING PROFILE"
            Thread {
                try {
                    val source = serverDir
                    val destination = File(filesDir, "servers/" + id)
                    if (destination.exists()) throw IllegalStateException("Destination profile already exists")
                    if (!destination.mkdirs()) throw IllegalStateException("Could not create destination profile")
                    source.walkTopDown().forEach { item ->
                        if (item == source) return@forEach
                        val relative = item.relativeTo(source)
                        if (relative.path.split(File.separator).any { it.startsWith(".restore-staging-") } ||
                            item.name == "server.log" || item.name.endsWith(".part") ||
                            java.nio.file.Files.isSymbolicLink(item.toPath())) return@forEach
                        val target = File(destination, relative.path)
                        if (item.isDirectory) target.mkdirs()
                        else {
                            target.parentFile?.mkdirs()
                            item.inputStream().use { src -> target.outputStream().use { dst -> src.copyTo(dst) } }
                        }
                    }
                    val newPrefs = getSharedPreferences("profile_" + id, Context.MODE_PRIVATE)
                    val editor = newPrefs.edit()
                    prefs.all.forEach { (key, value) ->
                        when (value) {
                            is String -> editor.putString(key, value)
                            is Boolean -> editor.putBoolean(key, value)
                            is Int -> editor.putInt(key, value)
                            is Long -> editor.putLong(key, value)
                            is Float -> editor.putFloat(key, value)
                            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                        }
                    }
                    editor.putString("name", (prefs.getString("name", serverName) ?: serverName) + " Copy")
                    editor.putBoolean("autoBackup", false)
                    editor.apply()
                    runOnUiThread {
                        ids.add(id)
                        profileRegistry.edit().putStringSet("ids", ids).putString("active", id).apply()
                        activeProfileId = id
                        status.text = "● PROFILE CLONED"
                        recreate()
                    }
                } catch (e: Exception) {
                    File(filesDir, "servers/" + id).deleteRecursively()
                    runOnUiThread {
                        status.text = "● CLONE FAILED"
                        console.text = "Profile clone failed: " + e.message
                    }
                }
            }.start()
        }.show()
}

internal fun MainActivity.createProfile() {
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(18, 8, 18, 0)
    }
    val input = EditText(this).apply {
        hint = "Profile name (e.g. survival)"
        setSingleLine(true)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.rgb(127, 139, 157))
    }
    val templates = listOf(
        "Blank profile",
        "Vanilla Survival",
        "Paper SMP",
        "Purpur SMP",
        "Fabric Modded",
        "Forge Modded"
    )
    val templatePicker = Spinner(this).apply {
        adapter = ArrayAdapter(this@createProfile, android.R.layout.simple_spinner_dropdown_item, templates)
    }
    val gameVersion = EditText(this).apply {
        hint = "Minecraft version"
        setText(version)
        setSingleLine(true)
        setTextColor(Color.WHITE)
    }
    form.addView(TextView(this).apply { text = "PROFILE NAME"; setTextColor(Color.LTGRAY) })
    form.addView(input)
    form.addView(TextView(this).apply { text = "SERVER TEMPLATE"; setTextColor(Color.LTGRAY); setPadding(0, 12, 0, 0) })
    form.addView(templatePicker)
    form.addView(TextView(this).apply { text = "MINECRAFT VERSION"; setTextColor(Color.LTGRAY); setPadding(0, 12, 0, 0) })
    form.addView(gameVersion)
    AlertDialog.Builder(this).setTitle("Create server profile").setView(form)
        .setNegativeButton("Cancel", null).setPositiveButton("Create") { _, _ ->
            val id = input.text.toString().trim().lowercase()
                .replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(32)
            if (id.isBlank()) { console.text = "Enter a valid profile name."; return@setPositiveButton }
            if (!gameVersion.text.toString().trim().matches(Regex("[0-9A-Za-z._ -]{1,32}"))) {
                console.text = "Enter a valid Minecraft version."
                return@setPositiveButton
            }
            val ids = profileRegistry.getStringSet("ids", setOf("default"))?.toMutableSet() ?: mutableSetOf("default")
            if (ids.contains(id)) { console.text = "That profile already exists."; return@setPositiveButton }
            val versionText = gameVersion.text.toString().trim()
            val template = when (templatePicker.selectedItemPosition) {
                1 -> "VANILLA"
                2 -> "PAPER"
                3 -> "PURPUR"
                4 -> "FABRIC"
                5 -> "FORGE"
                else -> "CUSTOM"
            }
            val recommendedJava = recommendedJavaMajor(versionText) ?: 21
            val profileJava = if (template == "FORGE" && versionText == "1.20.1") 17 else recommendedJava
            getSharedPreferences("profile_" + id, Context.MODE_PRIVATE).edit()
                .putString("name", input.text.toString().trim())
                .putString("version", versionText)
                .putString("software", template)
                .putInt("javaMajor", profileJava)
                .putString("heap", "2G")
                .putString("xms", "512M")
                .putString("jvmFlags", "-XX:+UseG1GC")
                .putString("gamemode", "survival")
                .putString("difficulty", "normal")
                .putString("maxPlayers", "20")
                .putString("viewDistance", "8")
                .putString("simulationDistance", "6")
                .putBoolean("eula", false)
                .apply()
            ids.add(id)
            profileRegistry.edit().putStringSet("ids", ids).putString("active", id).apply()
            activeProfileId = id
            recreate()
        }.show()
}
