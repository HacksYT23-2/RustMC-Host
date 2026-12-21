package dev.rustmchost

import android.content.Context

/**
 * Minecraft-to-Java compatibility and device package availability.
 *
 * HostCraft currently publishes Android JREs for Java 8, 17, 21 and 25.
 * Java 22 remains a manually supplied option because the HostCraft release
 * catalog does not publish a Java 22 archive.
 */
object JavaRuntimeSupport {
    val supportedMajors = listOf(8, 17, 21, 22, 25)
    val manualOnlyMajors = setOf(22)

    fun isDownloadableOn(major: Int, architecture: String): Boolean {
        return when (major) {
            8, 17, 21 -> architecture in setOf("arm", "aarch64", "x86", "x86_64")
            25 -> architecture in setOf("arm", "aarch64", "x86_64")
            else -> false
        }
    }

    fun downloadableMajorsOn(architecture: String): List<Int> =
        supportedMajors.filter { isDownloadableOn(it, architecture) }

    /**
     * Keep a currently-selected legacy/manual major visible so users can repair
     * or change old profiles, but do not offer unavailable packages as downloads.
     */
    fun selectableMajors(context: Context, selectedMajor: Int? = null): List<Int> {
        val architecture = RuntimeInstaller.runtimeArch(context)
        val downloadable = downloadableMajorsOn(architecture).toSet()
        // Include all known majors and a profile's custom major for manual runtime import.
        return (supportedMajors + (selectedMajor?.let { listOf(it) } ?: emptyList()))
            .distinct()
            .filter { it in downloadable || it in manualOnlyMajors || it == selectedMajor || it in supportedMajors }
            .sorted()
    }

    fun downloadStatus(major: Int, architecture: String): String =
        if (isDownloadableOn(major, architecture)) {
            "Download available for $architecture"
        } else {
            unavailablePackageMessage(major, architecture)
        }

    fun recommendedMajor(minecraftVersion: String): Int? {
        val value = minecraftVersion.trim()
        // Mojang version families are 1.x through 1.21 and calendar versions
        // 26.x onward. Do not infer Java for snapshots or unrecognized formats.
        val match = Regex("^(\\d+)\\.(\\d+)(?:\\.(\\d+))?$").find(value) ?: return null
        val first = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        val patch = match.groupValues[3].toIntOrNull() ?: 0
        return when {
            first == 26 && minor >= 1 -> 25
            first == 26 -> null
            first != 1 || minor > 21 -> null
            minor > 20 || (minor == 20 && patch >= 5) -> 21
            minor >= 18 -> 17
            // Minecraft 1.17 requires Java 16; Java 17 is the available
            // supported runtime and is the recommended compatible choice.
            minor == 17 -> 17
            else -> 8
        }
    }

    fun minimumRequirementText(minecraftVersion: String): String {
        val value = minecraftVersion.trim()
        val match = Regex("^(\\d+)\\.(\\d+)(?:\\.(\\d+))?").find(value)
            ?: return "Minecraft version not recognized. Choose Java manually."
        val first = match.groupValues[1].toIntOrNull() ?: return "Minecraft version not recognized."
        val minor = match.groupValues[2].toIntOrNull() ?: return "Minecraft version not recognized."
        val patch = match.groupValues[3].toIntOrNull() ?: 0
        return when {
            first == 26 -> "Java 25 required by Minecraft 26.1 and newer"
            first > 26 || first != 1 -> "This Minecraft version family is not recognized. Choose Java manually."
            minor > 20 || (minor == 20 && patch >= 5) ->
                "Java 21 required by Minecraft 1.20.5–1.21.x"
            minor >= 18 -> "Java 17 required by Minecraft 1.18–1.20.4"
            minor == 17 -> "Java 16 minimum for Minecraft 1.17; bundled Java 17 is recommended"
            minor >= 12 -> "Java 8 required by Minecraft 1.12–1.16.5"
            else -> "Java 8 is the oldest bundled runtime; very old Minecraft versions may need an older Java runtime"
        }
    }

    fun isTooOld(selectedMajor: Int, minecraftVersion: String): Boolean {
        val required = recommendedMajor(minecraftVersion) ?: return false
        return selectedMajor < required
    }

    fun unavailablePackageMessage(major: Int, architecture: String): String {
        return when {
            major == 22 ->
                "Java 22 is manual-only. Place an Android-compatible Java 22 runtime in the profile runtime folder shown by the Java manager."
            major == 25 && architecture == "x86" ->
                "The HostCraft Android runtime catalog does not publish Java 25 for 32-bit x86. Java 25 is required by Minecraft 26.1 and newer, so this device ABI cannot run those versions with the bundled runtime."
            else ->
                "Java $major is not published for the $architecture Android ABI in the current HostCraft runtime catalog."
        }
    }
}
