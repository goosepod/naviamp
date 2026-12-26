package app.naviamp.domain.home

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.settings.FavoriteArtistSort

enum class FavoriteArtistsStatus { Unsupported, Ready, Cached, Failed }

/** These artists with the favorite state [favorites] gives them; artists it does not hold are not favorites. */
fun List<Artist>.withFavoritesFrom(favorites: List<Artist>): List<Artist> {
    val favoritedAt = favorites.associate { it.id to it.favoritedAtIso8601 }
    return map { artist -> artist.copy(favoritedAtIso8601 = favoritedAt[artist.id]) }
}

/** Missing timestamps sort last; stable names and identities resolve every tie. */
fun List<Artist>.sortedFavoriteArtists(sort: FavoriteArtistSort, lastPlayed: Map<ArtistId, String>): List<Artist> {
    fun timestamp(artist: Artist): String? = when (sort) {
        FavoriteArtistSort.Name -> null
        FavoriteArtistSort.DateFavorited -> artist.favoritedAtIso8601
        FavoriteArtistSort.LastRadioPlayed -> lastPlayed[artist.id]
    }?.takeUnless { it.isBlank() || it == "favorite" }
    return sortedWith(compareByDescending<Artist> { timestamp(it) }
        .thenBy { it.name.lowercase() }.thenBy { it.name }.thenBy { it.id.value })
}
