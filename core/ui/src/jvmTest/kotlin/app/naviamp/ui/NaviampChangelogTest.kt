package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampChangelogTest {
    @Test fun release2130LeadsWithConnectAndOfflinePlaylistsAndThanksContributors() {
        val about = NaviampAboutUi()
        assertEquals("v2.13.0", about.version)
        assertEquals("68", about.buildNumber)
        assertEquals(listOf("Features", "Improvements", "Bug fixes", "Upgrade notes", "Known issues", "Thanks"),
            about.changelog.map { it.title })
        val sections = about.changelog.associate { it.title to it.entries }
        val features = sections.getValue("Features")
        assertTrue(features[0].startsWith("Naviamp Connect (beta)") && features[0].contains("QR code") &&
            features[0].contains("all your accounts") && features[0].contains("Continue on"))
        assertTrue(features[1].contains("downloaded playlists offline"))
        assertTrue(features.any { it.startsWith("Undo") && it.contains("queue") })
        assertTrue(features.any { it.startsWith("Play something new") && it.contains("never played") })
        assertTrue(features.any { it.contains("sleep timer") && it.contains("Fade out") })
        assertTrue(features.any { it.contains("Nunito Sans") && it.contains("80% to 150%") })
        val improvements = sections.getValue("Improvements")
        assertTrue(improvements[0].contains("language you select") && improvements[0].contains("Android Auto"))
        assertTrue(improvements.any { it.contains("opens offline right away") && it.contains("reconnects") })
        assertTrue(improvements.any { it.contains("Download what fits") })
        val fixes = sections.getValue("Bug fixes")
        assertTrue(fixes[0].contains("Sleep timers stop playback"))
        assertTrue(fixes.any { it.contains("new player every time Naviamp updates") })
        assertTrue(fixes.any { it.contains("restarts from 0:00") })
        assertTrue(fixes.any { it.contains("cover art offline") && it.contains("full player") })
        assertTrue(fixes.any { it.contains("Offline Mode takes effect") && it.contains("skips tracks") })
        assertTrue(fixes.any { it.contains("playlists, cover art, and track details no longer try to reach your server") })
        assertTrue(fixes.any { it.contains("playlist changes ask you to reconnect") })
        val upgrade = sections.getValue("Upgrade notes")
        assertTrue(upgrade.any { it.contains("42430") })
        assertTrue(upgrade.any { it.contains("one more player") })
        val known = sections.getValue("Known issues")
        assertTrue(known.first().contains("Naviamp Connect is beta") && known.first().contains("iPhone"))
        assertTrue(known.any { it.contains("Library → Albums") })
        assertTrue(known.any { it.contains("physical CarPlay or Apple TV hardware") })
        val thanks = sections.getValue("Thanks")
        assertEquals(listOf("TowedJam", "mgonzalezm", "tamlok", "theeasternfurry"), thanks.map { it.substringBefore(',') })
        assertTrue(thanks.all { it.contains("first-time contributor") })
        val entries = about.changelog.flatMap { it.entries }
        assertTrue(entries.none { it.contains("http") || it.contains("@") || it.contains("#") || it.contains("crash report you can review") })
    }
}
