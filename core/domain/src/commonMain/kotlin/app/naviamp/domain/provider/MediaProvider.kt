package app.naviamp.domain.provider

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.AlbumInfo
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Genre
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Lyrics
import app.naviamp.domain.Playlist
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.smartplaylist.SmartPlaylistDefinition
import app.naviamp.domain.smartplaylist.editingResult
import app.naviamp.domain.media.ArtistDiscography
import app.naviamp.domain.popular.ArtistPopularTracksClient
import app.naviamp.domain.popular.SimilarArtistsClient

interface MediaProvider {
    /**
     * Optional discovery capabilities. Resolve them through these accessors, never by casting a
     * provider: a delegating wrapper forwards the accessors to the real provider, while a cast on the
     * wrapper sees only [MediaProvider].
     */
    val artistPopularTracksClient: ArtistPopularTracksClient? get() = this as? ArtistPopularTracksClient
    val similarArtistsClient: SimilarArtistsClient? get() = this as? SimilarArtistsClient
    val discovery: ProviderDiscovery? get() = null
    val discoveryProviderId: ProviderId? get() = null
    /** Optional independent account used exclusively for discovery sample playback. */
    val discoveryPreviewProvider: MediaProvider? get() = null
    /** Stable account identity for requests, independent of library-folder display filters. */
    val discoveryAccountScope: String get() = cacheNamespace
    val id: ProviderId
    val displayName: String
    val capabilities: ProviderCapabilities
    /** Native URL consumers cannot reproduce this connection's TLS identity/trust or headers. */
    val requiresAuthenticatedPlaybackTransport: Boolean get() = false
    /** Implements streamTrackBytes for ordinary playback, independently of TLS/header requirements. */
    val supportsPlaybackByteTransport: Boolean get() = false
    val cacheNamespace: String
        get() = id.value
    val selectedMusicFolderIds: List<String>
        get() = emptyList()
    /** Drops tracks known to belong to a library the connection has not selected. */
    fun tracksInSelectedLibraries(tracks: List<Track>): List<Track> =
        tracks.filterForSelectedMusicFolders(selectedMusicFolderIds)
    fun recentApiCalls(limit: Int = 50): List<ProviderApiCallDiagnostic> = emptyList()

    suspend fun validateConnection(): ConnectionValidation
    suspend fun libraryScanStatus(): LibraryScanStatus? = null
    suspend fun libraries(): List<MediaLibrary> = emptyList()
    suspend fun recentlyAddedAlbums(limit: Int = 20): List<Album>
    suspend fun album(albumId: AlbumId): AlbumDetails
    /** Complete paged album membership for downloads; null when the source cannot guarantee it. */
    suspend fun albumTracksPage(albumId: AlbumId, request: MediaPageRequest): MediaPage<Track>? = null
    suspend fun albumInfo(albumId: AlbumId): AlbumInfo? = null
    suspend fun artist(artistId: ArtistId): ArtistDetails
    /** Primary artist releases only, paged so large catalogs cannot be silently truncated. */
    suspend fun artistAlbumsPage(artistId: ArtistId, request: MediaPageRequest): MediaPage<Album>? = null
    suspend fun artistDiscography(artistId: ArtistId): ArtistDiscography =
        ArtistDiscography(primary = artist(artistId))
    suspend fun artists(limit: Int = 50): List<Artist>
    /** Null means this source cannot enumerate favorite artists completely for a subscription. */
    suspend fun favoriteArtistsPage(request: MediaPageRequest): MediaPage<Artist>? = null
    suspend fun artistsPage(request: MediaPageRequest = MediaPageRequest()): MediaPage<Artist> =
        if (request.offset == 0) {
            request.toMediaPage(artists(limit = request.limit))
        } else {
            request.toMediaPage(emptyList())
        }
    suspend fun albums(limit: Int = 50, offset: Int = 0): List<Album> = emptyList()
    suspend fun albumsPage(request: MediaPageRequest = MediaPageRequest()): MediaPage<Album> =
        request.toMediaPage(albums(limit = request.limit, offset = request.offset))
    suspend fun albumList(type: AlbumListType, limit: Int = 20): List<Album> = emptyList()
    /** Null means this source cannot enumerate favorite albums completely for a subscription. */
    suspend fun favoriteAlbumsPage(request: MediaPageRequest): MediaPage<Album>? = null
    suspend fun albumsByGenre(genre: String, limit: Int = 20): List<Album> = emptyList()
    suspend fun albumsByYear(fromYear: Int, toYear: Int, limit: Int = 20): List<Album> = emptyList()
    suspend fun tracks(limit: Int = 50): List<Track>
    suspend fun track(trackId: TrackId): Track? =
        tracks(limit = 5_000).firstOrNull { it.id == trackId }
    /** Bulk metadata enumeration, or null when the provider requires album-detail traversal. */
    suspend fun libraryTracksPage(request: MediaPageRequest): MediaPage<Track>? = null
    /** Null means this source cannot enumerate favorite tracks completely. */
    suspend fun favoriteTracksPage(request: MediaPageRequest): MediaPage<Track>? = null
    suspend fun favoriteTracks(limit: Int = 5000): List<Track> =
        tracks(limit).filter { it.favoritedAtIso8601 != null }
    /**
     * All favorites of the selected folders, asked for now. Null when the provider has no favorites.
     *
     * Throws when the server was not reached or wants a new sign-in. An answer that came only in part, or that the
     * server refused, is not whole.
     */
    suspend fun favorites(): FavoritesAnswer? = null
    /** One item's heart, by the lightest request. Null when the server does not have the item. */
    suspend fun lookUpFavorite(key: FavoriteKey): ServerHeart? = error("No favorites")
    suspend fun tracksPage(request: MediaPageRequest = MediaPageRequest()): MediaPage<Track> =
        if (request.offset == 0) {
            request.toMediaPage(tracks(limit = request.limit))
        } else {
            request.toMediaPage(emptyList())
        }

    suspend fun alphabeticalLibraryOffset(kind: AlphabeticalLibraryKind, letter: Char): Int? = null
    suspend fun search(query: String, limit: Int = 20): MediaSearchResults
    suspend fun searchArtistsPage(
        query: String,
        request: MediaPageRequest = MediaPageRequest(),
    ): MediaPage<Artist> =
        if (request.offset == 0) {
            request.toMediaPage(search(query, request.limit).artists)
        } else {
            request.toMediaPage(emptyList())
        }
    suspend fun searchAlbumsPage(
        query: String,
        request: MediaPageRequest = MediaPageRequest(),
    ): MediaPage<Album> =
        if (request.offset == 0) {
            request.toMediaPage(search(query, request.limit).albums)
        } else {
            request.toMediaPage(emptyList())
        }
    suspend fun searchTracksPage(
        query: String,
        request: MediaPageRequest = MediaPageRequest(),
    ): MediaPage<Track> =
        if (request.offset == 0) {
            request.toMediaPage(search(query, request.limit).tracks)
        } else {
            request.toMediaPage(emptyList())
        }
    suspend fun playlists(limit: Int = 20): List<Playlist> = emptyList()
    /** Creator ownership, distinct from shared edit/manage permission; null when not knowable. */
    suspend fun playlistOwnedByCurrentUser(playlist: Playlist): Boolean? = null
    suspend fun playlistTracks(playlistId: String): List<Track> = emptyList()
    suspend fun createPlaylist(name: String, trackIds: List<TrackId>): Playlist {
        throw UnsupportedOperationException("Playlist creation is not supported by $displayName.")
    }
    suspend fun createSmartPlaylist(definition: SmartPlaylistDefinition): Playlist {
        throw UnsupportedOperationException("Smart playlist creation is not supported by $displayName.")
    }
    suspend fun updateSmartPlaylist(playlistId: String, definition: SmartPlaylistDefinition) {
        throw UnsupportedOperationException("Smart playlist edits are not supported by $displayName.")
    }
    suspend fun inspectSmartPlaylist(playlistId: String): app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult =
        smartPlaylistDefinition(playlistId).editingResult()

    suspend fun smartPlaylistDefinition(playlistId: String): SmartPlaylistDefinition {
        throw UnsupportedOperationException("Smart playlist loading is not supported by $displayName.")
    }
    suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) {
        throw UnsupportedOperationException("Playlist edits are not supported by $displayName.")
    }
    suspend fun replacePlaylistTracks(
        playlistId: String,
        currentTrackIds: List<TrackId>,
        trackIds: List<TrackId>,
    ) {
        throw UnsupportedOperationException("Playlist track replacement is not supported by $displayName.")
    }
    /** Removes every occurrence of this identity without rewriting unrelated playlist entries. */
    suspend fun removeTrackFromPlaylist(playlistId: String, trackId: TrackId) {
        throw UnsupportedOperationException()
    }
    suspend fun renamePlaylist(playlistId: String, name: String) {
        throw UnsupportedOperationException("Playlist edits are not supported by $displayName.")
    }
    suspend fun deletePlaylist(playlistId: String) {
        throw UnsupportedOperationException("Playlist deletion is not supported by $displayName.")
    }
    suspend fun genres(limit: Int = 50): List<Genre> = emptyList()
    /** Exact provider genre name, with stable pagination; null means unsupported. */
    suspend fun genreTracksPage(genre: String, request: MediaPageRequest): MediaPage<Track>? = null
    suspend fun randomSongs(
        limit: Int = 50,
        genre: String? = null,
        fromYear: Int? = null,
        toYear: Int? = null,
    ): List<Track> = emptyList()
    suspend fun internetRadioStations(): List<InternetRadioStation> = emptyList()
    suspend fun createInternetRadioStation(
        name: String,
        streamUrl: String,
        homePageUrl: String?,
    ): InternetRadioStation {
        throw UnsupportedOperationException("Internet radio stations are not supported by $displayName.")
    }
    suspend fun updateInternetRadioStation(station: InternetRadioStation) {
        throw UnsupportedOperationException("Internet radio station edits are not supported by $displayName.")
    }
    suspend fun deleteInternetRadioStation(stationId: String) {
        throw UnsupportedOperationException("Internet radio station deletion is not supported by $displayName.")
    }
    suspend fun artistRadio(artistId: ArtistId, count: Int = 50): List<Track> = emptyList()
    suspend fun albumRadio(albumId: AlbumId, count: Int = 50): List<Track> = emptyList()
    suspend fun trackRadio(trackId: TrackId, count: Int = 50): List<Track> = emptyList()
    /** Selected regular similarity, without client-side substitution when the server returns no matches. */
    suspend fun instantMixTracks(trackId: TrackId, count: Int = 50): List<Track> = trackRadio(trackId, count)
    /** Fresh capability discovery and raw responses for an explicit similarity diagnostic. */
    suspend fun similaritySupport(): app.naviamp.domain.radio.SimilaritySupport =
        throw UnsupportedOperationException()
    suspend fun similarityAdminDiagnostics(): app.naviamp.domain.radio.SimilarityAdminDiagnostics =
        app.naviamp.domain.radio.SimilarityAdminDiagnostics(app.naviamp.domain.radio.SimilarityAdminStatus.Unavailable)
    suspend fun similarityEndpointTracks(
        trackId: TrackId,
        endpoint: app.naviamp.domain.radio.SimilarityEndpoint,
        count: Int,
    ): List<Track> = throw UnsupportedOperationException()
    suspend fun genreRadio(genre: String, count: Int = 50): List<Track> =
        randomSongs(limit = count, genre = genre)
    suspend fun sonicSimilarTracks(trackId: TrackId, count: Int = 50): List<Track> = emptyList()
    suspend fun sonicSimilarTrackMatches(trackId: TrackId, count: Int = 50): List<SonicSimilarTrack> =
        sonicSimilarTracks(trackId, count).map { track -> SonicSimilarTrack(track = track) }
    suspend fun findSonicPath(
        startTrackId: TrackId,
        endTrackId: TrackId,
        count: Int = 25,
    ): List<SonicPathMatch> = emptyList()
    suspend fun lyrics(trackId: TrackId): Lyrics? = null
    suspend fun reportNowPlaying(trackId: TrackId) = Unit
    /** Forces the legacy presence endpoint after timeline reporting is unavailable. */
    suspend fun reportLegacyNowPlaying(trackId: TrackId) = reportNowPlaying(trackId)
    suspend fun submitListen(trackId: TrackId, startedAtEpochMillis: Long) = Unit
    /** [stream] is the server stream being played; null when a local file plays or it is not known. */
    suspend fun reportPlaybackState(
        trackId: TrackId,
        state: PlaybackReportState,
        positionSeconds: Double?,
        stream: StreamRequest? = null,
    ) = Unit
    suspend fun streamUrl(request: StreamRequest): String

    /**
     * Whether the server is expected to answer a request for [track] at [quality] with the original
     * file instead of transcoding. Playback then tries original-file random access and seeks locally,
     * and still checks the actual response.
     */
    fun sendsOriginalFile(track: Track, quality: StreamQuality): Boolean = quality == StreamQuality.Original

    suspend fun downloadUrl(request: StreamRequest): String = streamUrl(request)
    suspend fun downloadStream(
        url: String,
        httpClient: SharedHttpClient,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean =
        httpClient.download(url, writeChunk = writeChunk)

    /** Streams provider-owned track bytes without exposing the authenticated URL to a receiver. */
    suspend fun streamTrackBytes(
        request: StreamRequest,
        rangeHeader: String?,
        headOnly: Boolean,
        onResponse: suspend (ProviderMediaByteResponse) -> Unit,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean = false

    /** Returns bytes only when [url] belongs to this provider's authenticated server. */
    suspend fun bytesForOwnedUrl(url: String): ByteArray? = null

    /** Stable persistent-cache identity for artwork URLs whose authentication may rotate. */
    fun artworkCacheKey(url: String): String = url

    /**
     * Identity of the artwork itself, shared by every size the provider serves it in. When a size
     * cannot be fetched (for example offline), a stored copy with the same identity stands in.
     */
    fun artworkIdentityKey(url: String): String = artworkCacheKey(url)

    suspend fun setTrackFavorite(trackId: TrackId, favorite: Boolean) {
        throw UnsupportedOperationException("Track favorites are not supported by $displayName.")
    }
    suspend fun setArtistFavorite(artistId: ArtistId, favorite: Boolean) {
        throw UnsupportedOperationException("Artist favorites are not supported by $displayName.")
    }
    suspend fun setAlbumFavorite(albumId: AlbumId, favorite: Boolean) {
        throw UnsupportedOperationException("Album favorites are not supported by $displayName.")
    }
    suspend fun setTrackRating(trackId: TrackId, rating: Int?) {
        throw UnsupportedOperationException("Track ratings are not supported by $displayName.")
    }
    fun coverArtUrl(coverArtId: String): String
    fun coverArtUrl(coverArtId: String, size: CoverArtSize): String = coverArtUrl(coverArtId)
}

data class ProviderMediaByteResponse(
    val statusCode: Int,
    val contentType: String?,
    val contentLength: Long?,
    val contentRange: String?,
    val acceptRanges: String? = null,
) {
    /**
     * Whether the response is established to be a live transcode: a full response that declares
     * byte ranges unsupported and has no known length. A server or proxy may ignore a range request
     * for an original file, so a missing range alone does not prove transcoding.
     */
    val isLiveTranscode: Boolean
        get() = statusCode == 200 && contentRange == null && contentLength == null &&
            acceptRanges?.trim()?.equals("none", ignoreCase = true) == true

    /**
     * Whether a full response is established to be a stored file: it has a known length and
     * accepts byte ranges, which a live transcode cannot offer.
     */
    val isCompleteStoredFile: Boolean
        get() = statusCode == 200 && contentRange == null && contentLength != null &&
            acceptRanges?.trim()?.equals("bytes", ignoreCase = true) == true
}

enum class AlphabeticalLibraryKind {
    Albums,
    Tracks,
}

enum class PlaybackReportState(val providerValue: String) {
    Starting("starting"),
    Playing("playing"),
    Paused("paused"),
    Stopped("stopped"),
}

enum class CoverArtSize(val pixels: Int) {
    Thumbnail(512),
    Hero(2048),
}

data class MediaSearchResults(
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val tracks: List<Track> = emptyList(),
) {
    val isEmpty: Boolean
        get() = artists.isEmpty() && albums.isEmpty() && tracks.isEmpty()
}

enum class AlbumListType(val providerValue: String) {
    Newest("newest"),
    Random("random"),
    Frequent("frequent"),
    Recent("recent"),
    Starred("starred"),
}

data class ProviderCapabilities(
    val supportsStreamingTranscode: Boolean,
    val supportsDownloadTranscode: Boolean,
    val supportsArtistRadio: Boolean,
    val supportsAlbumRadio: Boolean,
    val supportsTrackRadio: Boolean,
    val supportsTrackFavorites: Boolean = false,
    val supportsArtistFavorites: Boolean = false,
    val supportsAlbumFavorites: Boolean = false,
    val supportsTrackRatings: Boolean = false,
    val supportsPlayReporting: Boolean = false,
    val supportsSmartPlaylists: Boolean = false,
    val supportsSonicSimilarity: Boolean = false,
    val supportsArtistDiscography: Boolean = false,
    val supportsAudioStreamOffset: Boolean = false,
    val supportsPlaybackTimeline: Boolean = false,
    /** Whether audio may be saved for offline listening through any authorized endpoint. */
    val supportsDownloads: Boolean = true,
    val supportsListenSubmission: Boolean = false,
    val supportsGenreTrackBrowsing: Boolean = false,
    val supportsSimilarityDiagnostics: Boolean = false,
    /** Whether the account may use the provider's dedicated download operation. */
    val supportsDownloadEndpoint: Boolean = true,
    /** Whether the account may stream audio, which also authorizes saving that stream offline. */
    val supportsStreaming: Boolean = true,
)

enum class OfflineSaveEndpoint { Download, Stream }

/**
 * Applies account media roles. A download role covers only the download operation, so an account
 * that may stream can still save that stream; unknown roles add no restriction.
 */
fun ProviderCapabilities.withAccountMediaRoles(downloadRole: Boolean?, streamRole: Boolean?): ProviderCapabilities {
    val download = downloadRole ?: true
    val stream = streamRole ?: true
    return copy(supportsDownloadEndpoint = download, supportsStreaming = stream, supportsDownloads = download || stream)
}

/**
 * Chooses the endpoint before any request is sent. Original audio prefers the download operation;
 * transcoded audio always needs a stream. Null means no authorized route, and callers must not
 * retry an authorization failure through the other endpoint.
 */
fun ProviderCapabilities.offlineSaveEndpoint(
    quality: StreamQuality,
    originalUsesStream: Boolean = false,
): OfflineSaveEndpoint? = when {
    quality == StreamQuality.Original && supportsDownloadEndpoint && !originalUsesStream -> OfflineSaveEndpoint.Download
    supportsStreaming -> OfflineSaveEndpoint.Stream
    else -> null
}

fun ProviderCapabilities.effectiveStreamingQuality(requested: StreamQuality): StreamQuality =
    if (requested is StreamQuality.Transcoded && !supportsStreamingTranscode) {
        StreamQuality.Original
    } else {
        requested
    }

fun ProviderCapabilities.effectiveDownloadQuality(requested: StreamQuality): StreamQuality =
    if (requested is StreamQuality.Transcoded && !supportsDownloadTranscode) {
        StreamQuality.Original
    } else {
        requested
    }

data class ProviderApiCallDiagnostic(
    val source: String,
    val endpoint: String,
    val sanitizedUrl: String,
    val durationMillis: Long,
    val success: Boolean,
    val errorMessage: String? = null,
)

data class ConnectionValidation(
    val serverVersion: String?,
    val apiVersion: String?,
)

data class LibraryScanStatus(
    val scanning: Boolean?,
    val count: Int?,
    val lastScan: String?,
    val folderCount: Int?,
) {
    val signature: String?
        get() = lastScan?.takeIf { it.isNotBlank() }
}

data class SonicSimilarTrack(
    val track: Track,
    val similarity: Double? = null,
)

data class SonicPathMatch(
    val track: Track,
    val similarity: Double? = null,
)

/** Resolve defaults outside delegated providers, whose default getters run on their delegate. */
val MediaProvider.effectiveDiscoveryProviderId: ProviderId get() = discoveryProviderId ?: id
