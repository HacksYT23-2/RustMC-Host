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

class MainActivity : Activity() {
    private lateinit var info: TextView
    private lateinit var status: TextView
    private lateinit var console: TextView
    private lateinit var metrics: TextView
    private lateinit var commandInput: EditText
    private var heap = "2G"
    private var port = "25565"
    private var serverName = "RustMC Server"
    private var version = "1.21.4"
    private var javaMajor = 21
    private var eula = false
    private var activeProfileId = "default"
    private val profileRegistry by lazy { getSharedPreferences("server_profiles", MODE_PRIVATE) }
    private val prefs get() = getSharedPreferences("profile_$activeProfileId", MODE_PRIVATE)
    // Each profile owns a separate JAR, world, properties, and console log.
    private val serverDir get() = File(filesDir, "servers/$activeProfileId").apply { mkdirs() }
    private val jar get() = File(serverDir, "server.jar")
    private val handler = Handler(Looper.getMainLooper())
    private var watching = false
    private var baseline = 0
    private val poller = object : Runnable {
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(20, 20, 20, 20)
            setBackgroundColor(Color.rgb(12, 16, 25))
        }
        val scrollRoot = ScrollView(this).apply { isFillViewport = true }
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 4, 4, 4) }
        fun label(s: String, size: Float, color: Int = Color.WHITE) =
            TextView(this).apply { text = s; textSize = size; setTextColor(color) }
        fun section(s: String) = label(s, 13f, Color.rgb(125, 175, 255))
        fun actionButton(title: String, accent: Int = Color.rgb(35, 48, 70), onClick: () -> Unit) =
            Button(this).apply {
                text = title
                setTextColor(Color.WHITE)
                setBackgroundTintList(android.content.res.ColorStateList.valueOf(accent))
                setOnClickListener { onClick() }
                isAllCaps = false
            }
        page.addView(label("RUSTMC HOST", 28f))
        page.addView(label("Minecraft Java server manager", 14f, Color.LTGRAY))
        page.addView(section("SERVER PROFILE"))
        info = label("", 15f, Color.LTGRAY); page.addView(info)
        status = label("● STOPPED", 18f, Color.rgb(255, 190, 90)); page.addView(status)
        page.addView(actionButton("🗂  Manage server profiles") { manageProfiles() })
        page.addView(actionButton("📁  Server files location") { showServerFiles() })
        page.addView(actionButton("⬇  Download server software") { downloadServerSoftware() })
        page.addView(actionButton("📦  Import server JAR") { importJar() })
        page.addView(actionButton("☕  Install selected Java runtime") { installRuntime() })
        page.addView(actionButton("⚙️  Server settings") { settings() })
        page.addView(actionButton("▶  Start server", Color.rgb(25, 115, 75)) { startServer() })
        page.addView(actionButton("■  Stop server", Color.rgb(130, 45, 50)) { stopServer() })
        page.addView(actionButton("↻  Refresh console log") { refreshLog() })
        page.addView(section("LIVE SERVER MONITOR"))
        metrics = label("Players: -- | TPS: waiting for server output", 14f, Color.rgb(125, 210, 170))
        page.addView(metrics)
        page.addView(section("LIVE CONSOLE"))
        console = label("No server output yet. Download/import server software and install Java to begin.", 13f, Color.LTGRAY)
        console.setTextIsSelectable(true)
        page.addView(ScrollView(this).apply { addView(console) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        commandInput = EditText(this).apply { hint = "Enter server command (e.g. say Hello)"; setSingleLine(true) }
        page.addView(commandInput)
        page.addView(actionButton("Send console command") { sendServerCommand() })
        scrollRoot.addView(page)
        root.addView(scrollRoot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(24 + insets.systemWindowInsetLeft, 24 + insets.systemWindowInsetTop,
                24 + insets.systemWindowInsetRight, 24 + insets.systemWindowInsetBottom)
            insets
        }
        refreshProfile(); setContentView(root)
    }

    private fun startWatching() {
        baseline = File(serverDir, "server.log").let { if (it.exists()) it.readText().length else 0 }
        handler.removeCallbacks(poller); watching = true; handler.postDelayed(poller, 2000)
    }

    override fun onPause() { super.onPause(); handler.removeCallbacks(poller) }
    override fun onResume() { super.onResume(); if (watching) handler.postDelayed(poller, 500) }

    private fun manageProfiles() {
        val ids = profileRegistry.getStringSet("ids", setOf("default"))?.toList()?.sorted() ?: listOf("default")
        AlertDialog.Builder(this).setTitle("Select server profile")
            .setItems(ids.toTypedArray()) { _, which ->
                activeProfileId = ids[which]
                profileRegistry.edit().putString("active", activeProfileId).apply()
                recreate()
            }
            .setPositiveButton("Create profile") { _, _ -> createProfile() }
            .setNegativeButton("Close", null).show()
    }

    private fun createProfile() {
        val input = EditText(this).apply { hint = "Profile name (e.g. survival)" }
        AlertDialog.Builder(this).setTitle("New server profile").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Create") { _, _ ->
                val id = input.text.toString().trim().lowercase()
                    .replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(32)
                if (id.isBlank()) { console.text = "Enter a valid profile name."; return@setPositiveButton }
                val ids = profileRegistry.getStringSet("ids", setOf("default"))?.toMutableSet() ?: mutableSetOf("default")
                if (ids.contains(id)) { console.text = "That profile already exists."; return@setPositiveButton }
                ids.add(id)
                profileRegistry.edit().putStringSet("ids", ids).putString("active", id).apply()
                activeProfileId = id
                recreate()
            }.show()
    }

    private fun showServerFiles() {
        AlertDialog.Builder(this)
            .setTitle("Server directory")
            .setMessage("RustMC Host stores the active server here:\n\n${serverDir.absolutePath}\n\nThe JAR, EULA, server.properties, world, and logs are kept in this folder. The EULA file is created automatically when you save settings.")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun downloadServerSoftware() {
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
        form.addView(TextView(this).apply { text = "Server software"; setTextColor(Color.WHITE) })
        form.addView(picker); form.addView(mcVersion); form.addView(forgeBuild)
        AlertDialog.Builder(this).setTitle("Download server software").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Install") { _, _ ->
                val type = kinds[picker.selectedItemPosition].uppercase()
                val gameVersion = mcVersion.text.toString().trim()
                if (gameVersion.isBlank()) { console.text = "Enter a Minecraft version."; return@setPositiveButton }
                val javaPath = RuntimeInstaller.runtimePath(this, javaMajor)
                if (type == "FORGE" && !javaPath.exists()) {
                    console.text = "Install Java $javaMajor first. Forge installation runs its installer using this runtime."
                    return@setPositiveButton
                }
                status.text = "● INSTALLING $type"
                console.text = "Preparing $type $gameVersion…"
                Thread {
                    try {
                        val result = ServerSoftwareInstaller.install(
                            this, type, gameVersion, forgeBuild.text.toString().trim(),
                            serverDir, if (type == "FORGE") javaPath else null
                        ) { message -> runOnUiThread { console.text = message } }
                        runOnUiThread {
                            version = result.minecraftVersion
                            prefs.edit().putString("software", result.software)
                                .putString("forgeId", result.forgeId ?: "").putString("version", version).apply()
                            writeProperties()
                            status.text = "● $type INSTALLED"
                            refreshProfile()
                            console.text = "$type $version installed in ${serverDir.absolutePath}"
                        }
                    } catch (e: Exception) {
                        runOnUiThread { status.text = "● DOWNLOAD FAILED"; console.text = "Server software error: ${e.message}" }
                    }
                }.start()
            }.show()
    }

    private fun importJar() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
        }, 10)
    }

    @Deprecated("Document picker result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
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

    private fun settings() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
        fun field(h: String, v: String) = EditText(this).apply { hint = h; setText(v); setSingleLine(true) }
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
        val javaPicker = spinner(RuntimeInstaller.supportedMajors.map { "Java $it" }, "Java $javaMajor")
        val gamemode = spinner(listOf("survival", "creative", "adventure", "spectator"), prefs.getString("gamemode", "survival") ?: "survival")
        val difficulty = spinner(listOf("peaceful", "easy", "normal", "hard"), prefs.getString("difficulty", "normal") ?: "normal")
        val maxPlayers = field("Max players", prefs.getString("maxPlayers", "20") ?: "20")
        val viewDistance = field("View distance (2-32)", prefs.getString("viewDistance", "10") ?: "10")
        val simulationDistance = field("Simulation distance (2-32)", prefs.getString("simulationDistance", "10") ?: "10")
        val onlineMode = CheckBox(this).apply { text = "Online mode (authentication)"; isChecked = prefs.getBoolean("onlineMode", true) }
        val pvp = CheckBox(this).apply { text = "Enable PvP"; isChecked = prefs.getBoolean("pvp", true) }
        val commandBlocks = CheckBox(this).apply { text = "Enable command blocks"; isChecked = prefs.getBoolean("commandBlocks", false) }
        val agree = CheckBox(this).apply { text = "I accept the server EULA"; isChecked = eula }
        fun heading(text: String) { form.addView(TextView(this).apply { this.text = text; textSize = 16f; setTextColor(Color.rgb(125, 175, 255)); setPadding(0, 12, 0, 4) }) }
        heading("Server profile")
        listOf(n, ver, p).forEach { form.addView(it) }
        heading("Java / JVM memory")
        form.addView(TextView(this).apply { text = "Java runtime (8/17/21/22/25)"; setTextColor(Color.WHITE) }); form.addView(javaPicker)
        listOf(xms, xmx, javaOptions).forEach { form.addView(it) }
        form.addView(TextView(this).apply { text = "Extra flags are passed as individual arguments. Do not include -Xms or -Xmx here."; setTextColor(Color.LTGRAY); textSize = 12f })
        heading("Minecraft server settings")
        form.addView(TextView(this).apply { text = "Default game mode"; setTextColor(Color.WHITE) }); form.addView(gamemode)
        form.addView(TextView(this).apply { text = "Difficulty"; setTextColor(Color.WHITE) }); form.addView(difficulty)
        listOf(maxPlayers, viewDistance, simulationDistance).forEach { form.addView(it) }
        listOf(onlineMode, pvp, commandBlocks, agree).forEach { form.addView(it) }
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
                javaMajor = RuntimeInstaller.supportedMajors[javaPicker.selectedItemPosition]
                port = pv.toString(); heap = xmx.text.toString().trim().uppercase(); eula = agree.isChecked
                prefs.edit().putString("name", serverName).putString("version", version).putString("port", port)
                    .putString("heap", heap).putString("xms", xms.text.toString().trim().uppercase())
                    .putString("jvmFlags", flags).putInt("javaMajor", javaMajor).putBoolean("eula", eula)
                    .putString("gamemode", gamemode.selectedItem.toString()).putString("difficulty", difficulty.selectedItem.toString())
                    .putString("maxPlayers", players.toString()).putString("viewDistance", vd.toString())
                    .putString("simulationDistance", sd.toString()).putBoolean("onlineMode", onlineMode.isChecked)
                    .putBoolean("pvp", pvp.isChecked).putBoolean("commandBlocks", commandBlocks.isChecked).apply()
                writeProperties(); refreshProfile()
            }.show()
    }

    private fun writeProperties() {
        File(serverDir, "eula.txt").writeText("eula=${eula}\n")
        fun prop(key: String, value: String) = "$key=$value\n"
        val properties = buildString {
            append(prop("server-port", port))
            append(prop("motd", serverName.replace("\\", "\\\\").replace("\n", " ")))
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

    private fun installRuntime() {
        status.text = "● INSTALLING JAVA $javaMajor"
        Thread {
            try {
                RuntimeInstaller.install(this, javaMajor) { message -> runOnUiThread { console.text = message } }
                runOnUiThread { status.text = "● JAVA $javaMajor READY" }
            } catch (e: Exception) {
                runOnUiThread { status.text = "● RUNTIME INSTALL FAILED"; console.text = "Runtime error: " + e.message }
            }
        }.start()
    }

    private fun startServer() {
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
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            status.text = "● STARTING (check console)"; startWatching()
            console.text = "Server service started. Refresh console after startup."
        } catch (e: Exception) { console.text = "Service launch failed: " + e.message }
    }

    private fun stopServer() {
        startService(Intent(this, MinecraftServerService::class.java).setAction("stop"))
        status.text = "● STOP REQUESTED"; startWatching()
    }

    private fun sendServerCommand() {
        val command = commandInput.text.toString().trim()
        if (command.isBlank()) return
        val intent = Intent(this, MinecraftServerService::class.java)
            .setAction("command").putExtra("command", command)
        startService(intent)
        commandInput.text.clear()
    }

    private fun updateMetrics(logText: String) {
        val playerRegex = Regex("""There are (\\d+) of a max of (\\d+) players online""")
        val playerMatch = playerRegex.findAll(logText).lastOrNull()
        val players = playerMatch?.let { "${it.groupValues[1]}/${it.groupValues[2]}" } ?: "--"
        val tpsRegex = Regex("""TPS from last 1m, 5m, 15m:\\s*([0-9.]+),\\s*([0-9.]+),\\s*([0-9.]+)""")
        val tpsMatch = tpsRegex.findAll(logText).lastOrNull()
        val tps = tpsMatch?.let { "${it.groupValues[1]} / ${it.groupValues[2]} / ${it.groupValues[3]}" }
            ?: if (prefs.getString("software", "CUSTOM") in listOf("PAPER", "PURPUR")) "waiting for /tps" else "not provided by this server"
        metrics.text = "Players: $players | TPS 1m/5m/15m: $tps"
    }

    private fun refreshLog() {
        val file = File(serverDir, "server.log")
        console.text = if (file.exists()) file.readText().takeLast(18000) else "No server.log yet."
    }

    private fun refreshProfile() {
        val software = prefs.getString("software", "CUSTOM") ?: "CUSTOM"
        val ready = if (software == "FORGE") {
            val forgeId = prefs.getString("forgeId", "") ?: ""
            File(serverDir, "libraries/net/minecraftforge/forge/$forgeId/unix_args.txt").isFile
        } else jar.exists()
        info.text = "$activeProfileId | $serverName | MC $version | $software | Java $javaMajor | Port $port | Heap $heap | Files: " + if (ready) "ready" else "missing"
    }
}
