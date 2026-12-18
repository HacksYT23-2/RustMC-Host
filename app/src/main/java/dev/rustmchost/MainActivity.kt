package dev.rustmchost

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.graphics.Color
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedReader
import java.io.InputStreamReader

class MainActivity : Activity() {
    private lateinit var serverName: TextView
    private lateinit var serverInfo: TextView
    private lateinit var status: TextView
    private lateinit var log: TextView
    private var serverTree: Uri? = null
    private var jarName = "server.jar"
    private var memory = "2G"
    private var port = "25565"
    private var name = "My Server"
    private var version = "1.20.1"
    private var loader = "Vanilla"
    private var eulaAccepted = false
    private val sharedPath = "/storage/emulated/0/Download/RustMCHost"
    private val prefs by lazy { getSharedPreferences("rustmc_profile", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        name = prefs.getString("name", name) ?: name
        version = prefs.getString("version", version) ?: version
        loader = prefs.getString("loader", loader) ?: loader
        port = prefs.getString("port", port) ?: port
        memory = prefs.getString("memory", memory) ?: memory
        serverTree = prefs.getString("tree", null)?.let(Uri::parse)
        eulaAccepted = prefs.getBoolean("eula", false)
        jarName = prefs.getString("jar", jarName) ?: jarName

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(Color.rgb(16, 20, 28))
        }
        fun label(s: String, size: Float, color: Int = Color.WHITE) =
            TextView(this).apply { text = s; textSize = size; setTextColor(color) }
        root.addView(label("RustMC Host", 28f))
        root.addView(label("Android Minecraft server manager", 14f, Color.LTGRAY))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
            setBackgroundColor(Color.rgb(31, 39, 52))
        }
        serverName = label(name, 22f)
        serverInfo = label("", 15f, Color.LTGRAY)
        status = label("● CONFIGURATION NEEDED", 16f, Color.rgb(255, 190, 90))
        panel.addView(serverName); panel.addView(serverInfo); panel.addView(status)
        panel.addView(label("Files expected in " + sharedPath, 12f, Color.LTGRAY))
        panel.addView(Button(this).apply { text = "Choose Downloads/RustMCHost folder"; setOnClickListener { chooseFolder() } })
        panel.addView(Button(this).apply { text = "Import server JAR"; setOnClickListener { chooseJar() } })
        panel.addView(Button(this).apply { text = "Server settings (memory, port, EULA)"; setOnClickListener { editProfile() } })
        panel.addView(Button(this).apply { text = "Start Minecraft server"; setOnClickListener { startServer() } })
        panel.addView(Button(this).apply { text = "Stop Minecraft server"; setOnClickListener { stopServer() } })
        panel.addView(Button(this).apply { text = "Refresh status and read log"; setOnClickListener { refreshLog() } })
        panel.addView(Button(this).apply { text = "Termux setup instructions"; setOnClickListener { showTermuxHelp() } })
        root.addView(panel)
        root.addView(label("Server console / activity log", 20f))
        log = label("Ready. Select shared storage, import a server JAR, and install Termux + OpenJDK to run it.", 13f, Color.LTGRAY)
        root.addView(ScrollView(this).apply { addView(log) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        refreshProfile()
        setContentView(root)
    }

    private fun chooseFolder() { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 43) }
    private fun chooseJar() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/java-archive"
        }, 42)
    }

    @Deprecated("Legacy result callback retained for minSdk compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        if (requestCode == 43) {
            serverTree = uri
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Exception) {}
            prefs.edit().putString("tree", uri.toString()).apply()
            appendLog("Folder permission saved. Choose the actual Download/RustMCHost folder.")
            return
        }
        if (requestCode == 42) {
            val tree = getServerDirectory()
            if (tree == null) { appendLog("Choose the shared folder first."); return }
            val target = tree.findFile("server.jar") ?: tree.createFile("application/java-archive", "server.jar")
            if (target == null) { appendLog("Could not create server.jar in selected folder."); return }
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    contentResolver.openOutputStream(target.uri, "wt")?.use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("Selected file could not be opened")
                jarName = target.name ?: "server.jar"
                prefs.edit().putString("jar", jarName).apply()
                writeServerFiles(tree)
                appendLog("Imported server JAR as " + jarName + ". Check Java/server compatibility before starting.")
                refreshProfile()
            } catch (e: Exception) { appendLog("JAR import failed: " + e.message) }
        }
    }

    private fun getServerDirectory(): DocumentFile? = serverTree?.let { DocumentFile.fromTreeUri(this, it) }

    private fun editProfile() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 0) }
        fun field(hint: String, value: String) = EditText(this).apply { this.hint = hint; setText(value); setSingleLine(true) }
        val nameInput = field("Server name", name)
        val versionInput = field("Minecraft version", version)
        val loaderInput = field("Loader / server type", loader)
        val portInput = field("Port 1-65535", port)
        val memoryInput = field("Heap memory e.g. 1G, 2G, 4G", memory)
        val eula = CheckBox(this).apply { text = "I agree to the Minecraft EULA"; isChecked = eulaAccepted }
        listOf(nameInput, versionInput, loaderInput, portInput, memoryInput).forEach { form.addView(it) }
        form.addView(eula)
        AlertDialog.Builder(this).setTitle("Server configuration").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
                val p = portInput.text.toString().toIntOrNull()
                val m = memoryInput.text.toString().trim()
                if (nameInput.text.isBlank() || versionInput.text.isBlank() || p == null || p !in 1..65535 ||
                    !m.matches(Regex("[1-9][0-9]*[MG]"))) {
                    appendLog("Invalid settings. Port must be 1-65535 and memory like 1G or 2G."); return@setPositiveButton
                }
                name = nameInput.text.toString().trim()
                version = versionInput.text.toString().trim()
                loader = loaderInput.text.toString().trim().ifBlank { "Vanilla" }
                port = p.toString(); memory = m; eulaAccepted = eula.isChecked
                prefs.edit().putString("name", name).putString("version", version).putString("loader", loader)
                    .putString("port", port).putString("memory", memory).putBoolean("eula", eulaAccepted).apply()
                getServerDirectory()?.let { writeServerFiles(it) }
                refreshProfile()
                appendLog("Saved configuration. EULA accepted: " + eulaAccepted)
            }.show()
    }

    private fun writeServerFiles(tree: DocumentFile) {
        if (eulaAccepted) writeText(tree, "eula.txt", "eula=true\n")
        writeText(tree, "server.properties", "server-port=" + port + "\nmotd=" + name + "\n")
        writeText(tree, "start-server.sh", "#!/data/data/com.termux/files/usr/bin/bash\ncd '" + sharedPath + "' || exit 1\n"
            + "if [ ! -f server.jar ]; then echo 'server.jar missing' >> server.log; exit 2; fi\n"
            + "nohup java -Xms512M -Xmx" + memory + " -jar server.jar nogui >> server.log 2>&1 &\necho $! > server.pid\n")
        writeText(tree, "stop-server.sh", "#!/data/data/com.termux/files/usr/bin/bash\ncd '" + sharedPath + "' || exit 1\n"
            + "if [ -f server.pid ]; then kill $(cat server.pid) 2>/dev/null || true; rm -f server.pid; echo 'Stop requested' >> server.log; else echo 'No PID file' >> server.log; fi\n")
    }

    private fun writeText(tree: DocumentFile, filename: String, value: String) {
        val file = tree.findFile(filename) ?: tree.createFile("text/plain", filename) ?: return
        contentResolver.openOutputStream(file.uri, "wt")?.bufferedWriter()?.use { it.write(value) }
    }

    private fun startServer() {
        if (!eulaAccepted) { appendLog("Start blocked: accept the EULA in Server settings first."); return }
        val tree = getServerDirectory()
        if (tree?.findFile("server.jar") == null) { appendLog("Start blocked: import server.jar first."); return }
        writeServerFiles(tree)
        runTermux(sharedPath + "/start-server.sh", "Start command sent to Termux. Read server.log for startup/errors.")
    }
    private fun stopServer() { runTermux(sharedPath + "/stop-server.sh", "Stop command sent to Termux.") }

    private fun runTermux(script: String, message: String) {
        val intent = Intent().apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            action = "com.termux.RUN_COMMAND"
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", script))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", sharedPath)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        try {
            startService(intent); appendLog(message)
            status.text = "● COMMAND SENT (check server.log)"
            status.setTextColor(Color.rgb(100, 230, 150))
        } catch (e: Exception) {
            appendLog("Termux launch failed: " + e.message + ". Install Termux and enable its RunCommand service.")
        }
    }

    private fun refreshLog() {
        val tree = getServerDirectory()
        val file = tree?.findFile("server.log")
        if (file == null) { appendLog("No server.log yet. Start the server first."); return }
        try {
            val content = contentResolver.openInputStream(file.uri)?.use { BufferedReader(InputStreamReader(it)).readText() } ?: ""
            log.text = content.takeLast(12000).ifBlank { "server.log is empty" }
            status.text = if (tree.findFile("server.pid") != null) "● PID FILE EXISTS (process not live-verified)" else "● NO PID FILE"
        } catch (e: Exception) { appendLog("Could not read log: " + e.message) }
    }

    private fun showTermuxHelp() {
        AlertDialog.Builder(this).setTitle("Runtime setup")
            .setMessage("1. Install Termux from F-Droid or its official GitHub releases.\n2. Open Termux and run: termux-setup-storage\n3. Run: pkg update && pkg install openjdk-21\n4. Create Download/RustMCHost and choose that folder in the app.\n5. Import a compatible Java server JAR, accept its EULA, then Start.\n6. Allow external RunCommandService calls in Termux settings if required.\n\nThis app does not bundle Java or download server binaries. Compatibility depends on the server JAR, Java version, CPU architecture, and available memory.")
            .setPositiveButton("OK", null).show()
    }

    private fun refreshProfile() {
        serverName.text = name
        serverInfo.text = "MC " + version + " | " + loader + " | Port " + port + " | Heap " + memory + " | JAR: " + jarName
    }
    private fun appendLog(message: String) { log.text = (log.text.toString() + "\n• " + message).takeLast(12000) }
}
