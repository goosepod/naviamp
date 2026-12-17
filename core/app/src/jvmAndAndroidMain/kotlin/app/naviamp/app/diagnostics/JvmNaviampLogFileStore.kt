package app.naviamp.app.diagnostics

import app.naviamp.domain.diagnostics.NaviampLogFileStore
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * JVM file I/O for the diagnostic log (Android and Desktop). The host chooses an app-private,
 * non-backed-up [directory]; this class only performs the file operations.
 */
class JvmNaviampLogFileStore(private val directory: File) : NaviampLogFileStore {
    private fun file(name: String): File {
        require(name.isNotBlank() && name.none { it == '/' || it == File.separatorChar || it == '\\' } && name != "." && name != "..") {
            "Invalid log file name"
        }
        directory.mkdirs()
        return File(directory, name)
    }

    override fun append(name: String, text: String) {
        file(name).appendBytes(text.encodeToByteArray())
    }

    override fun read(name: String, maxBytes: Int): String? {
        val target = file(name)
        if (!target.isFile) return null
        RandomAccessFile(target, "r").use { input ->
            val length = input.length()
            val start = (length - maxBytes).coerceAtLeast(0)
            val bytes = ByteArray((length - start).toInt())
            input.seek(start)
            input.readFully(bytes)
            return bytes.decodeToString()
        }
    }

    override fun size(name: String): Long = file(name).takeIf(File::isFile)?.length() ?: 0L

    override fun rename(from: String, to: String) {
        val source = file(from)
        if (!source.exists()) return
        Files.move(source.toPath(), file(to).toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    override fun replaceAtomically(name: String, text: String) {
        val target = file(name)
        val temporary = File(directory, app.naviamp.domain.diagnostics.NaviampLogFiles.tempFor(name))
        temporary.writeBytes(text.encodeToByteArray())
        try {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override fun delete(name: String) {
        file(name).delete()
    }
}
