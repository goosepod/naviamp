package app.naviamp.presentation

import app.naviamp.domain.Track
import app.naviamp.domain.media.inAlbumOrder
import app.naviamp.ui.SharedTrackRowActionRequest
import app.naviamp.ui.offlinePlaylistTrackNotDownloadedMessage

/** Routes every non-Now-Playing track row through the same Core-owned transaction policy. */
class NaviampCoreTrackActionController(
    private val registry: NaviampCoreMediaRegistry,
    private val media: NaviampCoreMediaTransactions,
    private val isUnavailableOfflinePlaylistTrack: (String) -> Boolean = { false },
    private val notDownloadedMessage: suspend () -> String = ::offlinePlaylistTrackNotDownloadedMessage,
    private val publishPlaylistNotice: (app.naviamp.ui.NaviampLabel) -> Unit = {},
    private val openPlaylistMembership: suspend (Track) -> Unit,
) : NaviampCoreCommandController {
    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult = when (command) {
        is NaviampCoreCommand.Media.TrackAction,
        is NaviampCoreCommand.Library.TrackAction,
        is NaviampCoreCommand.Detail.AlbumTrack,
        is NaviampCoreCommand.Detail.ArtistPopularTrack,
        is NaviampCoreCommand.Detail.PlaylistTrack,
        is NaviampCoreCommand.Home.SonicTrackAction,
        is NaviampCoreCommand.Home.RecentTrackAction,
        -> NaviampCoreImmediateCommandResult.Deferred
        else -> NaviampCoreImmediateCommandResult.Unhandled
    }

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        val albumContext = registry.albumDetails.takeIf { command is NaviampCoreCommand.Detail.AlbumTrack }
        val (request, tracks) = when (command) {
            is NaviampCoreCommand.Media.TrackAction -> command.request to registry.search.tracks
            is NaviampCoreCommand.Library.TrackAction -> command.request to registry.libraryTracks
            is NaviampCoreCommand.Detail.AlbumTrack -> command.request to albumContext?.tracks.orEmpty().inAlbumOrder()
            is NaviampCoreCommand.Detail.ArtistPopularTrack -> command.request to
                if (registry.artistPopularTracks.any { it.id.value == command.request.track.id }) {
                    registry.artistPopularTracks
                } else {
                    registry.artistAppearanceTracks
                }
            is NaviampCoreCommand.Detail.PlaylistTrack -> command.request to registry.selectedPlaylistTracks
            is NaviampCoreCommand.Home.RecentTrackAction -> command.request to registry.home.recentlyPlayedTracks
            is NaviampCoreCommand.Home.SonicTrackAction -> SharedTrackRowActionRequest(
                track = command.request.track,
                action = command.request.action,
                artistId = command.request.artistId,
                artistName = command.request.artistName,
            ) to registry.sonicRows.rows.firstOrNull { it.id.value == command.request.rowId }?.tracks.orEmpty()
            else -> return null
        }
        val index = tracks.indexOfFirst { it.id.value == request.track.id }
        val track = tracks.getOrNull(index)
        if (track == null && command is NaviampCoreCommand.Detail.PlaylistTrack &&
            isUnavailableOfflinePlaylistTrack(request.track.id)) {
            publishPlaylistNotice(app.naviamp.ui.NaviampLabel.Resolved(notDownloadedMessage()))
            return NaviampCoreCommandResult.Completed
        }
        if (track == null) {
            // The playlist page renders its own status line; other surfaces keep the shared notice.
            if (command is NaviampCoreCommand.Detail.PlaylistTrack) publishPlaylistNotice(app.naviamp.ui.NaviampPlaylistStatus.TrackUnavailable)
            else media.publish(app.naviamp.ui.NaviampStatusMessage.TrackUnavailable)
            return NaviampCoreCommandResult.Completed
        }
        when (request.action) {
            app.naviamp.ui.SharedTrackRowAction.Select -> {
                val playlistContext = registry.selectedPlaylist
                    ?.takeIf { command is NaviampCoreCommand.Detail.PlaylistTrack }
                when {
                    albumContext != null -> media.playAlbum(albumContext.album, tracks, index = index)
                    // Like the playlist's Play button, so its saved profile applies (#666).
                    // The refreshed list carries a rename before the open playlist's own copy does.
                    playlistContext != null -> media.playPlaylist(playlistContext.id,
                        registry.playlist(playlistContext.id)?.name ?: playlistContext.name, tracks, index = index)
                    else -> media.play(tracks, index)
                }
            }
            app.naviamp.ui.SharedTrackRowAction.PlayNext -> media.playNext(listOf(track))
            app.naviamp.ui.SharedTrackRowAction.PlayNextTrack -> media.playNextTrack(track)
            app.naviamp.ui.SharedTrackRowAction.StartRadio -> media.startTrackRadio(track)
            app.naviamp.ui.SharedTrackRowAction.PlayTrackRadioNext -> media.addTrackRadio(track, true)
            app.naviamp.ui.SharedTrackRowAction.AddTrackRadioToQueue -> media.addTrackRadio(track, false)
            app.naviamp.ui.SharedTrackRowAction.AddToQueue -> media.addToQueue(listOf(track))
            app.naviamp.ui.SharedTrackRowAction.Download -> media.download(track.title, listOf(track))
            app.naviamp.ui.SharedTrackRowAction.AddToPlaylist -> request.playlistChoice?.let { media.addToPlaylist(listOf(track), it) }
                ?: openPlaylistMembership(track)
            app.naviamp.ui.SharedTrackRowAction.CreatePlaylistAndAdd -> request.playlistName?.let { media.createPlaylist(listOf(track), it) }
                ?: media.publish(app.naviamp.ui.NaviampStatusMessage.PlaylistNameBlank)
            app.naviamp.ui.SharedTrackRowAction.ToggleFavorite -> media.toggleFavorite(track)
            app.naviamp.ui.SharedTrackRowAction.GoToAlbum -> media.openAlbum(track)
            app.naviamp.ui.SharedTrackRowAction.GoToArtist -> media.openArtist(track, request.artistId, request.artistName)
        }
        return NaviampCoreCommandResult.Completed
    }
}
