package app.naviamp.storage

import app.naviamp.domain.cache.PlaybackSessionRepository
import app.naviamp.domain.cache.PlaybackSessionRepositoryPerformance
import app.naviamp.domain.settings.PlaybackSessionSettings
import app.naviamp.domain.settings.SavedInternetRadioStation
import app.naviamp.domain.settings.SavedTrack
import app.naviamp.domain.queue.PlaybackQueueGroup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlin.time.TimeSource

/** Shared SQLDelight persistence for Core-owned playback-session policy. */
class StoragePlaybackSessionStore(
    private val queries: NaviampStorageQueries,
    private val executor: NaviampStorageExecutor,
    private val nowEpochMillis: () -> Long,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) : PlaybackSessionRepository {
    private val performance = MutableStateFlow(PlaybackSessionRepositoryPerformance())

    /** Of the queues on the device. Only writes use it, and they run one at a time. */
    private val queueTrackIds = mutableMapOf<String, List<String>>()

    override suspend fun loadPlaybackSession(sourceId: String?): PlaybackSessionSettings? {
        val id = sourceId?.takeIf(String::isNotBlank) ?: return null
        return executor.read { read(id) }
    }

    /** For work that already runs on a storage thread. */
    internal fun read(id: String): PlaybackSessionSettings? {
        val readMark = TimeSource.Monotonic.markNow()
        val state = queries.selectPlaybackSessionState(id).executeAsOneOrNull()
        val queueRows = state?.let { queries.selectPlaybackSessionQueue(id).executeAsList() }
        val legacyPayload = if (state == null) queries.selectPlaybackSession(id).executeAsOneOrNull() else null
        val readMillis = readMark.elapsedNow().inWholeMicroseconds / 1_000.0
        if (state == null && legacyPayload == null) {
            performance.update { it.copy(readMillis = readMillis, decodeMillis = null, payloadCharacters = null) }
            return null
        }
        val decodeMark = TimeSource.Monotonic.markNow()
        val decoded = if (state != null && queueRows != null) {
            runCatching {
                val tracks = queueRows.map { row -> json.decodeFromString<SavedTrack>(row.payload) }
                val radio = state.internet_radio_payload?.let {
                    json.decodeFromString<SavedInternetRadioStation>(it)
                }
                PlaybackSessionSettings(
                    tracks = tracks,
                    currentIndex = state.current_index.toInt(),
                    playNextCount = state.play_next_count.toInt(),
                    queueGroups = state.queue_groups_payload
                        ?.let { json.decodeFromString<List<PlaybackQueueGroup>>(it) }
                        .orEmpty(),
                    positionSeconds = state.position_seconds,
                    internetRadioStation = radio,
                    nowPlayingOpen = state.now_playing_open != 0L,
                )
            }.getOrNull()
        } else {
            runCatching { json.decodeFromString<PlaybackSessionSettings>(requireNotNull(legacyPayload)) }.getOrNull()
        }
        val decodeMillis = decodeMark.elapsedNow().inWholeMicroseconds / 1_000.0
        val payloadCharacters = legacyPayload?.length ?: queueRows?.sumOf { it.payload.length }
        performance.update {
            it.copy(readMillis = readMillis, decodeMillis = decodeMillis, payloadCharacters = payloadCharacters)
        }
        return decoded
    }

    override suspend fun savePlaybackSession(session: PlaybackSessionSettings?, sourceId: String?) {
        val id = sourceId?.takeIf(String::isNotBlank) ?: return
        executor.write { if (session == null) delete(id) else write(id, session) }
    }

    override fun performanceSnapshot(): PlaybackSessionRepositoryPerformance = performance.value

    private fun delete(id: String) {
        val writeMark = TimeSource.Monotonic.markNow()
        retryingInterrupted {
            queries.transaction {
                queries.deletePlaybackSessionQueue(id)
                queries.deletePlaybackSessionState(id)
                queries.deletePlaybackSession(id)
            }
        }
        queueTrackIds.remove(id)
        val writeMillis = writeMark.elapsedNow().inWholeMicroseconds / 1_000.0
        performance.update {
            it.copy(encodeMillis = null, writeMillis = writeMillis, payloadCharacters = null, queueRewritten = true)
        }
    }

    private fun write(id: String, session: PlaybackSessionSettings) {
        val nextTrackIds = session.tracks.map { it.id }
        val storedTrackIds = queueTrackIds[id] ?: queries.selectPlaybackSessionQueueTrackIds(id).executeAsList()
        val queueChanged = storedTrackIds != nextTrackIds
        val encodeMark = TimeSource.Monotonic.markNow()
        val queuePayloads = if (queueChanged) session.tracks.map { json.encodeToString(it) } else emptyList()
        val radioPayload = session.internetRadioStation?.let { json.encodeToString(it) }
        val queueGroupsPayload = session.queueGroups
            .takeIf { it.isNotEmpty() }
            ?.let { json.encodeToString(it) }
        val encodeMillis = encodeMark.elapsedNow().inWholeMicroseconds / 1_000.0
        val writeMark = TimeSource.Monotonic.markNow()
        val written = retryingInterrupted {
            queries.transactionWithResult {
                queries.takeWriteLock()
                // A save that waited while its server was deleted must not bring the session back.
                if (!queries.isServerSaved(id)) return@transactionWithResult false
                if (queueChanged) {
                    queries.deletePlaybackSessionQueue(id)
                    session.tracks.forEachIndexed { index, track ->
                        queries.insertPlaybackSessionQueueTrack(
                            source_id = id,
                            queue_index = index.toLong(),
                            remote_track_id = track.id,
                            payload = queuePayloads[index],
                        )
                    }
                }
                queries.upsertPlaybackSessionState(
                    source_id = id,
                    current_index = session.currentIndex.toLong(),
                    play_next_count = session.playNextCount.toLong(),
                    queue_groups_payload = queueGroupsPayload,
                    position_seconds = session.positionSeconds,
                    internet_radio_payload = radioPayload,
                    now_playing_open = if (session.nowPlayingOpen) 1L else 0L,
                    updated_at_epoch_millis = nowEpochMillis(),
                )
                queries.deletePlaybackSession(id)
                true
            }
        }
        if (!written) {
            queueTrackIds.remove(id)
            return
        }
        queueTrackIds[id] = nextTrackIds
        val writeMillis = writeMark.elapsedNow().inWholeMicroseconds / 1_000.0
        performance.update {
            it.copy(
                encodeMillis = encodeMillis,
                writeMillis = writeMillis,
                payloadCharacters = if (queueChanged) queuePayloads.sumOf(String::length) else it.payloadCharacters,
                queueRewritten = queueChanged,
            )
        }
    }
}
