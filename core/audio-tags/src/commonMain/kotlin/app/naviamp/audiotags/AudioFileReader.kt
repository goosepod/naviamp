package app.naviamp.audiotags

/** Audio containers the reader recognizes from their content, never from a file name. */
enum class AudioContainer(val codecName: String, val contentType: String) {
    Mp3("MP3", "audio/mpeg"),
    Flac("FLAC", "audio/flac"),
    OggVorbis("Vorbis", "audio/ogg"),
    OggOpus("Opus", "audio/ogg"),
    OggFlac("FLAC", "audio/ogg"),
    Mp4("AAC", "audio/mp4"),
    MonkeysAudio("APE", "audio/x-ape"),
    WavPack("WavPack", "audio/x-wavpack"),
}

/** Where embedded artwork lives, so it can be read later instead of during the tag read. */
data class AudioArtworkLocation(
    val offset: Long,
    val length: Long,
    val mimeType: String?,
    val encoding: AudioArtworkEncoding = AudioArtworkEncoding.Raw,
)

enum class AudioArtworkEncoding {
    Raw,

    /** A base64 FLAC picture block inside an Ogg comment packet, which may span pages. */
    Base64FlacPicture,

    /** Inside an unsynchronized ID3v2 tag; the bytes must be decoded before use. */
    Id3Unsynchronized,
}

/** Properties of the file itself, which may differ from a transcoded stream. */
data class AudioFileProperties(
    val codec: String?,
    val contentType: String,
    val sampleRateHz: Int?,
    /** Only reported for lossless codecs; lossy encoders store no meaningful bit depth. */
    val bitDepth: Int?,
)

/** How much a read cost, for I/O budgets and diagnostics. */
data class AudioReadCost(val nativeReads: Int, val bytesRead: Long)

/**
 * Everything the reader found in one audio file.
 *
 * [complete] is false when the reader needed bytes the source could not supply, for example while
 * a stream is still arriving or when only a prefix was fetched. [missing] names the first such range
 * (it starts at [Long.MAX_VALUE] when the tail was needed but the length is unknown). Partial results
 * still carry every tag read before the gap.
 */
class AudioFileTags internal constructor(
    val container: AudioContainer?,
    /** Display-ready tags, merged by key and in a stable order. */
    val tags: List<AudioTag>,
    val properties: AudioFileProperties?,
    val durationMillis: Long?,
    val channels: Int?,
    val artwork: AudioArtworkLocation?,
    val complete: Boolean,
    val missing: LongRange?,
    val cost: AudioReadCost,
    private val fields: List<AudioTag>,
) {
    val isRecognizedAudio: Boolean get() = container != null

    val title: String? get() = first("title")
    val artists: List<String> get() = all("artist")
    val albumArtist: String? get() = first("albumartist")
    val album: String? get() = first("album")
    val trackNumber: Int? get() = numberPair("tracknumber", "track").first
    val trackTotal: Int? get() = numberPair("tracknumber", "track").second ?: first("tracktotal", "totaltracks")?.toIntOrNull()
    val discNumber: Int? get() = numberPair("discnumber", "disc").first
    val discTotal: Int? get() = numberPair("discnumber", "disc").second ?: first("disctotal", "totaldiscs")?.toIntOrNull()
    val year: Int? get() = first("date", "year", "originaldate", "originalyear")?.trim()?.take(4)?.toIntOrNull()?.takeIf { it in 1..9999 }
    val genres: List<String> get() = all("genre")
    val replayGain: AudioTagReplayGain? get() = replayGainFromTags(tags)

    /** The first embedded lyrics value, unparsed (it may be plain text or LRC). */
    val lyricsText: String? get() = first("lyrics", "unsyncedlyrics", "unsynchronizedlyrics", "lyric", "syncedlyrics", "synchronizedlyrics")

    private fun all(vararg keys: String): List<String> =
        fields.filter { it.key.normalizedTagKey() in keys }.map { it.value }.distinct()

    private fun first(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key -> fields.firstOrNull { it.key.normalizedTagKey() == key }?.value }

    private fun numberPair(vararg keys: String): Pair<Int?, Int?> {
        val parts = first(*keys)?.split('/') ?: return null to null
        return parts[0].trim().toIntOrNull() to parts.getOrNull(1)?.trim()?.toIntOrNull()
    }

    override fun toString(): String =
        "AudioFileTags(container=$container, complete=$complete, missing=$missing, tags=$tags, properties=$properties)"
}

/**
 * Reads tags, file properties and the artwork location from any supported container. The format is
 * detected from content. Only header and tail regions are read; audio data and artwork payloads are
 * skipped. A source that cannot supply a needed range yields an incomplete result instead of an error.
 */
fun readAudioFileTags(source: AudioByteSource, chunkBytes: Int = ByteWindow.DefaultChunkBytes): AudioFileTags {
    val window = ByteWindow(source, chunkBytes)
    val read = try {
        readContainer(window)
    } catch (_: RuntimeException) {
        // Malformed files must never interrupt playback or a scan; report what is known.
        null
    }
    return (read ?: ContainerRead(null)).toResult(window)
}

/**
 * Recognizes a supported audio container from the first bytes of [source], checking more than a
 * magic number where a container has none (an MPEG stream must start with two consistent frames).
 * Returns null for anything else, such as an HTML error page or truncated download.
 */
fun detectAudioContainer(source: AudioByteSource): AudioContainer? {
    val window = ByteWindow(source, DetectionChunkBytes, slots = 2)
    return try {
        detect(window)
    } catch (_: RuntimeException) {
        null
    }
}

private const val DetectionChunkBytes = 16 * 1024

/** Collected tags plus container-level properties, before display normalization. */
internal class ContainerRead(
    val container: AudioContainer?,
    val codec: String? = container?.codecName,
    val fields: List<AudioTag> = emptyList(),
    val sampleRateHz: Int? = null,
    val bitsPerSample: Int? = null,
    val channels: Int? = null,
    val durationMillis: Long? = null,
    val artwork: AudioArtworkLocation? = null,
    val lossless: Boolean = false,
) {
    fun withFallback(other: ContainerRead?): ContainerRead {
        if (other == null) return this
        val keys = fields.map { it.key.normalizedTagKey() }.toSet()
        return copy(
            fields = fields + other.fields.filter { it.key.normalizedTagKey() !in keys },
            artwork = artwork ?: other.artwork,
        )
    }

    fun copy(
        container: AudioContainer? = this.container,
        codec: String? = this.codec,
        fields: List<AudioTag> = this.fields,
        sampleRateHz: Int? = this.sampleRateHz,
        bitsPerSample: Int? = this.bitsPerSample,
        channels: Int? = this.channels,
        durationMillis: Long? = this.durationMillis,
        artwork: AudioArtworkLocation? = this.artwork,
        lossless: Boolean = this.lossless,
    ) = ContainerRead(container, codec, fields, sampleRateHz, bitsPerSample, channels, durationMillis, artwork, lossless)

    fun toResult(window: ByteWindow): AudioFileTags {
        val normalized = fields.mapNotNull { tag ->
            val key = tag.key.toDisplayTagName()
            val value = tag.value.trim().trimEnd('\u0000')
            if (key.isBlank() || value.isBlank()) null else AudioTag(key, value)
        }
        val properties = container?.let {
            AudioFileProperties(
                codec = codec,
                contentType = it.contentType,
                sampleRateHz = sampleRateHz?.takeIf { rate -> rate > 0 },
                bitDepth = bitsPerSample?.takeIf { lossless && it > 0 },
            )
        }
        return AudioFileTags(
            container = container,
            tags = normalized.groupedForDisplay(),
            properties = properties,
            durationMillis = durationMillis?.takeIf { it > 0 },
            channels = channels?.takeIf { it > 0 },
            artwork = artwork,
            complete = window.missing == null,
            missing = window.missing,
            cost = AudioReadCost(window.nativeReads, window.bytesRead),
            fields = normalized,
        )
    }
}

/** Accumulates raw key/value pairs in file order. */
internal class TagFields {
    val entries = mutableListOf<AudioTag>()

    fun put(key: String, value: String?) {
        val trimmed = value?.trim()?.trimEnd('\u0000')?.trim() ?: return
        if (key.isBlank() || trimmed.isEmpty()) return
        entries += AudioTag(key.trim(), trimmed)
    }
}

private fun readContainer(window: ByteWindow): ContainerRead? {
    val magic = window.bytes(0, 12)
    return when {
        magic.latin1(4, 4) == "ftyp" -> readMp4(window)
        magic.latin1(0, 4) == "fLaC" -> readFlac(window, 0)
        magic.latin1(0, 4) == "OggS" -> readOgg(window)
        magic.latin1(0, 4) == "MAC " -> readMonkeysAudio(window)?.withFallback(readApeTag(window)?.read)
        magic.latin1(0, 4) == "wvpk" -> readWavPack(window)?.withFallback(readApeTag(window)?.read)
        magic.latin1(0, 3) == "ID3" -> readId3Prefixed(window)
        else -> readMpegWithTrailingTags(window, ContainerRead(null), 0, null)
    }
}

private fun readId3Prefixed(window: ByteWindow): ContainerRead? {
    val id3 = readId3v2(window, 0) ?: return null
    // Some taggers prepend ID3v2 to FLAC; the native FLAC metadata wins.
    if (window.ascii(id3.endOffset, 4) == "fLaC") return readFlac(window, id3.endOffset)?.withFallback(id3.read)
    return readMpegWithTrailingTags(window, id3.read, id3.endOffset, id3.lengthMillis)
}

private fun readMpegWithTrailingTags(
    window: ByteWindow,
    primary: ContainerRead,
    audioStart: Long,
    lengthMillis: Long?,
): ContainerRead? {
    fun trailingTags(): TrailingTags? = if (window.knownLength == null) {
        window.needTail()
        null
    } else {
        readTrailingTags(window)
    }
    // Read the tail first: it bounds the audio, and a partial file asks for it before the audio.
    val trailing = trailingTags()
    val mpeg = readMpegInfo(window, audioStart, trailing?.audioEnd ?: window.length)
    // Without an ID3v2 tag the file is only audio when an MPEG frame was found.
    if (mpeg == null && primary.fields.isEmpty()) return null
    val audioEnd = trailing?.audioEnd ?: window.length
    val duration = mpeg?.let { readMpegDuration(window, it, audioEnd) } ?: lengthMillis
    return primary.withFallback(trailing?.ape).withFallback(trailing?.id3v1).copy(
        container = AudioContainer.Mp3,
        codec = mpeg?.codec ?: AudioContainer.Mp3.codecName,
        sampleRateHz = mpeg?.sampleRateHz,
        channels = mpeg?.channels,
        durationMillis = duration,
    )
}

private class TrailingTags(val ape: ContainerRead?, val id3v1: ContainerRead?, val audioEnd: Long)

private fun readTrailingTags(window: ByteWindow): TrailingTags {
    val ape = readApeTag(window)
    val id3v1 = readId3v1(window)
    return TrailingTags(ape?.read, id3v1, ape?.startOffset ?: (window.length - if (id3v1 != null) 128 else 0))
}

private fun detect(window: ByteWindow): AudioContainer? {
    val magic = window.bytes(0, 36)
    return when {
        magic.latin1(4, 4) == "ftyp" -> AudioContainer.Mp4
        magic.latin1(0, 4) == "fLaC" -> AudioContainer.Flac
        magic.latin1(0, 4) == "OggS" -> detectOgg(window)
        magic.latin1(0, 4) == "MAC " -> AudioContainer.MonkeysAudio
        magic.latin1(0, 4) == "wvpk" -> AudioContainer.WavPack
        magic.latin1(0, 3) == "ID3" -> {
            val end = id3v2End(magic) ?: return null
            if (window.ascii(end, 4) == "fLaC") AudioContainer.Flac
            else AudioContainer.Mp3.takeIf { hasMpegFrames(window, end) }
        }
        else -> AudioContainer.Mp3.takeIf { hasMpegFrames(window, 0) }
    }
}
