package app.naviamp.presentation

import app.naviamp.app.NaviampNavigationController
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.AlbumInfo
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ArtistInfo
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.media.ArtistDiscographyAppearances
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.SharedRoute
import app.naviamp.ui.NaviampPlaylistDetailScreenUi
import app.naviamp.ui.NaviampArtistAlbumCommand
import app.naviamp.ui.NaviampArtistMediaCommand
import app.naviamp.ui.albumActionRequest
import app.naviamp.ui.artistActionRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreMediaDetailControllerTest {
    @Test fun albumTrackRadioCapabilitySurvivesEnrichmentAndSettingsRemapping() = runTest {
        for (supported in listOf(false, true)) {
            val provider = MediaDetailTestProvider(trackRadioSupported = supported)
            val (store, controller) = controller(provider)
            controller.execute(NaviampCoreCommand.Media.ItemAction(
                mediaItem("album-1", "Album").albumActionRequest(NaviampArtistAlbumCommand.Select)))
            runCurrent()
            assertEquals(listOf(supported), store.state.value.shell.albumDetail.detail!!.tracks.map { it.canStartRadio })
            controller.media.interfaceSettingsChanged(InterfaceSettings(showAlbumInformation = false))
            assertEquals(listOf(supported), store.state.value.shell.albumDetail.detail!!.tracks.map { it.canStartRadio })
        }
    }

    @Test fun immersiveArtistPageFillsMissingLogoAndBackdropFromFanartTvOnce() = runTest {
        val mbid = "f4a31f0a-51dd-4fa7-986d-3095c40c5ed9"
        val lookups = mutableListOf<Pair<String, String?>>()
        val lookup = app.naviamp.domain.artwork.ExternalArtistArtworkLookup { id, key ->
            lookups += id to key
            app.naviamp.domain.artwork.ExternalArtistArtwork("https://fanart.example/logo.png", listOf("https://fanart.example/bg.jpg"))
        }
        val immersive = InterfaceSettings(artistPage = app.naviamp.domain.settings.ArtistPageDisplaySettings(
            style = app.naviamp.domain.settings.ArtistPageStyle.Immersive, fanartTvPersonalKey = "personal"))
        val (store, controllers) = controller(MediaDetailTestProvider(artistMusicBrainzId = mbid), settings = immersive,
            externalArtwork = lookup)
        controllers.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A")
            .artistActionRequest(NaviampArtistMediaCommand.Select)))
        runCurrent()
        val artwork = store.state.value.shell.artistDetail.detail!!.artwork
        assertEquals("https://fanart.example/logo.png", artwork.logoUrl)
        assertEquals("https://fanart.example/bg.jpg", artwork.backdropUrl)
        assertEquals("https://info.example/artist.jpg", artwork.backdropFallbackUrl)
        assertEquals(listOf<Pair<String, String?>>(mbid to "personal"), lookups)

        controllers.media.interfaceSettingsChanged(immersive.copy(showArtistTopTracks = false))
        runCurrent()
        assertEquals(1, lookups.size)
        assertEquals("https://fanart.example/logo.png", store.state.value.shell.artistDetail.detail!!.artwork.logoUrl)
    }

    @Test fun arrivingFanartTvArtworkKeepsFindInAurral() = runTest {
        val lookup = app.naviamp.domain.artwork.ExternalArtistArtworkLookup { _, _ ->
            app.naviamp.domain.artwork.ExternalArtistArtwork("https://fanart.example/logo.png")
        }
        val immersive = InterfaceSettings(artistPage = app.naviamp.domain.settings.ArtistPageDisplaySettings(
            style = app.naviamp.domain.settings.ArtistPageStyle.Immersive))
        val (store, controllers) = controller(
            MediaDetailTestProvider(artistMusicBrainzId = "f4a31f0a-51dd-4fa7-986d-3095c40c5ed9", withDiscovery = true),
            settings = immersive, externalArtwork = lookup)
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source-1")) }
        controllers.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A")
            .artistActionRequest(NaviampArtistMediaCommand.Select)))
        runCurrent()
        val detail = store.state.value.shell.artistDetail.detail!!
        assertEquals("https://fanart.example/logo.png", detail.artwork.logoUrl)
        assertEquals("source-1", detail.aurralSourceId)

        controllers.media.interfaceSettingsChanged(immersive.copy(showArtistTopTracks = false))
        runCurrent()
        assertEquals("source-1", store.state.value.shell.artistDetail.detail!!.aurralSourceId)
    }

    @Test fun standardArtistPageAndArtistsWithoutMusicBrainzIdNeverQueryFanartTv() = runTest {
        val mbid = "f4a31f0a-51dd-4fa7-986d-3095c40c5ed9"
        var lookups = 0
        val lookup = app.naviamp.domain.artwork.ExternalArtistArtworkLookup { _, _ -> lookups++; null }
        val immersive = InterfaceSettings(artistPage = app.naviamp.domain.settings.ArtistPageDisplaySettings(
            style = app.naviamp.domain.settings.ArtistPageStyle.Immersive))
        for ((settings, id) in listOf(InterfaceSettings() to mbid, immersive to null)) {
            val (store, controllers) = controller(MediaDetailTestProvider(artistMusicBrainzId = id), settings = settings,
                externalArtwork = lookup)
            controllers.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A")
                .artistActionRequest(NaviampArtistMediaCommand.Select)))
            runCurrent()
            assertNull(store.state.value.shell.artistDetail.detail!!.artwork.logoUrl)
        }
        assertEquals(0, lookups)
    }

    @Test fun sectionLayoutChangesKeepPartialAppearanceAndPlaylistStateWithoutNewLookups() = runTest {
        val provider = MediaDetailTestProvider()
        var popularReads = 0
        val (store, controllers) = controller(provider, popularOverride = { artist, _ ->
            popularReads++
            topMatches(artist, 10)
        })
        controllers.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A")
            .artistActionRequest(NaviampArtistMediaCommand.Select)))
        runCurrent()
        val playlists = store.state.value.shell.artistDetail.detail!!.playlists
        val reads = provider.playlistReads
        val settings = InterfaceSettings(artistPlaylistLayout = app.naviamp.domain.settings.AlbumCollectionLayout.Grid,
            artistAppearanceAlbumLayout = app.naviamp.domain.settings.AlbumCollectionLayout.Grid)
        store.updateShell { it.copy(general = it.general.copy(interfaceSettings = settings),
            artistDetail = it.artistDetail.copy(detail = it.artistDetail.detail!!.copy(
                appearanceLoadFailed = true, appearancesTruncated = true))) }
        controllers.media.interfaceSettingsChanged(settings)
        runCurrent()
        val detail = store.state.value.shell.artistDetail.detail!!
        assertTrue(detail.appearanceLoadFailed)
        assertTrue(detail.appearancesTruncated)
        assertEquals(playlists, detail.playlists)
        assertEquals(reads, provider.playlistReads)
        assertEquals(1, popularReads)
    }
    @Test fun openingAnArtistPlaylistAndGoingBackReloadsThatArtistAndRetainsNestedHistory() = runTest {
        val provider = MediaDetailTestProvider()
        val (store, controller) = controller(provider)
        controller.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-b", "Artist B")
            .artistActionRequest(NaviampArtistMediaCommand.Select)))
        controller.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A")
            .artistActionRequest(NaviampArtistMediaCommand.Select)))
        runCurrent()
        val match = store.state.value.shell.artistDetail.detail!!.playlists.items.single()
        val playlists = NaviampCorePlaylistBrowseController(store, NaviampCoreMediaProviderSource { provider }, controller.navigation)
        playlists.execute(NaviampCoreCommand.Media.ItemAction(
            app.naviamp.ui.NaviampMediaItemActionRequest(match,
                app.naviamp.ui.NaviampMediaItemCommand.Playlist(app.naviamp.ui.NaviampPlaylistMediaCommand.Select))))
        assertEquals("mine", store.state.value.shell.playlistDetail.detail?.playlist?.id)
        assertNull(store.state.value.shell.artistDetail.detail)
        controller.navigation.dispatch(NaviampCoreCommand.Navigation.BackFromPlaylist)
        runCurrent()
        assertNull(store.state.value.shell.playlistDetail.selectedPlaylist)
        assertEquals("artist-a", store.state.value.shell.artistDetail.detail?.artist?.id)
        assertEquals(listOf("mine"), store.state.value.shell.artistDetail.detail!!.playlists.items.map { it.id })
        controller.navigation.dispatch(NaviampCoreCommand.Navigation.BackFromArtist)
        runCurrent()
        assertEquals("artist-b", store.state.value.shell.artistDetail.detail?.artist?.id)
    }
    @Test
    fun artistPlaylistsLoadAfterDetailsAndSettingStopsAndRestartsTheLookup() = runTest {
        val gate = CompletableDeferred<Unit>()
        val provider = MediaDetailTestProvider(playlistGate = gate)
        val (store, controller) = controller(provider)
        controller.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A")
            .artistActionRequest(NaviampArtistMediaCommand.Select)))
        assertNotNull(store.state.value.shell.artistDetail.detail)
        runCurrent()
        assertTrue(store.state.value.shell.artistDetail.detail!!.playlists.loading)
        assertEquals(1, provider.playlistReads)
        controller.media.interfaceSettingsChanged(InterfaceSettings(showArtistPlaylists = false))
        runCurrent()
        assertTrue(!store.state.value.shell.artistDetail.detail!!.playlistsVisible)
        assertTrue(!store.state.value.shell.artistDetail.detail!!.playlists.loading)
        assertEquals(1, provider.cancelledPlaylistReads)
        gate.complete(Unit)
        controller.media.interfaceSettingsChanged(InterfaceSettings(showArtistPlaylists = true))
        runCurrent()
        assertEquals(listOf("mine"), store.state.value.shell.artistDetail.detail!!.playlists.items.map { it.id })
        assertEquals(2, provider.playlistReads)
        controller.media.interfaceSettingsChanged(InterfaceSettings(showArtistInformation = false))
        assertEquals(listOf("mine"), store.state.value.shell.artistDetail.detail!!.playlists.items.map { it.id })
    }

    @Test
    fun disabledSettingSkipsRequestsAndNewArtistAndSourceInvalidateOldReads() = runTest {
        val gate = CompletableDeferred<Unit>()
        val provider = MediaDetailTestProvider(playlistGate = gate)
        val (store, controller) = controller(provider)
        store.updateShell { it.copy(general = it.general.copy(interfaceSettings = InterfaceSettings(showArtistPlaylists = false))) }
        controller.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A")
            .artistActionRequest(NaviampArtistMediaCommand.Select)))
        runCurrent()
        assertEquals(0, provider.playlistReads)
        controller.media.interfaceSettingsChanged(InterfaceSettings(showArtistPlaylists = true))
        runCurrent()
        assertEquals(1, provider.playlistReads)
        store.updateShell { it.copy(general = it.general.copy(interfaceSettings = InterfaceSettings())) }
        controller.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-b", "Artist B")
            .artistActionRequest(NaviampArtistMediaCommand.Select)))
        runCurrent()
        assertEquals(1, provider.cancelledPlaylistReads)
        assertEquals("artist-b", store.state.value.shell.artistDetail.detail!!.artist.id)
        controller.media.resetForSourceChange()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertNull(store.state.value.shell.artistDetail.detail)
        assertEquals(2, provider.cancelledPlaylistReads)
    }

    @Test fun artistTopTracksToggleAndLimitsApplyLiveWithoutReloadingDiscography() = runTest {
        val limits = mutableListOf<Int>()
        val (store, controllers) = controller(MediaDetailTestProvider(), popularOverride = { artist, limit ->
            limits += limit
            topMatches(artist, 80)
        })
        controllers.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A")
            .artistActionRequest(NaviampArtistMediaCommand.Select)))
        assertEquals(10, store.state.value.shell.artistDetail.detail?.popularTracks?.size)
        runCurrent()
        val playlists = store.state.value.shell.artistDetail.detail?.playlists
        assertEquals(listOf("mine"), playlists?.items?.map { it.id })
        val albums = store.state.value.shell.artistDetail.detail?.albums
        fun settings(visible: Boolean, limit: Int) {
            val value = InterfaceSettings(showArtistTopTracks = visible, artistTopTracksLimit = limit)
            store.updateShell { it.copy(general = it.general.copy(interfaceSettings = value)) }
            controllers.media.interfaceSettingsChanged(value)
        }
        settings(true, 50)
        assertEquals(50, store.state.value.shell.artistDetail.detail?.popularTracks?.size)
        settings(false, 50)
        assertEquals(false, store.state.value.shell.artistDetail.detail?.popularTracksVisible)
        assertEquals(0, store.state.value.shell.artistDetail.detail?.popularTracks?.size)
        assertEquals(listOf(25, 50), limits)
        settings(true, 5)
        assertEquals(5, store.state.value.shell.artistDetail.detail?.popularTracks?.size)
        assertEquals(albums, store.state.value.shell.artistDetail.detail?.albums)
        assertEquals(listOf(25, 50, 25), limits)
        assertEquals(playlists, store.state.value.shell.artistDetail.detail?.playlists)
    }

    @Test fun disabledArtistTopTracksSkipDiscoveryAndIgnoreLateResultsAfterHideOrSourceReset() = runTest {
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val (store, controllers) = controller(MediaDetailTestProvider(),
            settings = InterfaceSettings(showArtistTopTracks = false), popularOverride = { artist, _ ->
                calls++
                gate.await()
                topMatches(artist, 50)
            })
        controllers.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A")
            .artistActionRequest(NaviampArtistMediaCommand.Select)))
        assertEquals(0, calls)
        assertNotNull(store.state.value.shell.artistDetail.detail)
        fun settings(visible: Boolean) {
            val value = InterfaceSettings(showArtistTopTracks = visible, artistTopTracksLimit = 50)
            store.updateShell { it.copy(general = it.general.copy(interfaceSettings = value)) }
            controllers.media.interfaceSettingsChanged(value)
        }
        settings(true)
        assertEquals(1, calls)
        settings(false)
        gate.complete(Unit)
        runCurrent()
        assertEquals(0, store.state.value.shell.artistDetail.detail?.popularTracks?.size)
        assertNull(store.state.value.shell.artistDetail.detail?.popularTracksStatus)
        controllers.media.resetForSourceChange()
        runCurrent()
        assertNull(store.state.value.shell.artistDetail.detail)
    }

    @Test fun lateTopTracksCannotReplaceAnotherArtistOrReappearAfterSourceReset() = runTest {
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val (store, controllers) = controller(MediaDetailTestProvider(), popularOverride = { artist, _ ->
            val gate = gates.getOrPut(artist.id.value) { CompletableDeferred() }
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { gate.await() }
            topMatches(artist, 20)
        })
        suspend fun open(id: String) = controllers.execute(NaviampCoreCommand.Media.ItemAction(
            mediaItem(id, id).artistActionRequest(NaviampArtistMediaCommand.Select)))
        open("artist-a")
        open("artist-b")
        gates.getValue("artist-a").complete(Unit)
        runCurrent()
        assertEquals("artist-b", store.state.value.shell.artistDetail.detail?.artist?.id)
        assertTrue(store.state.value.shell.artistDetail.detail!!.popularTracks.isEmpty())
        controllers.media.resetForSourceChange()
        gates.getValue("artist-b").complete(Unit)
        runCurrent()
        assertNull(store.state.value.shell.artistDetail.detail)
    }

    private fun topMatches(artist: Artist, count: Int) = (1..count).map { index ->
        app.naviamp.domain.popular.ArtistPopularTrackMatch(
            app.naviamp.domain.popular.ArtistPopularTrackCandidate("test", "$index", index, "Popular $index"),
            track("${artist.id.value}-$index", "Popular $index"), 0L)
    }

    @Test
    fun nativeReverseCreditResultsUseSharedAppearanceReconciliationWithoutStorageFallback() = runTest {
        var fallbackCalled = false
        val provider = MediaDetailTestProvider(nativeDiscography = true)
        val (store, controller) = controller(
            provider = provider,
            discographyAppearances = { _, _, _ ->
                fallbackCalled = true
                ArtistDiscographyAppearances()
            },
        )

        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                mediaItem("artist-a", "Artist A").artistActionRequest(NaviampArtistMediaCommand.Select),
            ),
        )

        assertTrue(!fallbackCalled)
        assertEquals(listOf("Compilation"), store.state.value.shell.artistDetail.detail?.appearanceAlbums?.map { it.title })
        assertEquals(listOf("Guest Verse"), store.state.value.shell.artistDetail.detail?.appearanceTracks?.map { it.title })
    }

    @Test
    fun providerWithoutReverseCreditQueryUsesSourceScopedStorageAppearances() = runTest {
        var requestedSource: String? = null
        var requestedPrimaryAlbums = emptySet<AlbumId>()
        val provider = MediaDetailTestProvider()
        val (store, controller) = controller(
            provider = provider,
            discographyAppearances = { sourceId, _, primaryAlbumIds ->
                requestedSource = sourceId
                requestedPrimaryAlbums = primaryAlbumIds
                ArtistDiscographyAppearances(
                    albums = listOf(Album(AlbumId("appearance"), "Compilation", "Various Artists", null, null)),
                    tracks = listOf(track("guest-track", "Guest Verse", AlbumId("appearance"))),
                )
            },
        )

        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                mediaItem("artist-a", "Artist A").artistActionRequest(NaviampArtistMediaCommand.Select),
            ),
        )

        assertEquals("source", requestedSource)
        assertEquals(setOf(AlbumId("album-artist-a")), requestedPrimaryAlbums)
        assertEquals(listOf("Compilation"), store.state.value.shell.artistDetail.detail?.appearanceAlbums?.map { it.title })
        assertEquals(listOf("Guest Verse"), store.state.value.shell.artistDetail.detail?.appearanceTracks?.map { it.title })
    }

    @Test
    fun albumSelectionOwnsNavigationLoadingMappingAndCapabilities() = runTest {
        val provider = MediaDetailTestProvider()
        val (store, controller) = controller(provider)

        controller.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("album-1", "Requested album").albumActionRequest(NaviampArtistAlbumCommand.Select)))

        val state = store.state.value
        assertEquals(SharedRoute.Home, state.shell.shellChrome.selectedRoute)
        assertEquals("Canonical album", state.shell.albumDetail.selectedAlbum?.title)
        assertTrue(state.shell.albumDetail.selectedAlbum?.canFavorite == true)
        assertEquals("Track one", state.shell.albumDetail.detail?.tracks?.single()?.title)
        assertTrue(state.shell.albumDetail.detail?.tracks?.single()?.popular == true)
        assertEquals(app.naviamp.ui.NaviampMediaDetailStatus.Connected, state.shell.albumDetail.status)
    }

    @Test
    fun artistSelectionOwnsEnrichmentMappingAndNestedBackHistory() = runTest {
        val provider = MediaDetailTestProvider()
        val (store, controller) = controller(provider)

        controller.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A").artistActionRequest(NaviampArtistMediaCommand.Select)))
        controller.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-b", "Artist B").artistActionRequest(NaviampArtistMediaCommand.Select)))
        assertEquals("Artist B", store.state.value.shell.artistDetail.detail?.artist?.title)

        controller.navigation.dispatch(NaviampCoreCommand.Navigation.BackFromArtist)
        runCurrent()

        val detail = assertNotNull(store.state.value.shell.artistDetail.detail)
        assertEquals("Artist A", detail.artist.title)
        assertEquals("Popular Artist A", detail.popularTracks.single().title)
        assertTrue(detail.similarArtists.isEmpty())
        assertTrue(!detail.similarArtistsExpanded)

        controller.media.toggleSimilarArtists(mediaItem("artist-a", "Artist A"))
        val expanded = assertNotNull(store.state.value.shell.artistDetail.detail)
        assertEquals("Similar Artist A", expanded.similarArtists.single().title)
        assertTrue(expanded.similarArtistsExpanded)

        controller.media.toggleSimilarArtists(mediaItem("artist-a", "Artist A"))
        val collapsed = assertNotNull(store.state.value.shell.artistDetail.detail)
        assertTrue(collapsed.similarArtists.isEmpty())
        assertTrue(!collapsed.similarArtistsExpanded)
        assertEquals(SharedRoute.Home, store.state.value.shell.shellChrome.selectedRoute)
    }

    @Test
    fun staleArtistLoadCannotOverwriteANewerSelection() = runTest {
        val firstArtistGate = CompletableDeferred<Unit>()
        val provider = MediaDetailTestProvider(firstArtistGate)
        val (store, controller) = controller(provider)

        val first = launch {
            controller.media.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist A").artistActionRequest(NaviampArtistMediaCommand.Select)))
        }
        runCurrent()
        controller.media.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-b", "Artist B").artistActionRequest(NaviampArtistMediaCommand.Select)))
        firstArtistGate.complete(Unit)
        first.join()

        assertEquals("Artist B", store.state.value.shell.artistDetail.detail?.artist?.title)
    }

    @Test
    fun missingProviderStillNavigatesAndPublishesACompleteFailureState() = runTest {
        val (store, controller) = controller(null)

        controller.media.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("album-1", "Album").albumActionRequest(NaviampArtistAlbumCommand.Select)))
        assertEquals(SharedRoute.Home, store.state.value.shell.shellChrome.selectedRoute)
        assertNull(store.state.value.shell.albumDetail.detail)
        assertEquals(app.naviamp.ui.NaviampMediaDetailStatus.AlbumDisconnected, store.state.value.shell.albumDetail.status)

        controller.media.execute(NaviampCoreCommand.Media.ItemAction(mediaItem("artist-a", "Artist").artistActionRequest(NaviampArtistMediaCommand.Select)))

        assertNull(store.state.value.shell.albumDetail.selectedAlbum)
        assertNull(store.state.value.shell.artistDetail.detail)
        assertEquals(app.naviamp.ui.NaviampMediaDetailStatus.ArtistDisconnected, store.state.value.shell.artistDetail.status)
    }

    @Test
    fun artistSelectionClearsCompetingAlbumAndPlaylistPresentation() = runTest {
        val provider = MediaDetailTestProvider()
        val (store, controller) = controller(provider)
        store.updateShell { shell ->
            shell.copy(
                albumDetail = shell.albumDetail.copy(selectedAlbum = mediaItem("old-album", "Old Album")),
                playlistDetail = NaviampPlaylistDetailScreenUi(
                    selectedPlaylist = mediaItem("old-playlist", "Old Playlist"),
                ),
            )
        }

        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                mediaItem("artist-a", "Artist A").artistActionRequest(NaviampArtistMediaCommand.Select),
            ),
        )

        assertNull(store.state.value.shell.albumDetail.selectedAlbum)
        assertNull(store.state.value.shell.playlistDetail.selectedPlaylist)
        assertNotNull(store.state.value.shell.artistDetail.detail)
    }

    @Test
    fun informationVisibilityChangesRemapLoadedDetailsImmediatelyAndIndependently() = runTest {
        val provider = MediaDetailTestProvider()
        val (store, controller) = controller(provider)

        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                mediaItem("album-1", "Album").albumActionRequest(NaviampArtistAlbumCommand.Select),
            ),
        )
        runCurrent()
        assertEquals("Album notes", store.state.value.shell.albumDetail.detail?.information)

        controller.media.interfaceSettingsChanged(
            InterfaceSettings(showArtistInformation = true, showAlbumInformation = false),
        )
        assertNull(store.state.value.shell.albumDetail.detail?.information)

        controller.media.interfaceSettingsChanged(
            InterfaceSettings(showArtistInformation = false, showAlbumInformation = true),
        )
        assertEquals("Album notes", store.state.value.shell.albumDetail.detail?.information)

        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                mediaItem("artist-b", "Artist B").artistActionRequest(NaviampArtistMediaCommand.Select),
            ),
        )
        assertEquals("Artist biography", store.state.value.shell.artistDetail.detail?.biography)

        controller.media.interfaceSettingsChanged(
            InterfaceSettings(showArtistInformation = false, showAlbumInformation = true),
        )
        assertNull(store.state.value.shell.artistDetail.detail?.biography)

        controller.media.interfaceSettingsChanged(
            InterfaceSettings(showArtistInformation = true, showAlbumInformation = false),
        )
        assertEquals("Artist biography", store.state.value.shell.artistDetail.detail?.biography)
    }

    @Test
    fun interfaceChangesDoNotReopenAClosedCachedAlbumDetail() = runTest {
        val provider = MediaDetailTestProvider()
        val (store, controller) = controller(provider)

        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                mediaItem("album-1", "Album").albumActionRequest(NaviampArtistAlbumCommand.Select),
            ),
        )
        assertNotNull(store.state.value.shell.albumDetail.selectedAlbum)

        controller.navigation.dispatch(NaviampCoreCommand.Navigation.BackFromAlbum)
        assertNull(store.state.value.shell.albumDetail.selectedAlbum)

        controller.media.interfaceSettingsChanged(InterfaceSettings(showAlbumInformation = false))

        assertNull(store.state.value.shell.albumDetail.selectedAlbum)
        assertNull(store.state.value.shell.albumDetail.detail)
    }

    @Test
    fun albumInformationEnrichesAnAlreadyVisibleAlbumAfterAProviderDelay() = runTest {
        val albumInfoGate = CompletableDeferred<Unit>()
        val provider = MediaDetailTestProvider(albumInfoGate = albumInfoGate)
        val (store, controller) = controller(provider)

        val load = launch {
            controller.execute(
                NaviampCoreCommand.Media.ItemAction(
                    mediaItem("album-1", "Album").albumActionRequest(NaviampArtistAlbumCommand.Select),
                ),
            )
        }
        runCurrent()

        assertEquals("Canonical album", store.state.value.shell.albumDetail.detail?.album?.title)
        assertNull(store.state.value.shell.albumDetail.detail?.information)

        albumInfoGate.complete(Unit)
        runCurrent()
        load.join()

        assertEquals("Album notes", store.state.value.shell.albumDetail.detail?.information)
    }

    @Test
    fun lateAlbumInformationKeepsAFavoriteMadeWhileItLoaded() = runTest {
        val albumInfoGate = CompletableDeferred<Unit>()
        val registry = NaviampCoreMediaRegistry()
        val (store, controller) = controller(MediaDetailTestProvider(albumInfoGate = albumInfoGate), registry = registry)
        controller.execute(NaviampCoreCommand.Media.ItemAction(
            mediaItem("album-1", "Album").albumActionRequest(NaviampArtistAlbumCommand.Select)))
        runCurrent()

        registry.updateHearts(app.naviamp.domain.library.FavoriteChanges(
            mapOf(app.naviamp.domain.library.FavoriteKind.Album to mapOf("album-1" to "2026-01-01T00:00:00Z"))))
        albumInfoGate.complete(Unit)
        runCurrent()

        val detail = store.state.value.shell.albumDetail.detail!!
        assertEquals("Album notes", detail.information)
        assertTrue(detail.album.favoriteActive)
        assertEquals("2026-01-01T00:00:00Z", registry.albumDetails?.album?.favoritedAtIso8601)
    }

    @Test
    fun popularTrackEnrichmentCannotDelayAlbumInformation() = runTest {
        val popularTracksGate = CompletableDeferred<Unit>()
        val provider = MediaDetailTestProvider()
        val (store, controller) = controller(provider, popularTracksGate)

        val load = launch {
            controller.execute(
                NaviampCoreCommand.Media.ItemAction(
                    mediaItem("album-1", "Album").albumActionRequest(NaviampArtistAlbumCommand.Select),
                ),
            )
        }
        runCurrent()

        assertEquals("Album notes", store.state.value.shell.albumDetail.detail?.information)

        popularTracksGate.complete(Unit)
        load.join()

        assertEquals("Album notes", store.state.value.shell.albumDetail.detail?.information)
        assertTrue(store.state.value.shell.albumDetail.detail?.tracks?.single()?.popular == true)
    }

    private fun kotlinx.coroutines.test.TestScope.controller(
        provider: MediaProvider?,
        popularTracksGate: CompletableDeferred<Unit>? = null,
        discographyAppearances: (String, ArtistId, Set<AlbumId>) -> ArtistDiscographyAppearances =
            { _, _, _ -> ArtistDiscographyAppearances() },
        settings: InterfaceSettings = InterfaceSettings(),
        popularOverride: (suspend (Artist, Int) -> List<app.naviamp.domain.popular.ArtistPopularTrackMatch>)? = null,
        externalArtwork: app.naviamp.domain.artwork.ExternalArtistArtworkLookup =
            app.naviamp.domain.artwork.ExternalArtistArtworkLookup { _, _ -> null },
        registry: NaviampCoreMediaRegistry = NaviampCoreMediaRegistry(),
    ): Pair<NaviampCoreStateStore, MediaDetailControllers> {
        val store = NaviampCoreStateStore()
        store.updateShell { it.copy(general = it.general.copy(interfaceSettings = settings)) }
        lateinit var media: NaviampCoreMediaDetailController
        val navigation = NaviampCoreNavigationController(
            navigation = NaviampNavigationController(),
            stateStore = store,
            artistNavigator = NaviampCoreArtistNavigator { media.openArtist(it) },
        )
        media = NaviampCoreMediaDetailController(
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { provider },
            navigationController = navigation,
            scope = backgroundScope,
            mediaRegistry = registry,
            discovery = NaviampCoreArtistDiscoveryServices(
                sourceId = { "source" },
                popularTracks = { _, artist, _ ->
                    popularTracksGate?.await()
                    val popularId = if (artist.name == "Artist") "track-1" else "popular-${artist.id.value}"
                    listOf(
                        app.naviamp.domain.popular.ArtistPopularTrackMatch(
                            candidate = app.naviamp.domain.popular.ArtistPopularTrackCandidate(
                                source = "test",
                                sourceTrackId = popularId,
                                rank = 1,
                                title = "Popular ${artist.name}",
                            ),
                            matchedTrack = track(popularId, "Popular ${artist.name}"),
                            fetchedAtEpochMillis = 0,
                        ),
                    )
                },
                similarArtists = { artist, _ ->
                    listOf(
                        app.naviamp.domain.popular.SimilarArtistMatch(
                            candidate = app.naviamp.domain.popular.SimilarArtistCandidate(
                                source = "test",
                                sourceArtistId = "similar-${artist.id.value}",
                                name = "Similar ${artist.name}",
                            ),
                        ),
                    )
                },
                discographyAppearances = discographyAppearances,
                externalArtistArtwork = externalArtwork,
                artistTopTracks = { _, artist, limit -> app.naviamp.domain.popular.ArtistPopularTracksLookup(
                    popularOverride?.invoke(artist, limit) ?: run {
                        popularTracksGate?.await()
                        topMatches(artist, 1).map { it.copy(matchedTrack = track("popular-${artist.id.value}", "Popular ${artist.name}")) }
                    },
                ) },
            ),
        )
        return store to MediaDetailControllers(media, navigation)
    }

    private fun mediaItem(id: String, title: String) = SharedMediaItemUi(id = id, title = title, subtitle = "")
}

private data class MediaDetailControllers(
    val media: NaviampCoreMediaDetailController,
    val navigation: NaviampCoreNavigationController,
) {
    suspend fun execute(command: NaviampCoreCommand) = media.execute(command)
}

private class MediaDetailTestProvider(
    private val firstArtistGate: CompletableDeferred<Unit>? = null,
    private val albumInfoGate: CompletableDeferred<Unit>? = null,
    private val nativeDiscography: Boolean = false,
    private val trackRadioSupported: Boolean = false,
    private val playlistGate: CompletableDeferred<Unit>? = null,
    private val artistMusicBrainzId: String? = null,
    private val withDiscovery: Boolean = false,
) : MediaProvider {
    override val discovery: app.naviamp.domain.provider.ProviderDiscovery?
        get() = if (withDiscovery) app.naviamp.domain.provider.ProviderDiscovery { error("unused") } else null
    var playlistReads = 0
    var cancelledPlaylistReads = 0
    override suspend fun playlists(limit: Int) = listOf(app.naviamp.domain.Playlist("mine", "My playlist", 1))
    override suspend fun playlistOwnedByCurrentUser(playlist: app.naviamp.domain.Playlist) = true
    override suspend fun playlistTracks(playlistId: String): List<Track> {
        playlistReads++
        try { playlistGate?.await() } catch (cause: kotlinx.coroutines.CancellationException) {
            cancelledPlaylistReads++
            throw cause
        }
        return listOf(track("member", "Member").copy(artistId = ArtistId("artist-a"), artistName = "Artist A"))
    }
    override val id = ProviderId("media-detail")
    override val displayName = "Media detail"
    override val capabilities = ProviderCapabilities(
        supportsStreamingTranscode = false,
        supportsDownloadTranscode = false,
        supportsArtistRadio = false,
        supportsAlbumRadio = false,
        supportsTrackRadio = trackRadioSupported,
        supportsArtistFavorites = true,
        supportsAlbumFavorites = true,
        supportsArtistDiscography = nativeDiscography,
    )

    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<Album>()
    override suspend fun album(albumId: AlbumId) = AlbumDetails(
        album = Album(albumId, "Canonical album", "Artist", "cover", null),
        tracks = listOf(track("track-1", "Track one", albumId)),
    )

    override suspend fun albumInfo(albumId: AlbumId): AlbumInfo {
        albumInfoGate?.await()
        return AlbumInfo(notes = "Album notes", largeImageUrl = "https://info.example/album.jpg")
    }

    override suspend fun artist(artistId: ArtistId): ArtistDetails {
        if (artistId.value == "artist-a") firstArtistGate?.await()
        val artist = Artist(
            artistId,
            artistId.value.split('-').joinToString(" ") { part -> part.replaceFirstChar(Char::uppercase) },
        )
        return ArtistDetails(
            artist = artist,
            albums = listOf(Album(AlbumId("album-${artistId.value}"), "Album", artist.name, null, null)),
            info = ArtistInfo("Artist biography", null, null, "https://info.example/artist.jpg", musicBrainzId = artistMusicBrainzId),
        )
    }

    override suspend fun artistDiscography(artistId: ArtistId): app.naviamp.domain.media.ArtistDiscography {
        val primary = artist(artistId)
        if (!nativeDiscography) return app.naviamp.domain.media.ArtistDiscography(primary)
        val primaryAlbum = primary.albums.single()
        val compilation = Album(AlbumId("appearance"), "Compilation", "Various Artists", null, null)
        val primaryTrack = track("own-track", "Own Track", primaryAlbum.id)
        val guestTrack = track("guest-track", "Guest Verse", compilation.id)
        return app.naviamp.domain.media.ArtistDiscography(
            primary = primary,
            appearanceAlbums = listOf(primaryAlbum, compilation, compilation),
            appearanceTracks = listOf(primaryTrack, guestTrack, guestTrack),
        )
    }

    override suspend fun artists(limit: Int) = emptyList<Artist>()
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun search(query: String, limit: Int) = MediaSearchResults()
    override suspend fun streamUrl(request: StreamRequest) = "https://stream.example"
    override fun coverArtUrl(coverArtId: String) = "https://art.example/$coverArtId"
}

private fun track(id: String, title: String, albumId: AlbumId? = null) = Track(
    id = app.naviamp.domain.TrackId(id),
    title = title,
    artistName = "Artist",
    albumId = albumId,
    albumTitle = "Album",
    durationSeconds = 180,
    coverArtId = "cover",
    audioInfo = null,
    replayGain = null,
)
