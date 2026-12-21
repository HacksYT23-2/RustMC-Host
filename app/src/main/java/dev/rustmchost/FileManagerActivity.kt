package dev.rustmchost

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** Full-screen file manager for one server profile. */
class FileManagerActivity : Activity() {
    private lateinit var ops: FileOps
    private lateinit var profileId: String
    private lateinit var current: File
    private lateinit var location: TextView
    private lateinit var summary: TextView
    private lateinit var search: EditText
    private lateinit var actions: LinearLayout
    private val entries = mutableListOf<File>()
    private val selected = linkedSetOf<File>()
    private var clipboard = listOf<File>()
    private var clipboardIsMove = false
    private var exporting: File? = null
    private var importTarget: File? = null
    private var busy = false

    private val adapter = object : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(position: Int) = entries[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: createRow()
            val item = entries[position]
            val check = row.getChildAt(0) as CheckBox
            val text = row.getChildAt(1) as LinearLayout
            check.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
            check.isChecked = item in selected
            (text.getChildAt(0) as TextView).text =
                if (item.isDirectory) "📁  " + item.name else "📄  " + item.name
            (text.getChildAt(1) as TextView).text = if (item.isDirectory) "Folder"
                else Formatter.formatFileSize(this@FileManagerActivity, item.length())
            row.setBackgroundColor(if (item in selected) SELECTED else BACKGROUND)
            return row
        }
    }

    private fun createRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        addView(CheckBox(context).apply {
            isClickable = false
            isFocusable = false
        })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(15f, Color.WHITE))
            addView(label(11f, MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_PROFILE).orEmpty()
        if (!id.matches(Regex("[a-z0-9_-]{1,32}"))) {
            finish()
            return
        }
        profileId = id
        ops = FileOps(File(filesDir, "servers/$id").apply { mkdirs() })
        current = savedInstanceState?.getString("current")?.let { File(it) }
            ?.takeIf { ops.contains(it) && it.isDirectory } ?: ops.root
        exporting = savedInstanceState?.getString("exporting")?.let { File(it) }
        importTarget = savedInstanceState?.getString("importTarget")?.let { File(it) }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BACKGROUND)
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(12), dp(4))
        }
        header.addView(button("‹ Back") { goBack() })
        header.addView(label(19f, Color.WHITE).apply {
            text = "Files · $profileId"
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(header)
        location = label(13f, Color.rgb(203, 211, 225)).apply { setPadding(dp(16), dp(6), dp(16), dp(2)) }
        page.addView(location)
        summary = label(11f, MUTED).apply { setPadding(dp(16), 0, dp(16), dp(4)) }
        page.addView(summary)
        search = EditText(this).apply {
            hint = "Search this folder"
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(MUTED)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refresh()
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        page.addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), 0, dp(12), 0) })
        val list = ListView(this).apply {
            adapter = this@FileManagerActivity.adapter
            isFastScrollEnabled = true
            setOnItemClickListener { _, _, position, _ -> open(entries[position]) }
            setOnItemLongClickListener { _, _, position, _ ->
                toggle(entries[position])
                true
            }
        }
        page.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        actions = LinearLayout(this).apply { setPadding(dp(8), dp(4), dp(8), dp(4)) }
        page.addView(HorizontalScrollView(this).apply {
            setBackgroundColor(Color.rgb(23, 28, 39))
            addView(actions)
        }, LinearLayout.LayoutParams(-1, -2))
        setContentView(page)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::current.isInitialized) return
        outState.putString("current", current.path)
        outState.putString("exporting", exporting?.path)
        outState.putString("importTarget", importTarget?.path)
    }

    override fun onResume() {
        super.onResume()
        if (::current.isInitialized && !busy) refresh()
    }

    @Deprecated("Activity back handling")
    override fun onBackPressed() = goBack()

    private fun goBack() {
        when {
            busy -> toast("Please wait for the current operation to finish")
            selected.isNotEmpty() -> { selected.clear(); refresh() }
            current != ops.root -> show(current.parentFile ?: ops.root)
            else -> finish()
        }
    }

    private fun show(directory: File) {
        current = directory
        selected.clear()
        if (search.text.isNotEmpty()) search.setText("") else refresh()
    }

    private fun refresh() {
        if (!current.isDirectory) current = ops.root
        val all = try { ops.list(current) } catch (e: Exception) { toast(e.message); emptyList() }
        val query = search.text.toString().trim()
        entries.clear()
        entries.addAll(all.filter { it.name.contains(query, ignoreCase = true) })
        selected.retainAll(entries.toSet())
        location.text = "/" + if (current == ops.root) "" else current.relativeTo(ops.root).path
        summary.text = when {
            busy -> "Working…"
            selected.isNotEmpty() -> "${selected.size} selected"
            entries.isEmpty() && query.isEmpty() -> "This folder is empty"
            else -> "${entries.size} items · long-press to select"
        }
        adapter.notifyDataSetChanged()
        showActions()
    }

    private fun showActions() {
        actions.removeAllViews()
        fun add(title: String, action: () -> Unit) {
            actions.addView(button(title) { if (busy) toast("Please wait") else action() })
        }
        if (selected.isEmpty()) {
            if (clipboard.isNotEmpty()) {
                add((if (clipboardIsMove) "Move here" else "Paste here") + " (${clipboard.size})") { paste() }
                add("Cancel") { clipboard = emptyList(); refresh() }
            }
            add("New file") { askName("New file", "") { name -> run("Created $name") { ops.create(current, name, false) } } }
            add("New folder") { askName("New folder", "") { name -> run("Created $name") { ops.create(current, name, true) } } }
            add("Import") { importFiles() }
        } else {
            val one = selected.singleOrNull()
            add("Copy") { pickUp(false) }
            add("Move") { pickUp(true) }
            add("Delete") { confirmDelete() }
            add("All") { selected.addAll(entries); refresh() }
            if (one != null) {
                add("Rename") { rename(one) }
                if (one.isFile) add("Export") { export(one) }
                if (one.isFile && one.extension.equals("zip", true)) add("Unzip") { unzip(one) }
            }
        }
    }

    private fun toggle(file: File) {
        if (busy) return
        if (!selected.remove(file)) selected.add(file)
        refresh()
    }

    private fun open(file: File) {
        when {
            busy -> return
            selected.isNotEmpty() -> toggle(file)
            file.isDirectory -> show(file)
            else -> openFile(file)
        }
    }

    private fun openFile(file: File) {
        val editable = file.length() <= MAX_EDIT_BYTES && file.extension.lowercase() in TEXT_TYPES
        val zip = file.extension.equals("zip", true)
        val options = mutableListOf<String>()
        if (editable) options.add("View / edit")
        if (zip) options.add("Unzip")
        options.addAll(listOf("Export", "Rename", "Select"))
        AlertDialog.Builder(this).setTitle(file.name).setItems(options.toTypedArray()) { _, which ->
            when (options[which]) {
                "View / edit" -> edit(file)
                "Unzip" -> unzip(file)
                "Export" -> export(file)
                "Rename" -> rename(file)
                "Select" -> toggle(file)
            }
        }.show()
    }

    private fun edit(file: File) {
        val text = try { ops.readText(file) } catch (e: Exception) { toast(e.message); return }
        if (text == null) {
            toast("This file is not UTF-8 text. Export it to edit it elsewhere.")
            return
        }
        val editor = EditText(this).apply {
            setText(text)
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.WHITE)
            gravity = Gravity.TOP
            minLines = 12
            setHorizontallyScrolling(true)
        }
        val dialog = AlertDialog.Builder(this).setTitle(file.name).setView(editor)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                run("Saved ${file.name}", needsStoppedServer = false) { ops.writeText(file, editor.text.toString()) }
            }.create()
        // A stray tap outside must not throw away edits.
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
    }

    private fun rename(file: File) = askName("Rename", file.name) { name ->
        run("Renamed to $name") { ops.rename(file, name) }
    }

    private fun confirmDelete() {
        val targets = selected.toList()
        val what = targets.singleOrNull()?.name ?: "${targets.size} items"
        AlertDialog.Builder(this).setTitle("Delete $what?")
            .setMessage("This cannot be undone. Folders are deleted with everything in them.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> run("Deleted $what") { targets.forEach { ops.delete(it) } } }
            .show()
    }

    private fun pickUp(move: Boolean) {
        clipboard = selected.toList()
        clipboardIsMove = move
        selected.clear()
        refresh()
        toast("Open the destination folder, then tap " + if (move) "Move here" else "Paste here")
    }

    private fun paste() {
        val sources = clipboard
        val target = current
        val move = clipboardIsMove
        run(if (move) "Moved" else "Copied") {
            sources.forEach { source ->
                if (move) {
                    ops.moveInto(source, target)
                    // Drop each moved item, so a retry after a failure carries on with the rest.
                    runOnUiThread { clipboard = clipboard - source }
                } else {
                    ops.copyInto(source, target)
                }
            }
        }
    }

    private fun unzip(file: File) = run("Unzipped ${file.name}") { ops.unzip(file) }

    private fun importFiles() {
        importTarget = current
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }, REQUEST_IMPORT)
    }

    private fun export(file: File) {
        exporting = file
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, file.name)
        }, REQUEST_EXPORT)
    }

    @Deprecated("Document picker result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == REQUEST_IMPORT) {
            val clip = data.clipData
            val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri }
                else listOfNotNull(data.data)
            val target = importTarget ?: current
            run("Imported ${uris.size} file(s)") { uris.forEach { importOne(it, target) } }
        } else if (requestCode == REQUEST_EXPORT) {
            val source = exporting ?: return
            val destination = data.data ?: return
            run("Exported ${source.name}", needsStoppedServer = false) {
                if (!ops.contains(source)) throw SecurityException("File is outside the server folder")
                val output = contentResolver.openOutputStream(destination)
                    ?: throw IllegalStateException("Could not open the destination")
                output.use { out -> source.inputStream().use { it.copyTo(out) } }
            }
        }
    }

    private fun importOne(uri: Uri, target: File) {
        val displayName = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        val name = File(displayName ?: uri.lastPathSegment ?: "imported-file").name.trim()
        val input = contentResolver.openInputStream(uri) ?: throw IllegalStateException("Could not open $name")
        input.use { ops.importStream(it, target, name, MAX_IMPORT_BYTES) }
    }

    /** Runs a file operation off the UI thread. */
    private fun run(done: String, needsStoppedServer: Boolean = true, work: () -> Unit) {
        val state = profileRuntimeState(this, profileId)
        if (needsStoppedServer && (state == "RUNNING" || state == "RESTARTING")) {
            AlertDialog.Builder(this).setTitle("Stop the server first")
                .setMessage("Changing files while Minecraft is running can corrupt the world.")
                .setPositiveButton("OK", null).show()
            return
        }
        busy = true
        selected.clear()
        refresh()
        Thread {
            val message = try {
                work()
                done
            } catch (e: Exception) {
                "Failed: " + e.message
            }
            runOnUiThread {
                busy = false
                toast(message)
                if (!isDestroyed) refresh()
            }
        }.start()
    }

    private fun askName(title: String, initial: String, onName: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial)
            setSingleLine(true)
            setTextColor(Color.WHITE)
        }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("OK") { _, _ ->
                val name = input.text.toString().trim()
                if (ops.validName(name)) onName(name) else toast("That name is not allowed")
            }.show()
    }

    private fun toast(message: String?) = Toast.makeText(this, message ?: "Something went wrong", Toast.LENGTH_LONG).show()

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun label(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        setTextColor(color)
    }

    private fun button(title: String, onClick: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        textSize = 13f
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            setColor(Color.rgb(31, 38, 52))
            cornerRadius = dp(14).toFloat()
        }
        stateListAnimator = null
        setPadding(dp(14), 0, dp(14), 0)
        layoutParams = LinearLayout.LayoutParams(-2, dp(48)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        setOnClickListener { onClick() }
    }

    companion object {
        const val EXTRA_PROFILE = "profileId"
        private const val REQUEST_IMPORT = 1
        private const val REQUEST_EXPORT = 2
        private const val MAX_EDIT_BYTES = 1024L * 1024
        private const val MAX_IMPORT_BYTES = 2L * 1024 * 1024 * 1024
        private val TEXT_TYPES = setOf("txt", "properties", "json", "yml", "yaml", "toml", "cfg", "conf", "log", "xml")
        private val BACKGROUND = Color.rgb(12, 15, 22)
        private val SELECTED = Color.rgb(65, 37, 47)
        private val MUTED = Color.rgb(150, 163, 182)
    }
}
