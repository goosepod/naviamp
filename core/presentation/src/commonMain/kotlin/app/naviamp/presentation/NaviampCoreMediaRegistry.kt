package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.home.HomeContent
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.library.hearts
import app.naviamp.domain.library.heartsOf
import app.naviamp.domain.library.withAlbumHearts
import app.naviamp.domain.library.withArtistHearts
import app.naviamp.domain.library.withHearts
import app.naviamp.domain.library.withTrackHearts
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
    /** Rows of an offline playlist without a file, which cannot be played. */
    private var unavailablePlaylistTracks: List<Track> = emptyList()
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

    fun updateSelectedPlaylist(playlist: Playlist?, tracks: List<Track>, unavailableTracks: List<Track> = emptyList()) {
        selectedPlaylist = playlist
        selectedPlaylistTracks = tracks
        unavailablePlaylistTracks = unavailableTracks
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

    fun tracks(): List<Track> = allTracks().distinctBy { it.id }

    /** With every copy of a track, which can have different hearts. */
    private fun allTracks(): List<Track> =
        home.recentlyPlayedTracks +
            search.tracks +
            albumDetails?.tracks.orEmpty() +
            artistPopularTracks +
            artistAppearanceTracks +
            selectedPlaylistTracks +
            libraryTracks +
            sonicRows.rows.flatMap { it.tracks }

    fun track(id: String): Track? = tracks().firstOrNull { it.id.value == id }

    fun sonicTrack(rowId: String, trackId: String): Track? =
        sonicRows.rows.firstOrNull { it.id.value == rowId }
            ?.tracks
            ?.firstOrNull { it.id.value == trackId }

    /** Counts changes of hearts, so a load that began before one can tell. */
    var favoriteRevision = 0L
        private set
    private val heartChanges = FavoriteKind.entries.associateWith { mutableMapOf<String, Pair<Long, String?>>() }

    /** What changed after [revision]. Anything that was being loaded then has to get it, or it brings old hearts back. */
    fun heartsSince(revision: Long): FavoriteChanges = if (revision == favoriteRevision) FavoriteChanges.None else FavoriteChanges(
        heartChanges.mapValues { (_, hearts) -> hearts.filterValues { it.first > revision }.mapValues { it.value.second } },
    )

    /** The hearts of everything loaded. Home's favorite artists are not among them: storage says which these are. */
    fun loadedHearts(): Map<FavoriteKind, List<ServerHeart>> {
        val homeHearts = home.hearts()
        val pages = heartsOf(
            artists = search.artists + libraryArtists + savedArtists + listOfNotNull(artistDetails?.artist),
            albums = search.albums + libraryAlbums + savedAlbums + listOfNotNull(albumDetails?.album) +
                artistDetails?.albums.orEmpty() + artistAppearanceAlbums,
            tracks = allTracks() + unavailablePlaylistTracks,
        )
        return pages.mapValues { (kind, hearts) -> homeHearts.getValue(kind) + hearts }
    }

    /** These changes are newer than everything here, also than what could not be saved. */
    fun updateHearts(changes: FavoriteChanges) {
        val revision = ++favoriteRevision
        changes.byKind.forEach { (kind, hearts) -> hearts.forEach { (id, favoritedAt) ->
            heartChanges.getValue(kind)[id] = revision to favoritedAt
            unsavedFavorites -= kind to id
        } }
        val artists = changes.of(FavoriteKind.Artist)
        val albums = changes.of(FavoriteKind.Album)
        val tracks = changes.of(FavoriteKind.Track)
        home = home.withHearts(changes)
        sonicRows = sonicRows.withHearts(changes)
        search = search.withHearts(changes)
        libraryArtists = libraryArtists.withArtistHearts(artists)
        libraryAlbums = libraryAlbums.withAlbumHearts(albums)
        libraryTracks = libraryTracks.withTrackHearts(tracks)
        savedArtists = savedArtists.withArtistHearts(artists)
        savedAlbums = savedAlbums.withAlbumHearts(albums)
        albumDetails = albumDetails?.withHearts(changes)
        artistDetails = artistDetails?.withHearts(changes)
        artistPopularTracks = artistPopularTracks.withTrackHearts(tracks)
        artistAppearanceAlbums = artistAppearanceAlbums.withAlbumHearts(albums)
        artistAppearanceTracks = artistAppearanceTracks.withTrackHearts(tracks)
        selectedPlaylistTracks = selectedPlaylistTracks.withTrackHearts(tracks)
        unavailablePlaylistTracks = unavailablePlaylistTracks.withTrackHearts(tracks)
    }

    /** Of [unsavedSourceId] only: another server's are dropped as soon as it is asked for its own. */
    private val unsavedFavorites = mutableMapOf<Pair<FavoriteKind, String>, Pair<Long, String?>>()
    private var unsavedSourceId: String? = null

    /** The server accepted this favorite, or its removal, but the storage did not save it. The saved lists still show it. */
    fun keepUnsavedFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?) {
        unsavedFavoritesOf(sourceId)[kind to id] = ++favoriteRevision to favoritedAtIso8601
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

    private fun homeAlbums() = home.recentlyAddedAlbums + home.mixAlbums + home.recentAlbums +
        home.frequentAlbums + home.randomAlbums + home.genreSpotlightAlbums + home.decadeAlbums
}
