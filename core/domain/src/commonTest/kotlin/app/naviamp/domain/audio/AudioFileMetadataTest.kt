package app.naviamp.domain.audio

import app.naviamp.audiotags.AudioByteSource
import app.naviamp.audiotags.asAudioByteSource
import app.naviamp.audiotags.readAudioFileTags
import app.naviamp.audiotags.testing.AudioTagFixtures
import app.naviamp.audiotags.testing.Bytes
import app.naviamp.audiotags.testing.SegmentedSource
import app.naviamp.audiotags.testing.id3Frame
import app.naviamp.audiotags.testing.id3Tag
import app.naviamp.audiotags.testing.id3Text
import app.naviamp.audiotags.testing.indexOfAscii
import app.naviamp.audiotags.testing.inflatedMdat
import app.naviamp.audiotags.testing.mpegXingFrame
import app.naviamp.audiotags.testing.oggStream
import app.naviamp.audiotags.testing.vorbisComments
import app.naviamp.domain.*
import app.naviamp.domain.provider.*
import app.naviamp.domain.playback.emptyPlaybackAudioAssetRepository
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class AudioFileMetadataTest {
    @Test fun flacHeaderSuppliesFilePropertiesWithoutConfusingBitrate() {
        val info = assertNotNull(fileInfo(flacHeader()))
        assertEquals(44100, info.samplingRateHz)
        assertEquals(16, info.bitDepth)
        val provider = AudioInfo("FLAC", 847, "audio/flac")
        val merged = assertNotNull(provider.withMissingFileProperties(info))
        assertEquals(847, merged.bitrateKbps)
        assertEquals(44100, merged.samplingRateHz)
        assertEquals(16, merged.bitDepth)
        assertNull(fileInfo(ByteArray(42)))
        assertNull(fileInfo(flacHeader(rate = 0))?.samplingRateHz)
        val hires = assertNotNull(fileInfo(flacHeader(rate = 192000, depth = 24)))
        assertEquals(192000, hires.samplingRateHz)
        assertEquals(24, hires.bitDepth)
        assertEquals(24, provider.copy(bitDepth = 24).withMissingFileProperties(info)?.bitDepth)
    }

    @Test fun streamsBoundedOriginalMetadataWithCacheDisabledAndReusesIt() = runTest {
        val provider = HeaderProvider(flacHeader())
        val service = AudioMetadataSidecarService(emptyPlaybackAudioAssetRepository()) { error("No local file") }
        val result = service.metadataForTrack("account", provider, track, StreamQuality.Original, false)
        assertEquals(44100, result.audioInfo?.samplingRateHz)
        assertEquals(listOf(AudioTag("Title", "Header title")), result.tags)
        assertEquals(StreamQuality.Original, provider.request?.quality)
        assertEquals("bytes=0-${AudioMetadataProbeBlockBytes - 1}", provider.range)
        service.metadataForTrack("account", provider, track, StreamQuality.Original, false)
        assertEquals(1, provider.reads)
        service.metadataForTrack("other-account", provider, track, StreamQuality.Original, false)
        assertEquals(2, provider.reads)
    }

    @Test fun stopsServersThatIgnoreRangeAndRejectsNonzeroRanges() = runTest {
        val provider = HeaderProvider(ByteArray(65536), ignoreRange = true)
        val service = AudioMetadataSidecarService(emptyPlaybackAudioAssetRepository()) { emptyList() }
        service.metadataForTrack("account", provider, track, StreamQuality.Original, false)
        assertEquals(AudioMetadataProbeBlockBytes, provider.delivered)
        val nonzero = HeaderProvider(flacHeader()).also { it.badRange = true }
        val rejected = service.metadataForTrack("second", nonzero, track, StreamQuality.Original, false)
        assertNull(rejected.audioInfo)
        assertTrue(rejected.tags.isEmpty())
    }

    @Test fun localTagsSurviveProbeFailuresAndCompleteProviderMetadataAvoidsTheProbe() = runTest {
        val provider = HeaderProvider(flacHeader()).also { it.failure = IllegalStateException("offline") }
        val service = AudioMetadataSidecarService(emptyPlaybackAudioAssetRepository()) {
            listOf(AudioTag("Title", "Local title"))
        }
        val local = app.naviamp.domain.playback.PlaybackLocalAudio("track.flac", "file://track.flac")
        val result = service.metadataForTrack("account", provider, track, StreamQuality.Original, false, local)
        assertEquals("Local title", result.tags.single().value)
        assertEquals(1, provider.reads)
        service.metadataForTrack("account", provider,
            track.copy(audioInfo = AudioInfo("FLAC", 847, "audio/flac", 16, 44100)),
            StreamQuality.Original, false, local)
        assertEquals(1, provider.reads)
    }

    @Test fun stalledProbesTimeOutAndRemainRetryable() = runTest {
        val provider = HeaderProvider(flacHeader()).also { it.delayMillis = 20_000 }
        val service = AudioMetadataSidecarService(emptyPlaybackAudioAssetRepository()) { emptyList() }
        val timeout = service.metadataForTrack("account", provider, track, StreamQuality.Original, false)
        assertTrue(timeout.tags.isEmpty())
        provider.delayMillis = 0
        assertTrue(service.metadataForTrack("account", provider, track, StreamQuality.Original, false).tags.isNotEmpty())
        assertEquals(2, provider.reads)
    }

    @Test fun failuresRetryButCancellationPropagatesAndSamplesAreNeverProbed() = runTest {
        val provider = HeaderProvider(flacHeader())
        val service = AudioMetadataSidecarService(emptyPlaybackAudioAssetRepository()) { emptyList() }
        provider.failure = IllegalStateException("offline")
        assertTrue(service.metadataForTrack("account", provider, track, StreamQuality.Original, false).tags.isEmpty())
        provider.failure = null
        assertTrue(service.metadataForTrack("account", provider, track, StreamQuality.Original, false).tags.isNotEmpty())
        provider.failure = CancellationException("track changed")
        assertFailsWith<CancellationException> {
            service.metadataForTrack("cancelled", provider, track, StreamQuality.Original, false)
        }
        val reads = provider.reads
        service.metadataForTrack("account", provider, track.copy(id = TrackId("discovery-preview:123")), StreamQuality.Original, false)
        assertEquals(reads, provider.reads)
    }
}

class AudioFileMetadataRangeProbeTest {
    @Test fun tailTagsAndTrailingMovieBoxesCostOneExtraRangeRequest() = runTest {
        val audio = 32L * 1024 * 1024
        val cases = listOf(
            "WavPack" to SegmentedSource(
                AudioTagFixtures.wavPack, zeros = audio,
                insertAt = AudioTagFixtures.wavPack.indexOfAscii("APETAGEX"),
            ),
            "AAC with trailing moov" to inflatedMdat(AudioTagFixtures.m4aAac, audio),
            "ALAC" to SegmentedSource(AudioTagFixtures.m4aAlac, zeros = audio, insertAt = AudioTagFixtures.m4aAlac.size),
            "MP3" to SegmentedSource(AudioTagFixtures.mp3Id3v24, zeros = audio, insertAt = AudioTagFixtures.mp3Id3v24.size),
        )
        cases.forEach { (name, file) ->
            val provider = RangeProvider(file)
            val service = AudioMetadataSidecarService(emptyPlaybackAudioAssetRepository()) { emptyList() }
            val result = service.metadataForTrack(name, provider, track, StreamQuality.Original, false)
            assertEquals("Fixture Title Café", result.tags.firstOrNull { it.key == "Title" }?.value, name)
            assertEquals(-6.5, replayGainFromAudioTags(result.tags)?.trackGainDb, name)
            assertNotNull(lyricsFromAudioTags(result.tags), name)
            assertNotNull(result.audioInfo?.samplingRateHz, name)
            assertTrue(provider.ranges.size <= 2, "$name requested ${provider.ranges}")
            assertTrue(provider.delivered <= 2L * AudioMetadataProbeBlockBytes, "$name transferred ${provider.delivered}")
        }
    }

    @Test fun headTagsStopTheStreamOnceTheyHaveArrived() = runTest {
        val file = SegmentedSource(AudioTagFixtures.flac, zeros = 32L * 1024 * 1024, insertAt = AudioTagFixtures.flac.size)
        val provider = RangeProvider(file, chunkBytes = 1024)
        val service = AudioMetadataSidecarService(emptyPlaybackAudioAssetRepository()) { emptyList() }
        val result = service.metadataForTrack("account", provider, track, StreamQuality.Original, false)
        assertEquals(16, result.audioInfo?.bitDepth)
        assertEquals(listOf("bytes=0-${AudioMetadataProbeBlockBytes - 1}"), provider.ranges)
        assertTrue(provider.delivered < AudioTagFixtures.flac.size, "transferred ${provider.delivered}")
    }

    @Test fun serversThatIgnoreRangeAreReadUntilTagsBeyondTheFirstBlockArrive() = runTest {
        val cover = Bytes().u8(0).ascii("image/jpeg").u8(0).u8(3).u8(0).zeros(100 * 1024).build()
        val tag = id3Tag(4, listOf(
            id3Frame(4, "APIC", cover),
            id3Frame(4, "TIT2", id3Text("After the cover")),
            id3Frame(4, "TXXX", Bytes().u8(3).ascii("REPLAYGAIN_TRACK_GAIN").u8(0).ascii("-4.5 dB").build()),
        ))
        val file = SegmentedSource(tag + mpegXingFrame(10), zeros = 8L * 1024 * 1024, insertAt = tag.size + 417)
        val provider = RangeProvider(file, ignoreRange = true)
        val service = AudioMetadataSidecarService(emptyPlaybackAudioAssetRepository()) { emptyList() }
        val result = service.metadataForTrack("account", provider, track, StreamQuality.Original, false)
        assertEquals("After the cover", result.tags.firstOrNull { it.key == "Title" }?.value)
        assertEquals(-4.5, replayGainFromAudioTags(result.tags)?.trackGainDb)
        assertTrue(provider.delivered <= AudioMetadataProbeBudgetBytes, "transferred ${provider.delivered}")
    }

    @Test fun failedFollowUpRangesKeepTheProbeRetryable() = runTest {
        val file = SegmentedSource(
            AudioTagFixtures.wavPack, zeros = 8L * 1024 * 1024,
            insertAt = AudioTagFixtures.wavPack.indexOfAscii("APETAGEX"),
        )
        val provider = RangeProvider(file, nonzeroStatus = 503)
        val service = AudioMetadataSidecarService(emptyPlaybackAudioAssetRepository()) { emptyList() }
        val partial = service.metadataForTrack("account", provider, track, StreamQuality.Original, false)
        assertNull(replayGainFromAudioTags(partial.tags))
        assertEquals(48000, partial.audioInfo?.samplingRateHz)
        provider.nonzeroStatus = null
        val recovered = service.metadataForTrack("account", provider, track, StreamQuality.Original, false)
        assertEquals(-6.5, replayGainFromAudioTags(recovered.tags)?.trackGainDb)
        val requests = provider.ranges.size
        service.metadataForTrack("account", provider, track, StreamQuality.Original, false)
        assertEquals(requests, provider.ranges.size, "a complete probe is reused")
    }

    @Test fun aLongOggCommentPacketUsesTheWholeBudgetAndMatchesTheLocalRead() = runTest {
        val picture = "METADATA_BLOCK_PICTURE=" + "A".repeat(512 * 1024)
        val comments = vorbisComments("OpusTags", listOf(
            picture,
            "TITLE=After the artwork",
            "LYRICS=[00:01.00]Line after the artwork",
            "REPLAYGAIN_TRACK_GAIN=-3.5 dB",
        ))
        val head = Bytes().ascii("OpusHead").u8(1).u8(2).u16le(312).u32le(48000).zeros(3).build()
        val ogg = oggStream(3, listOf(head, comments))
        val file = SegmentedSource(ogg, zeros = 32L * 1024 * 1024, insertAt = ogg.size)
        val local = readAudioFileTags(file)
        assertEquals("After the artwork", local.title)

        val provider = RangeProvider(file)
        val service = AudioMetadataSidecarService(emptyPlaybackAudioAssetRepository()) { emptyList() }
        val remote = service.metadataForTrack("account", provider, track, StreamQuality.Original, false)
        assertEquals(local.tags, remote.tags, "requested ${provider.ranges}")
        assertEquals(local.audioInfo, remote.audioInfo)
        assertEquals(-3.5, replayGainFromAudioTags(remote.tags)?.trackGainDb)
        assertNotNull(lyricsFromAudioTags(remote.tags))
        assertTrue(provider.delivered <= AudioMetadataProbeBudgetBytes, "transferred ${provider.delivered}")
        // Each continuation starts where the previous range ended, so no byte is fetched twice.
        assertTrue(provider.delivered < ogg.size + 2L * AudioMetadataProbeBlockBytes, "transferred ${provider.delivered}")
    }

    @Test fun nextRangesAlignToTheFileEndAndRespectTheBudget() {
        assertEquals(1000L until 1000L + AudioMetadataProbeBlockBytes, nextProbeRange(1000L..1010L, 10_000_000, 1_000_000))
        val length = 10_000_000L
        assertEquals(length - AudioMetadataProbeBlockBytes until length, nextProbeRange(length - 32 until length, length, 1_000_000))
        assertNull(nextProbeRange(Long.MAX_VALUE..Long.MAX_VALUE, null, 1_000_000))
        assertNull(nextProbeRange(0L..10L, length, 0))
        assertEquals(0L until 300_000L, nextProbeRange(0L until 300_000L, length, 1_000_000))
        assertEquals(
            length - 100 until length,
            nextProbeRange(length - 100 until length - 90, length, 1_000_000, blockBytes = 256 * 1024, alignToEnd = false),
        )
        assertEquals(5000L until 5000L + 256 * 1024, nextProbeRange(5000L..5010L, length, 1_000_000, blockBytes = 256 * 1024))
    }
}

private fun fileInfo(bytes: ByteArray) = readAudioFileTags(bytes.asAudioByteSource()).audioInfo

private class RangeProvider(
    private val file: AudioByteSource,
    private val chunkBytes: Int = 8192,
    var ignoreRange: Boolean = false,
    var nonzeroStatus: Int? = null,
) : MediaProvider {
    override val id = ProviderId("range")
    override val displayName = "Range"
    override val capabilities = ProviderCapabilities(false, false, false, false, false)
    override val supportsPlaybackByteTransport = true
    val ranges = mutableListOf<String>()
    var delivered = 0L
    override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
        onResponse: suspend (ProviderMediaByteResponse) -> Unit,
        writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
        val header = requireNotNull(rangeHeader)
        ranges += header
        val length = requireNotNull(file.lengthBytes)
        val start = header.removePrefix("bytes=").substringBefore('-').toLong()
        nonzeroStatus?.takeIf { start > 0 }?.let { status ->
            onResponse(ProviderMediaByteResponse(status, "text/plain", 0, null))
            return false
        }
        if (ignoreRange) {
            onResponse(ProviderMediaByteResponse(200, "audio/x-test", length, null))
            return stream(0, length - 1, writeChunk)
        }
        val end = minOf(header.substringAfter('-').toLong(), length - 1)
        onResponse(ProviderMediaByteResponse(206, "audio/x-test", end - start + 1, "bytes $start-$end/$length"))
        return stream(start, end, writeChunk)
    }

    private suspend fun stream(start: Long, end: Long, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
        var position = start
        val buffer = ByteArray(chunkBytes)
        while (position <= end) {
            val count = file.read(position, buffer, 0, minOf(chunkBytes.toLong(), end - position + 1).toInt())
            delivered += count
            writeChunk(buffer, count)
            position += count
        }
        return true
    }
    override suspend fun validateConnection(): ConnectionValidation = error("unused")
    override suspend fun recentlyAddedAlbums(limit: Int): List<Album> = error("unused")
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("unused")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("unused")
    override suspend fun artists(limit: Int): List<Artist> = error("unused")
    override suspend fun tracks(limit: Int): List<Track> = error("unused")
    override suspend fun search(query: String, limit: Int): MediaSearchResults = error("unused")
    override suspend fun streamUrl(request: StreamRequest): String = error("unused")
    override fun coverArtUrl(coverArtId: String): String = error("unused")
}

private val track = Track(TrackId("song"), "Track", artistName = "Artist", albumTitle = null,
    durationSeconds = null, coverArtId = null, audioInfo = null, replayGain = null)

private fun flacHeader(rate: Int = 44100, depth: Int = 16): ByteArray {
    val info = ByteArray(34)
    val packed = (rate.toLong() shl 44) or (1L shl 41) or ((depth - 1).toLong() shl 36)
    for (i in 0..7) info[10 + i] = (packed ushr ((7 - i) * 8)).toByte()
    val comment = "TITLE=Header title".encodeToByteArray()
    fun little(value: Int) = ByteArray(4) { (value ushr (8 * it)).toByte() }
    val comments = little(0) + little(1) + little(comment.size) + comment
    return "fLaC".encodeToByteArray() + byteArrayOf(0, 0, 0, 34) + info +
        byteArrayOf(0x84.toByte(), 0, 0, comments.size.toByte()) + comments
}

private class HeaderProvider(private val bytes: ByteArray, val ignoreRange: Boolean = false) : MediaProvider {
    override val id = ProviderId("test")
    override val displayName = "Test"
    override val capabilities = ProviderCapabilities(false, false, false, false, false)
    override val supportsPlaybackByteTransport = true
    var delayMillis = 0L
    var reads = 0
    var delivered = 0
    var badRange = false
    var failure: Exception? = null
    var request: StreamRequest? = null
    var range: String? = null
    override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
        onResponse: suspend (ProviderMediaByteResponse) -> Unit,
        writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
        reads++
        kotlinx.coroutines.delay(delayMillis)
        failure?.let { throw it }
        this.request = request
        range = rangeHeader
        onResponse(ProviderMediaByteResponse(if (ignoreRange) 200 else 206, "audio/flac", bytes.size.toLong(),
            if (badRange) "bytes 1-99/100" else "bytes 0-${bytes.lastIndex}/${bytes.size}"))
        do { delivered += bytes.size; writeChunk(bytes, bytes.size) } while (ignoreRange)
        return true
    }
    override suspend fun validateConnection(): ConnectionValidation = error("unused")
    override suspend fun recentlyAddedAlbums(limit: Int): List<Album> = error("unused")
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("unused")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("unused")
    override suspend fun artists(limit: Int): List<Artist> = error("unused")
    override suspend fun tracks(limit: Int): List<Track> = error("unused")
    override suspend fun search(query: String, limit: Int): MediaSearchResults = error("unused")
    override suspend fun streamUrl(request: StreamRequest): String = error("unused")
    override fun coverArtUrl(coverArtId: String): String = error("unused")
}
