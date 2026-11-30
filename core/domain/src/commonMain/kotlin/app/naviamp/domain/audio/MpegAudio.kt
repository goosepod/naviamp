package app.naviamp.domain.audio

internal class MpegFrameInfo(
    val headerAt: Long,
    val version: Int,
    val layer: Int,
    val bitrateKbps: Int,
    val sampleRateHz: Int,
    val channels: Int,
    val samplesPerFrame: Int,
    val frameBytes: Int,
) {
    val codec: String get() = "MP$layer"
}

private val BitratesV1 = arrayOf(
    intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448),
    intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384),
    intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320),
)
private val BitratesV2 = arrayOf(
    intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256),
    intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160),
    intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160),
)

private const val FirstFrameScanBytes = 4 * 1024
private const val MaxFrameScanBytes = 64 * 1024

/** Finds the first MPEG audio frame whose successor (when present) has a consistent header. */
internal fun readMpegInfo(window: ByteWindow, audioStart: Long, audioEnd: Long): MpegFrameInfo? {
    var span = FirstFrameScanBytes
    while (true) {
        val scan = window.bytes(audioStart, span)
        findFrame(scan, audioStart, audioEnd)?.let { return it }
        if (span >= MaxFrameScanBytes || scan.size < span || audioStart + span >= window.length) return null
        span *= 4
    }
}

/** True when two consecutive MPEG frames start at [audioStart], which rules out text and HTML. */
internal fun hasMpegFrames(window: ByteWindow, audioStart: Long): Boolean {
    val head = window.bytes(audioStart, 4)
    val first = mpegFrame(head, 0, audioStart) ?: return false
    val next = window.bytes(audioStart + first.frameBytes, 4)
    if (next.size < 4) return window.knownLength != null && audioStart + first.frameBytes >= window.length
    val second = mpegFrame(next, 0, audioStart + first.frameBytes) ?: return false
    return second.version == first.version && second.layer == first.layer && second.sampleRateHz == first.sampleRateHz
}

private fun findFrame(scan: ByteArray, scanStart: Long, audioEnd: Long): MpegFrameInfo? {
    var index = 0
    while (index + 4 <= scan.size) {
        if (scan.u8(index) == 0xFF && scan.u8(index + 1) and 0xE0 == 0xE0) {
            val frame = mpegFrame(scan, index, scanStart + index)
            if (frame != null) {
                val nextAt = index + frame.frameBytes
                val next = if (nextAt + 4 <= scan.size) mpegFrame(scan, nextAt, scanStart + nextAt) else null
                val nextIsPastScan = nextAt + 4 > scan.size || scanStart + nextAt >= audioEnd
                val consistent = next != null && next.layer == frame.layer && next.sampleRateHz == frame.sampleRateHz
                if (nextIsPastScan || consistent || scan.endsAudioAt(nextAt)) {
                    return frame
                }
            }
        }
        index++
    }
    return null
}

/** Duration from a Xing/Info or VBRI frame count, else a constant-bitrate estimate. */
internal fun readMpegDuration(window: ByteWindow, frame: MpegFrameInfo, audioEnd: Long): Long? {
    val header = window.bytes(frame.headerAt, 4 + 32 + 26)
    val sideInfo = if (frame.version == 3) (if (frame.channels == 1) 17 else 32) else (if (frame.channels == 1) 9 else 17)
    val xingAt = 4 + sideInfo
    val marker = header.latin1(xingAt, 4)
    val frames: Long? = when {
        (marker == "Xing" || marker == "Info") && header.u32be(xingAt + 4) and 1L != 0L -> header.u32be(xingAt + 8)
        header.latin1(36, 4) == "VBRI" -> header.u32be(36 + 14)
        else -> null
    }
    return when {
        frames != null -> frames * frame.samplesPerFrame * 1000 / frame.sampleRateHz
        audioEnd == Long.MAX_VALUE || frame.bitrateKbps == 0 -> null
        else -> (audioEnd - frame.headerAt).coerceAtLeast(0) * 8 / frame.bitrateKbps
    }
}

private fun mpegFrame(bytes: ByteArray, at: Int, position: Long): MpegFrameInfo? {
    if (at + 4 > bytes.size || bytes.u8(at) != 0xFF || bytes.u8(at + 1) and 0xE0 != 0xE0) return null
    val b1 = bytes.u8(at + 1)
    val b2 = bytes.u8(at + 2)
    val version = (b1 shr 3) and 3
    val layerBits = (b1 shr 1) and 3
    val bitrateIndex = b2 shr 4
    val rateIndex = (b2 shr 2) and 3
    if (version == 1 || layerBits == 0 || bitrateIndex == 0 || bitrateIndex == 15 || rateIndex == 3) return null
    val layer = 4 - layerBits
    val bitrate = (if (version == 3) BitratesV1 else BitratesV2)[layer - 1][bitrateIndex]
    val baseRate = intArrayOf(44100, 48000, 32000)[rateIndex]
    val sampleRate = when (version) { 3 -> baseRate; 2 -> baseRate / 2; else -> baseRate / 4 }
    val samples = when { layer == 1 -> 384; layer == 2 || version == 3 -> 1152; else -> 576 }
    val padding = (b2 shr 1) and 1
    val frameBytes = if (layer == 1) {
        (12 * bitrate * 1000 / sampleRate + padding) * 4
    } else {
        samples / 8 * bitrate * 1000 / sampleRate + padding
    }
    if (frameBytes < 4) return null
    val channels = if (bytes.u8(at + 3) shr 6 == 3) 1 else 2
    return MpegFrameInfo(position, version, layer, bitrate, sampleRate, channels, samples, frameBytes)
}

/** The last frame may be followed by padding or a trailing tag instead of another frame. */
private fun ByteArray.endsAudioAt(at: Int): Boolean {
    val marker = latin1(at, 8)
    return (at + 4 <= size && (0 until 4).all { this[at + it] == 0.toByte() }) ||
        marker.startsWith("TAG") || marker.startsWith("APETAGEX") || marker.startsWith("LYRICS") || marker.startsWith("ID3")
}
