package dev.rustmchost

import android.content.Context
import android.app.AlertDialog
import android.graphics.Color
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

internal fun MainActivity.openModrinthBrowser() {
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(10), dp(18), dp(8))
    }
    val query = EditText(this).apply {
        hint = "Search Modrinth projects"
        setSingleLine(true)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.LTGRAY)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }
    val kinds = listOf("Mods", "Plugins", "Modpacks", "Datapacks", "Resource packs")
    val kindIds = listOf("mod", "plugin", "modpack", "datapack", "resourcepack")
    val typePicker = Spinner(this).apply {
        adapter = ArrayAdapter(this@openModrinthBrowser, android.R.layout.simple_spinner_dropdown_item, kinds)
    }
    val loaderPicker = Spinner(this).apply {
        adapter = ArrayAdapter(this@openModrinthBrowser, android.R.layout.simple_spinner_dropdown_item,
            listOf("All loaders", "Fabric", "Forge", "NeoForge", "Quilt"))
    }
    val gameVersion = EditText(this).apply {
        hint = "Minecraft version (blank = all)"
        setText(version)
        setSingleLine(true)
        setTextColor(Color.WHITE)
    }
    form.addView(TextView(this).apply { text = "PROJECT TYPE"; setTextColor(Color.LTGRAY) })
    form.addView(typePicker)
    form.addView(TextView(this).apply { text = "LOADER"; setTextColor(Color.LTGRAY); setPadding(0, dp(8), 0, 0) })
    form.addView(loaderPicker)
    form.addView(TextView(this).apply { text = "GAME VERSION"; setTextColor(Color.LTGRAY); setPadding(0, dp(8), 0, 0) })
    form.addView(gameVersion)
    form.addView(query, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) })
    val dialog = AlertDialog.Builder(this).setTitle("Modrinth browser")
        .setView(ScrollView(this).apply { addView(form) })
        .setNegativeButton("Close", null).setPositiveButton("Search", null).create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val selectedType = kindIds[typePicker.selectedItemPosition]
            val selectedLoader = if (loaderPicker.selectedItemPosition == 0) "" else
                loaderPicker.selectedItem.toString().lowercase()
            val selectedVersion = gameVersion.text.toString().trim()
            val searchTerm = query.text.toString().trim()
            if (searchTerm.isBlank()) {
                query.error = "Enter a project name"
                return@setOnClickListener
            }
            val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            button.isEnabled = false
            button.text = "Searching…"
            Thread {
                try {
                    val results = ModrinthClient.search(searchTerm, selectedType)
                    runOnUiThread {
                        button.isEnabled = true
                        button.text = "Search"
                        dialog.dismiss()
                        showModrinthProjects(results, selectedType, selectedVersion, selectedLoader)
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        button.isEnabled = true
                        button.text = "Search"
                        console.text = "Modrinth search failed: " + e.message
                    }
                }
            }.start()
        }
    }
    dialog.show()
}

internal fun MainActivity.showModrinthProjects(
    projects: List<ModrinthClient.Project>,
    projectType: String,
    gameVersion: String,
    loader: String
) {
    if (projects.isEmpty()) {
        AlertDialog.Builder(this).setTitle("No Modrinth results")
            .setMessage("Try a different search or remove the game version / loader filter.")
            .setPositiveButton("OK", null).show()
        return
    }
    val labels = projects.map {
        it.title + "\n" + it.description.take(110) + "\nDownloads: " + it.downloads
    }
    AlertDialog.Builder(this).setTitle("Modrinth · " + projects.size + " results")
        .setItems(labels.toTypedArray()) { _, which ->
            loadModrinthVersions(projects[which], projectType, gameVersion, loader)
        }.setNegativeButton("Close", null).show()
}

internal fun MainActivity.loadModrinthVersions(
    project: ModrinthClient.Project,
    projectType: String,
    gameVersion: String,
    loader: String
) {
    val loading = AlertDialog.Builder(this).setTitle("Loading " + project.title)
        .setMessage("Checking compatible files…").setNegativeButton("Cancel", null).create()
    loading.show()
    Thread {
        try {
            val versions = ModrinthClient.versions(project, gameVersion, if (projectType == "plugin" || projectType == "modpack") "" else loader)
            runOnUiThread {
                loading.dismiss()
                if (versions.isEmpty()) {
                    console.text = "No compatible versions found for " + project.title +
                        ". Try another Minecraft version or loader."
                    return@runOnUiThread
                }
                val labels = versions.take(40).map {
                    it.versionNumber + " · " + it.name + " · " +
                        (if (it.gameVersions.isEmpty()) "Any version" else it.gameVersions.joinToString())
                }
                AlertDialog.Builder(this).setTitle("Choose " + project.title + " version")
                    .setItems(labels.toTypedArray()) { _, which ->
                        installModrinthFile(project, projectType, versions.take(40)[which])
                    }.setNegativeButton("Cancel", null).show()
            }
        } catch (e: Exception) {
            runOnUiThread {
                loading.dismiss()
                console.text = "Could not load Modrinth versions: " + e.message
            }
        }
    }.start()
}

internal fun MainActivity.installModrinthFile(
    project: ModrinthClient.Project,
    projectType: String,
    selected: ModrinthClient.FileVersion
) {
    val software = prefs.getString("software", "CUSTOM") ?: "CUSTOM"
    if (projectType == "plugin" && software !in listOf("PAPER", "PURPUR")) {
        AlertDialog.Builder(this).setTitle("Plugin server required")
            .setMessage("This profile is not using Paper or Purpur. Installing this plugin may not work with the current server software.")
            .setPositiveButton("Continue anyway") { _, _ -> downloadModrinthFile(projectType, selected, project) }
            .setNegativeButton("Cancel", null).show()
        return
    }
    if (projectType == "mod" && software !in listOf("FABRIC", "FORGE")) {
        AlertDialog.Builder(this).setTitle("Mod loader required")
            .setMessage("This profile is not using Fabric or Forge. Install a compatible mod loader before installing this mod.")
            .setPositiveButton("Continue anyway") { _, _ -> downloadModrinthFile(projectType, selected, project) }
            .setNegativeButton("Cancel", null).show()
        return
    }
    downloadModrinthFile(projectType, selected, project)
}

internal fun MainActivity.downloadModrinthFile(projectType: String, selected: ModrinthClient.FileVersion, project: ModrinthClient.Project? = null) {
    if (projectType == "modpack") {
        installModrinthModpack(selected)
        return
    }
    if (!ensureWorldServerStopped()) return
    val software = prefs.getString("software", "CUSTOM") ?: "CUSTOM"
    val destination = when (projectType) {
        "plugin" -> File(serverDir, "plugins")
        "mod" -> File(serverDir, "mods")
        "datapack" -> {
            val levelName = prefs.getString("levelName", "world") ?: "world"
            if (!levelName.matches(Regex("[A-Za-z0-9._-]{1,48}"))) {
                console.text = "The selected world folder name is not safe for datapack installation."
                return
            }
            File(File(serverDir, levelName), "datapacks")
        }
        else -> File(serverDir, "resourcepacks")
    }
    status.text = "● DOWNLOADING CONTENT"
    Thread {
        try {
            val installed = ModrinthClient.download(selected, destination)
            if (project != null && projectType in setOf("mod", "plugin")) {
                val selectedSoftware = prefs.getString("software", "CUSTOM") ?: "CUSTOM"
                val loader = selected.loaders.firstOrNull { it.equals(selectedSoftware.lowercase(), true) }
                    ?: selected.loaders.firstOrNull().orEmpty()
                ModUpdateTracker.track(
                    this, activeProfileId, project, projectType, selected,
                    prefs.getString("version", version) ?: version, loader
                )
            }
            runOnUiThread {
                status.text = "● CONTENT DOWNLOADED"
                val note = when (projectType) {
                    "resourcepack" -> "Saved in resourcepacks. Configure the resource-pack URL in server.properties to distribute it to players."
                    "mod" -> if (software in listOf("FABRIC", "FORGE")) "Restart the server to load this mod." else "A compatible mod loader is required before this mod can load."
                    else -> "Restart the server to load this content."
                }
                console.text = "Downloaded " + installed.name + "\n" + note
            }
        } catch (e: Exception) {
            runOnUiThread { status.text = "● DOWNLOAD FAILED"; console.text = "Modrinth download failed: " + e.message }
        }
    }.start()
}

internal fun MainActivity.copyProfileToModpackStaging(source: File, destination: File) {
    if (!source.isDirectory) throw IllegalStateException("Active profile directory is missing")
    if (!destination.mkdirs()) throw IllegalStateException("Could not create modpack staging directory")
    val excluded = setOf("logs", "crash-reports", "backups", "cache")
    source.walkTopDown().forEach { item ->
        if (item == source) return@forEach
        val relative = item.relativeTo(source)
        if (relative.path.split(File.separator).any { it in excluded } ||
            item.name == ".rustmc-host-running" || item.name.endsWith(".part") ||
            java.nio.file.Files.isSymbolicLink(item.toPath())) return@forEach
        val target = File(destination, relative.path)
        if (item.isDirectory) {
            target.mkdirs()
        } else {
            target.parentFile?.mkdirs()
            item.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }
}

internal fun MainActivity.clearExistingModpackFiles(staging: File) {
    val managed = listOf(
        "server.jar", "libraries", "mods", "config", "defaultconfigs",
        "kubejs", "scripts", "plugins", "run.sh", "run.bat",
        "user_jvm_args.txt", "unix_args.txt"
    )
    managed.forEach { name ->
        val target = File(staging, name)
        if (target.exists()) {
            if (!target.deleteRecursively()) {
                throw IllegalStateException("Could not replace existing modpack file: " + name)
            }
        }
    }
}

internal fun MainActivity.commitModpackStaging(staging: File) {
    val original = serverDir.canonicalFile
    val parent = original.parentFile ?: throw IllegalStateException("Invalid server profile path")
    val displaced = File(parent, "." + activeProfileId + "-before-modpack-" + System.currentTimeMillis())
    if (!original.renameTo(displaced)) {
        throw IllegalStateException("Could not move the existing profile aside for safe modpack installation")
    }
    if (!staging.renameTo(original)) {
        displaced.renameTo(original)
        throw IllegalStateException("Could not activate the staged modpack profile; previous profile was restored")
    }
    displaced.deleteRecursively()
}

internal fun MainActivity.installModrinthModpack(selected: ModrinthClient.FileVersion) {
    if (!ensureWorldServerStopped()) return
    if (!selected.fileName.endsWith(".mrpack", true)) {
        console.text = "The selected Modrinth project file is not a .mrpack archive."
        return
    }
    val profileId = activeProfileId
    val profileRoot = serverDir
    status.text = "● PREPARING MODPACK"
    Thread {
        var staging: File? = null
        try {
            val archiveDirectory = File(profileRoot, "modpacks")
            val archive = ModrinthClient.download(selected, archiveDirectory)
            val metadata = ModrinthModpackInstaller.inspect(archive)
            val software = when (metadata.loaderId) {
                "fabric-loader" -> "FABRIC"
                "forge" -> "FORGE"
                else -> throw IllegalStateException("Unsupported modpack loader: " + metadata.loaderId)
            }
            val requiredJava = recommendedJavaMajor(metadata.minecraftVersion)
                ?: throw IllegalStateException("Could not choose Java for Minecraft " + metadata.minecraftVersion)
            if (requiredJava !in RuntimeInstaller.downloadableMajors) {
                throw IllegalStateException(
                    "This pack recommends Java " + requiredJava +
                        ", but an automatic Android runtime is not available. Install a compatible runtime manually."
                )
            }

            runOnUiThread {
                console.text = "Creating a safety backup of profile " + profileId + "…"
            }
            val safetyBackup = if (profileRoot.listFiles()?.isNotEmpty() == true) {
                WorldBackupManager.createBackup(this, profileId)
            } else null

            val javaBeforeInstall = RuntimeInstaller.runtimePath(this, requiredJava)
            if (!javaBeforeInstall.isFile || !javaBeforeInstall.canExecute()) {
                runOnUiThread { console.text = "Installing Java " + requiredJava + " for " + metadata.name + "…" }
                RuntimeInstaller.install(this, requiredJava) { message ->
                    runOnUiThread { console.text = message }
                }
            }
            val selectedJava = RuntimeInstaller.runtimePath(this, requiredJava)
            if (!selectedJava.isFile || !selectedJava.canExecute()) {
                throw IllegalStateException("Java " + requiredJava + " runtime did not install correctly.")
            }

            staging = File(
                profileRoot.parentFile,
                "." + profileId + "-modpack-staging-" + System.currentTimeMillis()
            )
            copyProfileToModpackStaging(profileRoot, staging)
            clearExistingModpackFiles(staging)
            val stagedArchive = File(staging, "modpacks/" + archive.name)
            if (!stagedArchive.isFile) throw IllegalStateException("Could not stage the downloaded .mrpack archive")

            val serverInstallResult = if (software == "FABRIC") {
                ServerSoftwareInstaller.installFabricWithLoaderVersion(
                    metadata.minecraftVersion, metadata.loaderVersion, staging
                ) { message -> runOnUiThread { console.text = message } }
            } else {
                ServerSoftwareInstaller.install(
                    this, "FORGE", metadata.minecraftVersion, metadata.loaderVersion,
                    staging, selectedJava
                ) { message -> runOnUiThread { console.text = message } }
            }

            val result = ModrinthModpackInstaller.install(this, stagedArchive, staging) { message ->
                runOnUiThread { console.text = message }
            }

            // Preserve pack server.properties overrides, changing only the selected world name.
            val properties = File(staging, "server.properties")
            val profilePrefs = getSharedPreferences("profile_" + profileId, Context.MODE_PRIVATE)
            val levelName = profilePrefs.getString("levelName", "world") ?: "world"
            val propertyLines = if (properties.isFile) properties.readText().lines() else emptyList()
            properties.writeText(
                propertyLines.filterNot { it.startsWith("level-name=") }
                    .plus("level-name=" + levelName)
                    .joinToString("\n", postfix = "\n")
            )
            File(staging, "eula.txt").writeText("eula=false\n")

            // Replace the profile directory only after every download, hash and loader install passed.
            commitModpackStaging(staging)
            staging = null
            profilePrefs.edit()
                .putString("software", software)
                .putString("forgeId", serverInstallResult.forgeId ?: "")
                .putString("version", metadata.minecraftVersion)
                .putInt("javaMajor", requiredJava)
                .putBoolean("eula", false)
                .apply()
            runOnUiThread {
                version = metadata.minecraftVersion
                javaMajor = requiredJava
                eula = false
                heap = prefs.getString("heap", heap) ?: heap
                port = prefs.getString("port", port) ?: port
                status.text = "● MODPACK INSTALLED"
                refreshProfile()
                console.text =
                    "Installed " + result.packName + "\nMinecraft " + result.minecraftVersion +
                        " · " + result.loaderId + " " + result.loaderVersion +
                        "\nServer files installed: " + result.installedFiles +
                        "\nClient-only files skipped: " + result.clientOnlySkipped +
                        "\nOptional files skipped: " + result.optionalSkipped +
                        "\nThe previous profile was backed up. EULA acceptance was reset; review Settings before starting." +
                        (if (safetyBackup != null) "\nSafety backup: " + safetyBackup.name else "")
            }
        } catch (e: Exception) {
            staging?.deleteRecursively()
            runOnUiThread {
                status.text = "● MODPACK INSTALL FAILED"
                console.text = "Modpack installation failed: " + e.message +
                    "\nThe previous server profile was left in place. Check Files & backups for the safety backup."
            }
        }
    }.start()
}
