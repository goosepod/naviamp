package app.naviamp.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumExplicitStatus
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListPage
import app.naviamp.domain.library.LibraryListRefreshResult
import app.naviamp.domain.library.LibraryListRefresher
import app.naviamp.domain.library.LibraryListScope
import app.naviamp.domain.library.LibraryListState
import app.naviamp.domain.library.libraryCatalogKey
import app.naviamp.domain.library.libraryLetterJumpIndex
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.domain.settings.importSettingsSyncServerProfiles
import app.naviamp.domain.settings.toSettingsSyncServerProfile
import app.naviamp.domain.source.ProviderConnectionLifecycleRequest
import app.naviamp.domain.source.openProviderConnectionSession
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

class StorageLibraryListStoreTest {
    // In memory, so every statement shares the one connection that has foreign keys on.
    private val driver = RecordingDriver(
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { driver ->
            NaviampStorageDatabase.Schema.create(driver)
            driver.execute(null, "PRAGMA foreign_keys=ON", 0)
        },
    )
    private var now = 1_000L
    private val catalog = catalogOn(InlineDispatcher)
    private val lists = catalog.libraryLists
    private val home = saveServer("home")
    private val work = saveServer("work")
    private val albumList = LibraryListScope(home, LibraryListKind.Albums, libraryCatalogKey("navidrome", "home", emptyList()))
    private val artistList = albumList.copy(kind = LibraryListKind.Artists)
    private val albumsOfWork = LibraryListScope(work, LibraryListKind.Albums, libraryCatalogKey("navidrome", "work", emptyList()))

    /** Saved only after [selectFolders]. */
    private val albumsOfOtherFolders = albumList.copy(catalogKey = libraryCatalogKey("navidrome", "home:folders=2", listOf("2")))

    @AfterTest fun close() = driver.close()

    @Test fun albumPagesMatchTodaysOrderWithEveryField() = runBlocking {
        val hearts = Albums.filterIndexed { index, _ -> index % 7 == 0 }.associate { it.id.value to HeartDate }
        hearts.forEach { (id, date) -> catalog.favorites.setFavorite(home, FavoriteKind.Album, id, date) }
        // Neither belongs to an album of this server.
        catalog.favorites.setFavorite(home, FavoriteKind.Artist, Albums[1].id.value, HeartDate)
        catalog.favorites.setFavorite(work, FavoriteKind.Album, Albums[1].id.value, HeartDate)
        // The heart that an answer carries is saved elsewhere.
        saveWholeList(Albums.map { it.copy(favoritedAtIso8601 = "ignored") })

        LibraryAlbumSortOrder.entries.forEach { order ->
            val expected = inOrder(Albums, order).map { it.copy(favoritedAtIso8601 = hearts[it.id.value]) }
            listOf(0, 100, 1_200, 1_205, 5_000).forEach { offset ->
                assertEquals(
                    LibraryListPage(Albums.size, offset, expected.drop(offset).take(100)),
                    lists.albums(albumList, order, offset, 100),
                    "$order at $offset",
                )
            }
            assertEquals(expected, lists.albums(albumList, order, 0, 2_000).items, "$order")
        }
    }

    @Test fun artistPagesAreSortedByLetterThenName() = runBlocking {
        val names = listOf("Zoë", "abba", " ABC", "Élan", "42", "Кино", "東京", "The Who", "the band", "abba")
        val artists = (0 until 300).map { Artist(ArtistId("artist-$it"), names.getOrElse(it) { index -> "Name ${index % 90}" }) }
        catalog.favorites.setFavorite(home, FavoriteKind.Artist, "artist-1", HeartDate)
        lists.beginRefresh(artistList)
        assertEquals(300, lists.saveArtists(artistList, artists.shuffled(Random(1))).size)

        val all = lists.artists(artistList, 0, 1_000)

        assertEquals(300, all.total)
        assertEquals(artists.toSet(), all.items.map { it.copy(favoritedAtIso8601 = null) }.toSet())
        assertEquals(listOf("42", "Élan", "Кино", "東京", "abba", "abba", " ABC"), all.items.take(7).map { it.name })
        assertEquals(listOf("artist-1", "artist-9"), all.items.filter { it.name == "abba" }.map { it.id.value })
        assertEquals(listOf("the band", "The Who", "Zoë"), all.items.takeLast(3).map { it.name })
        assertEquals(mapOf("artist-1" to HeartDate), all.items.filter { it.favoritedAtIso8601 != null }.associate { it.id.value to it.favoritedAtIso8601 })
        assertEquals(LibraryListPage(300, 200, all.items.drop(200)), lists.artists(artistList, 200, 100))
        assertEquals(LibraryListPage(300, 300, emptyList()), lists.artists(artistList, 300, 100))
        all.items.forEachIndexed { index, artist ->
            assertEquals(index, lists.positionOf(artistList, LibraryAlbumSortOrder.Title, artist.id.value))
        }
        assertEquals(letterPositions(all.items.map { it.name }), Letters.map { lists.positionOfLetter(artistList, it) })
    }

    @Test fun positionsAgreeWithThePages() = runBlocking {
        // Without C, Q, Y and Z, so some letters stand for a later one and the last ones for none.
        val albums = Albums.filterNot { it.title.trim().lowercase().take(1) in setOf("c", "q", "y", "z") }
        saveWholeList(albums)
        LibraryAlbumSortOrder.entries.forEach { order ->
            inOrder(albums, order).forEachIndexed { index, album ->
                assertEquals(index, lists.positionOf(albumList, order, album.id.value), "$order ${album.title}")
            }
            assertNull(lists.positionOf(albumList, order, "missing"))
        }
        val titles = inOrder(albums).map { it.title }
        val positions = Letters.map { lists.positionOfLetter(albumList, it) }
        assertEquals(letterPositions(titles), positions)
        assertEquals(-1, positions.last())
        assertEquals(positions[1], lists.positionOfLetter(albumList, 'a'))
    }

    @Test fun readingTheTracksReadsNoAlbumsOrArtists() = runBlocking {
        catalog.libraryIndex.upsertLibraryTracks(home, listOf(guestTrack))
        saveWholeList(listOf(album("a")))
        driver.statements.clear()

        assertEquals(listOf("track"), catalog.libraryIndex.libraryTracks(home, limit = 10).map { it.id.value })

        assertEquals(1, driver.statements.size, "${driver.statements}")
        assertEquals(1, driver.queriesOf("library_track_with_heart"))
    }

    @Test fun anEmptyListHasNoLetters() = runBlocking {
        lists.beginRefresh(albumList)
        assertEquals(listOf(-1, -1), listOf('#', 'A').map { lists.positionOfLetter(albumList, it) })
        assertEquals(LibraryListPage(0, 0, emptyList()), lists.albums(albumList, LibraryAlbumSortOrder.Title, 0, 100))
    }

    @Test fun idsComeInListOrder() = runBlocking {
        // Kotlin and SQLite order the last two differently.
        val albums = Albums + listOf("\uFF21 wide", "🎵 song").mapIndexed { index, title -> Album(AlbumId("rare-$index"), title, "Artist", null, null) }
        saveWholeList(albums)
        catalog.libraryIndex.upsertLibraryAlbums(home, listOf(Album(AlbumId("page only"), "A", "A", null, null)))
        LibraryAlbumSortOrder.entries.forEach { order ->
            val all = lists.albums(albumList, order, 0, 2_000).items.map { it.id.value }
            assertEquals(all, lists.inListOrder(albumList, order, albums.map { it.id.value }.toSet() + "missing" + "page only"), "$order")
            val some = all.filterIndexed { index, _ -> index % 400 == 3 }
            assertEquals(some, lists.inListOrder(albumList, order, some.reversed().toSet()), "$order")
        }
        lists.beginRefresh(artistList)
        lists.saveArtists(artistList, listOf("c", "a", "b").map { Artist(ArtistId(it), it) })
        assertEquals(listOf("a", "c"), lists.inListOrder(artistList, LibraryAlbumSortOrder.Title, setOf("c", "a")))
    }

    @Test fun textIsFoundInTitleArtistAndYear() = runBlocking {
        saveWholeList(Albums)
        catalog.libraryIndex.upsertLibraryAlbums(home, listOf(album("page only", "Title")))
        catalog.favorites.setFavorite(home, FavoriteKind.Album, Albums[7].id.value, HeartDate)
        LibraryAlbumSortOrder.entries.forEach { order ->
            val all = lists.albums(albumList, order, 0, 2_000).items
            listOf("TITLE 2", " björk", "кино", "197", "100%", "nothing").forEach { text ->
                val wanted = text.trim().lowercase()
                val expected = all.filter { wanted in it.title.lowercase() || wanted in it.artistName.lowercase() || wanted in it.releaseYear.toString() }
                assertEquals(expected, lists.albumsWithText(albumList, order, text, 2_000), "$order $text")
            }
        }
        LibraryAlbumSortOrder.entries.forEach { order ->
            val all = lists.albums(albumList, order, 0, 2_000).items
            assertEquals(all.filter { "title" in it.title }.take(3), lists.albumsWithText(albumList, order, "title", 3), "The first in $order")
        }
        assertEquals(emptyList(), lists.albumsWithText(albumsOfOtherFolders, LibraryAlbumSortOrder.Title, "title", 3))

        lists.beginRefresh(artistList)
        lists.saveArtists(artistList, listOf("Zoë", "Björk", "ABBA").map { Artist(ArtistId(it), it) })
        catalog.favorites.setFavorite(home, FavoriteKind.Artist, "Björk", HeartDate)
        assertEquals(listOf(Artist(ArtistId("ABBA"), "ABBA"), Artist(ArtistId("Björk"), "Björk", HeartDate)), lists.artistsWithText(artistList, "B", 10))
        assertEquals(listOf("ABBA"), lists.artistsWithText(artistList, "b", 1).map { it.name })
    }

    @Test fun savingTheSameAlbumsWritesNoRow() = runBlocking {
        saveWholeList(Albums)
        lists.beginRefresh(artistList)
        val artists = (0 until 300).map { Artist(ArtistId("$it"), "Artist $it") }
        lists.saveArtists(artistList, artists)
        now += 1_000

        val before = changedRows()
        assertEquals(emptySet(), lists.saveAlbums(albumList, Albums))
        assertEquals(emptySet(), lists.saveArtists(artistList, artists))
        lists.beginRefresh(albumList)
        assertEquals(0L, changedRows() - before)
    }

    @Test fun oneChangedAlbumWritesOneRow() = runBlocking {
        saveWholeList(Albums)
        // It has every field that a change takes away.
        val album = Albums.first {
            it.coverArtId != null && it.recentlyAddedAtIso8601 != null && it.artistCredits.isNotEmpty() && it.explicitStatus != AlbumExplicitStatus.Clean
        }
        val changes = listOf<Album.() -> Album>(
            { copy(title = "Zzz") }, { copy(artistName = "Someone") }, { copy(coverArtId = null) }, { copy(recentlyAddedAtIso8601 = null) },
            { copy(releaseYear = 1901) }, { copy(originalReleaseYear = 1900) }, { copy(releaseTypes = listOf("Live")) },
            { copy(explicitStatus = AlbumExplicitStatus.Clean) }, { copy(artistCredits = emptyList()) }, { copy(playCount = 77) },
            { copy(lastPlayedAtIso8601 = "2026-12-01T00:00:00Z") },
        )
        changes.forEachIndexed { index, change ->
            val changed = album.change()
            val before = changedRows()

            assertEquals(emptySet(), lists.saveAlbums(albumList, Albums.map { if (it.id == album.id) changed else it }), "change $index")

            assertEquals(1L, changedRows() - before, "change $index")
            LibraryAlbumSortOrder.entries.forEach { order ->
                val position = lists.positionOf(albumList, order, album.id.value)!!
                assertEquals(changed, lists.albums(albumList, order, position, 1).items.single(), "change $index, $order")
            }
            lists.saveAlbums(albumList, listOf(album))
        }
        assertEquals(inOrder(Albums), lists.albums(albumList, LibraryAlbumSortOrder.Title, 0, 2_000).items)
    }

    @Test fun newItemsAreReportedAndCountedOnce() = runBlocking {
        lists.beginRefresh(albumList)
        assertEquals(setOf("a", "b"), lists.saveAlbums(albumList, listOf(album("a"), album("a", "Later"), album("b"))))
        assertEquals(setOf("c"), lists.saveAlbums(albumList, listOf(album("b"), album("c"))))
        assertEquals(LibraryListState(3, null, null), lists.state(albumList))
        assertEquals(listOf("Later", "b", "c"), titles().sortedBy { it != "Later" })
        assertEquals(emptySet(), lists.saveAlbums(albumList, emptyList()))
    }

    @Test fun anAlbumPageKeepsTheListAsItIs() = runBlocking {
        val inList = Albums.first { it.coverArtId != null && it.releaseYear != null && it.originalReleaseYear != null }
        // One is saved by its page before the list, one after.
        val pageFirst = album("page first", "Page first")
        catalog.libraryIndex.upsertLibraryAlbums(home, listOf(pageFirst, album("page only")))
        assertEquals(Albums.map { it.id.value }.toSet() + "page first", saveWholeList(Albums + pageFirst.copy(playCount = 3)))
        val expected = lists.albums(albumList, LibraryAlbumSortOrder.Title, 0, 2_000)

        // An album page can know less than the list.
        catalog.libraryIndex.upsertLibraryAlbums(
            home, listOf(Album(inList.id, inList.title, inList.artistName, null, null), pageFirst, album("also page only")),
        )

        assertEquals(expected, lists.albums(albumList, LibraryAlbumSortOrder.Title, 0, 2_000))
        assertEquals(Albums.size + 1, expected.total)
        assertEquals(Albums.size + 3L, catalog.libraryIndex.libraryIndexStats(home).albumCount)

        // What the page does know is used, and its place in the list is left to the next refresh.
        catalog.libraryIndex.upsertLibraryAlbums(home, listOf(inList.copy(title = "New title", coverArtId = "new", releaseYear = 1950)))
        val position = lists.positionOf(albumList, LibraryAlbumSortOrder.Title, inList.id.value)!!
        assertEquals(
            inList.copy(title = "New title", coverArtId = "new", releaseYear = 1950),
            lists.albums(albumList, LibraryAlbumSortOrder.Title, position, 1).items.single(),
        )
        assertEquals(inOrder(Albums + pageFirst).indexOfFirst { it.id == inList.id }, position)
    }

    @Test fun anAlbumOutsideTheListIsReplacedAsBefore() = runBlocking {
        catalog.libraryIndex.upsertLibraryAlbums(home, listOf(Album(AlbumId("one"), "One", "Artist", "cover", null, 2001, 2000)))
        catalog.libraryIndex.upsertLibraryAlbums(home, listOf(Album(AlbumId("one"), "Uno", "Artista", null, null)))

        assertEquals(listOf(Album(AlbumId("one"), "Uno", "Artista", null, null)), catalog.libraryIndex.searchLibrary(home, "", 10, 0).albums)
        assertEquals("Uno", catalog.libraryIndex.searchLibrary(home, "uno", 10, 0).albums.single().title)
    }

    @Test fun anArtistSyncKeepsTheListAsItIs() = runBlocking {
        lists.beginRefresh(artistList)
        lists.saveArtists(artistList, listOf("a", "b", "c").map { Artist(ArtistId(it), it) })

        catalog.libraryIndex.upsertLibraryArtists(home, listOf(Artist(ArtistId("a"), "Renamed"), Artist(ArtistId("sync only"), "x")))
        assertEquals(listOf("Renamed", "b", "c"), lists.artists(artistList, 0, 10).items.map { it.name })

        // The server's complete list, so an artist missing from it is gone everywhere.
        assertTrue(lists.finishRefresh(artistList, setOf("b", "c"), LibraryListState(2, 5_000, null)))
        assertEquals(LibraryListPage(2, 0, listOf("b", "c").map { Artist(ArtistId(it), it) }), lists.artists(artistList, 0, 10))
        assertEquals(listOf("b", "c"), savedArtists())
    }

    /** Search, detail pages, mixes and Home read every saved row, whether it is in the list or not. */
    @Test fun whatLeavesAListIsFoundNowhereAnyMore() = runBlocking {
        catalog.libraryIndex.upsertLibraryAlbums(home, listOf(album("page only")))
        lists.beginRefresh(albumList)
        lists.saveAlbums(albumList, listOf(album("a").copy(releaseYear = 1999), album("b"), album("c")))
        lists.beginRefresh(artistList)
        lists.saveArtists(artistList, listOf("a", "b").map { Artist(ArtistId(it), it) })
        lists.beginRefresh(albumsOfWork)
        lists.saveAlbums(albumsOfWork, listOf(album("a")))
        assertEquals(listOf("a", "b", "c", "page only"), savedAlbums(), "Nothing goes before the end")

        // The server's complete list, so also an album that only a library sync or its page saved is gone.
        assertTrue(lists.finishRefresh(albumList, setOf("b", "c"), LibraryListState(2, 5_000, null)))
        assertEquals(listOf("b", "c"), savedAlbums())
        assertEquals(emptyList(), catalog.libraryIndex.libraryAlbumYears(home))
        assertEquals(2L, catalog.libraryIndex.libraryIndexStats(home).albumCount)
        assertEquals(listOf("a", "b"), savedArtists())
        assertEquals(listOf("a"), savedAlbums(work))
    }

    /** An artist page and a smart playlist preview save tracks whose albums are not saved. */
    @Test fun aTrackWithoutItsAlbumIsAnAppearanceUntilTheAlbumListIsWhole() = runBlocking {
        selectFolders()
        catalog.libraryIndex.upsertLibraryTracks(home, listOf(guestTrack))
        assertEquals(listOf("track"), guestAppearances().tracks.map { it.id.value }, "No list")

        lists.beginRefresh(artistList)
        assertTrue(lists.finishRefresh(artistList, emptySet(), LibraryListState(0, 5_000, null)))
        saveWholeList(listOf(album("b")))
        assertEquals(listOf("track"), guestAppearances().tracks.map { it.id.value }, "The album may still come")

        assertTrue(lists.finishRefresh(albumList, setOf("b"), LibraryListState(1, 5_000, null)))
        assertEquals(emptyList(), guestAppearances().tracks, "The server does not have the album")

        selectFolders("2")
        assertEquals(listOf("track"), guestAppearances().tracks.map { it.id.value }, "No list of these folders")
    }

    /** Whichever list is open: the page of the other one may not be opened for a long time. */
    @Test fun otherFoldersEmptyBothLists() = runBlocking {
        LibraryListKind.entries.forEach { open ->
            selectFolders()
            saveWholeList(listOf(album("a").copy(releaseYear = 1999)))
            lists.beginRefresh(artistList)
            lists.saveArtists(artistList, listOf(Artist(ArtistId("guest"), "Guest")))
            catalog.libraryIndex.upsertLibraryAlbums(home, listOf(album("page only")))
            catalog.libraryIndex.upsertLibraryTracks(home, listOf(guestTrack))
            catalog.favorites.setFavorite(home, FavoriteKind.Album, "a", HeartDate)
            lists.beginRefresh(albumsOfWork)
            lists.saveAlbums(albumsOfWork, listOf(album("a")))
            assertEquals(listOf("a"), guestAppearances().albums.map { it.id.value })

            selectFolders("2")
            lists.beginRefresh(albumsOfOtherFolders.copy(kind = open))

            assertEquals(emptyList(), savedAlbums(), "$open")
            assertEquals(emptyList(), savedArtists(), "$open")
            assertEquals(emptyList(), catalog.libraryIndex.libraryAlbumYears(home), "$open")
            assertEquals(emptyList(), guestAppearances().albums, "$open")
            assertEquals(mapOf("a" to HeartDate), driver.savedHearts(home, FavoriteKind.Album), "$open")
            assertEquals(listOf("a"), savedAlbums(work), "$open")
        }
    }

    @Test fun savingAServerWithTheSameFoldersEmptiesNothing() = listOf(listOf("1", "2"), listOf("2", "1")).forEach { again -> runBlocking {
        selectFolders("1", "2")
        val scope = lists.selectedScope(home, LibraryListKind.Albums)!!
        lists.beginRefresh(scope)
        lists.saveAlbums(scope, listOf(album("a")))
        catalog.libraryIndex.upsertLibraryAlbums(home, listOf(album("page only")))
        lists.finishRefresh(scope, setOf("a"), LibraryListState(1, 5_000, "scan"))

        selectFolders(*again.toTypedArray())

        assertEquals(scope, lists.selectedScope(home, LibraryListKind.Albums), "$again")
        assertEquals(LibraryListState(1, 5_000, "scan"), lists.state(scope), "$again")
        assertEquals(listOf("a"), savedAlbums(), "$again")
    } }

    /** Another device can have them in another order, while the namespace is the one saved here. */
    @Test fun importingSettingsWithTheSameFoldersEmptiesNothing() = runBlocking {
        selectFolders("2", "1")
        val albums = lists.selectedScope(home, LibraryListKind.Albums)!!
        val artists = albums.copy(kind = LibraryListKind.Artists)
        lists.beginRefresh(albums)
        lists.saveAlbums(albums, listOf(album("a")))
        lists.finishRefresh(albums, setOf("a"), LibraryListState(1, 5_000, "scan"))
        lists.beginRefresh(artists)
        lists.saveArtists(artists, listOf(Artist(ArtistId("b"), "b")))
        lists.finishRefresh(artists, setOf("b"), LibraryListState(1, 6_000, "scan"))
        fun saved() = catalog.mediaSources.mediaSource(home)!!
        fun import(vararg folders: String) = importSettingsSyncServerProfiles(
            listOf(saved().toSettingsSyncServerProfile().copy(displayName = "Renamed", selectedMusicFolderIds = folders.toList())), catalog.mediaSources,
        )
        suspend fun assertKept(step: String) {
            assertEquals(albums, lists.selectedScope(home, LibraryListKind.Albums), step)
            assertEquals(LibraryListState(1, 5_000, "scan"), lists.state(albums), step)
            assertEquals(listOf("a"), lists.albums(albums, LibraryAlbumSortOrder.Title, 0, 10).items.map { it.id.value }, step)
            assertEquals(LibraryListState(1, 6_000, "scan"), lists.state(artists), step)
            assertEquals(listOf("b"), lists.artists(artists, 0, 10).items.map { it.id.value }, step)
        }

        import("1", "2")
        assertKept("other order")
        assertEquals("Renamed", saved().displayName)
        assertEquals("home:folders=2,1" to listOf("2", "1"), saved().cacheNamespace to saved().selectedMusicFolderIds)

        selectFolders(*saved().selectedMusicFolderIds.toTypedArray())
        assertKept("connected again")

        // Other folders are another connection, as before.
        import("3")
        assertKept("other folders")
        assertEquals(setOf(emptyList(), listOf("2", "1"), listOf("3")), catalog.mediaSources.mediaSources().map { it.selectedMusicFolderIds }.toSet())
    }

    @Test fun aConnectionIsSavedOnTheStorageThreadAndEmptiesTheListsOfOtherFolders() = holdingStorage { storage ->
        val app = catalogOn(storage)
        // Clearing the answers comes first, so it would hide where the server is saved.
        for (clearsAnswers in listOf(false, true)) {
            selectFolders()
            saveBothLists()
            driver.statements.clear()

            val connecting = async(start = CoroutineStart.UNDISPATCHED) { app.connect("2", clearsAnswers) }
            assertEquals(emptyList(), driver.statements, "The caller's thread")
            assertFalse(connecting.isCompleted)

            storage.runUntilEnd(connecting)
            assertEquals(home, connecting.await().sourceId)
            assertTrue(driver.writes().isNotEmpty())
            assertEquals(albumsOfOtherFolders, lists.selectedScope(home, LibraryListKind.Albums))
            assertEquals(emptyList<String>() to emptyList(), savedAlbums() to savedArtists())
            assertShowsNothing(albumsOfOtherFolders)
        }
    }

    @Test fun aCancelledConnectionIsSavedWithItsEmptyListsOrNotAtAll() = holdingStorage { storage ->
        saveBothLists()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { catalogOn(storage).connect("2") }
        waiting.cancel()
        storage.runUntilEnd(waiting)
        assertEquals(albumList, lists.selectedScope(home, LibraryListKind.Albums))
        assertEquals(listOf("a") to listOf("b"), savedAlbums() to savedArtists())

        lateinit var saving: Deferred<*>
        // The store asks for the time inside the transaction.
        val app = catalogOn(storage) { saving.cancel(); now }
        saving = async(start = CoroutineStart.UNDISPATCHED) { app.connect("2") }
        storage.runUntilEnd(saving)
        assertTrue(saving.isCancelled)
        assertEquals(albumsOfOtherFolders, lists.selectedScope(home, LibraryListKind.Albums))
        assertEquals(emptyList<String>() to emptyList(), savedAlbums() to savedArtists())
    }

    @Test fun savingAndDeletingAServerHappenInTheOrderTheyWereAskedFor() = holdingStorage { storage ->
        for (deletesFirst in listOf(false, true)) {
            val id = saveServer("other")
            val app = catalogOn(storage)
            val saves = mutableListOf<Boolean>()
            suspend fun save() {
                saves += runCatching {
                    app.mediaSources.saveProviderMediaSource(connectionTo("other"), "other", "navidrome", id)
                }.isSuccess
            }
            val steps = listOf<suspend () -> Any>({ save() }, { save() }, { app.serverData.deleteServer(id) })
                .let { if (deletesFirst) it.reversed() else it }
                .map { step -> async(start = CoroutineStart.UNDISPATCHED) { step() } }
            assertEquals(emptyList(), saves, "They wait for the storage")
            steps.forEach { storage.runUntilEnd(it) }

            assertEquals(List(2) { !deletesFirst }, saves)
            assertNull(catalog.mediaSources.mediaSource(id), "deletes first: $deletesFirst")
        }
    }

    /** Before the first page has arrived, or after it. */
    @Test fun aRefreshThatIsRunningWhenTheFoldersChangeWritesNothingMore() = listOf(0, 200).forEach { changedAt ->
        runBlocking {
            selectFolders()
            val server = AlbumServer(Albums) { offset -> if (offset == changedAt) selectFolders("2") }

            assertNull(LibraryListRefresher(lists, catalog.favorites) { now }.refresh(albumList, server, { true }, {}) {}, "$changedAt")

            assertEquals(emptyList(), savedAlbums(), "$changedAt")
            assertNull(lists.state(albumList), "$changedAt")
            assertNull(lists.state(albumsOfOtherFolders), "$changedAt")
        }
    }

    private fun savedAlbums(server: String = home) = catalog.libraryIndex.searchLibrary(server, "", 100, 0).albums.map { it.id.value }
    private fun savedArtists() = catalog.libraryIndex.searchLibrary(home, "", 100, 0).artists.map { it.id.value }

    @Test fun onlyAFinishedRefreshTakesItemsOut() = runBlocking {
        lists.beginRefresh(albumList)
        lists.saveAlbums(albumList, Albums)
        lists.finishRefresh(albumList, Albums.map { it.id.value }.toSet(), LibraryListState(Albums.size, 5_000, "scan"))
        assertEquals(LibraryListState(Albums.size, 5_000, "scan"), lists.state(albumList))
        val (kept, gone) = Albums.partition { it.id.value.hashCode() % 3 != 0 }

        lists.beginRefresh(albumList)
        lists.saveAlbums(albumList, kept)
        assertEquals(LibraryListState(Albums.size, 5_000, "scan"), lists.state(albumList))

        // The total is that of the rows, also when the caller counted wrong.
        assertTrue(lists.finishRefresh(albumList, kept.map { it.id.value }.toSet(), LibraryListState(1, 6_000, null)))
        assertEquals(LibraryListState(kept.size, 6_000, null), lists.state(albumList))
        assertEquals(LibraryListPage(kept.size, 0, inOrder(kept)), lists.albums(albumList, LibraryAlbumSortOrder.Title, 0, 2_000))
        assertNull(lists.positionOf(albumList, LibraryAlbumSortOrder.Title, gone.first().id.value))
        // It is new when it comes back.
        assertEquals(setOf(gone.first().id.value), lists.saveAlbums(albumList, listOf(gone.first(), kept.first())))

        lists.beginRefresh(artistList)
        lists.saveArtists(artistList, listOf("a", "b").map { Artist(ArtistId(it), it) })
        lists.finishRefresh(artistList, setOf("b"), LibraryListState(1, 7_000, "scan"))
        assertEquals(listOf("b"), lists.artists(artistList, 0, 10).items.map { it.id.value })
        assertEquals(LibraryListState(1, 7_000, "scan"), lists.state(artistList))
    }

    @Test fun whatIsNewInAWholeListShowsOnlyWhenTheRefreshHasFinished() = runBlocking {
        suspend fun save(scope: LibraryListScope, vararg names: Pair<String, String>) =
            if (scope.kind == LibraryListKind.Albums) lists.saveAlbums(scope, names.map { (id, name) -> album(id, name) })
            else lists.saveArtists(scope, names.map { (id, name) -> Artist(ArtistId(id), name) })
        suspend fun find(scope: LibraryListScope, text: String) =
            if (scope.kind == LibraryListKind.Albums) lists.albumsWithText(scope, LibraryAlbumSortOrder.Title, text, 10).map { it.id.value }
            else lists.artistsWithText(scope, text, 10).map { it.id.value }
        suspend fun shown(scope: LibraryListScope): Pair<Int, List<String>> =
            if (scope.kind == LibraryListKind.Albums) lists.albums(scope, LibraryAlbumSortOrder.Title, 0, 10).let { page -> page.total to page.items.map { it.title } }
            else lists.artists(scope, 0, 10).let { page -> page.total to page.items.map { it.name } }

        listOf(albumList, artistList).forEach { scope ->
            val kind = scope.kind.name
            lists.beginRefresh(scope)
            assertEquals(setOf("a", "b"), save(scope, "a" to "Alpha", "b" to "Bravo"), kind)
            assertEquals(2 to listOf("Alpha", "Bravo"), shown(scope), "$kind: a list that was never whole shows what has arrived")
            assertTrue(lists.finishRefresh(scope, setOf("a", "b"), LibraryListState(2, 5_000, "scan")), kind)
            catalog.libraryIndex.upsertLibraryAlbums(home, listOf(album("page", "Page only")))
            catalog.libraryIndex.upsertLibraryArtists(home, listOf(Artist(ArtistId("page"), "Page only")))

            // A refresh that stops here. What is in the list has the newer data already.
            lists.beginRefresh(scope)
            assertEquals(setOf("new", "page", "lost"), save(scope, "new" to "1 new", "page" to "2 page", "lost" to "Lost", "b" to "Beta"), kind)
            assertEquals(2 to listOf("Alpha", "Beta"), shown(scope), kind)
            assertEquals(LibraryListState(2, 5_000, "scan"), lists.state(scope), kind)
            assertEquals(0, lists.positionOfLetter(scope, 'A'), kind)
            assertEquals(1, lists.positionOfLetter(scope, 'B'), kind)
            assertEquals(-1, lists.positionOfLetter(scope, 'L'), kind)
            LibraryAlbumSortOrder.entries.forEach { order ->
                assertNull(lists.positionOf(scope, order, "new"), kind)
                assertEquals(listOf("b"), lists.inListOrder(scope, order, setOf("new", "page", "b")), kind)
            }
            assertEquals(emptyList(), find(scope, "new"), kind)

            // The next one gets them as new again, without writing them again, and does not see the last one.
            val before = changedRows()
            lists.beginRefresh(scope)
            assertEquals(setOf("new", "page"), save(scope, "new" to "1 new", "page" to "2 page", "b" to "Beta"), kind)
            assertEquals(0L, changedRows() - before, kind)
            assertTrue(lists.finishRefresh(scope, setOf("new", "page", "b"), LibraryListState(3, 6_000, null)), kind)
            assertEquals(3 to listOf("1 new", "2 page", "Beta"), shown(scope), kind)
            assertEquals(LibraryListState(3, 6_000, null), lists.state(scope), kind)
            assertEquals(2, lists.positionOfLetter(scope, 'B'), kind)
            assertEquals(listOf("new"), find(scope, "new"), kind)
            assertEquals(listOf("b", "new", "page"), (if (scope == albumList) savedAlbums() else savedArtists()).sorted(), kind)
            assertEquals(emptySet(), save(scope, "new" to "1 new"), kind)
        }
    }

    @Test fun anAlbumPageKeepsWhatAnArrivingAlbumHas() = runBlocking {
        lists.beginRefresh(albumList)
        lists.finishRefresh(albumList, emptySet(), LibraryListState(0, 5_000, null))
        val whole = album("a").copy(coverArtId = "cover", releaseYear = 2001, originalReleaseYear = 2000, playCount = 3)
        lists.saveAlbums(albumList, listOf(whole))

        catalog.libraryIndex.upsertLibraryAlbums(home, listOf(album("a")))

        assertEquals(0, lists.albums(albumList, LibraryAlbumSortOrder.Title, 0, 10).total)
        assertTrue(lists.finishRefresh(albumList, setOf("a"), LibraryListState(1, 6_000, null)))
        assertEquals(listOf(whole), lists.albums(albumList, LibraryAlbumSortOrder.Title, 0, 10).items)
    }

    @Test fun theSelectedScopeIsThatOfTheSavedFolders() = runBlocking {
        assertEquals(LibraryListScope(home, LibraryListKind.Artists, libraryCatalogKey("navidrome", "home", emptyList())),
            lists.selectedScope(home, LibraryListKind.Artists))
        driver.execute(null, "UPDATE media_source SET selected_music_folder_ids_json = '[\"2\",\"1\"]' WHERE id = '$home'", 0).value
        assertEquals(libraryCatalogKey("navidrome", "home", listOf("1", "2")), lists.selectedScope(home, LibraryListKind.Albums)?.catalogKey)
        assertNull(lists.selectedScope("deleted", LibraryListKind.Albums))
    }

    @Test fun aRefreshStartsFromTheStateOfItsOwnFolders() = runBlocking {
        assertEquals(LibraryListState(0, null, null), lists.beginRefresh(albumList))
        lists.saveAlbums(albumList, listOf(album("a")))
        lists.finishRefresh(albumList, setOf("a"), LibraryListState(1, 5_000, "scan"))
        assertEquals(LibraryListState(1, 5_000, "scan"), lists.beginRefresh(albumList))
        selectFolders("2")
        assertNull(lists.beginRefresh(albumList), "Its folders are not selected any more")
        assertEquals(LibraryListState(0, null, null), lists.beginRefresh(albumsOfOtherFolders))
    }

    @Test fun aRefreshOfAnUnchangedListWritesNoItem() = runBlocking {
        val albums = Albums.mapIndexed { index, album -> if (index % 7 == 0) album.copy(favoritedAtIso8601 = HeartDate) else album }
        val hearts = albums.filter { it.favoritedAtIso8601 != null }.map { it.id.value }.toSet()
        val server = AlbumServer(albums)
        val refresher = LibraryListRefresher(lists, catalog.favorites) { now }
        val changed = mutableSetOf<String>()
        val first = refresher.refresh(albumList, server, { true }, { changed += it.of(FavoriteKind.Album).keys }) {}
        assertEquals(LibraryListRefreshResult(Albums.size, emptySet()), first)
        assertEquals(hearts, changed)
        now += 1_000

        driver.statements.clear()
        assertEquals(LibraryListRefreshResult(Albums.size, emptySet()), refresher.refresh(albumList, server, { true }, {}) {})

        assertEquals(setOf(TakeWriteLock, "UPDATE library_catalog_state SET"), driver.writes().toSet())
        assertEquals(LibraryListState(Albums.size, now, null), lists.state(albumList))
    }

    /** A provider may answer later pages from what it read for the first one. */
    @Test fun aHeartChangedBetweenTwoPagesStays() = runBlocking {
        val gone = Albums[401].id.value
        val new = Albums[402].id.value
        val server = AlbumServer(Albums.take(450).map { if (it.id.value == gone) it.copy(favoritedAtIso8601 = HeartDate) else it })

        LibraryListRefresher(lists, catalog.favorites) { now }.refresh(albumList, server, { true }, {}) { seen ->
            now += 1_000
            if (seen == 200) {
                catalog.favorites.setFavorite(home, FavoriteKind.Album, gone, null)
                catalog.favorites.setFavorite(home, FavoriteKind.Album, new, HeartDate)
            }
            now += 1_000
        }

        assertEquals(mapOf(new to HeartDate), driver.savedHearts(home, FavoriteKind.Album))
    }

    /** The user went to other folders and back while the first refresh was running. */
    @Test fun aRefreshWhoseListWasBegunAgainDoesNotFinishIt() = runBlocking {
        lists.beginRefresh(albumList)
        lists.saveAlbums(albumList, listOf(album("a")))
        selectFolders("2")
        selectFolders()
        lists.beginRefresh(albumList)
        lists.saveAlbums(albumList, listOf(album("b")))
        // The first refresh goes on.
        lists.saveAlbums(albumList, listOf(album("c")))

        val before = changedRows()
        assertFalse(lists.finishRefresh(albumList, setOf("a", "c"), LibraryListState(2, 5_000, "scan")))
        assertEquals(0L, changedRows() - before)
        assertEquals(LibraryListState(2, null, null), lists.state(albumList))
        assertEquals(listOf("b", "c"), titles())

        // The second one brings everything.
        lists.saveAlbums(albumList, listOf(album("a"), album("c")))
        assertTrue(lists.finishRefresh(albumList, setOf("a", "b", "c"), LibraryListState(3, 6_000, "scan")))
        assertEquals(LibraryListState(3, 6_000, "scan"), lists.state(albumList))
    }

    /** Otherwise a refresh of other folders could change the list between the statements. */
    @Test fun theListOrderIsReadInOneTransaction() = runBlocking {
        saveWholeList(Albums)
        val transactions = mutableListOf<Any?>()
        driver.beforeStatement = { transactions += driver.currentTransaction() }

        lists.inListOrder(albumList, LibraryAlbumSortOrder.Title, Albums.map { it.id.value }.toSet())

        // The scope, and seven chunks of IDs.
        assertEquals(8, transactions.size)
        assertEquals(1, transactions.toSet().size)
        assertNotNull(transactions.first())
        driver.beforeStatement = {}
    }

    @Test fun anotherScopeShowsNothingOld() = runBlocking {
        val other = albumsOfOtherFolders
        lists.beginRefresh(artistList)
        lists.saveArtists(artistList, listOf(Artist(ArtistId("a"), "a")))
        lists.beginRefresh(albumsOfWork)
        lists.saveAlbums(albumsOfWork, listOf(album("a")))
        assertNull(lists.state(albumList))
        saveWholeList(listOf(album("a"), album("b")))

        assertShowsNothing(other)
        selectFolders("2")
        lists.beginRefresh(other)
        assertEquals(LibraryListState(0, null, null), lists.state(other))
        assertEquals(LibraryListPage(0, 0, emptyList()), lists.albums(other, LibraryAlbumSortOrder.Title, 0, 10))
        assertShowsNothing(albumList)

        // The refresh of the old folders is still running.
        assertEquals(emptySet(), lists.saveAlbums(albumList, listOf(album("a"), album("late"))))
        assertFalse(lists.finishRefresh(albumList, setOf("a"), LibraryListState(1, 9_000, "scan")))
        assertEquals(LibraryListState(0, null, null), lists.state(other))

        assertEquals(setOf("b"), lists.saveAlbums(other, listOf(album("b"))))
        assertEquals(listOf("b"), lists.albums(other, LibraryAlbumSortOrder.Title, 0, 10).items.map { it.id.value })
        // The other server has its own.
        assertEquals(1, lists.albums(albumsOfWork, LibraryAlbumSortOrder.Title, 0, 10).total)
    }

    @Test fun clearingTheLibraryClearsTheListsButNotTheHearts() = runBlocking {
        fun states() = driver.queryRows("SELECT source_id, kind FROM library_catalog_state ORDER BY kind, source_id", columns = 2)
        suspend fun fill() = listOf(albumList, albumsOfWork).forEach { albums ->
            lists.beginRefresh(albums.copy(kind = LibraryListKind.Artists))
            lists.beginRefresh(albums)
            lists.saveAlbums(albums, listOf(album("a")))
        }
        catalog.favorites.setFavorite(home, FavoriteKind.Album, "a", HeartDate)
        fill()

        catalog.libraryIndex.clearLibraryData(home)
        assertEquals(listOf<List<String?>>(listOf(work, "album"), listOf(work, "artist")), states())
        assertShowsNothing(albumList)
        assertEquals(1, lists.albums(albumsOfWork, LibraryAlbumSortOrder.Title, 0, 10).total)

        fill()
        catalog.libraryIndex.clearLibraryData(null)
        assertEquals(emptyList(), states())
        assertEquals(mapOf("a" to HeartDate), driver.savedHearts(home, FavoriteKind.Album))
    }

    @Test fun deletingAServerDeletesItsLists() = runBlocking {
        saveWholeList(listOf(album("a")))

        catalog.serverData.deleteServer(home)

        assertShowsNothing(albumList)
        // A refresh that is still running does no harm, and none begins.
        assertNull(lists.beginRefresh(albumList))
        assertEquals(emptySet(), lists.saveAlbums(albumList, listOf(album("b"))))
        assertFalse(lists.finishRefresh(albumList, setOf("b"), LibraryListState(1, 1, null)))
        assertShowsNothing(albumList)
    }

    @Test fun aPageIsOneStatementAndAChangeTakesTheWriteLockFirst() = runBlocking {
        suspend fun statementsOf(work: suspend () -> Unit): List<String> {
            driver.statements.clear()
            work()
            return driver.statements.toList()
        }
        saveWholeList(listOf(album("a")))
        lists.beginRefresh(artistList)

        // So the total and the rows belong together, also while a refresh is writing.
        LibraryAlbumSortOrder.entries.forEach { order ->
            assertEquals(1, statementsOf { lists.albums(albumList, order, 0, 100) }.size)
        }
        assertEquals(1, statementsOf { lists.artists(artistList, 0, 100) }.size)
        listOf<suspend () -> Unit>(
            { lists.beginRefresh(albumList) },
            { lists.saveAlbums(albumList, listOf(album("b"))) },
            { lists.saveArtists(artistList, listOf(Artist(ArtistId("a"), "a"))) },
            { lists.finishRefresh(artistList, setOf("a"), LibraryListState(1, 1, null)) },
        ).forEachIndexed { index, change ->
            assertEquals(TakeWriteLock, statementsOf(change).first().split(" ").take(3).joinToString(" "), "change $index")
        }
    }

    private suspend fun assertShowsNothing(scope: LibraryListScope) {
        assertNull(lists.state(scope))
        LibraryAlbumSortOrder.entries.forEach { order ->
            assertEquals(LibraryListPage(0, 0, emptyList()), lists.albums(scope, order, 0, 10))
            assertNull(lists.positionOf(scope, order, "a"))
            assertEquals(emptyList(), lists.inListOrder(scope, order, setOf("a", "b")))
        }
        assertEquals(-1, lists.positionOfLetter(scope, '#'))
    }

    /** As the pages of a server bring it. */
    private suspend fun saveWholeList(albums: List<Album>): Set<String> {
        lists.beginRefresh(albumList)
        return albums.shuffled(Random(7)).chunked(200).flatMapTo(mutableSetOf()) { lists.saveAlbums(albumList, it) }
    }

    private suspend fun titles() = lists.albums(albumList, LibraryAlbumSortOrder.Title, 0, 100).items.map { it.title }

    private fun changedRows(): Long = driver.queryLong("SELECT total_changes()")

    private fun catalogOn(dispatcher: CoroutineDispatcher, time: () -> Long = { now }) = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(dispatcher), PassthroughStorageCredentialProtector,
        time, "test.db", cachedAudioFileExists = { true }, downloadedAudioFileExists = { true },
        deleteKnownAudioCacheFile = { true }, deleteKnownDownloadFile = { true }, audioFolderAvailable = { true },
    )

    /** One album and one artist, each in a whole list. */
    private suspend fun saveBothLists() {
        lists.finishRefresh(albumList, saveWholeList(listOf(album("a"))), LibraryListState(1, 1, null))
        lists.beginRefresh(artistList)
        lists.finishRefresh(artistList, lists.saveArtists(artistList, listOf(Artist(ArtistId("b"), "b"))), LibraryListState(1, 1, null))
    }

    private fun connectionTo(name: String, folders: List<String> = emptyList()) = ProviderMediaSourceConnection(
        displayName = name, baseUrl = "https://$name.example.test", username = "listener",
        token = "token", salt = "salt", selectedMusicFolderIds = folders,
    )

    /** Connects to the server home, as a password in its form does. */
    private suspend fun StorageCoreRepositoryCatalog.connect(folder: String, clearsAnswers: Boolean = false) = openProviderConnectionSession(
        ProviderConnectionLifecycleRequest(
            connection = connectionTo("home", listOf(folder)),
            prepareConnection = { it },
            preparedConnection = { it },
            provider = { object : MediaProvider by AlbumServer(emptyList()) {
                override val id = ProviderId("navidrome")
                override val cacheNamespace = "home:folders=$folder"
            } },
            mediaSourceConnection = { it },
            preferredSourceId = home,
            clearProviderData = clearsAnswers,
            pruneUnusedSourceScopesBeforeEpochMillis = 0,
        ),
        maintenance, mediaSources,
    )

    private fun saveServer(name: String, folders: List<String> = emptyList(), savedId: String? = null): String =
        catalog.mediaSources.upsertProviderMediaSource(
            connectionTo(name, folders),
            cacheNamespace = if (folders.isEmpty()) name else "$name:folders=${folders.joinToString(",")}",
            providerId = "navidrome", preferredSourceId = savedId,
        ).id

    /** As connecting with them does. */
    private fun guestAppearances() = catalog.libraryIndex.artistDiscographyAppearances(home, ArtistId("guest"), emptySet())

    private val guestTrack = Track(TrackId("track"), "Track", artistName = "Guest", artistCredits = listOf(ArtistCredit(ArtistId("guest"), "Guest")),
        albumTitle = "a", albumId = AlbumId("a"), durationSeconds = null, coverArtId = null, audioInfo = null, replayGain = null)

    private fun selectFolders(vararg folders: String) {
        saveServer("home", folders.toList(), home)
    }
}

/** A failed test releases the held work, as its scope would wait for that without end. */
private fun holdingStorage(test: suspend CoroutineScope.(HeldDispatcher) -> Unit) = runBlocking {
    val storage = HeldDispatcher()
    withTimeout(30_000) {
        try {
            test(storage)
        } finally {
            storage.release()
        }
    }
}

/** Runs nothing until it is told to, so a test sees what the caller's own thread has done. */
private class HeldDispatcher : CoroutineDispatcher() {
    private val held = ArrayDeque<Runnable>()
    private var isReleased = false

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (isReleased) block.run() else held += block
    }

    fun release() {
        isReleased = true
        while (held.isNotEmpty()) held.removeFirst().run()
    }

    suspend fun runUntilEnd(job: Job) {
        while (!job.isCompleted) {
            held.removeFirstOrNull()?.run()
            yield()
        }
    }
}

internal class AlbumServer(private val albums: List<Album>, private val beforePage: (offset: Int) -> Unit = {}) : MediaProvider {
    override val id = ProviderId("test")
    override val displayName = "Test"
    override val capabilities = ProviderCapabilities(false, false, false, false, false)
    override suspend fun albums(limit: Int, offset: Int): List<Album> {
        beforePage(offset)
        return albums.drop(offset).take(limit)
    }
    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<Album>()
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("Unused")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("Unused")
    override suspend fun artists(limit: Int) = emptyList<Artist>()
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun search(query: String, limit: Int) = MediaSearchResults()
    override suspend fun streamUrl(request: StreamRequest) = ""
    override fun coverArtUrl(coverArtId: String) = ""
}

private const val HeartDate = "2026-01-01T00:00:00Z"
private val Letters = listOf('#') + ('A'..'Z')

private fun letterPositions(titles: List<String>) = Letters.map { libraryLetterJumpIndex(titles, it) }

private fun album(id: String, title: String = id) = Album(AlbumId(id), title, "Artist", null, null)

private val Albums = List(1_205) { index ->
    val random = Random(index)
    val starts = listOf("The ", "", " ", "É", "¡", "7 ", "Кино ", "東京 ", "🎵 ") + (('a'..'z') + ('A'..'Z')).map { it.toString() }
    fun <T> some(value: T): T? = value.takeIf { random.nextInt(4) > 0 }
    Album(
        id = AlbumId("album-$index"),
        // Few enough that titles, artists and dates repeat.
        title = starts[random.nextInt(starts.size)] + "title " + random.nextInt(4),
        artistName = listOf("Björk", "bjork", "Кино", "The Who", "").random(random),
        coverArtId = some("cover-$index"),
        recentlyAddedAtIso8601 = some("2026-0${random.nextInt(1, 10)}-01T00:00:00Z") ?: "no date".takeIf { random.nextBoolean() },
        releaseYear = some(1950 + random.nextInt(70)),
        originalReleaseYear = some(1950 + random.nextInt(70)),
        releaseTypes = some(listOf("Album", "Live \"quoted\"")).orEmpty(),
        explicitStatus = AlbumExplicitStatus.entries.random(random),
        artistCredits = some(listOf(ArtistCredit(ArtistId("a$index"), "One"), ArtistCredit(null, "Две"))).orEmpty(),
        playCount = some(random.nextInt(100)),
        lastPlayedAtIso8601 = some("2026-11-02T10:00:00Z"),
    )
}
