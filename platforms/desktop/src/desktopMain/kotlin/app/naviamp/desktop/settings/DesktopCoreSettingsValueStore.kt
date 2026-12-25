package app.naviamp.desktop.settings

import app.naviamp.presentation.NaviampCoreLegacySettingsValueStore
import app.naviamp.presentation.NaviampCoreMutableSettingsValueStore
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Atomic JVM filesystem string storage; Core owns every key, model, default, and migration. */
class DesktopCoreSettingsValueStore(
    private val path: Path = defaultDesktopCoreSettingsPath(),
) : NaviampCoreMutableSettingsValueStore, NaviampCoreLegacySettingsValueStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    override fun contains(key: String): Boolean = key in document()

    override fun read(key: String): String? = document()[key]?.let { value ->
        (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: value.toString()
    }

    @Synchronized
    override fun write(key: String, value: String) {
        writeDocument(JsonObject(document() + (key to JsonPrimitive(value))))
    }

    @Synchronized
    override fun remove(key: String) {
        if (key in document()) writeDocument(JsonObject(document() - key))
    }

    private fun document(): JsonObject = runCatching {
        if (path.exists()) json.parseToJsonElement(path.readText()).jsonObject else JsonObject(emptyMap())
    }.getOrDefault(JsonObject(emptyMap()))

    private fun writeDocument(updated: JsonObject) {
        Files.createDirectories(path.parent)
        val temporary = path.resolveSibling("${path.fileName}.tmp")
        temporary.writeText(json.encodeToString(JsonObject.serializer(), updated))
        runCatching {
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }.getOrElse {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

fun defaultDesktopDataDirectory(): Path {
    val home = Path.of(System.getProperty("user.home"))
    val os = System.getProperty("os.name").lowercase()
    val development = System.getProperty(DesktopDevelopmentDataProfileProperty).toBoolean()
    return desktopDataDirectory(home, os, System.getenv("APPDATA"), development)
}

internal fun desktopDataDirectory(
    home: Path,
    os: String,
    windowsAppData: String?,
    development: Boolean,
): Path {
    return when {
        os.contains("mac") || os.contains("darwin") ->
            home.resolve("Library/Application Support").resolve(desktopDirectoryName(development))
        os.contains("win") ->
            Path.of(windowsAppData ?: home.resolve("AppData/Roaming").toString())
                .resolve(desktopDirectoryName(development))
        else -> home.resolve(".local/share").resolve(linuxDirectoryName(development))
    }
}

fun defaultDesktopCoreSettingsPath(): Path {
    val home = Path.of(System.getProperty("user.home"))
    val os = System.getProperty("os.name").lowercase()
    val development = System.getProperty(DesktopDevelopmentDataProfileProperty).toBoolean()
    return desktopSettingsDirectory(
        home = home,
        os = os,
        windowsAppData = System.getenv("APPDATA"),
        xdgConfigHome = System.getenv("XDG_CONFIG_HOME"),
        development = development,
    ).resolve("settings.json")
}

internal fun desktopSettingsDirectory(
    home: Path,
    os: String,
    windowsAppData: String?,
    xdgConfigHome: String?,
    development: Boolean,
): Path {
    val directory = when {
        os.contains("mac") || os.contains("darwin") ->
            home.resolve("Library/Application Support").resolve(desktopDirectoryName(development))
        os.contains("win") ->
            Path.of(windowsAppData ?: home.resolve("AppData/Roaming").toString())
                .resolve(desktopDirectoryName(development))
        else -> Path.of(xdgConfigHome ?: home.resolve(".config").toString())
            .resolve(linuxDirectoryName(development))
    }
    return directory
}

/**
 * Machine-local file for Core's device identity values, such as the provider device identifier.
 *
 * Windows roaming profiles copy `%APPDATA%` (where settings live) to every PC the user signs in to,
 * so the identifier goes to the non-roaming `%LOCALAPPDATA%`. It must stay out of
 * `%LOCALAPPDATA%\Naviamp`: the per-user MSI and EXE install there, and removing or upgrading them
 * deletes that whole folder. Linux uses the XDG state directory,
 * which the specification defines as machine-specific and not portable.
 */
fun defaultDesktopDeviceIdentityPath(): Path {
    val home = Path.of(System.getProperty("user.home"))
    val os = System.getProperty("os.name").lowercase()
    val development = System.getProperty(DesktopDevelopmentDataProfileProperty).toBoolean()
    return desktopDeviceIdentityDirectory(
        home = home,
        os = os,
        windowsLocalAppData = System.getenv("LOCALAPPDATA"),
        xdgStateHome = System.getenv("XDG_STATE_HOME"),
        development = development,
    ).resolve("device-identity.json")
}

internal fun desktopDeviceIdentityDirectory(
    home: Path,
    os: String,
    windowsLocalAppData: String?,
    xdgStateHome: String?,
    development: Boolean,
): Path = when {
    os.contains("mac") || os.contains("darwin") ->
        home.resolve("Library/Application Support").resolve(desktopDirectoryName(development))
    os.contains("win") ->
        Path.of(windowsLocalAppData?.takeIf { it.isNotBlank() } ?: home.resolve("AppData/Local").toString())
            .resolve(if (development) desktopDirectoryName(development) else WindowsLocalDataDirectoryName)
    else -> Path.of(xdgStateHome?.takeIf { it.isNotBlank() } ?: home.resolve(".local/state").toString())
        .resolve(linuxDirectoryName(development))
}

/** Also written by the Windows installer upgrade step in `apps/desktop/build.gradle.kts`. */
internal const val WindowsLocalDataDirectoryName = "Naviamp Data"

private fun desktopDirectoryName(development: Boolean): String =
    if (development) "Naviamp Development" else "Naviamp"

private fun linuxDirectoryName(development: Boolean): String =
    if (development) "naviamp-development" else "naviamp"

const val DesktopDevelopmentDataProfileProperty = "naviamp.developmentDataProfile"
