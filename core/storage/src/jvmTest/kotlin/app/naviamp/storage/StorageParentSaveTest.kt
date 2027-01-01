package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.AlbumId
import app.naviamp.domain.ArtistId
import app.naviamp.domain.AudioInfo
import app.naviamp.domain.Genre
import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.ArtistAlbumScope
import app.naviamp.domain.cache.KeepDownloadedCollectionKind
import app.naviamp.domain.cache.KeepDownloadedCollectionPolicy
import app.naviamp.domain.cache.OfflinePlaylistRetention
import app.naviamp.domain.cache.OfflinePlaylistSnapshot
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Saving a row again must not delete the rows that hang from it, as INSERT OR REPLACE does. */
class StorageParentSaveTest {
    // In memory, so every statement shares the one connection that has foreign keys on.
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { driver ->
        NaviampStorageDatabase.Schema.create(driver)
        driver.execute(null, "PRAGMA foreign_keys=ON", 0)
        assertEquals(1L, driver.queryLong("PRAGMA foreign_keys"))
        driver.execute(null, """
            INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url,
                username, token, salt, created_at_epoch_millis)
            VALUES ('source', 'navidrome', 'source', 'Server', 'https://example.test', 'user', '', '', 1)
        """.trimIndent(), 0)
    }
    private val queries = NaviampStorageDatabase(driver).naviampStorageQueries
    private var now = 2L
    private val library = StorageLibraryIndexStore(queries, driver, StorageMediaSourceStore(queries, driver, NaviampStorageExecutor(InlineDispatcher), nowMillis = { 1L }), NaviampStorageExecutor(InlineDispatcher), { now })
    private val kept = StorageKeepDownloadedStore(queries, nowEpochMillis = { now })

    @AfterTest fun close() = driver.close()

    @Test
    fun savingATrackAgainKeepsItsCredits() {
        library.upsertLibraryTracks("source", listOf(track("First")))
        assertEquals(1L, driver.queryLong("SELECT COUNT(*) FROM library_track_artist_credit"))
        queries.upsertLibraryTrackArtistCredit("source", "track", "guest", "Guest")
        val row = queries.selectLibraryTrackById("source", "track").executeAsOne()

        // The store rewrites the credits around its save, so the statement is run on its own here.
        val updated = queries.updateLibraryTrack(
            remote_album_id = row.remote_album_id,
            remote_artist_id = row.remote_artist_id,
            title = "Second",
            artist_name = row.artist_name,
            album_title = row.album_title,
            search_title = row.search_title,
            search_artist_name = row.search_artist_name,
            search_album_title = row.search_album_title,
            duration_seconds = row.duration_seconds,
            cover_art_id = row.cover_art_id,
            audio_codec = row.audio_codec,
            audio_bitrate_kbps = row.audio_bitrate_kbps,
            audio_content_type = row.audio_content_type,
            audio_bit_depth = row.audio_bit_depth,
            audio_sampling_rate_hz = row.audio_sampling_rate_hz,
            user_rating = row.user_rating,
            updated_at_epoch_millis = row.updated_at_epoch_millis,
            play_count = row.play_count,
            last_played_at_iso8601 = row.last_played_at_iso8601,
            genre_names = row.genre_names,
            music_folder_id = row.music_folder_id,
            album_release_year = row.album_release_year,
            original_release_year = row.original_release_year,
            disc_number = row.disc_number,
            track_number = row.track_number,
            disc_title = row.disc_title,
            disc_cover_art_id = row.disc_cover_art_id,
            audio_size_bytes = row.audio_size_bytes,
            source_id = row.source_id,
            remote_track_id = row.remote_track_id,
        ).value

        assertEquals(1L, updated)
        assertEquals("Second", queries.selectLibraryTrackById("source", "track").executeAsOne().title)
        assertEquals(2L, driver.queryLong("SELECT COUNT(*) FROM library_track_artist_credit"))
    }

    @Test
    fun savingATrackAgainWritesEveryValue() {
        val first = track("First").copy(
            albumId = AlbumId("album-1"), albumTitle = "Album", durationSeconds = 120, coverArtId = "cover",
            favoritedAtIso8601 = "2026-01-01", userRating = 5, playCount = 3, lastPlayedAtIso8601 = "2026-01-02",
            genres = listOf("Rock"), musicFolderId = "folder", albumReleaseYear = 2001, originalReleaseYear = 1999,
            discNumber = 1, trackNumber = 2, discTitle = "Disc", discCoverArtId = "disc",
            audioInfo = AudioInfo("flac", 900, "audio/flac", 16, 44100, 1234L),
        )
        val second = track("Second").copy(
            artistId = ArtistId("artist-2"), artistName = "Other artist",
            albumId = AlbumId("album-2"), albumTitle = "Other album", durationSeconds = 240, coverArtId = "cover-2",
            favoritedAtIso8601 = "2026-02-01", userRating = 4, playCount = 6, lastPlayedAtIso8601 = "2026-02-02",
            genres = listOf("Jazz"), musicFolderId = "folder-2", albumReleaseYear = 2011, originalReleaseYear = 2009,
            discNumber = 3, trackNumber = 7, discTitle = "Disc 2", discCoverArtId = "disc-2",
            audioInfo = AudioInfo("mp3", 320, "audio/mpeg", 24, 48000, 4321L),
        )
        // The heart is not saved with the track, so its old column stays empty.
        assertSavingAgainWritesEveryValue("library_track", keys = setOf("source_id", "remote_track_id", "favorited_at_iso8601"),
            { library.upsertLibraryTracks("source", listOf(first)) },
            { library.upsertLibraryTracks("source", listOf(second)) },
            // Every column that can be empty is emptied as well.
            { library.upsertLibraryTracks("source", listOf(track("Third"))) },
        )
    }

    @Test
    fun savingAKeptCollectionAgainKeepsItsTracks() {
        val first = KeepDownloadedCollectionPolicy("source", KeepDownloadedCollectionKind.Artist, "artist", "First",
            removeUnneededFiles = false, artistAlbumScope = ArtistAlbumScope.FullCatalog)
        val second = first.copy(name = "Second", removeUnneededFiles = true, artistAlbumScope = ArtistAlbumScope.FavoriteAlbums)
        kept.replaceKeepDownloadedTrackIds(first, setOf("one", "two"))

        kept.upsertKeepDownloadedPolicy(second)

        assertEquals(second, kept.keepDownloadedPolicies("source").single())
        assertEquals(2L, driver.queryLong("SELECT COUNT(*) FROM keep_downloaded_collection_track"))
        assertSavingAgainWritesEveryValue("keep_downloaded_collection",
            keys = setOf("source_id", "collection_kind", "collection_id"),
            { kept.upsertKeepDownloadedPolicy(first) }, { kept.upsertKeepDownloadedPolicy(second) })
    }

    @Test
    fun savingAnOfflinePlaylistAgainKeepsItsEntries() {
        fun save(playlist: Playlist, retention: OfflinePlaylistRetention) =
            kept.saveOfflinePlaylist(OfflinePlaylistSnapshot("source", playlist, emptyList(), retention, savedAtEpochMillis = now))
        val first = Playlist("road", "First", trackCount = 0, durationSeconds = 60, coverArtId = "cover",
            isSmart = false, comment = "Comment", owner = "me")
        val second = Playlist("road", "Second", trackCount = 0, durationSeconds = 120, coverArtId = "cover-2",
            isSmart = true, comment = "Other comment", owner = "someone")
        save(first, OfflinePlaylistRetention.Manual)
        listOf("one", "two").forEachIndexed { position, id ->
            queries.insertOfflinePlaylistEntry("source", "road", position.toLong(), id, "{}")
        }
        val row = queries.selectOfflinePlaylist("source", "road").executeAsOne()

        // The store replaces the entries around its save, so the statement is run on its own here.
        queries.updateOfflinePlaylist(
            "Second", row.cover_art_id, row.duration_seconds, row.is_smart, row.comment, row.owner,
            row.retention, row.saved_at_epoch_millis, row.source_id, row.playlist_id,
        )
        assertEquals(2L, driver.queryLong("SELECT COUNT(*) FROM offline_playlist_entry"))

        assertSavingAgainWritesEveryValue("offline_playlist", keys = setOf("source_id", "playlist_id"),
            { save(first, OfflinePlaylistRetention.Manual) },
            { save(second, OfflinePlaylistRetention.KeepDownloaded) },
            { save(Playlist("road", "Third", trackCount = 0), OfflinePlaylistRetention.Manual) },
        )
    }

    @Test
    fun savingAGenreAgainKeepsItsCounts() {
        library.replaceLibraryGenreInventory("source", listOf(Genre("rock", 1, 2), Genre("jazz", 3, 4)))

        library.replaceLibraryGenreInventory("source", listOf(Genre("Rock", 1, 2), Genre("Jazz", 3, 4)))

        assertEquals(
            listOf("Jazz", "Rock"),
            queries.selectLibraryGenreInventory("source").executeAsList().map { it.source_name },
        )
        assertEquals(2L, driver.queryLong("SELECT COUNT(*) FROM library_genre_inventory_count"))
    }

    @Test
    fun noParentTableIsReplaced() {
        val sql = File("src/commonMain/sqldelight/app/naviamp/storage/NaviampStorage.sq").readText()
            .lines().joinToString("\n") { it.substringBefore("--") }
        fun tablesAfter(keyword: String) =
            Regex("""\b(?:$keyword)\s+(\w+)""", RegexOption.IGNORE_CASE).findAll(sql).map { it.groupValues[1] }.toSet()
        val parents = tablesAfter("REFERENCES")
        val replaced = tablesAfter("""(?:INSERT\s+OR\s+)?REPLACE\s+INTO|UPDATE\s+OR\s+REPLACE""")

        assertTrue("library_track" in parents && replaced.isNotEmpty(), "The statements were not read")
        assertEquals(emptySet(), parents intersect replaced)
    }

    /** Saving over a row must leave what saving into an empty table does. The first two saves differ in every value. */
    private fun assertSavingAgainWritesEveryValue(table: String, keys: Set<String>, vararg saves: () -> Unit) {
        fun saved(index: Int): Map<String, String?> {
            now = 100L + index
            saves[index]()
            return onlyRow(table)
        }
        val inserted = saves.indices.map { index ->
            driver.execute(null, "DELETE FROM $table", 0)
            saved(index)
        }
        assertEquals(keys, inserted[0].filter { (column, value) -> value == inserted[1][column] }.keys, "The same in both saves")

        saved(0)
        for (index in 1..saves.lastIndex) assertEquals(inserted[index], saved(index), "$table save $index")
    }

    private fun onlyRow(table: String): Map<String, String?> {
        val columns = strings("PRAGMA table_info($table)", 1).map { it!! }
        assertEquals(1L, driver.queryLong("SELECT COUNT(*) FROM $table"))
        return columns.associateWith { strings("SELECT CAST($it AS TEXT) FROM $table", 0).single() }
    }

    private fun strings(sql: String, column: Int): List<String?> = driver.executeQuery(null, sql, { cursor ->
        val values = mutableListOf<String?>()
        while (cursor.next().value) values += cursor.getString(column)
        QueryResult.Value(values)
    }, 0).value

    private fun track(title: String) = Track(
        TrackId("track"), title, artistId = ArtistId("artist"), artistName = "Artist", albumTitle = null,
        durationSeconds = null, coverArtId = null, audioInfo = null, replayGain = null,
    )
}
