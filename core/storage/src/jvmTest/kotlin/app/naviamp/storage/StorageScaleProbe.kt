package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.AudioByteStoreService
import app.naviamp.domain.library.libraryCatalogKey
import app.naviamp.domain.settings.SavedTrack
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.sql.Connection
import java.sql.DriverManager
import kotlin.io.path.fileSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.DurationUnit
import kotlin.time.measureTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

/**
 * Measures storage with a large library, through the real stores and the desktop driver, on a database file.
 * Gradle leaves it out unless `-Pnaviamp.storage.probe=true` is given. Method and results are in
 * docs/performance/2026-storage-redesign.md.
 */
class StorageScaleProbe {
    private val directory: Path = Files.createTempDirectory("naviamp-storage-probe")
    private val released = directory.resolve("released/naviamp.db")
    private val current = directory.resolve("current/naviamp.db")

    @Test fun measuresALargeDatabase() = try {
        listOf(released, current).forEach { Files.createDirectories(it.parent) }
        createLargeReleasedDatabase(released)
        println("PROBE released database: ${released.fileSize() / BytesPerMegabyte} MB")
        measureUpgradeAndOpening()
        measureReads()
        measureWritesAndEviction()
        measureServerDeletion()
        measureForeignKeyCheck()
        measureLeftoverCleanup()
        measureCertificateLock()
    } finally {
        directory.toFile().deleteRecursively()
    }

    @Test fun measuresLargeLibraryLists() = try {
        val file = directory.resolve("lists/naviamp.db")
        Files.createDirectories(file.parent)
        open(file).use { measureLibraryListRefreshes(it.repositories) }
        open(file).use { measureLibraryListReads(it.repositories) }
    } finally {
        directory.toFile().deleteRecursively()
    }

    @Test fun measuresTheConversionOfALargeLibrary() = try {
        listOf(released, current).forEach { Files.createDirectories(it.parent) }
        createLargeSavedLibrary(released)
        val heartLocks = mutableListOf<Double>()
        val listLocks = mutableListOf<Double>()
        val conversions = List(6) {
            copyDatabase(released, current)
            val held = mutableListOf<Double>()
            open(current, wrapDriver = { LockTimingDriver(it, held) }).use { stores ->
                held.clear()
                val duration = milliseconds { runBlocking { stores.repositories.maintenance.convertSavedLibrary() } }
                // The one server's hearts come first, in one transaction.
                heartLocks += held.first()
                listLocks += held.drop(1).max()
                assertEquals(ConvertedHearts.toLong(), stores.driver.queryLong("SELECT COUNT(*) FROM favorite_item"))
                assertEquals(
                    listOf(listOf<String?>("album", "15000"), listOf<String?>("artist", "3000")),
                    stores.driver.queryRows("SELECT kind, item_count FROM library_catalog_state ORDER BY kind", columns = 2),
                )
                duration
            }
        }
        report("convert hearts and lists", conversions.drop(1))
        report("write lock for all hearts", heartLocks.drop(1))
        report("longest write lock for the lists", listLocks.drop(1))
        open(current).use { stores ->
            report("next start, nothing to convert", samples { runBlocking { stores.repositories.maintenance.convertSavedLibrary() } })
        }
    } finally {
        directory.toFile().deleteRecursively()
    }

    @Test fun measuresRemovingALargeLibrary() = try {
        listOf(released, current).forEach { Files.createDirectories(it.parent) }
        createLargeSavedLibrary(released)
        open(released).use { stores ->
            runBlocking { stores.repositories.maintenance.convertSavedLibrary() }
            stores.driver.giveTracksRandomIds()
        }
        measureRemoving("the only server")
        open(released).use { it.driver.addServerWithTracks(DeletedServer, Tracks / 2) }
        measureRemoving("one of two servers, the other with half as much")
    } finally {
        directory.toFile().deleteRecursively()
    }

    private fun measureRemoving(server: String) {
        measureRemoving("clear the library of $server") { it.libraryIndex.clearLibraryData(KeptServer) }
        measureRemoving("delete $server") { it.serverData.deleteServer(KeptServer) }
    }

    private fun measureRemoving(what: String, remove: suspend (StorageCoreRepositoryCatalog) -> Unit) {
        val locks = mutableListOf<Double>()
        report(what, List(4) {
            copyDatabase(released, current)
            val held = mutableListOf<Double>()
            open(current, wrapDriver = { LockTimingDriver(it, held) }).use { stores ->
                held.clear()
                milliseconds { runBlocking { remove(stores.repositories) } }.also {
                    assertEquals(0L, stores.driver.queryLong("SELECT COUNT(*) FROM library_track WHERE source_id = '$KeptServer'"))
                }
            }.also { locks += held.max() }
        }.drop(1))
        report("of which the longest write lock", locks.drop(1))
    }

    /** As servers give them. In the order of the rows, IDs make a deletion look many times faster than it is. */
    private fun SqlDriver.giveTracksRandomIds() {
        execute(null, "UPDATE library_track SET remote_track_id = hex(randomblob(11)), remote_artist_id = hex(randomblob(11)), " +
            "search_title = hex(randomblob(8))", 0)
        execute(null, "INSERT INTO library_track_artist_credit(source_id, remote_track_id, remote_artist_id, artist_name) " +
            "SELECT source_id, remote_track_id, remote_artist_id, artist_name FROM library_track", 0)
    }

    private fun SqlDriver.addServerWithTracks(id: String, tracks: Int) {
        execute(null, "INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, salt, " +
            "created_at_epoch_millis) VALUES ('$id', 'navidrome', '$id', '$id', 'https://$id.example', 'listener', 'token', 'salt', 1)", 0)
        execute(null, "INSERT INTO library_track(source_id, remote_track_id, remote_album_id, remote_artist_id, title, artist_name, album_title, " +
            "search_title, search_artist_name, search_album_title, updated_at_epoch_millis) SELECT '$id', hex(randomblob(11)), remote_album_id, " +
            "hex(randomblob(11)), title, artist_name, album_title, hex(randomblob(8)), search_artist_name, search_album_title, 1 " +
            "FROM library_track LIMIT $tracks", 0)
        execute(null, "INSERT INTO library_track_artist_credit(source_id, remote_track_id, remote_artist_id, artist_name) " +
            "SELECT source_id, remote_track_id, remote_artist_id, artist_name FROM library_track WHERE source_id = '$id'", 0)
    }

    private fun measureUpgradeAndOpening() {
        report("open a v2.14.3 database", List(5) {
            copyDatabase(released, current)
            milliseconds { open(current).close() }
        })
        println("PROBE database after opening: ${current.fileSize() / BytesPerMegabyte} MB")
        report("open it again", List(12) { milliseconds { open(current).close() } }.drop(2))
    }

    private fun measureReads() = open(current).use { stores ->
        val library = stores.repositories.libraryIndex
        report("tracks of one album", samples { index ->
            assertEquals(TracksPerAlbum, library.libraryTracksForAlbum(KeptServer, AlbumId("album-${index * 191}"), 500).size)
        })
        report("tracks of one artist", samples { index ->
            assertEquals(AlbumsPerArtist * TracksPerAlbum, library.libraryTracksForArtist(KeptServer, ArtistId("artist-${index * 37}"), 500).size)
        })
    }

    private fun measureWritesAndEviction() = open(current, imageLimit = Covers * CoverBytes).use { stores ->
        report("save a cover and evict one", samples { index ->
            runBlocking { stores.images.writeObjectBytes("new-cover-$index", ByteArray(CoverBytes.toInt()) { it.toByte() }) }
        })
        assertEquals(Covers, stores.driver.queryLong("SELECT COUNT(*) FROM cached_image"))

        report("evict 100 cached audio files", List(10) { round ->
            milliseconds { stores.audio.updateAudioCacheLimit((CachedAudio - 100 * (round + 1)) * AudioBytes) }
        })
        assertEquals(CachedAudio - 1_000L, stores.driver.queryLong("SELECT COUNT(*) FROM cached_audio"))

        report("300 small writes", List(7) { round ->
            milliseconds {
                repeat(300) { index ->
                    val track = Track(
                        id = TrackId("track-$index"), title = "Track $index", artistName = "Artist", albumTitle = null,
                        durationSeconds = 200, coverArtId = null, audioInfo = null, replayGain = null,
                    )
                    stores.repositories.playbackHistory.recordPlaybackHistory(KeptServer, track, round * 1_000L + index)
                }
            }
        }.drop(2))
    }

    private fun measureServerDeletion() {
        val copy = directory.resolve("deletion/naviamp.db")
        val rowLocks = mutableListOf<Double>()
        report("delete one of two servers", List(4) {
            copyDatabase(current, copy)
            createFiles("download", KeptDownloads until Downloads)
            val held = mutableListOf<Double>()
            open(copy, wrapDriver = { LockTimingDriver(it, held) }).use { stores ->
                milliseconds { runBlocking { stores.deleteServer(DeletedServer) } }
            }.also { rowLocks += held.first() }
        }.drop(1))
        report("of which its rows, in one write", rowLocks.drop(1))
        val rows = openRaw(copy).use { driver ->
            listOf("library_track", "library_album", "downloaded_audio")
                .sumOf { driver.queryLong("SELECT COUNT(*) FROM $it WHERE source_id = '$DeletedServer'") }
        }
        val files = (KeptDownloads until Downloads).count { Files.exists(audioFile("download", it)) }
        println("PROBE left after deleting: $rows rows, $files files")
    }

    private fun measureForeignKeyCheck() {
        val copy = directory.resolve("leftovers/naviamp.db")
        copyDatabase(current, copy)
        openRaw(copy).use { driver ->
            fun check() = List(6) { milliseconds { driver.queryRows("PRAGMA foreign_key_check", columns = 1) } }.drop(1)
            report("foreign_key_check, nothing left over", check())
            // As versions up to 2.14.3 left it on desktop, where nothing enforced foreign keys.
            driver.execute(null, "DELETE FROM media_source WHERE id = '$DeletedServer'", 0)
            println("PROBE leftovers: ${driver.queryRows("PRAGMA foreign_key_check", columns = 1).size} rows")
            report("foreign_key_check, many leftovers", check())
        }
    }

    // Everything below here is new on the branch and has nothing to compare with.

    private fun measureLeftoverCleanup() {
        val leftovers = directory.resolve("leftovers/naviamp.db")
        val copy = directory.resolve("cleanup/naviamp.db")
        report("remove the leftovers of one server", List(3) {
            copyDatabase(leftovers, copy)
            createFiles("download", KeptDownloads until Downloads)
            open(copy).use { stores -> milliseconds { runBlocking { stores.repositories.maintenance.removeLeftovers() } } }
        })
        openRaw(copy).use { assertEquals(emptyList(), it.queryRows("PRAGMA foreign_key_check", columns = 1)) }
    }

    private fun measureCertificateLock() {
        val held = mutableListOf<Double>()
        val certificateLocks = mutableListOf<Double>()
        open(current, wrapDriver = { LockTimingDriver(it, held) }).use { stores ->
            val journal = stores.repositories.fileJournal
            repeat(40) { index ->
                val path = certificatePath("%08x-0000-4000-8000-000000000000".format(index))
                Files.createDirectories(Path.of(path).parent)
                Files.write(Path.of(path), ByteArray(2_000))
                runBlocking {
                    stores.executor.write { journal.record(path, CertificateStoreKind) }
                    held.clear()
                    journal.settle(listOf(path), stores.executor)
                }
                check(!Files.exists(Path.of(path)))
                // The certificate's own step asks for the lock again; the transaction has had it since its first statement.
                certificateLocks += held.first()
            }
        }
        report("write lock while one certificate is settled", certificateLocks.drop(10))
    }

    private fun certificatePath(fileName: String) = directory.resolve("certificates").resolve(fileName).toString()

    private inner class Stores(
        val driver: SqlDriver,
        val executor: NaviampStorageExecutor,
        val repositories: StorageCoreRepositoryCatalog,
        val images: StorageObjectByteStore,
        val audio: StorageAudioStore,
    ) : AutoCloseable {
        suspend fun deleteServer(sourceId: String) = repositories.serverData.deleteServer(sourceId)

        override fun close() = driver.close()
    }

    /** Opens [file] with the driver and the stores that the desktop app uses. */
    private fun open(
        file: Path,
        imageLimit: Long = Long.MAX_VALUE,
        wrapDriver: (SqlDriver) -> SqlDriver = { it },
    ): Stores {
        val driver = wrapDriver(desktopDriverFactory.create(StorageDatabaseLocation(file.parent.toString(), file.fileName.toString())))
        val database = initializeNaviampStorageDatabase(driver)
        val executor = NaviampStorageExecutor(Dispatchers.IO)
        val repositories = StorageCoreRepositoryCatalog(
            database = database,
            driver = driver,
            executor = executor,
            credentialProtector = PassthroughStorageCredentialProtector,
            nowEpochMillis = System::currentTimeMillis,
            databaseLabel = file.toString(),
            cachedAudioFileExists = ::isFile,
            downloadedAudioFileExists = ::isFile,
            deleteKnownAudioCacheFile = ::deleteFile,
            deleteKnownDownloadFile = ::deleteFile,
            audioFolderAvailable = { Files.isDirectory(Path.of(it).parent) },
            certificateFolder = StorageCertificateFolder(::certificatePath, ::deleteFile, { !Files.exists(Path.of(it)) }),
        )
        val audioBytes = AudioByteStoreService(MemoryAudioByteStore(directory.toString()), UnusedSharedHttpClient)
        return Stores(
            driver = driver,
            executor = executor,
            repositories = repositories,
            images = StorageObjectByteStore(database.naviampStorageQueries, System::currentTimeMillis, imageLimit, executor),
            audio = StorageAudioStore(
                queries = database.naviampStorageQueries,
                audioCacheByteStoreService = audioBytes,
                downloadAudioByteStoreService = audioBytes,
                nowEpochMillis = System::currentTimeMillis,
                executor = executor,
                journal = repositories.fileJournal,
                maxAudioCacheBytes = Long.MAX_VALUE,
                protectedTrackIds = repositories::protectedCachedAudioTrackIds,
            ),
        )
    }

    /** Written with plain SQL, so that every version measured starts from the same rows. */
    private fun createLargeReleasedDatabase(file: Path) {
        createReleaseDatabase(file, ReleaseSchema.V2_13_3)
        createFiles("cache", 0 until CachedAudio)
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            connection.autoCommit = false
            connection.deleteEveryRow()
            fun sourceOf(album: Int) = if (album < KeptAlbums) KeptServer else DeletedServer
            connection.insert(
                "media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, salt, created_at_epoch_millis)",
                0..1,
            ) { index ->
                val id = if (index == 0) KeptServer else DeletedServer
                listOf(id, "navidrome", "namespace-$id", id, "https://$id.example", "listener", "token", "salt", 1L)
            }
            connection.insert("library_artist(source_id, remote_artist_id, name, search_name, updated_at_epoch_millis)", 0 until Albums / AlbumsPerArtist) {
                listOf(sourceOf(it * AlbumsPerArtist), "artist-$it", "Artist $it", "artist $it", 1L)
            }
            connection.insert(
                "library_album(source_id, remote_album_id, remote_artist_id, title, artist_name, search_title, search_artist_name, updated_at_epoch_millis)",
                0 until Albums,
            ) {
                val artist = it / AlbumsPerArtist
                listOf(sourceOf(it), "album-$it", "artist-$artist", "Album $it", "Artist $artist", "album $it", "artist $artist", 1L)
            }
            connection.insert(
                "library_track(source_id, remote_track_id, remote_album_id, remote_artist_id, title, artist_name, album_title, " +
                    "search_title, search_artist_name, search_album_title, duration_seconds, cover_art_id, audio_codec, " +
                    "audio_bitrate_kbps, updated_at_epoch_millis, genre_names, track_number)",
                0 until Tracks,
            ) {
                // Spread over the table, as tracks arrive from a server sorted by title.
                val album = it % Albums
                val artist = album / AlbumsPerArtist
                listOf(
                    sourceOf(album), "track-$it", "album-$album", "artist-$artist", "Track $it", "Artist $artist", "Album $album",
                    "track $it", "artist $artist", "album $album", 200L, "cover-$album", "flac", 900L, 1L, "[\"Rock\"]", (it / Albums).toLong(),
                )
            }
            connection.insert("library_track_artist_credit(source_id, remote_track_id, remote_artist_id, artist_name)", 0 until Tracks) {
                val album = it % Albums
                val artist = album / AlbumsPerArtist
                listOf(sourceOf(album), "track-$it", "artist-$artist", "Artist $artist")
            }
            fun downloadOwner(index: Int) = if (index < KeptDownloads) KeptServer else DeletedServer
            connection.insert(
                "downloaded_audio(source_id, remote_track_id, quality_key, file_path, size_bytes, title, artist_name, downloaded_at_epoch_millis)",
                0 until Downloads,
            ) {
                listOf(downloadOwner(it), "download-$it", "original", audioFile("download", it).toString(), AudioBytes, "Track $it", "Artist", 1L)
            }
            connection.insert("download_retention(source_id, remote_track_id, retention_kind, retention_id)", 0 until Downloads) {
                listOf(downloadOwner(it), "download-$it", "Manual", "")
            }
            connection.insert(
                "cached_audio(source_id, remote_track_id, quality_key, file_path, size_bytes, created_at_epoch_millis, last_accessed_epoch_millis)",
                0 until CachedAudio,
            ) { listOf(KeptServer, "track-$it", "original", audioFile("cache", it).toString(), AudioBytes, 1L, it.toLong()) }
            val cover = ByteArray(CoverBytes.toInt()) { it.toByte() }
            connection.insert(
                "cached_image(url, bytes, size_bytes, created_at_epoch_millis, last_accessed_epoch_millis)", 0 until Covers.toInt(),
            ) { listOf("cover-$it", cover, CoverBytes, 1L, it.toLong()) }
            connection.commit()
        }
        // The app installs these at its first start, so the released version has them already.
        openRaw(file).use { installBundledGenreOntology(NaviampStorageDatabase(it)) }
    }

    private fun Connection.deleteEveryRow() = createStatement().use { statement ->
        val tables = statement.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'").use { rows ->
            generateSequence { if (rows.next()) rows.getString(1) else null }.toList()
        }
        tables.forEach { statement.executeUpdate("DELETE FROM $it") }
    }

    private fun Connection.insert(target: String, range: IntRange, values: (Int) -> List<Any?>) {
        val placeholders = values(range.first).joinToString { "?" }
        prepareStatement("INSERT INTO $target VALUES ($placeholders)").use { statement ->
            range.forEach { index ->
                values(index).forEachIndexed { column, value -> statement.setObject(column + 1, value) }
                statement.addBatch()
                if (index % 5_000 == 4_999) statement.executeBatch()
            }
            statement.executeBatch()
        }
    }

    /** One server as v2.14.3 saved it: 15,000 albums, 3,000 artists, 100,000 tracks, 5,000 hearts and a queue of 10,000. */
    private fun createLargeSavedLibrary(file: Path) {
        createReleaseDatabase(file, ReleaseSchema.V2_13_3)
        val artists = Albums / AlbumsPerArtist
        val albumHearts = 1_000
        val artistHearts = 500
        val trackHearts = ConvertedHearts - albumHearts - artistHearts
        fun heart(index: Int, of: Int, hearts: Int) = "2026-01-01T00:00:00Z".takeIf { index % (of / hearts) == 0 && index / (of / hearts) < hearts }
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            connection.autoCommit = false
            connection.deleteEveryRow()
            connection.insert(
                "media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, salt, created_at_epoch_millis)", 0..0,
            ) { listOf(KeptServer, "navidrome", "large", "Large", "https://large.example", "listener", "token", "salt", 1L) }
            connection.insert("library_artist(source_id, remote_artist_id, name, search_name, updated_at_epoch_millis)", 0 until artists) {
                listOf(KeptServer, "artist-$it", "Artist $it", "artist $it", 1L)
            }
            connection.insert("favorite_artist_activity(source_id, remote_artist_id, artist_name, favorited_at_iso8601, favorite_active, updated_at_epoch_millis)", 0 until artistHearts) {
                listOf(KeptServer, "artist-$it", "Artist $it", "2026-01-01T00:00:00Z", 1, 1L)
            }
            connection.insert("library_track(source_id, remote_track_id, remote_album_id, title, artist_name, search_title, search_artist_name, album_title, favorited_at_iso8601, updated_at_epoch_millis)", 0 until Tracks) {
                listOf(KeptServer, "track-$it", "album-${it % Albums}", "Track $it", "Artist ${it % artists}", "track $it", "artist ${it % artists}", "Album ${it % Albums}", heart(it, Tracks, trackHearts), 1L)
            }
            connection.insert("playback_session_state(source_id, current_index, play_next_count, now_playing_open, updated_at_epoch_millis)", 0..0) {
                listOf(KeptServer, 0, 0, 0, 1L)
            }
            connection.insert("playback_session_queue(source_id, queue_index, remote_track_id, payload)", 0 until 10_000) {
                val track = SavedTrack(id = "track-$it", title = "Track $it", artistName = "Artist", albumTitle = "Album", favoritedAtIso8601 = heart(it, Tracks, trackHearts))
                listOf(KeptServer, it, "track-$it", Json.encodeToString(track))
            }
            val albums = List(Albums) {
                Album(
                    AlbumId("album-$it"), "${'A' + it % 26} album title $it", "Artist ${it % artists}", "cover-$it", "20${10 + it % 16}-0${1 + it % 9}-1${it % 10}T12:00:00Z",
                    releaseYear = 1960 + it % 60, favoritedAtIso8601 = heart(it, Albums, albumHearts), playCount = it % 50,
                    artistCredits = listOf(ArtistCredit(ArtistId("artist-${it % artists}"), "Artist ${it % artists}")),
                )
            }
            connection.insert("album_catalog_snapshot(source_id, catalog_key, albums_json, refreshed_at_epoch_millis)", 0..0) {
                listOf(KeptServer, libraryCatalogKey("navidrome", "large", emptyList()), Json.encodeToString(albums), 1L)
            }
            connection.commit()
        }
        openRaw(file).use { installBundledGenreOntology(NaviampStorageDatabase(it)) }
    }

    private fun audioFile(kind: String, index: Int): Path = directory.resolve(kind).resolve("$index.flac")

    private fun createFiles(kind: String, range: IntRange) {
        Files.createDirectories(directory.resolve(kind))
        range.forEach { Files.write(audioFile(kind, it), byteArrayOf(1)) }
    }

    private fun copyDatabase(from: Path, to: Path) {
        Files.createDirectories(to.parent)
        // The last connection has closed, so nothing is left in a write-ahead log.
        check(!Files.exists(from.resolveSibling("${from.fileName}-wal")))
        Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING)
        // Otherwise the first commit that is measured waits until the whole copy has reached the disk.
        FileChannel.open(to, StandardOpenOption.WRITE).use { it.force(true) }
    }
}

/** Records how long each transaction that starts with the write lock keeps it. */
private class LockTimingDriver(private val driver: SqlDriver, private val held: MutableList<Double>) : SqlDriver by driver {
    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
        val result = driver.execute(identifier, sql, parameters, binders)
        if (sql.startsWith("DELETE FROM pending_file WHERE 0")) {
            val locked = System.nanoTime()
            driver.currentTransaction()!!.afterCommit { held += (System.nanoTime() - locked) / 1e6 }
        }
        return result
    }
}

private fun isFile(path: String) = Files.isRegularFile(Path.of(path))

private fun deleteFile(path: String) = Files.deleteIfExists(Path.of(path))

/** The desktop app's own driver, which Gradle compiles into this probe's tests: core:storage cannot depend on a host. */
private val desktopDriverFactory: StorageDatabaseDriverFactory
    get() = Class.forName("app.naviamp.desktop.DesktopStorageDatabaseDriverFactory").getField("INSTANCE").get(null) as StorageDatabaseDriverFactory

/** Thirty different items, after ten that only warm up the code. */
internal fun samples(operation: (Int) -> Unit): List<Double> = List(40) { milliseconds { operation(it) } }.drop(10)

internal fun milliseconds(block: () -> Unit): Double = measureTime(block).toDouble(DurationUnit.MILLISECONDS)

internal fun report(name: String, samples: List<Double>) {
    val sorted = samples.sorted()
    val median = (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    println("PROBE %-46s median %9.2f ms, %9.2f to %9.2f, n=%d".format(java.util.Locale.ROOT, name, median, sorted.first(), sorted.last(), sorted.size))
}

private const val KeptServer = "kept"
private const val DeletedServer = "deleted"
private const val Albums = 15_000
private const val KeptAlbums = 10_000
private const val AlbumsPerArtist = 5
private const val Tracks = 100_000
private const val ConvertedHearts = 5_000

/** Of the server that is kept. The other one has six. */
private const val TracksPerAlbum = 7
private const val Downloads = 20_000
private const val KeptDownloads = 12_000
private const val CachedAudio = 2_000
private const val Covers = 2_000L
private const val CoverBytes = 60_000L
private const val AudioBytes = 5_000_000L
private const val BytesPerMegabyte = 1_048_576
