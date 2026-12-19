package app.naviamp.presentation

import app.naviamp.domain.playback.NamedMediaKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class NaviampVoiceAnswerTest {
    private val started = NaviampNamedMediaStatus.Started
    private fun TestScope.appScope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    @Test fun theRequestStatusIsAnsweredOnce() = runTest {
        val answers = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        appScope().answerVoiceRequest({ started }, NaviampNamedMediaStatus.Failed) { answers += it }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.Finished(started)), answers)
    }

    @Test fun anAppThatIsNotRunningIsAnsweredWithNull() = runTest {
        val answers = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        appScope().answerVoiceRequest({ null }, NaviampNamedMediaStatus.Failed) { answers += it }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.Finished(null)), answers)
    }

    @Test fun aRequestThatThrowsIsAnsweredAsFailedAndLeavesTheScopeRunning() = runTest {
        val scopeJob = SupervisorJob()
        val scope = CoroutineScope(scopeJob + StandardTestDispatcher(testScheduler))
        val answers = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        scope.answerVoiceRequest({ error("catalog broke") }, NaviampNamedMediaStatus.Failed) { answers += it }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(
            NaviampVoiceAnswer.Finished(NaviampNamedMediaStatus.Failed)), answers)
        assertEquals(true, scopeJob.isActive)
    }

    @Test fun aRequestCutShortByClosingTheAppIsStillAnsweredOnce() = runTest {
        val scope = appScope()
        val answers = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        val running = CompletableDeferred<Unit>()
        scope.answerVoiceRequest({ running.complete(Unit); awaitCancellation() }, NaviampNamedMediaStatus.Failed) { answers += it }
        testScheduler.runCurrent()
        assertEquals(true, running.isCompleted)
        assertEquals(emptyList(), answers)
        scope.cancel()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.Finished(null)), answers)
    }

    @Test fun aRequestArrivingAfterTheAppClosedIsStillAnswered() = runTest {
        val scope = CoroutineScope(Job().apply { cancel() } + StandardTestDispatcher(testScheduler))
        val answers = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        var ran = false
        scope.answerVoiceRequest({ ran = true; started }, NaviampNamedMediaStatus.Failed) { answers += it }
        testScheduler.advanceUntilIdle()
        assertEquals(false, ran)
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.Finished(null)), answers)
    }

    @Test fun aSlowRequestAnswersStillWorkingAndKeepsGoing() = runTest {
        val answers = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        val gate = CompletableDeferred<Unit>()
        val work = appScope().answerVoiceRequest({ gate.await(); started }, NaviampNamedMediaStatus.Failed, 5.seconds) { answers += it }
        testScheduler.advanceTimeBy(5.seconds + 1.seconds)
        testScheduler.runCurrent()
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.StillWorking), answers)
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        // Still exactly one answer; the outcome is the request's own.
        assertEquals(1, answers.size)
        assertEquals(started, work.await())
    }

    @Test fun workOnlyWorthHavingInTimeStopsAtTheDeadline() = runTest {
        val answers = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        val work = appScope().answerVoiceRequest(
            { awaitCancellation() }, NaviampNamedMediaStatus.Failed, 4.seconds, cancelAtDeadline = true,
        ) { answers += it }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.StillWorking), answers)
        assertEquals(true, work.isCancelled)
    }

    @Test fun aRequestHandedToTheAppIsCollectedNotRepeated() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        val handle = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        answers.play("a", { runs++; gate.await(); started }) { handle += it }
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        testScheduler.runCurrent()
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.StillWorking), handle)
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish("a", { runs++; NaviampNamedMediaStatus.Failed }) { finished += it }
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started), finished)
        assertEquals(1, runs)
    }

    @Test fun aHandOverWithNothingWaitingRunsTheRequest() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        // Answered in time: a later hand-over must not reuse this outcome.
        answers.play("a", { NaviampNamedMediaStatus.NoMatch }) {}
        testScheduler.advanceUntilIdle()
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish("a", { started }) { finished += it }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started), finished)
    }

    @Test fun overlappingHandOversReportTheirOwnOutcome() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        answers.play("a", { first.await(); started }) {}
        answers.play("b", { second.await(); NaviampNamedMediaStatus.NoMatch }) {}
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        testScheduler.runCurrent()
        val finished = mutableListOf<Pair<String, NaviampNamedMediaStatus?>>()
        answers.finish("a", { error("ran again") }) { finished += "a" to it }
        answers.finish("b", { error("ran again") }) { finished += "b" to it }
        second.complete(Unit)
        first.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(setOf("a" to started, "b" to NaviampNamedMediaStatus.NoMatch), finished.toSet())
    }

    @Test fun aHandOverWithAnUnfamiliarKeyCollectsTheOnlyRequestWaiting() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        val gate = CompletableDeferred<Unit>()
        answers.play("a", { gate.await(); started }) {}
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        testScheduler.runCurrent()
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish(null, { error("ran again") }) { finished += it }
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started), finished)
    }

    @Test fun askingAgainForARunningRequestCollectsItInsteadOfStartingIt() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        answers.play("a", { runs++; gate.await(); started }) {}
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        testScheduler.runCurrent()
        val again = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        answers.play("a", { runs++; NaviampNamedMediaStatus.Failed }) { again += it }
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.Finished(started)), again)
        assertEquals(1, runs)
    }

    @Test fun aHandOverNobodyCameBackForIsForgottenAfterItsWindow() = runTest {
        val answers = NaviampVoiceAnswers(appScope(), testScheduler.timeSource)
        val gate = CompletableDeferred<Unit>()
        answers.play("stale", { gate.await(); NaviampNamedMediaStatus.NoMatch }) {}
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandOverWindow + 1.seconds)
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish("other", { started }) { finished += it }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started), finished)
    }

    @Test fun aResolveStepAnswersWhatItFoundOrAcceptsTheRequestAsHeard() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        val item = NaviampVoiceItem("naviamp-voice:a-1", NamedMediaKind.Album, "Discovery", "Daft Punk")
        val resolved = mutableListOf<NaviampVoiceResolution>()
        answers.resolve({ NaviampVoiceResolution.Found(item) }) { resolved += it }
        // The app not running yet.
        answers.resolve({ null }) { resolved += it }
        // Too slow: stopped at the deadline and searched again when Siri asks to play.
        var cancelled = false
        answers.resolve({ try { awaitCancellation() } finally { cancelled = true } }) { resolved += it }
        testScheduler.advanceUntilIdle()
        assertEquals(
            listOf(NaviampVoiceResolution.Found(item), NaviampVoiceResolution.Unnamed, NaviampVoiceResolution.Unnamed),
            resolved,
        )
        assertTrue(cancelled)
    }

    @Test fun aFinishedHandOverIsCollectedNotPlayedAgain() = runTest {
        val answers = NaviampVoiceAnswers(appScope(), testScheduler.timeSource)
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        answers.play("a", { runs++; gate.await(); NaviampNamedMediaStatus.Queued }) {}
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        // The assistant comes back for it through the handler with the same key ...
        val again = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        answers.play("a", { runs++; NaviampNamedMediaStatus.Failed }) { again += it }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.Finished(NaviampNamedMediaStatus.Queued)), again)
        assertEquals(1, runs)
    }

    @Test fun aFinishedHandOverIsCollectedUnderAnUnfamiliarKey() = runTest {
        val answers = NaviampVoiceAnswers(appScope(), testScheduler.timeSource)
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        answers.play("a", { runs++; gate.await(); NaviampNamedMediaStatus.Queued }) {}
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish(null, { runs++; NaviampNamedMediaStatus.Failed }) { finished += it }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(NaviampNamedMediaStatus.Queued), finished)
        assertEquals(1, runs)
    }

    @Test fun anUnfamiliarKeyWithSeveralWaitingCollectsTheLatestAndRunsNothing() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        var runs = 0
        answers.play("a", { runs++; first.await(); NaviampNamedMediaStatus.NoMatch }) {}
        testScheduler.advanceTimeBy(1.seconds)
        answers.play("b", { runs++; second.await(); started }) {}
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        testScheduler.runCurrent()
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish("unknown", { runs++; NaviampNamedMediaStatus.Failed }) { finished += it }
        first.complete(Unit)
        second.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started), finished)
        assertEquals(2, runs)
    }

    @Test fun requestsWithoutAKeyNeverReplaceEachOther() = runTest {
        val answers = NaviampVoiceAnswers(appScope(), testScheduler.timeSource)
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        var runs = 0
        answers.play(null, { runs++; first.await(); NaviampNamedMediaStatus.NoMatch }) {}
        answers.play(null, { runs++; second.await(); started }) {}
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        testScheduler.runCurrent()
        // Two wait; one without a key is told the latest, and neither is taken.
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish(null, { runs++; NaviampNamedMediaStatus.Failed }) { finished += it }
        second.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started), finished)
        // The finished one is forgotten after its window; the first, still running, was never replaced.
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandOverWindow + 1.seconds)
        answers.finish(null, { runs++; NaviampNamedMediaStatus.Failed }) { finished += it }
        first.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started, NaviampNamedMediaStatus.NoMatch), finished)
        assertEquals(2, runs)
    }

    @Test fun aRunningHandOverIsNeverDroppedToMakeRoom() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        val keys = (1..6).map { "k$it" }
        keys.forEach { answers.play(it, { runs++; gate.await(); started }) {} }
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        testScheduler.runCurrent()
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        keys.forEach { answers.finish(it, { runs++; NaviampNamedMediaStatus.Failed }) { finished += it } }
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(List<NaviampNamedMediaStatus?>(6) { started }, finished)
        assertEquals(6, runs)
    }

    @Test fun aHandOverThatNeverEndsIsAnsweredAtTheFinishDeadline() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        var stopped = false
        answers.finish("a", { try { awaitCancellation() } finally { stopped = true } }) { finished += it }
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.FinishDeadline - 1.seconds)
        testScheduler.runCurrent()
        assertEquals(emptyList(), finished)
        testScheduler.advanceTimeBy(2.seconds)
        testScheduler.runCurrent()
        // Told it failed, and stopped, so nothing starts after the assistant gave up on it.
        assertEquals(listOf<NaviampNamedMediaStatus?>(NaviampNamedMediaStatus.Failed), finished)
        assertTrue(stopped)
    }

    @Test fun aRequestTheAppWasLaunchedForIsCollectedWhenDeliveredAgain() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish("a", { runs++; gate.await(); started }) { finished += it }
        testScheduler.runCurrent()
        answers.finish("a", { runs++; NaviampNamedMediaStatus.Failed }) { finished += it }
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started, started), finished)
        assertEquals(1, runs)
    }

    @Test fun aDeadlinePassedBeforeTheRequestIsUnderWayStillHandsItOver() = runTest {
        val answers = NaviampVoiceAnswers(CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler)))
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        val handle = mutableListOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>()
        answers.play("a", { runs++; gate.await(); started }, deadline = Duration.ZERO) { handle += it }
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.StillWorking), handle)
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish("a", { runs++; NaviampNamedMediaStatus.Failed }) { finished += it }
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started), finished)
        assertEquals(1, runs)
    }
}
