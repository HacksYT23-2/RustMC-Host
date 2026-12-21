package dev.rustmchost

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.ZipFile

/**
 * File operations confined to one server folder. No Android dependencies.
 * Nothing here overwrites an existing entry or follows a symlink.
 */
class FileOps(
    root: File,
    private val maxUnzipBytes: Long = 4L * 1024 * 1024 * 1024,
    private val maxUnzipEntries: Int = 100_000
) {
    val root: File = root.canonicalFile

    fun isLink(file: File): Boolean = Files.isSymbolicLink(file.toPath())

    /** True for the root and anything below it. A link is judged by where it sits, not where it points. */
    fun contains(file: File): Boolean {
        val absolute = file.absoluteFile
        val parent = absolute.parentFile ?: return false
        val resolved = if (isLink(absolute)) File(parent.canonicalFile, absolute.name) else absolute.canonicalFile
        return resolved.path == root.path || resolved.path.startsWith(root.path + File.separator)
    }

    fun isTemporary(name: String): Boolean =
        name.startsWith(TEMP_PREFIX) || name.startsWith(".restore-staging-") ||
            name.startsWith(".importing-") || name.endsWith(".part")

    fun list(directory: File): List<File> {
        requireFolder(directory)
        return directory.listFiles().orEmpty()
            .filter { !isTemporary(it.name) && !isLink(it) }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    fun validName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && name.length <= 200 &&
            !name.contains('/') && !name.contains('\\') && !name.contains('\u0000') && !isTemporary(name)

    /** Returns [name] if it is free in [directory], otherwise "name (2).ext", "name (3).ext", ... */
    fun freeName(directory: File, name: String, isDirectory: Boolean = false): File {
        var candidate = File(directory, name)
        val dot = if (isDirectory) -1 else name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var number = 2
        while (candidate.exists() || isLink(candidate)) {
            candidate = File(directory, "$stem ($number)$extension")
            number++
        }
        return candidate
    }

    fun create(directory: File, name: String, folder: Boolean): File {
        val target = newChild(directory, name)
        val created = if (folder) target.mkdir() else target.createNewFile()
        if (!created) throw IOException("Could not create $name")
        return target
    }

    fun rename(source: File, name: String): File {
        requireEntry(source)
        val target = newChild(source.absoluteFile.parentFile!!, name)
        if (!source.renameTo(target)) throw IOException("Could not rename ${source.name}")
        return target
    }

    fun delete(file: File) {
        requireEntry(file)
        deleteTree(file)
    }

    fun copyInto(source: File, directory: File): File {
        requireEntry(source)
        requireFolder(directory)
        requireNotInside(source, directory)
        val temporary = temporaryIn(directory)
        try {
            copyTree(source, temporary)
            val target = freeName(directory, source.name, source.isDirectory)
            if (!temporary.renameTo(target)) throw IOException("Could not place ${source.name}")
            return target
        } finally {
            if (temporary.exists()) deleteTree(temporary)
        }
    }

    fun moveInto(source: File, directory: File): File {
        requireEntry(source)
        requireFolder(directory)
        requireNotInside(source, directory)
        if (source.absoluteFile.parentFile!!.canonicalFile == directory.canonicalFile) return source
        val target = freeName(directory, source.name, source.isDirectory)
        if (!source.renameTo(target)) throw IOException("Could not move ${source.name}")
        return target
    }

    /** Streams [input] into a new file, renaming on a name clash. */
    fun importStream(input: InputStream, directory: File, name: String, maxBytes: Long): File {
        requireFolder(directory)
        if (!validName(name)) throw IOException("Invalid file name: $name")
        val temporary = temporaryIn(directory)
        try {
            temporary.outputStream().use { copyLimited(input, it, maxBytes) }
            val target = freeName(directory, name)
            if (!temporary.renameTo(target)) throw IOException("Could not place $name")
            return target
        } finally {
            temporary.delete()
        }
    }

    /** Replaces a file's text without leaving it half written. */
    fun writeText(file: File, text: String) {
        requireEntry(file)
        val temporary = temporaryIn(file.absoluteFile.parentFile!!)
        try {
            temporary.writeText(text, Charsets.UTF_8)
            if (!temporary.renameTo(file)) throw IOException("Could not save ${file.name}")
        } finally {
            temporary.delete()
        }
    }

    /** Returns null if the file is not valid UTF-8, so saving it cannot silently damage it. */
    fun readText(file: File): String? {
        requireEntry(file)
        return try {
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(file.readBytes())).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            null
        }
    }

    /** Extracts into a new folder named after the archive, beside it. */
    fun unzip(archive: File): File {
        requireEntry(archive)
        val directory = archive.absoluteFile.parentFile!!
        val staging = temporaryIn(directory)
        if (!staging.mkdir()) throw IOException("Could not create a working folder")
        try {
            var total = 0L
            ZipFile(archive).use { zip ->
                var count = 0
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (++count > maxUnzipEntries) throw IOException("ZIP has too many entries")
                    val name = entry.name.replace('\\', '/')
                    if (name.startsWith("/") || name.split('/').any { it == ".." }) {
                        throw IOException("Unsafe path in ZIP: $name")
                    }
                    val target = File(staging, name)
                    if (!target.canonicalPath.startsWith(staging.canonicalPath + File.separator)) {
                        if (entry.isDirectory) continue
                        throw IOException("Unsafe path in ZIP: $name")
                    }
                    if (entry.isDirectory) {
                        if (!target.isDirectory && !target.mkdirs()) throw IOException("Could not create $name")
                    } else {
                        target.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { input ->
                            target.outputStream().use { total += copyLimited(input, it, maxUnzipBytes - total) }
                        }
                    }
                }
            }
            val base = archive.name.substringBeforeLast('.').ifBlank { "unzipped" }
            val target = freeName(directory, if (validName(base)) base else "unzipped", true)
            if (!staging.renameTo(target)) throw IOException("Could not place the unzipped folder")
            return target
        } finally {
            if (staging.exists()) deleteTree(staging)
        }
    }

    private fun copyLimited(input: InputStream, output: OutputStream, limit: Long): Long {
        val buffer = ByteArray(128 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return total
            total += count
            if (total > limit) throw IOException("Size limit exceeded")
            output.write(buffer, 0, count)
        }
    }

    private fun copyTree(source: File, destination: File) {
        if (isLink(source)) return
        if (source.isDirectory) {
            if (!destination.mkdir()) throw IOException("Could not create ${destination.name}")
            val children = source.listFiles() ?: throw IOException("Could not read ${source.name}")
            children.forEach { copyTree(it, File(destination, it.name)) }
        } else {
            source.inputStream().use { input -> destination.outputStream().use { input.copyTo(it) } }
        }
    }

    private fun deleteTree(file: File) {
        if (!isLink(file) && file.isDirectory) file.listFiles()?.forEach { deleteTree(it) }
        if (!file.delete() && (file.exists() || isLink(file))) throw IOException("Could not delete ${file.name}")
    }

    private fun temporaryIn(directory: File) = File(directory, TEMP_PREFIX + System.nanoTime())

    private fun newChild(directory: File, name: String): File {
        requireFolder(directory)
        if (!validName(name)) throw IOException("Invalid name")
        val target = File(directory, name)
        if (target.exists() || isLink(target)) throw IOException("$name already exists")
        return target
    }

    private fun requireFolder(directory: File) {
        if (isLink(directory) || !contains(directory) || !directory.isDirectory) {
            throw IOException("That folder is not available")
        }
    }

    private fun requireEntry(file: File) {
        if (!contains(file) || file.absoluteFile == root || file.canonicalFile == root ||
            !(file.exists() || isLink(file))) {
            throw IOException("${file.name} is not available")
        }
    }

    private fun requireNotInside(source: File, directory: File) {
        val from = source.canonicalPath
        val to = directory.canonicalPath
        if (source.isDirectory && (to == from || to.startsWith(from + File.separator))) {
            throw IOException("A folder cannot be put inside itself")
        }
    }

    private companion object {
        const val TEMP_PREFIX = ".fm-tmp-"
    }
}
