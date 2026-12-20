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
import java.util.concurrent.TimeUnit

class MinecraftServerService : Service() {
    @Volatile private var process: Process? = null
    @Volatile private var serverThread: Thread? = null
    @Volatile private var monitorThread: Thread? = null
    @Volatile private var activeLogFile: File? = null
    @Volatile private var stopRequested = false

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("mcserver", "Minecraft server", NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: "start") {
            "command" -> {
                val command = intent?.getStringExtra("command")?.trim().orEmpty()
                if (process == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (command.isNotBlank() && command.length <= 256 && !command.contains('\n') && !command.contains('\r')) {
                    sendCommand(command)
                }
                return START_NOT_STICKY
            }
            "stop" -> {
                stopRequested = true
                sendCommand("stop")
                if (process == null && serverThread?.isAlive != true) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }
        if (serverThread?.isAlive == true) {
            startForeground(7, notification("Minecraft server is already starting/running"))
            return START_NOT_STICKY
        }
        stopRequested = false
        startForeground(7, notification("Starting Minecraft server…"))
        serverThread = Thread {
            try {
                val profileId = intent?.getStringExtra("profileId") ?: "default"
                if (!profileId.matches(Regex("[a-z0-9_-]{1,32}"))) throw IllegalArgumentException("Invalid server profile")
                val base = File(filesDir, "servers/$profileId").apply { mkdirs() }
                val logFile = File(base, "server.log")
                activeLogFile = logFile
                val jar = File(base, "server.jar")
                val javaMajor = intent?.getIntExtra("javaMajor", 21) ?: 21
                val java = RuntimeInstaller.runtimePath(this, javaMajor)
                val software = intent?.getStringExtra("software") ?: "CUSTOM"
                val autoRestart = intent?.getBooleanExtra("autoRestart", false) ?: false
                val forgeId = intent?.getStringExtra("forgeId") ?: ""
                if (software == "FORGE") {
                    val argsFile = File(base, "libraries/net/minecraftforge/forge/$forgeId/unix_args.txt")
                    if (forgeId.isBlank() || !argsFile.isFile) throw IllegalStateException("Forge unix_args.txt missing; reinstall the Forge server")
                } else if (!jar.exists()) {
                    throw IllegalStateException("Server JAR missing; download or import server software")
                }
                if (!java.exists()) throw IllegalStateException("Install Java $javaMajor runtime first")
                if (!java.isFile || !java.canExecute()) throw IllegalStateException("Java binary is not executable: ${java.absolutePath}")

                val xms = intent?.getStringExtra("xms") ?: "512M"
                val xmx = intent?.getStringExtra("heap") ?: "2G"
                val extraFlags = (intent?.getStringExtra("jvmFlags") ?: "-XX:+UseG1GC")
                    .trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                val args = mutableListOf(java.absolutePath, "-Xms$xms", "-Xmx$xmx", "-Djava.awt.headless=true")
                args.addAll(extraFlags)
                if (software == "FORGE") {
                    val argsFile = File(base, "libraries/net/minecraftforge/forge/$forgeId/unix_args.txt")
                    args.add("@${argsFile.absolutePath}")
                    args.add("nogui")
                } else {
                    args.addAll(listOf("-jar", jar.absolutePath, "nogui"))
                }
                logFile.appendText("\n[Host] Profile: $profileId\n[Host] Software: $software\n[Host] Java: ${java.absolutePath}\n[Host] Java major: $javaMajor\n[Host] JVM args: ${args.drop(1).joinToString(" ")}\n[Host] Working directory: ${base.absolutePath}\n")
                val builder = ProcessBuilder(args).directory(base).redirectErrorStream(true)
                val appNativeLibraryDir = applicationInfo.nativeLibraryDir
                val libcxxRuntime = File(appNativeLibraryDir, "libc++_shared.so")
                if (!libcxxRuntime.isFile) {
                    throw IllegalStateException("Android C++ runtime missing from app: ${libcxxRuntime.absolutePath}. Rebuild/reinstall RustMC Host with the bundled NDK runtime.")
                }
                val runtimeHome = java.parentFile?.parentFile
                    ?: throw IllegalStateException("Cannot determine Java runtime home from ${java.absolutePath}")
                val env = builder.environment()
                val libraryPaths = listOf(
                    appNativeLibraryDir,
                    File(runtimeHome, "lib").absolutePath,
                    File(runtimeHome, "lib/server").absolutePath,
                    env["LD_LIBRARY_PATH"]
                ).filterNotNull().filter { it.isNotBlank() }.distinct()
                env["LD_LIBRARY_PATH"] = libraryPaths.joinToString(File.pathSeparator)
                logFile.appendText("[Host] Native library path: ${env["LD_LIBRARY_PATH"]}\\n")
                var restartCount = 0
                while (!stopRequested) {
                    if (restartCount > 0) {
                        logFile.appendText("\n[Host] Automatic restart attempt " + restartCount + " of 3\n")
                    }
                    process = builder.start()
                    startMonitorThread(software)
                    var exitCode = -1
                    FileOutputStream(logFile, true).bufferedWriter().use { out ->
                        out.write("\n--- RustMC Host started ---\n")
                        process!!.inputStream.bufferedReader().forEachLine { line ->
                            out.write(line); out.newLine(); out.flush()
                        }
                        exitCode = process!!.waitFor()
                        out.write("--- Server process exited: " + exitCode + " ---\n")
                    }
                    monitorThread?.interrupt()
                    monitorThread = null
                    process = null
                    if (!autoRestart || stopRequested || exitCode == 0 || restartCount >= 3) break
                    restartCount++
                    logFile.appendText("[Host] Server exited unexpectedly (code " + exitCode +
                        "). Restarting in " + (restartCount * 5) + " seconds.\n")
                    Thread.sleep(restartCount * 5000L)
                }
            } catch (e: Exception) {
                activeLogFile?.let { log ->
                    log.parentFile?.mkdirs()
                    log.appendText("\nRustMC Host launch error: ${e.message}\n")
                }
            } finally {
                monitorThread?.interrupt()
                monitorThread = null
                process = null
                activeLogFile = null
                serverThread = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.apply { name = "RustMC-Server-Process"; start() }
        return START_NOT_STICKY
    }

    private fun sendCommand(command: String) {
        try {
            val running = process ?: return
            if (!running.isAlive) return
            running.outputStream.write((command + "\n").toByteArray(Charsets.UTF_8))
            running.outputStream.flush()
        } catch (_: Exception) { }
    }

    private fun startMonitorThread(software: String) {
        monitorThread?.interrupt()
        monitorThread = Thread {
            try {
                while (process?.isAlive == true) {
                    Thread.sleep(30000)
                    if (process?.isAlive != true) break
                    sendCommand("list")
                    if (software == "PAPER" || software == "PURPUR") sendCommand("tps")
                }
            } catch (_: InterruptedException) { }
        }.apply { name = "RustMC-Monitor"; isDaemon = true; start() }
    }

    private fun stopServer() {
        stopRequested = true
        sendCommand("stop")
        try {
            val running = process
            if (running != null && !running.waitFor(6, TimeUnit.SECONDS)) running.destroy()
            if (running?.isAlive == true) running.destroyForcibly()
        } catch (_: Exception) {
            try { process?.destroyForcibly() } catch (_: Exception) { }
        }
    }

    private fun notification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "mcserver") else Notification.Builder(this)
        return builder.setContentTitle("RustMC Host").setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_upload).setOngoing(true).build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { stopServer(); super.onDestroy() }
}
