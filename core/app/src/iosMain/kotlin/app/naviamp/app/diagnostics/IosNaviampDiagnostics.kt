@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package app.naviamp.app.diagnostics

import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogFileStore
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite
import platform.posix.getpid
import kotlin.native.setUnhandledExceptionHook
import kotlin.native.terminateWithUnhandledException

/** Native boundary: Foundation/POSIX file I/O in the host-selected, backup-excluded directory. */
class IosNaviampLogFileStore(private val directoryPath: String) : NaviampLogFileStore {
    private fun path(name: String): String {
        require(name.isNotBlank() && '/' !in name && name != "." && name != "..") { "Invalid log file name" }
        NSFileManager.defaultManager.createDirectoryAtPath(directoryPath, true, null, null)
        return "$directoryPath/$name"
    }

    override fun append(name: String, text: String) {
        val bytes = text.encodeToByteArray()
        val handle = fopen(path(name), "ab") ?: error("Cannot open log file")
        try {
            if (bytes.isNotEmpty()) bytes.usePinned { fwrite(it.addressOf(0), 1.convert(), bytes.size.convert(), handle) }
        } finally {
            fclose(handle)
        }
    }

    override fun read(name: String, maxBytes: Int): String? {
        val handle = fopen(path(name), "rb") ?: return null
        try {
            fseek(handle, 0, SEEK_END)
            val length = ftell(handle)
            val start = (length - maxBytes).coerceAtLeast(0)
            fseek(handle, start, SEEK_SET)
            val bytes = ByteArray((length - start).toInt())
            val count = if (bytes.isEmpty()) 0 else bytes.usePinned {
                fread(it.addressOf(0), 1.convert(), bytes.size.convert(), handle).toInt()
            }
            return bytes.copyOf(count).decodeToString()
        } finally {
            fclose(handle)
        }
    }

    override fun size(name: String): Long {
        val attributes = NSFileManager.defaultManager.attributesOfItemAtPath(path(name), null) ?: return 0L
        return (attributes[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
    }

    override fun rename(from: String, to: String) {
        val manager = NSFileManager.defaultManager
        val source = path(from)
        if (!manager.fileExistsAtPath(source)) return
        val target = path(to)
        if (manager.fileExistsAtPath(target)) manager.removeItemAtPath(target, null)
        manager.moveItemAtPath(source, target, null)
    }

    override fun replaceAtomically(name: String, text: String) {
        val bytes = text.encodeToByteArray()
        val data = if (bytes.isEmpty()) NSData() else bytes.usePinned {
            NSData.create(bytes = it.addressOf(0), length = bytes.size.convert())
        }
        check(data.writeToFile(path(name), atomically = true)) { "Atomic write failed" }
    }

    override fun delete(name: String) {
        val manager = NSFileManager.defaultManager
        val target = path(name)
        if (manager.fileExistsAtPath(target)) manager.removeItemAtPath(target, null)
    }
}

/**
 * Native boundary: Kotlin/Native's unhandled-exception hook. It sees unhandled Kotlin exceptions only
 * (not Swift/Objective-C exceptions or signals), records them best effort, then chains to the previous
 * hook or terminates exactly as the runtime would have.
 */
fun installNaviampIosFatalHook() {
    var previous: ((Throwable) -> Unit)? = null
    previous = setUnhandledExceptionHook { failure ->
        try {
            NaviampLog.captureFatal(failure, getpid(), NaviampLog.nowEpochMillis())
        } catch (_: Throwable) {
            // Never let capture change termination.
        }
        val chained = previous
        if (chained != null) chained(failure) else terminateWithUnhandledException(failure)
    }
}
