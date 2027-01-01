package app.naviamp.domain.cache

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Genre
import app.naviamp.domain.Lyrics
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.home.FavoriteArtistActivityRepository
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.popular.ArtistPopularTracksRepository
import app.naviamp.domain.settings.PlaybackSessionSettings
import app.naviamp.domain.settings.DefaultWaveformBucketCount
import app.naviamp.domain.source.ConnectionTlsSettings
import app.naviamp.domain.source.ConnectionHeaderDefinition
import app.naviamp.domain.source.ConnectionSecondaryUrl
import app.naviamp.domain.source.MediaSourceIdentity
import app.naviamp.domain.source.SavedMediaSource
import app.naviamp.domain.source.stableLibraryScopeKey
import app.naviamp.domain.source.stableServerConnectionKey
import app.naviamp.domain.waveform.AudioWaveform

interface ImageCacheRepository {
    suspend fun cachedImageBytes(url: String): ByteArray?

    suspend fun imageBytes(url: String): ByteArray

    suspend fun imageBytes(
        url: String,
        fetch: suspend () -> ByteArray,
    ): ByteArray = imageBytes(url)

    /** Uses provider-stable identity while retaining [url] only for the authenticated fetch. */
    suspend fun imageBytesForProvider(
        provider: MediaProvider,
        url: String,
        fetch: suspend () -> ByteArray,
    ): ByteArray = imageBytes(provider.artworkCacheKey(url), fetch)
}

const val MaximumPersistentArtworkCacheBytes: Long = 96L * 1024L * 1024L

interface ProviderResponseCacheRepository {
    suspend fun <T> cachedProviderResponse(
        provider: MediaProvider,
        resourceType: String,
        resourceId: String,
        decode: (String) -> T,
        encode: (T) -> String,
        fetch: suspend () -> T,
        /** False keeps the previous entry and returns the fetched value without storing it. */
        cacheable: (T) -> Boolean = { true },
    ): T

    suspend fun <T> revalidatedProviderResponse(
        provider: MediaProvider,
        resourceType: String,
        resourceId: String,
        maxAgeMillis: Long,
        decode: (String) -> T,
        encode: (T) -> String,
        fetch: suspend () -> T,
        /** False keeps the previous entry and returns the fetched value without storing it. */
        cacheable: (T) -> Boolean = { true },
    ): T = cachedProviderResponse(provider, resourceType, resourceId, decode, encode, fetch, cacheable)

    fun invalidateProviderResponses(
        provider: MediaProvider,
        resourceType: String,
    )

    fun invalidateProviderResponse(
        provider: MediaProvider,
        resourceType: String,
        resourceId: String,
    )

    /** The saved payload for this connection's resource, without fetching; null when none is saved. */
    fun cachedProviderPayload(provider: MediaProvider, resourceType: String, resourceId: String): CachedProviderResponse? = null

    /** Saves [payload] for [cachedProviderPayload], created at the current time. */
    fun storeProviderPayload(provider: MediaProvider, resourceType: String, resourceId: String, payload: String) = Unit

    /** Edits every saved payload of [resourceType] without changing its age; null from [update] leaves one as it is. */
    fun updateProviderPayloads(provider: MediaProvider, resourceType: String, update: (String) -> String?) = Unit

    /** A response from a service outside the media server (for example fanart.tv), shared by every connection. */
    fun cachedExternalResponse(namespace: String, resourceType: String, resourceId: String): CachedProviderResponse? = null

    /** Stores [payload] for [cachedExternalResponse], created at the current time. */
    fun storeExternalResponse(namespace: String, resourceType: String, resourceId: String, payload: String) = Unit
}

interface AudioCacheRepository<CachedFile, CachedMetadata> {
    fun updateAudioCacheLimit(maxBytes: Long)

    fun cachedAudioMetadata(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
    ): CachedMetadata?

    suspend fun cachedAudioFile(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
    ): CachedFile?

    suspend fun cachedAudioFile(
        sourceId: String,
        trackId: TrackId,
    ): CachedFile? = null

    suspend fun cacheAudioTrack(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
    ): CachedFile

    /**
     * Saves the bytes that playback is already streaming for [track] as its cached copy, so the
     * track is not downloaded a second time (#830). [feed] writes the bytes as they arrive and
     * returns the stream's length once every byte is in place; cancelling it discards the partial
     * file. [expectedLengthBytes] is the length of a stored file read by ranges, or null for a
     * stream whose length is known only when it ends, such as a live transcode. Returns null,
     * without calling [feed], when a copy already exists or the store cannot place ranges.
     */
    suspend fun cacheStreamedAudioTrack(
        sourceId: String,
        track: Track,
        quality: StreamQuality,
        expectedLengthBytes: Long?,
        feed: suspend (AudioRangeFile) -> Long,
    ): CachedFile? = null

    /** Positional reads of a copy [cacheStreamedAudioTrack] saved; they fail once the file is gone. */
    fun cachedAudioReader(file: CachedFile): AudioRangeReader? = null

    /** [cacheStreamedAudioTrack], returning the reader playback continues from. */
    suspend fun saveStreamedAudioTrack(
        sourceId: String,
        track: Track,
        quality: StreamQuality,
        expectedLengthBytes: Long?,
        feed: suspend (AudioRangeFile) -> Long,
    ): AudioRangeReader? =
        cacheStreamedAudioTrack(sourceId, track, quality, expectedLengthBytes, feed)?.let(::cachedAudioReader)
}

interface AudioWaveformCacheRepository {
    suspend fun cachedAudioWaveform(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
        bucketCount: Int = DefaultWaveformBucketCount,
    ): AudioWaveform?
}

interface AudioWaveformStorageRepository : AudioWaveformCacheRepository {
    suspend fun storeAudioWaveform(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
        audioFilePath: String?,
        waveform: AudioWaveform,
    ): AudioWaveform
}

interface AudioWaveformRepository : AudioWaveformCacheRepository {
    suspend fun ensureAudioWaveform(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
    ): AudioWaveform?
}

interface LyricsSidecarRepository {
    val onlineProviders: List<app.naviamp.domain.lyrics.LyricsProvider>

    suspend fun providerLyrics(
        sourceId: String,
        provider: MediaProvider,
        trackId: TrackId,
        acceptedTimings: Set<app.naviamp.domain.lyrics.LyricsTiming> = app.naviamp.domain.lyrics.LyricsTiming.entries.toSet(),
    ): Lyrics?

    suspend fun cacheEmbeddedLyrics(
        sourceId: String,
        trackId: TrackId,
        lyrics: Lyrics,
    ): Lyrics

    suspend fun cachedLyrics(sourceId: String, trackId: TrackId): Lyrics?

    suspend fun cachedOnlineLyrics(
        sourceId: String,
        trackId: TrackId,
        providerId: String,
    ): Lyrics?

    suspend fun onlineLyrics(
        sourceId: String,
        track: Track,
        provider: app.naviamp.domain.lyrics.LyricsProvider,
        acceptedTimings: Set<app.naviamp.domain.lyrics.LyricsTiming> = app.naviamp.domain.lyrics.LyricsTiming.entries.toSet(),
    ): Lyrics?
}

interface LyricsOffsetRepository {
    fun lyricsOffsetMillis(sourceId: String, trackId: TrackId): Int?

    fun saveLyricsOffsetMillis(sourceId: String, trackId: TrackId, offsetMillis: Int)
}

interface SidecarStatusRepository {
    fun recordSidecarStatus(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
        sidecarType: String,
        success: Boolean,
        errorMessage: String? = null,
    )
}

data class StoredAudioBytes(
    val filePath: String,
    val sizeBytes: Long,
    /** Type observed in the saved bytes, or the unverified expectation when the probe cannot tell. */
    val contentType: String? = null,
    /** The server confirmed it sent the original file rather than the requested transcode. */
    val servedOriginalFile: Boolean = false,
)

fun interface AudioByteWriter {
    suspend fun write(bytes: ByteArray, count: Int)
}

/** Positional reads of one audio file. */
fun interface AudioRangeReader {
    /** Up to [count] bytes at [offset]; fewer only where the file ends. */
    suspend fun read(offset: Long, count: Int): ByteArray
}

/**
 * One temporary audio file whose bytes arrive out of order, as when playback fetches ranges. It is
 * usable only while the store's write call is running.
 */
interface AudioRangeFile : AudioRangeReader {
    suspend fun write(offset: Long, bytes: ByteArray, count: Int)
}

/** Native filesystem effect for one audio directory. Core chooses names, validates, and records ownership. */
interface AudioByteStore {
    /** Pins the destination for a write and its path lookups, even if the configured directory changes. */
    fun snapshotForWrite(): AudioByteStore = this

    /** Absolute path that [fileName] has in the store's current directory; touches no file. */
    fun audioFilePath(fileName: String): String

    /**
     * Streams into [temporaryFileName], durably flushes it, then renames it within the directory to the
     * name [writeBytes] returns after validation. The temporary file is removed if any step fails.
     */
    suspend fun writeAudioBytes(
        temporaryFileName: String,
        errorMessage: String,
        writeBytes: suspend (AudioByteWriter) -> String,
    ): StoredAudioBytes

    /**
     * [writeAudioBytes] for bytes that arrive out of order: [writeRanges] places and may re-read
     * them, and returns the validated file name. A store without positional access does not
     * support it.
     */
    suspend fun writeAudioRanges(
        temporaryFileName: String,
        errorMessage: String,
        writeRanges: suspend (AudioRangeFile) -> String,
    ): StoredAudioBytes = throw UnsupportedOperationException(errorMessage)

    /** Up to [count] bytes at [offset] of the stored file at [filePath]; fewer only where it ends. */
    suspend fun readAudioBytes(filePath: String, offset: Long, count: Int): ByteArray =
        throw UnsupportedOperationException("This audio store has no positional access.")

    fun deleteAudioBytes(filePath: String)
}

interface DownloadRepository<DownloadedFile, DownloadedTrack> {
    suspend fun downloadedAudioFile(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
    ): DownloadedFile?

    suspend fun downloadedAudioFile(
        sourceId: String,
        trackId: TrackId,
    ): DownloadedFile?

    suspend fun downloadAudioTrack(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
        maxDownloadBytes: Long,
    ): DownloadedFile

    fun downloadedTracks(sourceId: String): List<DownloadedTrack>

    /** Bytes saved downloads use across every source, as the download storage limit counts them; null if unknown. */
    fun downloadedAudioBytes(): Long? = null

    fun removeDownloadedAudio(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
    )

    fun removeDownloadedAudio(
        sourceId: String,
        trackId: TrackId,
    )
}

interface DownloadReplacementRepository<DownloadedFile> {
    suspend fun replaceDownloadedAudioTrack(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
        maxDownloadBytes: Long,
    ): DownloadedFile
}

interface PlaybackHistoryRepository<HistoryItem> {
    fun playbackHistory(sourceId: String, limit: Int = 50): List<HistoryItem>

    fun recordPlaybackHistory(
        sourceId: String,
        track: Track,
        playedAtEpochMillis: Long,
    )
}

interface TrackMetadataRepository {
    fun updateTrack(updatedTrack: Track)
}

interface MediaSourceRepository {
    fun updateAurralCompanion(sourceId: String, companion: app.naviamp.domain.source.AurralCompanion) {
        error("Companion persistence is unavailable.")
    }

    fun latestMediaSource(): SavedMediaSource?

    fun mediaSources(): List<SavedMediaSource>

    fun mediaSource(sourceId: String): SavedMediaSource?
}

/** What deleting a server would remove for good: its downloads, and changes the server has not received yet. */
data class ServerDataSummary(val downloadCount: Long, val downloadBytes: Long, val unsentChangeCount: Long)

/** Everything saved for a server, which is every saved source with the same connection key. */
interface ServerDataRepository {
    /** Null when the server is no longer saved. */
    suspend fun serverDataSummary(sourceId: String): ServerDataSummary?

    /** Deletes the server under every music folder selection. Returns the deleted source ids. */
    suspend fun deleteServer(sourceId: String): Set<String>
}

data class ProviderMediaSourceConnection(
    val displayName: String,
    val baseUrl: String,
    val username: String,
    val token: String,
    val salt: String,
    val nativeToken: String? = null,
    val password: String? = null,
    val tlsSettings: ConnectionTlsSettings = ConnectionTlsSettings(),
    val secondaryUrls: List<ConnectionSecondaryUrl> = emptyList(),
    val customHeaders: List<ConnectionHeaderDefinition> = emptyList(),
    val selectedMusicFolderIds: List<String> = emptyList(),
    val authenticationMode: String = app.naviamp.domain.source.SubsonicAuthToken,
    val aurralCompanion: app.naviamp.domain.source.AurralCompanion? = null,
) {
    fun serverConnectionKey(providerId: String): String =
        stableServerConnectionKey(
            providerId = providerId,
            baseUrl = baseUrl,
            username = username,
        )

    fun libraryScopeKey(): String =
        stableLibraryScopeKey(selectedMusicFolderIds)
}

interface ProviderMediaSourceRepository {
    /**
     * Saves the server off the caller's thread, because other folders also empty its saved lists. When it returns, all of
     * that is saved. Cancelled while it waits, it saves nothing; once it has begun, it finishes first.
     */
    suspend fun saveProviderMediaSource(
        connection: ProviderMediaSourceConnection,
        cacheNamespace: String,
        providerId: String,
        preferredSourceId: String? = null,
    ): MediaSourceIdentity

    /** As [saveProviderMediaSource], on the caller's thread: for an import, whose one transaction also holds the settings. */
    fun upsertProviderMediaSource(
        connection: ProviderMediaSourceConnection,
        cacheNamespace: String,
        providerId: String,
        preferredSourceId: String? = null,
    ): MediaSourceIdentity
}

/**
 * Provider-neutral boundary for one-way changes to remote entity identifiers.
 *
 * Core storage owns the transaction. A provider supplies only its deterministic identifier
 * transform and the target format version after it has established that the connected server
 * uses that format.
 */
interface ProviderIdentityMigrationRepository {
    /** Returns the provider identity format already installed for this source. */
    fun providerIdentityVersion(sourceId: String): Long? = null

    /** Returns the last definitive compatibility check that did not require migration. */
    fun providerIdentityProbeState(sourceId: String): ProviderIdentityProbeState?

    /** Records a definitive check for an unchanged or old-format server build. */
    fun recordProviderIdentityProbeState(sourceId: String, state: ProviderIdentityProbeState)

    fun migrateProviderIdentities(
        sourceId: String,
        providerId: String,
        targetVersion: Long,
        transform: (String) -> String,
    ): ProviderIdentityMigrationResult

}

data class ProviderIdentityProbeState(
    val targetIdentityVersion: Long,
    val serverVersion: String,
)

data class ProviderIdentityMigrationResult(
    val migrated: Boolean,
    val transformedReferences: Int = 0,
    val libraryIndexInvalidated: Boolean = false,
    val providerResponsesInvalidated: Boolean = false,
    val artworkInvalidated: Boolean = false,
)

interface PlaybackSessionRepository {
    fun loadPlaybackSession(sourceId: String? = null): PlaybackSessionSettings?

    fun savePlaybackSession(
        session: PlaybackSessionSettings?,
        sourceId: String? = null,
    )

    fun performanceSnapshot(): PlaybackSessionRepositoryPerformance =
        PlaybackSessionRepositoryPerformance()
}

data class PlaybackSessionRepositoryPerformance(
    val readMillis: Double? = null,
    val decodeMillis: Double? = null,
    val encodeMillis: Double? = null,
    val writeMillis: Double? = null,
    val payloadCharacters: Int? = null,
    val queueRewritten: Boolean? = null,
)

interface LocalLibraryIndexRepository : ArtistPopularTracksRepository, FavoriteArtistActivityRepository {
    /** The saved album and artist lists; null in hosts and tests that save none. */
    val savedLists: app.naviamp.domain.library.LibraryListRepository? get() = null

    /** The hearts shown in [savedLists], and changed together with the actions waiting for a server. */
    val favorites: app.naviamp.domain.library.FavoriteRepository? get() = null

    fun markLibrarySyncStarted(sourceId: String)

    fun markLibrarySyncCompleted(sourceId: String)

    fun upsertLibraryArtists(sourceId: String, artists: List<Artist>)

    fun upsertLibraryAlbums(sourceId: String, albums: List<Album>)

    fun upsertLibraryTracks(sourceId: String, tracks: List<Track>)

    /** Only after complete successful enumeration; never prune on partial, failed or cancelled sync. */
    fun pruneLibraryTracks(sourceId: String, retainedIds: Set<TrackId>) = Unit

    fun artistDiscographyAppearances(
        sourceId: String,
        artistId: ArtistId,
        primaryAlbumIds: Set<AlbumId>,
        limit: Long = 500,
    ): app.naviamp.domain.media.ArtistDiscographyAppearances =
        app.naviamp.domain.media.ArtistDiscographyAppearances()

    fun replaceLibraryGenreInventory(sourceId: String, genres: List<Genre>) = Unit

    fun libraryGenreInventory(sourceId: String): List<app.naviamp.domain.library.LibraryGenreInventoryItem> =
        emptyList()

    fun libraryGenreOntologyProjection(sourceId: String): app.naviamp.domain.library.LibraryGenreOntologyProjection =
        app.naviamp.domain.library.LibraryGenreOntologyProjection()

    /** Canonical names from the complete bundled ontology, independent of library inventory. */
    fun genreOntologyNames(): List<String> = emptyList()

    fun smartPlaylistGenreCatalog(sourceId: String): List<app.naviamp.domain.smartplaylist.SmartPlaylistGenreOption> =
        genreOntologyNames().map { app.naviamp.domain.smartplaylist.SmartPlaylistGenreOption(it) }

    /** The saved tracks by title, all of them without a [limit]. */
    suspend fun libraryTracks(sourceId: String, limit: Long = Long.MAX_VALUE): List<Track>

    fun searchLibrary(sourceId: String, query: String, limit: Long = 50, offset: Long = 0): LibrarySnapshot

    /** Actual listening history, independent of stale provider catalog play-date metadata. */
    fun recentlyPlayedLibraryTracks(sourceId: String, limit: Long = 50): List<Track> = emptyList()

    fun recordLibraryTrackPlayed(sourceId: String, track: Track, playedAtEpochMillis: Long) = Unit

    fun randomLibraryTrackForAlbum(sourceId: String, albumId: AlbumId): Track?

    fun libraryTracksForAlbum(sourceId: String, albumId: AlbumId, limit: Long = 50): List<Track>

    fun libraryTracksForAlbumTitle(
        sourceId: String,
        albumTitle: String,
        artistName: String?,
        limit: Long = 50,
    ): List<Track> = emptyList()

    fun randomLibraryTrackForArtist(sourceId: String, artistId: ArtistId): Track?

    fun libraryTracksForArtist(sourceId: String, artistId: ArtistId, limit: Long = 50): List<Track>

    fun libraryTracksForArtistName(sourceId: String, artistName: String, limit: Long = 50): List<Track>

    fun relatedLibraryTracks(sourceId: String, track: Track, limit: Long = 40): List<Track>

    fun libraryIndexStats(sourceId: String): LibraryIndexStats

    fun libraryAlbumYears(sourceId: String): List<LibraryAlbumYear>

    suspend fun clearLibraryData(sourceId: String? = null)
}

interface CacheMaintenanceRepository<Stats> {
    suspend fun clearProviderData()

    suspend fun clearCacheData()

    suspend fun clearDownloadData()

    suspend fun clearAll()

    /** Removes music folder selections that were replaced and not used since. Returns how many. */
    suspend fun pruneUnusedSourceScopes(
        activeSourceIds: Set<String>,
        lastConnectedBeforeEpochMillis: Long,
        limit: Long = 20,
    ): Int = 0

    /** Converts the hearts and lists that earlier versions saved. Once that is done, this does nothing. */
    suspend fun convertSavedLibrary() {}

    /** Removes what servers deleted in earlier versions left behind. Once it is all gone, this does nothing. */
    suspend fun removeLeftovers() {}

    /**
     * Gives unused space inside the storage file back to the device. Returns false when [isIdle] said the app is
     * busy, so it should be tried again later, and true when asking again in this session does not help.
     */
    suspend fun reclaimSpace(isIdle: () -> Boolean): Boolean = true

    fun stats(): Stats
}

data class StorageCacheStats(
    val databaseLabel: String = "",
    val databaseBytes: Long = 0L,
    val mediaSourceCount: Long = 0L,
    val playbackSessionCount: Long = 0L,
    val imageCount: Long = 0L,
    val imageBytes: Long = 0L,
    val responseCount: Long = 0L,
    val audioCount: Long = 0L,
    val audioBytes: Long = 0L,
    val downloadCount: Long = 0L,
    val downloadBytes: Long = 0L,
    val audioWaveformCount: Long = 0L,
    val audioWaveformBytes: Long = 0L,
    val lyricsCount: Long = 0L,
    val lyricsBytes: Long = 0L,
    val libraryArtistCount: Long = 0L,
    val libraryAlbumCount: Long = 0L,
    val libraryTrackCount: Long = 0L,
    val pendingProviderActionCount: Long = 0L,
    val pendingListenCount: Long = 0L,
    val failedPendingProviderActionCount: Long = 0L,
    val hotImageCount: Int = 0,
    val hotImageBytes: Long = 0L,
    val maxImageBytes: Long = 0L,
    val maxAudioBytes: Long = 0L,
    val maxAudioWaveformBytes: Long = 0L,
    val maxHotImageBytes: Long = 0L,
    val audioCacheDirectory: String = "",
    val downloadDirectory: String = "",
)

data class LibrarySnapshot(
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val tracks: List<Track> = emptyList(),
) {
    val isEmpty: Boolean
        get() = artists.isEmpty() && albums.isEmpty() && tracks.isEmpty()
}

data class LibraryIndexStats(
    val artistCount: Long,
    val albumCount: Long,
    val trackCount: Long,
) {
    val hasUsableIndex: Boolean
        get() = artistCount > 0L || albumCount > 0L || trackCount > 0L
}

data class LibraryAlbumYear(
    val year: Int,
    val albumCount: Long,
)
