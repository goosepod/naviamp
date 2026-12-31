package app.naviamp.presentation

import app.naviamp.domain.Genre
import app.naviamp.domain.cache.LibraryAlbumYear
import app.naviamp.domain.cache.LibraryIndexStats
import app.naviamp.domain.cache.LibrarySnapshot
import app.naviamp.domain.cache.LocalLibraryIndexRepository
import app.naviamp.domain.popular.ArtistPopularTrackCandidate
import app.naviamp.domain.popular.ArtistPopularTrackMatch

import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.AlphabeticalLibraryKind
import app.naviamp.domain.provider.MediaPage
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.libraryCatalogKey
import app.naviamp.domain.provider.AlbumListType
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import app.naviamp.ui.NaviampLibraryView
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.domain.library.LibraryListKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreCatalogControllerTest {
    @Test fun previewSyncRejectsSourceChangesBeforePruningAndRunsOffTheRenderDispatcher() = runTest {
        val started = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val repository = CatalogIndexRepository()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun libraryTracksPage(request: MediaPageRequest): MediaPage<Track> {
                assertEquals(kotlinx.coroutines.Dispatchers.Default,
                    kotlinx.coroutines.currentCoroutineContext()[kotlin.coroutines.ContinuationInterceptor])
                started.complete(Unit)
                proceed.await()
                return MediaPage(emptyList(), request.offset, request.limit, false)
            }
        }
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        val controller = NaviampCoreCatalogController(store, { provider }, libraryIndex = repository)
        val job = async { controller.syncSmartPlaylistPreview {} }
        started.await()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "other")) }
        proceed.complete(Unit)
        assertFailsWith<kotlinx.coroutines.CancellationException> { job.await() }
        assertFalse(repository.pruned)
    }

    @Test
    fun explicitAlbumRefreshDuringQueryUpdatesTheBrowseCacheWithoutCachingSearchResults() = runTest {
        val saved = FakeSavedLibrary()
        var version = 1
        var browseRequests = 0
        var searchRequests = 0
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> {
                browseRequests++
                return MediaPage(listOf(Album(AlbumId("browse-$version"), "Browse $version", "Artist", null, null)),
                    0, request.limit, false)
            }
            override suspend fun searchAlbumsPage(query: String, request: MediaPageRequest): MediaPage<Album> {
                searchRequests++
                return MediaPage(listOf(Album(AlbumId("match"), "RÃ¼fÃ¼s EP", "RÃœFÃœS DU SOL", null, null)),
                    0, request.limit, false)
            }
        }
        val store = NaviampCoreStateStore().apply { useSource("source") }
        val controller = NaviampCoreCatalogController(store, { provider }, libraryLists = saved.refresher)
        controller.dispatch(NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums))
        controller.execute(NaviampCoreCommand.Library.Refresh)
        val query = NaviampCoreCommand.Library.ChangeQuery("Rufus")
        controller.dispatch(query)
        controller.execute(query)
        assertEquals(listOf("browse-1"), saved.ids("source", LibraryListKind.Albums))
        assertEquals("Rufus", store.state.value.shell.library.albums.resultsQuery)
        version = 2
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(2, browseRequests)
        assertEquals(2, searchRequests)
        assertEquals(listOf("browse-2"), saved.ids("source", LibraryListKind.Albums))
        assertEquals("Rufus", store.state.value.shell.library.albums.resultsQuery)
        val clear = NaviampCoreCommand.Library.ChangeQuery("")
        controller.dispatch(clear)
        controller.execute(clear)
        assertEquals(listOf("Browse 2"), store.state.value.shell.library.albums.items.map { it.title })
        assertNull(store.state.value.shell.library.albums.resultsQuery)
    }

    @Test
    fun refreshingAnArtistOrAlbumIndexCountsAsALibrarySync() = runTest {
        lateinit var controller: NaviampCoreCatalogController
        val syncs = mutableListOf<Int>()
        val catalog = CatalogTestProvider()
        val provider = object : MediaProvider by catalog {
            override suspend fun artistsPage(request: MediaPageRequest): MediaPage<Artist> {
                syncs += controller.librarySyncs.value
                return catalog.artistsPage(request)
            }
            override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> {
                syncs += controller.librarySyncs.value
                return MediaPage(emptyList(), request.offset, request.limit, false)
            }
        }
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        controller = NaviampCoreCatalogController(store, { provider }, libraryLists = FakeSavedLibrary().refresher)

        listOf(NaviampLibraryView.Artists, NaviampLibraryView.Albums).forEach { view ->
            controller.dispatch(NaviampCoreCommand.Library.ChangeView(view))
            syncs.clear()
            controller.execute(NaviampCoreCommand.Library.Refresh)

            assertEquals(setOf(1), syncs.toSet(), view.name)
            assertEquals(0, controller.librarySyncs.value, view.name)
        }
    }

    @Test
    fun serverMatchesAreTaggedWithTheirExactQueryAndPagingKeepsThatProvenance() = runTest {
        val requests = mutableListOf<Pair<String, Int>>()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun searchArtistsPage(query: String, request: MediaPageRequest): MediaPage<Artist> {
                requests += query to request.offset
                val artist = if (request.offset == 0) Artist(ArtistId("accented"), "RÃœFÃœS DU SOL")
                    else Artist(ArtistId("alias"), "An alias known only to the server")
                return MediaPage(listOf(artist), request.offset, request.limit, request.offset == 0)
            }
        }
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, { provider }, libraryPageSize = 1)
        controller.execute(NaviampCoreCommand.Library.Refresh)
        val original = store.state.value.shell.library.artists.items
        val query = NaviampCoreCommand.Library.ChangeQuery("Rufus")
        controller.dispatch(query)
        controller.execute(query)
        assertEquals("Rufus", store.state.value.shell.library.artists.resultsQuery)
        controller.execute(NaviampCoreCommand.Library.LoadMore)
        assertEquals(listOf("RÃœFÃœS DU SOL", "An alias known only to the server"),
            store.state.value.shell.library.artists.items.map { it.title })
        assertEquals("Rufus", store.state.value.shell.library.artists.resultsQuery)
        assertEquals(listOf("Rufus" to 0, "Rufus" to 1), requests)
        val clear = NaviampCoreCommand.Library.ChangeQuery("")
        controller.dispatch(clear)
        controller.execute(clear)
        assertEquals(original, store.state.value.shell.library.artists.items)
        assertNull(store.state.value.shell.library.artists.resultsQuery)
    }

    @Test
    fun explicitRefreshDuringSearchUpdatesTheBrowseDataRestoredOnClear() = runTest {
        var version = 1
        var browseRequests = 0
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun artistsPage(request: MediaPageRequest): MediaPage<Artist> {
                browseRequests++
                return MediaPage(listOf(Artist(ArtistId("browse-$version"), "Artist $version")), 0, request.limit, false)
            }
        }
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        val controller = NaviampCoreCatalogController(store, { object : MediaProvider by provider {} },
            libraryLists = FakeSavedLibrary().refresher)
        controller.execute(NaviampCoreCommand.Library.Refresh)
        val query = NaviampCoreCommand.Library.ChangeQuery("One")
        controller.dispatch(query)
        controller.execute(query)
        assertEquals(1, browseRequests)
        version = 2
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(2, browseRequests)
        assertEquals("One", store.state.value.shell.library.artists.query)
        val clear = NaviampCoreCommand.Library.ChangeQuery("")
        controller.dispatch(clear)
        controller.execute(clear)
        assertEquals(2, browseRequests)
        assertEquals(listOf("browse-2"), store.state.value.shell.library.artists.items.map { it.id })
    }

    @Test
    fun searchingAndClearingDoNotRefreshTheArtistIndexOrLoseTheBrowseCatalog() = runTest {
        var browseRequests = 0
        var genreRefreshes = 0
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun artistsPage(request: MediaPageRequest): MediaPage<Artist> {
                browseRequests++
                return MediaPage(listOf(Artist(ArtistId("browse"), "Original artist")), 0, request.limit, false)
            }
        }
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        val registry = NaviampCoreMediaRegistry()
        val controller = NaviampCoreCatalogController(store, { provider }, libraryLists = FakeSavedLibrary().refresher,
            mediaRegistry = registry, libraryGenreRefresh = NaviampCoreLibraryGenreRefreshPort { genreRefreshes++ })
        controller.execute(NaviampCoreCommand.Library.Refresh)
        val original = store.state.value.shell.library.artists.items
        val initialBrowseRequests = browseRequests
        val initialGenreRefreshes = genreRefreshes
        for (query in listOf("O", "One", "", "Two", "")) {
            val command = NaviampCoreCommand.Library.ChangeQuery(query)
            controller.dispatch(command)
            controller.execute(command)
            assertFalse(store.state.value.shell.library.artists.syncStatus.isSyncing)
            assertEquals(initialBrowseRequests, browseRequests)
            assertEquals(initialGenreRefreshes, genreRefreshes)
            if (query.isEmpty()) {
                assertEquals(original, store.state.value.shell.library.artists.items)
                assertEquals(listOf("browse"), registry.savedArtists.map { it.id.value })
            }
        }
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertTrue(browseRequests > initialBrowseRequests)
    }

    @Test
    fun serverSearchDoesNotPublishRefreshStatusAndClearingRejectsItsLateResponse() = runTest {
        val gate = CompletableDeferred<Unit>()
        var searches = 0
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun searchArtistsPage(query: String, request: MediaPageRequest): MediaPage<Artist> {
                searches++
                gate.await()
                return MediaPage(listOf(Artist(ArtistId("late"), "Late result")), 0, request.limit, false)
            }
        }
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, { provider })
        controller.execute(NaviampCoreCommand.Library.Refresh)
        val original = store.state.value.shell.library.artists.items
        val command = NaviampCoreCommand.Library.ChangeQuery("Late")
        controller.dispatch(command)
        val searching = launch { controller.execute(command) }
        runCurrent()
        assertEquals(1, searches)
        assertTrue(store.state.value.shell.library.artists.searching)
        assertFalse(store.state.value.shell.library.artists.syncStatus.isSyncing)
        assertNull(store.state.value.shell.library.artists.syncStatus.message)
        val clear = NaviampCoreCommand.Library.ChangeQuery("")
        controller.dispatch(clear)
        controller.execute(clear)
        gate.complete(Unit)
        searching.join()
        assertEquals(original, store.state.value.shell.library.artists.items)
        assertEquals("", store.state.value.shell.library.artists.query)
        assertFalse(store.state.value.shell.library.artists.searching)
    }

    @Test
    fun clearingEachViewsSearchRestoresItsBrowseMediaAndPagingCursor() = runTest {
        for (view in NaviampLibraryView.entries) {
            val provider = CatalogTestProvider()
            val store = NaviampCoreStateStore()
            val registry = NaviampCoreMediaRegistry()
            val controller = NaviampCoreCatalogController(store, { provider }, libraryPageSize = 1,
                mediaRegistry = registry)
            controller.dispatch(NaviampCoreCommand.Library.ChangeView(view))
            controller.execute(NaviampCoreCommand.Library.Refresh)
            val original = store.state.value.shell.library.catalog(view)
            val originalArtists = registry.libraryArtists
            val originalAlbums = registry.libraryAlbums
            val originalTracks = registry.libraryTracks
            for (query in listOf(" ", "First", "")) {
                val command = NaviampCoreCommand.Library.ChangeQuery(query)
                controller.dispatch(command)
                controller.execute(command)
            }
            assertEquals(original, store.state.value.shell.library.catalog(view))
            assertEquals(originalArtists, registry.libraryArtists)
            assertEquals(originalAlbums, registry.libraryAlbums)
            assertEquals(originalTracks, registry.libraryTracks)
            controller.execute(NaviampCoreCommand.Library.LoadMore)
            val offsets = when (view) {
                NaviampLibraryView.Artists -> provider.artistPageOffsets
                NaviampLibraryView.Albums -> provider.albumPageOffsets
                NaviampLibraryView.Songs -> provider.trackPageOffsets
            }
            assertEquals(1, offsets.last())
        }
    }

    @Test
    fun failedOrCancelledLibrarySearchStopsSearchingWithoutStartingARefresh() = runTest {
        for (cancel in listOf(false, true)) {
            val provider = object : MediaProvider by CatalogTestProvider() {
                override suspend fun searchArtistsPage(query: String, request: MediaPageRequest): MediaPage<Artist> {
                    if (cancel) throw kotlinx.coroutines.CancellationException("Cancelled")
                    throw TestProviderFailure("Search unavailable")
                }
            }
            val store = NaviampCoreStateStore()
            val controller = NaviampCoreCatalogController(store, { provider })
            val command = NaviampCoreCommand.Library.ChangeQuery("query")
            controller.dispatch(command)
            if (cancel) assertFailsWith<kotlinx.coroutines.CancellationException> { controller.execute(command) }
            else controller.execute(command)
            assertFalse(store.state.value.shell.library.artists.searching)
            assertFalse(store.state.value.shell.library.artists.syncStatus.isSyncing)
            assertEquals(if (cancel) null else app.naviamp.ui.NaviampLibraryStatus.LoadFailed("Search unavailable"), store.state.value.shell.library.artists.syncStatus.message)
        }
    }

    @Test
    fun explicitLocalIndexRefreshPopulatesTracksForSmartPlaylistSamples() = runTest {
        val repository = CatalogIndexRepository()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun libraryTracksPage(request: MediaPageRequest) = tracksPage(request)
        }
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        val controller = NaviampCoreCatalogController(
            store, { object : MediaProvider by provider {} }, libraryIndex = repository,
        )
        controller.refreshLocalLibraryIndex()
        assertTrue(repository.syncCompleted)
        assertEquals(listOf("track-2", "track-1"), repository.tracks.map { it.id.value })
        val preview = naviampCoreSmartPlaylistPreviewPort({ "source" }, repository, { 0L })
            .preview(app.naviamp.domain.smartplaylist.SmartPlaylistDefinition.fromNspJson("""{"name":"Songs","all":[{"contains":{"title":"Song"}}]}"""))
        assertEquals(2, preview.matchingTrackCount)
        assertEquals(setOf("First Song", "Second Song"), preview.exampleTracks.map { it.title }.toSet())
    }

    @Test
    fun savedArtistsShowTheirHearts() = runTest {
        val saved = FakeSavedLibrary()
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        val provider = CatalogTestProvider()

        saved.saveArtists("source", provider, listOf(
            Artist(ArtistId("favorite"), "Favorite", "2026-01-01T00:00:00Z"), Artist(ArtistId("other"), "Other")))

        NaviampCoreCatalogController(store, { provider }, libraryLists = saved.refresher).refreshAfterConnection()

        assertEquals(listOf("favorite" to true, "other" to false),
            store.state.value.shell.library.artists.items.map { it.id to it.favoriteActive })
        assertTrue(provider.artistPageOffsets.isEmpty())
    }

    @Test
    fun theArtistsPageShowsWhatHomeLearnedAlsoInRowsThatLoadLater() = runTest {
        fun artist(name: String, favoritedAt: String? = null) = Artist(ArtistId(name), name, favoritedAt)
        val store = NaviampCoreStateStore().apply { useSource("source") }
        val base = CatalogTestProvider()
        var favoritesFail = true
        val provider = object : MediaProvider by base {
            override val capabilities = base.capabilities.copy(supportsArtistFavorites = true)
            override suspend fun favoriteArtists(limit: Int): List<Artist> {
                if (favoritesFail) error("offline")
                return listOf(artist("Zed", "2026-02-02T00:00:00Z"))
            }
        }
        val saved = FakeSavedLibrary()
        saved.saveArtists("source", provider,
            listOf(artist("Abba")) + List(1_000) { artist("M${1_000 + it}") } + artist("Zed"))
        val registry = NaviampCoreMediaRegistry()
        var reload = launch {}
        val catalog = NaviampCoreCatalogController(store, { provider }, libraryLists = saved.refresher, mediaRegistry = registry)
        val home = NaviampCoreHomeController(store, { provider },
            NaviampCoreNavigationController(app.naviamp.app.NaviampNavigationController(), store,
                NaviampCoreArtistNavigator { error("unused") }),
            NaviampCoreHomeDateSource { app.naviamp.domain.home.HomeDate(2026, 100) },
            supplementSource = { NaviampCoreHomeSupplement(sourceId = "source") },
            favorites = saved, onSavedArtistHeartsChanged = { reload = launch { catalog.reloadSavedArtists() } }, mediaRegistry = registry)
        saved.saveServerHearts("source", app.naviamp.domain.library.FavoriteKind.Artist, provider.libraryCatalogKey,
            listOf(app.naviamp.domain.library.ServerHeart("Abba", "2026-01-01T00:00:00Z")), 0L)
        fun hearts() = store.state.value.shell.library.artists.items.filter { it.favoriteActive }.map { it.id }

        catalog.refreshAfterConnection()
        home.refreshAfterConnection()
        assertEquals(listOf("Abba"), hearts(), "Without the server's answer, the saved one stays")

        favoritesFail = false
        home.refreshAfterConnection()
        reload.join()
        assertEquals(emptyList(), hearts())
        catalog.execute(NaviampCoreCommand.Library.ShowRange(NaviampLibraryView.Artists, 990, 1_001))
        assertEquals(listOf("Zed"), hearts())
        assertEquals("Zed", registry.savedArtists.single { it.favoritedAtIso8601 != null }.name)

        val reads = saved.reads.size
        home.refreshAfterConnection()
        reload.join()
        assertEquals(reads, saved.reads.size, "Nothing changed, so there is nothing to read again")
    }

    /** The hearts are saved by then, so the next load of Home would find nothing new to report. */
    @Test
    fun theArtistsPageShowsWhatHomeSavedAlsoWhenThatLoadIsOvertakenOrFails() = runTest {
        for (ends in listOf("overtaken", "failed")) {
            val artist = Artist(ArtistId("Zed"), "Zed")
            val store = NaviampCoreStateStore().apply { useSource("source") }
            store.updateShell { it.copy(playback = it.playback.copy(settings = it.playback.settings.copy(sonicSimilarityEnabled = true))) }
            val base = CatalogTestProvider()
            val gate = CompletableDeferred<Unit>()
            var loads = 0
            val provider = object : MediaProvider by base {
                override val capabilities = base.capabilities.copy(supportsArtistFavorites = true, supportsSonicSimilarity = true)
                override suspend fun favoriteArtists(limit: Int) = listOf(artist.copy(favoritedAtIso8601 = "2026-02-02T00:00:00Z"))
                /** Comes after the favorites, so the hearts of this load are saved. */
                override suspend fun albumList(type: AlbumListType, limit: Int): List<Album> {
                    if (type == AlbumListType.Random && ++loads == 1 && ends == "overtaken") gate.await()
                    return emptyList()
                }
            }
            val saved = FakeSavedLibrary()
            saved.saveArtists("source", provider, listOf(artist))
            val registry = NaviampCoreMediaRegistry()
            var reload = launch {}
            val catalog = NaviampCoreCatalogController(store, { provider }, libraryLists = saved.refresher, mediaRegistry = registry)
            val home = NaviampCoreHomeController(store, { provider },
                NaviampCoreNavigationController(app.naviamp.app.NaviampNavigationController(), store,
                    NaviampCoreArtistNavigator { error("unused") }),
                NaviampCoreHomeDateSource { app.naviamp.domain.home.HomeDate(2026, 100) },
                supplementSource = { NaviampCoreHomeSupplement(sourceId = "source") },
                sonicDiscoverySource = NaviampCoreSonicHomeDiscoverySource { _, _ -> error("The sonic rows failed") }.takeIf { ends == "failed" },
                favorites = saved, onSavedArtistHeartsChanged = { reload = launch { catalog.reloadSavedArtists() } }, mediaRegistry = registry)
            catalog.refreshAfterConnection()

            val first = launch { home.refreshAfterConnection() }
            runCurrent()
            if (ends == "overtaken") home.refreshAfterConnection()
            gate.complete(Unit)
            first.join()
            reload.join()
            assertEquals(listOf(true), store.state.value.shell.library.artists.items.map { it.favoriteActive }, ends)
            assertEquals(ends == "failed", store.state.value.overlays.status?.message == app.naviamp.ui.NaviampStatusMessage.HomeFailed)
        }
    }

    /** Each page as of the time before the first one: a heart that was changed meanwhile is newer than all of them. */
    @Test
    fun aFullIndexRefreshSavesHeartsAsOfItsStart() = runTest {
        val times = mutableListOf<Long>()
        val saved = FakeSavedLibrary()
        val hearts = object : FavoriteRepository by saved {
            override suspend fun saveServerHearts(
                sourceId: String, kind: app.naviamp.domain.library.FavoriteKind, catalogKey: String,
                hearts: List<app.naviamp.domain.library.ServerHeart>, requestedAtEpochMillis: Long, hasAllFavorites: Boolean,
            ): Set<String> {
                times += requestedAtEpochMillis
                return saved.saveServerHearts(sourceId, kind, catalogKey, hearts, requestedAtEpochMillis, hasAllFavorites)
            }
        }
        val repository = CatalogIndexRepository().apply { favorites = hearts }
        var now = 1_000L
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun libraryTracksPage(request: MediaPageRequest) = tracksPage(request)
        }
        val controller = NaviampCoreCatalogController(NaviampCoreStateStore().apply { useSource("source") }, { provider },
            libraryIndex = repository, nowEpochMillis = { now++ })
        controller.refreshLocalLibraryIndex()
        assertTrue(times.size > 2)
        assertEquals(setOf(1_000L), times.toSet())
    }

    @Test
    fun anArtistsPopularTracksBringTheirHeartsUnlessTheServerWasSwitched() = runTest {
        val song = CatalogTestProvider().tracksPage(MediaPageRequest(0, 1)).items.first().copy(favoritedAtIso8601 = "2026-01-01T00:00:00Z")
        for (switches in listOf(false, true)) {
            val saved = FakeSavedLibrary()
            var source = "source"
            val provider = object : MediaProvider by CatalogTestProvider() {
                override val artistPopularTracksClient = object : app.naviamp.domain.popular.ArtistPopularTracksClient {
                    override val source = "test"
                    override suspend fun popularTracks(artist: Artist, limit: Int): app.naviamp.domain.popular.ArtistPopularTracksResult {
                        if (switches) source = "another"
                        return app.naviamp.domain.popular.ArtistPopularTracksResult(this.source,
                            listOf(ArtistPopularTrackCandidate("test", "1", 1, song.title)), mapOf("1" to song))
                    }
                }
            }
            providerArtistDiscoveryServices({ provider }, { source }, CatalogIndexRepository().apply { favorites = saved }, { 1L })
                .popularTracks("source", Artist(ArtistId("artist"), "Artist"), 10)
            assertEquals(if (switches) emptyMap() else mapOf(song.id.value to "2026-01-01T00:00:00Z"),
                saved.allFavorites("source", app.naviamp.domain.library.FavoriteKind.Track))
            assertEquals(emptyMap(), saved.allFavorites("another", app.naviamp.domain.library.FavoriteKind.Track))
        }
    }

    @Test
    fun failedTrackIndexRefreshCannotReportCompletedSync() = runTest {
        val repository = CatalogIndexRepository()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun libraryTracksPage(request: MediaPageRequest): MediaPage<Track> = error("Offline")
        }
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        val controller = NaviampCoreCatalogController(store, { provider }, libraryIndex = repository)
        assertFailsWith<IllegalStateException> { controller.refreshLocalLibraryIndex() }
        assertFalse(repository.syncCompleted)
        assertTrue(repository.tracks.isEmpty())
    }

    @Test
    fun sourceChangeCancelsOldFullIndexRefreshWithoutReportingSuccess() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repository = CatalogIndexRepository()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun libraryTracksPage(request: MediaPageRequest): MediaPage<Track> {
                gate.await()
                return tracksPage(request)
            }
        }
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "old")) }
        val controller = NaviampCoreCatalogController(store, { provider }, libraryIndex = repository)
        val refresh = launch { controller.refreshLocalLibraryIndex() }
        runCurrent()
        assertEquals(1, controller.librarySyncs.value, "it waits for the server between two writes")
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "new")) }
        gate.complete(Unit)
        refresh.join()
        assertEquals(0, controller.librarySyncs.value)
        assertTrue(refresh.isCancelled)
        assertFalse(repository.syncCompleted)
    }

    @Test
    fun explicitRefreshSignalsOnlyItsCatalogAfterLoadingAndEachTimeItCompletes() = runTest {
        val gate = CompletableDeferred<Unit>()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> {
                gate.await()
                return MediaPage(listOf(Album(AlbumId("new"), "New Album", "Artist", null, null)), 0, request.limit, false)
            }
        }
        val store = NaviampCoreStateStore()
        // The app's provider source returns a new decorator for each lookup.
        val controller = NaviampCoreCatalogController(store, { object : MediaProvider by provider {} })
        val select = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(select)
        val refresh = launch { controller.execute(NaviampCoreCommand.Library.Refresh) }
        runCurrent()
        assertEquals(0L, store.state.value.shell.library.albums.refreshGeneration)
        controller.dispatch(NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs))
        gate.complete(Unit)
        refresh.join()
        assertEquals(1L, store.state.value.shell.library.albums.refreshGeneration)
        assertEquals(0L, store.state.value.shell.library.songs.refreshGeneration)
        controller.dispatch(select)
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(listOf("new"), store.state.value.shell.library.albums.items.map { it.id })
        assertEquals(2L, store.state.value.shell.library.albums.refreshGeneration)
        controller.execute(NaviampCoreCommand.Library.LoadMore)
        controller.execute(select)
        assertEquals(2L, store.state.value.shell.library.albums.refreshGeneration)
    }

    @Test
    fun indexSyncsReportAlbumsAddedToTheCompleteCatalogWithoutMovingAutomaticLoads() = runTest {
        val saved = FakeSavedLibrary()
        var titles = listOf("Alpha", "Charlie")
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest) = MediaPage(
                titles.map { Album(AlbumId(it.lowercase()), it, "Artist", null, null) }, 0, request.limit, false)
        }
        val store = NaviampCoreStateStore().apply { useSource("source") }
        val controller = NaviampCoreCatalogController(store, { object : MediaProvider by provider {} },
            libraryLists = saved.refresher)
        val library = { store.state.value.shell.library.albums }
        val albums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(albums)
        controller.execute(albums)
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(1L, library().refreshGeneration)
        assertNull(library().addedItems)
        assertEquals(0L, library().addedItemsGeneration)

        titles = listOf("Delta", "Alpha", "Bravo", "Charlie")
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(listOf("alpha", "bravo", "charlie", "delta"), library().items.map { it.id })
        assertEquals(2L, library().refreshGeneration)
        assertEquals(listOf("bravo", "delta"), library().addedItems?.ids)
        assertEquals(1L, library().addedItemsGeneration)

        controller.execute(NaviampCoreCommand.Library.LoadMore)
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(listOf("bravo", "delta"), library().addedItems?.ids)
        assertEquals(1L, library().addedItemsGeneration)

        // Opening Albums when the list is due syncs in the background; it reports but never scrolls.
        // Bravo and Delta were never acknowledged, so the later sync keeps them in the report.
        titles = titles + "Echo"
        saved.now += 24 * 60 * 60 * 1000L
        controller.dispatch(albums)
        controller.execute(albums)
        assertEquals(listOf("bravo", "delta", "echo"), library().addedItems?.ids)
        assertEquals(2L, library().addedItemsGeneration)
        assertEquals(3L, library().refreshGeneration)

        // Seen additions leave the report one by one; the rest keep the notice alive.
        controller.execute(NaviampCoreCommand.Library.MarkAddedItemsSeen(NaviampLibraryView.Albums, setOf("delta", "zulu")))
        assertEquals(listOf("bravo", "echo"), library().addedItems?.ids)
        assertEquals(2L, library().addedItemsGeneration)

        // Acknowledging an older report must not clear additions it never showed.
        controller.dispatch(NaviampCoreCommand.Library.AcknowledgeAddedItems(NaviampLibraryView.Albums, 1L))
        assertEquals(listOf("bravo", "echo"), library().addedItems?.ids)
        controller.dispatch(NaviampCoreCommand.Library.AcknowledgeAddedItems(NaviampLibraryView.Albums, 2L))
        assertNull(library().addedItems)

        // Seen additions and ones the server removed drop out of the next report.
        titles = titles.minus("Bravo") + "Foxtrot"
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(listOf("foxtrot"), library().addedItems?.ids)
        assertEquals(3L, library().addedItemsGeneration)
        titles = titles.minus("Foxtrot") + "Golf"
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(listOf("golf"), library().addedItems?.ids)
    }

    @Test
    fun explicitRefreshReportsArtistsAddedToTheIndexedCatalogButNotTheFirstLoad() = runTest {
        var names = listOf("One")
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun artistsPage(request: MediaPageRequest): MediaPage<Artist> =
                MediaPage(names.map { Artist(ArtistId(it.lowercase()), it) }, 0, request.limit, false)
        }
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        val controller = NaviampCoreCatalogController(store, { object : MediaProvider by provider {} },
            libraryLists = FakeSavedLibrary().refresher)
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(listOf("one"), store.state.value.shell.library.artists.items.map { it.id })
        assertNull(store.state.value.shell.library.artists.addedItems)
        names = listOf("One", "Two")
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(listOf("two"), store.state.value.shell.library.artists.addedItems?.ids)
    }

    @Test
    fun pagedCatalogsAndSearchesDoNotReportAddedItems() = runTest {
        var titles = listOf("Alpha")
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest) = MediaPage(
                titles.map { Album(AlbumId(it.lowercase()), it, "Artist", null, null) }, 0, request.limit, false)
            override suspend fun searchAlbumsPage(query: String, request: MediaPageRequest) = MediaPage(
                titles.map { Album(AlbumId(it.lowercase()), it, "Artist", null, null) }, 0, request.limit, false)
        }
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, { object : MediaProvider by provider {} })
        val albums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(albums)
        controller.execute(albums)
        titles = listOf("Alpha", "Bravo")
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(listOf("alpha", "bravo"), store.state.value.shell.library.albums.items.map { it.id })
        assertEquals(1L, store.state.value.shell.library.albums.refreshGeneration)
        assertNull(store.state.value.shell.library.albums.addedItems)
        val query = NaviampCoreCommand.Library.ChangeQuery("a")
        controller.dispatch(query)
        controller.execute(query)
        titles = listOf("Alpha", "Bravo", "Charlie")
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(2L, store.state.value.shell.library.albums.refreshGeneration)
        assertNull(store.state.value.shell.library.albums.addedItems)
    }

    @Test
    fun failedRefreshStillSignalsTheTopButSourceResetRejectsAnOldRefresh() = runTest {
        val store = NaviampCoreStateStore()
        val failing = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> = error("Offline")
        }
        var provider: MediaProvider = failing
        val controller = NaviampCoreCatalogController(store, { provider })
        controller.dispatch(NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums))
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(1L, store.state.value.shell.library.albums.refreshGeneration)
        val gate = CompletableDeferred<Unit>()
        provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> {
                gate.await()
                return MediaPage(emptyList(), 0, request.limit, false)
            }
        }
        val refresh = launch { controller.execute(NaviampCoreCommand.Library.Refresh) }
        runCurrent()
        controller.resetForSourceChange()
        gate.complete(Unit)
        refresh.join()
        assertEquals(0L, store.state.value.shell.library.albums.refreshGeneration)
    }

    @Test
    fun cachedArtistsAndPagedSongsCoexistAfterConnection() = runTest {
        val saved = FakeSavedLibrary()
        val provider = CatalogTestProvider()
        saved.saveArtists("source", provider, listOf(Artist(ArtistId("cached"), "Cached Artist")))
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        val controller = NaviampCoreCatalogController(store, { provider }, libraryLists = saved.refresher)

        controller.refreshAfterConnection()
        assertEquals(listOf("cached"), store.state.value.shell.library.artists.items.map { it.id })
        assertTrue(provider.artistPageOffsets.isEmpty())
        val songs = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs)
        controller.dispatch(songs)
        controller.execute(songs)
        assertTrue(store.state.value.shell.library.songs.tracks.isNotEmpty())
        assertEquals(listOf("cached"), store.state.value.shell.library.artists.items.map { it.id })
    }

    @Test
    fun staleCompleteArtistRefreshCannotReplaceTheNewSourceCache() = runTest {
        val gate = CompletableDeferred<Unit>()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun artistsPage(request: MediaPageRequest): MediaPage<Artist> {
                gate.await()
                return MediaPage(listOf(Artist(ArtistId("stale"), "Stale")), request.offset, request.limit, false)
            }
        }
        val saved = FakeSavedLibrary()
        saved.saveArtists("old", provider, listOf(Artist(ArtistId("cached"), "Cached")))
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "old")) }
        val controller = NaviampCoreCatalogController(store, { provider }, libraryLists = saved.refresher)
        val refresh = launch { controller.execute(NaviampCoreCommand.Library.Refresh) }
        runCurrent()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "new")) }
        controller.resetForSourceChange()
        gate.complete(Unit)
        refresh.join()
        assertEquals(listOf("cached"), saved.ids("old", LibraryListKind.Artists))
        assertTrue(store.state.value.shell.library.artists.items.isEmpty())
    }

    @Test
    fun offsetLookupCannotOvertakeANewerLetterOrCrossSources() = runTest {
        val gate = CompletableDeferred<Unit>()
        val backing = CatalogTestProvider().apply { alphabeticalJumpOffset = 20; alphabeticalJumpTitle = "S Song" }
        val provider = object : MediaProvider by backing {
            override suspend fun alphabeticalLibraryOffset(kind: AlphabeticalLibraryKind, letter: Char): Int? {
                if (letter == 'M') gate.await()
                return if (letter == 'M') 10 else 20
            }
        }
        var active: MediaProvider = provider
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, { active })
        val songs = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs)
        controller.dispatch(songs)
        controller.execute(songs)
        val old = launch { controller.execute(NaviampCoreCommand.Library.JumpToLetter('M')) }
        runCurrent()
        controller.execute(NaviampCoreCommand.Library.JumpToLetter('S'))
        gate.complete(Unit)
        old.join()
        assertEquals(listOf(0, 20), backing.trackPageOffsets)
        assertEquals('S', store.state.value.shell.library.jumpRequest?.letter)

        val secondGate = CompletableDeferred<Unit>()
        active = object : MediaProvider by backing {
            override suspend fun alphabeticalLibraryOffset(kind: AlphabeticalLibraryKind, letter: Char): Int? {
                secondGate.await()
                return 99
            }
        }
        val stale = launch { controller.execute(NaviampCoreCommand.Library.JumpToLetter('Z')) }
        runCurrent()
        active = object : MediaProvider by backing { override val cacheNamespace = "different-source" }
        secondGate.complete(Unit)
        stale.join()
        assertEquals(listOf(0, 20), backing.trackPageOffsets)
    }

    @Test
    fun failedFallbackPageStopsInsteadOfRetryingAThousandTimes() = runTest {
        var calls = 0
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun tracksPage(request: MediaPageRequest): MediaPage<Track> {
                calls++
                error("offline")
            }
        }
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, { provider })
        controller.dispatch(NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs))
        controller.execute(NaviampCoreCommand.Library.JumpToLetter('Z'))
        assertEquals(1, calls)
        assertNull(store.state.value.shell.library.jumpRequest)
        assertNull(store.state.value.shell.library.songs.pendingJump)
    }

    @Test
    fun changingTheSharedSearchFieldExecutesAProviderSearch() = runTest {
        val provider = CatalogTestProvider()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, NaviampCoreMediaProviderSource { provider })
        val command = NaviampCoreCommand.Search.ChangeQuery("Canibus")

        assertEquals(NaviampCoreImmediateCommandResult.Deferred, controller.dispatch(command))
        controller.execute(command)

        assertEquals(listOf("Canibus"), provider.searchQueries)
        assertEquals("Canibus", store.state.value.shell.search.results.artists.single().title)
    }

    @Test
    fun searchPublishesMappedProviderResultsAndCommonStatus() = runTest {
        val provider = CatalogTestProvider()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, NaviampCoreMediaProviderSource { provider })
        controller.dispatch(NaviampCoreCommand.Search.ChangeQuery("  ambient  "))

        controller.execute(NaviampCoreCommand.Search.Submit)

        val search = store.state.value.shell.search
        assertEquals("ambient", provider.searchQueries.single())
        assertEquals("ambient", search.results.artists.single().title)
        assertEquals(app.naviamp.domain.provider.SearchStatus.Matches(1), search.status)
        assertFalse(search.searching)
    }

    @Test
    fun staleSearchCannotOverwriteANewerResult() = runTest {
        val firstSearchGate = CompletableDeferred<Unit>()
        val provider = CatalogTestProvider(firstSearchGate)
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, NaviampCoreMediaProviderSource { provider })
        controller.dispatch(NaviampCoreCommand.Search.ChangeQuery("first"))
        val first = launch { controller.execute(NaviampCoreCommand.Search.Submit) }
        runCurrent()
        controller.dispatch(NaviampCoreCommand.Search.ChangeQuery("second"))
        val second = launch { controller.execute(NaviampCoreCommand.Search.Submit) }
        second.join()
        firstSearchGate.complete(Unit)
        first.join()

        assertEquals("second", store.state.value.shell.search.results.artists.single().title)
    }

    @Test
    fun libraryRefreshAndLoadMoreOwnPagingAndDeduplication() = runTest {
        val provider = CatalogTestProvider()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { provider },
            libraryPageSize = 2,
        )

        controller.execute(NaviampCoreCommand.Library.Refresh)
        controller.execute(NaviampCoreCommand.Library.LoadMore)

        assertEquals(listOf("artist-1", "artist-2", "artist-3"), store.state.value.shell.library.artists.items.map { it.id })
        assertFalse(store.state.value.shell.library.artists.syncStatus.isSyncing)
        assertNull(store.state.value.shell.library.artists.syncStatus.message)
        assertEquals(listOf(0, 2), provider.artistPageOffsets)
    }

    @Test
    fun fullLibraryRefreshAlsoRefreshesTheSourceGenreInventory() = runTest {
        var refreshes = 0
        val provider = CatalogTestProvider()
        val controller = NaviampCoreCatalogController(
            stateStore = NaviampCoreStateStore(),
            providerSource = NaviampCoreMediaProviderSource { provider },
            libraryGenreRefresh = NaviampCoreLibraryGenreRefreshPort { refreshes += 1 },
        )

        controller.execute(NaviampCoreCommand.Library.Refresh)
        controller.execute(NaviampCoreCommand.Library.LoadMore)

        assertEquals(1, refreshes)
    }

    @Test
    fun genreInventoryFailureDoesNotHideTheBrowsableLibrary() = runTest {
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { CatalogTestProvider() },
            libraryGenreRefresh = NaviampCoreLibraryGenreRefreshPort { error("genre endpoint unavailable") },
        )

        controller.execute(NaviampCoreCommand.Library.Refresh)

        assertEquals(listOf("artist-1", "artist-2", "artist-3"), store.state.value.shell.library.artists.items.map { it.id })
        assertNull(store.state.value.shell.library.artists.syncStatus.message)
    }

    @Test
    fun libraryQueryUsesProviderPagingSearchAndJumpIntentStaysInCore() = runTest {
        val provider = CatalogTestProvider()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, NaviampCoreMediaProviderSource { provider })

        controller.dispatch(NaviampCoreCommand.Library.ChangeQuery("three"))
        controller.execute(NaviampCoreCommand.Library.Refresh)
        controller.execute(NaviampCoreCommand.Library.JumpToLetter('t'))

        assertEquals(listOf("artist-3"), store.state.value.shell.library.artists.items.map { it.id })
        assertEquals('T', store.state.value.shell.library.jumpRequest?.letter)
        assertEquals(1L, store.state.value.shell.library.jumpRequest?.generation)
    }

    @Test
    fun alphabetJumpLoadsPagesUntilTheRequestedRangeIsAvailable() = runTest {
        val provider = CatalogTestProvider()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { provider },
            libraryPageSize = 1,
        )
        controller.execute(NaviampCoreCommand.Library.Refresh)

        controller.execute(NaviampCoreCommand.Library.JumpToLetter('Z'))

        assertEquals(listOf("artist-1", "artist-2", "artist-3"), store.state.value.shell.library.artists.items.map { it.id })
        assertEquals(listOf(0, 0, 1, 2), provider.artistPageOffsets)
        assertNull(store.state.value.shell.library.jumpRequest, "No artist has this letter or a later one")
        controller.execute(NaviampCoreCommand.Library.JumpToLetter('T'))
        assertEquals(1, store.state.value.shell.library.jumpRequest?.index)
    }

    @Test
    fun albumFallbackJumpContinuesPastUnicodeSymbolsAndNumbers() = runTest {
        val titles = listOf("â€™90s Rock Essentials", "25", "G I R L")
        val offsets = mutableListOf<Int>()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> {
                offsets += request.offset
                val items = titles.drop(request.offset).take(request.limit).map {
                    Album(AlbumId(it), it, "Artist", null, null)
                }
                return MediaPage(items, request.offset, request.limit,
                    request.offset + items.size < titles.size)
            }
        }
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, NaviampCoreMediaProviderSource { provider }, libraryPageSize = 1)
        val albums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(albums)
        controller.execute(albums)
        controller.execute(NaviampCoreCommand.Library.JumpToLetter('G'))
        assertEquals(listOf(0, 0, 1, 2), offsets)
        assertEquals(titles, store.state.value.shell.library.albums.items.map { it.title })
        assertEquals('G', store.state.value.shell.library.jumpRequest?.letter)
        assertNull(store.state.value.shell.library.albums.pendingJump)
    }

    @Test
    fun albumFallbackDoesNotMistakeArticleSortedTitlesForTheRequestedRange() = runTest {
        val titles = listOf("25", "Les AnnÃ©es 80", "The Aquabats!", "Another Album", "G I R L", "Generationwhy")
        val offsets = mutableListOf<Int>()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> {
                offsets += request.offset
                val items = titles.drop(request.offset).take(request.limit).map {
                    Album(AlbumId(it), it, "Artist", null, null)
                }
                return MediaPage(items, request.offset, request.limit, request.offset + items.size < titles.size)
            }
        }
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, NaviampCoreMediaProviderSource { provider }, libraryPageSize = 3)
        val albums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(albums)
        controller.execute(albums)
        controller.execute(NaviampCoreCommand.Library.JumpToLetter('G'))
        assertEquals(listOf(0, 0, 3), offsets)
        val loaded = store.state.value.shell.library.albums.items.map { it.title }
        assertEquals(titles, loaded)
        assertEquals(4, app.naviamp.domain.library.libraryLetterJumpIndex(loaded, 'G'))
        assertEquals('G', store.state.value.shell.library.jumpRequest?.letter)
    }

    @Test
    fun indexedAlbumsBrowseAndJumpFromCacheButSearchUsesServerMatches() = runTest {
        val saved = FakeSavedLibrary()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var requests = 0
        val searchQueries = mutableListOf<String>()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> {
                requests++
                gate.await()
                return MediaPage(listOf("The Aquabats!", "G I R L", "25").map {
                    Album(AlbumId(it), it, "Artist", null, null)
                }, 0, request.limit, false)
            }
            override suspend fun searchAlbumsPage(query: String, request: MediaPageRequest): MediaPage<Album> {
                searchQueries += query
                return MediaPage(listOf(Album(AlbumId("G I R L"), "G I R L", "Artist", null, null)),
                    request.offset, request.limit, false)
            }
        }
        val store = NaviampCoreStateStore().apply { useSource("source") }
        val controller = NaviampCoreCatalogController(store, NaviampCoreMediaProviderSource { provider }, libraryLists = saved.refresher)
        val albums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(albums)
        val loading = launch { controller.execute(albums) }
        runCurrent()
        controller.execute(NaviampCoreCommand.Library.JumpToLetter('G'))
        assertEquals('G', store.state.value.shell.library.albums.pendingJump)
        gate.complete(Unit)
        loading.join()
        assertEquals(listOf("25", "G I R L", "The Aquabats!"), store.state.value.shell.library.albums.items.map { it.title })
        assertEquals('G', store.state.value.shell.library.jumpRequest?.letter)
        val query = NaviampCoreCommand.Library.ChangeQuery("girl")
        controller.dispatch(query)
        controller.execute(query)
        assertEquals(listOf("girl"), searchQueries)
        assertEquals("girl", store.state.value.shell.library.albums.resultsQuery)
        assertEquals(listOf("G I R L"), store.state.value.shell.library.albums.items.map { it.title })
        val artists = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Artists)
        controller.dispatch(artists)
        controller.execute(artists)
        controller.dispatch(albums)
        controller.execute(albums)
        assertEquals(listOf("G I R L"), store.state.value.shell.library.albums.items.map { it.title })
        assertEquals(listOf("girl"), searchQueries)
        controller.execute(NaviampCoreCommand.Library.LoadMore)
        controller.execute(NaviampCoreCommand.Library.JumpToLetter('T'))
        assertEquals(1, requests)
        val clear = NaviampCoreCommand.Library.ChangeQuery("")
        controller.dispatch(clear)
        controller.execute(clear)
        assertEquals(listOf("25", "G I R L", "The Aquabats!"), store.state.value.shell.library.albums.items.map { it.title })
        val restartedStore = NaviampCoreStateStore().apply { useSource("source") }
        val restarted = NaviampCoreCatalogController(restartedStore, NaviampCoreMediaProviderSource { provider }, libraryLists = saved.refresher)
        restarted.dispatch(albums)
        restarted.execute(albums)
        assertEquals(1, requests)
        assertEquals(store.state.value.shell.library.albums.items, restartedStore.state.value.shell.library.albums.items)
        restarted.execute(NaviampCoreCommand.Library.Refresh)
        assertEquals(2, requests)
        assertEquals(1L, restartedStore.state.value.shell.library.albums.refreshGeneration)
    }

    @Test
    fun indexedAlbumsCanSortByDateAddedAndDisableAlphabeticalJumping() = runTest {
        val saved = FakeSavedLibrary()
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest) = MediaPage(
                listOf(
                    Album(AlbumId("old"), "Alpha", "Artist", null, "2026-09-01T00:00:00Z"),
                    Album(AlbumId("new"), "Zulu", "Artist", null, "2026-09-15T00:00:00Z"),
                    Album(AlbumId("missing"), "Beta", "Artist", null, null),
                ),
                0,
                request.limit,
                false,
            )
        }
        val store = NaviampCoreStateStore().apply { useSource("source") }
        val changes = mutableListOf<LibraryAlbumSortOrder>()
        val controller = NaviampCoreCatalogController(
            store,
            NaviampCoreMediaProviderSource { provider },
            libraryLists = saved.refresher,
            onLibraryAlbumSortOrderChanged = changes::add,
        )
        val selectAlbums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(selectAlbums)
        controller.execute(selectAlbums)

        val byDate = NaviampCoreCommand.Library.ChangeAlbumSortOrder(LibraryAlbumSortOrder.RecentlyAdded)
        controller.dispatch(byDate)
        controller.execute(byDate)
        controller.execute(NaviampCoreCommand.Library.JumpToLetter('Z'))

        assertEquals(listOf("Zulu", "Alpha", "Beta"), store.state.value.shell.library.albums.items.map { it.title })
        assertEquals(LibraryAlbumSortOrder.RecentlyAdded, store.state.value.shell.library.albums.albumSortOrder)
        assertEquals(listOf(LibraryAlbumSortOrder.RecentlyAdded), changes)
        assertEquals(null, store.state.value.shell.library.jumpRequest)
    }

    @Test
    fun songAlphabetJumpUsesTheProvidersGlobalCatalogOffset() = runTest {
        val provider = CatalogTestProvider().apply {
            alphabeticalJumpOffset = 12_345
            alphabeticalJumpTitle = "M Song"
        }
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { provider },
            libraryPageSize = 25,
        )
        val songs = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs)
        controller.dispatch(songs)
        controller.execute(songs)

        controller.execute(NaviampCoreCommand.Library.JumpToLetter('m'))

        assertEquals(AlphabeticalLibraryKind.Tracks, provider.alphabeticalJumpKind)
        assertEquals('M', provider.alphabeticalJumpLetter)
        assertEquals(listOf(0, 12_345), provider.trackPageOffsets)
        assertEquals(listOf("M Song"), store.state.value.shell.library.songs.tracks.map { it.title })
        assertEquals('M', store.state.value.shell.library.jumpRequest?.letter)
    }

    @Test
    fun albumAlphabetJumpUsesTheProvidersGlobalCatalogOffset() = runTest {
        val provider = CatalogTestProvider().apply {
            alphabeticalJumpOffset = 8_765
            alphabeticalJumpTitle = "M Album"
        }
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { provider },
            libraryPageSize = 25,
        )
        val albums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(albums)
        controller.execute(albums)

        controller.execute(NaviampCoreCommand.Library.JumpToLetter('m'))

        assertEquals(AlphabeticalLibraryKind.Albums, provider.alphabeticalJumpKind)
        assertEquals('M', provider.alphabeticalJumpLetter)
        assertEquals(listOf(0, 8_765), provider.albumPageOffsets)
        assertEquals(listOf("M Album"), store.state.value.shell.library.albums.items.map { it.title })
    }

    @Test
    fun missingProviderProducesSharedDisconnectedState() = runTest {
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, NaviampCoreMediaProviderSource { null })
        controller.dispatch(NaviampCoreCommand.Search.ChangeQuery("query"))

        controller.execute(NaviampCoreCommand.Search.Submit)
        controller.execute(NaviampCoreCommand.Library.Refresh)

        assertEquals(app.naviamp.domain.provider.SearchStatus.Disconnected, store.state.value.shell.search.status)
        assertEquals(app.naviamp.ui.NaviampLibraryStatus.Disconnected, store.state.value.shell.library.artists.syncStatus.message)
    }

    @Test
    fun switchingViewsLoadsAlbumsAndSongsWithIndependentQueriesAndPaging() = runTest {
        val provider = CatalogTestProvider()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { provider },
            libraryPageSize = 1,
        )

        val albums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(albums)
        controller.execute(albums)
        controller.execute(NaviampCoreCommand.Library.LoadMore)
        val albumQuery = NaviampCoreCommand.Library.ChangeQuery("Second")
        controller.dispatch(albumQuery)
        controller.execute(albumQuery)

        val songs = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs)
        controller.dispatch(songs)
        controller.execute(songs)

        val library = store.state.value.shell.library
        assertEquals(NaviampLibraryView.Songs, library.selectedView)
        assertEquals("Second", library.albums.query)
        assertEquals(listOf("album-2"), library.albums.items.map { it.id })
        assertEquals(listOf("track-2"), library.songs.tracks.map { it.id })
        assertEquals(listOf(0, 1, 0), provider.albumPageOffsets)
        assertEquals(listOf(0), provider.trackPageOffsets)
    }

    @Test
    fun librarySearchIsScopedToTheSelectedView() = runTest {
        val provider = CatalogTestProvider()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, NaviampCoreMediaProviderSource { provider })

        val artistQuery = NaviampCoreCommand.Library.ChangeQuery("One")
        controller.dispatch(artistQuery)
        controller.execute(artistQuery)
        val albums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(albums)
        controller.execute(albums)
        val albumQuery = NaviampCoreCommand.Library.ChangeQuery("Second")
        controller.dispatch(albumQuery)
        controller.execute(albumQuery)
        val songs = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs)
        controller.dispatch(songs)
        controller.execute(songs)
        val songQuery = NaviampCoreCommand.Library.ChangeQuery("First")
        controller.dispatch(songQuery)
        controller.execute(songQuery)

        assertEquals(listOf("One"), provider.artistSearchQueries)
        assertEquals(listOf("Second"), provider.albumSearchQueries)
        assertEquals(listOf("First"), provider.trackSearchQueries)
        assertEquals("One", store.state.value.shell.library.artists.query)
        assertEquals("Second", store.state.value.shell.library.albums.query)
        assertEquals("First", store.state.value.shell.library.songs.query)
        assertEquals("One", store.state.value.shell.library.artists.resultsQuery)
        assertEquals("Second", store.state.value.shell.library.albums.resultsQuery)
        assertEquals("First", store.state.value.shell.library.songs.resultsQuery)
    }

    @Test
    fun changingViewRejectsThePreviousViewsLateResponse() = runTest {
        val albumGate = CompletableDeferred<Unit>()
        val provider = CatalogTestProvider(albumPageGate = albumGate)
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(store, NaviampCoreMediaProviderSource { provider })
        val albums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        controller.dispatch(albums)
        val albumLoad = launch { controller.execute(albums) }
        runCurrent()

        val songs = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs)
        controller.dispatch(songs)
        controller.execute(songs)
        albumGate.complete(Unit)
        albumLoad.join()

        assertEquals(NaviampLibraryView.Songs, store.state.value.shell.library.selectedView)
        assertEquals(emptyList(), store.state.value.shell.library.albums.items)
        assertEquals(listOf("track-1", "track-2"), store.state.value.shell.library.songs.tracks.map { it.id })
    }

    @Test
    fun songsAreAlphabetizedAsAdditionalPagesLoad() = runTest {
        val provider = CatalogTestProvider()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreCatalogController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { provider },
            libraryPageSize = 1,
        )

        val songs = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs)
        controller.dispatch(songs)
        controller.execute(songs)
        assertEquals(listOf("Second Song"), store.state.value.shell.library.songs.tracks.map { it.title })

        controller.execute(NaviampCoreCommand.Library.LoadMore)
        assertEquals(listOf("First Song", "Second Song"), store.state.value.shell.library.songs.tracks.map { it.title })
    }
}

internal class CatalogTestProvider(
    private val firstSearchGate: CompletableDeferred<Unit>? = null,
    private val emptyContinuingPage: Boolean = false,
    private val albumPageGate: CompletableDeferred<Unit>? = null,
) : MediaProvider {
    override val id = ProviderId("test")
    override val displayName = "Test"
    override val capabilities = ProviderCapabilities(
        supportsStreamingTranscode = false,
        supportsDownloadTranscode = false,
        supportsArtistRadio = false,
        supportsAlbumRadio = false,
        supportsTrackRadio = false,
        supportsArtistFavorites = true,
    )
    val searchQueries = mutableListOf<String>()
    val artistPageOffsets = mutableListOf<Int>()
    val albumPageOffsets = mutableListOf<Int>()
    val trackPageOffsets = mutableListOf<Int>()
    val artistSearchQueries = mutableListOf<String>()
    val albumSearchQueries = mutableListOf<String>()
    val trackSearchQueries = mutableListOf<String>()
    var alphabeticalJumpOffset: Int? = null
    var alphabeticalJumpTitle: String? = null
    var alphabeticalJumpKind: AlphabeticalLibraryKind? = null
    var alphabeticalJumpLetter: Char? = null
    private val libraryArtists = listOf(
        artist("artist-1", "One"),
        artist("artist-2", "Two"),
        artist("artist-3", "Three"),
    )
    private val libraryAlbums = listOf(
        Album(AlbumId("album-1"), "First Album", "One", null, null),
        Album(AlbumId("album-2"), "Second Album", "Two", null, null),
    )
    private val libraryTracks = listOf(
        track("track-2", "Second Song"),
        track("track-1", "First Song"),
    )

    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<app.naviamp.domain.Album>()
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("Not used")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("Not used")
    override suspend fun artists(limit: Int) = libraryArtists.take(limit)
    override suspend fun artistsPage(request: MediaPageRequest): MediaPage<Artist> {
        artistPageOffsets += request.offset
        if (emptyContinuingPage) {
            return MediaPage(emptyList(), request.offset, request.limit, hasMore = true)
        }
        val items = libraryArtists.drop(request.offset).take(request.limit)
        return MediaPage(items, request.offset, request.limit, request.offset + items.size < libraryArtists.size)
    }

    override suspend fun searchArtistsPage(query: String, request: MediaPageRequest): MediaPage<Artist> {
        artistSearchQueries += query
        val items = libraryArtists.filter { it.name.contains(query, ignoreCase = true) }
        return MediaPage(items, request.offset, request.limit, hasMore = false)
    }

    override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> {
        albumPageGate?.await()
        albumPageOffsets += request.offset
        if (request.offset == alphabeticalJumpOffset) {
            val title = requireNotNull(alphabeticalJumpTitle)
            return MediaPage(
                listOf(Album(AlbumId("jump-album"), title, "Artist", null, null)),
                request.offset,
                request.limit,
                hasMore = true,
            )
        }
        val items = libraryAlbums.drop(request.offset).take(request.limit)
        return MediaPage(items, request.offset, request.limit, request.offset + items.size < libraryAlbums.size)
    }

    override suspend fun searchAlbumsPage(query: String, request: MediaPageRequest): MediaPage<Album> {
        albumSearchQueries += query
        albumPageOffsets += request.offset
        val items = libraryAlbums.filter { it.title.contains(query, ignoreCase = true) }
        return MediaPage(items, request.offset, request.limit, hasMore = false)
    }

    override suspend fun tracks(limit: Int) = libraryTracks.take(limit)
    override suspend fun tracksPage(request: MediaPageRequest): MediaPage<Track> {
        trackPageOffsets += request.offset
        if (request.offset == alphabeticalJumpOffset) {
            val title = requireNotNull(alphabeticalJumpTitle)
            return MediaPage(listOf(track("jump-track", title)), request.offset, request.limit, hasMore = true)
        }
        val items = libraryTracks.drop(request.offset).take(request.limit)
        return MediaPage(items, request.offset, request.limit, request.offset + items.size < libraryTracks.size)
    }

    override suspend fun alphabeticalLibraryOffset(kind: AlphabeticalLibraryKind, letter: Char): Int? {
        alphabeticalJumpKind = kind
        alphabeticalJumpLetter = letter
        return alphabeticalJumpOffset
    }

    override suspend fun searchTracksPage(query: String, request: MediaPageRequest): MediaPage<Track> {
        trackSearchQueries += query
        trackPageOffsets += request.offset
        val items = libraryTracks.filter { it.title.contains(query, ignoreCase = true) }
        return MediaPage(items, request.offset, request.limit, hasMore = false)
    }
    override suspend fun search(query: String, limit: Int): MediaSearchResults {
        searchQueries += query
        if (query == "first") firstSearchGate?.await()
        return MediaSearchResults(artists = listOf(artist("search-$query", query)))
    }

    override suspend fun streamUrl(request: StreamRequest) = "https://stream.example"
    override fun coverArtUrl(coverArtId: String) = "https://art.example/$coverArtId"

    private fun artist(id: String, name: String) = Artist(ArtistId(id), name)

    private fun track(id: String, title: String) = Track(
        id = TrackId(id),
        title = title,
        artistName = "Artist",
        albumTitle = "Album",
        durationSeconds = 180,
        coverArtId = null,
        audioInfo = null,
        replayGain = null,
    )
}

internal class CatalogIndexRepository : LocalLibraryIndexRepository {
        var syncStarted = false
            private set
        var syncCompleted = false
            private set
        val artists = mutableListOf<Artist>()
        val albums = mutableListOf<Album>()
        val tracks = mutableListOf<Track>()
        var trackDetailAlbumWrites = 0
            private set
        var checkedScanSignature: String? = null
            private set
        var genres = emptyList<Genre>()
            private set
        override var favorites: FavoriteRepository? = null

        override fun mediaSource(sourceId: String) =
            null

        override fun markLibraryScanChecked(sourceId: String, signature: String) {
            checkedScanSignature = signature
        }

        override fun markLibrarySyncStarted(sourceId: String) {
            syncStarted = true
        }

        override fun markLibrarySyncCompleted(sourceId: String) {
            syncCompleted = true
        }

        override fun upsertLibraryArtists(sourceId: String, artists: List<Artist>) {
            this.artists += artists
        }

        override fun upsertLibraryAlbums(sourceId: String, albums: List<Album>) {
            if (albums.size == 1) trackDetailAlbumWrites += 1
            this.albums += albums
        }

        var pruned = false
        override fun pruneLibraryTracks(sourceId: String, retainedIds: Set<TrackId>) { pruned = true }
        override fun upsertLibraryTracks(sourceId: String, tracks: List<Track>) {
            this.tracks += tracks
        }

        override fun replaceLibraryGenreInventory(sourceId: String, genres: List<Genre>) {
            this.genres = genres
        }

        override fun libraryTracksForSmartPlaylistPreview(sourceId: String): List<Track> = tracks.toList()

        override fun librarySnapshot(sourceId: String, limit: Long, offset: Long): LibrarySnapshot =
            LibrarySnapshot(artists = artists.toList())

        override fun searchLibrary(sourceId: String, query: String, limit: Long, offset: Long): LibrarySnapshot =
            LibrarySnapshot(artists = artists.toList())

        override fun randomLibraryTrackForAlbum(sourceId: String, albumId: AlbumId): Track? =
            null

        override fun libraryTracksForAlbum(sourceId: String, albumId: AlbumId, limit: Long): List<Track> =
            emptyList()

        override fun randomLibraryTrackForArtist(sourceId: String, artistId: ArtistId): Track? =
            null

        override fun libraryTracksForArtist(sourceId: String, artistId: ArtistId, limit: Long): List<Track> =
            emptyList()

        override fun libraryTracksForArtistName(sourceId: String, artistName: String, limit: Long): List<Track> =
            emptyList()

        override fun relatedLibraryTracks(sourceId: String, track: Track, limit: Long): List<Track> =
            emptyList()

        override fun libraryIndexStats(sourceId: String): LibraryIndexStats =
            LibraryIndexStats(artistCount = artists.size.toLong(), albumCount = albums.size.toLong(), trackCount = tracks.size.toLong())

        override fun libraryAlbumYears(sourceId: String): List<LibraryAlbumYear> =
            emptyList()

        override fun clearLibraryData(sourceId: String?) = Unit

        override fun artistPopularTracks(
            sourceId: String,
            artistId: ArtistId,
            source: String,
        ): List<ArtistPopularTrackMatch> =
            emptyList()

        override fun replaceArtistPopularTracks(
            sourceId: String,
            artistId: ArtistId,
            source: String,
            candidates: List<ArtistPopularTrackCandidate>,
            matchedTracksBySourceTrackId: Map<String, Track>,
            fetchedAtEpochMillis: Long,
        ) = Unit
    }
