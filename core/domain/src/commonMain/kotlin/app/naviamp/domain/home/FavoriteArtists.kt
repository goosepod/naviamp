package app.naviamp.domain.home

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.library.realFavoriteDate
import app.naviamp.domain.settings.FavoriteArtistSort

enum class FavoriteArtistsStatus {
    /** The server has no favorite artists, or Home is not loaded. */
    Unsupported,

    /** None is saved, but the server was never asked for all of them, so nobody knows whether there are any. */
    NotChecked,
    Ready,

    /** The saved ones are shown, which may be out of date. */
    Cached,

    /** None is saved, and the server cannot be asked. */
    Failed,
}

/** Missing timestamps sort last; stable names and identities resolve every tie. */
fun List<Artist>.sortedFavoriteArtists(sort: FavoriteArtistSort, lastPlayed: Map<ArtistId, String>): List<Artist> {
    fun timestamp(artist: Artist): String? = when (sort) {
        FavoriteArtistSort.Name -> null
        FavoriteArtistSort.DateFavorited -> artist.favoritedAtIso8601
        FavoriteArtistSort.LastRadioPlayed -> lastPlayed[artist.id]
    }?.realFavoriteDate()
    return sortedWith(compareByDescending<Artist> { timestamp(it) }
        .thenBy { it.name.lowercase() }.thenBy { it.name }.thenBy { it.id.value })
}
