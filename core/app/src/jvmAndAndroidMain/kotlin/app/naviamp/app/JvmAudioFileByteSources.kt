package app.naviamp.app

import app.naviamp.domain.audio.AudioFileByteSourceOpener
import app.naviamp.domain.audio.CloseableAudioByteSource
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardOpenOption

/** JVM positional file reads (`FileChannel.read(buffer, position)`); tag reading stays in Core. */
object JvmAudioFileByteSources : AudioFileByteSourceOpener {
    override fun open(path: String): CloseableAudioByteSource? {
        val file = Paths.get(path) // Path.of needs Android API 34
        if (!Files.isRegularFile(file)) return null
        val channel = FileChannel.open(file, StandardOpenOption.READ)
        return try {
            JvmAudioFileByteSource(channel, channel.size())
        } catch (failure: Throwable) {
            channel.close()
            throw failure
        }
    }
}

private class JvmAudioFileByteSource(
    private val channel: FileChannel,
    override val lengthBytes: Long,
) : CloseableAudioByteSource {
    override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int =
        channel.read(ByteBuffer.wrap(buffer, offset, count), position)

    override fun close() = channel.close()
}
