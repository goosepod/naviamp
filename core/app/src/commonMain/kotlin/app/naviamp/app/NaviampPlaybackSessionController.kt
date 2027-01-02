package app.naviamp.app

import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Track
import app.naviamp.domain.cache.PlaybackSessionRepository
import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.settings.PlaybackSessionRestorePlan
import app.naviamp.domain.settings.PlaybackSessionSavePlan
import app.naviamp.domain.settings.PlaybackSessionSettings
import app.naviamp.domain.settings.planPlaybackSessionRestore
import app.naviamp.domain.settings.planPlaybackSessionSave
import app.naviamp.domain.settings.shouldThrottlePlaybackSessionSave
import kotlin.concurrent.Volatile
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class NaviampPlaybackSessionSaveRequest(
    val sourceId: String?,
    val station: InternetRadioStation?,
    val currentTrack: Track?,
    val playbackQueue: PlaybackQueue,
    val progressPositionSeconds: Double?,
)

/**
 * Shared playback-session decision and persistence boundary.
 *
 * This controller owns saved-session planning, not audio execution. Android's foreground service
 * and each platform playback engine remain responsible for applying a restore plan safely.
 *
 * Saving returns at once and may be called from any thread: it only notes what changed. The change is applied and written
 * in [writes], one at a time, so that playback never waits for the database. [load] includes what is not written yet.
 */
class NaviampPlaybackSessionController(
    private val repository: PlaybackSessionRepository,
    /**
     * Outlives the pages, so that a save that waits still runs after they close. Its dispatcher copies the whole queue, so
     * it is not the main thread.
     */
    private val writes: CoroutineScope,
) {
    private val sessions = MutableStateFlow<Map<String, SavedSession>>(emptyMap())
    private val writing = Mutex()
    @Volatile private var lastLoadMillis: Double? = null
    @Volatile private var lastLoadWasCached = false
    @Volatile private var lastPlanMillis: Double? = null
    @Volatile private var lastSaveMillis: Double? = null

    suspend fun load(sourceId: String? = null): PlaybackSessionSettings? {
        if (sourceId == null) return null
        val mark = TimeSource.Monotonic.markNow()
        val cached = sessions.value[sourceId]?.isKnown == true
        return inBackground {
            if (!cached) stored(sourceId)
            sessions.value.getValue(sourceId).newest()
        }.also {
            lastLoadWasCached = cached
            lastLoadMillis = mark.elapsedMillis()
        }
    }

    suspend fun restorePlan(sourceId: String? = null): PlaybackSessionRestorePlan {
        val session = load(sourceId)
        return inBackground { planPlaybackSessionRestore(session) }
    }

    /** False when there is nothing to save or the last save is too recent. A save that failed does not count. */
    fun planAndSaveThrottled(
        request: NaviampPlaybackSessionSaveRequest,
        force: Boolean,
        nowMillis: Long,
        saveIntervalMillis: Long,
    ): Boolean {
        val sourceId = request.sourceId ?: return false
        if (
            shouldThrottlePlaybackSessionSave(
                activeSourceId = sourceId,
                hasPlaybackTarget = request.currentTrack != null || request.station != null,
                force = force,
                nowMillis = nowMillis,
                lastSavedAtMillis = sessions.value[sourceId]?.lastSavedAtMillis ?: 0L,
                saveIntervalMillis = saveIntervalMillis,
            )
        ) {
            return false
        }
        save(sourceId) { it.copy(waiting = it.waitingOrNew().playing(request), lastSavedAtMillis = nowMillis) }
        return true
    }

    /** Saves the shared Now Playing overlay state without disturbing the saved playback target. Without one it saves nothing. */
    fun updateNowPlayingOpen(open: Boolean, sourceId: String? = null) {
        if (sourceId == null || sessions.value[sourceId]?.isNowPlayingOpen == open) return
        save(sourceId) { it.copy(waiting = it.waitingOrNew().copy(nowPlayingOpen = open)) }
    }

    fun clear(sourceId: String? = null) {
        if (sourceId == null) return
        save(sourceId) { it.copy(waiting = SessionChange(replacesStored = true), lastSavedAtMillis = null) }
    }

    /**
     * Returns when everything saved so far is written, or has failed once more. The writes are waited for and not run here,
     * so a caller that stops waiting goes on at once, although a write that waits for its turn cannot.
     */
    suspend fun awaitSaved() {
        sessions.value.keys.map(::launchWrite).joinAll()
    }

    fun performanceDiagnostics(): List<Pair<String, String>> {
        val repositoryPerformance = repository.performanceSnapshot()
        return listOfNotNull(
            lastLoadMillis?.let { "Session load total" to it.millisLabel() },
            lastLoadMillis?.let { "Session load source" to if (lastLoadWasCached) "Memory" else "Database" },
            lastPlanMillis?.let { "Session plan total" to it.millisLabel() },
            lastSaveMillis?.let { "Session save total" to it.millisLabel() },
            repositoryPerformance.readMillis?.let { "Session database read" to it.millisLabel() },
            repositoryPerformance.decodeMillis?.let { "Session JSON decode" to it.millisLabel() },
            repositoryPerformance.encodeMillis?.let { "Session JSON encode" to it.millisLabel() },
            repositoryPerformance.writeMillis?.let { "Session database write" to it.millisLabel() },
            repositoryPerformance.payloadCharacters?.let { "Session payload characters" to it.toString() },
            repositoryPerformance.queueRewritten?.let { "Session queue rewritten" to it.toString() },
        )
    }

    private fun save(sourceId: String, change: (SavedSession) -> SavedSession) {
        edit(sourceId, change)
        launchWrite(sourceId)
    }

    private fun edit(sourceId: String, change: (SavedSession) -> SavedSession) =
        sessions.update { it + (sourceId to change(it[sourceId] ?: SavedSession())) }

    private fun launchWrite(sourceId: String): Job = writes.launch { writing.withLock { write(sourceId) } }

    /** Writes the newest change, unless an earlier write already took it along. */
    private suspend fun write(sourceId: String) {
        val change = sessions.value[sourceId]?.waiting ?: return
        try {
            val stored = if (change.replacesStored) null else stored(sourceId)
            val planStart = TimeSource.Monotonic.markNow()
            val session = change.appliedTo(stored)
            lastPlanMillis = planStart.elapsedMillis()
            if (change.replacesStored || session != stored) {
                val saveStart = TimeSource.Monotonic.markNow()
                repository.savePlaybackSession(session, sourceId)
                lastSaveMillis = saveStart.elapsedMillis()
            }
            edit(sourceId) { saved ->
                saved.copy(stored = session, isStoredRead = true, waiting = saved.waiting.takeIf { it !== change }, hasFailed = false)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // The change stays, and the next save, which is not throttled, or awaitSaved tries again.
            if (sessions.value[sourceId]?.hasFailed != true) {
                NaviampLog.warn(
                    "playbackSession.saveFailed", "code" to NaviampLogField.Code(NaviampDiagnosticCode.PlaybackSessionSaveFailed),
                    throwable = failure,
                )
            }
            edit(sourceId) { it.copy(lastSavedAtMillis = null, hasFailed = true) }
        }
    }

    /** The session on the device, which is read once. */
    private suspend fun stored(sourceId: String): PlaybackSessionSettings? {
        if (sessions.value[sourceId]?.isStoredRead != true) {
            val read = repository.loadPlaybackSession(sourceId)
            // A write that ended meanwhile is newer.
            edit(sourceId) { if (it.isStoredRead) it else it.copy(stored = read, isStoredRead = true) }
        }
        return sessions.value.getValue(sourceId).stored
    }

    private suspend fun <T> inBackground(block: suspend CoroutineScope.() -> T): T =
        withContext(writes.coroutineContext.minusKey(Job), block)
}

/** What is known of one server's session. */
private data class SavedSession(
    /** On the device, as far as [isStoredRead]. */
    val stored: PlaybackSessionSettings? = null,
    val isStoredRead: Boolean = false,
    /** Not written yet, or being written. */
    val waiting: SessionChange? = null,
    val lastSavedAtMillis: Long? = null,
    val hasFailed: Boolean = false,
) {
    val isKnown: Boolean get() = isStoredRead || waiting?.replacesStored == true

    /** Null when that is not known yet. */
    val isNowPlayingOpen: Boolean?
        get() = waiting?.nowPlayingOpen ?: if (isKnown) newestStored?.nowPlayingOpen == true else null

    private val newestStored get() = stored.takeUnless { waiting?.replacesStored == true }

    fun newest(): PlaybackSessionSettings? = if (waiting == null) stored else waiting.appliedTo(stored)

    fun waitingOrNew(): SessionChange = waiting ?: SessionChange()
}

/** What is newer than the session on the device. It only refers to the queue, which is copied when this is applied. */
private data class SessionChange(
    /** The session on the device was cleared. */
    val replacesStored: Boolean = false,
    /** Null: still what is on the device. */
    val playing: NaviampPlaybackSessionSaveRequest? = null,
    /** Null: still as on the device. */
    val nowPlayingOpen: Boolean? = null,
) {
    /** A position that is not known stays what it was for the same track, and is the start for another one. */
    fun playing(request: NaviampPlaybackSessionSaveRequest): SessionChange {
        val position = request.progressPositionSeconds ?: playing?.let { earlier ->
            if (earlier.currentTrack?.id == request.currentTrack?.id) earlier.progressPositionSeconds else 0.0
        }
        return copy(playing = request.copy(progressPositionSeconds = position))
    }

    fun appliedTo(stored: PlaybackSessionSettings?): PlaybackSessionSettings? {
        val existing = stored.takeUnless { replacesStored }
        val session = if (playing == null) existing else {
            val plan = planPlaybackSessionSave(
                activeSourceId = playing.sourceId,
                station = playing.station,
                currentTrack = playing.currentTrack,
                playbackQueue = playing.playbackQueue,
                progressPositionSeconds = playing.progressPositionSeconds,
                existingSession = existing,
            )
            (plan as? PlaybackSessionSavePlan.Save)?.session ?: existing
        }
        return if (nowPlayingOpen == null) session else session?.copy(nowPlayingOpen = nowPlayingOpen)
    }
}

private fun TimeMark.elapsedMillis(): Double = elapsedNow().inWholeMicroseconds / 1_000.0

private fun Double.millisLabel(): String = "${(this * 100.0).toLong() / 100.0} ms"
