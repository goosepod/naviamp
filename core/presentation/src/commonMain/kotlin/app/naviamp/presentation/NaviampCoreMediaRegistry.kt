package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.home.HomeContent
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.popular.SimilarArtistMatch
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.sonichome.SonicHomeDiscoveryRows

/** Authoritative stable-ID lookup state shared by every Core feature controller. */
class NaviampCoreMediaRegistry {
    var home: HomeContent = HomeContent()
        private set
    var search: MediaSearchResults = MediaSearchResults()
        private set
    var libraryArtists: List<Artist> = emptyList()
        private set
    var libraryAlbums: List<Album> = emptyList()
        private set
    /** The loaded rows of the saved lists, also while the page shows what a query found. */
    var savedArtists: List<Artist> = emptyList()
        private set
    var savedAlbums: List<Album> = emptyList()
        private set
    var libraryTracks: List<Track> = emptyList()
        private set
    var albumDetails: AlbumDetails? = null
        private set
    var artistDetails: ArtistDetails? = null
        private set
    var artistPopularTracks: List<Track> = emptyList()
        private set
    var artistSimilarArtists: List<SimilarArtistMatch> = emptyList()
        private set
    var artistAppearanceAlbums: List<Album> = emptyList()
        private set
    var artistAppearanceTracks: List<Track> = emptyList()
        private set
    var playlists: List<Playlist> = emptyList()
        private set
    var selectedPlaylist: Playlist? = null
        private set
    var selectedPlaylistTracks: List<Track> = emptyList()
        private set
    var sonicRows: SonicHomeDiscoveryRows = SonicHomeDiscoveryRows()
        private set

    fun updateHome(content: HomeContent, sonicRows: SonicHomeDiscoveryRows) {
        home = content
        this.sonicRows = sonicRows
    }

    fun updateSearch(results: MediaSearchResults) {
        search = results
    }

    fun updateLibraryArtists(artists: List<Artist>, replace: Boolean) {
        libraryArtists = if (replace) artists else (libraryArtists + artists).distinctBy { it.id }
    }

    fun updateLibraryAlbums(albums: List<Album>, replace: Boolean) {
        libraryAlbums = if (replace) albums else (libraryAlbums + albums).distinctBy { it.id }
    }

    fun updateSavedArtists(artists: List<Artist>) {
        savedArtists = artists
    }

    fun updateSavedAlbums(albums: List<Album>) {
        savedAlbums = albums
    }

    fun updateLibraryTracks(tracks: List<Track>, replace: Boolean) {
        libraryTracks = if (replace) tracks else (libraryTracks + tracks).distinctBy { it.id }
    }

    fun updateAlbum(details: AlbumDetails?) {
        albumDetails = details
    }

    fun updateArtistPopularTracks(tracks: List<Track>) {
        artistPopularTracks = tracks
    }

    fun updateArtist(
        details: ArtistDetails?,
        popularTracks: List<Track> = emptyList(),
        similarArtists: List<SimilarArtistMatch> = emptyList(),
        appearanceAlbums: List<Album> = emptyList(),
        appearanceTracks: List<Track> = emptyList(),
    ) {
        artistDetails = details
        artistPopularTracks = popularTracks
        artistSimilarArtists = similarArtists
        artistAppearanceAlbums = appearanceAlbums
        artistAppearanceTracks = appearanceTracks
    }

    fun updatePlaylists(playlists: List<Playlist>) {
        this.playlists = playlists
    }

    fun updateSelectedPlaylist(playlist: Playlist?, tracks: List<Track>) {
        selectedPlaylist = playlist
        selectedPlaylistTracks = tracks
    }

    fun album(id: String): Album? = sequenceOf(
        albumDetails?.album,
        artistDetails?.albums?.firstOrNull { it.id.value == id },
        artistAppearanceAlbums.firstOrNull { it.id.value == id },
        homeAlbums().firstOrNull { it.id.value == id },
        search.albums.firstOrNull { it.id.value == id },
        libraryAlbums.firstOrNull { it.id.value == id },
        savedAlbums.firstOrNull { it.id.value == id },
    ).filterNotNull().firstOrNull { it.id.value == id }

    fun artist(id: String): Artist? = sequenceOf(
        artistDetails?.artist,
        home.artists.firstOrNull { it.id.value == id },
        home.favoriteArtists.firstOrNull { it.id.value == id },
        search.artists.firstOrNull { it.id.value == id },
        libraryArtists.firstOrNull { it.id.value == id },
        savedArtists.firstOrNull { it.id.value == id },
    ).filterNotNull().firstOrNull { it.id.value == id }

    fun playlist(id: String): Playlist? =
        playlists.firstOrNull { it.id == id }
            ?: selectedPlaylist?.takeIf { it.id == id }
            ?: home.playlists.firstOrNull { it.id == id }
            ?: home.navibeatMixes.firstOrNull { it.playlist.id == id }?.playlist

    fun tracks(): List<Track> = (
        home.recentlyPlayedTracks +
            search.tracks +
            albumDetails?.tracks.orEmpty() +
            artistPopularTracks +
            artistAppearanceTracks +
            selectedPlaylistTracks +
            libraryTracks +
            sonicRows.rows.flatMap { it.tracks }
        ).distinctBy { it.id }

    fun track(id: String): Track? = tracks().firstOrNull { it.id.value == id }

    fun sonicTrack(rowId: String, trackId: String): Track? =
        sonicRows.rows.firstOrNull { it.id.value == rowId }
            ?.tracks
            ?.firstOrNull { it.id.value == trackId }

    fun updateTrack(track: Track) {
        home = home.copy(recentlyPlayedTracks = home.recentlyPlayedTracks.replace(track))
        search = search.copy(tracks = search.tracks.replace(track))
        albumDetails = albumDetails?.copy(tracks = albumDetails!!.tracks.replace(track))
        artistPopularTracks = artistPopularTracks.replace(track)
        artistAppearanceTracks = artistAppearanceTracks.replace(track)
        selectedPlaylistTracks = selectedPlaylistTracks.replace(track)
        libraryTracks = libraryTracks.replace(track)
        sonicRows = sonicRows.copy(
            rows = sonicRows.rows.map { row -> row.copy(tracks = row.tracks.replace(track)) },
        )
    }

    /** Counts album and artist favorite changes, so a load that began before one can tell. */
    var favoriteRevision = 0L
        private set
    private val albumFavoriteChanges = mutableMapOf<AlbumId, Pair<Long, String?>>()
    private val artistFavoriteChanges = mutableMapOf<ArtistId, Pair<Long, String?>>()

    /** The favorite dates set after [revision], null meaning no longer a favorite. */
    fun albumFavoritesSince(revision: Long): Map<AlbumId, String?> =
        albumFavoriteChanges.filterValues { it.first > revision }.mapValues { it.value.second }

    fun artistFavoritesSince(revision: Long): Map<ArtistId, String?> =
        artistFavoriteChanges.filterValues { it.first > revision }.mapValues { it.value.second }

    /** Of [unsavedSourceId] only: another server's are dropped as soon as it is asked for its own. */
    private val unsavedFavorites = mutableMapOf<Pair<FavoriteKind, String>, Pair<Long, String?>>()
    private var unsavedSourceId: String? = null

    /** The server accepted this favorite, or its removal, but the storage did not save it. The saved lists still show it. */
    fun keepUnsavedFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?) {
        unsavedFavoritesOf(sourceId)[kind to id] = ++favoriteRevision to favoritedAtIso8601
    }

    fun dropUnsavedFavorite(sourceId: String, kind: FavoriteKind, id: String) {
        unsavedFavoritesOf(sourceId) -= kind to id
    }

    /** Those of [ids] that were kept up to [revision]; the user may have changed one again since. */
    fun dropUnsavedFavorites(sourceId: String, kind: FavoriteKind, ids: Set<String>, revision: Long) {
        unsavedFavoritesOf(sourceId).entries.removeAll { (key, change) -> key.first == kind && key.second in ids && change.first <= revision }
    }

    /** By ID, null meaning no longer a favorite. */
    fun unsavedFavorites(sourceId: String, kind: FavoriteKind): Map<String, String?> =
        unsavedFavoritesOf(sourceId).filterKeys { it.first == kind }.entries.associate { (key, change) -> key.second to change.second }

    private fun unsavedFavoritesOf(sourceId: String): MutableMap<Pair<FavoriteKind, String>, Pair<Long, String?>> {
        if (sourceId != unsavedSourceId) unsavedFavorites.clear()
        unsavedSourceId = sourceId
        return unsavedFavorites
    }

    fun updateAlbum(album: Album) {
        albumFavoriteChanges[album.id] = ++favoriteRevision to album.favoritedAtIso8601
        savedAlbums = savedAlbums.replace(album)
        libraryAlbums = libraryAlbums.replace(album)
        artistAppearanceAlbums = artistAppearanceAlbums.replace(album)
        home = home.copy(
            recentlyAddedAlbums = home.recentlyAddedAlbums.replace(album),
            mixAlbums = home.mixAlbums.replace(album),
            recentAlbums = home.recentAlbums.replace(album),
            frequentAlbums = home.frequentAlbums.replace(album),
            randomAlbums = home.randomAlbums.replace(album),
            genreSpotlightAlbums = home.genreSpotlightAlbums.replace(album),
            decadeAlbums = home.decadeAlbums.replace(album),
        )
        search = search.copy(albums = search.albums.replace(album))
        albumDetails = albumDetails?.let { it.copy(album = if (it.album.id == album.id) album else it.album) }
        artistDetails = artistDetails?.copy(albums = artistDetails!!.albums.replace(album))
    }

    fun updateArtist(artist: Artist) {
        artistFavoriteChanges[artist.id] = ++favoriteRevision to artist.favoritedAtIso8601
        savedArtists = savedArtists.replace(artist)
        home = home.copy(artists = home.artists.replace(artist), favoriteArtists = home.favoriteArtists.replace(artist))
        search = search.copy(artists = search.artists.replace(artist))
        libraryArtists = libraryArtists.replace(artist)
        artistDetails = artistDetails?.let { it.copy(artist = if (it.artist.id == artist.id) artist else it.artist) }
    }

    private fun homeAlbums() = home.recentlyAddedAlbums + home.mixAlbums + home.recentAlbums +
        home.frequentAlbums + home.randomAlbums + home.genreSpotlightAlbums + home.decadeAlbums
}

private fun List<Track>.replace(updated: Track) = map { if (it.id == updated.id) updated else it }
private fun List<Album>.replace(updated: Album) = map { if (it.id == updated.id) updated else it }
private fun List<Artist>.replace(updated: Artist) = map { if (it.id == updated.id) updated else it }
