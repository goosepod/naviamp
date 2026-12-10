package app.naviamp.ui

import app.naviamp.domain.media.ArtistPopularTracksStatus
import app.naviamp.domain.media.SimilarArtistsStatus
import app.naviamp.ui.generated.resources.*

/**
 * What an album or artist page reports, worded by the UI in the selected language.
 * Names are album or artist names; a provider's own failure message is shown as it is.
 */
sealed class NaviampMediaDetailStatus : NaviampLabel.Status {
    data class Loading(val name: String) : NaviampMediaDetailStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_loading_name, name)
    }
    data object Connected : NaviampMediaDetailStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_connected)
    }
    data object AlbumDisconnected : NaviampMediaDetailStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.album_status_disconnected)
    }
    data class AlbumLoadFailed(val providerMessage: String? = null) : NaviampMediaDetailStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.album_status_load_failed) }
    }
    data object ArtistDisconnected : NaviampMediaDetailStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.artist_status_disconnected)
    }
    data class ArtistLoadFailed(val providerMessage: String? = null) : NaviampMediaDetailStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.artist_status_load_failed) }
    }
    data class NoAlbums(val artist: String) : NaviampMediaDetailStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.artist_status_no_albums, artist)
    }
    data object FindingSimilarArtists : NaviampMediaDetailStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.artist_status_finding_similar)
    }
}

/** Why an artist page shows no popular tracks, in the selected language. */
fun ArtistPopularTracksStatus.label(): NaviampLabel = when (this) {
    ArtistPopularTracksStatus.NoSource -> naviampLabel(Res.string.artist_status_popular_no_source)
    ArtistPopularTracksStatus.Unavailable -> naviampLabel(Res.string.artist_status_popular_unavailable)
    ArtistPopularTracksStatus.NoTopTracks -> naviampLabel(Res.string.artist_status_popular_no_top_tracks)
    ArtistPopularTracksStatus.NoMatches -> naviampLabel(Res.string.artist_status_popular_no_matches)
    is ArtistPopularTracksStatus.Failed -> naviampLabel(
        Res.string.artist_status_popular_failed,
        providerMessageOr(providerMessage) { naviampLabel(Res.string.status_unknown_error) },
    )
}

/** Why an artist page shows no similar artists, in the selected language. */
fun SimilarArtistsStatus.label(): NaviampLabel = when (this) {
    SimilarArtistsStatus.NoneFound -> naviampLabel(Res.string.artist_status_similar_none)
    is SimilarArtistsStatus.Failed -> naviampLabel(
        Res.string.artist_status_similar_failed,
        providerMessageOr(providerMessage) { naviampLabel(Res.string.status_unknown_error) },
    )
}
