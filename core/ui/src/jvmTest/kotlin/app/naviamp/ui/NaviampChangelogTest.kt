package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2140LeadsWithTheImmersiveArtistPageAndBluetoothPause() {
        val about = NaviampAboutUi()
        assertEquals("v2.14.0", about.version)
        assertEquals("73", about.buildNumber)
        assertEquals(listOf("Features", "Improvements", "Bug fixes", "Upgrade notes", "Known issues"),
            about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val features = sections.getValue("Features")
        assertTrue(features[0].contains("Immersive artist page") && features[0].contains("logo") &&
            features[0].contains("Android TV") && features[0].contains("fanart.tv"))
        assertTrue(features[1].contains("Bluetooth") && features[1].contains("Resume when audio output reconnects") &&
            features[1].contains("any supported external audio device connects within 30 minutes"))
        // Voice requests are a minor feature for this release, so they come last.
        assertTrue(features.last().contains("Google Assistant") && features.last().contains("Siri"))
        val improvements = sections.getValue("Improvements")
        assertTrue(improvements[0].startsWith("Add to playlists opens at once"))
        assertTrue(improvements.any { it.contains("When possible, Naviamp reuses the playback stream") && it.contains("waveform") })
        assertTrue(improvements.any { it.contains("at most 3 times") && it.contains("store or package manager") })
        assertTrue(improvements.any { it.contains("Screen readers") && it.contains("Reduce motion") })
        assertTrue(improvements.any { it.contains("Titel") })
        val fixes = sections.getValue("Bug fixes")
        assertTrue(fixes[0].contains("Add to playlists") && fixes[0].contains("mobile connection"))
        assertTrue(fixes.any { it.contains("track counts, album lengths and smart playlist templates appear in your language") })
        assertTrue(fixes.any { it.contains("Shuffle button") && it.contains("like Repeat") })
        assertTrue(fixes.any { it.contains("waveform no longer stays") })
        assertTrue(fixes.any { it.contains("mini player") && it.contains("Offline Mode off") })
        assertTrue(fixes.any { it.contains("pull-to-refresh arrow") })
        assertTrue(fixes.any { it.contains("title bar follows Dark mode") })
        assertTrue(fixes.any { it.contains("Save changes") })
        val known = sections.getValue("Known issues")
        assertTrue(known.first().contains("Gemini") && known.first().contains("Google Assistant"))
        assertTrue(known.any { it.contains("Naviamp Connect is beta") && it.contains("iPhone") })
        assertTrue(known.any { it.contains("Library → Albums") })
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") && it.contains("Siri") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") })
    }
}
