package dev.rustmchost

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.ScrollView
import android.widget.TextView

internal fun MainActivity.downloadServerSoftware() {
    val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
    val kinds = listOf("Vanilla", "Paper", "Purpur", "Fabric", "Forge")
    val picker = Spinner(this).apply {
        adapter = ArrayAdapter(this@downloadServerSoftware, android.R.layout.simple_spinner_dropdown_item, kinds)
    }
    val mcVersion = EditText(this).apply {
        hint = "Minecraft version (e.g. 1.21.4)"
        setText(version)
        setSingleLine(true)
    }
    val forgeBuild = EditText(this).apply {
        hint = "Forge build (e.g. 47.4.0, Forge only)"
        setSingleLine(true)
    }
    val browseVersions = Button(this).apply {
        text = "Browse all Minecraft versions"
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.rgb(65, 37, 47))
            cornerRadius = 16 * resources.displayMetrics.density
        }
        setOnClickListener {
            browseMinecraftVersions(kinds[picker.selectedItemPosition].uppercase(), mcVersion)
        }
    }
    form.addView(TextView(this).apply { text = "Server software"; setTextColor(Color.WHITE) })
    form.addView(picker)
    form.addView(TextView(this).apply {
        text = "Minecraft version"
        setTextColor(Color.WHITE)
        setPadding(0, 10, 0, 2)
    })
    form.addView(mcVersion)
    form.addView(browseVersions)
    form.addView(forgeBuild)
    AlertDialog.Builder(this).setTitle("Download server software").setView(form)
        .setNegativeButton("Cancel", null).setPositiveButton("Install") { _, _ ->
            val type = kinds[picker.selectedItemPosition].uppercase()
            val gameVersion = mcVersion.text.toString().trim()
            if (gameVersion.isBlank()) { console.text = "Enter a Minecraft version."; return@setPositiveButton }
            val requiredJava = JavaRuntimeSupport.recommendedMajor(gameVersion) ?: javaMajor
            val runtimeMajor = if (javaMajor < requiredJava) requiredJava else javaMajor
            val javaPath = RuntimeInstaller.runtimePath(this, runtimeMajor)
            status.text = "● INSTALLING $type"
            console.text = "Preparing $type $gameVersion and Java $runtimeMajor…"
            Thread {
                try {
                    if (!javaPath.isFile || !javaPath.canExecute()) {
                        if (!RuntimeInstaller.isDownloadableOn(this, runtimeMajor)) {
                            throw IllegalStateException(
                                JavaRuntimeSupport.unavailablePackageMessage(runtimeMajor, RuntimeInstaller.runtimeArch(this))
                            )
                        }
                        RuntimeInstaller.install(this, runtimeMajor) { message ->
                            runOnUiThread { console.text = message }
                        }
                    } else {
                        RuntimeInstaller.verifyInstalledRuntime(this, runtimeMajor) { message ->
                            runOnUiThread { console.text = message }
                        }
                    }
                    val result = ServerSoftwareInstaller.install(
                        this, type, gameVersion, forgeBuild.text.toString().trim(),
                        serverDir, if (type == "FORGE") javaPath else null
                    ) { message -> runOnUiThread { console.text = message } }
                    runOnUiThread {
                        version = result.minecraftVersion
                        javaMajor = runtimeMajor
                        prefs.edit().putString("software", result.software)
                            .putString("forgeId", result.forgeId ?: "").putString("version", version)
                            .putInt("javaMajor", runtimeMajor).apply()
                        writeProperties()
                        status.text = "● $type INSTALLED"
                        refreshProfile()
                        console.text = "$type $version installed with Java $runtimeMajor in ${serverDir.absolutePath}"
                    }
                } catch (e: Exception) {
                    runOnUiThread { status.text = "● DOWNLOAD FAILED"; console.text = "Server software error: ${e.message}" }
                }
            }.start()
        }.show()
}

internal fun MainActivity.browseMinecraftVersions(software: String, target: EditText) {
    val loading = AlertDialog.Builder(this)
        .setTitle("Loading $software versions")
        .setMessage("Fetching the latest version catalog…")
        .setNegativeButton("Cancel", null)
        .create()
    loading.show()
    Thread {
        try {
            val versions = MinecraftVersionCatalog.load(software)
            runOnUiThread {
                loading.dismiss()
                if (versions.isEmpty()) {
                    AlertDialog.Builder(this)
                        .setTitle("No versions found")
                        .setMessage("The $software provider did not return any Minecraft versions.")
                        .setPositiveButton("OK", null)
                        .show()
                    return@runOnUiThread
                }

                val density = resources.displayMetrics.density
                fun dp(value: Int) = (value * density).toInt()
                val content = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                }
                val search = EditText(this).apply {
                    hint = "Search versions (example: 1.20.1 or 1.8.9)"
                    setSingleLine(true)
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    setHintTextColor(Color.rgb(127, 139, 157))
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(Color.rgb(31, 38, 52))
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), Color.rgb(48, 58, 75))
                    }
                }
                val count = TextView(this).apply {
                    text = "${versions.size} versions available from $software"
                    textSize = 11f
                    setTextColor(Color.rgb(170, 180, 196))
                    setPadding(dp(2), dp(8), dp(2), dp(8))
                }
                val list = android.widget.ListView(this).apply {
                    isFastScrollEnabled = true
                    dividerHeight = dp(1)
                }
                val labels = versions.map { "${it.id}  •  ${it.kind}" }.toMutableList()
                val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
                list.adapter = adapter
                list.setOnItemClickListener { _, _, position, _ ->
                    val selected = adapter.getItem(position)?.substringBefore("  •  ").orEmpty()
                    if (selected.isNotBlank()) {
                        target.setText(selected)
                        target.setSelection(target.text.length)
                    }
                    versionPickerDialog?.dismiss()
                }
                content.addView(search, LinearLayout.LayoutParams(-1, dp(50)))
                content.addView(count)
                content.addView(list, LinearLayout.LayoutParams(-1, dp(390)))
                search.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        adapter.filter.filter(s)
                    }
                    override fun afterTextChanged(s: android.text.Editable?) = Unit
                })
                versionPickerDialog = AlertDialog.Builder(this)
                    .setTitle("Minecraft versions · $software")
                    .setView(content)
                    .setNegativeButton("Close", null)
                    .create()
                versionPickerDialog?.show()
                search.requestFocus()
            }
        } catch (e: Exception) {
            runOnUiThread {
                loading.dismiss()
                AlertDialog.Builder(this)
                    .setTitle("Could not load versions")
                    .setMessage("Unable to reach the $software version catalog. Check your internet connection and try again.\n\n${e.message}")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }.start()
}

internal fun MainActivity.importJar() {
    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
    }, 10)
}

internal fun MainActivity.installRuntime() {
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    val deviceInfo = RuntimeInstaller.deviceInfo(this)
    val architecture = deviceInfo.architecture
    val majors = RuntimeInstaller.selectableMajors(this, javaMajor)
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(10), dp(18), dp(8))
    }
    val architectureLabel = when (architecture) {
        "aarch64" -> "aarch64 · ARM64"
        "arm" -> "arm · 32-bit ARM"
        "x86_64" -> "x86_64 · 64-bit Intel/AMD"
        "x86" -> "x86 · 32-bit Intel"
        else -> architecture
    }
    val architectureCard = TextView(this).apply {
        text = "INSTALLED APP RUNTIME ABI\n$architectureLabel"
        textSize = 13f
        setTextColor(Color.WHITE)
        setLineSpacing(dp(3).toFloat(), 1f)
        setPadding(dp(14), dp(13), dp(14), dp(13))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.rgb(35, 27, 37))
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), Color.rgb(92, 47, 57))
        }
    }
    form.addView(architectureCard, LinearLayout.LayoutParams(-1, -2))
    form.addView(TextView(this).apply {
        text = "Android " + deviceInfo.androidRelease + " · API " + deviceInfo.androidApi +
            "\nSupported ABIs: " + deviceInfo.supportedAbis.joinToString()
        textSize = 11f
        setTextColor(Color.rgb(170, 180, 196))
        setPadding(dp(2), dp(8), dp(2), 0)
    })
    form.addView(TextView(this).apply {
        text = "Choose the Java version for this server profile. RustMC Host downloads the matching Android runtime for the detected CPU architecture and verifies its SHA-256 before extraction."
        textSize = 12f
        setTextColor(Color.LTGRAY)
        setPadding(0, dp(12), 0, dp(12))
    })
    val picker = Spinner(this).apply {
        adapter = ArrayAdapter(
            this@installRuntime,
            android.R.layout.simple_spinner_dropdown_item,
            majors.map { major ->
                when {
                    major == 22 -> "Java 22 · manual runtime"
                    !RuntimeInstaller.isDownloadableOn(this@installRuntime, major) -> "Java $major · no package for $architecture"
                    else -> "Java $major"
                }
            }
        )
        setSelection(majors.indexOf(javaMajor).coerceAtLeast(0))
    }
    val runtimeStatus = TextView(this).apply {
        textSize = 12f
        setTextColor(Color.rgb(170, 180, 196))
        setPadding(dp(2), dp(12), dp(2), dp(8))
    }
    fun selectedMajor() = majors[picker.selectedItemPosition.coerceIn(0, majors.lastIndex)]
    fun refreshRuntimeStatus() {
        val major = selectedMajor()
        val java = RuntimeInstaller.runtimePath(this, major)
        val installed = java.isFile && java.canExecute()
        runtimeStatus.text = when {
            installed -> "● Runtime file exists and is executable\n${java.absolutePath}"
            major == 22 -> "Manual only. Put an Android-compatible Java 22 runtime at:\n${java.parentFile?.parentFile?.absolutePath}"
            !RuntimeInstaller.isDownloadableOn(this@installRuntime, major) -> JavaRuntimeSupport.unavailablePackageMessage(major, architecture)
            else -> "Not installed. Select Install & select to download Java $major for $architecture."
        }
    }
    picker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        override fun onItemSelected(
            parent: android.widget.AdapterView<*>?,
            view: android.view.View?,
            position: Int,
            id: Long
        ) = refreshRuntimeStatus()
    }
    form.addView(TextView(this).apply {
        text = "JAVA VERSION"
        textSize = 10f
        setTextColor(Color.rgb(170, 180, 196))
        setPadding(dp(2), dp(12), 0, dp(4))
    })
    form.addView(picker, LinearLayout.LayoutParams(-1, -2))
    form.addView(runtimeStatus)
    form.addView(TextView(this).apply {
        text = "HostCraft packages: Java " + RuntimeInstaller.downloadableMajorsOn(architecture).joinToString(", ") +
            ". Java 22 is manual-only. Java 25 is not published for 32-bit x86."
        textSize = 11f
        setTextColor(Color.rgb(145, 155, 171))
        setPadding(dp(2), dp(6), dp(2), 0)
    })
    refreshRuntimeStatus()

    val dialog = AlertDialog.Builder(this)
        .setTitle("Java runtime manager")
        .setView(ScrollView(this).apply { addView(form) })
        .setNegativeButton("Close", null)
        .setNeutralButton("Use installed", null)
        .setPositiveButton("Install & select", null)
        .create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val major = selectedMajor()
            val java = RuntimeInstaller.runtimePath(this, major)
            if (!java.isFile || !java.canExecute()) {
                runtimeStatus.text = "Java $major is not installed. Install it first."
                return@setOnClickListener
            }
            val selectButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            selectButton.isEnabled = false
            runtimeStatus.text = "Verifying Java $major executable and runtime version…"
            Thread {
                try {
                    RuntimeInstaller.verifyInstalledRuntime(this, major) { message ->
                        runOnUiThread { runtimeStatus.text = message }
                    }
                    runOnUiThread {
                        javaMajor = major
                        prefs.edit().putInt("javaMajor", major).apply()
                        refreshProfile()
                        status.text = "● JAVA $major SELECTED"
                        runtimeStatus.text = "● Java $major passed verification and is selected for profile $activeProfileId."
                        selectButton.isEnabled = true
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        runtimeStatus.text = "Java $major failed verification: ${e.message}"
                        console.text = runtimeStatus.text
                        selectButton.isEnabled = true
                    }
                }
            }.start()
        }
        val installButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        installButton.setOnClickListener {
            val major = selectedMajor()
            val java = RuntimeInstaller.runtimePath(this, major)
            if (!RuntimeInstaller.isDownloadableOn(this@installRuntime, major)) {
                runtimeStatus.text = JavaRuntimeSupport.unavailablePackageMessage(major, architecture)
                return@setOnClickListener
            }
            installButton.isEnabled = false
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = false
            runtimeStatus.text = "Downloading and installing Java $major ($architecture)…"
            status.text = "● INSTALLING JAVA $major"
            Thread {
                try {
                    RuntimeInstaller.install(this, major) { message ->
                        runOnUiThread {
                            console.text = message
                            runtimeStatus.text = message
                        }
                    }
                    runOnUiThread {
                        javaMajor = major
                        prefs.edit().putInt("javaMajor", major).apply()
                        refreshProfile()
                        status.text = "● JAVA $major READY"
                        runtimeStatus.text = "● Java $major ($architecture) installed and selected for this profile.\n${RuntimeInstaller.runtimePath(this, major).absolutePath}"
                        installButton.isEnabled = true
                        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        status.text = "● RUNTIME INSTALL FAILED"
                        runtimeStatus.text = "Install failed: ${e.message}"
                        console.text = "Runtime error: ${e.message}"
                        installButton.isEnabled = true
                        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                    }
                }
            }.start()
        }
    }
    dialog.show()
}
