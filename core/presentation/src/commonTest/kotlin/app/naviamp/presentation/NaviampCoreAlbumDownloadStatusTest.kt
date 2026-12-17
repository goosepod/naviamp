package app.naviamp.presentation

import app.naviamp.app.NaviampConnectionPhase
import app.naviamp.app.NaviampConnectionRuntimeState
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.DownloadJobUpdate
import app.naviamp.domain.cache.DownloadStorageLimitExceededMessage
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.ui.NaviampAlbumDetailActionRequest
import app.naviamp.ui.NaviampAlbumDetailCommand
import app.naviamp.ui.NaviampArtistAlbumCommand
import app.naviamp.ui.NaviampLabel
import app.naviamp.ui.albumActionRequest
import app.naviamp.ui.toSharedMediaItemUi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** An album downloaded from its page says there how the download ended when it needs saying. */
@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreAlbumDownloadStatusTest {
    private val fake = FakeCoreMediaProvider()

    /** The fake album with three tracks, so a partial save has a count to report. */
    private val provider = object : MediaProvider by fake {
        override suspend fun album(albumId: AlbumId) = AlbumDetails(fake.album, listOf(
            fake.track,
            fake.track.copy(id = TrackId("core-track-2")),
            fake.track.copy(id = TrackId("core-track-3")),
        ))
    }

    private fun TestScope.core(transfer: NaviampCoreDownloadTransferPort): NaviampCore {
        val defaults = fakeCoreServices(provider)
        val initial = NaviampCoreInitialState().let { state ->
            state.copy(
                connection = NaviampConnectionRuntimeState(phase = NaviampConnectionPhase.Connected, sourceId = "source"),
                product = state.product.copy(shell = state.product.shell.copy(
                    connectionSettings = state.product.shell.connectionSettings.copy(currentSourceId = "source"))),
            )
        }
        return NaviampCore.create(this, defaults.copy(downloads = defaults.downloads.copy(transfer = transfer)), initial,
            onAsyncFailure = { command, cause -> throw IllegalStateException("Core command failed: $command", cause) })
    }

    private val item = fake.album.toSharedMediaItemUi({ null })

    private suspend fun NaviampCore.openAlbum() =
        execute(NaviampCoreCommand.Media.ItemAction(item.albumActionRequest(NaviampArtistAlbumCommand.Select)))

    private suspend fun NaviampCore.downloadAlbum() =
        execute(NaviampCoreCommand.Detail.Album(NaviampAlbumDetailActionRequest(item, NaviampAlbumDetailCommand.Download)))

    private fun stoppedAfter(saved: Int) = NaviampCoreDownloadTransferPort { request, _, update ->
        update(DownloadJobUpdate.Started)
        request.tracks.take(saved).forEach { update(DownloadJobUpdate.TrackCompleted(it.id.value)) }
        update(DownloadJobUpdate.Failed(request.tracks[saved].id.value, DownloadStorageLimitExceededMessage))
        NaviampCoreDownloadTransferResult(refreshDownloads = false)
    }

    @Test fun aPartialSaveStoppedByTheStorageLimitSaysHowManyTracksWereSavedOnTheAlbum() = runTest {
        val core = core(stoppedAfter(saved = 2))
        core.openAlbum()
        advanceUntilIdle()

        core.downloadAlbum()
        advanceUntilIdle()

        assertEquals(NaviampLabel.Resolved("Core Album: the download storage limit was reached. Saved: 2 of 3."),
            core.state.value.shell.albumDetail.downloadStatus)
        core.close()
    }

    @Test fun theResultStaysWithTheAlbumWhenItIsOpenedAgainLater() = runTest {
        val core = core(stoppedAfter(saved = 0))
        core.openAlbum()
        advanceUntilIdle()
        core.downloadAlbum()
        advanceUntilIdle()
        core.execute(NaviampCoreCommand.Media.ItemAction(fake.playlist.toSharedMediaItemUi(coverArtUrl = { null }).let {
            app.naviamp.ui.NaviampMediaItemActionRequest(it,
                app.naviamp.ui.NaviampMediaItemCommand.Playlist(app.naviamp.ui.NaviampPlaylistMediaCommand.Select))
        }))
        advanceUntilIdle()

        core.openAlbum()
        advanceUntilIdle()

        assertEquals(NaviampLabel.Resolved("Could not download Core Album. The download storage limit was reached."),
            core.state.value.shell.albumDetail.downloadStatus)
        core.close()
    }

    @Test fun aCompletedDownloadLeavesNoNotice() = runTest {
        val core = core(NaviampCoreDownloadTransferPort { _, _, update ->
            update(DownloadJobUpdate.Completed)
            NaviampCoreDownloadTransferResult(refreshDownloads = false)
        })
        core.openAlbum()
        advanceUntilIdle()

        core.downloadAlbum()
        advanceUntilIdle()

        assertNull(core.state.value.shell.albumDetail.downloadStatus)
        core.close()
    }
}
