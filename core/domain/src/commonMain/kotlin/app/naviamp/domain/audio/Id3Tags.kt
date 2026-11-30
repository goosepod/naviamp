package app.naviamp.domain.audio

internal class Id3v2Result(val read: ContainerRead, val endOffset: Long, val lengthMillis: Long?)

private val Id3v22FrameIds = mapOf(
    "TT1" to "TIT1", "TT2" to "TIT2", "TT3" to "TIT3", "TP1" to "TPE1", "TP2" to "TPE2", "TP3" to "TPE3",
    "TP4" to "TPE4", "TAL" to "TALB", "TRK" to "TRCK", "TPA" to "TPOS", "TYE" to "TYER", "TCO" to "TCON",
    "TCM" to "TCOM", "TXT" to "TEXT", "TCR" to "TCOP", "TPB" to "TPUB", "TBP" to "TBPM", "TRC" to "TSRC",
    "TLE" to "TLEN", "TOR" to "TORY", "TEN" to "TENC", "TSS" to "TSSE", "TXX" to "TXXX", "COM" to "COMM",
    "ULT" to "USLT", "SLT" to "SYLT", "POP" to "POPM", "PIC" to "APIC",
)

private val Id3FrameNames = mapOf(
    "TIT2" to "Title",
    "TPE1" to "Artist",
    "TPE2" to "Album Artist",
    "TALB" to "Album",
    "TRCK" to "Track Number",
    "TPOS" to "Disc Number",
    "TDRC" to "Date",
    "TYER" to "Year",
    "TDOR" to "Original Date",
    "TORY" to "Original Year",
    "TCON" to "Genre",
    "TCOM" to "Composer",
    "TEXT" to "Lyricist",
    "TCOP" to "Copyright",
    "TPUB" to "Publisher",
    "TBPM" to "BPM",
    "TSRC" to "ISRC",
    "TSO2" to "Album Artist Sort",
    "TSOA" to "Album Sort",
    "TSOP" to "Artist Sort",
    "TSOT" to "Title Sort",
)

/** Text and lyrics frames larger than this are skipped; artwork payloads are never read. */
private const val MaxId3TextFrameBytes = 1024 * 1024
private const val MaxUnsynchronizedTagBytes = 16 * 1024 * 1024

/** The end offset of the ID3v2 tag whose 10-byte header starts [header], or null. */
internal fun id3v2End(header: ByteArray, start: Long = 0): Long? {
    if (header.size < 10 || header.latin1(0, 3) != "ID3" || header.u8(3) !in 2..4) return null
    val footer = if (header.u8(3) == 4 && header.u8(5) and 0x10 != 0) 10 else 0
    return start + 10 + header.syncSafe(6) + footer
}

/** Reads ID3v2.2, 2.3 and 2.4 frames without loading picture payloads. */
internal fun readId3v2(window: ByteWindow, start: Long): Id3v2Result? {
    val header = window.bytes(start, 10)
    val end = id3v2End(header, start) ?: return null
    val version = header.u8(3)
    val flags = header.u8(5)
    val tagSize = header.syncSafe(6).toLong()
    val bodyStart = start + 10
    val unsynchronized = flags and 0x80 != 0 && version < 4
    val read: (Long, Int) -> ByteArray = if (unsynchronized) {
        if (tagSize > MaxUnsynchronizedTagBytes) return Id3v2Result(ContainerRead(AudioContainer.Mp3), end, null)
        val decoded = window.bytes(bodyStart, tagSize.toInt()).deunsynchronize();
        { position, count ->
            decoded.copyOfRange(position.coerceIn(0, decoded.size.toLong()).toInt(), (position + count).coerceIn(0, decoded.size.toLong()).toInt())
        }
    } else {
        { position, count -> window.bytes(bodyStart + position, count) }
    }
    // After unsynchronization the frames end where the decoded bytes end.
    val framesEnd = if (unsynchronized) read(0, Int.MAX_VALUE).size.toLong() else tagSize
    var position = 0L
    if (flags and 0x40 != 0 && version >= 3) {
        val extended = read(position, 4)
        position += if (version == 4) extended.syncSafe(0).toLong() else extended.u32be(0) + 4
    }
    val idLength = if (version == 2) 3 else 4
    val headerLength = if (version == 2) 6 else 10
    val fields = TagFields()
    var lengthMillis: Long? = null
    var artwork: AudioArtworkLocation? = null
    var artworkIsFront = false
    while (position + headerLength <= framesEnd) {
        val frameHeader = read(position, headerLength)
        if (frameHeader.size < headerLength) break
        val rawId = frameHeader.latin1(0, idLength)
        if (!rawId.isFrameId()) break
        var size = when (version) {
            2 -> frameHeader.u24be(3).toLong()
            3 -> frameHeader.u32be(4)
            else -> frameHeader.syncSafe(4).toLong()
        }
        // Some 2.4 writers store plain integers; trust whichever size lands on a valid next frame.
        if (version == 4 && size >= 0x80) {
            val plain = frameHeader.u32be(4)
            fun landsOnFrame(next: Long) = next + headerLength > framesEnd ||
                read(next, 4).let { it.latin1(0, 4).isFrameId() || it.all { byte -> byte == 0.toByte() } }
            if (!landsOnFrame(position + headerLength + size) && landsOnFrame(position + headerLength + plain)) size = plain
        }
        if (size <= 0 || position + headerLength + size > framesEnd) break
        val frameFlags = if (version == 2) 0 else frameHeader.u16be(8)
        val id = if (version == 2) Id3v22FrameIds[rawId] ?: rawId else rawId
        var dataStart = position + headerLength
        var dataLength = size
        val skip = when (version) {
            3 -> frameFlags and 0x00C0 != 0 // compressed or encrypted
            4 -> frameFlags and 0x000C != 0
            else -> false
        }
        if (version == 3 && frameFlags and 0x0020 != 0) { dataStart++; dataLength-- }
        if (version == 4 && frameFlags and 0x0040 != 0) { dataStart++; dataLength-- }
        if (version == 4 && frameFlags and 0x0001 != 0) { dataStart += 4; dataLength -= 4 }
        val frameUnsynchronized = version == 4 && frameFlags and 0x0002 != 0
        if (!skip && dataLength > 0) {
            if (id == "APIC") {
                val head = read(dataStart, minOf(dataLength, 1024L).toInt())
                    .let { if (frameUnsynchronized) it.deunsynchronize() else it }
                val picture = parsePictureHeader(head, version)
                if (picture != null && (artwork == null || (!artworkIsFront && picture.isFront))) {
                    val encoding = if (unsynchronized || frameUnsynchronized) AudioArtworkEncoding.Id3Unsynchronized else AudioArtworkEncoding.Raw
                    val offset = if (unsynchronized) -1L else bodyStart + dataStart + picture.dataOffset
                    artwork = AudioArtworkLocation(offset, dataLength - picture.dataOffset, picture.mimeType, encoding)
                    artworkIsFront = picture.isFront
                }
            } else if (id.isSupportedTextFrame() && dataLength <= MaxId3TextFrameBytes) {
                val body = read(dataStart, dataLength.toInt())
                    .let { if (frameUnsynchronized) it.deunsynchronize() else it }
                if (id == "TLEN") lengthMillis = decodeTextValues(body).firstOrNull()?.trim()?.toLongOrNull()
                readId3Frame(id, body, fields)
            }
        }
        position += headerLength + size
    }
    val tag = ContainerRead(AudioContainer.Mp3, fields = fields.entries, artwork = artwork)
    return Id3v2Result(tag, end, lengthMillis)
}

private fun String.isFrameId(): Boolean = isNotEmpty() && all { it in 'A'..'Z' || it in '0'..'9' }

private fun String.isSupportedTextFrame(): Boolean =
    startsWith("T") || this == "COMM" || this == "USLT" || this == "SYLT" || this == "POPM"

private fun readId3Frame(id: String, body: ByteArray, fields: TagFields) {
    if (body.isEmpty()) return
    when {
        id == "TXXX" -> {
            val values = decodeTextValues(body)
            if (values.size >= 2) {
                // ffmpeg stores unsynchronized lyrics as TXXX:USLT.
                val key = if (values[0].equals("USLT", ignoreCase = true)) "Lyrics" else values[0]
                fields.put(key, values.drop(1).joinToString("; "))
            } else if (values.size == 1) {
                fields.put("User text", values[0])
            }
        }
        id == "TLEN" -> Unit
        id == "TCON" -> decodeTextValues(body).flatMap(::id3Genres).forEach { fields.put("Genre", it) }
        id.startsWith("T") -> {
            val key = Id3FrameNames[id] ?: id
            decodeTextValues(body).forEach { fields.put(key, it) }
        }
        id == "COMM" -> fields.put("Comment", decodeCommentFrame(body))
        id == "USLT" -> fields.put("Lyrics", decodeCommentFrame(body))
        id == "SYLT" -> fields.put("Synced Lyrics", decodeSynchronizedLyricsFrame(body))
        id == "POPM" -> fields.put("Popularimeter", body.toHexPreview())
    }
}

private class PictureHeader(val dataOffset: Int, val isFront: Boolean, val mimeType: String?)

private fun parsePictureHeader(head: ByteArray, version: Int): PictureHeader? {
    if (head.isEmpty()) return null
    val encoding = head.u8(0)
    var at: Int
    val mime: String?
    if (version == 2) {
        mime = when (head.latin1(1, 3).uppercase()) { "PNG" -> "image/png"; "JPG" -> "image/jpeg"; else -> null }
        at = 4
    } else {
        val end = head.indexOfTerminator(1, 1)
        if (end < 0) return null
        mime = head.latin1(1, end - 1).ifBlank { null }
        at = end + 1
    }
    val type = head.u8(at)
    at++
    val width = encoding.terminatorWidth()
    val descriptionEnd = head.indexOfTerminator(at, width)
    if (descriptionEnd < 0) return null
    return PictureHeader(descriptionEnd + width, type == 3, mime)
}

private fun Int.terminatorWidth(): Int = if (this == 1 || this == 2) 2 else 1

private fun ByteArray.indexOfTerminator(from: Int, width: Int): Int {
    var at = from
    while (at + width - 1 < size) {
        if (width == 1 && this[at] == 0.toByte()) return at
        if (width == 2 && this[at] == 0.toByte() && this[at + 1] == 0.toByte()) return at
        at += width
    }
    return -1
}

/** Splits a text frame into its null-separated values. */
private fun decodeTextValues(body: ByteArray): List<String> {
    if (body.isEmpty()) return emptyList()
    val encoding = body.u8(0)
    val width = encoding.terminatorWidth()
    val values = mutableListOf<String>()
    var at = 1
    var bigEndian: Boolean? = null
    while (at < body.size) {
        val end = body.indexOfTerminator(at, width).let { if (it < 0) body.size else it }
        val text = when (encoding) {
            0 -> body.latin1(at, end - at)
            1 -> {
                // Later UTF-16 values may omit their BOM and inherit the first value's byte order.
                if (end - at >= 2) when (body.u16be(at)) { 0xFEFF -> bigEndian = true; 0xFFFE -> bigEndian = false }
                body.utf16(at, end - at, bigEndianDefault = bigEndian ?: false)
            }
            2 -> body.utf16(at, end - at, bigEndianDefault = true)
            else -> body.utf8(at, end - at)
        }
        values += text
        at = end + width
    }
    return values.map { it.trim(' ', '\u0000') }.filter { it.isNotBlank() }
}

private fun decodeEncodedText(encoding: Int, bytes: ByteArray, from: Int, end: Int): String =
    when (encoding) {
        0 -> bytes.latin1(from, end - from)
        1 -> bytes.utf16(from, end - from, bigEndianDefault = false)
        2 -> bytes.utf16(from, end - from, bigEndianDefault = true)
        else -> bytes.utf8(from, end - from)
    }.trimEnd('\u0000')

/** COMM and USLT: encoding, language, a terminated description, then the text. */
private fun decodeCommentFrame(body: ByteArray): String {
    if (body.size <= 4) return ""
    val encoding = body.u8(0)
    val width = encoding.terminatorWidth()
    val descriptionEnd = body.indexOfTerminator(4, width)
    val textStart = if (descriptionEnd < 0) 4 else descriptionEnd + width
    return decodeEncodedText(encoding, body, textStart, body.size).trim()
}

private fun decodeSynchronizedLyricsFrame(body: ByteArray): String {
    if (body.size <= 6) return ""
    val encoding = body.u8(0)
    val timestampFormat = body.u8(4)
    if (timestampFormat != 2) return ""
    val width = encoding.terminatorWidth()
    var offset = body.indexOfTerminator(6, width).let { if (it < 0) return "" else it + width }
    val lines = mutableListOf<String>()
    while (offset < body.size) {
        val textEnd = body.indexOfTerminator(offset, width)
        if (textEnd < 0 || textEnd + width + 4 > body.size) break
        val text = decodeEncodedText(encoding, body, offset, textEnd).trim()
        val timeMillis = body.u32be(textEnd + width)
        offset = textEnd + width + 4
        if (text.isNotBlank()) lines += "${timeMillis.toLrcTimestamp()} $text"
    }
    return lines.joinToString("\n")
}

private fun ByteArray.utf16(from: Int, count: Int, bigEndianDefault: Boolean): String {
    var at = from
    val end = minOf(size, from + count)
    var bigEndian = bigEndianDefault
    if (end - at >= 2) {
        val bom = u16be(at)
        if (bom == 0xFEFF) { bigEndian = true; at += 2 } else if (bom == 0xFFFE) { bigEndian = false; at += 2 }
    }
    val builder = StringBuilder((end - at).coerceAtLeast(0) / 2)
    while (at + 1 < end) {
        val unit = if (bigEndian) u16be(at) else u16le(at)
        if (unit != 0 && unit != 0xFEFF) builder.append(unit.toChar())
        at += 2
    }
    return builder.toString()
}

private fun ByteArray.deunsynchronize(): ByteArray {
    val output = ByteArray(size)
    var written = 0
    var index = 0
    while (index < size) {
        output[written++] = this[index]
        if (this[index] == 0xFF.toByte() && index + 1 < size && this[index + 1] == 0.toByte()) index++
        index++
    }
    return output.copyOf(written)
}

private fun ByteArray.toHexPreview(): String =
    take(24).joinToString(" ") { byte -> byte.toUByte().toString(16).padStart(2, '0').uppercase() }

private fun Long.toLrcTimestamp(): String {
    val minutes = this / 60_000
    val seconds = (this % 60_000) / 1_000
    val centiseconds = (this % 1_000) / 10
    return "[${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}.${centiseconds.toString().padStart(2, '0')}]"
}

private fun id3Genres(value: String): List<String> {
    val results = mutableListOf<String>()
    var rest = value.trim()
    while (rest.startsWith("(")) {
        val close = rest.indexOf(')')
        if (close < 0) break
        rest.substring(1, close).toIntOrNull()?.let(Id3v1Genres::getOrNull)?.let(results::add)
        rest = rest.substring(close + 1)
    }
    rest.trim().takeIf(String::isNotEmpty)?.let { results += it.toIntOrNull()?.let(Id3v1Genres::getOrNull) ?: it }
    return results
}

/** ID3v1 and v1.1 in the last 128 bytes of the file. */
internal fun readId3v1(window: ByteWindow): ContainerRead? {
    if (window.length < 128) return null
    val tag = window.bytes(window.length - 128, 128)
    if (tag.latin1(0, 3) != "TAG") return null
    fun text(from: Int, count: Int) = tag.latin1(from, count).trimEnd('\u0000', ' ').substringBefore('\u0000')
    val fields = TagFields()
    fields.put("Title", text(3, 30))
    fields.put("Artist", text(33, 30))
    fields.put("Album", text(63, 30))
    fields.put("Year", text(93, 4))
    if (tag.u8(125) == 0 && tag.u8(126) != 0) {
        fields.put("Comment", text(97, 28))
        fields.put("Track Number", tag.u8(126).toString())
    } else {
        fields.put("Comment", text(97, 30))
    }
    Id3v1Genres.getOrNull(tag.u8(127))?.let { fields.put("Genre", it) }
    return ContainerRead(AudioContainer.Mp3, fields = fields.entries)
}

internal val Id3v1Genres = listOf(
    "Blues", "Classic Rock", "Country", "Dance", "Disco", "Funk", "Grunge", "Hip-Hop", "Jazz", "Metal",
    "New Age", "Oldies", "Other", "Pop", "R&B", "Rap", "Reggae", "Rock", "Techno", "Industrial",
    "Alternative", "Ska", "Death Metal", "Pranks", "Soundtrack", "Euro-Techno", "Ambient", "Trip-Hop", "Vocal", "Jazz+Funk",
    "Fusion", "Trance", "Classical", "Instrumental", "Acid", "House", "Game", "Sound Clip", "Gospel", "Noise",
    "Alternative Rock", "Bass", "Soul", "Punk", "Space", "Meditative", "Instrumental Pop", "Instrumental Rock", "Ethnic", "Gothic",
    "Darkwave", "Techno-Industrial", "Electronic", "Pop-Folk", "Eurodance", "Dream", "Southern Rock", "Comedy", "Cult", "Gangsta",
    "Top 40", "Christian Rap", "Pop/Funk", "Jungle", "Native US", "Cabaret", "New Wave", "Psychedelic", "Rave", "Showtunes",
    "Trailer", "Lo-Fi", "Tribal", "Acid Punk", "Acid Jazz", "Polka", "Retro", "Musical", "Rock & Roll", "Hard Rock",
)
