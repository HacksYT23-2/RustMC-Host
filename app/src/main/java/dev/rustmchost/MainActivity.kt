package dev.rustmchost

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.graphics.Color
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private var previewRunning = false
    private lateinit var serverName: TextView
    private lateinit var serverInfo: TextView
    private lateinit var status: TextView
    private lateinit var log: TextView
    private var importedJar: Uri? = null

    private val prefs by lazy { getSharedPreferences("rustmc_profile", MODE_PRIVATE) }
    private var name = "My Server"
    private var version = "1.20.1"
    private var loader = "Vanilla"
    private var port = "25565"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        name = prefs.getString("name", name) ?: name
        version = prefs.getString("version", version) ?: version
        loader = prefs.getString("loader", loader) ?: loader
        port = prefs.getString("port", port) ?: port
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(Color.rgb(16, 20, 28))
        }
        fun label(s: String, size: Float, color: Int = Color.WHITE) =
            TextView(this).apply { text = s; textSize = size; setTextColor(color) }

        root.addView(label("RustMC Host", 28f))
        root.addView(label("Android server manager • Early preview", 14f, Color.LTGRAY))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
            setBackgroundColor(Color.rgb(31, 39, 52))
        }
        serverName = label(name, 22f)
        serverInfo = label("", 15f, Color.LTGRAY)
        panel.addView(serverName)
        panel.addView(serverInfo)
        panel.addView(label("Local port: $port", 14f, Color.LTGRAY))
        status = label("● STOPPED", 16f, Color.rgb(255, 110, 110))
        panel.addView(status)
        panel.addView(Button(this).apply {
            text = "Start server (preview only)"
            setOnClickListener {
                previewRunning = !previewRunning
                status.text = if (previewRunning) "● PREVIEW ACTIVE (no MC process)" else "● STOPPED"
                status.setTextColor(if (previewRunning) Color.rgb(100, 230, 150) else Color.rgb(255, 110, 110))
                text = if (previewRunning) "Stop preview" else "Start server (preview only)"
                appendLog(if (previewRunning) "Preview state toggled on. Minecraft is not running." else "Preview state toggled off.")
            }
        })
        panel.addView(Button(this).apply {
            text = "Edit server profile"
            setOnClickListener { editProfile() }
        })
        panel.addView(Button(this).apply {
            text = "Import server JAR"
            setOnClickListener { chooseJar() }
        })
        root.addView(panel)
        root.addView(label("Activity log", 20f))
        log = label("App initialized. Server profiles save locally. Runtime integration is not yet included.", 13f, Color.LTGRAY)
        root.addView(ScrollView(this).apply { addView(log) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        refreshProfile()
        setContentView(root)
    }

    private fun editProfile() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 0)
        }
        fun field(hint: String, value: String): EditText = EditText(this).apply {
            this.hint = hint
            setText(value)
            setSingleLine(true)
        }
        val nameInput = field("Server name", name)
        val versionInput = field("Minecraft version (e.g. 1.20.1)", version)
        val loaderInput = field("Loader (Vanilla/Fabric/Forge/NeoForge/Paper)", loader)
        val portInput = field("Port 1-65535", port)
        form.addView(nameInput); form.addView(versionInput); form.addView(loaderInput); form.addView(portInput)
        AlertDialog.Builder(this).setTitle("Server profile").setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val p = portInput.text.toString().toIntOrNull()
                if (nameInput.text.isBlank() || versionInput.text.isBlank() || p == null || p !in 1..65535) {
                    appendLog("Profile rejected: enter a name, version and valid port.")
                    return@setPositiveButton
                }
                name = nameInput.text.toString().trim()
                version = versionInput.text.toString().trim()
                loader = loaderInput.text.toString().trim().ifBlank { "Vanilla" }
                port = p.toString()
                prefs.edit().putString("name", name).putString("version", version)
                    .putString("loader", loader).putString("port", port).apply()
                refreshProfile()
                appendLog("Saved profile: $name / MC $version / $loader / port $port")
            }.show()
    }

    private fun chooseJar() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/java-archive"
        }
        startActivityForResult(intent, 42)
    }

    @Deprecated("Legacy result callback retained for minSdk compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42 && resultCode == RESULT_OK && data?.data != null) {
            importedJar = data.data
            try { contentResolver.takePersistableUriPermission(importedJar!!, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            catch (_: Exception) { }
            appendLog("Selected server JAR: $importedJar. Import is registered; launching it requires a JVM runtime.")
        }
    }

    private fun refreshProfile() {
        serverName.text = name
        serverInfo.text = "Minecraft $version  |  Loader: $loader"
    }

    private fun appendLog(message: String) {
        log.text = log.text.toString() + "\n• " + message
    }
}
