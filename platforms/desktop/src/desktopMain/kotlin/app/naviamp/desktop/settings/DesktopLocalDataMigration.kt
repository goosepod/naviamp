package app.naviamp.desktop.settings

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

private const val DeviceIdentityFileName = "device-identity.json"
private const val LogDirectoryName = "logs"

/** Machine-local diagnostic logs, next to the device identity. */
fun defaultDesktopLogDirectory(): Path =
    defaultDesktopDeviceIdentityPath().resolveSibling(LogDirectoryName)

/**
 * Moves the device identity and logs out of the Windows installation folder, where releases through
 * v2.14.0 kept them. Run it before anything opens the log or reads the identity.
 */
fun migrateDefaultDesktopLocalData() {
    if (!System.getProperty("os.name").lowercase().contains("win")) return
    if (System.getProperty(DesktopDevelopmentDataProfileProperty).toBoolean()) return
    val current = defaultDesktopDeviceIdentityPath().parent
    migrateDesktopLocalData(legacy = current.resolveSibling("Naviamp"), current = current)
}

/** Never replaces a file in [current], and never fails startup. Other files in [legacy] are kept. */
internal fun migrateDesktopLocalData(legacy: Path, current: Path) {
    if (legacy == current || !legacy.isDirectory()) return
    moveIfMissing(legacy.resolve(DeviceIdentityFileName), current.resolve(DeviceIdentityFileName))
    val legacyLogs = legacy.resolve(LogDirectoryName)
    runCatching { legacyLogs.listDirectoryEntries() }.getOrDefault(emptyList()).forEach { log ->
        moveIfMissing(log, current.resolve(LogDirectoryName).resolve(log.name))
    }
    // Files.delete refuses a folder that still has content, such as an installed application.
    runCatching { Files.delete(legacyLogs) }
    runCatching { Files.delete(legacy) }
}

private fun moveIfMissing(source: Path, target: Path) {
    if (!source.isRegularFile() || target.exists()) return
    runCatching {
        Files.createDirectories(target.parent)
        // Copy first, so a locked source still reaches the new folder and a partial copy is never used.
        val temporary = target.resolveSibling("${target.name}.migrating")
        Files.copy(source, temporary, StandardCopyOption.REPLACE_EXISTING)
        Files.move(temporary, target)
        Files.delete(source)
    }
}
