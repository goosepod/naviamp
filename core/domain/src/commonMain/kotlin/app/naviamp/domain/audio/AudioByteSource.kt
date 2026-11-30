package app.naviamp.domain.audio

/**
 * Positional, blocking reads over the bytes of one audio file. Hosts back it with `pread` on a
 * descriptor or a file channel; Core backs it with bytes that have arrived from a provider.
 *
 * A source may hold only part of the file (a streamed prefix or a few fetched ranges). The reader
 * then reports which bytes it still needed instead of failing.
 */
interface AudioByteSource {
    /** Total file length, or null when it is not known. Tail tags need a known length. */
    val lengthBytes: Long?

    /**
     * Copies up to [count] bytes at [position] into [buffer]. Returns the number copied, which may
     * be fewer than requested, or 0 (or -1) when no bytes are available at [position]. Never
     * advances shared state, so reads may jump between the head and the tail of a file.
     */
    fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int
}

/** A byte source that owns a native resource, such as an open file descriptor. */
interface CloseableAudioByteSource : AudioByteSource, AutoCloseable

/** The narrow host effect: opens a local audio file for positional reads, or returns null. */
fun interface AudioFileByteSourceOpener {
    fun open(path: String): CloseableAudioByteSource?
}

/**
 * The first [availableBytes] of a file whose total length may be known. Bytes beyond the prefix are
 * reported as unavailable, which lets streamed playback read tags while the file is arriving.
 */
fun ByteArray.asAudioByteSource(
    availableBytes: Int = size,
    lengthBytes: Long? = availableBytes.toLong(),
): AudioByteSource = PrefixAudioByteSource(this, availableBytes.coerceIn(0, size), lengthBytes)

private class PrefixAudioByteSource(
    private val bytes: ByteArray,
    private val available: Int,
    override val lengthBytes: Long?,
) : AudioByteSource {
    override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        if (position < 0 || position >= available || count <= 0) return 0
        val copied = minOf(count.toLong(), available - position).toInt()
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + copied)
        return copied
    }
}

/**
 * Bytes fetched from a remote file as separate ranges. Reads inside a fetched range succeed; reads
 * elsewhere report that the bytes are unavailable.
 */
class SparseAudioBytes(lengthBytes: Long? = null) : AudioByteSource {
    override var lengthBytes: Long? = lengthBytes

    private val ranges = mutableListOf<Pair<Long, ByteArray>>()

    val storedBytes: Long get() = ranges.sumOf { it.second.size.toLong() }

    /** Stores [bytes] at [position], replacing a range stored earlier at the same position. */
    fun put(position: Long, bytes: ByteArray) {
        ranges.removeAll { it.first == position }
        if (bytes.isEmpty()) return
        ranges += position to bytes
        ranges.sortBy { it.first }
    }

    /** The end of the contiguous run of stored bytes that starts at [position], or [position]. */
    fun availableUntil(position: Long): Long {
        var end = position
        for ((start, bytes) in ranges) {
            if (start <= end && start + bytes.size > end) end = start + bytes.size
        }
        return end
    }

    override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        var copied = 0
        while (copied < count) {
            val at = position + copied
            val range = ranges.lastOrNull { (start, bytes) -> at >= start && at < start + bytes.size } ?: break
            val from = (at - range.first).toInt()
            val run = minOf(count - copied, range.second.size - from)
            range.second.copyInto(buffer, offset + copied, from, from + run)
            copied += run
        }
        return copied
    }
}

/** Reads every requested byte the source can supply, across short reads. */
internal fun AudioByteSource.readFully(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
    var copied = 0
    while (copied < count) {
        val read = read(position + copied, buffer, offset + copied, count - copied)
        if (read <= 0) break
        copied += read
    }
    return copied
}

/**
 * A small read-through cache over an [AudioByteSource]. Tag readers alternate between the head and
 * the tail of a file, so a few aligned chunks keep native reads (binder or syscall round trips) and
 * repeated bytes low. It also records the first range the reader needed but could not get.
 */
internal class ByteWindow(
    private val source: AudioByteSource,
    private val chunkSize: Int = DefaultChunkBytes,
    slots: Int = 3,
) {
    /** The file length; when unknown, reads continue until the source runs out of bytes. */
    val knownLength: Long? = source.lengthBytes
    val length: Long = knownLength ?: Long.MAX_VALUE

    private class Chunk(val bytes: ByteArray, var start: Long = -1, var length: Int = 0, var used: Long = 0)
    private val chunks = List(slots) { Chunk(ByteArray(chunkSize)) }
    private var clock = 0L
    private var optionalDepth = 0

    var nativeReads = 0
        private set
    var bytesRead = 0L
        private set

    /** The first byte range the reader needed that the source could not supply. */
    var missing: LongRange? = null
        private set

    /** Reads inside [block] do not make the result incomplete (for example duration from the tail). */
    fun <T> optional(block: () -> T): T {
        optionalDepth++
        try {
            return block()
        } finally {
            optionalDepth--
        }
    }

    /** Records that the reader needs the tail of a file whose length is not known yet. */
    fun needTail() {
        if (optionalDepth == 0 && missing == null) missing = Long.MAX_VALUE..Long.MAX_VALUE
    }

    fun bytes(position: Long, count: Int): ByteArray {
        if (position < 0 || position >= length || count <= 0) return ByteArray(0)
        val wanted = minOf(count.toLong(), length - position).toInt()
        val result = ByteArray(wanted)
        val copied = if (wanted > chunkSize) {
            nativeRead(position, result, wanted)
        } else {
            cachedRead(position, result, wanted)
        }
        if (copied < wanted) {
            if (optionalDepth == 0 && missing == null) missing = (position + copied) until (position + wanted)
            return result.copyOf(copied)
        }
        return result
    }

    private fun cachedRead(position: Long, result: ByteArray, wanted: Int): Int {
        var copied = 0
        while (copied < wanted) {
            val at = position + copied
            val chunk = chunks.firstOrNull { it.start >= 0 && at >= it.start && at < it.start + it.length }
                ?: chunks.minBy(Chunk::used).also { victim ->
                    victim.start = at
                    victim.length = nativeRead(at, victim.bytes, minOf(chunkSize.toLong(), length - at).toInt())
                    if (victim.length <= 0) victim.start = -1
                }
            if (chunk.start < 0) break
            chunk.used = ++clock
            val from = (at - chunk.start).toInt()
            val run = minOf(wanted - copied, chunk.length - from)
            chunk.bytes.copyInto(result, copied, from, from + run)
            copied += run
        }
        return copied
    }

    fun u8(position: Long): Int = bytes(position, 1).firstOrNull()?.toInt()?.and(0xFF) ?: -1
    fun u32be(position: Long): Long = bytes(position, 4).u32be(0)
    fun ascii(position: Long, count: Int): String = bytes(position, count).latin1(0, count)

    private fun nativeRead(position: Long, into: ByteArray, count: Int): Int {
        nativeReads++
        return source.readFully(position, into, 0, count).coerceAtLeast(0).also { bytesRead += it }
    }

    companion object {
        const val DefaultChunkBytes = 32 * 1024
    }
}

internal fun ByteArray.u8(at: Int): Int = if (at in indices) this[at].toInt() and 0xFF else 0
internal fun ByteArray.u16be(at: Int): Int = (u8(at) shl 8) or u8(at + 1)
internal fun ByteArray.u16le(at: Int): Int = u8(at) or (u8(at + 1) shl 8)
internal fun ByteArray.u24be(at: Int): Int = (u8(at) shl 16) or (u8(at + 1) shl 8) or u8(at + 2)
internal fun ByteArray.u32be(at: Int): Long =
    (u8(at).toLong() shl 24) or (u8(at + 1).toLong() shl 16) or (u8(at + 2).toLong() shl 8) or u8(at + 3).toLong()
internal fun ByteArray.u32le(at: Int): Long =
    u8(at).toLong() or (u8(at + 1).toLong() shl 8) or (u8(at + 2).toLong() shl 16) or (u8(at + 3).toLong() shl 24)
internal fun ByteArray.u64be(at: Int): Long = (u32be(at) shl 32) or u32be(at + 4)
internal fun ByteArray.u64le(at: Int): Long = u32le(at) or (u32le(at + 4) shl 32)
internal fun ByteArray.syncSafe(at: Int): Int =
    ((u8(at) and 0x7F) shl 21) or ((u8(at + 1) and 0x7F) shl 14) or ((u8(at + 2) and 0x7F) shl 7) or (u8(at + 3) and 0x7F)

internal fun ByteArray.latin1(from: Int, count: Int): String {
    val end = minOf(size, from + count)
    if (from >= end || from < 0) return ""
    return CharArray(end - from) { (this[from + it].toInt() and 0xFF).toChar() }.concatToString()
}

internal fun ByteArray.utf8(from: Int = 0, count: Int = size - from): String {
    val end = minOf(size, from + count)
    return if (from >= end || from < 0) "" else decodeToString(from, end)
}
