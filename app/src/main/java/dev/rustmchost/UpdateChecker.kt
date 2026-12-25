package dev.rustmchost

import android.content.Context
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Finds and downloads newer APKs from this project's GitHub releases. */
object UpdateChecker {
    const val RELEASES_PAGE = "https://github.com/HacksYT23-2/RustMC-Host/releases"
    private const val API = "https://api.github.com/repos/HacksYT23-2/RustMC-Host/releases?per_page=100&page="
    private const val DOWNLOAD_PREFIX = "https://github.com/HacksYT23-2/RustMC-Host/releases/download/"
    private const val MAX_APK_BYTES = 300L * 1024 * 1024

    data class Release(val version: String, val notes: String, val apkUrl: String, val sha256: String)

    fun installedVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    /** The newest published release (betas included) that has a verifiable APK, or null. */
    fun latest(): Release? {
        var best: Release? = null
        // Daily nightlies are skipped, so keep reading until a versioned release turns up.
        var page = 1
        while (best == null && page <= 10) {
            val releases = JSONArray(fetchText(API + page++))
            if (releases.length() == 0) break
            best = newest(releases)
        }
        return best
    }

    private fun newest(releases: JSONArray): Release? {
        var best: Release? = null
        for (i in 0 until releases.length()) {
            val item = releases.getJSONObject(i)
            val version = item.optString("tag_name").removePrefix("v")
            if (item.optBoolean("draft") || !Versions.valid(version)) continue
            val assets = item.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                val url = asset.optString("browser_download_url")
                val digest = asset.optString("digest").removePrefix("sha256:").lowercase()
                if (!url.endsWith(".apk") || !url.startsWith(DOWNLOAD_PREFIX, ignoreCase = true) ||
                    !digest.matches(Regex("[0-9a-f]{64}"))) continue
                val current = best
                if (current == null || Versions.compare(version, current.version) > 0) {
                    val notes = if (item.isNull("body")) "" else item.optString("body")
                    best = Release(version, notes, url, digest)
                }
            }
        }
        return best
    }

    fun isNewer(context: Context, release: Release): Boolean {
        val installed = installedVersion(context)
        return Versions.valid(installed) && Versions.compare(release.version, installed) > 0
    }

    /** Downloads the APK and checks it against the SHA-256 GitHub reports for it. */
    fun download(context: Context, release: Release, progress: (Int) -> Unit): File {
        val target = File(context.cacheDir, "update.apk")
        val connection = open(release.apkUrl)
        try {
            val length = connection.contentLength.toLong()
            val hash = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var shown = -1
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_APK_BYTES) throw IOException("The update is unexpectedly large")
                        output.write(buffer, 0, count)
                        hash.update(buffer, 0, count)
                        val percent = if (length > 0) (total * 100 / length).toInt() else 0
                        if (percent != shown) {
                            shown = percent
                            progress(percent)
                        }
                    }
                }
            }
            val actual = hash.digest().joinToString("") { "%02x".format(it) }
            if (actual != release.sha256) throw IOException("Checksum mismatch. Try the download again.")
            return target
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 60000
        connection.setRequestProperty("User-Agent", "RustMC-Host (https://github.com/HacksYT23-2/RustMC-Host)")
        val code = connection.responseCode
        if (code != 200) {
            connection.disconnect()
            throw IOException(
                if (code == 403 || code == 429) "GitHub is limiting requests. Try again later."
                else "GitHub returned HTTP $code"
            )
        }
        return connection
    }

    private fun fetchText(url: String): String {
        val connection = open(url)
        return try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
