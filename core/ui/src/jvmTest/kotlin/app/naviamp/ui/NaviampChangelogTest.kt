package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2131FixesArtistTopTracksAndNowPlayingActionSpacing() {
        val about = NaviampAboutUi()
        assertEquals("v2.13.1", about.version)
        assertEquals("69", about.buildNumber)
        assertEquals(listOf("Bug fixes", "Known issues"), about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val fixes = sections.getValue("Bug fixes")
        assertEquals(2, fixes.size)
        assertTrue(fixes[0].startsWith("Artist pages show the artist's top tracks") && fixes[0].contains("similar artists") &&
            fixes[0].contains("Offline"))
        assertTrue(fixes[1].contains("Now Playing") && fixes[1].contains("collapse button"))
        val known = sections.getValue("Known issues")
        assertTrue(known.first().contains("Naviamp Connect is beta") && known.first().contains("iPhone"))
        assertTrue(known.any { it.contains("Library → Albums") })
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") })
    }
}
