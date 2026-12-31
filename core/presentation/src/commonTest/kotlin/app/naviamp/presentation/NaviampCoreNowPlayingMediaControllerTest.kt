package app.naviamp.presentation

import app.naviamp.app.NaviampKeepDownloadedReconciliationApplication
import app.naviamp.app.NaviampKeepDownloadedToggleResult
import app.naviamp.app.NaviampLivePlaybackController
import app.naviamp.app.NaviampLivePlaybackState
import app.naviamp.app.NaviampPlaybackQueueCoordinator
import app.naviamp.app.NaviampRecentRadioStreamController
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Playlist
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.DownloadJobUpdate
import app.naviamp.domain.connect.NaviampConnectMediaType
import app.naviamp.domain.connect.NaviampConnectPlaybackContext
import app.naviamp.domain.connect.NaviampConnectSourceIdentity
import app.naviamp.domain.connect.NaviampConnectStartMedia
import app.naviamp.domain.cache.KeepDownloadedCollectionPolicy
import app.naviamp.domain.home.HomeAlbumYear
import app.naviamp.domain.home.HomeLibraryRepository
import app.naviamp.domain.media.RelatedTracksSource
import app.naviamp.domain.playback.EmptyPlaybackProfileRepository
import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackProfileRepository
import app.naviamp.domain.playback.PlaybackProfileTarget
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.playback.PlaybackTransitionMode
import app.naviamp.domain.playback.resolveAgainst
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.playback.PlaybackQueueNavigationCommand
import app.naviamp.domain.playback.PlaybackSource
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.playback.PlaybackVisualizerFrame
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.RepeatMode
import app.naviamp.domain.settings.LyricsDisplayPreference
import app.naviamp.ui.NaviampConnectionSettingsUi
import app.naviamp.ui.NaviampPlaylistChoiceUi
import app.naviamp.ui.NaviampVisualizer
import app.naviamp.ui.VisualizerCycleDirection
import app.naviamp.ui.cycleNaviampVisualizer
import app.naviamp.ui.NowPlayingCurrentTrackAction
import app.naviamp.ui.NowPlayingCurrentTrackUiActionRequest
import app.naviamp.ui.NowPlayingCurrentTrackTarget
import app.naviamp.ui.NowPlayingDisplayAction
import app.naviamp.ui.NowPlayingDisplayActionRequest
import app.naviamp.ui.NowPlayingItemAction
import app.naviamp.ui.NowPlayingItemActionRequest
import app.naviamp.ui.NowPlayingItemTarget
import app.naviamp.ui.NowPlayingSelectionAction
import app.naviamp.ui.NowPlayingSelectionActionRequest
import app.naviamp.ui.toSharedHomeUi
import app.naviamp.ui.SharedRoute
import app.naviamp.ui.SharedMediaItemUi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import app.naviamp.domain.diagnostics.NaviampLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreNowPlayingMediaControllerTest {
    @Test fun delayedFavoriteCannotReplaceANewerTrackOrCrossSourceOrCancellation() = runTest {
        for (mode in listOf("track", "source", "cancel")) {
            val fixture = mediaFixture(this)
            val gate = CompletableDeferred<Unit>()
            fixture.provider.favoriteGate = gate
            val request = async { fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.ToggleFavorite)) }
            runCurrent()
            when (mode) {
                "track" -> fixture.live.updateCurrentTrack(nowPlayingTrack("new-current"))
                "source" -> fixture.store.update { it.copy(sourceGeneration = it.sourceGeneration + 1) }
                else -> request.cancel()
            }
            gate.complete(Unit)
            if (mode == "cancel") request.join() else request.await()
            assertEquals(if (mode == "track") "new-current" else "current", fixture.live.state.value.currentTrack?.id?.value)
            if (mode != "track") assertNull(fixture.live.state.value.currentTrack?.favoritedAtIso8601)
            else assertEquals("now", fixture.live.state.value.queue.tracks.first { it.id.value == "current" }.favoritedAtIso8601)
        }
    }

    @Test fun vehicleRadioAcknowledgementDistinguishesReadyFailedEmptyAndBusy() = runTest {
        val fixture = mediaFixture(this)
        fun applied(result: NaviampCoreCommandResult?) = (result as NaviampCoreCommandResult.PlaybackActionApplied).applied
        assertTrue(applied(fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))))
        fixture.provider.trackRadioFailure = IllegalStateException("failed")
        assertFalse(applied(fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))))
        fixture.provider.trackRadioFailure = null
        fixture.provider.trackRadioTracks = listOf(nowPlayingTrack("current"))
        assertFalse(applied(fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))))
        val gate = CompletableDeferred<Unit>()
        fixture.provider.trackRadioGate = gate
        val pending = async { fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio)) }
        runCurrent()
        assertFalse(applied(fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))))
        gate.complete(Unit)
        pending.await()
    }

    @Test fun automotiveRecentTrackTapAndVoiceSearchPlayHistoryWithEmptySearchResults() = runTest {
        val fixture = mediaFixture(this)
        val tracks = listOf(nowPlayingTrack("recent-first"), nowPlayingTrack("recent-second"))
        val history = app.naviamp.domain.home.HomeContent(recentlyPlayedTracks = tracks)
        val registry = NaviampCoreMediaRegistry().also {
            it.updateHome(history, app.naviamp.domain.sonichome.SonicHomeDiscoveryRows())
        }
        fixture.store.updateShell { it.copy(home = it.home.copy(content =
            history.toSharedHomeUi(coverArtUrl = { null }))) }
        val commands = mutableListOf<NaviampCoreCommand>()
        val bridge = NaviampCoreExternalPlaybackBridge(fixture.store.state, commands::add)
        val controller = NaviampCoreTrackActionController(registry, fixture.transactions, openPlaylistMembership = {})
        assertTrue(registry.search.tracks.isEmpty())
        assertTrue(bridge.playMediaId(bridge.browseCategory(NaviampExternalRecentTracksId)[1].mediaId))
        controller.execute(commands.removeAt(0))
        assertEquals("recent-second", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(tracks, fixture.live.state.value.queue.tracks)
        assertEquals("recent-second:1", fixture.effects.selections.last())
        // Exercise the history search result rather than the higher-priority existing queue.
        fixture.store.updateShell { it.copy(nowPlaying = null) }
        assertTrue(bridge.playSearch("recent-first"))
        controller.execute(commands.single())
        assertEquals("recent-first", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals("recent-first:0", fixture.effects.selections.last())
    }

    @Test
    fun delayedLoadingPresentationCannotOverwriteNewerPlayingState() {
        for (alreadyPlaying in listOf(false, true)) {
            val track = nowPlayingTrack("current")
            val live = NaviampLivePlaybackController(NaviampLivePlaybackState(
                currentTrack = track, queue = PlaybackQueue(listOf(track), 0),
                playbackState = PlaybackState.Loading))
            val store = NaviampCoreStateStore()
            var duringProviderRead: (() -> Unit)? = null
            val providers = NaviampCoreMediaProviderSource {
                val callback = duringProviderRead
                duringProviderRead = null
                callback?.invoke()
                null
            }
            val presenter = NaviampCoreNowPlayingPresenter(store, providers, live,
                NaviampPlaybackQueueCoordinator(live), NowPlayingTestEffects(), NowPlayingTestSidecars())
            if (alreadyPlaying) {
                live.updatePlaybackState(PlaybackState.Playing)
                presenter.publish()
                live.updatePlaybackState(PlaybackState.Loading)
            }
            // Model a native callback publishing Playing while another callback maps Loading.
            duringProviderRead = {
                live.updatePlaybackState(PlaybackState.Playing)
                presenter.publish()
            }
            presenter.publish()
            assertEquals(PlaybackState.Playing, live.state.value.playbackState)
            assertEquals(true, store.state.value.shell.nowPlaying?.isPlaying)
            duringProviderRead = { throw IllegalStateException("Mapping failed") }
            assertFailsWith<IllegalStateException> { presenter.publish() }
            live.updatePlaybackState(PlaybackState.Paused)
            presenter.publish()
            assertEquals(true, store.state.value.shell.nowPlaying?.isPaused,
                "A failed mapping must release the publication owner and publish new state")
        }
    }

    @Test
    fun collapseClosesNowPlayingSynchronously() = runTest {
        val fixture = mediaFixture(this)
        fixture.store.updateShell { shell ->
            shell.copy(shellChrome = shell.shellChrome.copy(nowPlayingOpen = true))
        }

        val result = fixture.controller.dispatch(displayCommand(NowPlayingDisplayAction.Collapse))

        assertTrue(result is NaviampCoreImmediateCommandResult.Handled)
        assertFalse(fixture.store.state.value.shell.shellChrome.nowPlayingOpen)
    }

    @Test
    fun libraryAndAppearanceMenusOpenMembershipWithoutPlayback() = runTest {
        val fixture = mediaFixture(this)
        fixture.store.updateShell { it.copy(nowPlaying = null) }
        val track = nowPlayingTrack("current")
        val registry = NaviampCoreMediaRegistry()
        registry.updateLibraryTracks(listOf(track), true)
        registry.updateArtist(ArtistDetails(Artist(ArtistId("artist"), "Artist", null), emptyList()),
            appearanceTracks = listOf(track))
        val coordinator = NaviampCorePlaylistMembershipCoordinator(
            { fixture.provider }, { fixture.store.state.value.shell.playlistMembership },
            { editor -> fixture.store.updateShell { it.copy(playlistMembership = editor) } },
        )
        val controller = NaviampCoreTrackActionController(registry, fixture.transactions, openPlaylistMembership = coordinator::open)
        val request = app.naviamp.ui.SharedTrackRowActionRequest(
            app.naviamp.ui.SharedTrackRowUi("current", "Current", "Artist"),
            app.naviamp.ui.SharedTrackRowAction.AddToPlaylist,
        )
        for (command in listOf(NaviampCoreCommand.Library.TrackAction(request),
            NaviampCoreCommand.Detail.ArtistPopularTrack(request))) {
            controller.execute(command)
            assertEquals("current", fixture.store.state.value.shell.playlistMembership?.trackId)
            assertNull(fixture.store.state.value.shell.nowPlaying)
            coordinator.dismiss()
            assertNull(fixture.store.state.value.shell.playlistMembership)
        }
    }

    @Test
    fun dismissingLoadingEditorRejectsItsLateResponse() = runTest {
        val base = NowPlayingTestProvider()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val provider = object : MediaProvider by base {
            override suspend fun playlists(limit: Int): List<Playlist> { gate.await(); return base.playlists(limit) }
        }
        var editor: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
        val coordinator = NaviampCorePlaylistMembershipCoordinator({ provider }, { editor }, { editor = it })
        val opening = launch { coordinator.open(nowPlayingTrack("current")) }
        runCurrent()
        assertTrue(editor?.loading == true)
        coordinator.dismiss()
        gate.complete(Unit)
        opening.join()
        assertNull(editor)
    }

    @Test
    fun favoriteUpdatesReachNewLibraryAndAppearanceRegistrySurfaces() {
        val registry = NaviampCoreMediaRegistry()
        val album = Album(AlbumId("album"), "Album", "Artist", null, null)
        val artist = Artist(ArtistId("artist"), "Artist", "before")
        val track = nowPlayingTrack("appearance")
        registry.updateLibraryAlbums(listOf(album), true)
        registry.updateHome(app.naviamp.domain.home.HomeContent(favoriteArtists = listOf(artist)), app.naviamp.domain.sonichome.SonicHomeDiscoveryRows())
        registry.updateArtist(ArtistDetails(artist, emptyList()), appearanceAlbums = listOf(album), appearanceTracks = listOf(track))
        registry.updateAlbum(album.copy(favoritedAtIso8601 = "now"))
        registry.updateTrack(track.copy(favoritedAtIso8601 = "now"))
        registry.updateArtist(artist.copy(favoritedAtIso8601 = null))
        assertEquals("now", registry.libraryAlbums.single().favoritedAtIso8601)
        assertEquals("now", registry.artistAppearanceAlbums.single().favoritedAtIso8601)
        assertEquals("now", registry.artistAppearanceTracks.single().favoritedAtIso8601)
        assertNull(registry.home.favoriteArtists.single().favoritedAtIso8601)
    }

    @Test
    fun membershipCreationUsesTheEditorsTrackAndPreservesPendingSelections() = runTest {
        val base = NowPlayingTestProvider()
        var createdTrack: TrackId? = null
        val provider = object : MediaProvider by base {
            override suspend fun createPlaylist(name: String, trackIds: List<TrackId>): Playlist {
                createdTrack = trackIds.single()
                return Playlist("new", name, 1)
            }
        }
        var editor: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
        var published: Playlist? = null
        val coordinator = NaviampCorePlaylistMembershipCoordinator({ provider }, { editor }, { editor = it },
            onPlaylistCreated = { published = it })
        coordinator.open(nowPlayingTrack("next"))
        coordinator.toggle("playlist")
        coordinator.create("New playlist")
        assertEquals("new", published?.id)
        assertEquals(TrackId("next"), createdTrack)
        assertFalse(editor!!.rows.first().selected)
        assertTrue(editor!!.rows.last().selected)
        assertFalse(editor!!.saving)
    }

    @Test
    fun cancellingMembershipReadsReleasesLoadingAndDoesNotSwallowCancellation() = runTest {
        val base = NowPlayingTestProvider()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val provider = object : MediaProvider by base {
            override suspend fun playlists(limit: Int): List<Playlist> {
                entered.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        var editor: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
        val coordinator = NaviampCorePlaylistMembershipCoordinator({ provider }, { editor }, { editor = it })
        val job = launch { coordinator.open(nowPlayingTrack("current")) }
        entered.await()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(editor!!.loading)
        assertTrue(editor!!.loadingFailed)
        coordinator.dismiss()
        assertNull(editor)
    }

    @Test
    fun membershipDiscoveryFailureIsRetryableAndSmartPlaylistsAreReadOnly() = runTest {
        val base = NowPlayingTestProvider()
        var failing = true
        var mutations = 0
        val provider = object : MediaProvider by base {
            override suspend fun removeTrackFromPlaylist(playlistId: String, trackId: TrackId) { mutations++ }
            override suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) { mutations++ }
            override suspend fun playlists(limit: Int): List<Playlist> {
                if (failing) error("offline")
                return listOf(Playlist("smart", "Smart", 0, isSmart = true), Playlist("playlist", "Playlist", 4), Playlist("deleted", "Deleted", 0))
            }
            override suspend fun playlistTracks(playlistId: String): List<Track> {
                if (playlistId == "deleted") throw NoSuchElementException("deleted")
                return base.playlistTracks(if (playlistId == "smart") "playlist" else playlistId)
            }
        }
        var editor: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
        val coordinator = NaviampCorePlaylistMembershipCoordinator({ provider }, { editor }, { editor = it })
        coordinator.open(nowPlayingTrack("current"))
        assertTrue(editor!!.loadingFailed)
        assertFalse(editor!!.loading)
        failing = false
        coordinator.retry()
        assertFalse(editor!!.loadingFailed)
        assertEquals(listOf("smart", "playlist", "deleted"), editor!!.rows.map { it.playlist.id })
        assertTrue(editor!!.rows.first().selected)
        assertTrue(editor!!.rows.last().failed)
        assertTrue(editor!!.rows.first().ruleBased)
        coordinator.toggle("smart")
        assertTrue(editor!!.rows.first().selected)
        // Guard the transaction as well as the UI, even if a caller supplies an invalid edit.
        editor = editor!!.copy(rows = editor!!.rows.map { if (it.ruleBased) it.copy(selected = false) else it })
        coordinator.apply()
        assertEquals(0, mutations)
    }

    @Test
    fun membershipPartialFailureRetainsSuccessfulChangesAndAllowsRetry() = runTest {
        val base = NowPlayingTestProvider()
        val provider = object : MediaProvider by base {
            override suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) {
                error("write rejected")
            }
        }
        var editor: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
        val reconciled = mutableMapOf<String, List<Track>>()
        val coordinator = NaviampCorePlaylistMembershipCoordinator(
            { provider }, { editor }, { editor = it },
            onContentsReconciled = { id, tracks -> reconciled[id] = tracks },
        )
        coordinator.open(nowPlayingTrack("current"))
        coordinator.toggle("playlist")
        coordinator.toggle("playlist-2")
        coordinator.apply()
        assertFalse(editor!!.rows.first().selected)
        assertFalse(editor!!.rows.first().failed)
        assertTrue(editor!!.rows.last().failed)
        assertFalse(editor!!.saving)
        assertFalse(editor!!.saved)
        assertEquals(setOf("playlist", "playlist-2"), reconciled.keys)
        assertFalse(reconciled.getValue("playlist").any { it.id.value == "current" })
        coordinator.retry()
        assertFalse(editor!!.rows.last().failed)
        assertFalse(editor!!.rows.first().selected)
    }

    @Test
    fun membershipSourceChangeStopsBeforeTheNextMutationAndSaveCannotBeDismissed() = runTest {
        val base = NowPlayingTestProvider()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        var saving = false
        val provider = object : MediaProvider by base {
            override suspend fun playlistTracks(playlistId: String): List<Track> {
                if (saving) { entered.complete(Unit); gate.await() }
                return base.playlistTracks(playlistId)
            }
        }
        var active: MediaProvider = provider
        var editor: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
        val coordinator = NaviampCorePlaylistMembershipCoordinator({ active }, { editor }, { editor = it })
        coordinator.open(nowPlayingTrack("current"))
        coordinator.toggle("playlist-2")
        saving = true
        val job = launch { coordinator.apply() }
        entered.await()
        coordinator.dismiss()
        assertTrue(editor!!.saving)
        active = object : MediaProvider by base { override val cacheNamespace = "new-source" }
        editor = null // The shared source lifecycle clears the playback display.
        gate.complete(Unit)
        job.join()
        assertTrue(base.added.isEmpty())
        assertNull(editor)
    }

    @Test
    fun membershipLostWriteResponseAndOfflineReconciliationRetryWithoutDuplicates() = runTest {
        for (committed in listOf(false, true)) {
            val base = NowPlayingTestProvider()
            var offline = false
            var fail = true
            val provider = object : MediaProvider by base {
                override suspend fun playlistTracks(playlistId: String): List<Track> {
                    if (offline) error("Offline")
                    return base.playlistTracks(playlistId)
                }
                override suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) {
                    if (!fail || committed) base.addTracksToPlaylist(playlistId, trackIds)
                    if (fail) { offline = true; error("Connection lost") }
                }
            }
            var editor: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
            val coordinator = NaviampCorePlaylistMembershipCoordinator({ provider }, { editor }, { editor = it })
            coordinator.open(nowPlayingTrack("current"))
            coordinator.toggle("playlist-2")
            coordinator.apply()
            assertFalse(editor!!.saved)
            assertFalse(editor!!.saving)
            assertTrue(editor!!.rows.last().failed)
            offline = false
            fail = false
            coordinator.retry()
            if (!editor!!.rows.last().selected) coordinator.toggle("playlist-2")
            coordinator.apply()
            assertTrue(editor!!.saved)
            assertEquals(1, base.playlistTracks("playlist-2").count { it.id.value == "current" })
            assertEquals(1, base.added.size)
        }
    }

    @Test
    fun membershipCompletionAfterSwitchDoesNotTouchNewEditorOrProvider() = runTest {
        for (fails in listOf(false, true)) {
            val base = NowPlayingTestProvider()
            val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val release = kotlinx.coroutines.CompletableDeferred<Unit>()
            val old = object : MediaProvider by base {
                override suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) {
                    base.addTracksToPlaylist(playlistId, trackIds)
                    entered.complete(Unit)
                    release.await()
                    if (fails) error("Old response lost")
                }
            }
            val replacement = NowPlayingTestProvider()
            var active: MediaProvider = old
            var editor: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
            var callbacks = 0
            val coordinator = NaviampCorePlaylistMembershipCoordinator(
                { active }, { editor }, { editor = it }, onPlaylistChanged = { callbacks++ },
            )
            coordinator.open(nowPlayingTrack("current"))
            coordinator.toggle("playlist-2")
            val job = launch { coordinator.apply() }
            entered.await()
            coordinator.reset()
            active = object : MediaProvider by replacement { override val cacheNamespace = "new" }
            coordinator.open(nowPlayingTrack("current"))
            val expected = editor
            release.complete(Unit)
            job.join()
            assertEquals(expected, editor)
            assertEquals(0, callbacks)
            assertTrue(replacement.added.isEmpty())
            assertEquals(1, base.added.size)
        }
    }

    @Test
    fun freshMembershipOwnerRecoversCommittedStateWithoutReplayingLostDraft() = runTest {
        for (committed in listOf(false, true)) {
            val base = NowPlayingTestProvider()
            var oldEditor: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
            val old = NaviampCorePlaylistMembershipCoordinator({ base }, { oldEditor }, { oldEditor = it })
            old.open(nowPlayingTrack("current"))
            old.toggle("playlist-2")
            if (committed) base.addTracksToPlaylist("playlist-2", listOf(TrackId("current")))
            // A fresh owner has no access to the old draft or in-flight work after process death.
            var reopened: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
            val fresh = NaviampCorePlaylistMembershipCoordinator({ base }, { reopened }, { reopened = it })
            fresh.open(nowPlayingTrack("current"))
            assertEquals(committed, reopened!!.rows.last().selected)
            assertFalse(reopened!!.saved)
            assertFalse(reopened!!.saving)
            if (!committed) fresh.toggle("playlist-2")
            fresh.apply()
            assertEquals(1, base.playlistTracks("playlist-2").count { it.id.value == "current" })
            assertEquals(1, base.added.size)
        }
    }

    @Test
    fun membershipLoadingStopsAtOneHundredPlaylists() = runTest {
        val base = NowPlayingTestProvider()
        var reads = 0
        val provider = object : MediaProvider by base {
            override suspend fun playlists(limit: Int) = (0 until 101).map { Playlist("p-$it", "Playlist $it", 0) }
            override suspend fun playlistTracks(playlistId: String): List<Track> { reads++; return emptyList() }
        }
        var editor: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
        val coordinator = NaviampCorePlaylistMembershipCoordinator({ provider }, { editor }, { editor = it })
        coordinator.open(nowPlayingTrack("current"))
        assertEquals(100, reads)
        assertEquals(100, editor!!.rows.size)
        assertTrue(editor!!.truncated)
    }

    @Test
    fun successfulGeneratedRadioRecordsOnlyEligibleArtistActivity() = runTest {
        val trackFixture = mediaFixture(this)
        trackFixture.artistActivity.favoriteArtistIds += ArtistId("artist")

        trackFixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))

        assertEquals(listOf("source:artist:Artist:now"), trackFixture.artistActivity.trackRadioRecords)

        val unfavoritedFixture = mediaFixture(this)
        unfavoritedFixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))
        assertTrue(unfavoritedFixture.artistActivity.trackRadioRecords.isEmpty())

        val failedFixture = mediaFixture(this)
        failedFixture.artistActivity.favoriteArtistIds += ArtistId("artist")
        failedFixture.provider.trackRadioFailure = IllegalStateException("radio failed")
        failedFixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))
        assertTrue(failedFixture.artistActivity.trackRadioRecords.isEmpty())

        val unidentifiedFixture = mediaFixture(this)
        unidentifiedFixture.artistActivity.favoriteArtistIds += ArtistId("artist")
        unidentifiedFixture.live.replace(
            unidentifiedFixture.live.state.value.copy(
                currentTrack = nowPlayingTrack("current").copy(artistId = null),
                queue = PlaybackQueue(listOf(nowPlayingTrack("current").copy(artistId = null)), 0),
            ),
        )
        unidentifiedFixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))
        assertTrue(unidentifiedFixture.artistActivity.trackRadioRecords.isEmpty())

        val cancelledFixture = mediaFixture(this)
        cancelledFixture.artistActivity.favoriteArtistIds += ArtistId("artist")
        cancelledFixture.provider.trackRadioFailure = CancellationException("cancelled")
        assertFailsWith<CancellationException> {
            cancelledFixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))
        }
        assertTrue(cancelledFixture.artistActivity.trackRadioRecords.isEmpty())
        assertTrue(cancelledFixture.store.state.value.shell.home.content.recentRadioStreams.isEmpty())

        val artistFixture = mediaFixture(this)
        artistFixture.transactions.startArtistRadio(Artist(ArtistId("direct"), "Direct"))
        assertEquals(listOf("source:direct:Direct:now"), artistFixture.artistActivity.artistRadioRecords)
    }

    @Test
    fun aRadioOvertakenDuringItsSeedLookupLeavesTheQueueAlone() = runTest {
        for (genre in listOf(false, true)) {
            val fixture = mediaFixture(this)
            val queueBefore = fixture.live.state.value.queue
            val gate = CompletableDeferred<Unit>()
            fixture.provider.albumGate = gate
            var wanted = true
            val started = async {
                if (genre) fixture.transactions.startGenreRadio("House") { wanted }
                else fixture.transactions.startArtistRadio(Artist(ArtistId("direct"), "Direct")) { wanted }
            }
            runCurrent()
            // A newer request takes over while the seed is still being looked up.
            wanted = false
            gate.complete(Unit)
            assertFalse(started.await())
            assertEquals(queueBefore, fixture.live.state.value.queue)
            assertTrue(fixture.artistActivity.artistRadioRecords.isEmpty())
        }
    }

    @Test
    fun presenterRequestsHeroArtworkForTheCurrentTrack() = runTest {
        val fixture = mediaFixture(this)
        fixture.presenter.publish()
        assertTrue(fixture.provider.heroArtworkRequests.contains("current"))
        assertFalse(fixture.provider.heroArtworkRequests.contains("next"))
        assertFalse(fixture.provider.heroArtworkRequests.contains("past"))
    }

    @Test
    fun presenterPublishesCompleteQueueRelatedAndCapabilityState() = runTest {
        val fixture = mediaFixture(this)
        fixture.presenter.publish()

        val ui = fixture.store.state.value.shell.nowPlaying
        assertEquals("current", ui?.id)
        assertEquals(listOf("queue:0"), ui?.backTo?.map { it.id })
        assertEquals(listOf("queue:2"), ui?.upNext?.map { it.id })
        assertEquals(listOf("related:0"), ui?.related?.map { it.id })
        assertEquals(listOf(0.25f, 0.75f), ui?.visualizerFrame?.bands)
        assertTrue(ui?.canStartRadio == true)
        assertTrue(ui.canFavorite)
        assertTrue(ui.canRate)
    }

    @Test
    fun presenterPublishesCompleteRadioCatalogWithActiveStation() = runTest {
        val fixture = mediaFixture(this)
        val stations = listOf(
            InternetRadioStation("one", "One", "https://one.example"),
            InternetRadioStation("two", "Two", "https://two.example"),
        )
        fixture.live.updateCurrentStation(stations[1])
        val presenter = NaviampCoreNowPlayingPresenter(
            fixture.store,
            { fixture.provider },
            fixture.live,
            NaviampPlaybackQueueCoordinator(fixture.live),
            fixture.effects,
            fixture.sidecars,
            internetRadioStations = { stations },
        )

        presenter.publish()

        val ui = fixture.store.state.value.shell.nowPlaying
        assertEquals(listOf("one", "station", "two"), ui?.radioStations?.map { it.id })
        assertTrue(ui?.isLive == true)
    }

    @Test
    fun currentTrackMembershipEditorAddsAndRemovesAllOccurrencesThenReconciles() = runTest {
        val fixture = mediaFixture(this)

        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.AddToPlaylist))
        val opened = assertNotNull(fixture.store.state.value.shell.playlistMembership)
        assertEquals(listOf(true, false), opened.rows.map { it.selected })

        fixture.controller.execute(NaviampCoreCommand.NowPlaying.TogglePlaylistMembership("playlist"))
        fixture.controller.execute(NaviampCoreCommand.NowPlaying.TogglePlaylistMembership("playlist-2"))
        fixture.controller.execute(NaviampCoreCommand.NowPlaying.ApplyPlaylistMembership)

        val saved = assertNotNull(fixture.store.state.value.shell.playlistMembership)
        assertTrue(saved.saved)
        assertEquals(listOf(false, true), saved.rows.map { it.selected })
        assertEquals(listOf("past", "next"), fixture.provider.playlistContents.getValue("playlist").map { it.id.value })
        assertEquals(listOf("past", "current"), fixture.provider.playlistContents.getValue("playlist-2").map { it.id.value })
    }

    @Test
    fun offlinePlaylistChangesSayTheServerIsNeededWithoutCallingIt() = runTest {
        val fixture = mediaFixture(this)
        fixture.provider.playlistReads = 0
        fixture.store.updateShell { shell ->
            shell.copy(connectionSettings = shell.connectionSettings.copy(
                connection = shell.connectionSettings.connection.copy(offline = true)))
        }
        val coordinator = NaviampCorePlaylistMembershipCoordinator(
            { fixture.provider }, { fixture.store.state.value.shell.playlistMembership },
            { editor -> fixture.store.updateShell { it.copy(playlistMembership = editor) } },
            offline = { fixture.store.state.value.shell.connectionSettings.connection.offline },
        )

        coordinator.open(nowPlayingTrack("current"))
        val editor = assertNotNull(fixture.store.state.value.shell.playlistMembership)
        assertTrue(editor.unavailable)
        assertTrue(editor.offline)
        assertFalse(editor.loading)
        coordinator.create("New playlist")
        coordinator.retry()

        fixture.controller.execute(
            currentCommand(NowPlayingCurrentTrackAction.AddToPlaylist, playlistChoice = NaviampPlaylistChoiceUi("playlist", "Playlist")),
        )
        assertEquals(
            app.naviamp.ui.NaviampStatusMessage.ConnectionRequired,
            fixture.store.state.value.overlays.status?.message,
        )
        fixture.transactions.addToPlaylist(listOf(nowPlayingTrack("current")), NaviampPlaylistChoiceUi("playlist", "Playlist"))
        fixture.transactions.createPlaylist(listOf(nowPlayingTrack("current")), "New playlist")
        advanceUntilIdle()

        assertEquals(0, fixture.provider.playlistReads)
        assertEquals(emptyList(), fixture.provider.added)
        assertEquals(emptyList(), fixture.provider.created)
    }

    @Test
    fun queueTrackOpensTheSameMembershipEditor() = runTest {
        val fixture = mediaFixture(this)
        val next = fixture.store.state.value.shell.nowPlaying!!.upNext.single()

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.QueueItem(
                NowPlayingItemActionRequest(
                    item = next,
                    target = NowPlayingItemTarget.QueueIndex(2),
                    action = NowPlayingItemAction.AddToPlaylist,
                ),
            ),
        )

        val editor = assertNotNull(fixture.store.state.value.shell.playlistMembership)
        assertEquals("next", editor.trackId)
        assertEquals(listOf(true, false), editor.rows.map { it.selected })
    }

    @Test
    fun displayPlaylistMetadataAndDownloadActionsAreOwnedByCore() = runTest {
        val fixture = mediaFixture(this)

        fixture.controller.execute(displayCommand(NowPlayingDisplayAction.ToggleLyrics))
        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Display(
                NowPlayingDisplayActionRequest(
                    NowPlayingDisplayAction.SelectVisualizer,
                    visualizer = NaviampVisualizer.LyricMirrorTunnel,
                ),
            ),
        )
        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Display(
                NowPlayingDisplayActionRequest(
                    NowPlayingDisplayAction.SelectLyricsDisplayTiming,
                    lyricsDisplayPreference = LyricsDisplayPreference.LineSynced,
                ),
            ),
        )
        fixture.controller.execute(
            currentCommand(
                NowPlayingCurrentTrackAction.AddToPlaylist,
                playlistChoice = NaviampPlaylistChoiceUi("playlist", "Playlist"),
            ),
        )
        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.ToggleFavorite))
        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.SetRating, rating = 4))
        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.Download))
        advanceUntilIdle()

        assertEquals(listOf("current", "current", "current"), fixture.sidecars.lyricsLoads)
        assertEquals(
            LyricsDisplayPreference.LineSynced,
            fixture.store.state.value.shell.playback.settings.lyricsDisplayPreference,
        )
        assertEquals(listOf(NaviampVisualizer.LyricMirrorTunnel), fixture.visualizers)
        assertEquals(listOf("playlist:current"), fixture.provider.added)
        assertEquals(listOf("current:true"), fixture.provider.favorites)
        assertEquals(listOf("current:4"), fixture.provider.ratings)
        assertTrue(fixture.store.state.value.shell.nowPlaying?.favoriteActive == true)
        assertEquals(4, fixture.store.state.value.shell.nowPlaying?.userRating)
        assertEquals(listOf("current"), fixture.downloads)
    }

    @Test
    fun visualizerSwipeCyclesOncePersistsAndIgnoresHiddenSurface() = runTest {
        val fixture = mediaFixture(this)
        val initial = fixture.store.state.value.shell.shellChrome.selectedVisualizer
        val next = requireNotNull(cycleNaviampVisualizer(initial, VisualizerCycleDirection.Next))
        val previous = requireNotNull(cycleNaviampVisualizer(next, VisualizerCycleDirection.Previous))

        fun cycle(direction: VisualizerCycleDirection) = NaviampCoreCommand.NowPlaying.Display(
            NowPlayingDisplayActionRequest(
                NowPlayingDisplayAction.CycleVisualizer,
                visualizerDirection = direction,
            ),
        )

        fixture.controller.execute(cycle(VisualizerCycleDirection.Next))
        assertEquals(initial, fixture.store.state.value.shell.shellChrome.selectedVisualizer)
        assertEquals(emptyList(), fixture.visualizers)

        fixture.controller.execute(displayCommand(NowPlayingDisplayAction.ToggleVisualizer))
        fixture.controller.execute(cycle(VisualizerCycleDirection.Next))
        assertEquals(next, fixture.store.state.value.shell.shellChrome.selectedVisualizer)
        assertEquals(listOf(next), fixture.visualizers)

        fixture.controller.execute(cycle(VisualizerCycleDirection.Previous))
        assertEquals(previous, fixture.store.state.value.shell.shellChrome.selectedVisualizer)
        assertEquals(listOf(next, previous), fixture.visualizers)

        fixture.store.updateShell { shell ->
            shell.copy(nowPlaying = shell.nowPlaying?.copy(visualizerAvailable = false))
        }
        fixture.controller.execute(cycle(VisualizerCycleDirection.Next))
        assertEquals(previous, fixture.store.state.value.shell.shellChrome.selectedVisualizer)
        assertEquals(listOf(next, previous), fixture.visualizers)
    }

    @Test
    fun voiceQueuedMusicGoesNextOrLastWithoutInterruptingTheCurrentSong() = runTest {
        val fixture = mediaFixture(this)
        val ids = { fixture.live.state.value.queue.tracks.map { it.id.value } }
        assertTrue(fixture.transactions.enqueue(listOf(nowPlayingTrack("song")), next = true))
        assertEquals(listOf("past", "current", "song", "next"), ids())
        val album = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album")
        assertTrue(fixture.transactions.enqueue(listOf(nowPlayingTrack("a1"), nowPlayingTrack("a2")), next = false, album, "Album"))
        assertEquals(listOf("past", "current", "song", "next", "a1", "a2"), ids())
        assertEquals("current", fixture.live.state.value.queue.current?.id?.value)
        assertEquals(PlaybackState.Playing, fixture.live.state.value.playbackState)
        assertEquals(false, fixture.transactions.enqueue(emptyList<Track>(), next = false))
    }

    @Test
    fun relatedQueueAndRadioSelectionsUseOneCoreQueuePolicy() = runTest {
        val fixture = mediaFixture(this)
        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))
        assertEquals("current", fixture.live.state.value.queue.current?.id?.value)
        assertTrue(fixture.live.state.value.queue.tracks.any { it.id.value == "radio" })
        assertTrue(fixture.effects.selections.isEmpty())
        assertEquals(null, fixture.store.state.value.overlays.status)
        val recentSection = fixture.store.state.value.shell.home.content.collectionSections
            .single { it.id == app.naviamp.domain.settings.HomeSectionIds.RecentRadio }
        assertEquals("track:current", recentSection.items.single().mediaItem.id)
        assertEquals("2 tracks", recentSection.items.single().mediaItem.subtitle)

        fixture.live.replace(
            fixture.live.state.value.copy(
                currentTrack = nowPlayingTrack("current"),
                queue = PlaybackQueue(
                    listOf(nowPlayingTrack("past"), nowPlayingTrack("current"), nowPlayingTrack("next")),
                    1,
                ),
            ),
        )
        fixture.presenter.publish()
        val related = fixture.store.state.value.shell.nowPlaying!!.related.single()

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Selection(
                NowPlayingSelectionActionRequest(related, NowPlayingSelectionAction.SelectRelatedItem),
            ),
        )
        assertEquals("related", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(listOf("related:0"), fixture.effects.selections)

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.QueueItem(
                NowPlayingItemActionRequest(
                    item = related,
                    target = NowPlayingItemTarget.RelatedIndex(0),
                    action = NowPlayingItemAction.PlayNext,
                ),
            ),
        )
        assertTrue(fixture.live.state.value.queue.upNext().any { it.id.value == "related" })

    }

    @Test
    fun trackRadioKeepsTheExistingQueueUntilTheProviderFinishes() = runTest {
        val fixture = mediaFixture(this)
        val buildGate = CompletableDeferred<Unit>()
        fixture.provider.trackRadioGate = buildGate

        val request = async { fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio)) }
        runCurrent()

        assertEquals(listOf("past", "current", "next"), fixture.live.state.value.queue.tracks.map { it.id.value })
        assertTrue(fixture.effects.selections.isEmpty())
        assertEquals(null, fixture.store.state.value.overlays.status)

        buildGate.complete(Unit)
        request.await()
        assertEquals(listOf("past", "current", "radio"), fixture.live.state.value.queue.tracks.map { it.id.value })
    }

    @Test
    fun repeatedRadioTapsBuildOnceAndTheGuardReleasesForLaterRequests() = runTest {
        val fixture = mediaFixture(this)
        val gate = CompletableDeferred<Unit>()
        fixture.provider.trackRadioGate = gate
        val first = async { fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio)) }
        runCurrent()
        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))
        assertEquals(1, fixture.provider.trackRadioRequests)
        gate.complete(Unit)
        first.await()
        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))
        assertEquals(2, fixture.provider.trackRadioRequests)
    }

    @Test
    fun delayedRadioCannotOverwriteANewOccurrenceOfTheSameTrack() = runTest {
        val fixture = mediaFixture(this)
        val gate = CompletableDeferred<Unit>()
        fixture.provider.trackRadioGate = gate
        val first = async { fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio)) }
        runCurrent()
        val tracks = listOf("current", "different", "current", "new-upcoming").map(::nowPlayingTrack)
        fixture.live.replace(fixture.live.state.value.copy(queue = PlaybackQueue(tracks, 2)))
        val newer = fixture.live.state.value
        gate.complete(Unit)
        first.await()
        assertEquals(newer, fixture.live.state.value)
        assertTrue(fixture.effects.appliedQueues.isEmpty())
    }

    @Test
    fun pendingRadioCannotReplaceTheLocalQueueAfterConnectTakesPlaybackAuthority() = runTest {
        val fixture = mediaFixture(this)
        val before = fixture.live.state.value
        val gate = CompletableDeferred<Unit>()
        fixture.provider.trackRadioGate = gate
        val first = async { fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio)) }
        runCurrent()
        fixture.store.updateShell { it.copy(connect = it.connect.copy(remotePlaybackAuthorityActive = true)) }
        gate.complete(Unit)
        first.await()
        assertEquals(before, fixture.live.state.value)
        assertTrue(fixture.effects.appliedQueues.isEmpty())
    }

    @Test
    fun delayedExternalRadioAcceptanceRejectsChangedTrackSourceAndOccurrence() = runTest {
        val fixture = mediaFixture(this)
        val target = NowPlayingCurrentTrackTarget("current",
            fixture.store.state.value.shell.connectionSettings.currentSourceId, fixture.live.state.value.queue)
        for (stale in listOf(target.copy(trackId = "different"), target.copy(sourceId = "different-source"),
            target.copy(queue = fixture.live.state.value.queue.copy(currentIndex = 0)))) {
            fixture.controller.execute(NaviampCoreCommand.NowPlaying.CurrentTrack(
                NowPlayingCurrentTrackUiActionRequest(NowPlayingCurrentTrackAction.StartRadio, target = stale),
            ))
        }
        assertEquals(0, fixture.provider.trackRadioRequests)
        fixture.store.updateShell { it.copy(connect = it.connect.copy(remotePlaybackAuthorityActive = true)) }
        fixture.controller.execute(NaviampCoreCommand.NowPlaying.CurrentTrack(
            NowPlayingCurrentTrackUiActionRequest(NowPlayingCurrentTrackAction.StartRadio, target = target),
        ))
        assertEquals(0, fixture.provider.trackRadioRequests)
        fixture.store.updateShell { it.copy(connect = it.connect.copy(remotePlaybackAuthorityActive = false)) }
        fixture.controller.execute(NaviampCoreCommand.NowPlaying.CurrentTrack(
            NowPlayingCurrentTrackUiActionRequest(NowPlayingCurrentTrackAction.StartRadio, target = target),
        ))
        assertEquals(1, fixture.provider.trackRadioRequests)
    }

    @Test
    fun refreshingRadioPreservesPlayingAndPausedSessionsAndPreviousHistory() = runTest {
        for (state in listOf(PlaybackState.Playing, PlaybackState.Paused)) {
            val fixture = mediaFixture(this)
            val tracks = listOf("first", "second", "third", "current", "old-upcoming").map(::nowPlayingTrack)
            val before = fixture.live.state.value.copy(
                queue = PlaybackQueue(tracks, 3),
                playbackState = state,
                progress = PlaybackProgress(positionSeconds = 73.0, durationSeconds = 180.0),
            )
            fixture.live.replace(before)
            fixture.provider.trackRadioTracks = listOf(nowPlayingTrack("current"), nowPlayingTrack("radio"), nowPlayingTrack("radio"))

            fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))

            val after = fixture.live.state.value
            assertEquals(listOf("first", "second", "third", "current", "radio"), after.queue.tracks.map { it.id.value })
            assertEquals(3, after.queue.currentIndex)
            assertEquals("third", after.queue.previous().current?.id?.value)
            assertEquals(before.copy(queue = after.queue), after)
            assertTrue(fixture.effects.selections.isEmpty())
            assertEquals(after.queue, fixture.effects.appliedQueues.single())
        }
    }

    @Test
    fun failedRadioRefreshLeavesTheEntireSessionUntouched() = runTest {
        val fixture = mediaFixture(this)
        fixture.provider.trackRadioFailure = IllegalStateException("radio failed")
        val before = fixture.live.state.value

        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))

        assertEquals(before, fixture.live.state.value)
        assertTrue(fixture.effects.selections.isEmpty())
        assertTrue(fixture.effects.appliedQueues.isEmpty())
        assertTrue(fixture.store.state.value.shell.home.content.recentRadioStreams.isEmpty())
        assertEquals(app.naviamp.domain.radio.RadioBuildOutcome.Failed, fixture.store.state.value.shell.playback.radioDiagnostics?.outcome)
    }

    @Test
    fun emptyRadioRefreshKeepsQueueAndReportsNoExpansion() = runTest {
        val fixture = mediaFixture(this)
        fixture.provider.trackRadioTracks = listOf(nowPlayingTrack("current"))
        val before = fixture.live.state.value
        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))
        assertEquals(before, fixture.live.state.value)
        assertTrue(fixture.effects.appliedQueues.isEmpty())
        assertEquals(app.naviamp.domain.radio.RadioBuildOutcome.Empty, fixture.store.state.value.overlays.radioNotice?.outcome)
        assertEquals(null, fixture.store.state.value.overlays.status)
    }

    @Test
    fun delayedRadioRefreshDoesNotReplaceANewerTrackQueue() = runTest {
        val fixture = mediaFixture(this)
        val gate = CompletableDeferred<Unit>()
        fixture.provider.trackRadioGate = gate
        val request = async { fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio)) }
        runCurrent()
        fixture.transactions.play(listOf(nowPlayingTrack("different")))
        val newer = fixture.live.state.value

        gate.complete(Unit)
        request.await()

        assertEquals(newer, fixture.live.state.value)
        assertEquals(listOf("different:0"), fixture.effects.selections)
    }

    @Test
    fun delayedRadioCannotAppendAfterTheSelectedMethodChanges() = runTest {
        val fixture = mediaFixture(this)
        val gate = CompletableDeferred<Unit>()
        fixture.provider.trackRadioGate = gate
        fixture.provider.trackRadioTracks = listOf(nowPlayingTrack("stale"))
        val request = async { fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio)) }
        runCurrent()
        val before = fixture.live.state.value
        fixture.store.updateShell { it.copy(playback = it.playback.copy(settings =
            it.playback.settings.copy(sonicSimilarityEnabled = true))) }
        gate.complete(Unit)
        request.await()
        assertEquals(before, fixture.live.state.value)
        assertTrue(fixture.effects.appliedQueues.isEmpty())
    }

    @Test
    fun radioForADifferentSeedStillStartsPlaybackImmediately() = runTest {
        val fixture = mediaFixture(this)
        val gate = CompletableDeferred<Unit>()
        fixture.provider.trackRadioGate = gate
        val request = async { fixture.transactions.startTrackRadio(nowPlayingTrack("different")) }
        runCurrent()

        assertEquals(listOf("different:0"), fixture.effects.selections)
        assertEquals(listOf("different"), fixture.live.state.value.queue.tracks.map { it.id.value })
        gate.complete(Unit)
        request.await()
        assertEquals(listOf("different", "radio"), fixture.live.state.value.queue.tracks.map { it.id.value })
    }

    @Test
    fun trackRadioPlaybackSurvivesOptionalFavoriteArtistActivityFailure() = runTest {
        val fixture = mediaFixture(this)
        fixture.artistActivity.failure = IllegalStateException("favorite artist activity unavailable")

        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.StartRadio))

        assertEquals("current", fixture.live.state.value.queue.current?.id?.value)
        assertTrue(fixture.live.state.value.queue.tracks.any { it.id.value == "radio" })
        assertEquals(null, fixture.store.state.value.overlays.status)
    }

    @Test
    fun currentTrackArtistAndAlbumLinksCloseNowPlayingAndOpenSharedDetails() = runTest {
        val albumFixture = mediaFixture(this)
        albumFixture.store.updateShell { shell ->
            shell.copy(shellChrome = shell.shellChrome.copy(nowPlayingOpen = true))
        }
        albumFixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.GoToAlbum))
        assertEquals(SharedRoute.Home, albumFixture.store.state.value.shell.shellChrome.selectedRoute)
        assertFalse(albumFixture.store.state.value.shell.shellChrome.nowPlayingOpen)

        val artistFixture = mediaFixture(this)
        artistFixture.store.updateShell { shell ->
            shell.copy(shellChrome = shell.shellChrome.copy(nowPlayingOpen = true))
        }
        artistFixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.GoToArtist))
        assertEquals(SharedRoute.Home, artistFixture.store.state.value.shell.shellChrome.selectedRoute)
        assertFalse(artistFixture.store.state.value.shell.shellChrome.nowPlayingOpen)
    }

    @Test
    fun individualArtistNameResolvesBeforeOpeningSharedArtistDetails() = runTest {
        val fixture = mediaFixture(this)
        fixture.live.updateCurrentTrack(
            nowPlayingTrack("current").copy(
                artistId = ArtistId("combined"),
                artistName = "HUGEL, David Guetta, Kehlani, Daecolm",
            ),
        )
        fixture.presenter.publish()

        fixture.controller.execute(
            currentCommand(
                action = NowPlayingCurrentTrackAction.GoToArtist,
                artistName = "David Guetta",
            ),
        )

        assertEquals("david-guetta", fixture.store.state.value.shell.artistDetail.selectedArtist?.id)
        assertEquals("David Guetta", fixture.store.state.value.shell.artistDetail.selectedArtist?.title)
    }

    @Test
    fun favoriteToggleReversesTheShownStateWhenASavedHomeCopyDisagrees() = runTest {
        for (savedAsFavorite in listOf(true, false)) {
            val fixture = mediaFixture(this)
            val saved = if (savedAsFavorite) "2026-01-01T00:00:00Z" else null
            val artist = Artist(ArtistId("artist-1"), "Artist", saved)
            val album = Album(AlbumId("album-1"), "Album", "Artist", null, null, favoritedAtIso8601 = saved)
            fun forgetToggle() = fixture.registry.updateHome(
                app.naviamp.domain.home.HomeContent(artists = listOf(artist), randomAlbums = listOf(album)),
                app.naviamp.domain.sonichome.SonicHomeDiscoveryRows(),
            )
            val artistItem = SharedMediaItemUi("artist-1", "Artist", "", favoriteActive = !savedAsFavorite, canFavorite = true)
            val albumItem = SharedMediaItemUi("album-1", "Album", "", favoriteActive = !savedAsFavorite, canFavorite = true)
            fixture.store.updateShell { shell -> shell.copy(library = shell.library.copy(
                artists = shell.library.artists.copy(items = listOf(artistItem)),
                albums = shell.library.albums.copy(items = listOf(albumItem)),
            )) }
            repeat(3) {
                // A Home refresh brings the saved copy back after every change.
                forgetToggle()
                val library = fixture.store.state.value.shell.library
                fixture.collections.execute(favoriteToggle(library.artists.items.single(), app.naviamp.ui.SharedMediaItemKind.Artist))
                fixture.collections.execute(favoriteToggle(library.albums.items.single(), app.naviamp.ui.SharedMediaItemKind.Album))
            }
            val expected = listOf(savedAsFavorite, !savedAsFavorite, savedAsFavorite)
            assertEquals(expected, fixture.provider.collectionFavorites.filter { it.first == "artist-1" }.map { it.second })
            assertEquals(expected, fixture.provider.collectionFavorites.filter { it.first == "album-1" }.map { it.second })
        }
    }

    private fun MediaFixture.home(
        responses: app.naviamp.domain.cache.ProviderResponseService, hearts: FakeSavedLibrary? = null,
    ) = NaviampCoreHomeController(
        store, { provider },
        NaviampCoreNavigationController(app.naviamp.app.NaviampNavigationController(), store,
            NaviampCoreArtistNavigator { error("unused") }),
        NaviampCoreHomeDateSource { app.naviamp.domain.home.HomeDate(2026, 100) },
        supplementSource = { NaviampCoreHomeSupplement(sourceId = "source") },
        providerResponseService = responses, favorites = hearts, mediaRegistry = registry)

    /** Every way to change the heart of the queue's next track. */
    private val trackHearts: Map<String, suspend MediaFixture.(favorite: Boolean) -> Unit> = mapOf(
        "a row of a page" to { transactions.toggleFavorite(queued("next")) },
        "Now Playing" to { live.updateCurrentTrack(queued("next")); controller.execute(currentCommand(NowPlayingCurrentTrackAction.ToggleFavorite)) },
        "the queue" to {
            val item = store.state.value.shell.nowPlaying!!.upNext.first { it.title == queued("next").title }
            controller.execute(NaviampCoreCommand.NowPlaying.QueueItem(
                NowPlayingItemActionRequest(item, NowPlayingItemTarget.QueueIndex(2), NowPlayingItemAction.ToggleFavorite)))
        },
        "Connect" to { favorite -> controller.setConnectFavorite("next", favorite) },
    )

    private fun MediaFixture.queued(id: String) = live.state.value.queue.tracks.first { it.id.value == id }

    private suspend fun FakeSavedLibrary.tracks(sourceId: String = "source") =
        allFavorites(sourceId, app.naviamp.domain.library.FavoriteKind.Track)

    @Test
    fun aTrackHeartIsSavedWhereverItIsChanged() = runTest {
        for ((place, change) in trackHearts) {
            val hearts = FakeSavedLibrary()
            val fixture = mediaFixture(this, savedFavorites = hearts)
            fixture.registry.updateLibraryTracks(listOf(fixture.queued("next")), replace = true)
            fixture.store.updateShell { shell -> shell.copy(library = shell.library.copy(songs = shell.library.songs.copy(
                tracks = listOf(app.naviamp.ui.SharedTrackRowUi("next", "Next", "Artist")),
            ))) }
            fun row() = fixture.store.state.value.shell.library.songs.tracks.single().favoriteActive

            fixture.provider.beforeCollectionFavorite = { error("refused") }
            fixture.change(true)
            assertEquals(emptyMap(), hearts.tracks(), place)
            assertFalse(row(), place)

            fixture.provider.beforeCollectionFavorite = { assertEquals(emptyMap(), hearts.tracks(), place) }
            fixture.change(true)
            assertEquals(mapOf("next" to "now"), hearts.tracks(), place)
            assertEquals("now", fixture.queued("next").favoritedAtIso8601, place)
            assertEquals("now", fixture.registry.libraryTracks.single().favoritedAtIso8601, place)
            assertTrue(row(), place)

            fixture.provider.beforeCollectionFavorite = {}
            fixture.change(false)
            assertEquals(emptyMap(), hearts.tracks(), place)
            assertFalse(row(), place)
            assertEquals(listOf("next:true", "next:false"), fixture.provider.favorites, place)
        }
    }

    @Test
    fun aTrackHeartBelongsToTheServerItWasChangedOn() = runTest {
        for ((place, change) in trackHearts) {
            val hearts = FakeSavedLibrary()
            val fixture = mediaFixture(this, savedFavorites = hearts)
            fixture.provider.beforeCollectionFavorite = { fixture.store.useSource("another") }

            fixture.change(true)

            assertEquals(mapOf("next" to "now"), hearts.tracks(), place)
            assertEquals(emptyMap(), hearts.tracks("another"), place)
            assertNull(fixture.queued("next").favoritedAtIso8601, place)
        }
    }

    private val itemHearts = trackHearts.mapValues { app.naviamp.domain.library.FavoriteKind.Track to it.value } + listOf(
        app.naviamp.ui.SharedMediaItemKind.Album to app.naviamp.domain.library.FavoriteKind.Album,
        app.naviamp.ui.SharedMediaItemKind.Artist to app.naviamp.domain.library.FavoriteKind.Artist,
    ).associate { (media, kind) ->
        val change: suspend MediaFixture.(Boolean) -> Unit = { favorite ->
            registry.updateSavedAlbums(listOf(Album(AlbumId("next"), "Item", "Artist", null, null)))
            registry.updateSavedArtists(listOf(Artist(ArtistId("next"), "Item")))
            collections.execute(favoriteToggle(SharedMediaItemUi("next", "Item", "", canFavorite = true, favoriteActive = !favorite), media))
        }
        kind.name to (kind to change)
    }

    private fun MediaFixture.sentHearts() = provider.favorites + provider.collectionFavorites.map { (id, favorite) -> "$id:$favorite" }

    /** The car's button gives up after a while, and when the track changes. */
    @Test
    fun aHeartThatWasAskedForIsSavedAlsoWhenItsCallerStops() = runTest {
        for ((place, item) in itemHearts) for (stopsDuring in listOf("the server's call", "the save")) {
            val (kind, change) = item
            val at = "$place, $stopsDuring"
            val gate = CompletableDeferred<Unit>()
            val hearts = FakeSavedLibrary()
            val fixture = mediaFixture(this, savedFavorites = hearts)
            if (stopsDuring == "the save") hearts.beforeSetFavorite = { gate.await() }
            else fixture.provider.beforeCollectionFavorite = { gate.await() }

            val caller = launch { fixture.change(true) }
            runCurrent()
            caller.cancel()
            runCurrent()
            assertTrue(caller.isCompleted, "$at: it does not wait")
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf("next:true"), fixture.sentHearts(), at)
            assertEquals(mapOf("next" to "now"), hearts.allFavorites("source", kind), at)
            assertNull(fixture.queued("next").favoritedAtIso8601, at)
            assertNull(fixture.store.state.value.overlays.status, at)
        }
    }

    @Test
    fun theLastChangeOfAHeartWinsAlsoWhenTheOneBeforeWasAbandoned() = runTest {
        for ((place, item) in itemHearts) {
            val (kind, change) = item
            val gate = CompletableDeferred<Unit>()
            val hearts = FakeSavedLibrary()
            val fixture = mediaFixture(this, savedFavorites = hearts)
            if (kind == app.naviamp.domain.library.FavoriteKind.Track) {
                fixture.live.updateQueue(fixture.live.state.value.queue.let { queue ->
                    queue.copy(tracks = queue.tracks.map { it.copy(favoritedAtIso8601 = "before") }) })
                fixture.presenter.publish()
            }
            hearts.setFavorite("source", kind, "next", "before")
            var slow = true
            fixture.provider.beforeCollectionFavorite = { if (slow) { slow = false; gate.await() } }
            val abandoned = launch { fixture.change(false) }
            runCurrent()
            abandoned.cancel()
            runCurrent()
            // It reaches the server and the storage at once, if it does not wait for the one before.
            val last = launch {
                if (kind == app.naviamp.domain.library.FavoriteKind.Track) fixture.transactions.setTrackFavorite(fixture.queued("next"), true)
                else fixture.change(true)
            }
            runCurrent()
            gate.complete(Unit)
            last.join()
            advanceUntilIdle()

            assertEquals(listOf("next:false", "next:true"), fixture.sentHearts(), place)
            assertEquals(mapOf("next" to "now"), hearts.allFavorites("source", kind), place)
        }
    }

    @Test
    fun aTrackHeartThatCannotBeSavedStillShows() = runTest {
        for ((place, change) in trackHearts) {
            NaviampLog.resetForTest()
            val fixture = mediaFixture(this, savedFavorites = FakeSavedLibrary().apply { refusesHearts = true })

            fixture.change(true)

            assertEquals("now", fixture.queued("next").favoritedAtIso8601, place)
            assertNull(fixture.store.state.value.overlays.status, place)
            val ring = NaviampLog.ringText()
            assertTrue("favorite.save.failed kind=Track code=FavoriteSaveFailed" in ring, "$place: $ring")
            NaviampLog.resetForTest()
        }
    }

    @Test
    fun connectChangesTheHeartOfATrackThatIsNotPlayingWithoutPlayingIt() = runTest {
        val fixture = mediaFixture(this)
        assertTrue(fixture.controller.setConnectFavorite("next", true))
        assertEquals("current", fixture.live.state.value.currentTrack?.id?.value)

        // The controller shows what went wrong, and this device is not the one the user looks at.
        fixture.provider.beforeCollectionFavorite = { error("refused") }
        assertFalse(fixture.controller.setConnectFavorite("past", true))
        assertNull(fixture.store.state.value.overlays.status)
    }

    private fun MediaFixture.favoriteArtists() = store.state.value.shell.home.content.collectionSections
        .firstOrNull { it.id == app.naviamp.domain.settings.HomeSectionIds.FavoriteArtists }?.items.orEmpty().map { it.mediaItem.title }

    @Test
    fun aFavoriteArtistJoinsAndLeavesHomeWithoutAskingTheServer() = runTest {
        for (canSave in listOf(true, false)) {
            val hearts = FakeSavedLibrary().apply { artistNames["old"] = "Old" }
            hearts.setFavorite("source", app.naviamp.domain.library.FavoriteKind.Artist, "old", "2026-01-01T00:00:00Z")
            val fixture = mediaFixture(this, savedFavorites = hearts)
            fixture.provider.favoriteArtists = listOf(Artist(ArtistId("old"), "Old", "2026-01-01T00:00:00Z"))
            val home = fixture.home(savedResponses(), hearts)
            // Reading them leaves the test's own thread, so it is not enough to wait until that one is idle.
            var shown = launch {}
            fixture.artistActivity.onFavoriteArtistsChanged = { shown = launch { home.refreshFavoriteArtists() } }
            home.refreshAfterConnection()
            assertEquals(listOf("Old"), fixture.favoriteArtists())
            val section = fixture.store.state.value.shell.home.content.collectionSections
                .first { it.id == app.naviamp.domain.settings.HomeSectionIds.FavoriteArtists }
            fixture.store.updateShell { it.copy(home = it.home.copy(collectionPage = app.naviamp.ui.SharedHomeCollectionPageUi(section))) }
            val requests = fixture.provider.homeRequests
            hearts.refusesHearts = !canSave
            fixture.registry.updateSearch(MediaSearchResults(artists = listOf(Artist(ArtistId("new"), "New"))))

            val item = SharedMediaItemUi("new", "New", "", canFavorite = true)
            fixture.collections.execute(favoriteToggle(item, app.naviamp.ui.SharedMediaItemKind.Artist))
            shown.join()
            assertEquals(listOf("New", "Old"), fixture.favoriteArtists())
            assertEquals(listOf("New", "Old"), fixture.store.state.value.shell.home.collectionPage!!.section.items.map { it.mediaItem.title })
            assertEquals(listOf("New", "Old"), fixture.registry.home.favoriteArtists.map { it.name }.sorted())

            fixture.collections.execute(favoriteToggle(item.copy(favoriteActive = true), app.naviamp.ui.SharedMediaItemKind.Artist))
            shown.join()
            assertEquals(listOf("Old"), fixture.favoriteArtists())
            assertEquals(requests, fixture.provider.homeRequests)
        }
    }

    @Test
    fun aFavoriteArtistOfOtherFoldersStaysAwayFromHomeAlsoAfterAToggle() = runTest {
        val artist = app.naviamp.domain.library.FavoriteKind.Artist
        val hearts = FakeSavedLibrary().apply { artistNames["other"] = "Other folder" }
        hearts.saveServerHearts("source", artist, "other folders", listOf(app.naviamp.domain.library.ServerHeart("other", "2026-01-01T00:00:00Z")), 1L)
        val fixture = mediaFixture(this, savedFavorites = hearts)
        fixture.provider.favoriteArtists = listOf(Artist(ArtistId("old"), "Old", "2026-01-01T00:00:00Z"))
        val home = fixture.home(savedResponses(), hearts)
        var shown = launch {}
        fixture.artistActivity.onFavoriteArtistsChanged = { shown = launch { home.refreshFavoriteArtists() } }
        home.refreshAfterConnection()
        assertEquals(listOf("Old"), fixture.favoriteArtists())

        fixture.registry.updateSearch(MediaSearchResults(artists = listOf(Artist(ArtistId("new"), "New"))))
        fixture.collections.execute(favoriteToggle(SharedMediaItemUi("new", "New", "", canFavorite = true), app.naviamp.ui.SharedMediaItemKind.Artist))
        shown.join()
        assertEquals(setOf("New", "Old"), fixture.favoriteArtists().toSet())
        assertEquals(setOf("other", "old", "new"), hearts.allFavorites("source", artist).keys)
    }

    @Test
    fun homeRefreshStartedBeforeAnArtistFavoriteCannotRestoreTheOldOnes() = runTest {
        val hearts = FakeSavedLibrary()
        val fixture = mediaFixture(this, savedFavorites = hearts)
        val home = fixture.home(savedResponses(), hearts)
        var shown = launch {}
        fixture.artistActivity.onFavoriteArtistsChanged = { shown = launch { home.refreshFavoriteArtists() } }
        fixture.provider.homeArtists = listOf(Artist(ArtistId("new"), "New"))
        fixture.registry.updateSearch(MediaSearchResults(artists = fixture.provider.homeArtists))
        fixture.provider.artistsGate = CompletableDeferred()
        val refresh = launch { home.refreshAfterConnection() }
        runCurrent()

        fixture.collections.execute(favoriteToggle(
            SharedMediaItemUi("new", "New", "", canFavorite = true), app.naviamp.ui.SharedMediaItemKind.Artist))
        fixture.provider.artistsGate!!.complete(Unit)
        refresh.join()
        shown.join()

        assertEquals(listOf("New"), fixture.favoriteArtists())
        assertEquals("now", fixture.registry.home.artists.single().favoritedAtIso8601)
    }

    private fun MediaFixture.frequentCard() = store.state.value.shell.home.content.frequentAlbums.single()

    private fun savedResponses() = app.naviamp.domain.cache.ProviderResponseService(
        app.naviamp.domain.cache.ProviderResponseCacheService(MemoryResponseStore()) { 1L })

    @Test
    fun albumFavoriteSurvivesAHomeRefreshFromTheSavedAlbumList() = runTest {
        val responses = savedResponses()
        val fixture = mediaFixture(this, providerResponses = responses)
        fixture.provider.frequentAlbums = listOf(Album(AlbumId("frequent"), "Frequent", "Artist", null, null))
        val home = fixture.home(responses)
        home.refreshAfterConnection()

        for (expected in listOf(true, false, true)) {
            fixture.collections.execute(favoriteToggle(fixture.frequentCard(), app.naviamp.ui.SharedMediaItemKind.Album))
            home.refreshAfterConnection()
            assertEquals(expected, fixture.frequentCard().favoriteActive)
            assertEquals("frequent" to expected, fixture.provider.collectionFavorites.last())
        }
    }

    @Test
    fun anAcceptedAlbumOrArtistHeartIsSavedForItsServerAndARefusedOneIsNot() = runTest {
        for ((media, saved) in listOf(
            app.naviamp.ui.SharedMediaItemKind.Album to app.naviamp.domain.library.FavoriteKind.Album,
            app.naviamp.ui.SharedMediaItemKind.Artist to app.naviamp.domain.library.FavoriteKind.Artist,
        )) {
            val hearts = FakeSavedLibrary()
            val fixture = mediaFixture(this, savedFavorites = hearts)
            fixture.registry.updateSavedAlbums(listOf(Album(AlbumId("id"), "Item", "Artist", null, null)))
            fixture.registry.updateSavedArtists(listOf(Artist(ArtistId("id"), "Item")))
            val item = SharedMediaItemUi("id", "Item", "", canFavorite = true)

            fixture.provider.beforeCollectionFavorite = { error("refused") }
            fixture.collections.execute(favoriteToggle(item, media))
            assertEquals(emptyMap(), hearts.allFavorites("source", saved))

            // The user is on another server when the answer comes.
            fixture.provider.beforeCollectionFavorite = {
                assertEquals(emptyMap(), hearts.allFavorites("source", saved))
                fixture.store.useSource("another")
            }
            fixture.collections.execute(favoriteToggle(item, media))
            assertEquals(mapOf("id" to "now"), hearts.allFavorites("source", saved))
            assertEquals(emptyMap(), hearts.allFavorites("another", saved))

            fixture.store.useSource("source")
            fixture.provider.beforeCollectionFavorite = {}
            fixture.collections.execute(favoriteToggle(item, media))
            assertEquals("now", fixture.registry.savedAlbums.single().favoritedAtIso8601 ?: fixture.registry.savedArtists.single().favoritedAtIso8601)
            fixture.collections.execute(favoriteToggle(item.copy(favoriteActive = true), media))
            assertEquals(emptyMap(), hearts.allFavorites("source", saved))
        }
    }

    @Test
    fun anAcceptedHeartThatCannotBeSavedIsKeptUntilALaterSave() = runTest {
        for ((media, kind) in listOf(
            app.naviamp.ui.SharedMediaItemKind.Album to app.naviamp.domain.library.FavoriteKind.Album,
            app.naviamp.ui.SharedMediaItemKind.Artist to app.naviamp.domain.library.FavoriteKind.Artist,
        )) {
            NaviampLog.resetForTest()
            val hearts = FakeSavedLibrary().apply { refusesHearts = true }
            val fixture = mediaFixture(this, savedFavorites = hearts)
            fixture.registry.updateSavedAlbums(listOf(Album(AlbumId("id"), "Item", "Artist", null, null)))
            fixture.registry.updateSavedArtists(listOf(Artist(ArtistId("id"), "Item")))
            val item = SharedMediaItemUi("id", "Item", "", canFavorite = true)

            fixture.collections.execute(favoriteToggle(item, media))

            assertEquals(mapOf("id" to "now"), fixture.registry.unsavedFavorites("source", kind))
            assertNull(fixture.store.state.value.overlays.status)
            val ring = NaviampLog.ringText()
            assertTrue("favorite.save.failed kind=$kind code=FavoriteSaveFailed" in ring, ring)
            assertFalse("someone" in ring, ring)
            NaviampLog.resetForTest()

            hearts.refusesHearts = false
            fixture.collections.execute(favoriteToggle(item.copy(favoriteActive = true), media))
            assertEquals(emptyMap(), fixture.registry.unsavedFavorites("source", kind))
        }
    }

    @Test
    fun aMenuOfARowThatIsNotLoadedAnyMoreStillActsOnIt() = runTest {
        val fixture = mediaFixture(this)
        val collections = NaviampCoreCollectionActionController({ fixture.provider }, fixture.registry, fixture.transactions, fixture.details,
            savedAlbum = { id -> Album(AlbumId(id), "Album", "Artist", null, null) },
            savedArtist = { id -> Artist(ArtistId(id), "Artist") })
        val item = SharedMediaItemUi("dropped", "Item", "", canFavorite = true)
        collections.execute(favoriteToggle(item, app.naviamp.ui.SharedMediaItemKind.Album))
        collections.execute(favoriteToggle(item, app.naviamp.ui.SharedMediaItemKind.Artist))
        assertEquals(listOf("dropped" to true, "dropped" to true), fixture.provider.collectionFavorites)
    }

    @Test
    fun homeRefreshStartedBeforeAnAlbumFavoriteCannotRestoreTheOldHeart() = runTest {
        val responses = savedResponses()
        val fixture = mediaFixture(this, providerResponses = responses)
        val album = Album(AlbumId("frequent"), "Frequent", "Artist", null, null)
        fixture.provider.frequentAlbums = listOf(album)
        fixture.provider.artistsGate = CompletableDeferred()
        fixture.registry.updateLibraryAlbums(listOf(album), replace = true)
        val home = fixture.home(responses)
        val refresh = launch { home.refreshAfterConnection() }
        runCurrent()

        fixture.collections.execute(favoriteToggle(
            SharedMediaItemUi("frequent", "Frequent", "", canFavorite = true), app.naviamp.ui.SharedMediaItemKind.Album))
        fixture.provider.artistsGate!!.complete(Unit)
        refresh.join()

        assertTrue(fixture.frequentCard().favoriteActive)
        assertTrue(fixture.registry.home.frequentAlbums.single().favoritedAtIso8601 != null)
    }

    @Test
    fun favoriteToggleUpdatesHomeCardsAndTheOpenCollectionPage() = runTest {
        for (kind in listOf(app.naviamp.ui.SharedMediaItemKind.Artist, app.naviamp.ui.SharedMediaItemKind.Album)) {
            val fixture = mediaFixture(this)
            fixture.registry.updateHome(
                app.naviamp.domain.home.HomeContent(
                    artists = listOf(Artist(ArtistId("same-id"), "Artist")),
                    randomAlbums = listOf(Album(AlbumId("same-id"), "Album", "Artist", null, null)),
                ),
                app.naviamp.domain.sonichome.SonicHomeDiscoveryRows(),
            )
            val section = homeSection(SharedMediaItemUi("same-id", "Item", "", canFavorite = true), kind)
            fixture.store.updateShell { shell -> shell.copy(home = shell.home.copy(
                content = shell.home.content.copy(collectionSections = listOf(section)),
                collectionPage = app.naviamp.ui.SharedHomeCollectionPageUi(section),
            )) }
            fun card() = fixture.store.state.value.shell.home.content.collectionSections.single().items.single().mediaItem
            fun pageCard() = fixture.store.state.value.shell.home.collectionPage!!.section.items.single().mediaItem

            fixture.collections.execute(favoriteToggle(card(), kind))
            assertTrue(card().favoriteActive)
            assertTrue(pageCard().favoriteActive)

            fixture.collections.execute(favoriteToggle(pageCard(), kind))
            assertFalse(card().favoriteActive)
            assertFalse(pageCard().favoriteActive)
            assertEquals(listOf("same-id" to true, "same-id" to false), fixture.provider.collectionFavorites)
        }
    }

    @Test
    fun nameOnlyCreditOpensVirtualArtistCatalogInsteadOfDoingNothing() = runTest {
        val fixture = mediaFixture(this)
        fixture.live.updateCurrentTrack(
            nowPlayingTrack("current").copy(
                artistId = ArtistId("combined"),
                artistName = "HUGEL, David Guetta, Kehlani, Daecolm",
            ),
        )
        fixture.presenter.publish()

        fixture.controller.execute(
            currentCommand(
                action = NowPlayingCurrentTrackAction.GoToArtist,
                artistName = "HUGEL",
            ),
        )

        val detail = assertNotNull(fixture.store.state.value.shell.artistDetail.detail)
        assertEquals("HUGEL", detail.artist.title)
        assertTrue(detail.albums.isNotEmpty())
        assertFalse(detail.artist.canFavorite)
    }

    /** Its row may already be gone from storage, where saving an offset for it would fail. */
    @Test
    fun theLyricsOffsetIsNotSavedWhileItsServerIsBeingDeleted() = runTest {
        val fixture = mediaFixture(this)
        fun deleting(ids: Set<String>) = fixture.store.updateShell {
            it.copy(connectionSettings = it.connectionSettings.copy(deletingSourceIds = ids))
        }
        deleting(setOf("source"))
        fixture.controller.execute(lyricsOffsetCommand(250))
        deleting(setOf("another"))
        fixture.controller.execute(lyricsOffsetCommand(375))

        assertEquals(listOf(375), fixture.sidecars.lyricsOffsets)
    }

    @Test
    fun staleTargetsAndMissingPayloadsNeverBecomeSilentActions() = runTest {
        val fixture = mediaFixture(this)
        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Selection(
                NowPlayingSelectionActionRequest(
                    app.naviamp.ui.NaviampNowPlayingItemUi("queue:99", "Missing", ""),
                    NowPlayingSelectionAction.SelectQueueItem,
                ),
            ),
        )
        assertEquals(app.naviamp.ui.NaviampStatusMessage.TrackUnavailable, fixture.store.state.value.overlays.status?.message)

        fixture.controller.execute(currentCommand(NowPlayingCurrentTrackAction.CreatePlaylistAndAdd))
        assertEquals(app.naviamp.ui.NaviampStatusMessage.PlaylistNameBlank, fixture.store.state.value.overlays.status?.message)
    }
}

private fun favoriteToggle(item: SharedMediaItemUi, kind: app.naviamp.ui.SharedMediaItemKind) = NaviampCoreCommand.Media.ItemAction(
    app.naviamp.ui.NaviampMediaItemActionRequest(
        item,
        if (kind == app.naviamp.ui.SharedMediaItemKind.Artist) {
            app.naviamp.ui.NaviampMediaItemCommand.Artist(app.naviamp.ui.NaviampArtistMediaCommand.ToggleFavorite)
        } else {
            app.naviamp.ui.NaviampMediaItemCommand.Album(app.naviamp.ui.NaviampArtistAlbumCommand.ToggleFavorite)
        },
    ),
)

private fun homeSection(item: SharedMediaItemUi, kind: app.naviamp.ui.SharedMediaItemKind) =
    app.naviamp.ui.SharedHomeCollectionSectionUi(
        id = "section", title = "Section",
        items = listOf(app.naviamp.ui.SharedHomeCollectionItemUi(mediaItem = item, mediaKind = kind,
            action = app.naviamp.ui.SharedHomeCollectionItemAction.OpenArtist)),
    )

private data class MediaFixture(
    val store: NaviampCoreStateStore,
    val provider: NowPlayingTestProvider,
    val live: NaviampLivePlaybackController,
    val effects: NowPlayingTestEffects,
    val sidecars: NowPlayingTestSidecars,
    val presenter: NaviampCoreNowPlayingPresenter,
    val controller: NaviampCoreNowPlayingMediaController,
    val visualizers: List<NaviampVisualizer>,
    val downloads: List<String>,
    val transactions: NaviampCoreMediaTransactions,
    val artistActivity: RecordingFavoriteArtistActivity,
    val registry: NaviampCoreMediaRegistry,
    val collections: NaviampCoreCollectionActionController,
    val details: NaviampCoreMediaDetailController,
)

private fun mediaFixture(
    scope: kotlinx.coroutines.CoroutineScope,
    profiles: app.naviamp.domain.playback.PlaybackProfileRepository = app.naviamp.domain.playback.EmptyPlaybackProfileRepository,
    providerResponses: app.naviamp.domain.cache.ProviderResponseService? = null,
    savedFavorites: app.naviamp.domain.library.FavoriteRepository? = null,
): MediaFixture {
    val provider = NowPlayingTestProvider()
    val store = NaviampCoreStateStore()
    store.updateShell { shell ->
        shell.copy(
            connectionSettings = NaviampConnectionSettingsUi(currentSourceId = "source"),
            playlistChoices = listOf(
                NaviampPlaylistChoiceUi("playlist", "Playlist"),
                NaviampPlaylistChoiceUi("playlist-2", "Second Playlist"),
            ),
        )
    }
    val tracks = listOf(nowPlayingTrack("past"), nowPlayingTrack("current"), nowPlayingTrack("next"))
    val live = NaviampLivePlaybackController(
        NaviampLivePlaybackState(
            currentTrack = tracks[1],
            queue = PlaybackQueue(tracks, 1),
            playbackState = PlaybackState.Playing,
        ),
    )
    val queue = NaviampPlaybackQueueCoordinator(live)
    val effects = NowPlayingTestEffects()
    val sidecars = NowPlayingTestSidecars()
    val presenter = NaviampCoreNowPlayingPresenter(store, { provider }, live, queue, effects, sidecars)
    val settings = NaviampCorePlaybackSettingsPort { updated, _ ->
        store.updateShell { shell -> shell.copy(playback = shell.playback.copy(settings = updated)) }
        updated
    }
    val transport = NaviampCorePlaybackController(
        scope,
        store,
        { provider },
        live,
        queue,
        effects,
        settings,
        sidecars,
        emptyPlaybackSessions(),
        presenter,
        nowEpochMillis = { 1_000L },
    )
    val visualizers = mutableListOf<NaviampVisualizer>()
    val navigation = NaviampCoreNavigationController(
        app.naviamp.app.NaviampNavigationController(),
        store,
        NaviampCoreArtistNavigator { error("Not expected") },
    )
    val mediaDetails = NaviampCoreMediaDetailController(store, { provider }, navigation, scope)
    val playedStations = mutableListOf<String>()
    val radio = NaviampCoreInternetRadioController(
        store,
        { provider },
        NaviampCoreInternetRadioPlaybackPort { station -> playedStations += station.id },
        object : NaviampCoreInternetRadioRecentsPort {
            override fun current() = emptyList<InternetRadioStation>()
            override suspend fun record(station: InternetRadioStation) = listOf(station)
        },
    )
    val downloaded = mutableListOf<String>()
    val downloads = NaviampCoreDownloadsController(
        scope,
        store,
        { provider },
        object : NaviampCoreDownloadStoragePort {
            override suspend fun snapshot(sourceId: String) = NaviampCoreDownloadStorageSnapshot()
            override suspend fun pruneMissing(sourceId: String) = 0
            override suspend fun remove(sourceId: String, track: Track) = Unit
            override suspend fun deleteAll(sourceId: String) = 0
        },
        NaviampCoreDownloadTransferPort { request, _, update ->
            downloaded += request.tracks.map { it.id.value }
            update(DownloadJobUpdate.Completed)
            NaviampCoreDownloadTransferResult(false)
        },
        object : NaviampCoreKeepDownloadedPort {
            override fun policies(sourceId: String) = emptyList<KeepDownloadedCollectionPolicy>()
            override fun toggle(policy: KeepDownloadedCollectionPolicy) = NaviampKeepDownloadedToggleResult.Enable
            override fun reconcile(policy: KeepDownloadedCollectionPolicy, tracks: List<Track>) =
                NaviampKeepDownloadedReconciliationApplication(emptyList(), null, null, false)
        },
        NaviampCoreDownloadedPlaybackPort { _, _ -> },
    )
    var recentRadioStreams = emptyList<app.naviamp.domain.settings.RecentRadioStream>()
    val artistActivity = RecordingFavoriteArtistActivity()
    val registry = NaviampCoreMediaRegistry()
    val generatedRadio = NaviampCoreMediaTransactions(
        scope = scope,
        stateStore = store,
        busyIndicator = NaviampCoreBusyIndicator(store),
        providerSource = { provider },
        registry = registry,
        providerResponses = providerResponses,
        playback = live,
        queue = queue,
        effects = effects,
        queuePlayback = NaviampCoreQueuePlaybackController(live, queue, effects, { presenter.publish() }, {},
            activeSourceId = { "source" }, profiles = profiles),
        downloads = downloads,
        mediaDetails = mediaDetails,
        recentRadioStreams = NaviampRecentRadioStreamController(
            load = { recentRadioStreams },
            save = { recentRadioStreams = it },
            currentSourceId = { store.state.value.shell.connectionSettings.currentSourceId },
        ),
        externalUri = NaviampCoreExternalUriPort {},
        favoritedAtIso8601 = { "now" },
        publishNowPlaying = { presenter.publish() },
        openNowPlaying = {},
        favoriteArtistActivity = artistActivity,
        onFavoriteArtistsChanged = { artistActivity.onFavoriteArtistsChanged() },
        savedFavorites = savedFavorites,
    )
    val controller = NaviampCoreNowPlayingMediaController(
        stateStore = store,
        providerSource = { provider },
        playback = live,
        queue = queue,
        effects = effects,
        presenter = presenter,
        playbackController = transport,
        settings = settings,
        visualizerSettings = object : NaviampCoreVisualizerSettingsPort {
            override fun save(visualizer: NaviampVisualizer) { visualizers += visualizer }
        },
        sidecars = sidecars,
        downloads = downloads,
        mediaDetails = mediaDetails,
        navigation = navigation,
        radio = radio,
        generatedRadio = generatedRadio,
        favorites = generatedRadio,
    )
    presenter.publish()
    return MediaFixture(
        store,
        provider,
        live,
        effects,
        sidecars,
        presenter,
        controller,
        visualizers,
        downloaded,
        generatedRadio,
        artistActivity,
        registry,
        NaviampCoreCollectionActionController({ provider }, registry, generatedRadio, mediaDetails),
        mediaDetails,
    )
}

private class RecordingFavoriteArtistActivity : HomeLibraryRepository {
    val favoriteArtistIds = mutableSetOf<ArtistId>()
    val artistRadioRecords = mutableListOf<String>()
    val trackRadioRecords = mutableListOf<String>()
    var failure: Throwable? = null
    var onFavoriteArtistsChanged: () -> Unit = {}

    override fun albumYears(sourceId: String): List<HomeAlbumYear> = emptyList()

    override fun recordArtistRadioPlayed(sourceId: String, artist: Artist, playedAtIso8601: String) {
        failure?.let { throw it }
        artistRadioRecords += "$sourceId:${artist.id.value}:${artist.name}:$playedAtIso8601"
    }

    override suspend fun recordTrackArtistRadioPlayedIfFavorite(
        sourceId: String,
        artistId: ArtistId,
        artistName: String,
        playedAtIso8601: String,
    ): Boolean {
        failure?.let { throw it }
        if (artistId !in favoriteArtistIds) return false
        trackRadioRecords += "$sourceId:${artistId.value}:$artistName:$playedAtIso8601"
        return true
    }
}

private class NowPlayingTestEffects : NaviampCorePlaybackEffectPort {
    override val capabilities = NaviampCorePlaybackCapabilities(supportsVisualizer = true)
    override val playbackSource = PlaybackSource.ProviderStream
    val selections = mutableListOf<String>()
    val appliedQueues = mutableListOf<PlaybackQueue>()
    override fun pause() = Unit
    override fun resume() = Unit
    override fun startOrRestore() = true
    override fun seek(positionSeconds: Double) = Unit
    override fun replayCurrent(positionSeconds: Double) = Unit
    override fun setVolume(percent: Int) = Unit
    override fun stop() = Unit
    override fun applyQueue(queue: PlaybackQueue, clearPreparedNext: Boolean) { appliedQueues += queue }
    override fun applyNavigation(command: PlaybackQueueNavigationCommand) = Unit
    override fun applyRepeatMode(mode: RepeatMode) = Unit
    override fun playQueueSelection(queue: PlaybackQueue, index: Int) {
        selections += "${queue.tracks[index].id.value}:$index"
    }
}

private class NowPlayingTestSidecars : NaviampCoreNowPlayingSidecarPort {
    val lyricsLoads = mutableListOf<String>()
    override fun snapshot() = NaviampCoreNowPlayingSidecars(
        visualizerFrame = PlaybackVisualizerFrame(listOf(0.25f, 0.75f), 1L),
        relatedTracks = listOf(nowPlayingTrack("related")),
        relatedTracksSource = RelatedTracksSource.ProviderRadio,
        internetRadioStations = listOf(InternetRadioStation("station", "Station", "https://radio")),
    )
    override suspend fun loadForTrack(track: Track) = Unit
    override suspend fun loadLyrics(track: Track) { lyricsLoads += track.id.value }
    val lyricsOffsets = mutableListOf<Int>()
    override suspend fun changeLyricsOffset(track: Track, offsetMillis: Int) { lyricsOffsets += offsetMillis }
}

internal class NowPlayingTestProvider : MediaProvider {
    override val id = ProviderId("now-playing")
    override val displayName = "Now Playing"
    override val capabilities = ProviderCapabilities(
        false, false, true, true, true,
        supportsTrackFavorites = true,
        supportsTrackRatings = true,
        supportsArtistFavorites = true,
        supportsAlbumFavorites = true,
    )
    val collectionFavorites = mutableListOf<Pair<String, Boolean>>()
    /** Stands for the server's answer, or for the queue that keeps a change for later. */
    var beforeCollectionFavorite: suspend () -> Unit = {}
    override suspend fun setArtistFavorite(artistId: ArtistId, favorite: Boolean) { beforeCollectionFavorite(); collectionFavorites += artistId.value to favorite }
    override suspend fun setAlbumFavorite(albumId: AlbumId, favorite: Boolean) { beforeCollectionFavorite(); collectionFavorites += albumId.value to favorite }
    val added = mutableListOf<String>()
    var favoriteGate: CompletableDeferred<Unit>? = null
    val favorites = mutableListOf<String>()
    val ratings = mutableListOf<String>()
    var trackRadioFailure: Throwable? = null
    var artistRadioFailure: Throwable? = null
    val playlistContents = mutableMapOf(
        "playlist" to mutableListOf(
            nowPlayingTrack("past"),
            nowPlayingTrack("current"),
            nowPlayingTrack("current"),
            nowPlayingTrack("next"),
        ),
        "playlist-2" to mutableListOf(nowPlayingTrack("past")),
    )
    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<Album>()
    /** Holds every album lookup, as a slow server would, until completed. */
    var albumGate: CompletableDeferred<Unit>? = null
    override suspend fun albumsByGenre(genre: String, limit: Int) = listOf(album(AlbumId("genre-album")).album)
    override suspend fun album(albumId: AlbumId) = albumGate.let { it?.await() }.let { AlbumDetails(
        Album(
            id = albumId,
            title = "Album",
            artistName = "Artist",
            coverArtId = albumId.value,
            recentlyAddedAtIso8601 = null,
            releaseYear = 2026,
        ),
        listOf(nowPlayingTrack("album-track")),
    ) }
    override suspend fun artist(artistId: ArtistId) = ArtistDetails(
        Artist(artistId, if (artistId.value == "david-guetta") "David Guetta" else "Artist"),
        listOf(album(AlbumId("artist-album")).album),
    )
    var artistsGate: CompletableDeferred<Unit>? = null
    var homeArtists = emptyList<Artist>()
    var favoriteArtists = emptyList<Artist>()
    var homeRequests = 0
    override suspend fun artists(limit: Int): List<Artist> { homeRequests++; artistsGate?.await(); return homeArtists }
    override suspend fun favoriteArtists(limit: Int): List<Artist> { homeRequests++; return favoriteArtists }
    var frequentAlbums = emptyList<Album>()
    override suspend fun albumList(type: app.naviamp.domain.provider.AlbumListType, limit: Int) = also { homeRequests++ }.run {
        if (type == app.naviamp.domain.provider.AlbumListType.Frequent) frequentAlbums else emptyList()
    }
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun search(query: String, limit: Int) = when {
        query.equals("David Guetta", ignoreCase = true) -> MediaSearchResults(
            artists = listOf(Artist(ArtistId("david-guetta"), "David Guetta")),
        )
        query.equals("HUGEL", ignoreCase = true) -> MediaSearchResults(
            tracks = listOf(
                nowPlayingTrack("hugel-credit").copy(
                    artistId = ArtistId("combined"),
                    artistName = "HUGEL, David Guetta, Kehlani, Daecolm",
                ),
            ),
        )
        else -> MediaSearchResults()
    }
    var trackRadioTracks = listOf(nowPlayingTrack("radio"))
    var trackRadioGate: CompletableDeferred<Unit>? = null
    var trackRadioRequests = 0
    override suspend fun trackRadio(trackId: TrackId, count: Int): List<Track> {
        trackRadioRequests++
        trackRadioGate?.await()
        trackRadioFailure?.let { throw it }
        return trackRadioTracks
    }
    override suspend fun artistRadio(artistId: ArtistId, count: Int): List<Track> {
        artistRadioFailure?.let { throw it }
        return listOf(nowPlayingTrack("artist-radio"))
    }
    override suspend fun internetRadioStations() = listOf(InternetRadioStation("station", "Station", "https://radio"))
    override suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) {
        added += "$playlistId:${trackIds.joinToString(",") { it.value }}"
        playlistContents.getOrPut(playlistId) { mutableListOf() }
            .addAll(trackIds.map { nowPlayingTrack(it.value) })
    }
    var playlistReads = 0
    val created = mutableListOf<String>()
    override suspend fun playlists(limit: Int): List<Playlist> {
        playlistReads++
        return playlistContents.map { (id, tracks) -> Playlist(id, id, tracks.size) }.take(limit)
    }
    override suspend fun playlistTracks(playlistId: String): List<Track> {
        playlistReads++
        return playlistContents[playlistId].orEmpty()
    }
    override suspend fun removeTrackFromPlaylist(playlistId: String, trackId: TrackId) {
        playlistContents[playlistId]?.removeAll { it.id == trackId }
    }
    override suspend fun replacePlaylistTracks(
        playlistId: String,
        currentTrackIds: List<TrackId>,
        trackIds: List<TrackId>,
    ) {
        playlistContents[playlistId] = trackIds.map { nowPlayingTrack(it.value) }.toMutableList()
    }
    override suspend fun createPlaylist(name: String, trackIds: List<TrackId>): Playlist {
        created += name
        return Playlist("created", name, trackIds.size)
    }
    override suspend fun setTrackFavorite(trackId: TrackId, favorite: Boolean) { beforeCollectionFavorite(); favoriteGate?.await(); favorites += "${trackId.value}:$favorite" }
    override suspend fun setTrackRating(trackId: TrackId, rating: Int?) { ratings += "${trackId.value}:$rating" }
    override suspend fun streamUrl(request: StreamRequest) = "https://stream.example"
    val heroArtworkRequests = mutableListOf<String>()
    override fun coverArtUrl(id: String, size: app.naviamp.domain.provider.CoverArtSize): String {
        if (size == app.naviamp.domain.provider.CoverArtSize.Hero) heroArtworkRequests += id
        return coverArtUrl(id)
    }
    override fun coverArtUrl(coverArtId: String) = "https://art.example/$coverArtId"
}

private fun lyricsOffsetCommand(millis: Int) = NaviampCoreCommand.NowPlaying.Display(
    NowPlayingDisplayActionRequest(NowPlayingDisplayAction.ChangeLyricsOffset, lyricsOffsetMillis = millis))

private fun displayCommand(action: NowPlayingDisplayAction) =
    NaviampCoreCommand.NowPlaying.Display(NowPlayingDisplayActionRequest(action))

private fun currentCommand(
    action: NowPlayingCurrentTrackAction,
    playlistChoice: NaviampPlaylistChoiceUi? = null,
    playlistName: String? = null,
    rating: Int? = null,
    artistId: String? = null,
    artistName: String? = null,
) = NaviampCoreCommand.NowPlaying.CurrentTrack(
    NowPlayingCurrentTrackUiActionRequest(action, playlistChoice, playlistName, rating, artistId, artistName),
)

internal fun nowPlayingTrack(id: String) = Track(
    id = TrackId(id),
    title = id,
    artistId = ArtistId("artist"),
    artistName = "Artist",
    albumId = AlbumId("album"),
    albumTitle = "Album",
    durationSeconds = 180,
    coverArtId = id,
    audioInfo = null,
    replayGain = null,
)

/** Naviamp Control: a remote track selection must queue the same list a local selection does. */
@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreConnectTrackSelectionTargetTest {
    private val albumTracks = (1..4).map { nowPlayingTrack("album-$it") }
    private val playlistTracks = listOf("p-1", "p-2", "p-3").map(::nowPlayingTrack)

    @Test
    fun remoteAlbumTrackSelectionQueuesTheWholeAlbumFromTheChosenTrackLikeLocalSelection() = runTest {
        val remote = targetFixture(this)
        assertTrue(remote.catalog.start(trackSelection("album-3",
            NaviampConnectPlaybackContext(NaviampConnectMediaType.Album, "album"))))
        advanceUntilIdle()
        val remoteQueue = remote.fixture.live.state.value.queue
        assertEquals(albumTracks.map { it.id }, remoteQueue.tracks.map { it.id })
        assertEquals(2, remoteQueue.currentIndex)
        assertEquals("album-3", remoteQueue.current?.id?.value)

        val local = targetFixture(this)
        local.registry.updateAlbum(local.provider.album(AlbumId("album")))
        NaviampCoreTrackActionController(local.registry, local.fixture.transactions) {}.execute(
            NaviampCoreCommand.Detail.AlbumTrack(app.naviamp.ui.SharedTrackRowActionRequest(
                app.naviamp.ui.SharedTrackRowUi("album-3", "album-3", "Artist"),
                app.naviamp.ui.SharedTrackRowAction.Select)))
        advanceUntilIdle()
        val localQueue = local.fixture.live.state.value.queue
        assertEquals(localQueue.tracks.map { it.id }, remoteQueue.tracks.map { it.id })
        assertEquals(localQueue.currentIndex, remoteQueue.currentIndex)
        assertEquals(localQueue.groups.map { it.target }, remoteQueue.groups.map { it.target })
    }

    @Test
    fun remotePlaylistTrackSelectionQueuesTheWholePlaylistFromTheChosenTrack() = runTest {
        val remote = targetFixture(this)
        assertTrue(remote.catalog.start(trackSelection("p-2",
            NaviampConnectPlaybackContext(NaviampConnectMediaType.Playlist, "mix"))))
        advanceUntilIdle()
        val queue = remote.fixture.live.state.value.queue
        assertEquals(playlistTracks.map { it.id }, queue.tracks.map { it.id })
        assertEquals(1, queue.currentIndex)
    }

    @Test
    fun remotePlaylistStartsPlayAsAPlaylistGroupWithTheControllersProfile() = runTest {
        val gapless = PlaybackProfile(PlaybackTransitionMode.Gapless)
        for (command in listOf(
            NaviampConnectStartMedia(NaviampConnectMediaType.Playlist, "mix", sourceIdentity = identity, playbackProfile = wire(gapless)),
            trackSelection("p-2", NaviampConnectPlaybackContext(NaviampConnectMediaType.Playlist, "mix"))
                .copy(playbackProfile = wire(gapless)),
        )) {
            val remote = targetFixture(this)
            assertTrue(remote.catalog.start(command))
            advanceUntilIdle()
            val group = remote.fixture.live.state.value.queue.groups.single()
            assertEquals(PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, "mix"), group.target, command.toString())
            assertEquals(gapless, group.profile, command.toString())
            // The playlist's Gapless profile wins over global crossfade, as it does for local starts.
            val resolved = group.profile.resolveAgainst(PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 8))
            assertEquals(0, resolved.crossfadeDurationSeconds)
            assertTrue(resolved.gaplessEnabled)
        }
    }

    @Test
    fun remoteAlbumStartsApplyTheControllersProfileAndOtherwiseTheTargetsOwn() = runTest {
        val crossfade = PlaybackProfile(PlaybackTransitionMode.Crossfade, crossfadeDurationSeconds = 4)
        val targetsOwn = object : PlaybackProfileRepository by EmptyPlaybackProfileRepository {
            override fun playbackProfile(sourceId: String, target: PlaybackProfileTarget) =
                crossfade.takeIf { sourceId == "source" && target.id in setOf("album", "mix") }
        }
        val gapless = PlaybackProfile(PlaybackTransitionMode.Gapless)
        val sent = targetFixture(this, targetsOwn)
        assertTrue(sent.catalog.start(NaviampConnectStartMedia(NaviampConnectMediaType.Album, "album",
            sourceIdentity = identity, playbackProfile = wire(gapless))))
        advanceUntilIdle()
        assertEquals(gapless, sent.fixture.live.state.value.queue.groups.single().profile,
            "A profile sent by the controller replaces the target's saved one")

        for (command in listOf(
            NaviampConnectStartMedia(NaviampConnectMediaType.Album, "album", sourceIdentity = identity),
            NaviampConnectStartMedia(NaviampConnectMediaType.Playlist, "mix", sourceIdentity = identity),
        )) {
            val legacy = targetFixture(this, targetsOwn)
            assertTrue(legacy.catalog.start(command))
            advanceUntilIdle()
            assertEquals(crossfade, legacy.fixture.live.state.value.queue.groups.single().profile,
                "Without a sent profile the target's own saved profile applies: $command")
        }
    }

    @Test
    fun remoteQueueAddsApplyTheControllersProfileAndAnUnknownModeFallsBackToTheTargetsOwn() = runTest {
        val crossfade = PlaybackProfile(PlaybackTransitionMode.Crossfade, crossfadeDurationSeconds = 4)
        val targetsOwn = object : PlaybackProfileRepository by EmptyPlaybackProfileRepository {
            override fun playbackProfile(sourceId: String, target: PlaybackProfileTarget) = crossfade
        }
        val gapless = PlaybackProfile(PlaybackTransitionMode.Gapless)
        for ((sent, expected) in listOf(
            wire(gapless) to gapless,
            app.naviamp.domain.connect.NaviampConnectPlaybackProfile("Smart", null, "Inherit") to crossfade,
            null to crossfade,
        )) {
            for (type in listOf(NaviampConnectMediaType.Album, NaviampConnectMediaType.Playlist)) {
                val remote = targetFixture(this, targetsOwn)
                assertTrue(remote.catalog.queue(app.naviamp.domain.connect.NaviampConnectQueueMedia(
                    type, if (type == NaviampConnectMediaType.Album) "album" else "mix",
                    app.naviamp.domain.connect.NaviampConnectQueuePlacement.AddToQueue, identity, playbackProfile = sent)))
                advanceUntilIdle()
                val group = remote.fixture.live.state.value.queue.groups.last()
                assertEquals(expected, group.profile, "$type with $sent")
            }
        }
    }

    @Test
    fun connectPlayNextAlbumCreatesAlbumGroup() = runTest {
        val gapless = PlaybackProfile(PlaybackTransitionMode.Gapless)
        val remote = targetFixture(this, EmptyPlaybackProfileRepository)
        assertTrue(remote.catalog.queue(app.naviamp.domain.connect.NaviampConnectQueueMedia(
            NaviampConnectMediaType.Album, "album",
            app.naviamp.domain.connect.NaviampConnectQueuePlacement.PlayNext, identity, playbackProfile = wire(gapless))))
        advanceUntilIdle()

        val group = remote.fixture.live.state.value.queue.groups.last()
        assertEquals(PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album"), group.target)
        assertEquals(gapless, group.profile)
    }

    @Test
    fun localTrackSelectionInsideAPlaylistAppliesThePlaylistGroupLikeItsPlayButton() = runTest {
        val gapless = PlaybackProfile(PlaybackTransitionMode.Gapless)
        val saved = object : PlaybackProfileRepository by EmptyPlaybackProfileRepository {
            override fun playbackProfile(sourceId: String, target: PlaybackProfileTarget) =
                gapless.takeIf { target == PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, "mix") }
        }
        val local = targetFixture(this, saved)
        local.registry.updateSelectedPlaylist(app.naviamp.domain.Playlist("mix", "Mix", playlistTracks.size), playlistTracks)
        NaviampCoreTrackActionController(local.registry, local.fixture.transactions) {}.execute(
            NaviampCoreCommand.Detail.PlaylistTrack(app.naviamp.ui.SharedTrackRowActionRequest(
                app.naviamp.ui.SharedTrackRowUi("p-2", "p-2", "Artist"), app.naviamp.ui.SharedTrackRowAction.Select)))
        advanceUntilIdle()

        val queue = local.fixture.live.state.value.queue
        assertEquals(1, queue.currentIndex)
        val group = queue.groups.single()
        assertEquals(PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, "mix"), group.target)
        assertEquals("Mix", group.label)
        assertEquals(gapless, group.profile)
    }

    @Test
    fun legacyOrUnresolvableSelectionsStillPlayTheSingleTrack() = runTest {
        for (context in listOf(
            null,
            NaviampConnectPlaybackContext(NaviampConnectMediaType.Album, "other-album"),
            NaviampConnectPlaybackContext(NaviampConnectMediaType.Artist, "artist"),
        )) {
            val remote = targetFixture(this)
            assertTrue(remote.catalog.start(trackSelection("album-3", context)))
            advanceUntilIdle()
            val queue = remote.fixture.live.state.value.queue
            assertEquals(listOf("album-3"), queue.tracks.map { it.id.value }, context.toString())
            assertEquals(0, queue.currentIndex)
        }
    }

    private val identity = NaviampConnectSourceIdentity("navidrome", "https://music.example", "listener")

    private fun wire(profile: PlaybackProfile) = app.naviamp.domain.connect.NaviampConnectPlaybackProfile.from(profile)

    private fun trackSelection(trackId: String, context: NaviampConnectPlaybackContext?) = NaviampConnectStartMedia(
        mediaType = NaviampConnectMediaType.Track,
        mediaId = trackId,
        sourceIdentity = identity,
        context = context,
    )

    private class TargetFixture(
        val fixture: MediaFixture,
        val provider: MediaProvider,
        val registry: NaviampCoreMediaRegistry,
        val catalog: NaviampCoreConnectCatalogController,
    )

    private fun targetFixture(
        scope: kotlinx.coroutines.CoroutineScope,
        profiles: app.naviamp.domain.playback.PlaybackProfileRepository = app.naviamp.domain.playback.EmptyPlaybackProfileRepository,
    ): TargetFixture {
        val fixture = mediaFixture(scope, profiles)
        val provider = object : MediaProvider by fixture.provider {
            override suspend fun album(albumId: AlbumId) = AlbumDetails(
                Album(albumId, "Album", "Artist", coverArtId = null, recentlyAddedAtIso8601 = null),
                if (albumId.value == "album") albumTracks else listOf(nowPlayingTrack("elsewhere")),
            )
            override suspend fun playlistTracks(playlistId: String) =
                if (playlistId == "mix") playlistTracks else emptyList()
            override suspend fun track(trackId: TrackId) =
                (albumTracks + playlistTracks).firstOrNull { it.id == trackId }
        }
        val registry = NaviampCoreMediaRegistry()
        val radio = NaviampCoreInternetRadioController(
            fixture.store,
            { provider },
            NaviampCoreInternetRadioPlaybackPort { },
            object : NaviampCoreInternetRadioRecentsPort {
                override fun current() = emptyList<InternetRadioStation>()
                override suspend fun record(station: InternetRadioStation) = listOf(station)
            },
        )
        return TargetFixture(fixture, provider, registry,
            NaviampCoreConnectCatalogController({ provider }, fixture.transactions, radio, registry))
    }
}
