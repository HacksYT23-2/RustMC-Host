package dev.rustmchost

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

object RuntimeInstaller {
    const val RUNTIME_URL = "https://github.com/AngelAuraMC/angelauramc-openjdk-build/releases/download/download_jre21/jre21-android-arm64.tar.xz"

    fun install(context: Context, progress: (String) -> Unit) {
        val root = File(context.filesDir, "runtime")
        val java = File(root, "java-21-openjdk/bin/java")
        if (java.exists()) { progress("Java 21 runtime already installed"); return }
        root.mkdirs()
        val archive = File(context.cacheDir, "jre21-arm64.tar.xz")
        progress("Downloading Android OpenJDK 21 (~27 MB)…")
        val conn = URL(RUNTIME_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        conn.instanceFollowRedirects = true
        conn.connect()
        if (conn.responseCode !in 200..299) throw IllegalStateException("Runtime download HTTP " + conn.responseCode)
        conn.inputStream.use { input -> FileOutputStream(archive).use { output -> input.copyTo(output) } }
        progress("Extracting runtime files…")
        BufferedInputStream(archive.inputStream()).use { raw ->
            XZCompressorInputStream(raw).use { xz ->
                TarArchiveInputStream(xz).use { tar ->
                    var entry = tar.nextTarEntry
                    while (entry != null) {
                        val out = File(root, entry.name)
                        if (!out.canonicalPath.startsWith(root.canonicalPath + File.separator)) throw SecurityException("Unsafe archive path")
                        if (entry.isDirectory) out.mkdirs() else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { tar.copyTo(it) }
                            if (entry.name.endsWith("/bin/java")) out.setExecutable(true, true)
                        }
                        entry = tar.nextTarEntry
                    }
                }
            }
        }
        archive.delete()
        if (!java.exists()) throw IllegalStateException("Archive extracted but bin/java not found")
        java.setExecutable(true, true)
        progress("Java 21 runtime installed")
    }
}
