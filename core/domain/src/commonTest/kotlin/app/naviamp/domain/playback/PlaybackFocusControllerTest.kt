package app.naviamp.domain.playback

import kotlin.test.*

class PlaybackFocusControllerTest {
    @Test fun repeatedTransientLossStillResumesOnce() {
        val f = Fixture()
        f.start()
        f.change(PlaybackFocusChange.TransientLoss)
        f.change(PlaybackFocusChange.TransientLoss)
        assertEquals(1, f.pauses)
        assertFalse(f.wake.isHeld)
        f.change(PlaybackFocusChange.Gain)
        f.change(PlaybackFocusChange.Gain)
        assertEquals(1, f.resumes)
        assertTrue(f.wake.isHeld)
    }

    @Test fun explicitPauseAndTerminalStatesCancelAutomaticResume() {
        for (terminal in listOf(null, PlaybackState.Stopped, PlaybackState.Finished, PlaybackState.Error("offline"))) {
            val f = Fixture()
            f.start()
            f.change(PlaybackFocusChange.TransientLoss)
            if (terminal == null) f.controller.userPausedOrStopped() else f.controller.onPlaybackState(terminal)
            f.change(PlaybackFocusChange.Gain)
            assertEquals(0, f.resumes)
            assertFalse(f.wake.isHeld)
        }
    }

    @Test fun permanentLossDoesNotResumeAndDuckingRestoresGain() {
        val f = Fixture()
        f.start()
        f.change(PlaybackFocusChange.Duck)
        f.change(PlaybackFocusChange.Gain)
        assertEquals(listOf(0.25f, 1f), f.factors)
        assertEquals(0, f.pauses)
        f.change(PlaybackFocusChange.Duck)
        f.change(PlaybackFocusChange.Loss)
        f.change(PlaybackFocusChange.Gain)
        assertEquals(1, f.pauses)
        assertEquals(0, f.resumes)
        assertEquals(listOf(0.25f, 1f, 0.25f, 1f), f.factors)
        assertTrue(f.focus.abandoned > 0)
    }

    @Test fun outputLossPausesReleasesFocusAndNeverAutoResumes() {
        val f = Fixture()
        f.start()
        f.change(PlaybackFocusChange.OutputLost)
        assertEquals(1, f.pauses)
        assertEquals(1, f.focus.abandoned)
        assertFalse(f.wake.isHeld)
        f.change(PlaybackFocusChange.Gain)
        assertEquals(0, f.resumes)
    }

    @Test fun outputLossDuringTransientInterruptionCancelsItsResume() {
        val f = Fixture()
        f.start()
        f.change(PlaybackFocusChange.TransientLoss)
        f.change(PlaybackFocusChange.OutputLost)
        f.change(PlaybackFocusChange.Gain)
        assertEquals(0, f.resumes)
        assertEquals(1, f.focus.abandoned)
    }

    @Test fun outputLossWhileDuckedRestoresVolumeBeforePausing() {
        val f = Fixture()
        f.start()
        f.change(PlaybackFocusChange.Duck)
        f.change(PlaybackFocusChange.OutputLost)
        assertEquals(listOf(0.25f, 1f), f.factors)
        assertEquals(1, f.pauses)
    }

    @Test fun reconnectWithinTheWindowResumesPlaybackPausedByOutputLoss() {
        val f = Fixture(resumeOnReconnect = true)
        f.start()
        f.change(PlaybackFocusChange.OutputLost)
        assertEquals(listOf(true), f.focus.observing)
        f.wake.now += 30 * 60_000L
        f.change(PlaybackFocusChange.OutputConnected)
        assertEquals(1, f.resumes)
        assertEquals(2, f.focus.requests)
        assertTrue(f.wake.isHeld)
        assertEquals(listOf(true, false), f.focus.observing)
        f.change(PlaybackFocusChange.OutputConnected)
        assertEquals(1, f.resumes)
    }

    @Test fun reconnectNeverResumesWhenTheSettingIsOff() {
        val f = Fixture()
        f.start()
        f.change(PlaybackFocusChange.OutputLost)
        f.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, f.resumes)
        assertTrue(f.focus.observing.isEmpty())
    }

    @Test fun reconnectAfterTheWindowStaysPaused() {
        val f = Fixture(resumeOnReconnect = true)
        f.start()
        f.change(PlaybackFocusChange.OutputLost)
        f.wake.now += 30 * 60_000L + 1
        f.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, f.resumes)
        assertEquals(1, f.focus.requests)
        assertEquals(listOf(true, false), f.focus.observing)
    }

    @Test fun aUserActionAfterOutputLossCancelsTheReconnectResume() {
        val actions = listOf<(Fixture) -> Unit>(
            { it.controller.userPausedOrStopped() },
            { it.start(); it.controller.userPausedOrStopped() },
            { it.controller.onPlaybackState(PlaybackState.Stopped) },
            { it.controller.resumeOnOutputReconnect = false },
        )
        for (action in actions) {
            val f = Fixture(resumeOnReconnect = true)
            f.start()
            f.change(PlaybackFocusChange.OutputLost)
            action(f)
            f.change(PlaybackFocusChange.OutputConnected)
            assertEquals(0, f.resumes)
            assertEquals(false, f.focus.observing.last())
        }
    }

    @Test fun outputLossWhileNotPlayingNeverResumesOnReconnect() {
        val paused = Fixture(resumeOnReconnect = true)
        paused.start()
        paused.controller.onPlaybackState(PlaybackState.Paused)
        paused.change(PlaybackFocusChange.OutputLost)
        paused.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, paused.resumes)
        val interrupted = Fixture(resumeOnReconnect = true)
        interrupted.start()
        interrupted.change(PlaybackFocusChange.TransientLoss)
        interrupted.change(PlaybackFocusChange.OutputLost)
        interrupted.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, interrupted.resumes)
    }

    // Many Bluetooth speakers and cars send their own Pause just before they power off; Android
    // reports the lost output about half a second later (#855).
    @Test fun aPauseMomentsBeforeOutputLossCountsAsTheDisconnect() {
        val f = Fixture(resumeOnReconnect = true)
        f.start()
        f.controller.userPaused()
        assertEquals(true, f.focus.lossObserving.last(), "output loss must still be reported after the pause")
        f.wake.now += OutputLossAfterPauseGraceMillis
        f.change(PlaybackFocusChange.OutputLost)
        assertEquals(false, f.focus.lossObserving.last())
        f.change(PlaybackFocusChange.OutputConnected)
        assertEquals(1, f.resumes)
    }

    @Test fun anOrdinaryPauseNeverResumesOnReconnect() {
        val late = Fixture(resumeOnReconnect = true)
        late.start()
        late.controller.userPaused()
        late.wake.now += OutputLossAfterPauseGraceMillis + 1
        late.change(PlaybackFocusChange.OutputLost)
        late.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, late.resumes)

        val alreadyPaused = Fixture(resumeOnReconnect = true)
        alreadyPaused.start()
        alreadyPaused.controller.onPlaybackState(PlaybackState.Paused)
        alreadyPaused.controller.userPaused()
        assertEquals(false, alreadyPaused.focus.lossObserving.last())
        alreadyPaused.change(PlaybackFocusChange.OutputLost)
        alreadyPaused.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, alreadyPaused.resumes)

        val stopped = Fixture(resumeOnReconnect = true)
        stopped.start()
        stopped.controller.userPausedOrStopped()
        assertEquals(false, stopped.focus.lossObserving.last())
        stopped.change(PlaybackFocusChange.OutputLost)
        stopped.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, stopped.resumes)

        val settingOff = Fixture()
        settingOff.start()
        settingOff.controller.userPaused()
        settingOff.change(PlaybackFocusChange.OutputLost)
        settingOff.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, settingOff.resumes)
    }

    @Test fun playingAgainAfterAPauseForgetsIt() {
        val f = Fixture(resumeOnReconnect = true)
        f.start()
        f.controller.userPaused()
        f.start()
        f.controller.onPlaybackState(PlaybackState.Paused)
        f.change(PlaybackFocusChange.OutputLost)
        f.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, f.resumes)
    }

    @Test fun outputLossIsObservedOnlyWhilePlaybackHoldsFocus() {
        val f = Fixture()
        f.start()
        assertEquals(listOf(true), f.focus.lossObserving)
        f.change(PlaybackFocusChange.Loss)
        assertEquals(listOf(true, false), f.focus.lossObserving)
    }

    @Test fun reconnectDoesNotResumeWhenFocusIsDenied() {
        val f = Fixture(resumeOnReconnect = true)
        f.start()
        f.change(PlaybackFocusChange.OutputLost)
        f.focus.granted = false
        f.change(PlaybackFocusChange.OutputConnected)
        f.focus.granted = true
        f.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, f.resumes)
    }

    @Test fun aConnectedOutputWithoutAPriorLossDoesNothing() {
        val f = Fixture(resumeOnReconnect = true)
        f.start()
        f.change(PlaybackFocusChange.OutputConnected)
        f.controller.userPausedOrStopped()
        f.change(PlaybackFocusChange.OutputConnected)
        assertEquals(0, f.resumes)
        assertEquals(0, f.pauses)
    }

    @Test fun deniedFocusAndAlreadyPausedPlaybackNeverAutoResume() {
        val f = Fixture()
        f.focus.granted = false
        assertFalse(f.controller.requestPlayback())
        assertFalse(f.wake.isHeld)
        f.controller.onPlaybackState(PlaybackState.Paused)
        f.change(PlaybackFocusChange.TransientLoss)
        f.change(PlaybackFocusChange.Gain)
        assertEquals(0, f.resumes)
    }

    @Test fun renewsFiniteLeaseWhilePlaying() {
        val f = Fixture()
        f.start()
        f.wake.now = 299_999
        f.controller.onProgress()
        assertEquals(1, f.wake.acquisitions)
        f.wake.now = 300_000
        f.controller.onProgress()
        assertEquals(2, f.wake.acquisitions)
        assertEquals(900_000L, f.wake.timeout)
        f.controller.userPausedOrStopped()
        f.wake.now = 900_000
        f.controller.onProgress()
        assertEquals(2, f.wake.acquisitions)
    }

    @Test fun progressReacquiresExpiredLeaseWithoutAnotherPlayingState() {
        val f = Fixture()
        f.start()
        // Model native timeout after progress delivery was suspended past the lease deadline.
        f.wake.now = 900_001
        f.wake.isHeld = false
        f.controller.onProgress()
        assertTrue(f.wake.isHeld)
        assertEquals(2, f.wake.acquisitions)
        f.wake.now += 299_999
        f.controller.onProgress()
        assertEquals(2, f.wake.acquisitions)
        f.wake.now += 1
        f.controller.onProgress()
        assertEquals(3, f.wake.acquisitions)
    }

    @Test fun progressRetriesAnUnsuccessfulNativeAcquisition() {
        val f = Fixture()
        f.wake.granted = false
        f.start()
        assertFalse(f.wake.isHeld)
        f.wake.granted = true
        f.controller.onProgress()
        assertTrue(f.wake.isHeld)
        assertEquals(2, f.wake.acquisitions)
    }

    @Test fun lateProgressCannotReacquireAfterExplicitPauseOrStop() {
        val f = Fixture()
        f.start()
        // The user action precedes the asynchronous engine state publication.
        f.controller.userPausedOrStopped()
        f.controller.onProgress()
        assertFalse(f.wake.isHeld)
        assertEquals(1, f.wake.acquisitions)
        f.change(PlaybackFocusChange.TransientLoss)
        f.change(PlaybackFocusChange.Gain)
        assertEquals(0, f.resumes)
    }

    @Test fun nonPlayingProgressDoesNotAcquireOrRenewLease() {
        for (state in listOf(PlaybackState.Idle, PlaybackState.Loading, PlaybackState.Paused,
            PlaybackState.Stopped, PlaybackState.Finished, PlaybackState.Error("offline"))) {
            val f = Fixture()
            f.start()
            f.controller.onPlaybackState(state)
            f.wake.now = 300_000
            f.controller.onProgress()
            assertEquals(1, f.wake.acquisitions, "$state must not renew")
            f.wake.isHeld = false
            f.controller.onProgress()
            assertFalse(f.wake.isHeld, "$state must not reacquire")
        }
    }

    private class Fixture(resumeOnReconnect: Boolean = false) {
        val focus = Focus()
        val wake = Wake()
        var pauses = 0
        var resumes = 0
        val factors = mutableListOf<Float>()
        val controller: PlaybackFocusController = PlaybackFocusController(focus, wake,
            pause = { paused() }, resume = { resumed() }, outputVolumeFactor = factors::add)
            .also { it.resumeOnOutputReconnect = resumeOnReconnect }
        private fun paused() { pauses++; controller.onPlaybackState(PlaybackState.Paused) }
        private fun resumed() { resumes++; controller.onPlaybackState(PlaybackState.Playing) }
        fun start() { assertTrue(controller.requestPlayback()); controller.onPlaybackState(PlaybackState.Playing) }
        fun change(change: PlaybackFocusChange) = focus.listener(change)
    }
    private class Focus : PlaybackFocusEffect {
        var granted = true
        var abandoned = 0
        var requests = 0
        val observing = mutableListOf<Boolean>()
        val lossObserving = mutableListOf<Boolean>()
        lateinit var listener: (PlaybackFocusChange) -> Unit
        override fun request(onChange: (PlaybackFocusChange) -> Unit): Boolean { requests++; listener = onChange; return granted }
        override fun abandon() { abandoned++ }
        override fun observeOutputConnections(active: Boolean) { observing += active }
        override fun observeOutputLoss(active: Boolean) {
            if (lossObserving.lastOrNull() != active) lossObserving += active
        }
    }
    private class Wake : PlaybackWakeLockEffect {
        override var isHeld = false
        var granted = true
        var now = 0L
        var timeout = 0L
        var acquisitions = 0
        override fun nowMillis() = now
        override fun acquire(timeoutMillis: Long) { isHeld = granted; timeout = timeoutMillis; acquisitions++ }
        override fun release() { isHeld = false }
    }
}
