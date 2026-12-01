package app.naviamp.audiotags.testing

class Bytes {
    private val out = mutableListOf<Byte>()
    val size: Int get() = out.size
    fun u8(value: Int) = apply { out += value.toByte() }
    fun bytes(value: ByteArray) = apply { value.forEach { out += it } }
    fun ascii(value: String) = bytes(value.encodeToByteArray())
    fun u16be(value: Int) = u8(value shr 8).u8(value)
    fun u16le(value: Int) = u8(value).u8(value shr 8)
    fun u24be(value: Int) = u8(value shr 16).u8(value shr 8).u8(value)
    fun u32be(value: Long) = u8((value shr 24).toInt()).u8((value shr 16).toInt()).u8((value shr 8).toInt()).u8(value.toInt())
    fun u32le(value: Long) = u8(value.toInt()).u8((value shr 8).toInt()).u8((value shr 16).toInt()).u8((value shr 24).toInt())
    fun syncSafe(value: Int) = u8(value shr 21 and 0x7F).u8(value shr 14 and 0x7F).u8(value shr 7 and 0x7F).u8(value and 0x7F)
    fun zeros(count: Int) = apply { repeat(count) { out += 0 } }
    fun build(): ByteArray = out.toByteArray()
}

fun utf16le(text: String): ByteArray = Bytes().u8(0xFF).u8(0xFE).apply { text.forEach { u16le(it.code) } }.build()

fun id3Frame(version: Int, id: String, body: ByteArray): ByteArray = Bytes().ascii(id).apply {
    when (version) {
        2 -> u24be(body.size)
        3 -> u32be(body.size.toLong()).u16be(0)
        else -> syncSafe(body.size).u16be(0)
    }
}.bytes(body).build()

fun id3Text(text: String, encoding: Int = 3): ByteArray = Bytes().u8(encoding).bytes(
    when (encoding) { 0 -> text.encodeToByteArray(); 1 -> utf16le(text); else -> text.encodeToByteArray() },
).build()

fun id3Tag(version: Int, frames: List<ByteArray>, padding: Int = 64): ByteArray {
    val body = Bytes().apply { frames.forEach(::bytes) }.zeros(padding).build()
    return Bytes().ascii("ID3").u8(version).u8(0).u8(0).syncSafe(body.size).bytes(body).build()
}

/** One MPEG-1 Layer III 128 kbps 44.1 kHz frame carrying a Xing header with [frames] frames. */
fun mpegXingFrame(frames: Long): ByteArray =
    Bytes().u8(0xFF).u8(0xFB).u8(0x90).u8(0x64).zeros(32).ascii("Xing").u32be(1).u32be(frames).zeros(417 - 48).build()

fun apeTag(items: List<Pair<String, String>>): ByteArray {
    val body = Bytes().apply {
        items.forEach { (key, value) ->
            val bytes = value.encodeToByteArray()
            u32le(bytes.size.toLong()).u32le(0).ascii(key).u8(0).bytes(bytes)
        }
    }.build()
    return Bytes().bytes(body).ascii("APETAGEX").u32le(2000).u32le(body.size + 32L).u32le(items.size.toLong())
        .u32le(0).zeros(8).build()
}

fun mp4Atom(type: String, vararg children: ByteArray): ByteArray {
    val body = Bytes().apply { children.forEach(::bytes) }.build()
    return Bytes().u32be(8L + body.size).bytes(ByteArray(4) { type[it].code.toByte() }).bytes(body).build()
}

fun mp4Data(kind: Int, payload: ByteArray) = mp4Atom("data", Bytes().u32be(kind.toLong()).u32be(0).bytes(payload).build())
fun mp4Text(type: String, text: String) = mp4Atom(type, mp4Data(1, text.encodeToByteArray()))
fun mp4FullBox(type: String, body: ByteArray) = mp4Atom(type, Bytes().u32be(0).bytes(body).build())

/** A Vorbis comment packet: [magic], a vendor string and the `KEY=value` [comments]. */
fun vorbisComments(magic: String, comments: List<String>): ByteArray = Bytes().ascii(magic).u32le(4).ascii("test")
    .u32le(comments.size.toLong())
    .apply { comments.forEach { val bytes = it.encodeToByteArray(); u32le(bytes.size.toLong()).bytes(bytes) } }
    .build()

/**
 * The pages of one Ogg logical stream carrying [packets]. Each packet starts a new page, a packet
 * longer than one page continues on the next ones, and the first page begins the stream.
 */
fun oggStream(serial: Long, packets: List<ByteArray>, beginsStream: Boolean = true): ByteArray {
    val out = Bytes()
    var sequence = 0L
    packets.forEach { packet ->
        val lacing = IntArray(packet.size / 255 + 1) { if (it < packet.size / 255) 255 else packet.size % 255 }
        var segment = 0
        var bodyAt = 0
        while (segment < lacing.size) {
            val count = minOf(255, lacing.size - segment)
            val body = (segment until segment + count).sumOf { lacing[it] }
            val flags = (if (segment > 0) 1 else 0) or (if (beginsStream && sequence == 0L) 2 else 0)
            out.ascii("OggS").u8(0).u8(flags).zeros(8).u32le(serial).u32le(sequence++).zeros(4).u8(count)
            (segment until segment + count).forEach { out.u8(lacing[it]) }
            out.bytes(packet.copyOfRange(bodyAt, bodyAt + body))
            bodyAt += body
            segment += count
        }
    }
    return out.build()
}
