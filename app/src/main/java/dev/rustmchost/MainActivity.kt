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
    internal var pendingImportDirectory: File? = null
    internal var fileManagerDialog: AlertDialog? = null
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

        page.addView(section("App updates"))
        val updateCard = card()
        updateCard.addView(label("Installed version: " + BuildConfig.VERSION_NAME, 12f, softText))
        updateCard.addView(label("Check GitHub Releases for a newer RustMC Host build.", 12f, softText).apply {
            setPadding(0, dp(8), 0, dp(8))
        })
        updateCard.addView(actionButton("Check for updates", Color.rgb(65, 37, 47)) { checkForAppUpdate() },
            LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
        page.addView(updateCard, LinearLayout.LayoutParams(-1, -2))
        
        page.addView(section("Server controls"))
        val profileRow = row()
        addPair(profileRow,
            actionButton("Server manager") { manageProfiles() },
            actionButton("Browse files") { startActivity(Intent(this, FileManagerActivity::class.java).putExtra(FileManagerActivity.EXTRA_PROFILE, activeProfileId)) })
        page.addView(profileRow)
        val softwareRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(softwareRow,
            actionButton("Download software", Color.rgb(65, 37, 47)) { downloadServerSoftware() },
            actionButton("Import server JAR") { importJar() })
        page.addView(softwareRow)
        val setupRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(setupRow,
            actionButton("Java runtimes") { installRuntime() },
            actionButton("Settings") { settings() })
        page.addView(setupRow)
        val toolsRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(toolsRow,
            actionButton("Backups") { showBackupManager() },
            actionButton("Mods & plugins", Color.rgb(65, 37, 47)) { openModrinthBrowser() })
        page.addView(toolsRow)
        val adminRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(adminRow,
            actionButton("Player management") { managePlayers() },
            actionButton("Health & diagnostics") { showDiagnostics() })
        page.addView(adminRow)
        val playerActivityRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(playerActivityRow,
            actionButton("Player activity") { showPlayerActivityDashboard() },
            actionButton("Performance advisor") { showPerformanceAdvisor() })
        page.addView(playerActivityRow)
        val monitorRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(monitorRow,
            actionButton("Live performance") { showPerformanceMonitor() },
            actionButton("World manager") { showWorldManager() })
        page.addView(monitorRow)
        val automationRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(automationRow,
            actionButton("Scheduled tasks") { openScheduledTasks() },
            actionButton("Mod update manager", Color.rgb(65, 37, 47)) { openModUpdateManager() })
        page.addView(automationRow)
        val networkRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(networkRow,
            actionButton("Network / NAT test") { showNetworkDiagnostics() },
            actionButton("Mod rollback") { openModRollbackManager() })
        page.addView(networkRow)
        val migrationRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(migrationRow,
            actionButton("Backups & cloud sync") { showBackupManager() },
            actionButton("Profile migration") { browseProfileBackups() })
        page.addView(migrationRow)
        val templatesRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(templatesRow,
            actionButton("Profile templates") { showProfileTemplateManager() },
            actionButton("Server event history") { showServerEventHistory() })
        page.addView(templatesRow)
        val eventHistoryRow = row().apply { setPadding(0, dp(10), 0, 0) }
        addPair(eventHistoryRow,
            actionButton("Backup migration") { showBackupManager() },
            actionButton("Crash analyzer") { showDiagnostics() })
        page.addView(eventHistoryRow)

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
        val consoleScroll = ScrollView(this).apply {
            isFillViewport = false
            setSmoothScrollingEnabled(true)
            addView(console)
        }
        consoleCard.addView(consoleScroll, LinearLayout.LayoutParams(-1, dp(260)))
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


    internal fun checkForAppUpdate() {
        val progress = AlertDialog.Builder(this)
            .setTitle("App updates")
            .setMessage("Checking GitHub Releases…")
            .setCancelable(false)
            .create()
        progress.show()

        Thread {
            var title = "RustMC Host is up to date"
            var message = ""
            var actionLabel = "Open releases"
            var releaseUrl = "https://github.com/HacksYT23-2/RustMC-Host/releases"
            var updateAvailable = false
            var failed = false

            try {
                val url = java.net.URL("https://api.github.com/repos/HacksYT23-2/RustMC-Host/releases/latest")
                val connection = url.openConnection() as java.net.HttpURLConnection
                connection.connectTimeout = 10000
                connection.readTimeout = 10000
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "RustMC-Host-Android")

                val responseCode = connection.responseCode
                if (responseCode == java.net.HttpURLConnection.HTTP_NOT_FOUND) {
                    title = "No releases published yet"
                    message = "There isn't a published GitHub release to check yet. Check again after a release is published."
                } else if (responseCode !in 200..299) {
                    throw java.io.IOException("GitHub returned HTTP $responseCode")
                } else {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val json = org.json.JSONObject(body)
                    val tag = json.optString("tag_name", "").removePrefix("v")
                    val notes = json.optString("body", "No release notes provided.").take(1200)
                    releaseUrl = json.optString("html_url", releaseUrl)
                    updateAvailable = tag.isNotBlank() && isVersionNewer(tag, BuildConfig.VERSION_NAME)
                    title = if (updateAvailable) "Update available: $tag" else "RustMC Host is up to date"
                    message = if (tag.isBlank()) {
                        "GitHub returned a release without a version tag."
                    } else {
                        "Installed: ${BuildConfig.VERSION_NAME}\nLatest: $tag\n\n$notes"
                    }
                    actionLabel = if (updateAvailable) "View update" else "Open releases"
                }
                connection.disconnect()
            } catch (e: Exception) {
                failed = true
                title = "Update check failed"
                message = "Couldn't reach GitHub Releases. Check your internet connection and try again.\n\n${e.message ?: "Unknown error"}"
            }

            runOnUiThread {
                progress.dismiss()
                val dialog = AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(message)
                if (failed) {
                    dialog.setPositiveButton("OK", null)
                } else {
                    dialog.setPositiveButton(actionLabel) { _, _ ->
                        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(releaseUrl)))
                    }
                    dialog.setNegativeButton("Close", null)
                }
                dialog.show()
            }
        }.start()
    }

    internal fun isVersionNewer(latest: String, installed: String): Boolean {
        fun parseVersion(value: String): Pair<List<Int>, Boolean>? {
            val pieces = value.removePrefix("v").split("-", limit = 2)
            val numbers = pieces[0].split(".").map { it.toIntOrNull() ?: return null }
            return Pair(numbers, pieces.size == 1)
        }

        val remote = parseVersion(latest) ?: return false
        val local = parseVersion(installed) ?: return false
        for (index in 0 until maxOf(remote.first.size, local.first.size)) {
            val remotePart = remote.first.getOrElse(index) { 0 }
            val localPart = local.first.getOrElse(index) { 0 }
            if (remotePart != localPart) return remotePart > localPart
        }
        // A stable release outranks a beta with the same numeric version.
        return remote.second && !local.second
    }

    internal fun profileRuntimeState(profileId: String): String {
        val base = File(filesDir, "servers/" + profileId)
        val marker = File(base, ".rustmc-host-running")
        val markerAge = System.currentTimeMillis() - marker.lastModified()
        val markerFresh = marker.isFile && markerAge in 0..45000L
        val log = File(base, "server.log")
        val content = try { if (log.isFile) log.readText().takeLast(60000) else "" } catch (_: Exception) { "" }
        val started = content.lastIndexOf("--- RustMC Host started ---")
        val exited = content.lastIndexOf("--- Server process exited:")
        val error = content.lastIndexOf("RustMC Host launch error:")
        val restart = content.lastIndexOf("Restarting in ")
        if (markerFresh) {
            return if (restart > exited && restart > started) "RESTARTING" else "RUNNING"
        }
        if (marker.isFile) return "STALE"
        if (!log.isFile) return if (File(base, "server.jar").isFile) "READY" else "NOT SET UP"
        return when {
            error > started && error > exited -> "ERROR"
            exited >= 0 -> "STOPPED"
            started >= 0 -> "STALE"
            else -> "UNKNOWN"
        }
    }

    internal fun restoreActiveProfileState() {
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

    override fun onPause() { super.onPause(); handler.removeCallbacks(poller) }
    override fun onResume() { super.onResume(); if (watching) handler.postDelayed(poller, 500) }

    internal fun manageProfiles() {
        val ids = profileRegistry.getStringSet("ids", setOf("default"))?.toList()?.sorted() ?: listOf("default")
        val running = ids.count { profileRuntimeState(it) == "RUNNING" || profileRuntimeState(it) == "RESTARTING" }
        val labels = ids.map { id ->
            val profilePrefs = getSharedPreferences("profile_" + id, MODE_PRIVATE)
            val profileName = profilePrefs.getString("name", id) ?: id
            val profileVersion = profilePrefs.getString("version", "unknown") ?: "unknown"
            val profilePort = profilePrefs.getString("port", "25565") ?: "25565"
            val icon = when (profileRuntimeState(id)) {
                "RUNNING" -> "● RUNNING"
                "RESTARTING" -> "◌ RESTARTING"
                "ERROR" -> "✕ ERROR"
                "STOPPED" -> "○ STOPPED"
                "STALE" -> "⚠ STALE PROCESS MARKER"
                "READY" -> "◇ READY"
                else -> "? NOT SET UP"
            }
            icon + "   " + profileName + "\n" + id + "  ·  MC " + profileVersion + "  ·  Port " + profilePort
        }
        val summary = running.toString() + " server(s) running simultaneously. Select a profile to switch the dashboard. Other profiles keep running in the background."
        AlertDialog.Builder(this).setTitle("Server manager · " + ids.size + " profiles")
            .setMessage(summary)
            .setItems(labels.toTypedArray()) { _, which ->
                showProfileActions(ids[which])
            }
            .setPositiveButton("Create profile") { _, _ -> createProfile() }
            .setNeutralButton("Clone active") { _, _ -> cloneActiveProfile() }
            .setNegativeButton("Close", null).show()
    }

    internal fun showProfileActions(profileId: String) {
        val profilePrefs = getSharedPreferences("profile_" + profileId, MODE_PRIVATE)
        val profileName = profilePrefs.getString("name", profileId) ?: profileId
        val state = profileRuntimeState(profileId)
        val options = arrayOf("Switch dashboard to this profile", "Start this server", "Stop this server", "View server log")
        AlertDialog.Builder(this).setTitle(profileName + " · " + state)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        activeProfileId = profileId
                        profileRegistry.edit().putString("active", profileId).apply()
                        recreate()
                    }
                    1 -> startServerForProfile(profileId)
                    2 -> stopServerForProfile(profileId)
                    3 -> {
                        val log = File(filesDir, "servers/" + profileId + "/server.log")
                        val preview = if (log.isFile) log.readText().takeLast(12000) else "No server log yet."
                        AlertDialog.Builder(this).setTitle(profileId + " · server.log")
                            .setMessage(preview).setPositiveButton("Close", null).show()
                    }
                }
            }
            .setNegativeButton("Back") { _, _ -> manageProfiles() }
            .show()
    }

    internal fun startServerForProfile(profileId: String) {
        if (!profileId.matches(Regex("[a-z0-9_-]{1,32}"))) return
        val profilePrefs = getSharedPreferences("profile_" + profileId, MODE_PRIVATE)
        val base = File(filesDir, "servers/" + profileId).apply { mkdirs() }
        val software = profilePrefs.getString("software", "CUSTOM") ?: "CUSTOM"
        val forgeId = profilePrefs.getString("forgeId", "") ?: ""
        val javaMajor = profilePrefs.getInt("javaMajor", 21)
        val runtime = RuntimeInstaller.runtimePath(this, javaMajor)
        val eulaAccepted = profilePrefs.getBoolean("eula", false)
        val jarFile = File(base, "server.jar")
        val argsFile = File(base, "libraries/net/minecraftforge/forge/" + forgeId + "/unix_args.txt")
        if (software == "FORGE") {
            if (forgeId.isBlank() || !argsFile.isFile) {
                console.text = "Forge server installation is incomplete for profile " + profileId
                return
            }
        } else if (!jarFile.isFile) {
            console.text = "Profile " + profileId + " has no server JAR. Download software or import a JAR first."
            return
        }
        val gameVersion = profilePrefs.getString("version", "1.21.4") ?: "1.21.4"
        val requiredJava = recommendedJavaMajor(gameVersion)
        if (requiredJava != null && javaMajor < requiredJava) {
            console.text = "Profile " + profileId + " runs Minecraft " + gameVersion +
                " and needs Java " + requiredJava + " or newer. Selected Java: " + javaMajor
            return
        }
        if (!runtime.isFile || !runtime.canExecute()) {
            console.text = if (requiredJava != null && !RuntimeInstaller.isDownloadableOn(this, javaMajor)) {
                JavaRuntimeSupport.unavailablePackageMessage(javaMajor, RuntimeInstaller.runtimeArch(this))
            } else {
                "Java " + javaMajor + " is not installed or executable for profile " + profileId
            }
            return
        }
        if (!eulaAccepted) {
            console.text = "Accept the Minecraft EULA in settings for profile " + profileId + " before starting it."
            return
        }
        val intent = Intent(this, MinecraftServerService::class.java)
            .putExtra("profileId", profileId)
            .putExtra("software", software)
            .putExtra("forgeId", forgeId)
            .putExtra("javaMajor", javaMajor)
            .putExtra("heap", profilePrefs.getString("heap", "2G") ?: "2G")
            .putExtra("xms", profilePrefs.getString("xms", "512M") ?: "512M")
            .putExtra("jvmFlags", profilePrefs.getString("jvmFlags", "-XX:+UseG1GC") ?: "-XX:+UseG1GC")
            .putExtra("autoRestart", profilePrefs.getBoolean("autoRestart", false))
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            if (profileId == activeProfileId) {
                status.text = "● STARTING"
                startWatching()
                console.text = "Starting profile " + profileId + "…"
            } else {
                console.text = "Start requested for profile " + profileId
            }
        } catch (e: Exception) {
            console.text = "Could not start " + profileId + ": " + e.message
        }
    }

    internal fun stopServerForProfile(profileId: String) {
        startService(Intent(this, MinecraftServerService::class.java)
            .setAction("stop").putExtra("profileId", profileId))
        if (profileId == activeProfileId) {
            status.text = "● STOP REQUESTED"
            startWatching()
        } else {
            console.text = "Stop requested for profile " + profileId
        }
    }

    internal fun cloneActiveProfile() {
        if (profileRuntimeState(activeProfileId) in listOf("RUNNING", "RESTARTING") ||
            status.text.toString().contains("STARTING")) {
            AlertDialog.Builder(this).setTitle("Stop the server first")
                .setMessage("Stop the active server before cloning so the world files are not copied while Minecraft is writing them.")
                .setPositiveButton("OK", null).show()
            return
        }
        val input = EditText(this).apply {
            hint = "New profile name"
            setSingleLine(true)
            setTextColor(Color.WHITE)
        }
        AlertDialog.Builder(this).setTitle("Clone profile " + activeProfileId).setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Clone") { _, _ ->
                val id = input.text.toString().trim().lowercase()
                    .replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(32)
                val ids = profileRegistry.getStringSet("ids", setOf("default"))?.toMutableSet() ?: mutableSetOf("default")
                if (id.isBlank() || ids.contains(id)) {
                    console.text = "Enter a new profile name that is not already in use."
                    return@setPositiveButton
                }
                status.text = "● CLONING PROFILE"
                Thread {
                    try {
                        val source = serverDir
                        val destination = File(filesDir, "servers/" + id)
                        if (destination.exists()) throw IllegalStateException("Destination profile already exists")
                        if (!destination.mkdirs()) throw IllegalStateException("Could not create destination profile")
                        source.walkTopDown().forEach { item ->
                            if (item == source) return@forEach
                            val relative = item.relativeTo(source)
                            if (relative.path.split(File.separator).any { it.startsWith(".restore-staging-") } ||
                                item.name == "server.log" || item.name.endsWith(".part") ||
                                java.nio.file.Files.isSymbolicLink(item.toPath())) return@forEach
                            val target = File(destination, relative.path)
                            if (item.isDirectory) target.mkdirs()
                            else {
                                target.parentFile?.mkdirs()
                                item.inputStream().use { src -> target.outputStream().use { dst -> src.copyTo(dst) } }
                            }
                        }
                        val newPrefs = getSharedPreferences("profile_" + id, MODE_PRIVATE)
                        val editor = newPrefs.edit()
                        prefs.all.forEach { (key, value) ->
                            when (value) {
                                is String -> editor.putString(key, value)
                                is Boolean -> editor.putBoolean(key, value)
                                is Int -> editor.putInt(key, value)
                                is Long -> editor.putLong(key, value)
                                is Float -> editor.putFloat(key, value)
                                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                            }
                        }
                        editor.putString("name", (prefs.getString("name", serverName) ?: serverName) + " Copy")
                        editor.putBoolean("autoBackup", false)
                        editor.apply()
                        runOnUiThread {
                            ids.add(id)
                            profileRegistry.edit().putStringSet("ids", ids).putString("active", id).apply()
                            activeProfileId = id
                            status.text = "● PROFILE CLONED"
                            recreate()
                        }
                    } catch (e: Exception) {
                        File(filesDir, "servers/" + id).deleteRecursively()
                        runOnUiThread {
                            status.text = "● CLONE FAILED"
                            console.text = "Profile clone failed: " + e.message
                        }
                    }
                }.start()
            }.show()
    }

    internal fun createProfile() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 8, 18, 0)
        }
        val input = EditText(this).apply {
            hint = "Profile name (e.g. survival)"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(127, 139, 157))
        }
        val templates = listOf(
            "Blank profile",
            "Vanilla Survival",
            "Paper SMP",
            "Purpur SMP",
            "Fabric Modded",
            "Forge Modded"
        )
        val templatePicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, templates)
        }
        val gameVersion = EditText(this).apply {
            hint = "Minecraft version"
            setText(version)
            setSingleLine(true)
            setTextColor(Color.WHITE)
        }
        form.addView(TextView(this).apply { text = "PROFILE NAME"; setTextColor(Color.LTGRAY) })
        form.addView(input)
        form.addView(TextView(this).apply { text = "SERVER TEMPLATE"; setTextColor(Color.LTGRAY); setPadding(0, 12, 0, 0) })
        form.addView(templatePicker)
        form.addView(TextView(this).apply { text = "MINECRAFT VERSION"; setTextColor(Color.LTGRAY); setPadding(0, 12, 0, 0) })
        form.addView(gameVersion)
        AlertDialog.Builder(this).setTitle("Create server profile").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Create") { _, _ ->
                val id = input.text.toString().trim().lowercase()
                    .replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(32)
                if (id.isBlank()) { console.text = "Enter a valid profile name."; return@setPositiveButton }
                if (!gameVersion.text.toString().trim().matches(Regex("[0-9A-Za-z._ -]{1,32}"))) {
                    console.text = "Enter a valid Minecraft version."
                    return@setPositiveButton
                }
                val ids = profileRegistry.getStringSet("ids", setOf("default"))?.toMutableSet() ?: mutableSetOf("default")
                if (ids.contains(id)) { console.text = "That profile already exists."; return@setPositiveButton }
                val versionText = gameVersion.text.toString().trim()
                val template = when (templatePicker.selectedItemPosition) {
                    1 -> "VANILLA"
                    2 -> "PAPER"
                    3 -> "PURPUR"
                    4 -> "FABRIC"
                    5 -> "FORGE"
                    else -> "CUSTOM"
                }
                val recommendedJava = recommendedJavaMajor(versionText) ?: 21
                val profileJava = if (template == "FORGE" && versionText == "1.20.1") 17 else recommendedJava
                getSharedPreferences("profile_" + id, MODE_PRIVATE).edit()
                    .putString("name", input.text.toString().trim())
                    .putString("version", versionText)
                    .putString("software", template)
                    .putInt("javaMajor", profileJava)
                    .putString("heap", "2G")
                    .putString("xms", "512M")
                    .putString("jvmFlags", "-XX:+UseG1GC")
                    .putString("gamemode", "survival")
                    .putString("difficulty", "normal")
                    .putString("maxPlayers", "20")
                    .putString("viewDistance", "8")
                    .putString("simulationDistance", "6")
                    .putBoolean("eula", false)
                    .apply()
                ids.add(id)
                profileRegistry.edit().putStringSet("ids", ids).putString("active", id).apply()
                activeProfileId = id
                recreate()
            }.show()
    }

    internal fun showServerFiles() {
        AlertDialog.Builder(this)
            .setTitle("Server directory")
            .setMessage("RustMC Host stores the active server here:\n\n${serverDir.absolutePath}\n\nThe JAR, EULA, server.properties, world, and logs are kept in this folder. The EULA file is created automatically when you save settings.")
            .setPositiveButton("OK", null)
            .show()
    }

    internal fun downloadServerSoftware() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
        val kinds = listOf("Vanilla", "Paper", "Purpur", "Fabric", "Forge")
        val picker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, kinds)
        }
        val mcVersion = EditText(this).apply {
            hint = "Minecraft version (e.g. 1.21.4)"
            setText(version)
            setSingleLine(true)
        }
        val forgeBuild = EditText(this).apply {
            hint = "Forge build (e.g. 47.4.0, Forge only)"
            setSingleLine(true)
        }
        val browseVersions = Button(this).apply {
            text = "Browse all Minecraft versions"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(65, 37, 47))
                cornerRadius = 16 * resources.displayMetrics.density
            }
            setOnClickListener {
                browseMinecraftVersions(kinds[picker.selectedItemPosition].uppercase(), mcVersion)
            }
        }
        form.addView(TextView(this).apply { text = "Server software"; setTextColor(Color.WHITE) })
        form.addView(picker)
        form.addView(TextView(this).apply {
            text = "Minecraft version"
            setTextColor(Color.WHITE)
            setPadding(0, 10, 0, 2)
        })
        form.addView(mcVersion)
        form.addView(browseVersions)
        form.addView(forgeBuild)
        AlertDialog.Builder(this).setTitle("Download server software").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Install") { _, _ ->
                val type = kinds[picker.selectedItemPosition].uppercase()
                val gameVersion = mcVersion.text.toString().trim()
                if (gameVersion.isBlank()) { console.text = "Enter a Minecraft version."; return@setPositiveButton }
                val requiredJava = recommendedJavaMajor(gameVersion) ?: javaMajor
                val runtimeMajor = if (javaMajor < requiredJava) requiredJava else javaMajor
                val javaPath = RuntimeInstaller.runtimePath(this, runtimeMajor)
                status.text = "● INSTALLING $type"
                console.text = "Preparing $type $gameVersion and Java $runtimeMajor…"
                Thread {
                    try {
                        if (!javaPath.isFile || !javaPath.canExecute()) {
                            if (!RuntimeInstaller.isDownloadableOn(this, runtimeMajor)) {
                                throw IllegalStateException(
                                    JavaRuntimeSupport.unavailablePackageMessage(
                                        runtimeMajor, RuntimeInstaller.runtimeArch(this)
                                    )
                                )
                            }
                            RuntimeInstaller.install(this, runtimeMajor) { message ->
                                runOnUiThread { console.text = message }
                            }
                        } else {
                            RuntimeInstaller.verifyInstalledRuntime(this, runtimeMajor) { message ->
                                runOnUiThread { console.text = message }
                            }
                        }
                        val result = ServerSoftwareInstaller.install(
                            this, type, gameVersion, forgeBuild.text.toString().trim(),
                            serverDir, if (type == "FORGE") javaPath else null
                        ) { message -> runOnUiThread { console.text = message } }
                        runOnUiThread {
                            version = result.minecraftVersion
                            javaMajor = runtimeMajor
                            prefs.edit().putString("software", result.software)
                                .putString("forgeId", result.forgeId ?: "").putString("version", version)
                                .putInt("javaMajor", runtimeMajor).apply()
                            writeProperties()
                            status.text = "● $type INSTALLED"
                            refreshProfile()
                            console.text = "$type $version installed with Java $runtimeMajor in ${serverDir.absolutePath}"
                        }
                    } catch (e: Exception) {
                        runOnUiThread { status.text = "● DOWNLOAD FAILED"; console.text = "Server software error: ${e.message}" }
                    }
                }.start()
            }.show()
    }

    internal fun browseMinecraftVersions(software: String, target: EditText) {
        val loading = AlertDialog.Builder(this)
            .setTitle("Loading $software versions")
            .setMessage("Fetching the latest version catalog…")
            .setNegativeButton("Cancel", null)
            .create()
        loading.show()
        Thread {
            try {
                val versions = MinecraftVersionCatalog.load(software)
                runOnUiThread {
                    loading.dismiss()
                    if (versions.isEmpty()) {
                        AlertDialog.Builder(this)
                            .setTitle("No versions found")
                            .setMessage("The $software provider did not return any Minecraft versions.")
                            .setPositiveButton("OK", null)
                            .show()
                        return@runOnUiThread
                    }

                    val density = resources.displayMetrics.density
                    fun dp(value: Int) = (value * density).toInt()
                    val content = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(16), dp(8), dp(16), dp(8))
                    }
                    val search = EditText(this).apply {
                        hint = "Search versions (example: 1.20.1 or 1.8.9)"
                        setSingleLine(true)
                        textSize = 14f
                        setTextColor(Color.WHITE)
                        setHintTextColor(Color.rgb(127, 139, 157))
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        background = android.graphics.drawable.GradientDrawable().apply {
                            setColor(Color.rgb(31, 38, 52))
                            cornerRadius = dp(14).toFloat()
                            setStroke(dp(1), Color.rgb(48, 58, 75))
                        }
                    }
                    val count = TextView(this).apply {
                        text = "${versions.size} versions available from $software"
                        textSize = 11f
                        setTextColor(Color.rgb(170, 180, 196))
                        setPadding(dp(2), dp(8), dp(2), dp(8))
                    }
                    val list = android.widget.ListView(this).apply {
                        isFastScrollEnabled = true
                        dividerHeight = dp(1)
                    }
                    val labels = versions.map { "${it.id}  •  ${it.kind}" }.toMutableList()
                    val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
                    list.adapter = adapter
                    list.setOnItemClickListener { _, _, position, _ ->
                        val selected = adapter.getItem(position)?.substringBefore("  •  ").orEmpty()
                        if (selected.isNotBlank()) {
                            target.setText(selected)
                            target.setSelection(target.text.length)
                        }
                        versionPickerDialog?.dismiss()
                    }
                    content.addView(search, LinearLayout.LayoutParams(-1, dp(50)))
                    content.addView(count)
                    content.addView(list, LinearLayout.LayoutParams(-1, dp(390)))
                    search.addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                            adapter.filter.filter(s)
                        }
                        override fun afterTextChanged(s: android.text.Editable?) = Unit
                    })
                    versionPickerDialog = AlertDialog.Builder(this)
                        .setTitle("Minecraft versions · $software")
                        .setView(content)
                        .setNegativeButton("Close", null)
                        .create()
                    versionPickerDialog?.show()
                    search.requestFocus()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    loading.dismiss()
                    AlertDialog.Builder(this)
                        .setTitle("Could not load versions")
                        .setMessage("Unable to reach the $software version catalog. Check your internet connection and try again.\n\n${e.message}")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }.start()
    }

    internal fun isInsideServerDirectory(file: File): Boolean {
        val root = serverDir.canonicalFile
        val candidate = file.canonicalFile
        return candidate.path == root.path || candidate.path.startsWith(root.path + File.separator)
    }

    internal fun openServerDirectory(directory: File) {
        val current = try { directory.canonicalFile } catch (e: Exception) {
            console.text = "Could not open folder: " + e.message
            return
        }
        if (!isInsideServerDirectory(current) || !current.isDirectory) {
            console.text = "That path is outside the active server directory."
            return
        }

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val root = serverDir.canonicalFile
        val relative = current.relativeTo(root).path.let { if (it.isBlank() || it == ".") "/" else "/$it" }
        val visibleEntries = mutableListOf<File>()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val location = TextView(this).apply {
            text = activeProfileId + "  ·  " + relative
            textSize = 12f
            setTextColor(Color.rgb(203, 211, 225))
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(31, 38, 52))
                cornerRadius = dp(13).toFloat()
            }
        }
        val summary = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.rgb(150, 163, 182))
            setPadding(dp(2), dp(8), dp(2), dp(5))
        }
        val search = EditText(this).apply {
            hint = "Search this folder"
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(127, 139, 157))
            setPadding(dp(13), dp(9), dp(13), dp(9))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(23, 28, 39))
                cornerRadius = dp(13).toFloat()
                setStroke(dp(1), Color.rgb(48, 58, 75))
            }
        }
        val list = android.widget.ListView(this).apply {
            dividerHeight = dp(1)
            isFastScrollEnabled = true
            setBackgroundColor(Color.rgb(18, 22, 31))
        }
        val adapter = object : ArrayAdapter<File>(this, android.R.layout.simple_list_item_2, visibleEntries) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                val row = super.getView(position, convertView, parent)
                val item = getItem(position) ?: return row
                val title = row.findViewById<TextView>(android.R.id.text1)
                val detail = row.findViewById<TextView>(android.R.id.text2)
                title.text = (if (item.isDirectory) "📁  " else "📄  ") + item.name + if (item.isDirectory) "/" else ""
                title.setTextColor(Color.WHITE)
                title.textSize = 14f
                detail.text = if (item.isDirectory) "Folder" else
                    android.text.format.Formatter.formatFileSize(this@MainActivity, item.length()) +
                        "  ·  " + (item.extension.uppercase().ifBlank { "FILE" })
                detail.setTextColor(Color.rgb(145, 158, 178))
                detail.textSize = 11f
                row.setPadding(dp(5), dp(5), dp(5), dp(5))
                return row
            }
        }
        list.adapter = adapter

        fun refreshEntries(query: String = search.text.toString()) {
            val all = current.listFiles()
                ?.filterNot { it.name.startsWith(".restore-staging-") || it.name.endsWith(".part") || it.name.startsWith(".importing-") }
                ?.filter { isInsideServerDirectory(it) }
                ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
                ?: emptyList()
            val filtered = all.filter { it.name.contains(query.trim(), ignoreCase = true) }
            visibleEntries.clear()
            visibleEntries.addAll(filtered)
            adapter.notifyDataSetChanged()
            summary.text = if (query.isBlank()) {
                all.size.toString() + " items  ·  " +
                    all.count { it.isDirectory } + " folders  ·  " +
                    all.count { it.isFile } + " files"
            } else {
                filtered.size.toString() + " matches  ·  " + all.size + " items in this folder"
            }
        }

        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshEntries(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
        }
        fun fileButton(label: String, action: () -> Unit): Button =
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 11f
                setTextColor(Color.WHITE)
                setOnClickListener { action() }
            }
        actionRow.addView(fileButton("Up") {
            fileManagerDialog?.dismiss()
            if (current != root) openServerDirectory(current.parentFile ?: root)
        }, LinearLayout.LayoutParams(0, dp(46), 1f))
        actionRow.addView(fileButton("Import") {
            pendingImportDirectory = current
            dialogSafeDismissForImport()
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }, 14)
        }, LinearLayout.LayoutParams(0, dp(46), 1f))
        actionRow.addView(fileButton("New") {
            fileManagerDialog?.dismiss()
            showCreateFileMenu(current)
        },
            LinearLayout.LayoutParams(0, dp(46), 1f))
        actionRow.addView(fileButton("Refresh") {
            search.setText("")
            refreshEntries("")
        },
            LinearLayout.LayoutParams(0, dp(46), 1f))

        content.addView(location, LinearLayout.LayoutParams(-1, -2))
        content.addView(summary)
        content.addView(search, LinearLayout.LayoutParams(-1, dp(48)))
        content.addView(list, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(7)
            bottomMargin = dp(6)
        })
        content.addView(actionRow, LinearLayout.LayoutParams(-1, -2))
        refreshEntries("")

        val dialog = AlertDialog.Builder(this)
            .setTitle("File manager")
            .setView(content)
            .setNegativeButton("Done", null)
            .create()
        fileManagerDialog = dialog
        list.setOnItemClickListener { _, _, position, _ ->
            val selected = visibleEntries.getOrNull(position) ?: return@setOnItemClickListener
            if (selected.isDirectory) {
                dialog.dismiss()
                openServerDirectory(selected)
            } else {
                showServerFileActions(selected)
            }
        }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val selected = visibleEntries.getOrNull(position) ?: return@setOnItemLongClickListener true
            if (selected.isDirectory) showServerDirectoryActions(selected) else showServerFileActions(selected)
            true
        }
        dialog.setOnDismissListener {
            if (fileManagerDialog === dialog) fileManagerDialog = null
        }
        dialog.setOnShowListener {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.96f).toInt(),
                (resources.displayMetrics.heightPixels * 0.86f).toInt()
            )
        }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.96f).toInt(),
            (resources.displayMetrics.heightPixels * 0.86f).toInt()
        )
    }

    internal fun dialogSafeDismissForImport() {
        fileManagerDialog?.dismiss()
    }

    internal fun showServerDirectoryActions(directory: File) {
        if (!isInsideServerDirectory(directory) || !directory.isDirectory || directory == serverDir.canonicalFile) return
        AlertDialog.Builder(this).setTitle(directory.name)
            .setItems(arrayOf("Open folder", "Rename", "Delete")) { _, which ->
                when (which) {
                    0 -> {
                        fileManagerDialog?.dismiss()
                        openServerDirectory(directory)
                    }
                    1 -> renameServerFile(directory)
                    2 -> deleteServerFile(directory)
                }
            }.show()
    }

    internal fun importServerFileFromDevice(directory: File, uri: android.net.Uri) {
        if (!isInsideServerDirectory(directory) || !directory.isDirectory) {
            console.text = "Import destination is no longer available."
            return
        }
        if (!ensureWorldServerStopped()) return
        val displayName = try {
            val cursor = contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )
            if (cursor == null) null else try {
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } finally {
                cursor.close()
            }
        } catch (_: Exception) { null }
        val rawName = displayName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "imported-file"
        val name = File(rawName).name.trim()
        if (name.isBlank() || name == "." || name == ".." || name.contains("/") || name.contains("\\")) {
            console.text = "The selected file has an invalid name."
            return
        }
        val destination = File(directory, name)
        if (destination.exists() || !isInsideServerDirectory(destination)) {
            console.text = "A file named " + name + " already exists here. Rename or move the existing file first."
            openServerDirectory(directory)
            return
        }
        val temporary = File(directory, ".importing-" + System.currentTimeMillis() + "-" + name)
        status.text = "● IMPORTING FILE"
        Thread {
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(temporary).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 2L * 1024L * 1024L * 1024L) {
                                throw IllegalStateException("Imported files are limited to 2 GB")
                            }
                            output.write(buffer, 0, count)
                        }
                    }
                } ?: throw IllegalStateException("Could not open the selected device file")
                if (temporary.length() == 0L) throw IllegalStateException("The selected file is empty")
                if (!temporary.renameTo(destination)) throw IllegalStateException("Could not place the imported file in the server folder")
                runOnUiThread {
                    status.text = "● FILE IMPORTED"
                    console.text = "Imported " + destination.name + " into " + directory.relativeTo(serverDir).path
                    openServerDirectory(directory)
                }
            } catch (e: Exception) {
                temporary.delete()
                runOnUiThread {
                    status.text = "● FILE IMPORT FAILED"
                    console.text = "File import error: " + e.message
                    openServerDirectory(directory)
                }
            }
        }.start()
    }

    internal fun showCreateFileMenu(directory: File) {
        AlertDialog.Builder(this).setTitle("Create in " + directory.name)
            .setItems(arrayOf("New text file", "New folder")) { _, which ->
                val input = EditText(this).apply {
                    hint = if (which == 0) "filename.txt" else "folder-name"
                    setSingleLine(true)
                }
                AlertDialog.Builder(this).setTitle(if (which == 0) "New file" else "New folder")
                    .setView(input).setNegativeButton("Cancel", null)
                    .setPositiveButton("Create") { _, _ ->
                        val name = input.text.toString().trim()
                        if (name.isBlank() || name.contains("/") || name.contains("\\") || name == "." || name == "..") {
                            console.text = "Enter a safe file or folder name."
                            return@setPositiveButton
                        }
                        val target = File(directory, name)
                        if (!isInsideServerDirectory(target) || target.exists()) {
                            console.text = "That path already exists or is not allowed."
                            return@setPositiveButton
                        }
                        val created = if (which == 0) target.createNewFile() else target.mkdir()
                        console.text = if (created) "Created " + target.name else "Could not create " + target.name
                        openServerDirectory(directory)
                    }.show()
            }.show()
    }

    internal fun showServerFileActions(file: File) {
        if (!isInsideServerDirectory(file) || !file.isFile) return
        val editable = file.length() <= 1024 * 1024 &&
            file.extension.lowercase() in setOf("txt", "properties", "json", "yml", "yaml", "toml", "cfg", "conf", "log", "xml")
        val actions = if (editable) arrayOf("View / edit", "Export", "Rename", "Delete")
            else arrayOf("Export", "Rename", "Delete")
        AlertDialog.Builder(this).setTitle(file.name).setItems(actions) { _, which ->
            when (actions[which]) {
                "View / edit" -> editServerTextFile(file)
                "Export" -> exportServerFile(file)
                "Rename" -> renameServerFile(file)
                "Delete" -> deleteServerFile(file)
            }
        }.show()
    }

    internal fun editServerTextFile(file: File) {
        if (!isInsideServerDirectory(file) || file.length() > 1024 * 1024) {
            console.text = "Only text files up to 1 MB can be edited here."
            return
        }
        val editor = EditText(this).apply {
            setText(file.readText())
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            minLines = 10
            maxLines = 24
            setHorizontallyScrolling(true)
            setPadding(16, 12, 16, 12)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(23, 28, 39))
                cornerRadius = 16f
            }
        }
        AlertDialog.Builder(this).setTitle("Edit " + file.name).setView(ScrollView(this).apply { addView(editor) })
            .setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
                try {
                    if (!isInsideServerDirectory(file)) throw SecurityException("File path changed")
                    file.writeText(editor.text.toString())
                    console.text = "Saved " + file.name
                } catch (e: Exception) { console.text = "Save failed: " + e.message }
            }.show()
    }

    internal fun exportServerFile(file: File) {
        if (!isInsideServerDirectory(file) || !file.isFile) return
        exportPendingFile = file
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, file.name)
        }, 11)
    }

    internal fun renameServerFile(file: File) {
        val input = EditText(this).apply { setText(file.name); setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("Rename file").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Rename") { _, _ ->
                val name = input.text.toString().trim()
                val target = File(file.parentFile, name)
                if (name.isBlank() || name.contains("/") || name.contains("\\") || target.exists() ||
                    !isInsideServerDirectory(target) || !isInsideServerDirectory(file)) {
                    console.text = "Invalid name or destination already exists."
                } else if (!file.renameTo(target)) console.text = "Could not rename file."
                else console.text = "Renamed to " + target.name
            }.show()
    }

    internal fun deleteServerFile(file: File) {
        AlertDialog.Builder(this).setTitle("Delete " + file.name)
            .setMessage("This permanently deletes this file or directory from the active server profile.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                if (!isInsideServerDirectory(file) || file == serverDir) return@setPositiveButton
                console.text = if (file.deleteRecursively()) "Deleted " + file.name else "Could not delete " + file.name
            }.show()
    }

    internal fun showBackupManager() {
        val enabled = CheckBox(this).apply {
            text = "Create an automatic backup every 24 hours"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("autoBackup", false)
        }
        enabled.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("autoBackup", checked).apply()
            if (checked) BackupScheduler.schedule(this, activeProfileId)
            else BackupScheduler.cancel(this, activeProfileId)
            console.text = if (checked) "Daily backup scheduled for profile " + activeProfileId
                else "Automatic backups disabled for profile " + activeProfileId
        }
        AlertDialog.Builder(this).setTitle("World & server backups")
            .setView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(22, 12, 22, 8)
                addView(TextView(this@MainActivity).apply {
                    text = "Backups include server files, worlds, settings, mods and plugins. Stop the server for manual backups; scheduled backups wait for the server to stop. Log files and cache folders are skipped."
                    setTextColor(Color.LTGRAY)
                    textSize = 12f
                    setPadding(0, 0, 0, 12)
                })
                addView(enabled)
                addView(Button(this@MainActivity).apply {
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

    internal fun importBackupFromDevice() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
        }, 12)
    }

    internal fun importBackupUri(uri: android.net.Uri) {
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

    internal fun createProfileBackup() {
        if (!ensureWorldServerStopped()) return
        status.text = "● CREATING BACKUP"
        Thread {
            try {
                val backup = WorldBackupManager.createBackup(this, activeProfileId)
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

    internal fun browseProfileBackups() {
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

    internal fun exportBackupFile(file: File) {
        if (!file.isFile || !file.name.endsWith(".zip", true)) return
        exportPendingFile = file
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, file.name)
        }, 11)
    }

    internal fun showBackupActions(backup: File) {
        AlertDialog.Builder(this).setTitle(backup.name)
            .setItems(arrayOf("Restore this backup", "Export backup ZIP", "Delete backup")) { _, which ->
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
                    2 -> AlertDialog.Builder(this).setTitle("Delete backup?")
                        .setMessage("This cannot be undone.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                            console.text = if (backup.delete()) "Deleted backup " + backup.name else "Could not delete backup."
                        }.show()
                }
            }.show()
    }

    internal fun openModrinthBrowser() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(8))
        }
        val query = EditText(this).apply {
            hint = "Search Modrinth projects"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val kinds = listOf("Mods", "Plugins", "Modpacks", "Datapacks", "Resource packs")
        val kindIds = listOf("mod", "plugin", "modpack", "datapack", "resourcepack")
        val typePicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, kinds)
        }
        val loaderPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("All loaders", "Fabric", "Forge", "NeoForge", "Quilt"))
        }
        val gameVersion = EditText(this).apply {
            hint = "Minecraft version (blank = all)"
            setText(version)
            setSingleLine(true)
            setTextColor(Color.WHITE)
        }
        form.addView(TextView(this).apply { text = "PROJECT TYPE"; setTextColor(Color.LTGRAY) })
        form.addView(typePicker)
        form.addView(TextView(this).apply { text = "LOADER"; setTextColor(Color.LTGRAY); setPadding(0, dp(8), 0, 0) })
        form.addView(loaderPicker)
        form.addView(TextView(this).apply { text = "GAME VERSION"; setTextColor(Color.LTGRAY); setPadding(0, dp(8), 0, 0) })
        form.addView(gameVersion)
        form.addView(query, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) })
        val dialog = AlertDialog.Builder(this).setTitle("Modrinth browser")
            .setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton("Close", null).setPositiveButton("Search", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val selectedType = kindIds[typePicker.selectedItemPosition]
                val selectedLoader = if (loaderPicker.selectedItemPosition == 0) "" else
                    loaderPicker.selectedItem.toString().lowercase()
                val selectedVersion = gameVersion.text.toString().trim()
                val searchTerm = query.text.toString().trim()
                if (searchTerm.isBlank()) {
                    query.error = "Enter a project name"
                    return@setOnClickListener
                }
                val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                button.text = "Searching…"
                Thread {
                    try {
                        val results = ModrinthClient.search(searchTerm, selectedType)
                        runOnUiThread {
                            button.isEnabled = true
                            button.text = "Search"
                            dialog.dismiss()
                            showModrinthProjects(results, selectedType, selectedVersion, selectedLoader)
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            button.isEnabled = true
                            button.text = "Search"
                            console.text = "Modrinth search failed: " + e.message
                        }
                    }
                }.start()
            }
        }
        dialog.show()
    }

    internal fun showModrinthProjects(
        projects: List<ModrinthClient.Project>,
        projectType: String,
        gameVersion: String,
        loader: String
    ) {
        if (projects.isEmpty()) {
            AlertDialog.Builder(this).setTitle("No Modrinth results")
                .setMessage("Try a different search or remove the game version / loader filter.")
                .setPositiveButton("OK", null).show()
            return
        }
        val labels = projects.map {
            it.title + "\n" + it.description.take(110) + "\nDownloads: " + it.downloads
        }
        AlertDialog.Builder(this).setTitle("Modrinth · " + projects.size + " results")
            .setItems(labels.toTypedArray()) { _, which ->
                loadModrinthVersions(projects[which], projectType, gameVersion, loader)
            }.setNegativeButton("Close", null).show()
    }

    internal fun loadModrinthVersions(
        project: ModrinthClient.Project,
        projectType: String,
        gameVersion: String,
        loader: String
    ) {
        val loading = AlertDialog.Builder(this).setTitle("Loading " + project.title)
            .setMessage("Checking compatible files…").setNegativeButton("Cancel", null).create()
        loading.show()
        Thread {
            try {
                val versions = ModrinthClient.versions(project, gameVersion, if (projectType == "plugin" || projectType == "modpack") "" else loader)
                runOnUiThread {
                    loading.dismiss()
                    if (versions.isEmpty()) {
                        console.text = "No compatible versions found for " + project.title +
                            ". Try another Minecraft version or loader."
                        return@runOnUiThread
                    }
                    val labels = versions.take(40).map {
                        it.versionNumber + " · " + it.name + " · " +
                            (if (it.gameVersions.isEmpty()) "Any version" else it.gameVersions.joinToString())
                    }
                    AlertDialog.Builder(this).setTitle("Choose " + project.title + " version")
                        .setItems(labels.toTypedArray()) { _, which ->
                            installModrinthFile(project, projectType, versions.take(40)[which])
                        }.setNegativeButton("Cancel", null).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    loading.dismiss()
                    console.text = "Could not load Modrinth versions: " + e.message
                }
            }
        }.start()
    }

    internal fun installModrinthFile(
        project: ModrinthClient.Project,
        projectType: String,
        selected: ModrinthClient.FileVersion
    ) {
        val software = prefs.getString("software", "CUSTOM") ?: "CUSTOM"
        if (projectType == "plugin" && software !in listOf("PAPER", "PURPUR")) {
            AlertDialog.Builder(this).setTitle("Plugin server required")
                .setMessage("This profile is not using Paper or Purpur. Installing this plugin may not work with the current server software.")
                .setPositiveButton("Continue anyway") { _, _ -> downloadModrinthFile(projectType, selected) }
                .setNegativeButton("Cancel", null).show()
            return
        }
        if (projectType == "mod" && software !in listOf("FABRIC", "FORGE")) {
            AlertDialog.Builder(this).setTitle("Mod loader required")
                .setMessage("This profile is not using Fabric or Forge. Install a compatible mod loader before installing this mod.")
                .setPositiveButton("Continue anyway") { _, _ -> downloadModrinthFile(projectType, selected) }
                .setNegativeButton("Cancel", null).show()
            return
        }
        downloadModrinthFile(projectType, selected)
    }

    internal fun downloadModrinthFile(projectType: String, selected: ModrinthClient.FileVersion) {
        if (projectType == "modpack") {
            installModrinthModpack(selected)
            return
        }
        if (!ensureWorldServerStopped()) return
        val software = prefs.getString("software", "CUSTOM") ?: "CUSTOM"
        val destination = when (projectType) {
            "plugin" -> File(serverDir, "plugins")
            "mod" -> File(serverDir, "mods")
            "datapack" -> {
                val levelName = prefs.getString("levelName", "world") ?: "world"
                if (!levelName.matches(Regex("[A-Za-z0-9._-]{1,48}"))) {
                    console.text = "The selected world folder name is not safe for datapack installation."
                    return
                }
                File(File(serverDir, levelName), "datapacks")
            }
            else -> File(serverDir, "resourcepacks")
        }
        status.text = "● DOWNLOADING CONTENT"
        Thread {
            try {
                val installed = ModrinthClient.download(selected, destination)
                runOnUiThread {
                    status.text = "● CONTENT DOWNLOADED"
                    val note = when (projectType) {
                        "resourcepack" -> "Saved in resourcepacks. Configure the resource-pack URL in server.properties to distribute it to players."
                        "mod" -> if (software in listOf("FABRIC", "FORGE")) "Restart the server to load this mod." else "A compatible mod loader is required before this mod can load."
                        else -> "Restart the server to load this content."
                    }
                    console.text = "Downloaded " + installed.name + "\n" + note
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "● DOWNLOAD FAILED"; console.text = "Modrinth download failed: " + e.message }
            }
        }.start()
    }

    internal fun copyProfileToModpackStaging(source: File, destination: File) {
        if (!source.isDirectory) throw IllegalStateException("Active profile directory is missing")
        if (!destination.mkdirs()) throw IllegalStateException("Could not create modpack staging directory")
        val excluded = setOf("logs", "crash-reports", "backups", "cache")
        source.walkTopDown().forEach { item ->
            if (item == source) return@forEach
            val relative = item.relativeTo(source)
            if (relative.path.split(File.separator).any { it in excluded } ||
                item.name == ".rustmc-host-running" || item.name.endsWith(".part") ||
                java.nio.file.Files.isSymbolicLink(item.toPath())) return@forEach
            val target = File(destination, relative.path)
            if (item.isDirectory) {
                target.mkdirs()
            } else {
                target.parentFile?.mkdirs()
                item.inputStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
    }

    internal fun clearExistingModpackFiles(staging: File) {
        val managed = listOf(
            "server.jar", "libraries", "mods", "config", "defaultconfigs",
            "kubejs", "scripts", "plugins", "run.sh", "run.bat",
            "user_jvm_args.txt", "unix_args.txt"
        )
        managed.forEach { name ->
            val target = File(staging, name)
            if (target.exists()) {
                if (!target.deleteRecursively()) {
                    throw IllegalStateException("Could not replace existing modpack file: " + name)
                }
            }
        }
    }

    internal fun commitModpackStaging(staging: File) {
        val original = serverDir.canonicalFile
        val parent = original.parentFile ?: throw IllegalStateException("Invalid server profile path")
        val displaced = File(parent, "." + activeProfileId + "-before-modpack-" + System.currentTimeMillis())
        if (!original.renameTo(displaced)) {
            throw IllegalStateException("Could not move the existing profile aside for safe modpack installation")
        }
        if (!staging.renameTo(original)) {
            displaced.renameTo(original)
            throw IllegalStateException("Could not activate the staged modpack profile; previous profile was restored")
        }
        displaced.deleteRecursively()
    }

    internal fun installModrinthModpack(selected: ModrinthClient.FileVersion) {
        if (!ensureWorldServerStopped()) return
        if (!selected.fileName.endsWith(".mrpack", true)) {
            console.text = "The selected Modrinth project file is not a .mrpack archive."
            return
        }
        val profileId = activeProfileId
        val profileRoot = serverDir
        status.text = "● PREPARING MODPACK"
        Thread {
            var staging: File? = null
            try {
                val archiveDirectory = File(profileRoot, "modpacks")
                val archive = ModrinthClient.download(selected, archiveDirectory)
                val metadata = ModrinthModpackInstaller.inspect(archive)
                val software = when (metadata.loaderId) {
                    "fabric-loader" -> "FABRIC"
                    "forge" -> "FORGE"
                    else -> throw IllegalStateException("Unsupported modpack loader: " + metadata.loaderId)
                }
                val requiredJava = recommendedJavaMajor(metadata.minecraftVersion)
                    ?: throw IllegalStateException("Could not choose Java for Minecraft " + metadata.minecraftVersion)
                val selectedRuntime = RuntimeInstaller.runtimePath(this, requiredJava)
                val runtimeAlreadyPresent = selectedRuntime.isFile && selectedRuntime.canExecute()
                if (!RuntimeInstaller.isDownloadableOn(this, requiredJava) && !runtimeAlreadyPresent) {
                    throw IllegalStateException(
                        JavaRuntimeSupport.unavailablePackageMessage(requiredJava, RuntimeInstaller.runtimeArch(this))
                    )
                }

                runOnUiThread {
                    console.text = "Creating a safety backup of profile " + profileId + "…"
                }
                val safetyBackup = if (profileRoot.listFiles()?.isNotEmpty() == true) {
                    WorldBackupManager.createBackup(this, profileId)
                } else null

                val selectedJava = RuntimeInstaller.runtimePath(this, requiredJava)
                if (!selectedJava.isFile || !selectedJava.canExecute()) {
                    runOnUiThread { console.text = "Installing Java " + requiredJava + " for " + metadata.name + "…" }
                    RuntimeInstaller.install(this, requiredJava) { message ->
                        runOnUiThread { console.text = message }
                    }
                } else {
                    RuntimeInstaller.verifyInstalledRuntime(this, requiredJava) { message ->
                        runOnUiThread { console.text = message }
                    }
                }
                if (!selectedJava.isFile || !selectedJava.canExecute()) {
                    throw IllegalStateException("Java " + requiredJava + " runtime did not install correctly.")
                }

                staging = File(
                    profileRoot.parentFile,
                    "." + profileId + "-modpack-staging-" + System.currentTimeMillis()
                )
                copyProfileToModpackStaging(profileRoot, staging)
                clearExistingModpackFiles(staging)
                val stagedArchive = File(staging, "modpacks/" + archive.name)
                if (!stagedArchive.isFile) throw IllegalStateException("Could not stage the downloaded .mrpack archive")

                val serverInstallResult = if (software == "FABRIC") {
                    ServerSoftwareInstaller.installFabricWithLoaderVersion(
                        metadata.minecraftVersion, metadata.loaderVersion, staging
                    ) { message -> runOnUiThread { console.text = message } }
                } else {
                    ServerSoftwareInstaller.install(
                        this, "FORGE", metadata.minecraftVersion, metadata.loaderVersion,
                        staging, selectedJava
                    ) { message -> runOnUiThread { console.text = message } }
                }

                val result = ModrinthModpackInstaller.install(this, stagedArchive, staging) { message ->
                    runOnUiThread { console.text = message }
                }

                // Preserve pack server.properties overrides, changing only the selected world name.
                val properties = File(staging, "server.properties")
                val profilePrefs = getSharedPreferences("profile_" + profileId, MODE_PRIVATE)
                val levelName = profilePrefs.getString("levelName", "world") ?: "world"
                val propertyLines = if (properties.isFile) properties.readText().lines() else emptyList()
                properties.writeText(
                    propertyLines.filterNot { it.startsWith("level-name=") }
                        .plus("level-name=" + levelName)
                        .joinToString("\n", postfix = "\n")
                )
                File(staging, "eula.txt").writeText("eula=false\n")

                // Replace the profile directory only after every download, hash and loader install passed.
                commitModpackStaging(staging)
                staging = null
                profilePrefs.edit()
                    .putString("software", software)
                    .putString("forgeId", serverInstallResult.forgeId ?: "")
                    .putString("version", metadata.minecraftVersion)
                    .putInt("javaMajor", requiredJava)
                    .putBoolean("eula", false)
                    .apply()
                runOnUiThread {
                    version = metadata.minecraftVersion
                    javaMajor = requiredJava
                    eula = false
                    heap = prefs.getString("heap", heap) ?: heap
                    port = prefs.getString("port", port) ?: port
                    status.text = "● MODPACK INSTALLED"
                    refreshProfile()
                    console.text =
                        "Installed " + result.packName + "\nMinecraft " + result.minecraftVersion +
                            " · " + result.loaderId + " " + result.loaderVersion +
                            "\nServer files installed: " + result.installedFiles +
                            "\nClient-only files skipped: " + result.clientOnlySkipped +
                            "\nOptional files skipped: " + result.optionalSkipped +
                            "\nThe previous profile was backed up. EULA acceptance was reset; review Settings before starting." +
                            (if (safetyBackup != null) "\nSafety backup: " + safetyBackup.name else "")
                }
            } catch (e: Exception) {
                staging?.deleteRecursively()
                runOnUiThread {
                    status.text = "● MODPACK INSTALL FAILED"
                    console.text = "Modpack installation failed: " + e.message +
                        "\nThe previous server profile was left in place. Check Files & backups for the safety backup."
                }
            }
        }.start()
    }

    internal fun managePlayers() {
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
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, actions)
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

    internal fun sendCommandToService(command: String) {
        if (command.isBlank() || command.length > 256 || command.contains('\n') || command.contains('\r')) return
        startService(Intent(this, MinecraftServerService::class.java)
            .setAction("command").putExtra("profileId", activeProfileId).putExtra("command", command))
        console.text = "> " + command
    }

    internal fun showPerformanceMonitor() {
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
            val manager = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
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

    internal fun ensureWorldServerStopped(): Boolean {
        val state = profileRuntimeState(activeProfileId)
        if (state == "RUNNING" || state == "RESTARTING") {
            AlertDialog.Builder(this).setTitle("Stop the server first")
                .setMessage("World import, export, switching and deletion require the active server to be stopped so Minecraft is not writing world files.")
                .setPositiveButton("OK", null).show()
            return false
        }
        return true
    }

    internal fun discoverWorlds(): List<File> =
        serverDir.listFiles()?.filter { it.isDirectory && File(it, "level.dat").isFile }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()

    internal fun showWorldManager() {
        val worlds = discoverWorlds()
        val options = mutableListOf("＋  Import world ZIP from device")
        worlds.forEach { world ->
            val bytes = try { world.walkTopDown().filter { it.isFile }.sumOf { it.length() } } catch (_: Exception) { 0L }
            options.add(world.name + "  ·  " + android.text.format.Formatter.formatFileSize(this, bytes))
        }
        AlertDialog.Builder(this).setTitle("World manager · " + worlds.size + " worlds")
            .setMessage("World operations are disabled while this server is running. Back up your server before changing worlds.")
            .setItems(options.toTypedArray()) { _, which ->
                if (which == 0) importWorldFromDevice() else showWorldActions(worlds[which - 1])
            }
            .setNegativeButton("Close", null)
            .setPositiveButton("Refresh") { _, _ -> showWorldManager() }
            .show()
    }

    internal fun showWorldActions(world: File) {
        val activeWorld = prefs.getString("levelName", "world") ?: "world"
        val isActive = world.name == activeWorld
        val actions = arrayOf(
            "Export world ZIP",
            if (isActive) "Active world" else "Set as active world",
            "Duplicate world",
            "Delete world"
        )
        AlertDialog.Builder(this).setTitle(world.name + if (isActive) " · ACTIVE" else "")
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> exportWorld(world)
                    1 -> if (!isActive) setActiveWorld(world)
                    2 -> duplicateWorld(world)
                    3 -> deleteWorld(world)
                }
            }.setNegativeButton("Close", null).show()
    }

    internal fun setActiveWorld(world: File) {
        if (!ensureWorldServerStopped()) return
        if (!world.isDirectory || !File(world, "level.dat").isFile) {
            console.text = "That directory does not contain a Minecraft level.dat file."
            return
        }
        prefs.edit().putString("levelName", world.name).apply()
        writeProperties()
        console.text = "Active world changed to " + world.name + ". Start the server to load it."
        refreshProfile()
    }

    internal fun deleteWorld(world: File) {
        if (!ensureWorldServerStopped()) return
        val activeWorld = prefs.getString("levelName", "world") ?: "world"
        if (world.name == activeWorld) {
            AlertDialog.Builder(this).setTitle("Cannot delete the active world")
                .setMessage("Switch the server to another world before deleting this one.")
                .setPositiveButton("OK", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Delete world " + world.name + "?")
            .setMessage("This permanently deletes the world folder. Create a server backup first.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                if (!isInsideServerDirectory(world) || world.parentFile?.canonicalFile != serverDir.canonicalFile) {
                    console.text = "World path is outside the active server directory."
                    return@setPositiveButton
                }
                console.text = if (world.deleteRecursively()) "Deleted world " + world.name else "Could not delete world."
                showWorldManager()
            }.show()
    }

    internal fun duplicateWorld(world: File) {
        if (!ensureWorldServerStopped()) return
        val input = EditText(this).apply {
            hint = "New world folder name"
            setText(world.name + "-copy")
            setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle("Duplicate world").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Duplicate") { _, _ ->
                val name = input.text.toString().trim()
                if (!name.matches(Regex("[A-Za-z0-9._-]{1,48}")) || name == "." || name == "..") {
                    console.text = "Enter a valid world folder name."
                    return@setPositiveButton
                }
                val destination = File(serverDir, name)
                if (destination.exists() || !isInsideServerDirectory(destination)) {
                    console.text = "That world folder already exists or is not allowed."
                    return@setPositiveButton
                }
                Thread {
                    try {
                        copyDirectoryTree(world, destination)
                        runOnUiThread {
                            console.text = "Duplicated " + world.name + " to " + name
                            showWorldManager()
                        }
                    } catch (e: Exception) {
                        destination.deleteRecursively()
                        runOnUiThread { console.text = "World duplicate failed: " + e.message }
                    }
                }.start()
            }.show()
    }

    internal fun copyDirectoryTree(source: File, destination: File) {
        if (!source.isDirectory) throw IllegalArgumentException("Source world is not a directory")
        if (!destination.mkdirs()) throw IllegalStateException("Could not create world destination")
        source.walkTopDown().forEach { item ->
            if (item == source) return@forEach
            if (java.nio.file.Files.isSymbolicLink(item.toPath())) return@forEach
            val relative = item.relativeTo(source)
            val target = File(destination, relative.path)
            if (item.isDirectory) target.mkdirs()
            else {
                target.parentFile?.mkdirs()
                item.inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            }
        }
        if (!File(destination, "level.dat").isFile) {
            throw IllegalStateException("Copied folder is missing level.dat")
        }
    }

    internal fun exportWorld(world: File) {
        if (!ensureWorldServerStopped()) return
        if (!world.isDirectory || !File(world, "level.dat").isFile) return
        status.text = "● EXPORTING WORLD"
        Thread {
            val archive = File(cacheDir, world.name + "-" + System.currentTimeMillis() + ".zip")
            try {
                java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(archive))).use { zip ->
                    world.walkTopDown().forEach { item ->
                        if (java.nio.file.Files.isSymbolicLink(item.toPath())) return@forEach
                        val relative = if (item == world) "" else item.relativeTo(world).invariantSeparatorsPath
                        if (relative.isBlank()) return@forEach
                        val entryName = relative + if (item.isDirectory) "/" else ""
                        zip.putNextEntry(java.util.zip.ZipEntry(entryName))
                        if (item.isFile) item.inputStream().use { input -> input.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
                runOnUiThread {
                    status.text = "● WORLD EXPORTED"
                    exportPendingFile = archive
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, archive.name)
                    }, 11)
                }
            } catch (e: Exception) {
                archive.delete()
                runOnUiThread { status.text = "● WORLD EXPORT FAILED"; console.text = "World export failed: " + e.message }
            }
        }.start()
    }

    internal fun importWorldFromDevice() {
        if (!ensureWorldServerStopped()) return
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
        }, 13)
    }

    internal fun importWorldUri(uri: android.net.Uri) {
        if (!ensureWorldServerStopped()) return
        val staging = File(serverDir, ".world-import-staging-" + System.currentTimeMillis())
        staging.mkdirs()
        status.text = "● IMPORTING WORLD"
        Thread {
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    java.util.zip.ZipInputStream(java.io.BufferedInputStream(input)).use { zip ->
                        var entry = zip.nextEntry
                        var count = 0
                        var expanded = 0L
                        while (entry != null) {
                            count++
                            if (count > 100000) throw IllegalStateException("World archive contains too many entries")
                            val name = entry.name.replace('\\', '/')
                            if (name.startsWith("/") || name.split('/').any { it == ".." } || name.contains(":")) {
                                throw SecurityException("Unsafe world archive path: " + name)
                            }
                            val target = File(staging, name)
                            if (!target.canonicalPath.startsWith(staging.canonicalPath + File.separator) &&
                                target.canonicalPath != staging.canonicalPath) {
                                throw SecurityException("Unsafe world archive path: " + name)
                            }
                            if (entry.isDirectory || name.endsWith("/")) target.mkdirs()
                            else {
                                target.parentFile?.mkdirs()
                                java.io.FileOutputStream(target).use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        val read = zip.read(buffer)
                                        if (read < 0) break
                                        expanded += read
                                        if (expanded > 4L * 1024 * 1024 * 1024) {
                                            throw IllegalStateException("Expanded world exceeds the 4 GB safety limit")
                                        }
                                        output.write(buffer, 0, read)
                                    }
                                }
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                } ?: throw IllegalStateException("Could not read selected world ZIP")
                val level = staging.walkTopDown().firstOrNull { it.isFile && it.name == "level.dat" }
                    ?: throw IllegalStateException("World archive does not contain level.dat")
                val sourceWorld = level.parentFile ?: throw IllegalStateException("Invalid world archive layout")
                runOnUiThread {
                    val input = EditText(this).apply {
                        hint = "Imported world name"
                        setText(sourceWorld.name.takeIf { it.isNotBlank() && it != staging.name } ?: "imported-world")
                        setSingleLine(true)
                    }
                    AlertDialog.Builder(this).setTitle("Name imported world").setView(input)
                        .setNegativeButton("Cancel") { _, _ -> staging.deleteRecursively() }
                        .setPositiveButton("Import") { _, _ ->
                            val name = input.text.toString().trim()
                            val destination = File(serverDir, name)
                            if (!name.matches(Regex("[A-Za-z0-9._-]{1,48}")) || name == "." || name == ".." ||
                                destination.exists() || !isInsideServerDirectory(destination)) {
                                staging.deleteRecursively()
                                console.text = "Invalid world name or destination already exists."
                                return@setPositiveButton
                            }
                            Thread {
                                try {
                                    copyDirectoryTree(sourceWorld, destination)
                                    staging.deleteRecursively()
                                    runOnUiThread {
                                        prefs.edit().putString("levelName", name).apply()
                                        writeProperties()
                                        status.text = "● WORLD IMPORTED"
                                        console.text = "Imported world " + name + ". It is now selected for the next server start."
                                        showWorldManager()
                                    }
                                } catch (e: Exception) {
                                    destination.deleteRecursively()
                                    staging.deleteRecursively()
                                    runOnUiThread { status.text = "● WORLD IMPORT FAILED"; console.text = "World import failed: " + e.message }
                                }
                            }.start()
                        }.show()
                }
            } catch (e: Exception) {
                staging.deleteRecursively()
                runOnUiThread { status.text = "● WORLD IMPORT FAILED"; console.text = "World import failed: " + e.message }
            }
        }.start()
    }

    internal fun showDiagnostics() {
        val memory = android.app.ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memory)
        val stat = android.os.StatFs(filesDir.absolutePath)
        val totalStorage = stat.totalBytes
        val freeStorage = stat.availableBytes
        val batteryIntent = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batteryTemp = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val battery = if (batteryTemp >= 0) String.format(java.util.Locale.US, "%.1f°C", batteryTemp / 10f) else "Unavailable"
        val log = File(serverDir, "server.log")
        val text = if (log.exists()) log.readText().takeLast(30000) else ""
        val crashSummary = CrashAnalyzer.report(text)
        val addresses = try {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
            if (interfaces == null) emptyList() else java.util.Collections.list(interfaces)
                .flatMap { network -> java.util.Collections.list(network.inetAddresses).filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }.map { network.name + ": " + it.hostAddress } }
                .distinct()
        } catch (_: Exception) { emptyList() }
        val portNumber = port.toIntOrNull() ?: 25565
        val serverIsRunning = profileRuntimeState(this, activeProfileId) in listOf("RUNNING", "RESTARTING")
        val portState = if (serverIsRunning) {
            "Server process marker is active; local bind probe skipped"
        } else try {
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

    internal fun importJar() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
        }, 10)
    }

    @Deprecated("Document picker result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 16 && resultCode == RESULT_OK && data?.data != null) {
            importProfileTemplateUri(data.data!!)
            return
        }
        if (requestCode == 15 && resultCode != RESULT_OK) {
            prefs.edit().putBoolean("autoCloudBackup", false).apply()
            console.text = "Cloud backup folder selection was canceled. Daily cloud sync remains disabled."
            return
        }
        if (requestCode == 15 && resultCode == RESULT_OK && data?.data != null) {
            try {
                val uri = data.data!!
                val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                val hasRead = flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
                val hasWrite = flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0
                if (!hasRead || !hasWrite) {
                    throw IllegalStateException("The selected document provider did not grant both read and write access.")
                }
                contentResolver.takePersistableUriPermission(uri, flags)
                prefs.edit().putString("cloudBackupTreeUri", uri.toString()).apply()
                if (prefs.getBoolean("autoCloudBackup", false)) {
                    CloudBackupScheduler.schedule(this, activeProfileId)
                }
                console.text = "Cloud backup destination saved for profile " + activeProfileId +
                    ". The daily backup will run when the server is stopped and a network is available."
            } catch (e: Exception) {
                prefs.edit().putBoolean("autoCloudBackup", false).apply()
                console.text = "Could not save cloud backup destination: " + e.message
            }
            return
        }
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
        if (requestCode == 14 && resultCode == RESULT_OK && data?.data != null) {
            val destination = pendingImportDirectory ?: serverDir
            pendingImportDirectory = null
            importServerFileFromDevice(destination, data.data!!)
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

    internal fun settings() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
        fun field(h: String, v: String) = EditText(this).apply {
            hint = h
            setText(v)
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(127, 139, 157))
            val density = resources.displayMetrics.density
            setPadding((16 * density).toInt(), (13 * density).toInt(), (16 * density).toInt(), (13 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(31, 38, 52))
                cornerRadius = 16 * density
                setStroke((1 * density).toInt(), Color.rgb(48, 58, 75))
            }
        }
        fun spinner(items: List<String>, selected: String) = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(items.indexOf(selected).coerceAtLeast(0))
        }
        val n = field("Server name / MOTD", serverName)
        val ver = field("Minecraft version label", version)
        val p = field("Server port", port)
        val xms = field("Initial heap (e.g. 512M, 1G)", prefs.getString("xms", "512M") ?: "512M")
        val xmx = field("Maximum heap (e.g. 2G, 4G)", heap)
        val javaOptions = field("Extra JVM flags (space-separated)", prefs.getString("jvmFlags", "-XX:+UseG1GC") ?: "-XX:+UseG1GC")
        val javaMajors = RuntimeInstaller.selectableMajors(this, javaMajor)
        val javaLabels = javaMajors.map { major ->
            when {
                major == 22 -> "Java 22 · manual"
                !RuntimeInstaller.isDownloadableOn(this, major) -> "Java $major · no package for ${RuntimeInstaller.runtimeArch(this)}"
                else -> "Java $major"
            }
        }
        val selectedJavaIndex = javaMajors.indexOf(javaMajor).coerceAtLeast(0)
        val javaPicker = spinner(javaLabels, javaLabels[selectedJavaIndex])
        val presetPicker = spinner(
            listOf("Custom JVM settings", "Low-memory · 1 GB max", "Balanced · 2 GB max", "Performance · 3 GB max"),
            prefs.getString("jvmPreset", "Custom JVM settings") ?: "Custom JVM settings"
        )
        val javaRecommendation = TextView(this).apply {
            text = javaRecommendationText(version)
            textSize = 12f
            setTextColor(Color.rgb(170, 180, 196))
            setPadding(0, 6, 0, 6)
        }
        val recommendJava = Button(this).apply {
            text = "Auto-select Java for this Minecraft version"
            isAllCaps = false
            setOnClickListener {
                val recommended = recommendedJavaMajor(ver.text.toString())
                if (recommended == null) {
                    javaRecommendation.text = "Could not determine a Java recommendation for this version. Choose manually."
                } else {
                    val position = javaMajors.indexOf(recommended)
                    if (position < 0 || !RuntimeInstaller.isDownloadableOn(this@MainActivity, recommended)) {
                        javaRecommendation.text = JavaRuntimeSupport.minimumRequirementText(ver.text.toString()) +
                            ". No downloadable Java $recommended package is available for this device ABI."
                    } else {
                        javaPicker.setSelection(position)
                        javaRecommendation.text = javaRecommendationText(ver.text.toString())
                    }
                }
            }
        }
        val applyPreset = Button(this).apply {
            text = "Apply JVM preset"
            isAllCaps = false
            setOnClickListener {
                when (presetPicker.selectedItemPosition) {
                    1 -> {
                        xms.setText("256M")
                        xmx.setText("1G")
                        javaOptions.setText("-XX:+UseG1GC -XX:MaxGCPauseMillis=250")
                    }
                    2 -> {
                        xms.setText("512M")
                        xmx.setText("2G")
                        javaOptions.setText("-XX:+UseG1GC")
                    }
                    3 -> {
                        xms.setText("1G")
                        xmx.setText("3G")
                        javaOptions.setText("-XX:+UseG1GC -XX:MaxGCPauseMillis=150")
                    }
                    else -> {
                        console.text = "Custom JVM settings left unchanged."
                        return@setOnClickListener
                    }
                }
                console.text = "Applied " + presetPicker.selectedItem.toString() + ". Adjust heap values to fit available device RAM."
            }
        }
        val gamemode = spinner(listOf("survival", "creative", "adventure", "spectator"), prefs.getString("gamemode", "survival") ?: "survival")
        val difficulty = spinner(listOf("peaceful", "easy", "normal", "hard"), prefs.getString("difficulty", "normal") ?: "normal")
        val maxPlayers = field("Max players", prefs.getString("maxPlayers", "20") ?: "20")
        val viewDistance = field("View distance (2-32)", prefs.getString("viewDistance", "10") ?: "10")
        val simulationDistance = field("Simulation distance (2-32)", prefs.getString("simulationDistance", "10") ?: "10")
        val onlineMode = CheckBox(this).apply { text = "Online mode (authentication)"; isChecked = prefs.getBoolean("onlineMode", true) }
        val pvp = CheckBox(this).apply { text = "Enable PvP"; isChecked = prefs.getBoolean("pvp", true) }
        val commandBlocks = CheckBox(this).apply { text = "Enable command blocks"; isChecked = prefs.getBoolean("commandBlocks", false) }
        val autoRestart = CheckBox(this).apply {
            text = "Automatically restart after an unexpected crash (up to 3 retries)"
            isChecked = prefs.getBoolean("autoRestart", false)
        }
        val autoStart = CheckBox(this).apply {
            text = "Start this profile when RustMC Host opens"
            isChecked = prefs.getBoolean("autoStartOnLaunch", false)
        }
        val agree = CheckBox(this).apply { text = "I accept the server EULA"; isChecked = eula }
        fun heading(text: String) { form.addView(TextView(this).apply { this.text = text; textSize = 16f; setTextColor(Color.rgb(125, 175, 255)); setPadding(0, 12, 0, 4) }) }
        heading("Server profile")
        listOf(n, ver, p).forEach { form.addView(it) }
        heading("Java / JVM memory")
        form.addView(TextView(this).apply { text = "Java runtime (device-compatible packages; Java 22 is manual-only)"; setTextColor(Color.WHITE) })
        form.addView(javaPicker)
        form.addView(javaRecommendation)
        form.addView(recommendJava)
        form.addView(TextView(this).apply { text = "JVM preset"; setTextColor(Color.WHITE); setPadding(0, 8, 0, 2) })
        form.addView(presetPicker)
        form.addView(applyPreset)
        listOf(xms, xmx, javaOptions).forEach { form.addView(it) }
        form.addView(TextView(this).apply { text = "Extra flags are passed as individual arguments. Do not include -Xms or -Xmx here."; setTextColor(Color.LTGRAY); textSize = 12f })
        heading("Minecraft server settings")
        form.addView(TextView(this).apply { text = "Default game mode"; setTextColor(Color.WHITE) }); form.addView(gamemode)
        form.addView(TextView(this).apply { text = "Difficulty"; setTextColor(Color.WHITE) }); form.addView(difficulty)
        listOf(maxPlayers, viewDistance, simulationDistance).forEach { form.addView(it) }
        listOf(onlineMode, pvp, commandBlocks, autoRestart, autoStart, agree).forEach { form.addView(it) }
        AlertDialog.Builder(this).setTitle("Server settings").setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
                val pv = p.text.toString().toIntOrNull()
                val players = maxPlayers.text.toString().toIntOrNull()
                val vd = viewDistance.text.toString().toIntOrNull()
                val sd = simulationDistance.text.toString().toIntOrNull()
                val memoryPattern = Regex("[1-9][0-9]*(M|G)", RegexOption.IGNORE_CASE)
                val flags = javaOptions.text.toString().trim()
                if (n.text.isBlank() || ver.text.isBlank() || pv == null || pv !in 1..65535 ||
                    !xms.text.toString().trim().matches(memoryPattern) || !xmx.text.toString().trim().matches(memoryPattern) ||
                    players == null || players !in 1..1000 || vd == null || vd !in 2..32 || sd == null || sd !in 2..32 ||
                    flags.contains("-Xms") || flags.contains("-Xmx") || flags.contains("-jar") || flags.contains("\u0000")) {
                    console.text = "Invalid settings: check port, memory, player count, distances and JVM flags"; return@setPositiveButton
                }
                serverName = n.text.toString().trim(); version = ver.text.toString().trim()
                javaMajor = javaMajors[javaPicker.selectedItemPosition.coerceIn(0, javaMajors.lastIndex)]
                port = pv.toString(); heap = xmx.text.toString().trim().uppercase(); eula = agree.isChecked
                prefs.edit().putString("name", serverName).putString("version", version).putString("port", port)
                    .putString("heap", heap).putString("xms", xms.text.toString().trim().uppercase())
                    .putString("jvmFlags", flags).putInt("javaMajor", javaMajor).putBoolean("eula", eula)
                    .putString("gamemode", gamemode.selectedItem.toString()).putString("difficulty", difficulty.selectedItem.toString())
                    .putString("maxPlayers", players.toString()).putString("viewDistance", vd.toString())
                    .putString("simulationDistance", sd.toString()).putBoolean("onlineMode", onlineMode.isChecked)
                    .putBoolean("pvp", pvp.isChecked).putBoolean("commandBlocks", commandBlocks.isChecked)
                    .putBoolean("autoRestart", autoRestart.isChecked)
                    .putString("jvmPreset", presetPicker.selectedItem.toString()).apply()
                writeProperties(); refreshProfile()
            }.show()
    }

    internal fun recommendedJavaMajor(minecraftVersion: String): Int? =
        JavaRuntimeSupport.recommendedMajor(minecraftVersion)

    internal fun javaMinimumNote(minecraftVersion: String): String =
        JavaRuntimeSupport.minimumRequirementText(minecraftVersion)

    internal fun javaRecommendationText(minecraftVersion: String): String {
        val recommended = recommendedJavaMajor(minecraftVersion)
            ?: return "Enter a Minecraft release such as 1.20.1 or 26.1 to see a Java recommendation."
        val availability = if (RuntimeInstaller.isDownloadableOn(this, recommended)) {
            "Java $recommended can be downloaded for this device."
        } else {
            JavaRuntimeSupport.unavailablePackageMessage(recommended, RuntimeInstaller.runtimeArch(this))
        }
        return "Recommended Java $recommended · " + javaMinimumNote(minecraftVersion) + ". " + availability
    }

    internal fun writeProperties() {
        File(serverDir, "eula.txt").writeText("eula=${eula}\n")
        fun prop(key: String, value: String) = "$key=$value\n"
        val properties = buildString {
            append(prop("server-port", port))
            append(prop("motd", serverName.replace("\\", "\\\\").replace("\n", " ")))
            append(prop("level-name", prefs.getString("levelName", "world") ?: "world"))
            append(prop("gamemode", prefs.getString("gamemode", "survival") ?: "survival"))
            append(prop("difficulty", prefs.getString("difficulty", "normal") ?: "normal"))
            append(prop("max-players", prefs.getString("maxPlayers", "20") ?: "20"))
            append(prop("view-distance", prefs.getString("viewDistance", "10") ?: "10"))
            append(prop("simulation-distance", prefs.getString("simulationDistance", "10") ?: "10"))
            append(prop("online-mode", prefs.getBoolean("onlineMode", true).toString()))
            append(prop("pvp", prefs.getBoolean("pvp", true).toString()))
            append(prop("enable-command-block", prefs.getBoolean("commandBlocks", false).toString()))
        }
        File(serverDir, "server.properties").writeText(properties)
    }

    internal fun installRuntime() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val deviceInfo = RuntimeInstaller.deviceInfo(this)
        val architecture = deviceInfo.architecture
        val majors = RuntimeInstaller.selectableMajors(this, javaMajor)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(8))
        }
        val architectureLabel = when (architecture) {
            "aarch64" -> "aarch64 · ARM64"
            "arm" -> "arm · 32-bit ARM"
            "x86_64" -> "x86_64 · 64-bit Intel/AMD"
            "x86" -> "x86 · 32-bit Intel"
            else -> architecture
        }
        val architectureCard = TextView(this).apply {
            text = "INSTALLED APP RUNTIME ABI\n$architectureLabel"
            textSize = 13f
            setTextColor(Color.WHITE)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(35, 27, 37))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.rgb(92, 47, 57))
            }
        }
        form.addView(architectureCard, LinearLayout.LayoutParams(-1, -2))
        form.addView(TextView(this).apply {
            text = "Android " + deviceInfo.androidRelease + " · API " + deviceInfo.androidApi +
                "\nSupported ABIs: " + deviceInfo.supportedAbis.joinToString()
            textSize = 11f
            setTextColor(Color.rgb(170, 180, 196))
            setPadding(dp(2), dp(8), dp(2), 0)
        })
        form.addView(TextView(this).apply {
            text = "Choose the Java version for this server profile. RustMC Host downloads the matching Android runtime for the detected CPU architecture and verifies its SHA-256 before extraction."
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(12), 0, dp(12))
        })
        val picker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                majors.map { major ->
                    when {
                        major == 22 -> "Java 22 · manual runtime"
                        !RuntimeInstaller.isDownloadableOn(this@MainActivity, major) -> "Java $major · no package for $architecture"
                        else -> "Java $major"
                    }
                }
            )
            setSelection(majors.indexOf(javaMajor).coerceAtLeast(0))
        }
        val runtimeStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.rgb(170, 180, 196))
            setPadding(dp(2), dp(12), dp(2), dp(8))
        }
        fun selectedMajor() = majors[picker.selectedItemPosition.coerceIn(0, majors.lastIndex)]
        fun refreshRuntimeStatus() {
            val major = selectedMajor()
            val java = RuntimeInstaller.runtimePath(this, major)
            val installed = java.isFile && java.canExecute()
            runtimeStatus.text = when {
                installed -> "● Runtime file exists and is executable\n${java.absolutePath}\nUse 'Select installed' to verify its Java version and startup."
                major == 22 -> "Manual only. Put an Android-compatible Java 22 runtime at:\n${java.parentFile?.parentFile?.absolutePath}"
                !RuntimeInstaller.isDownloadableOn(this, major) -> JavaRuntimeSupport.unavailablePackageMessage(major, architecture)
                else -> "Not installed. Select Install & select to download Java $major for $architecture."
            }
        }
        picker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: android.view.View?,
                position: Int,
                id: Long
            ) = refreshRuntimeStatus()
        }
        form.addView(TextView(this).apply {
            text = "JAVA VERSION"
            textSize = 10f
            setTextColor(Color.rgb(170, 180, 196))
            setPadding(dp(2), dp(12), 0, dp(4))
        })
        form.addView(picker, LinearLayout.LayoutParams(-1, -2))
        form.addView(runtimeStatus)
        form.addView(TextView(this).apply {
            text = "HostCraft packages: Java " + RuntimeInstaller.downloadableMajorsOn(architecture).joinToString(", ") +
                ". Java 22 is manual-only. Java 25 is not published for 32-bit x86."
            textSize = 11f
            setTextColor(Color.rgb(145, 155, 171))
            setPadding(dp(2), dp(6), dp(2), 0)
        })
        refreshRuntimeStatus()

        val dialog = AlertDialog.Builder(this)
            .setTitle("Java runtime manager")
            .setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton("Close", null)
            .setNeutralButton("Use installed", null)
            .setPositiveButton("Install & select", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val major = selectedMajor()
                val java = RuntimeInstaller.runtimePath(this, major)
                if (!java.isFile || !java.canExecute()) {
                    runtimeStatus.text = "Java $major is not installed. Install it first."
                    return@setOnClickListener
                }
                val useButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                useButton.isEnabled = false
                runtimeStatus.text = "Verifying Java $major executable and runtime version…"
                Thread {
                    try {
                        RuntimeInstaller.verifyInstalledRuntime(this, major) { message ->
                            runOnUiThread { runtimeStatus.text = message }
                        }
                        runOnUiThread {
                            javaMajor = major
                            prefs.edit().putInt("javaMajor", major).apply()
                            refreshProfile()
                            status.text = "● JAVA $major SELECTED"
                            runtimeStatus.text = "● Java $major passed verification and is selected for profile $activeProfileId."
                            useButton.isEnabled = true
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            runtimeStatus.text = "Java $major failed verification: ${e.message}"
                            console.text = runtimeStatus.text
                            useButton.isEnabled = true
                        }
                    }
                }.start()
            }
            val installButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            installButton.setOnClickListener {
                val major = selectedMajor()
                val existingRuntime = RuntimeInstaller.runtimePath(this, major)
                val canDownload = RuntimeInstaller.isDownloadableOn(this, major)
                val forceReinstall = existingRuntime.isFile && existingRuntime.canExecute() && canDownload
                if (existingRuntime.isFile && existingRuntime.canExecute() && !canDownload) {
                    runtimeStatus.text = JavaRuntimeSupport.unavailablePackageMessage(major, architecture) +
                        "\nThis runtime is manual-only and cannot be repaired from HostCraft downloads. Use 'Select installed' to validate it."
                    return@setOnClickListener
                }
                if (forceReinstall) {
                    AlertDialog.Builder(this)
                        .setTitle("Reinstall Java $major?")
                        .setMessage("This will replace the installed Java runtime for the detected ABI. Server worlds and settings are not changed.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Reinstall") { _, _ -> installRuntimeVersion(major, architecture, runtimeStatus, installButton, dialog) }
                        .show()
                    return@setOnClickListener
                }
                val java = RuntimeInstaller.runtimePath(this, major)
                if (!RuntimeInstaller.isDownloadableOn(this, major)) {
                    runtimeStatus.text = JavaRuntimeSupport.unavailablePackageMessage(major, architecture) +
                        "\n\nRuntime path: " + (java.parentFile?.parentFile?.absolutePath ?: "unavailable")
                    return@setOnClickListener
                }
                installRuntimeVersion(major, architecture, runtimeStatus, installButton, dialog)
            }
        }
        dialog.show()
    }

    internal fun installRuntimeVersion(
        major: Int,
        architecture: String,
        runtimeStatus: TextView,
        installButton: Button,
        dialog: AlertDialog
    ) {
        installButton.isEnabled = false
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = false
        runtimeStatus.text = "Downloading and installing Java $major ($architecture)…"
        status.text = "● INSTALLING JAVA $major"
        Thread {
            try {
                RuntimeInstaller.install(this, major) { message ->
                    runOnUiThread {
                        console.text = message
                        runtimeStatus.text = message
                    }
                }
                runOnUiThread {
                    javaMajor = major
                    prefs.edit().putInt("javaMajor", major).apply()
                    refreshProfile()
                    status.text = "● JAVA $major READY"
                    runtimeStatus.text = "● Java $major ($architecture) installed and selected for this profile.\n${RuntimeInstaller.runtimePath(this, major).absolutePath}"
                    installButton.isEnabled = true
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "● RUNTIME INSTALL FAILED"
                    runtimeStatus.text = "Install failed: ${e.message}"
                    console.text = "Runtime error: ${e.message}"
                    installButton.isEnabled = true
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                }
            }
        }.start()
    }

    internal fun startServer() {
        val selectedSoftware = prefs.getString("software", "CUSTOM") ?: "CUSTOM"
        val forgeId = prefs.getString("forgeId", "") ?: ""
        val forgeArgs = File(serverDir, "libraries/net/minecraftforge/forge/$forgeId/unix_args.txt")
        if (selectedSoftware == "FORGE") {
            if (forgeId.isBlank() || !forgeArgs.isFile) { console.text = "Forge server installation is incomplete. Reinstall Forge."; return }
        } else if (!jar.exists()) { console.text = "Download server software or import a server JAR first."; return }
        val requiredJava = recommendedJavaMajor(version)
        if (requiredJava != null && javaMajor < requiredJava) {
            console.text = "Minecraft $version requires Java $requiredJava or newer. This profile is set to Java $javaMajor. Open Java runtimes and install/select Java $requiredJava before starting."
            return
        }
        if (requiredJava != null && javaMajor == requiredJava &&
            !RuntimeInstaller.isDownloadableOn(this, requiredJava) &&
            !RuntimeInstaller.runtimePath(this, requiredJava).let { it.isFile && it.canExecute() }) {
            console.text = JavaRuntimeSupport.unavailablePackageMessage(requiredJava, RuntimeInstaller.runtimeArch(this))
            return
        }
        val selectedJavaFile = RuntimeInstaller.runtimePath(this, javaMajor)
        if (!selectedJavaFile.isFile || !selectedJavaFile.canExecute()) {
            console.text = if (!RuntimeInstaller.isDownloadableOn(this, javaMajor)) {
                JavaRuntimeSupport.unavailablePackageMessage(javaMajor, RuntimeInstaller.runtimeArch(this))
            } else {
                "Java $javaMajor runtime is missing or not executable. Open Java runtimes and install or repair it first."
            }
            return
        }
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
        val text = if (file.exists()) file.readText().takeLast(50000) else "No server.log yet."
        if (console.text.toString() != text) {
            console.text = text
            console.post {
                val parent = console.parent
                if (parent is ScrollView) parent.fullScroll(android.view.View.FOCUS_DOWN)
            }
        }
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