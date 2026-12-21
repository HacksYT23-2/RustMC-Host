package dev.rustmchost

import android.app.AlertDialog
import android.content.Intent
import android.widget.EditText
import java.io.File
import java.io.FileOutputStream

internal fun MainActivity.ensureWorldServerStopped(): Boolean {
    val state = profileRuntimeState(activeProfileId)
    if (state == "RUNNING" || state == "RESTARTING") {
        AlertDialog.Builder(this).setTitle("Stop the server first")
            .setMessage("World import, export, switching and deletion require the active server to be stopped so Minecraft is not writing world files.")
            .setPositiveButton("OK", null).show()
        return false
    }
    return true
}

internal fun MainActivity.discoverWorlds(): List<File> =
    serverDir.listFiles()?.filter { it.isDirectory && File(it, "level.dat").isFile }
        ?.sortedBy { it.name.lowercase() } ?: emptyList()

internal fun MainActivity.showWorldManager() {
    val worlds = discoverWorlds()
    val options = mutableListOf("＋  Import world ZIP from device")
    worlds.forEach { world ->
        val bytes = try { world.walkTopDown().filter { it.isFile }.sumOf { it.length() } } catch (_: Exception) { 0L }
        options.add(world.name + "  ·  " + android.text.format.Formatter.formatFileSize(this, bytes))
    }
    AlertDialog.Builder(this).setTitle("World manager · " + worlds.size + " worlds")
        .setMessage("World operations are disabled while this server is running. Back up your server before changing worlds.")
        .setItems(options.toTypedArray()) { _, which ->
            if (which == 0) importWorldFromDevice() else showWorldActions(worlds[which - 1])
        }
        .setNegativeButton("Close", null)
        .setPositiveButton("Refresh") { _, _ -> showWorldManager() }
        .show()
}

internal fun MainActivity.showWorldActions(world: File) {
    val activeWorld = prefs.getString("levelName", "world") ?: "world"
    val isActive = world.name == activeWorld
    val actions = arrayOf(
        "Export world ZIP",
        if (isActive) "Active world" else "Set as active world",
        "Duplicate world",
        "Delete world"
    )
    AlertDialog.Builder(this).setTitle(world.name + if (isActive) " · ACTIVE" else "")
        .setItems(actions) { _, which ->
            when (which) {
                0 -> exportWorld(world)
                1 -> if (!isActive) setActiveWorld(world)
                2 -> duplicateWorld(world)
                3 -> deleteWorld(world)
            }
        }.setNegativeButton("Close", null).show()
}

internal fun MainActivity.setActiveWorld(world: File) {
    if (!ensureWorldServerStopped()) return
    if (!world.isDirectory || !File(world, "level.dat").isFile) {
        console.text = "That directory does not contain a Minecraft level.dat file."
        return
    }
    prefs.edit().putString("levelName", world.name).apply()
    writeProperties()
    console.text = "Active world changed to " + world.name + ". Start the server to load it."
    refreshProfile()
}

internal fun MainActivity.deleteWorld(world: File) {
    if (!ensureWorldServerStopped()) return
    val activeWorld = prefs.getString("levelName", "world") ?: "world"
    if (world.name == activeWorld) {
        AlertDialog.Builder(this).setTitle("Cannot delete the active world")
            .setMessage("Switch the server to another world before deleting this one.")
            .setPositiveButton("OK", null).show()
        return
    }
    AlertDialog.Builder(this).setTitle("Delete world " + world.name + "?")
        .setMessage("This permanently deletes the world folder. Create a server backup first.")
        .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
            if (!isInsideServerDirectory(world) || world.parentFile?.canonicalFile != serverDir.canonicalFile) {
                console.text = "World path is outside the active server directory."
                return@setPositiveButton
            }
            console.text = if (world.deleteRecursively()) "Deleted world " + world.name else "Could not delete world."
            showWorldManager()
        }.show()
}

internal fun MainActivity.duplicateWorld(world: File) {
    if (!ensureWorldServerStopped()) return
    val input = EditText(this).apply {
        hint = "New world folder name"
        setText(world.name + "-copy")
        setSingleLine(true)
    }
    AlertDialog.Builder(this).setTitle("Duplicate world").setView(input)
        .setNegativeButton("Cancel", null).setPositiveButton("Duplicate") { _, _ ->
            val name = input.text.toString().trim()
            if (!name.matches(Regex("[A-Za-z0-9._-]{1,48}")) || name == "." || name == "..") {
                console.text = "Enter a valid world folder name."
                return@setPositiveButton
            }
            val destination = File(serverDir, name)
            if (destination.exists() || !isInsideServerDirectory(destination)) {
                console.text = "That world folder already exists or is not allowed."
                return@setPositiveButton
            }
            Thread {
                try {
                    copyDirectoryTree(world, destination)
                    runOnUiThread {
                        console.text = "Duplicated " + world.name + " to " + name
                        showWorldManager()
                    }
                } catch (e: Exception) {
                    destination.deleteRecursively()
                    runOnUiThread { console.text = "World duplicate failed: " + e.message }
                }
            }.start()
        }.show()
}

internal fun MainActivity.copyDirectoryTree(source: File, destination: File) {
    if (!source.isDirectory) throw IllegalArgumentException("Source world is not a directory")
    if (!destination.mkdirs()) throw IllegalStateException("Could not create world destination")
    source.walkTopDown().forEach { item ->
        if (item == source) return@forEach
        if (java.nio.file.Files.isSymbolicLink(item.toPath())) return@forEach
        val relative = item.relativeTo(source)
        val target = File(destination, relative.path)
        if (item.isDirectory) target.mkdirs()
        else {
            target.parentFile?.mkdirs()
            item.inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }
        }
    }
    if (!File(destination, "level.dat").isFile) {
        throw IllegalStateException("Copied folder is missing level.dat")
    }
}

internal fun MainActivity.exportWorld(world: File) {
    if (!ensureWorldServerStopped()) return
    if (!world.isDirectory || !File(world, "level.dat").isFile) return
    status.text = "● EXPORTING WORLD"
    Thread {
        val archive = File(cacheDir, world.name + "-" + System.currentTimeMillis() + ".zip")
        try {
            java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(archive))).use { zip ->
                world.walkTopDown().forEach { item ->
                    if (java.nio.file.Files.isSymbolicLink(item.toPath())) return@forEach
                    val relative = if (item == world) "" else item.relativeTo(world).invariantSeparatorsPath
                    if (relative.isBlank()) return@forEach
                    val entryName = relative + if (item.isDirectory) "/" else ""
                    zip.putNextEntry(java.util.zip.ZipEntry(entryName))
                    if (item.isFile) item.inputStream().use { input -> input.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            runOnUiThread {
                status.text = "● WORLD EXPORTED"
                exportPendingFile = archive
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                    putExtra(Intent.EXTRA_TITLE, archive.name)
                }, 11)
            }
        } catch (e: Exception) {
            archive.delete()
            runOnUiThread { status.text = "● WORLD EXPORT FAILED"; console.text = "World export failed: " + e.message }
        }
    }.start()
}

internal fun MainActivity.importWorldFromDevice() {
    if (!ensureWorldServerStopped()) return
    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "application/zip"
    }, 13)
}

internal fun MainActivity.importWorldUri(uri: android.net.Uri) {
    if (!ensureWorldServerStopped()) return
    val staging = File(serverDir, ".world-import-staging-" + System.currentTimeMillis())
    staging.mkdirs()
    status.text = "● IMPORTING WORLD"
    Thread {
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                java.util.zip.ZipInputStream(java.io.BufferedInputStream(input)).use { zip ->
                    var entry = zip.nextEntry
                    var count = 0
                    var expanded = 0L
                    while (entry != null) {
                        count++
                        if (count > 100000) throw IllegalStateException("World archive contains too many entries")
                        val name = entry.name.replace('\\', '/')
                        if (name.startsWith("/") || name.split('/').any { it == ".." } || name.contains(":")) {
                            throw SecurityException("Unsafe world archive path: " + name)
                        }
                        val target = File(staging, name)
                        if (!target.canonicalPath.startsWith(staging.canonicalPath + File.separator) &&
                            target.canonicalPath != staging.canonicalPath) {
                            throw SecurityException("Unsafe world archive path: " + name)
                        }
                        if (entry.isDirectory || name.endsWith("/")) target.mkdirs()
                        else {
                            target.parentFile?.mkdirs()
                            java.io.FileOutputStream(target).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val read = zip.read(buffer)
                                    if (read < 0) break
                                    expanded += read
                                    if (expanded > 4L * 1024 * 1024 * 1024) {
                                        throw IllegalStateException("Expanded world exceeds the 4 GB safety limit")
                                    }
                                    output.write(buffer, 0, read)
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            } ?: throw IllegalStateException("Could not read selected world ZIP")
            val level = staging.walkTopDown().firstOrNull { it.isFile && it.name == "level.dat" }
                ?: throw IllegalStateException("World archive does not contain level.dat")
            val sourceWorld = level.parentFile ?: throw IllegalStateException("Invalid world archive layout")
            runOnUiThread {
                val input = EditText(this).apply {
                    hint = "Imported world name"
                    setText(sourceWorld.name.takeIf { it.isNotBlank() && it != staging.name } ?: "imported-world")
                    setSingleLine(true)
                }
                AlertDialog.Builder(this).setTitle("Name imported world").setView(input)
                    .setNegativeButton("Cancel") { _, _ -> staging.deleteRecursively() }
                    .setPositiveButton("Import") { _, _ ->
                        val name = input.text.toString().trim()
                        val destination = File(serverDir, name)
                        if (!name.matches(Regex("[A-Za-z0-9._-]{1,48}")) || name == "." || name == ".." ||
                            destination.exists() || !isInsideServerDirectory(destination)) {
                            staging.deleteRecursively()
                            console.text = "Invalid world name or destination already exists."
                            return@setPositiveButton
                        }
                        Thread {
                            try {
                                copyDirectoryTree(sourceWorld, destination)
                                staging.deleteRecursively()
                                runOnUiThread {
                                    prefs.edit().putString("levelName", name).apply()
                                    writeProperties()
                                    status.text = "● WORLD IMPORTED"
                                    console.text = "Imported world " + name + ". It is now selected for the next server start."
                                    showWorldManager()
                                }
                            } catch (e: Exception) {
                                destination.deleteRecursively()
                                staging.deleteRecursively()
                                runOnUiThread { status.text = "● WORLD IMPORT FAILED"; console.text = "World import failed: " + e.message }
                            }
                        }.start()
                    }.show()
            }
        } catch (e: Exception) {
            staging.deleteRecursively()
            runOnUiThread { status.text = "● WORLD IMPORT FAILED"; console.text = "World import failed: " + e.message }
        }
    }.start()
}

internal fun MainActivity.isInsideServerDirectory(file: File): Boolean {
    val root = serverDir.canonicalFile
    val candidate = file.canonicalFile
    return candidate.path == root.path || candidate.path.startsWith(root.path + File.separator)
}
