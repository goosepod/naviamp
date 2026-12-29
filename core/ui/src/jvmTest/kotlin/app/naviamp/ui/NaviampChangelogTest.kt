package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2143LeadsWithTheAlbumsCrashFix() {
        val about = NaviampAboutUi()
        assertEquals("v2.14.3", about.version)
        assertEquals("76", about.buildNumber)
        assertEquals(listOf("Bug fixes", "Upgrade notes", "Known issues"), about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val fixes = sections.getValue("Bug fixes")
        assertEquals(2, fixes.size)
        assertTrue(fixes[0].contains("Library → Albums") && fixes[0].contains("Android") && fixes[0].contains("favorite"))
        assertTrue(fixes[1].contains("playlist") && fixes[1].contains("album cover"))
        val upgrade = sections.getValue("Upgrade notes")
        assertTrue(upgrade[0].contains("MSI or EXE") && upgrade[0].contains("device-identity.json") &&
            upgrade[0].contains("before you upgrade"))
        assertTrue(upgrade[1].contains("do not need to clear"))
        val known = sections.getValue("Known issues")
        assertTrue(known[0].contains("Android 14 emulator") && known[0].contains("pause"))
        assertTrue(known.any { it.contains("Gemini") && it.contains("Google Assistant") })
        assertTrue(known.any { it.contains("Naviamp Connect is beta") && it.contains("iPhone") })
        assertTrue(known.none { it.contains("Library → Albums") })
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") && it.contains("Siri") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") })
    }
}
