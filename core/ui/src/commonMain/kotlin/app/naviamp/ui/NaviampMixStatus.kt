package app.naviamp.ui

import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.StringResource

/**
 * What the artist, album, genre and Sonic mix builders report, worded by the UI in the selected language.
 * Names are artist, album or genre names; a provider's own failure message is shown as it is.
 */
sealed class NaviampMixStatus(
    private val resource: () -> StringResource,
    private val providerMessage: String? = null,
    private val arguments: List<Any> = emptyList(),
) : NaviampLabel.Status {
    override val label: NaviampLabel
        get() = providerMessageOr(providerMessage) { NaviampLabel.Resource(resource(), arguments) }

    /** Mixes are built from the server catalog, so they wait for a connection while offline. */
    data object ServerRequiredOffline : NaviampMixStatus({ Res.string.offline_playlist_action_unavailable })
    data object NoArtistSuggestions : NaviampMixStatus({ Res.string.mix_status_no_artist_suggestions })
    data object NoArtistsMatched : NaviampMixStatus({ Res.string.mix_status_no_artists_matched })
    data class ArtistsLoadFailed(val message: String? = null) : NaviampMixStatus({ Res.string.mix_status_artists_failed }, message)
    data object ArtistUnavailable : NaviampMixStatus({ Res.string.mix_status_artist_unavailable })
    data class LoadingSongs(val name: String) : NaviampMixStatus({ Res.string.mix_status_loading_songs }, arguments = listOf(name))
    data class PopularSongsNotMatched(val artist: String) :
        NaviampMixStatus({ Res.string.mix_status_popular_not_matched }, arguments = listOf(artist))
    data class SongsLoadFailed(val name: String, val message: String? = null) :
        NaviampMixStatus({ Res.string.mix_status_songs_failed }, message, listOf(name))
    data class SimilarArtistsLoadFailed(val message: String? = null) : NaviampMixStatus({ Res.string.mix_status_similar_artists_failed }, message)
    data object ArtistSeedsRequired : NaviampMixStatus({ Res.string.mix_status_artist_seeds_required })
    data class ArtistMixFailed(val message: String? = null) : NaviampMixStatus({ Res.string.mix_status_artist_mix_failed }, message)

    data object NoAlbumSuggestions : NaviampMixStatus({ Res.string.mix_status_no_album_suggestions })
    data object NoAlbumsMatched : NaviampMixStatus({ Res.string.mix_status_no_albums_matched })
    data class AlbumsLoadFailed(val message: String? = null) : NaviampMixStatus({ Res.string.mix_status_albums_failed }, message)
    data object AlbumUnavailable : NaviampMixStatus({ Res.string.mix_status_album_unavailable })
    data class NoTracks(val name: String) : NaviampMixStatus({ Res.string.status_no_tracks_returned }, arguments = listOf(name))
    data class RelatedAlbumsLoadFailed(val message: String? = null) : NaviampMixStatus({ Res.string.mix_status_related_albums_failed }, message)
    data object AlbumSeedsRequired : NaviampMixStatus({ Res.string.mix_status_album_seeds_required })
    data class AlbumMixFailed(val message: String? = null) : NaviampMixStatus({ Res.string.mix_status_album_mix_failed }, message)

    data object NoGenresMatched : NaviampMixStatus({ Res.string.mix_status_no_genres_matched })
    data class GenresLoadFailed(val message: String? = null) : NaviampMixStatus({ Res.string.mix_status_genres_failed }, message)
    data object GenreUnavailable : NaviampMixStatus({ Res.string.mix_status_genre_unavailable })
    data object GenreGroupUnavailable : NaviampMixStatus({ Res.string.mix_status_genre_group_unavailable })
    data object GenreRequired : NaviampMixStatus({ Res.string.mix_status_genre_required })
    data class GenreMixFailed(val message: String? = null) : NaviampMixStatus({ Res.string.mix_status_genre_mix_failed }, message)

    data object TrackUnavailable : NaviampMixStatus({ Res.string.status_track_unavailable })
    data object EnterTrackSearch : NaviampMixStatus({ Res.string.sonic_status_enter_search })
    data object SearchingTracks : NaviampMixStatus({ Res.string.sonic_status_searching })
    data object NoMatchingTracks : NaviampMixStatus({ Res.string.sonic_status_no_matches })
    data class TrackSearchFailed(val message: String? = null) : NaviampMixStatus({ Res.string.sonic_status_search_failed }, message)
    data object ChooseTwoTracks : NaviampMixStatus({ Res.string.sonic_status_choose_two_tracks })
    data object FindingPath : NaviampMixStatus({ Res.string.sonic_path_finding })
    data object PathEmpty : NaviampMixStatus({ Res.string.sonic_status_path_empty })
    data class PathFailed(val message: String? = null) : NaviampMixStatus({ Res.string.sonic_status_path_failed }, message)
    data object ChooseTwoSeeds : NaviampMixStatus({ Res.string.sonic_status_choose_two_seeds })
    data object BuildingMix : NaviampMixStatus({ Res.string.sonic_status_building_mix })
    data object MixEmpty : NaviampMixStatus({ Res.string.sonic_status_mix_empty })
    data class MixFailed(val message: String? = null) : NaviampMixStatus({ Res.string.sonic_status_mix_failed }, message)
    data object BuildPathFirst : NaviampMixStatus({ Res.string.sonic_status_build_path_first })
    data object BuildMixFirst : NaviampMixStatus({ Res.string.sonic_status_build_mix_first })
    data class UsePathFailed(val message: String? = null) : NaviampMixStatus({ Res.string.sonic_status_use_path_failed }, message)
    data class UseMixFailed(val message: String? = null) : NaviampMixStatus({ Res.string.sonic_status_use_mix_failed }, message)
    data object PlaylistNameBlank : NaviampMixStatus({ Res.string.status_playlist_name_blank })
    data object SavePathDisconnected : NaviampMixStatus({ Res.string.sonic_status_save_path_disconnected })
    data object SaveMixDisconnected : NaviampMixStatus({ Res.string.sonic_status_save_mix_disconnected })
    data class SavePathFailed(val message: String? = null) : NaviampMixStatus({ Res.string.sonic_status_save_path_failed }, message)
    data class SaveMixFailed(val message: String? = null) : NaviampMixStatus({ Res.string.sonic_status_save_mix_failed }, message)
    data object SonicDisconnected : NaviampMixStatus({ Res.string.sonic_status_disconnected })
    data object SonicUnsupported : NaviampMixStatus({ Res.string.sonic_status_unsupported })
}
