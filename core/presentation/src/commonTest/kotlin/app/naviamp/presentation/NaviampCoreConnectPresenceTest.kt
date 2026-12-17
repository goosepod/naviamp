package app.naviamp.presentation

import app.naviamp.domain.connect.*
import app.naviamp.ui.*
import kotlinx.coroutines.launch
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
            assertEquals(before, network.connectCount, "Discovery gets its grace period first")
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence)
            advanceTimeBy(PresenceGrace)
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
    fun aDiscoveredPeerThatStopsAnsweringIsShownOfflineAndRecovers() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence)

            // The TV leaves the network, but discovery still lists its cached advertisement.
            network.closedPorts += 42424
            advanceTimeBy(PresenceRefresh)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence,
                "One missed answer is not yet offline")
            advanceTimeBy(PresenceRefresh)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Offline, phone.trusted("tv").presence,
                "A discovered device that keeps missing answers is offline")

            network.closedPorts -= 42424
            advanceTimeBy(PresenceRefresh)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence)
            phone.assertStaysLocal()
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun anUndiscoveredPeerIsAskedAtEachSavedAddress() = runTest {
        val network = ConnectTestNetwork()
        // The TV's first saved address now belongs to nothing.
        network.deadAddressesFirst["tv"] = listOf("old-lease")
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            phone.connectActions.onTrustedDeviceSelected(phone.trusted("tv"))
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            phone.connectActions.onStopControlling()
            runCurrent()
            network.hide("tv")

            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            advanceTimeBy(PresenceGrace)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence,
                "The second saved address answers")
            assertTrue(phone.pickerRow("tv").enabled)
            phone.assertStaysLocal()
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aPeerReachableOnlyAtItsFifthSavedAddressIsFoundOnALaterRefresh() = runTest {
        val network = ConnectTestNetwork()
        // Four stale leases come before the address the TV still answers at.
        network.deadAddressesFirst["tv"] = listOf("lease-1", "lease-2", "lease-3", "lease-4")
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            phone.connectActions.onTrustedDeviceSelected(phone.trusted("tv"))
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            phone.connectActions.onStopControlling()
            runCurrent()
            network.hide("tv")

            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            advanceTimeBy(PresenceGrace)
            runCurrent()
            // The first four saved addresses failed, but one has not been asked yet.
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence)
            assertTrue(phone.pickerRow("tv").enabled, "A device with an untried address stays selectable")

            advanceTimeBy(PresenceRefresh)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence,
                "The next refresh asks the fifth address")
            assertTrue(phone.pickerRow("tv").enabled)
            phone.assertStaysLocal()
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aPeerWithoutAnyKnownEndpointStaysUnknownAndPickableWithoutAConnection() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        try {
            runCurrent()
            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence)
            advanceTimeBy(PresenceGrace + PresenceRefresh)
            runCurrent()
            // Nothing was asked, so nothing says it is offline: a device reached only by address stays pickable.
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence)
            assertTrue(phone.pickerRow("tv").enabled)
            assertEquals(0, network.connectCount)
        } finally { phone.close(); runCurrent() }
    }

    @Test
    fun aDeviceReconnectedAtAnAddressIsStillAskedThereAndPickable() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            // Discovery once recorded that the TV answers presence; then it is reached only by address.
            phone.connectActions.onTrustedDeviceSelected(phone.trusted("tv"))
            runCurrent()
            phone.connectActions.onStopControlling()
            runCurrent()
            network.hide("tv")
            phone.connectActions.onManualTrustedEndpointSelected(phone.trusted("tv"), "tv:42424")
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            phone.connectActions.onStopControlling()
            runCurrent()
            val before = network.connectCount

            phone.connectActions.onPresenceWatchChanged("picker", true)
            runCurrent()
            advanceTimeBy(PresenceGrace)
            runCurrent()

            assertEquals(before + 1, network.connectCount, "Asked at the address it was reconnected at")
            assertEquals(42424, network.connectedPorts.last())
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence)
            assertTrue(phone.pickerRow("tv").enabled, "A reachable device reached by address can be chosen")
            phone.assertStaysLocal()
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aPeerResolvedWithinTheGraceIsAskedThereWithoutAnOfflineFlash() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            // A control session records the TV's endpoint, so a stale-address fallback is possible.
            phone.connectActions.onTrustedDeviceSelected(phone.trusted("tv"))
            runCurrent()
            phone.connectActions.onStopControlling()
            runCurrent()
            network.deferredResolution += "tv"
            val before = network.connectCount
            val seen = recordPresence(phone, "tv")

            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence)
            assertEquals(before, network.connectCount)

            advanceTimeBy(1_000)
            network.resolve("tv")
            runCurrent()
            assertEquals(before + 1, network.connectCount, "Asked once, as soon as it is discovered")
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence)

            advanceTimeBy(PresenceGrace + 1_000)
            runCurrent()
            assertEquals(before + 1, network.connectCount, "No query at the last known address after the grace")
            assertFalse(NaviampConnectPeerPresenceUi.Offline in seen, "Never shown offline: $seen")
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aPeerThatNeverResolvesAndCannotBeAskedStaysUnknown() = runTest {
        val network = ConnectTestNetwork()
        network.deferredResolution += "tv"
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            advanceTimeBy(PresenceGrace - 1)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence)
            advanceTimeBy(1 + PresenceRefresh)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence,
                "Offline only after a query fails")
            assertEquals(0, network.connectCount, "No endpoint is known, so nothing is asked")
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aDeviceThatAppearsBetweenRefreshesIsAskedOnceAtOnce() = runTest {
        val network = ConnectTestNetwork()
        network.deferredResolution += "tv"
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = tvConfig())
        try {
            runCurrent()
            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence)
            assertEquals(0, network.connectCount)

            // It appears during the wait: asked at once, then not again until the next refresh.
            network.resolve("tv")
            runCurrent()
            assertEquals(1, network.connectCount)
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence)
            advanceTimeBy(9_000) // 14 s
            runCurrent()
            assertEquals(1, network.connectCount, "No further query before the refresh")
            advanceTimeBy(1_000) // 15 s
            runCurrent()
            assertEquals(2, network.connectCount, "The refresh asks again")

            // It is lost and cannot be asked anywhere, so it is unknown; then it reappears and is asked at once.
            advanceTimeBy(1_000) // 16 s
            network.hide("tv")
            advanceTimeBy(14_000) // 30 s
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.Unknown, phone.trusted("tv").presence)
            assertEquals(2, network.connectCount)
            advanceTimeBy(5_000) // 35 s
            network.show("tv")
            runCurrent()
            assertEquals(3, network.connectCount, "Asked once when it reappears")
            assertEquals(NaviampConnectPeerPresenceUi.Available, phone.trusted("tv").presence)
            advanceTimeBy(9_000) // 44 s
            runCurrent()
            assertEquals(3, network.connectCount, "No further query before the next refresh")
        } finally { phone.close(); tv.close(); runCurrent() }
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
        var tvTrust: app.naviamp.app.NaviampConnectTrustRepository? = null
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, secrets = tvSecrets, configure = { services ->
            tvTrust = services.trust
            tvConfig()(services)
        })
        try {
            runCurrent()
            // The TV forgot the phone without telling it, so it refuses it as not trusted.
            val trusts = assertNotNull(tvTrust)
            val savedTrust = trusts.load().single()
            val saved = assertNotNull(tvSecrets.remove("phone")).copyOf()
            trusts.remove(savedTrust.trustedDeviceId)
            phone.connectActions.onPresenceWatchChanged("devices", true)
            runCurrent()
            assertEquals(NaviampConnectPeerPresenceUi.ConnectAgain, phone.trusted("tv").presence)
            phone.assertStaysLocal()

            // The TV trusts the phone again, as after pairing anew.
            trusts.upsert(savedTrust)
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

    /** [name]'s row in the "Play on" picker built from the published Connect state. */
    private fun NaviampCore.pickerRow(name: String): NaviampPlaybackOutputRowUi =
        naviampPlaybackOutputPickerUi(
            visible = true, continueTargetId = null, connect = state.value.shell.connect,
            cast = null, castChooser = false, castSelected = false,
        ).rows.first { it.kind == NaviampPlaybackOutputKind.Connect && it.name == name }

    /** Every presence value published for [name] from now on. */
    private fun TestScope.recordPresence(core: NaviampCore, name: String): List<NaviampConnectPeerPresenceUi> {
        val seen = mutableListOf<NaviampConnectPeerPresenceUi>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            core.state.collect { value ->
                value.shell.connect.trustedDevices.firstOrNull { it.displayName == name }?.presence?.let(seen::add)
            }
        }
        return seen
    }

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
        const val PresenceGrace = 2_000L
    }
}
