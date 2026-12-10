package app.naviamp.ui

import app.naviamp.domain.cache.DownloadBlockReason
import app.naviamp.domain.cache.DownloadProgressStatus
import app.naviamp.domain.cache.DownloadStorageLimitExceededMessage
import app.naviamp.ui.generated.resources.*

/**
 * The outcome Core reports on the Downloads screen, worded by the UI in the selected language.
 * Names are the user's collection or track names; a provider's own failure message is shown as it is.
 */
sealed class NaviampDownloadsStatus {
    abstract val label: NaviampLabel

    data object ConnectionRequired : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_connection_required)
    }
    data object ServerRequiredOffline : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.offline_playlist_action_unavailable)
    }
    data object UpToDate : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_up_to_date)
    }
    data class RemovedMissing(val count: Int) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampPluralLabel(Res.plurals.downloads_status_removed_missing, count)
    }
    data class Deleted(val count: Int) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampPluralLabel(Res.plurals.downloads_status_deleted, count)
    }
    data object NoTracksToDownload : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_no_tracks)
    }
    data class CollectionUpToDate(val collection: NaviampDownloadsCollection) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_collection_up_to_date, collection.label)
    }
    data class StoppedKeeping(val collection: NaviampDownloadsCollection) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_stopped_keeping, collection.label)
    }
    data class KeepFailed(val collection: NaviampDownloadsCollection, val providerMessage: String? = null) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() =
            providerMessage.orLabel { naviampLabel(Res.string.downloads_status_keep_failed, collection.label) }
    }
    data class CollectionRefreshFailed(val collection: NaviampDownloadsCollection, val providerMessage: String? = null) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() =
            providerMessage.orLabel { naviampLabel(Res.string.downloads_status_collection_refresh_failed, collection.label) }
    }
    data class RefreshFailed(val providerMessage: String? = null) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = providerMessage.orLabel { naviampLabel(Res.string.downloads_status_refresh_failed) }
    }
    data class DownloadFailed(val name: String, val providerMessage: String? = null) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = providerMessage.orLabel { naviampLabel(Res.string.downloads_status_download_failed, name) }
    }
    data object TrackUnavailable : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_track_unavailable)
    }
    data object ChoosePlaylist : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_choose_playlist)
    }
    data class AddedToPlaylist(val track: String) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_added_to_playlist, track)
    }
    data class AddToPlaylistFailed(val providerMessage: String? = null) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = providerMessage.orLabel { naviampLabel(Res.string.downloads_status_add_to_playlist_failed) }
    }
    data object PlaylistNameBlank : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_playlist_name_blank)
    }
    data class PlaylistCreated(val playlist: String) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_playlist_created, playlist)
    }
    data class CreatePlaylistFailed(val providerMessage: String? = null) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = providerMessage.orLabel { naviampLabel(Res.string.downloads_status_create_playlist_failed) }
    }
    data class Removed(val track: String) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_removed, track)
    }
    data class RemoveFailed(val providerMessage: String? = null) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = providerMessage.orLabel { naviampLabel(Res.string.downloads_status_remove_failed) }
    }
    data class DeleteFailed(val providerMessage: String? = null) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = providerMessage.orLabel { naviampLabel(Res.string.downloads_status_delete_failed) }
    }
    data object JobUnavailable : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_job_unavailable)
    }
    data object JobCannotRetry : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_job_cannot_retry)
    }
    data object MobileDataDisabled : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_status_mobile_data_disabled)
    }

    /** A running download's own progress report. */
    data class Run(val progress: DownloadProgressStatus) : NaviampDownloadsStatus() {
        override val label: NaviampLabel get() = progress.label()
    }
}

private fun DownloadProgressStatus.label(): NaviampLabel {
    fun subject(label: String?): NaviampLabel =
        label?.let(NaviampLabel::Resolved) ?: naviampLabel(Res.string.downloads_collection_saved)
    return when (this) {
        is DownloadProgressStatus.Blocked -> when (reason) {
            DownloadBlockReason.MissingConnection -> NaviampDownloadsStatus.ConnectionRequired.label
            DownloadBlockReason.EmptyTracks -> naviampLabel(Res.string.downloads_status_empty, subject(label))
            DownloadBlockReason.MobileDataDisabled -> NaviampDownloadsStatus.MobileDataDisabled.label
        }
        is DownloadProgressStatus.Starting -> naviampLabel(Res.string.downloads_status_starting, subject(label))
        is DownloadProgressStatus.Progress -> naviampLabel(Res.string.downloads_status_progress, subject(label), position, total)
        is DownloadProgressStatus.Completed -> completedTracks?.let { count ->
            naviampPluralLabel(Res.plurals.downloads_status_completed_tracks, count, subject(label), count)
        } ?: naviampLabel(Res.string.downloads_status_completed, subject(label))
        is DownloadProgressStatus.Failed -> when (val failure = message) {
            DownloadStorageLimitExceededMessage -> if (completed > 0) {
                naviampLabel(Res.string.downloads_status_storage_limit_partial, subject(label), completed, total)
            } else {
                naviampLabel(Res.string.downloads_status_storage_limit)
            }
            null, "" -> naviampLabel(Res.string.downloads_status_download_failed, subject(label))
            else -> NaviampLabel.Resolved(failure)
        }
    }
}

/** The collection a keep-downloaded status is about: a named album, artist or playlist, or the Favorites set. */
sealed class NaviampDownloadsCollection {
    abstract val label: NaviampLabel

    data class Named(val name: String) : NaviampDownloadsCollection() {
        override val label: NaviampLabel get() = NaviampLabel.Resolved(name)
    }
    data object Favorites : NaviampDownloadsCollection() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.downloads_collection_favorites)
    }
}

private inline fun String?.orLabel(fallback: () -> NaviampLabel): NaviampLabel =
    this?.takeIf { it.isNotBlank() }?.let(NaviampLabel::Resolved) ?: fallback()
