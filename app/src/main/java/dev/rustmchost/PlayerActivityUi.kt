package dev.rustmchost

import android.app.AlertDialog
import android.graphics.Color
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.RandomAccessFile

private data class PlayerActivityRecord(
    val name: String,
    var lastAction: String,
    var lastTime: String,
    var joins: Int = 0,
    var leaves: Int = 0,
    var lastLineIndex: Int = 0
)

internal fun MainActivity.showPlayerActivityDashboard() {
    val log = File(serverDir, "server.log")
    val loading = AlertDialog.Builder(this)
        .setTitle("Player activity")
        .setMessage("Reading recent server join/leave events…")
        .setNegativeButton("Close", null)
        .create()
    loading.show()
    Thread {
        val lines = try {
            if (!log.isFile) emptyList() else {
                RandomAccessFile(log, "r").use { file ->
                    val length = file.length()
                    val start = (length - 1024L * 1024L).coerceAtLeast(0L)
                    file.seek(start)
                    val size = (length - start).toInt()
                    val bytes = ByteArray(size)
                    file.readFully(bytes)
                    val content = String(bytes, Charsets.UTF_8)
                    (if (start > 0L) content.substringAfter('\n', "") else content)
                        .lineSequence().toList()
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
        val eventPattern = Regex("""([A-Za-z0-9_]{1,16}) (joined|left) the game""")
        val timePattern = Regex("""\[(\d{2}:\d{2}:\d{2})\]""")
        val records = linkedMapOf<String, PlayerActivityRecord>()
        lines.forEachIndexed { index, line ->
            val match = eventPattern.findAll(line).lastOrNull() ?: return@forEachIndexed
            val name = match.groupValues[1]
            val action = match.groupValues[2]
            val key = name.lowercase()
            val record = records.getOrPut(key) {
                PlayerActivityRecord(name, action, "time unavailable")
            }
            record.lastAction = action
            record.lastTime = timePattern.find(line)?.groupValues?.get(1) ?: "time unavailable"
            record.lastLineIndex = index
            if (action == "joined") record.joins++ else record.leaves++
        }
        val sorted = records.values.sortedByDescending { it.lastLineIndex }
        val state = profileRuntimeState(this@showPlayerActivityDashboard, activeProfileId)
        val serverRunning = state in listOf("RUNNING", "RESTARTING")
        val online = if (serverRunning) sorted.filter { it.lastAction == "joined" } else emptyList()
        val report = buildString {
            append("PROFILE: ").append(activeProfileId).append("\n")
            append("SERVER STATE: ").append(state).append("\n")
            append("ESTIMATED ONLINE FROM RECENT LOG: ").append(if (serverRunning) online.size.toString() else "server stopped").append("\n")
            append("PLAYERS WITH RECENT ACTIVITY: ").append(sorted.size).append("\n\n")
            if (sorted.isEmpty()) {
                append("No recognizable player join/leave events were found in the last 1 MB of server.log.")
            } else {
                append("RECENT PLAYER ACTIVITY\n")
                sorted.take(40).forEach { player ->
                    append(if (player.lastAction == "joined") "● " else "○ ")
                    append(player.name).append(" · ")
                    append(if (player.lastAction == "joined") "last joined" else "last left")
                    append(" · ").append(player.lastTime).append("\n")
                    append("  Recent joins: ").append(player.joins)
                        .append(" · Recent leaves: ").append(player.leaves).append("\n")
                }
            }
            append("\nThis is a best-effort estimate from console lines, not UUID-based history. A log file that was truncated or rotated can omit earlier sessions. Exact playtime is not calculated.")
        }
        runOnUiThread {
            if (!isFinishing) {
                loading.dismiss()
                val body = TextView(this).apply {
                    text = report
                    textSize = 13f
                    setTextColor(Color.WHITE)
                    setPadding(20, 12, 20, 12)
                    setTextIsSelectable(true)
                }
                AlertDialog.Builder(this)
                    .setTitle("Player activity")
                    .setView(ScrollView(this).apply { addView(body) })
                    .setPositiveButton("Refresh") { _, _ -> showPlayerActivityDashboard() }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }
    }.start()
}
