package app.naviamp.audiotags

private const val MaxCommentBytes = 16 * 1024 * 1024

/** Parses a Vorbis comment block at [from]; returns whether it holds a picture. */
internal fun parseVorbisComment(bytes: ByteArray, from: Int, fields: TagFields): Boolean {
    var at = from
    val vendorLength = bytes.u32le(at)
    if (vendorLength > bytes.size) return false
    at += 4 + vendorLength.toInt()
    val count = bytes.u32le(at)
    at += 4
    var hasPicture = false
    var index = 0L
    while (index < count) {
        index++
        if (at + 4 > bytes.size) break
        val length = bytes.u32le(at)
        at += 4
        if (length > bytes.size - at) break
        val end = at + length.toInt()
        var equals = at
        while (equals < end && bytes[equals] != '='.code.toByte()) equals++
        if (equals < end) {
            val key = bytes.latin1(at, equals - at)
            if (key.equals("METADATA_BLOCK_PICTURE", ignoreCase = true)) {
                hasPicture = true
            } else {
                fields.put(key, bytes.utf8(equals + 1, end - equals - 1))
            }
        }
        at = end
    }
    return hasPicture
}

/** Native FLAC: STREAMINFO, VORBIS_COMMENT and the first PICTURE (front cover preferred). */
internal fun readFlac(window: ByteWindow, start: Long): ContainerRead? {
    if (window.ascii(start, 4) != "fLaC") return null
    var position = start + 4
    val fields = TagFields()
    var info: StreamInfo? = null
    var artwork: AudioArtworkLocation? = null
    var artworkIsFront = false
    while (position + 4 <= window.length) {
        val header = window.bytes(position, 4)
        if (header.size < 4) break
        val last = header.u8(0) and 0x80 != 0
        val type = header.u8(0) and 0x7F
        val length = header.u24be(1)
        val body = position + 4
        when (type) {
            0 -> info = parseStreamInfo(window.bytes(body, 34))
            4 -> if (length <= MaxCommentBytes) parseVorbisComment(window.bytes(body, length), 0, fields)
            6 -> {
                val head = window.bytes(body, minOf(length, 4096))
                val pictureType = head.u32be(0)
                val mimeLength = head.u32be(4).toInt().coerceIn(0, head.size)
                val descriptionLength = head.u32be(8 + mimeLength).toInt().coerceIn(0, head.size)
                val dataLengthAt = 8 + mimeLength + 4 + descriptionLength + 16
                if (dataLengthAt + 4 <= head.size && (artwork == null || (!artworkIsFront && pictureType == 3L))) {
                    artwork = AudioArtworkLocation(body + dataLengthAt + 4, head.u32be(dataLengthAt), head.latin1(8, mimeLength))
                    artworkIsFront = pictureType == 3L
                }
            }
            127 -> break // invalid block type
        }
        position = body + length
        if (last) break
    }
    return ContainerRead(
        container = AudioContainer.Flac,
        fields = fields.entries,
        sampleRateHz = info?.sampleRateHz,
        bitsPerSample = info?.bitsPerSample,
        channels = info?.channels,
        durationMillis = info?.durationMillis,
        artwork = artwork,
        lossless = true,
    )
}

private class StreamInfo(val sampleRateHz: Int, val channels: Int, val bitsPerSample: Int, val durationMillis: Long?)

private fun parseStreamInfo(streamInfo: ByteArray): StreamInfo? {
    if (streamInfo.size < 18) return null
    val rate = streamInfo.u24be(10) shr 4
    if (rate == 0) return null
    val channels = ((streamInfo.u8(12) shr 1) and 7) + 1
    val bits = (((streamInfo.u8(12) and 1) shl 4) or (streamInfo.u8(13) shr 4)) + 1
    val samples = ((streamInfo.u8(13) and 0x0F).toLong() shl 32) or streamInfo.u32be(14)
    return StreamInfo(rate, channels, bits, if (samples > 0) samples * 1000 / rate else null)
}

private class OggPage(val headerType: Int, val serial: Long, val segments: IntArray, val bodyAt: Long) {
    val bodyLength: Int get() = segments.sum()
    val beginsStream: Boolean get() = headerType and 0x02 != 0
}

private fun readOggPage(window: ByteWindow, at: Long): OggPage? {
    val header = window.bytes(at, 27)
    if (header.size < 27 || header.latin1(0, 4) != "OggS") return null
    val count = header.u8(26)
    val table = window.bytes(at + 27, count)
    if (table.size < count) return null
    return OggPage(header.u8(5), header.u32le(14), IntArray(count) { table.u8(it) }, at + 27 + count)
}

private fun ByteArray.isOggAudioIdentification(): Boolean =
    latin1(0, 7) == "\u0001vorbis" || latin1(0, 8) == "OpusHead" || latin1(0, 5) == "\u007FFLAC"

private const val MaxOggHeaderPages = 1024

/**
 * Reassembles the identification and comment packets of the first audio stream. Streams are
 * tracked by serial, so a leading Ogg Skeleton (or any other non-audio) stream is skipped.
 * Every stream begins before any stream continues, so once the beginning-of-stream pages are over
 * and each stream's identification packet has ruled it out, no audio stream can follow.
 */
private fun readOggPackets(window: ByteWindow): Pair<List<ByteArray>, Long?> {
    var position = 0L
    val packets = mutableMapOf<Long, MutableList<ByteArray>>()
    val current = mutableMapOf<Long, ByteArrayBuilder>()
    var audioSerial: Long? = null
    var pages = 0
    while (pages++ < MaxOggHeaderPages) {
        val page = readOggPage(window, position) ?: break
        if (audioSerial == null && !page.beginsStream && packets.isNotEmpty() && packets.values.none { it.isEmpty() }) break
        position = page.bodyAt + page.bodyLength
        val serial = page.serial
        if (audioSerial != null && serial != audioSerial) continue
        val streamPackets = packets.getOrPut(serial) { mutableListOf() }
        // Only the audio stream's packets are kept once its identification packet is known.
        if (audioSerial == null && streamPackets.isNotEmpty()) continue
        var builder = current.getOrPut(serial) { ByteArrayBuilder() }
        var bodyAt = page.bodyAt
        for (segment in page.segments) {
            if (builder.size + segment > MaxCommentBytes) return emptyList<ByteArray>() to null
            builder.append(window.bytes(bodyAt, segment))
            bodyAt += segment
            if (segment < 255) {
                val packet = builder.toByteArray()
                builder = ByteArrayBuilder()
                current[serial] = builder
                streamPackets += packet
                if (audioSerial == null) {
                    if (!packet.isOggAudioIdentification()) break
                    audioSerial = serial
                }
                if (streamPackets.size == 2) return streamPackets to serial
            }
        }
    }
    val serial = audioSerial ?: return emptyList<ByteArray>() to null
    return packets.getValue(serial) to serial
}

internal fun detectOgg(window: ByteWindow): AudioContainer? {
    // Every stream's beginning-of-stream page precedes all other pages, so check each of them.
    var position = 0L
    repeat(MaxOggHeaderPages) {
        val page = readOggPage(window, position) ?: return null
        if (position > 0 && !page.beginsStream) return null
        val first = window.bytes(page.bodyAt, 8)
        when {
            first.latin1(0, 7) == "\u0001vorbis" -> return AudioContainer.OggVorbis
            first.latin1(0, 8) == "OpusHead" -> return AudioContainer.OggOpus
            first.latin1(0, 5) == "\u007FFLAC" -> return AudioContainer.OggFlac
        }
        position = page.bodyAt + page.bodyLength
    }
    return null
}

internal fun readOgg(window: ByteWindow): ContainerRead? {
    val (packets, serial) = readOggPackets(window)
    val identification = packets.getOrNull(0) ?: return null
    val comments = packets.getOrNull(1)
    val fields = TagFields()
    var hasPicture = false
    val container: AudioContainer
    val rate: Int
    val channels: Int
    var bits: Int? = null
    var preSkip = 0L
    val granuleRate: Int
    when {
        identification.latin1(0, 7) == "\u0001vorbis" -> {
            container = AudioContainer.OggVorbis
            channels = identification.u8(11)
            rate = identification.u32le(12).toInt()
            granuleRate = rate
            if (comments != null && comments.latin1(0, 7) == "\u0003vorbis") hasPicture = parseVorbisComment(comments, 7, fields)
        }
        identification.latin1(0, 8) == "OpusHead" -> {
            container = AudioContainer.OggOpus
            channels = identification.u8(9)
            preSkip = identification.u16le(10).toLong()
            // The input sample rate is informational; Opus always decodes and counts at 48 kHz.
            rate = identification.u32le(12).toInt().takeIf { it > 0 } ?: 48_000
            granuleRate = 48_000
            if (comments != null && comments.latin1(0, 8) == "OpusTags") hasPicture = parseVorbisComment(comments, 8, fields)
        }
        identification.latin1(0, 5) == "\u007FFLAC" -> {
            container = AudioContainer.OggFlac
            // Mapping header (9 bytes), "fLaC", then a STREAMINFO block with its 4-byte header.
            val info = identification.copyOfRange(minOf(17, identification.size), identification.size)
            rate = info.u24be(10) shr 4
            channels = ((info.u8(12) shr 1) and 7) + 1
            bits = (((info.u8(12) and 1) shl 4) or (info.u8(13) shr 4)) + 1
            granuleRate = rate
            if (comments != null && comments.u8(0) and 0x7F == 4) hasPicture = parseVorbisComment(comments, 4, fields)
        }
        else -> return null
    }
    val granule = window.optional { lastGranule(window, serial ?: 0) }
    val samples = granule?.minus(preSkip)?.takeIf { it > 0 }
    return ContainerRead(
        container = container,
        fields = fields.entries,
        sampleRateHz = rate,
        bitsPerSample = bits,
        channels = channels,
        durationMillis = if (granuleRate > 0) samples?.let { it * 1000 / granuleRate } else null,
        // The picture is base64 inside the comment packet; its file offset is not contiguous across pages.
        artwork = if (hasPicture) AudioArtworkLocation(-1, -1, null, AudioArtworkEncoding.Base64FlacPicture) else null,
        lossless = container == AudioContainer.OggFlac,
    )
}

/** The last page's granule position gives the stream length; only the file tail is read. */
private fun lastGranule(window: ByteWindow, serial: Long): Long? {
    val length = window.knownLength ?: return null
    var span = 64 * 1024L
    while (true) {
        val from = (length - span).coerceAtLeast(0)
        val tail = window.bytes(from, (length - from).toInt())
        var index = tail.size - 27
        while (index >= 0) {
            if (tail[index] == 'O'.code.toByte() && tail.latin1(index, 4) == "OggS" && tail.u32le(index + 14) == serial) {
                val granule = tail.u64le(index + 6)
                if (granule >= 0) return granule
            }
            index--
        }
        if (from == 0L || span >= 1024 * 1024) return null
        span *= 4
    }
}

internal class ByteArrayBuilder {
    private var buffer = ByteArray(256)
    var size = 0
        private set

    fun append(bytes: ByteArray) {
        if (size + bytes.size > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + bytes.size))
        bytes.copyInto(buffer, size)
        size += bytes.size
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)
}
