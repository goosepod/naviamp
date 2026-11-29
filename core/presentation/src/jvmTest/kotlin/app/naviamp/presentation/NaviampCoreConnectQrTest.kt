package app.naviamp.presentation

import app.naviamp.app.BouncyCastleNaviampConnectPakeFactory
import app.naviamp.app.JvmNaviampConnectAuthenticatedCipherFactory
import app.naviamp.domain.connect.naviampConnectLinkSecret
import app.naviamp.ui.NaviampConnectStatusText
import kotlinx.coroutines.test.*
import kotlin.test.*

/** Scanning a QR code between two shared Core peers over the real PAKE and cipher (#715). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NaviampCoreConnectQrTest {
    private var nextSecret = 0
    private val realCrypto: (NaviampCoreConnectServices) -> NaviampCoreConnectServices = { it.copy(
        pake = BouncyCastleNaviampConnectPakeFactory,
        cipher = JvmNaviampConnectAuthenticatedCipherFactory,
        newLinkSecret = { naviampConnectLinkSecret(ByteArray(16) { index -> (index + ++nextSecret).toByte() }) },
    ) }

    @Test
    fun scanningTheQrConnectsWithNoTypingAndOpensTheSheet() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", Tv, network, ConnectTestSource(configured = true), preTrusted = false, configure = realCrypto)
        val tv = connectPeer(Tv, "phone", network, preTrusted = false, configure = realCrypto)
        try {
            tv.actions.shell.connectActions!!.onStartPairingMode()
            runCurrent()
            val connect = tv.state.value.shell.connect
            val link = assertNotNull(connect.pairingLink, "The QR is shown together with the code")
            assertNotNull(connect.pairingCode)
            assertFalse(connect.pairingCode!! in link.substringAfter("&s="), "The QR carries its own secret, not the code")
            phone.actions.shell.connectActions!!.onConnectLinkScanned(link)
            runCurrent()
            assertEquals(Tv, phone.state.value.shell.connect.connectedTargetName)
            assertNotNull(phone.state.value.shell.connect.postConnect, "A scan continues into the post-connect sheet")
            assertNotEquals(link, tv.state.value.shell.connect.pairingLink, "A used QR is replaced at once")
        } finally { phone.close(); tv.close() }
    }

    @Test
    fun aUsedQrIsRefusedAsReplacedWhileTheCurrentCodeStillWorks() = runTest {
        val network = ConnectTestNetwork()
        val phoneA = connectPeer("phone-a", Tv, network, preTrusted = false, configure = realCrypto)
        val phoneB = connectPeer("phone-b", Tv, network, preTrusted = false, configure = realCrypto)
        val tv = connectPeer(Tv, "phone-a", network, preTrusted = false, configure = realCrypto)
        try {
            tv.actions.shell.connectActions!!.onStartPairingMode()
            runCurrent()
            val used = assertNotNull(tv.state.value.shell.connect.pairingLink)
            phoneA.actions.shell.connectActions!!.onConnectLinkScanned(used)
            runCurrent()
            assertEquals(Tv, phoneA.state.value.shell.connect.connectedTargetName)
            val phoneBActions = phoneB.actions.shell.connectActions!!
            phoneBActions.onConnectScreenVisibilityChanged(true)
            runCurrent()
            phoneBActions.onConnectLinkScanned(used)
            runCurrent()
            assertNull(phoneB.state.value.shell.connect.connectedTargetName)
            assertEquals(NaviampConnectStatusText.QrNoLongerShown, phoneB.state.value.shell.connect.statusMessage?.text)
            phoneBActions.onPairingCodeChanged(assertNotNull(tv.state.value.shell.connect.pairingCode))
            runCurrent()
            assertEquals(Tv, phoneB.state.value.shell.connect.connectedTargetName, "The code on screen still works")
        } finally { phoneA.close(); phoneB.close(); tv.close() }
    }

    @Test
    fun anAlteredQrIsNotVerifiedAndTheCodeStillWorks() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", Tv, network, preTrusted = false, configure = realCrypto)
        val tv = connectPeer(Tv, "phone", network, preTrusted = false, configure = realCrypto)
        try {
            val actions = phone.actions.shell.connectActions!!
            tv.actions.shell.connectActions!!.onStartPairingMode()
            actions.onConnectScreenVisibilityChanged(true)
            runCurrent()
            val link = assertNotNull(tv.state.value.shell.connect.pairingLink)
            val altered = link.substringBefore("&s=") + "&s=" + naviampConnectLinkSecret(ByteArray(16) { 42 })
            actions.onConnectLinkScanned(altered)
            runCurrent()
            assertNull(phone.state.value.shell.connect.connectedTargetName)
            assertEquals(NaviampConnectStatusText.QrNotVerified, phone.state.value.shell.connect.statusMessage?.text)
            actions.onPairingCodeChanged(assertNotNull(tv.state.value.shell.connect.pairingCode))
            runCurrent()
            assertEquals(Tv, phone.state.value.shell.connect.connectedTargetName)
        } finally { phone.close(); tv.close() }
    }

    @Test
    fun textThatIsNotAConnectLinkIsRefusedClearly() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", Tv, network, preTrusted = false, configure = realCrypto)
        try {
            phone.actions.shell.connectActions!!.onConnectLinkScanned("https://example.com/menu")
            runCurrent()
            assertEquals(NaviampConnectStatusText.QrNotRecognized, phone.state.value.shell.connect.statusMessage?.text)
            phone.actions.shell.connectActions!!.onConnectLinkScanned("naviamp://connect?v=9#n=TV")
            runCurrent()
            assertEquals(NaviampConnectStatusText.QrNeedsNewerVersion, phone.state.value.shell.connect.statusMessage?.text)
        } finally { phone.close() }
    }

    @Test
    fun aLinkFromOutsideTheAppReportsItsOutcomeAppWide() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", Tv, network, preTrusted = false, configure = realCrypto)
        val tv = connectPeer(Tv, "phone", network, preTrusted = false, configure = realCrypto)
        try {
            // An in-app scan reports on the Connect screen only.
            phone.actions.shell.connectActions!!.onConnectLinkScanned("not a link")
            runCurrent()
            assertNull(phone.state.value.shell.connect.linkStatus)
            // The system camera opens the app wherever it is, so the result must be visible there.
            phone.openConnectLink("not a link")
            runCurrent()
            assertEquals(NaviampConnectStatusText.QrNotRecognized, phone.state.value.shell.connect.linkStatus?.text)
            phone.actions.shell.connectActions!!.onDismissLinkStatus()
            runCurrent()
            assertNull(phone.state.value.shell.connect.linkStatus)
            tv.actions.shell.connectActions!!.onStartPairingMode()
            runCurrent()
            phone.openConnectLink(assertNotNull(tv.state.value.shell.connect.pairingLink))
            runCurrent()
            assertEquals(Tv, phone.state.value.shell.connect.linkConfirmationDeviceName)
            phone.actions.shell.connectActions!!.onConfirmConnectLink()
            runCurrent()
            assertEquals(Tv, phone.state.value.shell.connect.connectedTargetName)
            assertNull(phone.state.value.shell.connect.linkStatus, "Success continues in the post-connect sheet")
            assertNotNull(phone.state.value.shell.connect.postConnect)
        } finally { phone.close(); tv.close() }
    }

    @Test
    fun aLinkFromAnotherAppConnectsNothingUntilTheUserConfirms() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", Tv, network, preTrusted = false, configure = realCrypto)
        val tv = connectPeer(Tv, "phone", network, preTrusted = false, configure = realCrypto)
        try {
            tv.actions.shell.connectActions!!.onStartPairingMode()
            runCurrent()
            val link = assertNotNull(tv.state.value.shell.connect.pairingLink)
            phone.openConnectLink(link)
            runCurrent()
            assertEquals(Tv, phone.state.value.shell.connect.linkConfirmationDeviceName)
            assertNull(phone.state.value.shell.connect.linkStatus, "The confirmation replaces any status")
            assertEquals(0, network.connectCount, "Nothing is contacted before the user agrees")
            phone.actions.shell.connectActions!!.onDismissLinkStatus()
            runCurrent()
            assertNull(phone.state.value.shell.connect.linkConfirmationDeviceName)
            assertEquals(0, network.connectCount)
            assertTrue(phone.state.value.shell.connect.trustedDevices.isEmpty(), "Cancelling trusts no one")
            assertTrue(tv.state.value.shell.connect.trustedDevices.isEmpty())
            assertEquals(link, tv.state.value.shell.connect.pairingLink, "The TV's offer is untouched")
        } finally { phone.close(); tv.close() }
    }

    @Test
    fun theAddressThatPairedIsTheOneSavedForReconnect() = runTest {
        val network = ConnectTestNetwork()
        val tvFingerprint = "b2".repeat(32)
        var phoneTrust: app.naviamp.app.NaviampConnectTrustRepository? = null
        val phone = connectPeer("phone", "tv", network, preTrusted = false,
            configure = { phoneTrust = it.trust; realCrypto(it).copy(discovery = null) })
        val tv = connectPeer("tv", "phone", network, preTrusted = false, configure = {
            realCrypto(it).copy(identity = object : app.naviamp.app.NaviampConnectDeviceIdentityEffect {
                override fun loadOrCreate() = app.naviamp.app.NaviampConnectDeviceIdentity("tv", tvFingerprint, tvFingerprint)
                override fun sign(payload: ByteArray) = payload.copyOf()
            })
        })
        try {
            tv.actions.shell.connectActions!!.onStartPairingMode()
            runCurrent()
            // Without discovery the QR's hosts are all there is; the first one does not answer.
            val link = assertNotNull(tv.state.value.shell.connect.pairingLink)
            val parsed = (app.naviamp.domain.connect.parseNaviampConnectLink(link) as
                app.naviamp.domain.connect.NaviampConnectLinkParse.Offer).offer
            val twoHosts = app.naviamp.domain.connect.NaviampConnectLinkOffer(parsed.displayName,
                listOf("unreachable.example", "tv"), parsed.port, parsed.identityFingerprint, parsed.offerId, parsed.secret)
            phone.actions.shell.connectActions!!.onConnectLinkScanned(twoHosts.toUri())
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            assertEquals(listOf("tv"), assertNotNull(phoneTrust).load().single().lastKnownEndpoint?.addresses,
                "Reconnect starts from the address that worked")
        } finally { phone.close(); tv.close() }
    }

    @Test
    fun aStaleDiscoveredPortIsNotSavedForReconnect() = runTest {
        val network = ConnectTestNetwork()
        val tvFingerprint = "b2".repeat(32)
        val stalePort = 1_111
        // The phone's discovery still holds the TV at the same address but its previous listener port.
        var discoveryAvailable = true
        val staleDiscovery = object : app.naviamp.app.NaviampConnectDiscoveryEffect {
            private val live = network.discovery()
            override fun start(listener: app.naviamp.app.NaviampConnectDiscoveryListener): app.naviamp.app.NaviampConnectDiscoveryStartResult {
                if (!discoveryAvailable) return app.naviamp.app.NaviampConnectDiscoveryStartResult.Unavailable("Off")
                return live.start(object : app.naviamp.app.NaviampConnectDiscoveryListener by listener {
                    override fun onServiceResolved(service: app.naviamp.app.NaviampConnectResolvedService) =
                        listener.onServiceResolved(service.copy(port = stalePort))
                })
            }
            override fun stop() = live.stop()
        }
        var phoneTrust: app.naviamp.app.NaviampConnectTrustRepository? = null
        var phoneCredentials: app.naviamp.app.NaviampConnectSessionCredentialRepository? = null
        val tv = connectPeer("tv", "phone", network, preTrusted = false, configure = {
            realCrypto(it).copy(identity = object : app.naviamp.app.NaviampConnectDeviceIdentityEffect {
                override fun loadOrCreate() = app.naviamp.app.NaviampConnectDeviceIdentity("tv", tvFingerprint, tvFingerprint)
                override fun sign(payload: ByteArray) = payload.copyOf()
            })
        })
        val phone = connectPeer("phone", "tv", network, preTrusted = false, configure = {
            phoneTrust = it.trust; phoneCredentials = it.credentials
            realCrypto(it).copy(discovery = staleDiscovery)
        })
        var reconnecting: app.naviamp.presentation.NaviampCore? = null
        try {
            phone.actions.shell.connectActions!!.onConnectScreenVisibilityChanged(true)
            tv.actions.shell.connectActions!!.onStartPairingMode()
            runCurrent()
            assertTrue(phone.state.value.shell.connect.discoveredTargets.any { it.displayName == "tv" })
            network.closedPorts += stalePort
            phone.actions.shell.connectActions!!.onConnectLinkScanned(assertNotNull(tv.state.value.shell.connect.pairingLink))
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            val saved = assertNotNull(assertNotNull(phoneTrust).load().single().lastKnownEndpoint)
            assertEquals(listOf("tv"), saved.addresses)
            assertNotEquals(stalePort, saved.advertisement.port, "The port that paired is saved, not the discovered one")

            // Later, with discovery unavailable, the phone reconnects from what it saved.
            phone.close()
            network.disconnect()
            runCurrent()
            discoveryAvailable = false
            network.connectedPorts.clear()
            reconnecting = connectPeer("phone", "tv", network, preTrusted = false, configure = {
                realCrypto(it).copy(discovery = staleDiscovery, trust = phoneTrust!!, credentials = phoneCredentials!!)
            })
            reconnecting.actions.shell.connectActions!!.onTrustedDeviceSelected(
                reconnecting.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertEquals(listOf(saved.advertisement.port), network.connectedPorts.distinct())
            assertEquals(NaviampConnectStatusText.ReconnectedToDevice, reconnecting.state.value.shell.connect.statusMessage?.text,
                "Reconnect reaches the TV on the port that paired")
        } finally { reconnecting?.close(); phone.close(); tv.close() }
    }

    @Test
    fun discoveryStartedForALinkIsReleasedWhenTheAttemptEnds() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", Tv, network, preTrusted = false, configure = realCrypto)
        try {
            // No hosts in the link and nothing on the network: the brief search ends with no device.
            val nobody = app.naviamp.domain.connect.NaviampConnectLinkOffer("Den", emptyList(), 4_000, "c3".repeat(32),
                "offer-1", naviampConnectLinkSecret(ByteArray(16) { 3 })).toUri()
            phone.openConnectLink(nobody)
            runCurrent()
            phone.actions.shell.connectActions!!.onConfirmConnectLink()
            runCurrent()
            assertTrue(network.discoveryListeners > 0, "The link looks for the device it names")
            advanceTimeBy(60_000)
            runCurrent()
            assertEquals(NaviampConnectStatusText.QrDeviceNotFound, phone.state.value.shell.connect.linkStatus?.text)
            assertEquals(0, network.discoveryListeners, "The search stops with the attempt")
        } finally { phone.close() }
    }

    @Test
    fun anOutsideLinkKeepsItsDialogWhenTheSessionNeverStarts() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", Tv, network, preTrusted = false,
            configure = { realCrypto(it).copy(pairingHandshakeTimeoutMillis = 1_000L) })
        // Authentication completes (the TV saves its trust), then the TV stops answering before Welcome.
        val tv = connectPeer(Tv, "phone", network, preTrusted = false, configure = { realCrypto(it).copy(
            trust = app.naviamp.app.NaviampConnectTrustRepository(app.naviamp.app.NaviampConnectTrustStorageEffect {
                network.silenced += Tv
            }),
        ) })
        try {
            tv.actions.shell.connectActions!!.onStartPairingMode()
            runCurrent()
            phone.openConnectLink(assertNotNull(tv.state.value.shell.connect.pairingLink))
            runCurrent()
            phone.actions.shell.connectActions!!.onConfirmConnectLink()
            runCurrent()
            advanceTimeBy(1_001L)
            runCurrent()
            val connect = phone.state.value.shell.connect
            assertNull(connect.postConnect)
            assertEquals(NaviampConnectStatusText.ThePairedDeviceDidNotStartACompatibleControlSession, connect.linkStatus?.text,
                "The person who came from the camera sees why nothing happened")
        } finally { phone.close(); tv.close() }
    }

    @Test
    fun aDeviceWithoutALinkSecretShowsOnlyTheCode() = runTest {
        val network = ConnectTestNetwork()
        val tv = connectPeer(Tv, "phone", network, preTrusted = false,
            configure = { realCrypto(it).copy(newLinkSecret = null) })
        try {
            tv.actions.shell.connectActions!!.onStartPairingMode()
            runCurrent()
            assertNotNull(tv.state.value.shell.connect.pairingCode)
            assertNull(tv.state.value.shell.connect.pairingLink)
        } finally { tv.close() }
    }

    private companion object {
        /** The fixture's identity fingerprint is the device ID, so the TV's ID is a 64-hex fingerprint. */
        val Tv = "a1".repeat(32)
    }
}
