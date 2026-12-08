package app.naviamp.ui

import app.naviamp.ui.generated.resources.*

/**
 * What the Playlists list and a playlist page report, worded by the UI in the selected language.
 * Names are playlist names; a provider's own failure message is shown as it is.
 */
sealed class NaviampPlaylistStatus : NaviampLabel.Status {
    data object LoadingPlaylists : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlists_status_loading)
    }
    data object ListDisconnected : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlists_status_disconnected)
    }
    data class ListLoadFailed(val providerMessage: String? = null) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.playlists_status_load_failed) }
    }
    data class Loading(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_loading_name, name)
    }
    /** Offline with no playlist downloaded. */
    data object NoneDownloadedOffline : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlists_status_none_downloaded_offline)
    }
    /** Offline, a playlist that was never downloaded cannot be opened. */
    data object DetailNotDownloadedOffline : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_not_downloaded_offline)
    }
    data object DetailDisconnected : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_disconnected)
    }
    data class DetailLoadFailed(val providerMessage: String? = null) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.playlist_status_load_failed) }
    }
    data object Connected : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_connected)
    }
    data class DownloadStarting(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_download_starting, name)
    }
    data object DownloadStarted : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_download_started)
    }
    data class AddedTracks(val count: Int, val playlist: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampPluralLabel(Res.plurals.playlist_status_added_tracks, count, count, playlist)
    }
    data class Created(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_playlist_created, name)
    }
    data class Copied(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_copied, name)
    }
    data object Renamed : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_renamed)
    }
    data object Deleted : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_deleted)
    }
    data class ActionFailed(val providerMessage: String? = null) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.playlist_status_action_failed) }
    }
    data class Updating(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_updating_name, name)
    }
    data object Updated : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_updated)
    }
    data class UpdateFailed(val providerMessage: String? = null) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.playlist_status_update_failed) }
    }
    data class Saving(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_saving_name, name)
    }
    data class Saved(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_saved_name, name)
    }
    data class SmartSaved(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_smart_saved, name)
    }
    data class SmartSaveFailed(val providerMessage: String? = null) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() =
            providerMessageOr(providerMessage) { naviampLabel(Res.string.playlist_status_smart_save_failed) }
    }
    data class SmartUpdated(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_smart_updated, name)
    }
    data class SmartUpdateFailed(val providerMessage: String? = null) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() =
            providerMessageOr(providerMessage) { naviampLabel(Res.string.playlist_status_smart_update_failed) }
    }
    data class LoadingRules(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_loading_rules, name)
    }
    data class RulesLoadFailed(val providerMessage: String? = null) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.playlists_load_smart_failed) }
    }
    data object ConnectionRequired : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_connection_required)
    }
    data class SmartDisconnected(val action: SmartPlaylistAction) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(
            when (action) {
                SmartPlaylistAction.Save -> Res.string.playlist_status_smart_save_disconnected
                SmartPlaylistAction.Update -> Res.string.playlist_status_smart_update_disconnected
                SmartPlaylistAction.Load -> Res.string.playlist_status_smart_load_disconnected
            },
        )
    }
    data object SmartUnsupported : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.playlist_status_smart_unsupported)
    }
    data class NoTracks(val name: String) : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_no_tracks_returned, name)
    }
    data object NameBlank : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_playlist_name_blank)
    }
    data object TrackUnavailable : NaviampPlaylistStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_track_unavailable)
    }

    enum class SmartPlaylistAction { Save, Update, Load }
}

/** The smart playlist preview message when no library is connected, in the selected language. */
suspend fun smartPlaylistPreviewNoLibraryMessage(): String = naviampString(Res.string.smart_playlist_preview_no_library)

/** The smart playlist preview message when this connection cannot preview, in the selected language. */
suspend fun smartPlaylistPreviewUnavailableMessage(): String = naviampString(Res.string.smart_playlist_preview_unavailable)
