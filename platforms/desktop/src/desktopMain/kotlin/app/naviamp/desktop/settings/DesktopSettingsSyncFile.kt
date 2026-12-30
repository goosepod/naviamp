package app.naviamp.desktop.settings

import app.naviamp.domain.settings.SettingsSyncDocument
import app.naviamp.domain.settings.SettingsSyncFileName
import app.naviamp.domain.settings.SettingsSyncJson
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.io.path.writeText

object DesktopSettingsSyncFile {
    fun syncFile(directory: Path): Path =
        directory.resolve(SettingsSyncFileName)

    fun prepareDirectory(directory: Path): Path {
        Files.createDirectories(directory)
        require(directory.exists() && directory.isDirectory()) {
            "Settings sync location must be a directory."
        }
        return directory
    }

    fun read(directory: Path): SettingsSyncDocument? {
        val file = syncFile(directory)
        if (!file.exists()) return null
        return SettingsSyncJson.decode(file.readText())
    }

    fun readFile(file: Path): SettingsSyncDocument? {
        if (!file.exists() || !file.isRegularFile()) return null
        return SettingsSyncJson.decode(file.readText())
    }

    fun write(directory: Path, document: SettingsSyncDocument) {
        val prepared = prepareDirectory(directory)
        // Other devices read this file, so they must never find half of it.
        val target = syncFile(prepared).let { if (it.exists()) it.toRealPath() else it }
        val temporary = target.resolveSibling(".$SettingsSyncFileName.tmp")
        try {
            temporary.writeText(SettingsSyncJson.encode(document))
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}

class DesktopSettingsSyncDocumentStore(
    private val directory: Path,
) {
    val displayName: String = SettingsSyncFileName

    fun read(): SettingsSyncDocument? = DesktopSettingsSyncFile.read(directory)

    fun write(document: SettingsSyncDocument) {
        DesktopSettingsSyncFile.write(directory, document)
    }
}
