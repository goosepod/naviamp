package app.naviamp.presentation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
        answers.play({ runs++; gate.await(); started }) { handle += it }
        testScheduler.advanceTimeBy(NaviampVoiceAnswers.HandleDeadline + 1.seconds)
        testScheduler.runCurrent()
        assertEquals(listOf<NaviampVoiceAnswer<NaviampNamedMediaStatus>>(NaviampVoiceAnswer.StillWorking), handle)
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish({ runs++; NaviampNamedMediaStatus.Failed }) { finished += it }
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started), finished)
        assertEquals(1, runs)
    }

    @Test fun aHandOverWithNothingWaitingRunsTheRequest() = runTest {
        val answers = NaviampVoiceAnswers(appScope())
        // Answered in time: a later hand-over must not reuse this outcome.
        answers.play({ NaviampNamedMediaStatus.NoMatch }) {}
        testScheduler.advanceUntilIdle()
        val finished = mutableListOf<NaviampNamedMediaStatus?>()
        answers.finish({ started }) { finished += it }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(started), finished)
    }
}
