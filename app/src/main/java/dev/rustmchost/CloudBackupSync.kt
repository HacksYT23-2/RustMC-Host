package dev.rustmchost

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.util.concurrent.TimeUnit

object CloudBackupScheduler {
    private fun workName(profileId: String) = "rustmc-cloud-backup-$profileId"

    fun schedule(context: Context, profileId: String) {
        require(profileId.matches(Regex("[a-z0-9_-]{1,32}")))
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<CloudBackupWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(24, TimeUnit.HOURS)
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

class CloudBackupWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private fun sha256(inputStream: java.io.InputStream): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        inputStream.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    override fun doWork(): Result {
        val profileId = inputData.getString("profileId") ?: return Result.failure()
        if (!profileId.matches(Regex("[a-z0-9_-]{1,32}"))) return Result.failure()
        val prefs = applicationContext.getSharedPreferences("profile_$profileId", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("autoCloudBackup", false)) return Result.success()
        val treeValue = prefs.getString("cloudBackupTreeUri", null) ?: return Result.failure()
        val runningMarker = File(applicationContext.filesDir, "servers/$profileId/.rustmc-host-running")
        val markerAge = System.currentTimeMillis() - runningMarker.lastModified()
        if (runningMarker.isFile && markerAge in 0..45000L) {
            // Never take a file-level snapshot while Minecraft is actively writing its world.
            return Result.retry()
        }

        return try {
            val archive = WorldBackupManager.createBackup(applicationContext, profileId)
            val tree = Uri.parse(treeValue)
            val documentId = DocumentsContract.getTreeDocumentId(tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
            val resolver = applicationContext.contentResolver
            val alreadyExists = resolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                var found = false
                while (cursor.moveToNext()) {
                    if (nameColumn >= 0 && cursor.getString(nameColumn) == archive.name) {
                        found = true
                        break
                    }
                }
                found
            } ?: false
            if (alreadyExists) return Result.success()
            val temporaryName = archive.name + ".uploading"
            val temporaryDocument = DocumentsContract.createDocument(
                resolver, parent, "application/octet-stream", temporaryName
            ) ?: throw IllegalStateException("Cloud document provider refused to create a temporary upload")
            try {
                var uploadedBytes = 0L
                resolver.openOutputStream(temporaryDocument, "w")?.use { output ->
                    archive.inputStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            uploadedBytes += count
                        }
                    }
                } ?: throw IllegalStateException("Could not open the cloud backup destination")
                if (uploadedBytes != archive.length()) {
                    throw IllegalStateException("Cloud backup upload size mismatch: expected ${archive.length()} bytes, wrote $uploadedBytes")
                }
                val finalized = DocumentsContract.renameDocument(resolver, temporaryDocument, archive.name)
                    ?: throw IllegalStateException("The selected cloud provider could not safely finalize the uploaded backup")
                val localDigest = sha256(archive)
                val remoteDigest = sha256(resolver.openInputStream(finalized)
                    ?: throw IllegalStateException("Cloud provider could not reopen the uploaded backup for verification"))
                if (localDigest != remoteDigest) {
                    try { DocumentsContract.deleteDocument(resolver, finalized) } catch (_: Exception) { }
                    throw IllegalStateException("Cloud backup SHA-256 verification failed")
                }
                RustMcEventNotifications.post(
                    applicationContext,
                    profileId,
                    "Cloud backup completed",
                    "Uploaded and verified ${archive.name} (${android.text.format.Formatter.formatFileSize(applicationContext, uploadedBytes)})."
                )
                Result.success(
                    Data.Builder()
                        .putString("backupName", archive.name)
                        .putLong("backupBytes", uploadedBytes)
                        .putString("cloudUri", finalized.toString())
                        .build()
                )
            } catch (e: Exception) {
                try { DocumentsContract.deleteDocument(resolver, temporaryDocument) } catch (_: Exception) { }
                throw e
            }
        } catch (_: SecurityException) {
            Result.failure()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
