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
    private var heap = "2G"
    private var port = "25565"
    private var serverName = "RustMC Server"
    private var version = "1.21.4"
    private var javaMajor = 21
    private var eula = false
    // Keep the imported server JAR and all its world/config/log files together.
    // Current single-server profile lives at files/servers/default/.
    private val serverDir by lazy { File(filesDir, "servers/default").apply { mkdirs() } }
    private val jar by lazy { File(serverDir, "server.jar") }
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
    private val prefs by lazy { getSharedPreferences("profile", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        page.addView(actionButton("📁  Server files location") { showServerFiles() })
        page.addView(actionButton("📦  Import server JAR") { importJar() })
        page.addView(actionButton("☕  Install selected Java runtime") { installRuntime() })
        page.addView(actionButton("⚙️  Server settings") { settings() })
        page.addView(actionButton("▶  Start server", Color.rgb(25, 115, 75)) { startServer() })
        page.addView(actionButton("■  Stop server", Color.rgb(130, 45, 50)) { stopServer() })
        page.addView(actionButton("↻  Refresh console log") { refreshLog() })
        page.addView(section("LIVE CONSOLE"))
        console = label("No server output yet. Import a server JAR and install Java to begin.", 13f, Color.LTGRAY)
        console.setTextIsSelectable(true)
        page.addView(ScrollView(this).apply { addView(console) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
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

    private fun showServerFiles() {
        AlertDialog.Builder(this)
            .setTitle("Server directory")
            .setMessage("RustMC Host stores the active server here:\n\n${serverDir.absolutePath}\n\nThe JAR, EULA, server.properties, world, and logs are kept in this folder. The EULA file is created automatically when you save settings.")
            .setPositiveButton("OK", null)
            .show()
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
            status.text = "● JAR IMPORTED"
            console.text = "Imported server.jar to app-private storage: " + serverDir.absolutePath
        } catch (e: Exception) { console.text = "Import failed: " + e.message }
    }

    private fun settings() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
        fun field(h: String, v: String) = EditText(this).apply { hint = h; setText(v); setSingleLine(true) }
        val n = field("Server name", serverName); val ver = field("Minecraft version", version)
        val p = field("Port 1-65535", port); val m = field("Java heap (e.g. 1G, 2G)", heap)
        val javaPicker = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, RuntimeInstaller.supportedMajors.map { "Java $it" }); setSelection(RuntimeInstaller.supportedMajors.indexOf(javaMajor).coerceAtLeast(0)) }
        val agree = CheckBox(this).apply { text = "I accept the server EULA"; isChecked = eula }
        listOf(n, ver, p, m).forEach { form.addView(it) }; form.addView(TextView(this).apply { text = "Java runtime"; setTextColor(Color.WHITE) }); form.addView(javaPicker); form.addView(agree)
        AlertDialog.Builder(this).setTitle("Server settings").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
                val pv = p.text.toString().toIntOrNull(); val hv = m.text.toString().trim()
                if (n.text.isBlank() || ver.text.isBlank() || pv == null || pv !in 1..65535 ||
                    !hv.matches(Regex("[1-9][0-9]*[MG]"))) {
                    console.text = "Invalid settings: valid port and heap like 2G required"; return@setPositiveButton
                }
                serverName = n.text.toString().trim(); version = ver.text.toString().trim()
                javaMajor = RuntimeInstaller.supportedMajors[javaPicker.selectedItemPosition]
                port = pv.toString(); heap = hv; eula = agree.isChecked
                prefs.edit().putString("name", serverName).putString("version", version)
                    .putString("port", port).putString("heap", heap).putInt("javaMajor", javaMajor).putBoolean("eula", eula).apply()
                writeProperties(); refreshProfile()
            }.show()
    }

    private fun writeProperties() {
        File(serverDir, "eula.txt").writeText("eula=${eula}\n")
        File(serverDir, "server.properties").writeText("server-port=$port\nmotd=$serverName\n")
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
        if (!jar.exists()) { console.text = "Import server.jar first."; return }
        if (!RuntimeInstaller.runtimePath(this, javaMajor).exists()) { console.text = "Install Java $javaMajor runtime first. Java 22 may need a manually supplied runtime."; return }
        if (!eula) { console.text = "Accept the EULA in settings first."; return }
        writeProperties()
        val intent = Intent(this, MinecraftServerService::class.java).putExtra("heap", heap).putExtra("javaMajor", javaMajor)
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

    private fun refreshLog() {
        val file = File(serverDir, "server.log")
        console.text = if (file.exists()) file.readText().takeLast(18000) else "No server.log yet."
    }

    private fun refreshProfile() {
        info.text = "$serverName | MC $version | Java $javaMajor | Port $port | Heap $heap | JAR: " + if (jar.exists()) "ready" else "missing"
    }
}
