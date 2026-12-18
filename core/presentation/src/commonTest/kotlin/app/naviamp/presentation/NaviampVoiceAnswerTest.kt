package app.naviamp.presentation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class NaviampVoiceAnswerTest {
    private class Answers {
        val received = mutableListOf<NaviampNamedMediaStatus?>()
        fun answer(status: NaviampNamedMediaStatus?) { received += status }
    }

    @Test fun theRequestStatusIsAnsweredOnce() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val answers = Answers()
        scope.answerVoiceRequest({ NaviampNamedMediaStatus.Started }, answers::answer)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(NaviampNamedMediaStatus.Started), answers.received)
    }

    @Test fun anAppThatIsNotRunningIsAnsweredWithNull() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val answers = Answers()
        scope.answerVoiceRequest({ null }, answers::answer)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(null), answers.received)
    }

    @Test fun aRequestThatThrowsIsAnsweredAsFailedAndLeavesTheScopeRunning() = runTest {
        val scopeJob = SupervisorJob()
        val scope = CoroutineScope(scopeJob + StandardTestDispatcher(testScheduler))
        val answers = Answers()
        scope.answerVoiceRequest({ error("catalog broke") }, answers::answer)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(NaviampNamedMediaStatus.Failed), answers.received)
        assertEquals(true, scopeJob.isActive)
    }

    @Test fun aRequestCutShortByClosingTheAppIsStillAnsweredOnce() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val answers = Answers()
        val started = CompletableDeferred<Unit>()
        scope.answerVoiceRequest({ started.complete(Unit); awaitCancellation() }, answers::answer)
        testScheduler.advanceUntilIdle()
        assertEquals(true, started.isCompleted)
        assertEquals(emptyList(), answers.received)
        scope.cancel()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf<NaviampNamedMediaStatus?>(null), answers.received)
    }

    @Test fun aRequestArrivingAfterTheAppClosedIsStillAnswered() = runTest {
        val scope = CoroutineScope(Job().apply { cancel() } + StandardTestDispatcher(testScheduler))
        val answers = Answers()
        var ran = false
        scope.answerVoiceRequest({ ran = true; NaviampNamedMediaStatus.Started }, answers::answer)
        testScheduler.advanceUntilIdle()
        assertEquals(false, ran)
        assertEquals(listOf<NaviampNamedMediaStatus?>(null), answers.received)
    }
}
