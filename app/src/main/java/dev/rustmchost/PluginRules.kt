package dev.rustmchost

/** What a server profile can load, and how to ask Modrinth for it. No Android dependencies. */
object PluginRules {
    data class Target(val projectType: String, val folder: String, val loaders: List<String>, val noun: String)

    /** Null when the server software loads neither plugins nor mods. */
    fun target(software: String): Target? = when (software) {
        "PAPER" -> Target("plugin", "plugins", listOf("paper", "spigot", "bukkit"), "Plugins")
        "PURPUR" -> Target("plugin", "plugins", listOf("purpur", "paper", "spigot", "bukkit"), "Plugins")
        "FABRIC" -> Target("mod", "mods", listOf("fabric"), "Mods")
        "FORGE" -> Target("mod", "mods", listOf("forge"), "Mods")
        else -> null
    }

    private val pluginCategories = listOf(
        "management", "utility", "economy", "game-mechanics", "minigame", "social", "optimization",
        "library", "adventure", "mobs", "equipment", "storage", "transportation", "worldgen",
        "decoration", "magic", "technology", "food", "cursed"
    )

    fun categories(target: Target): List<String> =
        if (target.projectType == "plugin") pluginCategories
        else pluginCategories - "minigame"

    fun title(category: String) = category.replace('-', ' ').replaceFirstChar { it.uppercase() }

    /** Modrinth facets: entries inside a group are OR, groups are AND. */
    fun facets(target: Target, category: String?, gameVersion: String?): String {
        val groups = mutableListOf(
            listOf("project_type:${target.projectType}"),
            target.loaders.map { "categories:$it" }
        )
        if (category != null) groups.add(listOf("categories:$category"))
        if (!gameVersion.isNullOrBlank()) groups.add(listOf("versions:$gameVersion"))
        // Mods that only run on the player's computer are useless on a server.
        if (target.projectType == "mod") groups.add(listOf("server_side:required", "server_side:optional"))
        return jsonArray(groups.map { group -> jsonArray(group.map { quote(it) }) })
    }

    fun jsonStrings(values: List<String>) = jsonArray(values.map { quote(it) })

    private fun jsonArray(items: List<String>) = items.joinToString(",", "[", "]")

    private fun quote(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    fun safeFileName(name: String) =
        name.length <= 180 && !name.startsWith(".") && name.endsWith(".jar", true) &&
            name.none { it == '/' || it == '\\' || it.code < 32 }
}
