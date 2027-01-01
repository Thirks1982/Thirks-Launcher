package dev.thirks.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LauncherUpdatesTest {
    @Test fun numericVersionsSelectTheCorrectStableRelease() {
        assertEquals("0.1.100", newerRelease("0.1.99", "v0.1.100")?.version)
        assertEquals("1.0.0", newerRelease("0.999.999", "v1.0.0")?.version)
        assertNull(newerRelease("0.1.14", "v0.1.14"))
        assertNull(newerRelease("0.1.14", "v0.1.9"))
    }

    @Test fun rejectsPreviewAndMalformedTags() {
        for (tag in listOf("v0.2.0-beta", "0.2.0", "v00.2.0", "v0.2.1000", "v0.2.0/asset")) {
            assertNull(newerRelease("0.1.14", tag))
        }
    }

    @Test fun releaseLinksPointToTheOfficialVersionedAsset() {
        assertEquals("https://github.com/Thirks1982/Thirks-Launcher/releases/download/v0.1.15/ThirksLauncher-0.1.15.apk",
            newerRelease("0.1.14", "v0.1.15")?.assetUrl)
    }
}
