package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2134FixesLargePlaylistCrashAndPlasmaTaskbarActivation() {
        val about = NaviampAboutUi()
        assertEquals("v2.13.4", about.version)
        assertEquals("72", about.buildNumber)
        assertEquals(listOf("Bug fixes", "Known issues"), about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val fixes = sections.getValue("Bug fixes")
        assertEquals(2, fixes.size)
        assertTrue(fixes[0].startsWith("Opening a very large playlist") && fixes[0].contains("Android") &&
            fixes[0].contains("open faster"))
        assertTrue(fixes[1].contains("KDE Plasma") && fixes[1].contains("Wayland") && fixes[1].contains("taskbar"))
        val known = sections.getValue("Known issues")
        assertTrue(known.first().contains("Naviamp Connect is beta") && known.first().contains("iPhone"))
        assertTrue(known.any { it.contains("Library → Albums") })
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") })
    }
}
