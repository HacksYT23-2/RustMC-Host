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
    private const val HOSTCRAFT_RELEASE = "https://github.com/Project-crafting/openjdk-android-hostcraft/releases/latest/download"
    val downloadableMajors = listOf(8, 17, 21, 25)
    val supportedMajors = listOf(8, 17, 21, 22, 25)

    fun runtimePath(context: Context, major: Int) = File(context.filesDir, "runtime/java-$major-openjdk/bin/java")

    fun install(context: Context, major: Int, progress: (String) -> Unit) {
        require(major in downloadableMajors) {
            "Java $major Android runtime download is not currently published. Import a compatible runtime into files/runtime/java-$major-openjdk/ instead."
        }
        val root = File(context.filesDir, "runtime")
        val java = runtimePath(context, major)
        if (java.exists()) { progress("Java $major runtime already installed"); return }
        root.mkdirs()
        val asset = "jre-$major-aarch64.tar.xz"
        val conn = URL("$HOSTCRAFT_RELEASE/$asset").openConnection() as HttpURLConnection
        conn.connectTimeout = 20000; conn.readTimeout = 120000; conn.instanceFollowRedirects = true
        progress("Downloading Android OpenJDK $major ARM64…")
        conn.connect()
        if (conn.responseCode !in 200..299) throw IllegalStateException("Java $major runtime download HTTP " + conn.responseCode)
        val archive = File(context.cacheDir, asset)
        conn.inputStream.use { input -> FileOutputStream(archive).use { output -> input.copyTo(output) } }
        progress("Extracting Java $major runtime…")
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
        if (!java.exists()) throw IllegalStateException("Java $major archive extracted but bin/java not found")
        java.setExecutable(true, true)
        progress("Java $major runtime installed")
    }
}