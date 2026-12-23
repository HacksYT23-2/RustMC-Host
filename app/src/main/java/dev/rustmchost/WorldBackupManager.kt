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
                        item.name == ".scheduled-commands.pending" ||
                        item.name.startsWith(".scheduled-commands-") ||
                        item.name == ".scheduled-tasks.log" ||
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
        val serversRoot = File(context.filesDir, "servers").apply { mkdirs() }
        val target = File(serversRoot, profileId)
        val stamp = System.currentTimeMillis()
        val staging = File(serversRoot, ".$profileId-restore-staging-$stamp")
        val displaced = File(serversRoot, ".$profileId-before-restore-$stamp")
        staging.mkdirs()
        try {
            ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
                var entry = zip.nextEntry
                var entryCount = 0
                var expandedBytes = 0L
                while (entry != null) {
                    entryCount++
                    if (entryCount > 100000) throw IOException("Backup contains too many ZIP entries")
                    val name = entry.name.replace('\\', '/')
                    val parts = name.split('/')
                    if (name.startsWith("/") || parts.any { it == ".." } || name.contains(":") || name.contains('\u0000')) {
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
                            FileOutputStream(output).use { destination ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    expandedBytes += count
                                    if (expandedBytes > 4L * 1024 * 1024 * 1024) {
                                        throw IOException("Restored backup exceeds the 4 GB expanded size limit")
                                    }
                                    destination.write(buffer, 0, count)
                                }
                            }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            val metadata = File(staging, "rustmc-backup.properties")
            if (!metadata.isFile || !metadata.readText().contains("format=rustmc-backup-v1")) {
                throw IOException("This ZIP is not a valid RustMC Host backup")
            }
            if (target.exists() && !target.renameTo(displaced)) {
                throw IOException("Could not move the existing profile aside for restoration")
            }
            if (!staging.renameTo(target)) {
                if (displaced.exists()) displaced.renameTo(target)
                throw IOException("Could not activate the restored profile; previous profile was restored")
            }
            displaced.deleteRecursively()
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
            RustMcEventNotifications.post(
                applicationContext,
                profileId,
                "Daily backup completed",
                "Saved ${backup.name} (${android.text.format.Formatter.formatFileSize(applicationContext, backup.length())})."
            )
            Result.success(Data.Builder().putString("backupPath", backup.absolutePath).build())
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
