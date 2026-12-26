package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2141LeadsWithTheFavoriteArtistFix() {
        val about = NaviampAboutUi()
        assertEquals("v2.14.1", about.version)
        assertEquals("74", about.buildNumber)
        assertEquals(listOf("Bug fixes", "Upgrade notes", "Known issues"), about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val fixes = sections.getValue("Bug fixes")
        assertEquals(2, fixes.size)
        assertTrue(fixes[0].startsWith("Favorite artist now works for every artist") &&
            fixes[0].contains("Removing a favorite") && fixes[0].contains("albums"))
        assertTrue(fixes[1].contains("heart in the Library"))
        val upgrade = sections.getValue("Upgrade notes")
        assertTrue(upgrade[0].contains("MSI or EXE") && upgrade[0].contains("device-identity.json") &&
            upgrade[0].contains("before you upgrade"))
        val known = sections.getValue("Known issues")
        assertTrue(known.first().contains("Gemini") && known.first().contains("Google Assistant"))
        assertTrue(known.any { it.contains("Naviamp Connect is beta") && it.contains("iPhone") })
        assertTrue(known.any { it.contains("Library → Albums") })
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") && it.contains("Siri") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") })
    }
}
