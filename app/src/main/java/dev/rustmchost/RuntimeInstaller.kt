package dev.rustmchost

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.json.JSONObject

object RuntimeInstaller {
    private const val HOSTCRAFT_API =
        "https://api.github.com/repos/Project-crafting/openjdk-android-hostcraft/releases/latest"
    private const val USER_AGENT = "HacksYT23/RustMC-Host/0.5.0 (https://github.com/HacksYT23-2/RustMC-Host)"
    private const val CONNECT_TIMEOUT_MS = 30000
    private const val DOWNLOAD_TIMEOUT_MS = 600000
    private const val MAX_RELEASE_CACHE_AGE_MS = 12L * 60L * 60L * 1000L

    val downloadableMajors = listOf(8, 17, 21, 25)
    val supportedMajors = JavaRuntimeSupport.supportedMajors

    data class DeviceRuntimeInfo(
        val architecture: String,
        val supportedAbis: List<String>,
        val androidRelease: String,
        val androidApi: Int
    )

    private data class RuntimeAsset(
        val name: String,
        val url: String,
        val size: Long,
        val sha256: String,
        val releaseTag: String
    )

    fun deviceInfo(context: Context): DeviceRuntimeInfo {
        val abis = android.os.Build.SUPPORTED_ABIS?.toList().orEmpty()
        val nativeDir = context.applicationInfo.nativeLibraryDir.orEmpty()
        val normalizedNativeDir = nativeDir.lowercase().replace('\\', '/').trimEnd('/')
        val nativeAbi = normalizedNativeDir.substringAfterLast('/')

        // Match the Java executable to the ABI Android selected for this installed app.
        // A 64-bit-capable SoC can still run a 32-bit Android userspace or app process.
        val architecture = when (nativeAbi) {
            "arm64", "arm64-v8a", "aarch64" -> "aarch64"
            "arm", "armeabi", "armeabi-v7a" -> "arm"
            "x86_64", "amd64" -> "x86_64"
            "x86", "i686", "i386" -> "x86"
            else -> {
                val processIs64Bit = android.os.Process.is64Bit()
                val selectedAbi = if (processIs64Bit) {
                    abis.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
                } else {
                    abis.firstOrNull { it == "armeabi-v7a" || it == "armeabi" || it == "x86" }
                }
                when (selectedAbi) {
                    "arm64-v8a" -> "aarch64"
                    "armeabi-v7a", "armeabi" -> "arm"
                    "x86_64" -> "x86_64"
                    "x86" -> "x86"
                    else -> throw IllegalStateException(
                        "Could not determine the installed app's runtime ABI. " +
                            "Process 64-bit: $processIs64Bit; Android supported ABIs: " +
                            (abis.joinToString().ifBlank { "none" }) +
                            "; nativeLibraryDir=$nativeDir"
                    )
                }
            }
        }
        return DeviceRuntimeInfo(
            architecture = architecture,
            supportedAbis = abis,
            androidRelease = android.os.Build.VERSION.RELEASE ?: "unknown",
            androidApi = android.os.Build.VERSION.SDK_INT
        )
    }

    fun runtimeArch(context: Context): String = deviceInfo(context).architecture

    fun runtimePath(context: Context, major: Int): File {
        val arch = runtimeArch(context)
        val current = File(context.filesDir, "runtime/java-$major-$arch-openjdk/bin/java")
        // Preserve runtimes installed by older ARM64 versions of RustMC Host.
        val legacyArm64 = File(context.filesDir, "runtime/java-$major-openjdk/bin/java")
        return if (arch == "aarch64" && !current.isFile && legacyArm64.isFile) legacyArm64 else current
    }

    fun isDownloadableOn(context: Context, major: Int): Boolean =
        JavaRuntimeSupport.isDownloadableOn(major, runtimeArch(context))

    fun selectableMajors(context: Context, selectedMajor: Int? = null): List<Int> =
        JavaRuntimeSupport.selectableMajors(context, selectedMajor)

    fun downloadableMajorsOn(architecture: String): List<Int> =
        JavaRuntimeSupport.downloadableMajorsOn(architecture)

    /** Adds both modern and Java 8 architecture-specific native-library folders. */
    fun javaLibraryDirectories(context: Context, java: File): List<String> {
        val home = java.parentFile?.parentFile
            ?: throw IllegalStateException("Cannot determine Java runtime home from " + java.absolutePath)
        val arch = runtimeArch(context)
        val candidateDirectories = listOf(
            File(home, "lib"),
            File(home, "lib/server"),
            File(home, "lib/$arch"),
            File(home, "lib/$arch/server"),
            File(home, "lib/$arch/jli"),
            File(home, "lib/jli"),
            File(home, "jre/lib"),
            File(home, "jre/lib/server"),
            File(home, "jre/lib/$arch"),
            File(home, "jre/lib/$arch/server"),
            File(home, "jre/lib/$arch/jli")
        )
        val existing = candidateDirectories.filter { it.isDirectory }.map { it.absolutePath }.distinct()
        // Prefer architecture-specific Java 8 server libraries and modern server libraries.
        return existing.sortedByDescending { path ->
            when {
                path.endsWith("/lib/$arch/server") || path.endsWith("/jre/lib/$arch/server") -> 5
                path.endsWith("/lib/server") || path.endsWith("/jre/lib/server") -> 4
                path.endsWith("/lib/$arch/jli") || path.endsWith("/jre/lib/$arch/jli") -> 3
                path.endsWith("/lib/jli") -> 2
                else -> 1
            }
        }
    }

    /** Configure JAVA_HOME and every native-library directory used by the bundled JRE layouts. */
    fun configureProcessEnvironment(context: Context, java: File, builder: ProcessBuilder) {
        val home = java.parentFile?.parentFile
            ?: throw IllegalStateException("Cannot determine Java runtime home from " + java.absolutePath)
        val environment = builder.environment()
        environment["JAVA_HOME"] = home.absolutePath
        environment["JRE_HOME"] = home.absolutePath
        environment["PATH"] = File(home, "bin").absolutePath +
            File.pathSeparator + (environment["PATH"] ?: "")
        val paths = listOf(context.applicationInfo.nativeLibraryDir) +
            javaLibraryDirectories(context, java) +
            listOf(environment["LD_LIBRARY_PATH"])
        environment["LD_LIBRARY_PATH"] = paths.filterNotNull()
            .filter { it.isNotBlank() }.distinct().joinToString(File.pathSeparator)
    }

    fun verifyInstalledRuntime(context: Context, major: Int, progress: (String) -> Unit = {}) {
        val java = runtimePath(context, major)
        if (!java.isFile || !java.canExecute()) {
            throw IllegalStateException("Java $major is not installed or its bin/java file is not executable.")
        }
        verifyRuntime(context, java, major, progress)
    }

    private fun openConnection(url: String, accept: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = DOWNLOAD_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.setRequestProperty("Accept", accept)
        return connection
    }

    private fun responseError(connection: HttpURLConnection, operation: String): String {
        val code = try { connection.responseCode } catch (_: Exception) { -1 }
        val detail = try {
            val stream = connection.errorStream ?: connection.inputStream
            stream.bufferedReader().use { it.readText().take(1500) }
        } catch (_: Exception) { connection.responseMessage ?: "No server detail" }
        return operation + " failed (HTTP " + code + "): " + detail
    }

    private fun loadLatestRelease(context: Context, progress: (String) -> Unit): JSONObject {
        val cache = File(context.filesDir, "runtime/hostcraft-latest-release.json")
        if (cache.isFile && System.currentTimeMillis() - cache.lastModified() < MAX_RELEASE_CACHE_AGE_MS) {
            try {
                progress("Using cached Java package catalog…")
                return JSONObject(cache.readText())
            } catch (_: Exception) {
                cache.delete()
            }
        }

        progress("Checking published Android Java packages…")
        val connection = openConnection(HOSTCRAFT_API, "application/vnd.github+json")
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                if (cache.isFile && System.currentTimeMillis() - cache.lastModified() < 7L * 24L * 60L * 60L * 1000L) {
                    progress("GitHub package catalog is temporarily unavailable; using the recent cached catalog…")
                    return JSONObject(cache.readText())
                }
                throw IllegalStateException(responseError(connection, "Java package catalog lookup"))
            }
            val responseText = connection.inputStream.bufferedReader().use { it.readText() }
            val release = JSONObject(responseText)
            if (release.optBoolean("draft", false)) throw IllegalStateException("Latest Java runtime release is still a draft")
            cache.parentFile?.mkdirs()
            val temporary = File(cache.parentFile, cache.name + ".part")
            temporary.writeText(responseText)
            if (cache.exists()) cache.delete()
            if (!temporary.renameTo(cache)) {
                temporary.delete()
                throw IllegalStateException("Could not cache the Java package catalog")
            }
            return release
        } finally {
            connection.disconnect()
        }
    }

    private fun findRuntimeAsset(
        context: Context,
        major: Int,
        arch: String,
        progress: (String) -> Unit
    ): RuntimeAsset {
        val filename = "jre-" + major + "-" + arch + ".tar.xz"
        val release = loadLatestRelease(context, progress)
        val assets = release.optJSONArray("assets")
            ?: throw IllegalStateException("HostCraft release " + release.optString("tag_name") + " has no asset list")
        for (index in 0 until assets.length()) {
            val item = assets.getJSONObject(index)
            if (item.optString("name") != filename) continue
            if (item.optString("state") != "uploaded") {
                throw IllegalStateException("Java " + major + " " + arch + " package exists but GitHub has not finished uploading it")
            }
            val url = item.optString("browser_download_url")
            val size = item.optLong("size", -1L)
            val digest = item.optString("digest").removePrefix("sha256:").lowercase()
            if (!url.startsWith("https://") || size <= 0L || !digest.matches(Regex("[a-f0-9]{64}"))) {
                throw IllegalStateException("Java package metadata is incomplete for " + filename)
            }
            return RuntimeAsset(
                name = filename,
                url = url,
                size = size,
                sha256 = digest,
                releaseTag = release.optString("tag_name", "unknown")
            )
        }
        val available = (0 until assets.length()).map { assets.getJSONObject(it).optString("name") }
            .filter { it.startsWith("jre-" + major + "-") }
        throw IllegalStateException(
            "Java " + major + " for " + arch + " is not published in HostCraft release " +
                release.optString("tag_name") + ". Available Java " + major + " packages: " +
                available.joinToString().ifBlank { "none" }
        )
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun downloadAsset(
        asset: RuntimeAsset,
        destination: File,
        progress: (String) -> Unit
    ) {
        val partial = File(destination.parentFile, destination.name + ".part")
        partial.delete()
        val connection = openConnection(asset.url, "application/octet-stream")
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException(responseError(connection, "Java " + asset.name + " download"))
            }
            val declaredSize = connection.contentLengthLong
            if (declaredSize > 0L && declaredSize != asset.size) {
                throw IllegalStateException(
                    "GitHub returned an unexpected size for " + asset.name +
                        ": expected " + asset.size + ", received " + declaredSize
                )
            }
            var copied = 0L
            var lastReported = 0L
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        if (copied > asset.size) {
                            throw IllegalStateException("Java runtime download exceeded the published file size")
                        }
                        output.write(buffer, 0, count)
                        if (copied - lastReported >= 1024L * 1024L) {
                            lastReported = copied
                            val percent = (copied * 100L / asset.size).toInt().coerceIn(0, 100)
                            progress(
                                "Downloading " + asset.name + ": " + percent + "% (" +
                                    (copied / (1024 * 1024)) + " / " +
                                    (asset.size / (1024 * 1024)) + " MB)"
                            )
                        }
                    }
                }
            }
            if (copied != asset.size) {
                throw IllegalStateException(
                    "Incomplete Java download: received " + copied + " of " + asset.size +
                        " bytes. Check your connection and retry."
                )
            }
            progress("Verifying Java runtime SHA-256…")
            val actualHash = sha256(partial)
            if (!actualHash.equals(asset.sha256, true)) {
                throw SecurityException("Java runtime checksum mismatch. The download was discarded; please retry on a stable connection.")
            }
            if (destination.exists() && !destination.delete()) {
                throw IllegalStateException("Could not replace the old Java runtime archive")
            }
            if (!partial.renameTo(destination)) {
                throw IllegalStateException("Could not finalize the downloaded Java archive")
            }
        } catch (e: Exception) {
            partial.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    private fun verifyRuntime(context: Context, java: File, major: Int, progress: (String) -> Unit) {
        progress("Testing Java $major executable, version and Android linker…")
        val runtimeHome = java.parentFile?.parentFile
            ?: throw IllegalStateException("Cannot determine Java runtime home")
        val builder = ProcessBuilder(java.absolutePath, "-version").redirectErrorStream(true)
        configureProcessEnvironment(context, java, builder)

        val output = AtomicReference("")
        val process = try {
            builder.start()
        } catch (e: Exception) {
            throw IllegalStateException(
                "Java $major is present, but Android could not launch it: ${e.message}"
            )
        }
        val reader = Thread {
            try {
                output.set(process.inputStream.bufferedReader().use { it.readText().takeLast(4000) })
            } catch (_: Exception) { }
        }.apply { isDaemon = true; name = "RustMC-Java-$major-version-check"; start() }
        val exitCode = try {
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IllegalStateException("Java $major -version check timed out after 45 seconds")
            }
            reader.join(2000)
            process.exitValue()
        } catch (e: Exception) {
            try { process.destroyForcibly() } catch (_: Exception) { }
            throw e
        }
        val versionOutput = output.get()
        if (exitCode != 0) {
            throw IllegalStateException(
                "Java $major failed its startup check (exit $exitCode). " +
                    versionOutput.ifBlank { "Check the runtime ABI and Android linker libraries." }
            )
        }

        val releaseFile = File(runtimeHome, "release")
        val releaseVersion = if (releaseFile.isFile) {
            Regex("""(?m)^JAVA_VERSION=["']?([0-9][A-Za-z0-9._+-]*)["']?""")
                .find(releaseFile.readText())?.groupValues?.getOrNull(1)
        } else null
        val outputVersion = Regex("""(?i)(?:openjdk|java) version ["']?([0-9][A-Za-z0-9._+-]*)""")
            .find(versionOutput)?.groupValues?.getOrNull(1)
        val actualVersion = releaseVersion ?: outputVersion
            ?: throw IllegalStateException(
                "Java $major started, but its version could not be identified. Output: " +
                    versionOutput.ifBlank { "(empty)" }
            )
        val actualMajor = when {
            actualVersion.startsWith("1.") -> actualVersion.removePrefix("1.").substringBefore('.').substringBefore('_').toIntOrNull()
            else -> actualVersion.substringBefore('.').substringBefore('+').toIntOrNull()
        }
        if (actualMajor != major) {
            throw IllegalStateException(
                "The selected folder is named Java $major, but its runtime identifies as Java " +
                    (actualMajor?.toString() ?: "unknown") + " ($actualVersion). Reinstall the matching runtime."
            )
        }
    }

    /**
     * Start the Java executable directly and return its stdout/stderr for diagnostics.
     * This is shared by server launch, Forge install and the runtime manager so
     * all call sites receive the same Android linker environment.
     */
    fun executeJava(
        context: Context,
        java: File,
        arguments: List<String>,
        workingDirectory: File,
        timeoutMs: Long = 45000L,
        progress: (String) -> Unit = {}
    ): String {
        if (!java.isFile || !java.canExecute()) {
            throw IllegalStateException("Java executable is missing or not executable: ${java.absolutePath}")
        }
        val builder = ProcessBuilder(listOf(java.absolutePath) + arguments)
            .directory(workingDirectory)
            .redirectErrorStream(true)
        configureProcessEnvironment(context, java, builder)
        val output = AtomicReference("")
        val process = try {
            builder.start()
        } catch (e: Exception) {
            throw IllegalStateException("Could not execute Java ${java.absolutePath}: ${e.message}")
        }
        val reader = Thread {
            try {
                output.set(process.inputStream.bufferedReader().use { it.readText().takeLast(12000) })
            } catch (_: Exception) { }
        }.apply { isDaemon = true; name = "RustMC-Java-command"; start() }
        val exitCode = try {
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroy()
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
                throw IllegalStateException("Java process timed out after ${timeoutMs / 1000} seconds")
            }
            reader.join(2000)
            process.exitValue()
        } catch (e: Exception) {
            try { process.destroyForcibly() } catch (_: Exception) { }
            throw e
        }
        val result = output.get()
        progress(result)
        if (exitCode != 0) {
            throw IllegalStateException("Java process failed (exit $exitCode): " + result.ifBlank { "no output" })
        }
        return result
    }

    private fun verifyRuntime(context: Context, java: File, major: Int, progress: (String) -> Unit) {
        progress("Testing Java $major executable, version and Android linker…")
        val runtimeHome = java.parentFile?.parentFile
            ?: throw IllegalStateException("Cannot determine Java runtime home")
        val builder = ProcessBuilder(java.absolutePath, "-version").redirectErrorStream(true)
        configureProcessEnvironment(context, java, builder)

        val output = AtomicReference("")
        val process = try {
            builder.start()
        } catch (e: Exception) {
            throw IllegalStateException(
                "Java $major is present, but Android could not launch it: ${e.message}"
            )
        }
        val reader = Thread {
            try {
                output.set(process.inputStream.bufferedReader().use { it.readText().takeLast(4000) })
            } catch (_: Exception) { }
        }.apply { isDaemon = true; name = "RustMC-Java-${major}-version-check"; start() }
        val exitCode = try {
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IllegalStateException("Java $major -version check timed out after 45 seconds")
            }
            reader.join(2000)
            process.exitValue()
        } catch (e: Exception) {
            try { process.destroyForcibly() } catch (_: Exception) { }
            throw e
        }
        val versionOutput = output.get()
        if (exitCode != 0) {
            throw IllegalStateException(
                "Java $major failed its startup check (exit $exitCode). " +
                    versionOutput.ifBlank { "Check the runtime ABI and Android linker libraries." }
            )
        }

        val releaseFile = File(runtimeHome, "release")
        val releaseVersion = if (releaseFile.isFile) {
            Regex("""(?m)^JAVA_VERSION=["']?([0-9][A-Za-z0-9._+-]*)["']?""")
                .find(releaseFile.readText())?.groupValues?.getOrNull(1)
        } else null
        val outputVersion = Regex("""(?i)(?:openjdk|java) version ["']?([0-9][A-Za-z0-9._+-]*)""")
            .find(versionOutput)?.groupValues?.getOrNull(1)
        val actualVersion = releaseVersion ?: outputVersion
            ?: throw IllegalStateException(
                "Java $major started, but its version could not be identified. Output: " +
                    versionOutput.ifBlank { "(empty)" }
            )
        val actualMajor = when {
            actualVersion.startsWith("1.") -> actualVersion.removePrefix("1.").substringBefore('.').substringBefore('_').toIntOrNull()
            else -> actualVersion.substringBefore('.').substringBefore('+').toIntOrNull()
        }
        if (actualMajor != major) {
            throw IllegalStateException(
                "The selected folder is named Java $major, but its runtime identifies as Java " +
                    (actualMajor?.toString() ?: "unknown") + " ($actualVersion). Reinstall the matching runtime."
            )
        }
    }

    fun install(context: Context, major: Int, progress: (String) -> Unit) {
        val info = deviceInfo(context)
        val arch = info.architecture
        val java = runtimePath(context, major)
        if (java.isFile && java.canExecute()) {
            try {
                verifyRuntime(context, java, major, progress)
                progress("Java $major $arch runtime is installed and passed its startup check")
                return
            } catch (e: Exception) {
                progress("Existing Java $major runtime failed validation; repairing it. " + (e.message ?: ""))
            }
        }
        if (major !in JavaRuntimeSupport.supportedMajors) {
            throw IllegalArgumentException("Unsupported Java major: " + major)
        }
        if (!JavaRuntimeSupport.isDownloadableOn(major, arch)) {
            throw IllegalStateException(JavaRuntimeSupport.unavailablePackageMessage(major, arch))
        }
        val root = File(context.filesDir, "runtime")
        if (!root.exists() && !root.mkdirs()) throw IllegalStateException("Could not create app runtime directory")

        val asset = findRuntimeAsset(context, major, arch, progress)
        val archive = File(context.cacheDir, asset.name)
        progress(
            "Device: " + info.architecture + " · Android " + info.androidRelease + " (API " + info.androidApi + ")\n" +
                "Supported ABIs: " + info.supportedAbis.joinToString() + "\n" +
                "Package: " + asset.name + " · " + (asset.size / (1024 * 1024)) + " MB · " + asset.releaseTag
        )
        downloadAsset(asset, archive, progress)

        val staging = File(root, "staging-" + major + "-" + arch + "-" + System.currentTimeMillis())
        if (!staging.mkdirs()) throw IllegalStateException("Could not create Java extraction staging directory")
        try {
            progress("Extracting Java " + major + " " + arch + " runtime…")
            BufferedInputStream(archive.inputStream()).use { raw ->
                XZCompressorInputStream(raw).use { xz ->
                    TarArchiveInputStream(xz).use { tar ->
                        var entry = tar.nextTarEntry
                        while (entry != null) {
                            val rawName = entry.name.replace('\\', '/')
                            var normalizedName = rawName
                            while (normalizedName.startsWith("./")) normalizedName = normalizedName.removePrefix("./")
                            val parts = normalizedName.split('/')
                            if (rawName.startsWith('/') || parts.any { it == ".." }) {
                                throw SecurityException("Unsafe Java archive path: " + entry.name)
                            }
                            if (normalizedName.isBlank() || normalizedName == ".") {
                                entry = tar.nextTarEntry
                                continue
                            }
                            val output = File(staging, normalizedName)
                            if (!output.canonicalPath.startsWith(staging.canonicalPath + File.separator)) {
                                throw SecurityException("Unsafe Java archive path: " + entry.name)
                            }
                            when {
                                entry.isDirectory -> output.mkdirs()
                                entry.isSymbolicLink -> {
                                    val link = Paths.get(entry.linkName.replace('\\', '/'))
                                    val parent = output.parentFile
                                        ?: throw SecurityException("Invalid symbolic link parent in Java archive: " + entry.name)
                                    val resolvedTarget = parent.toPath().resolve(link).normalize()
                                    if (link.isAbsolute || !resolvedTarget.startsWith(staging.toPath().normalize())) {
                                        throw SecurityException("Unsafe symbolic link in Java archive: " + entry.name)
                                    }
                                    parent.mkdirs()
                                    output.delete()
                                    Files.createSymbolicLink(output.toPath(), link)
                                }
                                else -> {
                                    output.parentFile?.mkdirs()
                                    FileOutputStream(output).use { tar.copyTo(it) }
                                    if (entry.mode and 73 != 0) output.setExecutable(true, false)
                                }
                            }
                            entry = tar.nextTarEntry
                        }
                    }
                }
            }

            val home = staging.walkTopDown().maxDepth(3).firstOrNull {
                it.isFile && it.name == "java" && it.parentFile?.name == "bin"
            }?.parentFile?.parentFile ?: throw IllegalStateException(
                "Java " + major + " " + arch + " archive extracted, but bin/java was not found"
            )

            val target = java.parentFile?.parentFile
                ?: throw IllegalStateException("Cannot determine the destination for Java " + major)
            val displaced = File(root, ".java-" + major + "-" + arch + "-old-" + System.currentTimeMillis())
            val hadPreviousRuntime = target.exists()
            if (hadPreviousRuntime && !target.renameTo(displaced)) {
                throw IllegalStateException("Could not move the previous Java " + major + " runtime aside")
            }
            try {
                if (!home.renameTo(target)) {
                    throw IllegalStateException("Could not activate the new Java " + major + " runtime")
                }
                if (!java.isFile) {
                    throw IllegalStateException("Java " + major + " " + arch + " runtime is missing after extraction")
                }
                java.setExecutable(true, true)
                verifyRuntime(context, java, major, progress)
            } catch (e: Exception) {
                target.deleteRecursively()
                if (displaced.exists() && !displaced.renameTo(target)) {
                    throw IllegalStateException(
                        "New Java $major failed validation and the previous runtime could not be restored: " + e.message
                    )
                }
                throw e
            }
            displaced.deleteRecursively()
        } finally {
            staging.deleteRecursively()
            archive.delete()
        }
        progress("Java " + major + " " + arch + " runtime installed and passed its startup check")
    }
}
