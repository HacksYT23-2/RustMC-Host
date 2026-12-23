package dev.rustmchost

import android.content.Context

data class TrackedModProject(
    val projectId: String,
    val title: String,
    val projectType: String,
    val gameVersion: String,
    val loader: String,
    val installedVersion: String,
    val fileName: String
)

object ModUpdateTracker {
    private const val KEY = "trackedModrinthProjects"

    fun list(context: Context, profileId: String): List<TrackedModProject> {
        val raw = context.getSharedPreferences("profile_$profileId", Context.MODE_PRIVATE)
            .getString(KEY, "[]") ?: "[]"
        return try {
            val array = org.json.JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val entry = TrackedModProject(
                    projectId = item.optString("projectId"),
                    title = item.optString("title"),
                    projectType = item.optString("projectType"),
                    gameVersion = item.optString("gameVersion"),
                    loader = item.optString("loader"),
                    installedVersion = item.optString("installedVersion"),
                    fileName = item.optString("fileName")
                )
                if (valid(entry)) entry else null
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun track(
        context: Context,
        profileId: String,
        project: ModrinthClient.Project,
        projectType: String,
        selected: ModrinthClient.FileVersion,
        gameVersion: String,
        loader: String
    ) {
        if (projectType !in setOf("mod", "plugin")) return
        val filename = selected.fileName.substringAfterLast('/').substringAfterLast('\\')
        val entry = TrackedModProject(
            projectId = project.id,
            title = project.title,
            projectType = projectType,
            gameVersion = gameVersion,
            loader = loader,
            installedVersion = selected.versionNumber,
            fileName = filename
        )
        require(valid(entry)) { "Invalid Modrinth update tracking record" }
        val entries = list(context, profileId).filterNot { it.projectId == entry.projectId } + entry
        save(context, profileId, entries)
    }

    fun updateInstalledVersion(context: Context, profileId: String, updated: TrackedModProject) {
        save(context, profileId, list(context, profileId).map {
            if (it.projectId == updated.projectId) updated else it
        })
    }

    fun remove(context: Context, profileId: String, projectId: String) {
        save(context, profileId, list(context, profileId).filterNot { it.projectId == projectId })
    }

    private fun valid(entry: TrackedModProject): Boolean =
        entry.projectId.matches(Regex("[A-Za-z0-9_-]{1,64}")) &&
            entry.title.isNotBlank() && entry.title.length <= 200 &&
            entry.projectType in setOf("mod", "plugin") &&
            entry.gameVersion.matches(Regex("[0-9A-Za-z._-]{1,32}")) &&
            entry.loader.length <= 32 &&
            entry.installedVersion.isNotBlank() && entry.installedVersion.length <= 80 &&
            entry.fileName.matches(Regex("[A-Za-z0-9._+ -]{1,180}"))

    private fun save(context: Context, profileId: String, entries: List<TrackedModProject>) {
        val array = org.json.JSONArray()
        entries.forEach { entry ->
            require(valid(entry))
            array.put(org.json.JSONObject().apply {
                put("projectId", entry.projectId)
                put("title", entry.title)
                put("projectType", entry.projectType)
                put("gameVersion", entry.gameVersion)
                put("loader", entry.loader)
                put("installedVersion", entry.installedVersion)
                put("fileName", entry.fileName)
            })
        }
        context.getSharedPreferences("profile_$profileId", Context.MODE_PRIVATE)
            .edit().putString(KEY, array.toString()).apply()
    }
}
