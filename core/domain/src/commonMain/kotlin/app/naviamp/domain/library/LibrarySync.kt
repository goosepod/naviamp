package app.naviamp.domain.library

import kotlinx.coroutines.ensureActive
import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.cache.LocalLibraryIndexRepository
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.MaximumMediaPageSize
import app.naviamp.domain.provider.collectBoundedMediaPages

const val LibraryGenreInventoryLimit = 5_000

enum class LibrarySyncProgressPhase {
    LoadingArtists,
    IndexedArtists,
    LoadingAlbums,
    IndexedAlbums,
    LoadingTracks,
    IndexedLibrary,
}

data class LibrarySyncProgress(
    val phase: LibrarySyncProgressPhase,
    val artistCount: Int = 0,
    val albumCount: Int = 0,
    val trackCount: Int = 0,
    val completed: Int = 0,
    val total: Int? = null,
    val artists: List<Artist>? = null,
)

data class LibrarySyncResult(
    val artistCount: Int,
    val albumCount: Int,
    val trackCount: Int,
)

/** Saves everything the server sends. Hearts count as of [startedAtEpochMillis], a time before the call. */
suspend fun syncLibraryIndex(
    sourceId: String,
    provider: MediaProvider,
    libraryIndexRepository: LocalLibraryIndexRepository,
    artistLimit: Int,
    albumPageSize: Int,
    startedAtEpochMillis: Long,
    includeAlbumTracks: Boolean = false,
    onProgress: suspend (LibrarySyncProgress) -> Unit = {},
): LibrarySyncResult {
    // For every page, because a provider may answer later pages from what it read for the first one.
    suspend fun saveHearts(kind: FavoriteKind, hearts: List<ServerHeart>) {
        libraryIndexRepository.favorites?.saveServerHearts(sourceId, provider, kind, hearts, startedAtEpochMillis)
    }
    libraryIndexRepository.markLibrarySyncStarted(sourceId)
    onProgress(LibrarySyncProgress(LibrarySyncProgressPhase.LoadingArtists))
    // Not artists(), which can answer with what the provider remembers, and with hearts that were changed since.
    val artists = collectBoundedMediaPages(maximumItems = artistLimit) { provider.artistsPage(it) }
    saveHearts(FavoriteKind.Artist, artists.map { it.serverHeart() })
    libraryIndexRepository.upsertLibraryArtists(sourceId, artists)
    onProgress(
        LibrarySyncProgress(
            phase = LibrarySyncProgressPhase.IndexedArtists,
            artistCount = artists.size,
            completed = artists.size,
            artists = artists,
        ),
    )

    val albums = mutableListOf<Album>()
    var request: MediaPageRequest? = MediaPageRequest(limit = albumPageSize.coerceIn(1, MaximumMediaPageSize))
    while (request != null) {
        onProgress(
            LibrarySyncProgress(
                phase = LibrarySyncProgressPhase.LoadingAlbums,
                artistCount = artists.size,
                albumCount = albums.size,
                completed = albums.size,
            ),
        )
        val albumPage = provider.albumsPage(request)
        val page = albumPage.items
        if (page.isEmpty()) break
        albums += page
        saveHearts(FavoriteKind.Album, page.map { it.serverHeart() })
        libraryIndexRepository.upsertLibraryAlbums(sourceId, page)
        onProgress(
            LibrarySyncProgress(
                phase = LibrarySyncProgressPhase.IndexedAlbums,
                artistCount = artists.size,
                albumCount = albums.size,
                completed = albums.size,
            ),
        )
        request = albumPage.nextRequest
    }

    var trackCount = 0
    if (includeAlbumTracks) {
        var tracksPage = provider.libraryTracksPage(MediaPageRequest(limit = MaximumMediaPageSize))
        if (tracksPage != null) {
            val seen = mutableSetOf<app.naviamp.domain.TrackId>()
            while (tracksPage != null) {
                val tracks = tracksPage.items.filter { seen.add(it.id) }
                saveHearts(FavoriteKind.Track, tracks.map { it.serverHeart() })
                libraryIndexRepository.upsertLibraryTracks(sourceId, tracks)
                trackCount += tracks.size
                onProgress(LibrarySyncProgress(LibrarySyncProgressPhase.LoadingTracks,
                    artists.size, albums.size, trackCount, completed = trackCount))
                val next = tracksPage.nextRequest
                if (tracksPage.items.isEmpty() || next == null) break
                tracksPage = checkNotNull(provider.libraryTracksPage(next))
            }
        } else {
            albums.forEachIndexed { index, album ->
                onProgress(
                    LibrarySyncProgress(
                        phase = LibrarySyncProgressPhase.LoadingTracks,
                        artistCount = artists.size,
                        albumCount = albums.size,
                        trackCount = trackCount,
                        completed = index,
                        total = albums.size,
                    ),
                )
                val details = provider.album(album.id)
                saveHearts(FavoriteKind.Album, listOf(details.album.serverHeart()))
                saveHearts(FavoriteKind.Track, details.tracks.map { it.serverHeart() })
                libraryIndexRepository.upsertLibraryAlbums(sourceId, listOf(details.album))
                libraryIndexRepository.upsertLibraryTracks(sourceId, details.tracks)
                trackCount += details.tracks.size
            }
        }
    }

    // Genre discovery supplements the primary index. A provider-specific genre endpoint failure
    // must not leave an otherwise successful artist/album import marked as incomplete.
    runCatching { refreshLibraryGenreInventory(sourceId, provider, libraryIndexRepository) }
        .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    libraryIndexRepository.markLibrarySyncCompleted(sourceId)
    onProgress(
        LibrarySyncProgress(
            phase = LibrarySyncProgressPhase.IndexedLibrary,
            artistCount = artists.size,
            albumCount = albums.size,
            trackCount = trackCount,
            completed = artists.size + albums.size + trackCount,
        ),
    )
    return LibrarySyncResult(
        artistCount = artists.size,
        albumCount = albums.size,
        trackCount = trackCount,
    )
}

suspend fun refreshLibraryGenreInventory(
    sourceId: String,
    provider: MediaProvider,
    libraryIndexRepository: LocalLibraryIndexRepository,
    limit: Int = LibraryGenreInventoryLimit,
) {
    libraryIndexRepository.replaceLibraryGenreInventory(
        sourceId = sourceId,
        genres = provider.genres(limit),
    )
}

suspend fun syncLibraryIndexAndMarkScanChecked(
    sourceId: String,
    provider: MediaProvider,
    libraryIndexRepository: LocalLibraryIndexRepository,
    artistLimit: Int,
    albumPageSize: Int,
    startedAtEpochMillis: Long,
    includeAlbumTracks: Boolean = false,
    onProgress: suspend (LibrarySyncProgress) -> Unit = {},
): LibrarySyncResult {
    val result = syncLibraryIndex(
        sourceId = sourceId,
        provider = provider,
        libraryIndexRepository = libraryIndexRepository,
        artistLimit = artistLimit,
        albumPageSize = albumPageSize,
        startedAtEpochMillis = startedAtEpochMillis,
        includeAlbumTracks = includeAlbumTracks,
        onProgress = onProgress,
    )
    provider.libraryScanStatus()?.signature?.let { signature ->
        libraryIndexRepository.markLibraryScanChecked(sourceId, signature)
    }
    return result
}

/**
 * Preview needs track metadata, not a refresh of artists, genres or scan state. Hearts count as of [startedAtEpochMillis],
 * a time before the call.
 */
suspend fun syncSmartPlaylistPreviewTracks(
    sourceId: String,
    provider: MediaProvider,
    repository: LocalLibraryIndexRepository,
    startedAtEpochMillis: Long,
    onProgress: suspend (LibrarySyncProgress) -> Unit = {},
): Int {
    val seen = mutableSetOf<app.naviamp.domain.TrackId>()
    suspend fun report(phase: LibrarySyncProgressPhase = LibrarySyncProgressPhase.LoadingTracks,
                       albums: Int = 0, total: Int? = null) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        onProgress(LibrarySyncProgress(phase, albumCount = albums, trackCount = seen.size,
            completed = seen.size, total = total))
    }
    suspend fun store(tracks: List<app.naviamp.domain.Track>) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val new = tracks.filter { seen.add(it.id) }
        repository.favorites?.saveServerHearts(sourceId, provider, FavoriteKind.Track, new.map { it.serverHeart() }, startedAtEpochMillis)
        repository.upsertLibraryTracks(sourceId, new)
    }
    report()
    var page = provider.libraryTracksPage(MediaPageRequest(limit = MaximumMediaPageSize))
    if (page != null) {
        while (page != null) {
            val current = page
            store(current.items)
            report(total = current.totalItemCount)
            val next = current.nextRequest
            if (current.items.isEmpty() || next == null) {
                check(current.totalItemCount == null || seen.size >= current.totalItemCount) { "Incomplete track enumeration" }
                check(!current.hasMore) { "Incomplete track enumeration" }
                break
            }
            page = checkNotNull(provider.libraryTracksPage(next))
        }
    } else {
        val albums = linkedMapOf<app.naviamp.domain.AlbumId, Album>()
        var request: MediaPageRequest? = MediaPageRequest(limit = MaximumMediaPageSize)
        report(LibrarySyncProgressPhase.LoadingAlbums)
        while (request != null) {
            val current = provider.albumsPage(request)
            current.items.forEach { albums[it.id] = it }
            report(LibrarySyncProgressPhase.LoadingAlbums, albums.size)
            if (current.items.isEmpty() || current.nextRequest == null) {
                check(current.totalItemCount == null || albums.size >= current.totalItemCount) { "Incomplete album enumeration" }
                check(!current.hasMore) { "Incomplete album enumeration" }
                break
            }
            request = current.nextRequest
        }
        for (album in albums.values) {
            report(albums = albums.size)
            store(provider.album(album.id).tracks)
            report(albums = albums.size)
        }
    }
    // The callback also checks source identity before modifying the completed snapshot.
    report()
    repository.pruneLibraryTracks(sourceId, seen)
    report(LibrarySyncProgressPhase.IndexedLibrary)
    return seen.size
}
