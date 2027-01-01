package app.naviamp.storage

import app.naviamp.domain.StreamQuality
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.AudioWaveformStorageRepository
import app.naviamp.domain.waveform.AudioWaveform
import app.naviamp.domain.waveform.AudioWaveformCacheMetadata
import app.naviamp.domain.waveform.waveformCacheKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class StorageAudioWaveformStore(
    private val queries: NaviampStorageQueries,
    private val json: Json,
    private val nowMillis: () -> Long,
    private val maxAudioWaveformCacheBytes: Long,
    private val executor: NaviampStorageExecutor,
) : AudioWaveformStorageRepository {
    override suspend fun cachedAudioWaveform(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
        bucketCount: Int,
    ): AudioWaveform? {
        val qualityKey = quality.waveformCacheKey()
        val waveform = executor.read {
            queries.selectCachedAudioWaveform(
                source_id = sourceId,
                remote_track_id = trackId.value,
                quality_key = qualityKey,
            ).executeAsOneOrNull()
                ?.takeIf { it.bucket_count.toInt() == bucketCount }
                ?.let { AudioWaveform(amplitudes = json.decodeFromString<List<Float>>(it.amplitudes_json)) }
        } ?: return null
        executor.write { queries.touchCachedAudioWaveform(nowMillis(), sourceId, trackId.value, qualityKey) }
        return waveform
    }

    override suspend fun storeAudioWaveform(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
        audioFilePath: String?,
        waveform: AudioWaveform,
    ): AudioWaveform =
        executor.write {
            val qualityKey = quality.waveformCacheKey()
            val amplitudesJson = json.encodeToString(waveform.amplitudes)
            val now = nowMillis()
            val metadata = AudioWaveformCacheMetadata(
                sourceId = sourceId,
                remoteTrackId = trackId.value,
                qualityKey = qualityKey,
                bucketCount = waveform.amplitudes.size,
                sizeBytes = amplitudesJson.encodeToByteArray().size.toLong(),
                createdAtEpochMillis = now,
                lastAccessedEpochMillis = now,
            )
            queries.upsertCachedAudioWaveform(
                source_id = metadata.sourceId,
                remote_track_id = metadata.remoteTrackId,
                quality_key = metadata.qualityKey,
                audio_file_path = audioFilePath.orEmpty(),
                bucket_count = metadata.bucketCount.toLong(),
                amplitudes_json = amplitudesJson,
                size_bytes = metadata.sizeBytes,
                created_at_epoch_millis = metadata.createdAtEpochMillis,
                last_accessed_epoch_millis = metadata.lastAccessedEpochMillis,
            )
            trim()
            waveform
        }

    private fun trim() {
        var cacheSize = queries.audioWaveformCacheSize().executeAsOne()
        if (cacheSize <= maxAudioWaveformCacheBytes) return

        queries.oldestCachedAudioWaveforms(100).executeAsList().forEach { waveform ->
            if (cacheSize <= maxAudioWaveformCacheBytes) return
            queries.deleteCachedAudioWaveform(
                waveform.source_id,
                waveform.remote_track_id,
                waveform.quality_key,
            )
            cacheSize -= waveform.size_bytes
        }
    }
}
