package app.naviamp.presentation

import app.naviamp.domain.connect.*
import app.naviamp.ui.*
import kotlinx.coroutines.test.*
import kotlin.test.*

/** Presence on the controlling device: trusted devices show live status without a control session (#716). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NaviampCoreConnectPresenceTest {
    @Test
    fun aTrustedTvShowsAvailableWithoutACode() = runTest {
        val network = ConnectTestNetwork()
        val tvEvents = mutableListOf<NaviampCoreConnectTraceEvent>()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig(tvEvents))
        try {
            runCurrent()
            assertNull(tv.state.value.shell.connect.pairingCode, "The TV is not showing a code")
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence)
            val statusBefore = phone.state.value.shell.connect.statusMessage

            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()

            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence)
            assertNull(phone.trusted("tv").nowPlayingTitle)
            assertEquals(1, network.connectCount, "One presence query and nothing else")
            tv.assertNoControlSession(tvEvents)
            phone.assertStaysLocal()
            assertEquals(statusBefore, phone.state.value.shell.connect.statusMessage, "Presence never reports a status")
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aPlayingTvShowsItsTitle() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            tv.play("Song", app.naviamp.domain.playback.PlaybackState.Playing)
            runCurrent()
            phone.connectActions.onPresenceWatchChanged("picker", true)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Playing, phone.trusted("tv").presence)
            assertEquals("Song", phone.trusted("tv").nowPlayingTitle)

            tv.play("Other song", app.naviamp.domain.playback.PlaybackState.Paused)
            advanceTimeBy(PresenceRefresh)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Paused, phone.trusted("tv").presence)
            assertEquals("Other song", phone.trusted("tv").nowPlayingTitle)
            assertEquals(2, network.connectCount, "One query per refresh")
            phone.assertStaysLocal()
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aPeerWithoutPresenceIsAvailableAndNeverQueried() = runTest {
        val network = ConnectTestNetwork()
        network.withoutPresence += "tv"
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            advanceTimeBy(60_000)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence)
            assertEquals(0, network.connectCount, "A device that does not answer presence is never connected to")
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun anUndiscoveredPeerIsQueriedAtItsLastAddressThenOffline() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            // A control session records the TV's endpoint; then the phone stops controlling it.
            phone.connectActions.onTrustedDeviceSelected(phone.trusted("tv"))
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            phone.connectActions.onStopControlling()
            runCurrent()
            network.hide("tv")
            val before = network.connectCount

            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            assertEquals(before + 1, network.connectCount, "Tried once at the last known address")
            assertEquals(42424, network.connectedPorts.last())
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence)

            network.closedPorts += 42424
            advanceTimeBy(PresenceRefresh)
            runCurrent()
            assertEquals(before + 2, network.connectCount, "Tried once per refresh")
            assertEquals(NaviampConnectPeerPresenceUi.Offline, phone.trusted("tv").presence)
            phone.assertStaysLocal()
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aPeerWithoutAnyKnownEndpointIsOfflineWithoutAConnection() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        try {
            runCurrent()
            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Offline, phone.trusted("tv").presence)
            assertEquals(0, network.connectCount)
        } finally { phone.close(); runCurrent() }
    }

    @Test
    fun presenceStopsWhenNothingWatches() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            phone.connectActions.onPresenceWatchChanged("devices", true)
            phone.connectActions.onPresenceWatchChanged("picker", true)
            runCurrent()
            assertEquals(1, network.discoveryListeners)
            assertEquals(1, network.connectCount)

            // Another owner keeps presence running.
            phone.connectActions.onPresenceWatchChanged("picker", false)
            advanceTimeBy(PresenceRefresh)
            runCurrent()
            assertEquals(2, network.connectCount)
            assertEquals(1, network.discoveryRefreshes, "Discovery is refreshed on the presence cadence")

            phone.connectActions.onPresenceWatchChanged("devices", false)
            runCurrent()
            assertEquals(0, network.discoveryListeners)
            val connects = network.connectCount
            val refreshes = network.discoveryRefreshes
            advanceTimeBy(60_000)
            runCurrent()
            assertEquals(connects, network.connectCount, "No query runs while nothing watches")
            assertEquals(refreshes, network.discoveryRefreshes)
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun presenceKeepsDiscoveryForTheOpenConnectScreen() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        try {
            runCurrent()
            phone.connectActions.onConnectScreenVisibilityChanged(true)
            phone.connectActions.onPresenceWatchChanged("connect", true)
            runCurrent()
            phone.connectActions.onPresenceWatchChanged("connect", false)
            runCurrent()
            assertEquals(1, network.discoveryListeners, "The open Connect screen still needs discovery")
            phone.connectActions.onPresenceWatchChanged("devices", true)
            phone.connectActions.onConnectScreenVisibilityChanged(false)
            runCurrent()
            assertEquals(1, network.discoveryListeners, "Watched presence still needs discovery")
        } finally { phone.close(); runCurrent() }
    }

    @Test
    fun twoPhonesAtHomeDoNotDisplaceEachOther() = runTest {
        val network = ConnectTestNetwork()
        val tvEvents = mutableListOf<NaviampCoreConnectTraceEvent>()
        val phoneA = connectPeer("phoneA", "tv", network)
        val phoneB = connectPeer("phoneB", "tv", network)
        val tv = connectPeer("tv", "phoneA", network, extraTrustedPeers = listOf("phoneB"), configure = tvConfig(tvEvents))
        try {
            runCurrent()
            tv.play("Song", app.naviamp.domain.playback.PlaybackState.Playing)
            runCurrent()
            phoneA.connectActions.onPresenceWatchChanged("devices", true)
            phoneB.connectActions.onPresenceWatchChanged("picker", true)
            runCurrent()
            advanceTimeBy(60_000)
            runCurrent()

            listOf(phoneA, phoneB).forEach { phone ->
                assertEquals(NaviampConnectPeerPresenceUi.Playing, phone.trusted("tv").presence)
                assertEquals("Song", phone.trusted("tv").nowPlayingTitle)
                phone.assertStaysLocal()
            }
            // Each phone queries at 0, 15, 30, 45 and 60 seconds; any control session would add a start.
            assertEquals(10, network.connectCount, "Only presence queries")
            tv.assertNoControlSession(tvEvents)
            assertEquals("Song", tv.state.value.shell.nowPlaying?.title, "The TV keeps playing")
        } finally { phoneA.close(); phoneB.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aDeviceThatForgotThisOneShowsConnectAgainUntilItAnswers() = runTest {
        val network = ConnectTestNetwork()
        val tvSecrets = mutableMapOf<String, ByteArray>()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, secrets = tvSecrets, configure = tvConfig())
        try {
            runCurrent()
            // The TV can no longer authenticate the phone, so it refuses it as not trusted.
            val saved = assertNotNull(tvSecrets.remove("phone")).copyOf()
            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.ConnectAgain, phone.trusted("tv").presence)
            phone.assertStaysLocal()

            tvSecrets["phone"] = saved
            advanceTimeBy(PresenceRefresh)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence,
                "A later successful resume clears Connect again")
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun theControlledDeviceShowsItsSessionWithoutAQuery() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            tv.play("Song", app.naviamp.domain.playback.PlaybackState.Playing)
            runCurrent()
            phone.connectActions.onTrustedDeviceSelected(phone.trusted("tv"))
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            val connects = network.connectCount

            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            advanceTimeBy(PresenceRefresh)
            runCurrent()

            assertEquals(connects, network.connectCount, "The controlled device is not queried")
            assertEquals(NaviampConnectPeerPresenceUi.Playing, phone.trusted("tv").presence)
            assertEquals("Song", phone.trusted("tv").nowPlayingTitle)
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aDeviceThatCannotControlNeverWatches() = runTest {
        val network = ConnectTestNetwork()
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        val phone = connectPeer("phone", "tv", network)
        try {
            runCurrent()
            tv.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            advanceTimeBy(60_000)
            runCurrent()
            assertEquals(0, network.discoveryListeners)
            assertEquals(0, network.connectCount)
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, tv.trusted("phone").presence)
        } finally { tv.close(); phone.close(); runCurrent() }
    }

    private val NaviampCore.connectActions: NaviampConnectSettingsActions
        get() = actions.shell.connectActions!!

    private fun NaviampCore.trusted(name: String): NaviampConnectTrustedDeviceUi =
        state.value.shell.connect.trustedDevices.first { it.displayName == name }

    private fun NaviampCore.assertStaysLocal() {
        assertEquals(NaviampConnectPlaybackDestinationUiStatus.Local, state.value.shell.connect.playbackDestinationStatus)
        assertNull(state.value.shell.connect.selectedPlaybackDeviceId)
        assertNull(state.value.shell.connect.connectedTargetName)
    }

    private fun NaviampCore.assertNoControlSession(events: List<NaviampCoreConnectTraceEvent>) {
        assertNull(state.value.shell.connect.connectedControllerName, "No controller holds the TV")
        assertTrue(events.none {
            it.kind == NaviampCoreConnectTraceKind.TargetSessionStarted ||
                it.kind == NaviampCoreConnectTraceKind.ControllerSessionStarted
        }, "No session started on the TV: $events")
    }

    private fun NaviampCore.play(title: String, state: app.naviamp.domain.playback.PlaybackState) {
        val track = app.naviamp.domain.Track(id = app.naviamp.domain.TrackId(title), title = title, artistName = "Singer",
            albumTitle = "Album", durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null)
        updateLivePlayback {
            it.copy(currentTrack = track, queue = app.naviamp.domain.queue.PlaybackQueue(listOf(track), 0), playbackState = state)
        }
    }

    private fun tvConfig(events: MutableList<NaviampCoreConnectTraceEvent>? = null) = { services: NaviampCoreConnectServices ->
        services.copy(deviceCapabilities = NaviampCorePlaybackTargetConnectCapabilities)
            .let { if (events == null) it else it.copy(trace = { event -> events += event }) }
    }

    private companion object {
        const val PresenceRefresh = 15_000L
    }
}
