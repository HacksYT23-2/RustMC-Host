package dev.rustmchost
import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Paths
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

object RuntimeInstaller {
    private const val HOSTCRAFT_RELEASE = "https://github.com/Project-crafting/openjdk-android-hostcraft/releases/latest/download"
    val downloadableMajors = listOf(8, 17, 21, 25)
    val supportedMajors = listOf(8, 17, 21, 22, 25)

    // Waydroid and other x86 Android containers need x86_64 OpenJDK, not phone ARM64 builds.
    fun runtimeArch(context: Context): String {
        val abi = context.applicationInfo.nativeLibraryDir ?: ""
        return when {
            android.os.Build.SUPPORTED_ABIS.any { it == "x86_64" } || abi.contains("x86_64") -> "x86_64"
            android.os.Build.SUPPORTED_ABIS.any { it == "x86" } || abi.contains("x86") -> "x86"
            android.os.Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } -> "aarch64"
            android.os.Build.SUPPORTED_ABIS.any { it == "armeabi-v7a" } -> "arm"
            else -> throw IllegalStateException("Unsupported Android CPU ABI: " + android.os.Build.SUPPORTED_ABIS.joinToString())
        }
    }

    fun runtimePath(context: Context, major: Int): File {
        val arch = runtimeArch(context)
        val current = File(context.filesDir, "runtime/java-$major-$arch-openjdk/bin/java")
        // Preserve runtimes downloaded by older ARM64 builds when upgrading the app.
        val legacyArm64 = File(context.filesDir, "runtime/java-$major-openjdk/bin/java")
        return if (arch == "aarch64" && !current.exists() && legacyArm64.exists()) legacyArm64 else current
    }

    fun install(context: Context, major: Int, progress: (String) -> Unit) {
        require(major in downloadableMajors) {
            "Java $major Android runtime download is not currently published. Import a compatible runtime into files/runtime/java-$major-${runtimeArch(context)}-openjdk/ instead."
        }
        val root = File(context.filesDir, "runtime")
        val java = runtimePath(context, major)
        if (java.exists()) { progress("Java $major runtime already installed"); return }
        root.mkdirs()
        val arch = runtimeArch(context)
        if (major == 25 && arch == "x86") throw IllegalStateException("Java 25 x86 is not published. Use Java 21 or a compatible manually imported runtime.")
        val asset = "jre-$major-$arch.tar.xz"
        val conn = URL("$HOSTCRAFT_RELEASE/$asset").openConnection() as HttpURLConnection
        conn.connectTimeout = 20000; conn.readTimeout = 120000; conn.instanceFollowRedirects = true
        progress("Downloading Android OpenJDK $major $arch…")
        conn.connect()
        if (conn.responseCode !in 200..299) throw IllegalStateException("Java $major runtime download HTTP " + conn.responseCode)
        val archive = File(context.cacheDir, asset)
        conn.inputStream.use { input -> FileOutputStream(archive).use { output -> input.copyTo(output) } }
        progress("Extracting Java $major runtime…")
        val staging = File(root, "staging-$major")
        staging.deleteRecursively(); staging.mkdirs()
        try {
            BufferedInputStream(archive.inputStream()).use { raw ->
                XZCompressorInputStream(raw).use { xz ->
                    TarArchiveInputStream(xz).use { tar ->
                        var entry = tar.nextTarEntry
                        while (entry != null) {
                            // Tarballs commonly include harmless root entries like "." or "./".
                            // Normalize those while still rejecting absolute paths and traversal.
                            val rawName = entry.name.replace('\\', '/')
                            var normalizedName = rawName
                            while (normalizedName.startsWith("./")) normalizedName = normalizedName.removePrefix("./")
                            val parts = normalizedName.split('/')
                            if (rawName.startsWith('/') || parts.any { it == ".." }) {
                                throw SecurityException("Unsafe archive path: ${entry.name}")
                            }
                            if (normalizedName.isBlank() || normalizedName == ".") {
                                entry = tar.nextTarEntry
                                continue
                            }
                            val out = File(staging, normalizedName)
                            if (!out.canonicalPath.startsWith(staging.canonicalPath + File.separator)) throw SecurityException("Unsafe archive path: ${entry.name}")
                            when {
                                entry.isDirectory -> out.mkdirs()
                                entry.isSymbolicLink -> {
                                    out.parentFile?.mkdirs()
                                    out.delete()
                                    Files.createSymbolicLink(out.toPath(), Paths.get(entry.linkName))
                                }
                                else -> {
                                    out.parentFile?.mkdirs()
                                    FileOutputStream(out).use { tar.copyTo(it) }
                                    if (entry.mode and 73 != 0) out.setExecutable(true, false)
                                }
                            }
                            entry = tar.nextTarEntry
                        }
                    }
                }
            }
            // Locate the JRE home (the folder containing bin/java), whatever the archive's top-level layout is.
            val home = staging.walkTopDown().maxDepth(3).firstOrNull { it.isFile && it.name == "java" && it.parentFile?.name == "bin" }
                ?.parentFile?.parentFile ?: throw IllegalStateException("Java $major archive extracted but bin/java not found")
            val target = java.parentFile!!.parentFile!!
            target.deleteRecursively()
            if (!home.renameTo(target)) throw IllegalStateException("Could not move Java $major runtime into place")
        } finally {
            staging.deleteRecursively()
        }
        archive.delete()
        if (!java.exists()) throw IllegalStateException("Java $major runtime missing after install")
        java.setExecutable(true, true)
        progress("Java $major runtime installed")
    }
}