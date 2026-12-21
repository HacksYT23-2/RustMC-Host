package dev.rustmchost

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream

internal fun MainActivity.showBackupManager() {
    val enabled = CheckBox(this).apply {
        text = "Create an automatic backup every 24 hours"
        setTextColor(Color.WHITE)
        isChecked = prefs.getBoolean("autoBackup", false)
    }
    enabled.setOnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean("autoBackup", checked).apply()
        if (checked) BackupScheduler.schedule(this, activeProfileId)
        else BackupScheduler.cancel(this, activeProfileId)
        console.text = if (checked) "Daily local backup scheduled for profile " + activeProfileId
            else "Automatic local backups disabled for profile " + activeProfileId
    }
    val cloudEnabled = CheckBox(this).apply {
        text = "Sync a daily backup to a cloud/document folder"
        setTextColor(Color.WHITE)
        isChecked = prefs.getBoolean("autoCloudBackup", false)
    }
    cloudEnabled.setOnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean("autoCloudBackup", checked).apply()
        if (!checked) {
            CloudBackupScheduler.cancel(this, activeProfileId)
            console.text = "Cloud backup sync disabled for " + activeProfileId
        } else {
            val destination = prefs.getString("cloudBackupTreeUri", null)
            if (destination.isNullOrBlank()) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }, 15)
            } else {
                CloudBackupScheduler.schedule(this, activeProfileId)
                console.text = "Daily cloud backup sync scheduled for " + activeProfileId
            }
        }
    }
    val chooseCloudFolder = Button(this).apply {
        text = "Choose cloud backup folder"
        isAllCaps = false
        setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }, 15)
        }
    }
    AlertDialog.Builder(this).setTitle("World & server backups")
        .setView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 12, 22, 8)
            addView(TextView(this@showBackupManager).apply {
                text = "Backups include server files, worlds, settings, mods and plugins. Stop the server for manual backups; scheduled backups wait for the server to stop. Log files and cache folders are skipped."
                setTextColor(Color.LTGRAY)
                textSize = 12f
                setPadding(0, 0, 0, 12)
            })
            addView(enabled)
            addView(cloudEnabled)
            addView(chooseCloudFolder)
            addView(Button(this@showBackupManager).apply {
                text = "Import backup ZIP from device"
                isAllCaps = false
                setOnClickListener { importBackupFromDevice() }
            })
        })
        .setNegativeButton("Close", null)
        .setNeutralButton("Browse backups") { _, _ -> browseProfileBackups() }
        .setPositiveButton("Back up now") { _, _ -> createProfileBackup() }
        .show()
}

internal fun MainActivity.importBackupFromDevice() {
    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "application/zip"
    }, 12)
}

internal fun MainActivity.importBackupUri(uri: android.net.Uri) {
    val directory = WorldBackupManager.backupDirectory(this, activeProfileId)
    val destination = File(directory, activeProfileId + "-imported-" + System.currentTimeMillis() + ".zip")
    val temporary = File(directory, destination.name + ".part")
    status.text = "● IMPORTING BACKUP"
    Thread {
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                java.io.FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 2L * 1024 * 1024 * 1024) {
                            throw IllegalStateException("Backup ZIP exceeds the 2 GB import limit")
                        }
                        output.write(buffer, 0, count)
                    }
                }
            } ?: throw IllegalStateException("Could not read the selected ZIP")
            var hasMetadata = false
            java.util.zip.ZipFile(temporary).use { zip ->
                val entries = zip.entries()
                var count = 0
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    count++
                    if (count > 100000) throw IllegalStateException("Backup contains too many entries")
                    val name = entry.name.replace('\\', '/')
                    if (name.startsWith("/") || name.split('/').any { it == ".." } || name.contains(":")) {
                        throw SecurityException("Unsafe ZIP entry: " + name)
                    }
                    if (name == "rustmc-backup.properties") {
                        val metadata = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                        if (!metadata.contains("format=rustmc-backup-v1")) {
                            throw IllegalStateException("This ZIP is not a RustMC Host backup")
                        }
                        hasMetadata = true
                    }
                }
            }
            if (!hasMetadata) throw IllegalStateException("Backup metadata file is missing")
            if (!temporary.renameTo(destination)) throw IllegalStateException("Could not save imported backup")
            runOnUiThread {
                status.text = "● BACKUP IMPORTED"
                console.text = "Imported " + destination.name + ". Use Files & backups → Browse backups to restore it."
            }
        } catch (e: Exception) {
            temporary.delete()
            runOnUiThread {
                status.text = "● BACKUP IMPORT FAILED"
                console.text = "Backup import error: " + e.message
            }
        }
    }.start()
}

internal fun MainActivity.createProfileBackup() {
    if (!ensureWorldServerStopped()) return
    status.text = "● CREATING BACKUP"
    Thread {
        try {
            val backup = WorldBackupManager.createBackup(this, activeProfileId)
            RustMcEventNotifications.post(
                this,
                activeProfileId,
                "Backup completed",
                "Created ${backup.name} (${android.text.format.Formatter.formatFileSize(this, backup.length())})."
            )
            runOnUiThread {
                status.text = "● BACKUP COMPLETE"
                console.text = "Created backup: " + backup.absolutePath + "\nSize: " +
                    android.text.format.Formatter.formatFileSize(this, backup.length())
            }
        } catch (e: Exception) {
            runOnUiThread { status.text = "● BACKUP FAILED"; console.text = "Backup error: " + e.message }
        }
    }.start()
}

internal fun MainActivity.browseProfileBackups() {
    val backups = WorldBackupManager.listBackups(this, activeProfileId)
    if (backups.isEmpty()) {
        AlertDialog.Builder(this).setTitle("No backups yet")
            .setMessage("Create a backup first. Automatic backups can run every 24 hours.")
            .setPositiveButton("OK", null).show()
        return
    }
    val labels = backups.map { it.name + "  ·  " + android.text.format.Formatter.formatFileSize(this, it.length()) }
    AlertDialog.Builder(this).setTitle("Backups · " + activeProfileId)
        .setItems(labels.toTypedArray()) { _, which -> showBackupActions(backups[which]) }
        .setNegativeButton("Close", null).show()
}

internal fun MainActivity.exportBackupFile(file: File) {
    if (!file.isFile || !file.name.endsWith(".zip", true)) return
    exportPendingFile = file
    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "application/zip"
        putExtra(Intent.EXTRA_TITLE, file.name)
    }, 11)
}

internal fun MainActivity.showBackupActions(backup: File) {
    AlertDialog.Builder(this).setTitle(backup.name)
        .setItems(arrayOf("Restore this backup", "Export backup ZIP", "Delete backup", "Import as new profile")) { _, which ->
            when (which) {
                0 -> AlertDialog.Builder(this).setTitle("Restore server backup?")
                    .setMessage("Current server files will be overwritten where the backup contains matching files. RustMC Host will create a safety backup first.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Restore") { _, _ ->
                        if (!ensureWorldServerStopped()) return@setPositiveButton
                        status.text = "● RESTORING BACKUP"
                        Thread {
                            try {
                                WorldBackupManager.createBackup(this, activeProfileId)
                                WorldBackupManager.restoreBackup(this, activeProfileId, backup)
                                runOnUiThread {
                                    status.text = "● RESTORE COMPLETE"
                                    console.text = "Restored " + backup.name + ". Restart the server to load restored files."
                                    refreshProfile()
                                }
                            } catch (e: Exception) {
                                runOnUiThread { status.text = "● RESTORE FAILED"; console.text = "Restore error: " + e.message }
                            }
                        }.start()
                    }.show()
                1 -> exportBackupFile(backup)
                3 -> importBackupAsNewProfile(backup)
                2 -> AlertDialog.Builder(this).setTitle("Delete backup?")
                    .setMessage("This cannot be undone.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                        console.text = if (backup.delete()) "Deleted backup " + backup.name else "Could not delete backup."
                    }.show()
            }
        }.show()
}
