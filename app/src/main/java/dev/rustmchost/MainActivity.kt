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
    private var versionPickerDialog: AlertDialog? = null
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

        page.addView(section("Server controls"))
        val profileRow = row()
        addPair(profileRow,
            actionButton("Profiles") { manageProfiles() },
            actionButton("Server files") { showServerFiles() })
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
        }
        page.addView(commandInput, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) })
        page.addView(actionButton("Send command", accent) { sendServerCommand() },
            LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
        page.addView(actionButton("Refresh console", surfaceRaised) { refreshLog() },
            LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })

        scrollRoot.addView(page)
        root.addView(scrollRoot, LinearLayout.LayoutParams(-1, 0, 1f))
        root.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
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
        val input = EditText(this).apply {
            hint = "Profile name (e.g. survival)"
            val density = resources.displayMetrics.density
            setPadding((16 * density).toInt(), (13 * density).toInt(), (16 * density).toInt(), (13 * density).toInt())
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(127, 139, 157))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(31, 38, 52))
                cornerRadius = 16 * density
                setStroke((1 * density).toInt(), Color.rgb(48, 58, 75))
            }
        }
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

    private fun browseMinecraftVersions(software: String, target: EditText) {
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
                        version = selected.ifBlank { version }
                        // Keep the selected version label in the current download form.
                        (list.parent as? android.view.View)?.clearFocus()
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
                        .setMessage("Unable to reach the $software version catalog. Check your internet connection and try again.\\n\\n${e.message}")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }.start()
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
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val architecture = RuntimeInstaller.runtimeArch(this)
        val majors = RuntimeInstaller.supportedMajors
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
            text = "DEVICE RUNTIME ARCHITECTURE\n$architectureLabel"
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
            text = "Choose the Java version for this server profile. RustMC Host downloads the matching Android runtime for the detected CPU architecture."
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(12), 0, dp(12))
        })
        val picker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                majors.map { major -> if (major == 22) "Java 22 · manual runtime" else "Java $major" }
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
                installed -> "● Installed and executable\n${java.absolutePath}"
                major == 22 -> "Manual only. Put an Android-compatible Java 22 runtime at:\n${java.parentFile?.parentFile?.absolutePath}"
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
            text = "Java 22 is available for manually supplied Android-compatible runtimes. Downloadable versions are Java 8, 17, 21 and 25."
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
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val major = selectedMajor()
                val java = RuntimeInstaller.runtimePath(this, major)
                if (!java.isFile || !java.canExecute()) {
                    runtimeStatus.text = "Java $major is not installed. Install it first."
                    return@setOnClickListener
                }
                javaMajor = major
                prefs.edit().putInt("javaMajor", major).apply()
                refreshProfile()
                status.text = "● JAVA $major SELECTED"
                runtimeStatus.text = "● Java $major is now selected for profile $activeProfileId."
            }
            val installButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            installButton.setOnClickListener {
                val major = selectedMajor()
                val java = RuntimeInstaller.runtimePath(this, major)
                if (major == 22) {
                    runtimeStatus.text = "Java 22 is manual-only. Import an Android-compatible runtime to:\n${java.parentFile?.parentFile?.absolutePath}"
                    return@setOnClickListener
                }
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
        }
        dialog.show()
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
        val playerRegex = Regex("""There are (\d+) of a max of (\d+) players online""")
        val playerMatch = playerRegex.findAll(logText).lastOrNull()
        val players = playerMatch?.let { "${it.groupValues[1]}/${it.groupValues[2]}" } ?: "--"
        val tpsRegex = Regex("""TPS from last 1m, 5m, 15m:\s*([0-9.]+),\s*([0-9.]+),\s*([0-9.]+)""")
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
