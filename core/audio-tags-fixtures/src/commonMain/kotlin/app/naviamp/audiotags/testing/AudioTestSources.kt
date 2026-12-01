package app.naviamp.audiotags.testing

import app.naviamp.audiotags.AudioByteSource

/** A file built from [bytes] with [zeros] filler bytes inserted at [insertAt]; it counts the bytes it serves. */
class SegmentedSource(
    private val bytes: ByteArray,
    private val zeros: Long,
    private val insertAt: Int,
) : AudioByteSource {
    var bytesServed = 0L
        private set

    override val lengthBytes: Long = bytes.size + zeros

    override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        if (position < 0 || position >= lengthBytes || count <= 0) return 0
        var copied = 0
        while (copied < count && position + copied < lengthBytes) {
            val at = position + copied
            buffer[offset + copied] = when {
                at < insertAt -> bytes[at.toInt()]
                at < insertAt + zeros -> 0
                else -> bytes[(at - zeros).toInt()]
            }
            copied++
        }
        bytesServed += copied
        return copied
    }
}

/** Grows the media box of an MP4 whose movie box follows it, as in a long recording. */
fun inflatedMdat(bytes: ByteArray, extra: Long): SegmentedSource {
    val mdat = bytes.indexOfAscii("mdat") - 4
    val size = (bytes[mdat].toLong() and 0xFF shl 24) or (bytes[mdat + 1].toLong() and 0xFF shl 16) or
        (bytes[mdat + 2].toLong() and 0xFF shl 8) or (bytes[mdat + 3].toLong() and 0xFF)
    val patched = bytes.copyOf()
    val grown = size + extra
    for (index in 0..3) patched[mdat + index] = (grown ushr (24 - 8 * index)).toByte()
    return SegmentedSource(patched, extra, (mdat + size).toInt())
}

fun ByteArray.indexOfAscii(text: String): Int {
    val needle = text.encodeToByteArray()
    for (index in 0..size - needle.size) {
        if (needle.indices.all { this[index + it] == needle[it] }) return index
    }
    error("$text not found")
}
