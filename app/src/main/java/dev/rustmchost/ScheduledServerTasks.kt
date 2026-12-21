package dev.rustmchost

import android.content.Context
import android.util.Base64
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ScheduledServerTask(
    val id: String,
    val title: String,
    val command: String,
    val intervalHours: Int,
    val enabled: Boolean,
    val lastRunAt: Long = 0L
)

object ScheduledServerTasks {
    private const val KEY = "scheduledServerTasks"
    private val queueLock = Any()

    fun list(context: Context, profileId: String): List<ScheduledServerTask> {
        val raw = context.getSharedPreferences("profile_$profileId", Context.MODE_PRIVATE)
            .getString(KEY, "[]") ?: "[]"
        return try {
            val array = org.json.JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val task = ScheduledServerTask(
                    id = item.optString("id"),
                    title = item.optString("title"),
                    command = item.optString("command"),
                    intervalHours = item.optInt("intervalHours", 24),
                    enabled = item.optBoolean("enabled", true),
                    lastRunAt = item.optLong("lastRunAt", 0L)
                )
                if (valid(task)) task else null
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(context: Context, profileId: String, tasks: List<ScheduledServerTask>) {
        require(profileId.matches(Regex("[a-z0-9_-]{1,32}"))) { "Invalid profile ID" }
        val array = org.json.JSONArray()
        tasks.forEach { task ->
            require(valid(task)) { "Invalid scheduled task" }
            array.put(org.json.JSONObject().apply {
                put("id", task.id)
                put("title", task.title)
                put("command", task.command)
                put("intervalHours", task.intervalHours)
                put("enabled", task.enabled)
                put("lastRunAt", task.lastRunAt)
            })
        }
        context.getSharedPreferences("profile_$profileId", Context.MODE_PRIVATE)
            .edit().putString(KEY, array.toString()).apply()
        tasks.forEach { sync(context, profileId, it) }
    }

    fun add(context: Context, profileId: String, title: String, command: String, intervalHours: Int) {
        val task = ScheduledServerTask(
            id = UUID.randomUUID().toString(),
            title = title.trim().take(48),
            command = command.trim(),
            intervalHours = intervalHours,
            enabled = true
        )
        require(valid(task)) { "Use a title, a valid command, and an interval between 1 and 24 hours." }
        save(context, profileId, list(context, profileId) + task)
    }

    fun update(context: Context, profileId: String, updated: ScheduledServerTask) {
        save(context, profileId, list(context, profileId).map { if (it.id == updated.id) updated else it })
    }

    fun remove(context: Context, profileId: String, taskId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(profileId, taskId))
        val remaining = list(context, profileId).filterNot { it.id == taskId }
        val array = org.json.JSONArray()
        remaining.forEach { task ->
            array.put(org.json.JSONObject().apply {
                put("id", task.id)
                put("title", task.title)
                put("command", task.command)
                put("intervalHours", task.intervalHours)
                put("enabled", task.enabled)
                put("lastRunAt", task.lastRunAt)
            })
        }
        context.getSharedPreferences("profile_$profileId", Context.MODE_PRIVATE)
            .edit().putString(KEY, array.toString()).apply()
    }

    private fun valid(task: ScheduledServerTask): Boolean =
        task.id.matches(Regex("[A-Za-z0-9-]{8,40}")) &&
            task.title.isNotBlank() && task.title.length <= 48 &&
            task.command.isNotBlank() && task.command.length <= 256 &&
            !task.command.contains('\n') && !task.command.contains('\r') &&
            !task.command.contains('\u0000') &&
            task.intervalHours in 1..24

    private fun workName(profileId: String, taskId: String) = "rustmc-task-$profileId-$taskId"

    private fun sync(context: Context, profileId: String, task: ScheduledServerTask) {
        val name = workName(profileId, task.id)
        if (!task.enabled) {
            WorkManager.getInstance(context).cancelUniqueWork(name)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .build()
        val request = PeriodicWorkRequestBuilder<ScheduledServerTaskWorker>(
            task.intervalHours.toLong(), TimeUnit.HOURS
        )
            .setInitialDelay(task.intervalHours.toLong(), TimeUnit.HOURS)
            .setConstraints(constraints)
            .setInputData(
                Data.Builder()
                    .putString("profileId", profileId)
                    .putString("taskId", task.id)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            name, ExistingPeriodicWorkPolicy.UPDATE, request
        )
    }

    internal fun enqueuePending(context: Context, profileId: String, task: ScheduledServerTask) {
        val directory = File(context.filesDir, "servers/$profileId").apply { mkdirs() }
        val queue = File(directory, ".scheduled-commands.pending")
        val encoded = Base64.encodeToString(
            task.command.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        synchronized(queueLock) {
            FileOutputStream(queue, true).bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.append(System.currentTimeMillis().toString())
                    .append('|').append(task.id).append('|').append(encoded).append('\n')
            }
        }
    }

    /** Atomically claims the pending queue so each scheduled command is delivered once. */
    fun drainPending(context: Context, profileId: String, execute: (String) -> Unit) {
        val directory = File(context.filesDir, "servers/$profileId")
        val pending = File(directory, ".scheduled-commands.pending")
        if (!pending.isFile) return
        val claimed = File(directory, ".scheduled-commands-${System.nanoTime()}.processing")
        synchronized(queueLock) {
            if (!pending.renameTo(claimed)) return
        }
        try {
            claimed.forEachLine(Charsets.UTF_8) { line ->
                val parts = line.split('|', limit = 3)
                if (parts.size != 3) return@forEachLine
                val createdAt = parts[0].toLongOrNull() ?: return@forEachLine
                if (System.currentTimeMillis() - createdAt !in 0..86400000L) return@forEachLine
                val command = try {
                    String(Base64.decode(parts[2], Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
                } catch (_: Exception) { return@forEachLine }
                if (command.isNotBlank() && command.length <= 256 &&
                    !command.contains('\n') && !command.contains('\r')) {
                    execute(command)
                    File(directory, ".scheduled-tasks.log").appendText(
                        "${System.currentTimeMillis()} delivered task ${parts[1]}: $command\n"
                    )
                }
            }
        } finally {
            claimed.delete()
        }
    }

    internal fun recordRun(context: Context, profileId: String, task: ScheduledServerTask) {
        val updated = task.copy(lastRunAt = System.currentTimeMillis())
        val prefs = context.getSharedPreferences("profile_$profileId", Context.MODE_PRIVATE)
        val tasks = list(context, profileId).map { if (it.id == task.id) updated else it }
        val array = org.json.JSONArray()
        tasks.forEach { item ->
            array.put(org.json.JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("command", item.command)
                put("intervalHours", item.intervalHours)
                put("enabled", item.enabled)
                put("lastRunAt", item.lastRunAt)
            })
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }
}

class ScheduledServerTaskWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val profileId = inputData.getString("profileId") ?: return Result.failure()
        val taskId = inputData.getString("taskId") ?: return Result.failure()
        if (!profileId.matches(Regex("[a-z0-9_-]{1,32}"))) return Result.failure()
        val task = ScheduledServerTasks.list(applicationContext, profileId)
            .firstOrNull { it.id == taskId && it.enabled } ?: return Result.success()
        val marker = File(applicationContext.filesDir, "servers/$profileId/.rustmc-host-running")
        val markerAge = System.currentTimeMillis() - marker.lastModified()
        if (!marker.isFile || markerAge !in 0..45000L) {
            // A scheduled task should not wake or launch a server unexpectedly.
            return Result.success()
        }
        val minimumGap = (task.intervalHours * 60L * 60L * 1000L * 0.75).toLong()
        if (task.lastRunAt > 0L && System.currentTimeMillis() - task.lastRunAt < minimumGap) {
            return Result.success()
        }
        return try {
            ScheduledServerTasks.enqueuePending(applicationContext, profileId, task)
            ScheduledServerTasks.recordRun(applicationContext, profileId, task)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
