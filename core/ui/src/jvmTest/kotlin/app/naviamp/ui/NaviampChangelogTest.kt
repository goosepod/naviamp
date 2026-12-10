package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2132FixesSmartPlaylistsArtistAlbumsAndLinuxOverlays() {
        val about = NaviampAboutUi()
        assertEquals("v2.13.2", about.version)
        assertEquals("70", about.buildNumber)
        assertEquals(listOf("Bug fixes", "Known issues"), about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val fixes = sections.getValue("Bug fixes")
        assertEquals(3, fixes.size)
        assertTrue(fixes[0].startsWith("Smart Playlists you own can be edited again") && fixes[0].contains("reconnect"))
        assertTrue(fixes[1].startsWith("Artist pages show each album once") && fixes[1].contains("libraries you selected"))
        assertTrue(fixes[2].contains("Linux") && fixes[2].contains("Wayland") && fixes[2].contains("other windows"))
        val known = sections.getValue("Known issues")
        assertTrue(known.first().contains("Naviamp Connect is beta") && known.first().contains("iPhone"))
        assertTrue(known.any { it.contains("Library → Albums") })
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") })
    }
}
