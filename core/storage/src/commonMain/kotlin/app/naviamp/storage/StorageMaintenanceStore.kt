package app.naviamp.storage

import app.naviamp.domain.cache.StorageCacheStats

class StorageMaintenanceStore(
    private val queries: NaviampStorageQueries,
    private val executor: NaviampStorageExecutor,
    private val nowEpochMillis: () -> Long,
) {
    /** Exact native paths owned by cache rows; maintenance must never infer files from a directory scan. */
    suspend fun clearCacheData(deleteKnownAudioFile: (String) -> Boolean) {
        forEachInShortWrites({ queries.selectAllCachedAudio().executeAsList() }) { row ->
            // Its file may have been replaced since the rows were read.
            val current = queries.selectCachedAudio(row.source_id, row.remote_track_id, row.quality_key).executeAsOneOrNull()
            if (current != null && deleteKnownAudioFile(current.file_path)) {
                queries.deleteCachedAudio(row.source_id, row.remote_track_id, row.quality_key)
            }
        }
        executor.write {
            queries.transaction {
                queries.clearResponses()
                queries.clearImages()
                queries.clearAudioWaveforms()
                queries.clearLyrics()
                queries.clearOnlineLyrics()
                queries.clearSidecarStatuses()
            }
        }
    }

    suspend fun clearDownloadData(deleteKnownDownloadFile: (String) -> Boolean) {
        forEachInShortWrites({ queries.selectAllDownloadedAudio().executeAsList() }) { row ->
            val current = queries.selectDownloadedAudioFile(row.source_id, row.remote_track_id, row.quality_key).executeAsOneOrNull()
            if (current != null && deleteKnownDownloadFile(current.file_path)) {
                queries.convertHearts(row.source_id, nowEpochMillis())
                queries.deleteDownloadedAudio(row.source_id, row.remote_track_id, row.quality_key)
            }
        }
        executor.write {
            val snapshots = StorageKeepDownloadedStore(queries, nowEpochMillis)
            queries.selectAllOfflinePlaylistSourceIds().executeAsList().forEach { snapshots.pruneOrphanedOfflinePlaylists(it) }
        }
    }

    suspend fun clearProviderData() {
        executor.write { queries.clearResponses() }
    }

    /** So that deleting many files does not keep playback waiting for the writer. */
    private suspend fun <T> forEachInShortWrites(rows: () -> List<T>, delete: (T) -> Unit) =
        executor.read(rows).chunked(FilesPerWrite).forEach { batch -> executor.write { batch.forEach(delete) } }

    fun stats(
        databaseLabel: String,
        databaseBytes: Long = 0L,
        hotImageCount: Int = 0,
        hotImageBytes: Long = 0L,
        maxImageBytes: Long = 0L,
        maxAudioBytes: Long = 0L,
        maxAudioWaveformBytes: Long = 0L,
        maxHotImageBytes: Long = 0L,
        audioCacheDirectory: String = "",
        downloadDirectory: String = "",
    ): StorageCacheStats {
        val row = queries.storageStats().executeAsOne()
        return StorageCacheStats(
            databaseLabel = databaseLabel,
            databaseBytes = databaseBytes,
            playbackSessionCount = queries.playbackSessionCount().executeAsOne(),
            imageCount = row.image_count,
            imageBytes = row.image_bytes,
            responseCount = row.response_count,
            audioCount = row.audio_count,
            audioBytes = row.audio_bytes,
            downloadCount = row.download_count,
            downloadBytes = row.download_bytes,
            audioWaveformCount = row.audio_waveform_count,
            audioWaveformBytes = row.audio_waveform_bytes,
            lyricsCount = row.lyrics_count,
            lyricsBytes = row.lyrics_bytes,
            mediaSourceCount = row.media_source_count,
            libraryArtistCount = row.library_artist_count,
            libraryAlbumCount = row.library_album_count,
            libraryTrackCount = row.library_track_count,
            pendingProviderActionCount = row.pending_provider_action_count,
            pendingListenCount = row.pending_listen_count,
            refusedPendingProviderActionCount = row.refused_pending_provider_action_count,
            hotImageCount = hotImageCount,
            hotImageBytes = hotImageBytes,
            maxImageBytes = maxImageBytes,
            maxAudioBytes = maxAudioBytes,
            maxAudioWaveformBytes = maxAudioWaveformBytes,
            maxHotImageBytes = maxHotImageBytes,
            audioCacheDirectory = audioCacheDirectory,
            downloadDirectory = downloadDirectory,
        )
    }
}
