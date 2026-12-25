package app.naviamp.presentation

import app.naviamp.app.NaviampNavigationController
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Playlist
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.SharedPlaylistSortMode
import app.naviamp.ui.NaviampPlaylistMediaCommand
import app.naviamp.ui.NaviampAlbumDetailScreenUi
import app.naviamp.ui.NaviampArtistDetailScreenUi
import app.naviamp.ui.playlistActionRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCorePlaylistBrowseControllerTest {
    @Test fun delayedLibraryNamesCannotLeakAcrossSourceReset() = runTest {
        val gate = CompletableDeferred<Unit>()
        val provider = object : MediaProvider by PlaylistBrowseTestProvider() {
            override suspend fun libraries(): List<app.naviamp.domain.provider.MediaLibrary> {
                gate.await()
                return listOf(app.naviamp.domain.provider.MediaLibrary("1", "Previous account"))
            }
        }
        val (store, controller) = controller(provider)
        val refresh = launch { controller.execute(NaviampCoreCommand.Playlists.Refresh) }
        runCurrent()
        controller.resetForSourceChange()
        gate.complete(Unit)
        refresh.join()
        assertTrue(store.state.value.shell.playlists.availableLibraries.isEmpty())
        assertTrue(store.state.value.shell.playlistDetail.availableLibraries.isEmpty())
    }

    @Test fun libraryNamesReachBothEditorsAndSurviveOptionalLookupFailure() = runTest {
        var fail = false
        val provider = object : MediaProvider by PlaylistBrowseTestProvider() {
            override val selectedMusicFolderIds = listOf("2")
            override suspend fun libraries(): List<app.naviamp.domain.provider.MediaLibrary> {
                if (fail) error("Offline")
                return listOf(app.naviamp.domain.provider.MediaLibrary("2", "Music Archive"))
            }
        }
        val (store, controller) = controller(provider)
        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        val shell = store.state.value.shell
        assertEquals("Music Archive", shell.playlists.availableLibraries.single().name)
        assertEquals(shell.playlists.availableLibraries, shell.playlistDetail.availableLibraries)
        assertEquals(listOf("2"), shell.playlists.selectedConnectionLibraryIds)
        fail = true
        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        assertEquals(shell.playlists.availableLibraries, store.state.value.shell.playlists.availableLibraries)
        assertFalse(store.state.value.shell.playlists.refreshing)
        controller.resetForSourceChange()
        assertTrue(store.state.value.shell.playlists.availableLibraries.isEmpty())
        assertTrue(store.state.value.shell.playlistDetail.availableLibraries.isEmpty())
    }

    @Test
    fun membershipReconciliationRejectsOlderListSuccessAndFailure() = runTest {
        for (failRefresh in listOf(false, true)) {
            val base = PlaylistBrowseTestProvider()
            val gate = CompletableDeferred<Unit>()
            var blockRefresh = false
            val provider = object : MediaProvider by base {
                override suspend fun playlists(limit: Int): List<Playlist> {
                    val snapshot = base.playlists(limit)
                    if (blockRefresh) {
                        gate.await()
                        if (failRefresh) error("Stale refresh failed")
                    }
                    return snapshot
                }
            }
            val registry = NaviampCoreMediaRegistry()
            val (store, controller) = controller(provider, registry)
            controller.execute(NaviampCoreCommand.Playlists.Refresh)
            val unaffected = store.state.value.shell.playlists.playlists.last()
            blockRefresh = true
            val refresh = launch { controller.execute(NaviampCoreCommand.Playlists.Refresh) }
            runCurrent()
            assertTrue(store.state.value.shell.playlists.refreshing)
            controller.reconcileContents("playlist-a", emptyList())
            gate.complete(Unit)
            refresh.join()

            val shell = store.state.value.shell
            assertEquals(0, shell.playlists.playlists.first().trackCount)
            assertEquals(unaffected, shell.playlists.playlists.last())
            assertEquals(0, shell.playlistChoices.single().trackCount)
            assertEquals(0, registry.playlist("playlist-a")?.trackCount)
            assertFalse(shell.playlists.refreshing)
            assertNull(shell.playlists.status)
            assertNull(shell.playlistDetail.selectedPlaylist)
        }
    }

    @Test
    fun anOlderRefreshCannotRemoveACreatedPlaylist() = runTest {
        val base = PlaylistBrowseTestProvider()
        val gate = CompletableDeferred<Unit>()
        var blockRefresh = false
        val provider = object : MediaProvider by base {
            override suspend fun playlists(limit: Int): List<Playlist> {
                val snapshot = base.playlists(limit)
                if (blockRefresh) gate.await()
                return snapshot
            }
        }
        val (store, controller) = controller(provider)
        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        blockRefresh = true
        val refresh = launch { controller.execute(NaviampCoreCommand.Playlists.Refresh) }
        runCurrent()
        controller.publishCreated(Playlist("new", "New playlist", 1))
        gate.complete(Unit)
        refresh.join()
        assertEquals(listOf("playlist-a", "playlist-b", "new"), store.state.value.shell.playlists.playlists.map { it.id })
        assertFalse(store.state.value.shell.playlists.refreshing)
    }

    @Test
    fun createdPlaylistAppearsImmediatelyWithoutReplacingExistingRows() = runTest {
        val (store, controller) = controller(PlaylistBrowseTestProvider())
        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        controller.publishCreated(Playlist("new", "New playlist", 1))
        controller.publishCreated(Playlist("new", "New playlist", 1))
        assertEquals(listOf("playlist-a", "playlist-b", "new"), store.state.value.shell.playlists.playlists.map { it.id })
        assertEquals(listOf("playlist-a", "new"), store.state.value.shell.playlistChoices.map { it.id })
        assertFalse(store.state.value.shell.playlists.refreshing)
        assertNull(store.state.value.shell.playlistDetail.selectedPlaylist)
    }

    @Test
    fun refreshMapsPlaylistSupplementsAndSortIsImmediateCoreState() = runTest {
        val provider = PlaylistBrowseTestProvider()
        val (store, controller) = controller(provider)

        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        controller.dispatch(NaviampCoreCommand.Playlists.ChangeSort(SharedPlaylistSortMode.RecentlyPlayed))

        val state = store.state.value.shell.playlists
        assertFalse(state.refreshing)
        assertEquals(listOf("playlist-a", "playlist-b"), state.playlists.map { it.id })
        assertEquals(listOf("playlist-b"), state.recentPlaylistIds)
        assertTrue(state.playlists.first().keepDownloadedActive)
        assertEquals(listOf("Dream Pop", "Jazz"), state.genreCatalog.map { it.canonicalName })
        assertEquals(SharedPlaylistSortMode.RecentlyPlayed, state.sortMode)
        assertEquals(
            listOf("playlist-a"),
            store.state.value.shell.playlistChoices.map { it.id },
            "Only mutable server playlists should be offered as add-to-playlist targets.",
        )
    }

    @Test
    fun refreshHidesRecognizedNavibeatMixesFromPlaylistsAndMutationTargets() = runTest {
        val provider = PlaylistBrowseTestProvider(includeNavibeatMix = true)
        val (store, controller) = controller(provider)

        controller.execute(NaviampCoreCommand.Playlists.Refresh)

        assertEquals(listOf("playlist-a", "playlist-b"), store.state.value.shell.playlists.playlists.map { it.id })
        assertEquals(listOf("playlist-a"), store.state.value.shell.playlistChoices.map { it.id })
    }

    @Test
    fun selectionLoadsAndMapsPlaylistDetailInsideCore() = runTest {
        val provider = PlaylistBrowseTestProvider()
        val (store, controller) = controller(provider)
        controller.execute(NaviampCoreCommand.Playlists.Refresh)

        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                SharedMediaItemUi("playlist-a", "Playlist A", "2 tracks")
                    .playlistActionRequest(NaviampPlaylistMediaCommand.Select),
            ),
        )

        val state = store.state.value.shell.playlistDetail
        assertEquals("Playlist A", state.selectedPlaylist?.title)
        assertEquals(listOf("Track 1", "Track 2"), state.detail?.tracks?.map { it.title })
        assertEquals(listOf("Artist - Album", "Artist - Album"), state.detail?.tracks?.map { it.subtitle })
        assertEquals(2, state.detail?.playlist?.trackCount)
        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.Connected, state.status)
    }

    @Test
    fun successfulDetailReconcilesTheReportedListCount() = runTest {
        val provider = object : MediaProvider by PlaylistBrowseTestProvider() {
            override suspend fun playlists(limit: Int) = listOf(Playlist("playlist-a", "Playlist A", 5))
        }
        val (store, controller) = controller(provider)
        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        val card = store.state.value.shell.playlists.playlists.single()
        assertEquals(5, card.trackCount)
        controller.execute(NaviampCoreCommand.Media.ItemAction(card.playlistActionRequest(NaviampPlaylistMediaCommand.Select)))
        val shell = store.state.value.shell
        assertEquals(2, shell.playlists.playlists.single().trackCount)
        assertEquals(2, shell.playlistDetail.detail?.playlist?.trackCount)
        // The list row shows the translated label, so it must follow the reconciled count too.
        assertEquals(
            (shell.playlistDetail.detail?.playlist?.subtitleLabel as app.naviamp.ui.NaviampLabel.Plural).quantity,
            (shell.playlists.playlists.single().subtitleLabel as app.naviamp.ui.NaviampLabel.Plural).quantity,
        )
        assertEquals(shell.playlistDetail.detail?.playlist?.subtitleLabel, shell.playlists.playlists.single().subtitleLabel)
    }

    @Test
    fun reconciledMembershipUpdatesOpenDetailAndRejectsOlderLoads() = runTest {
        val gate = CompletableDeferred<Unit>()
        val provider = PlaylistBrowseTestProvider(gate)
        val (store, controller) = controller(provider)
        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        val opening = launch {
            controller.execute(NaviampCoreCommand.Media.ItemAction(
                SharedMediaItemUi("playlist-a", "Playlist A", "")
                    .playlistActionRequest(NaviampPlaylistMediaCommand.Select),
            ))
        }
        runCurrent()
        val reconciled = provider.playlistTracks("playlist-b")
        controller.reconcileContents("playlist-a", reconciled)
        gate.complete(Unit)
        opening.join()
        assertEquals(listOf("Track B"), store.state.value.shell.playlistDetail.detail?.tracks?.map { it.title })
        assertEquals(1, store.state.value.shell.playlistDetail.selectedPlaylist?.trackCount)
        assertEquals(1, store.state.value.shell.playlists.playlists.first().trackCount)
        assertNull(store.state.value.shell.playlistDetail.status)
        controller.reconcileContents("playlist-b", emptyList())
        assertEquals(listOf("Track B"), store.state.value.shell.playlistDetail.detail?.tracks?.map { it.title })
    }

    @Test
    fun detailLoadedAfterItsPlaylistWasDeselectedChangesNeitherListNorDetail() = runTest {
        val gate = CompletableDeferred<Unit>()
        // The listed count differs from the loaded tracks, so a stale load would visibly reconcile it.
        val provider = object : MediaProvider by PlaylistBrowseTestProvider(gate) {
            override suspend fun playlists(limit: Int) = listOf(Playlist("playlist-a", "Playlist A", 5))
        }
        val (store, controller) = controller(provider)
        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        assertEquals(5, store.state.value.shell.playlists.playlists.single().trackCount)
        val listBefore = store.state.value.shell.playlists.playlists
        val opening = launch {
            controller.execute(NaviampCoreCommand.Media.ItemAction(
                SharedMediaItemUi("playlist-a", "Playlist A", "").playlistActionRequest(NaviampPlaylistMediaCommand.Select),
            ))
        }
        runCurrent()
        // Leaving the detail clears its selection without starting another detail load.
        store.updateShell { it.copy(playlistDetail = it.playlistDetail.copy(selectedPlaylist = null, detail = null)) }
        gate.complete(Unit)
        opening.join()
        val shell = store.state.value.shell
        assertEquals(listBefore, shell.playlists.playlists)
        assertNull(shell.playlistDetail.selectedPlaylist)
        assertNull(shell.playlistDetail.detail)
    }

    @Test
    fun stalePlaylistDetailCannotOverwriteANewerSelection() = runTest {
        val firstGate = CompletableDeferred<Unit>()
        val provider = PlaylistBrowseTestProvider(firstGate)
        val (store, controller) = controller(provider)

        val first = launch {
            controller.execute(
                NaviampCoreCommand.Media.ItemAction(
                    SharedMediaItemUi("playlist-a", "Playlist A", "").playlistActionRequest(NaviampPlaylistMediaCommand.Select),
                ),
            )
        }
        runCurrent()
        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                SharedMediaItemUi("playlist-b", "Playlist B", "").playlistActionRequest(NaviampPlaylistMediaCommand.Select),
            ),
        )
        firstGate.complete(Unit)
        first.join()

        assertEquals("playlist-b", store.state.value.shell.playlistDetail.detail?.playlist?.id)
    }

    @Test
    fun offlineWithNothingDownloadedNeverAsksTheServerForPlaylists() = runTest {
        var serverCalls = 0
        val provider = object : MediaProvider by PlaylistBrowseTestProvider() {
            override suspend fun playlists(limit: Int): List<Playlist> { serverCalls++; error("Offline") }
            override suspend fun playlistTracks(playlistId: String): List<app.naviamp.domain.Track> { serverCalls++; error("Offline") }
            override suspend fun libraries(): List<app.naviamp.domain.provider.MediaLibrary> { serverCalls++; error("Offline") }
        }
        val (store, controller) = controller(provider)
        store.updateShell { shell ->
            shell.copy(
                connectionSettings = shell.connectionSettings.copy(
                    connection = shell.connectionSettings.connection.copy(offline = true),
                ),
                playlists = shell.playlists.copy(playlists = listOf(SharedMediaItemUi("stale", "Stale", ""))),
            )
        }

        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                SharedMediaItemUi("playlist-a", "Playlist A", "").playlistActionRequest(NaviampPlaylistMediaCommand.Select),
            ),
        )

        assertEquals(0, serverCalls)
        assertEquals(emptyList(), store.state.value.shell.playlists.playlists)
        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.NoneDownloadedOffline, store.state.value.shell.playlists.status)
        assertFalse(store.state.value.shell.playlists.refreshing)
        assertNull(store.state.value.shell.playlistDetail.detail)
        assertEquals(
            app.naviamp.ui.NaviampPlaylistStatus.DetailNotDownloadedOffline,
            store.state.value.shell.playlistDetail.status,
        )
    }

    @Test
    fun disconnectedBrowsePublishesListAndDetailFailures() = runTest {
        val (store, controller) = controller(null)

        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                SharedMediaItemUi("playlist-a", "Playlist A", "").playlistActionRequest(NaviampPlaylistMediaCommand.Select),
            ),
        )

        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.ListDisconnected, store.state.value.shell.playlists.status)
        assertNull(store.state.value.shell.playlistDetail.detail)
        assertEquals(
            app.naviamp.ui.NaviampPlaylistStatus.DetailDisconnected,
            store.state.value.shell.playlistDetail.status,
        )
    }

    @Test
    fun playlistSelectionClearsCompetingAlbumAndArtistPresentation() = runTest {
        val provider = PlaylistBrowseTestProvider()
        val (store, controller) = controller(provider)
        store.updateShell { shell ->
            shell.copy(
                albumDetail = NaviampAlbumDetailScreenUi(
                    selectedAlbum = SharedMediaItemUi("old-album", "Old Album", ""),
                ),
                artistDetail = NaviampArtistDetailScreenUi(
                    selectedArtist = SharedMediaItemUi("old-artist", "Old Artist", ""),
                ),
            )
        }

        controller.execute(
            NaviampCoreCommand.Media.ItemAction(
                SharedMediaItemUi("playlist-a", "Playlist A", "")
                    .playlistActionRequest(NaviampPlaylistMediaCommand.Select),
            ),
        )

        assertNull(store.state.value.shell.albumDetail.selectedAlbum)
        assertNull(store.state.value.shell.artistDetail.selectedArtist)
        assertEquals("playlist-a", store.state.value.shell.playlistDetail.detail?.playlist?.id)
    }

    @Test
    fun savedListIsShownAtStartAndAFailedRefreshKeepsIt() = runTest {
        val store = SavedListStore()
        val saved = { app.naviamp.domain.cache.SavedPlaylistList(app.naviamp.domain.cache.ProviderResponseCacheService(store) { 0L }) }
        controller(PlaylistBrowseTestProvider(), savedPlaylists = saved()).second
            .execute(NaviampCoreCommand.Playlists.Refresh)

        // After a restart the saved list and picker are shown before the server answers.
        val gate = CompletableDeferred<Unit>()
        var fail = false
        val slow = object : MediaProvider by PlaylistBrowseTestProvider() {
            override suspend fun playlists(limit: Int): List<Playlist> {
                gate.await()
                if (fail) error("timeout")
                return listOf(Playlist("playlist-c", "Playlist C", 3))
            }
        }
        val (shellStore, restarted) = controller(slow, savedPlaylists = saved())
        val refresh = launch { restarted.refreshAfterConnection() }
        runCurrent()
        assertEquals(listOf("playlist-a", "playlist-b"), shellStore.state.value.shell.playlists.playlists.map { it.id })
        assertEquals(listOf("playlist-a"), shellStore.state.value.shell.playlistChoices.map { it.id })
        assertTrue(shellStore.state.value.shell.playlists.refreshing)

        // A successful refresh replaces it, including removals.
        gate.complete(Unit)
        refresh.join()
        assertEquals(listOf("playlist-c"), shellStore.state.value.shell.playlists.playlists.map { it.id })
        assertEquals(listOf("playlist-c"), shellStore.state.value.shell.playlistChoices.map { it.id })

        fail = true
        val (failedStore, failed) = controller(slow, savedPlaylists = saved())
        failed.refreshAfterConnection()
        assertEquals(listOf("playlist-c"), failedStore.state.value.shell.playlistChoices.map { it.id })
        assertFalse(failedStore.state.value.shell.playlists.refreshing)
        assertNull(failedStore.state.value.shell.playlists.status)
    }

    @Test
    fun aPlaylistCreatedBeforeVisitingPlaylistsJoinsTheSavedList() = runTest {
        val store = SavedListStore()
        val saved = { app.naviamp.domain.cache.SavedPlaylistList(app.naviamp.domain.cache.ProviderResponseCacheService(store) { 0L }) }
        controller(PlaylistBrowseTestProvider(), savedPlaylists = saved()).second
            .execute(NaviampCoreCommand.Playlists.Refresh)

        // After a restart, Add to playlists creates a playlist before the list was ever shown.
        val failing = object : MediaProvider by PlaylistBrowseTestProvider() {
            override suspend fun playlists(limit: Int): List<Playlist> = error("timeout")
        }
        val (shellStore, restarted) = controller(failing, savedPlaylists = saved())
        restarted.publishCreated(Playlist("playlist-c", "Playlist C", 1))
        // The first refresh fails: the saved playlists stay beside the new one.
        restarted.refreshAfterConnection()
        assertEquals(listOf("playlist-a", "playlist-b", "playlist-c"), shellStore.state.value.shell.playlists.playlists.map { it.id })
        assertEquals(listOf("playlist-a", "playlist-c"), shellStore.state.value.shell.playlistChoices.map { it.id })
        assertFalse(shellStore.state.value.shell.playlists.refreshing)

        val (nextStore, next) = controller(failing, savedPlaylists = saved())
        next.refreshAfterConnection()
        assertEquals(listOf("playlist-a", "playlist-b", "playlist-c"), nextStore.state.value.shell.playlists.playlists.map { it.id })
    }

    @Test
    fun aSavedListThatCannotBeWrittenDoesNotHoldUpTheServerList() = runTest {
        val full = object : app.naviamp.domain.cache.ProviderResponseStore by SavedListStore() {
            override fun upsertResponse(
                cacheKey: String, providerId: String, resourceType: String, resourceId: String,
                payload: String, createdAtEpochMillis: Long, lastAccessedEpochMillis: Long,
            ): Unit = error("database or disk is full")
        }
        val saved = app.naviamp.domain.cache.SavedPlaylistList(app.naviamp.domain.cache.ProviderResponseCacheService(full) { 0L })
        val (store, controller) = controller(PlaylistBrowseTestProvider(), savedPlaylists = saved)
        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        assertEquals(listOf("playlist-a", "playlist-b"), store.state.value.shell.playlists.playlists.map { it.id })
        assertFalse(store.state.value.shell.playlists.refreshing)
        // Changes made in Naviamp still show when they cannot be saved for the next start.
        controller.publishCreated(Playlist("playlist-c", "Playlist C", 1))
        assertEquals(listOf("playlist-a", "playlist-c"), store.state.value.shell.playlistChoices.map { it.id })
    }

    @Test
    fun savedListIsPerAccountAndFollowsChangesMadeInNaviamp() = runTest {
        val saved = app.naviamp.domain.cache.SavedPlaylistList()
        val (_, first) = controller(PlaylistBrowseTestProvider(), savedPlaylists = saved)
        first.execute(NaviampCoreCommand.Playlists.Refresh)
        first.publishRenamed("playlist-a", "Renamed")
        first.publishCreated(Playlist("playlist-new", "New", 1))
        first.publishDeleted("playlist-b")

        val gate = CompletableDeferred<Unit>()
        val slow = object : MediaProvider by PlaylistBrowseTestProvider() {
            override suspend fun playlists(limit: Int): List<Playlist> { gate.await(); return emptyList() }
        }
        val (store, restarted) = controller(slow, savedPlaylists = saved)
        val refresh = launch { restarted.refreshAfterConnection() }
        runCurrent()
        assertEquals(listOf("Renamed", "New"), store.state.value.shell.playlistChoices.map { it.name })
        gate.complete(Unit)
        refresh.join()

        val otherAccount = object : MediaProvider by PlaylistBrowseTestProvider() {
            override val cacheNamespace = "other-account"
            override suspend fun playlists(limit: Int): List<Playlist> { awaitCancellationForever(); return emptyList() }
        }
        val (otherStore, other) = controller(otherAccount, savedPlaylists = saved)
        val otherRefresh = launch { other.refreshAfterConnection() }
        runCurrent()
        assertTrue(otherStore.state.value.shell.playlistChoices.isEmpty())
        otherRefresh.cancel()
    }

    @Test
    fun aSlowLibraryLookupDoesNotHoldUpThePlaylistList() = runTest {
        val gate = CompletableDeferred<Unit>()
        val provider = object : MediaProvider by PlaylistBrowseTestProvider() {
            override suspend fun libraries(): List<app.naviamp.domain.provider.MediaLibrary> { gate.await(); return emptyList() }
        }
        val (store, controller) = controller(provider)
        val refresh = launch { controller.execute(NaviampCoreCommand.Playlists.Refresh) }
        runCurrent()
        assertEquals(listOf("playlist-a"), store.state.value.shell.playlistChoices.map { it.id })
        gate.complete(Unit)
        refresh.join()
    }

    @Test
    fun aLaterFailedRefreshKeepsTheServerListInsteadOfTheDownloadedSubset() = runTest {
        var fail = false
        val provider = object : MediaProvider by PlaylistBrowseTestProvider() {
            override suspend fun playlists(limit: Int): List<Playlist> {
                if (fail) error("timeout")
                return PlaylistBrowseTestProvider().playlists(limit)
            }
        }
        val (store, controller) = controller(provider, offlinePlaylists = offlineSnapshotOf("playlist-a"))
        store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "source")) }
        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        fail = true
        controller.execute(NaviampCoreCommand.Playlists.Refresh)
        val shell = store.state.value.shell
        assertEquals(listOf("playlist-a", "playlist-b"), shell.playlists.playlists.map { it.id })
        assertEquals(listOf("playlist-a"), shell.playlistChoices.map { it.id })
        assertFalse(controller.isPresentedOffline("playlist-a"))
    }

    private fun offlineSnapshotOf(playlistId: String): NaviampCoreOfflinePlaylistSource {
        val snapshot = app.naviamp.domain.cache.OfflinePlaylistSnapshot("source", Playlist(playlistId, playlistId, 1), emptyList())
        val repository = object : app.naviamp.domain.cache.OfflinePlaylistRepository by app.naviamp.domain.cache.EmptyOfflinePlaylistRepository {
            override fun offlinePlaylistSummaries(sourceId: String) =
                listOf(app.naviamp.domain.cache.OfflinePlaylistSummary(sourceId, snapshot.playlist, emptyList()))
            override fun offlinePlaylist(sourceId: String, playlistId: String) = snapshot.takeIf { playlistId == it.playlist.id }
        }
        return NaviampCoreOfflinePlaylistSource(repository) { emptySet() }
    }

    private suspend fun awaitCancellationForever(): Nothing = kotlinx.coroutines.awaitCancellation()

    private class SavedListStore : app.naviamp.domain.cache.ProviderResponseStore {
        private val entries = mutableMapOf<String, app.naviamp.domain.cache.CachedProviderResponse>()
        override fun cachedResponse(cacheKey: String) = entries[cacheKey]
        override fun touchResponse(cacheKey: String, lastAccessedEpochMillis: Long) = Unit
        override fun upsertResponse(
            cacheKey: String, providerId: String, resourceType: String, resourceId: String,
            payload: String, createdAtEpochMillis: Long, lastAccessedEpochMillis: Long,
        ) { entries[cacheKey] = app.naviamp.domain.cache.CachedProviderResponse(payload, createdAtEpochMillis) }
        override fun deleteResponsesByProviderAndType(providerId: String, resourceType: String) = Unit
        override fun deleteResponseByProviderTypeAndId(providerId: String, resourceType: String, resourceId: String) = Unit
    }

    private fun controller(
        provider: MediaProvider?,
        mediaRegistry: NaviampCoreMediaRegistry = NaviampCoreMediaRegistry(),
        savedPlaylists: app.naviamp.domain.cache.SavedPlaylistList = app.naviamp.domain.cache.SavedPlaylistList(),
        offlinePlaylists: NaviampCoreOfflinePlaylistSource = NaviampCoreOfflinePlaylistSource(),
    ): Pair<NaviampCoreStateStore, NaviampCorePlaylistBrowseController> {
        val store = NaviampCoreStateStore()
        val navigation = NaviampCoreNavigationController(
            NaviampNavigationController(),
            store,
            NaviampCoreArtistNavigator { error("Not expected") },
        )
        return store to NaviampCorePlaylistBrowseController(
            stateStore = store,
            mediaRegistry = mediaRegistry,
            savedPlaylists = savedPlaylists,
            offlinePlaylists = offlinePlaylists,
            providerSource = NaviampCoreMediaProviderSource { provider },
            navigationController = navigation,
            supplementSource = NaviampCorePlaylistBrowseSupplementSource {
                NaviampCorePlaylistBrowseSupplement(
                    recentPlaylistIds = listOf("playlist-b"),
                    keepDownloadedPlaylistIds = setOf("playlist-a"),
                    genreCatalog = listOf("Dream Pop", "Jazz").map {
                        app.naviamp.domain.smartplaylist.SmartPlaylistGenreOption(it)
                    },
                )
            },
        )
    }
}

private class PlaylistBrowseTestProvider(
    private val firstDetailGate: CompletableDeferred<Unit>? = null,
    private val includeNavibeatMix: Boolean = false,
) : MediaProvider {
    override val id = ProviderId("playlists")
    override val displayName = "Playlists"
    override val capabilities = ProviderCapabilities(false, false, false, false, false)

    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<Album>()
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("Not used")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("Not used")
    override suspend fun artists(limit: Int) = emptyList<Artist>()
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun search(query: String, limit: Int) = MediaSearchResults()
    override suspend fun playlists(limit: Int) = listOf(
        Playlist("playlist-a", "Playlist A", 2),
        Playlist("playlist-b", "Playlist B", 1, isSmart = true),
    ) + listOfNotNull(
        Playlist(
            "navibeat-mix",
            "Custom Mix Name",
            30,
            comment = "Description\nMade by NaviBeat  ·  navibeat.app\nnb1:dailymix:dailymix-1:2026-08-08:fallback:30",
        ).takeIf { includeNavibeatMix },
    )

    override suspend fun playlistTracks(playlistId: String): List<Track> {
        if (playlistId == "playlist-a") firstDetailGate?.await()
        return if (playlistId == "playlist-a") {
            listOf(track("track-1", "Track 1"), track("track-2", "Track 2"))
        } else {
            listOf(track("track-b", "Track B"))
        }
    }

    override suspend fun streamUrl(request: StreamRequest) = "https://stream.example"
    override fun coverArtUrl(coverArtId: String) = "https://art.example/$coverArtId"

    private fun track(id: String, title: String) = Track(
        id = TrackId(id),
        title = title,
        artistName = "Artist",
        albumTitle = "Album",
        durationSeconds = 180,
        coverArtId = "cover",
        audioInfo = null,
        replayGain = null,
    )
}
