package dev.rustmchost

import android.content.Context
import java.io.File

/** Run state of a profile, judged from its heartbeat marker and server log. */
fun profileRuntimeState(context: Context, profileId: String): String {
    val base = File(context.filesDir, "servers/" + profileId)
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
