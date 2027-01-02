package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListScope
import app.naviamp.domain.provider.MediaPage
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.ui.NaviampLibraryAddedItems
import app.naviamp.ui.NaviampLibraryStatus
import app.naviamp.ui.NaviampLibrarySyncStatusUi
import app.naviamp.ui.NaviampLibraryView
import app.naviamp.ui.NaviampShellConnectionUi
import app.naviamp.ui.SharedRoute
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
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
        var artistPages = listOf(emptyList<Artist>())
        var artists: List<Artist>
            get() = artistPages.flatten()
            set(value) { artistPages = listOf(value) }
        var folders = emptyList<String>()
        var beforePage: suspend (page: Int) -> Unit = {}
        var requests = 0
        override val selectedMusicFolderIds get() = folders
        override suspend fun libraryTracksPage(request: MediaPageRequest) =
            MediaPage(emptyList<app.naviamp.domain.Track>(), request.offset, request.limit, false)

        override suspend fun albumsPage(request: MediaPageRequest) = page(request, albumPages)
        override suspend fun artistsPage(request: MediaPageRequest) = page(request, artistPages)

        private suspend fun <T> page(request: MediaPageRequest, pages: List<List<T>>): MediaPage<T> {
            requests++
            val page = request.continuationToken?.toInt() ?: 0
            beforePage(page)
            return MediaPage(pages[page], request.offset, request.limit, page < pages.lastIndex, nextContinuationToken = "${page + 1}")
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

        fun showRoute(route: SharedRoute) =
            store.updateShell { it.copy(shellChrome = it.shellChrome.copy(selectedRoute = route)) }

        suspend fun send(command: NaviampCoreCommand) {
            if (controller.dispatch(command) == NaviampCoreImmediateCommandResult.Deferred) controller.execute(command)
        }

        suspend fun open(view: NaviampLibraryView = NaviampLibraryView.Albums) = send(NaviampCoreCommand.Library.ChangeView(view))
        suspend fun show(first: Int, last: Int = first + 9) =
            send(NaviampCoreCommand.Library.ShowRange(NaviampLibraryView.Albums, first, last))
    }

    private fun testArtist(name: String) = Artist(ArtistId(name.lowercase()), name)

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
    fun aNewItemOfAFailedRefreshShowsAndIsAnnouncedOnlyWhenTheRetryHasFinished() = runTest {
        for (view in listOf(NaviampLibraryView.Albums, NaviampLibraryView.Artists)) {
            val server = Server()
            val page = pageWith(listOf("Bravo", "Charlie"), server)
            page.saved.saveArtists("source", server, listOf(testArtist("Bravo"), testArtist("Charlie")))
            page.open(view)
            server.albumPages = listOf(listOf(testAlbum("Alpha")), listOf(testAlbum("Bravo"), testAlbum("Charlie")))
            server.artistPages = listOf(listOf(testArtist("Alpha")), listOf(testArtist("Bravo"), testArtist("Charlie")))
            fun catalog() = page.library.catalog(view)
            server.beforePage = { if (it == 1) error("offline") }

            page.send(NaviampCoreCommand.Library.Refresh)

            assertEquals(listOf("Bravo", "Charlie"), catalog().items.map { it.title }, "$view")
            assertEquals(2, catalog().itemsTotal, "$view")
            assertNull(catalog().addedItems, "$view")
            assertFalse(catalog().syncStatus.isSyncing, "$view")

            server.beforePage = {}
            page.send(NaviampCoreCommand.Library.Refresh)
            assertEquals(listOf("Alpha", "Bravo", "Charlie"), catalog().items.map { it.title }, "$view")
            assertEquals(NaviampLibraryAddedItems(listOf("alpha"), 0), catalog().addedItems, "$view")

            val generation = catalog().addedItemsGeneration
            page.send(NaviampCoreCommand.Library.AcknowledgeAddedItems(view, generation))
            page.send(NaviampCoreCommand.Library.Refresh)
            assertNull(catalog().addedItems, "$view")
            assertEquals(generation, catalog().addedItemsGeneration, "$view")
        }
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
        page.registry.updateHearts(FavoriteChanges(mapOf(FavoriteKind.Album to mapOf("alpha" to Now))))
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

    @Test
    fun aFailedReadKeepsTheRowsAndTheNewestRangeStillLoads() = runTest {
        NaviampLog.resetForTest()
        val page = pageWith(titles(15_000))
        page.open()
        val gate = CompletableDeferred<Unit>()
        page.saved.beforeRead = {
            page.saved.beforeRead = {}
            gate.await()
            error(StorageProblem)
        }

        val failing = launch { page.show(5_000) }
        runCurrent()
        page.show(9_000)
        gate.complete(Unit)
        failing.join()

        assertEquals("Album 09000", page.albums.itemAt(9_000)?.title)
        val ring = NaviampLog.ringText()
        assertTrue("library.rows.failed view=Albums code=LibraryRowsReadFailed" in ring, ring)
        assertFalse("someone" in ring, ring)
        NaviampLog.resetForTest()

        // Without a newer range the rows stay until the same one is read again.
        page.saved.beforeRead = {
            page.saved.beforeRead = {}
            error(StorageProblem)
        }
        val retrying = launch { page.show(2_000) }
        runCurrent()
        assertEquals("Album 09000", page.albums.itemAt(9_000)?.title)
        assertNull(page.albums.itemAt(2_000))
        retrying.join()
        assertEquals("Album 02000", page.albums.itemAt(2_000)?.title)
    }

    @Test
    fun aFailedReadIsTriedAgainOnceForAllThatWait() = runTest {
        val page = pageWith(titles(15_000))
        page.open()
        var tries = 0
        page.saved.beforeRead = { tries++; error(StorageProblem) }

        val scrolling = launch { for (first in listOf(2_000, 4_000, 6_000)) launch { page.show(first) } }
        runCurrent()
        assertEquals(3, tries)
        scrolling.join()
        testScheduler.advanceTimeBy(60_000)
        runCurrent()

        assertEquals(4, tries, "It is left alone after that")
        assertNull(page.albums.itemAt(6_000))
    }

    @Test
    fun rowsThatCameMeanwhileAreNotReadAgain() = runTest {
        val page = pageWith(titles(15_000))
        page.open()
        page.saved.beforeRead = {
            page.saved.beforeRead = {}
            error(StorageProblem)
        }
        val failing = launch { page.show(2_000) }
        runCurrent()
        page.show(9_000)
        // With their neighbours.
        page.show(9_001)
        val reads = page.saved.reads.size
        failing.join()

        assertEquals(reads, page.saved.reads.size)
        assertEquals("Album 09000", page.albums.itemAt(9_000)?.title)
    }

    @Test
    fun nothingIsReadAgainForAPageOrServerThatIsNotShownAnyMore() = runTest {
        val leaving = mapOf<String, suspend (Page) -> Unit>(
            "route" to { page -> page.showRoute(SharedRoute.Home) },
            "view" to { page -> page.controller.dispatch(NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs)) },
            "query" to { page -> page.controller.dispatch(NaviampCoreCommand.Library.ChangeQuery("x")) },
            "server" to { page -> page.store.useSource("second") },
            "reset" to { page -> page.controller.resetForSourceChange() },
        )
        for ((what, leave) in leaving) {
            val page = pageWith(titles(3_000))
            page.showRoute(SharedRoute.Library)
            page.open()
            var tries = 0
            page.saved.beforeRead = { tries++; error(StorageProblem) }
            val failing = launch { page.show(2_000) }
            runCurrent()
            leave(page)
            failing.join()
            assertEquals(1, tries, what)
        }
    }

    /** What it saved would otherwise look like an empty library. */
    @Test
    fun rowsThatCannotBeReadAtTheEndOfTheFirstRefreshFollow() = runTest {
        val server = Server().apply { albumPages = listOf(listOf(testAlbum("Alpha"))) }
        val page = Page(server)
        var tries = 0
        // The empty list, the first page of the refresh and its end.
        page.saved.beforeRead = { if (++tries in 2..3) error(StorageProblem) }

        page.open()

        assertEquals(listOf("Alpha"), page.titles)
        assertEquals(4, tries)
        assertEquals(NaviampLibrarySyncStatusUi(), page.albums.syncStatus)
    }

    @Test
    fun nothingOfAClearedLibraryStaysOnThePage() = runTest {
        for (isOnline in listOf(true, false)) for (query in listOf("", "00001")) {
            val server = Server().apply { artists = listOf(testArtist("Old")) }
            val page = pageWith(titles(3_000), server)
            page.saved.saveArtists("source", server, server.artists)
            page.open(NaviampLibraryView.Artists)
            assertEquals(1, page.library.artists.itemsTotal)
            page.open()
            page.show(2_000)
            if (query.isNotEmpty()) page.send(NaviampCoreCommand.Library.ChangeQuery(query))
            if (!isOnline) page.provider = null
            server.albumPages = listOf(listOf(testAlbum("New")))
            val gate = CompletableDeferred<Unit>()
            server.beforePage = { gate.await() }
            val case = "online: $isOnline, query: $query"

            page.saved.clear()
            val clearing = launch { page.controller.openAfterClear() }
            runCurrent()
            assertEquals(0, page.albums.itemsTotal, case)
            assertEquals(0, page.library.artists.itemsTotal, case)
            assertEquals("", page.albums.query, case)
            assertEquals(0, page.registry.savedAlbums.size + page.registry.savedArtists.size, case)
            assertEquals(isOnline, page.albums.syncStatus.isSyncing, case)
            assertFalse(page.albums.opening, case)
            if (!isOnline) assertEquals(NaviampLibraryStatus.Disconnected, page.albums.syncStatus.message)
            gate.complete(Unit)
            clearing.join()
            if (!isOnline) {
                page.provider = server
                page.controller.refreshAfterConnection()
            }
            assertEquals(listOf("New"), page.titles, case)
            page.open(NaviampLibraryView.Artists)
            assertEquals(listOf("Old"), page.library.artists.items.map { it.title }, "$case: the server still has it")
        }
    }

    @Test
    fun aListThatCannotBeReadAnyMoreStaysAsItIsAndNothingRepeatsOrFails() = runTest {
        val page = pageWith(titles(3_000))
        page.open()
        page.show(100)
        val shown = page.albums.items
        page.saved.isBroken = true

        suspend fun assertStays(what: String, action: suspend () -> Unit) {
            page.saved.failedReads = 0
            action()
            assertEquals(shown, page.albums.items, what)
            assertTrue(page.saved.failedReads in 1..6, "$what: ${page.saved.failedReads} tries")
            assertFalse(page.albums.syncStatus.isSyncing, what)
        }
        assertStays("scroll") { page.show(2_000) }
        assertStays("jump") { page.send(NaviampCoreCommand.Library.JumpToLetter('A')) }
        assertStays("open") { page.open() }
        assertStays("refresh") { page.send(NaviampCoreCommand.Library.Refresh) }
        assertStays("connect") { page.controller.refreshAfterConnection() }
        assertStays("find") { assertNull(page.controller.savedAlbum("elsewhere")) }
        assertStays("query") {
            page.send(NaviampCoreCommand.Library.ChangeQuery("x"))
            page.send(NaviampCoreCommand.Library.ChangeQuery(""))
        }
        assertStays("order") { page.send(NaviampCoreCommand.Library.ChangeAlbumSortOrder(LibraryAlbumSortOrder.RecentlyAdded)) }

        page.saved.isBroken = false
        page.show(2_000)
        assertEquals("Album 02000", page.albums.itemAt(2_000)?.title)
    }

    @Test
    fun aListThatWasNeverReadSaysSoUntilItIs() = runTest {
        val page = pageWith(titles(10))
        page.saved.isBroken = true
        page.open()
        assertEquals(NaviampLibraryStatus.LoadFailed(), page.albums.syncStatus.message)
        assertFalse(page.albums.opening)

        page.saved.isBroken = false
        page.open()
        assertEquals(10, page.albums.itemsTotal)
        assertNull(page.albums.syncStatus.message)
    }

    /** What the refresh saves is there, although the page cannot show it yet. */
    @Test
    fun aFailedReadAtTheEndOfARefreshDoesNotFailIt() = runTest {
        val server = Server()
        val page = pageWith(listOf("Alpha"), server)
        page.open()
        server.albumPages = listOf(listOf(testAlbum("Bravo")))
        page.saved.beforeRead = { error(StorageProblem) }

        page.send(NaviampCoreCommand.Library.Refresh)

        assertEquals(NaviampLibrarySyncStatusUi(), page.albums.syncStatus)
        assertEquals(listOf("Alpha"), page.titles)
        page.saved.beforeRead = {}
        page.show(0)
        assertEquals(listOf("Bravo"), page.titles)
    }

    @Test
    fun aHeartThatCouldNotBeSavedShowsUntilItIsSavedOrALaterRefreshEnds() = runTest {
        for (savedBy in listOf("refresh", "save", "another server")) {
            val server = Server()
            val page = pageWith(titles(3_000), server)
            page.open()
            val id = "album 00003"
            val heart = FavoriteChanges(mapOf(FavoriteKind.Album to mapOf(id to Now)))
            suspend fun readAgain(): Boolean {
                page.show(2_500)
                page.show(0)
                return page.albums.itemAt(3)!!.favoriteActive
            }
            page.registry.updateHearts(heart)
            page.registry.keepUnsavedFavorite("source", FavoriteKind.Album, id, Now)
            assertTrue(readAgain(), savedBy)
            page.send(NaviampCoreCommand.Library.ChangeQuery("00003"))
            page.send(NaviampCoreCommand.Library.ChangeQuery(""))
            assertTrue(readAgain(), savedBy)
            // The server does not know it yet.
            page.saved.unsentHearts = setOf(id)
            page.send(NaviampCoreCommand.Library.Refresh)
            page.saved.unsentHearts = emptySet()
            assertTrue(readAgain(), savedBy)
            // Nor may it have known it when this refresh asked.
            server.beforePage = {
                server.beforePage = {}
                page.registry.keepUnsavedFavorite("source", FavoriteKind.Album, id, Now)
            }
            page.send(NaviampCoreCommand.Library.Refresh)
            assertTrue(readAgain(), savedBy)

            when (savedBy) {
                // Another client removed it meanwhile, so the server and the storage agree that it is none.
                "refresh" -> page.send(NaviampCoreCommand.Library.Refresh)
                "save" -> page.registry.updateHearts(heart)
                else -> {
                    page.saved.saveAlbums("second", server, listOf(testAlbum("Other")))
                    page.store.useSource("second")
                    page.controller.refreshAfterConnection()
                    page.store.useSource("source")
                    page.controller.refreshAfterConnection()
                }
            }
            assertFalse(readAgain(), savedBy)
        }
    }

    @Test
    fun anEmptyListOfAServerSavedWithOtherFoldersSaysThatItCouldNotLoad() = runTest {
        for (view in listOf(NaviampLibraryView.Albums, NaviampLibraryView.Artists)) {
            NaviampLog.resetForTest()
            val page = Page(Server().apply {
                albumPages = listOf(listOf(testAlbum("Alpha")))
                artists = listOf(Artist(ArtistId("a"), "Alpha"))
            })
            page.saved.otherSelection = { LibraryListScope("source", it, "other folders") }

            page.open(view)

            val catalog = page.library.catalog(view)
            assertEquals(NaviampLibrarySyncStatusUi(NaviampLibraryStatus.LoadFailed()), catalog.syncStatus, "$view")
            assertFalse(catalog.opening, "$view")
            val ring = NaviampLog.ringText()
            assertTrue("library.refresh.refused view=$view code=LibraryRefreshRefused" in ring, ring)

            page.saved.otherSelection = null
            page.open(view)
            assertEquals(listOf("Alpha"), page.library.catalog(view).items.map { it.title })
            assertNull(page.library.catalog(view).syncStatus.message, "$view")
        }
        NaviampLog.resetForTest()
    }

    /** The new connection, or what follows a deletion, loads the page again. */
    @Test
    fun aRefreshThatAnotherConnectionReplacesEndsSilently() = runTest {
        val otherFolders = { kind: LibraryListKind -> LibraryListScope("source", kind, "other folders") }
        fun connection(change: (NaviampShellConnectionUi) -> NaviampShellConnectionUi): (Page) -> Unit = { page ->
            page.saved.otherSelection = otherFolders
            page.store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(connection = change(it.connectionSettings.connection))) }
        }
        val changes = mapOf(
            "connecting" to connection { it.copy(isConnecting = true) },
            "connecting again" to connection { it.copy(offline = true) },
            "deleted" to { page: Page -> page.saved.otherSelection = { null } },
        )
        changes.forEach { (what, change) ->
            NaviampLog.resetForTest()
            val server = Server()
            val page = Page(server)
            server.beforePage = { change(page) }

            page.open()

            assertEquals(1, server.requests, what)
            assertEquals(NaviampLibrarySyncStatusUi(), page.albums.syncStatus, what)
            assertFalse("library.refresh.refused" in NaviampLog.ringText(), what)
        }
        NaviampLog.resetForTest()
    }

    @Test
    fun onlyWhatTheProviderSaysIsShownForAFailedLoad() = runTest {
        for (view in listOf(NaviampLibraryView.Artists, NaviampLibraryView.Songs)) {
            var failure: Exception = IllegalStateException("Library paging did not advance")
            val page = Page(Server(object : MediaProvider by CatalogTestProvider() {
                override suspend fun tracksPage(request: MediaPageRequest) = throw failure
            }).apply { beforePage = { throw failure } })

            page.open(view)
            assertEquals(NaviampLibraryStatus.LoadFailed(), page.library.catalog(view).syncStatus.message, "$view")

            failure = TestProviderFailure("The server is being updated")
            page.send(NaviampCoreCommand.Library.Refresh)
            assertEquals(NaviampLibraryStatus.LoadFailed("The server is being updated"), page.library.catalog(view).syncStatus.message, "$view")
        }
    }

    @Test
    fun aPageDoesNotLookEmptyBeforeItIsKnownToBe() = runTest {
        for (isKnown in listOf(false, true)) {
            val server = Server().apply { albumPages = listOf(if (isKnown) emptyList() else listOf(testAlbum("Alpha"))) }
            val page = if (isKnown) pageWith(emptyList(), server) else Page(server)
            val looksEmpty = mutableListOf<Boolean>()
            val watch = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
                page.store.state.collect { state ->
                    val albums = state.shell.library.albums
                    looksEmpty += albums.itemsTotal == 0 && !albums.opening && !albums.syncStatus.isSyncing
                }
            }
            looksEmpty.clear()
            page.open()
            watch.cancel()

            assertEquals(isKnown, looksEmpty.last())
            // The first one comes from the command itself, before the list has been asked.
            if (!isKnown) assertFalse(looksEmpty.drop(1).any { it }, "$looksEmpty")
        }
    }

    @Test
    fun aStoppedRefreshThatWasAskedForStaysDue() = runTest {
        val server = Server()
        val page = pageWith(listOf("Alpha"), server)
        page.saved.saveArtists("source", server, listOf(Artist(ArtistId("one"), "One")))
        server.artists = listOf(Artist(ArtistId("two"), "Two"))
        page.open()
        page.controller.refreshLocalLibraryIndex()
        server.beforePage = { awaitCancellation() }

        val stopped = launch { page.open(NaviampLibraryView.Artists) }
        runCurrent()
        stopped.cancel()
        stopped.join()
        server.beforePage = {}
        page.open(NaviampLibraryView.Artists)

        assertEquals(listOf("two"), page.saved.ids("source", LibraryListKind.Artists))
    }

    private companion object {
        const val Hour = 60 * 60 * 1_000L
        const val Day = 24 * Hour
        const val Now = "2026-12-30T00:00:00Z"
    }
}
