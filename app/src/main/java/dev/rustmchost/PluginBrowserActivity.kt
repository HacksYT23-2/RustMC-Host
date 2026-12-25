package dev.rustmchost

import android.app.Activity
import android.app.AlertDialog
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

/** Browse plugins (or mods) by category, install them with their requirements, and remove them. */
class PluginBrowserActivity : Activity() {
    private lateinit var profileId: String
    private lateinit var target: PluginRules.Target
    private lateinit var gameVersion: String
    private lateinit var summary: TextView
    private lateinit var search: EditText
    private lateinit var chips: LinearLayout
    private lateinit var more: Button
    private val items = mutableListOf<PluginCatalog.Item>()
    private var category: String? = null
    private var sort = "downloads"
    private var matchVersion = true
    private var total = 0
    private var generation = 0
    private var busy = false
    private val icons = LruCache<String, android.graphics.Bitmap>(100)
    private val iconLoader = Executors.newFixedThreadPool(3)

    private val serverDir get() = File(filesDir, "servers/$profileId")
    private val folder get() = File(serverDir, target.folder)
    /** Project id to installed file name. */
    private val record get() = getSharedPreferences("content_$profileId", MODE_PRIVATE)

    private fun installedIds(): Set<String> =
        record.all.filter { (_, name) -> name is String && File(folder, name).isFile }.keys

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: createRow()
            val item = items[position]
            val image = row.getChildAt(0) as ImageView
            val text = row.getChildAt(1) as LinearLayout
            val installed = record.getString(item.id, null)?.let { File(folder, it).isFile } == true
            (text.getChildAt(0) as TextView).text = item.title + if (installed) "  ✓" else ""
            (text.getChildAt(1) as TextView).text = item.description
            (text.getChildAt(2) as TextView).text = item.author + "  ·  " + count(item.downloads) + " downloads"
            showIcon(image, item.iconUrl)
            return row
        }
    }

    private fun createRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        addView(ImageView(context), LinearLayout.LayoutParams(dp(52), dp(52)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(label(15f, Color.WHITE))
            addView(label(12f, Color.rgb(197, 207, 221)).apply { maxLines = 2 })
            addView(label(11f, MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun showIcon(view: ImageView, url: String) {
        view.tag = url
        val cached = icons.get(url)
        if (cached != null) {
            view.setImageBitmap(cached)
            return
        }
        view.setImageResource(android.R.drawable.ic_menu_gallery)
        if (url.isBlank()) return
        iconLoader.execute {
            val bitmap = try {
                PluginCatalog.icon(url)?.let { bytes ->
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= dp(52)) sample *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample })
                }
            } catch (_: Exception) { null }
            if (bitmap != null) runOnUiThread {
                icons.put(url, bitmap)
                if (view.tag == url) view.setImageBitmap(bitmap)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_PROFILE).orEmpty()
        if (!id.matches(Regex("[a-z0-9_-]{1,32}"))) {
            finish()
            return
        }
        profileId = id
        val prefs = getSharedPreferences("profile_$id", MODE_PRIVATE)
        val software = prefs.getString("software", "CUSTOM") ?: "CUSTOM"
        gameVersion = prefs.getString("version", "").orEmpty()

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(12, 15, 22))
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        header.addView(button("‹ Back") { finish() })
        setContentView(page)

        val supported = PluginRules.target(software)
        if (supported == null) {
            page.addView(header)
            page.addView(label(15f, Color.WHITE).apply {
                text = "Plugins need a Paper or Purpur server, and mods need Fabric or Forge. " +
                    "This profile isn't set up as one of those. Use Setup → Download software first."
                setPadding(dp(18), dp(18), dp(18), dp(18))
            })
            return
        }
        target = supported

        header.addView(label(19f, Color.WHITE).apply {
            text = target.noun
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button("Installed") { showInstalled() })
        page.addView(header)

        search = EditText(this).apply {
            hint = "Search " + target.noun.lowercase()
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(MUTED)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, action, event ->
                val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (action == EditorInfo.IME_ACTION_SEARCH || enter) {
                    load(true)
                    true
                } else false
            }
        }
        val searchRow = LinearLayout(this).apply { setPadding(dp(10), 0, dp(10), 0) }
        searchRow.addView(search, LinearLayout.LayoutParams(0, -2, 1f))
        searchRow.addView(button("Search") { load(true) })
        page.addView(searchRow)

        chips = LinearLayout(this).apply { setPadding(dp(8), 0, dp(8), 0) }
        page.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })
        showChips()

        val filters = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
        }
        val sorts = listOf("Most downloaded" to "downloads", "Best match" to "relevance",
            "Recently updated" to "updated", "Newest" to "newest")
        filters.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@PluginBrowserActivity,
                android.R.layout.simple_spinner_dropdown_item, sorts.map { it.first })
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (sorts[position].second != sort) {
                        sort = sorts[position].second
                        load(true)
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        filters.addView(CheckBox(this).apply {
            text = "Only for $gameVersion"
            setTextColor(Color.WHITE)
            isChecked = matchVersion
            setOnCheckedChangeListener { _, checked ->
                matchVersion = checked
                load(true)
            }
        })
        page.addView(filters)

        summary = label(11f, MUTED).apply { setPadding(dp(14), dp(2), dp(14), dp(4)) }
        page.addView(summary)
        val list = ListView(this)
        more = button("Load more") { load(false) }
        list.addFooterView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(more)
        })
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> items.getOrNull(position)?.let { choose(it) } }
        page.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        load(true)
    }

    override fun onDestroy() {
        iconLoader.shutdownNow()
        super.onDestroy()
    }

    private fun showChips() {
        chips.removeAllViews()
        (listOf<String?>(null) + PluginRules.categories(target)).forEach { value ->
            val chip = button(value?.let { PluginRules.title(it) } ?: "All") {
                category = value
                showChips()
                load(true)
            }
            if (value == category) chip.background = rounded(Color.rgb(221, 70, 82))
            chips.addView(chip)
        }
    }

    private fun gameFilter() = if (matchVersion) gameVersion.ifBlank { null } else null

    private fun load(fresh: Boolean) {
        if (!::summary.isInitialized) return
        // Only the newest request may update the list.
        val request = ++generation
        val query = search.text.toString().trim()
        val wanted = category
        val version = gameFilter()
        val order = sort
        if (fresh) {
            items.clear()
            total = 0
            adapter.notifyDataSetChanged()
        }
        val offset = items.size
        summary.text = "Loading…"
        more.visibility = View.GONE
        Thread {
            val result = runCatching { PluginCatalog.search(target, query, wanted, version, order, offset) }
            runOnUiThread {
                if (request != generation || isDestroyed) return@runOnUiThread
                result.onSuccess { found ->
                    total = found.total
                    items.addAll(found.items.filter { new -> items.none { it.id == new.id } })
                    adapter.notifyDataSetChanged()
                    summary.text = if (items.isEmpty()) {
                        "Nothing found. Try another category, or untick the version filter."
                    } else "Showing ${items.size} of $total"
                    more.visibility = if (found.items.isNotEmpty() && items.size < total) View.VISIBLE else View.GONE
                }.onFailure {
                    summary.text = "Could not load: " + it.message
                    more.text = "Try again"
                    more.visibility = View.VISIBLE
                }
                if (result.isSuccess) more.text = "Load more"
            }
        }.start()
    }

    private fun choose(item: PluginCatalog.Item) {
        if (busy) return
        busy = true
        val version = gameFilter()
        toast("Checking versions…")
        Thread {
            val result = runCatching { PluginCatalog.releases(item.id, target, version) }
            runOnUiThread {
                busy = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { releases -> showDetails(item, releases.take(30), version) }
                    .onFailure { toast("Could not load versions: " + it.message) }
            }
        }.start()
    }

    private fun showDetails(item: PluginCatalog.Item, releases: List<PluginCatalog.Release>, version: String?) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        body.addView(label(13f, Color.WHITE).apply { text = item.description })
        val dialog = AlertDialog.Builder(this).setTitle(item.title).setView(body).setNegativeButton("Close", null)
        if (releases.isEmpty()) {
            body.addView(label(13f, MUTED).apply {
                text = "No version works with this server. Untick the version filter to see others."
                setPadding(0, dp(12), 0, 0)
            })
        } else {
            val picker = Spinner(this).apply {
                adapter = ArrayAdapter(this@PluginBrowserActivity, android.R.layout.simple_spinner_dropdown_item,
                    releases.map { it.number + if (it.type == "release") "" else " (" + it.type + ")" })
                setSelection(releases.indexOf(PluginCatalog.preferred(releases)))
            }
            body.addView(label(11f, MUTED).apply {
                text = "Version. Required add-ons are installed too."
                setPadding(0, dp(12), 0, 0)
            })
            body.addView(picker)
            dialog.setPositiveButton("Install") { _, _ ->
                install(item, releases[picker.selectedItemPosition], version)
            }
        }
        dialog.show()
    }

    private fun serverStopped(): Boolean {
        val state = profileRuntimeState(this, profileId)
        if (state != "RUNNING" && state != "RESTARTING") return true
        AlertDialog.Builder(this).setTitle("Stop the server first")
            .setMessage("Add or remove " + target.noun.lowercase() + " while the server is stopped.")
            .setPositiveButton("OK", null).show()
        return false
    }

    private fun install(item: PluginCatalog.Item, chosen: PluginCatalog.Release, version: String?) {
        if (busy || !serverStopped()) return
        busy = true
        summary.text = "Installing ${item.title}…"
        val destination = folder
        val store = record
        val known = installedIds()
        // Requirements must suit this server even when browsing other versions.
        val serverVersion = gameVersion.ifBlank { null }
        fun checkStopped() {
            val state = profileRuntimeState(this, profileId)
            if (state == "RUNNING" || state == "RESTARTING") {
                throw java.io.IOException("The server was started. Stop it and try again.")
            }
        }
        Thread {
            val result = runCatching {
                PluginCatalog.identify(destination).forEach { (project, name) ->
                    store.edit().putString(project, name).apply()
                }
                val installed = known + store.all.filter { (_, name) -> name is String && File(destination, name).isFile }.keys
                val steps = PluginCatalog.plan(chosen, target, serverVersion, installed)
                steps.forEach { release ->
                    checkStopped()
                    val old = store.getString(release.projectId, null)
                    val file = PluginCatalog.download(release, destination, old) { checkStopped() }
                    // Two versions of one plugin would both load, so drop the one being replaced.
                    if (old != null && old != file.name && PluginRules.safeFileName(old)) {
                        checkStopped()
                        val previous = File(destination, old)
                        if (previous.exists() && !previous.delete()) {
                            file.delete()
                            throw java.io.IOException("Could not remove the old file $old")
                        }
                    }
                    store.edit().putString(release.projectId, file.name).apply()
                }
                steps.size
            }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                adapter.notifyDataSetChanged()
                result.onSuccess { count ->
                    summary.text = "Installed ${item.title}" +
                        (if (count > 1) " and ${count - 1} required add-on(s)" else "") +
                        ". Start the server to load it."
                }.onFailure { summary.text = "Install failed: " + it.message }
            }
        }.start()
    }

    private fun showInstalled() {
        val files = folder.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".jar", true) }
            .sortedBy { it.name.lowercase() }
        val dialog = AlertDialog.Builder(this).setTitle("Installed ${target.noun.lowercase()} (${files.size})")
            .setNegativeButton("Close", null)
        if (files.isEmpty()) dialog.setMessage("Nothing installed yet.")
        else dialog.setItems(files.map { it.name }.toTypedArray()) { _, which -> confirmRemove(files[which]) }
        dialog.show()
    }

    private fun confirmRemove(file: File) {
        AlertDialog.Builder(this).setTitle("Remove ${file.name}?")
            .setMessage("Its settings folder is kept. Other add-ons that require it will stop working.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ ->
                if (busy || !serverStopped()) return@setPositiveButton
                if (file.delete()) {
                    val editor = record.edit()
                    record.all.filterValues { it == file.name }.keys.forEach { editor.remove(it) }
                    editor.apply()
                    adapter.notifyDataSetChanged()
                    toast("Removed")
                } else toast("Could not remove the file")
            }.show()
    }

    private fun count(value: Long) = when {
        value >= 1_000_000 -> "%.1fM".format(value / 1_000_000.0)
        value >= 1_000 -> "%.1fK".format(value / 1_000.0)
        else -> value.toString()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun label(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        setTextColor(color)
    }

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(14).toFloat()
    }

    private fun button(title: String, onClick: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        textSize = 13f
        setTextColor(Color.WHITE)
        background = rounded(Color.rgb(31, 38, 52))
        stateListAnimator = null
        setPadding(dp(14), 0, dp(14), 0)
        layoutParams = LinearLayout.LayoutParams(-2, dp(44)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        setOnClickListener { onClick() }
    }

    companion object {
        const val EXTRA_PROFILE = "profileId"
        private val MUTED = Color.rgb(150, 163, 182)
    }
}
