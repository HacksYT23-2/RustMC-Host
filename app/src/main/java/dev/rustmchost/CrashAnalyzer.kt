package dev.rustmchost

data class CrashFinding(
    val title: String,
    val severity: String,
    val explanation: String,
    val suggestedAction: String,
    val evidence: String
)

object CrashAnalyzer {
    private data class Rule(
        val pattern: Regex,
        val title: String,
        val severity: String,
        val explanation: String,
        val action: String
    )

    private val rules = listOf(
        Rule(
            Regex("OutOfMemoryError|Java heap space|GC overhead limit exceeded", RegexOption.IGNORE_CASE),
            "Java memory exhausted", "HIGH",
            "The Java server process ran out of heap memory or spent too long collecting garbage.",
            "Lower view distance, simulation distance or player load, remove heavy mods, or carefully raise Xmx while leaving RAM for Android."
        ),
        Rule(
            Regex("Address already in use|Failed to bind to port|Perhaps a server is already running", RegexOption.IGNORE_CASE),
            "Server port is unavailable", "HIGH",
            "Minecraft could not bind its configured listening port.",
            "Check the configured server port and make sure another server profile or application is not already using it."
        ),
        Rule(
            Regex("UnsupportedClassVersionError|class file version .* only recognizes", RegexOption.IGNORE_CASE),
            "Java version mismatch", "HIGH",
            "A server library or mod was compiled for a newer Java class-file version than the selected runtime supports.",
            "Check the Minecraft and loader requirements, then select or install a compatible Java runtime."
        ),
        Rule(
            Regex("MixinApplyError|Mixin apply failed|Critical injection failure", RegexOption.IGNORE_CASE),
            "Mod mixin conflict", "HIGH",
            "A mod could not apply one of its bytecode transformations. This commonly indicates an incompatible mod, loader or game version.",
            "Read the first failing mixin and mod name. Update or remove the incompatible mod and verify the loader version."
        ),
        Rule(
            Regex("ModLoadingException|Failed to load mods|Mod .* failed to load", RegexOption.IGNORE_CASE),
            "Mod loading failed", "HIGH",
            "The mod loader reported a mod initialization failure.",
            "Inspect the first mod-loading exception, verify dependencies and make sure every mod targets this Minecraft version and loader."
        ),
        Rule(
            Regex("NoClassDefFoundError|ClassNotFoundException", RegexOption.IGNORE_CASE),
            "Missing Java class or dependency", "MEDIUM",
            "A server component attempted to load a class that was not available.",
            "Check missing dependency messages and install compatible versions of the affected mod, plugin or server library."
        ),
        Rule(
            Regex("CANNOT LINK EXECUTABLE|UnsatisfiedLinkError|dlopen failed|library .* not found", RegexOption.IGNORE_CASE),
            "Native runtime or linker problem", "HIGH",
            "A Java runtime or native library could not be loaded by Android's linker.",
            "Repair the matching-ABI Java runtime, reinstall the app if its native libraries are missing, and avoid mixing ARM and x86 binaries."
        ),
        Rule(
            Regex("ZipException|invalid LOC header|zip END header not found|Central Directory corrupt", RegexOption.IGNORE_CASE),
            "Corrupted archive or JAR", "MEDIUM",
            "A ZIP-based server artifact, mod or library appears incomplete or corrupted.",
            "Delete or replace the affected download from its trusted source. Keep a backup before replacing server files."
        ),
        Rule(
            Regex("You need to agree to the EULA|eula\\.txt.*(false|true)", RegexOption.IGNORE_CASE),
            "Minecraft EULA not accepted", "LOW",
            "The server stopped because its EULA acceptance requirement was not met.",
            "Review the Minecraft EULA and explicitly accept it in RustMC Host settings before starting the server."
        ),
        Rule(
            Regex("Permission denied|EACCES|Operation not permitted", RegexOption.IGNORE_CASE),
            "Filesystem permission failure", "MEDIUM",
            "The runtime or server process could not read, write or execute a required file.",
            "Check the app-private file location, executable permissions and available storage. Reinstall a damaged runtime if needed."
        ),
        Rule(
            Regex("InvalidPluginException|Unsupported API version|Could not load  .*\\.jar", RegexOption.IGNORE_CASE),
            "Plugin compatibility problem", "MEDIUM",
            "A plugin may target a different server API or Minecraft version.",
            "Check the plugin's supported server software and game version, then update or temporarily remove that plugin."
        ),
        Rule(
            Regex("Could not reserve enough space for .* object heap|Unable to allocate", RegexOption.IGNORE_CASE),
            "JVM could not reserve memory", "HIGH",
            "The configured heap or JVM memory reservations exceed what the device can provide.",
            "Reduce Xms and Xmx. Avoid assigning all physical RAM to Java because Android and RustMC Host also need memory."
        )
    )

    fun analyze(logText: String): List<CrashFinding> {
        if (logText.isBlank()) return emptyList()
        val lines = logText.takeLast(50000).lineSequence().toList()
        return rules.mapNotNull { rule ->
            val hit = lines.indexOfLast { rule.pattern.containsMatchIn(it) }
            if (hit < 0) null else CrashFinding(
                title = rule.title,
                severity = rule.severity,
                explanation = rule.explanation,
                suggestedAction = rule.action,
                evidence = lines[hit].trim().take(240)
            )
        }.sortedWith(
            compareBy<CrashFinding> { when (it.severity) { "HIGH" -> 0; "MEDIUM" -> 1; else -> 2 } }
                .thenByDescending { finding ->
                    lines.indexOfLast { it.contains(finding.evidence, ignoreCase = true) }
                }
        )
    }

    fun report(logText: String): String {
        val findings = analyze(logText)
        if (findings.isEmpty()) {
            return if (logText.isBlank()) {
                "No server log found. Start the server to collect diagnostic output."
            } else {
                "No known crash signature matched this log. Review the final log lines manually; automated analysis cannot identify every mod or server failure.\n\n" +
                    logText.takeLast(2200)
            }
        }
        return findings.joinToString("\n\n") { finding ->
            "${finding.severity} · ${finding.title}\n" +
                finding.explanation + "\n" +
                "Suggested action: " + finding.suggestedAction + "\n" +
                "Evidence: " + finding.evidence
        } + "\n\nFindings are heuristic hints, not proof of a single root cause."
    }
}
