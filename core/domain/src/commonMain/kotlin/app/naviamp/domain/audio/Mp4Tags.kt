package app.naviamp.domain.audio

private class Atom(val type: String, val start: Long, val headerLength: Int, val size: Long) {
    val bodyStart: Long get() = start + headerLength
    val end: Long get() = start + size
}

private fun atomAt(window: ByteWindow, at: Long, limit: Long): Atom? {
    if (at + 8 > limit) return null
    val header = window.bytes(at, 16)
    if (header.size < 8) return null
    var size = header.u32be(0)
    val type = header.latin1(4, 4)
    var headerLength = 8
    when (size) {
        1L -> { size = header.u64be(8); headerLength = 16 }
        0L -> size = limit - at
    }
    if (size < headerLength || at + size > limit) return null
    return Atom(type, at, headerLength, size)
}

private fun children(window: ByteWindow, parentStart: Long, parentEnd: Long): Sequence<Atom> = sequence {
    var at = parentStart
    while (true) {
        val atom = atomAt(window, at, parentEnd) ?: break
        yield(atom)
        at = atom.end
    }
}

private fun child(window: ByteWindow, parent: Atom, vararg path: String, skip: Int = 0): Atom? {
    var current = parent
    var offset = skip
    for (type in path) {
        current = children(window, current.bodyStart + offset, current.end).firstOrNull { it.type == type } ?: return null
        offset = 0
    }
    return current
}

private val Mp4TextItems = mapOf(
    "©nam" to "Title",
    "©ART" to "Artist",
    "aART" to "Album Artist",
    "©alb" to "Album",
    "©day" to "Date",
    "©gen" to "Genre",
    "©wrt" to "Composer",
    "©lyr" to "Lyrics",
    "©cmt" to "Comment",
    "©grp" to "Grouping",
    "cprt" to "Copyright",
    "sonm" to "Title Sort",
    "soar" to "Artist Sort",
    "soaa" to "Album Artist Sort",
    "soal" to "Album Sort",
)

private const val MaxMp4ItemBytes = 1024 * 1024

/**
 * MP4/M4A: walks atom headers only, so a movie box after a large media box costs two header reads.
 * Supports iTunes `ilst` items, freeform (`----`) items such as ReplayGain, and `covr` artwork.
 */
internal fun readMp4(window: ByteWindow): ContainerRead? {
    if (window.ascii(4, 4) != "ftyp") return null
    val moov = children(window, 0, window.length).firstOrNull { it.type == "moov" }
        ?: return ContainerRead(AudioContainer.Mp4, codec = null)
    val fields = TagFields()
    var duration: Long? = null
    var codec: String? = null
    var rate: Int? = null
    var channels: Int? = null
    var bits: Int? = null
    child(window, moov, "mvhd")?.let { mvhd ->
        val body = window.bytes(mvhd.bodyStart, 32)
        val (timescale, length) = if (body.u8(0) == 1) body.u32be(20) to body.u64be(24) else body.u32be(12) to body.u32be(16)
        if (timescale > 0) duration = length * 1000 / timescale
    }
    for (trak in children(window, moov.bodyStart, moov.end).filter { it.type == "trak" }) {
        val handler = child(window, trak, "mdia", "hdlr")?.let { window.ascii(it.bodyStart + 8, 4) }
        if (handler != "soun") continue
        val mediaTimescale = child(window, trak, "mdia", "mdhd")?.let { mdhd ->
            val body = window.bytes(mdhd.bodyStart, 24)
            (if (body.u8(0) == 1) body.u32be(20) else body.u32be(12)).toInt()
        }
        val stsd = child(window, trak, "mdia", "minf", "stbl", "stsd") ?: continue
        val entry = atomAt(window, stsd.bodyStart + 8, stsd.end) ?: continue
        val sample = window.bytes(entry.bodyStart, 28)
        codec = when (entry.type) { "mp4a" -> "AAC"; "alac" -> "ALAC"; "Opus" -> "Opus"; "fLaC" -> "FLAC"; else -> entry.type.uppercase() }
        channels = sample.u16be(16)
        bits = sample.u16be(18)
        rate = mediaTimescale?.takeIf { it > 0 } ?: (sample.u32be(24) shr 16).toInt()
        if (entry.type == "alac") {
            // The ALAC magic cookie holds the real bit depth and a sample rate beyond 16.16 limits.
            children(window, entry.bodyStart + 28, entry.end).firstOrNull { it.type == "alac" }?.let { cookie ->
                val config = window.bytes(cookie.bodyStart + 4, 24)
                config.u8(5).takeIf { it > 0 }?.let { bits = it }
                config.u8(9).takeIf { it > 0 }?.let { channels = it }
                config.u32be(20).toInt().takeIf { it > 0 }?.let { rate = it }
            }
        }
        break
    }
    var artwork: AudioArtworkLocation? = null
    val meta = child(window, moov, "udta", "meta")
    if (meta != null) {
        // ISO meta is a full box; some QuickTime writers omit the version/flags word.
        val skip = if (window.ascii(meta.bodyStart + 4, 4) == "hdlr") 0 else 4
        child(window, meta, "ilst", skip = skip)?.let { ilst ->
            for (item in children(window, ilst.bodyStart, ilst.end)) {
                if (item.type == "covr") {
                    if (artwork == null) children(window, item.bodyStart, item.end).firstOrNull { it.type == "data" }?.let { data ->
                        val kind = window.u32be(data.bodyStart) and 0xFFFFFF
                        artwork = AudioArtworkLocation(
                            data.bodyStart + 8,
                            data.size - data.headerLength - 8,
                            when (kind) { 13L -> "image/jpeg"; 14L -> "image/png"; else -> null },
                        )
                    }
                    continue
                }
                if (item.size > MaxMp4ItemBytes) continue
                readMp4Item(window, item, fields)
            }
        }
    }
    return ContainerRead(
        container = AudioContainer.Mp4,
        codec = codec,
        fields = fields.entries,
        sampleRateHz = rate,
        bitsPerSample = bits,
        channels = channels,
        durationMillis = duration,
        artwork = artwork,
        lossless = codec == "ALAC" || codec == "FLAC",
    )
}

private fun readMp4Item(window: ByteWindow, item: Atom, fields: TagFields) {
    val atoms = children(window, item.bodyStart, item.end).toList()
    val data = atoms.firstOrNull { it.type == "data" } ?: return
    val payload = window.bytes(data.bodyStart + 8, (data.size - data.headerLength - 8).toInt())
    val text by lazy { payload.utf8() }
    when (item.type) {
        in Mp4TextItems -> fields.put(Mp4TextItems.getValue(item.type), text)
        "gnre" -> Id3v1Genres.getOrNull(payload.u16be(0) - 1)?.let { fields.put("Genre", it) }
        "trkn" -> fields.put("Track Number", numberPairText(payload))
        "disk" -> fields.put("Disc Number", numberPairText(payload))
        "tmpo" -> payload.u16be(0).takeIf { it > 0 }?.let { fields.put("BPM", it.toString()) }
        "----" -> atoms.firstOrNull { it.type == "name" }?.let { name ->
            fields.put(window.bytes(name.bodyStart + 4, (name.size - name.headerLength - 4).toInt()).utf8(), text)
        }
    }
}

private fun numberPairText(payload: ByteArray): String? {
    val number = payload.u16be(2).takeIf { it > 0 } ?: return null
    val total = payload.u16be(4).takeIf { it > 0 }
    return if (total == null) number.toString() else "$number/$total"
}
