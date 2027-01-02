package app.naviamp.domain.library

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.Track
import app.naviamp.domain.home.HomeContent
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.sonichome.SonicHomeDiscoveryRows

/** The hearts that items have now, by kind. An item that is there several times has several. */
fun heartsOf(
    artists: List<Artist> = emptyList(), albums: List<Album> = emptyList(), tracks: List<Track> = emptyList(),
): Map<FavoriteKind, List<ServerHeart>> = mapOf(
    FavoriteKind.Artist to artists.map { it.serverHeart() },
    FavoriteKind.Album to albums.map { it.serverHeart() },
    FavoriteKind.Track to tracks.map { it.serverHeart() },
)

fun HomeContent.hearts() = heartsOf(
    artists,
    recentlyAddedAlbums + mixAlbums + recentAlbums + frequentAlbums + randomAlbums + genreSpotlightAlbums + decadeAlbums,
    recentlyPlayedTracks,
)

fun SonicHomeDiscoveryRows.hearts() = heartsOf(tracks = rows.flatMap { it.tracks })

fun MediaSearchResults.hearts() = heartsOf(artists, albums, tracks)

fun AlbumDetails.hearts() = heartsOf(albums = listOf(album), tracks = tracks)

/*
 * What a page holds, with hearts that changed since. Hearts are by ID, null meaning not a favorite any more; items that
 * are not among them stay as they are, and so does a list none of whose items changes.
 */

fun List<Artist>.withArtistHearts(hearts: Map<String, String?>): List<Artist> =
    withHearts(hearts, Artist::serverHeart) { artist, date -> artist.copy(favoritedAtIso8601 = date) }

fun List<Album>.withAlbumHearts(hearts: Map<String, String?>): List<Album> =
    withHearts(hearts, Album::serverHeart) { album, date -> album.copy(favoritedAtIso8601 = date) }

fun List<Track>.withTrackHearts(hearts: Map<String, String?>): List<Track> =
    withHearts(hearts, Track::serverHeart) { track, date -> track.copy(favoritedAtIso8601 = date) }

private fun <T> List<T>.withHearts(hearts: Map<String, String?>, heartOf: (T) -> ServerHeart, changed: (T, String?) -> T): List<T> {
    fun hasChanged(item: T) = heartOf(item).let { (id, date) -> id in hearts && hearts[id] != date }
    return if (hearts.isEmpty() || none(::hasChanged)) this
    else map { if (hasChanged(it)) changed(it, hearts[heartOf(it).id]) else it }
}

fun HomeContent.withHearts(changes: FavoriteChanges): HomeContent {
    val albums = changes.of(FavoriteKind.Album)
    val artists = changes.of(FavoriteKind.Artist)
    return copy(
        recentlyAddedAlbums = recentlyAddedAlbums.withAlbumHearts(albums),
        mixAlbums = mixAlbums.withAlbumHearts(albums),
        recentAlbums = recentAlbums.withAlbumHearts(albums),
        frequentAlbums = frequentAlbums.withAlbumHearts(albums),
        randomAlbums = randomAlbums.withAlbumHearts(albums),
        genreSpotlightAlbums = genreSpotlightAlbums.withAlbumHearts(albums),
        decadeAlbums = decadeAlbums.withAlbumHearts(albums),
        artists = this.artists.withArtistHearts(artists),
        favoriteArtists = favoriteArtists.withArtistHearts(artists),
        recentlyPlayedTracks = recentlyPlayedTracks.withTrackHearts(changes.of(FavoriteKind.Track)),
    )
}

fun SonicHomeDiscoveryRows.withHearts(changes: FavoriteChanges): SonicHomeDiscoveryRows =
    copy(rows = rows.map { it.copy(tracks = it.tracks.withTrackHearts(changes.of(FavoriteKind.Track))) })

fun MediaSearchResults.withHearts(changes: FavoriteChanges): MediaSearchResults = copy(
    artists = artists.withArtistHearts(changes.of(FavoriteKind.Artist)),
    albums = albums.withAlbumHearts(changes.of(FavoriteKind.Album)),
    tracks = tracks.withTrackHearts(changes.of(FavoriteKind.Track)),
)

fun AlbumDetails.withHearts(changes: FavoriteChanges): AlbumDetails = copy(
    album = listOf(album).withAlbumHearts(changes.of(FavoriteKind.Album)).single(),
    tracks = tracks.withTrackHearts(changes.of(FavoriteKind.Track)),
)

fun ArtistDetails.withHearts(changes: FavoriteChanges): ArtistDetails = copy(
    artist = listOf(artist).withArtistHearts(changes.of(FavoriteKind.Artist)).single(),
    albums = albums.withAlbumHearts(changes.of(FavoriteKind.Album)),
)
