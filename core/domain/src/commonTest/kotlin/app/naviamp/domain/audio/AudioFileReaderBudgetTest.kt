package app.naviamp.domain.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioFileReaderBudgetTest {
    private val fixtures = mapOf(
        "mp3Id3v24" to AudioTagFixtures.mp3Id3v24,
        "mp3Id3v23" to AudioTagFixtures.mp3Id3v23,
        "mp3Id3v22" to AudioTagFixtures.mp3Id3v22,
        "mp3Id3v1" to AudioTagFixtures.mp3Id3v1,
        "flac" to AudioTagFixtures.flac,
        "oggVorbis" to AudioTagFixtures.oggVorbis,
        "oggOpus" to AudioTagFixtures.oggOpus,
        "m4aAac" to AudioTagFixtures.m4aAac,
        "m4aAlac" to AudioTagFixtures.m4aAlac,
        "wavPack" to AudioTagFixtures.wavPack,
        "monkeysAudio" to AudioTagFixtures.monkeysAudio,
    )

    @Test
    fun everyPrefixReportsOnlyBytesBeyondItAsMissing() {
        fixtures.forEach { (name, bytes) ->
            val full = readAudioFileTags(bytes.asAudioByteSource())
            for (available in 0..bytes.size step 13) {
                val partial = readAudioFileTags(bytes.asAudioByteSource(available, bytes.size.toLong()))
                if (partial.complete) {
                    assertEquals(full.tags, partial.tags, "$name complete at $available bytes")
                } else {
                    val missing = assertNotNull(partial.missing)
                    assertTrue(missing.first >= available, "$name at $available bytes asked for $missing")
                }
            }
            for (available in 0..bytes.size step 13) {
                // While a stream arrives its length may be unknown; the reader must still not fail.
                readAudioFileTags(bytes.asAudioByteSource(available, lengthBytes = null))
            }
        }
    }

    @Test
    fun headTagsAreCompleteBeforeTheAudioArrives() {
        listOf(AudioTagFixtures.flac, AudioTagFixtures.oggOpus, AudioTagFixtures.oggVorbis, AudioTagFixtures.m4aAlac)
            .forEach { bytes ->
                val full = readAudioFileTags(bytes.asAudioByteSource())
                val smallest = (0..bytes.size).first { available ->
                    readAudioFileTags(bytes.asAudioByteSource(available, lengthBytes = null)).complete
                }
                assertTrue(smallest < bytes.size, "${full.container} needed the whole file")
                val streamed = readAudioFileTags(bytes.asAudioByteSource(smallest, lengthBytes = null))
                assertEquals(full.tags, streamed.tags)
                assertEquals(full.title, streamed.title)
            }
    }

    @Test
    fun partialId3PrefixKeepsTagsAndAsksForTheTail() {
        val bytes = AudioTagFixtures.mp3Id3v23
        val head = readAudioFileTags(bytes.asAudioByteSource(bytes.size / 2, bytes.size.toLong()))
        assertFalse(head.complete)
        assertEquals("Fixture Title Café", head.title)
        assertNotNull(head.replayGain)
        assertTrue(assertNotNull(head.missing).first >= bytes.size - 160L)

        val unknownLength = readAudioFileTags(bytes.asAudioByteSource(bytes.size / 2, lengthBytes = null))
        assertEquals("Fixture Title Café", unknownLength.title)
        assertEquals(Long.MAX_VALUE, unknownLength.missing?.first)
    }

    @Test
    fun trailingMovieBoxIsMissingUntilItArrives() {
        val bytes = AudioTagFixtures.m4aAac
        val moov = bytes.indexOfAscii("moov") - 4
        val head = readAudioFileTags(bytes.asAudioByteSource(moov, bytes.size.toLong()))
        assertFalse(head.complete)
        assertNull(head.title)
        assertEquals(moov.toLong(), head.missing?.first)

        val sparse = SparseAudioBytes(bytes.size.toLong())
        sparse.put(0, bytes.copyOfRange(0, 64))
        sparse.put(moov.toLong(), bytes.copyOfRange(moov, bytes.size))
        val ranges = readAudioFileTags(sparse)
        assertTrue(ranges.complete, "missing ${ranges.missing}")
        assertEquals(readAudioFileTags(bytes.asAudioByteSource()).tags, ranges.tags)
    }

    @Test
    fun largeFilesReadOnlyHeaderAndTailRanges() {
        val audio = 8L * 1024 * 1024
        val cases = listOf(
            "FLAC" to SegmentedSource(AudioTagFixtures.flac, zeros = audio, insertAt = AudioTagFixtures.flac.size),
            "MP3" to SegmentedSource(AudioTagFixtures.mp3Id3v23, zeros = audio, insertAt = AudioTagFixtures.mp3Id3v23.size - 128),
            "Opus" to SegmentedSource(AudioTagFixtures.oggOpus, zeros = 0, insertAt = 0),
            "MP4 with trailing moov" to inflatedMdat(AudioTagFixtures.m4aAac, audio),
            "WavPack" to SegmentedSource(
                AudioTagFixtures.wavPack, zeros = audio,
                insertAt = AudioTagFixtures.wavPack.indexOfAscii("APETAGEX"),
            ),
        )
        cases.forEach { (name, source) ->
            val tags = readAudioFileTags(source)
            assertTrue(tags.complete, "$name missing ${tags.missing}")
            assertEquals(listOf("Fixture Artist"), tags.artists, name)
            assertNotNull(tags.replayGain, name)
            assertTrue(tags.cost.bytesRead <= 96 * 1024, "$name read ${tags.cost.bytesRead} bytes")
            assertTrue(tags.cost.nativeReads <= 4, "$name made ${tags.cost.nativeReads} reads")
            assertEquals(tags.cost.bytesRead, source.bytesServed)
        }
    }

    @Test
    fun detectionRejectsTextAndTruncatedData() {
        val html = "<!DOCTYPE html><html><body>Not found</body></html>".encodeToByteArray()
        assertNull(detectAudioContainer(html.asAudioByteSource()))
        assertFalse(readAudioFileTags(html.asAudioByteSource()).isRecognizedAudio)
        assertNull(detectAudioContainer(ByteArray(4096).asAudioByteSource()))
        assertNull(detectAudioContainer(ByteArray(0).asAudioByteSource()))
        val json = """{"error":"Range not satisfiable"}""".encodeToByteArray()
        assertNull(detectAudioContainer(json.asAudioByteSource()))
        // An MPEG sync word alone is not an MP3 stream.
        assertNull(detectAudioContainer(byteArrayOf(-1, -5, -112, 0, 1, 2, 3, 4).asAudioByteSource(lengthBytes = 4096)))
        // Garbage in every container position never throws.
        val random = kotlin.random.Random(699)
        repeat(200) {
            val bytes = random.nextBytes(random.nextInt(0, 2048))
            readAudioFileTags(bytes.asAudioByteSource())
            detectAudioContainer(bytes.asAudioByteSource())
        }
    }

    @Test
    fun mpegStreamsWithoutTagsAreDetected() {
        val bytes = AudioTagFixtures.mp3Id3v1
        assertEquals(AudioContainer.Mp3, detectAudioContainer(bytes.asAudioByteSource()))
        val withoutId3v1 = bytes.copyOf(bytes.size - 128)
        val tags = readAudioFileTags(withoutId3v1.asAudioByteSource())
        assertEquals(AudioContainer.Mp3, tags.container)
        assertTrue(tags.tags.isEmpty())
    }
}

/** A file assembled from [prefix], [zeros] filler bytes inserted at [insertAt], and the rest. */
internal class SegmentedSource(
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
internal fun inflatedMdat(bytes: ByteArray, extra: Long): SegmentedSource {
    val mdat = bytes.indexOfAscii("mdat") - 4
    val size = (bytes[mdat].toLong() and 0xFF shl 24) or (bytes[mdat + 1].toLong() and 0xFF shl 16) or
        (bytes[mdat + 2].toLong() and 0xFF shl 8) or (bytes[mdat + 3].toLong() and 0xFF)
    val patched = bytes.copyOf()
    val grown = size + extra
    for (index in 0..3) patched[mdat + index] = (grown ushr (24 - 8 * index)).toByte()
    return SegmentedSource(patched, extra, (mdat + size).toInt())
}

internal fun ByteArray.indexOfAscii(text: String): Int {
    val needle = text.encodeToByteArray()
    for (index in 0..size - needle.size) {
        if (needle.indices.all { this[index + it] == needle[it] }) return index
    }
    error("$text not found")
}
