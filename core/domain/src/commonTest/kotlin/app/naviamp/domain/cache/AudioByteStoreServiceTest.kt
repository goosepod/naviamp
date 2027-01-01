package app.naviamp.domain.cache

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.network.SharedHttpResponse
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioByteStoreServiceTest {
    @Test
    fun aPredictedOriginalRecordsWhetherTheServerConfirmedTheFile() = runTest {
        val mp3At320 = app.naviamp.domain.StreamQuality.Transcoded(app.naviamp.domain.AudioCodec.Mp3, 320)
        val request = StreamRequest(TrackId("track"), mp3At320, expectsOriginalFile = true)
        fun response(length: Long?, ranges: String?) =
            app.naviamp.domain.provider.ProviderMediaByteResponse(200, "audio/mpeg", length, null, ranges)
        // (response, request, served original) — only a complete stored file of the received length that
        // is also the original size counts; a server can store a transcode and serve it the same way.
        val cases = listOf(
            Triple(response(6, "bytes"), request, true) to 6L,
            Triple(response(6, "bytes"), request, false) to 9L,
            Triple(response(6, "bytes"), request, false) to null,
            Triple(response(null, "none"), request, false) to 6L,
            Triple(response(6, null), request, false) to 6L,
            Triple(response(7, "bytes"), request, false) to 7L,
            Triple(response(6, "bytes"), request.copy(expectsOriginalFile = false), false) to 6L,
        )
        for ((expectation, originalSize) in cases) {
            val (byteResponse, streamRequest, servedOriginal) = expectation
            val store = RecordingAudioByteStore()
            val provider = RecordingMediaProvider(downloaded = true, byteResponse = byteResponse)
            val stored = AudioByteStoreService(store, NoopHttpClient).writeProviderAudio(
                sourceId = "source", trackId = TrackId("track"), qualityKey = "mp3-320", contentType = "audio/mpeg",
                provider = provider, streamUrl = "https://example.test/stream", errorMessage = "failed",
                streamRequest = streamRequest, originalSizeBytes = originalSize,
            )
            assertEquals(servedOriginal, stored.servedOriginalFile, "$byteResponse $streamRequest $originalSize")
            assertEquals("abcdef", store.bytes.decodeToString())
            if (streamRequest.expectsOriginalFile) {
                assertEquals(listOf(streamRequest), provider.streamedRequests)
                assertEquals(0, provider.downloadCalls)
            } else {
                assertEquals(1, provider.downloadCalls, "An ordinary request keeps the download path")
            }
        }
    }

    @Test
    fun stableAudioFileNameUsesSourceTrackAndQuality() {
        assertEquals(
            "e87fef48031de2bf17c06896156c8212",
            stableAudioFileName("source", "track", "original"),
        )
    }

    @Test
    fun ownedAudioFileNameRequiresAHashAndKnownAudioExtension() {
        assertTrue(isNaviampOwnedAudioFileName("e87fef48031de2bf17c06896156c8212.flac"))
        assertTrue(isNaviampOwnedAudioFileName("0123456789abcdef0123456789abcdef01234567.ogg"))
        assertFalse(isNaviampOwnedAudioFileName("track.flac"))
        assertFalse(isNaviampOwnedAudioFileName("e87fef48031de2bf17c06896156c8212.txt"))
        assertFalse(isNaviampOwnedAudioFileName("../e87fef48031de2bf17c06896156c8212.flac"))
    }

    @Test
    fun audioExtensionMapsCommonAudioContentTypes() {
        assertEquals(".mp3", "audio/mpeg".audioExtension())
        assertEquals(".flac", "audio/flac; charset=utf-8".audioExtension())
        assertEquals(".aac", "audio/aacp".audioExtension())
        assertEquals(".m4a", "audio/x-m4a".audioExtension())
        assertEquals(".audio", null.audioExtension())
    }

    @Test
    fun writeProviderAudioStreamsProviderBytesThroughStore() = runTest {
        val store = RecordingAudioByteStore()
        val provider = RecordingMediaProvider(downloaded = true)
        val service = AudioByteStoreService(store, NoopHttpClient, uniqueSuffix = { "0".repeat(32) })

        val stored = service.writeProviderAudio(
            sourceId = "source",
            trackId = TrackId("track"),
            qualityKey = "original",
            contentType = "audio/flac",
            provider = provider,
            streamUrl = "https://example.test/stream.flac",
            errorMessage = "failed",
            recordPendingFile = { store.pendingPaths += it },
        )

        val stem = "e87fef48031de2bf17c06896156c8212" + "0".repeat(32)
        assertEquals("$stem.part", store.temporaryFileName)
        assertEquals("https://example.test/stream.flac", provider.downloadedUrl)
        assertEquals("abcdef", store.bytes.decodeToString())
        // Unrecognized bytes keep the neutral extension and do not claim the requested FLAC type.
        assertEquals("/audio/$stem.audio", stored.filePath)
        assertEquals(null, stored.contentType)
        assertEquals(6, stored.sizeBytes)
        assertEquals(listOf("/audio/$stem.part", "/audio/$stem.audio"), store.pendingPaths)
    }

    @Test
    fun everyWriteUsesANewOwnedFileNameSoAReplacementNeverOverwritesTheCurrentCopy() = runTest {
        val store = RecordingAudioByteStore()
        val service = AudioByteStoreService(store, NoopHttpClient)
        suspend fun write() = service.writeProviderAudio("source", TrackId("track"), "original", "audio/flac",
            RecordingMediaProvider(true), "https://example.test/audio", "failed")

        val first = write().filePath.substringAfterLast('/')
        val second = write().filePath.substringAfterLast('/')

        assertTrue(first != second)
        assertTrue(isNaviampOwnedAudioFileName(first))
        assertTrue(isNaviampOwnedAudioFileName(second))
        assertTrue(isNaviampOwnedAudioFileName(store.temporaryFileName!!))
    }

    @Test
    fun writeProviderAudioDeletesFailedZeroByteWrites() = runTest {
        val store = RecordingAudioByteStore(sizeBytes = 0)
        val service = AudioByteStoreService(store, NoopHttpClient, uniqueSuffix = { "0".repeat(32) })

        assertFailsWith<IllegalStateException> {
            service.writeProviderAudio(
                sourceId = "source",
                trackId = TrackId("track"),
                qualityKey = "original",
                contentType = "audio/flac",
                provider = RecordingMediaProvider(downloaded = true),
                streamUrl = "https://example.test/stream.flac",
                errorMessage = "failed",
            )
        }

        assertEquals(listOf("/audio/e87fef48031de2bf17c06896156c8212" + "0".repeat(32) + ".audio"), store.deleted)
    }

    @Test
    fun writeProviderAudioPropagatesProviderDownloadFailure() = runTest {
        val service = AudioByteStoreService(RecordingAudioByteStore(), NoopHttpClient)

        assertFailsWith<IllegalStateException> {
            service.writeProviderAudio(
                sourceId = "source",
                trackId = TrackId("track"),
                qualityKey = "original",
                contentType = "audio/flac",
                provider = RecordingMediaProvider(downloaded = false),
                streamUrl = "https://example.test/stream.flac",
                errorMessage = "failed",
            )
        }
    }

    @Test
    fun writeProviderAudioCoalescesConcurrentWritesForSameKey() = runTest {
        val store = RecordingAudioByteStore(writeDelayMillis = 20)
        val provider = RecordingMediaProvider(downloaded = true)
        val service = AudioByteStoreService(store, NoopHttpClient)

        val results = listOf(
            async {
                service.writeProviderAudio(
                    sourceId = "source",
                    trackId = TrackId("track"),
                    qualityKey = "original",
                    contentType = "audio/flac",
                    provider = provider,
                    streamUrl = "https://example.test/stream.flac",
                    errorMessage = "failed",
                )
            },
            async {
                service.writeProviderAudio(
                    sourceId = "source",
                    trackId = TrackId("track"),
                    qualityKey = "original",
                    contentType = "audio/flac",
                    provider = provider,
                    streamUrl = "https://example.test/stream.flac",
                    errorMessage = "failed",
                )
            },
        ).awaitAll()

        assertEquals(results.first(), results.last())
        assertEquals(1, store.writeCalls)
        assertEquals(1, provider.downloadCalls)
    }

    @Test
    fun cancelledTransferCanBeRetriedWithoutRetainingItsFailedInFlightEntry() = runTest {
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val base = RecordingMediaProvider(downloaded = true)
        val blocked = object : MediaProvider by base {
            override suspend fun downloadStream(url: String, httpClient: SharedHttpClient,
                writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                entered.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val service = AudioByteStoreService(RecordingAudioByteStore(), NoopHttpClient)
        suspend fun write(provider: MediaProvider) = service.writeProviderAudio(
            "source", TrackId("track"), "original", "audio/flac", provider,
            "https://example.test/audio", "failed",
        )
        val job = async { write(blocked) }
        entered.await()
        job.cancel()
        job.join()
        assertEquals(6L, write(base).sizeBytes)
        assertEquals(1, base.downloadCalls)
    }

    @Test
    fun audioBudgetRejectsOversizedChunksBeforeWritingAndAllowsExactLimit() = runTest {
        for (limit in listOf(0L, 5L)) {
            val store = RecordingAudioByteStore()
            val service = AudioByteStoreService(store, NoopHttpClient)
            assertFailsWith<IllegalStateException> {
                service.writeProviderAudio("source", TrackId("track"), "original", "audio/flac",
                    RecordingMediaProvider(true), "https://example.test/audio", "failed", maxBytes = limit)
            }
            assertTrue(store.bytes.isEmpty())
        }
        val service = AudioByteStoreService(RecordingAudioByteStore(), NoopHttpClient)
        assertEquals(6L, service.writeProviderAudio("source", TrackId("track"), "original", "audio/flac",
            RecordingMediaProvider(true), "https://example.test/audio", "failed", maxBytes = 6).sizeBytes)
    }

    @Test
    fun providerWriteKeepsTheDirectoryRecordedBeforeCreatingTheTemporaryFile() = runTest {
        val original = RecordingAudioByteStore(directory = "/before")
        val replacement = RecordingAudioByteStore(directory = "/after")
        var current: AudioByteStore = original
        val mutable = object : AudioByteStore by original {
            override fun snapshotForWrite() = current
            override fun audioFilePath(fileName: String) = current.audioFilePath(fileName)
            override suspend fun writeAudioBytes(temporaryFileName: String, errorMessage: String,
                writeBytes: suspend (AudioByteWriter) -> String) =
                current.writeAudioBytes(temporaryFileName, errorMessage, writeBytes)
        }
        val paths = mutableListOf<String>()
        val service = AudioByteStoreService(mutable, NoopHttpClient)

        val stored = service.writeProviderAudio(
            "source", TrackId("track"), "original", "audio/flac",
            RecordingMediaProvider(true), "https://example.test/audio", "failed",
            recordPendingFile = {
                paths += it
                current = replacement
            },
        )

        assertEquals(listOf(original.audioFilePath(checkNotNull(original.temporaryFileName)), stored.filePath), paths)
        assertEquals(1, original.writeCalls)
        assertEquals(0, replacement.writeCalls)
    }

    @Test
    fun rangedWriteRecordsTheFinalFileInTheDirectoryWhereItOpenedTheTemporaryFile() = runTest {
        val original = RecordingAudioByteStore(directory = "/before")
        val replacement = RecordingAudioByteStore(directory = "/after")
        var current: AudioByteStore = original
        val mutable = object : AudioByteStore by original {
            override fun snapshotForWrite() = current
            override fun audioFilePath(fileName: String) = current.audioFilePath(fileName)
        }
        val paths = mutableListOf<String>()
        val bytes = "abcdef".encodeToByteArray()

        val stored = AudioByteStoreService(mutable, NoopHttpClient).writeStreamedAudio(
            "source", TrackId("track"), "original", "audio/flac", "failed", bytes.size.toLong(), null,
            recordPendingFile = { paths += it },
        ) { file ->
            file.write(0, bytes, bytes.size)
            current = replacement
            bytes.size.toLong()
        }

        assertEquals(listOf(original.audioFilePath(checkNotNull(original.temporaryFileName)), stored.filePath), paths)
    }

    @Test
    fun downloadCompletionComparesOnlyUnencodedDeclaredLengths() {
        fun complete(length: String?, encoding: String?, actual: Long) =
            app.naviamp.domain.network.isHttpDownloadComplete(length, encoding, actual)
        assertTrue(complete("32", null, 32))
        assertFalse(complete("4096", null, 32))
        assertFalse(complete("16", "identity", 32))
        assertFalse(complete("-1", null, 32))
        assertTrue(complete(null, null, 32))
        assertTrue(complete("16", "gzip", 32))
    }

    @Test
    fun emptyAndErrorDocumentsFailBeforeTheStoreCommits() = runTest {
        for (body in listOf("", "  <!DOCTYPE html><html>Error</html>", "<?xml version=\"1.0\"?><error/>", "{\"error\":1}", "[1]")) {
            var committed = false
            val store = object : AudioByteStore {
                override fun audioFilePath(fileName: String) = "/audio/$fileName"
                override suspend fun writeAudioBytes(temporaryFileName: String, errorMessage: String,
                    writeBytes: suspend (AudioByteWriter) -> String): StoredAudioBytes {
                    val fileName = writeBytes(AudioByteWriter { _, _ -> })
                    committed = true
                    return StoredAudioBytes(fileName, body.length.toLong())
                }
                override fun deleteAudioBytes(filePath: String) = Unit
            }
            val provider = object : MediaProvider by RecordingMediaProvider(true) {
                override suspend fun downloadStream(url: String, httpClient: SharedHttpClient,
                    writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                    for (byte in body.encodeToByteArray()) writeChunk(byteArrayOf(byte), 1)
                    return true
                }
            }
            assertFailsWith<IllegalStateException> {
                AudioByteStoreService(store, NoopHttpClient).writeProviderAudio("source", TrackId("track"),
                    "original", "audio/flac", provider, "https://example.test/audio", "failed")
            }
            assertFalse(committed)
        }
    }

    private class RecordingAudioByteStore(
        private val sizeBytes: Long? = null,
        private val writeDelayMillis: Long = 0,
        private val directory: String = "/audio",
    ) : AudioByteStore {
        var temporaryFileName: String? = null
        var bytes: ByteArray = byteArrayOf()
        var writeCalls: Int = 0
        val deleted = mutableListOf<String>()
        val pendingPaths = mutableListOf<String>()

        override fun audioFilePath(fileName: String): String = "$directory/$fileName"

        override suspend fun writeAudioBytes(
            temporaryFileName: String,
            errorMessage: String,
            writeBytes: suspend (AudioByteWriter) -> String,
        ): StoredAudioBytes {
            writeCalls += 1
            if (writeDelayMillis > 0) delay(writeDelayMillis)
            this.temporaryFileName = temporaryFileName
            bytes = byteArrayOf()
            val writer = AudioByteWriter { chunk, count ->
                bytes += chunk.copyOf(count)
            }
            val fileName = writeBytes(writer)
            return StoredAudioBytes(audioFilePath(fileName), sizeBytes ?: bytes.size.toLong())
        }

        override suspend fun writeAudioRanges(
            temporaryFileName: String,
            errorMessage: String,
            writeRanges: suspend (AudioRangeFile) -> String,
        ): StoredAudioBytes {
            this.temporaryFileName = temporaryFileName
            val fileName = writeRanges(object : AudioRangeFile {
                override suspend fun write(offset: Long, bytes: ByteArray, count: Int) {
                    val end = offset.toInt() + count
                    val target = this@RecordingAudioByteStore.bytes
                    this@RecordingAudioByteStore.bytes = target.copyOf(maxOf(target.size, end)).also {
                        bytes.copyInto(it, offset.toInt(), endIndex = count)
                    }
                }

                override suspend fun read(offset: Long, count: Int): ByteArray =
                    bytes.copyOfRange(offset.toInt(), minOf(bytes.size, offset.toInt() + count))
            })
            return StoredAudioBytes(audioFilePath(fileName), bytes.size.toLong())
        }

        override fun deleteAudioBytes(filePath: String) {
            deleted += filePath
        }
    }

    private class RecordingMediaProvider(
        private val downloaded: Boolean,
        private val byteResponse: app.naviamp.domain.provider.ProviderMediaByteResponse? = null,
    ) : MediaProvider {
        var downloadedUrl: String? = null
        var downloadCalls: Int = 0
        val streamedRequests = mutableListOf<StreamRequest>()

        override val supportsPlaybackByteTransport: Boolean get() = byteResponse != null

        override suspend fun streamTrackBytes(
            request: StreamRequest,
            rangeHeader: String?,
            headOnly: Boolean,
            onResponse: suspend (app.naviamp.domain.provider.ProviderMediaByteResponse) -> Unit,
            writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
        ): Boolean {
            streamedRequests += request
            onResponse(checkNotNull(byteResponse))
            writeChunk("abcdef".encodeToByteArray(), 6)
            return true
        }

        override val id: ProviderId = ProviderId("fake")
        override val displayName: String = "Fake"
        override val capabilities: ProviderCapabilities = ProviderCapabilities(
            supportsStreamingTranscode = true,
            supportsDownloadTranscode = true,
            supportsArtistRadio = true,
            supportsAlbumRadio = true,
            supportsTrackRadio = true,
        )

        override suspend fun downloadStream(
            url: String,
            httpClient: SharedHttpClient,
            writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
        ): Boolean {
            downloadCalls += 1
            downloadedUrl = url
            if (downloaded) writeChunk("abcdef".encodeToByteArray(), 6)
            return downloaded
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

    private object NoopHttpClient : SharedHttpClient {
        override suspend fun get(url: String, headers: Map<String, String>): String? = null
        override suspend fun getBytes(url: String, headers: Map<String, String>): ByteArray? = null
        override suspend fun getResponse(url: String, headers: Map<String, String>): SharedHttpResponse? = null
        override suspend fun download(
            url: String,
            headers: Map<String, String>,
            writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
        ): Boolean = false
    }
}
