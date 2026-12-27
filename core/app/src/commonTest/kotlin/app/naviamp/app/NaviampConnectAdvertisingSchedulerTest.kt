package app.naviamp.app

import app.naviamp.domain.connect.NaviampConnectAdvertisement
import app.naviamp.domain.connect.NaviampConnectProtocolRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Advertising again right after a stop, against a platform that removes registrations asynchronously. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NaviampConnectAdvertisingSchedulerTest {
    @Test
    fun aReplacementWaitsUntilThePreviousRegistrationHasEnded() = advertisingTest {
        controller.start(advertisement("first")); runCurrent()
        native.last.onServiceRegistered("first"); runCurrent()

        controller.start(advertisement("second")); runCurrent()
        advanceTimeBy(ConnectUnregistrationTimeoutMillis - 1); runCurrent()
        assertEquals(listOf("start:first", "stop"), native.calls)
        assertIs<NaviampConnectAdvertisingStatus.Starting>(controller.state.value)

        native.listeners.first().onRegistrationEnded(); runCurrent()
        assertEquals(listOf("start:first", "stop", "start:second"), native.calls)
        native.last.onServiceRegistered("second"); runCurrent()
        assertAdvertising("second")
    }

    @Test
    fun aMissingEndCallbackDelaysTheReplacementOnlyForTheBound() = advertisingTest {
        controller.start(advertisement("first")); runCurrent()
        native.last.onServiceRegistered("first"); runCurrent()
        controller.start(advertisement("second")); runCurrent()
        assertEquals(1, native.listeners.size)

        advanceTimeBy(ConnectUnregistrationTimeoutMillis); runCurrent()
        assertEquals(2, native.listeners.size)
        native.last.onServiceRegistered("second"); runCurrent()
        // The old registration answers after its replacement is up.
        native.listeners.first().onRegistrationEnded()
        native.listeners.first().onServiceRegistered("late")
        native.listeners.first().onRegistrationFailed("late failure")
        native.listeners.first().onRegistrationRefused("late refusal")
        settle()
        assertAdvertising("second")
        assertEquals(listOf("start:first", "stop", "start:second"), native.calls)
    }

    @Test
    fun aRegistrationThatFailsAfterItsStopNoLongerHoldsBackTheReplacement() = advertisingTest {
        controller.start(advertisement("first")); runCurrent()
        controller.start(advertisement("second")); runCurrent()
        assertEquals(1, native.listeners.size)

        native.listeners.first().onRegistrationFailed("stopped before it registered"); runCurrent()

        assertEquals(2, native.listeners.size)
        assertIs<NaviampConnectAdvertisingStatus.Starting>(controller.state.value)
    }

    @Test
    fun aStopThatThrowsDoesNotHoldBackTheReplacement() = advertisingTest {
        controller.start(advertisement("first")); runCurrent()
        native.stopFailure = IllegalStateException("native failure")
        controller.start(advertisement("second")); runCurrent()
        assertEquals(2, native.listeners.size)
    }

    @Test
    fun onlyTheLatestOfSeveralReplacementsIsRegistered() = advertisingTest {
        controller.start(advertisement("first")); runCurrent()
        controller.start(advertisement("second")); runCurrent()
        controller.start(advertisement("third")); runCurrent()
        assertEquals(1, native.listeners.size, "A later replacement still waits for the first registration")

        native.listeners.first().onRegistrationEnded(); settle(ConnectUnregistrationTimeoutMillis)

        assertEquals(listOf("start:first", "start:third"), native.starts)
    }

    @Test
    fun aRefusedRegistrationIsRepeatedAndCanSucceed() = advertisingTest {
        controller.start(advertisement("target")); runCurrent()
        native.last.onRegistrationRefused("error 0"); runCurrent()
        assertIs<NaviampConnectAdvertisingStatus.Starting>(controller.state.value)
        assertEquals(1, native.listeners.size, "The retry must back off")

        advanceTimeBy(ConnectRegistrationRetryDelaysMillis.first()); runCurrent()
        assertEquals(2, native.listeners.size)
        native.last.onServiceRegistered("target"); settle()

        assertAdvertising("target")
        assertEquals(2, native.listeners.size)
    }

    @Test
    fun repeatedRefusalsFailOnceTheRetriesAreUsedUp() = advertisingTest {
        controller.start(advertisement("target")); runCurrent()
        for (delayMillis in ConnectRegistrationRetryDelaysMillis) {
            native.last.onRegistrationRefused("error 0"); runCurrent()
            assertIs<NaviampConnectAdvertisingStatus.Starting>(controller.state.value)
            advanceTimeBy(delayMillis); runCurrent()
        }
        native.last.onRegistrationRefused("error 0"); settle()

        assertEquals("error 0", assertIs<NaviampConnectAdvertisingStatus.Failed>(controller.state.value).message)
        assertEquals(1 + ConnectRegistrationRetryDelaysMillis.size, native.listeners.size)

        // The user's Retry starts over.
        controller.start(advertisement("again")); runCurrent()
        native.last.onServiceRegistered("again"); runCurrent()
        assertAdvertising("again")
    }

    @Test
    fun otherFailuresAreReportedWithoutARetry() = advertisingTest {
        controller.start(advertisement("target")); runCurrent()
        native.last.onRegistrationFailed("limit reached"); settle()
        assertEquals("limit reached", assertIs<NaviampConnectAdvertisingStatus.Failed>(controller.state.value).message)
        controller.start(advertisement("target")); runCurrent()
        native.last.onPermissionDenied(); settle()
        assertTrue(assertIs<NaviampConnectAdvertisingStatus.Failed>(controller.state.value).permissionDenied)
        assertEquals(2, native.listeners.size)
    }

    @Test
    fun stoppingDuringTheBackoffCancelsTheRetry() = advertisingTest {
        controller.start(advertisement("target")); runCurrent()
        native.last.onRegistrationRefused("error 0"); runCurrent()

        controller.stop(); settle()

        assertEquals(1, native.listeners.size)
        assertEquals(NaviampConnectAdvertisingStatus.Idle, controller.state.value)
    }

    @Test
    fun stoppingWhileTheReplacementWaitsCancelsIt() = advertisingTest {
        controller.start(advertisement("first")); runCurrent()
        controller.start(advertisement("second")); runCurrent()

        controller.stop()
        native.listeners.first().onRegistrationEnded(); settle()

        assertEquals(listOf("start:first"), native.starts)
        assertEquals(NaviampConnectAdvertisingStatus.Idle, controller.state.value)
    }

    @Test
    fun anUnansweredRegistrationIsReplacedAndItsLateAnswerIsIgnored() = advertisingTest {
        controller.start(advertisement("target")); runCurrent()
        advanceTimeBy(ConnectRegistrationTimeoutMillis); runCurrent()
        assertEquals(listOf("start:target", "stop"), native.calls)

        native.listeners.first().onServiceRegistered("late"); runCurrent()
        assertIs<NaviampConnectAdvertisingStatus.Starting>(controller.state.value)
        native.listeners.first().onRegistrationEnded()
        advanceTimeBy(ConnectRegistrationRetryDelaysMillis.first()); runCurrent()
        assertEquals(listOf("start:target", "stop", "start:target"), native.calls)
        native.last.onServiceRegistered("target"); settle()
        assertAdvertising("target")
        assertEquals(2, native.listeners.size)
    }

    @Test
    fun aRegistrationThatIsNeverAnsweredStaysPendingAfterTheLastAttempt() = advertisingTest {
        // Newer Android versions answer only once a network can carry the service.
        controller.start(advertisement("target")); settle(600_000)
        assertEquals(1 + ConnectRegistrationRetryDelaysMillis.size, native.listeners.size)
        assertEquals(native.listeners.size - 1, native.calls.count { it == "stop" }, "The last attempt stays registered")
        assertIs<NaviampConnectAdvertisingStatus.Starting>(controller.state.value)

        native.last.onServiceRegistered("target"); runCurrent()
        assertAdvertising("target")
    }

    @Test
    fun closingOrCancellingTheOwnerDropsAPendingRetryAndStopsTheNativeRegistration() {
        for (cancelOwner in listOf(false, true)) advertisingTest {
            controller.start(advertisement("target")); runCurrent()
            native.last.onRegistrationRefused("error 0"); runCurrent()
            if (cancelOwner) owner.cancel() else effects.close()
            settle()
            effects.awaitClosed()
            assertEquals(1, native.listeners.size)
            assertEquals("stop", native.calls.last())
        }
    }

    private class Fixture(val test: TestScope) {
        val owner = CoroutineScope(Job() + StandardTestDispatcher(test.testScheduler))
        val native = AsynchronousPlatform()
        val effects = NaviampConnectNetworkEffects(owner, null, native, StandardTestDispatcher(test.testScheduler))
        val controller = NaviampConnectAdvertisingController(effects.advertising!!) { test.currentTime }

        fun runCurrent() = test.runCurrent()
        fun advanceTimeBy(millis: Long) = test.advanceTimeBy(millis)
        /** Lets every bounded wait and backoff pass. */
        fun settle(millis: Long = 60_000) { runCurrent(); advanceTimeBy(millis); runCurrent() }
        fun assertAdvertising(id: String) = assertEquals(id,
            assertIs<NaviampConnectAdvertisingStatus.Advertising>(controller.state.value).advertisement.instanceId)
    }

    private fun advertisingTest(body: suspend Fixture.() -> Unit) = runTest {
        val fixture = Fixture(this)
        try { fixture.body() } finally {
            fixture.effects.close()
            fixture.owner.cancel()
            runCurrent()
        }
    }

    /** Like NsdManager: every answer, including the end of a stopped registration, arrives later or never. */
    private class AsynchronousPlatform : NaviampConnectAdvertisingEffect {
        val calls = mutableListOf<String>()
        val listeners = mutableListOf<NaviampConnectAdvertisingListener>()
        val last get() = listeners.last()
        val starts get() = calls.filter { it.startsWith("start:") }
        var stopFailure: Exception? = null
        override val reportsRegistrationEnd = true
        override fun start(
            service: NaviampConnectRegistrationService,
            listener: NaviampConnectAdvertisingListener,
        ): NaviampConnectAdvertisingStartResult {
            calls += "start:${service.serviceName.removePrefix("Naviamp ")}"
            listeners += listener
            return NaviampConnectAdvertisingStartResult.Started
        }
        override fun stop() {
            calls += "stop"
            stopFailure?.let { throw it }
        }
    }

    private fun advertisement(id: String) = NaviampConnectAdvertisement(
        instanceId = id, displayName = id, protocolRange = NaviampConnectProtocolRange(),
        capabilities = emptySet(), port = 42, identityFingerprint = "fingerprint", expiresAtEpochMillis = Long.MAX_VALUE)
}
