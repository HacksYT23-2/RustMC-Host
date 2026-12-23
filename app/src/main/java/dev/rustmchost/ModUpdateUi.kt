package dev.rustmchost

import android.app.AlertDialog
import android.graphics.Color
import java.io.File
import java.util.UUID

private data class ModUpdateCheck(
    val installed: TrackedModProject,
    val latest: ModrinthClient.FileVersion?,
    val error: String? = null
) {
    val hasUpdate: Boolean
        get() = latest != null && latest.versionNumber != installed.installedVersion
}

internal fun MainActivity.openModUpdateManager() {
    val tracked = ModUpdateTracker.list(this, activeProfileId)
    if (tracked.isEmpty()) {
        AlertDialog.Builder(this).setTitle("Mod & plugin updates")
            .setMessage("No Modrinth projects are being tracked for this profile yet. Install a mod or plugin from the Modrinth browser and RustMC Host will add it to this update list automatically.")
            .setPositiveButton("Open Modrinth") { _, _ -> openModrinthBrowser() }
            .setNegativeButton("Close", null).show()
        return
    }

    val progress = AlertDialog.Builder(this)
        .setTitle("Checking Modrinth updates")
        .setMessage("Checking ${tracked.size} tracked project(s) against the selected game version…")
        .setNegativeButton("Cancel", null)
        .create()
    progress.show()
    Thread {
        val checks = tracked.map { entry ->
            try {
                val project = ModrinthClient.project(entry.projectId)
                val latest = ModrinthClient.versions(project, entry.gameVersion, entry.loader).firstOrNull()
                ModUpdateCheck(entry, latest)
            } catch (e: Exception) {
                ModUpdateCheck(entry, null, e.message ?: "Unknown Modrinth error")
            }
        }
        runOnUiThread {
            progress.dismiss()
            val labels = checks.map { check ->
                val status = when {
                    check.error != null -> "CHECK FAILED"
                    check.latest == null -> "NO COMPATIBLE RELEASE"
                    check.hasUpdate -> "UPDATE AVAILABLE"
                    else -> "UP TO DATE"
                }
                check.installed.title + " · " + status +
                    "\nInstalled: " + check.installed.installedVersion +
                    (check.latest?.let { "\nLatest: " + it.versionNumber } ?: "")
            }
            AlertDialog.Builder(this).setTitle("Mod updates · ${checks.size} tracked")
                .setItems(labels.toTypedArray()) { _, which ->
                    val check = checks[which]
                    val latest = check.latest
                    when {
                        check.error != null -> showModUpdateMessage(check.installed.title, check.error)
                        latest == null -> showModUpdateMessage(
                            check.installed.title,
                            "No compatible release was found for Minecraft ${check.installed.gameVersion} and loader ${check.installed.loader.ifBlank { "any" }}."
                        )
                        latest.versionNumber != check.installed.installedVersion ->
                            AlertDialog.Builder(this)
                                .setTitle("Update ${check.installed.title}?")
                                .setMessage(
                                    "Installed: ${check.installed.installedVersion}\nAvailable: ${latest.versionNumber}\n\n" +
                                        "RustMC Host will download to a staging folder, preserve the previous file in app-private update backups, then replace the installed file. The server must be stopped."
                                )
                                .setNegativeButton("Later", null)
                                .setPositiveButton("Install update") { _, _ -> installTrackedModUpdate(check.installed, latest) }
                                .show()
                        else -> showModUpdateMessage(check.installed.title, "This project is already on its latest compatible version.")
                    }
                }
                .setPositiveButton("Close", null)
                .setNeutralButton("Forget project") { _, _ ->
                    val removeOptions = tracked.map { it.title }.toTypedArray()
                    AlertDialog.Builder(this).setTitle("Remove update tracking")
                        .setItems(removeOptions) { _, which ->
                            ModUpdateTracker.remove(this, activeProfileId, tracked[which].projectId)
                            console.text = "Stopped tracking " + tracked[which].title + ". Installed files were not deleted."
                        }.setNegativeButton("Cancel", null).show()
                }
                .show()
        }
    }.start()
}

private fun MainActivity.showModUpdateMessage(title: String, message: String) {
    AlertDialog.Builder(this).setTitle(title).setMessage(message)
        .setPositiveButton("OK", null).show()
}

internal fun MainActivity.installTrackedModUpdate(
    installed: TrackedModProject,
    latest: ModrinthClient.FileVersion
) {
    if (!ensureWorldServerStopped()) return
    val folderName = if (installed.projectType == "plugin") "plugins" else "mods"
    val destinationDirectory = File(serverDir, folderName)
    val oldFile = File(destinationDirectory, installed.fileName)
    val stagingDirectory = File(cacheDir, "modrinth-update-${installed.projectId}")
    val replacement = File(destinationDirectory, ".rustmc-update-${UUID.randomUUID()}.part")
    status.text = "● UPDATING ${installed.projectType.uppercase()}"
    Thread {
        var backupFile: File? = null
        try {
            stagingDirectory.deleteRecursively()
            if (!stagingDirectory.mkdirs()) throw IllegalStateException("Could not create update staging directory")
            if (!destinationDirectory.exists() && !destinationDirectory.mkdirs()) {
                throw IllegalStateException("Could not create the destination folder")
            }
            val downloaded = ModrinthClient.download(latest, stagingDirectory)
            val target = File(destinationDirectory, downloaded.name)
            if (target.exists() && target.canonicalFile != oldFile.canonicalFile) {
                throw IllegalStateException("A different installed file already uses the new version's filename: " + target.name)
            }
            downloaded.copyTo(replacement, overwrite = false)
            if (oldFile.isFile) {
                val backupDirectory = File(filesDir, "mod-update-backups/$activeProfileId").apply { mkdirs() }
                backupFile = File(backupDirectory, System.currentTimeMillis().toString() + "-" + oldFile.name)
                if (!oldFile.renameTo(backupFile!!)) {
                    throw IllegalStateException("Could not preserve the previous file before updating")
                }
                File(backupDirectory, backupFile.name + ".json").writeText(
                    org.json.JSONObject().apply {
                        put("projectId", installed.projectId)
                        put("title", installed.title)
                        put("projectType", installed.projectType)
                        put("gameVersion", installed.gameVersion)
                        put("loader", installed.loader)
                        put("installedVersion", installed.installedVersion)
                        put("fileName", installed.fileName)
                    }.toString()
                )
            }
            if (!replacement.renameTo(target)) {
                backupFile?.takeIf { it.exists() }?.renameTo(oldFile)
                throw IllegalStateException("Could not activate the downloaded update; the previous file was restored")
            }
            ModUpdateTracker.updateInstalledVersion(
                this,
                activeProfileId,
                installed.copy(
                    installedVersion = latest.versionNumber,
                    fileName = target.name
                )
            )
            runOnUiThread {
                status.text = "● UPDATE INSTALLED"
                console.text = "Updated ${installed.title} to ${latest.versionNumber}.\nPrevious file backup: " +
                    (backupFile?.absolutePath ?: "No previous file was present") +
                    "\nRestart the server to load the new version."
            }
        } catch (e: Exception) {
            replacement.delete()
            if (backupFile?.exists() == true && !oldFile.exists()) backupFile.renameTo(oldFile)
            backupFile?.let { File(it.parentFile, it.name + ".json").delete() }
            runOnUiThread {
                status.text = "● UPDATE FAILED"
                console.text = "Could not update ${installed.title}: ${e.message}"
            }
        } finally {
            stagingDirectory.deleteRecursively()
        }
    }.start()
}
