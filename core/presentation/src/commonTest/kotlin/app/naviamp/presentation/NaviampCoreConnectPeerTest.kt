package app.naviamp.presentation

import app.naviamp.app.*
import app.naviamp.domain.connect.*
import app.naviamp.ui.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import kotlin.test.*

/** Exercises two complete Core compositions with in-memory native transport/crypto effects. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NaviampCoreConnectPeerTest {
    @Test
    fun incomingControllerReclaimsLocalOutputAndCancelsPreviousReconnect() = reversePeers(disconnectFirst = true)

    @Test
    fun incomingControllerReplacesAnActiveOutgoingSessionWithoutChangingTheLocalQueue() = reversePeers(disconnectFirst = false)

    @Test
    fun pairingStopRenewalAndExpiryPreserveTheLiveSessionAndPlaybackUpdates() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "mac", network)
        val mac = connectPeer("mac", "phone", network, configure = { it.copy(pairingLifetimeMillis = 10_000) })
        try {
            runCurrent()
            phone.actions.shell.connectActions!!.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            repeat(3) { pass ->
                when (pass) {
                    0 -> mac.actions.shell.connectActions!!.onStartPairingMode()
                    1 -> mac.actions.shell.connectActions!!.onStopPairingMode()
                    2 -> mac.actions.shell.connectActions!!.onStartPairingMode()
                }
                mac.actions.shell.connectActions!!.onConnectScreenVisibilityChanged(true)
                phone.actions.shell.connectActions!!.onConnectScreenVisibilityChanged(true)
                runCurrent()
                advanceTimeBy(21_000)
                runCurrent()
                val track = app.naviamp.domain.Track(id = app.naviamp.domain.TrackId("track-$pass"), title = "Track $pass",
                    artistName = "Artist", albumTitle = "Album", durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null)
                mac.updateLivePlayback { it.copy(currentTrack = track, queue = app.naviamp.domain.queue.PlaybackQueue(listOf(track), 0)) }
                advanceTimeBy(1_000)
                runCurrent()
                assertEquals("mac", phone.state.value.shell.connect.connectedTargetName)
                assertEquals("phone", mac.state.value.shell.connect.connectedControllerName)
                assertEquals("Track $pass", phone.state.value.shell.connect.remoteTrackTitle)
                assertEquals(1, network.connectCount, "Pairing lifecycle must not require a reconnect")
            }
            // Presence is registered once; only showing or hiding the code changes its TXT record.
            assertEquals(4, network.advertisingStarts.getValue("mac"), "Code rotation must not re-register DNS-SD")
        } finally { phone.close(); mac.close(); runCurrent() }
    }

    @Test
    fun trustedResumeWorksWhileCodeHiddenAndWhileCodeVisible() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "mac", network)
        val mac = connectPeer("mac", "phone", network)
        try {
            runCurrent()
            val actions = phone.actions.shell.connectActions!!
            assertNull(mac.state.value.shell.connect.pairingCode)
            actions.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertEquals("mac", phone.state.value.shell.connect.connectedTargetName)
            actions.onStopControlling()
            runCurrent()
            mac.actions.shell.connectActions!!.onStartPairingMode()
            runCurrent()
            actions.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertEquals("mac", phone.state.value.shell.connect.connectedTargetName)
            assertNotNull(mac.state.value.shell.connect.pairingCode, "A trusted resume must not consume the visible code")
        } finally { phone.close(); mac.close(); runCurrent() }
    }

    @Test
    fun presenceQueryDoesNotDisplaceTheControllingPhone() = runTest {
        val network = ConnectTestNetwork()
        val phoneA = connectPeer("phoneA", "tv", network)
        val tv = connectPeer("tv", "phoneA", network, extraTrustedPeers = listOf("phoneB"))
        try {
            runCurrent()
            val track = app.naviamp.domain.Track(id = app.naviamp.domain.TrackId("song"), title = "Song", artistName = "Singer",
                albumTitle = "Album", durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null)
            tv.updateLivePlayback {
                it.copy(currentTrack = track, queue = app.naviamp.domain.queue.PlaybackQueue(listOf(track), 0),
                    playbackState = app.naviamp.domain.playback.PlaybackState.Playing)
            }
            runCurrent()
            phoneA.actions.shell.connectActions!!.onTrustedDeviceSelected(phoneA.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertEquals("tv", phoneA.state.value.shell.connect.connectedTargetName)
            assertEquals("phoneA", tv.state.value.shell.connect.connectedControllerName)
            assertTrue(NaviampConnectCapability.Presence in assertNotNull(network.advertisement("tv")).capabilities)
            val statusBefore = tv.state.value.shell.connect.statusMessage

            val (result, reply) = network.resumeAs("phoneB", "tv", NaviampConnectResumePurpose.Presence)
            runCurrent()

            assertIs<NaviampConnectResumptionResult.Connected>(result)
            assertEquals(NaviampConnectPresenceStatus(NaviampConnectPresencePlayback.Playing, "Song", "Singer"), reply)
            assertEquals("tv", phoneA.state.value.shell.connect.connectedTargetName)
            assertEquals(NaviampConnectPlaybackDestinationUiStatus.Connected, phoneA.state.value.shell.connect.playbackDestinationStatus)
            assertEquals("phoneA", tv.state.value.shell.connect.connectedControllerName)
            assertEquals(statusBefore, tv.state.value.shell.connect.statusMessage)
            assertEquals(2, tv.state.value.shell.connect.trustedDevices.size)
        } finally { phoneA.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aStalledPresenceQueryHoldsUpAControlResumeOnlyBriefly() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, extraTrustedPeers = listOf("phoneB"))
        try {
            runCurrent()
            // phoneB's presence query reaches the TV, but the TV's offer never reaches phoneB.
            network.silenced += "tv"
            backgroundScope.launch { network.resumeAs("phoneB", "tv", NaviampConnectResumePurpose.Presence) }
            runCurrent()
            network.silenced -= "tv"

            phone.actions.shell.connectActions!!.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            advanceTimeBy(NaviampConnectPurposeResumeTimeoutMillis + 500)
            runCurrent()

            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName,
                "The control resume waits no longer than the presence bound")
            assertEquals("phone", tv.state.value.shell.connect.connectedControllerName)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun presenceReportsIdleWhenNothingPlays() = runTest {
        val network = ConnectTestNetwork()
        val tv = connectPeer("tv", "phone", network)
        try {
            runCurrent()
            val statusBefore = tv.state.value.shell.connect.statusMessage
            val (result, reply) = network.resumeAs("phone", "tv", NaviampConnectResumePurpose.Presence)
            runCurrent()
            assertIs<NaviampConnectResumptionResult.Connected>(result)
            assertEquals(NaviampConnectPresenceStatus(NaviampConnectPresencePlayback.Idle), reply)
            assertNull(tv.state.value.shell.connect.connectedControllerName)
            assertEquals(statusBefore, tv.state.value.shell.connect.statusMessage)
        } finally { tv.close(); runCurrent() }
    }

    @Test
    fun forgetRemovesTrustOnThePeer() = runTest {
        val network = ConnectTestNetwork()
        val tvSecrets = mutableMapOf<String, ByteArray>()
        val tv = connectPeer("tv", "phone", network, secrets = tvSecrets)
        try {
            runCurrent()
            assertEquals(1, tv.state.value.shell.connect.trustedDevices.size)
            assertTrue("phone" in tvSecrets)
            val lastAddress = assertNotNull(network.advertisement("tv"))
            val (result, reply) = network.resumeAs("phone", "tv", NaviampConnectResumePurpose.Forget)
            runCurrent()
            assertIs<NaviampConnectResumptionResult.Connected>(result)
            assertEquals(NaviampConnectForgetComplete, reply)
            assertTrue(tv.state.value.shell.connect.trustedDevices.isEmpty())
            assertFalse("phone" in tvSecrets, "The session credential goes with the trust")
            assertNull(tv.state.value.shell.connect.connectedControllerName)
            assertNull(network.advertisement("tv"), "A device nothing trusts withdraws its presence")
            // The credential went with the trust: a later resume at the last address is told it is not trusted.
            assertEquals(NaviampConnectResumptionResult.Failed(NaviampConnectErrorCode.NotTrusted),
                network.resumeAs("phone", "tv", NaviampConnectResumePurpose.Presence, lastAddress).first)
        } finally { tv.close(); runCurrent() }
    }

    @Test
    fun forgetFromTheControllingPhoneEndsItsSession() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network)
        try {
            runCurrent()
            phone.actions.shell.connectActions!!.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertEquals("phone", tv.state.value.shell.connect.connectedControllerName)

            val (_, reply) = network.resumeAs("phone", "tv", NaviampConnectResumePurpose.Forget)
            runCurrent()

            assertEquals(NaviampConnectForgetComplete, reply)
            assertTrue(tv.state.value.shell.connect.trustedDevices.isEmpty())
            assertNull(tv.state.value.shell.connect.connectedControllerName)
            assertEquals(NaviampConnectStatusText.ControllerDisconnected, tv.state.value.shell.connect.statusMessage?.text)
            assertNull(phone.state.value.shell.connect.connectedTargetName)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aPurposeRewrittenInTransitCannotForgetTheController() = runTest {
        val network = ConnectTestNetwork()
        val tvSecrets = mutableMapOf<String, ByteArray>()
        val tv = connectPeer("tv", "phone", network, secrets = tvSecrets)
        try {
            runCurrent()
            // An attacker on the path turns the phone's control resume into a forget.
            network.rewriteOutgoing = { frame ->
                val hello = (NaviampConnectTransportPacketCodec.decode(frame) as? NaviampConnectTransportPacket.Plaintext)
                    ?.envelope?.takeIf { it.message is NaviampConnectResumeHello }
                if (hello == null) frame else NaviampConnectTransportPacketCodec.encode(NaviampConnectTransportPacket.Plaintext(
                    hello.copy(message = (hello.message as NaviampConnectResumeHello).copy(purpose = NaviampConnectResumePurpose.Forget)),
                ))
            }
            val (result, _) = network.resumeAs("phone", "tv", null)
            runCurrent()
            assertIs<NaviampConnectResumptionResult.Failed>(result)
            assertEquals(1, tv.state.value.shell.connect.trustedDevices.size, "A tampered purpose must not remove trust")
            assertTrue("phone" in tvSecrets, "A tampered purpose must not remove the credential")

            network.rewriteOutgoing = null
            assertIs<NaviampConnectResumptionResult.Connected>(network.resumeAs("phone", "tv", NaviampConnectResumePurpose.Presence).first)
        } finally { tv.close(); runCurrent() }
    }

    @Test
    fun forgetFromThePlaybackTargetStopsControllingIt() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "mac", network)
        val mac = connectPeer("mac", "phone", network)
        try {
            runCurrent()
            phone.actions.shell.connectActions!!.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertEquals("mac", phone.state.value.shell.connect.connectedTargetName)
            assertNotNull(phone.state.value.shell.connect.selectedPlaybackDeviceId)

            // The device the phone plays on forgets the phone.
            val (_, reply) = network.resumeAs("mac", "phone", NaviampConnectResumePurpose.Forget)
            runCurrent()

            assertEquals(NaviampConnectForgetComplete, reply)
            assertTrue(phone.state.value.shell.connect.trustedDevices.isEmpty())
            assertNull(phone.state.value.shell.connect.connectedTargetName)
            assertNull(phone.state.value.shell.connect.selectedPlaybackDeviceId, "No destination may point at removed trust")
            assertEquals(NaviampConnectPlaybackDestinationUiStatus.Local, phone.state.value.shell.connect.playbackDestinationStatus)
            val connectsAfterForget = network.connectCount
            advanceTimeBy(30_000)
            runCurrent()
            assertEquals(connectsAfterForget, network.connectCount, "The phone must not reconnect to a device it no longer trusts")
        } finally { phone.close(); mac.close(); runCurrent() }
    }

    @Test
    fun anUnknownControllerIsToldItIsNotTrusted() = runTest {
        val network = ConnectTestNetwork()
        val tv = connectPeer("tv", "phone", network, extraTrustedPeers = listOf("other"))
        try {
            runCurrent()
            val actions = tv.actions.shell.connectActions!!
            actions.onForgetTrustedDevice(tv.state.value.shell.connect.trustedDevices.first { it.displayName == "phone" }.deviceId)
            runCurrent()
            val statusBefore = tv.state.value.shell.connect.statusMessage
            assertEquals(NaviampConnectStatusText.ForgotDevice, statusBefore?.text)
            assertEquals(NaviampConnectResumptionResult.Failed(NaviampConnectErrorCode.NotTrusted),
                network.resumeAs("phone", "tv", null).first)
            runCurrent()
            assertEquals(statusBefore, tv.state.value.shell.connect.statusMessage,
                "A forgotten controller's control resume is refused quietly")
            assertEquals(NaviampConnectResumptionResult.Failed(NaviampConnectErrorCode.NotTrusted),
                network.resumeAs("stranger", "tv", NaviampConnectResumePurpose.Presence).first)
            runCurrent()
            assertEquals(statusBefore, tv.state.value.shell.connect.statusMessage, "A presence query never reports a status")
            // The other trusted controller is unaffected.
            assertIs<NaviampConnectResumptionResult.Connected>(
                network.resumeAs("other", "tv", NaviampConnectResumePurpose.Presence).first)
        } finally { tv.close(); runCurrent() }
    }

    @Test
    fun aTrustedControllerWhoseSecretCannotBeReadIsNotToldItIsForgotten() = runTest {
        val network = ConnectTestNetwork()
        val tvSecrets = mutableMapOf<String, ByteArray>()
        val tv = connectPeer("tv", "phone", network, secrets = tvSecrets)
        try {
            runCurrent()
            // The trust is kept; only its secret is unreadable, as after a transient keystore failure.
            tvSecrets.remove("phone")
            val presence = network.resumeAs("phone", "tv", NaviampConnectResumePurpose.Presence).first
            runCurrent()
            assertIs<NaviampConnectResumptionResult.Failed>(presence)
            assertNotEquals(NaviampConnectErrorCode.NotTrusted, presence.code)
            val control = network.resumeAs("phone", "tv", null).first
            runCurrent()
            assertIs<NaviampConnectResumptionResult.Failed>(control)
            assertNotEquals(NaviampConnectErrorCode.NotTrusted, control.code)
            assertEquals(NaviampConnectStatusText.KnownDeviceCouldNotReconnect, tv.state.value.shell.connect.statusMessage?.text)
            assertEquals(1, tv.state.value.shell.connect.trustedDevices.size)
        } finally { tv.close(); runCurrent() }
    }

    @Test
    fun aTargetThatForgotThisDeviceStopsAutomaticRetries() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network)
        try {
            runCurrent()
            phone.actions.shell.connectActions!!.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertEquals("phone", tv.state.value.shell.connect.connectedControllerName)
            // The phone cannot be told, as when it is not on the network when the TV forgets it.
            network.hide("phone")
            val connectsBefore = network.connectCount
            tv.actions.shell.connectActions!!.onForgetTrustedDevice(tv.state.value.shell.connect.trustedDevices.single().deviceId)
            runCurrent()
            assertTrue(tv.state.value.shell.connect.trustedDevices.isEmpty())
            val tvStatus = tv.state.value.shell.connect.statusMessage

            advanceTimeBy(30_000)
            runCurrent()

            assertEquals(connectsBefore + 1, network.connectCount, "One automatic attempt, then no retries")
            val connect = phone.state.value.shell.connect
            assertEquals(NaviampConnectPeerPresenceUi.ConnectAgain, connect.trustedDevices.single().presence)
            assertEquals(NaviampConnectStatusMessage(NaviampConnectStatusText.PeerForgotThisDevice, listOf("tv")), connect.statusMessage)
            assertNotEquals(NaviampConnectPlaybackDestinationUiStatus.Reconnecting, connect.playbackDestinationStatus)
            assertNotEquals(NaviampConnectPlaybackDestinationUiStatus.Connecting, connect.playbackDestinationStatus)
            assertNull(connect.selectedPlaybackDeviceId, "Playback falls back to this device")
            assertNull(connect.selectedPlaybackDeviceName, "No playback device is named any more")
            assertEquals(NaviampConnectPlaybackDestinationUiStatus.Local, connect.playbackDestinationStatus)
            assertFalse(connect.trustedDevices.single().lastUsed, "A device that forgot this one is not the last output")
            assertEquals(tvStatus,tv.state.value.shell.connect.statusMessage, "The refused phone changes nothing on the TV")

            // The user may still try once, since the device may have been paired again.
            phone.actions.shell.connectActions!!.onTrustedDeviceSelected(connect.trustedDevices.single())
            runCurrent()
            advanceTimeBy(30_000)
            runCurrent()
            assertEquals(connectsBefore + 2, network.connectCount)
            assertEquals(NaviampConnectPeerPresenceUi.ConnectAgain, phone.state.value.shell.connect.trustedDevices.single().presence)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun forgettingADeviceMidReconnectCancelsTheReconnect() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network)
        try {
            runCurrent()
            // The TV stops answering, so the phone's reconnect waits in its handshake.
            network.silenced += "tv"
            val trusted = phone.state.value.shell.connect.trustedDevices.single()
            phone.actions.shell.connectActions!!.onTrustedDeviceSelected(trusted)
            runCurrent()
            assertEquals(NaviampConnectPlaybackDestinationUiStatus.Connecting, phone.state.value.shell.connect.playbackDestinationStatus)

            phone.actions.shell.connectActions!!.onForgetTrustedDevice(trusted.deviceId)
            runCurrent()
            assertEquals(NaviampConnectPlaybackDestinationUiStatus.Local, phone.state.value.shell.connect.playbackDestinationStatus,
                "The reconnect is cancelled at once")
            network.silenced -= "tv"
            advanceTimeBy(60_000)
            runCurrent()

            val connect = phone.state.value.shell.connect
            assertTrue(connect.trustedDevices.isEmpty(), "The forgotten device is not saved again")
            assertNull(connect.connectedTargetName, "Nothing took control")
            assertNull(connect.selectedPlaybackDeviceId)
            assertNull(tv.state.value.shell.connect.connectedControllerName)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun forgettingOnThePhoneRemovesItFromTheTv() = runTest {
        val network = ConnectTestNetwork()
        val phoneSecrets = mutableMapOf<String, ByteArray>()
        val tvSecrets = mutableMapOf<String, ByteArray>()
        val phone = connectPeer("phone", "tv", network, secrets = phoneSecrets)
        val tv = connectPeer("tv", "phone", network, secrets = tvSecrets)
        try {
            runCurrent()
            val actions = phone.actions.shell.connectActions!!
            actions.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertEquals("phone", tv.state.value.shell.connect.connectedControllerName)

            actions.onForgetTrustedDevice(phone.state.value.shell.connect.trustedDevices.single().deviceId)
            runCurrent()

            assertTrue(phone.state.value.shell.connect.trustedDevices.isEmpty())
            assertFalse("tv" in phoneSecrets)
            assertTrue(tv.state.value.shell.connect.trustedDevices.isEmpty(), "The TV forgets the phone too")
            assertFalse("phone" in tvSecrets)
            assertNull(tv.state.value.shell.connect.connectedControllerName)
            assertNull(phone.state.value.shell.connect.connectedTargetName)
            assertEquals(NaviampConnectStatusMessage(NaviampConnectStatusText.ForgotDevice, listOf("tv")),
                phone.state.value.shell.connect.statusMessage)
            assertEquals(NaviampConnectPlaybackDestinationUiStatus.Local, phone.state.value.shell.connect.playbackDestinationStatus)
            val connectsAfterForget = network.connectCount
            advanceTimeBy(30_000)
            runCurrent()
            assertEquals(connectsAfterForget, network.connectCount)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun forgettingAnUnreachableOrSilentPeerStillForgetsLocally() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network)
        try {
            runCurrent()
            val actions = phone.actions.shell.connectActions!!
            actions.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            actions.onStopControlling()
            runCurrent()
            // The TV takes the request but never answers.
            network.silenced += "tv"
            actions.onForgetTrustedDevice(phone.state.value.shell.connect.trustedDevices.single().deviceId)
            runCurrent()
            advanceTimeBy(3_100)
            runCurrent()
            assertTrue(phone.state.value.shell.connect.trustedDevices.isEmpty(), "Local forget waits at most 3 s")
            assertEquals(NaviampConnectStatusText.ForgotDevice, phone.state.value.shell.connect.statusMessage?.text)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun aDeviceBeingForgottenCannotBeUsedAndANewPairingSurvivesTheForget() = runTest {
        val network = ConnectTestNetwork()
        val phoneSecrets = mutableMapOf<String, ByteArray>()
        var phoneTrust: NaviampConnectTrustRepository? = null
        val phone = connectPeer("phone", "tv", network, secrets = phoneSecrets, configure = { services ->
            phoneTrust = services.trust
            services
        })
        val tv = connectPeer("tv", "phone", network)
        try {
            runCurrent()
            val actions = phone.actions.shell.connectActions!!
            val row = phone.state.value.shell.connect.trustedDevices.single()
            actions.onTrustedDeviceSelected(row)
            runCurrent()
            actions.onStopControlling()
            runCurrent()
            // The TV takes the forget but never answers, so the phone waits up to 3 s.
            network.silenced += "tv"
            actions.onForgetTrustedDevice(row.deviceId)
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()

            assertTrue(phone.state.value.shell.connect.trustedDevices.isEmpty(), "The row goes while it is forgotten")
            val connects = network.connectCount
            network.silenced -= "tv"
            actions.onTrustedDeviceSelected(row)
            actions.onPlaybackDeviceSelected(row.deviceId)
            runCurrent()
            assertEquals(connects, network.connectCount, "A device being forgotten is not reconnected")
            assertNull(phone.state.value.shell.connect.connectedTargetName)

            // The TV is paired again within the window, under a new trust record.
            val trusts = assertNotNull(phoneTrust)
            val repaired = trusts.load().single().copy(trustedDeviceId = "trusted-tv-again", pairedAtEpochMillis = 99L)
            trusts.upsert(repaired)
            phoneSecrets["tv"] = ByteArray(32) { 2 }
            advanceTimeBy(2_500)
            runCurrent()

            assertEquals(listOf("trusted-tv-again"), trusts.load().map { it.trustedDeviceId }, "The new pairing is kept")
            assertTrue("tv" in phoneSecrets, "The new pairing's credential is kept")
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun forgettingAPeerThatCannotBeReachedForgetsAtOnce() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network)
        try {
            runCurrent()
            val actions = phone.actions.shell.connectActions!!
            actions.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            actions.onStopControlling()
            runCurrent()
            network.closedPorts += 42424
            actions.onForgetTrustedDevice(phone.state.value.shell.connect.trustedDevices.single().deviceId)
            runCurrent()
            assertTrue(phone.state.value.shell.connect.trustedDevices.isEmpty())
            assertEquals(1, tv.state.value.shell.connect.trustedDevices.size, "The TV was never told")
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun forgettingAnOlderPeerSendsNothing() = runTest {
        val network = ConnectTestNetwork()
        network.withoutPresence += "tv"
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network)
        try {
            runCurrent()
            phone.actions.shell.connectActions!!.onConnectScreenVisibilityChanged(true)
            runCurrent()
            // The TV is discovered but does not say it answers forget, and no endpoint of it is known.
            val connects = network.connectCount
            phone.actions.shell.connectActions!!.onForgetTrustedDevice(phone.state.value.shell.connect.trustedDevices.single().deviceId)
            runCurrent()
            assertTrue(phone.state.value.shell.connect.trustedDevices.isEmpty())
            assertEquals(connects, network.connectCount)
            assertEquals(1, tv.state.value.shell.connect.trustedDevices.size)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun presenceStatusMapsPlaybackAndBoundsText() {
        val target = NaviampConnectDevice("tv", "tv", NaviampConnectDeviceRole.Target)
        fun snapshot(state: NaviampConnectPlaybackState, title: String = "Song") = NaviampConnectTargetSnapshot(
            revision = 0, target = target, capabilities = emptySet(),
            playback = NaviampConnectPlaybackSnapshot(state = state, currentOccurrenceId = "o"),
            queue = NaviampConnectQueueSnapshot(listOf(NaviampConnectQueueOccurrence("o", "m", title, "Singer")), 0),
        )
        assertEquals(NaviampConnectPresenceStatus(NaviampConnectPresencePlayback.Idle), naviampCoreConnectPresenceStatus(null))
        assertEquals(NaviampConnectPresenceStatus(NaviampConnectPresencePlayback.Paused, "Song", "Singer"),
            naviampCoreConnectPresenceStatus(snapshot(NaviampConnectPlaybackState.Paused)))
        assertEquals(NaviampConnectPresencePlayback.Playing,
            naviampCoreConnectPresenceStatus(snapshot(NaviampConnectPlaybackState.Buffering)).state)
        assertEquals(NaviampConnectPresenceStatus(NaviampConnectPresencePlayback.Idle),
            naviampCoreConnectPresenceStatus(snapshot(NaviampConnectPlaybackState.Idle)))
        assertEquals(200, naviampCoreConnectPresenceStatus(snapshot(NaviampConnectPlaybackState.Playing, "x".repeat(500))).title?.length)
    }

    private fun reversePeers(disconnectFirst: Boolean) = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "mac", network)
        val mac = connectPeer("mac", "phone", network)
        try {
            val track = app.naviamp.domain.Track(id = app.naviamp.domain.TrackId("local"), title = "Local track", artistName = "Artist", albumTitle = "Album",
                durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null)
            phone.updateLivePlayback { it.copy(currentTrack = track, queue = app.naviamp.domain.queue.PlaybackQueue(listOf(track), 0)) }
            runCurrent()
            phone.actions.shell.connectActions!!.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertEquals("mac", phone.state.value.shell.connect.connectedTargetName)
            assertEquals(NaviampConnectPlaybackDestinationUiStatus.Connected, phone.state.value.shell.connect.playbackDestinationStatus)
            if (disconnectFirst) {
                network.disconnect()
                runCurrent()
                assertEquals(NaviampConnectPlaybackDestinationUiStatus.Reconnecting, phone.state.value.shell.connect.playbackDestinationStatus)
            }

            mac.actions.shell.connectActions!!.onTrustedDeviceSelected(mac.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertEquals("mac", phone.state.value.shell.connect.connectedControllerName)
            assertEquals(NaviampConnectPlaybackDestinationUiStatus.Local, phone.state.value.shell.connect.playbackDestinationStatus)
            assertNull(phone.state.value.shell.connect.selectedPlaybackDeviceId)
            assertNull(phone.state.value.shell.connect.selectedPlaybackDeviceName)
            assertNull(phone.state.value.shell.connect.remoteNowPlaying)
            assertEquals("Local track", phone.state.value.shell.nowPlaying?.title)
            assertEquals("Local track", mac.state.value.shell.connect.remoteTrackTitle)
            advanceTimeBy(20_000)
            runCurrent()
            assertEquals("phone", mac.state.value.shell.connect.connectedTargetName)
            assertEquals("mac", phone.state.value.shell.connect.connectedControllerName)
            assertEquals(2, network.connectCount, "The previous outgoing destination must not reconnect over the incoming session")
            mac.actions.shell.connectActions!!.onStopControlling()
            runCurrent()
            advanceTimeBy(20_000)
            runCurrent()
            assertEquals(NaviampConnectPlaybackDestinationUiStatus.Local, phone.state.value.shell.connect.playbackDestinationStatus)
            assertEquals(2, network.connectCount)
            assertEquals(1, phone.state.value.shell.connect.trustedDevices.size)
        } finally { phone.close(); mac.close() }
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun TestScope.connectPeer(
    id: String, peerId: String, network: ConnectTestNetwork,
    source: NaviampCoreProviderSessionPort? = null,
    preTrusted: Boolean = true,
    playbackEffects: NaviampCorePlaybackEffectPort = FakeCorePlaybackEffects(),
    provider: app.naviamp.domain.provider.MediaProvider? = null,
    /** Several saved accounts with secrets and recorded settings; null reproduces a previous release. */
    accounts: ConnectTestAccounts? = null,
    /** Further peers this device already trusts, each with the shared test credential. */
    extraTrustedPeers: List<String> = emptyList(),
    /** This device's stored session credentials by peer device ID, for tests to inspect. */
    secrets: MutableMap<String, ByteArray> = mutableMapOf(),
    configure: (NaviampCoreConnectServices) -> NaviampCoreConnectServices = { it },
): NaviampCore {
    var storedTrust: String? = null
    val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
        override fun read() = storedTrust
        override fun write(value: String) { storedTrust = value }
    })
    (if (preTrusted) listOf(peerId) + extraTrustedPeers else extraTrustedPeers).forEach { trustedId ->
        trust.upsert(connectTestTrust(trustedId))
        secrets[trustedId] = ByteArray(32) { 1 }
    }
    val credentials = NaviampConnectSessionCredentialRepository(object : NaviampConnectSessionCredentialStorageEffect {
        override fun read(peerDeviceId: String) = secrets[peerDeviceId]?.copyOf()
        override fun write(peerDeviceId: String, value: ByteArray) { secrets[peerDeviceId] = value.copyOf() }
        override fun remove(peerDeviceId: String) { secrets.remove(peerDeviceId)?.fill(0) }
    })
    var opaqueId = 0
    val base = fakeCoreServices(provider = provider, playbackEffects = playbackEffects).let { services ->
        if (accounts == null) services
        else services.copy(settings = services.settings.copy(sync = accounts.settingsSync()))
    }
    val connection = accounts ?: source
    return NaviampCore.create(this, base.copy(connection = connection ?: base.connection,
        connect = configure(NaviampCoreConnectServices(
        fullAccountTransfer = accounts != null,
        networkDispatcher = StandardTestDispatcher(testScheduler),
        deviceCapabilities = NaviampCoreBidirectionalConnectCapabilities, displayName = id,
        identity = connectTestIdentity(id),
        identityVerifier = ConnectTestIdentityVerifier,
        trust = trust, credentials = credentials,
        transport = network.transport(id), discovery = network.discovery(), advertising = network.advertising(id),
        pake = object : NaviampConnectPakeFactory {
            override fun create(pairingSessionId: String, protocolVersion: Int, localRole: NaviampConnectPakeRole,
                localDeviceId: String, remoteDeviceId: String, pairingCode: CharArray): NaviampConnectPakeSession = error("Trust is pre-established")
        },
        cipher = ConnectTestCipher,
        newOpaqueId = { "$id-${++opaqueId}" }, newPairingCode = { "123456" }, nowEpochMillis = { testScheduler.currentTime },
    ))), initialState = NaviampCoreInitialState(connectionInventory = connection?.initialInventory() ?: NaviampCoreConnectionInventory()))
}

private fun connectTestTrust(peerId: String) = NaviampConnectTrustRecord("trusted-$peerId",
    NaviampConnectDevice(peerId, peerId, NaviampConnectDeviceRole.Target, deviceCapabilities = NaviampCoreBidirectionalConnectCapabilities),
    peerId, peerId, 1L)

private fun connectTestIdentity(id: String) = object : NaviampConnectDeviceIdentityEffect {
    override fun loadOrCreate() = NaviampConnectDeviceIdentity(id, id, id)
    override fun sign(payload: ByteArray) = payload.copyOf()
}

private object ConnectTestIdentityVerifier : NaviampConnectIdentityVerifier {
    override fun fingerprint(publicKeyBase64: String) = publicKeyBase64
    override fun verify(publicKeyBase64: String, payload: ByteArray, signature: ByteArray) = payload.contentEquals(signature)
}

/**
 * Readable test cipher: frames carry their derivation context, and opening a frame sealed under
 * another context fails, as real AEAD does when the peers bound different data.
 */
private object ConnectTestCipher : NaviampConnectAuthenticatedCipherFactory {
    override fun create(sessionSecret: NaviampConnectSessionSecret, role: NaviampConnectPakeRole,
        protocolVersion: Int, sessionId: String): NaviampConnectAuthenticatedCipher {
        sessionSecret.destroy()
        val context = "$sessionId|".encodeToByteArray()
        return object : NaviampConnectAuthenticatedCipher {
            override fun seal(sequence: Long, plaintext: ByteArray, authenticatedData: ByteArray) = context + plaintext
            override fun open(sequence: Long, ciphertext: ByteArray, authenticatedData: ByteArray): ByteArray {
                check(ciphertext.size >= context.size && ciphertext.copyOfRange(0, context.size).contentEquals(context)) {
                    "The frame was sealed under another context."
                }
                return ciphertext.copyOfRange(context.size, ciphertext.size)
            }
            override fun destroy() = Unit
        }
    }
}

/**
 * Resumes from [id] to [targetId] with [purpose] as a bare controller runtime, returning the result
 * and the first message the target sends on the resumed session.
 */
internal suspend fun ConnectTestNetwork.resumeAs(
    id: String,
    targetId: String,
    purpose: NaviampConnectResumePurpose?,
    /** Where to resume; defaults to what [targetId] advertises now. */
    advertisement: NaviampConnectAdvertisement = assertNotNull(advertisement(targetId), "$targetId is not advertising"),
): Pair<NaviampConnectResumptionResult, NaviampConnectMessage?> {
    val runtime = NaviampConnectControllerResumptionRuntime(
        localDevice = NaviampConnectDevice(id, id, NaviampConnectDeviceRole.Controller,
            deviceCapabilities = NaviampCoreBidirectionalConnectCapabilities),
        identityEffect = connectTestIdentity(id),
        identityVerifier = ConnectTestIdentityVerifier,
        transportFactory = transport(id),
        cipherFactory = ConnectTestCipher,
    )
    val result = runtime.reconnect(targetId, advertisement, connectTestTrust(targetId), ByteArray(32) { 1 },
        controllerNonce = "$id-nonce", purpose = purpose)
    val reply = (result as? NaviampConnectResumptionResult.Connected)?.session?.let { session ->
        runCatching { session.receive().message }.getOrNull().also { session.close() }
    }
    return result to reply
}

internal class ConnectTestNetwork {
    val advertisingStarts = mutableMapOf<String, Int>()
    val advertisingStops = mutableMapOf<String, Int>()
    private val listeners = mutableMapOf<String, Channel<NaviampConnectTransportConnection>>()
    private val advertisements = mutableMapOf<String, NaviampConnectRegistrationService>()
    private val discoveries = mutableSetOf<NaviampConnectDiscoveryListener>()
    private val connections = mutableListOf<NaviampConnectTransportConnection>()
    /** Peers whose replies are dropped, as if they stopped responding mid-connection. */
    val silenced = mutableSetOf<String>()
    var connectCount = 0
        private set
    /** Ports nothing listens on any more, as after the target app restarts on a new port. */
    val closedPorts = mutableSetOf<Int>()
    /** Ports each outgoing connection asked for, in order. */
    val connectedPorts = mutableListOf<Int>()
    /** Rewrites each frame a connecting peer sends, as an active attacker on the path could. */
    var rewriteOutgoing: ((ByteArray) -> ByteArray)? = null
    /** Discovery sessions currently running on any peer. */
    val discoveryListeners: Int get() = discoveries.size
    /** Peers whose discovered advertisement omits the presence capability, as a previous release's does. */
    val withoutPresence = mutableSetOf<String>()
    /** Times any peer asked its native discovery to refresh. */
    var discoveryRefreshes = 0
        private set

    private val hidden = mutableMapOf<String, NaviampConnectRegistrationService>()
    /**
     * Peers that discovery resolves only when [resolve] is called, as real mDNS resolves some time
     * after browsing starts. Opt-in; other peers resolve as soon as discovery starts.
     */
    val deferredResolution = mutableSetOf<String>()

    /// Addresses resolved before a peer's own, where nothing answers (stale DHCP leases).
    val deadAddressesFirst = mutableMapOf<String, List<String>>()

    /** Withdraws [id]'s advertisement while it keeps listening, as when DNS-SD stops seeing a device. */
    fun hide(id: String) {
        advertisements.remove(id)?.let { service ->
            hidden[id] = service
            discoveries.toList().forEach { it.onServiceLost(service.serviceName) }
        }
    }

    /** Restores an advertisement withdrawn by [hide], and every running discovery resolves it. */
    fun show(id: String) {
        val service = hidden.remove(id) ?: return
        advertisements[id] = service
        discoveries.toList().forEach { it.onServiceResolved(resolved(id, service)) }
    }

    /** Running discoveries now resolve [id], which no longer waits for this call. */
    fun resolve(id: String) {
        deferredResolution -= id
        advertisements[id]?.let { service -> discoveries.toList().forEach { it.onServiceResolved(resolved(id, service)) } }
    }

    fun disconnect() { connections.toList().forEach { it.close() }; connections.clear() }
    /** What [id] currently advertises, as discovery decodes it. */
    fun advertisement(id: String): NaviampConnectAdvertisement? = advertisements[id]?.let { service ->
        NaviampConnectDiscoveryMetadata.decode(service.textAttributes, service.port, Long.MAX_VALUE)
    }
    fun transport(id: String) = object : NaviampConnectTransportFactory {
        override suspend fun connect(host: String, port: Int): NaviampConnectTransportConnection {
            connectCount++
            connectedPorts += port
            if (port in closedPorts) throw IllegalStateException("Connection refused on port $port")
            if (host !in listeners) throw IllegalStateException("Nothing answers at $host")
            val outgoing = Channel<ByteArray>(Channel.UNLIMITED)
            val incoming = Channel<ByteArray>(Channel.UNLIMITED)
            fun endpoint(remote: String, reads: Channel<ByteArray>, writes: Channel<ByteArray>, silent: () -> Boolean = { false },
                rewrite: () -> ((ByteArray) -> ByteArray)? = { null }) = object : NaviampConnectTransportConnection {
                override val remoteAddress = remote
                override suspend fun send(frame: ByteArray) {
                    if (!silent()) writes.send(rewrite()?.invoke(frame.copyOf()) ?: frame.copyOf())
                }
                override suspend fun receive() = reads.receiveCatching().getOrNull()
                override fun close() { reads.close(); writes.close() }
            }
            val local = endpoint(host, incoming, outgoing, rewrite = { rewriteOutgoing })
            connections += local
            listeners.getValue(host).send(endpoint(id, outgoing, incoming, silent = { host in silenced }))
            return local
        }
        override fun listen(port: Int): NaviampConnectTransportListener {
            val incoming = Channel<NaviampConnectTransportConnection>(Channel.UNLIMITED)
            listeners[id] = incoming
            return object : NaviampConnectTransportListener {
                override val port = 42424
                override suspend fun accept() = incoming.receive()
                override fun close() { incoming.close() }
            }
        }
    }
    fun advertising(id: String) = object : NaviampConnectAdvertisingEffect {
        override fun start(service: NaviampConnectRegistrationService, listener: NaviampConnectAdvertisingListener): NaviampConnectAdvertisingStartResult {
            advertisingStarts[id] = (advertisingStarts[id] ?: 0) + 1
            advertisements[id] = service
            listener.onServiceRegistered(service.serviceName)
            if (id !in deferredResolution) discoveries.toList().forEach { it.onServiceResolved(resolved(id, service)) }
            return NaviampConnectAdvertisingStartResult.Started
        }
        override fun stop() {
            advertisingStops[id] = (advertisingStops[id] ?: 0) + 1
            advertisements.remove(id)?.let { service -> discoveries.toList().forEach { it.onServiceLost(service.serviceName) } }
        }
    }
    fun discovery() = object : NaviampConnectDiscoveryEffect {
        private var listener: NaviampConnectDiscoveryListener? = null
        override fun start(listener: NaviampConnectDiscoveryListener): NaviampConnectDiscoveryStartResult {
            this.listener = listener
            discoveries += listener
            advertisements.filterKeys { it !in deferredResolution }.forEach { (id, service) -> listener.onServiceResolved(resolved(id, service)) }
            return NaviampConnectDiscoveryStartResult.Started
        }
        override fun stop() { listener?.let { discoveries.remove(it) }; listener = null }
        override fun refresh() { discoveryRefreshes++ }
    }
    private fun resolved(id: String, service: NaviampConnectRegistrationService) = NaviampConnectResolvedService(
        serviceName = service.serviceName,
        addresses = deadAddressesFirst[id].orEmpty() + id, port = service.port,
        textAttributes = if (id !in withoutPresence) service.textAttributes else service.textAttributes.mapValues { (key, value) ->
            if (key != "caps") value else value.split(',').filter { it != "presence" }.joinToString(",")
        },
    )
}
