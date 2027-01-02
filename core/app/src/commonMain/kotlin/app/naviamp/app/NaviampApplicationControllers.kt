package app.naviamp.app

import app.naviamp.domain.app.NaviampNavigationState
import app.naviamp.domain.provider.PendingProviderActionRepository

/**
 * Shared stateful controller graph used by every platform host.
 *
 * Constructing the queue coordinator here guarantees that navigation, live playback, and queue
 * mutations have one owner. Hosts may observe or adapt these controllers, but should not rebuild
 * their relationships independently.
 */
private data class NaviampControllerGraph(
    val navigation: NaviampNavigationController,
    val playback: NaviampLivePlaybackController,
    val connection: NaviampConnectionController,
    val providerActions: NaviampProviderActionController,
    val status: NaviampApplicationStatusController,
    val playbackReporting: NaviampPlaybackReportingController,
)

private fun createNaviampControllerGraph(
    initialNavigationState: NaviampNavigationState,
    initialPlaybackState: NaviampLivePlaybackState,
    initialConnectionState: NaviampConnectionRuntimeState,
    pendingProviderActions: PendingProviderActionRepository,
    nowEpochMillis: () -> Long,
): NaviampControllerGraph =
    NaviampControllerGraph(
        navigation = NaviampNavigationController(initialNavigationState),
        playback = NaviampLivePlaybackController(initialPlaybackState),
        connection = NaviampConnectionController(initialConnectionState),
        providerActions = NaviampProviderActionController(pendingProviderActions, nowEpochMillis = nowEpochMillis),
        status = NaviampApplicationStatusController(),
        playbackReporting = NaviampPlaybackReportingController(),
    )

class NaviampApplicationControllers private constructor(graph: NaviampControllerGraph) {
    val navigation = graph.navigation
    val playback = graph.playback
    val connection = graph.connection
    val providerActions = graph.providerActions
    val status = graph.status
    val playbackReporting = graph.playbackReporting

    constructor(
        initialNavigationState: NaviampNavigationState = NaviampNavigationState(),
        initialPlaybackState: NaviampLivePlaybackState = NaviampLivePlaybackState(),
        initialConnectionState: NaviampConnectionRuntimeState = NaviampConnectionRuntimeState(),
        pendingProviderActions: PendingProviderActionRepository,
        nowEpochMillis: () -> Long,
    ) : this(
        createNaviampControllerGraph(
            initialNavigationState = initialNavigationState,
            initialPlaybackState = initialPlaybackState,
            initialConnectionState = initialConnectionState,
            pendingProviderActions = pendingProviderActions,
            nowEpochMillis = nowEpochMillis,
        ),
    )

    val queue = NaviampPlaybackQueueCoordinator(playback)

    companion object {
        fun from(
            navigation: NaviampNavigationController,
            playback: NaviampLivePlaybackController,
            connection: NaviampConnectionController = NaviampConnectionController(),
            providerActions: NaviampProviderActionController,
            status: NaviampApplicationStatusController = NaviampApplicationStatusController(),
            playbackReporting: NaviampPlaybackReportingController = NaviampPlaybackReportingController(),
        ) = NaviampApplicationControllers(
            NaviampControllerGraph(
                navigation,
                playback,
                connection,
                providerActions,
                status,
                playbackReporting,
            ),
        )
    }
}
