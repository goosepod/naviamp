package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.provider.MediaPage
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.ui.NaviampLibraryAddedItems
import app.naviamp.ui.NaviampLibraryStatus
import app.naviamp.ui.NaviampLibraryView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreSavedLibraryListTest {
    private class Server(private val base: MediaProvider = CatalogTestProvider()) : MediaProvider by base {
        /** Each inner list is one page. */
        var albumPages = listOf(emptyList<Album>())
        var artists = emptyList<Artist>()
        var folders = emptyList<String>()
        var beforePage: suspend (page: Int) -> Unit = {}
        var requests = 0
        override val selectedMusicFolderIds get() = folders
        override suspend fun libraryTracksPage(request: MediaPageRequest) =
            MediaPage(emptyList<app.naviamp.domain.Track>(), request.offset, request.limit, false)

        override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> {
            requests++
            val page = request.continuationToken?.toInt() ?: 0
            beforePage(page)
            return MediaPage(albumPages[page], request.offset, request.limit, page < albumPages.lastIndex,
                nextContinuationToken = "${page + 1}")
        }

        override suspend fun artistsPage(request: MediaPageRequest): MediaPage<Artist> {
            requests++
            beforePage(0)
            return MediaPage(artists, request.offset, request.limit, false)
        }
    }

    private class Page(var provider: MediaProvider?) {
        val saved = FakeSavedLibrary()
        val store = NaviampCoreStateStore().apply { useSource("source") }
        val registry = NaviampCoreMediaRegistry()
        val controller = NaviampCoreCatalogController(store, { provider }, libraryIndex = CatalogIndexRepository(),
            libraryLists = saved.refresher, mediaRegistry = registry)
        val library get() = store.state.value.shell.library
        val albums get() = library.albums
        val titles get() = albums.items.map { it.title }

        suspend fun send(command: NaviampCoreCommand) {
            if (controller.dispatch(command) == NaviampCoreImmediateCommandResult.Deferred) controller.execute(command)
        }

        suspend fun open(view: NaviampLibraryView = NaviampLibraryView.Albums) = send(NaviampCoreCommand.Library.ChangeView(view))
        suspend fun show(first: Int, last: Int = first + 9) =
            send(NaviampCoreCommand.Library.ShowRange(NaviampLibraryView.Albums, first, last))
    }

    private fun titles(count: Int) = List(count) { "Album " + it.toString().padStart(5, '0') }

    private suspend fun pageWith(titles: List<String>, server: Server = Server()): Page {
        server.albumPages = listOf(titles.map { testAlbum(it) })
        return Page(server).also { it.saved.saveAlbums("source", server, titles.map { title -> testAlbum(title) }) }
    }

    @Test
    fun openingALongListReadsOnePageAndKeepsFewItems() = runTest {
        val server = Server()
        val page = pageWith(titles(15_000), server)

        page.open()

        assertEquals(1, page.saved.reads.size)
        assertEquals(15_000, page.albums.itemsTotal)
        assertEquals("Album 00000", page.albums.itemAt(0)?.title)
        assertNull(page.albums.itemAt(7_000))
        assertFalse(page.albums.opening)
        assertEquals(0, server.requests, "It was refreshed just now")

        for (first in 0..14_990 step 1_499) {
            page.show(first)
            for (index in first..first + 9) assertEquals("Album " + index.toString().padStart(5, '0'), page.albums.itemAt(index)?.title)
            assertTrue(page.albums.items.size <= 500 && page.registry.savedAlbums.size <= 500)
        }
    }

    @Test
    fun aFastDragLoadsOnlyWhereItStops() = runTest {
        val page = pageWith(titles(15_000))
        page.open()
        page.saved.reads.clear()
        val gate = CompletableDeferred<Unit>()
        page.saved.beforeRead = { gate.await() }

        val drags = (1_000..14_000 step 1_000).map { launch { page.show(it) }.also { runCurrent() } }
        gate.complete(Unit)
        drags.forEach { it.join() }

        assertEquals(2, page.saved.reads.size, "Where it was first and where it stopped")
        assertNotNull(page.albums.itemAt(14_000))
        assertNotNull(page.albums.itemAt(14_009))
    }

    @Test
    fun withoutAConnectionTheSavedListShows() = runTest {
        val page = pageWith(listOf("Alpha", "Bravo"))
        page.provider = null

        page.open()

        assertEquals(listOf("Alpha", "Bravo"), page.titles)
        assertNull(page.albums.syncStatus.message)
        page.send(NaviampCoreCommand.Library.Refresh)
        assertEquals(listOf("Alpha", "Bravo"), page.titles)
        assertEquals(NaviampLibraryStatus.Disconnected, page.albums.syncStatus.message)
        assertEquals(1L, page.albums.refreshGeneration)
    }

    @Test
    fun aFailedRefreshKeepsTheListAndItStaysDue() = runTest {
        val server = Server()
        val page = pageWith(listOf("Alpha"), server)
        page.open()
        server.beforePage = { error("offline") }

        page.send(NaviampCoreCommand.Library.Refresh)

        assertEquals(listOf("Alpha"), page.titles)
        assertTrue(page.albums.syncStatus.albumIndexFailed)
        assertFalse(page.albums.syncStatus.isSyncing)
        page.saved.now += Day
        server.beforePage = {}
        page.open()
        assertEquals(2, server.requests)
        assertFalse(page.albums.syncStatus.albumIndexFailed)
    }

    @Test
    fun theFirstLoadShowsRowsAsPagesArriveAndGoesOnAfterAStop() = runTest {
        val server = Server()
        server.albumPages = listOf(listOf(testAlbum("Bravo")), listOf(testAlbum("Alpha")))
        val page = Page(server)
        val gate = CompletableDeferred<Unit>()
        server.beforePage = { if (it > 0) gate.await() }

        val loading = launch { page.open() }
        runCurrent()
        assertEquals(listOf("Bravo"), page.titles)
        assertTrue(page.albums.syncStatus.isSyncing)
        assertEquals(1, page.albums.syncStatus.albumIndexCount)
        loading.cancel()
        loading.join()

        // The app starts again.
        gate.complete(Unit)
        val restarted = NaviampCoreCatalogController(page.store, { server }, libraryLists = page.saved.refresher)
        restarted.refreshAfterConnection()
        assertEquals(listOf("Alpha", "Bravo"), page.titles)
        assertFalse(page.albums.syncStatus.isSyncing)
        assertNull(page.albums.addedItems)
    }

    @Test
    fun rowsThatComeOrGoAboveKeepTheSameFirstVisibleItem() = runTest {
        val server = Server()
        val page = pageWith(titles(3_000), server)
        page.open()
        page.show(2_000)
        val top = page.albums.itemAt(2_000)?.id

        server.albumPages = listOf(List(300) { testAlbum("Aardvark $it") } + titles(3_000).map { testAlbum(it) })
        page.saved.now += Day
        page.open()
        assertEquals(top, page.albums.itemAt(2_300)?.id)

        page.show(2_300)
        server.albumPages = listOf(titles(3_000).drop(1_000).map { testAlbum(it) })
        page.saved.now += Day
        page.open()
        assertEquals(top, page.albums.itemAt(1_000)?.id)
        assertEquals(2_000, page.albums.itemsTotal)
    }

    @Test
    fun anotherOrderStartsAtItsFirstRow() = runTest {
        val albums = titles(1_000).mapIndexed { index, title ->
            testAlbum(title, "2026-01-01T00:${(index / 60).toString().padStart(2, '0')}:${(index % 60).toString().padStart(2, '0')}Z")
        }
        val page = pageWith(emptyList())
        page.saved.saveAlbums("source", page.provider!!, albums)
        page.open()
        page.show(700)
        val generation = page.albums.refreshGeneration

        page.send(NaviampCoreCommand.Library.ChangeAlbumSortOrder(LibraryAlbumSortOrder.RecentlyAdded))

        assertEquals(LibraryAlbumSortOrder.RecentlyAdded, page.albums.albumSortOrder)
        assertEquals("Album 00999", page.albums.itemAt(0)?.title)
        assertTrue(page.albums.refreshGeneration > generation, "The page goes to the first row")
        page.send(NaviampCoreCommand.Library.JumpToLetter('A'))
        assertNull(page.library.jumpRequest)
    }

    @Test
    fun lettersLandOnTheFirstItemWithThatLetterOrALaterOne() = runTest {
        val page = pageWith(listOf("25", "50 Words") + List(600) { "Beta $it" } + List(600) { "Golf $it" } + "Mike")
        page.open()

        for ((letter, title) in listOf('B' to "Beta 0", 'C' to "Golf 0", 'g' to "Golf 0", 'H' to "Mike", '#' to "25")) {
            page.send(NaviampCoreCommand.Library.JumpToLetter(letter))
            val jump = assertNotNull(page.library.jumpRequest)
            assertEquals(letter.uppercaseChar(), jump.letter)
            assertEquals(title, page.albums.itemAt(jump.index)?.title)
        }
        val last = page.library.jumpRequest
        page.send(NaviampCoreCommand.Library.JumpToLetter('Z'))
        assertEquals(last, page.library.jumpRequest)
    }

    @Test
    fun aLetterDuringTheFirstLoadWaitsForTheEnd() = runTest {
        val server = Server()
        server.albumPages = listOf(listOf(testAlbum("Mike")), listOf(testAlbum("Golf"), testAlbum("Zulu")))
        val page = Page(server)
        val gate = CompletableDeferred<Unit>()
        server.beforePage = { if (it > 0) gate.await() }
        val loading = launch { page.open() }
        runCurrent()

        page.send(NaviampCoreCommand.Library.JumpToLetter('G'))
        assertEquals('G', page.albums.pendingJump)
        assertNull(page.library.jumpRequest)
        gate.complete(Unit)
        loading.join()

        assertEquals("Golf", page.albums.itemAt(assertNotNull(page.library.jumpRequest).index)?.title)
        assertNull(page.albums.pendingJump)
    }

    @Test
    fun addedItemsAreCountedAndFoundAlsoWhereNothingIsLoaded() = runTest {
        val server = Server()
        val page = pageWith(titles(3_000), server)
        page.open()
        server.albumPages = listOf((titles(3_000) + "Zulu" + "Album 02000 Live").map { testAlbum(it) })
        page.saved.now += Day

        page.open()

        assertEquals(NaviampLibraryAddedItems(listOf("album 02000 live", "zulu"), 2_001), page.albums.addedItems)
        assertEquals(1L, page.albums.addedItemsGeneration)
        assertEquals(0L, page.albums.refreshGeneration, "Nothing moves by itself")
        page.send(NaviampCoreCommand.Library.MarkAddedItemsSeen(NaviampLibraryView.Albums, setOf("album 02000 live")))
        assertEquals(NaviampLibraryAddedItems(listOf("zulu"), 3_001), page.albums.addedItems)
        page.send(NaviampCoreCommand.Library.AcknowledgeAddedItems(NaviampLibraryView.Albums, 1L))
        assertNull(page.albums.addedItems)
    }

    @Test
    fun openingAgainWithinTheHourAsksNothing() = runTest {
        val server = Server()
        val page = pageWith(titles(10), server)
        page.open()
        page.open(NaviampLibraryView.Songs)
        page.saved.now += Hour - 1
        page.open()
        assertEquals(0, server.requests)
        assertEquals(10, page.albums.itemsTotal)
    }

    @Test
    fun noRowOfAnotherServerOrFolderEverShows() = runTest {
        for (sameServer in listOf(true, false)) for (connects in listOf(true, false)) {
            val old = Server()
            val page = pageWith(listOf("Old"), old)
            page.open()
            val gate = CompletableDeferred<Unit>()
            old.beforePage = { gate.await() }
            val refresh = launch { page.send(NaviampCoreCommand.Library.Refresh) }
            val read = CompletableDeferred<Unit>()
            page.saved.afterRead = { read.await() }
            val load = launch { page.show(50) }
            runCurrent()

            val new = Server().apply {
                folders = listOf("other")
                albumPages = listOf(listOf(testAlbum("New")))
            }
            page.provider = new
            if (!sameServer) page.store.useSource("second")
            page.saved.afterRead = {}
            val seen = mutableSetOf<String>()
            val watch = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
                page.store.state.collect { state -> seen += state.shell.library.albums.items.map { it.title } }
            }
            // What was on screen before the change.
            seen.clear()
            if (connects) page.controller.refreshAfterConnection() else page.open()
            gate.complete(Unit)
            read.complete(Unit)
            refresh.join()
            load.join()
            watch.cancel()

            assertEquals(setOf("New"), seen, "same server: $sameServer, connects: $connects")
            assertEquals(listOf("New"), page.titles)
            assertEquals(listOf("new"), page.registry.savedAlbums.map { it.id.value })
        }
    }

    @Test
    fun connectingAgainKeepsTheRowsOfTheSameServer() = runTest {
        val page = pageWith(titles(1_000))
        page.open()
        page.show(600)
        val seen = mutableSetOf<Int>()
        val watch = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            page.store.state.collect { seen += it.shell.library.albums.itemsTotal }
        }
        page.controller.refreshAfterConnection()
        watch.cancel()
        assertEquals(setOf(1_000), seen)
        assertNotNull(page.albums.itemAt(600))
    }

    @Test
    fun aHeartChangedWhileARefreshCarriesTheOldOneStays() = runTest {
        val server = Server()
        val page = pageWith(listOf("Alpha"), server)
        page.open()
        val gate = CompletableDeferred<Unit>()
        page.saved.afterRead = { gate.await() }
        val refresh = launch { page.send(NaviampCoreCommand.Library.Refresh) }
        runCurrent()

        // The rows were read before the change and arrive after it.
        page.saved.setFavorite("source", FavoriteKind.Album, "alpha", Now)
        page.registry.updateAlbum(testAlbum("Alpha").copy(favoritedAtIso8601 = Now))
        gate.complete(Unit)
        refresh.join()

        assertTrue(page.albums.items.single().favoriteActive)
        assertEquals(Now, page.registry.album("alpha")?.favoritedAtIso8601)
    }

    @Test
    fun anItemWhoseRowIsNotLoadedAnyMoreIsStillFound() = runTest {
        val page = pageWith(titles(3_000))
        page.open()
        page.show(2_500)
        assertNull(page.registry.album("album 00003"))
        assertEquals("Album 00003", page.controller.savedAlbum("album 00003")?.title)
        assertNull(page.controller.savedAlbum("elsewhere"))
    }

    @Test
    fun aQueryShowsSavedMatchesUntilTheServerAnswers() = runTest {
        val gate = CompletableDeferred<Unit>()
        val base = CatalogTestProvider()
        val page = pageWith(titles(3_000), Server(object : MediaProvider by base {
            override suspend fun searchAlbumsPage(query: String, request: MediaPageRequest): MediaPage<Album> {
                gate.await()
                return MediaPage(listOf(testAlbum("From the server")), 0, request.limit, false)
            }
        }))
        page.open()
        page.show(2_000)
        val before = page.albums

        val searching = launch { page.send(NaviampCoreCommand.Library.ChangeQuery("00007")) }
        runCurrent()
        assertEquals(listOf("Album 00007"), page.titles)
        assertNull(page.albums.resultsQuery)
        assertTrue(page.albums.searching)
        assertEquals("Album 00007", page.registry.album("album 00007")?.title)
        gate.complete(Unit)
        searching.join()
        assertEquals(listOf("From the server"), page.titles)
        assertEquals(0 to 1, page.albums.itemsStart to page.albums.itemsTotal)

        page.send(NaviampCoreCommand.Library.ChangeQuery(""))
        assertEquals(before, page.albums)
    }

    @Test
    fun refreshingTheLocalLibraryMakesBothListsDue() = runTest {
        val server = Server()
        val page = pageWith(listOf("Alpha"), server)
        val artist = Artist(ArtistId("one"), "One")
        server.artists = listOf(artist)
        page.saved.saveArtists("source", server, listOf(artist))
        page.open()
        server.albumPages = listOf(listOf(testAlbum("Bravo")))
        server.artists = listOf(Artist(ArtistId("two"), "Two"))

        page.controller.refreshLocalLibraryIndex()
        assertEquals(listOf("bravo"), page.saved.ids("source", LibraryListKind.Albums))
        page.open(NaviampLibraryView.Artists)
        assertEquals(listOf("two"), page.saved.ids("source", LibraryListKind.Artists))
        server.requests = 0
        page.open()
        page.open(NaviampLibraryView.Artists)
        assertEquals(0, server.requests)
    }

    private companion object {
        const val Hour = 60 * 60 * 1_000L
        const val Day = 24 * Hour
        const val Now = "2026-12-30T00:00:00Z"
    }
}
