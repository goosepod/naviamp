package app.naviamp.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Menu text: a shared translated resource, or text the caller already resolved in the selected language. */
sealed interface NaviampLabel {
    data class Resource(val resource: StringResource) : NaviampLabel
    data class Resolved(val text: String) : NaviampLabel
}

@Composable
fun NaviampLabel.resolve(): String = when (this) {
    is NaviampLabel.Resource -> stringResource(resource)
    is NaviampLabel.Resolved -> text
}

enum class NaviampAction(
    val labelResource: StringResource,
    val icon: ImageVector,
) {
    StartTrackRadio(Res.string.tv_start_radio, NaviampTransportIcons.Radio),
    PlayTrackRadioNext(Res.string.action_play_track_radio_next, NaviampIcons.Player),
    AddTrackRadioToQueue(Res.string.action_add_track_radio_to_queue, NaviampIcons.Queue),
    StartAlbumRadio(Res.string.tv_start_radio, NaviampTransportIcons.Radio),
    StartArtistRadio(Res.string.tv_start_radio, NaviampTransportIcons.Radio),
    PlaySomethingNew(Res.string.something_new_title, NaviampIcons.Turntable),
    DownloadTrack(Res.string.playlist_item_download, NaviampIcons.Downloads),
    DownloadAlbum(Res.string.action_download_album, NaviampIcons.Downloads),
    DownloadPlaylist(Res.string.playlists_download, NaviampIcons.Downloads),
    KeepPlaylistDownloaded(Res.string.download_keep_collection, NaviampIcons.Downloads),
    RemoveDownload(Res.string.action_remove_download, NaviampIcons.Trash),
    PlayNext(Res.string.action_play_after_current_group, NaviampIcons.Player),
    PlayNextTrack(Res.string.action_play_immediately_next, NaviampIcons.Player),
    AddToQueue(Res.string.playlist_item_add_queue, NaviampIcons.Queue),
    RemoveFromQueue(Res.string.action_remove_from_queue, NaviampIcons.Trash),
    AddToPlaylist(Res.string.action_add_to_playlist, NaviampIcons.Playlist),
    SaveQueueAsPlaylist(Res.string.action_save_queue_as_playlist, NaviampIcons.Playlist),
    EmptyQueue(Res.string.action_empty_queue, NaviampIcons.Trash),
    SleepTimer(Res.string.action_sleep_timer, NaviampIcons.Clock),
    AddPlaylistToPlaylist(Res.string.playlists_add_to_playlist, NaviampIcons.Playlist),
    RenamePlaylist(Res.string.playlists_rename_title, NaviampIcons.Edit),
    EditSmartPlaylist(Res.string.playlists_edit_smart, NaviampIcons.Brain),
    DuplicateSmartPlaylist(Res.string.playlists_duplicate_smart, NaviampIcons.Duplicate),
    DeletePlaylist(Res.string.playlists_delete_title, NaviampIcons.Trash),
    EditStation(Res.string.connection_edit_station, NaviampIcons.Edit),
    DeleteStation(Res.string.tv_delete_station, NaviampIcons.Trash),
    TrackDetails(Res.string.playlist_item_details, NaviampIcons.Info),
    ToggleFavorite(Res.string.tv_favorite, NaviampTransportIcons.Heart),
    GoToAlbum(Res.string.playlist_item_go_album, NaviampIcons.Album),
    GoToArtist(Res.string.playlist_item_go_artist, NaviampIcons.Artist),
    ShowLyrics(Res.string.action_show_lyrics, NaviampTransportIcons.Lyrics),
    HideLyrics(Res.string.action_hide_lyrics, NaviampTransportIcons.Lyrics),
    ShowVisualizer(Res.string.action_show_visualizer, NaviampTransportIcons.Visualizer),
    ChangeVisualizer(Res.string.action_change_visualizer, NaviampTransportIcons.Visualizer),
    HideVisualizer(Res.string.action_show_album_art, NaviampIcons.Album),
    TrackPreference(Res.string.action_track_preference, NaviampTransportIcons.Heart),
    ;

    val label: NaviampLabel get() = NaviampLabel.Resource(labelResource)
}

data class NaviampActionSpec(
    val action: NaviampAction,
    val label: NaviampLabel = action.label,
    val icon: ImageVector = action.icon,
    val enabled: Boolean = true,
)

fun trackRowActions(
    canStartRadio: Boolean = false,
    canDownload: Boolean = false,
    canAddToQueue: Boolean = false,
    canAddToPlaylist: Boolean = false,
    canToggleFavorite: Boolean = false,
    favoriteActive: Boolean = false,
    hasAlbum: Boolean = false,
    hasArtist: Boolean = false,
    canShowDetails: Boolean = true,
    playAfterCurrentGroupLabel: String? = null,
    playImmediatelyNextLabel: String? = null,
): List<NaviampActionSpec> =
    listOfNotNull(
        NaviampAction.PlayNext.takeIf { canAddToQueue }?.toSpec(label = playAfterCurrentGroupLabel.orLabel(NaviampAction.PlayNext)),
        NaviampAction.PlayNextTrack.takeIf { canAddToQueue }?.toSpec(label = playImmediatelyNextLabel.orLabel(NaviampAction.PlayNextTrack)),
        NaviampAction.StartTrackRadio.takeIf { canStartRadio }?.toSpec(),
        NaviampAction.PlayTrackRadioNext.takeIf { canStartRadio }?.toSpec(),
        NaviampAction.AddTrackRadioToQueue.takeIf { canStartRadio }?.toSpec(),
        NaviampAction.DownloadTrack.takeIf { canDownload }?.toSpec(),
        NaviampAction.AddToQueue.takeIf { canAddToQueue }?.toSpec(),
        NaviampAction.AddToPlaylist.takeIf { canAddToPlaylist }?.toSpec(),
        NaviampAction.ToggleFavorite.takeIf { canToggleFavorite }?.toSpec(
            label = NaviampLabel.Resource(if (favoriteActive) Res.string.playlist_item_unfavorite else Res.string.tv_favorite),
        ),
        NaviampAction.GoToAlbum.takeIf { hasAlbum }?.toSpec(),
        NaviampAction.GoToArtist.takeIf { hasArtist }?.toSpec(),
        NaviampAction.TrackDetails.takeIf { canShowDetails }?.toSpec(),
    )

fun queueRowActions(
    playAfterCurrentGroupLabel: String? = null,
    playImmediatelyNextLabel: String? = null,
): List<NaviampActionSpec> =
    listOf(
        NaviampAction.PlayNext.toSpec(label = playAfterCurrentGroupLabel.orLabel(NaviampAction.PlayNext)),
        NaviampAction.PlayNextTrack.toSpec(label = playImmediatelyNextLabel.orLabel(NaviampAction.PlayNextTrack)),
        NaviampAction.StartTrackRadio.toSpec(),
        NaviampAction.PlayTrackRadioNext.toSpec(),
        NaviampAction.AddTrackRadioToQueue.toSpec(),
        NaviampAction.DownloadTrack.toSpec(),
        NaviampAction.AddToPlaylist.toSpec(),
        NaviampAction.GoToArtist.toSpec(),
        NaviampAction.GoToAlbum.toSpec(),
    )

fun upNextQueueRowActions(
    playAfterCurrentGroupLabel: String? = null,
    playImmediatelyNextLabel: String? = null,
): List<NaviampActionSpec> =
    listOf(NaviampAction.RemoveFromQueue.toSpec()) + queueRowActions(
        playAfterCurrentGroupLabel,
        playImmediatelyNextLabel,
    )

fun relatedTrackRowActions(
    playAfterCurrentGroupLabel: String? = null,
    playImmediatelyNextLabel: String? = null,
): List<NaviampActionSpec> =
    listOf(
        NaviampAction.AddToQueue.toSpec(),
    ) + queueRowActions(playAfterCurrentGroupLabel, playImmediatelyNextLabel)

fun albumRowActions(
    canStartRadio: Boolean = false,
    canDownload: Boolean = false,
    canAddToQueue: Boolean = false,
    canAddToPlaylist: Boolean = false,
    canFavorite: Boolean = false,
    favoriteActive: Boolean = false,
): List<NaviampActionSpec> =
    listOfNotNull(
        NaviampAction.StartAlbumRadio.takeIf { canStartRadio }?.toSpec(),
        NaviampAction.DownloadAlbum.takeIf { canDownload }?.toSpec(),
        NaviampAction.AddToQueue.takeIf { canAddToQueue }?.toSpec(),
        NaviampAction.AddToPlaylist.takeIf { canAddToPlaylist }?.toSpec(),
        NaviampAction.ToggleFavorite.takeIf { canFavorite }?.toSpec(
            label = NaviampLabel.Resource(if (favoriteActive) Res.string.action_remove_album_favorite else Res.string.action_favorite_album),
        ),
    )

fun artistRowActions(
    canStartRadio: Boolean = false,
    canAddToQueue: Boolean = false,
    canAddToPlaylist: Boolean = false,
    canFavorite: Boolean = false,
    favoriteActive: Boolean = false,
): List<NaviampActionSpec> =
    listOfNotNull(
        NaviampAction.StartArtistRadio.takeIf { canStartRadio }?.toSpec(),
        NaviampAction.AddToQueue.takeIf { canAddToQueue }?.toSpec(),
        NaviampAction.AddToPlaylist.takeIf { canAddToPlaylist }?.toSpec(),
        NaviampAction.ToggleFavorite.takeIf { canFavorite }?.toSpec(
            label = NaviampLabel.Resource(if (favoriteActive) Res.string.action_remove_artist_favorite else Res.string.action_favorite_artist),
        ),
    )

fun NaviampAction.artistMediaCommandOrNull(): NaviampArtistMediaCommand? =
    when (this) {
        NaviampAction.StartArtistRadio -> NaviampArtistMediaCommand.StartRadio
        NaviampAction.AddToQueue -> NaviampArtistMediaCommand.AddToQueue
        NaviampAction.ToggleFavorite -> NaviampArtistMediaCommand.ToggleFavorite
        else -> null
    }

fun NaviampAction.albumMediaCommandOrNull(): NaviampArtistAlbumCommand? =
    when (this) {
        NaviampAction.StartAlbumRadio -> NaviampArtistAlbumCommand.StartRadio
        NaviampAction.DownloadAlbum -> NaviampArtistAlbumCommand.Download
        NaviampAction.AddToQueue -> NaviampArtistAlbumCommand.AddToQueue
        NaviampAction.ToggleFavorite -> NaviampArtistAlbumCommand.ToggleFavorite
        else -> null
    }

fun playlistRowActions(
    canDownload: Boolean = false,
    canKeepDownloaded: Boolean = false,
    keepDownloadedActive: Boolean = false,
    canAddToQueue: Boolean = false,
    canAddToPlaylist: Boolean = false,
    canRename: Boolean = false,
    canEditSmartPlaylist: Boolean = false,
    canDuplicateSmartPlaylist: Boolean = false,
    duplicateSmartPlaylistLabel: String? = null,
    canDelete: Boolean = false,
): List<NaviampActionSpec> =
    listOfNotNull(
        NaviampAction.DownloadPlaylist.takeIf { canDownload }?.toSpec(),
        NaviampAction.KeepPlaylistDownloaded.takeIf { canKeepDownloaded }?.toSpec(
            label = NaviampLabel.Resource(if (keepDownloadedActive) Res.string.download_stop_keeping_collection else Res.string.download_keep_collection),
        ),
        NaviampAction.AddToQueue.takeIf { canAddToQueue }?.toSpec(),
        NaviampAction.AddPlaylistToPlaylist.takeIf { canAddToPlaylist }?.toSpec(),
        NaviampAction.RenamePlaylist.takeIf { canRename }?.toSpec(),
        NaviampAction.EditSmartPlaylist.takeIf { canEditSmartPlaylist }?.toSpec(),
        NaviampAction.DuplicateSmartPlaylist.takeIf { canDuplicateSmartPlaylist }?.toSpec(label = duplicateSmartPlaylistLabel.orLabel(NaviampAction.DuplicateSmartPlaylist)),
        NaviampAction.DeletePlaylist.takeIf { canDelete }?.toSpec(),
    )

fun downloadRowActions(
    canRemove: Boolean = true,
    canAddToPlaylist: Boolean = true,
): List<NaviampActionSpec> =
    listOfNotNull(
        NaviampAction.RemoveDownload.takeIf { canRemove }?.toSpec(),
        NaviampAction.AddToPlaylist.takeIf { canAddToPlaylist }?.toSpec(),
    )

fun stationRowActions(
    canEdit: Boolean = false,
    canDelete: Boolean = false,
): List<NaviampActionSpec> =
    listOfNotNull(
        NaviampAction.EditStation.takeIf { canEdit }?.toSpec(),
        NaviampAction.DeleteStation.takeIf { canDelete }?.toSpec(),
    )

fun nowPlayingTrackMenuActions(
    visualizerAvailable: Boolean,
    isLive: Boolean,
    hasDetails: Boolean,
    canAddToPlaylist: Boolean,
    canSaveQueueAsPlaylist: Boolean,
    canEmptyQueue: Boolean,
    sleepTimerLabel: String?,
    canStartRadio: Boolean = false,
    detailsLabel: String? = null,
    canPlaySomethingNew: Boolean = false,
): List<NaviampActionSpec> =
    listOfNotNull(
        NaviampAction.StartTrackRadio.takeIf { canStartRadio && !isLive }?.toSpec(),
        NaviampAction.PlaySomethingNew.takeIf { canPlaySomethingNew }?.toSpec(),
        NaviampAction.ChangeVisualizer.toSpec(enabled = visualizerAvailable),
        NaviampAction.DownloadTrack.toSpec(enabled = !isLive),
        NaviampAction.TrackDetails.toSpec(label = detailsLabel.orLabel(NaviampAction.TrackDetails), enabled = hasDetails),
        NaviampAction.GoToAlbum.toSpec(enabled = !isLive),
        NaviampAction.GoToArtist.toSpec(enabled = !isLive),
        NaviampAction.AddToPlaylist.toSpec(enabled = canAddToPlaylist),
        NaviampAction.SaveQueueAsPlaylist.toSpec(enabled = canSaveQueueAsPlaylist),
        NaviampAction.EmptyQueue.toSpec(enabled = canEmptyQueue),
        NaviampAction.SleepTimer.toSpec(label = sleepTimerLabel.orLabel(NaviampAction.SleepTimer)),
    )

private fun String?.orLabel(action: NaviampAction): NaviampLabel = this?.let(NaviampLabel::Resolved) ?: action.label

fun NaviampAction.toSpec(
    label: NaviampLabel = this.label,
    enabled: Boolean = true,
): NaviampActionSpec =
    NaviampActionSpec(action = this, label = label, icon = icon, enabled = enabled)

/** Every resource a catalog label can name, including the toggled favorite and download variants. */
private val naviampActionLabelResources: List<StringResource> = NaviampAction.entries.map { it.labelResource } + listOf(
    Res.string.playlist_item_unfavorite,
    Res.string.action_favorite_album, Res.string.action_remove_album_favorite,
    Res.string.action_favorite_artist, Res.string.action_remove_artist_favorite,
    Res.string.download_stop_keeping_collection,
)

/** Resolves catalog labels in the selected language from code that builds menus outside composition. */
@Composable
fun rememberNaviampLabelText(): (NaviampLabel) -> String {
    val texts = naviampActionLabelResources.distinct().associateWith { stringResource(it) }
    return { label ->
        when (label) {
            is NaviampLabel.Resource -> texts[label.resource] ?: error("Unregistered catalog label: ${label.resource.key}")
            is NaviampLabel.Resolved -> label.text
        }
    }
}
