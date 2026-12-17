package app.naviamp.storage

import app.naviamp.domain.AlbumId
import app.naviamp.domain.cache.DownloadStorageLimitExceededMessage
import app.naviamp.domain.ArtistId
import app.naviamp.domain.AudioInfo
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.AudioByteStoreService
import app.naviamp.domain.cache.AudioRangeFile
import app.naviamp.domain.cache.AudioCacheRepository
import app.naviamp.domain.cache.CachedAudioEvictionCandidate
import app.naviamp.domain.cache.DownloadRepository
import app.naviamp.domain.cache.DownloadReplacementRepository
import app.naviamp.domain.cache.StoredAudioBytes
import app.naviamp.domain.cache.downloadContentType
import app.naviamp.domain.cache.planAudioCacheEviction
import app.naviamp.domain.cache.toStoredAudioQuality
import app.naviamp.domain.provider.MediaProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

data class StorageCachedAudioFile(
    val filePath: String,
    val sizeBytes: Long,
    val contentType: String?,
    val qualityKey: String,
    /** The server confirmed it sent the original file for this requested quality. */
    val servedOriginalFile: Boolean = false,
) {
    val streamQuality: StreamQuality?
        get() = qualityKey.toStoredAudioQuality()
}

data class StorageCachedAudioMetadata(
    val filePath: String,
    val exists: Boolean,
    val sizeBytes: Long,
    val contentType: String?,
    val createdAtEpochMillis: Long,
    val lastAccessedEpochMillis: Long,
)

data class StorageDownloadedAudioFile(
    val filePath: String,
    val sizeBytes: Long,
    val contentType: String?,
    val qualityKey: String,
) {
    val streamQuality: StreamQuality?
        get() = qualityKey.toStoredAudioQuality()
}

data class StorageDownloadedTrack(
    val track: Track,
    val filePath: String,
    val sizeBytes: Long,
    val contentType: String?,
    val qualityKey: String,
    val downloadedAtEpochMillis: Long,
)

/**
 * Portable SQL/download/cache repository shared by every host.
 *
 * Hosts supply only atomic byte storage and exact native file effects. Core owns identities,
 * download replacement, limits, metadata, LRU eviction, missing-file repair, and row lifetime.
 */
class StorageAudioStore(
    private val queries: NaviampStorageQueries,
    private val audioCacheByteStoreService: AudioByteStoreService,
    private val downloadAudioByteStoreService: AudioByteStoreService,
    private val nowEpochMillis: () -> Long,
    private val cachedAudioFileExists: (String) -> Boolean,
    private val downloadedAudioFileExists: (String) -> Boolean,
    private val deleteKnownAudioCacheFile: (String) -> Boolean,
    private val deleteKnownDownloadFile: (String) -> Boolean,
    private val workContext: CoroutineContext = EmptyCoroutineContext,
    private var maxAudioCacheBytes: Long,
    private val protectedTrackIds: () -> Set<String> = ::emptySet,
) : AudioCacheRepository<StorageCachedAudioFile, StorageCachedAudioMetadata>,
    DownloadRepository<StorageDownloadedAudioFile, StorageDownloadedTrack>,
    DownloadReplacementRepository<StorageDownloadedAudioFile> {

    private val downloadMutationMutex = Mutex()
    private val reconcileMutex = Mutex()
    private var reconciled = false

    override fun updateAudioCacheLimit(maxBytes: Long) {
        maxAudioCacheBytes = maxBytes.coerceAtLeast(0L)
        trimAudioStore()
    }

    override fun cachedAudioMetadata(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
    ): StorageCachedAudioMetadata? {
        val row = queries.selectCachedAudioMetadata(
            source_id = sourceId,
            remote_track_id = trackId.value,
            quality_key = quality.cacheKey(),
        ).executeAsOneOrNull() ?: return null
        return StorageCachedAudioMetadata(
            filePath = row.file_path,
            exists = cachedAudioFileExists(row.file_path),
            sizeBytes = row.size_bytes,
            contentType = row.content_type,
            createdAtEpochMillis = row.created_at_epoch_millis,
            lastAccessedEpochMillis = row.last_accessed_epoch_millis,
        )
    }

    override suspend fun cachedAudioFile(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
    ): StorageCachedAudioFile? = withContext(workContext) {
        val qualityKey = quality.cacheKey()
        val row = queries.selectCachedAudio(
            source_id = sourceId,
            remote_track_id = trackId.value,
            quality_key = qualityKey,
        ).executeAsOneOrNull() ?: return@withContext null
        if (!cachedAudioFileExists(row.file_path)) {
            queries.deleteCachedAudio(sourceId, trackId.value, qualityKey)
            return@withContext null
        }
        queries.touchCachedAudio(nowEpochMillis(), sourceId, trackId.value, qualityKey)
        row.toCachedAudioFile()
    }

    override suspend fun cachedAudioFile(
        sourceId: String,
        trackId: TrackId,
    ): StorageCachedAudioFile? = withContext(workContext) {
        val row = queries.selectAnyCachedAudio(
            source_id = sourceId,
            remote_track_id = trackId.value,
        ).executeAsOneOrNull() ?: return@withContext null
        if (!cachedAudioFileExists(row.file_path)) {
            queries.deleteCachedAudio(sourceId, trackId.value, row.quality_key)
            return@withContext null
        }
        queries.touchCachedAudio(nowEpochMillis(), sourceId, trackId.value, row.quality_key)
        row.toCachedAudioFile()
    }

    override suspend fun cacheAudioTrack(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
    ): StorageCachedAudioFile = withContext(workContext) {
        cachedAudioFile(sourceId, track.id, quality)?.let { return@withContext it }
        val qualityKey = quality.cacheKey()
        val request = StreamRequest(
            trackId = track.id,
            quality = quality,
            expectsOriginalFile = quality != StreamQuality.Original && provider.sendsOriginalFile(track, quality),
        )
        // Only the original size can confirm the original file; look it up when older metadata has none.
        val originalSizeBytes = track.audioInfo?.sizeBytes ?: if (request.expectsOriginalFile) {
            try {
                provider.track(track.id)?.audioInfo?.sizeBytes
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        writeTrackedAudio(
            storeKind = CacheStoreKind,
            write = { recordPendingFile ->
                audioCacheByteStoreService.writeProviderAudio(
                    sourceId = sourceId,
                    trackId = track.id,
                    qualityKey = qualityKey,
                    contentType = quality.downloadContentType(track.audioInfo?.contentType),
                    provider = provider,
                    streamUrl = provider.streamUrl(request),
                    errorMessage = "Could not cache audio track.",
                    recordPendingFile = recordPendingFile,
                    streamRequest = request,
                    originalSizeBytes = originalSizeBytes,
                )
            },
        ) { stored -> recordCachedAudio(sourceId, track.id, qualityKey, stored) }
    }

    override suspend fun cacheStreamedAudioTrack(
        sourceId: String,
        track: Track,
        quality: StreamQuality,
        expectedLengthBytes: Long?,
        feed: suspend (AudioRangeFile) -> Long,
    ): StorageCachedAudioFile? = withContext(workContext) {
        if ((expectedLengthBytes != null && expectedLengthBytes <= 0L) ||
            cachedAudioFile(sourceId, track.id, quality) != null) return@withContext null
        val qualityKey = quality.cacheKey()
        // This stream's file when another copy took the cache row first; see below.
        var playingOnly: String? = null
        try {
            writeTrackedAudio(
                storeKind = CacheStoreKind,
                keepJournaled = { path -> path == playingOnly },
                write = { recordPendingFile ->
                    audioCacheByteStoreService.writeStreamedAudio(
                        sourceId = sourceId,
                        trackId = track.id,
                        qualityKey = qualityKey,
                        contentType = quality.downloadContentType(track.audioInfo?.contentType),
                        errorMessage = "Could not cache audio track.",
                        expectedLengthBytes = expectedLengthBytes,
                        originalSizeBytes = track.audioInfo?.sizeBytes,
                        recordPendingFile = recordPendingFile,
                        feed = feed,
                    )
                },
            ) { stored ->
                // A download of the same track may have finished while this one streamed. That copy
                // keeps the cache row, but playback goes on reading the bytes it started with: two
                // live encodes can differ in headers, frames and length. This file stays journaled
                // and unreferenced, so the next launch's reconciliation removes it.
                val existing = queries.selectCachedAudio(sourceId, track.id.value, qualityKey).executeAsOneOrNull()
                    ?.takeIf { cachedAudioFileExists(it.file_path) }
                if (existing == null) {
                    recordCachedAudio(sourceId, track.id, qualityKey, stored)
                } else {
                    playingOnly = stored.filePath
                    StorageCachedAudioFile(stored.filePath, stored.sizeBytes, stored.contentType, qualityKey, stored.servedOriginalFile)
                }
            }
        } catch (_: UnsupportedOperationException) {
            null
        }
    }

    override fun cachedAudioReader(file: StorageCachedAudioFile): app.naviamp.domain.cache.AudioRangeReader =
        app.naviamp.domain.cache.AudioRangeReader { offset, count ->
            withContext(workContext) { audioCacheByteStoreService.readAudio(file.filePath, offset, count) }
        }

    private fun recordCachedAudio(
        sourceId: String,
        trackId: TrackId,
        qualityKey: String,
        stored: StoredAudioBytes,
    ): StorageCachedAudioFile {
        val now = nowEpochMillis()
        queries.transaction {
            queries.upsertCachedAudio(
                source_id = sourceId,
                remote_track_id = trackId.value,
                quality_key = qualityKey,
                file_path = stored.filePath,
                size_bytes = stored.sizeBytes,
                content_type = stored.contentType,
                created_at_epoch_millis = now,
                last_accessed_epoch_millis = now,
            )
            queries.setCachedAudioServedOriginalFile(
                served_original_file = if (stored.servedOriginalFile) 1L else 0L,
                source_id = sourceId,
                remote_track_id = trackId.value,
                quality_key = qualityKey,
            )
        }
        trimAudioStore()
        return StorageCachedAudioFile(stored.filePath, stored.sizeBytes, stored.contentType, qualityKey, stored.servedOriginalFile)
    }

    override suspend fun downloadedAudioFile(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
    ): StorageDownloadedAudioFile? = withContext(workContext) {
        val qualityKey = quality.cacheKey()
        val row = queries.selectDownloadedAudioFile(
            source_id = sourceId,
            remote_track_id = trackId.value,
            quality_key = qualityKey,
        ).executeAsOneOrNull() ?: return@withContext null
        if (!downloadedAudioFileExists(row.file_path)) {
            queries.deleteDownloadedAudio(sourceId, trackId.value, qualityKey)
            return@withContext null
        }
        row.toDownloadedAudioFile()
    }

    override suspend fun downloadedAudioFile(
        sourceId: String,
        trackId: TrackId,
    ): StorageDownloadedAudioFile? = withContext(workContext) {
        val row = queries.selectDownloadedAudioFileForTrack(
            source_id = sourceId,
            remote_track_id = trackId.value,
        ).executeAsOneOrNull() ?: return@withContext null
        if (!downloadedAudioFileExists(row.file_path)) {
            queries.deleteDownloadedAudio(sourceId, trackId.value, row.quality_key)
            return@withContext null
        }
        row.toDownloadedAudioFile()
    }

    override suspend fun downloadAudioTrack(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
        maxDownloadBytes: Long,
    ): StorageDownloadedAudioFile = withContext(workContext) {
        downloadMutationMutex.withLock {
            downloadedAudioFile(sourceId, track.id)?.let { return@withLock it }
            val limit = maxDownloadBytes.coerceAtLeast(0L)
            writeDownload(sourceId, provider, track, quality, limit - queries.downloadedAudioSize().executeAsOne()) { stored ->
                if (queries.downloadedAudioSize().executeAsOne() + stored.sizeBytes > limit) {
                    throw IllegalStateException(DownloadStorageLimitExceededMessage)
                }
                upsertDownloadedAudio(sourceId, track, quality.cacheKey(), stored, nowEpochMillis())
                emptyList()
            }
        }
    }

    /** Keeps every existing copy of [track] until the validated replacement is committed. */
    override suspend fun replaceDownloadedAudioTrack(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
        maxDownloadBytes: Long,
    ): StorageDownloadedAudioFile = withContext(workContext) {
        downloadMutationMutex.withLock {
            val limit = maxDownloadBytes.coerceAtLeast(0L)
            fun existingRows() = queries.selectDownloadedAudio(sourceId).executeAsList()
                .filter { it.remote_track_id == track.id.value }
            fun othersSize() = queries.downloadedAudioSize().executeAsOne() - existingRows().sumOf { it.size_bytes }
            writeDownload(sourceId, provider, track, quality, limit - othersSize()) { stored ->
                if (othersSize() + stored.sizeBytes > limit) throw IllegalStateException(DownloadStorageLimitExceededMessage)
                val obsolete = existingRows().map { it.file_path }.filter { it != stored.filePath }.distinct()
                val now = nowEpochMillis()
                obsolete.forEach { path -> queries.insertPendingAudioFile(path, DownloadStoreKind, now) }
                queries.deleteDownloadedAudioForTrack(sourceId, track.id.value)
                upsertDownloadedAudio(sourceId, track, quality.cacheKey(), stored, now)
                obsolete
            }
        }
    }

    /**
     * Finishes any write a previous process left between its file and database steps. It runs before
     * this instance's first write so it never sees that write's own pending paths.
     */
    suspend fun reconcileInterruptedAudioWrites() = withContext(workContext) {
        if (reconciled) return@withContext
        reconcileMutex.withLock {
            if (reconciled) return@withLock
            queries.selectPendingAudioFiles().executeAsList().forEach(::settlePendingAudioFile)
            reconciled = true
        }
    }

    private suspend fun writeDownload(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
        remainingBytes: Long,
        recordRows: (StoredAudioBytes) -> List<String>,
    ): StorageDownloadedAudioFile {
        val qualityKey = quality.cacheKey()
        return writeTrackedAudio(
            storeKind = DownloadStoreKind,
            write = { recordPendingFile ->
                downloadAudioByteStoreService.writeProviderAudio(
                    sourceId = sourceId,
                    trackId = track.id,
                    qualityKey = qualityKey,
                    contentType = quality.downloadContentType(track.audioInfo?.contentType),
                    provider = provider,
                    streamUrl = provider.downloadUrl(StreamRequest(trackId = track.id, quality = quality)),
                    errorMessage = "Could not download audio track.",
                    maxBytes = remainingBytes.coerceAtLeast(0L),
                    sizeLimitErrorMessage = DownloadStorageLimitExceededMessage,
                    recordPendingFile = recordPendingFile,
                )
            },
        ) { stored ->
            val obsolete = queries.transactionWithResult { recordRows(stored) }
            obsolete.forEach { path ->
                queries.selectPendingAudioFile(path).executeAsOneOrNull()?.let(::settlePendingAudioFile)
            }
            StorageDownloadedAudioFile(stored.filePath, stored.sizeBytes, stored.contentType, qualityKey)
        }
    }

    /**
     * Journals every path before the filesystem can create it, then deletes whichever of them the
     * database step did not reference. A crash leaves the journal for [reconcileInterruptedAudioWrites].
     * Paths matching [keepJournaled] stay on disk and journaled until that next reconciliation.
     */
    private suspend fun <T> writeTrackedAudio(
        storeKind: String,
        keepJournaled: (String) -> Boolean = { false },
        write: suspend (recordPendingFile: (String) -> Unit) -> StoredAudioBytes,
        recordRows: (StoredAudioBytes) -> T,
    ): T {
        reconcileInterruptedAudioWrites()
        val pendingPaths = mutableListOf<String>()
        try {
            val stored = write { path ->
                queries.insertPendingAudioFile(path, storeKind, nowEpochMillis())
                pendingPaths += path
            }
            return recordRows(stored)
        } finally {
            pendingPaths.filterNot(keepJournaled).forEach { path ->
                queries.selectPendingAudioFile(path).executeAsOneOrNull()?.let(::settlePendingAudioFile)
            }
        }
    }

    private fun settlePendingAudioFile(pending: Pending_audio_file) {
        val path = pending.file_path
        if (queries.audioFileReferenceCount(path).executeAsOne() > 0L) {
            queries.deletePendingAudioFile(path)
            return
        }
        val download = pending.store_kind == DownloadStoreKind
        val exists = if (download) downloadedAudioFileExists(path) else cachedAudioFileExists(path)
        val deleted = !exists || (if (download) deleteKnownDownloadFile(path) else deleteKnownAudioCacheFile(path))
        // An undeletable file stays journaled and is retried by a later reconciliation.
        if (deleted) queries.deletePendingAudioFile(path)
    }

    override fun downloadedAudioBytes(): Long = queries.downloadedAudioSize().executeAsOne()

    override fun downloadedTracks(sourceId: String): List<StorageDownloadedTrack> =
        queries.selectDownloadedAudio(sourceId).executeAsList().map { row ->
            StorageDownloadedTrack(
                track = row.toTrack(),
                filePath = row.file_path,
                sizeBytes = row.size_bytes,
                contentType = row.content_type,
                qualityKey = row.quality_key,
                downloadedAtEpochMillis = row.downloaded_at_epoch_millis,
            )
        }

    override fun removeDownloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) {
        val qualityKey = quality.cacheKey()
        queries.selectDownloadedAudioFile(sourceId, trackId.value, qualityKey).executeAsOneOrNull()?.let { row ->
            if (!downloadedAudioFileExists(row.file_path) || deleteKnownDownloadFile(row.file_path)) {
                queries.deleteDownloadedAudio(sourceId, trackId.value, qualityKey)
            }
        }
    }

    override fun removeDownloadedAudio(sourceId: String, trackId: TrackId) {
        queries.selectDownloadedAudio(sourceId).executeAsList()
            .filter { it.remote_track_id == trackId.value }
            .forEach { row ->
                if (!downloadedAudioFileExists(row.file_path) || deleteKnownDownloadFile(row.file_path)) {
                    queries.deleteDownloadedAudio(row.source_id, row.remote_track_id, row.quality_key)
                }
            }
    }

    private fun trimAudioStore() {
        var cacheSize = queries.audioCacheSize().executeAsOne()
        if (cacheSize <= maxAudioCacheBytes) return
        val oldest = queries.oldestCachedAudio(100).executeAsList()
        val paths = oldest.associate { Triple(it.source_id, it.remote_track_id, it.quality_key) to it.file_path }
        val plan = planAudioCacheEviction(
            currentSizeBytes = cacheSize,
            maxSizeBytes = maxAudioCacheBytes,
            oldestFirstCandidates = oldest.map {
                CachedAudioEvictionCandidate(it.source_id, it.remote_track_id, it.quality_key, it.size_bytes)
            },
            protectedTrackIds = protectedTrackIds(),
        )
        plan.candidatesToEvict.forEach { candidate ->
            val path = paths[Triple(candidate.sourceId, candidate.trackId, candidate.qualityKey)] ?: return@forEach
            if (!cachedAudioFileExists(path) || deleteKnownAudioCacheFile(path)) {
                queries.deleteCachedAudio(candidate.sourceId, candidate.trackId, candidate.qualityKey)
                cacheSize -= candidate.sizeBytes
            }
        }
    }

    private fun upsertDownloadedAudio(
        sourceId: String,
        track: Track,
        qualityKey: String,
        stored: StoredAudioBytes,
        downloadedAtEpochMillis: Long,
    ) {
        queries.upsertDownloadedAudio(
            source_id = sourceId,
            remote_track_id = track.id.value,
            quality_key = qualityKey,
            file_path = stored.filePath,
            size_bytes = stored.sizeBytes,
            content_type = stored.contentType,
            title = track.title,
            artist_id = track.artistId?.value,
            artist_name = track.artistName,
            album_id = track.albumId?.value,
            album_title = track.albumTitle,
            album_release_year = track.albumReleaseYear?.toLong(),
            original_release_year = track.originalReleaseYear?.toLong(),
            disc_number = track.discNumber?.toLong(),
            track_number = track.trackNumber?.toLong(),
            disc_title = track.discTitle,
            disc_cover_art_id = track.discCoverArtId,
            duration_seconds = track.durationSeconds?.toLong(),
            cover_art_id = track.coverArtId,
            audio_codec = track.audioInfo?.codec,
            audio_bitrate_kbps = track.audioInfo?.bitrateKbps?.toLong(),
            audio_content_type = track.audioInfo?.contentType,
            audio_bit_depth = track.audioInfo?.bitDepth?.toLong(),
            audio_sampling_rate_hz = track.audioInfo?.samplingRateHz?.toLong(),
            favorited_at_iso8601 = track.favoritedAtIso8601,
            user_rating = track.userRating?.toLong(),
            downloaded_at_epoch_millis = downloadedAtEpochMillis,
        )
    }
}

private fun Cached_audio.toCachedAudioFile() =
    StorageCachedAudioFile(file_path, size_bytes, content_type, quality_key, served_original_file != 0L)

private fun Downloaded_audio.toDownloadedAudioFile() =
    StorageDownloadedAudioFile(file_path, size_bytes, content_type, quality_key)

private fun Downloaded_audio.toTrack(): Track = Track(
    id = TrackId(remote_track_id),
    title = title,
    artistId = artist_id?.let(::ArtistId),
    artistName = artist_name,
    albumId = album_id?.let(::AlbumId),
    albumTitle = album_title,
    albumReleaseYear = album_release_year?.toInt(),
    originalReleaseYear = original_release_year?.toInt(),
    discNumber = disc_number?.toInt(),
    trackNumber = track_number?.toInt(),
    discTitle = disc_title,
    discCoverArtId = disc_cover_art_id,
    durationSeconds = duration_seconds?.toInt(),
    coverArtId = cover_art_id,
    audioInfo = AudioInfo(
        codec = audio_codec,
        bitrateKbps = audio_bitrate_kbps?.toInt(),
        contentType = audio_content_type ?: content_type,
        bitDepth = audio_bit_depth?.toInt(),
        samplingRateHz = audio_sampling_rate_hz?.toInt(),
    ).takeIf {
        it.codec != null || it.bitrateKbps != null || it.contentType != null ||
            it.bitDepth != null || it.samplingRateHz != null
    },
    replayGain = null,
    favoritedAtIso8601 = favorited_at_iso8601,
    userRating = user_rating?.toInt(),
)

private const val CacheStoreKind = "cache"
private const val DownloadStoreKind = "download"

private fun StreamQuality.cacheKey(): String = when (this) {
    StreamQuality.Original -> "original"
    is StreamQuality.Transcoded -> "transcoded:${codec.name.lowercase()}:$bitrateKbps"
}
