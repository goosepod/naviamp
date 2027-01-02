package app.naviamp.presentation

import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.ui.NaviampAppShellUiState
import app.naviamp.ui.NaviampHomeScreenUi
import app.naviamp.ui.NaviampLibraryCatalogUi
import app.naviamp.ui.NaviampLibraryView
import app.naviamp.ui.SharedAlbumDetailUi
import app.naviamp.ui.SharedArtistDetailUi
import app.naviamp.ui.SharedHomeCollectionSectionUi
import app.naviamp.ui.SharedMediaItemKind
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.SharedTrackRowUi
import app.naviamp.ui.withFavorite

/*
 * Every page with hearts that changed since. Only hearts change, never which items a page has or where they are. A list
 * that shows none of them stays the same one, so that it is not drawn again.
 */

internal fun NaviampAppShellUiState.withHearts(changes: FavoriteChanges): NaviampAppShellUiState {
    val artists = changes.of(FavoriteKind.Artist)
    val albums = changes.of(FavoriteKind.Album)
    val tracks = changes.of(FavoriteKind.Track)
    return copy(
        home = home.withHearts(changes),
        search = search.copy(results = search.results.copy(
            artists = search.results.artists.withItemHearts(artists),
            albums = search.results.albums.withItemHearts(albums),
            tracks = search.results.tracks.withRowHearts(tracks),
        )),
        library = library.copy(
            artists = library.artists.withHearts(NaviampLibraryView.Artists, changes),
            albums = library.albums.withHearts(NaviampLibraryView.Albums, changes),
            songs = library.songs.withHearts(NaviampLibraryView.Songs, changes),
        ),
        albumDetail = albumDetail.copy(
            selectedAlbum = albumDetail.selectedAlbum?.withHeart(albums),
            detail = albumDetail.detail?.withHearts(albums, tracks),
        ),
        artistDetail = artistDetail.copy(
            selectedArtist = artistDetail.selectedArtist?.withHeart(artists),
            detail = artistDetail.detail?.withHearts(artists, albums, tracks),
        ),
        playlistDetail = playlistDetail.copy(
            detail = playlistDetail.detail?.let { it.copy(tracks = it.tracks.withRowHearts(tracks)) },
        ),
    )
}

internal fun NaviampLibraryCatalogUi.withHearts(view: NaviampLibraryView, changes: FavoriteChanges): NaviampLibraryCatalogUi = when (view) {
    NaviampLibraryView.Artists -> copy(items = items.withItemHearts(changes.of(FavoriteKind.Artist)))
    NaviampLibraryView.Albums -> copy(items = items.withItemHearts(changes.of(FavoriteKind.Album)))
    NaviampLibraryView.Songs -> copy(tracks = tracks.withRowHearts(changes.of(FavoriteKind.Track)))
}

private fun NaviampHomeScreenUi.withHearts(changes: FavoriteChanges): NaviampHomeScreenUi {
    val albums = changes.of(FavoriteKind.Album)
    val tracks = changes.of(FavoriteKind.Track)
    return copy(
        content = content.copy(
            collectionSections = content.collectionSections.changing { it.withHearts(changes) },
            sonicDiscoveryRows = content.sonicDiscoveryRows.changing { it.copy(tracks = it.tracks.withRowHearts(tracks)) },
            recentlyAddedAlbums = content.recentlyAddedAlbums.withItemHearts(albums),
            mixAlbums = content.mixAlbums.withItemHearts(albums),
            recentAlbums = content.recentAlbums.withItemHearts(albums),
            frequentAlbums = content.frequentAlbums.withItemHearts(albums),
            randomAlbums = content.randomAlbums.withItemHearts(albums),
            genreSpotlightAlbums = content.genreSpotlightAlbums.withItemHearts(albums),
            decadeAlbums = content.decadeAlbums.withItemHearts(albums),
            recentlyPlayedTracks = content.recentlyPlayedTracks.withRowHearts(tracks),
        ),
        collectionPage = collectionPage?.let { it.copy(section = it.section.withHearts(changes)) },
    )
}

private fun SharedHomeCollectionSectionUi.withHearts(changes: FavoriteChanges) = copy(items = items.changing { item ->
    when (item.mediaKind) {
        SharedMediaItemKind.Artist -> FavoriteKind.Artist
        SharedMediaItemKind.Album -> FavoriteKind.Album
        SharedMediaItemKind.Track -> FavoriteKind.Track
        else -> null
    }?.let(changes::of)?.let { hearts ->
        item.copy(mediaItem = item.mediaItem.withHeart(hearts), track = item.track?.withHeart(hearts))
    } ?: item
})

private fun SharedAlbumDetailUi.withHearts(albums: Map<String, String?>, tracks: Map<String, String?>) = copy(
    album = album.withHeart(albums),
    tracks = this.tracks.withRowHearts(tracks),
    discSections = discSections.changing { it.copy(tracks = it.tracks.withRowHearts(tracks)) },
)

private fun SharedArtistDetailUi.withHearts(
    artists: Map<String, String?>, albums: Map<String, String?>, tracks: Map<String, String?>,
) = copy(
    artist = artist.withHeart(artists),
    albums = this.albums.withItemHearts(albums),
    albumSections = albumSections.changing { it.copy(albums = it.albums.withItemHearts(albums)) },
    appearanceAlbums = appearanceAlbums.withItemHearts(albums),
    appearanceTracks = appearanceTracks.withRowHearts(tracks),
    popularTracks = popularTracks.withRowHearts(tracks),
)

private fun List<SharedMediaItemUi>.withItemHearts(hearts: Map<String, String?>) =
    if (hearts.isEmpty()) this else changing { it.withHeart(hearts) }

private fun List<SharedTrackRowUi>.withRowHearts(hearts: Map<String, String?>) =
    if (hearts.isEmpty()) this else changing { it.withHeart(hearts) }

private fun SharedMediaItemUi.withHeart(hearts: Map<String, String?>): SharedMediaItemUi {
    val isFavorite = if (id in hearts) hearts[id] != null else favoriteActive
    return if (isFavorite == favoriteActive) this else copy(favoriteActive = isFavorite)
}

private fun SharedTrackRowUi.withHeart(hearts: Map<String, String?>): SharedTrackRowUi {
    val isFavorite = if (id in hearts) hearts[id] != null else favoriteActive
    return if (isFavorite == favoriteActive) this else withFavorite(isFavorite)
}

/** The same list when [change] changes nothing. */
private fun <T> List<T>.changing(change: (T) -> T): List<T> = map(change).let { if (it == this) this else it }
