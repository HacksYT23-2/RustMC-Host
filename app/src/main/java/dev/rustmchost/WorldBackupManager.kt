package dev.rustmchost

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object WorldBackupManager {
    fun backupDirectory(context: Context, profileId: String): File =
        File(context.filesDir, "backups/$profileId").apply { mkdirs() }

    fun createBackup(context: Context, profileId: String): File {
        require(profileId.matches(Regex("[a-z0-9_-]{1,32}"))) { "Invalid server profile" }
        val source = File(context.filesDir, "servers/$profileId")
        if (!source.isDirectory) throw IOException("Server profile directory does not exist")
        val destinationDir = backupDirectory(context, profileId)
        val timestamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val destination = File(destinationDir, "$profileId-$timestamp.zip")
        val temporary = File(destinationDir, destination.name + ".part")
        val excludedNames = setOf("logs", "crash-reports", "backups", "cache", ".restore-staging")
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(temporary))).use { zip ->
                source.walkTopDown().forEach { item ->
                    if (item == source) return@forEach
                    val relative = item.relativeTo(source).invariantSeparatorsPath
                    if (relative.split('/').any { it in excludedNames || it.startsWith(".restore-staging-") } ||
                        item.name.endsWith(".log", true) ||
                        item.name.endsWith(".part", true) ||
                        Files.isSymbolicLink(item.toPath())) return@forEach
                    val entryName = relative + if (item.isDirectory) "/" else ""
                    zip.putNextEntry(ZipEntry(entryName))
                    if (item.isFile) FileInputStream(item).use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                val metadata = "profile=$profileId\ncreated=$timestamp\nformat=rustmc-backup-v1\n"
                zip.putNextEntry(ZipEntry("rustmc-backup.properties"))
                zip.write(metadata.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            if (!temporary.renameTo(destination)) throw IOException("Could not finalize backup archive")
            return destination
        } catch (e: Exception) {
            temporary.delete()
            throw e
        }
    }

    fun restoreBackup(context: Context, profileId: String, archive: File) {
        require(profileId.matches(Regex("[a-z0-9_-]{1,32}"))) { "Invalid server profile" }
        if (!archive.isFile || !archive.name.endsWith(".zip", true)) throw IOException("Select a valid ZIP backup")
        val target = File(context.filesDir, "servers/$profileId").apply { mkdirs() }
        val staging = File(target, ".restore-staging-${System.currentTimeMillis()}")
        staging.mkdirs()
        try {
            ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val name = entry.name.replace('\\', '/')
                    val parts = name.split('/')
                    if (name.startsWith("/") || parts.any { it == ".." } || name.contains(":")) {
                        throw SecurityException("Unsafe archive path: $name")
                    }
                    if (name != "rustmc-backup.properties") {
                        val output = File(staging, name)
                        if (!output.canonicalPath.startsWith(staging.canonicalPath + File.separator) &&
                            output.canonicalPath != staging.canonicalPath) {
                            throw SecurityException("Unsafe archive path: $name")
                        }
                        if (entry.isDirectory || name.endsWith("/")) output.mkdirs()
                        else {
                            output.parentFile?.mkdirs()
                            FileOutputStream(output).use { zip.copyTo(it) }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            staging.walkTopDown().forEach { item ->
                if (item == staging) return@forEach
                val relative = item.relativeTo(staging)
                val destination = File(target, relative.path)
                if (item.isDirectory) destination.mkdirs()
                else {
                    destination.parentFile?.mkdirs()
                    Files.copy(item.toPath(), destination.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                }
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    fun listBackups(context: Context, profileId: String): List<File> =
        backupDirectory(context, profileId).listFiles()
            ?.filter { it.isFile && it.extension.equals("zip", true) }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
}

object BackupScheduler {
    private fun workName(profileId: String) = "rustmc-backup-$profileId"

    fun schedule(context: Context, profileId: String) {
        require(profileId.matches(Regex("[a-z0-9_-]{1,32}")))
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .build()
        val request = PeriodicWorkRequestBuilder<ServerBackupWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setInputData(Data.Builder().putString("profileId", profileId).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            workName(profileId), ExistingPeriodicWorkPolicy.UPDATE, request
        )
    }

    fun cancel(context: Context, profileId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(profileId))
    }
}

class ServerBackupWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val profileId = inputData.getString("profileId") ?: return Result.failure()
        if (!profileId.matches(Regex("[a-z0-9_-]{1,32}"))) return Result.failure()
        val runningMarker = File(applicationContext.filesDir, "servers/" + profileId + "/.rustmc-host-running")
        if (runningMarker.isFile && System.currentTimeMillis() - runningMarker.lastModified() in 0..45000L) {
            return Result.retry()
        }
        return try {
            val backup = WorldBackupManager.createBackup(applicationContext, profileId)
            Result.success(Data.Builder().putString("backupPath", backup.absolutePath).build())
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
