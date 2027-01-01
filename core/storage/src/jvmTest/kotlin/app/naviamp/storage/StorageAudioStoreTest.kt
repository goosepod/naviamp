package app.naviamp.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.*
import app.naviamp.domain.provider.*
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.AudioByteStore
import app.naviamp.domain.cache.AudioByteStoreService
import app.naviamp.domain.cache.AudioByteWriter
import app.naviamp.domain.cache.StoredAudioBytes
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.network.SharedHttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class StorageAudioStoreTest {
    @Test
    fun downloadedTracksRoundTripDiscMetadata() = runBlocking {
        val bytes = MemoryAudioByteStore("/downloads")
        fixture(fileExists = bytes::exists, byteStore = bytes).use { fixture ->
            val track = Track(id = TrackId("bonus"), title = "Bonus", artistName = "Artist", albumTitle = "Album",
                durationSeconds = 120, coverArtId = null, audioInfo = null, replayGain = null,
                discNumber = 2, trackNumber = 3, discTitle = "Bonus disc", discCoverArtId = "disc-cover")
            fixture.store.downloadAudioTrack("source", AudioTestProvider(), track, StreamQuality.Original, Long.MAX_VALUE)
            val stored = fixture.store.downloadedTracks("source").single().track
            assertEquals(2, stored.discNumber)
            assertEquals(3, stored.trackNumber)
            assertEquals("Bonus disc", stored.discTitle)
            assertEquals("disc-cover", stored.discCoverArtId)
        }
    }

    private fun streamedTrack(sizeBytes: Long? = null) = Track(id = TrackId("track"), title = "Track", artistName = "Artist",
        albumTitle = "Album", durationSeconds = 120, coverArtId = null,
        audioInfo = sizeBytes?.let { AudioInfo(codec = "flac", bitrateKbps = null, contentType = "audio/flac", sizeBytes = it) },
        replayGain = null)

    @Test
    fun aStreamedTrackBecomesTheCachedCopyOnceEveryByteArrived() = runBlocking {
        val bytes = MemoryAudioByteStore("/cache")
        fixture(fileExists = bytes::exists, byteStore = bytes).use { fixture ->
            val audio = ByteArray(40) { (it + 1).toByte() }
            val stored = assertNotNull(fixture.store.cacheStreamedAudioTrack("source", streamedTrack(40), StreamQuality.Original, 40) { file ->
                // Playback order: the end first, then the start.
                file.write(24, audio.copyOfRange(24, 40), 16)
                file.write(0, audio.copyOfRange(0, 24), 24)
                40
            })
            // Playback keeps reading the committed copy after the temporary file is gone.
            assertContentEquals(audio.copyOfRange(30, 40), fixture.store.cachedAudioReader(stored).read(30, 100))
            assertContentEquals(audio, bytes.files.getValue(stored.filePath))
            assertEquals(40L, stored.sizeBytes)
            assertEquals(true, stored.servedOriginalFile)
            assertEquals(stored.filePath, fixture.store.cachedAudioFile("source", TrackId("track"), StreamQuality.Original)?.filePath)
            assertEquals(0L, fixture.queries.selectPendingFiles().executeAsList().size.toLong())
            // A copy already exists: the stream is not saved again.
            var fed = false
            assertNull(fixture.store.cacheStreamedAudioTrack("source", streamedTrack(40), StreamQuality.Original, 40) { fed = true; 40 })
            assertEquals(false, fed)
        }
    }

    @Test
    fun aLiveTranscodeIsSavedUnderItsOwnQualityWithTheLengthItEndedAt() = runBlocking {
        val bytes = MemoryAudioByteStore("/cache")
        fixture(fileExists = bytes::exists, byteStore = bytes).use { fixture ->
            val quality = StreamQuality.Transcoded(AudioCodec.Opus, 128)
            val audio = ByteArray(40) { (it + 1).toByte() }
            // The original happens to be as long as the transcode: it is still not the original file.
            val reader = assertNotNull(fixture.store.saveStreamedAudioTrack("source", streamedTrack(40), quality, null) { file ->
                file.write(0, audio, 40)
                40
            })
            assertContentEquals(audio, reader.read(0, 100))
            val stored = assertNotNull(fixture.store.cachedAudioFile("source", TrackId("track"), quality))
            assertEquals(40L, stored.sizeBytes)
            assertEquals(false, stored.servedOriginalFile)
            assertNull(fixture.store.cachedAudioFile("source", TrackId("track"), StreamQuality.Original))
            // A stream that ended with nothing is not a copy.
            assertFailsWith<IllegalStateException> {
                fixture.store.cacheStreamedAudioTrack("source", streamedTrack(), StreamQuality.Transcoded(AudioCodec.Mp3, 192), null) { 0 }
            }
            Unit
        }
    }

    @Test
    fun playbackKeepsReadingItsOwnStreamWhenAnotherCopyIsSavedFirst() = runBlocking {
        val bytes = MemoryAudioByteStore("/cache")
        fixture(fileExists = bytes::exists, deleteCache = { bytes.files.remove(it) != null }, byteStore = bytes).use { fixture ->
            val quality = StreamQuality.Transcoded(AudioCodec.Opus, 128)
            val ours = ByteArray(40) { (it + 1).toByte() }
            // Two live encodes of one track need not match byte for byte.
            bytes.files["/cache/other"] = ByteArray(36) { 9 }
            val reader = assertNotNull(fixture.store.saveStreamedAudioTrack("source", streamedTrack(), quality, null) { file ->
                file.write(0, ours, 40)
                // Another download of the same track and quality finishes while this one streams.
                fixture.insertCached("/cache/other", "transcoded:opus:128")
                40
            })
            // The player continues on the bytes it started with, through to their own end.
            assertContentEquals(ours.copyOfRange(20, 40), reader.read(20, 100))
            assertEquals("/cache/other", fixture.store.cachedAudioFile("source", TrackId("track"), quality)?.filePath)
            // The unreferenced copy outlives this session's playback and is removed at the next launch.
            val journaled = fixture.queries.selectPendingFiles().executeAsList().map { it.file_path }
            assertEquals(1, journaled.size)
            assertTrue(bytes.exists(journaled.single()))
            fixture.startAgain(bytes).reconcileInterruptedAudioWrites()
            assertFalse(bytes.exists(journaled.single()))
            assertTrue(bytes.exists("/cache/other"))
            assertEquals(0, fixture.queries.selectPendingFiles().executeAsList().size)
        }
    }

    @Test
    fun playbackKeepsItsFileWhenAnotherSaveReplacesTheRowRightAfterIt() = runBlocking {
        val bytes = MemoryAudioByteStore("/cache")
        // The ordinary save stops with its file in place, and goes on while the stream is recording its row.
        val streamIsRecording = CompletableDeferred<Unit>()
        bytes.afterRename = { streamIsRecording.await() }
        var clockCallsUntilTheStreamRecords = 0
        val clock = {
            if (--clockCallsUntilTheStreamRecords == 0) streamIsRecording.complete(Unit)
            100L
        }
        fixture(fileExists = bytes::exists, deleteCache = bytes::delete, byteStore = bytes, nowEpochMillis = clock).use { fixture ->
            val ours = ByteArray(40) { (it + 1).toByte() }
            val other = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.store.cacheAudioTrack("source", AudioTestProvider(), streamedTrack(), StreamQuality.Original)
            }
            val stream = assertNotNull(fixture.store.cacheStreamedAudioTrack("source", streamedTrack(), StreamQuality.Original, 40) { file ->
                file.write(0, ours, 40)
                // One call journals the final path, the next records the row.
                clockCallsUntilTheStreamRecords = 2
                40
            })
            other.join()

            val saved = assertNotNull(fixture.store.cachedAudioFile("source", TrackId("track"), StreamQuality.Original)).filePath
            assertNotEquals(stream.filePath, saved, "The ordinary save must have replaced the stream's row")
            assertContentEquals(ours, fixture.store.cachedAudioReader(stream).read(0, 100))
            assertEquals(listOf(stream.filePath), fixture.journaledPaths())

            fixture.startAgain(bytes).reconcileInterruptedAudioWrites()
            assertEquals(setOf(saved), bytes.files.keys)
            assertEquals(emptyList(), fixture.journaledPaths())
        }
    }

    @Test
    fun playbackKeepsItsFileWhenAnotherSaveRecordsItsRowFirst() = runBlocking {
        val bytes = MemoryAudioByteStore("/cache")
        fixture(fileExists = bytes::exists, deleteCache = bytes::delete, byteStore = bytes).use { fixture ->
            val ours = ByteArray(40) { (it + 1).toByte() }
            lateinit var other: StorageCachedAudioFile
            val stream = assertNotNull(fixture.store.cacheStreamedAudioTrack("source", streamedTrack(), StreamQuality.Original, 40) { file ->
                file.write(0, ours, 40)
                other = fixture.store.cacheAudioTrack("source", AudioTestProvider(), streamedTrack(), StreamQuality.Original)
                40
            })

            assertEquals(other.filePath, fixture.store.cachedAudioFile("source", TrackId("track"), StreamQuality.Original)?.filePath)
            assertContentEquals(ours, fixture.store.cachedAudioReader(stream).read(0, 100))

            fixture.startAgain(bytes).reconcileInterruptedAudioWrites()
            assertEquals(setOf(other.filePath), bytes.files.keys)
            assertEquals(emptyList(), fixture.journaledPaths())
        }
    }

    @Test
    fun aReplacedFileThatIsUsedAgainIsKeptAtTheNextStart() = runBlocking {
        val bytes = MemoryAudioByteStore("/cache")
        fixture(fileExists = bytes::exists, deleteCache = bytes::delete, byteStore = bytes).use { fixture ->
            fixture.store.cacheStreamedAudioTrack("source", streamedTrack(), StreamQuality.Original, 40) { file ->
                file.write(0, ByteArray(40) { 1 }, 40)
                // Its file is missing, so the stream replaces this row.
                fixture.insertCached("/cache/earlier")
                40
            }
            assertEquals(listOf("/cache/earlier"), fixture.journaledPaths())
            bytes.files["/cache/earlier"] = ByteArray(12) { 2 }
            fixture.insertCached("/cache/earlier")

            fixture.startAgain(bytes).reconcileInterruptedAudioWrites()
            assertTrue(bytes.exists("/cache/earlier"))
            assertEquals(emptyList(), fixture.journaledPaths())
        }
    }

    @Test
    fun aLookupThatChangesNothingDoesNotWaitForTheWriter() = runBlocking {
        val executor = NaviampStorageExecutor(InlineDispatcher)
        fixture(fileExists = { true }, executor = executor).use { fixture ->
            fixture.insertDownload("/downloads/owned.flac")
            val images = StorageObjectByteStore(fixture.queries, { 1L }, Long.MAX_VALUE, executor)
            val waveforms = StorageAudioWaveformStore(fixture.queries, Json, { 1L }, Long.MAX_VALUE, executor)
            val finished = mutableListOf<String>()
            val duringTheWrite = executor.write {
                fun lookUp(name: String, look: suspend () -> Any?) = launch(InlineDispatcher, CoroutineStart.UNDISPATCHED) {
                    look()
                    finished += name
                }
                lookUp("missing cached audio") { fixture.store.cachedAudioFile("source", TrackId("track")) }
                lookUp("downloaded audio") { fixture.store.downloadedAudioFile("source", TrackId("track")) }
                lookUp("missing cover") { images.objectBytes("cover") }
                lookUp("missing waveform") { waveforms.cachedAudioWaveform("source", TrackId("track"), StreamQuality.Original, 2) }
                finished.toList()
            }
            assertEquals(listOf("missing cached audio", "downloaded audio", "missing cover", "missing waveform"), duringTheWrite)
        }
    }

    @Test
    fun aDownloadReplacedWhileItsMissingFileIsCheckedKeepsItsNewRow() = runBlocking {
        lateinit var fixture: StorageAudioStoreFixture
        fixture = fixture(fileExists = { path ->
            // The replacement lands after the lookup has read the old row and before it can remove it.
            if (path == "/downloads/old.flac") fixture.insertDownload("/downloads/new.flac")
            path == "/downloads/new.flac"
        })
        fixture.use {
            fixture.insertDownload("/downloads/old.flac")

            assertEquals("/downloads/new.flac", fixture.store.downloadedAudioFile("source", TrackId("track"))?.filePath)
            assertEquals("/downloads/new.flac", fixture.store.downloadedTracks("source").single().filePath)
        }
    }

    @Test
    fun anAbandonedOrIncompleteStreamLeavesNoCachedCopy() = runBlocking {
        val bytes = MemoryAudioByteStore("/cache")
        fixture(fileExists = bytes::exists, byteStore = bytes).use { fixture ->
            assertFailsWith<kotlinx.coroutines.CancellationException> {
                fixture.store.cacheStreamedAudioTrack("source", streamedTrack(), StreamQuality.Original, 40) { file ->
                    file.write(0, ByteArray(16) { 7 }, 16)
                    throw kotlinx.coroutines.CancellationException("playback moved on")
                }
            }
            // A feed that returns before the whole length arrived fails validation.
            assertFailsWith<IllegalStateException> {
                fixture.store.cacheStreamedAudioTrack("source", streamedTrack(), StreamQuality.Original, 40) { file ->
                    file.write(0, ByteArray(16) { 7 }, 16)
                    16
                }
            }
            assertNull(fixture.store.cachedAudioFile("source", TrackId("track"), StreamQuality.Original))
            assertEquals(emptyMap(), bytes.files)
            assertEquals(0L, fixture.queries.selectPendingFiles().executeAsList().size.toLong())
        }
    }

    @Test
    fun aStoreWithoutPositionalAccessSavesNoStream() = runBlocking {
        val sequentialOnly = object : AudioByteStore {
            override fun audioFilePath(fileName: String) = "/cache/$fileName"
            override suspend fun writeAudioBytes(temporaryFileName: String, errorMessage: String,
                writeBytes: suspend (AudioByteWriter) -> String): StoredAudioBytes = error("unused")
            override fun deleteAudioBytes(filePath: String) = Unit
        }
        fixture(fileExists = { false }, byteStore = sequentialOnly).use { fixture ->
            assertNull(fixture.store.cacheStreamedAudioTrack("source", streamedTrack(), StreamQuality.Original, 40) { error("unused") })
        }
    }

    @Test
    fun interruptedCacheUpgradePreservesTheExistingQualityAndFile() = runBlocking {
        var receivedBytes = 0
        val bytes = object : AudioByteStore {
            override fun audioFilePath(fileName: String) = "/cache/$fileName"
            override suspend fun writeAudioBytes(temporaryFileName: String, errorMessage: String,
                writeBytes: suspend (AudioByteWriter) -> String): StoredAudioBytes {
                val fileName = writeBytes(AudioByteWriter { _, count -> receivedBytes += count })
                return StoredAudioBytes("/cache/$fileName", receivedBytes.toLong())
            }
            override fun deleteAudioBytes(filePath: String) = Unit
        }
        fixture(fileExists = { true }, byteStore = bytes).use { fixture ->
            fixture.insertCached("/cache/mobile.opus", "transcoded:Opus:128")
            assertFailsWith<IllegalStateException> {
                fixture.store.cacheAudioTrack("source", AudioTestProvider("partial"),
                    Track(id = TrackId("track"), title = "Track", artistName = "Artist", albumTitle = "Album",
                        durationSeconds = 120, coverArtId = null, audioInfo = null, replayGain = null,
                        favoritedAtIso8601 = null), StreamQuality.Original)
            }
            assertEquals("/cache/mobile.opus", fixture.store.cachedAudioFile("source", TrackId("track"))?.filePath)
            assertEquals(1L, fixture.queries.audioCacheCount().executeAsOne())
            assertEquals(16, receivedBytes)
        }
    }

    @Test
    fun aCachedCopyKeepsWhetherTheServerConfirmedTheOriginalFile() = runBlocking {
        val mp3At320 = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
        val track = Track(id = TrackId("track"), title = "Track", artistName = "Artist", albumTitle = "Album",
            durationSeconds = 120, coverArtId = null, audioInfo = AudioInfo(codec = "MP3", bitrateKbps = 192, contentType = "audio/mpeg", bitDepth = null,
                samplingRateHz = null, sizeBytes = 64),
            replayGain = null, favoritedAtIso8601 = null)
        for (confirmed in listOf(true, false)) {
            var receivedBytes = 0
            val bytes = object : AudioByteStore {
                override fun audioFilePath(fileName: String) = "/cache/$fileName"
                override suspend fun writeAudioBytes(temporaryFileName: String, errorMessage: String,
                    writeBytes: suspend (AudioByteWriter) -> String): StoredAudioBytes {
                    val fileName = writeBytes(AudioByteWriter { _, count -> receivedBytes += count })
                    return StoredAudioBytes("/cache/$fileName", receivedBytes.toLong())
                }
                override fun deleteAudioBytes(filePath: String) = Unit
            }
            val requests = mutableListOf<StreamRequest>()
            val provider = object : MediaProvider by AudioTestProvider() {
                override val supportsPlaybackByteTransport = true
                override fun sendsOriginalFile(track: Track, quality: StreamQuality) = true
                override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                    onResponse: suspend (ProviderMediaByteResponse) -> Unit,
                    writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                    requests += request
                    // A live transcode has no length and refuses ranges.
                    onResponse(if (confirmed) ProviderMediaByteResponse(200, "audio/mpeg", 64, null, "bytes")
                        else ProviderMediaByteResponse(200, "audio/mpeg", null, null, "none"))
                    writeChunk(ByteArray(64) { 9 }, 64)
                    return true
                }
            }
            fixture(fileExists = { true }, byteStore = bytes).use { fixture ->
                val cached = fixture.store.cacheAudioTrack("source", provider, track, mp3At320)

                assertEquals(true, requests.single().expectsOriginalFile)
                assertEquals(confirmed, cached.servedOriginalFile)
                val reloaded = assertNotNull(fixture.store.cachedAudioFile("source", track.id, mp3At320))
                assertEquals(confirmed, reloaded.servedOriginalFile)
                val local = StorageStoredPathPlaybackAudioAssets(fixture.store, fixture.store) { path ->
                    app.naviamp.domain.playback.PlaybackLocalAudio(path, "file://$path")
                }.cachedAudio("source", track.id, mp3At320)
                assertEquals(mp3At320, local?.quality)
                assertEquals(confirmed, local?.isOriginalFile)
                assertEquals(if (confirmed) StreamQuality.Original else mp3At320, local?.playingQuality)
            }
        }
    }

    @Test
    fun aTrackWithoutAKnownSizeLooksItUpBeforeConfirmingTheOriginalFile() = runBlocking {
        val mp3At320 = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
        val audio = AudioInfo(codec = "MP3", bitrateKbps = 192, contentType = "audio/mpeg", bitDepth = null, samplingRateHz = null)
        val track = Track(id = TrackId("track"), title = "Track", artistName = "Artist", albumTitle = "Album",
            durationSeconds = 120, coverArtId = null, audioInfo = audio, replayGain = null, favoritedAtIso8601 = null)
        var receivedBytes = 0
        val bytes = object : AudioByteStore {
            override fun audioFilePath(fileName: String) = "/cache/$fileName"
            override suspend fun writeAudioBytes(temporaryFileName: String, errorMessage: String,
                writeBytes: suspend (AudioByteWriter) -> String): StoredAudioBytes {
                val fileName = writeBytes(AudioByteWriter { _, count -> receivedBytes += count })
                return StoredAudioBytes("/cache/$fileName", receivedBytes.toLong())
            }
            override fun deleteAudioBytes(filePath: String) = Unit
        }
        var lookups = 0
        val provider = object : MediaProvider by AudioTestProvider() {
            override val supportsPlaybackByteTransport = true
            override fun sendsOriginalFile(track: Track, quality: StreamQuality) = true
            override suspend fun track(trackId: TrackId): Track {
                lookups += 1
                return track.copy(audioInfo = audio.copy(sizeBytes = 64))
            }
            override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                onResponse: suspend (ProviderMediaByteResponse) -> Unit,
                writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                onResponse(ProviderMediaByteResponse(200, "audio/mpeg", 64, null, "bytes"))
                writeChunk(ByteArray(64) { 9 }, 64)
                return true
            }
        }
        fixture(fileExists = { true }, byteStore = bytes).use { fixture ->
            val cached = fixture.store.cacheAudioTrack("source", provider, track, mp3At320)

            assertEquals(1, lookups)
            assertEquals(true, cached.servedOriginalFile)
        }
    }

    @Test
    fun missingCacheFileRepairsTheOwnedDatabaseRow() = runBlocking {
        fixture(fileExists = { false }).use { fixture ->
            fixture.insertCached("/cache/missing.mp3")

            assertNull(fixture.store.cachedAudioFile("source", TrackId("track"), StreamQuality.Original))
            assertEquals(0L, fixture.queries.audioCacheCount().executeAsOne())
        }
    }

    @Test
    fun cacheEvictionKeepsOwnershipWhenNativeDeletionFails() {
        fixture(fileExists = { true }, deleteCache = { false }).use { fixture ->
            fixture.insertCached("/cache/owned.mp3")

            fixture.store.updateAudioCacheLimit(0L)

            assertEquals(1L, fixture.queries.audioCacheCount().executeAsOne())
        }
    }

    @Test
    fun cacheEvictionPreservesTracksProtectedByTheSharedQueuePolicy() {
        fixture(fileExists = { true }, protectedTrackIds = { setOf("track") }).use { fixture ->
            fixture.insertCached("/cache/protected.mp3")

            fixture.store.updateAudioCacheLimit(0L)

            assertEquals(1L, fixture.queries.audioCacheCount().executeAsOne())
        }
    }

    @Test
    fun downloadRemovalDeletesOnlyAfterTheKnownFileIsRemoved() {
        var allowDeletion = false
        fixture(fileExists = { true }, deleteDownload = { allowDeletion }).use { fixture ->
            fixture.insertDownload("/downloads/owned.mp3")

            fixture.store.removeDownloadedAudio("source", TrackId("track"))
            assertEquals(1, fixture.store.downloadedTracks("source").size)

            allowDeletion = true
            fixture.store.removeDownloadedAudio("source", TrackId("track"))
            assertEquals(0, fixture.store.downloadedTracks("source").size)
        }
    }

    /** Windows, for example, cannot read a path saved with a character it does not allow. */
    @Test
    fun aCopyWhosePathCannotBeReadIsMissingAndCanBeSavedAgainOrRemoved() = runBlocking {
        val bytes = MemoryAudioByteStore("/downloads")
        val unreadable = "/downloads/?.flac"
        val exists: (String) -> Boolean = { path ->
            require(path != unreadable) { "Not a path: $path" }
            bytes.exists(path)
        }
        fixture(fileExists = exists, deleteCache = { it != unreadable && bytes.delete(it) },
            deleteDownload = { it != unreadable && bytes.delete(it) }, byteStore = bytes).use { fixture ->
            fixture.insertDownload(unreadable)
            val saved = fixture.store.downloadAudioTrack("source", AudioTestProvider(), streamedTrack(), StreamQuality.Original, Long.MAX_VALUE)
            assertEquals(listOf(saved.filePath), fixture.store.downloadedTracks("source").map { it.filePath })

            fixture.insertDownload(unreadable)
            fixture.store.removeDownloadedAudio("source", TrackId("track"))
            assertEquals(emptyList(), fixture.store.downloadedTracks("source"))

            fixture.insertCached(unreadable)
            assertEquals(false, fixture.store.cachedAudioMetadata("source", TrackId("track"), StreamQuality.Original)?.exists)
            assertNull(fixture.store.cachedAudioFile("source", TrackId("track")))
        }
    }

    @Test
    fun replacementQuotaAndMidStreamFailuresPreserveExistingBytesAndDatabaseRow() = runBlocking {
        val path = "/downloads/" + app.naviamp.domain.cache.stableAudioFileName("source", "track", "original") + ".flac"
        val original = ByteArray(24) { 7 }
        val files = mutableMapOf(path to original)
        val bytes = MemoryAudioByteStore("/downloads", files)
        fixture(fileExists = { it in files }, deleteDownload = bytes::delete, byteStore = bytes).use { fixture ->
            fixture.insertDownload(path)
            val before = fixture.store.downloadedTracks("source").single()
            for (failure in listOf("quota", "partial", "empty", "html", "xml", "json")) {
                assertFailsWith<IllegalStateException> {
                    fixture.store.replaceDownloadedAudioTrack("source", AudioTestProvider(failure), before.track,
                        StreamQuality.Original, maxDownloadBytes = if (failure == "quota") 32 else Long.MAX_VALUE)
                }
                assertContentEquals(original, files[path])
                assertEquals(setOf(path), files.keys)
                assertEquals(before, fixture.store.downloadedTracks("source").single())
            }
        }
    }

    @Test
    fun configuredDownloadLimitRejectsNewBytesWithoutAllocatingTheReportedUsage() = runBlocking {
        val limit = app.naviamp.domain.settings.CacheSettings().maxDownloadBytes
        fixture(fileExists = { true }, byteStore = object : AudioByteStore {
            override fun audioFilePath(fileName: String) = "/downloads/$fileName"
            override suspend fun writeAudioBytes(temporaryFileName: String, errorMessage: String,
                writeBytes: suspend (AudioByteWriter) -> String): StoredAudioBytes {
                writeBytes(AudioByteWriter { _, _ -> error("Over-budget bytes reached the writer") })
                error("Over-budget download committed")
            }
            override fun deleteAudioBytes(filePath: String) = Unit
        }).use { fixture ->
            // Only database accounting is large; no filler files are allocated.
            fixture.insertDownload("/downloads/existing.flac", sizeBytes = limit)
            val target = fixture.store.downloadedTracks("source").single().track.copy(id = TrackId("new"))
            val failure = assertFailsWith<IllegalStateException> {
                fixture.store.downloadAudioTrack("source", AudioTestProvider(), target,
                    StreamQuality.Original, maxDownloadBytes = limit)
            }
            assertEquals("Download storage limit exceeded.", failure.message)
            assertEquals(limit, fixture.queries.downloadedAudioSize().executeAsOne())
            assertEquals(1, fixture.store.downloadedTracks("source").size)
        }
    }

    @Test
    fun storedDownloadReconstructsPortableTrackMetadata() {
        fixture(fileExists = { true }).use { fixture ->
            fixture.insertDownload("/downloads/owned.flac")

            val stored = assertNotNull(fixture.store.downloadedTracks("source").singleOrNull())
            assertEquals("track", stored.track.id.value)
            assertEquals("Downloaded track", stored.track.title)
            assertEquals("Artist", stored.track.artistName)
            assertEquals(1999, stored.track.originalReleaseYear)
            assertEquals("original", stored.qualityKey)
            assertEquals("/downloads/owned.flac", stored.filePath)
        }
    }
}

private fun fixture(
    fileExists: (String) -> Boolean,
    deleteCache: (String) -> Boolean = { true },
    deleteDownload: (String) -> Boolean = { true },
    protectedTrackIds: () -> Set<String> = { emptySet() },
    byteStore: AudioByteStore = UnusedAudioByteStore,
    nowEpochMillis: () -> Long = { 100L },
    executor: NaviampStorageExecutor = NaviampStorageExecutor(InlineDispatcher),
): StorageAudioStoreFixture {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    NaviampStorageDatabase.Schema.create(driver)
    val queries = NaviampStorageDatabase(driver).naviampStorageQueries
    val byteService = AudioByteStoreService(byteStore, UnusedSharedHttpClient)
    return StorageAudioStoreFixture(
        driver = driver,
        queries = queries,
        store = StorageAudioStore(
            queries = queries,
            audioCacheByteStoreService = byteService,
            downloadAudioByteStoreService = byteService,
            nowEpochMillis = nowEpochMillis,
            executor = executor,
            journal = StorageFileJournal(
                queries = queries,
                cachedAudioFileExists = fileExists,
                downloadedAudioFileExists = fileExists,
                deleteKnownAudioCacheFile = deleteCache,
                deleteKnownDownloadFile = deleteDownload,
                folderAvailable = { true },
                nowEpochMillis = nowEpochMillis,
            ),
            maxAudioCacheBytes = 1024L,
            protectedTrackIds = protectedTrackIds,
        ),
    )
}

private class StorageAudioStoreFixture(
    val driver: JdbcSqliteDriver,
    val queries: NaviampStorageQueries,
    val store: StorageAudioStore,
) : AutoCloseable {
    fun journaledPaths(): List<String> = queries.selectPendingFiles().executeAsList().map { it.file_path }

    /** The store as the next start of the app creates it, over the same database and files. */
    fun startAgain(bytes: MemoryAudioByteStore) = StorageAudioStore(
        queries = queries,
        audioCacheByteStoreService = AudioByteStoreService(bytes, UnusedSharedHttpClient),
        downloadAudioByteStoreService = AudioByteStoreService(bytes, UnusedSharedHttpClient),
        nowEpochMillis = { 200L },
        executor = NaviampStorageExecutor(InlineDispatcher),
        journal = StorageFileJournal(
            queries = queries,
            cachedAudioFileExists = bytes::exists,
            downloadedAudioFileExists = bytes::exists,
            deleteKnownAudioCacheFile = bytes::delete,
            deleteKnownDownloadFile = bytes::delete,
            folderAvailable = { true },
            nowEpochMillis = { 200L },
        ),
        maxAudioCacheBytes = 1024L,
    )

    fun insertCached(path: String, qualityKey: String = "original") {
        queries.upsertCachedAudio(
            source_id = "source",
            remote_track_id = "track",
            quality_key = qualityKey,
            file_path = path,
            size_bytes = 12L,
            content_type = "audio/mpeg",
            created_at_epoch_millis = 1L,
            last_accessed_epoch_millis = 1L,
        )
    }

    fun insertDownload(path: String, sizeBytes: Long = 24L) {
        queries.upsertDownloadedAudio(
            source_id = "source",
            remote_track_id = "track",
            quality_key = "original",
            file_path = path,
            size_bytes = sizeBytes,
            content_type = "audio/flac",
            title = "Downloaded track",
            artist_id = null,
            artist_name = "Artist",
            album_id = null,
            album_title = "Album",
            album_release_year = 2026L,
            original_release_year = 1999L,
            duration_seconds = 120L,
            cover_art_id = null,
            audio_codec = "flac",
            audio_bitrate_kbps = null,
            audio_content_type = "audio/flac",
            audio_bit_depth = 16L,
            audio_sampling_rate_hz = 44_100L,
            favorited_at_iso8601 = null,
            user_rating = null,
            downloaded_at_epoch_millis = 2L,
            disc_number = null, track_number = null, disc_title = null, disc_cover_art_id = null,
        )
    }

    override fun close() = driver.close()
}

private object UnusedAudioByteStore : AudioByteStore {
    override fun audioFilePath(fileName: String): String = "/unused/$fileName"

    override suspend fun writeAudioBytes(
        temporaryFileName: String,
        errorMessage: String,
        writeBytes: suspend (AudioByteWriter) -> String,
    ): StoredAudioBytes = error("Not used by repository metadata tests.")

    override fun deleteAudioBytes(filePath: String) = Unit
}

internal object UnusedSharedHttpClient : SharedHttpClient {
    override suspend fun get(url: String, headers: Map<String, String>): String? = null
    override suspend fun getBytes(url: String, headers: Map<String, String>): ByteArray? = null
    override suspend fun getResponse(url: String, headers: Map<String, String>): SharedHttpResponse? = null
    override suspend fun download(
        url: String,
        headers: Map<String, String>,
        writeChunk: suspend (ByteArray, Int) -> Unit,
    ): Boolean = false
}

private class AudioTestProvider(private val failure: String = "quota") : MediaProvider {
    override val id = ProviderId("test")
    override val displayName = "Test"
    override val capabilities = ProviderCapabilities(false, false, false, false, false)
    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<Album>()
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("unused")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("unused")
    override suspend fun artists(limit: Int) = emptyList<Artist>()
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun search(query: String, limit: Int) = MediaSearchResults()
    override suspend fun streamUrl(request: StreamRequest) = "https://example.test/audio"
    override suspend fun downloadUrl(request: StreamRequest) = streamUrl(request)
    override fun coverArtUrl(coverArtId: String) = ""
    override suspend fun downloadStream(url: String, httpClient: SharedHttpClient,
        writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
        if (failure == "empty") return true
        val errorBody = when (failure) {
            "html" -> "  <!DOCTYPE html><html>Server error</html>"
            "xml" -> "<?xml version=\"1.0\"?><error/>"
            "json" -> "{\"error\":\"unavailable\"}"
            else -> null
        }
        if (errorBody != null) {
            // Split the signature across chunks to exercise incremental validation.
            for (byte in errorBody.encodeToByteArray()) writeChunk(byteArrayOf(byte), 1)
            return true
        }
        val count = if (failure == "partial") 16 else 64
        writeChunk(ByteArray(count) { 9 }, count)
        if (failure == "partial") error("Connection lost after partial audio")
        return true
    }
}
