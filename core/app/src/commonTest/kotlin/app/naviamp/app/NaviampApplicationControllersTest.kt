package app.naviamp.app

import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class NaviampApplicationControllersTest {
    @Test
    fun queueCoordinatorMutatesTheBundledPlaybackController() {
        val controllers = NaviampApplicationControllers(pendingProviderActions = EmptyPendingProviderActions, nowEpochMillis = { 0L })
        val track = Track(
            id = TrackId("track"),
            title = "Track",
            artistName = "Artist",
            albumTitle = "Album",
            durationSeconds = 180,
            coverArtId = null,
            audioInfo = null,
            replayGain = null,
        )

        controllers.queue.startQueue(listOf(track), index = 0)

        assertEquals(track, controllers.playback.state.value.queue.current)
    }

    @Test
    fun fromPreservesControllersWhileCreatingTheirSharedQueueOwner() {
        val navigation = NaviampNavigationController()
        val playback = NaviampLivePlaybackController()
        val connection = NaviampConnectionController()
        val providerActions = NaviampProviderActionController(EmptyPendingProviderActions) { 0L }
        val playbackReporting = NaviampPlaybackReportingController()

        val controllers = NaviampApplicationControllers.from(
            navigation,
            playback,
            connection,
            providerActions,
            playbackReporting = playbackReporting,
        )

        assertSame(navigation, controllers.navigation)
        assertSame(playback, controllers.playback)
        assertSame(connection, controllers.connection)
        assertSame(providerActions, controllers.providerActions)
        assertSame(playbackReporting, controllers.playbackReporting)
    }

    @Test
    fun controllerGraphIncludesConnectionLifecycleState() {
        val controllers = NaviampApplicationControllers(pendingProviderActions = EmptyPendingProviderActions, nowEpochMillis = { 0L })

        assertEquals(NaviampConnectionPhase.Disconnected, controllers.connection.state.value.phase)
        controllers.connection.failed(app.naviamp.domain.source.NaviampConnectionStatus.Failed(app.naviamp.domain.source.ConnectionFailure.Unknown))
        assertEquals(NaviampConnectionPhase.Failed, controllers.connection.state.value.phase)
    }
}
