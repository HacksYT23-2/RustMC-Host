package dev.rustmchost

import android.content.Context
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

internal fun MainActivity.managePlayers() {
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(18, 8, 18, 0)
    }
    val player = EditText(this).apply {
        hint = "Player name"
        setSingleLine(true)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.LTGRAY)
    }
    val actions = listOf("List online players", "Kick", "Ban", "Unban", "OP", "De-OP", "Whitelist add", "Whitelist remove", "Whitelist on", "Whitelist off", "Show whitelist")
    val picker = Spinner(this).apply {
        adapter = ArrayAdapter(this@managePlayers, android.R.layout.simple_spinner_dropdown_item, actions)
    }
    form.addView(TextView(this).apply { text = "PLAYER ADMINISTRATION"; setTextColor(Color.LTGRAY) })
    form.addView(player)
    form.addView(picker)
    AlertDialog.Builder(this).setTitle("Player management").setView(form)
        .setNegativeButton("Close", null).setPositiveButton("Run action") { _, _ ->
            val name = player.text.toString().trim()
            val action = actions[picker.selectedItemPosition]
            val command = when (action) {
                "List online players" -> "list"
                "Whitelist on" -> "whitelist on"
                "Whitelist off" -> "whitelist off"
                "Show whitelist" -> "whitelist list"
                else -> {
                    if (!name.matches(Regex("[A-Za-z0-9_]{1,16}"))) {
                        console.text = "Enter a valid Minecraft player name."
                        return@setPositiveButton
                    }
                    when (action) {
                        "Kick" -> "kick " + name
                        "Ban" -> "ban " + name
                        "Unban" -> "pardon " + name
                        "OP" -> "op " + name
                        "De-OP" -> "deop " + name
                        "Whitelist add" -> "whitelist add " + name
                        else -> "whitelist remove " + name
                    }
                }
            }
            sendCommandToService(command)
        }.show()
}

internal fun MainActivity.showPerformanceMonitor() {
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    val body = TextView(this).apply {
        setTextColor(Color.WHITE)
        textSize = 13f
        setLineSpacing(dp(3).toFloat(), 1f)
        setPadding(dp(18), dp(12), dp(18), dp(12))
    }
    val ramSamples = mutableListOf<Float>()
    val loadSamples = mutableListOf<Float>()
    var previousChildCpu: Triple<Long, Long, Long>? = null

    fun readChildProcessMetrics(): Pair<String, String> {
        return try {
            val marker = File(serverDir, ".rustmc-host-running")
            if (!marker.isFile || System.currentTimeMillis() - marker.lastModified() !in 0..45000L) {
                previousChildCpu = null
                return Pair("No active child process detected", "Unavailable")
            }
            val markerText = marker.readText()
            val pid = Regex("""pid=(\d+)""").find(markerText)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0L }
                ?: return Pair("PID not published by the server service", "Unavailable")
            val statusFile = File("/proc/$pid/status")
            val statFile = File("/proc/$pid/stat")
            if (!statusFile.isFile || !statFile.isFile) {
                previousChildCpu = null
                return Pair("PID $pid · /proc access unavailable", "Unavailable")
            }
            val statusText = statusFile.readText()
            val rssKb = Regex("""VmRSS:\s+(\d+)\s+kB""").find(statusText)?.groupValues?.get(1)?.toLongOrNull()
            val rssText = rssKb?.let { android.text.format.Formatter.formatFileSize(this, it * 1024L) } ?: "Unavailable"
            val statText = statFile.readText()
            val closeParen = statText.lastIndexOf(')')
            if (closeParen < 0) return Pair("PID $pid · RSS $rssText", "Unavailable")
            val fields = statText.substring(closeParen + 1).trim().split(Regex("""\s+"""))
            val userTicks = fields.getOrNull(11)?.toLongOrNull()
            val systemTicks = fields.getOrNull(12)?.toLongOrNull()
            val processTicks = if (userTicks != null && systemTicks != null) userTicks + systemTicks else null
            val totalTicks = try {
                val cpuLine = File("/proc/stat").useLines { it.firstOrNull() }.orEmpty()
                cpuLine.trim().split(Regex("""\s+""")).drop(1).mapNotNull { it.toLongOrNull() }.sum()
            } catch (_: Exception) { 0L }
            val previous = previousChildCpu
            val cpuPercent = if (processTicks != null && totalTicks > 0 && previous != null &&
                previous.first == pid && totalTicks > previous.third && processTicks >= previous.second) {
                ((processTicks - previous.second).toFloat() / (totalTicks - previous.third).toFloat() * 100f)
                    .coerceIn(0f, 100f)
            } else null
            if (processTicks != null && totalTicks > 0) previousChildCpu = Triple(pid, processTicks, totalTicks)
            val cpuText = cpuPercent?.let { String.format(java.util.Locale.US, "%.1f%%", it) } ?: "Sampling…"
            Pair("PID $pid · RSS $rssText", cpuText)
        } catch (_: Exception) {
            previousChildCpu = null
            Pair("Server process metrics unavailable", "Unavailable")
        }
    }
    fun sparkline(values: List<Float>): String {
        if (values.isEmpty()) return "collecting…"
        val glyphs = "▁▂▃▄▅▆▇█"
        val max = (values.maxOrNull() ?: 1f).coerceAtLeast(1f)
        return values.joinToString("") { value ->
            val index = ((value / max) * (glyphs.length - 1)).toInt().coerceIn(0, glyphs.length - 1)
            glyphs[index].toString()
        }
    }
    fun update() {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val memory = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val appMemory = try {
            manager.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid())).firstOrNull()?.totalPss?.toLong()?.times(1024L) ?: 0L
        } catch (_: Exception) { 0L }
        val used = (memory.totalMem - memory.availMem).coerceAtLeast(0L)
        val ramPercent = if (memory.totalMem > 0L) used.toFloat() / memory.totalMem.toFloat() else 0f
        ramSamples.add(ramPercent.coerceIn(0f, 1f))
        while (ramSamples.size > 24) ramSamples.removeAt(0)
        val load = try {
            File("/proc/loadavg").readText().trim().split(Regex("""\\s+""")).take(3).mapNotNull { it.toFloatOrNull() }
        } catch (_: Exception) { emptyList() }
        load.firstOrNull()?.let {
            loadSamples.add(it)
            while (loadSamples.size > 24) loadSamples.removeAt(0)
        }
        val serverBytes = try {
            serverDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } catch (_: Exception) { 0L }
        val worldBytes = try {
            File(serverDir, "world").walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } catch (_: Exception) { 0L }
        val stat = android.os.StatFs(filesDir.absolutePath)
        val batteryIntent = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temperature = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val tempText = if (temperature >= 0) String.format(java.util.Locale.US, "%.1f°C", temperature / 10f) else "Unavailable"
        val state = profileRuntimeState(activeProfileId)
        val childMetrics = readChildProcessMetrics()
        val javaRuntime = RuntimeInstaller.runtimePath(this, javaMajor)
        val loadText = if (load.size >= 3) load.joinToString(" / ") { String.format(java.util.Locale.US, "%.2f", it) } else "Unavailable"
        body.text =
            "LIVE DEVICE METRICS\n" +
            "Device RAM used: " + android.text.format.Formatter.formatFileSize(this, used) + " / " +
                android.text.format.Formatter.formatFileSize(this, memory.totalMem) + " (" + (ramPercent * 100).toInt() + "%)\n" +
            "Available RAM: " + android.text.format.Formatter.formatFileSize(this, memory.availMem) + "\n" +
            "RAM trend (last samples): " + sparkline(ramSamples) + "\n" +
            "Device load average 1m / 5m / 15m: " + loadText + "\n" +
            "Device CPU cores: " + Runtime.getRuntime().availableProcessors() + "\n" +
            "Battery temperature: " + tempText + "\n\n" +
            "RUSTMC HOST APP\n" +
            "App memory (PSS): " + android.text.format.Formatter.formatFileSize(this, appMemory) + "\n" +
            "Runtime ABI: " + RuntimeInstaller.runtimeArch(this) + "\n" +
            "Selected Java: " + javaMajor + (if (javaRuntime.exists()) " · installed" else " · missing") + "\n\n" +
            "ACTIVE SERVER PROFILE\n" +
            "Profile: " + activeProfileId + " · " + state + "\n" +
            "Server directory: " + android.text.format.Formatter.formatFileSize(this, serverBytes) + "\n" +
            "World directory: " + android.text.format.Formatter.formatFileSize(this, worldBytes) + "\n" +
            "Server child process: " + childMetrics.first + "\n" +
            "Server process CPU (device capacity): " + childMetrics.second + "\n" +
            "Free app storage: " + android.text.format.Formatter.formatFileSize(this, stat.availableBytes) + "\n\n" +
            "Load trend: " + sparkline(loadSamples) + "\n" +
            "Note: device load average is not per-server CPU usage. Child process RSS/CPU are read from /proc and may be restricted by Android."
    }
    val dialog = AlertDialog.Builder(this).setTitle("Live performance monitor")
        .setView(ScrollView(this).apply { addView(body) })
        .setNegativeButton("Close", null)
        .setPositiveButton("Refresh now", null)
        .create()
    val updater = object : Runnable {
        override fun run() {
            if (!dialog.isShowing) return
            update()
            handler.postDelayed(this, 5000)
        }
    }
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { update() }
        update()
        handler.postDelayed(updater, 5000)
    }
    dialog.setOnDismissListener { handler.removeCallbacks(updater) }
    dialog.show()
}

internal fun MainActivity.showDiagnostics() {
    val memory = android.app.ActivityManager.MemoryInfo()
    (getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memory)
    val stat = android.os.StatFs(filesDir.absolutePath)
    val totalStorage = stat.totalBytes
    val freeStorage = stat.availableBytes
    val batteryIntent = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val batteryTemp = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
    val battery = if (batteryTemp >= 0) String.format(java.util.Locale.US, "%.1f°C", batteryTemp / 10f) else "Unavailable"
    val log = File(serverDir, "server.log")
    val text = if (log.exists()) log.readText().takeLast(30000) else ""
    val rules = listOf(
        Pair(Regex("OutOfMemoryError|Java heap space", RegexOption.IGNORE_CASE), "Memory exhaustion: lower view distance / player count or allocate a safe heap. Leave RAM for Android."),
        Pair(Regex("UnsupportedClassVersionError", RegexOption.IGNORE_CASE), "Java version mismatch: install/select a Java runtime compatible with this server build."),
        Pair(Regex("Address already in use|Failed to bind to port", RegexOption.IGNORE_CASE), "Port conflict: another process may already be using the configured server port."),
        Pair(Regex("CANNOT LINK EXECUTABLE|library .* not found", RegexOption.IGNORE_CASE), "Native runtime/linker issue: check the runtime ABI and bundled Android native libraries."),
        Pair(Regex("Mixin apply failed|MixinApplyError", RegexOption.IGNORE_CASE), "Mixin failure: one or more mods may be incompatible with this Minecraft or loader version."),
        Pair(Regex("ModLoadingException|Failed to load mods", RegexOption.IGNORE_CASE), "Mod loading failure: inspect the first mod error and verify mod/loader versions."),
        Pair(Regex("NoClassDefFoundError|ClassNotFoundException", RegexOption.IGNORE_CASE), "Missing class/dependency: a mod, plugin or server library may be missing or incompatible."),
        Pair(Regex("Permission denied|EACCES", RegexOption.IGNORE_CASE), "Filesystem permission issue: check that the runtime and server files are accessible."),
        Pair(Regex("Could not reserve enough space", RegexOption.IGNORE_CASE), "JVM could not reserve the requested memory. Reduce Xms/Xmx.")
    )
    val findings = rules.filter { it.first.containsMatchIn(text) }.map { "• " + it.second }
    val crashSummary = if (findings.isEmpty()) {
        if (text.isBlank()) "No server log found. Start the server to collect diagnostic output."
        else "No known crash signature found. Review the end of the server log below.\n\n" + text.takeLast(2500)
    } else findings.joinToString("\n")
    val addresses = try {
        val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
        if (interfaces == null) emptyList() else java.util.Collections.list(interfaces)
            .flatMap { network -> java.util.Collections.list(network.inetAddresses).filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }.map { network.name + ": " + it.hostAddress } }
            .distinct()
    } catch (_: Exception) { emptyList() }
    val portNumber = port.toIntOrNull() ?: 25565
    val portState = try {
        java.net.ServerSocket().use { socket ->
            socket.reuseAddress = true
            socket.bind(java.net.InetSocketAddress(portNumber))
        }
        "Available locally"
    } catch (_: Exception) { "Already in use or unavailable" }
    val message = "DEVICE HEALTH\n" +
        "Available RAM: " + android.text.format.Formatter.formatFileSize(this, memory.availMem) + "\n" +
        "Total RAM: " + android.text.format.Formatter.formatFileSize(this, memory.totalMem) + "\n" +
        "Storage free: " + android.text.format.Formatter.formatFileSize(this, freeStorage) + "\n" +
        "Storage total: " + android.text.format.Formatter.formatFileSize(this, totalStorage) + "\n" +
        "Battery temperature: " + battery + "\n" +
        "Runtime ABI: " + RuntimeInstaller.runtimeArch(this) + "\n" +
        "Server port " + portNumber + ": " + portState + "\n" +
        "Network addresses: " + (if (addresses.isEmpty()) "No LAN address detected" else addresses.joinToString()) + "\n\n" +
        "A free local port does not prove router or internet reachability.\n\n" +
        "CRASH ANALYZER\n" + crashSummary
    AlertDialog.Builder(this).setTitle("Health & diagnostics").setMessage(message)
        .setPositiveButton("Refresh log") { _, _ -> refreshLog() }
        .setNeutralButton("Close", null).show()
}
