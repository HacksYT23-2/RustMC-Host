package dev.rustmchost

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class MinecraftServerService : Service() {
    private class ServerSession(val profileId: String) {
        @Volatile var process: Process? = null
        @Volatile var worker: Thread? = null
        @Volatile var monitor: Thread? = null
        @Volatile var stopRequested: Boolean = false
        @Volatile var restartRequested: Boolean = false
    }

    private data class LaunchConfig(
        val profileId: String,
        val software: String,
        val forgeId: String,
        val javaMajor: Int,
        val heap: String,
        val xms: String,
        val jvmFlags: String,
        val autoRestart: Boolean
    )

    private val sessions = ConcurrentHashMap<String, ServerSession>()

    private fun processId(process: Process): Long? =
        try {
            (Process::class.java.getMethod("pid").invoke(process) as? Number)?.toLong()
        } catch (_: Exception) { null }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel("mcserver", "Minecraft servers", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: "start"
        val requestedProfile = intent?.getStringExtra("profileId")
        when (action) {
            "command" -> {
                val session = resolveSession(requestedProfile)
                val command = intent?.getStringExtra("command")?.trim().orEmpty()
                if (session != null && command.isNotBlank() && command.length <= 256 &&
                    !command.contains('\n') && !command.contains('\r')) {
                    sendCommand(session, command)
                }
                return START_NOT_STICKY
            }
            "stop" -> {
                resolveSession(requestedProfile)?.let { stopSession(it) }
                return START_NOT_STICKY
            }
            "stop_all" -> {
                sessions.values.toList().forEach { stopSession(it) }
                return START_NOT_STICKY
            }
        }

        val profileId = requestedProfile ?: "default"
        if (!profileId.matches(Regex("[a-z0-9_-]{1,32}"))) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val existing = sessions[profileId]
        if (existing != null) {
            startForeground(7, notification())
            return START_NOT_STICKY
        }

        val session = ServerSession(profileId)
        sessions[profileId] = session
        val config = LaunchConfig(
            profileId = profileId,
            software = intent?.getStringExtra("software") ?: "CUSTOM",
            forgeId = intent?.getStringExtra("forgeId") ?: "",
            javaMajor = intent?.getIntExtra("javaMajor", 21) ?: 21,
            heap = intent?.getStringExtra("heap") ?: "2G",
            xms = intent?.getStringExtra("xms") ?: "512M",
            jvmFlags = intent?.getStringExtra("jvmFlags") ?: "-XX:+UseG1GC",
            autoRestart = intent?.getBooleanExtra("autoRestart", false) ?: false
        )
        startForeground(7, notification())
        session.worker = Thread({ runServer(session, config) }, "RustMC-Server-" + profileId).apply { start() }
        updateNotification()
        return START_NOT_STICKY
    }

    private fun resolveSession(profileId: String?): ServerSession? {
        if (!profileId.isNullOrBlank()) return sessions[profileId]
        return if (sessions.size == 1) sessions.values.firstOrNull() else null
    }

    private fun runServer(session: ServerSession, config: LaunchConfig) {
        val profileId = config.profileId
        val base = File(filesDir, "servers/" + profileId).apply { mkdirs() }
        val logFile = File(base, "server.log")
        val runningMarker = File(base, ".rustmc-host-running")
        try {
            val java = RuntimeInstaller.runtimePath(this, config.javaMajor)
            val jar = File(base, "server.jar")
            val forgeArgs = File(base, "libraries/net/minecraftforge/forge/" + config.forgeId + "/unix_args.txt")
            if (config.software == "FORGE") {
                if (config.forgeId.isBlank() || !forgeArgs.isFile) {
                    throw IllegalStateException("Forge unix_args.txt missing; reinstall the Forge server")
                }
            } else if (!jar.exists()) {
                throw IllegalStateException("Server JAR missing; download or import server software")
            }
            val profileVersion = getSharedPreferences("profile_$profileId", MODE_PRIVATE)
                .getString("version", "") ?: ""
            val requiredJava = JavaRuntimeSupport.recommendedMajor(profileVersion)
            val runtimeMajor = maxOf(config.javaMajor, requiredJava ?: config.javaMajor)
            var java = RuntimeInstaller.runtimePath(this, runtimeMajor)
            val runtimeCheckLines = mutableListOf<String>()
            if (!java.isFile || !java.canExecute()) {
                if (!RuntimeInstaller.isDownloadableOn(this, runtimeMajor)) {
                    throw IllegalStateException(
                        JavaRuntimeSupport.unavailablePackageMessage(runtimeMajor, RuntimeInstaller.runtimeArch(this))
                    )
                }
                runtimeCheckLines += "Preparing Java $runtimeMajor for Minecraft $profileVersion…"
                RuntimeInstaller.install(this, runtimeMajor) { runtimeCheckLines.add(it) }
                java = RuntimeInstaller.runtimePath(this, runtimeMajor)
            }
            if (!java.isFile || !java.canExecute()) {
                throw IllegalStateException(
                    "Java $runtimeMajor runtime is missing or not executable after installation: " + java.absolutePath
                )
            }
            RuntimeInstaller.verifyInstalledRuntime(this, runtimeMajor) { runtimeCheckLines.add(it) }
            if (runtimeMajor != config.javaMajor) {
                getSharedPreferences("profile_$profileId", MODE_PRIVATE).edit()
                    .putInt("javaMajor", runtimeMajor).apply()
                runtimeCheckLines += "Profile Java corrected to compatible major $runtimeMajor."
            }
            if (runtimeCheckLines.isNotEmpty()) {
                logFile.parentFile?.mkdirs()
                logFile.appendText("[Host] Java runtime validation: " + runtimeCheckLines.joinToString(" | ") + "\\n")
            }

            val extraFlags = config.jvmFlags.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            val args = mutableListOf(java.absolutePath, "-Xms" + config.xms, "-Xmx" + config.heap, "-Djava.awt.headless=true")
            args.addAll(extraFlags)
            if (config.software == "FORGE") {
                args.add("@" + forgeArgs.absolutePath)
                args.add("nogui")
            } else {
                args.addAll(listOf("-jar", jar.absolutePath, "nogui"))
            }

            logFile.appendText(
                "\n[Host] Profile: " + profileId + "\n[Host] Software: " + config.software +
                    "\n[Host] Java: " + java.absolutePath + "\n[Host] Java major: " + runtimeMajor +
                    "\n[Host] JVM args: " + args.drop(1).joinToString(" ") +
                    "\n[Host] Working directory: " + base.absolutePath + "\n"
            )
            val builder = ProcessBuilder(args).directory(base).redirectErrorStream(true)
            val nativeLibraryDir = applicationInfo.nativeLibraryDir
            val libcxxRuntime = File(nativeLibraryDir, "libc++_shared.so")
            if (!libcxxRuntime.isFile) {
                throw IllegalStateException(
                    "Android C++ runtime missing from app: " + libcxxRuntime.absolutePath +
                        ". Rebuild/reinstall RustMC Host with the bundled NDK runtime."
                )
            }
            RuntimeInstaller.configureProcessEnvironment(this, java, builder)
            val env = builder.environment()
            logFile.appendText("[Host] Java home: " + env["JAVA_HOME"] + "\n")
            logFile.appendText("[Host] Native library path: " + env["LD_LIBRARY_PATH"] + "\n")

            var restartCount = 0
            while (!session.stopRequested) {
                if (restartCount > 0) {
                    logFile.appendText("\n[Host] Automatic restart attempt " + restartCount + " of 3\n")
                }
                val child = builder.start()
                session.process = child
                runningMarker.writeText("pid=" + (processId(child) ?: 0L) + "\\nheartbeat=" + System.currentTimeMillis() + "\\n")
                postServerEvent(profileId, "Server process launched", "The Java process started. Wait for Minecraft to report Done before inviting players.")
                startMonitor(session, config.software)
                var exitCode = -1
                FileOutputStream(logFile, true).bufferedWriter().use { output ->
                    output.write("\n--- RustMC Host started ---\n")
                    child.inputStream.bufferedReader().forEachLine { line ->
                        output.write(line)
                        output.newLine()
                        output.flush()
                    }
                    exitCode = child.waitFor()
                    output.write("--- Server process exited: " + exitCode + " ---\n")
                }
                session.monitor?.interrupt()
                session.monitor = null
                session.process = null
                if (!session.stopRequested) {
                    val title = if (exitCode == 0) "Server process stopped" else "Server crashed"
                    postServerEvent(profileId, title, "The server process exited with code $exitCode.")
                }
                if (session.restartRequested && !session.stopRequested) {
                    session.restartRequested = false
                    logFile.appendText("[Host] Scheduled restart requested. Relaunching in 5 seconds.\\n")
                    Thread.sleep(5000L)
                    continue
                }
                if (!config.autoRestart || session.stopRequested || exitCode == 0 || restartCount >= 3) break
                restartCount++
                logFile.appendText(
                    "[Host] Server exited unexpectedly (code " + exitCode + "). Restarting in " +
                        (restartCount * 5) + " seconds.\n"
                )
                Thread.sleep(restartCount * 5000L)
            }
        } catch (e: Exception) {
            logFile.parentFile?.mkdirs()
            logFile.appendText("\nRustMC Host launch error: " + e.message + "\n")
            postServerEvent(profileId, "Server failed to start", e.message ?: "Unknown launch error")
        } finally {
            session.monitor?.interrupt()
            session.monitor = null
            session.process = null
            session.worker = null
            runningMarker.delete()
            sessions.remove(profileId, session)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (sessions.isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    updateNotification()
                }
            }
        }
    }

    private fun requestScheduledRestart(session: ServerSession) {
        val running = session.process ?: return
        if (!running.isAlive || session.stopRequested || session.restartRequested) return
        session.restartRequested = true
        postServerEvent(session.profileId, "Scheduled restart", "Saving the world before restarting the server.")
        sendCommand(session, "say RustMC Host scheduled restart: saving world and restarting shortly.")
        sendCommand(session, "save-all flush")
        Thread {
            try {
                Thread.sleep(3000L)
                if (!session.stopRequested && session.process === running && running.isAlive) {
                    sendCommand(session, "stop")
                }
            } catch (_: InterruptedException) { }
        }.apply {
            name = "RustMC-Scheduled-Restart-" + session.profileId
            isDaemon = true
            start()
        }
    }

    private fun sendCommand(session: ServerSession, command: String) {
        try {
            val running = session.process ?: return
            if (!running.isAlive) return
            running.outputStream.write((command + "\n").toByteArray(Charsets.UTF_8))
            running.outputStream.flush()
        } catch (_: Exception) { }
    }

    private fun startMonitor(session: ServerSession, software: String) {
        session.monitor?.interrupt()
        session.monitor = Thread {
            var ticks = 0
            val marker = File(filesDir, "servers/" + session.profileId + "/.rustmc-host-running")
            try {
                while (session.process?.isAlive == true && !session.stopRequested) {
                    val child = session.process ?: break
                    marker.writeText("pid=" + (processId(child) ?: 0L) + "\\nheartbeat=" + System.currentTimeMillis() + "\\n")
                    Thread.sleep(10000)
                    if (session.process?.isAlive != true) break
                    ScheduledServerTasks.drainPending(this, session.profileId) { command ->
                        if (command.equals("restart", ignoreCase = true)) {
                            requestScheduledRestart(session)
                        } else {
                            sendCommand(session, command)
                        }
                    }
                    ticks++
                    if (ticks % 3 == 0) {
                        sendCommand(session, "list")
                        if (software == "PAPER" || software == "PURPUR") sendCommand(session, "tps")
                    }
                }
            } catch (_: InterruptedException) { }
            catch (_: Exception) { }
        }.apply {
            name = "RustMC-Monitor-" + session.profileId
            isDaemon = true
            start()
        }
    }

    private fun stopSession(session: ServerSession) {
        session.stopRequested = true
        postServerEvent(session.profileId, "Server stop requested", "RustMC Host requested a graceful server stop.")
        sendCommand(session, "stop")
        val running = session.process ?: return
        Thread {
            try {
                if (!running.waitFor(6, TimeUnit.SECONDS)) running.destroy()
                if (running.isAlive) running.destroyForcibly()
            } catch (_: Exception) {
                try { running.destroyForcibly() } catch (_: Exception) { }
            }
        }.apply { name = "RustMC-Stop-" + session.profileId; isDaemon = true; start() }
    }

    private fun postServerEvent(profileId: String, title: String, message: String) {
        try {
            val base = File(filesDir, "servers/$profileId").apply { mkdirs() }
            val safeMessage = message.replace('\n', ' ').take(500)
            File(base, ".rustmc-events.log").appendText(
                "${System.currentTimeMillis()} | $title | $safeMessage\n"
            )
            val manager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel("mcserver-events", "Minecraft server events", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val openApp = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("profileId", profileId)
            }
            val pending = PendingIntent.getActivity(
                this,
                profileId.hashCode(),
                openApp,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(this, "mcserver-events")
            } else {
                Notification.Builder(this)
            }
            manager.notify(
                2000 + (profileId.hashCode() and 0x3ff),
                builder.setContentTitle("RustMC Host · $title")
                    .setContentText(profileId + ": " + safeMessage)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .build()
            )
        } catch (_: SecurityException) {
            // Android 13+ notification permission may be denied; the event remains in the profile log.
        } catch (_: Exception) { }
    }

    private fun updateNotification() {
        if (sessions.isEmpty()) return
        getSystemService(NotificationManager::class.java).notify(7, notification())
    }

    private fun notification(): Notification {
        val count = sessions.size
        val detail = if (count == 1) "1 Minecraft server running" else "$count Minecraft servers running"
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, "mcserver")
        } else {
            Notification.Builder(this)
        }
        return builder.setContentTitle("RustMC Host")
            .setContentText(detail)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(count > 0)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        sessions.values.toList().forEach { session ->
            session.stopRequested = true
            try { session.process?.destroy() } catch (_: Exception) { }
            File(filesDir, "servers/" + session.profileId + "/.rustmc-host-running").delete()
        }
        super.onDestroy()
    }
}
