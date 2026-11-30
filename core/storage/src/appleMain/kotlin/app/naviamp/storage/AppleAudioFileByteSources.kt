@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.naviamp.storage

import app.naviamp.domain.audio.AudioFileByteSourceOpener
import app.naviamp.domain.audio.CloseableAudioByteSource
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.posix.O_RDONLY
import platform.posix.fstat
import platform.posix.pread
import platform.posix.stat

/** POSIX `open`/`pread` boundary; audio tag reading and its I/O policy remain shared in Core. */
object AppleAudioFileByteSources : AudioFileByteSourceOpener {
    override fun open(path: String): CloseableAudioByteSource? {
        val descriptor = platform.posix.open(path, O_RDONLY)
        if (descriptor < 0) return null
        val length = memScoped {
            val info = alloc<stat>()
            if (fstat(descriptor, info.ptr) == 0) info.st_size else -1L
        }
        if (length < 0) {
            platform.posix.close(descriptor)
            return null
        }
        return AppleAudioFileByteSource(descriptor, length)
    }
}

private class AppleAudioFileByteSource(
    private val descriptor: Int,
    override val lengthBytes: Long,
) : CloseableAudioByteSource {
    override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        if (count <= 0 || offset !in 0..buffer.size - count) return 0
        return buffer.usePinned { pinned ->
            pread(descriptor, pinned.addressOf(offset), count.convert(), position.convert()).toInt()
        }
    }

    override fun close() {
        platform.posix.close(descriptor)
    }
}
