package app.naviamp.desktop.settings

import app.naviamp.presentation.naviampProviderDeviceId
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DesktopCoreSettingsValueStoreTest {
    @Test
    fun storesOpaqueStringsWithoutInterpretingOrDeletingOtherFields() {
        val path = Files.createTempDirectory("naviamp-core-settings").resolve("settings.json")
        path.writeText("""{"connection":{"baseUrl":"https://music"},"legacy":"kept"}""")
        val store = DesktopCoreSettingsValueStore(path)

        store.write("naviamp.interface", """{"showDesktopTooltips":false}""")

        assertEquals("""{"showDesktopTooltips":false}""", store.read("naviamp.interface"))
        assertTrue(path.readText().contains("\"legacy\": \"kept\""))
        assertTrue(path.readText().contains("\"connection\""))
    }

    @Test
    fun exposesLegacyJsonValuesAndSupportsMigrationCleanup() {
        val path = Files.createTempDirectory("naviamp-core-settings-session").resolve("settings.json")
        path.writeText("""{"session":{"currentIndex":2},"legacyText":"value"}""")
        val store = DesktopCoreSettingsValueStore(path)

        assertEquals("""{"currentIndex":2}""", store.read("session"))
        assertEquals("value", store.read("legacyText"))
        assertTrue(store.contains("session"))

        store.remove("session")

        assertFalse(store.contains("session"))
        assertEquals("value", store.read("legacyText"))
    }

    @Test
    fun developmentProfileIsolatesMacDataAndSettings() {
        val home = Path.of("/Users/tester")

        assertEquals(
            home.resolve("Library/Application Support/Naviamp"),
            desktopDataDirectory(home, "mac os x", null, development = false),
        )
        assertEquals(
            home.resolve("Library/Application Support/Naviamp Development"),
            desktopDataDirectory(home, "mac os x", null, development = true),
        )
        assertEquals(
            home.resolve("Library/Application Support/Naviamp Development"),
            desktopSettingsDirectory(home, "darwin", null, null, development = true),
        )
    }

    @Test
    fun developmentProfileIsolatesWindowsDataAndSettings() {
        val home = Path.of("C:/Users/tester")
        val appData = "C:/Users/tester/AppData/Roaming"

        assertEquals(
            Path.of(appData).resolve("Naviamp"),
            desktopDataDirectory(home, "windows 11", appData, development = false),
        )
        assertEquals(
            Path.of(appData).resolve("Naviamp Development"),
            desktopDataDirectory(home, "windows 11", appData, development = true),
        )
        assertEquals(
            Path.of(appData).resolve("Naviamp Development"),
            desktopSettingsDirectory(home, "windows 11", appData, null, development = true),
        )
    }

    @Test
    fun developmentProfileIsolatesLinuxDataAndSettings() {
        val home = Path.of("/home/tester")

        assertEquals(
            home.resolve(".local/share/naviamp-development"),
            desktopDataDirectory(home, "linux", null, development = true),
        )
        assertEquals(
            Path.of("/tmp/config/naviamp-development"),
            desktopSettingsDirectory(home, "linux", null, "/tmp/config", development = true),
        )
    }

    @Test
    fun deviceIdentityLivesOutsideTheRoamingSettingsDirectory() {
        val windowsHome = Path.of("C:/Users/tester")
        val roaming = "C:/Users/tester/AppData/Roaming"
        val local = "C:/Users/tester/AppData/Local"
        assertEquals(
            Path.of(local).resolve("Naviamp Data"),
            desktopDeviceIdentityDirectory(windowsHome, "windows 11", local, null, development = false),
        )
        assertEquals(
            windowsHome.resolve("AppData/Local/Naviamp Development"),
            desktopDeviceIdentityDirectory(windowsHome, "windows 11", null, null, development = true),
        )
        assertNotEquals(
            desktopSettingsDirectory(windowsHome, "windows 11", roaming, null, development = false),
            desktopDeviceIdentityDirectory(windowsHome, "windows 11", local, null, development = false),
        )

        val linuxHome = Path.of("/home/tester")
        assertEquals(
            linuxHome.resolve(".local/state/naviamp"),
            desktopDeviceIdentityDirectory(linuxHome, "linux", null, null, development = false),
        )
        assertEquals(
            Path.of("/tmp/state/naviamp-development"),
            desktopDeviceIdentityDirectory(linuxHome, "linux", null, "/tmp/state", development = true),
        )
    }

    @Test
    fun copyingRoamingSettingsToASecondPcLeavesEachWithItsOwnIdentifierAcrossRelaunches() {
        val firstPc = Files.createTempDirectory("naviamp-first-pc")
        val secondPc = Files.createTempDirectory("naviamp-second-pc")
        fun launch(pc: Path) = naviampProviderDeviceId(
            DesktopCoreSettingsValueStore(pc.resolve("Local/Naviamp Data/device-identity.json")),
            "naviamp-desktop",
        )
        val firstId = launch(firstPc)
        DesktopCoreSettingsValueStore(firstPc.resolve("Roaming/Naviamp/settings.json")).write("naviamp.interface", "{}")

        // The roaming profile carries settings.json to the second PC; the local directory stays behind.
        Files.createDirectories(secondPc.resolve("Roaming/Naviamp"))
        Files.copy(firstPc.resolve("Roaming/Naviamp/settings.json"), secondPc.resolve("Roaming/Naviamp/settings.json"))
        val secondId = launch(secondPc)

        assertNotEquals(firstId, secondId)
        assertEquals(firstId, launch(firstPc))
        assertEquals(secondId, launch(secondPc))
        assertFalse(firstPc.resolve("Roaming/Naviamp/settings.json").readText().contains(firstId))
    }
}
