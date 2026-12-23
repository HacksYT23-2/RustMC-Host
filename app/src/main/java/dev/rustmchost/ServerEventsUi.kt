package dev.rustmchost

import android.app.AlertDialog
import android.graphics.Color
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

internal fun MainActivity.showServerEventHistory() {
    val eventFile = File(serverDir, ".rustmc-events.log")
    val taskFile = File(serverDir, ".scheduled-tasks.log")
    val report = buildString {
        append("SERVER EVENTS\n")
        append(if (eventFile.isFile) eventFile.readText().takeLast(12000) else "No lifecycle or crash events recorded yet.")
        append("\n\nSCHEDULED COMMAND DELIVERY\n")
        append(if (taskFile.isFile) taskFile.readText().takeLast(6000) else "No scheduled commands have been delivered yet.")
    }
    val body = TextView(this).apply {
        text = report
        textSize = 12f
        typeface = android.graphics.Typeface.MONOSPACE
        setTextColor(Color.WHITE)
        setPadding(18, 12, 18, 12)
        setTextIsSelectable(true)
    }
    AlertDialog.Builder(this).setTitle("Event history · $activeProfileId")
        .setView(ScrollView(this).apply { addView(body) })
        .setPositiveButton("Refresh") { _, _ -> showServerEventHistory() }
        .setNegativeButton("Close", null)
        .show()
}
