package dev.rustmchost

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private var running = false
    private lateinit var status: TextView
    private lateinit var log: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(Color.rgb(16, 20, 28))
        }
        fun label(s: String, size: Float, color: Int = Color.WHITE) =
            TextView(this).apply { text = s; textSize = size; setTextColor(color) }

        root.addView(label("RustMC Host", 28f))
        root.addView(label("Minecraft server manager • Preview", 14f, Color.LTGRAY))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
            setBackgroundColor(Color.rgb(31, 39, 52))
        }
        panel.addView(label("My Server", 22f))
        panel.addView(label("Version: 1.20.1  |  Loader: Vanilla", 15f, Color.LTGRAY))
        panel.addView(label("Address: device-ip:25565", 14f, Color.LTGRAY))
        status = label("● STOPPED", 16f, Color.rgb(255, 110, 110))
        panel.addView(status)
        panel.addView(Button(this).apply {
            text = "Start server (preview)"
            setOnClickListener {
                running = !running
                status.text = if (running) "● RUNNING (preview only)" else "● STOPPED"
                status.setTextColor(if (running) Color.rgb(100, 230, 150) else Color.rgb(255, 110, 110))
                text = if (running) "Stop server (preview)" else "Start server (preview)"
                appendLog(if (running) "Preview profile started." else "Preview profile stopped.")
            }
        })
        panel.addView(Button(this).apply {
            text = "Configure profile"
            setOnClickListener { appendLog("Profile editor is planned for the next milestone.") }
        })
        root.addView(panel)
        root.addView(label("Activity log", 20f))
        log = label("App initialized. No Minecraft runtime is bundled yet.", 13f, Color.LTGRAY)
        root.addView(ScrollView(this).apply { addView(log) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun appendLog(message: String) {
        log.text = log.text.toString() + "\n• " + message
    }
}
