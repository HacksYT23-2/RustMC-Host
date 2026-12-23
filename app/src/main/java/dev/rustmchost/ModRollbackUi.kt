package dev.rustmchost

import android.app.AlertDialog
import android.graphics.Color
import android.widget.TextView
import java.io.File

private data class ModRollbackEntry(
    val archive: File,
    val metadataFile: File,
    val projectId: String,
    val title: String,
    val projectType: String,
    val gameVersion: String,
    val loader: String,
    val installedVersion: String,
    val fileName: String
)

internal fun MainActivity.openModRollbackManager() {
    val backupDirectory = File(filesDir, "mod-update-backups/$activeProfileId")
    val entries = backupDirectory.listFiles()
        ?.filter { it.isFile && it.name.matches(Regex("\\d+-[A-Za-z0-9._+ -]{1,180}")) }
        ?.sortedByDescending { it.lastModified() }
        .orEmpty()
    if (entries.isEmpty()) {
        AlertDialog.Builder(this).setTitle("Mod rollback")
            .setMessage("No previous Modrinth mod/plugin versions have been backed up for this profile yet. RustMC Host keeps a copy when it replaces a tracked mod or plugin.")
            .setPositiveButton("OK", null).show()
        return
    }

    val records = entries.mapNotNull { archive ->
        val metadataFile = File(backupDirectory, archive.name + ".json")
        if (!metadataFile.isFile) return@mapNotNull null
        try {
            val metadata = org.json.JSONObject(metadataFile.readText())
            ModRollbackEntry(
                archive = archive,
                metadataFile = metadataFile,
                projectId = metadata.getString("projectId"),
                title = metadata.getString("title"),
                projectType = metadata.getString("projectType"),
                gameVersion = metadata.getString("gameVersion"),
                loader = metadata.optString("loader"),
                installedVersion = metadata.getString("installedVersion"),
                fileName = metadata.getString("fileName")
            )
        } catch (_: Exception) {
            null
        }
    }
    if (records.isEmpty()) {
        AlertDialog.Builder(this).setTitle("Rollback history unavailable")
            .setMessage("Backup files exist, but they do not have valid version metadata. New updates will create metadata required for one-tap rollback.")
            .setPositiveButton("OK", null).show()
        return
    }
    val labels = records.map {
        "${it.title} · ${it.installedVersion}\nPrevious file: ${it.fileName}"
    }
    AlertDialog.Builder(this).setTitle("Mod rollback · ${records.size} saved version(s)")
        .setItems(labels.toTypedArray()) { _, which ->
            val record = records[which]
            AlertDialog.Builder(this)
                .setTitle("Restore ${record.title}?")
                .setMessage(
                    "Restore the previous file ${record.fileName} for Minecraft ${record.gameVersion}?\n\n" +
                        "The currently installed file will first be preserved in the rollback folder. The server must be stopped."
                )
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Restore version") { _, _ -> restoreModVersion(record) }
                .show()
        }
        .setNegativeButton("Close", null)
        .show()
}

private fun MainActivity.restoreModVersion(record: ModRollbackEntry) {
    if (!ensureWorldServerStopped()) return
    if (!record.archive.isFile || !record.fileName.matches(Regex("[A-Za-z0-9._+ -]{1,180}"))) {
        console.text = "The saved version file is missing or has an unsafe filename."
        return
    }
    if (record.projectType !in setOf("mod", "plugin")) {
        console.text = "This rollback record has an unsupported project type."
        return
    }
    val folder = if (record.projectType == "plugin") "plugins" else "mods"
    val directory = File(serverDir, folder).apply { mkdirs() }
    val tracked = ModUpdateTracker.list(this, activeProfileId).firstOrNull { it.projectId == record.projectId }
    val currentFile = tracked?.let { File(directory, it.fileName) }
    val target = File(directory, record.fileName)
    if (target.exists() && (currentFile == null || target.canonicalFile != currentFile.canonicalFile)) {
        console.text = "Cannot roll back because another file already uses ${record.fileName}. Move that file first."
        return
    }
    val staged = File(directory, ".rustmc-rollback-${System.currentTimeMillis()}.part")
    val rollbackDirectory = File(filesDir, "mod-update-backups/$activeProfileId").apply { mkdirs() }
    val displacedCurrent = currentFile?.takeIf { it.isFile }?.let {
        File(rollbackDirectory, "before-rollback-${System.currentTimeMillis()}-${it.name}")
    }
    status.text = "● RESTORING MOD VERSION"
    Thread {
        try {
            record.archive.inputStream().use { input ->
                staged.outputStream().use { output -> input.copyTo(output) }
            }
            if (staged.length() == 0L) throw IllegalStateException("The saved mod file is empty")
            if (currentFile != null && currentFile.isFile) {
                if (displacedCurrent == null || !currentFile.renameTo(displacedCurrent)) {
                    throw IllegalStateException("Could not preserve the currently installed file")
                }
            }
            if (!staged.renameTo(target)) {
                if (displacedCurrent?.exists() == true && currentFile != null) {
                    displacedCurrent.renameTo(currentFile)
                }
                throw IllegalStateException("Could not install the saved version; the current file was restored")
            }
            val matching = tracked
            if (matching != null) {
                ModUpdateTracker.updateInstalledVersion(
                    this,
                    activeProfileId,
                    matching.copy(
                        installedVersion = "restored-${record.installedVersion}",
                        fileName = record.fileName
                    )
                )
            }
            runOnUiThread {
                status.text = "● PREVIOUS VERSION RESTORED"
                console.text = "Restored ${record.title} from its saved copy.\nThe current file was preserved at: " +
                    (displacedCurrent?.absolutePath ?: "No tracked current file was present") +
                    "\nRestart the server to load the restored file. The update checker will continue to show newer Modrinth releases."
            }
        } catch (e: Exception) {
            staged.delete()
            if (displacedCurrent?.exists() == true && currentFile != null && !currentFile.exists()) {
                displacedCurrent.renameTo(currentFile)
            }
            runOnUiThread {
                status.text = "● ROLLBACK FAILED"
                console.text = "Could not restore ${record.title}: ${e.message}"
            }
        }
    }.start()
}
