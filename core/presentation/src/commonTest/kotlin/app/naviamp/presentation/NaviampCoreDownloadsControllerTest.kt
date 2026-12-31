package app.naviamp.presentation

import app.naviamp.app.NaviampKeepDownloadedReconciliationApplication
import app.naviamp.app.NaviampKeepDownloadedToggleResult
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Playlist
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.AudioCodec
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.DownloadJobUpdate
import app.naviamp.domain.cache.PersistedDownloadJob
import app.naviamp.domain.cache.createDownloadJob
import app.naviamp.domain.cache.KeepDownloadedCollectionKind
import app.naviamp.domain.cache.ArtistAlbumScope
import app.naviamp.domain.cache.KeepDownloadedCollectionPolicy
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.toMediaPage
import app.naviamp.ui.NaviampCollectionDownloadPreviewError
import app.naviamp.ui.NaviampDownloadsStatus
import app.naviamp.ui.DownloadedTrackAction
import app.naviamp.ui.DownloadedTrackActionRequest
import app.naviamp.ui.NaviampConnectionSettingsUi
import app.naviamp.ui.NaviampPlaylistChoiceUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreDownloadsControllerTest {
    @Test
    fun albumSubscriptionWaitsForPreviewConfirmationBeforeTransfer() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.provider.collectionTracks = listOf(downloadTrack("one"), downloadTrack("three"))

        fixture.controller.execute(NaviampCoreCommand.Downloads.PrepareAlbum("album", "Album"))
        advanceUntilIdle()

        val preview = fixture.store.state.value.shell.downloads.collectionPreview
        assertEquals(2, preview?.trackCount)
        assertEquals(1, preview?.alreadyDownloadedCount)
        assertTrue(fixture.transfer.requests.isEmpty())
        assertTrue(fixture.keep.policies("source").none { it.kind == KeepDownloadedCollectionKind.Album })

        fixture.controller.execute(NaviampCoreCommand.Downloads.ConfirmCollection)
        advanceUntilIdle()

        assertEquals(listOf("one", "three"), fixture.transfer.requests.single().tracks.map { it.id.value })
        assertFalse(fixture.transfer.requests.single().manualRetention)
        assertTrue(fixture.keep.policies("source").any {
            it.kind == KeepDownloadedCollectionKind.Album && it.collectionId == "album"
        })
        assertEquals(null, fixture.store.state.value.shell.downloads.collectionPreview)
        assertEquals(setOf("album"), fixture.store.state.value.shell.downloads.keptAlbumIds)

        fixture.controller.execute(NaviampCoreCommand.Downloads.PrepareAlbum("album", "Album"))
        advanceUntilIdle()
        assertEquals("Album", fixture.store.state.value.shell.downloads.collectionRemoval?.title)
        fixture.controller.execute(NaviampCoreCommand.Downloads.StopCollection(false))
        advanceUntilIdle()
        assertTrue(fixture.store.state.value.shell.downloads.keptAlbumIds.isEmpty())
        assertTrue(fixture.keep.policies("source").none { it.kind == KeepDownloadedCollectionKind.Album })
        assertEquals(1, fixture.transfer.requests.size)
    }

    @Test
    fun removingSubscriptionFilesReconcilesOnlyAfterExplicitChoice() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        val policy = KeepDownloadedCollectionPolicy("source", KeepDownloadedCollectionKind.Album, "album", "Album")
        fixture.keep.reconcile(policy, listOf(downloadTrack("one")))
        fixture.controller.execute(NaviampCoreCommand.Downloads.PrepareAlbum("album", "Album"))
        advanceUntilIdle()
        assertTrue(fixture.keep.policies("source").any { it.kind == KeepDownloadedCollectionKind.Album })

        fixture.controller.execute(NaviampCoreCommand.Downloads.StopCollection(true))
        advanceUntilIdle()
        assertEquals(emptyList(), fixture.keep.reconciledTracks)
        assertTrue(fixture.keep.lastReconciledPolicy?.removeUnneededFiles == true)
        assertTrue(fixture.store.state.value.shell.downloads.keptAlbumIds.isEmpty())
    }

    @Test
    fun oversizedArtistCannotBeConfirmedOrTransferred() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.provider.collectionAlbums = (1..201).map {
            Album(AlbumId("album-$it"), "Album $it", "Artist", null, null)
        }

        fixture.controller.execute(NaviampCoreCommand.Downloads.PrepareArtist("artist", "Artist"))
        advanceUntilIdle()
        assertEquals(NaviampCollectionDownloadPreviewError.TooLarge,
            fixture.store.state.value.shell.downloads.collectionPreview?.error)
        fixture.controller.execute(NaviampCoreCommand.Downloads.ConfirmCollection)
        advanceUntilIdle()

        assertTrue(fixture.transfer.requests.isEmpty())
        assertTrue(fixture.keep.policies("source").none { it.kind == KeepDownloadedCollectionKind.Artist })
    }

    @Test
    fun artistDefaultsToFavoriteAlbumsAndFullCatalogRequiresExplicitChoice() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.provider.collectionAlbums = listOf(
            Album(AlbumId("favorite"), "Favorite", "Artist", null, null),
            Album(AlbumId("other"), "Other", "Artist", null, null),
        )
        fixture.provider.favoriteCollectionAlbums = listOf(fixture.provider.collectionAlbums.first())
        fixture.provider.collectionTracks = listOf(downloadTrack("new"))

        fixture.controller.execute(NaviampCoreCommand.Downloads.PrepareArtist("artist", "Artist"))
        advanceUntilIdle()
        assertEquals(ArtistAlbumScope.FavoriteAlbums,
            fixture.store.state.value.shell.downloads.collectionPreview?.artistAlbumScope)
        assertEquals(1, fixture.store.state.value.shell.downloads.collectionPreview?.albumCount)
        assertTrue(fixture.keep.policies("source").none { it.kind == KeepDownloadedCollectionKind.Artist })

        fixture.controller.execute(NaviampCoreCommand.Downloads.ChangeArtistScope(ArtistAlbumScope.FullCatalog))
        advanceUntilIdle()
        assertEquals(2, fixture.store.state.value.shell.downloads.collectionPreview?.albumCount)
        fixture.controller.execute(NaviampCoreCommand.Downloads.ConfirmCollection)
        advanceUntilIdle()
        assertEquals(ArtistAlbumScope.FullCatalog,
            fixture.keep.policies("source").single { it.kind == KeepDownloadedCollectionKind.Artist }.artistAlbumScope)
    }

    @Test
    fun existingArtistSubscriptionReconcilesAfterControllerRestart() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.provider.collectionTracks = listOf(downloadTrack("one"), downloadTrack("three"))
        val policy = KeepDownloadedCollectionPolicy(
            sourceId = "source", kind = KeepDownloadedCollectionKind.Artist,
            collectionId = "artist", name = "Artist",
        )
        fixture.keep.reconcile(policy, emptyList())

        fixture.controller.execute(NaviampCoreCommand.Downloads.Refresh)
        advanceUntilIdle()

        assertEquals(setOf("artist"), fixture.store.state.value.shell.downloads.keptArtistIds)
        assertEquals(listOf("one", "three"), fixture.keep.reconciledTracks.map { it.id.value })
        assertEquals(listOf("one", "three"), fixture.transfer.requests.single().tracks.map { it.id.value })
        assertFalse(fixture.transfer.requests.single().manualRetention)
    }

    @Test
    fun interruptedManualJobRestartsWithSavedQualityAndClearsOldRecord() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        val saved = PersistedDownloadJob(
            sourceId = "source",
            job = createDownloadJob("download-000000000009", "Selection", listOf(downloadTrack("three"))),
            qualityKey = "transcoded:mp3:192",
            replaceExisting = false,
            manualRetention = true,
            includeCompletedCount = true,
        )
        fixture.keep.saveJob(saved)

        fixture.controller.execute(NaviampCoreCommand.Downloads.Refresh)
        advanceUntilIdle()

        assertEquals(1, fixture.transfer.requests.size)
        assertEquals(listOf("three"), fixture.transfer.requests.single().tracks.map { it.id.value })
        assertEquals(StreamQuality.Transcoded(AudioCodec.Mp3, 192), fixture.transfer.requests.single().quality)
        assertTrue(fixture.transfer.requests.single().manualRetention)
        assertTrue(fixture.keep.savedJobs("source").isEmpty())
    }

    @Test
    fun refreshMapsStoragePoliciesAndPlaybackIntoAuthoritativeCoreState() = runTest {
        val fixture = fixture(this)

        fixture.controller.execute(NaviampCoreCommand.Downloads.Refresh)
        val screen = fixture.store.state.value.shell.downloads

        assertEquals(listOf("file-one", "file-two"), screen.downloads.map { it.id })
        assertEquals("OPUS · 128 kbps", screen.downloads.first().qualityLabel)
        assertEquals(3_000L, screen.downloadBytes)
        assertEquals(4L, screen.offlineDashboard.audioCacheCount)
        assertEquals(8_000L, screen.offlineDashboard.audioCacheBytes)
        assertEquals(3L, screen.offlineDashboard.pendingProviderActionCount)
        assertTrue(screen.keepFavoritesDownloaded)
        assertEquals(NaviampDownloadsStatus.UpToDate, screen.status)

        fixture.controller.execute(
            NaviampCoreCommand.Downloads.TrackAction(
                DownloadedTrackActionRequest(screen.downloads[1], DownloadedTrackAction.Select),
            ),
        )
        assertEquals(listOf("one,two:1"), fixture.played)
    }

    @Test
    fun downloadedTrackMutationsAndPlaylistActionsAreCoreTransactions() = runTest {
        val fixture = fixture(this)
        fixture.controller.refresh(reconcile = false)
        val first = fixture.store.state.value.shell.downloads.downloads.first()

        fixture.controller.execute(
            NaviampCoreCommand.Downloads.TrackAction(
                DownloadedTrackActionRequest(
                    first,
                    DownloadedTrackAction.AddToPlaylist,
                    playlistChoice = NaviampPlaylistChoiceUi("playlist", "Playlist"),
                ),
            ),
        )
        fixture.controller.execute(
            NaviampCoreCommand.Downloads.TrackAction(
                DownloadedTrackActionRequest(
                    first,
                    DownloadedTrackAction.CreatePlaylistAndAdd,
                    playlistName = "Created",
                ),
            ),
        )
        fixture.controller.execute(
            NaviampCoreCommand.Downloads.TrackAction(
                DownloadedTrackActionRequest(first, DownloadedTrackAction.Remove),
            ),
        )

        assertEquals(listOf("playlist:one"), fixture.provider.added)
        assertEquals(listOf("Created:one"), fixture.provider.created)
        assertEquals(listOf("one"), fixture.storage.removed)
        assertEquals(listOf("two"), fixture.store.state.value.shell.downloads.downloads.map { it.track.id })

        fixture.controller.execute(NaviampCoreCommand.Downloads.DeleteAll)
        assertTrue(fixture.store.state.value.shell.downloads.downloads.isEmpty())
        assertEquals(NaviampDownloadsStatus.Deleted(1), fixture.store.state.value.shell.downloads.status)
    }

    @Test
    fun failedJobsRemainRetryableAndRetryUsesTheUnfinishedCoreJob() = runTest {
        val fixture = fixture(this)
        fixture.transfer.failNext = true

        fixture.controller.downloadTracks("selection", listOf(downloadTrack("one"), downloadTrack("two")))
        advanceUntilIdle()

        val failed = fixture.store.state.value.shell.downloads.jobs.single()
        assertTrue(failed.canRetry)
        assertEquals(app.naviamp.domain.cache.DownloadJobStatus.Failed, failed.status)
        assertEquals(0 to 2, failed.completedCount to failed.totalCount)

        fixture.controller.execute(NaviampCoreCommand.Downloads.RetryJob(failed.id))
        advanceUntilIdle()

        assertEquals(2, fixture.transfer.requests.size)
        assertEquals(listOf("one", "two"), fixture.transfer.requests.last().tracks.map { it.id.value })
        assertTrue(fixture.store.state.value.shell.downloads.jobs.isEmpty())
    }

    @Test
    fun retryCannotSendOldSourceTracksToTheNewConnection() = runTest {
        val fixture = fixture(this)
        fixture.transfer.failNext = true
        fixture.controller.downloadTracks("old", listOf(downloadTrack("one")))
        advanceUntilIdle()
        val id = fixture.store.state.value.shell.downloads.jobs.single().id
        fixture.store.updateShell { it.copy(connectionSettings = NaviampConnectionSettingsUi(currentSourceId = "other")) }
        fixture.controller.execute(NaviampCoreCommand.Downloads.RetryJob(id))
        advanceUntilIdle()
        assertEquals(1, fixture.transfer.requests.size)
    }

    @Test
    fun lateTransferFailureCannotOverwriteNewSourceStatus() = runTest {
        val fixture = fixture(this)
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        fixture.transfer.beforeTransfer = { entered.complete(Unit); release.await(); error("old failed") }
        fixture.controller.downloadTracks("old", listOf(downloadTrack("one")))
        entered.await()
        fixture.store.updateShell { it.copy(
            connectionSettings = NaviampConnectionSettingsUi(currentSourceId = "other"),
            downloads = it.downloads.copy(status = NaviampDownloadsStatus.JobUnavailable),
        ) }
        fixture.controller.resetForSourceChange()
        fixture.store.updateShell { it.copy(downloads = it.downloads.copy(status = NaviampDownloadsStatus.JobUnavailable)) }
        assertTrue(fixture.controller.downloading.value, "the old server's download still runs")
        release.complete(Unit)
        advanceUntilIdle()
        assertFalse(fixture.controller.downloading.value)
        assertEquals(NaviampDownloadsStatus.JobUnavailable, fixture.store.state.value.shell.downloads.status)
        assertTrue(fixture.store.state.value.shell.downloads.jobs.isEmpty())
        fixture.store.updateShell { it.copy(connectionSettings = NaviampConnectionSettingsUi(currentSourceId = "source")) }
        fixture.controller.refresh(reconcile = false)
        assertTrue(fixture.store.state.value.shell.downloads.jobs.single().canRetry)
    }

    @Test
    fun deletingAServerStopsItsDownloadsAndForgetsThemWithoutAStatus() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        val stopped = mutableListOf<String>()
        fixture.transfer.beforeTransfer = {
            try { kotlinx.coroutines.awaitCancellation() } finally { stopped += "transfer" }
        }
        fixture.controller.downloadTracks("selection", listOf(downloadTrack("one")))
        runCurrent()
        val before = fixture.store.state.value.shell.downloads.status

        fixture.store.markDeleting(setOf("source", "folder"))
        fixture.controller.stopForServerDeletion(setOf("source", "folder"))
        assertEquals(listOf("transfer"), stopped, "The download has ended before the server's rows go")
        assertFalse(fixture.controller.downloading.value)
        fixture.keep.sourceDeleted = true
        assertFalse(fixture.controller.downloadTracks("late", listOf(downloadTrack("two"))))
        fixture.controller.serverDeletionFinished(setOf("source", "folder"), deleted = true)
        advanceUntilIdle()

        assertTrue(fixture.store.state.value.shell.downloads.jobs.isEmpty())
        assertEquals(before, fixture.store.state.value.shell.downloads.status)
        assertEquals(1, fixture.transfer.requests.size)

        fixture.keep.sourceDeleted = false
        assertFalse(fixture.controller.downloadTracks("later", listOf(downloadTrack("three"))),
            "Nothing starts for a deleted server that is still shown")
    }

    @Test
    fun deletingAServerEndsADownloadThatIsStillSavingArtwork() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        var ended = false
        fixture.transfer.beforeArtwork = {
            try { kotlinx.coroutines.awaitCancellation() } finally { ended = true }
        }
        fixture.controller.downloadTracks("selection", listOf(downloadTrack("one")))
        runCurrent()

        fixture.store.markDeleting(setOf("source"))
        fixture.controller.stopForServerDeletion(setOf("source"))

        assertTrue(ended)
    }

    @Test
    fun aServerThatCouldNotBeDeletedKeepsItsStoppedDownloadsForRetry() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.transfer.beforeTransfer = { kotlinx.coroutines.awaitCancellation() }
        fixture.controller.downloadTracks("selection", listOf(downloadTrack("one")))
        runCurrent()

        fixture.store.markDeleting(setOf("source"))
        fixture.controller.stopForServerDeletion(setOf("source"))
        fixture.storage.downloads += NaviampCoreDownloadedTrack("file-saved", downloadTrack("saved"), 1_000, "MP3")
        fixture.store.markDeleting(emptySet())
        fixture.controller.serverDeletionFinished(setOf("source"), deleted = false)
        advanceUntilIdle()
        assertTrue(fixture.store.state.value.shell.downloads.downloads.any { it.id == "file-saved" },
            "What the stopped download had saved is shown")
        val job = fixture.store.state.value.shell.downloads.jobs.single()
        assertEquals(app.naviamp.domain.cache.DownloadJobStatus.Cancelled, job.status)
        assertTrue(job.canRetry)
        fixture.transfer.beforeTransfer = {}
        fixture.controller.execute(NaviampCoreCommand.Downloads.RetryJob(job.id))
        advanceUntilIdle()

        assertEquals(2, fixture.transfer.requests.size)
        assertTrue(fixture.store.state.value.shell.downloads.jobs.isEmpty())
    }

    @Test
    fun deletingAServerLeavesTheDownloadsOfAnotherRunning() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        fixture.transfer.beforeTransfer = { release.await() }
        fixture.controller.downloadTracks("selection", listOf(downloadTrack("one")))
        runCurrent()

        fixture.store.markDeleting(setOf("other"))
        fixture.controller.stopForServerDeletion(setOf("other"))
        fixture.controller.serverDeletionFinished(setOf("other"), deleted = true)
        assertTrue(fixture.controller.downloading.value)
        release.complete(Unit)
        advanceUntilIdle()

        assertFalse(fixture.controller.downloading.value)
        assertTrue(fixture.store.state.value.shell.downloads.jobs.isEmpty())
    }

    /** Removing one, or keeping a collection up to date, would otherwise have to save the hearts first, on this thread. */
    @Test
    fun downloadsShowAtOnceButChangeOnlyAfterTheOldHeartsAreSaved() = runTest {
        val hearts = kotlinx.coroutines.CompletableDeferred<Unit>()
        val fixture = fixture(this, initialPlaylistPolicy = true, initialFavoritesPolicy = false, awaitSavedHearts = { hearts.await() })
        fixture.provider.playlistTracks = listOf(downloadTrack("new"))
        val refresh = launch { fixture.controller.refresh() }
        runCurrent()
        assertEquals(listOf("one", "two"), fixture.store.state.value.shell.downloads.downloads.map { it.track.id })
        assertEquals(0, fixture.storage.prunes)
        assertEquals(1, fixture.storage.snapshots)
        assertTrue(fixture.keep.reconciledTracks.isEmpty())

        hearts.complete(Unit)
        refresh.join()
        advanceUntilIdle()
        assertEquals(1, fixture.storage.prunes)
        assertTrue(fixture.storage.snapshots > 1, "The hearts are there now")
        assertEquals(listOf("new"), fixture.keep.reconciledTracks.map { it.id.value })
    }

    @Test
    fun aHeartThatChangesShowsOnTheDownload() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.controller.refresh()
        fun hearts() = fixture.store.state.value.shell.downloads.downloads.map { it.track.id to it.track.favoriteActive }
        val titles = fixture.store.state.value.shell.downloads.downloads.map { it.track.title }
        val favorite = downloadTrack("two").copy(title = "As a page has it", favoritedAtIso8601 = "2026-01-01T00:00:00Z")

        fixture.controller.trackFavoriteChanged(favorite)

        assertEquals(listOf("one" to false, "two" to true), hearts())
        assertEquals(titles, fixture.store.state.value.shell.downloads.downloads.map { it.track.title })

        // What is being read may be from before the change.
        fixture.controller.refresh()
        assertEquals(listOf("one" to false, "two" to false), hearts())
        val read = kotlinx.coroutines.CompletableDeferred<Unit>()
        fixture.storage.beforeSnapshot = { read.await() }
        val refresh = launch { fixture.controller.refresh() }
        runCurrent()
        fixture.controller.trackFavoriteChanged(favorite)
        read.complete(Unit)
        refresh.join()
        assertEquals(listOf("one" to false, "two" to true), hearts())
        fixture.controller.refresh()
        assertEquals(listOf("one" to false, "two" to false), hearts(), "A later reading knows it")
    }

    @Test
    fun aRefreshStillRunningWhenItsServerIsDeletedStartsNothingAndReportsNothing() = runTest {
        for (failing in listOf(false, true)) {
            val fixture = fixture(this, initialPlaylistPolicy = true, initialFavoritesPolicy = false)
            val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val release = kotlinx.coroutines.CompletableDeferred<Unit>()
            fixture.provider.beforePlaylistTracks = {
                entered.complete(Unit); release.await(); if (failing) error("SQLITE_CONSTRAINT")
            }
            fixture.provider.playlistTracks = listOf(downloadTrack("new"))
            val refresh = launch { fixture.controller.refresh() }
            entered.await()
            val before = fixture.store.state.value.shell.downloads.status

            fixture.store.markDeleting(setOf("source"))
            fixture.controller.stopForServerDeletion(setOf("source"))
            fixture.keep.sourceDeleted = true
            fixture.controller.serverDeletionFinished(setOf("source"), deleted = true)
            fixture.store.updateShell { it.copy(connectionSettings = NaviampConnectionSettingsUi(currentSourceId = null)) }
            release.complete(Unit)
            refresh.join()
            advanceUntilIdle()

            assertEquals(before, fixture.store.state.value.shell.downloads.status)
            assertTrue(fixture.transfer.requests.isEmpty())
        }
    }

    @Test
    fun cancelThenImmediatelyRetryUsesANewJobAndCompletes() = runTest {
        val fixture = fixture(this)
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        fixture.transfer.beforeTransfer = { entered.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        fixture.controller.downloadTracks("selection", listOf(downloadTrack("one")))
        entered.await()
        val id = fixture.store.state.value.shell.downloads.jobs.single().id
        fixture.controller.execute(NaviampCoreCommand.Downloads.CancelJob(id))
        fixture.transfer.beforeTransfer = {}
        fixture.controller.execute(NaviampCoreCommand.Downloads.RetryJob(id))
        advanceUntilIdle()
        assertEquals(2, fixture.transfer.requests.size)
        assertTrue(fixture.store.state.value.shell.downloads.jobs.isEmpty())
    }

    @Test
    fun favoritesPolicyReconciliationAndDownloadLaunchAreOwnedByCore() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)

        fixture.controller.execute(NaviampCoreCommand.Downloads.ToggleKeepFavorites)
        advanceUntilIdle()

        assertEquals(listOf("favorite"), fixture.keep.reconciledTracks.map { it.id.value })
        assertEquals("Favorite tracks", fixture.transfer.requests.single().label)
        assertFalse(fixture.transfer.requests.single().manualRetention)
        assertTrue(fixture.store.state.value.shell.downloads.keepFavoritesDownloaded)
    }

    @Test
    fun playlistKeepDownloadedOptionIsInterpretedByCore() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)

        fixture.controller.downloadPlaylist(
            playlist = Playlist("road-trip", "Road Trip", 2),
            tracks = listOf(downloadTrack("one"), downloadTrack("two")),
            option = app.naviamp.ui.KeepDownloadedActionValue,
        )
        advanceUntilIdle()

        assertEquals(listOf("one", "two"), fixture.keep.reconciledTracks.map { it.id.value })
        assertEquals("Road Trip", fixture.transfer.requests.single().label)
        assertFalse(fixture.transfer.requests.single().manualRetention)
        assertTrue(fixture.keep.policies("source").any { it.collectionId == "road-trip" })
    }

    @Test
    fun retryOfSubscriptionDownloadDoesNotTurnItIntoManualRetention() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.transfer.failNext = true

        fixture.controller.execute(NaviampCoreCommand.Downloads.ToggleKeepFavorites)
        advanceUntilIdle()
        val failed = fixture.store.state.value.shell.downloads.jobs.single()
        fixture.controller.execute(NaviampCoreCommand.Downloads.RetryJob(failed.id))
        advanceUntilIdle()

        assertEquals(2, fixture.transfer.requests.size)
        assertTrue(fixture.transfer.requests.none { it.manualRetention })
    }

    @Test
    fun changedWatchedPlaylistReconcilesAndDownloadsWithoutScreenRefresh() = runTest {
        val fixture = fixture(
            scope = this,
            initialFavoritesPolicy = false,
            initialPlaylistPolicy = true,
        )
        fixture.provider.playlistTracks = listOf(downloadTrack("existing"), downloadTrack("added"))

        fixture.controller.playlistTracksChanged("playlist")
        advanceUntilIdle()

        assertEquals(listOf("existing", "added"), fixture.keep.reconciledTracks.map { it.id.value })
        assertEquals(listOf("existing", "added"), fixture.transfer.requests.single().tracks.map { it.id.value })
        assertEquals("Playlist", fixture.transfer.requests.single().label)
    }

    @Test
    fun disconnectedAndStaleActionsProduceVisibleCoreFailures() = runTest {
        val fixture = fixture(this, connected = false)

        fixture.controller.execute(NaviampCoreCommand.Downloads.Refresh)
        assertEquals(NaviampDownloadsStatus.ConnectionRequired, fixture.store.state.value.shell.downloads.status)

        fixture.controller.execute(
            NaviampCoreCommand.Downloads.TrackAction(
                DownloadedTrackActionRequest(
                    downloadTrack("missing").let {
                        app.naviamp.ui.NaviampDownloadedTrackUi(
                            id = "missing",
                            track = app.naviamp.ui.SharedTrackRowUi(it.id.value, it.title, ""),
                            sizeBytes = 1,
                        )
                    },
                    DownloadedTrackAction.Select,
                ),
            ),
        )
        assertEquals(NaviampDownloadsStatus.TrackUnavailable, fixture.store.state.value.shell.downloads.status)
    }

    @Test
    fun manualDownloadThatFitsStartsWithoutAPrompt() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)

        fixture.controller.requestDownload("Album", listOf(downloadTrack("new")))
        advanceUntilIdle()

        assertEquals(null, fixture.store.state.value.shell.downloads.budgetPrompt)
        assertEquals(listOf("new"), fixture.transfer.requests.single().tracks.map { it.id.value })
    }

    @Test
    fun manualDownloadThatDoesNotFitWaitsAndCanSaveWhatFitsInOrder() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes + 2 * assumedTrackBytes)
        val tracks = listOf(downloadTrack("a"), downloadTrack("b"), downloadTrack("c"))

        fixture.controller.requestDownload("Folk Music", tracks)
        advanceUntilIdle()

        val prompt = fixture.store.state.value.shell.downloads.budgetPrompt
        assertEquals(app.naviamp.ui.NaviampDownloadsCollection.Named("Folk Music"), prompt?.subject)
        assertEquals(3, prompt?.newTrackCount)
        assertEquals(2, prompt?.fittingTrackCount)
        assertEquals(3, prompt?.assumedTrackCount)
        assertEquals(3 * assumedTrackBytes, prompt?.estimatedBytes)
        assertEquals(2 * assumedTrackBytes, prompt?.remainingBudgetBytes)
        assertEquals(true, prompt?.allowPartial)
        assertTrue(fixture.transfer.requests.isEmpty())

        fixture.controller.execute(NaviampCoreCommand.Downloads.DownloadWhatFits)
        advanceUntilIdle()

        assertEquals(null, fixture.store.state.value.shell.downloads.budgetPrompt)
        // The storage limit stops the job at the first track that no longer fits.
        assertEquals(listOf("a", "b", "c"), fixture.transfer.requests.single().tracks.map { it.id.value })
    }

    @Test
    fun decliningThePromptStartsNothingAndReportsCancelled() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes)
        val outcomes = mutableListOf<NaviampCoreDownloadOutcome>()

        fixture.controller.requestDownload("Album", listOf(downloadTrack("new")), outcomes::add)
        advanceUntilIdle()
        assertEquals(0, fixture.store.state.value.shell.downloads.budgetPrompt?.fittingTrackCount)
        fixture.controller.execute(NaviampCoreCommand.Downloads.DismissBudget)
        advanceUntilIdle()

        assertEquals(listOf<NaviampCoreDownloadOutcome>(NaviampCoreDownloadOutcome.Cancelled), outcomes)
        assertEquals(null, fixture.store.state.value.shell.downloads.budgetPrompt)
        fixture.controller.execute(NaviampCoreCommand.Downloads.DownloadWhatFits)
        advanceUntilIdle()
        assertTrue(fixture.transfer.requests.isEmpty())
    }

    @Test
    fun musicOtherJobsAreStillSavingCountsAsUsed() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes + assumedTrackBytes)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        fixture.transfer.beforeTransfer = { gate.await() }

        fixture.controller.requestDownload("First", listOf(downloadTrack("first")))
        advanceUntilIdle()
        assertEquals(1, fixture.transfer.requests.size)
        fixture.controller.requestDownload("Second", listOf(downloadTrack("second")))
        advanceUntilIdle()

        assertEquals(0, fixture.store.state.value.shell.downloads.budgetPrompt?.fittingTrackCount)
        assertEquals(1, fixture.transfer.requests.size)
        gate.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun aLimitRaisedWhileThePromptIsOpenAppliesToTheJob() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes + assumedTrackBytes)
        fixture.controller.requestDownload("Album", listOf(downloadTrack("a"), downloadTrack("b")))
        advanceUntilIdle()

        fixture.setBudget(10L * 1024 * 1024 * 1024)
        fixture.controller.execute(NaviampCoreCommand.Downloads.DownloadWhatFits)
        advanceUntilIdle()

        assertEquals(10L * 1024 * 1024 * 1024, fixture.transfer.requests.single().maxDownloadBytes)
    }

    @Test
    fun changingSourceDeclinesAnOpenPrompt() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes)
        val outcomes = mutableListOf<NaviampCoreDownloadOutcome>()
        fixture.controller.requestDownload("Album", listOf(downloadTrack("new")), outcomes::add)
        advanceUntilIdle()

        fixture.controller.resetForSourceChange()
        fixture.controller.execute(NaviampCoreCommand.Downloads.DownloadWhatFits)
        advanceUntilIdle()

        assertEquals(listOf<NaviampCoreDownloadOutcome>(NaviampCoreDownloadOutcome.Cancelled), outcomes)
        assertEquals(null, fixture.store.state.value.shell.downloads.budgetPrompt)
        assertTrue(fixture.transfer.requests.isEmpty())
    }

    @Test
    fun aStorageLimitStopReportsHowManyTracksWereSaved() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.transfer.storageLimitAfter = 1
        val outcomes = mutableListOf<NaviampCoreDownloadOutcome>()

        fixture.controller.requestDownload("Album", listOf(downloadTrack("a"), downloadTrack("b"), downloadTrack("c")), outcomes::add)
        advanceUntilIdle()

        assertEquals(
            listOf<NaviampCoreDownloadOutcome>(
                NaviampCoreDownloadOutcome.Failed(NaviampCoreDownloadFailure.StorageLimit, savedCount = 1, totalCount = 3),
            ),
            outcomes,
        )
    }

    @Test
    fun aStorageLimitStopRefreshesTotalsBeforeCachingArtworkForSavedTracksOnly() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.transfer.storageLimitAfter = 1
        val artwork = CompletableDeferred<Unit>()
        fixture.transfer.beforeArtwork = { artwork.await() }

        fixture.controller.requestDownload("Album", listOf(downloadTrack("a"), downloadTrack("b"), downloadTrack("c"))) {}
        advanceUntilIdle()

        assertEquals(usedBytes + savedTrackBytes, fixture.store.state.value.shell.downloads.downloadBytes)
        assertEquals(listOf("a"), fixture.transfer.artworkTracks.map { it.id.value })
        artwork.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun savedTracksStillGetArtworkWhenTheTotalsRefreshFails() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.transfer.storageLimitAfter = 1
        fixture.storage.beforeSnapshot = {
            if (fixture.storage.downloads.any { it.track.id.value == "a" }) error("Storage unavailable")
        }

        fixture.controller.requestDownload("Album", listOf(downloadTrack("a"), downloadTrack("b"), downloadTrack("c"))) {}
        advanceUntilIdle()

        assertEquals(listOf("a"), fixture.transfer.artworkTracks.map { it.id.value })
        assertEquals(
            NaviampDownloadsStatus.DownloadFailed("Album", "Storage unavailable"),
            fixture.store.state.value.shell.downloads.status,
        )
    }

    @Test
    fun keepingAPlaylistThatDoesNotFitOffersNoPartialCopyAndKeepsNothing() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes + assumedTrackBytes)
        val outcomes = mutableListOf<NaviampCoreDownloadOutcome>()

        fixture.controller.downloadPlaylist(
            playlist = Playlist("road-trip", "Road Trip", 2),
            tracks = listOf(downloadTrack("a"), downloadTrack("b")),
            option = app.naviamp.ui.KeepDownloadedActionValue,
        ) { outcomes += it }
        advanceUntilIdle()

        assertEquals(false, fixture.store.state.value.shell.downloads.budgetPrompt?.allowPartial)
        assertTrue(fixture.keep.policies("source").none { it.collectionId == "road-trip" })
        fixture.controller.execute(NaviampCoreCommand.Downloads.DismissBudget)
        advanceUntilIdle()
        assertEquals(listOf<NaviampCoreDownloadOutcome>(NaviampCoreDownloadOutcome.Cancelled), outcomes)
        assertTrue(fixture.transfer.requests.isEmpty())
    }

    @Test
    fun manualPlaylistDownloadThatDoesNotFitSavesItsOfflineCopyOnlyWhenStarted() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes + assumedTrackBytes)

        fixture.controller.downloadPlaylist(
            playlist = Playlist("road-trip", "Road Trip", 2),
            tracks = listOf(downloadTrack("a"), downloadTrack("b")),
            option = null,
        )
        advanceUntilIdle()
        assertEquals(1, fixture.store.state.value.shell.downloads.budgetPrompt?.fittingTrackCount)
        assertTrue(fixture.transfer.requests.isEmpty())

        fixture.controller.execute(NaviampCoreCommand.Downloads.DownloadWhatFits)
        advanceUntilIdle()
        assertEquals("Road Trip", fixture.transfer.requests.single().label)
    }

    @Test
    fun keepingFavoritesThatDoNotFitAsksFirst() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes)

        fixture.controller.execute(NaviampCoreCommand.Downloads.ToggleKeepFavorites)
        advanceUntilIdle()

        val prompt = fixture.store.state.value.shell.downloads.budgetPrompt
        assertEquals(app.naviamp.ui.NaviampDownloadsCollection.Favorites, prompt?.subject)
        assertEquals(false, prompt?.allowPartial)
        assertFalse(fixture.store.state.value.shell.downloads.keepFavoritesDownloaded)
        assertTrue(fixture.transfer.requests.isEmpty())
    }

    @Test
    fun keptAlbumThatDoesNotFitShowsItsEstimate() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes + assumedTrackBytes)
        fixture.provider.collectionTracks = listOf(downloadTrack("a"), downloadTrack("b"))

        fixture.controller.execute(NaviampCoreCommand.Downloads.PrepareAlbum("album", "Album"))
        advanceUntilIdle()

        val preview = fixture.store.state.value.shell.downloads.collectionPreview
        assertEquals(NaviampCollectionDownloadPreviewError.StorageLimit, preview?.error)
        assertEquals(2 * assumedTrackBytes, preview?.estimatedNewBytes)
        assertEquals(2, preview?.assumedTrackCount)
        fixture.controller.execute(NaviampCoreCommand.Downloads.ConfirmCollection)
        advanceUntilIdle()
        assertTrue(fixture.transfer.requests.isEmpty())
    }

    @Test
    fun downloadsSavedFromOtherServersCountAgainstTheLimit() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.storage.otherSourceBytes = assumedTrackBytes
        fixture.setBudget(usedBytes + assumedTrackBytes + assumedTrackBytes / 2)

        fixture.controller.requestDownload("Album", listOf(downloadTrack("new")))
        advanceUntilIdle()

        val prompt = fixture.store.state.value.shell.downloads.budgetPrompt
        assertEquals(assumedTrackBytes / 2, prompt?.remainingBudgetBytes)
        assertEquals(0, prompt?.fittingTrackCount)
        assertTrue(fixture.transfer.requests.isEmpty())
    }

    @Test
    fun switchingServersWhileTheEstimateLoadsStartsNothing() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        fixture.storage.beforeSnapshot = { gate.await() }
        val outcomes = mutableListOf<NaviampCoreDownloadOutcome>()

        fixture.controller.requestDownload("Album", listOf(downloadTrack("new")), outcomes::add)
        runCurrent()
        fixture.store.updateShell { it.copy(connectionSettings = NaviampConnectionSettingsUi(currentSourceId = "other")) }
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf<NaviampCoreDownloadOutcome>(NaviampCoreDownloadOutcome.Cancelled), outcomes)
        assertEquals(null, fixture.store.state.value.shell.downloads.budgetPrompt)
        assertTrue(fixture.transfer.requests.isEmpty())
    }

    @Test
    fun aRunningJobKeepsItsOwnQualityWhenTheDownloadQualityChanges() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.provider.capabilities = fixture.provider.capabilities.copy(supportsDownloadTranscode = true)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        fixture.transfer.beforeTransfer = { gate.await() }
        fixture.controller.requestDownload("Lossless", listOf(downloadTrack("first")))
        advanceUntilIdle()
        assertEquals(StreamQuality.Original, fixture.transfer.requests.single().quality)

        fixture.store.updateShell { shell ->
            shell.copy(playback = shell.playback.copy(settings = shell.playback.settings.copy(
                downloadQuality = app.naviamp.domain.settings.StreamQualityPreference(
                    mode = app.naviamp.domain.settings.StreamQualityMode.Transcode, bitrateKbps = 128))))
        }
        val secondBytes = 180L * 128 * 125
        // Fits only if the running lossless job were wrongly repriced at 128 kbps.
        fixture.setBudget(usedBytes + assumedTrackBytes + secondBytes - 1)
        fixture.controller.requestDownload("Small", listOf(downloadTrack("second")))
        advanceUntilIdle()

        assertEquals(0, fixture.store.state.value.shell.downloads.budgetPrompt?.fittingTrackCount)
        assertEquals(1, fixture.transfer.requests.size)
        gate.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun keptAlbumPreviewCountsMusicRunningJobsAreStillSaving() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes + 2 * assumedTrackBytes)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        fixture.transfer.beforeTransfer = { gate.await() }
        fixture.controller.requestDownload("Running", listOf(downloadTrack("x"), downloadTrack("y")))
        advanceUntilIdle()
        fixture.provider.collectionTracks = listOf(downloadTrack("a"))

        fixture.controller.execute(NaviampCoreCommand.Downloads.PrepareAlbum("album", "Album"))
        advanceUntilIdle()

        assertEquals(NaviampCollectionDownloadPreviewError.StorageLimit,
            fixture.store.state.value.shell.downloads.collectionPreview?.error)
        fixture.controller.execute(NaviampCoreCommand.Downloads.ConfirmCollection)
        advanceUntilIdle()
        assertTrue(fixture.keep.policies("source").none { it.collectionId == "album" })
        assertEquals(1, fixture.transfer.requests.size)
        gate.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun anAssumedFirstTrackCanStillBeTriedWhenSpaceRemains() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes + assumedTrackBytes / 2)

        fixture.controller.requestDownload("Album", listOf(downloadTrack("unknown-size")))
        advanceUntilIdle()

        val prompt = fixture.store.state.value.shell.downloads.budgetPrompt
        assertEquals(0, prompt?.fittingTrackCount)
        assertEquals(true, prompt?.offersSaveWhatFits)
        fixture.controller.execute(NaviampCoreCommand.Downloads.DownloadWhatFits)
        advanceUntilIdle()
        assertEquals(listOf("unknown-size"), fixture.transfer.requests.single().tracks.map { it.id.value })
    }

    @Test
    fun noSpaceLeftOffersNoPartialSaveEvenWhenSizesAreAssumed() = runTest {
        val fixture = fixture(this, initialFavoritesPolicy = false)
        fixture.setBudget(usedBytes)

        fixture.controller.requestDownload("Album", listOf(downloadTrack("unknown-size")))
        advanceUntilIdle()

        assertEquals(false, fixture.store.state.value.shell.downloads.budgetPrompt?.offersSaveWhatFits)
    }
}

/** What the test storage already holds, and what one test track is assumed to need at Original quality. */
private const val usedBytes = 3_000L
private const val savedTrackBytes = 500L
private const val assumedTrackBytes = 180L * app.naviamp.domain.cache.UnknownOriginalBitrateKbps * 125

private fun DownloadsFixture.setBudget(maxBytes: Long) = store.updateShell { shell ->
    shell.copy(cache = shell.cache.copy(settings = shell.cache.settings.copy(maxDownloadBytes = maxBytes)))
}

private fun fixture(
    scope: kotlinx.coroutines.CoroutineScope,
    connected: Boolean = true,
    initialFavoritesPolicy: Boolean = true,
    initialPlaylistPolicy: Boolean = false,
    awaitSavedHearts: suspend () -> Unit = {},
): DownloadsFixture {
    val provider = DownloadsTestProvider()
    val store = NaviampCoreStateStore()
    if (connected) {
        store.updateShell { shell ->
            shell.copy(connectionSettings = NaviampConnectionSettingsUi(currentSourceId = "source"))
        }
    }
    val storage = DownloadsTestStorage()
    val transfer = DownloadsTestTransfer(storage)
    val keep = DownloadsTestKeep(initialFavoritesPolicy, initialPlaylistPolicy)
    val played = mutableListOf<String>()
    return DownloadsFixture(
        store = store,
        provider = provider,
        storage = storage,
        transfer = transfer,
        keep = keep,
        controller = NaviampCoreDownloadsController(
            scope = scope,
            stateStore = store,
            providerSource = NaviampCoreMediaProviderSource { provider.takeIf { connected } },
            storage = storage,
            transfer = transfer,
            keepDownloaded = keep,
            playback = NaviampCoreDownloadedPlaybackPort { tracks, index ->
                played += "${tracks.joinToString(",") { it.id.value }}:$index"
            },
            awaitSavedHearts = awaitSavedHearts,
        ),
        played = played,
    )
}

private data class DownloadsFixture(
    val store: NaviampCoreStateStore,
    val provider: DownloadsTestProvider,
    val storage: DownloadsTestStorage,
    val transfer: DownloadsTestTransfer,
    val keep: DownloadsTestKeep,
    val controller: NaviampCoreDownloadsController,
    val played: List<String>,
)

private class DownloadsTestStorage : NaviampCoreDownloadStoragePort {
    val downloads = mutableListOf(
        NaviampCoreDownloadedTrack("file-one", downloadTrack("one"), 1_000, "transcoded:opus:128"),
        NaviampCoreDownloadedTrack("file-two", downloadTrack("two"), 2_000, "MP3"),
    )
    val removed = mutableListOf<String>()
    /** What other servers' saved downloads use; the storage limit counts them too. */
    var otherSourceBytes = 0L
    var beforeSnapshot: suspend () -> Unit = {}

    var snapshots = 0
    var prunes = 0

    override suspend fun snapshot(sourceId: String): NaviampCoreDownloadStorageSnapshot {
        snapshots++
        beforeSnapshot()
        return NaviampCoreDownloadStorageSnapshot(downloads, 4, 8_000, 3)
    }
    override suspend fun totalDownloadBytes() = downloads.sumOf(NaviampCoreDownloadedTrack::sizeBytes) + otherSourceBytes
    override suspend fun pruneMissing(sourceId: String) = 0.also { prunes++ }
    override suspend fun remove(sourceId: String, track: Track) {
        removed += track.id.value
        downloads.removeAll { it.track.id == track.id }
    }
    override suspend fun deleteAll(sourceId: String): Int = downloads.size.also { downloads.clear() }
}

private class DownloadsTestTransfer(
    private val storage: DownloadsTestStorage,
) : NaviampCoreDownloadTransferPort {
    val requests = mutableListOf<NaviampCoreDownloadTransferRequest>()
    var failNext = false
    /** When set, the storage limit stops each job after this many saved tracks. */
    var storageLimitAfter: Int? = null
    var beforeTransfer: suspend () -> Unit = {}
    var beforeArtwork: suspend () -> Unit = {}
    val artworkTracks = mutableListOf<Track>()

    override suspend fun cacheArtwork(request: NaviampCoreDownloadTransferRequest, savedTracks: List<Track>) {
        artworkTracks += savedTracks
        beforeArtwork()
    }

    override suspend fun transfer(
        request: NaviampCoreDownloadTransferRequest,
        onStatus: (app.naviamp.domain.cache.DownloadProgressStatus) -> Unit,
        onJobUpdate: (DownloadJobUpdate) -> Unit,
    ): NaviampCoreDownloadTransferResult {
        requests += request
        beforeTransfer()
        onJobUpdate(DownloadJobUpdate.Started)
        if (failNext) {
            failNext = false
            onJobUpdate(DownloadJobUpdate.Failed(request.tracks.first().id.value, "network"))
            onStatus(app.naviamp.domain.cache.DownloadProgressStatus.Failed(request.label, "network"))
            return NaviampCoreDownloadTransferResult(false)
        }
        storageLimitAfter?.let { saved ->
            request.tracks.take(saved).forEach { track ->
                storage.downloads += NaviampCoreDownloadedTrack("file-${track.id.value}", track, savedTrackBytes, "MP3")
                onJobUpdate(DownloadJobUpdate.TrackCompleted(track.id.value))
            }
            onJobUpdate(DownloadJobUpdate.Failed(request.tracks[saved].id.value, app.naviamp.domain.cache.DownloadStorageLimitExceededMessage))
            return NaviampCoreDownloadTransferResult(saved > 0)
        }
        request.tracks.forEach { track -> onJobUpdate(DownloadJobUpdate.TrackCompleted(track.id.value)) }
        onJobUpdate(DownloadJobUpdate.Completed)
        onStatus(app.naviamp.domain.cache.DownloadProgressStatus.Completed(request.label, null))
        return NaviampCoreDownloadTransferResult(true)
    }
}

private class DownloadsTestKeep(
    initialFavoritesPolicy: Boolean,
    initialPlaylistPolicy: Boolean,
) : NaviampCoreKeepDownloadedPort {
    private val policies = mutableListOf<KeepDownloadedCollectionPolicy>()
    private val saved = mutableMapOf<String, PersistedDownloadJob>()
    /** The server's rows are gone, so saving anything for it fails as the database would. */
    var sourceDeleted = false
        set(value) {
            field = value
            if (value) { saved.clear(); policies.clear() }
        }
    private fun requireSource() = check(!sourceDeleted) { "FOREIGN KEY constraint failed" }
    var reconciledTracks = emptyList<Track>()
    var lastReconciledPolicy: KeepDownloadedCollectionPolicy? = null
    init {
        if (initialFavoritesPolicy) policies += favoritePolicy()
        if (initialPlaylistPolicy) policies += playlistPolicy()
    }

    override fun savedJobs(sourceId: String) = saved.values.filter { it.sourceId == sourceId }
    override fun saveJob(job: PersistedDownloadJob) { requireSource(); saved[job.job.id] = job }
    override fun deleteJob(sourceId: String, jobId: String) { requireSource(); saved.remove(jobId) }

    override fun policies(sourceId: String) = policies.toList()
    override fun toggle(policy: KeepDownloadedCollectionPolicy): NaviampKeepDownloadedToggleResult {
        val existing = policies.removeAll { it.kind == policy.kind && it.collectionId == policy.collectionId }
        return if (existing) NaviampKeepDownloadedToggleResult.Disabled else NaviampKeepDownloadedToggleResult.Enable
    }
    override fun reconcile(
        policy: KeepDownloadedCollectionPolicy,
        tracks: List<Track>,
    ): NaviampKeepDownloadedReconciliationApplication {
        requireSource()
        if (policies.none { it.kind == policy.kind && it.collectionId == policy.collectionId }) policies += policy
        reconciledTracks = tracks
        lastReconciledPolicy = policy
        return NaviampKeepDownloadedReconciliationApplication(
            tracksToDownload = tracks,
            keepingCollection = policy.name,
            upToDateCollection = null,
            refreshDownloads = false,
        )
    }
}

private class DownloadsTestProvider : MediaProvider {
    override val id = ProviderId("downloads")
    override val displayName = "Downloads"
    override var capabilities = ProviderCapabilities(false, false, false, false, false)
    val added = mutableListOf<String>()
    val created = mutableListOf<String>()
    var playlistTracks = emptyList<Track>()
    var collectionTracks = emptyList<Track>()
    var collectionAlbums = listOf(Album(AlbumId("album"), "Album", "Artist", null, null))
    var favoriteCollectionAlbums = emptyList<Album>()

    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<Album>()
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("Not used")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("Not used")
    override suspend fun albumTracksPage(albumId: AlbumId, request: MediaPageRequest) =
        request.toMediaPage(collectionTracks.drop(request.offset).take(request.limit))
    override suspend fun artistAlbumsPage(artistId: ArtistId, request: MediaPageRequest) =
        request.toMediaPage(collectionAlbums.drop(request.offset).take(request.limit))
    override suspend fun favoriteAlbumsPage(request: MediaPageRequest) =
        request.toMediaPage(favoriteCollectionAlbums.drop(request.offset).take(request.limit))
    override suspend fun artists(limit: Int) = emptyList<Artist>()
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun search(query: String, limit: Int) = MediaSearchResults()
    override suspend fun favoriteTracks(limit: Int) = listOf(downloadTrack("favorite"))
    var beforePlaylistTracks: suspend () -> Unit = {}
    override suspend fun playlistTracks(playlistId: String): List<Track> {
        beforePlaylistTracks()
        return playlistTracks
    }
    override suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) {
        added += "$playlistId:${trackIds.joinToString(",") { it.value }}"
    }
    override suspend fun createPlaylist(name: String, trackIds: List<TrackId>): Playlist {
        created += "$name:${trackIds.joinToString(",") { it.value }}"
        return Playlist("created", name, trackIds.size)
    }
    override suspend fun streamUrl(request: StreamRequest) = "https://stream.example"
    override fun coverArtUrl(coverArtId: String) = "https://art.example/$coverArtId"
}

private fun favoritePolicy() = KeepDownloadedCollectionPolicy(
    sourceId = "source",
    kind = KeepDownloadedCollectionKind.Favorites,
    collectionId = "favorite-tracks",
    name = "Favorite tracks",
)

private fun playlistPolicy() = KeepDownloadedCollectionPolicy(
    sourceId = "source",
    kind = KeepDownloadedCollectionKind.Playlist,
    collectionId = "playlist",
    name = "Playlist",
)

private fun downloadTrack(id: String) = Track(
    id = TrackId(id),
    title = id,
    artistName = "Artist",
    albumTitle = "Album",
    durationSeconds = 180,
    coverArtId = id,
    audioInfo = null,
    replayGain = null,
)

private fun NaviampCoreStateStore.markDeleting(sourceIds: Set<String>) =
    updateShell { it.copy(connectionSettings = it.connectionSettings.copy(deletingSourceIds = sourceIds)) }
