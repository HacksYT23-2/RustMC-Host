package dev.rustmchost

import android.app.AlertDialog
import android.graphics.Color
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

internal fun MainActivity.settings() {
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
        adapter = ArrayAdapter(this@settings, android.R.layout.simple_spinner_dropdown_item, items)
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
    val javaPicker = spinner(
        javaLabels,
        javaLabels[javaMajors.indexOf(javaMajor).coerceAtLeast(0)]
    )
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
                if (position < 0 || !RuntimeInstaller.isDownloadableOn(this@settings, recommended)) {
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

internal fun MainActivity.recommendedJavaMajor(minecraftVersion: String): Int? =
    JavaRuntimeSupport.recommendedMajor(minecraftVersion)

internal fun MainActivity.javaMinimumNote(minecraftVersion: String): String =
    JavaRuntimeSupport.minimumRequirementText(minecraftVersion)

internal fun MainActivity.javaRecommendationText(minecraftVersion: String): String {
    val recommended = recommendedJavaMajor(minecraftVersion)
        ?: return "Enter a Minecraft release such as 1.20.1 or 26.1 to see a Java recommendation."
    val architecture = RuntimeInstaller.runtimeArch(this)
    val availability = if (RuntimeInstaller.isDownloadableOn(this, recommended)) {
        "Java $recommended can be downloaded for this device."
    } else {
        JavaRuntimeSupport.unavailablePackageMessage(recommended, architecture)
    }
    return "Recommended Java $recommended · " + javaMinimumNote(minecraftVersion) + ". " + availability
}

internal fun MainActivity.writeProperties() {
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
