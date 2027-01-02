package app.naviamp.app

import app.naviamp.domain.app.PlatformCapabilities
import app.naviamp.domain.app.PlatformCapability
import app.naviamp.domain.app.PlatformCapabilityStatus
import app.naviamp.domain.cache.PlaybackSessionRepository
import app.naviamp.domain.settings.PlaybackSessionSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

class NaviampApplicationRuntimeTest {
    @Test
    fun exposesInjectedNavigationControllerAsPartOfSharedRuntime() {
        val navigation = NaviampNavigationController()
        val fixture = RuntimeFixture(navigation = navigation)

        assertSame(navigation, fixture.runtime.navigation)
    }

    @Test
    fun exposesInjectedLivePlaybackControllerAsPartOfSharedRuntime() {
        val playback = NaviampLivePlaybackController()
        val fixture = RuntimeFixture(playback = playback)

        assertSame(playback, fixture.runtime.playback)
    }

    @Test
    fun restoresOnceThenForwardsForegroundAndBackgroundEvents() = runTest {
        val fixture = RuntimeFixture()

        fixture.runtime.handle(NaviampHostLifecycleEvent.Start)
        fixture.runtime.handle(NaviampHostLifecycleEvent.Start)
        fixture.runtime.handle(NaviampHostLifecycleEvent.EnterForeground)
        fixture.runtime.handle(NaviampHostLifecycleEvent.EnterBackground)

        assertEquals(listOf("restore", "foreground", "background"), fixture.session.events)
        assertEquals(NaviampRuntimePhase.Background, fixture.runtime.state.value.phase)
        assertEquals(fixture.connectivitySnapshot, fixture.runtime.state.value.connectivity)
        assertTrue(fixture.runtime.services.capabilities.supports(PlatformCapability.BackgroundPlayback))
        assertTrue(fixture.runtime.capabilityPresentation.backgroundPlayback.enabled)
    }

    @Test
    fun restorationFailureIsReportedAndCanBeRetried() = runTest {
        val failure = IllegalStateException("restore failed")
        val fixture = RuntimeFixture(restoreFailures = 1, failure = failure)

        fixture.runtime.handle(NaviampHostLifecycleEvent.Start)

        assertEquals(NaviampRuntimePhase.Failed, fixture.runtime.state.value.phase)
        assertEquals(NaviampRuntimeOperation.Restore, fixture.runtime.state.value.lastError?.operation)
        assertEquals("restore failed", fixture.runtime.state.value.lastError?.message)
        assertEquals(NaviampApplicationStatusArea.Runtime, fixture.runtime.applicationStatus.state.value?.area)
        assertEquals(NaviampApplicationStatusLevel.Error, fixture.runtime.applicationStatus.state.value?.level)
        assertSame(failure, fixture.reportedCauses.single())

        fixture.runtime.handle(NaviampHostLifecycleEvent.Start)

        assertEquals(NaviampRuntimePhase.Ready, fixture.runtime.state.value.phase)
        assertEquals(null, fixture.runtime.applicationStatus.state.value)
        assertEquals(listOf("restore", "restore"), fixture.session.events)
    }

    @Test
    fun foregroundRefreshesConnectivityFromTheHostService() = runTest {
        val fixture = RuntimeFixture()

        fixture.runtime.handle(NaviampHostLifecycleEvent.Start)
        fixture.connectivitySnapshot = NaviampConnectivitySnapshot(available = true, mobileData = false)
        fixture.runtime.handle(NaviampHostLifecycleEvent.EnterForeground)

        assertEquals(fixture.connectivitySnapshot, fixture.runtime.state.value.connectivity)
        assertEquals(NaviampRuntimePhase.Foreground, fixture.runtime.state.value.phase)
    }

    @Test
    fun shutdownIsIdempotentAndStopsEvenWhenCleanupFails() = runTest {
        val fixture = RuntimeFixture(shutdownFails = true)

        fixture.runtime.handle(NaviampHostLifecycleEvent.Start)
        fixture.runtime.handle(NaviampHostLifecycleEvent.Shutdown)
        fixture.runtime.handle(NaviampHostLifecycleEvent.Shutdown)

        assertEquals(listOf("restore", "shutdown"), fixture.session.events)
        assertEquals(NaviampRuntimePhase.Stopped, fixture.runtime.state.value.phase)
        assertEquals(NaviampRuntimeOperation.Shutdown, fixture.runtime.state.value.lastError?.operation)
    }

    @Test
    fun cancellationPropagatesWithoutBecomingAReportedRuntimeFailure() = runTest {
        val fixture = RuntimeFixture(failure = CancellationException("host stopped"), restoreFailures = 1)

        assertFailsWith<CancellationException> {
            fixture.runtime.handle(NaviampHostLifecycleEvent.Start)
        }

        assertTrue(fixture.reportedCauses.isEmpty())
        assertEquals(null, fixture.runtime.state.value.lastError)
    }
}

private class RuntimeFixture(
    restoreFailures: Int = 0,
    failure: Throwable = IllegalStateException("operation failed"),
    shutdownFails: Boolean = false,
    navigation: NaviampNavigationController = NaviampNavigationController(),
    playback: NaviampLivePlaybackController = NaviampLivePlaybackController(),
) {
    var connectivitySnapshot = NaviampConnectivitySnapshot(available = true, mobileData = true)
    val session = RecordingSession(restoreFailures, failure, shutdownFails)
    val reportedCauses = mutableListOf<Throwable?>()
    val runtime = NaviampApplicationRuntime(
        services = NaviampPlatformServices(
            capabilities = PlatformCapabilities().withStatus(
                PlatformCapability.BackgroundPlayback,
                PlatformCapabilityStatus.Available,
            ),
            session = session,
            playbackSessions = NaviampPlaybackSessionController(EmptyPlaybackSessionRepository, CoroutineScope(Dispatchers.Unconfined)),
            playbackExecution = NoOpPlaybackExecution,
            clock = NaviampClock { 0L },
            connectivity = NaviampConnectivityMonitor { connectivitySnapshot },
            errorReporter = NaviampRuntimeErrorReporter { _, cause -> reportedCauses += cause },
        ),
        controllers = NaviampApplicationControllers.from(
            navigation = navigation,
            playback = playback,
            providerActions = NaviampProviderActionController(EmptyPendingProviderActions) { 0L },
        ),
    )
}

private object NoOpPlaybackExecution : NaviampPlaybackExecution {
    override fun pause() = Unit

    override fun resume() = Unit

    override fun startOrRestore(): Boolean = false

    override fun seek(positionSeconds: Double) = Unit

    override fun replayCurrent(positionSeconds: Double) = Unit

    override fun setVolume(percent: Int) = Unit

    override fun stop() = Unit
}

private object EmptyPlaybackSessionRepository : PlaybackSessionRepository {
    override suspend fun loadPlaybackSession(sourceId: String?): PlaybackSessionSettings? = null

    override suspend fun savePlaybackSession(session: PlaybackSessionSettings?, sourceId: String?) = Unit
}

private class RecordingSession(
    private var restoreFailures: Int,
    private val failure: Throwable,
    private val shutdownFails: Boolean,
) : NaviampApplicationSession {
    val events = mutableListOf<String>()

    override suspend fun restore() {
        events += "restore"
        if (restoreFailures > 0) {
            restoreFailures -= 1
            throw failure
        }
    }

    override suspend fun enterForeground() {
        events += "foreground"
    }

    override suspend fun enterBackground() {
        events += "background"
    }

    override suspend fun shutdown() {
        events += "shutdown"
        if (shutdownFails) throw failure
    }
}
