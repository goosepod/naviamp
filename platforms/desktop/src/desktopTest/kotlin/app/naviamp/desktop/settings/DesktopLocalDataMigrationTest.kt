package app.naviamp.desktop.settings

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DesktopLocalDataMigrationTest {
    private val local = Files.createTempDirectory("naviamp-local-data")
    private val legacy = local.resolve("Naviamp")
    private val current = local.resolve("Naviamp Data")

    @Test
    fun windowsLocalDataIsOutsideTheInstallerOwnedFolder() {
        val directory = desktopDeviceIdentityDirectory(local, "windows 11", local.toString(), null, development = false)

        assertEquals(current, directory)
        assertNotEquals(legacy, directory)
        assertFalse(directory.startsWith(legacy))
    }

    @Test
    fun movesIdentityAndLogsAndRemovesTheEmptiedFolder() {
        seed("identity", "log")

        migrateDesktopLocalData(legacy, current)

        assertCurrent("identity", "log")
        assertFalse(legacy.exists())
    }

    @Test
    fun keepsTheInstalledApplication() {
        seed("identity", "log")
        legacy.resolve("app").createDirectories().resolve("Naviamp.cfg").writeText("cfg")

        migrateDesktopLocalData(legacy, current)

        assertCurrent("identity", "log")
        assertEquals("cfg", legacy.resolve("app/Naviamp.cfg").readText())
        assertFalse(legacy.resolve("logs").exists())
    }

    @Test
    fun neverReplacesDataAlreadyInTheNewFolder() {
        seed("old", "old log")
        current.createDirectories().resolve("device-identity.json").writeText("new")

        migrateDesktopLocalData(legacy, current)

        assertCurrent("new", "old log")
    }

    @Test
    fun repeatedAndFreshStartsDoNothing() {
        migrateDesktopLocalData(legacy, current)
        assertFalse(current.exists())

        seed("identity", "log")
        repeat(2) { migrateDesktopLocalData(legacy, current) }
        assertCurrent("identity", "log")
    }

    @Test
    fun anUnusableNewFolderKeepsTheOriginals() {
        seed("identity", "log")
        current.writeText("not a folder")

        migrateDesktopLocalData(legacy, current)

        assertEquals("identity", legacy.resolve("device-identity.json").readText())
        assertTrue(legacy.resolve("logs/naviamp.log").exists())
    }

    private fun seed(identity: String, log: String) {
        legacy.resolve("logs").createDirectories().resolve("naviamp.log").writeText(log)
        legacy.resolve("device-identity.json").writeText(identity)
    }

    private fun assertCurrent(identity: String, log: String) {
        assertEquals(identity, current.resolve("device-identity.json").readText())
        assertEquals(log, current.resolve("logs/naviamp.log").readText())
    }
}
