package dev.rustmchost

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream

class MainActivity : Activity() {
    internal lateinit var info: TextView
    internal lateinit var status: TextView
    internal lateinit var console: TextView
    internal lateinit var metrics: TextView
    internal lateinit var commandInput: EditText
    internal var heap = "2G"
    internal var port = "25565"
    internal var serverName = "RustMC Server"
    internal var version = "1.21.4"
    internal var javaMajor = 21
    internal var eula = false
    internal var activeProfileId = "default"
    internal val profileRegistry by lazy { getSharedPreferences("server_profiles", MODE_PRIVATE) }
    internal val prefs get() = getSharedPreferences("profile_$activeProfileId", MODE_PRIVATE)
    // Each profile owns a separate JAR, world, properties, and console log.
    internal val serverDir get() = File(filesDir, "servers/$activeProfileId").apply { mkdirs() }
    internal val jar get() = File(serverDir, "server.jar")
    internal val handler = Handler(Looper.getMainLooper())
    internal var watching = false
    internal var baseline = 0
    internal var versionPickerDialog: AlertDialog? = null
    internal var exportPendingFile: File? = null
    internal var commandHistory = mutableListOf<String>()
    internal var commandHistoryIndex = -1
    internal val poller = object : Runnable {
        override fun run() {
            if (!watching) return
            refreshLog()
            val log = File(serverDir, "server.log")
            if (log.exists()) {
                val all = log.readText()
                val t = if (all.length >= baseline) all.substring(baseline) else all
                updateMetrics(all)
                val started = t.lastIndexOf("RustMC Host started")
                val exited = t.lastIndexOf("Server process exited")
                val failed = t.lastIndexOf("launch error")
                status.text = when {
                    failed > started && failed > exited -> "● LAUNCH FAILED"
                    started >= 0 && exited > started -> "● STOPPED"
                    started >= 0 -> "● RUNNING"
                    else -> status.text
                }
                if (status.text.contains("STOPPED") || status.text.contains("FAILED")) { watching = false; return }
            }
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activeProfileId = profileRegistry.getString("active", "default") ?: "default"
        if (!activeProfileId.matches(Regex("[a-z0-9_-]{1,32}"))) activeProfileId = "default"
        val defaultPrefs = getSharedPreferences("profile_default", MODE_PRIVATE)
        val legacyPrefs = getSharedPreferences("profile", MODE_PRIVATE)
        if (!defaultPrefs.contains("name") && legacyPrefs.contains("name")) {
            val editor = defaultPrefs.edit()
            legacyPrefs.all.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            editor.apply()
        }
        val knownProfiles = profileRegistry.getStringSet("ids", setOf("default"))?.toMutableSet() ?: mutableSetOf("default")
        knownProfiles.add("default")
        profileRegistry.edit().putStringSet("ids", knownProfiles).apply()
        serverName = prefs.getString("name", serverName) ?: serverName
        version = prefs.getString("version", version) ?: version
        javaMajor = prefs.getInt("javaMajor", javaMajor)
        heap = prefs.getString("heap", heap) ?: heap
        port = prefs.getString("port", port) ?: port
        eula = prefs.getBoolean("eula", false)
        commandHistory = prefs.getString("commandHistory", "")?.split(10.toChar()).orEmpty().filter { it.isNotBlank() }.takeLast(50).toMutableList()
        val bg = Color.rgb(12, 15, 22)
        val surface = Color.rgb(23, 28, 39)
        val surfaceRaised = Color.rgb(31, 38, 52)
        val accent = Color.rgb(221, 70, 82)
        val softText = Color.rgb(170, 180, 196)
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        fun rounded(color: Int, radius: Int = 24, stroke: Int? = null): android.graphics.drawable.GradientDrawable =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(radius).toFloat()
                if (stroke != null) setStroke(dp(1), stroke)
            }
        fun label(text: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) =
            TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        fun section(text: String) = label(text.uppercase(), 11f, softText, true).apply {
            letterSpacing = 0.12f
            setPadding(dp(2), dp(18), 0, dp(10))
        }
        fun card(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(17), dp(18), dp(17))
            background = rounded(surface, 26, Color.rgb(39, 47, 62))
        }
        fun actionButton(title: String, color: Int = surfaceRaised, onClick: () -> Unit) =
            Button(this).apply {
                text = title
                textSize = 13f
                setTextColor(Color.WHITE)
                isAllCaps = false
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                background = rounded(color, 18)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                minHeight = dp(52)
                stateListAnimator = null
                setOnClickListener { onClick() }
            }
        fun row(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        fun addPair(target: LinearLayout, first: Button, second: Button) {
            target.addView(first, LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginEnd = dp(6) })
            target.addView(second, LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginStart = dp(6) })
        }

        window.statusBarColor = bg
        window.navigationBarColor = bg
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        val scrollRoot = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(28))
        }

        val brandRow = row().apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            val mark = TextView(this@MainActivity).apply {
                text = "RM"
                textSize = 15f
                typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = android.view.Gravity.CENTER
                background = rounded(accent, 15)
            }
            addView(mark, LinearLayout.LayoutParams(dp(46), dp(46)))
            val brand = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                addView(label("RUSTMC HOST", 19f, Color.WHITE, true))
                addView(label("JAVA SERVER CONTROL CENTER", 9f, softText, true))
            }
            addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@MainActivity).apply {
                text = "BETA"
                textSize = 10f
                letterSpacing = 0.1f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(255, 177, 184))
                background = rounded(Color.rgb(70, 31, 40), 50)
                setPadding(dp(12), dp(7), dp(12), dp(7))
            })
        }
        page.addView(brandRow, LinearLayout.LayoutParams(-1, dp(52)))

        val hero = card().apply {
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = rounded(Color.rgb(35, 27, 37), 28, Color.rgb(92, 47, 57))
        }
        hero.addView(label("SERVER OVERVIEW", 10f, Color.rgb(242, 157, 165), true))
        hero.addView(label(serverName, 25f, Color.WHITE, true).apply {
            setPadding(0, dp(8), 0, dp(3))
        })
        hero.addView(label("Profile: $activeProfileId", 12f, softText))
        status = label("●  STOPPED", 12f, Color.rgb(255, 207, 143), true).apply {
            background = rounded(Color.rgb(76, 53, 36), 50)
            setPadding(dp(13), dp(8), dp(13), dp(8))
        }
        hero.addView(status, LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(16)
        })
        hero.addView(label("Keep your worlds, runtime and server settings organized in one place.", 12f, softText).apply {
            setPadding(0, dp(15), 0, 0)
        })
        page.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })

        page.addView(section("Active server"))
        val profileCard = card()
        info = label("", 12f, softText).apply { setLineSpacing(dp(3).toFloat(), 1f) }
        profileCard.addView(info)
        metrics = label("Players  --     TPS  waiting for server output", 13f, Color.rgb(135, 220, 177), true).apply {
            background = rounded(Color.rgb(24, 52, 43), 16)
            setPadding(dp(13), dp(12), dp(13), dp(12))
        }
        profileCard.addView(metrics, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        page.addView(profileCard, LinearLayout.LayoutParams(-1, -2))

        page.addView(section("Power"))
        val powerRow = row()
        addPair(powerRow,
            actionButton("▶   Start server", Color.rgb(35, 112, 79)) { startServer() },
            actionButton("■   Stop server", Color.rgb(120, 48, 58)) { stopServer() })
        page.addView(powerRow)

        page.addView(section("Live console"))
        val consoleCard = card()
        console = label("No server output yet. Download or import server software, install Java, then start your server.", 12f, Color.rgb(197, 207, 221)).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        consoleCard.addView(ScrollView(this).apply {
            isFillViewport = false
            addView(console)
        }, LinearLayout.LayoutParams(-1, dp(210)))
        page.addView(consoleCard)

        commandInput = EditText(this).apply {
            hint = "Enter a server command..."
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(127, 139, 157))
            setSingleLine(true)
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = rounded(surfaceRaised, 17, Color.rgb(48, 58, 75))
            setOnKeyListener { _, keyCode, event ->
                if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                        recallCommandHistory(-1)
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        recallCommandHistory(1)
                        true
                    }
                    else -> false
                }
            }
        }
        page.addView(commandInput, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) })
        page.addView(actionButton("Send command", accent) { sendServerCommand() },
            LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
        val quickCommandRow = row().apply { setPadding(0, dp(8), 0, 0) }
        addPair(quickCommandRow,
            actionButton("List players") { sendCommandToService("list") },
            actionButton("Save world") { sendCommandToService("save-all flush") })
        page.addView(quickCommandRow)
        page.addView(actionButton("Command history", surfaceRaised) { showCommandHistory() },
            LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
        page.addView(actionButton("Refresh console", surfaceRaised) { refreshLog() },
            LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })

        page.addView(section("Set up"))
        val softwareRow = row()
        addPair(softwareRow,
            actionButton("Download software", Color.rgb(65, 37, 47)) { downloadServerSoftware() },
            actionButton("Import server JAR") { importJar() })
        page.addView(softwareRow)
        val setupRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(setupRow,
            actionButton("Java runtimes") { installRuntime() },
            actionButton("Settings") { settings() })
        page.addView(setupRow)
        page.addView(section("Content"))
        val filesRow = row()
        addPair(filesRow,
            actionButton("File manager", Color.rgb(65, 37, 47)) { openFileManager() },
            actionButton("Mods & plugins") { openModrinthBrowser() })
        page.addView(filesRow)
        val worldRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(worldRow,
            actionButton("World manager") { showWorldManager() },
            actionButton("Backups") { showBackupManager() })
        page.addView(worldRow)
        page.addView(section("Manage"))
        val profileRow = row()
        addPair(profileRow,
            actionButton("Server manager") { manageProfiles() },
            actionButton("Player management") { managePlayers() })
        page.addView(profileRow)
        val monitorRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(monitorRow,
            actionButton("Live performance") { showPerformanceMonitor() },
            actionButton("Health & diagnostics") { showDiagnostics() })
        page.addView(monitorRow)

        scrollRoot.addView(page)
        root.addView(scrollRoot, LinearLayout.LayoutParams(-1, 0, 1f))
        root.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            insets
        }
        refreshProfile()
        setContentView(root)
        restoreActiveProfileState()
        if (prefs.getBoolean("autoStartOnLaunch", false) &&
            profileRuntimeState(activeProfileId) !in listOf("RUNNING", "RESTARTING")) {
            handler.postDelayed({ startServer() }, 1200)
        }
    }

    internal fun profileRuntimeState(profileId: String): String = profileRuntimeState(this, profileId)

    private fun restoreActiveProfileState() {
        val log = File(serverDir, "server.log")
        if (!log.isFile) {
            status.text = "● STOPPED"
            return
        }
        val content = try { log.readText() } catch (_: Exception) { "" }
        console.text = content.takeLast(18000)
        updateMetrics(content)
        when (profileRuntimeState(activeProfileId)) {
            "RUNNING" -> { status.text = "● RUNNING"; startWatching() }
            "RESTARTING" -> { status.text = "● RESTARTING"; startWatching() }
            "ERROR" -> status.text = "● LAUNCH FAILED"
            "STALE" -> status.text = "● PROCESS NOT CONFIRMED"
            "STOPPED" -> status.text = "● STOPPED"
            else -> status.text = "● STOPPED"
        }
    }

    internal fun startWatching() {
        baseline = File(serverDir, "server.log").let { if (it.exists()) it.readText().length else 0 }
        handler.removeCallbacks(poller); watching = true; handler.postDelayed(poller, 2000)
    }

    private fun openFileManager() {
        startActivity(Intent(this, FileManagerActivity::class.java)
            .putExtra(FileManagerActivity.EXTRA_PROFILE, activeProfileId))
    }

    override fun onPause() { super.onPause(); handler.removeCallbacks(poller) }
    override fun onResume() { super.onResume(); refreshProfile(); if (watching) handler.postDelayed(poller, 500) }

    internal fun sendCommandToService(command: String) {
        if (command.isBlank() || command.length > 256 || command.contains('\n') || command.contains('\r')) return
        startService(Intent(this, MinecraftServerService::class.java)
            .setAction("command").putExtra("profileId", activeProfileId).putExtra("command", command))
        console.text = "> " + command
    }

    @Deprecated("Document picker result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 11 && resultCode == RESULT_OK && data?.data != null) {
            try {
                val source = exportPendingFile ?: throw IllegalStateException("No file is waiting to export")
                contentResolver.openOutputStream(data.data!!)?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("Could not open destination")
                console.text = "Exported " + source.name
            } catch (e: Exception) { console.text = "Export failed: " + e.message }
            finally {
                exportPendingFile?.takeIf { it.parentFile?.canonicalFile == cacheDir.canonicalFile }?.delete()
                exportPendingFile = null
            }
            return
        }
        if (requestCode == 12 && resultCode == RESULT_OK && data?.data != null) {
            importBackupUri(data.data!!)
            return
        }
        if (requestCode == 13 && resultCode == RESULT_OK && data?.data != null) {
            importWorldUri(data.data!!)
            return
        }
        if (requestCode != 10 || resultCode != RESULT_OK || data?.data == null) return
        try {
            contentResolver.openInputStream(data.data!!)?.use { input ->
                jar.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Could not open selected JAR")
            writeProperties()
            prefs.edit().putString("software", "CUSTOM").putString("forgeId", "").apply()
            status.text = "● JAR IMPORTED"
            console.text = "Imported server.jar to app-private storage: " + serverDir.absolutePath
        } catch (e: Exception) { console.text = "Import failed: " + e.message }
    }

    internal fun startServer() {
        val selectedSoftware = prefs.getString("software", "CUSTOM") ?: "CUSTOM"
        val forgeId = prefs.getString("forgeId", "") ?: ""
        val forgeArgs = File(serverDir, "libraries/net/minecraftforge/forge/$forgeId/unix_args.txt")
        if (selectedSoftware == "FORGE") {
            if (forgeId.isBlank() || !forgeArgs.isFile) { console.text = "Forge server installation is incomplete. Reinstall Forge."; return }
        } else if (!jar.exists()) { console.text = "Download server software or import a server JAR first."; return }
        if (!RuntimeInstaller.runtimePath(this, javaMajor).exists()) { console.text = "Install Java $javaMajor runtime first. Java 22 currently requires a manually supplied Android-compatible runtime."; return }
        if (!eula) { console.text = "Accept the EULA in settings first."; return }
        writeProperties()
        val intent = Intent(this, MinecraftServerService::class.java)
            .putExtra("profileId", activeProfileId)
            .putExtra("software", selectedSoftware).putExtra("forgeId", forgeId)
            .putExtra("heap", heap).putExtra("xms", prefs.getString("xms", "512M") ?: "512M")
            .putExtra("jvmFlags", prefs.getString("jvmFlags", "-XX:+UseG1GC") ?: "-XX:+UseG1GC")
            .putExtra("javaMajor", javaMajor)
            .putExtra("autoRestart", prefs.getBoolean("autoRestart", false))
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            status.text = "● STARTING (check console)"; startWatching()
            console.text = "Server service started. Refresh console after startup."
        } catch (e: Exception) { console.text = "Service launch failed: " + e.message }
    }

    internal fun stopServer() {
        startService(Intent(this, MinecraftServerService::class.java)
            .setAction("stop").putExtra("profileId", activeProfileId))
        status.text = "● STOP REQUESTED"; startWatching()
    }

    internal fun sendServerCommand() {
        val command = commandInput.text.toString().trim()
        if (command.isBlank()) return
        rememberCommand(command)
        sendCommandToService(command)
        commandInput.text.clear()
    }

    internal fun rememberCommand(command: String) {
        if (command.isBlank() || command.contains(10.toChar()) || command.contains(13.toChar())) return
        if (commandHistory.lastOrNull() != command) commandHistory.add(command)
        while (commandHistory.size > 50) commandHistory.removeAt(0)
        prefs.edit().putString("commandHistory", commandHistory.joinToString(10.toChar().toString())).apply()
        commandHistoryIndex = commandHistory.size
    }

    internal fun recallCommandHistory(direction: Int) {
        if (commandHistory.isEmpty()) return
        commandHistoryIndex = (commandHistoryIndex + direction).coerceIn(0, commandHistory.size)
        commandInput.setText(commandHistory.getOrNull(commandHistoryIndex) ?: "")
        commandInput.setSelection(commandInput.text.length)
    }

    internal fun showCommandHistory() {
        if (commandHistory.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Command history")
                .setMessage("Commands sent from this profile will appear here.")
                .setPositiveButton("OK", null).show()
            return
        }
        val items = commandHistory.asReversed()
        AlertDialog.Builder(this).setTitle("Command history · " + items.size)
            .setItems(items.toTypedArray()) { _, which ->
                commandInput.setText(items[which])
                commandInput.setSelection(commandInput.text.length)
                commandInput.requestFocus()
            }
            .setNeutralButton("Clear history") { _, _ ->
                commandHistory.clear()
                commandHistoryIndex = 0
                prefs.edit().remove("commandHistory").apply()
                console.text = "Command history cleared for profile " + activeProfileId
            }
            .setNegativeButton("Close", null).show()
    }

    internal fun updateMetrics(logText: String) {
        val playerRegex = Regex("""There are (\d+) of a max of (\d+) players online""")
        val playerMatch = playerRegex.findAll(logText).lastOrNull()
        val players = playerMatch?.let { "${it.groupValues[1]}/${it.groupValues[2]}" } ?: "--"
        val tpsRegex = Regex("""TPS from last 1m, 5m, 15m:\s*([0-9.]+),\s*([0-9.]+),\s*([0-9.]+)""")
        val tpsMatch = tpsRegex.findAll(logText).lastOrNull()
        val tps = tpsMatch?.let { "${it.groupValues[1]} / ${it.groupValues[2]} / ${it.groupValues[3]}" }
            ?: if (prefs.getString("software", "CUSTOM") in listOf("PAPER", "PURPUR")) "waiting for /tps" else "not provided by this server"
        metrics.text = "Players: $players | TPS 1m/5m/15m: $tps"
    }

    internal fun refreshLog() {
        val file = File(serverDir, "server.log")
        console.text = if (file.exists()) file.readText().takeLast(18000) else "No server.log yet."
    }

    internal fun refreshProfile() {
        val software = prefs.getString("software", "CUSTOM") ?: "CUSTOM"
        val ready = if (software == "FORGE") {
            val forgeId = prefs.getString("forgeId", "") ?: ""
            File(serverDir, "libraries/net/minecraftforge/forge/$forgeId/unix_args.txt").isFile
        } else jar.exists()
        info.text = "$activeProfileId | $serverName | MC $version | $software | Java $javaMajor | Port $port | Heap $heap | Files: " + if (ready) "ready" else "missing"
    }
}
