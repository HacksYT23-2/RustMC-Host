package dev.rustmchost

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/** The update area: check for a new release, read its notes and install it. */
class UpdateActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var notes: TextView
    private lateinit var checkButton: Button
    private lateinit var installButton: Button
    private var release: UpdateChecker.Release? = null
    private var busy = false
    private var resumed = false
    private var pendingConfirm: Intent? = null

    private val installResult = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (val code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    // Android blocks the dialog while the app is in the background.
                    if (confirm != null) {
                        if (resumed) startActivity(confirm) else pendingConfirm = confirm
                    }
                    finishInstall("Confirm the update in the Android dialog.")
                }
                PackageInstaller.STATUS_SUCCESS -> finishInstall("Update installed.")
                PackageInstaller.STATUS_FAILURE_ABORTED -> finishInstall("Update cancelled.")
                PackageInstaller.STATUS_FAILURE_CONFLICT -> finishInstall(
                    "Android refused the update because it is signed with a different key from the installed app. " +
                        "Export your backups first: uninstalling the app deletes your servers and worlds."
                )
                else -> finishInstall(
                    "Install failed ($code): " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        fun label(value: String, size: Float, color: Int) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            setPadding(0, dp(6), 0, dp(6))
        }
        fun button(value: String, action: () -> Unit) = Button(this).apply {
            text = value
            isAllCaps = false
            setOnClickListener { action() }
        }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(28))
        }
        page.addView(button("‹ Back") { leave() }, LinearLayout.LayoutParams(-2, -2))
        page.addView(label("Updates", 24f, Color.WHITE))
        page.addView(label("Installed version: " + UpdateChecker.installedVersion(this), 13f, Color.LTGRAY))
        status = label("", 14f, Color.WHITE)
        page.addView(status)
        installButton = button("Download and install") { install() }.apply { visibility = View.GONE }
        page.addView(installButton)
        checkButton = button("Check for updates") { check() }
        page.addView(checkButton)
        page.addView(button("View releases on GitHub") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.RELEASES_PAGE)))
            } catch (_: Exception) {
                status.text = "No browser found. Visit " + UpdateChecker.RELEASES_PAGE
            }
        })
        notes = label("", 12f, Color.LTGRAY).apply { setTextIsSelectable(true) }
        page.addView(notes)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(12, 15, 22))
            addView(page)
        })

        val filter = IntentFilter(ACTION_INSTALL_RESULT)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installResult, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(installResult, filter)
        check()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        pendingConfirm?.let {
            pendingConfirm = null
            startActivity(it)
        }
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    @Deprecated("Activity back handling")
    override fun onBackPressed() = leave()

    private fun leave() {
        if (busy) status.text = "Please wait for the update to finish downloading." else finish()
    }

    override fun onDestroy() {
        unregisterReceiver(installResult)
        super.onDestroy()
    }

    private fun check() {
        if (busy) return
        setBusy(true)
        status.text = "Checking for updates…"
        Thread {
            val result = runCatching { UpdateChecker.latest() }
            runOnUiThread {
                setBusy(false)
                result.onSuccess { found ->
                    release = found?.takeIf { UpdateChecker.isNewer(this, it) }
                    val update = release
                    installButton.visibility = if (update == null) View.GONE else View.VISIBLE
                    status.text = if (update == null) "You have the latest version."
                        else "Version ${update.version} is available."
                    notes.text = update?.notes.orEmpty()
                    UpdatePrefs.remember(this, update?.version)
                }.onFailure { status.text = "Could not check for updates: " + it.message }
            }
        }.start()
    }

    private fun install() {
        val update = release ?: return
        if (busy) return
        // Installing replaces the app process, which would kill running servers mid-write.
        if (anyServerRunning()) {
            AlertDialog.Builder(this).setTitle("Stop your servers first")
                .setMessage("Updating closes the app. Stop every running server so its world is saved.")
                .setPositiveButton("OK", null).show()
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            status.text = "Allow RustMC Host to install updates, then tap Download and install again."
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        setBusy(true)
        status.text = "Downloading ${update.version}…"
        Thread {
            try {
                val apk = UpdateChecker.download(this, update) { percent ->
                    runOnUiThread { status.text = "Downloading ${update.version}… $percent%" }
                }
                // A server may have started during the download.
                if (anyServerRunning()) throw IllegalStateException("A server is running. Stop it and try again.")
                commit(apk)
            } catch (e: Exception) {
                runOnUiThread { finishInstall("Update failed: " + e.message) }
            }
        }.start()
    }

    private fun commit(apk: File) {
        val installer = packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(packageName)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("update.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                // The installer fills in the result extras, so the intent must be mutable.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val callback = PendingIntent.getBroadcast(
                    this, id, Intent(ACTION_INSTALL_RESULT).setPackage(packageName), flags
                )
                session.commit(callback.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        } finally {
            apk.delete()
        }
    }

    private fun anyServerRunning(): Boolean =
        File(filesDir, "servers").listFiles().orEmpty().any {
            profileRuntimeState(this, it.name) in listOf("RUNNING", "RESTARTING")
        }

    private fun finishInstall(message: String) {
        setBusy(false)
        status.text = message
    }

    private fun setBusy(value: Boolean) {
        busy = value
        checkButton.isEnabled = !value
        installButton.isEnabled = !value
    }

    private companion object {
        const val ACTION_INSTALL_RESULT = "dev.rustmchost.INSTALL_RESULT"
    }
}

/** Remembers the last check so the home screen can show a notice without asking GitHub every time. */
object UpdatePrefs {
    private const val DAY = 24L * 60 * 60 * 1000
    private fun prefs(context: Context) = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    fun remember(context: Context, version: String?) {
        prefs(context).edit().putString("available", version)
            .putLong("checked", System.currentTimeMillis()).apply()
    }

    fun due(context: Context) = System.currentTimeMillis() - prefs(context).getLong("checked", 0) !in 0..DAY

    /** The newer version seen at the last check, if it is still newer than what is installed. */
    fun available(context: Context): String? {
        val version = prefs(context).getString("available", null) ?: return null
        val installed = UpdateChecker.installedVersion(context)
        return version.takeIf {
            Versions.valid(it) && Versions.valid(installed) && Versions.compare(it, installed) > 0
        }
    }
}
