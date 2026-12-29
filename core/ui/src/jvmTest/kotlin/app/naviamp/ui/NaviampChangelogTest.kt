package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2142LeadsWithTheSkippingFixAndThenTheLinuxKeyringFix() {
        val about = NaviampAboutUi()
        assertEquals("v2.14.2", about.version)
        assertEquals("75", about.buildNumber)
        assertEquals(listOf("Bug fixes", "Upgrade notes", "Known issues"), about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val fixes = sections.getValue("Bug fixes")
        assertEquals(4, fixes.size)
        assertTrue(fixes[0].contains("skip partway through") && fixes[0].contains("30 seconds"))
        assertTrue(fixes[1].contains("connection drops") && fixes[1].contains("stops on that song"))
        assertTrue(fixes.drop(2).all { it.startsWith("On Linux") })
        assertTrue(fixes[2].contains("locked or unavailable") && fixes[2].contains("retry"))
        assertTrue(fixes[3].contains("unlock prompt") && fixes[3].contains("saved sign-ins") &&
            fixes[3].contains("only when the open keyring confirms"))
        val upgrade = sections.getValue("Upgrade notes")
        assertTrue(upgrade[0].contains("waits for the keyring") && upgrade[0].contains("sign in again"))
        assertTrue(upgrade[1].contains("MSI or EXE") && upgrade[1].contains("device-identity.json") &&
            upgrade[1].contains("before you upgrade"))
        val known = sections.getValue("Known issues")
        assertTrue(known[0].contains("skipping fix") && known[0].contains("Android phone"))
        assertTrue(known[1].contains("GNOME Keyring") && known[1].contains("KWallet"))
        assertTrue(known.any { it.contains("Gemini") && it.contains("Google Assistant") })
        assertTrue(known.any { it.contains("Naviamp Connect is beta") && it.contains("iPhone") })
        assertTrue(known.any { it.contains("Library → Albums") })
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") && it.contains("Siri") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") })
    }
}
