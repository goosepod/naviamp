package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2142LeadsWithTheLinuxKeyringFix() {
        val about = NaviampAboutUi()
        assertEquals("v2.14.2", about.version)
        assertEquals("75", about.buildNumber)
        assertEquals(listOf("Bug fixes", "Upgrade notes", "Known issues"), about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val fixes = sections.getValue("Bug fixes")
        assertEquals(2, fixes.size)
        assertTrue(fixes.all { it.startsWith("On Linux") })
        assertTrue(fixes[0].contains("locked or unavailable") && fixes[0].contains("retry"))
        assertTrue(fixes[1].contains("unlock prompt") && fixes[1].contains("saved sign-ins") &&
            fixes[1].contains("only when the open keyring confirms"))
        val upgrade = sections.getValue("Upgrade notes")
        assertTrue(upgrade[0].contains("waits for the keyring") && upgrade[0].contains("sign in again"))
        assertTrue(upgrade[1].contains("MSI or EXE") && upgrade[1].contains("device-identity.json") &&
            upgrade[1].contains("before you upgrade"))
        val known = sections.getValue("Known issues")
        assertTrue(known.first().contains("GNOME Keyring") && known.first().contains("KWallet"))
        assertTrue(known.any { it.contains("Gemini") && it.contains("Google Assistant") })
        assertTrue(known.any { it.contains("Naviamp Connect is beta") && it.contains("iPhone") })
        assertTrue(known.any { it.contains("Library → Albums") })
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") && it.contains("Siri") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") })
    }
}
