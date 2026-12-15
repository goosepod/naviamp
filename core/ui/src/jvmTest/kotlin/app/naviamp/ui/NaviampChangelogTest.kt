package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2133FixesMaximumQualityDropoutsAndShuffledStartStutter() {
        val about = NaviampAboutUi()
        assertEquals("v2.13.3", about.version)
        assertEquals("71", about.buildNumber)
        assertEquals(listOf("Bug fixes", "Known issues"), about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val fixes = sections.getValue("Bug fixes")
        assertEquals(2, fixes.size)
        assertTrue(fixes[0].startsWith("Playing at Maximum quality no longer drops out") && fixes[0].contains("reads ahead"))
        assertTrue(fixes[1].startsWith("Starting a large playlist on shuffle") && fixes[1].contains("first song") &&
            fixes[1].contains("waveform"))
        val known = sections.getValue("Known issues")
        assertTrue(known.first().contains("Naviamp Connect is beta") && known.first().contains("iPhone"))
        assertTrue(known.any { it.contains("Library → Albums") })
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") })
    }
}
