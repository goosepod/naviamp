package app.naviamp.desktop

import app.naviamp.domain.cache.isNaviampOwnedAudioFileName
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Deletes only an exact path supplied by a shared ownership record; it never enumerates directories. */
class DesktopKnownFileDeleter {
    fun deleteOwnedAudioFile(directory: Path, path: Path): Boolean {
        val root = directory.toAbsolutePath().normalize()
        val target = path.toAbsolutePath().normalize()
        if (target.parent != root || !isNaviampOwnedAudioFileName(target.fileName.toString())) return false
        if (!Files.exists(target)) return true
        return Files.isRegularFile(target) && Files.deleteIfExists(target)
    }

    /** For a file the shared file journal recorded and whose name it checked. A link is left alone. */
    fun deleteRegularFile(path: Path): Boolean =
        Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.deleteIfExists(path)

    /** Whether there certainly is no regular file: nothing at all, or a link. False when that cannot be found out. */
    fun hasNoRegularFile(path: Path): Boolean = Files.notExists(path, LinkOption.NOFOLLOW_LINKS) ||
        (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))

    fun deleteFile(path: Path): Boolean {
        if (!Files.exists(path)) return true
        return Files.isRegularFile(path) && Files.deleteIfExists(path)
    }
}
