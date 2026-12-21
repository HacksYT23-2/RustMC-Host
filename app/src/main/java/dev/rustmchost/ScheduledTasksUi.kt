package dev.rustmchost

import android.app.AlertDialog
import android.graphics.Color
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView

internal fun MainActivity.openScheduledTasks() {
    lateinit var showAdd: () -> Unit\n    fun showList() {
        val tasks = ScheduledServerTasks.list(this, activeProfileId)
        val labels = tasks.map { task ->
            (if (task.enabled) "● " else "○ ") + task.title +
                "\nEvery ${task.intervalHours}h · /" + task.command +
                (if (task.lastRunAt > 0L) "\nLast queued: " +
                    java.text.DateFormat.getDateTimeInstance().format(java.util.Date(task.lastRunAt))
                else "\nNot run yet")
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 12, 22, 4)
            addView(TextView(this@openScheduledTasks).apply {
                text = "Recurring commands for profile $activeProfileId. WorkManager may defer runs to protect battery. Tasks only queue commands while the server is already running; they never start a stopped server."
                setTextColor(Color.LTGRAY)
                textSize = 12f
                setPadding(0, 0, 0, 12)
            })
            if (tasks.isEmpty()) addView(TextView(this@openScheduledTasks).apply {
                text = "No scheduled commands yet. Add one for save-all, timed announcements, or routine maintenance."
                setTextColor(Color.WHITE)
            })
        }
        AlertDialog.Builder(this)
            .setTitle("Scheduled server tasks")
            .setView(body)
            .setItems(labels.toTypedArray()) { _, which ->
                val task = tasks[which]
                val options = arrayOf(
                    if (task.enabled) "Pause task" else "Resume task",
                    "Delete task",
                    "View task log"
                )
                AlertDialog.Builder(this).setTitle(task.title)
                    .setItems(options) { _, action ->
                        when (action) {
                            0 -> ScheduledServerTasks.update(this, activeProfileId, task.copy(enabled = !task.enabled))
                            1 -> ScheduledServerTasks.remove(this, activeProfileId, task.id)
                            2 -> {
                                val log = java.io.File(serverDir, ".scheduled-tasks.log")
                                val preview = if (log.isFile) log.readText().takeLast(5000) else "No scheduled task has been delivered yet."
                                AlertDialog.Builder(this).setTitle("Scheduled task history")
                                    .setMessage(preview).setPositiveButton("OK", null).show()
                                return@setItems
                            }
                        }
                        showList()
                    }
                    .setNegativeButton("Back") { _, _ -> showList() }
                    .show()
            }
            .setPositiveButton("Add task") { _, _ -> showAddScheduledTaskDialog() }
            .setNegativeButton("Close", null)
            .show()
    }

    fun placeholder() = Unit
    showList()
}

private fun MainActivity.showAddScheduledTask() = Unit

internal fun MainActivity.showAddScheduledTaskDialog() {
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    val title = EditText(this).apply {
        hint = "Task name (example: Daily world save)"
        setSingleLine(true)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.LTGRAY)
    }
    val command = EditText(this).apply {
        hint = "Minecraft command (example: save-all flush)"
        setSingleLine(true)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.LTGRAY)
        setText("save-all flush")
    }
    val intervals = listOf(1, 2, 4, 6, 12, 24)
    val interval = Spinner(this).apply {
        adapter = ArrayAdapter(
            this@showAddScheduledTaskDialog,
            android.R.layout.simple_spinner_dropdown_item,
            intervals.map { "Every $it hour(s)" }
        )
        setSelection(intervals.lastIndex)
    }
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(12), dp(20), dp(8))
        addView(TextView(this@showAddScheduledTaskDialog).apply {
            text = "Task name"
            setTextColor(Color.LTGRAY)
        })
        addView(title)
        addView(TextView(this@showAddScheduledTaskDialog).apply {
            text = "Command (without the leading /)"
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(12), 0, 0)
        })
        addView(command)
        addView(TextView(this@showAddScheduledTaskDialog).apply {
            text = "Repeat interval"
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(12), 0, 0)
        })
        addView(interval)
        addView(TextView(this@showAddScheduledTaskDialog).apply {
            text = "Commands run with the server console's permissions. Only create commands you trust. Android may delay background work; this is not an exact-time scheduler."
            textSize = 11f
            setTextColor(Color.rgb(170, 180, 196))
            setPadding(0, dp(12), 0, 0)
        })
    }
    val dialog = AlertDialog.Builder(this).setTitle("Add scheduled task")
        .setView(form).setNegativeButton("Cancel", null)
        .setPositiveButton("Save", null).create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val taskName = title.text.toString().trim()
            val taskCommand = command.text.toString().trim()
            if (taskName.isBlank() || taskName.length > 48) {
                title.error = "Enter a name up to 48 characters"
                return@setOnClickListener
            }
            if (taskCommand.isBlank() || taskCommand.length > 256 ||
                taskCommand.contains('\n') || taskCommand.contains('\r') ||
                taskCommand.contains('\u0000')) {
                command.error = "Enter one command, up to 256 characters"
                return@setOnClickListener
            }
            try {
                ScheduledServerTasks.add(
                    this, activeProfileId, taskName, taskCommand,
                    intervals[interval.selectedItemPosition]
                )
                dialog.dismiss()
                openScheduledTasks()
            } catch (e: Exception) {
                command.error = e.message ?: "Could not save task"
            }
        }
    }
    dialog.show()
}

