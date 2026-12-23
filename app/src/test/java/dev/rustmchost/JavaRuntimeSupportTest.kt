package dev.rustmchost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JavaRuntimeSupportTest {
    @Test
    fun downloadedJavaUsesTheAndroidSystemLinkerForBothProcessWidths() {
        assertEquals("/system/bin/linker", RuntimeInstaller.javaLinkerPath(false))
        assertEquals("/system/bin/linker64", RuntimeInstaller.javaLinkerPath(true))
    }

    @Test
    fun minecraftReleaseRangesMapToCompatibleBundledJava() {
        val cases = mapOf(
            "1.8.9" to 8,
            "1.12.2" to 8,
            "1.16.5" to 8,
            "1.17" to 17,
            "1.17.1" to 17,
            "1.18.2" to 17,
            "1.20.1" to 17,
            "1.20.4" to 17,
            "1.20.5" to 21,
            "1.21" to 21,
            "1.21.11" to 21,
            "26.1" to 25,
            "26.2" to 25
        )
        cases.forEach { (version, expectedMajor) ->
            assertEquals("Minecraft $version", expectedMajor, JavaRuntimeSupport.recommendedMajor(version) ?: -1)
        }
    }

    @Test
    fun unknownVersionDoesNotGuessAJavaMajor() {
        assertNull(JavaRuntimeSupport.recommendedMajor("snapshot-26w01a"))
        assertNull(JavaRuntimeSupport.recommendedMajor("26.0"))
        assertNull(JavaRuntimeSupport.recommendedMajor("27.0"))
        assertNull(JavaRuntimeSupport.recommendedMajor("not-a-version"))
        assertNull(JavaRuntimeSupport.recommendedMajor(""))
    }

    @Test
    fun javaEightSeventeenAndTwentyOneArePublishedForAllHostcraftAbis() {
        val abis = listOf("arm", "aarch64", "x86", "x86_64")
        listOf(8, 17, 21).forEach { major ->
            abis.forEach { abi ->
                assertTrue("Java $major should be downloadable for $abi", JavaRuntimeSupport.isDownloadableOn(major, abi))
            }
        }
    }

    @Test
    fun javaTwentyFiveIsNotPublishedForThirtyTwoBitX86() {
        assertFalse(JavaRuntimeSupport.isDownloadableOn(25, "x86"))
        assertTrue(JavaRuntimeSupport.isDownloadableOn(25, "arm"))
        assertTrue(JavaRuntimeSupport.isDownloadableOn(25, "aarch64"))
        assertTrue(JavaRuntimeSupport.isDownloadableOn(25, "x86_64"))
    }

    @Test
    fun javaTwentyTwoIsManualOnlyAndNotDownloadable() {
        listOf("arm", "aarch64", "x86", "x86_64").forEach { abi ->
            assertFalse(JavaRuntimeSupport.isDownloadableOn(22, abi))
        }
    }

    @Test
    fun lowerRuntimeIsRejectedForNewerMinecraft() {
        assertTrue(JavaRuntimeSupport.isTooOld(17, "1.20.5"))
        assertTrue(JavaRuntimeSupport.isTooOld(21, "26.1"))
        assertFalse(JavaRuntimeSupport.isTooOld(21, "1.21.11"))
        assertFalse(JavaRuntimeSupport.isTooOld(25, "1.20.1"))
    }
}
