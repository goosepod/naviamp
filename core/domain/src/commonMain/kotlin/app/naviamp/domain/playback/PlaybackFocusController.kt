package app.naviamp.domain.playback

/**
 * Native focus and output-route notifications, translated without playback policy by each host.
 * [OutputLost] means the device that was playing went away (a Bluetooth receiver or headset
 * disconnected) and audio would otherwise move to another output. [OutputConnected] means an
 * external listening device (speaker, car, headset) became available.
 */
enum class PlaybackFocusChange { Gain, TransientLoss, Duck, Loss, OutputLost, OutputConnected }

interface PlaybackFocusEffect {
    fun request(onChange: (PlaybackFocusChange) -> Unit): Boolean
    fun abandon()
    /** Starts or stops reporting [PlaybackFocusChange.OutputConnected]; independent of focus. */
    fun observeOutputConnections(active: Boolean) {}
    /** Starts or stops reporting [PlaybackFocusChange.OutputLost]; independent of focus. */
    fun observeOutputLoss(active: Boolean) {}
}

/** Timed OS execution lease and monotonic clock; renewal policy belongs to Core. */
interface PlaybackWakeLockEffect {
    val isHeld: Boolean
    fun nowMillis(): Long
    fun acquire(timeoutMillis: Long)
    fun release()
}

class PlaybackFocusController(
    private val focus: PlaybackFocusEffect,
    private val wakeLock: PlaybackWakeLockEffect,
    private val pause: () -> Unit,
    private val resume: () -> Unit,
    private val outputVolumeFactor: (Float) -> Unit,
    /** Resumes for a reconnected output; see [OutputReconnectResumePlaybackEngine]. */
    private val resumeAfterReconnect: () -> Unit = resume,
) {
    private var playing = false
    private val interruption = PlaybackInterruptionPolicy()
    private var ducked = false
    private var acquiredAtMillis = 0L
    private var outputLostAtMillis: Long? = null
    private var pausedWhilePlayingAtMillis: Long? = null

    /** The listener's choice to pick up again when an output returns soon after one was lost. */
    var resumeOnOutputReconnect = false
        set(value) {
            field = value
            if (!value) cancelReconnectResume()
        }

    fun requestPlayback(): Boolean {
        if (!focus.request(::onFocusChanged)) return false
        clearTransientState()
        pausedWhilePlayingAtMillis = null
        focus.observeOutputLoss(true)
        return true
    }

    /**
     * The listener paused, or a receiver sent Pause. Many Bluetooth speakers and cars send Pause
     * just before they power off, so a pause that stopped audible playback keeps watching for the
     * output to go away: if it does within [OutputLossAfterPauseGraceMillis], the pause was part
     * of that disconnect.
     */
    fun userPaused() {
        val wasPlaying = playing
        endSession(keepWatchingOutputLoss = wasPlaying)
        if (wasPlaying) pausedWhilePlayingAtMillis = wakeLock.nowMillis()
    }

    fun userPausedOrStopped() = endSession(keepWatchingOutputLoss = false)

    private fun endSession(keepWatchingOutputLoss: Boolean) {
        playing = false
        clearTransientState()
        pausedWhilePlayingAtMillis = null
        if (!keepWatchingOutputLoss) focus.observeOutputLoss(false)
        focus.abandon()
        wakeLock.release()
    }

    fun onPlaybackState(state: PlaybackState) {
        playing = state == PlaybackState.Playing
        when (state) {
            PlaybackState.Playing -> if (!wakeLock.isHeld) acquireWakeLock()
            PlaybackState.Paused -> wakeLock.release()
            PlaybackState.Stopped, PlaybackState.Finished, is PlaybackState.Error -> userPausedOrStopped()
            PlaybackState.Idle, PlaybackState.Loading -> Unit
        }
    }

    fun onProgress() {
        if (!playing) return
        // Native leases may expire while progress delivery is delayed. Recover without requiring
        // another Playing publication, but never let late progress undo an explicit pause/stop.
        if (!wakeLock.isHeld) {
            acquireWakeLock()
        } else if (wakeLock.nowMillis() - acquiredAtMillis >= WakeLockRenewalMillis) {
            wakeLock.release()
            acquireWakeLock()
        }
    }

    private fun onFocusChanged(change: PlaybackFocusChange) {
        when (change) {
            PlaybackFocusChange.Gain -> {
                val shouldResume = interruption.ended(shouldResume = true)
                clearTransientState()
                if (shouldResume) resume()
            }
            PlaybackFocusChange.TransientLoss -> {
                if (interruption.began(playing)) pause()
            }
            PlaybackFocusChange.Duck -> if (playing) {
                ducked = true
                outputVolumeFactor(0.25f)
            }
            // A lost output ends the session like a permanent focus loss: the listener, not the
            // phone speaker or a later focus gain, decides when music starts again.
            PlaybackFocusChange.Loss, PlaybackFocusChange.OutputLost -> {
                val wasPlaying = playing
                val pausedJustBefore = change == PlaybackFocusChange.OutputLost &&
                    pausedWhilePlayingAtMillis?.let { wakeLock.nowMillis() - it <= OutputLossAfterPauseGraceMillis } == true
                clearTransientState()
                pausedWhilePlayingAtMillis = null
                pause()
                focus.observeOutputLoss(false)
                focus.abandon()
                wakeLock.release()
                // Only audible playback that this loss stopped (or a receiver's Pause just before
                // it) is eligible; anything the listener does next goes through requestPlayback,
                // userPaused or userPausedOrStopped and cancels it.
                if (change == PlaybackFocusChange.OutputLost && (wasPlaying || pausedJustBefore) && resumeOnOutputReconnect) {
                    outputLostAtMillis = wakeLock.nowMillis()
                    focus.observeOutputConnections(true)
                }
            }
            PlaybackFocusChange.OutputConnected -> {
                val lostAt = outputLostAtMillis ?: return
                cancelReconnectResume()
                if (wakeLock.nowMillis() - lostAt > OutputReconnectResumeWindowMillis) return
                if (focus.request(::onFocusChanged)) {
                    focus.observeOutputLoss(true)
                    resumeAfterReconnect()
                }
            }
        }
    }

    private fun cancelReconnectResume() {
        if (outputLostAtMillis == null) return
        outputLostAtMillis = null
        focus.observeOutputConnections(false)
    }

    private fun clearTransientState() {
        cancelReconnectResume()
        interruption.cancel()
        if (ducked) outputVolumeFactor(1f)
        ducked = false
    }

    private fun acquireWakeLock() {
        wakeLock.acquire(WakeLockTimeoutMillis)
        acquiredAtMillis = wakeLock.nowMillis()
    }
}

private const val WakeLockTimeoutMillis = 15 * 60 * 1_000L
private const val WakeLockRenewalMillis = 5 * 60 * 1_000L
/** Long enough for a fuel stop; short enough that a headset connected hours later stays silent. */
const val OutputReconnectResumeWindowMinutes = 30
internal const val OutputReconnectResumeWindowMillis = OutputReconnectResumeWindowMinutes * 60 * 1_000L
/** A receiver's Pause arrived about half a second before its disconnect on a Pixel 6a (#855). */
internal const val OutputLossAfterPauseGraceMillis = 3_000L
