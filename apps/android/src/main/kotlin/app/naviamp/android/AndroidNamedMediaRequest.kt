package app.naviamp.android

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import android.support.v4.media.session.PlaybackStateCompat
import app.naviamp.domain.playback.NamedMediaHints
import app.naviamp.domain.playback.NamedMediaKind
import app.naviamp.domain.playback.VoicePlayRequest
import app.naviamp.ui.NaviampVoiceFailure

/**
 * Translates Android's media-search extras (MediaStore EXTRA_MEDIA_*) into the host-neutral request.
 * Interpretation, matching and fallbacks are Core's; only Android constants are mapped here.
 */
internal fun androidVoicePlayRequest(query: String?, extras: Bundle?): VoicePlayRequest = VoicePlayRequest(
    query = query.orEmpty(),
    hints = NamedMediaHints(
        focus = when (extras?.getString(MediaStore.EXTRA_MEDIA_FOCUS)) {
            MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE -> NamedMediaKind.Artist
            MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE -> NamedMediaKind.Album
            MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE -> NamedMediaKind.Playlist
            MediaStore.Audio.Genres.ENTRY_CONTENT_TYPE -> NamedMediaKind.Genre
            MediaStore.Audio.Media.ENTRY_CONTENT_TYPE -> NamedMediaKind.Track
            else -> null
        },
        title = extras?.getString(MediaStore.EXTRA_MEDIA_TITLE),
        artist = extras?.getString(MediaStore.EXTRA_MEDIA_ARTIST),
        album = extras?.getString(MediaStore.EXTRA_MEDIA_ALBUM),
        playlist = extras?.getString(MediaStore.EXTRA_MEDIA_PLAYLIST),
        genre = extras?.getString(MediaStore.EXTRA_MEDIA_GENRE),
    ),
)

/**
 * The request carried by an Android media-search or App Actions Activity intent, or null when the
 * intent is not a voice request. App Actions fix the media kind and deliver the name alone.
 */
internal fun androidVoicePlayRequest(intent: Intent?): VoicePlayRequest? {
    val action = intent?.action ?: return null
    if (action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
        return androidVoicePlayRequest(intent.getStringExtra(SearchManager.QUERY), intent.extras)
    }
    val kind = when (action) {
        AppActionPlayArtistRadio -> NamedMediaKind.ArtistRadio
        AppActionPlayArtist -> NamedMediaKind.Artist
        AppActionPlayAlbum -> NamedMediaKind.Album
        AppActionPlayPlaylist -> NamedMediaKind.Playlist
        else -> return null
    }
    return VoicePlayRequest(intent.getStringExtra(AppActionMediaName).orEmpty(), structuredKind = kind)
}

/** MediaSession error codes that Android Auto and assistants understand for a failed request. */
internal fun NaviampVoiceFailure.androidPlaybackErrorCode(): Int = when (this) {
    NaviampVoiceFailure.Unsupported, NaviampVoiceFailure.NotMusic -> PlaybackStateCompat.ERROR_CODE_NOT_SUPPORTED
    else -> PlaybackStateCompat.ERROR_CODE_APP_ERROR
}

internal const val AppActionPlayArtistRadio = "app.naviamp.android.action.PLAY_ARTIST_RADIO"
internal const val AppActionPlayArtist = "app.naviamp.android.action.PLAY_ARTIST"
internal const val AppActionPlayAlbum = "app.naviamp.android.action.PLAY_ALBUM"
internal const val AppActionPlayPlaylist = "app.naviamp.android.action.PLAY_PLAYLIST"
internal const val AppActionMediaName = "app.naviamp.android.extra.MEDIA_NAME"
