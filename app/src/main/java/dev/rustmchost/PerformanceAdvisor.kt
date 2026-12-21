package dev.rustmchost

import android.app.AlertDialog
import android.graphics.Color
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

data class PerformanceRecommendation(
    val severity: String,
    val title: String,
    val detail: String
)

object PerformanceAdvisor {
    private fun parseMemory(value: String): Long? {
        val match = Regex("^([1-9][0-9]*)(M|G)$", RegexOption.IGNORE_CASE).matchEntire(value.trim())
            ?: return null
        val amount = match.groupValues[1].toLongOrNull() ?: return null
        val multiplier = if (match.groupValues[2].equals("G", true)) 1024L * 1024L * 1024L else 1024L * 1024L
        return runCatching { Math.multiplyExact(amount, multiplier) }.getOrNull()
    }

    fun analyze(
        totalRamBytes: Long,
        availableRamBytes: Long,
        xms: String,
        xmx: String,
        viewDistance: Int,
        simulationDistance: Int,
        batteryTemperatureC: Float?,
        cpuCores: Int,
        serverRunning: Boolean
    ): List<PerformanceRecommendation> {
        val advice = mutableListOf<PerformanceRecommendation>()
        val maxHeap = parseMemory(xmx)
        val initialHeap = parseMemory(xms)

        if (totalRamBytes > 0L && maxHeap != null) {
            val heapShare = maxHeap.toDouble() / totalRamBytes.toDouble()
            if (heapShare >= 0.65) {
                advice += PerformanceRecommendation(
                    "HIGH", "Java heap is unusually large",
                    "The configured maximum heap is ${String.format(java.util.Locale.US, "%.0f", heapShare * 100.0)}% of physical RAM. Android, RustMC Host and native libraries also need memory. Consider reducing Xmx."
                )
            } else if (heapShare >= 0.5) {
                advice += PerformanceRecommendation(
                    "MEDIUM", "Watch total memory pressure",
                    "The configured maximum heap is at least half of physical RAM. Leave a comfortable margin for Android and other apps."
                )
            }
        }

        if (totalRamBytes > 0L && availableRamBytes >= 0L) {
            val pressure = availableRamBytes.toDouble() / totalRamBytes.toDouble()
            if (availableRamBytes < 512L * 1024L * 1024L || pressure < 0.12) {
                advice += PerformanceRecommendation(
                    "HIGH", "Very little device RAM is available",
                    "Close other apps or reduce the server heap and render distances before starting another workload."
                )
            } else if (availableRamBytes < 1024L * 1024L * 1024L || pressure < 0.2) {
                advice += PerformanceRecommendation(
                    "MEDIUM", "Device RAM is getting tight",
                    "Monitor memory use and avoid running several large servers at once."
                )
            }
        }

        if (initialHeap != null && maxHeap != null && initialHeap > maxHeap) {
            advice += PerformanceRecommendation(
                "HIGH", "Initial heap exceeds maximum heap",
                "Xms is larger than Xmx. Set the initial heap no higher than the maximum heap."
            )
        }

        if (viewDistance >= 14) {
            advice += PerformanceRecommendation(
                "MEDIUM", "High view distance",
                "A view distance of $viewDistance can increase chunk generation and memory demand. Try 8–10 on a mobile host."
            )
        }

        if (simulationDistance >= 12) {
            advice += PerformanceRecommendation(
                "MEDIUM", "High simulation distance",
                "A simulation distance of $simulationDistance keeps more chunks ticking. Try 4–8 to reduce CPU load."
            )
        }

        if (cpuCores in 1..4 && (viewDistance >= 10 || simulationDistance >= 10)) {
            advice += PerformanceRecommendation(
                "MEDIUM", "Limited CPU headroom",
                "This device reports $cpuCores CPU cores. Lower simulation distance and avoid running multiple heavy servers concurrently."
            )
        }

        if (batteryTemperatureC != null) {
            if (batteryTemperatureC >= 45f) {
                advice += PerformanceRecommendation(
                    "HIGH", "Device temperature is high",
                    "Battery temperature is ${String.format(java.util.Locale.US, "%.1f", batteryTemperatureC)}°C. Reduce server load and let the device cool before long sessions."
                )
            } else if (batteryTemperatureC >= 40f) {
                advice += PerformanceRecommendation(
                    "MEDIUM", "Device is warming up",
                    "Battery temperature is ${String.format(java.util.Locale.US, "%.1f", batteryTemperatureC)}°C. Expect possible thermal throttling during sustained hosting."
                )
            }
        }

        if (serverRunning) {
            advice += PerformanceRecommendation(
                "INFO", "Apply changes after stopping the server",
                "Minecraft reads many server.properties and JVM options at startup. Stop the server before changing these settings, then restart to apply them."
            )
        }

        if (advice.isEmpty()) {
            advice += PerformanceRecommendation(
                "GOOD", "No obvious configuration warning",
                "Current memory, render-distance and temperature readings do not trigger the built-in heuristics. Continue monitoring under real player load."
            )
        }
        return advice
    }
}

internal fun MainActivity.showPerformanceAdvisor() {
    val manager = getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    val memory = android.app.ActivityManager.MemoryInfo()
    manager.getMemoryInfo(memory)
    val batteryIntent = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
    val temperatureTenths = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
    val temperature = if (temperatureTenths >= 0) temperatureTenths / 10f else null
    val running = profileRuntimeState(this, activeProfileId) in listOf("RUNNING", "RESTARTING")
    val recommendations = PerformanceAdvisor.analyze(
        totalRamBytes = memory.totalMem,
        availableRamBytes = memory.availMem,
        xms = prefs.getString("xms", "512M") ?: "512M",
        xmx = heap,
        viewDistance = prefs.getString("viewDistance", "10")?.toIntOrNull() ?: 10,
        simulationDistance = prefs.getString("simulationDistance", "10")?.toIntOrNull() ?: 10,
        batteryTemperatureC = temperature,
        cpuCores = Runtime.getRuntime().availableProcessors(),
        serverRunning = running
    )
    val body = TextView(this).apply {
        setTextColor(Color.WHITE)
        textSize = 13f
        setPadding(20, 14, 20, 14)
        text = buildString {
            append("PROFILE: ").append(activeProfileId).append("\n")
            append("Available RAM: ").append(android.text.format.Formatter.formatFileSize(this@showPerformanceAdvisor, memory.availMem)).append("\n")
            append("Total RAM: ").append(android.text.format.Formatter.formatFileSize(this@showPerformanceAdvisor, memory.totalMem)).append("\n")
            append("Configured heap: ").append(prefs.getString("xms", "512M")).append(" / ").append(heap).append("\n")
            append("View / simulation distance: ")
                .append(prefs.getString("viewDistance", "10")).append(" / ")
                .append(prefs.getString("simulationDistance", "10")).append("\n\n")
            recommendations.forEach { item ->
                append(item.severity).append(" · ").append(item.title).append("\n")
                append(item.detail).append("\n\n")
            }
            append("Recommendations are heuristic starting points, not automatic changes or guarantees of smooth performance.")
        }
    }
    AlertDialog.Builder(this).setTitle("Performance advisor")
        .setView(ScrollView(this).apply { addView(body) })
        .setPositiveButton("Open settings") { _, _ -> settings() }
        .setNegativeButton("Close", null)
        .show()
}
