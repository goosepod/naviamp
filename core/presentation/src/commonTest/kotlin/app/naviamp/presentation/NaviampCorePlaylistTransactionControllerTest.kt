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
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.smartplaylist.SmartPlaylistCondition
import app.naviamp.domain.smartplaylist.SmartPlaylistDefinition
import app.naviamp.domain.smartplaylist.SmartPlaylistOperator
import app.naviamp.domain.smartplaylist.SmartPlaylistValue
import app.naviamp.domain.smartplaylist.duplicateDraft
import app.naviamp.ui.NaviampPlaylistChoiceUi
import app.naviamp.ui.NaviampPlaylistDetailActionRequest
import app.naviamp.ui.NaviampPlaylistDetailCommand
import app.naviamp.ui.NaviampPlaylistMediaCommand
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.SharedTrackRowUi
import app.naviamp.ui.playlistActionRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampCorePlaylistTransactionControllerTest {
    @Test fun updatingAnImportedSelfReferenceIsRejectedBeforeProviderMutation() = runTest {
        val fixture = fixture()
        fixture.browse.refreshAfterConnection()
        val definition = SmartPlaylistDefinition("Self", rules = listOf(
            SmartPlaylistCondition(SmartPlaylistOperator.InPlaylist, "id", SmartPlaylistValue.Text("smart")),
        ))
        assertFailsWith<IllegalArgumentException> {
            fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.Update(playlistItem("smart", "Smart", true), definition))
        }
        assertTrue(fixture.provider.smartUpdates.isEmpty())
    }
    @Test fun membershipReferencesIncludeSmartPlaylistsWithoutTrackEditingPermission() = runTest {
        val fixture = fixture()
        val result = fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.References)
            as NaviampCoreCommandResult.SmartPlaylistReferencesLoaded
        assertEquals(setOf("playlist-a", "playlist-b", "smart"), result.references.map { it.id }.toSet())
        assertTrue(result.references.single { it.id == "smart" }.isSmart)
        assertEquals(1, fixture.persistedSessions())
        assertEquals("Music Library", fixture.store.state.value.shell.playlists.availableLibraries.single().name)
        assertEquals("Music Library", fixture.store.state.value.shell.playlistDetail.availableLibraries.single().name)
    }

    @Test fun referenceLookupFailureIsRecoverableAndDoesNotMutatePlaylists() = runTest {
        val fixture = fixture()
        fixture.provider.playlistListFailure = IllegalStateException("lookup failed")
        assertFailsWith<IllegalStateException> { fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.References) }
        fixture.provider.playlistListFailure = null
        val result = fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.References)
            as NaviampCoreCommandResult.SmartPlaylistReferencesLoaded
        assertEquals(3, result.references.size)
        assertEquals(2, fixture.persistedSessions())
        assertTrue(fixture.provider.smartUpdates.isEmpty())
    }

    @Test fun referencesFromASwitchedSourceAreDiscarded() = runTest {
        val fixture = fixture()
        fixture.provider.beforePlaylistList = { fixture.switchSource(null) }
        assertFailsWith<kotlinx.coroutines.CancellationException> {
            fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.References)
        }
    }
    @Test
    fun playbackQueueAndDownloadReceiveResolvedDomainTransactions() = runTest {
        val fixture = fixture()
        val item = playlistItem("playlist-a", "Playlist A")

        fixture.controller.execute(detail(item, NaviampPlaylistDetailCommand.Play(shuffle = true)))
        fixture.controller.execute(detail(item, NaviampPlaylistDetailCommand.AddToQueue))
        fixture.controller.execute(detail(item, NaviampPlaylistDetailCommand.Download("lossless")))

        assertEquals(listOf("playlist-a:true"), fixture.effects.plays)
        assertEquals(listOf("track-1", "track-2", "track-2"), fixture.effects.lastTracks.map { it.id.value })
        assertEquals(listOf("playlist-a"), fixture.effects.queued)
        assertEquals(listOf("playlist-a:lossless"), fixture.effects.downloads)
        assertEquals(listOf("playlist-a"), fixture.store.state.value.shell.playlists.recentPlaylistIds)
        assertTrue(fixture.store.state.value.shell.shellChrome.nowPlayingOpen)
        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.DownloadStarted, fixture.store.state.value.shell.playlistDetail.status)
    }

    @Test
    fun providerMutationsAreResolvedAndPublishedByCore() = runTest {
        val fixture = fixture()
        fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
        val item = playlistItem("playlist-a", "Playlist A")

        fixture.controller.execute(
            detail(
                item,
                NaviampPlaylistDetailCommand.AddToPlaylist(NaviampPlaylistChoiceUi("playlist-b", "Playlist B")),
            ),
        )
        fixture.controller.execute(detail(item, NaviampPlaylistDetailCommand.CreatePlaylistAndAdd("Created")))
        fixture.controller.execute(detail(item, NaviampPlaylistDetailCommand.Copy("Copy", deduplicate = true)))
        fixture.controller.execute(
            NaviampCoreCommand.Playlists.UpdateTracks(
                item,
                listOf(trackRow("track-2"), trackRow("track-1")),
            ),
        )

        assertEquals(listOf("track-1", "track-2", "track-2"), fixture.provider.addedTrackIds.map(TrackId::value))
        assertEquals(listOf("track-1", "track-2"), fixture.provider.created.last().second.map(TrackId::value))
        assertEquals(listOf("track-2", "track-1"), fixture.provider.replacementTrackIds.map(TrackId::value))
        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.Updated, fixture.store.state.value.shell.playlists.status)
        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.Updated, fixture.store.state.value.shell.playlistDetail.status)
    }

    @Test
    fun playlistReplacementFailureIsPublishedAndPropagated() = runTest {
        val fixture = fixture()
        fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
        fixture.provider.replacementFailure = IllegalStateException("Bandcamp update failed.")

        val failure = assertFailsWith<IllegalStateException> {
            fixture.controller.execute(
                NaviampCoreCommand.Playlists.UpdateTracks(
                    playlistItem("playlist-a", "Playlist A"),
                    listOf(trackRow("track-2"), trackRow("track-1")),
                ),
            )
        }

        assertEquals("Bandcamp update failed.", failure.message)
        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.UpdateFailed("Bandcamp update failed."), fixture.store.state.value.shell.playlistDetail.status)
    }

    @Test
    fun delayedReplacementCannotPublishIntoAnotherConnection() = runTest {
        for (fails in listOf(false, true)) {
            val fixture = fixture()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            fixture.provider.beforeReplacement = {
                entered.complete(Unit)
                release.await()
                if (fails) error("Old connection failed")
            }
            val job = launch {
                runCatching { fixture.controller.execute(NaviampCoreCommand.Playlists.UpdateTracks(
                    playlistItem("playlist-a", "Playlist A"), listOf(trackRow("track-2")),
                )) }
            }
            entered.await()
            fixture.switchSource(TransactionTestProvider("other"))
            fixture.browse.resetForSourceChange()
            val expected = fixture.store.state.value.shell
            release.complete(Unit)
            job.join()
            assertEquals(expected.playlists, fixture.store.state.value.shell.playlists)
            assertEquals(expected.playlistDetail, fixture.store.state.value.shell.playlistDetail)
        }
    }

    @Test
    fun sourceSwitchDuringReadPreventsWriteIncludingAwayAndBack() = runTest {
        val fixture = fixture()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.provider.beforeRead = { entered.complete(Unit); release.await() }
        val job = launch {
            runCatching { fixture.controller.execute(NaviampCoreCommand.Playlists.UpdateTracks(
                playlistItem("playlist-a", "Playlist A"), listOf(trackRow("track-2")),
            )) }
        }
        entered.await()
        fixture.switchSource(TransactionTestProvider("other"))
        fixture.browse.resetForSourceChange()
        fixture.switchSource(fixture.provider)
        fixture.browse.resetForSourceChange()
        release.complete(Unit)
        job.join()
        assertTrue(fixture.provider.replacementTrackIds.isEmpty())
        assertNull(fixture.store.state.value.shell.playlistDetail.status)
    }

    @Test
    fun retryAfterLostSaveResponseReadsServerStateAndPreservesOccurrences() = runTest {
        val fixture = fixture()
        val requested = listOf("track-2", "track-1", "track-2")
        val command = NaviampCoreCommand.Playlists.UpdateTracks(
            playlistItem("playlist-a", "Playlist A"), requested.map(::trackRow),
        )
        fixture.provider.afterReplacement = { error("Response lost") }
        assertFailsWith<IllegalStateException> { fixture.controller.execute(command) }
        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.UpdateFailed("Response lost"), fixture.store.state.value.shell.playlistDetail.status)
        fixture.provider.afterReplacement = {}
        fixture.controller.execute(command)
        assertEquals(requested, fixture.provider.lastReplacementBaseline.map(TrackId::value))
        assertEquals(requested, fixture.provider.playlistTracks("playlist-a").map { it.id.value })
    }

    @Test
    fun smartPlaylistRejectsItemMutationEvenIfProviderMarksItEditable() = runTest {
        val fixture = fixture()
        fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
        assertFailsWith<UnsupportedOperationException> {
            fixture.controller.execute(NaviampCoreCommand.Playlists.UpdateTracks(
                playlistItem("smart", "Smart", smart = true), emptyList(),
            ))
        }
        assertTrue(fixture.provider.replacementTrackIds.isEmpty())
    }

    @Test
    fun successfulItemEditsReconcileDisplayedAndPlaybackOrder() = runTest {
        val fixture = fixture()
        fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
        val item = playlistItem("playlist-a", "Playlist A")
        fixture.browse.execute(NaviampCoreCommand.Media.ItemAction(item.playlistActionRequest(NaviampPlaylistMediaCommand.Select)))
        val requested = listOf("track-2", "track-1", "track-2")
        fixture.controller.execute(NaviampCoreCommand.Playlists.UpdateTracks(
            item, requested.map(::trackRow), expectedTrackIds = listOf("track-1", "track-2", "track-2"),
        ))
        assertEquals(requested, fixture.store.state.value.shell.playlistDetail.detail?.tracks?.map { it.id })
    }

    /** The queue has its own copies, so they must start with the hearts that the page shows. */
    @Test
    fun playingAPlaylistPassesTheHeartsOfItsPage() = runTest {
        val hearts = FakeSavedLibrary().apply { unsentHearts = setOf("track-1") }
        hearts.setFavorite("source", FavoriteKind.Track, "track-1", "2026-12-31T00:00:00Z")
        val fixture = fixture(hearts = hearts)
        val item = playlistItem("playlist-a", "Playlist A")
        for (command in listOf(NaviampPlaylistDetailCommand.Play(shuffle = false), NaviampPlaylistDetailCommand.AddToQueue)) {
            fixture.controller.execute(detail(item, command))
            assertEquals(listOf("2026-12-31T00:00:00Z", null, null), fixture.effects.lastTracks.map { it.favoritedAtIso8601 }, "$command")
            fixture.effects.lastTracks = emptyList()
        }
    }

    @Test
    fun aHeartChangedWhileItsPlaylistIsSavedStays() = runTest {
        val fixture = fixture(hearts = FakeSavedLibrary())
        fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
        val item = playlistItem("playlist-a", "Playlist A")
        fixture.browse.execute(NaviampCoreCommand.Media.ItemAction(item.playlistActionRequest(NaviampPlaylistMediaCommand.Select)))
        fixture.provider.afterReplacement = {
            fixture.registry.updateHearts(FavoriteChanges(mapOf(FavoriteKind.Track to mapOf("track-1" to "2026-12-31T00:00:00Z"))))
        }

        fixture.controller.execute(NaviampCoreCommand.Playlists.UpdateTracks(item, listOf("track-2", "track-1").map(::trackRow)))

        assertEquals(listOf(false, true), fixture.store.state.value.shell.playlistDetail.detail?.tracks?.map { it.favoriteActive })
    }

    @Test
    fun checkedSaveRejectsStaleServerOrderWithoutWriting() = runTest {
        val fixture = fixture()
        assertFailsWith<IllegalStateException> {
            fixture.controller.execute(NaviampCoreCommand.Playlists.UpdateTracks(
                playlistItem("playlist-a", "Playlist A"), listOf(trackRow("track-2")),
                expectedTrackIds = listOf("track-2", "track-1", "track-2"),
            ))
        }
        assertTrue(fixture.provider.replacementTrackIds.isEmpty())
        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.UpdateFailed("test: reload playlist"), fixture.store.state.value.shell.playlistDetail.status)
    }

    @Test
    fun checkedSavePreservesDuplicateOccurrencesAndAllowsLostResponseRetry() = runTest {
        val fixture = fixture()
        val command = NaviampCoreCommand.Playlists.UpdateTracks(
            playlistItem("playlist-a", "Playlist A"), listOf(trackRow("track-1"), trackRow("track-2")),
            expectedTrackIds = listOf("track-1", "track-2", "track-2"),
        )
        fixture.provider.afterReplacement = { error("Response lost") }
        assertFailsWith<IllegalStateException> { fixture.controller.execute(command) }
        fixture.provider.afterReplacement = {}
        fixture.controller.execute(command)
        assertEquals(listOf("track-1", "track-2"), fixture.provider.playlistTracks("playlist-a").map { it.id.value })
    }

    @Test
    fun renameAndDeleteKeepCoreSelectionConsistent() = runTest {
        val fixture = fixture()
        fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
        val item = playlistItem("playlist-a", "Playlist A")
        fixture.browse.execute(
            NaviampCoreCommand.Media.ItemAction(item.playlistActionRequest(NaviampPlaylistMediaCommand.Select)),
        )

        fixture.controller.execute(detail(item, NaviampPlaylistDetailCommand.Rename("Renamed")))
        assertEquals("Renamed", fixture.store.state.value.shell.playlistDetail.selectedPlaylist?.title)
        fixture.controller.execute(
            detail(playlistItem("playlist-a", "Renamed"), NaviampPlaylistDetailCommand.Delete),
        )

        assertEquals(listOf("playlist-a"), fixture.provider.deleted)
        assertNull(fixture.store.state.value.shell.playlistDetail.selectedPlaylist)
        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.Deleted, fixture.store.state.value.shell.playlists.status)
    }

    @Test
    fun smartPlaylistAuthenticationAndDefinitionsFlowThroughOneCoreController() = runTest {
        val fixture = fixture()
        fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
        val definition = smartDefinition("Smart Mix")
        val item = playlistItem("smart", "Smart", smart = true)

        fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.Save(definition, "secret"))
        fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.Update(item, definition, "secret-2"))
        val result = fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.Load(item, "secret-3"))

        assertEquals(listOf("secret", "secret-2", "secret-3"), fixture.smartPasswords)
        assertEquals(3, fixture.persistedSessions())
        assertEquals(listOf("Smart Mix"), fixture.provider.smartCreates)
        assertEquals(listOf("smart:Smart Mix"), fixture.provider.smartUpdates)
        assertEquals(NaviampCoreCommandResult.SmartPlaylistLoaded(definition), result)
        assertNull(fixture.store.state.value.shell.playlists.status)
    }

    @Test
    fun unsupportedInspectionDoesNotWriteOrRemoveListeningAndManagement() = runTest {
        val fixture = fixture()
        val item = playlistItem("smart", "Smart", smart = true)
        val editing = app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult.ReadOnly("{nested rules}")
        fixture.provider.inspection = editing
        val result = fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.Inspect(item, "secret"))
        assertEquals(NaviampCoreCommandResult.SmartPlaylistInspected(editing), result)
        assertEquals(1, fixture.persistedSessions())
        assertTrue(fixture.provider.smartUpdates.isEmpty())
        assertTrue(fixture.provider.smartCreates.isEmpty())
        fixture.controller.execute(detail(item, NaviampPlaylistDetailCommand.Play(false)))
        assertEquals(listOf("smart:false"), fixture.effects.plays)
        fixture.controller.execute(detail(item, NaviampPlaylistDetailCommand.Delete))
        assertEquals(listOf("smart"), fixture.provider.deleted)
    }

    @Test
    fun duplicatingAnInspectedSmartPlaylistCreatesANewPlaylistAndNeverUpdatesTheSource() = runTest {
        val fixture = fixture()
        val source = playlistItem("smart", "Smart", smart = true)
        val definition = smartDefinition("Smart Mix")
        fixture.provider.inspection = app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult.Editable(definition, "{}")

        val inspected = fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.Inspect(source))
            as NaviampCoreCommandResult.SmartPlaylistInspected
        val editable = inspected.editing as app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult.Editable
        val duplicate = editable.definition.duplicateDraft("Smart Mix copy").toDefinition()
        fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.Save(duplicate))

        assertEquals(listOf("Smart Mix copy"), fixture.provider.smartCreates)
        assertTrue(fixture.provider.smartUpdates.isEmpty())
        assertEquals(definition.rules, duplicate.rules)
        assertTrue(fixture.store.state.value.shell.playlists.playlists.any { it.id == "smart-created" && it.isSmartPlaylist })
    }

    @Test
    fun newlyCreatedSmartPlaylistKeepsManagementActionsWhileServerListCatchesUp() = runTest {
        val fixture = fixture()
        fixture.provider.staleSmartCreationList = true

        fixture.controller.execute(NaviampCoreCommand.SmartPlaylist.Save(smartDefinition("Smart Mix"), null))

        val created = fixture.store.state.value.shell.playlists.playlists.single { it.id == "smart-created" }
        assertTrue(created.isSmartPlaylist)
        assertTrue(created.canManagePlaylist)
        assertFalse(created.canEditPlaylist)
        assertEquals(12, created.trackCount)
        assertFalse(fixture.store.state.value.shell.playlistChoices.any { it.id == created.id })
        assertEquals(app.naviamp.ui.NaviampPlaylistStatus.SmartSaved("Smart Mix"), fixture.store.state.value.shell.playlists.status)
    }

    @Test
    fun disconnectedTransactionsProduceSharedFailureStateWithoutCallingEffects() = runTest {
        val fixture = fixture(provider = null)

        fixture.controller.execute(
            detail(playlistItem("playlist-a", "Playlist A"), NaviampPlaylistDetailCommand.Play(false)),
        )

        assertTrue(fixture.effects.plays.isEmpty())
        assertEquals(
            app.naviamp.ui.NaviampPlaylistStatus.ConnectionRequired,
            fixture.store.state.value.shell.playlistDetail.status,
        )
    }

    @Test
    fun aRenameOrDeleteFinishingAfterAnAccountSwitchLeavesTheNewAccountAlone() = runTest {
        for (command in listOf(NaviampPlaylistDetailCommand.Rename("Renamed"), NaviampPlaylistDetailCommand.Delete)) {
            val saved = app.naviamp.domain.cache.SavedPlaylistList()
            val fixture = fixture(saved = saved)
            fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
            val gate = CompletableDeferred<Unit>()
            fixture.provider.beforeMutation = { gate.await() }
            val mutation = launch { fixture.controller.execute(detail(playlistItem("playlist-a", "Playlist A"), command)) }
            runCurrent()

            // Account B shares the playlist id.
            val other = TransactionTestProvider(cacheNamespace = "other")
            fixture.switchSource(other)
            fixture.browse.refreshAfterConnection()
            // B's list then becomes unreachable, so the follow-up refresh cannot hide a wrong write.
            other.playlistListFailure = IllegalStateException("timeout")
            gate.complete(Unit)
            mutation.join()

            val shell = fixture.store.state.value.shell
            assertEquals("Playlist A", shell.playlistChoices.single { it.id == "playlist-a" }.name)
            assertEquals("Playlist A", shell.playlists.playlists.single { it.id == "playlist-a" }.title)
            assertEquals("Playlist A", saved.saved(other)!!.single { it.id == "playlist-a" }.name)
            // Account A's own saved list still records its confirmed change.
            val savedA = saved.saved(fixture.provider)!!
            if (command is NaviampPlaylistDetailCommand.Rename) assertEquals("Renamed", savedA.single { it.id == "playlist-a" }.name)
            else assertFalse(savedA.any { it.id == "playlist-a" })
        }
    }

    @Test
    fun aRefreshFinishingAfterAnAccountSwitchLeavesTheNewSelectionAlone() = runTest {
        for (command in listOf(NaviampPlaylistDetailCommand.Rename("A renamed"), NaviampPlaylistDetailCommand.Delete)) {
            val fixture = fixture()
            fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
            val gate = CompletableDeferred<Unit>()
            fixture.provider.beforePlaylistList = { gate.await() }
            val mutation = launch { fixture.controller.execute(detail(playlistItem("playlist-a", "Playlist A"), command)) }
            runCurrent()

            // A's mutation succeeded and its follow-up refresh is pending when B opens the same id.
            fixture.switchSource(TransactionTestProvider(cacheNamespace = "other"))
            fixture.browse.resetForSourceChange()
            val selected = playlistItem("playlist-a", "B selected")
            fixture.store.updateShell { it.copy(playlistDetail = it.playlistDetail.copy(selectedPlaylist = selected)) }
            gate.complete(Unit)
            mutation.join()

            val detail = fixture.store.state.value.shell.playlistDetail
            assertEquals("B selected", detail.selectedPlaylist?.title)
            assertNull(detail.status)
        }
    }

    @Test
    fun renamesAndDeletionsReachAddToPlaylistsWhenItsListCannotLoad() = runTest {
        val responses = MemoryResponseStore()
        fun memberships() = app.naviamp.domain.cache.PlaylistMembershipIndex(
            app.naviamp.domain.cache.ProviderResponseCacheService(responses) { 0L })
        val shared = memberships()
        val fixture = fixture(memberships = shared)
        fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
        fixture.provider.createPlaylist("Second", emptyList())
        fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
        val song = Track(id = TrackId("track-1"), title = "Song", artistName = "Artist", albumTitle = "Album", durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null)
        fun editor(index: app.naviamp.domain.cache.PlaylistMembershipIndex): () -> app.naviamp.ui.NaviampTrackPlaylistMembershipUi? {
            var state: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
            val coordinator = NaviampCorePlaylistMembershipCoordinator({ fixture.provider }, { state }, { state = it }, savedMemberships = index)
            return { state }.also { kotlinx.coroutines.runBlocking { coordinator.open(song) } }
        }
        editor(shared)

        fixture.controller.execute(detail(playlistItem("playlist-a", "Playlist A"), NaviampPlaylistDetailCommand.Delete))
        fixture.controller.execute(detail(playlistItem("created-1", "Second"), NaviampPlaylistDetailCommand.Rename("Renamed")))
        fixture.provider.playlistListFailure = IllegalStateException("timeout")

        for (index in listOf(shared, memberships())) { // Reopened, and after a restart.
            val rows = editor(index)()!!.rows
            assertFalse(rows.any { it.playlist.id == "playlist-a" })
            assertEquals("Renamed", rows.single { it.playlist.id == "created-1" }.playlist.name)
        }
    }

    @Test
    fun addingAPlaylistsSongsToAnotherUpdatesAddToPlaylistsForThatSong() = runTest {
        for (readBackFails in listOf(false, true)) {
            val responses = MemoryResponseStore()
            fun memberships() = app.naviamp.domain.cache.PlaylistMembershipIndex(
                app.naviamp.domain.cache.ProviderResponseCacheService(responses) { 0L })
            val shared = memberships()
            val fixture = fixture(memberships = shared)
            fixture.provider.createPlaylist("Second", emptyList())
            fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
            val song = Track(id = TrackId("track-1"), title = "Song", artistName = "Artist", albumTitle = "Album",
                durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null)
            fun reopen(index: app.naviamp.domain.cache.PlaylistMembershipIndex): app.naviamp.ui.NaviampPlaylistMembershipRowUi {
                var state: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
                kotlinx.coroutines.runBlocking {
                    NaviampCorePlaylistMembershipCoordinator({ fixture.provider }, { state }, { state = it },
                        savedMemberships = index).open(song)
                }
                return state!!.rows.single { it.playlist.id == "created-1" }
            }
            assertFalse(reopen(shared).selected)

            if (readBackFails) fixture.provider.failingReads += "created-1"
            fixture.controller.execute(detail(playlistItem("playlist-a", "Playlist A"),
                NaviampPlaylistDetailCommand.AddToPlaylist(app.naviamp.ui.NaviampPlaylistChoiceUi("created-1", "Second"))))
            assertTrue(fixture.provider.createdContents.getValue("created-1").any { it.id == song.id })
            fixture.provider.playlistListFailure = IllegalStateException("timeout")

            for (index in listOf(shared, memberships())) { // Reopened, and after a restart.
                val row = reopen(index)
                if (readBackFails) {
                    // Unknown and retryable rather than a stale unchecked box.
                    assertTrue(row.failed)
                } else {
                    assertTrue(row.selected)
                    assertFalse(row.failed)
                }
            }
        }
    }

    @Test
    fun anAccountSwitchDuringTheDestinationReadLeavesTheOriginalAccountUnknownNotStale() = runTest {
        val responses = MemoryResponseStore()
        fun memberships() = app.naviamp.domain.cache.PlaylistMembershipIndex(
            app.naviamp.domain.cache.ProviderResponseCacheService(responses) { 0L })
        val shared = memberships()
        val fixture = fixture(memberships = shared)
        fixture.provider.createPlaylist("Second", emptyList())
        fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
        val song = Track(id = TrackId("track-1"), title = "Song", artistName = "Artist", albumTitle = "Album",
            durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null)
        fun reopen(index: app.naviamp.domain.cache.PlaylistMembershipIndex): app.naviamp.ui.NaviampPlaylistMembershipRowUi {
            var state: app.naviamp.ui.NaviampTrackPlaylistMembershipUi? = null
            kotlinx.coroutines.runBlocking {
                NaviampCorePlaylistMembershipCoordinator({ fixture.provider }, { state }, { state = it },
                    savedMemberships = index).open(song)
            }
            return state!!.rows.single { it.playlist.id == "created-1" }
        }
        assertFalse(reopen(shared).selected)

        val gate = CompletableDeferred<Unit>().also { fixture.provider.readGates["created-1"] = it }
        val adding = launch {
            fixture.controller.execute(detail(playlistItem("playlist-a", "Playlist A"),
                NaviampPlaylistDetailCommand.AddToPlaylist(app.naviamp.ui.NaviampPlaylistChoiceUi("created-1", "Second"))))
        }
        runCurrent()
        fixture.switchSource(TransactionTestProvider(cacheNamespace = "other"))
        fixture.browse.resetForSourceChange()
        gate.complete(Unit)
        adding.join()
        fixture.provider.readGates.clear()
        fixture.switchSource(fixture.provider)
        fixture.provider.playlistListFailure = IllegalStateException("timeout")

        for (index in listOf(shared, memberships())) { // Back on A, and after a restart.
            val row = reopen(index)
            assertTrue(row.failed || row.selected, "The confirmed add must not show as a plain unchecked box")
        }
    }

    @Test
    fun playlistsCreatedFromADetailReachThePickerWithoutWaitingForARefresh() = runTest {
        for (command in listOf(
            NaviampPlaylistDetailCommand.CreatePlaylistAndAdd("New"),
            NaviampPlaylistDetailCommand.Copy("New", deduplicate = false),
        )) {
            val saved = app.naviamp.domain.cache.SavedPlaylistList()
            val fixture = fixture(saved = saved)
            fixture.browse.execute(NaviampCoreCommand.Playlists.Refresh)
            val gate = CompletableDeferred<Unit>()
            fixture.provider.beforePlaylistList = { gate.await() }
            val creating = launch { fixture.controller.execute(detail(playlistItem("playlist-a", "Playlist A"), command)) }
            runCurrent()
            assertTrue(fixture.store.state.value.shell.playlistChoices.any { it.name == "New" })
            assertTrue(saved.saved(fixture.provider)!!.any { it.name == "New" })
            gate.complete(Unit)
            creating.join()
        }
    }

    private fun fixture(
        provider: TransactionTestProvider? = TransactionTestProvider(),
        saved: app.naviamp.domain.cache.SavedPlaylistList = app.naviamp.domain.cache.SavedPlaylistList(),
        memberships: app.naviamp.domain.cache.PlaylistMembershipIndex = app.naviamp.domain.cache.PlaylistMembershipIndex(),
        hearts: FakeSavedLibrary? = null,
    ): TransactionFixture {
        val store = NaviampCoreStateStore()
        val registry = NaviampCoreMediaRegistry()
        val navigation = NaviampCoreNavigationController(
            NaviampNavigationController(),
            store,
            NaviampCoreArtistNavigator { error("Not expected") },
        )
        var active: MediaProvider? = provider
        val source = NaviampCoreMediaProviderSource { active }
        val browse = NaviampCorePlaylistBrowseController(store, source, navigation, savedPlaylists = saved, savedMemberships = memberships,
            mediaRegistry = registry, pageHearts = NaviampCorePageHearts(registry, hearts, source, { "source" }))
        val effects = TransactionTestEffects()
        val passwords = mutableListOf<String?>()
        var persistedSessions = 0
        val sessionPort = object : NaviampCoreProviderSessionPort {
            override suspend fun connect(
                request: NaviampCoreConnectionRequest,
                plan: app.naviamp.app.NaviampConnectionAttemptPlan,
            ): NaviampCoreConnectedSession = error("Not expected")

            override suspend fun editableConnection(id: String) = error("Not expected")
            override suspend fun deleteConnection(id: String) = NaviampCoreConnectionInventory()
            override suspend fun smartPlaylistProvider(password: String?): MediaProvider? {
                passwords += password
                return provider
            }
            override suspend fun refreshActiveSession() = false

            override suspend fun persistActiveSession() {
                persistedSessions += 1
            }

            override suspend fun clearActiveSession() = Unit
        }
        val controller = NaviampCorePlaylistTransactionController(
            stateStore = store,
            providerSource = source,
            browseController = browse,
            playback = effects,
            queue = effects,
            downloads = effects,
            sessionPort = sessionPort,
            openNowPlaying = navigation::openNowPlaying,
            staleDraftMessage = { "test: reload playlist" },
            selfReferenceMessage = { "test: self reference" },
        )
        return TransactionFixture(
            store,
            registry,
            provider ?: TransactionTestProvider(),
            browse,
            controller,
            effects,
            passwords,
            persistedSessions = { persistedSessions },
            switchSource = { active = it },
        )
    }

    private fun detail(item: SharedMediaItemUi, command: NaviampPlaylistDetailCommand) =
        NaviampCoreCommand.Playlists.Detail(NaviampPlaylistDetailActionRequest(item, command))

    private fun playlistItem(id: String, title: String, smart: Boolean = false) =
        SharedMediaItemUi(id, title, "", isSmartPlaylist = smart)

    private fun trackRow(id: String) = SharedTrackRowUi(id = id, title = id, subtitle = "")

    private fun smartDefinition(name: String) = SmartPlaylistDefinition(
        name = name,
        rules = listOf(
            SmartPlaylistCondition(
                operator = SmartPlaylistOperator.Contains,
                field = "genre",
                value = SmartPlaylistValue.Text("ambient"),
            ),
        ),
    )
}

private data class TransactionFixture(
    val store: NaviampCoreStateStore,
    val registry: NaviampCoreMediaRegistry,
    val provider: TransactionTestProvider,
    val browse: NaviampCorePlaylistBrowseController,
    val controller: NaviampCorePlaylistTransactionController,
    val effects: TransactionTestEffects,
    val smartPasswords: List<String?>,
    val persistedSessions: () -> Int,
    val switchSource: (MediaProvider?) -> Unit,
)

private class TransactionTestEffects :
    NaviampCorePlaylistPlaybackPort,
    NaviampCorePlaylistQueuePort,
    NaviampCorePlaylistDownloadPort {
    val plays = mutableListOf<String>()
    val queued = mutableListOf<String>()
    val downloads = mutableListOf<String>()
    var lastTracks = emptyList<Track>()

    override suspend fun play(playlist: Playlist, tracks: List<Track>, shuffle: Boolean) {
        plays += "${playlist.id}:$shuffle"
        lastTracks = tracks
    }

    override suspend fun addToQueue(playlist: Playlist, tracks: List<Track>) {
        queued += playlist.id
        lastTracks = tracks
    }

    override suspend fun download(playlist: Playlist, tracks: List<Track>, option: String?, onFinished: suspend (NaviampCoreDownloadOutcome) -> Unit) {
        downloads += "${playlist.id}:$option"
        lastTracks = tracks
    }
}

private class TransactionTestProvider(override val cacheNamespace: String = "original") : MediaProvider {
    override suspend fun libraries() = listOf(app.naviamp.domain.provider.MediaLibrary("1", "Music Library"))
    override val id = ProviderId("transactions")
    override val displayName = "Transactions"
    override val capabilities = ProviderCapabilities(
        false,
        false,
        false,
        false,
        false,
        supportsSmartPlaylists = true,
        supportsTrackFavorites = true,
    )
    private val smartDefinition = SmartPlaylistDefinition(
        name = "Smart Mix",
        rules = listOf(
            SmartPlaylistCondition(
                SmartPlaylistOperator.Contains,
                "genre",
                SmartPlaylistValue.Text("ambient"),
            ),
        ),
    )
    private val playlistItems = mutableListOf(
        Playlist("playlist-a", "Playlist A", 3),
        Playlist("playlist-b", "Playlist B", 0),
        Playlist("smart", "Smart", 1, isSmart = true),
    )
    val addedTrackIds = mutableListOf<TrackId>()
    val created = mutableListOf<Pair<String, List<TrackId>>>()
    var replacementTrackIds = emptyList<TrackId>()
    var replacementFailure: Throwable? = null
    var beforeRead: suspend () -> Unit = {}
    var beforeReplacement: suspend () -> Unit = {}
    var afterReplacement: suspend () -> Unit = {}
    var lastReplacementBaseline = emptyList<TrackId>()
    var storedTracks: List<Track>? = null
    val deleted = mutableListOf<String>()
    val smartCreates = mutableListOf<String>()
    val smartUpdates = mutableListOf<String>()
    var staleSmartCreationList = false
    var playlistListFailure: Throwable? = null
    var beforePlaylistList: suspend () -> Unit = {}

    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<Album>()
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("Not used")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("Not used")
    override suspend fun artists(limit: Int) = emptyList<Artist>()
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun search(query: String, limit: Int) = MediaSearchResults()
    override suspend fun playlists(limit: Int): List<Playlist> {
        beforePlaylistList()
        playlistListFailure?.let { throw it }
        return playlistItems.map { playlist ->
        if (staleSmartCreationList && playlist.id == "smart-created") {
            playlist.copy(trackCount = 12, isSmart = false, canEdit = false, canManage = false)
        } else playlist
        }
    }
    override suspend fun playlistTracks(playlistId: String): List<Track> {
        beforeRead()
        readGates[playlistId]?.await()
        if (playlistId in failingReads) error("timeout")
        createdContents[playlistId]?.let { return it.toList() }
        return when (playlistId) {
        "playlist-a" -> storedTracks ?: listOf(track("track-1"), track("track-2"), track("track-2"))
        "smart" -> listOf(track("smart-track"))
        else -> emptyList()
        }
    }

    /** Songs of playlists created in a test; other playlists keep their fixed contents. */
    val createdContents = mutableMapOf<String, MutableList<Track>>()
    val failingReads = mutableSetOf<String>()
    val readGates = mutableMapOf<String, CompletableDeferred<Unit>>()

    override suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) {
        addedTrackIds += trackIds
        createdContents[playlistId]?.addAll(trackIds.map { track(it.value) })
    }

    override suspend fun createPlaylist(name: String, trackIds: List<TrackId>): Playlist {
        created += name to trackIds
        createdContents["created-${created.size}"] = trackIds.map { track(it.value) }.toMutableList()
        return Playlist("created-${created.size}", name, trackIds.size).also(playlistItems::add)
    }

    override suspend fun replacePlaylistTracks(
        playlistId: String,
        currentTrackIds: List<TrackId>,
        trackIds: List<TrackId>,
    ) {
        beforeReplacement()
        replacementFailure?.let { throw it }
        lastReplacementBaseline = currentTrackIds
        replacementTrackIds = trackIds
        storedTracks = trackIds.map { track(it.value) }
        afterReplacement()
    }

    var beforeMutation: suspend () -> Unit = {}

    override suspend fun renamePlaylist(playlistId: String, name: String) {
        beforeMutation()
        val index = playlistItems.indexOfFirst { it.id == playlistId }
        playlistItems[index] = playlistItems[index].copy(name = name)
    }

    override suspend fun deletePlaylist(playlistId: String) {
        beforeMutation()
        deleted += playlistId
        playlistItems.removeAll { it.id == playlistId }
    }

    override suspend fun createSmartPlaylist(definition: SmartPlaylistDefinition): Playlist {
        smartCreates += definition.name
        return Playlist("smart-created", definition.name, 0, isSmart = true, canEdit = false, canManage = true)
            .also(playlistItems::add)
    }

    override suspend fun updateSmartPlaylist(playlistId: String, definition: SmartPlaylistDefinition) {
        smartUpdates += "$playlistId:${definition.name}"
    }

    var inspection: app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult? = null
    override suspend fun inspectSmartPlaylist(playlistId: String) = inspection ?: super.inspectSmartPlaylist(playlistId)
    override suspend fun smartPlaylistDefinition(playlistId: String) = smartDefinition
    override suspend fun streamUrl(request: StreamRequest) = "https://stream.example"
    override fun coverArtUrl(coverArtId: String) = "https://art.example/$coverArtId"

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
}
