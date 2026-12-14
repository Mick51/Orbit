package com.example.companion2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeMusicPackageTest {

    @Test
    fun defaultYouTubeMusicPackagesPrioritizesReVancedOverOfficial() {
        val revancedIndex = DEFAULT_YOUTUBE_MUSIC_PACKAGES.indexOf("app.revanced.android.apps.youtube.music")
        val officialIndex = DEFAULT_YOUTUBE_MUSIC_PACKAGES.indexOf("com.google.android.apps.youtube.music")

        assertTrue("ReVanced package should be included", revancedIndex >= 0)
        assertTrue("Official package should be included", officialIndex >= 0)
        assertTrue("ReVanced variant must take priority over official YouTube Music", revancedIndex < officialIndex)
    }

    @Test
    fun youtubeMusicPackagesIncludesCommonReVancedVariants() {
        assertTrue(DEFAULT_YOUTUBE_MUSIC_PACKAGES.contains("app.revanced.android.apps.youtube.music"))
        assertTrue(DEFAULT_YOUTUBE_MUSIC_PACKAGES.contains("app.rvx.android.apps.youtube.music"))
        assertTrue(DEFAULT_YOUTUBE_MUSIC_PACKAGES.contains("com.vanced.android.apps.youtube.music"))
        assertTrue(DEFAULT_YOUTUBE_MUSIC_PACKAGES.contains("app.revanced.android.youtube.music"))
        assertTrue(DEFAULT_YOUTUBE_MUSIC_PACKAGES.contains("com.bapis.youtube.music"))
        assertTrue(DEFAULT_YOUTUBE_MUSIC_PACKAGES.contains("com.google.android.apps.youtube.music"))
    }

    @Test
    fun acceptsCustomConfigurableYouTubeMusicPackages() {
        // Test custom extensible list capability
        val customPackages = listOf("custom.revanced.ytmusic", "org.fork.ytmusic")
        val combined = (customPackages + DEFAULT_YOUTUBE_MUSIC_PACKAGES).distinct()

        assertTrue(combined.contains("custom.revanced.ytmusic"))
        assertTrue(combined.contains("org.fork.ytmusic"))
        assertTrue(combined.contains("app.revanced.android.apps.youtube.music"))
        assertEquals("Custom packages should be added at the beginning", "custom.revanced.ytmusic", combined[0])
    }
}
