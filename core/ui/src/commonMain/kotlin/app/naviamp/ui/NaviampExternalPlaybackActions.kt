package app.naviamp.ui

import app.naviamp.ui.generated.resources.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Common vocabulary for native media surfaces; hosts only map native IDs and icons. */
enum class NaviampExternalPlaybackAction {
    StartRadio, Favorite, Unfavorite, ShuffleOn, ShuffleOff, RepeatOff, RepeatQueue, RepeatTrack,
}

/** Standard transport buttons that a native surface labels itself, such as notification actions. */
enum class NaviampExternalTransportLabel { Play, Pause, Previous, Next }

data class NaviampExternalPlaybackLabels(
    val queueTitle: String,
    val actions: Map<NaviampExternalPlaybackAction, String>,
    val transport: Map<NaviampExternalTransportLabel, String> = emptyMap(),
    val playback: String = "",
    /** Describes the playback notification channel in the system's notification settings. */
    val notificationChannelDescription: String = "",
)

/** Section titles and subtitles a native media browser, such as Android Auto, shows at its root. */
data class NaviampExternalBrowseLabels(
    val playlists: String,
    val playlistsSubtitle: String,
    val recentTracks: String,
    val recentTracksSubtitle: String,
    val radio: String,
    val radioSubtitle: String,
    val recentAlbums: String,
    val recentAlbumsSubtitle: String,
    val queue: String,
    val queueSubtitle: String,
    val nowPlaying: String,
    val nowPlayingSubtitle: String,
)

/** Resolved on every request, so the root follows the selected language and the queue's size. */
suspend fun loadNaviampExternalBrowseLabels(queueSize: Int) = NaviampExternalBrowseLabels(
    playlists = naviampString(Res.string.playlists_title),
    playlistsSubtitle = naviampString(Res.string.external_browse_playlists_subtitle),
    recentTracks = naviampString(Res.string.tv_home_recently_played),
    recentTracksSubtitle = naviampString(Res.string.external_browse_recent_tracks_subtitle),
    radio = naviampString(Res.string.settings_experience_related_tracks_title),
    radioSubtitle = naviampString(Res.string.tv_home_stations),
    recentAlbums = naviampString(Res.string.home_recent_albums),
    recentAlbumsSubtitle = naviampString(Res.string.external_browse_recent_albums_subtitle),
    queue = naviampString(Res.string.player_queue),
    queueSubtitle = naviampPluralString(Res.plurals.tv_track_count, queueSize, queueSize),
    nowPlaying = naviampString(Res.string.tv_now_playing_uppercase),
    nowPlayingSubtitle = naviampString(Res.string.external_browse_now_playing_subtitle),
)

/** Reuses the maintained shared translations rather than introducing host-owned copy. */
suspend fun loadNaviampExternalPlaybackLabels(): NaviampExternalPlaybackLabels {
    val shuffle = naviampString(Res.string.transport_shuffle)
    return NaviampExternalPlaybackLabels(
        queueTitle = naviampString(Res.string.player_queue),
        actions = mapOf(
            NaviampExternalPlaybackAction.StartRadio to naviampString(Res.string.tv_start_radio),
            NaviampExternalPlaybackAction.Favorite to naviampString(Res.string.tv_favorite),
            NaviampExternalPlaybackAction.Unfavorite to naviampString(Res.string.playlist_item_unfavorite),
            NaviampExternalPlaybackAction.ShuffleOn to naviampString(Res.string.radio_status, shuffle, naviampString(Res.string.common_enabled)),
            NaviampExternalPlaybackAction.ShuffleOff to naviampString(Res.string.radio_status, shuffle, naviampString(Res.string.common_off)),
            NaviampExternalPlaybackAction.RepeatOff to naviampString(Res.string.tv_repeat_off),
            NaviampExternalPlaybackAction.RepeatQueue to naviampString(Res.string.tv_repeat_all),
            NaviampExternalPlaybackAction.RepeatTrack to naviampString(Res.string.tv_repeat_one),
        ),
        transport = mapOf(
            NaviampExternalTransportLabel.Play to naviampString(Res.string.transport_play),
            NaviampExternalTransportLabel.Pause to naviampString(Res.string.transport_pause),
            NaviampExternalTransportLabel.Previous to naviampString(Res.string.transport_previous),
            NaviampExternalTransportLabel.Next to naviampString(Res.string.transport_next),
        ),
        playback = naviampString(Res.string.settings_category_playback_title),
        notificationChannelDescription = naviampString(Res.string.external_playback_channel_description),
    )
}

/** Labels for the selected language now, and again after every language change. */
fun naviampExternalPlaybackLabelUpdates(
    load: suspend () -> NaviampExternalPlaybackLabels = ::loadNaviampExternalPlaybackLabels,
): Flow<NaviampExternalPlaybackLabels> = NaviampResourceLanguage.selected.map { load() }
