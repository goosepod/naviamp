package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2122AddsShareableCrashReportsAndKeepsThemPrivate() {
        val about = NaviampAboutUi()
        assertEquals("v2.12.2", about.version)
        assertEquals("67", about.buildNumber)
        assertEquals(listOf("Improvements", "Upgrade notes", "Known issues"), about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val improvements = sections.getValue("Improvements")
        assertEquals(3, improvements.size)
        assertTrue(improvements[0].contains("closes unexpectedly") && improvements[0].contains("crash report"))
        assertTrue(improvements[1].contains("Settings → Debugging") && improvements[1].contains("Share"))
        assertTrue(improvements[2].contains("Debug logging") && improvements[2].contains("server addresses"))
        val upgrade = sections.getValue("Upgrade notes")
        assertTrue(upgrade.any { it.contains("nothing is sent automatically") })
        val known = sections.getValue("Known issues")
        assertTrue(known.first().contains("Library → Albums") && known.first().contains("crash report"))
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") })
    }
}
