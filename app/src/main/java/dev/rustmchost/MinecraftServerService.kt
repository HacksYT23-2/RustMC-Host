package dev.rustmchost

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import java.io.File
import java.io.FileOutputStream

class MinecraftServerService : Service() {
    @Volatile private var process: Process? = null
    @Volatile private var serverThread: Thread? = null
    private val logFile by lazy { File(filesDir, "servers/default/server.log") }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("mcserver", "Minecraft server", NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: "start"
        if (action == "stop") {
            stopServer()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (serverThread?.isAlive == true) {
            startForeground(7, notification("Minecraft server is already starting/running"))
            return START_NOT_STICKY
        }
        startForeground(7, notification("Starting Minecraft server…"))
        serverThread = Thread {
            try {
                // Each server profile has its own working directory, JAR, world, and config.
                val base = File(filesDir, "servers/default")
                val jar = File(base, "server.jar")
                val javaMajor = intent?.getIntExtra("javaMajor", 21) ?: 21
                val java = RuntimeInstaller.runtimePath(this, javaMajor)
                if (!jar.exists()) throw IllegalStateException("Import server.jar first")
                if (!java.exists()) throw IllegalStateException("Install Java $javaMajor runtime first")
                if (!java.isFile || !java.canExecute()) throw IllegalStateException("Java binary is not executable: ${java.absolutePath}")
                base.mkdirs()
                logFile.parentFile?.mkdirs()
                val xms = intent?.getStringExtra("xms") ?: "512M"
                val xmx = intent?.getStringExtra("heap") ?: "2G"
                val extraFlags = (intent?.getStringExtra("jvmFlags") ?: "-XX:+UseG1GC")
                    .trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                val args = mutableListOf(java.absolutePath, "-Xms$xms", "-Xmx$xmx", "-Djava.awt.headless=true")
                args.addAll(extraFlags)
                args.addAll(listOf("-jar", jar.absolutePath, "nogui"))
                logFile.appendText("\\n[Host] Java: ${java.absolutePath}\\n[Host] Java major: $javaMajor\\n[Host] JVM args: ${args.drop(1).takeWhile { it != "-jar" }.joinToString(" ")}\\n[Host] Server JAR: ${jar.absolutePath}\\n[Host] Working directory: ${base.absolutePath}\\n")
                val pb = ProcessBuilder(args).directory(base).redirectErrorStream(true)
                process = pb.start()
                FileOutputStream(logFile, true).bufferedWriter().use { out ->
                    out.write("\n--- RustMC Host started ---\n")
                    process!!.inputStream.bufferedReader().forEachLine { line -> out.write(line); out.newLine(); out.flush() }
                    out.write("--- Server process exited: " + process!!.waitFor() + " ---\n")
                }
            } catch (e: Exception) {
                logFile.parentFile?.mkdirs()
                logFile.appendText("\nRustMC Host launch error: " + e.message + "\n")
            } finally {
                process = null
                serverThread = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.apply { name = "RustMC-Server-Process"; start() }
        return START_NOT_STICKY
    }

    private fun stopServer() {
        try { process?.destroy() } catch (_: Exception) {}
        try { if (process?.isAlive == true) process?.destroyForcibly() } catch (_: Exception) {}
    }

    private fun notification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "mcserver") else Notification.Builder(this)
        return builder.setContentTitle("RustMC Host").setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_upload).setOngoing(true).build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { stopServer(); super.onDestroy() }
}
