package app.naviamp.presentation

import app.naviamp.app.NaviampLivePlaybackState
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.playback.PlaybackState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

/**
 * Once per session: converts the hearts and lists of earlier versions at once, because pages wait for them. When
 * [start]'s `after` has ended too, it removes what deleted servers left in storage. Then it reclaims the space, after
 * nothing has played, here or on a controlled device, and nothing was downloaded or synced for [QuietMillis] without a
 * break. When work starts first, it waits for the next such break.
 * It follows the state and does not poll. A failure of any step is logged and left for the next start.
 */
internal class NaviampCoreStorageReclaimer(
    private val playback: StateFlow<NaviampLivePlaybackState>,
    private val downloading: StateFlow<Boolean>,
    private val librarySyncs: StateFlow<Int>,
    private val state: StateFlow<NaviampCoreState>,
    private val convertSavedLibrary: suspend () -> Unit,
    private val removeLeftovers: suspend () -> Unit,
    /** Returns false when the given check said the app is busy. */
    private val reclaim: suspend (isIdle: () -> Boolean) -> Boolean,
) {
    private var started = false

    fun start(scope: CoroutineScope, after: Job) {
        if (started) return
        started = true
        scope.launch {
            orLog("storage.conversion.failed") { convertSavedLibrary() }
            after.join()
            orLog("storage.leftovers.failed") { removeLeftovers() }
            orLog("storage.reclaim.failed") {
                do { awaitQuiet() } while (!reclaim(::isIdle))
            }
        }
    }

    private suspend fun orLog(event: String, work: suspend () -> Unit) {
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            NaviampLog.warn(event, throwable = failure)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun awaitQuiet() {
        combine(playback, downloading, librarySyncs, state) { _, _, _, _ -> isIdle() }
            .distinctUntilChanged()
            .mapLatest { idle -> idle.also { if (it) delay(QuietMillis) } }
            .first { it }
    }

    private fun isIdle(): Boolean {
        val playbackState = playback.value.playbackState
        return playbackState != PlaybackState.Playing && playbackState != PlaybackState.Loading &&
            state.value.shell.connect.remoteNowPlaying?.isPlaying != true &&
            !downloading.value && librarySyncs.value == 0
    }
}

/** Long enough for the work after a start to settle, and for a pause between two songs or albums not to count. */
internal const val QuietMillis = 60_000L
