package app.naviamp.desktop

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.naviamp.storage.NaviampStorageDatabase
import app.naviamp.storage.NaviampStorageExecutor
import app.naviamp.storage.PassthroughStorageCredentialProtector
import app.naviamp.storage.StorageCertificateFiles
import app.naviamp.storage.StorageCertificateFolder
import app.naviamp.storage.StorageFileJournal
import app.naviamp.storage.StorageMediaSourceStore
import app.naviamp.storage.StorageDatabaseDriverFactory
import app.naviamp.storage.StorageDatabaseLocation
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Playlist
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.desktop.settings.DesktopCoreCertificateFilePort
import app.naviamp.domain.cache.OfflinePlaylistRetention
import app.naviamp.domain.cache.OfflinePlaylistSnapshot
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.settings.PlaybackSessionSettings
import app.naviamp.domain.source.AurralCompanion
import app.naviamp.domain.source.ConnectionTlsSettings
import app.naviamp.presentation.NaviampConnectionCertificateKind
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.sql.DriverManager
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.io.path.exists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class DesktopStorageRepositoriesTest {
    @Test
    fun composesFocusedRepositoriesAndMaintenanceOverOneSharedDatabase() {
        val root = Files.createTempDirectory("naviamp-desktop-storage-repositories")
        val audio = Files.createDirectories(root.resolve("audio"))
        val downloads = Files.createDirectories(root.resolve("downloads"))
        val trackedEviction = Files.write(audio.resolve("00000000000000000000000000000001.audio"), byteArrayOf(1, 2, 3))
        val trackedConvertedEviction = Files.write(audio.resolve("00000000000000000000000000000002.opus"), byteArrayOf(1, 2, 3))
        val trackedCache = Files.write(audio.resolve("00000000000000000000000000000003.audio"), byteArrayOf(1, 2, 3))
        val trackedConvertedCache = Files.write(audio.resolve("00000000000000000000000000000004.opus"), byteArrayOf(1, 2, 3))
        val databasePathThatIsNotAFile = Files.createDirectories(audio.resolve("not-a-file"))
        val unrelatedCache = Files.write(audio.resolve("music-library-track.flac"), byteArrayOf(4, 5, 6))
        val unrelatedCacheNested = Files.write(
            Files.createDirectories(audio.resolve("album")).resolve("track.flac"),
            byteArrayOf(7, 8, 9),
        )
        val trackedDownload = Files.write(downloads.resolve("00000000000000000000000000000005.audio"), byteArrayOf(10, 11, 12))
        val trackedConvertedDownload = Files.write(downloads.resolve("00000000000000000000000000000006.opus"), byteArrayOf(10, 11, 12))
        Files.write(downloads.resolve("orphaned-download.bin"), byteArrayOf(4, 5, 6))
        val unrelatedConvertedDownload = Files.write(downloads.resolve("personal-conversion.opus"), byteArrayOf(4, 5, 6))
        val unrelatedDownloadNested = Files.write(
            Files.createDirectories(downloads.resolve("artist")).resolve("song.mp3"),
            byteArrayOf(13, 14, 15),
        )
        val legacyCache = Files.write(root.resolve("cache.db"), byteArrayOf(16, 17, 18))
        val legacyStorage = Files.write(root.resolve("legacy-storage.db"), byteArrayOf(19, 20, 21))

        DesktopStorageRepositories.open(
            location = StorageDatabaseLocation(root.toString(), "storage.db"),
            audioCacheDirectory = audio,
            downloadDirectory = downloads,
            certificateDirectory = root.resolve("certificates"),
            nowEpochMillis = { 7L },
            credentialProtector = PassthroughStorageCredentialProtector,
            legacyDatabaseFilesOnReset = listOf(legacyCache, legacyStorage),
        ).use { repositories ->
            val queries = repositories.database.naviampStorageQueries
            val sourceId = repositories.mediaSources.upsertProviderMediaSource(
                ProviderMediaSourceConnection("Server", "https://fixture.invalid", "user", "token", "salt"),
                "cache", "navidrome",
            ).id
            queries.upsertCachedAudio(
                source_id = sourceId,
                remote_track_id = "eviction-track",
                quality_key = "original",
                file_path = trackedEviction.toString(),
                size_bytes = Files.size(trackedEviction),
                content_type = "audio/mpeg",
                created_at_epoch_millis = 6L,
                last_accessed_epoch_millis = 6L,
            )
            queries.upsertCachedAudio(
                source_id = sourceId,
                remote_track_id = "cached-track",
                quality_key = "original",
                file_path = trackedCache.toString(),
                size_bytes = Files.size(trackedCache),
                content_type = "audio/mpeg",
                created_at_epoch_millis = 7L,
                last_accessed_epoch_millis = 7L,
            )
            queries.upsertCachedAudio(
                source_id = sourceId,
                remote_track_id = "converted-eviction-track",
                quality_key = "transcoded:opus:128",
                file_path = trackedConvertedEviction.toString(),
                size_bytes = Files.size(trackedConvertedEviction),
                content_type = "audio/ogg",
                created_at_epoch_millis = 6L,
                last_accessed_epoch_millis = 6L,
            )
            queries.upsertCachedAudio(
                source_id = sourceId,
                remote_track_id = "converted-cached-track",
                quality_key = "transcoded:opus:128",
                file_path = trackedConvertedCache.toString(),
                size_bytes = Files.size(trackedConvertedCache),
                content_type = "audio/ogg",
                created_at_epoch_millis = 8L,
                last_accessed_epoch_millis = 8L,
            )
            queries.upsertCachedAudio(
                source_id = sourceId,
                remote_track_id = "invalid-directory-track",
                quality_key = "original",
                file_path = databasePathThatIsNotAFile.toString(),
                size_bytes = 0L,
                content_type = "audio/mpeg",
                created_at_epoch_millis = 9L,
                last_accessed_epoch_millis = 9L,
            )
            queries.upsertDownloadedAudio(
                source_id = sourceId,
                remote_track_id = "downloaded-track",
                quality_key = "original",
                file_path = trackedDownload.toString(),
                size_bytes = Files.size(trackedDownload),
                content_type = "audio/mpeg",
                title = "Track",
                artist_id = null,
                artist_name = "Artist",
                album_id = null,
                album_title = null,
                album_release_year = null,
                original_release_year = null,
                duration_seconds = null,
                cover_art_id = null,
                audio_codec = null,
                audio_bitrate_kbps = null,
                audio_content_type = null,
                audio_bit_depth = null,
                audio_sampling_rate_hz = null,
                user_rating = null,
                downloaded_at_epoch_millis = 7L,
                disc_number = null, track_number = null, disc_title = null, disc_cover_art_id = null,
            )
            queries.upsertDownloadedAudio(
                source_id = sourceId,
                remote_track_id = "converted-downloaded-track",
                quality_key = "transcoded:opus:128",
                file_path = trackedConvertedDownload.toString(),
                size_bytes = Files.size(trackedConvertedDownload),
                content_type = "audio/ogg",
                title = "Converted Track",
                artist_id = null,
                artist_name = "Artist",
                album_id = null,
                album_title = null,
                album_release_year = null,
                original_release_year = null,
                duration_seconds = null,
                cover_art_id = null,
                audio_codec = "opus",
                audio_bitrate_kbps = 128L,
                audio_content_type = "audio/ogg",
                audio_bit_depth = null,
                audio_sampling_rate_hz = null,
                user_rating = null,
                downloaded_at_epoch_millis = 8L,
                disc_number = null, track_number = null, disc_title = null, disc_cover_art_id = null,
            )
            repositories.providerResponseRows.upsertResponse(
                cacheKey = "response",
                providerId = "provider",
                resourceType = "album",
                resourceId = "1",
                payload = "{}",
                createdAtEpochMillis = 7L,
                lastAccessedEpochMillis = 7L,
            )

            assertEquals(1L, repositories.maintenance.stats().responseCount)
            assertEquals(audio.toAbsolutePath().toString(), repositories.maintenance.stats().audioCacheDirectory)
            repositories.updateAudioCacheLimit(6L)
            assertEquals(6L, repositories.maintenance.stats().maxAudioBytes)
            assertFalse(trackedEviction.exists())
            assertFalse(trackedConvertedEviction.exists())
            assertTrue(trackedCache.exists())
            assertTrue(trackedConvertedCache.exists())
            assertTrue(unrelatedCache.exists())
            assertTrue(unrelatedCacheNested.exists())
            runBlocking { repositories.playbackSessions.savePlaybackSession(
                PlaybackSessionSettings.fromTracks(
                    listOf(
                        Track(
                            id = TrackId("track"),
                            title = "Track",
                            artistName = "Artist",
                            albumTitle = null,
                            durationSeconds = null,
                            coverArtId = null,
                            audioInfo = null,
                            replayGain = null,
                        ),
                    ),
                    currentIndex = 0,
                ),
                sourceId,
            ) }
            assertEquals(
                "track",
                runBlocking { repositories.playbackSessions.loadPlaybackSession(sourceId) }?.currentTrack()?.id?.value,
            )

            runBlocking { repositories.maintenance.clearCacheData() }

            assertEquals(0L, repositories.maintenance.stats().responseCount)
            assertFalse(trackedCache.exists())
            assertFalse(trackedConvertedCache.exists())
            assertTrue(databasePathThatIsNotAFile.exists())
            assertTrue(unrelatedCache.exists())
            assertTrue(unrelatedCacheNested.exists())

            runBlocking { repositories.maintenance.clearAll() }

            assertFalse(trackedDownload.exists())
            assertFalse(trackedConvertedDownload.exists())
            assertTrue(downloads.resolve("orphaned-download.bin").exists())
            assertTrue(unrelatedConvertedDownload.exists())
            assertTrue(unrelatedDownloadNested.exists())
            assertFalse(legacyCache.exists())
            assertFalse(legacyStorage.exists())
            assertEquals(0L, repositories.maintenance.stats().downloadBytes)
        }

        root.toFile().deleteRecursively()
    }

    @Test
    fun leftoverFilesOnADisconnectedDriveAreDeletedOnceItIsBack() = runBlocking {
        val root = Files.createTempDirectory("naviamp-desktop-leftovers")
        val data = Files.createDirectories(root.resolve("data"))
        val neverCreated = data.resolve("audio-cache")
        val disconnected = root.resolve("drive").resolve("downloads")
        val cached = neverCreated.resolve("00000000000000000000000000000001.audio")
        val download = disconnected.resolve("00000000000000000000000000000002.flac")
        fun open() = DesktopStorageRepositories.open(
            location = StorageDatabaseLocation(data.toString(), "storage.db"),
            audioCacheDirectory = neverCreated,
            downloadDirectory = disconnected,
            certificateDirectory = data.resolve("certificates"),
            credentialProtector = PassthroughStorageCredentialProtector,
        )
        fun DesktopStorageRepositories.recordedPaths() =
            database.naviampStorageQueries.selectPendingFiles().executeAsList().map { it.file_path }

        open().use { repositories ->
            // Without foreign keys, as earlier versions wrote.
            DriverManager.getConnection("jdbc:sqlite:${data.resolve("storage.db")}").use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("INSERT INTO cached_audio VALUES ('gone', 't', 'original', '$cached', 1, NULL, 1, 1, 0)")
                    statement.execute("INSERT INTO downloaded_audio(source_id, remote_track_id, quality_key, file_path, size_bytes, " +
                        "title, artist_name, downloaded_at_epoch_millis) VALUES ('gone', 't', 'original', '$download', 1, 'T', 'A', 1)")
                }
            }

            repositories.maintenance.removeLeftovers()

            assertEquals(0L, repositories.maintenance.stats().audioCount)
            assertEquals(0L, repositories.maintenance.stats().downloadCount)
            assertEquals(listOf(download.toString()), repositories.recordedPaths())
        }

        Files.createDirectories(disconnected)
        Files.write(download, byteArrayOf(1))
        open().use { repositories ->
            repositories.audioStore.reconcileInterruptedAudioWrites()

            assertFalse(download.exists())
            assertEquals(emptyList(), repositories.recordedPaths())
        }
        assertTrue(root.toFile().deleteRecursively())
    }

    @Test
    fun onlyAGeneratedNameIsDeletedInAnEarlierDownloadFolder() = withRecordedFiles { root ->
        val current = Files.createDirectories(root.resolve("current"))
        val earlier = Files.createDirectories(root.resolve("earlier"))
        val generated = Files.write(earlier.resolve("00000000000000000000000000000001.flac"), byteArrayOf(1))
        val foreign = Files.write(earlier.resolve("Holiday recording.flac"), byteArrayOf(1))

        assertEquals(listOf(foreign.toString()), settle(downloads = current, recorded = listOf(generated, foreign).map(Path::toString)))
        assertFalse(generated.exists())
        assertTrue(foreign.exists())
    }

    /** The rule itself has common tests; this checks the answers of a real file system. */
    @Test
    fun aFolderBehindABrokenLinkIsNotAFolderThatWasNeverCreated() = withRecordedFiles { root ->
        val target = Files.createDirectories(root.resolve("drive"))
        val link = root.resolve("data").resolve("link")
        assumeTrue("This system does not allow links", createLink(link, target))
        Files.delete(target)
        val inLink = link.resolve("00000000000000000000000000000001.flac").toString()
        val belowLink = link.resolve("downloads").resolve("00000000000000000000000000000002.flac").toString()
        val neverCreated = root.resolve("data").resolve("downloads").resolve("00000000000000000000000000000003.flac").toString()

        assertEquals(listOf(inLink, belowLink), settle(downloads = link, recorded = listOf(inLink, belowLink, neverCreated)))
        Files.delete(link)
    }

    @Test
    fun anUnreadablePathStaysRecordedAndDoesNotKeepTheOthers() = withRecordedFiles { root ->
        val downloads = Files.createDirectories(root.resolve("downloads"))
        val kept = Files.write(downloads.resolve("00000000000000000000000000000001.flac"), byteArrayOf(1))
        val unreadable = "\u0000.flac"
        assertFailsWith<InvalidPathException> { Path.of(unreadable) }

        assertEquals(listOf(unreadable), settle(downloads, recorded = listOf(unreadable, kept.toString())))

        assertFalse(kept.exists())
    }

    @Test
    fun aDownloadWithAnUnreadablePathCountsAsMissing() = withRecordedFiles { root ->
        open(Files.createDirectories(root.resolve("downloads"))).use { repositories ->
            val sourceId = repositories.mediaSources.upsertProviderMediaSource(
                ProviderMediaSourceConnection("Server", "https://music.test", "u", "t", "s"), "cache", "navidrome").id
            DriverManager.getConnection("jdbc:sqlite:${root.resolve("data").resolve("storage.db")}").use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("INSERT INTO downloaded_audio(source_id, remote_track_id, quality_key, file_path, size_bytes, title, " +
                        "artist_name, downloaded_at_epoch_millis) VALUES ('$sourceId', 't', 'original', 'a' || char(0) || '.flac', 1, 'T', 'A', 1)")
                }
            }

            assertEquals(null, runBlocking { repositories.audioStore.downloadedAudioFile(sourceId, TrackId("t")) })
            assertEquals(emptyList(), repositories.audioStore.downloadedTracks(sourceId))
        }
    }

    private class RecordedFiles(private val root: Path) {
        /** Records [recorded] as an earlier start did and returns what is still recorded after the next one. */
        fun settle(downloads: Path, recorded: List<String> = emptyList()): List<String> = open(downloads).use { repositories ->
            val queries = repositories.database.naviampStorageQueries
            recorded.forEach { queries.insertPendingFile(it, "download", 1L) }
            runBlocking { repositories.audioStore.reconcileInterruptedAudioWrites() }
            queries.selectPendingFiles().executeAsList().map { it.file_path }
        }

        fun open(downloads: Path, driverFactory: StorageDatabaseDriverFactory = DesktopStorageDatabaseDriverFactory) = DesktopStorageRepositories.open(
            location = StorageDatabaseLocation(root.resolve("data").toString(), "storage.db"),
            audioCacheDirectory = root.resolve("data").resolve("audio-cache"),
            downloadDirectory = downloads,
            certificateDirectory = root.resolve("data").resolve("certificates"),
            credentialProtector = PassthroughStorageCredentialProtector,
            driverFactory = driverFactory,
        )
    }

    @Test
    fun anImportedCertificateGoesWithItsServerAndTheUsersOwnFilesStay() = withRecordedFiles { root ->
        val certificates = root.resolve("data").resolve("certificates")
        val own = Files.write(root.resolve("client.p12"), byteArrayOf(1))
        val target = Files.createDirectories(root.resolve("target"))
        val inTarget = Files.write(target.resolve("ca.pem"), byteArrayOf(2))
        val imported = runBlocking {
            checkNotNull(DesktopCoreCertificateFilePort(certificates) { own.toFile() }
                .chooseAndCopy(NaviampConnectionCertificateKind.ClientIdentity))
        }
        val named = Files.write(certificates.resolve("client.p12"), byteArrayOf(3))
        val link = certificates.resolve("0f8fad5b-d9cb-469f-a165-70867728950e")
        assumeTrue("This system does not allow links", createLink(link, target))
        val fileLink = certificates.resolve("7c9e6679-7425-40de-944b-e07fc1f90ae7")
            .takeIf { runCatching { Files.createSymbolicLink(it, own) }.isSuccess }

        open(root.resolve("downloads")).use { repositories ->
            fun save(name: String, tls: ConnectionTlsSettings, aurral: ConnectionTlsSettings? = null) =
                repositories.mediaSources.upsertProviderMediaSource(
                    ProviderMediaSourceConnection(name, "https://$name.test", "u", "t", "s", tlsSettings = tls,
                        aurralCompanion = aurral?.let { AurralCompanion(baseUrl = "https://aurral.test", tlsSettings = it) }),
                    name, "navidrome").id
            val sources = listOf(
                save("links", ConnectionTlsSettings(false, link.toString(), fileLink?.toString())),
                save("own", ConnectionTlsSettings(false, own.toString(), named.toString())),
                save("imported", ConnectionTlsSettings(), aurral = ConnectionTlsSettings(clientCertificateKeyStorePath = imported)),
            )
            assertTrue(Path.of(imported).exists())
            sources.forEach { source -> runBlocking { repositories.serverData.deleteServer(source) } }
            assertEquals(emptyList(), repositories.database.naviampStorageQueries.selectPendingFiles().executeAsList())
        }

        assertFalse(Path.of(imported).exists())
        assertTrue(listOfNotNull(own, inTarget, named, fileLink).all { it.exists() })
        assertTrue(Files.exists(link, LinkOption.NOFOLLOW_LINKS))
        Files.delete(link)
    }

    /** The import or a sync saves a server beside the deletion, on another connection to the same database. */
    @Test
    fun aServerSavedWhileItsCertificateIsDeletedNeverLosesTheFile() = withRecordedFiles { root ->
        val location = StorageDatabaseLocation(root.resolve("data").toString(), "storage.db")
        val folder = Files.createDirectories(root.resolve("data").resolve("certificates"))
        val certificates = listOf("0f8fad5b-d9cb-469f-a165-70867728950e", "7c9e6679-7425-40de-944b-e07fc1f90ae7")
            .map { Files.write(folder.resolve(it), byteArrayOf(1)).toString() }
        DesktopStorageDatabaseDriverFactory.create(location).use { deleting ->
            DesktopStorageDatabaseDriverFactory.create(location).use { saving ->
                val queries = NaviampStorageDatabase(deleting).naviampStorageQueries
                val otherQueries = NaviampStorageDatabase(saving).naviampStorageQueries
                val sources = StorageMediaSourceStore(otherQueries, saving, NaviampStorageExecutor(Dispatchers.Default), { 1L })
                val saves = mutableMapOf<String, CompletableFuture<*>>()
                val savedFirst = mutableSetOf<String>()
                val recordedElsewhere = mutableListOf<Int>()
                val journal = StorageFileJournal(
                    queries = queries,
                    cachedAudioFileExists = { false }, downloadedAudioFileExists = { false },
                    deleteKnownAudioCacheFile = { false }, deleteKnownDownloadFile = { false },
                    folderAvailable = { true }, nowEpochMillis = { 1L },
                    certificates = StorageCertificateFiles(queries, PassthroughStorageCredentialProtector, StorageCertificateFolder(
                        filePath = { folder.resolve(it).toString() },
                        deleteRegularFile = { path ->
                            recordedElsewhere += otherQueries.selectPendingFiles().executeAsList().size
                            val save = saves.getOrPut(path) {
                                CompletableFuture.supplyAsync {
                                    sources.upsertProviderMediaSource(ProviderMediaSourceConnection("Server", "https://music.test",
                                        "u${path.takeLast(4)}", "t", "s", tlsSettings = ConnectionTlsSettings(customCertificatePath = path)),
                                        path, "navidrome")
                                }
                            }
                            // Not saved within this time: it waits until the file is deleted.
                            if (runCatching { save.get(700, TimeUnit.MILLISECONDS) }.isSuccess) savedFirst += path
                            Files.deleteIfExists(Path.of(path))
                        },
                        hasNoRegularFile = { Files.notExists(Path.of(it)) },
                    ), folderAvailable = { true }),
                )
                certificates.forEach { queries.insertPendingFile(it, "certificate", 1L) }

                runBlocking { journal.settle(certificates, NaviampStorageExecutor(Dispatchers.IO)) }

                assertTrue(savedFirst.all { Path.of(it).exists() }, "Deleted after a saved server used it: $savedFirst")
                // The longer write must not make the other one fail either.
                saves.values.forEach { it.get(20, TimeUnit.SECONDS) }
                assertEquals(2, sources.mediaSources().size)
                assertEquals(emptyList(), queries.selectPendingFiles().executeAsList())
                assertEquals(listOf(2, 1), recordedElsewhere, "Each certificate has its own short write")
            }
        }
    }

    @Test
    fun aFinishedDownloadWaitsForAnotherConnectionsWrite() = withBusyDatabase { repositories, busy, sourceId ->
        val saved = busy.duringAnotherWrite {
            runBlocking { repositories.audioStore.downloadAudioTrack(sourceId, OneSong, track("a"), StreamQuality.Original, Long.MAX_VALUE) }
        }

        assertTrue(Path.of(saved.filePath).exists())
        val queries = repositories.database.naviampStorageQueries
        assertEquals(listOf(saved.filePath), queries.selectAllDownloadedAudio().executeAsList().map { it.file_path })
        assertEquals(emptyList(), queries.selectPendingFiles().executeAsList())
    }

    @Test
    fun aCachedSongWaitsForAnotherConnectionsWrite() = withBusyDatabase { repositories, busy, sourceId ->
        val saved = busy.duringAnotherWrite {
            runBlocking { repositories.audioStore.cacheAudioTrack(sourceId, OneSong, track("a"), StreamQuality.Original) }
        }

        assertTrue(Path.of(saved.filePath).exists())
        val queries = repositories.database.naviampStorageQueries
        assertEquals(listOf(saved.filePath), queries.selectAllCachedAudio().executeAsList().map { it.file_path })
        assertEquals(emptyList(), queries.selectPendingFiles().executeAsList())
    }

    @Test
    fun removingTracksThatLeftTheLibraryWaitsForAnotherConnectionsWrite() = withBusyDatabase { repositories, busy, sourceId ->
        repositories.libraryIndex.upsertLibraryTracks(sourceId, listOf(track("kept"), track("gone")))

        busy.duringAnotherWrite { repositories.libraryIndex.pruneLibraryTracks(sourceId, setOf(TrackId("kept"))) }

        assertEquals(1L, repositories.libraryIndex.libraryIndexStats(sourceId).trackCount)
    }

    @Test
    fun removingPlaylistsWithoutDownloadsWaitsForAnotherConnectionsWrite() = withBusyDatabase { repositories, busy, sourceId ->
        repositories.keepDownloaded.saveOfflinePlaylist(OfflinePlaylistSnapshot(
            sourceId, Playlist("p", "Playlist", trackCount = 1), listOf(track("gone")), OfflinePlaylistRetention.Manual))

        busy.duringAnotherWrite { repositories.keepDownloaded.pruneOrphanedOfflinePlaylists(sourceId) }

        assertEquals(emptyList(), repositories.keepDownloaded.offlinePlaylistSummaries(sourceId))
    }

    private fun track(id: String) = Track(TrackId(id), "Track", artistName = "Artist", albumTitle = null, durationSeconds = 1,
        coverArtId = null, audioInfo = null, replayGain = null)

    private fun withBusyDatabase(test: (DesktopStorageRepositories, BusyDatabase, sourceId: String) -> Unit) = withRecordedFiles { root ->
        lateinit var busy: BusyDatabase
        val url = "jdbc:sqlite:${root.resolve("data").resolve("storage.db")}"
        open(root.resolve("downloads")) { location ->
            BusyDatabase(DesktopStorageDatabaseDriverFactory.create(location), url).also { busy = it }
        }.use { repositories ->
            val sourceId = repositories.mediaSources.upsertProviderMediaSource(
                ProviderMediaSourceConnection("Server", "https://music.test", "u", "t", "s"), "cache", "navidrome").id
            test(repositories, busy, sourceId)
        }
    }

    private fun withRecordedFiles(test: RecordedFiles.(root: Path) -> Unit) {
        val root = Files.createTempDirectory("naviamp-desktop-recorded")
        Files.createDirectories(root.resolve("data"))
        try {
            RecordedFiles(root).test(root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    /** A Windows account that may not create symbolic links can still create junctions. */
    private fun createLink(link: Path, target: Path): Boolean =
        runCatching { Files.createSymbolicLink(link, target) }.isSuccess || runCatching {
            ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0
        }.getOrDefault(false)
}

/** Lets another connection hold the write lock for a moment from right before a transaction begins. */
private class BusyDatabase(private val driver: SqlDriver, private val url: String) : SqlDriver by driver {
    private var other: CompletableFuture<Void>? = null
    private var waiting = false

    fun <T> duringAnotherWrite(work: () -> T): T {
        waiting = true
        return work().also {
            checkNotNull(other) { "No transaction began" }.get(20, TimeUnit.SECONDS)
            other = null
        }
    }

    override fun newTransaction(): QueryResult<Transacter.Transaction> {
        if (waiting) {
            waiting = false
            val connection = DriverManager.getConnection(url)
            fun run(sql: String) = connection.createStatement().use { it.execute(sql) }
            run("BEGIN IMMEDIATE")
            run("UPDATE media_source SET display_name = display_name || '.'")
            other = CompletableFuture.runAsync({ connection.use { run("COMMIT") } }, CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS))
        }
        return driver.newTransaction()
    }
}

private object OneSong : MediaProvider {
    override val id = ProviderId("song")
    override val displayName = "Song"
    override val capabilities = ProviderCapabilities(true, true, false, false, false)
    override suspend fun downloadStream(url: String, httpClient: SharedHttpClient, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
        val song = "fLaC".encodeToByteArray() + ByteArray(200) { 1 }
        writeChunk(song, song.size)
        return true
    }
    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<Album>()
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("unused")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("unused")
    override suspend fun artists(limit: Int) = emptyList<Artist>()
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun search(query: String, limit: Int) = MediaSearchResults()
    override suspend fun streamUrl(request: StreamRequest) = "https://music.test/stream"
    override fun coverArtUrl(coverArtId: String) = ""
}
