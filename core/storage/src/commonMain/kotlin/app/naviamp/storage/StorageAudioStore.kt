package app.naviamp.storage

import app.cash.sqldelight.TransactionCallbacks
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 *
 * Short file checks and deletions stay in the same [NaviampStorageExecutor.write] as the rows they belong to.
 * Transfers and the files they fill run in [NaviampStorageExecutor.files], so they never hold the writer.
 */
class StorageAudioStore(
    private val queries: NaviampStorageQueries,
    private val audioCacheByteStoreService: AudioByteStoreService,
    private val downloadAudioByteStoreService: AudioByteStoreService,
    private val nowEpochMillis: () -> Long,
    private val executor: NaviampStorageExecutor,
    private val journal: StorageFileJournal,
    private var maxAudioCacheBytes: Long,
    private val protectedTrackIds: () -> Set<String> = ::emptySet,
) : AudioCacheRepository<StorageCachedAudioFile, StorageCachedAudioMetadata>,
    DownloadRepository<StorageDownloadedAudioFile, StorageDownloadedTrack>,
    DownloadReplacementRepository<StorageDownloadedAudioFile> {

    private val downloadMutationMutex = Mutex()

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
            exists = journal.fileExists(row.file_path, CacheStoreKind),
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
    ): StorageCachedAudioFile? = usableCachedAudio {
        queries.selectCachedAudio(
            source_id = sourceId,
            remote_track_id = trackId.value,
            quality_key = quality.cacheKey(),
        ).executeAsOneOrNull()
    }

    override suspend fun cachedAudioFile(
        sourceId: String,
        trackId: TrackId,
    ): StorageCachedAudioFile? = usableCachedAudio {
        queries.selectAnyCachedAudio(
            source_id = sourceId,
            remote_track_id = trackId.value,
        ).executeAsOneOrNull()
    }

    /** Records the use of the row [select] finds, or removes the row when its file is gone, not only out of reach. */
    private suspend fun usableCachedAudio(select: () -> Cached_audio?): StorageCachedAudioFile? {
        if (executor.read(select) == null) return null
        return executor.write {
            // Another write may have replaced or evicted the row since it was read.
            val row = select() ?: return@write null
            if (!journal.fileExists(row.file_path, CacheStoreKind)) {
                if (journal.fileOfRowIsGone(row.file_path)) queries.deleteCachedAudio(row.source_id, row.remote_track_id, row.quality_key)
                return@write null
            }
            queries.touchCachedAudio(nowEpochMillis(), row.source_id, row.remote_track_id, row.quality_key)
            row.toCachedAudioFile()
        }
    }

    override suspend fun cacheAudioTrack(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
    ): StorageCachedAudioFile = executor.files {
        cachedAudioFile(sourceId, track.id, quality)?.let { return@files it }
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
        ) { stored -> recordCachedAudio(sourceId, track.id, qualityKey, stored) }.toCachedAudioFile(qualityKey)
    }

    override suspend fun cacheStreamedAudioTrack(
        sourceId: String,
        track: Track,
        quality: StreamQuality,
        expectedLengthBytes: Long?,
        feed: suspend (AudioRangeFile) -> Long,
    ): StorageCachedAudioFile? = executor.files {
        if ((expectedLengthBytes != null && expectedLengthBytes <= 0L) ||
            cachedAudioFile(sourceId, track.id, quality) != null) return@files null
        val qualityKey = quality.cacheKey()
        try {
            writeTrackedAudio(
                storeKind = CacheStoreKind,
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
                    ?.takeIf { journal.fileExists(it.file_path, CacheStoreKind) }
                if (existing == null) recordCachedAudio(sourceId, track.id, qualityKey, stored)
            }.toCachedAudioFile(qualityKey)
        } catch (_: UnsupportedOperationException) {
            null
        }
    }

    override fun cachedAudioReader(file: StorageCachedAudioFile): app.naviamp.domain.cache.AudioRangeReader =
        app.naviamp.domain.cache.AudioRangeReader { offset, count ->
            executor.files { audioCacheByteStoreService.readAudio(file.filePath, offset, count) }
        }

    private fun TransactionCallbacks.recordCachedAudio(
        sourceId: String,
        trackId: TrackId,
        qualityKey: String,
        stored: StoredAudioBytes,
    ) {
        val now = nowEpochMillis()
        val replaced = queries.selectCachedAudio(sourceId, trackId.value, qualityKey).executeAsOneOrNull()?.file_path
        if (replaced != null && replaced != stored.filePath) {
            // Playback may still be reading it, so the next launch's reconciliation removes it.
            journal.record(replaced, CacheStoreKind)
        }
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
        afterCommit { trimAudioStore() }
    }

    override suspend fun downloadedAudioFile(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
    ): StorageDownloadedAudioFile? = usableDownloadedAudio {
        queries.selectDownloadedAudioFile(
            source_id = sourceId,
            remote_track_id = trackId.value,
            quality_key = quality.cacheKey(),
        ).executeAsList()
    }

    override suspend fun downloadedAudioFile(
        sourceId: String,
        trackId: TrackId,
    ): StorageDownloadedAudioFile? = usableDownloadedAudio {
        queries.selectDownloadedAudioFilesForTrack(
            source_id = sourceId,
            remote_track_id = trackId.value,
        ).executeAsList()
    }

    /** The first of the rows [select] finds whose file can be used. Rows whose file is gone, not only out of reach, are removed. */
    private suspend fun usableDownloadedAudio(select: () -> List<Downloaded_audio_with_heart>): StorageDownloadedAudioFile? {
        fun usableAndGone(): Pair<Downloaded_audio_with_heart?, List<Downloaded_audio_with_heart>> {
            val (usable, missing) = select().partition { journal.fileExists(it.file_path, DownloadStoreKind) }
            return usable.firstOrNull() to missing.filter { journal.fileOfRowIsGone(it.file_path) }
        }
        val (found, gone) = executor.read(::usableAndGone)
        if (gone.isEmpty()) return found?.toDownloadedAudioFile()
        return executor.write {
            // Another write may have replaced the rows since they were read.
            val (current, goneNow) = usableAndGone()
            // Playback waits for this, so a row that can hold the only copy of a heart stays until that is converted.
            goneNow.filter { queries.heartsAreConverted(it.source_id) }
                .forEach { queries.deleteDownloadedAudio(it.source_id, it.remote_track_id, it.quality_key) }
            current?.toDownloadedAudioFile()
        }
    }

    override suspend fun downloadAudioTrack(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
        maxDownloadBytes: Long,
    ): StorageDownloadedAudioFile = executor.files {
        downloadMutationMutex.withLock {
            downloadedAudioFile(sourceId, track.id)?.let { return@withLock it }
            val limit = maxDownloadBytes.coerceAtLeast(0L)
            val remainingBytes = executor.read { limit - queries.downloadedAudioSize().executeAsOne() }
            writeDownload(sourceId, provider, track, quality, remainingBytes) { stored ->
                if (queries.downloadedAudioSize().executeAsOne() + stored.sizeBytes > limit) {
                    throw IllegalStateException(DownloadStorageLimitExceededMessage)
                }
                upsertDownloadedAudio(sourceId, track, quality.cacheKey(), stored, nowEpochMillis())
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
    ): StorageDownloadedAudioFile = executor.files {
        downloadMutationMutex.withLock {
            val limit = maxDownloadBytes.coerceAtLeast(0L)
            fun existingRows() = queries.selectDownloadedAudio(sourceId).executeAsList()
                .filter { it.remote_track_id == track.id.value }
            fun othersSize() = queries.downloadedAudioSize().executeAsOne() - existingRows().sumOf { it.size_bytes }
            val remainingBytes = executor.read { limit - othersSize() }
            writeDownload(sourceId, provider, track, quality, remainingBytes) { stored ->
                if (othersSize() + stored.sizeBytes > limit) throw IllegalStateException(DownloadStorageLimitExceededMessage)
                val obsolete = existingRows().map { it.file_path }.filter { it != stored.filePath }.distinct()
                obsolete.forEach { path -> journal.record(path, DownloadStoreKind) }
                queries.deleteDownloadedAudioForTrack(sourceId, track.id.value)
                upsertDownloadedAudio(sourceId, track, quality.cacheKey(), stored, nowEpochMillis())
                afterCommit { obsolete.forEach(journal::settle) }
            }
        }
    }

    /** Finishes any write a previous process left between its file and database steps. */
    suspend fun reconcileInterruptedAudioWrites() = journal.settleAll(executor)

    private suspend fun writeDownload(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
        remainingBytes: Long,
        recordRows: TransactionCallbacks.(StoredAudioBytes) -> Unit,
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
            recordRows = { stored ->
                queries.convertHearts(sourceId, nowEpochMillis())
                recordRows(stored)
            },
        ).let { stored -> StorageDownloadedAudioFile(stored.filePath, stored.sizeBytes, stored.contentType, qualityKey) }
    }

    /**
     * Journals every path before the filesystem can create it. [recordRows] and the end of the journal entries
     * commit together, so no other write can come between them. A saved file that [recordRows] left without a row
     * is in use by playback only: it stays journaled for the next launch's [reconcileInterruptedAudioWrites],
     * which also finishes what a crash leaves behind. When the write fails, every path is deleted.
     * Cancellation stops the transfer, never the steps after it, so journal, files and rows keep agreeing.
     */
    private suspend fun writeTrackedAudio(
        storeKind: String,
        write: suspend (recordPendingFile: suspend (String) -> Unit) -> StoredAudioBytes,
        recordRows: TransactionCallbacks.(StoredAudioBytes) -> Unit,
    ): StoredAudioBytes {
        val pendingPaths = mutableListOf<String>()
        var folderWasMissing = false
        try {
            val stored = write { path ->
                // Remembered first: a cancelled caller gets no answer even when the row was written.
                pendingPaths += path
                executor.write {
                    if (pendingPaths.size == 1) folderWasMissing = !journal.folderAvailable(path)
                    journal.record(path, storeKind)
                }
            }
            withContext(NonCancellable) {
                executor.write {
                    queries.transaction {
                        queries.takeWriteLock()
                        // Once committed, a later write may already have journaled these paths for its own reasons.
                        afterCommit { pendingPaths.clear() }
                        recordRows(stored)
                        pendingPaths.filter { it != stored.filePath }.forEach(journal::settle)
                        if (queries.audioFileReferenceCount(stored.filePath).executeAsOne() > 0L) journal.settle(stored.filePath)
                    }
                }
            }
            return stored
        } finally {
            if (pendingPaths.isNotEmpty()) {
                withContext(NonCancellable) {
                    executor.write {
                        pendingPaths.forEach { path ->
                            // Without a folder before and after, no file was created and there is none to wait for.
                            if (folderWasMissing && !journal.folderAvailable(path)) journal.forget(path) else journal.settle(path)
                        }
                    }
                }
            }
        }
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
            if (!journal.fileExists(row.file_path, DownloadStoreKind) || journal.deleteFile(row.file_path, DownloadStoreKind)) {
                queries.convertHearts(sourceId, nowEpochMillis())
                queries.deleteDownloadedAudio(sourceId, trackId.value, qualityKey)
            }
        }
    }

    override fun removeDownloadedAudio(sourceId: String, trackId: TrackId) {
        queries.selectDownloadedAudio(sourceId).executeAsList()
            .filter { it.remote_track_id == trackId.value }
            .forEach { row ->
                if (!journal.fileExists(row.file_path, DownloadStoreKind) || journal.deleteFile(row.file_path, DownloadStoreKind)) {
                    queries.convertHearts(sourceId, nowEpochMillis())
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
            if (!journal.fileExists(path, CacheStoreKind) || journal.deleteFile(path, CacheStoreKind)) {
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
            user_rating = track.userRating?.toLong(),
            downloaded_at_epoch_millis = downloadedAtEpochMillis,
        )
    }
}

private fun Cached_audio.toCachedAudioFile() =
    StorageCachedAudioFile(file_path, size_bytes, content_type, quality_key, served_original_file != 0L)

private fun StoredAudioBytes.toCachedAudioFile(qualityKey: String) =
    StorageCachedAudioFile(filePath, sizeBytes, contentType, qualityKey, servedOriginalFile)

private fun Downloaded_audio_with_heart.toDownloadedAudioFile() =
    StorageDownloadedAudioFile(file_path, size_bytes, content_type, quality_key)

private fun Downloaded_audio_with_heart.toTrack(): Track = Track(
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

private fun StreamQuality.cacheKey(): String = when (this) {
    StreamQuality.Original -> "original"
    is StreamQuality.Transcoded -> "transcoded:${codec.name.lowercase()}:$bitrateKbps"
}
