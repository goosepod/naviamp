package app.naviamp.presentation

import app.naviamp.app.NaviampNavigationController
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Genre
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Playlist
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.CachedProviderResponse
import app.naviamp.domain.cache.ProviderResponseCacheService
import app.naviamp.domain.cache.ProviderResponseService
import app.naviamp.domain.cache.ProviderResponseStore
import app.naviamp.domain.provider.*
import app.naviamp.domain.home.HomeDate
import app.naviamp.domain.provider.AlbumListType
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.sonichome.SonicHomeDiscoveryRow
import app.naviamp.domain.sonichome.SonicHomeDiscoveryRowId
import app.naviamp.domain.sonichome.SonicHomeDiscoveryRows
import app.naviamp.ui.SharedMixBuilderUi
import app.naviamp.domain.settings.HomeSectionLayout
import app.naviamp.domain.settings.HomeSectionPageLayout
import app.naviamp.domain.settings.HomeSectionPresentationSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.ui.SharedHomeCollectionSectionIds
import app.naviamp.ui.SharedRoute
import app.naviamp.ui.NaviampPlaylistMediaCommand
import app.naviamp.ui.playlistActionRequest
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampCoreHomeControllerTest {
    @Test fun refreshAndConnectionLoadReplaceCachedPlaylistIdsBeforeOpeningHomeCards() = runTest {
        for (afterConnection in listOf(false, true)) {
            val legacy = Playlist("f47ac10b-58cc-4372-a567-0e02b2c3d479", "Soundtrack", 34, coverArtId = "old-cover")
            val canonical = legacy.copy(id = "7rke2SAWaicSeSYzkhww6R", coverArtId = "new-cover")
            var playlists = listOf(legacy)
            var playlistFailure = false
            var fetches = 0
            val openedIds = mutableListOf<String>()
            val provider = object : MediaProvider by HomeTestProvider() {
                override val cacheNamespace = "navidrome:https://example.test:user:folders=1"
                override suspend fun playlists(limit: Int): List<Playlist> {
                    fetches++
                    if (playlistFailure) error("offline")
                    return playlists
                }
                override suspend fun playlistTracks(playlistId: String): List<Track> {
                    openedIds += playlistId
                    check(playlistId == canonical.id) { "playlist not found" }
                    return listOf(track("current-track"))
                }
            }
            val otherProvider = object : MediaProvider by provider {
                override val cacheNamespace = "navidrome:https://example.test:other-user:folders=1"
            }
            val responseStore = HomeResponseStore()
            val responses = ProviderResponseService(ProviderResponseCacheService(responseStore) { 1L })
            assertEquals(listOf(legacy), responses.playlists(provider, 50))
            assertEquals(listOf(legacy), responses.playlists(otherProvider, 50))
            val initialFetches = fetches
            playlists = listOf(canonical)

            val store = NaviampCoreStateStore()
            val registry = NaviampCoreMediaRegistry()
            val navigation = NaviampCoreNavigationController(NaviampNavigationController(), store,
                NaviampCoreArtistNavigator { error("unused") })
            val home = NaviampCoreHomeController(store, { provider }, navigation,
                NaviampCoreHomeDateSource { HomeDate(2026, 100) },
                providerResponseService = responses, mediaRegistry = registry)
            if (afterConnection) home.refreshAfterConnection() else home.execute(NaviampCoreCommand.Home.Refresh)

            assertEquals(initialFetches + 1, fetches)
            assertEquals(listOf(canonical), registry.home.playlists)
            assertEquals(listOf(canonical), responses.playlists(provider, 50))
            assertEquals(listOf(legacy), responses.playlists(otherProvider, 50))
            assertEquals(initialFetches + 1, fetches)
            val card = store.state.value.shell.home.content.collectionSections
                .single { it.id == app.naviamp.domain.settings.HomeSectionIds.RecentPlaylists }
                .items.single().mediaItem
            assertEquals(canonical.id, card.id)
            val browse = NaviampCorePlaylistBrowseController(store, { provider }, navigation, mediaRegistry = registry)
            browse.execute(NaviampCoreCommand.Media.ItemAction(card.playlistActionRequest(NaviampPlaylistMediaCommand.Select)))
            assertEquals(listOf(canonical.id), openedIds)
            assertEquals("current-track", store.state.value.shell.playlistDetail.detail?.tracks?.single()?.id)

            playlistFailure = true
            home.execute(NaviampCoreCommand.Home.Refresh)
            assertEquals(listOf(canonical), registry.home.playlists)
            assertEquals(canonical.id, store.state.value.shell.home.content.playlists.single().id)

            val coldStore = NaviampCoreStateStore()
            val coldHome = NaviampCoreHomeController(coldStore, { provider },
                NaviampCoreNavigationController(NaviampNavigationController(), coldStore,
                    NaviampCoreArtistNavigator { error("unused") }),
                NaviampCoreHomeDateSource { HomeDate(2026, 100) },
                providerResponseService = ProviderResponseService(ProviderResponseCacheService(responseStore) { 1L }))
            coldHome.refreshAfterConnection()
            assertEquals(canonical.id, coldStore.state.value.shell.home.content.playlists.single().id)

            playlistFailure = false
            playlists = emptyList()
            home.execute(NaviampCoreCommand.Home.Refresh)
            assertTrue(registry.home.playlists.isEmpty())
            assertTrue(store.state.value.shell.home.content.playlists.isEmpty())
            assertEquals(emptyList(), responses.playlists(provider, 50))
        }
    }

    @Test fun homeArtistsUseTheSavedFavoritesInsteadOfTheSavedArtistResponse() = runTest {
        var artistFetches = 0
        val base = HomeTestProvider()
        val saved = FakeSavedLibrary()
        val provider = object : MediaProvider by base {
            override val capabilities = base.capabilities.copy(supportsArtistFavorites = true)
            override suspend fun artists(limit: Int): List<Artist> {
                artistFetches++
                return listOf(Artist(ArtistId("artist"), "Artist", "2026-01-01T00:00:00Z"))
            }
        }
        val store = NaviampCoreStateStore()
        val registry = NaviampCoreMediaRegistry()
        val home = NaviampCoreHomeController(store, { provider },
            NaviampCoreNavigationController(NaviampNavigationController(), store,
                NaviampCoreArtistNavigator { error("unused") }),
            NaviampCoreHomeDateSource { HomeDate(2026, 100) },
            supplementSource = { NaviampCoreHomeSupplement(sourceId = "source") },
            providerResponseService = ProviderResponseService(ProviderResponseCacheService(HomeResponseStore()) { 1L }),
            favorites = saved,
            pageHearts = NaviampCorePageHearts(registry, saved, { provider }, { "source" }),
            mediaRegistry = registry)
        home.refreshAfterConnection()
        assertEquals("2026-01-01T00:00:00Z", registry.artist("artist")?.favoritedAtIso8601)

        // Of any folders, and not only of those that are in use.
        saved.checks["source" to "other folders"] = app.naviamp.domain.library.FavoriteCheckTimes(1, lastWholeAtEpochMillis = 1)
        home.refreshAfterConnection()
        assertEquals(null, registry.artist("artist")?.favoritedAtIso8601)

        saved.setFavorite("source", app.naviamp.domain.library.FavoriteKind.Artist, "artist", "2026-02-02T00:00:00Z")
        home.refreshAfterConnection()
        assertEquals("2026-02-02T00:00:00Z", registry.artist("artist")?.favoritedAtIso8601)
        assertEquals(1, artistFetches, "The artist list itself still comes from the saved response")
    }

    /** The artists are saved, and only the check asks for the favorites. */
    @Test fun homeShowsSavedArtistsWithoutAsking() = runTest {
        val saved = FakeSavedLibrary()
        saved.artistNames["one"] = "One"
        saved.setFavorite("source", app.naviamp.domain.library.FavoriteKind.Artist, "one", "2026-01-01T00:00:00Z")
        val requests = mutableListOf<String>()
        val base = HomeTestProvider()
        val provider = object : MediaProvider by base {
            override val capabilities = base.capabilities.copy(supportsArtistFavorites = true)
            override suspend fun artists(limit: Int) = emptyList<Artist>().also { requests += "artists" }
            override suspend fun favorites() = base.favorites().also { requests += "favorites" }
            override suspend fun favoriteArtistsPage(request: MediaPageRequest) =
                base.favoriteArtistsPage(request).also { requests += "favorite artists" }
        }
        val store = NaviampCoreStateStore().apply { useSource("source") }
        val home = NaviampCoreHomeController(store, { provider },
            NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator { error("unused") }),
            NaviampCoreHomeDateSource { HomeDate(2026, 100) }, supplementSource = { NaviampCoreHomeSupplement(sourceId = "source") },
            favorites = saved)

        home.refreshAfterConnection()

        val section = store.state.value.shell.home.content.collectionSections
            .first { it.id == app.naviamp.domain.settings.HomeSectionIds.FavoriteArtists }
        assertEquals(listOf("One"), section.items.map { it.mediaItem.title })
        assertEquals(app.naviamp.domain.home.FavoriteArtistsStatus.Ready, section.favoriteArtistsStatus)
        assertEquals(listOf("artists"), requests)
    }

    @Test fun aRadioThatWasPlayedReordersTheFavoriteArtists() = runTest {
        val saved = FakeSavedLibrary()
        listOf("Alpha" to "2026-01-02T00:00:00Z", "Beta" to "2026-01-01T00:00:00Z").forEach { (name, date) ->
            saved.artistNames[name] = name
            saved.setFavorite("source", app.naviamp.domain.library.FavoriteKind.Artist, name, date)
        }
        val base = HomeTestProvider()
        val provider = object : MediaProvider by base {
            override val capabilities = base.capabilities.copy(supportsArtistFavorites = true)
        }
        val played = mutableMapOf(ArtistId("Alpha") to "2026-02-01T00:00:00Z")
        val library = object : app.naviamp.domain.home.HomeLibraryRepository {
            override fun albumYears(sourceId: String) = emptyList<app.naviamp.domain.home.HomeAlbumYear>()
            override suspend fun favoriteArtistRadioLastPlayed(sourceId: String) = played.toMap()
        }
        val store = NaviampCoreStateStore().apply { useSource("source") }
        fun sortBy(sort: app.naviamp.domain.settings.FavoriteArtistSort) = store.updateShell { shell -> shell.copy(general = shell.general.copy(
            interfaceSettings = shell.general.interfaceSettings.copy(favoriteArtistSort = sort))) }
        val home = NaviampCoreHomeController(store, { provider },
            NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator { error("unused") }),
            NaviampCoreHomeDateSource { HomeDate(2026, 100) }, supplementSource = { NaviampCoreHomeSupplement(sourceId = "source") },
            libraryRepository = library, favorites = saved)
        fun names() = store.state.value.shell.home.content.collectionSections
            .first { it.id == app.naviamp.domain.settings.HomeSectionIds.FavoriteArtists }.items.map { it.mediaItem.title }

        sortBy(app.naviamp.domain.settings.FavoriteArtistSort.LastRadioPlayed)
        home.refreshAfterConnection()
        assertEquals(listOf("Alpha", "Beta"), names())

        played[ArtistId("Beta")] = "2026-03-01T00:00:00Z"
        home.refreshFavoriteArtists()
        assertEquals(listOf("Beta", "Alpha"), names())

        sortBy(app.naviamp.domain.settings.FavoriteArtistSort.DateFavorited)
        home.refreshFavoriteArtists()
        assertEquals(listOf("Alpha", "Beta"), names())
    }

    @Test fun realListeningUpdatesRecentRowsRegistryAndRefreshWithoutUsingOldIndexMetadata() = runTest {
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        store.updateShell { it.copy(playback = it.playback.copy(settings = it.playback.settings.copy(sonicSimilarityEnabled = true))) }
        val provider = HomeTestProvider(supportsSonicSimilarity = true)
        var blockRefresh = false
        val refreshEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val refreshGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val registry = NaviampCoreMediaRegistry()
        val tracks = mutableListOf<Track>()
        var failHistoryWrite = false
        val repository = object : app.naviamp.domain.home.HomeLibraryRepository {
            override fun albumYears(sourceId: String) = emptyList<app.naviamp.domain.home.HomeAlbumYear>()
            override fun recentlyPlayedTracks(sourceId: String, limit: Long) = tracks.toList()
            override fun recordPlayedTrack(sourceId: String, track: Track, playedAtEpochMillis: Long) {
                check(!failHistoryWrite)
                tracks.removeAll { it.id == track.id }; tracks.add(0, track)
            }
        }
        val controller = NaviampCoreHomeController(store, NaviampCoreMediaProviderSource { provider },
            NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator {}),
            NaviampCoreHomeDateSource { HomeDate(2026, 100) },
            supplementSource = NaviampCoreHomeSupplementSource { NaviampCoreHomeSupplement(sourceId = "source") },
            libraryRepository = repository, mediaRegistry = registry,
            sonicDiscoverySource = NaviampCoreSonicHomeDiscoverySource { _, _ ->
                if (blockRefresh) { refreshEntered.complete(Unit); refreshGate.await() }
                SonicHomeDiscoveryRows()
            })
        val first = Track(TrackId("first"), "First", artistName = "Artist", albumTitle = "Album", durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null)
        val second = first.copy(id = TrackId("second"), title = "Second")
        controller.recordPlayedTrack("source", first, 100L)
        store.updateShell { it.copy(home = it.home.copy(collectionPage = app.naviamp.ui.SharedHomeCollectionPageUi(
            it.home.content.collectionSections.single { section -> section.id == app.naviamp.domain.settings.HomeSectionIds.RecentlyPlayed }))) }
        controller.recordPlayedTrack("source", second, 200L)
        assertEquals(listOf("second", "first"), store.state.value.shell.home.content.recentlyPlayedTracks.map { it.id })
        assertEquals(listOf(second, first), registry.home.recentlyPlayedTracks)
        assertEquals(listOf("second", "first"), store.state.value.shell.home.content.collectionSections
            .single { it.id == app.naviamp.domain.settings.HomeSectionIds.RecentlyPlayed }.items.map { it.mediaItem.id })

        controller.execute(NaviampCoreCommand.Home.Refresh)
        assertEquals(listOf("second", "first"), store.state.value.shell.home.content.recentlyPlayedTracks.map { it.id })
        assertEquals(listOf("second", "first"), store.state.value.shell.home.collectionPage!!.section.items.map { it.mediaItem.id })
        blockRefresh = true
        val pendingRefresh = launch { controller.execute(NaviampCoreCommand.Home.Refresh) }
        refreshEntered.await()
        controller.recordPlayedTrack("source", first, 300L)
        refreshGate.complete(Unit)
        pendingRefresh.join()
        assertEquals(listOf("first", "second"), store.state.value.shell.home.content.recentlyPlayedTracks.map { it.id })
        assertEquals(listOf(first, second), registry.home.recentlyPlayedTracks)
        controller.recordPlayedTrack("inactive-source", second, 400L)
        failHistoryWrite = true
        controller.recordPlayedTrack("source", second, 500L)
        assertEquals(listOf(first, second), tracks)
        assertEquals(listOf("first", "second"), store.state.value.shell.home.content.recentlyPlayedTracks.map { it.id })
    }

    @Test fun rejectedRequestsPermitExplicitRetryButConflictsAndUncertainResultsStayBlocked() = runTest {
        for (status in listOf(ProviderDiscoveryOperationStatus.Rejected,
            ProviderDiscoveryOperationStatus.Conflict, ProviderDiscoveryOperationStatus.Uncertain)) {
            val artist = ProviderDiscoveryArtist("a74b1b7f-71a5-4011-9441-d0b5e4122711", "Artist", detailsAvailable = true)
            var submissions = 0
            val discovery = object : ProviderDiscovery {
                override suspend fun load() = ProviderDiscoveryFeed(trending = listOf(artist))
                override suspend fun artistDetails(artist: ProviderDiscoveryArtist) = ProviderDiscoveryArtistResult(
                    ProviderDiscoveryStatus.Ready, ProviderDiscoveryArtistDetails(artist,
                        releases = listOf(ProviderDiscoveryRelease("release", "Album")), canRequestAlbums = true))
                override suspend fun requestAlbum(artist: ProviderDiscoveryArtist, release: ProviderDiscoveryRelease): ProviderDiscoveryOperation {
                    submissions++
                    return ProviderDiscoveryOperation(status)
                }
            }
            val provider = HomeTestProvider(discovery = discovery)
            val store = NaviampCoreStateStore()
            val controller = NaviampCoreHomeController(store, NaviampCoreMediaProviderSource { provider },
                NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator {}),
                NaviampCoreHomeDateSource { HomeDate(2026, 100) })
            controller.execute(NaviampCoreCommand.Home.Refresh)
            val select = NaviampCoreCommand.Home.SelectDiscoveryArtist(artist.id)
            controller.dispatch(select); controller.execute(select)
            fun request() = NaviampCoreCommand.Home.DiscoveryAction(artist.id, ProviderDiscoveryAction.RequestAlbum("release"))
            val first = request()
            controller.dispatch(first); controller.execute(first)
            runCurrent()
            assertEquals(1, submissions, "No automatic retry after $status")
            val detail = store.state.value.shell.home.providerDiscovery!!.artistDetail!!
            assertEquals(status, detail.operationStatus)
            assertFalse(detail.actionBusy)
            assertEquals(status != ProviderDiscoveryOperationStatus.Rejected, first.action in detail.blockedActions)
            val explicitRetry = request()
            controller.dispatch(explicitRetry); controller.execute(explicitRetry)
            assertEquals(if (status == ProviderDiscoveryOperationStatus.Rejected) 2 else 1, submissions)
        }
    }

    @Test fun feedbackPreservesSamplesThatFinishWhileFeedbackIsPending() = runTest {
        val artist = ProviderDiscoveryArtist("a74b1b7f-71a5-4011-9441-d0b5e4122711", "Artist", detailsAvailable = true)
        val samples = kotlinx.coroutines.CompletableDeferred<ProviderDiscoverySamples>()
        val feedback = kotlinx.coroutines.CompletableDeferred<ProviderDiscoveryFeedbackResult>()
        val native = object : ProviderDiscovery {
            override suspend fun load() = ProviderDiscoveryFeed(trending = listOf(artist))
            override suspend fun artistDetails(artist: ProviderDiscoveryArtist) = ProviderDiscoveryArtistResult(
                ProviderDiscoveryStatus.Ready, ProviderDiscoveryArtistDetails(artist, feedbackAvailable = true))
            override suspend fun samples(artist: ProviderDiscoveryArtist) = samples.await()
            override suspend fun toggleFeedback(artist: ProviderDiscoveryArtist, action: ProviderDiscoveryFeedbackAction) = feedback.await()
        }
        val provider = HomeTestProvider(discovery = native)
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreHomeController(store, NaviampCoreMediaProviderSource { provider },
            NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator {}),
            NaviampCoreHomeDateSource { HomeDate(2026, 100) })
        controller.execute(NaviampCoreCommand.Home.Refresh)
        val select = NaviampCoreCommand.Home.SelectDiscoveryArtist("a74b1b7f-71a5-4011-9441-d0b5e4122711")
        controller.dispatch(select)
        val selectionJob = launch { controller.execute(select) }
        runCurrent()
        val action = NaviampCoreCommand.Home.DiscoveryFeedback("a74b1b7f-71a5-4011-9441-d0b5e4122711", ProviderDiscoveryFeedbackAction.MoreLikeThis)
        controller.dispatch(action)
        val feedbackJob = launch { controller.execute(action) }
        runCurrent()
        samples.complete(ProviderDiscoverySamples(ProviderDiscoveryStatus.Ready, listOf(ProviderDiscoverySample("42", "Sample"))))
        selectionJob.join()
        assertEquals(listOf("42"), store.state.value.shell.home.providerDiscovery!!.artistDetail!!.samples.map { it.id })
        feedback.complete(ProviderDiscoveryFeedbackResult(ProviderDiscoveryStatus.Ready, setOf(ProviderDiscoveryFeedbackAction.MoreLikeThis)))
        feedbackJob.join()
        val detail = store.state.value.shell.home.providerDiscovery!!.artistDetail!!
        assertEquals(listOf("42"), detail.samples.map { it.id }, "Feedback must not overwrite newly loaded samples")
        assertFalse(detail.samplesLoading)
    }

    @Test fun samplesLoadAutomaticallyAndLateResultsCannotReplaceAnotherArtist() = runTest {
        val first = ProviderDiscoveryArtist("11111111-1111-1111-1111-111111111111", "First", detailsAvailable = true)
        val second = ProviderDiscoveryArtist("22222222-2222-2222-2222-222222222222", "Second", detailsAvailable = true)
        val waiting = kotlinx.coroutines.CompletableDeferred<ProviderDiscoverySamples>()
        val calls = mutableListOf<String>()
        val native = object : ProviderDiscovery {
            override suspend fun load() = ProviderDiscoveryFeed(trending = listOf(first, second))
            override suspend fun artistDetails(artist: ProviderDiscoveryArtist) = ProviderDiscoveryArtistResult(
                ProviderDiscoveryStatus.Ready, ProviderDiscoveryArtistDetails(artist))
            override suspend fun samples(artist: ProviderDiscoveryArtist): ProviderDiscoverySamples {
                calls += artist.id
                return if (artist.id == "11111111-1111-1111-1111-111111111111") waiting.await() else ProviderDiscoverySamples(ProviderDiscoveryStatus.Ready,
                    listOf(ProviderDiscoverySample("2", "Second sample")))
            }
        }
        val provider = HomeTestProvider(discovery = native)
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreHomeController(store, NaviampCoreMediaProviderSource { provider },
            NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator {}),
            NaviampCoreHomeDateSource { HomeDate(2026, 100) })
        controller.execute(NaviampCoreCommand.Home.Refresh)
        val old = NaviampCoreCommand.Home.SelectDiscoveryArtist("11111111-1111-1111-1111-111111111111")
        controller.dispatch(old)
        val job = launch { controller.execute(old) }
        runCurrent()
        assertTrue(store.state.value.shell.home.providerDiscovery!!.artistDetail!!.samplesLoading)
        assertFalse(store.state.value.shell.home.providerDiscovery!!.artistDetail!!.loading)
        val current = NaviampCoreCommand.Home.SelectDiscoveryArtist("22222222-2222-2222-2222-222222222222")
        controller.dispatch(current); controller.execute(current)
        waiting.complete(ProviderDiscoverySamples(ProviderDiscoveryStatus.Ready, listOf(ProviderDiscoverySample("1", "Old sample"))))
        job.join()
        val detail = store.state.value.shell.home.providerDiscovery!!.artistDetail!!
        assertEquals("22222222-2222-2222-2222-222222222222", detail.artist.id)
        assertEquals(listOf("2"), detail.samples.map { it.id })
        assertFalse(detail.samplesLoading)
        assertEquals(listOf("11111111-1111-1111-1111-111111111111", "22222222-2222-2222-2222-222222222222"), calls)
    }

    @Test fun nativeRequestsRejectDuplicatesAndStaleCommandsAndSamplesUseTheSharedPlaybackCallback() = runTest {
        val artist = ProviderDiscoveryArtist("a74b1b7f-71a5-4011-9441-d0b5e4122711", "Artist", detailsAvailable = true)
        var requests = 0
        val pending = kotlinx.coroutines.CompletableDeferred<ProviderDiscoveryOperation>()
        val discovery = object : ProviderDiscovery {
            override suspend fun load() = ProviderDiscoveryFeed(trending = listOf(artist))
            override suspend fun artistDetails(artist: ProviderDiscoveryArtist) = ProviderDiscoveryArtistResult(
                ProviderDiscoveryStatus.Ready, ProviderDiscoveryArtistDetails(artist,
                    releases = listOf(ProviderDiscoveryRelease("release", "Album")), canRequestAlbums = true, canRequestTracks = true))
            override suspend fun samples(artist: ProviderDiscoveryArtist) = ProviderDiscoverySamples(ProviderDiscoveryStatus.Ready,
                listOf(ProviderDiscoverySample("42", "Sample")))
            override suspend fun requestAlbum(artist: ProviderDiscoveryArtist, release: ProviderDiscoveryRelease): ProviderDiscoveryOperation {
                requests++; return pending.await()
            }
        }
        val provider = HomeTestProvider(discovery = discovery)
        val store = NaviampCoreStateStore()
        var played: Track? = null
        val controller = NaviampCoreHomeController(store, NaviampCoreMediaProviderSource { provider },
            NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator {}),
            NaviampCoreHomeDateSource { HomeDate(2026, 100) }, playDiscoverySample = { played = it })
        controller.execute(NaviampCoreCommand.Home.Refresh)
        val select = NaviampCoreCommand.Home.SelectDiscoveryArtist("a74b1b7f-71a5-4011-9441-d0b5e4122711")
        controller.dispatch(select); controller.execute(select)
        suspend fun act(action: ProviderDiscoveryAction) {
            val command = NaviampCoreCommand.Home.DiscoveryAction("a74b1b7f-71a5-4011-9441-d0b5e4122711", action)
            controller.dispatch(command); controller.execute(command)
        }
        assertEquals(listOf("42"), store.state.value.shell.home.providerDiscovery!!.artistDetail!!.samples.map { it.id })
        act(ProviderDiscoveryAction.PlaySample("42"))
        assertEquals("discovery-preview:42", played?.id?.value)
        val request = NaviampCoreCommand.Home.DiscoveryAction("a74b1b7f-71a5-4011-9441-d0b5e4122711", ProviderDiscoveryAction.RequestAlbum("release"))
        controller.dispatch(request)
        val running = launch { controller.execute(request) }
        runCurrent()
        assertTrue(store.state.value.shell.home.providerDiscovery!!.artistDetail!!.actionBusy)
        assertTrue(controller.dispatch(request) is NaviampCoreImmediateCommandResult.Handled)
        played = null
        act(ProviderDiscoveryAction.PlaySample("42"))
        assertEquals("discovery-preview:42", played?.id?.value)
        assertTrue(store.state.value.shell.home.providerDiscovery!!.artistDetail!!.actionBusy)
        controller.dispatch(NaviampCoreCommand.Home.DismissDiscoveryArtist)
        pending.complete(ProviderDiscoveryOperation(ProviderDiscoveryOperationStatus.Queued))
        running.join()
        assertEquals(1, requests)
        assertEquals(null, store.state.value.shell.home.providerDiscovery?.artistDetail)
        controller.dispatch(select); controller.execute(select)
        controller.dispatch(request)
        controller.resetForSourceChange()
        controller.execute(NaviampCoreCommand.Home.Refresh)
        controller.dispatch(select); controller.execute(select)
        controller.execute(request)
        assertEquals(1, requests)
    }

    @Test fun discoveryDetailsAndFeedbackStayScopedToTheSelectedArtistAndAccount() = runTest {
        val artist = app.naviamp.domain.provider.ProviderDiscoveryArtist("33333333-3333-3333-3333-333333333333", "Discovery", detailsAvailable = true)
        val waiting = kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.provider.ProviderDiscoveryArtistResult>()
        var blocked = false
        var waitForDetails = true
        var slowFeed: kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.provider.ProviderDiscoveryFeed>? = null
        val discovery = object : app.naviamp.domain.provider.ProviderDiscovery {
            override suspend fun load(): app.naviamp.domain.provider.ProviderDiscoveryFeed {
                slowFeed?.let { pending -> slowFeed = null; return pending.await() }
                return app.naviamp.domain.provider.ProviderDiscoveryFeed(trending = if (blocked) emptyList() else listOf(artist))
            }
            override suspend fun artistDetails(artist: app.naviamp.domain.provider.ProviderDiscoveryArtist) =
                if (waitForDetails) waiting.await() else app.naviamp.domain.provider.ProviderDiscoveryArtistResult(
                    app.naviamp.domain.provider.ProviderDiscoveryStatus.Ready,
                    app.naviamp.domain.provider.ProviderDiscoveryArtistDetails(artist,
                        libraryArtist = Artist(ArtistId("subsonic-library-id"), "Owned"), feedbackAvailable = true))
            override suspend fun toggleFeedback(artist: app.naviamp.domain.provider.ProviderDiscoveryArtist,
                action: app.naviamp.domain.provider.ProviderDiscoveryFeedbackAction): app.naviamp.domain.provider.ProviderDiscoveryFeedbackResult {
                blocked = !blocked
                return app.naviamp.domain.provider.ProviderDiscoveryFeedbackResult(app.naviamp.domain.provider.ProviderDiscoveryStatus.Ready,
                    if (blocked) setOf(action) else emptySet())
            }
        }
        val provider = HomeTestProvider(discovery = discovery)
        val store = NaviampCoreStateStore()
        val opened = mutableListOf<String>()
        val controller = NaviampCoreHomeController(store, NaviampCoreMediaProviderSource { provider },
            NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator { error("unused") }),
            NaviampCoreHomeDateSource { HomeDate(2026, 100) }, openLibraryArtist = { opened += it.id.value })
        controller.execute(NaviampCoreCommand.Home.Refresh)
        val queued = NaviampCoreCommand.Home.SelectDiscoveryArtist("33333333-3333-3333-3333-333333333333")
        controller.dispatch(queued)
        controller.dispatch(NaviampCoreCommand.Home.DismissDiscoveryArtist)
        controller.execute(queued)
        assertEquals(null, store.state.value.shell.home.providerDiscovery?.artistDetail)

        val selecting = NaviampCoreCommand.Home.SelectDiscoveryArtist("33333333-3333-3333-3333-333333333333")
        controller.dispatch(selecting)
        val loading = backgroundScope.launch { controller.execute(selecting) }
        runCurrent()
        controller.dispatch(NaviampCoreCommand.Home.DismissDiscoveryArtist)
        waiting.complete(app.naviamp.domain.provider.ProviderDiscoveryArtistResult(app.naviamp.domain.provider.ProviderDiscoveryStatus.Ready))
        loading.join()
        assertEquals(null, store.state.value.shell.home.providerDiscovery?.artistDetail)
        waitForDetails = false
        val current = NaviampCoreCommand.Home.SelectDiscoveryArtist("33333333-3333-3333-3333-333333333333")
        controller.dispatch(current); controller.execute(current)
        controller.execute(NaviampCoreCommand.Home.OpenDiscoveryLibraryArtist("33333333-3333-3333-3333-333333333333"))
        assertEquals(listOf("subsonic-library-id"), opened)
        val pendingFeed = kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.provider.ProviderDiscoveryFeed>()
        slowFeed = pendingFeed
        val olderRefresh = backgroundScope.launch { controller.execute(NaviampCoreCommand.Home.Refresh) }
        runCurrent()
        val action = NaviampCoreCommand.Home.DiscoveryFeedback("33333333-3333-3333-3333-333333333333", app.naviamp.domain.provider.ProviderDiscoveryFeedbackAction.BlockArtist)
        controller.dispatch(action); controller.execute(action)
        pendingFeed.complete(app.naviamp.domain.provider.ProviderDiscoveryFeed(trending = listOf(artist)))
        olderRefresh.join()
        val state = store.state.value.shell.home.providerDiscovery!!
        assertTrue(state.feed.trending.isEmpty())
        assertEquals(setOf(app.naviamp.domain.provider.ProviderDiscoveryFeedbackAction.BlockArtist), state.artistDetail?.details?.feedback)
        assertFalse(state.artistDetail!!.savingFeedback)
        // A queued old-account mutation must never run against a newly opened account/detail.
        controller.dispatch(action)
        controller.resetForSourceChange()
        blocked = false
        controller.execute(NaviampCoreCommand.Home.Refresh)
        val newSelection = NaviampCoreCommand.Home.SelectDiscoveryArtist("33333333-3333-3333-3333-333333333333")
        controller.dispatch(newSelection); controller.execute(newSelection)
        val newAction = NaviampCoreCommand.Home.DiscoveryFeedback("33333333-3333-3333-3333-333333333333", app.naviamp.domain.provider.ProviderDiscoveryFeedbackAction.BlockArtist)
        controller.dispatch(newAction)
        controller.execute(action)
        assertFalse(blocked)
        controller.execute(newAction)
        assertTrue(blocked)
    }

    @Test fun aurralDiscoveryFailureDoesNotHideHomeAndSourceChangesRejectStaleResults() = runTest {
        val waiting = kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.provider.ProviderDiscoveryFeed>()
        var active: MediaProvider = HomeTestProvider(discovery = app.naviamp.domain.provider.ProviderDiscovery { waiting.await() })
        val store = NaviampCoreStateStore()
        val opened = mutableListOf<String>()
        val controller = NaviampCoreHomeController(store, NaviampCoreMediaProviderSource { active },
            NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator { error("unused") }),
            NaviampCoreHomeDateSource { HomeDate(2026, 100) }, externalUri = NaviampCoreExternalUriPort { opened += it })
        val refresh = backgroundScope.launch { controller.execute(NaviampCoreCommand.Home.Refresh) }
        runCurrent()
        assertTrue(store.state.value.shell.home.content.collectionSections.isNotEmpty())
        assertTrue(store.state.value.shell.home.providerDiscovery!!.loading)
        active = HomeTestProvider()
        controller.resetForSourceChange()
        waiting.complete(app.naviamp.domain.provider.ProviderDiscoveryFeed(trending = listOf(
            app.naviamp.domain.provider.ProviderDiscoveryArtist("discovery-id", "External", externalUrl = "https://music.test/artist/id"))))
        refresh.join()
        assertEquals(null, store.state.value.shell.home.providerDiscovery)
        controller.dispatch(NaviampCoreCommand.Home.OpenDiscoveryArtist("discovery-id"))
        assertTrue(opened.isEmpty())

        active = HomeTestProvider(discovery = app.naviamp.domain.provider.ProviderDiscovery { error("offline") })
        controller.execute(NaviampCoreCommand.Home.Refresh)
        assertEquals(app.naviamp.domain.provider.ProviderDiscoveryStatus.Unavailable,
            store.state.value.shell.home.providerDiscovery?.feed?.status)
        assertTrue(store.state.value.shell.home.content.collectionSections.isNotEmpty())
    }

    @Test fun discoveryOpensOnlyTheCurrentFeedsExternalIdentityWithoutLibraryNavigation() = runTest {
        val feed = app.naviamp.domain.provider.ProviderDiscoveryFeed(trending = listOf(
            app.naviamp.domain.provider.ProviderDiscoveryArtist("mbid", "External", externalUrl = "https://music.test/artist/mbid")))
        val provider = HomeTestProvider(discovery = app.naviamp.domain.provider.ProviderDiscovery { feed })
        val store = NaviampCoreStateStore()
        val opened = mutableListOf<String>()
        val controller = NaviampCoreHomeController(store, NaviampCoreMediaProviderSource { provider },
            NaviampCoreNavigationController(NaviampNavigationController(), store, NaviampCoreArtistNavigator { error("unused") }),
            NaviampCoreHomeDateSource { HomeDate(2026, 100) }, externalUri = NaviampCoreExternalUriPort { opened += it })
        controller.execute(NaviampCoreCommand.Home.Refresh)
        controller.dispatch(NaviampCoreCommand.Home.OpenDiscoveryArtist("unknown"))
        controller.dispatch(NaviampCoreCommand.Home.OpenDiscoveryArtist("mbid"))
        assertEquals(listOf("https://music.test/artist/mbid"), opened)
        assertEquals(SharedRoute.Home, store.state.value.shell.shellChrome.selectedRoute)
    }
    @Test
    fun collectionPageNavigationAndLayoutAreOwnedByCore() = runTest {
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreHomeController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { HomeTestProvider(supportsTrackRadio = true) },
            navigationController = NaviampCoreNavigationController(
                NaviampNavigationController(),
                store,
                NaviampCoreArtistNavigator { error("Not expected") },
            ),
            dateSource = NaviampCoreHomeDateSource { HomeDate(2026, 100) },
        )
        controller.execute(NaviampCoreCommand.Home.Refresh)

        controller.dispatch(NaviampCoreCommand.Home.OpenCollection(SharedHomeCollectionSectionIds.MixesForYou))
        assertEquals("MIXES FOR YOU", store.state.value.shell.home.collectionPage?.section?.title)

        controller.interfaceSettingsChanged(
            InterfaceSettings(
                homeSectionPresentations = mapOf(
                    SharedHomeCollectionSectionIds.MixesForYou to HomeSectionPresentationSettings(
                        homeLayout = HomeSectionLayout.List,
                        pageLayout = HomeSectionPageLayout.List,
                    ),
                ),
            ),
        )
        assertEquals(HomeSectionLayout.List, store.state.value.shell.home.collectionPage?.section?.homeLayout)
        assertEquals(HomeSectionPageLayout.List, store.state.value.shell.home.collectionPage?.layout)

        controller.interfaceSettingsChanged(
            InterfaceSettings(
                homeSectionPresentations = mapOf(
                    app.naviamp.domain.settings.HomeSectionIds.Aurral to HomeSectionPresentationSettings(visible = false),
                    SharedHomeCollectionSectionIds.MixesForYou to HomeSectionPresentationSettings(
                        visible = false,
                    ),
                ),
            ),
        )
        assertFalse(
            store.state.value.shell.home.content.collectionSections
                .single { it.id == SharedHomeCollectionSectionIds.MixesForYou }
                .visible,
        )
        assertFalse(store.state.value.shell.home.content.aurralHomeVisible)
        assertEquals(null, store.state.value.shell.home.collectionPage)

        controller.dispatch(NaviampCoreCommand.Home.CloseCollection)
        assertEquals(null, store.state.value.shell.home.collectionPage)
    }

    @Test
    fun refreshLoadsAndMapsTheCompleteHomeSnapshotInCore() = runTest {
        val provider = HomeTestProvider()
        val store = NaviampCoreStateStore()
        val navigation = NaviampCoreNavigationController(
            navigation = NaviampNavigationController(),
            stateStore = store,
            artistNavigator = NaviampCoreArtistNavigator { error("Not expected") },
        )
        val controller = NaviampCoreHomeController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { provider },
            navigationController = navigation,
            dateSource = NaviampCoreHomeDateSource { HomeDate(2026, 100) },
            supplementSource = NaviampCoreHomeSupplementSource {
                NaviampCoreHomeSupplement(
                    keepDownloadedPlaylistIds = setOf("playlist-1"),
                    recentInternetRadioStations = listOf(
                        InternetRadioStation("station-1", "Station", "https://radio.example"),
                    ),
                )
            },
        )

        controller.execute(NaviampCoreCommand.Home.Refresh)

        val home = store.state.value.shell.home
        assertFalse(home.refreshing)
        assertEquals("Newest", home.content.recentlyAddedAlbums.single().title)
        assertEquals("playlist-1", home.content.playlists.single().id)
        assertTrue(home.content.playlists.single().keepDownloadedActive)
        assertEquals("Station", home.content.radioStations.single().title)
        assertEquals(listOf("artist", "album", "genre"), home.content.mixBuilders.map { it.id })
        assertEquals(null, store.state.value.overlays.status)
    }

    @Test
    fun builderSelectionUsesTheSharedNavigationController() {
        val store = NaviampCoreStateStore()
        val navigation = NaviampCoreNavigationController(
            navigation = NaviampNavigationController(),
            stateStore = store,
            artistNavigator = NaviampCoreArtistNavigator { error("Not expected") },
        )
        val controller = NaviampCoreHomeController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { HomeTestProvider() },
            navigationController = navigation,
            dateSource = NaviampCoreHomeDateSource { HomeDate(2026, 100) },
        )

        controller.dispatch(
            NaviampCoreCommand.Home.SelectMixBuilder(
                SharedMixBuilderUi("sonic-path", "Sonic Path", ""),
            ),
        )

        assertEquals(SharedRoute.SonicPath, store.state.value.shell.shellChrome.selectedRoute)
    }

    @Test
    fun refreshBuildsDynamicSonicRowsThroughTheCommonDiscoverySource() = runTest {
        val provider = HomeTestProvider(supportsSonicSimilarity = true)
        val store = NaviampCoreStateStore()
        store.updateShell { shell ->
            shell.copy(
                playback = shell.playback.copy(
                    settings = shell.playback.settings.copy(sonicSimilarityEnabled = true),
                ),
            )
        }
        var loadedSourceId: String? = null
        val controller = NaviampCoreHomeController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { provider },
            navigationController = NaviampCoreNavigationController(
                NaviampNavigationController(),
                store,
                NaviampCoreArtistNavigator { error("Not expected") },
            ),
            dateSource = NaviampCoreHomeDateSource { HomeDate(2026, 100) },
            supplementSource = NaviampCoreHomeSupplementSource {
                NaviampCoreHomeSupplement(sourceId = "source-1")
            },
            sonicDiscoverySource = NaviampCoreSonicHomeDiscoverySource { _, sourceId ->
                loadedSourceId = sourceId
                SonicHomeDiscoveryRows(
                    listOf(
                        SonicHomeDiscoveryRow(
                            SonicHomeDiscoveryRowId.MoreLikeRecentPlays,
                            "More Like Recent Plays",
                            listOf(track("sonic-track")),
                        ),
                    ),
                )
            },
        )

        controller.execute(NaviampCoreCommand.Home.Refresh)

        assertEquals("source-1", loadedSourceId)
        assertEquals("sonic-track", store.state.value.shell.home.content.sonicDiscoveryRows.single().tracks.single().id)
        assertEquals(
            listOf("artist", "album", "genre", "sonic-path", "sonic-mix"),
            store.state.value.shell.home.content.mixBuilders.map { it.id },
        )
    }

    @Test
    fun sonicRowsAreSeededByTheSavedLibraryTracks() = runTest {
        val library = CatalogIndexRepository().apply { tracks += track("a").copy(lastPlayedAtIso8601 = "2026-01-01T00:00:00Z") }
        val provider = object : MediaProvider by HomeTestProvider(supportsSonicSimilarity = true) {
            override suspend fun sonicSimilarTrackMatches(trackId: TrackId, count: Int) = listOf(SonicSimilarTrack(track("like ${trackId.value}"), 0.9))
        }

        val rows = naviampCoreSonicHomeDiscoverySource(library).load(provider, "source")

        assertEquals(listOf("like a"), rows.row(SonicHomeDiscoveryRowId.MoreLikeRecentPlays)?.tracks?.map { it.id.value })
    }

    @Test
    fun disconnectedHomePublishesACommonResult() = runTest {
        val store = NaviampCoreStateStore()
        val navigation = NaviampCoreNavigationController(
            NaviampNavigationController(),
            store,
            NaviampCoreArtistNavigator { error("Not expected") },
        )
        val controller = NaviampCoreHomeController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { null },
            navigationController = navigation,
            dateSource = NaviampCoreHomeDateSource { HomeDate(2026, 100) },
        )

        controller.execute(NaviampCoreCommand.Home.Refresh)

        assertFalse(store.state.value.shell.home.refreshing)
        assertEquals(null, store.state.value.overlays.status)
    }

    @Test
    fun sourceSwitchImmediatelyRemovesThePreviousHomesContent() = runTest {
        val store = NaviampCoreStateStore()
        val registry = NaviampCoreMediaRegistry()
        val controller = NaviampCoreHomeController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { HomeTestProvider() },
            navigationController = NaviampCoreNavigationController(
                NaviampNavigationController(),
                store,
                NaviampCoreArtistNavigator { error("Not expected") },
            ),
            dateSource = NaviampCoreHomeDateSource { HomeDate(2026, 100) },
            mediaRegistry = registry,
        )
        controller.execute(NaviampCoreCommand.Home.Refresh)
        assertFalse(store.state.value.shell.home.content.isEmpty)

        controller.resetForSourceChange()

        assertTrue(store.state.value.shell.home.content.isEmpty)
        assertTrue(registry.home.isEmpty)
    }
}

private class HomeTestProvider(
    supportsSonicSimilarity: Boolean = false,
    supportsTrackRadio: Boolean = false,
    override val discovery: app.naviamp.domain.provider.ProviderDiscovery? = null,
) : MediaProvider {
    override val id = ProviderId("home")
    override val displayName = "Home"
    override val capabilities = ProviderCapabilities(
        supportsStreamingTranscode = false,
        supportsDownloadTranscode = false,
        supportsArtistRadio = false,
        supportsAlbumRadio = false,
        supportsTrackRadio = supportsTrackRadio,
        supportsAlbumFavorites = true,
        supportsSonicSimilarity = supportsSonicSimilarity,
    )

    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = listOf(album("Newest"))
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("Not used")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("Not used")
    override suspend fun artists(limit: Int) = listOf(Artist(ArtistId("artist-1"), "Artist"))
    override suspend fun albumList(type: AlbumListType, limit: Int) = listOf(album(type.name))
    override suspend fun albumsByGenre(genre: String, limit: Int) = listOf(album("Genre"))
    override suspend fun albumsByYear(fromYear: Int, toYear: Int, limit: Int) = listOf(album("Decade"))
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun search(query: String, limit: Int) = MediaSearchResults()
    override suspend fun playlists(limit: Int) = listOf(Playlist("playlist-1", "Playlist", 10))
    override suspend fun genres(limit: Int) = listOf(Genre("Ambient", 1, 10))
    override suspend fun internetRadioStations() =
        listOf(InternetRadioStation("station-1", "Station", "https://radio.example"))
    override suspend fun streamUrl(request: StreamRequest) = "https://stream.example"
    override fun coverArtUrl(coverArtId: String) = "https://art.example/$coverArtId"

    private fun album(title: String) = Album(
        id = AlbumId(title.lowercase()),
        title = title,
        artistName = "Artist",
        coverArtId = title.lowercase(),
        recentlyAddedAtIso8601 = null,
    )
}

private fun track(id: String) = Track(
    id = TrackId(id),
    title = id,
    artistName = "Artist",
    albumTitle = "Album",
    durationSeconds = 180,
    coverArtId = null,
    audioInfo = null,
    replayGain = null,
)

private class HomeResponseStore : ProviderResponseStore {
    private data class Entry(
        val providerId: String,
        val resourceType: String,
        val resourceId: String,
        val response: CachedProviderResponse,
    )
    private val entries = mutableMapOf<String, Entry>()

    override fun cachedResponse(cacheKey: String) = entries[cacheKey]?.response
    override fun touchResponse(cacheKey: String, lastAccessedEpochMillis: Long) = Unit
    override fun upsertResponse(
        cacheKey: String,
        providerId: String,
        resourceType: String,
        resourceId: String,
        payload: String,
        createdAtEpochMillis: Long,
        lastAccessedEpochMillis: Long,
    ) {
        entries[cacheKey] = Entry(providerId, resourceType, resourceId, CachedProviderResponse(payload, createdAtEpochMillis))
    }
    override fun deleteResponsesByProviderAndType(providerId: String, resourceType: String) {
        entries.entries.removeAll { (_, entry) -> entry.providerId == providerId && entry.resourceType == resourceType }
    }
    override fun deleteResponseByProviderTypeAndId(providerId: String, resourceType: String, resourceId: String) {
        entries.entries.removeAll { (_, entry) ->
            entry.providerId == providerId && entry.resourceType == resourceType && entry.resourceId == resourceId
        }
    }
}
