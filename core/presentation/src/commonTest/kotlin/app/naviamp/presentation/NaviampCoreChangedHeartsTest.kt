package app.naviamp.presentation

import app.naviamp.app.NaviampLivePlaybackController
import app.naviamp.app.NaviampLivePlaybackState
import app.naviamp.app.NaviampNavigationController
import app.naviamp.app.NaviampPlaybackQueueCoordinator
import app.naviamp.app.NaviampRecentRadioStreamController
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.cache.EmptyOfflinePlaylistRepository
import app.naviamp.domain.cache.OfflinePlaylistRepository
import app.naviamp.domain.cache.OfflinePlaylistSnapshot
import app.naviamp.domain.home.HomeAlbumYear
import app.naviamp.domain.home.HomeDate
import app.naviamp.domain.home.HomeLibraryRepository
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteCheckTimes
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.media.ArtistDiscography
import app.naviamp.domain.popular.ArtistPopularTrackCandidate
import app.naviamp.domain.popular.ArtistPopularTrackMatch
import app.naviamp.domain.popular.ArtistPopularTracksLookup
import app.naviamp.domain.provider.AlbumListType
import app.naviamp.domain.provider.MediaPage
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.sonichome.SonicHomeDiscoveryRow
import app.naviamp.domain.sonichome.SonicHomeDiscoveryRowId
import app.naviamp.domain.sonichome.SonicHomeDiscoveryRows
import app.naviamp.ui.NaviampAppShellUiState
import app.naviamp.ui.NaviampArtistAlbumCommand
import app.naviamp.ui.NaviampArtistMediaCommand
import app.naviamp.ui.NaviampLibraryView
import app.naviamp.ui.NaviampPlaylistMediaCommand
import app.naviamp.ui.NaviampShellConnectionUi
import app.naviamp.ui.NaviampTrackPlaylistMembershipUi
import app.naviamp.ui.SharedHomeCollectionPageUi
import app.naviamp.ui.SharedMediaItemKind
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.SharedTrackRowUi
import app.naviamp.ui.albumActionRequest
import app.naviamp.ui.artistActionRequest
import app.naviamp.ui.playlistActionRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val Now = "2026-12-31T00:00:00Z"
private const val Old = "2026-01-01T00:00:00Z"
private val Kinds = FavoriteKind.entries

/** Every item of these pages has this ID, whatever its kind, and a heart must still reach only its own kind. */
private const val Id = "item"

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreChangedHeartsTest {
    private val track = nowPlayingTrack(Id)

    /** Has the old hearts: what it says was on its way when they changed. */
    private inner class Server : MediaProvider by NowPlayingTestProvider() {
        /** Of every item, also in what was saved of it earlier. */
        var heart: String? = null
        val album get() = Album(AlbumId(Id), "Album", "Artist", null, null, favoritedAtIso8601 = heart)
        val artist get() = Artist(ArtistId(Id), "Artist", heart)
        val track get() = this@NaviampCoreChangedHeartsTest.track.copy(favoritedAtIso8601 = heart)
        var requests = 0
        var beforeAnswer: suspend () -> Unit = {}
        var libraryTracks: List<Track>? = null
        var hasMorePages = false
        override val capabilities = NowPlayingTestProvider().capabilities.copy(supportsSonicSimilarity = true, supportsArtistDiscography = true)

        private suspend fun <T> answer(value: T): T {
            requests++
            beforeAnswer()
            return value
        }

        override suspend fun album(albumId: AlbumId) =
            answer(AlbumDetails(album, listOf(track.copy(discNumber = 1), nowPlayingTrack("other").copy(discNumber = 2))))
        override suspend fun artist(artistId: ArtistId) = answer(ArtistDetails(artist, listOf(album)))
        override suspend fun artistDiscography(artistId: ArtistId) = answer(
            ArtistDiscography(ArtistDetails(artist, listOf(album)), appearanceAlbums = listOf(album), appearanceTracks = listOf(track)))
        override suspend fun artists(limit: Int) = answer(listOf(artist))
        override suspend fun albumList(type: AlbumListType, limit: Int) = answer(listOf(album))
        override suspend fun search(query: String, limit: Int) = answer(MediaSearchResults(listOf(artist), listOf(album), listOf(track)))
        override suspend fun playlistTracks(playlistId: String) = answer(listOf(track))
        override suspend fun playlists(limit: Int) = answer(listOf(Playlist("playlist", "Playlist", 1)))
        override suspend fun artistsPage(request: MediaPageRequest) = page(request, listOf(artist))
        override suspend fun searchArtistsPage(query: String, request: MediaPageRequest) = page(request, listOf(artist))
        override suspend fun albumsPage(request: MediaPageRequest) = page(request, listOf(album))
        override suspend fun libraryTracksPage(request: MediaPageRequest) = tracksPage(request)
        override suspend fun tracksPage(request: MediaPageRequest) = page(request, libraryTracks ?: listOf(track))
        private suspend fun <T> page(request: MediaPageRequest, items: List<T>) =
            answer(MediaPage(items, request.offset, request.limit, hasMorePages))
    }

    /** All pages of the app on one server, as Core builds them. */
    private inner class App(private val scope: TestScope, savesLists: Boolean = true, savesHearts: Boolean = true) {
        val server = Server()
        val saved = FakeSavedLibrary()
        val store = NaviampCoreStateStore().apply {
            useSource("source")
            updateShell { it.copy(playback = it.playback.copy(settings = it.playback.settings.copy(sonicSimilarityEnabled = true))) }
        }
        val registry = NaviampCoreMediaRegistry()
        val live = NaviampLivePlaybackController(NaviampLivePlaybackState(currentTrack = track, queue = PlaybackQueue(listOf(track), 0)))
        val effects = NowPlayingTestEffects()
        var nowPlayingUpdates = 0
        var favoriteArtistReadings = 0
        private val queue = NaviampPlaybackQueueCoordinator(live)
        private val sources = NaviampCoreMediaProviderSource { server }
        private val navigation: NaviampCoreNavigationController =
            NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator { error("unused") })
        private val showSavedHearts: NaviampCoreShowSavedHearts = { source, changes -> transactions.showSavedHearts(source, changes) }
        private val pageHearts = NaviampCorePageHearts(registry, saved.takeIf { savesHearts }, sources,
            { store.state.value.shell.connectionSettings.currentSourceId }, { saved.now }, showSavedHearts)
        val catalog = NaviampCoreCatalogController(store, sources, mediaRegistry = registry, pageHearts = pageHearts,
            libraryLists = saved.refresher.takeIf { savesLists }, showSavedHearts = showSavedHearts)
        var beforePopularTracks: suspend () -> Unit = {}
        val details = NaviampCoreMediaDetailController(store, sources, navigation, scope, mediaRegistry = registry, pageHearts = pageHearts,
            discovery = NaviampCoreArtistDiscoveryServices(sourceId = { "source" }, artistTopTracks = { _, _, _ ->
                // They are read with the saved hearts.
                val popular = track.copy(favoritedAtIso8601 = saved.allFavorites("source", FavoriteKind.Track)[Id])
                beforePopularTracks()
                ArtistPopularTracksLookup(listOf(ArtistPopularTrackMatch(ArtistPopularTrackCandidate("test", Id, 1, "Track"), popular, 1)))
            }))
        /** IDs of the tracks with a file on this device. */
        var filesOf = setOf(Id)
        val playlists = NaviampCorePlaylistBrowseController(store, sources, navigation, mediaRegistry = registry, pageHearts = pageHearts,
            offlinePlaylists = NaviampCoreOfflinePlaylistSource(object : OfflinePlaylistRepository by EmptyOfflinePlaylistRepository {
                override fun offlinePlaylist(sourceId: String, playlistId: String) =
                    OfflinePlaylistSnapshot(sourceId, Playlist(playlistId, "Playlist", 1), listOf(server.track))
            }) { filesOf })
        private var editor: NaviampTrackPlaylistMembershipUi? = null
        private val membership = NaviampCorePlaylistMembershipCoordinator(sources, { editor }, { editor = it },
            onContentsReconciled = playlists::reconcileContents, readContents = pageHearts::playlistTracks)
        val home = NaviampCoreHomeController(store, sources, navigation, { HomeDate(2026, 100) },
            supplementSource = { NaviampCoreHomeSupplement(sourceId = "source") },
            libraryRepository = object : HomeLibraryRepository {
                override fun albumYears(sourceId: String) = emptyList<HomeAlbumYear>()
                override fun recentlyPlayedTracks(sourceId: String, limit: Long) = listOf(server.track)
            },
            sonicDiscoverySource = { _, _ -> SonicHomeDiscoveryRows(listOf(
                SonicHomeDiscoveryRow(SonicHomeDiscoveryRowId.SonicDeepCuts, "Deep cuts", listOf(server.track)))) },
            mediaRegistry = registry, favorites = saved, pageHearts = pageHearts)
        val downloads = NaviampCoreDownloadsController(scope, store, sources,
            object : NaviampCoreDownloadStoragePort {
                override suspend fun snapshot(sourceId: String) =
                    NaviampCoreDownloadStorageSnapshot(listOf(NaviampCoreDownloadedTrack("file", track, 1L)))
                override suspend fun pruneMissing(sourceId: String) = 0
                override suspend fun remove(sourceId: String, track: Track) = Unit
                override suspend fun deleteAll(sourceId: String) = 0
            },
            NaviampCoreDownloadTransferPort { _, _, _ -> error("unused") },
            DownloadsTestKeep(initialFavoritesPolicy = false, initialPlaylistPolicy = false),
            NaviampCoreDownloadedPlaybackPort { _, _ -> },
        )
        val transactions: NaviampCoreMediaTransactions = NaviampCoreMediaTransactions(
            scope, store, NaviampCoreBusyIndicator(store), sources, registry, live, queue, effects,
            NaviampCoreQueuePlaybackController(live, queue, effects, {}, {}, activeSourceId = { "source" }),
            downloads, details,
            NaviampRecentRadioStreamController(load = { emptyList() }, save = {}, currentSourceId = { "source" }),
            NaviampCoreExternalUriPort {}, favoritedAtIso8601 = { Now }, publishNowPlaying = { nowPlayingUpdates++ }, openNowPlaying = {},
            onFavoriteArtistsChanged = { favoriteArtistReadings++ }, savedFavorites = saved, pageHearts = pageHearts,
        )
        val collections = NaviampCoreCollectionActionController(sources, registry, transactions, details)
        val shell: NaviampAppShellUiState get() = store.state.value.shell

        suspend fun open(view: NaviampLibraryView) = NaviampCoreCommand.Library.ChangeView(view).let { catalog.dispatch(it); catalog.execute(it) }
        suspend fun search() {
            catalog.dispatch(NaviampCoreCommand.Search.ChangeQuery("item"))
            catalog.execute(NaviampCoreCommand.Search.Submit)
        }
        suspend fun openAlbum() { details.execute(NaviampCoreCommand.Media.ItemAction(Card.albumActionRequest(NaviampArtistAlbumCommand.Select))) }
        suspend fun openArtist() { details.execute(NaviampCoreCommand.Media.ItemAction(Card.artistActionRequest(NaviampArtistMediaCommand.Select))) }
        suspend fun openPlaylist() {
            playlists.execute(NaviampCoreCommand.Media.ItemAction(
                SharedMediaItemUi("playlist", "Playlist", "").playlistActionRequest(NaviampPlaylistMediaCommand.Select)))
        }

        suspend fun openOfflinePlaylist() {
            store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(connection = NaviampShellConnectionUi(offline = true))) }
            openPlaylist()
        }
        suspend fun playNextSong() = home.recordPlayedTrack("source", nowPlayingTrack("next"), 1L)
        /** Reads the songs of the open playlist again, as after every change of them. */
        suspend fun addToOpenPlaylist() {
            membership.open(nowPlayingTrack("added"))
            membership.toggle("playlist")
            membership.apply()
        }

        /** Opens the page of Home's section, which has a copy of its items. */
        fun openSection(kind: SharedMediaItemKind) = store.updateShell { shell ->
            shell.copy(home = shell.home.copy(collectionPage = SharedHomeCollectionPageUi(
                shell.home.content.collectionSections.first { section -> section.items.any { it.mediaKind == kind } })))
        }

        /** As after a check, which saves what it found first. */
        suspend fun show(vararg kinds: FavoriteKind, date: String? = Now, sourceId: String = "source") {
            kinds.forEach { saved.setFavorite(sourceId, it, Id, date) }
            transactions.showSavedHearts(sourceId, FavoriteChanges(kinds.associateWith { mapOf(Id to date) }))
            scope.runCurrent()
        }
    }

    private val Card = SharedMediaItemUi(Id, "Item", "", canFavorite = true)

    /** The hearts of [kind] by the place that shows them, null where the place shows nothing. */
    private fun NaviampAppShellUiState.hearts(kind: FavoriteKind): Map<String, Boolean> {
        val album = albumDetail
        val artist = artistDetail
        fun List<SharedMediaItemUi>.item() = firstOrNull { it.id == Id }?.favoriteActive
        fun List<SharedTrackRowUi>.row() = firstOrNull { it.id == Id }?.favoriteActive
        val sectionItems = home.content.collectionSections.flatMap { it.items } + home.collectionPage?.section?.items.orEmpty()
        val places = when (kind) {
            FavoriteKind.Artist -> listOf(
                "search" to search.results.artists.item(),
                "library" to library.artists.items.item(),
                "artist title" to artist.selectedArtist?.favoriteActive,
                "artist" to artist.detail?.artist?.favoriteActive,
            )
            FavoriteKind.Album -> listOf(
                "home" to home.content.frequentAlbums.item(),
                "home random" to home.content.randomAlbums.item(),
                "search" to search.results.albums.item(),
                "library" to library.albums.items.item(),
                "album title" to album.selectedAlbum?.favoriteActive,
                "album" to album.detail?.album?.favoriteActive,
                "artist" to artist.detail?.albums?.item(),
                "artist section" to artist.detail?.albumSections?.firstOrNull()?.albums?.item(),
                "artist appearance" to artist.detail?.appearanceAlbums?.item(),
            )
            FavoriteKind.Track -> listOf(
                "home" to home.content.recentlyPlayedTracks.row(),
                "home sonic" to home.content.sonicDiscoveryRows.firstOrNull()?.tracks?.row(),
                "home section row" to sectionItems.mapNotNull { it.track }.row(),
                "search" to search.results.tracks.row(),
                "search details" to search.results.tracks.firstOrNull()?.let { row ->
                    row.detailSections.flatMap { it.rows }.single { it.first == "Favorite" }.second == "Yes" },
                "library" to library.songs.tracks.row(),
                "album" to album.detail?.tracks?.row(),
                "album disc" to album.detail?.discSections?.firstOrNull()?.tracks?.row(),
                "artist appearance" to artist.detail?.appearanceTracks?.row(),
                "artist popular" to artist.detail?.popularTracks?.row(),
                "playlist" to playlistDetail.detail?.tracks?.row(),
                "downloads" to downloads.downloads.map { it.track }.row(),
            )
        } + sectionItems.filter { it.mediaKind.name == kind.name }
            .mapIndexed { index, item -> "home section $index" to item.mediaItem.favoriteActive }
        return places.mapNotNull { (place, heart) -> heart?.let { place to it } }.toMap()
    }

    private fun App.domainHearts(kind: FavoriteKind): Set<String?> = when (kind) {
        FavoriteKind.Artist -> registry.run { home.artists + search.artists + libraryArtists + savedArtists + listOfNotNull(artistDetails?.artist) }
            .map { it.favoritedAtIso8601 }
        FavoriteKind.Album -> registry.run { home.frequentAlbums + search.albums + libraryAlbums + savedAlbums +
            artistAppearanceAlbums + listOfNotNull(albumDetails?.album) + artistDetails?.albums.orEmpty() }.map { it.favoritedAtIso8601 }
        FavoriteKind.Track -> registry.run { home.recentlyPlayedTracks + search.tracks + libraryTracks + artistAppearanceTracks +
            artistPopularTracks + selectedPlaylistTracks + sonicRows.rows.flatMap { it.tracks } + albumDetails?.tracks.orEmpty() }
            .filter { it.id.value == Id }.map { it.favoritedAtIso8601 }
    }.toSet()

    /** Opening one of these closes the others. */
    private fun App.detailPages() = mapOf<String, suspend () -> Unit>(
        "album" to { openAlbum() }, "artist" to { openArtist() }, "playlist" to { openPlaylist() })

    @Test
    fun aChangedHeartShowsEverywhere() = runTest {
        for (detail in listOf("album", "artist", "playlist")) {
            val app = App(this)
            app.home.refreshAfterConnection()
            app.search()
            NaviampLibraryView.entries.forEach { app.open(it) }
            app.downloads.refresh()
            app.detailPages().getValue(detail)()
            advanceUntilIdle()
            app.openSection(SharedMediaItemKind.Track)
            val before = app.shell
            val places = Kinds.associateWith { before.hearts(it).keys }
            assertTrue("library" in places.getValue(FavoriteKind.Artist), detail)
            assertTrue(places.getValue(FavoriteKind.Album).containsAll(listOf("home", "search", "library")), "$detail: $places")
            assertTrue(places.getValue(FavoriteKind.Track).containsAll(
                listOf("home", "home sonic", "home section row", "search", "library", "downloads")), "$detail: $places")
            assertTrue(detail in places.values.flatten(), "$detail: $places")
            assertEquals(setOf(false), Kinds.flatMap { before.hearts(it).values }.toSet(), detail)
            val requests = app.server.requests
            app.saved.reads.clear()

            for (kind in Kinds) {
                app.show(kind)
                for (other in Kinds) {
                    val isFavorite = other <= kind
                    assertEquals(places.getValue(other).associateWith { isFavorite }, app.shell.hearts(other), "$detail, $kind")
                    assertEquals(setOf(Now.takeIf { isFavorite }), app.domainHearts(other), "$detail, $kind")
                }
            }

            assertEquals(requests, app.server.requests, detail)
            assertEquals(emptyList(), app.saved.reads, detail)
            listOf(before.library.artists to app.shell.library.artists, before.library.albums to app.shell.library.albums).forEach { (old, new) ->
                assertEquals(listOf(old.itemsStart, old.itemsTotal, old.refreshGeneration, old.addedItemsGeneration),
                    listOf(new.itemsStart, new.itemsTotal, new.refreshGeneration, new.addedItemsGeneration), detail)
            }
            app.show(*Kinds.toTypedArray(), date = null)
            assertEquals(before, app.shell, "$detail: nothing but the hearts has changed")
            assertEquals(2, app.favoriteArtistReadings, "$detail: only when a heart of an artist changed")
        }
    }

    @Test
    fun heartsOfAServerThatIsNotShownChangeNothing() = runTest {
        val app = App(this)
        app.search()
        val before = app.store.state.value

        app.show(*Kinds.toTypedArray(), sourceId = "another")
        app.transactions.showSavedHearts("source", FavoriteChanges.None)
        runCurrent()

        assertSame(before, app.store.state.value)
        assertEquals(0L, app.registry.favoriteRevision)
        assertEquals(0, app.favoriteArtistReadings)
    }

    @Test
    fun manyChangesAreOneUpdate() = runTest {
        val app = App(this)
        app.server.libraryTracks = List(5_000) { nowPlayingTrack("$it") }
        app.open(NaviampLibraryView.Songs)
        app.downloads.refresh()
        app.search()
        val search = app.shell.search.results.tracks
        var updates = -1
        val watch = launch(Dispatchers.Unconfined) { app.store.state.collect { updates++ } }

        val hearts = List(5_000) { "$it" to Now }.toMap()
        Kinds.forEach { kind -> hearts.forEach { (id, date) -> app.saved.setFavorite("source", kind, id, date) } }

        app.transactions.showSavedHearts("source", FavoriteChanges(Kinds.associateWith { hearts }))
        runCurrent()

        watch.cancel()
        assertTrue(updates in 1..Kinds.size, "$updates")
        assertEquals(5_000, app.shell.library.songs.tracks.count { it.favoriteActive })
        assertSame(search, app.shell.search.results.tracks, "What shows none of them is not drawn again")
    }

    /** It was saved with the list, so no later check finds it different. */
    @Test
    fun aHeartFoundByAListRefreshShowsOnHome() = runTest {
        val app = App(this)
        app.home.refreshAfterConnection()
        app.open(NaviampLibraryView.Albums)
        app.server.heart = Now

        app.catalog.execute(NaviampCoreCommand.Library.Refresh)
        runCurrent()

        val hearts = app.shell.hearts(FavoriteKind.Album)
        assertTrue(hearts.keys.containsAll(listOf("home", "library")), "$hearts")
        assertEquals(emptyMap(), hearts.filterValues { !it })
        assertEquals(1L, app.registry.favoriteRevision)
    }

    /** What keeps the hearts of the pages may be used on one thread only. */
    @Test
    fun changesAreShownOnTheThreadOfTheCommands() = runTest {
        // With its own scheduler, so nothing runs there until this test says so.
        val commands = TestScope()
        val app = App(commands)
        app.search()
        app.saved.setFavorite("source", FavoriteKind.Track, Id, Now)

        withContext(Dispatchers.Default) {
            app.transactions.showSavedHearts("source", FavoriteChanges(mapOf(FavoriteKind.Track to mapOf(Id to Now))))
        }
        assertEquals(0L, app.registry.favoriteRevision)

        commands.runCurrent()
        assertEquals(1L, app.registry.favoriteRevision)
        assertEquals(mapOf("search" to true, "search details" to true), app.shell.hearts(FavoriteKind.Track))
    }

    /** Between the save and this, another answer or the user can have changed it again. */
    @Test
    fun theSavedHeartIsShownAndNotTheOneThatWasHandedOut() = runTest {
        val app = App(this)
        app.search()
        fun handOut(date: String?) = app.transactions.showSavedHearts("source", FavoriteChanges(mapOf(FavoriteKind.Track to mapOf(Id to date))))
        app.saved.setFavorite("source", FavoriteKind.Track, Id, "2026-12-30T00:00:00Z")
        handOut(null)
        handOut(Now)
        runCurrent()
        assertEquals(setOf<String?>("2026-12-30T00:00:00Z"), app.domainHearts(FavoriteKind.Track))

        // The user changes it while it is read.
        val gate = CompletableDeferred<Unit>()
        app.saved.afterFavorites = { gate.await() }
        handOut("2026-12-30T00:00:00Z")
        runCurrent()
        assertTrue(app.transactions.setTrackFavorite(track, false))
        gate.complete(Unit)
        runCurrent()
        assertEquals(setOf<String?>(null), app.domainHearts(FavoriteKind.Track))

        // What cannot be read is still shown as it was handed out.
        app.saved.afterFavorites = { error(StorageProblem) }
        handOut(Now)
        runCurrent()
        assertEquals(setOf<String?>(Now), app.domainHearts(FavoriteKind.Track))
    }

    @Test
    fun aPageThatLoadsMeanwhileGetsTheNewHeart() = runTest {
        for (isSaved in listOf(true, false)) {
            for ((page, load) in loads) {
                val at = "$page, saved $isSaved"
                // Without saved hearts, what changed meanwhile is all that a page can know.
                val app = App(this, savesLists = isSaved, savesHearts = isSaved)
                val gate = CompletableDeferred<Unit>()
                app.server.beforeAnswer = { gate.await() }
                val loading = launch { app.load() }
                runCurrent()
                assertTrue(app.server.requests > 0, at)

                app.show(*Kinds.toTypedArray())
                // The storage does not take an older answer than the one it has.
                app.saved.unsentHearts = setOf(Id)
                gate.complete(Unit)
                loading.join()
                advanceUntilIdle()

                val hearts = Kinds.flatMap { kind -> app.shell.hearts(kind).map { (place, heart) -> "$kind $place" to heart } }.toMap()
                assertTrue(hearts.isNotEmpty(), at)
                assertEquals(emptyMap(), hearts.filterValues { !it }, at)
                assertEquals(setOf<String?>(Now), Kinds.flatMap { app.domainHearts(it) }.toSet(), at)
            }
        }
    }

    private val loads = mapOf<String, suspend App.() -> Unit>(
        "home" to { home.refreshAfterConnection() },
        "search" to { search() },
        "artists" to { open(NaviampLibraryView.Artists) },
        "albums" to { open(NaviampLibraryView.Albums) },
        "songs" to { open(NaviampLibraryView.Songs) },
        "album" to { openAlbum() },
        "artist" to { openArtist() },
        "playlist" to { openPlaylist() },
    )
    /** Their items come from storage, with hearts of any age. */
    private val copies = mapOf<String, suspend App.() -> Unit>(
        "home" to { home.refreshAfterConnection() },
        "offline playlist" to { openOfflinePlaylist() },
        "next song" to { playNextSong() },
    )

    private fun App.hearts(): Map<String, Boolean> =
        Kinds.flatMap { kind -> shell.hearts(kind).map { (place, heart) -> "$kind $place" to heart } }.toMap()

    /** In both directions, and never with the old heart first. */
    @Test
    fun anOfflinePlaylistAndTheHistoryShowSavedHearts() = runTest {
        for ((page, load) in copies) for (isFavorite in listOf(true, false)) {
            val at = "$page, favorite $isFavorite"
            val app = App(this)
            app.saved.checks["source" to "any folders"] = FavoriteCheckTimes(1, lastWholeAtEpochMillis = 1)
            if (isFavorite) Kinds.forEach { app.saved.setFavorite("source", it, Id, Now) } else app.server.heart = Old
            val seen = mutableSetOf<Boolean>()
            val watch = launch(Dispatchers.Unconfined) { app.store.state.collect { seen += app.hearts().values } }

            app.load()
            advanceUntilIdle()

            watch.cancel()
            assertEquals(setOf(isFavorite), seen, at)
            assertEquals(setOf(Now.takeIf { isFavorite }), Kinds.flatMap { app.domainHearts(it) }.toSet(), at)
            assertEquals(setOf(Now.takeIf { isFavorite }),
                app.playlists.offlinePlayableTracks("playlist").map { it.favoritedAtIso8601 }.toSet(), "$at, played")
            assertEquals(emptyList(), app.saved.answers, "$at: nobody knows how old it is")
        }
    }

    @Test
    fun aHeartFromElsewhereIsSavedWhenItsPageOpensAndShowsEverywhere() = runTest {
        val kinds = mapOf(
            "search" to Kinds, "songs" to listOf(FavoriteKind.Track), "album" to listOf(FavoriteKind.Album, FavoriteKind.Track),
            "artist" to Kinds, "playlist" to listOf(FavoriteKind.Track),
        )
        for ((page, found) in kinds) for (isFavorite in listOf(true, false)) {
            val at = "$page, favorite $isFavorite"
            val app = App(this)
            app.server.heart = Old.takeIf { !isFavorite }
            if (!isFavorite) Kinds.forEach { app.saved.setFavorite("source", it, Id, Old) }
            app.home.refreshAfterConnection()
            app.saved.now = 5_000
            app.server.beforeAnswer = { app.saved.now++ }
            app.server.heart = Now.takeIf { isFavorite }

            loads.getValue(page)(app)
            advanceUntilIdle()

            assertEquals(found.map { it to 5_000L }, app.saved.answers, at)
            for (kind in found) {
                assertEquals(setOf(isFavorite), app.shell.hearts(kind).values.toSet(), "$at, $kind")
                assertEquals(if (isFavorite) mapOf(Id to Now) else emptyMap(), app.saved.allFavorites("source", kind), "$at, $kind")
            }
        }
    }

    /** What storage said is older than the tap. */
    @Test
    fun aChangeWhileAPageReadsItsHeartsWins() = runTest {
        for ((page, load) in (loads - listOf("artists", "albums") + copies)) {
            val app = App(this)
            app.saved.afterFavorites = { kind ->
                if (kind == FavoriteKind.Track) {
                    app.saved.afterFavorites = {}
                    assertTrue(app.transactions.setTrackFavorite(track, true))
                }
            }
            app.load()
            advanceUntilIdle()

            assertEquals(setOf(true), app.shell.hearts(FavoriteKind.Track).values.toSet(), page)
            assertEquals(setOf<String?>(Now), app.domainHearts(FavoriteKind.Track), page)
        }
    }

    @Test
    fun aChangeWhilePopularTracksLoadWins() = runTest {
        val app = App(this)
        val gate = CompletableDeferred<Unit>()
        app.beforePopularTracks = { gate.await() }
        app.openArtist()
        app.show(FavoriteKind.Track)
        assertNull(app.shell.hearts(FavoriteKind.Track)["artist popular"])
        gate.complete(Unit)
        runCurrent()

        assertEquals(true, app.shell.hearts(FavoriteKind.Track)["artist popular"])
        assertEquals(setOf<String?>(Now), app.domainHearts(FavoriteKind.Track))
    }

    @Test
    fun aPageOpensWithTheReceivedHeartsWhenStorageFails() = runTest {
        for ((page, load) in loads - listOf("artists", "albums") + copies) {
            val app = App(this)
            app.saved.isBroken = true
            app.saved.refusesHearts = true
            app.server.heart = Now

            app.load()
            advanceUntilIdle()

            val hearts = app.hearts() - "Track artist popular"
            assertTrue(hearts.isNotEmpty(), page)
            assertEquals(emptyMap(), hearts.filterValues { !it }, page)
        }
    }

    /** Its rows are read anew for every song, each with the heart from when it was played. */
    @Test
    fun theNextPlayedSongKeepsTheCheckedHeartInRecentlyPlayed() = runTest {
        val app = App(this)
        app.home.refreshAfterConnection()
        app.show(FavoriteKind.Track)

        app.playNextSong()

        assertEquals(true, app.shell.hearts(FavoriteKind.Track)["home"])
        assertEquals(Now, app.registry.home.recentlyPlayedTracks.single().favoritedAtIso8601)
    }

    /** The heart was removed elsewhere after the user had set it here. */
    @Test
    fun anOpenPlaylistReadAgainShowsTheNewerAnswer() = runTest {
        val app = App(this)
        app.openPlaylist()
        assertTrue(app.transactions.setTrackFavorite(track, true))
        assertEquals(mapOf("playlist" to true), app.shell.hearts(FavoriteKind.Track))

        app.addToOpenPlaylist()

        assertEquals(mapOf("playlist" to false), app.shell.hearts(FavoriteKind.Track))
        assertEquals(setOf<String?>(null), app.domainHearts(FavoriteKind.Track))
    }

    /** Until the first whole check they have the hearts that they came with. */
    @Test
    fun loadedPagesFollowTheFirstWholeCheck() = runTest {
        val app = App(this)
        app.server.heart = Old
        app.home.refreshAfterConnection()
        assertEquals(setOf(true), app.hearts().values.toSet())
        app.saved.checks["source" to "any folders"] = FavoriteCheckTimes(1, lastWholeAtEpochMillis = 1)
        app.saved.setFavorite("source", FavoriteKind.Album, Id, Now)

        app.transactions.showSavedHeartsOfLoadedItems("another")
        runCurrent()
        assertEquals(setOf(true), app.hearts().values.toSet())
        app.transactions.showSavedHeartsOfLoadedItems("source")
        runCurrent()

        assertEquals(setOf<String?>(Now), app.domainHearts(FavoriteKind.Album))
        assertEquals(setOf(false), app.shell.hearts(FavoriteKind.Track).values.toSet())
        val revision = app.registry.favoriteRevision
        app.transactions.showSavedHeartsOfLoadedItems("source")
        runCurrent()
        assertEquals(revision, app.registry.favoriteRevision, "Nothing differs any more")
    }

    /** The same track can have another heart on another page, and a row without a file is only on the page. */
    @Test
    fun anOpenOfflinePlaylistFollowsTheFirstWholeCheck() = runTest {
        for ((case, prepare) in mapOf<String, suspend App.() -> Unit>(
            "also in the history" to { home.refreshAfterConnection() }, "without a file" to { filesOf = emptySet() },
        )) {
            val app = App(this)
            app.prepare()
            app.server.heart = Old
            app.openOfflinePlaylist()
            assertEquals(true, app.shell.hearts(FavoriteKind.Track)["playlist"], case)
            app.saved.checks["source" to "any folders"] = FavoriteCheckTimes(1, lastWholeAtEpochMillis = 1)

            app.transactions.showSavedHeartsOfLoadedItems("source")
            runCurrent()

            assertEquals(setOf(false), app.shell.hearts(FavoriteKind.Track).values.toSet(), case)
            val revision = app.registry.favoriteRevision
            app.transactions.showSavedHeartsOfLoadedItems("source")
            runCurrent()
            assertEquals(revision, app.registry.favoriteRevision, "$case: nothing differs any more")
        }
    }

    /** Storage knows none of them, so nobody can say which page is right. */
    @Test
    fun beforeTheFirstWholeCheckEveryLoadedPageKeepsWhatItReceived() = runTest {
        val app = App(this)
        app.server.heart = Old
        app.home.refreshAfterConnection()
        app.server.heart = null
        app.search()
        val before = app.hearts()
        assertEquals(setOf(true, false), before.values.toSet())

        app.transactions.showSavedHeartsOfLoadedItems("source")
        runCurrent()

        assertEquals(before, app.hearts())
    }

    /** Navidrome has all artists in memory after the first page, but asks for every page of a search. */
    @Test
    fun laterPagesOfArtistsAreNotSavedAsNew() = runTest {
        for (query in listOf("", "item")) {
            val app = App(this, savesLists = false)
            app.server.hasMorePages = true
            app.open(NaviampLibraryView.Artists)
            if (query.isNotEmpty()) NaviampCoreCommand.Library.ChangeQuery(query).let { app.catalog.dispatch(it); app.catalog.execute(it) }
            app.saved.answers.clear()

            app.catalog.execute(NaviampCoreCommand.Library.LoadMore)

            assertEquals(if (query.isEmpty()) 0 else 1, app.saved.answers.size, "'$query'")
        }
    }

    /** The title of the page is from the card that was tapped. */
    @Test
    fun aPageThatFailsToLoadKeepsTheNewHeart() = runTest {
        for ((page, load) in mapOf<String, suspend App.() -> Unit>("album title" to { openAlbum() }, "artist title" to { openArtist() })) {
            val app = App(this)
            val gate = CompletableDeferred<Unit>()
            app.server.beforeAnswer = { gate.await(); error("offline") }
            val loading = launch { app.load() }
            runCurrent()

            app.show(*Kinds.toTypedArray())
            gate.complete(Unit)
            loading.join()

            assertEquals(mapOf(page to true), Kinds.flatMap { app.shell.hearts(it).toList() }.toMap())
        }
    }

    @Test
    fun clearingAQueryDoesNotBringOldHeartsBack() = runTest {
        for (view in NaviampLibraryView.entries) {
            val app = App(this, savesLists = false)
            app.open(view)
            suspend fun query(text: String) = NaviampCoreCommand.Library.ChangeQuery(text).let { app.catalog.dispatch(it); app.catalog.execute(it) }
            query("nothing")
            app.show(*Kinds.toTypedArray())
            query("")

            val hearts = Kinds.flatMap { app.shell.hearts(it).toList() }.toMap()
            assertEquals(mapOf("library" to true), hearts, "$view")
        }
    }

    @Test
    fun aHeartThatStorageCouldNotSaveIsReplacedByTheServersAnswer() = runTest {
        for ((media, kind) in listOf(SharedMediaItemKind.Album to FavoriteKind.Album, SharedMediaItemKind.Artist to FavoriteKind.Artist)) {
            val app = App(this)
            val view = if (kind == FavoriteKind.Album) NaviampLibraryView.Albums else NaviampLibraryView.Artists
            app.open(view)
            app.saved.refusesHearts = true
            app.collections.execute(favoriteToggle(Card, media))
            assertEquals(mapOf<String, String?>(Id to Now), app.registry.unsavedFavorites("source", kind))
            app.open(view)
            assertEquals(true, app.shell.hearts(kind)["library"], "$kind")
            app.saved.refusesHearts = false

            app.show(kind, date = null)

            assertEquals(emptyMap(), app.registry.unsavedFavorites("source", kind))
            app.open(view)
            assertEquals(false, app.shell.hearts(kind)["library"], "$kind")
        }
    }

    @Test
    fun theQueueKeepsItsOwnCopyUntilStage5() = runTest {
        val app = App(this)
        app.open(NaviampLibraryView.Songs)
        val playback = app.live.state.value

        app.show(FavoriteKind.Track)

        assertSame(playback, app.live.state.value)
        assertEquals(0, app.nowPlayingUpdates)
        assertEquals(emptyList(), app.effects.appliedQueues)

        assertTrue(app.transactions.setTrackFavorite(track, true))
        assertEquals(Now, app.live.state.value.queue.tracks.single().favoritedAtIso8601)
        assertEquals(1, app.nowPlayingUpdates)
        app.transactions.setTrackFavorite(track, false)
        assertNull(app.live.state.value.queue.tracks.single().favoritedAtIso8601)
        assertEquals(false, app.shell.hearts(FavoriteKind.Track)["library"])
    }
}
