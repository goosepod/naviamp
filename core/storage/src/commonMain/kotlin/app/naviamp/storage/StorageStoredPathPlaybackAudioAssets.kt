package app.naviamp.storage

import app.naviamp.domain.StreamQuality
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.AudioCacheRepository
import app.naviamp.domain.cache.DownloadRepository
import app.naviamp.domain.playback.PlaybackAudioAssetRepository
import app.naviamp.domain.playback.PlaybackLocalAudio

/**
 * Shared download/cache lookup for hosts that store absolute audio paths. The host supplies only
 * [localFile], the native effect that turns a stored path into a playable file URI and size.
 */
class StorageStoredPathPlaybackAudioAssets(
    private val downloads: DownloadRepository<StorageDownloadedAudioFile, StorageDownloadedTrack>,
    private val cache: AudioCacheRepository<StorageCachedAudioFile, StorageCachedAudioMetadata>,
    private val localFile: (filePath: String) -> PlaybackLocalAudio,
) : PlaybackAudioAssetRepository {
    override suspend fun downloadedAudio(sourceId: String, trackId: TrackId): PlaybackLocalAudio? =
        downloads.downloadedAudioFile(sourceId, trackId)?.let { localFile(it.filePath).copy(quality = it.streamQuality) }

    override suspend fun downloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality): PlaybackLocalAudio? =
        downloads.downloadedAudioFile(sourceId, trackId, quality)?.let { localFile(it.filePath).copy(quality = quality) }

    override suspend fun cachedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality): PlaybackLocalAudio? =
        cache.cachedAudioFile(sourceId, trackId, quality)?.toPlaybackLocalAudio(localFile)?.copy(quality = quality)

    override suspend fun cachedAudio(sourceId: String, trackId: TrackId): PlaybackLocalAudio? =
        cache.cachedAudioFile(sourceId, trackId)?.toPlaybackLocalAudio(localFile)
}

/** A cached copy as playable local audio, keeping whether the server confirmed the original file. */
fun StorageCachedAudioFile.toPlaybackLocalAudio(localFile: (filePath: String) -> PlaybackLocalAudio): PlaybackLocalAudio =
    localFile(filePath).copy(quality = streamQuality, isOriginalFile = servedOriginalFile)
