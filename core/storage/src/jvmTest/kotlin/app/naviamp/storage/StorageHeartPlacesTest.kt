package app.naviamp.storage

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.AudioByteStoreService
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.popular.ArtistPopularTrackCandidate
import app.naviamp.domain.provider.PendingActionTrackFavorite
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Every heart is in `favorite_item`; the places that show one read it from there. */
class StorageHeartPlacesTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { driver ->
        NaviampStorageDatabase.Schema.create(driver)
        driver.execute(null, "PRAGMA foreign_keys=ON", 0)
    }
    private val queries = NaviampStorageDatabase(driver).naviampStorageQueries
    private val files = MemoryAudioByteStore("/downloads")
    private var now = 1_000L
    private val catalog = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(InlineDispatcher), PassthroughStorageCredentialProtector,
        { now++ }, "test.db", cachedAudioFileExists = files::exists, downloadedAudioFileExists = files::exists,
        deleteKnownAudioCacheFile = files::delete, deleteKnownDownloadFile = files::delete, audioFolderAvailable = { true },
    )
    private val favorites = catalog.favorites
    private val library = catalog.libraryIndex
    private val downloads = AudioByteStoreService(files, NoHttp).let { bytes ->
        StorageAudioStore(queries, bytes, bytes, { now }, NaviampStorageExecutor(InlineDispatcher), catalog.fileJournal, Long.MAX_VALUE)
    }

    init {
        // Not saved through the store, so there is nothing to convert and the IDs are plain.
        listOf("home", "work").forEach { driver.addServer(it) }
    }

    @AfterTest fun close() = driver.close()

    @Test fun everyReadOfASavedTrackShowsItsHeart() = runBlocking {
        val track = track("one")
        library.upsertLibraryTracks("home", listOf(track))
        library.upsertLibraryTracks("work", listOf(track))
        library.replaceArtistPopularTracks("home", ArtistId("artist"), "charts",
            listOf(ArtistPopularTrackCandidate("charts", "candidate", 1, "one")), mapOf("candidate" to track), 1)
        fun reads(source: String) = mapOf(
            "album" to library.libraryTracksForAlbum(source, AlbumId("album"), 10),
            "random of album" to listOfNotNull(library.randomLibraryTrackForAlbum(source, AlbumId("album"))),
            "artist" to library.libraryTracksForArtist(source, ArtistId("artist"), 10),
            "random of artist" to listOfNotNull(library.randomLibraryTrackForArtist(source, ArtistId("artist"))),
            "artist name" to library.libraryTracksForArtistName(source, "Artist", 10),
            "album title" to library.libraryTracksForAlbumTitle(source, "Album", null, 10),
            "album title and artist" to library.libraryTracksForAlbumTitle(source, "Album", "Artist", 10),
            "all" to library.librarySnapshot(source, 10, 0).tracks,
            "search" to library.searchLibrary(source, "one", 10, 0).tracks,
            "playlist preview" to library.libraryTracksForSmartPlaylistPreview(source),
            "appearances" to library.artistDiscographyAppearances(source, ArtistId("artist"), emptySet()).tracks,
        )
        fun popular() = library.artistPopularTracks("home", ArtistId("artist"), "charts").single().matchedTrack.favoritedAtIso8601
        fun hearts(source: String) = reads(source).mapValues { (_, tracks) -> tracks.map { it.favoritedAtIso8601 } }

        favorites.setFavorite("home", FavoriteKind.Track, "one", New)
        // Another kind or server with the same ID is another item.
        favorites.setFavorite("work", FavoriteKind.Album, "one", New)

        assertEquals(reads("home").mapValues { listOf<String?>(New) }, hearts("home"))
        assertEquals(New, popular())
        assertEquals(reads("work").mapValues { listOf<String?>(null) }, hearts("work"))

        favorites.setFavorite("home", FavoriteKind.Track, "one", null)
        assertEquals(reads("home").mapValues { listOf<String?>(null) }, hearts("home"))
        assertEquals(null, popular())
    }

    /** A saved track says nothing about its heart: that has rules of its own, which only the store of the hearts knows. */
    @Test fun savingATrackChangesNoHeart() = runBlocking {
        favorites.setFavorite("home", FavoriteKind.Track, "favorite", New)

        library.upsertLibraryTracks("home", listOf(track("favorite"), track("other", favoritedAt = New)))
        library.upsertLibraryTracks("home", listOf(track("favorite"), track("other", favoritedAt = New)))

        assertEquals(mapOf("favorite" to New), favorites.allFavorites("home", FavoriteKind.Track))
        assertEquals(setOf("favorite" to New, "other" to null),
            library.librarySnapshot("home", 10, 0).tracks.map { it.id.value to it.favoritedAtIso8601 }.toSet())
    }

    @Test fun aDownloadShowsAndKeepsItsHeart() = runBlocking {
        fun hearts() = downloads.downloadedTracks("home").map { it.track.favoritedAtIso8601 }
        // The copy to download does not know the heart.
        downloads.downloadAudioTrack("home", FakeTransport(flac()), track("one"), StreamQuality.Original, Long.MAX_VALUE)
        assertEquals(listOf<String?>(null), hearts())
        favorites.setFavorite("home", FavoriteKind.Track, "one", New)
        assertEquals(listOf<String?>(New), hearts())

        downloads.replaceDownloadedAudioTrack("home", FakeTransport(flac(extra = 1)), track("one"), StreamQuality.Original, Long.MAX_VALUE)

        assertEquals(listOf<String?>(New), hearts())
        assertEquals(mapOf("one" to New), favorites.allFavorites("home", FavoriteKind.Track))
        favorites.setFavorite("home", FavoriteKind.Track, "one", null)
        assertEquals(listOf<String?>(null), hearts())
    }

    @Test fun removingADownloadKeepsTheHeart() = runBlocking {
        downloads.downloadAudioTrack("home", FakeTransport(flac()), track("one"), StreamQuality.Original, Long.MAX_VALUE)
        favorites.setFavorite("home", FavoriteKind.Track, "one", New)

        downloads.removeDownloadedAudio("home", TrackId("one"))

        assertEquals(mapOf("one" to New), favorites.allFavorites("home", FavoriteKind.Track))
    }

    @Test fun favoriteArtistsHaveTheNameSavedLast() = runBlocking {
        listOf("listed", "named", "both", "nameless").forEach { favorites.setFavorite("home", FavoriteKind.Artist, it, New) }
        library.upsertLibraryArtists("home", listOf("listed", "both", "no favorite").map { Artist(ArtistId(it), "Listed $it") })

        favorites.saveArtistNames("home", listOf("named", "both", "no favorite").map { Artist(ArtistId(it), "Old name") })
        favorites.saveArtistNames("home", listOf("named", "both").map { Artist(ArtistId(it), "Named $it") } + Artist(ArtistId("both"), " "))
        favorites.saveArtistNames("deleted", listOf(Artist(ArtistId("named"), "Of a deleted server")))
        // A radio may know no name.
        library.recordArtistRadioPlayed("home", Artist(ArtistId("named"), ""), Newer)
        library.recordArtistRadioPlayed("home", Artist(ArtistId("listed"), ""), Newer)

        assertEquals(
            setOf("listed" to "Listed listed", "named" to "Named named", "both" to "Named both").map { (id, name) -> Artist(ArtistId(id), name, New) }.toSet(),
            favorites.favoriteArtists("home", "folders").toSet(),
        )
        assertEquals(emptyList(), favorites.favoriteArtists("work", "folders"))
        // A new name leaves the radio's time alone.
        favorites.saveArtistNames("home", listOf(Artist(ArtistId("named"), "Named again")))
        assertEquals("Named again", favorites.favoriteArtists("home", "folders").single { it.id.value == "named" }.name)
        assertEquals(mapOf(ArtistId("named") to Newer, ArtistId("listed") to Newer), library.favoriteArtistRadioLastPlayed("home"))
    }

    @Test fun favoriteArtistsAreThoseOfTheFoldersAndThoseNeverChecked() = runBlocking {
        favorites.saveArtistNames("home", listOf("a", "b", "never checked").map { Artist(ArtistId(it), it) })
        favorites.saveServerHearts("home", FavoriteKind.Artist, "folder a", listOf(ServerHeart("a", New)), 1)
        favorites.saveServerHearts("home", FavoriteKind.Artist, "folder b", listOf(ServerHeart("b", New)), 1)
        favorites.setFavorite("home", FavoriteKind.Artist, "never checked", New)

        suspend fun shown(scope: String) = favorites.favoriteArtists("home", scope).map { it.id.value }.toSet()
        assertEquals(setOf("a", "never checked"), shown("folder a"))
        assertEquals(setOf("b", "never checked"), shown("folder b"))
        assertEquals(setOf("never checked"), shown("folders a and b"))
    }

    @Test fun savingTheSameArtistNamesAgainWritesNothing() = runBlocking {
        val artists = List(3) { Artist(ArtistId("$it"), "Artist $it") }
        favorites.saveArtistNames("home", artists)
        val before = driver.queryLong("SELECT total_changes()")

        favorites.saveArtistNames("home", artists)

        assertEquals(before, driver.queryLong("SELECT total_changes()"))
    }

    /** As a downloaded track has one, which may have waited long. */
    @Test fun aHeartOfUnknownAgeIsOnlyAddedWhereNothingNewerIsKnown() = runBlocking {
        favorites.setFavorite("home", FavoriteKind.Track, "dated", New)
        favorites.setFavorite("home", FavoriteKind.Track, "removed", New)
        favorites.setFavorite("home", FavoriteKind.Track, "removed", null)
        catalog.pendingProviderActions.enqueuePendingProviderAction("home", PendingActionTrackFavorite, "removal unsent", boolValue = false)
        now = 60_000

        favorites.addHearts("home", FavoriteKind.Track,
            listOf("dated", "removed", "removal unsent", "new").associateWith { Newer } + ("undated" to "favorite"))
        favorites.addHearts("deleted", FavoriteKind.Track, mapOf("new" to New))

        assertEquals(mapOf("dated" to New, "new" to Newer, "undated" to "1970-01-01T00:01:00Z"),
            favorites.allFavorites("home", FavoriteKind.Track).mapValues { it.value.replace(Regex("\\.\\d+Z"), "Z") })
        // The next answer of the server decides, whatever folders it is for.
        assertEquals(setOf("new"), favorites.saveServerHearts("home", FavoriteKind.Track, "folders", listOf(ServerHeart("new", null)), 1))
    }

    /** All of one answer, so that favorites without a date from the server stay in the order of their names. */
    @Test fun heartsFirstSeenInOneAnswerGetTheSameDate() = runBlocking {
        favorites.saveServerHearts("home", FavoriteKind.Artist, "folders", List(3) { ServerHeart("$it", "favorite") }, 1)

        assertEquals(1, favorites.allFavorites("home", FavoriteKind.Artist).values.toSet().size)
    }

    @Test fun aRadioStartedFromATrackCountsOnlyForAFavoriteArtist() = runBlocking {
        favorites.setFavorite("home", FavoriteKind.Artist, "favorite", New)
        library.upsertLibraryTracks("home", listOf(track("one")))

        assertTrue(library.recordTrackArtistRadioPlayedIfFavorite("home", ArtistId("favorite"), "Favorite", New))
        assertFalse(library.recordTrackArtistRadioPlayedIfFavorite("home", ArtistId("other"), "Other", New))
        assertFalse(library.recordTrackArtistRadioPlayedIfFavorite("work", ArtistId("favorite"), "Favorite", New))
        assertEquals(mapOf(ArtistId("favorite") to New), library.favoriteArtistRadioLastPlayed("home"))

        // The time stays when the artist is no favorite any more, for when it becomes one again.
        library.recordArtistRadioPlayed("home", Artist(ArtistId("favorite"), "Favorite"), Newer)
        library.recordArtistRadioPlayed("home", Artist(ArtistId("other"), "Other"), New)
        favorites.setFavorite("home", FavoriteKind.Artist, "favorite", null)
        assertFalse(library.recordTrackArtistRadioPlayedIfFavorite("home", ArtistId("favorite"), "Favorite", New))
        assertEquals(mapOf(ArtistId("favorite") to Newer, ArtistId("other") to New), library.favoriteArtistRadioLastPlayed("home"))
        assertEquals(emptyMap(), favorites.allFavorites("home", FavoriteKind.Artist))
    }

    /**
     * The columns that held hearts before are still there, because the SQLite of old Android versions cannot drop one.
     * Here they are dropped: only the conversion may miss them.
     */
    @Test fun onlyTheConversionKnowsTheOldHeartColumns() {
        val all = namedQueries()
        assertTrue(all.size > 200, "${all.size} queries")
        fun broken() = all.filterValues { sql ->
            runCatching { driver.queryRows("EXPLAIN $sql", columns = 1) }.isFailure
        }.keys
        assertEquals(emptySet(), broken())

        listOf("library_track.favorited_at_iso8601", "downloaded_audio.favorited_at_iso8601",
            "favorite_artist_activity.favorited_at_iso8601", "favorite_artist_activity.favorite_active").forEach {
            val (table, column) = it.split('.')
            driver.execute(null, "ALTER TABLE $table DROP COLUMN $column", 0)
        }

        assertEquals(setOf("selectCopiedTrackHearts", "selectCopiedArtistHearts"), broken())
        // A query that names no columns would read or need them without failing here.
        assertEquals(emptyMap(), all.filterValues { sql ->
            Regex("""INSERT (OR \w+ )?INTO (library_track|downloaded_audio|favorite_artist_activity)\s+VALUES""").containsMatchIn(sql) ||
                Regex("""(SELECT|,)\s+(\w+\.)?\*[\s\S]*FROM (library_track|downloaded_audio|favorite_artist_activity)\b""").containsMatchIn(sql)
        })
    }

    /** Every query of the schema file, with a value for every parameter. */
    private fun namedQueries(): Map<String, String> {
        val schema = File("src/commonMain/sqldelight/app/naviamp/storage/NaviampStorage.sq").readText().replace("\r\n", "\n")
        return Regex("""(?m)^(\w+):\n([^;]+);""").findAll(schema).associate { query ->
            val (name, sql) = query.destructured
            val table = Regex("""INSERT (?:OR \w+ )?INTO (\w+)(\([^)]*\))?\s+VALUES \?$""").find(sql.trim())
            name to when {
                table == null -> sql.replace(Regex("""\bIN (\?|:\w+)"""), "IN (1)")
                else -> {
                    val columns = table.groupValues[2].takeIf { it.isNotEmpty() }?.count { it == ',' }?.plus(1)
                        ?: driver.queryRows("SELECT name FROM pragma_table_info('${table.groupValues[1]}')", 1).size
                    sql.trim().removeSuffix("?") + List(columns) { "1" }.joinToString(prefix = "(", postfix = ")")
                }
            }.replace(Regex(""":\w+"""), "1").replace(Regex("""\?\d*"""), "1")
        }
    }

    private fun SqlDriver.addServer(id: String) = execute(
        null,
        "INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, salt, created_at_epoch_millis) " +
            "VALUES ('$id', 'navidrome', '$id', '$id', 'https://$id.example.test', 'listener', 'token', 'salt', 1)",
        0,
    )
}

private const val New = "2026-01-01T00:00:00Z"
private const val Newer = "2026-02-02T00:00:00Z"

private fun track(id: String, favoritedAt: String? = null) = Track(
    id = TrackId(id), title = id, artistId = ArtistId("artist"), artistName = "Artist", albumId = AlbumId("album"), albumTitle = "Album",
    durationSeconds = 60, coverArtId = null, audioInfo = null, replayGain = null, favoritedAtIso8601 = favoritedAt,
)
