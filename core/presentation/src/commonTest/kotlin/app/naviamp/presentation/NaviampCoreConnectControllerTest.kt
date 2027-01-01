package app.naviamp.presentation

import app.naviamp.app.NaviampConnectAdvertisingEffect
import app.naviamp.app.NaviampConnectAdvertisingListener
import app.naviamp.app.NaviampConnectAdvertisingStartResult
import app.naviamp.app.NaviampConnectAuthenticatedCipher
import app.naviamp.app.NaviampConnectAuthenticatedCipherFactory
import app.naviamp.app.NaviampConnectDeviceIdentity
import app.naviamp.app.NaviampConnectDeviceIdentityEffect
import app.naviamp.app.NaviampConnectDiscoveryEffect
import app.naviamp.app.NaviampConnectDiscoveryListener
import app.naviamp.app.NaviampConnectDiscoveryStartResult
import app.naviamp.app.NaviampConnectDiscoveredTarget
import app.naviamp.app.NaviampConnectIdentityVerifier
import app.naviamp.app.NaviampConnectPakeFactory
import app.naviamp.app.NaviampConnectPakeRole
import app.naviamp.app.NaviampConnectPakeSession
import app.naviamp.app.NaviampConnectRegistrationService
import app.naviamp.app.NaviampConnectResolvedService
import app.naviamp.app.NaviampConnectControllerConnectionStatus
import app.naviamp.app.NaviampConnectControllerSession
import app.naviamp.app.NaviampConnectRequestIdFactory
import app.naviamp.app.NaviampConnectSessionTransport
import app.naviamp.app.NaviampConnectSessionSecret
import app.naviamp.app.NaviampConnectTransportConnection
import app.naviamp.app.NaviampConnectTransportFactory
import app.naviamp.app.NaviampConnectTransportListener
import app.naviamp.app.NaviampConnectTrustRepository
import app.naviamp.app.NaviampConnectTrustStorageEffect
import app.naviamp.ui.NaviampConnectPairingUiPhase
import app.naviamp.ui.NaviampConnectUiRole
import app.naviamp.domain.connect.NaviampConnectAdvertisement
import app.naviamp.domain.connect.NaviampConnectDevice
import app.naviamp.domain.connect.NaviampConnectDeviceCapability
import app.naviamp.domain.connect.NaviampConnectDeviceRole
import app.naviamp.domain.connect.NaviampConnectDiscoveryMetadata
import app.naviamp.domain.connect.NaviampConnectProtocolRange
import app.naviamp.domain.connect.NaviampConnectPlaybackSnapshot
import app.naviamp.domain.connect.NaviampConnectPlaybackState
import app.naviamp.domain.connect.NaviampConnectTargetSnapshot
import app.naviamp.domain.connect.NaviampConnectTrustRecord
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NaviampCoreConnectControllerTest {
    @Test
    fun manualTrustedReconnectUsesChangedAddressWithoutDiscoveryOrAutomaticRetry() = runTest {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        val target = NaviampConnectDevice("tv", "Living Room TV", NaviampConnectDeviceRole.Target)
        trust.upsert(NaviampConnectTrustRecord("trusted-tv", target, "fingerprint", "public-key", 1L))
        val credentials = app.naviamp.app.NaviampConnectSessionCredentialRepository(
            object : app.naviamp.app.NaviampConnectSessionCredentialStorageEffect {
                override fun read(peerDeviceId: String) = byteArrayOf(1, 2, 3)
                override fun write(peerDeviceId: String, value: ByteArray) = Unit
                override fun remove(peerDeviceId: String) = Unit
                override fun contains(peerDeviceId: String) = true
            },
        )
        val discovery = RecordingDiscoveryEffect()
        val attemptedAddresses = mutableListOf<Pair<String, Int>>()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(this, store, NaviampCoreConnectServices(
            networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback),
            displayName = "Pixel", identity = FakeIdentity, identityVerifier = FakeIdentityVerifier,
            transport = object : NaviampConnectTransportFactory {
                override suspend fun connect(host: String, port: Int): NaviampConnectTransportConnection {
                    attemptedAddresses += host to port
                    error("unreachable")
                }
                override fun listen(port: Int): NaviampConnectTransportListener = error("unused")
            },
            pake = UnusedPakeFactory, cipher = UnusedCipherFactory,
            trust = trust, credentials = credentials, discovery = discovery,
            newOpaqueId = { "opaque" }, newPairingCode = { "123456" },
            nowEpochMillis = { testScheduler.currentTime }, pairingHandshakeTimeoutMillis = 100L,
        ))
        val device = store.state.value.shell.connect.trustedDevices.single()
        controller.actions.onManualTrustedEndpointSelected(device, "missing-port")
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.ManualEndpointInvalid,
            store.state.value.shell.connect.statusMessage?.text)
        controller.actions.onManualTrustedEndpointSelected(device, "100.101.102.103:45678")
        runCurrent()
        assertEquals(listOf("100.101.102.103" to 45678), attemptedAddresses)
        assertEquals(0, discovery.startCount)
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.ManualEndpointUnreachable,
            store.state.value.shell.connect.statusMessage?.text)
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, attemptedAddresses.size)
        controller.close()
    }

    @Test
    fun manualAddressCanOpenCodePairingWithoutDiscovery() = runTest {
        val store = NaviampCoreStateStore()
        var attemptedAddress: Pair<String, Int>? = null
        val controller = NaviampCoreConnectController(this, store, NaviampCoreConnectServices(
            networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback),
            displayName = "Controller",
            identity = FakeIdentity, identityVerifier = FakeIdentityVerifier,
            transport = object : NaviampConnectTransportFactory {
                override suspend fun connect(host: String, port: Int): NaviampConnectTransportConnection {
                    attemptedAddress = host to port
                    error("unreachable")
                }
                override fun listen(port: Int): NaviampConnectTransportListener = error("unused")
            },
            pake = UnusedPakeFactory, cipher = UnusedCipherFactory,
            trust = NaviampConnectTrustRepository(NaviampConnectTrustStorageEffect {}),
            newOpaqueId = { "opaque" }, newPairingCode = { "123456" },
            nowEpochMillis = { testScheduler.currentTime },
        ))
        controller.actions.onManualEndpointSelected("missing-port")
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.ManualEndpointInvalid,
            store.state.value.shell.connect.statusMessage?.text)
        controller.actions.onManualEndpointSelected("100.101.102.103:45678")
        assertTrue(store.state.value.shell.connect.manualEndpointAwaitingCode)
        assertEquals(NaviampConnectPairingUiPhase.AwaitingCode, store.state.value.shell.connect.pairingPhase)
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.ManualEndpointEnterCode,
            store.state.value.shell.connect.statusMessage?.text)
        controller.actions.onManualEndpointSelected("bad-address")
        assertFalse(store.state.value.shell.connect.manualEndpointAwaitingCode)
        controller.actions.onManualEndpointSelected("100.101.102.103:45678")
        controller.actions.onPairingCodeChanged("123456")
        controller.actions.onSubmitPairingCode()
        runCurrent()
        assertEquals("100.101.102.103" to 45678, attemptedAddress)
        assertEquals(NaviampConnectPairingUiPhase.Failed, store.state.value.shell.connect.pairingPhase)
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.ManualEndpointUnreachable,
            store.state.value.shell.connect.statusMessage?.text)
        controller.close()
    }

    @Test
    fun advertisingPermissionRecoveryClosesFailedListenerAndCreatesFreshPairingOffer() = runTest {
        var denied = true
        var opens = 0
        val listeners = mutableListOf<WaitingListener>()
        val store = NaviampCoreStateStore()
        var nextId = 0
        val controller = NaviampCoreConnectController(this, store, NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            deviceCapabilities = NaviampCorePlaybackTargetConnectCapabilities, displayName = "TV",
            identity = FakeIdentity, identityVerifier = FakeIdentityVerifier,
            transport = object : NaviampConnectTransportFactory {
                override suspend fun connect(host: String, port: Int) = error("unused")
                override fun listen(port: Int) = WaitingListener(42424).also { listeners += it }
            },
            pake = UnusedPakeFactory, cipher = UnusedCipherFactory,
            trust = NaviampConnectTrustRepository(NaviampConnectTrustStorageEffect {}),
            advertising = object : NaviampConnectAdvertisingEffect {
                override fun start(service: NaviampConnectRegistrationService, listener: NaviampConnectAdvertisingListener)
                    : NaviampConnectAdvertisingStartResult {
                    if (denied) return NaviampConnectAdvertisingStartResult.PermissionDenied
                    listener.onServiceRegistered(service.serviceName)
                    return NaviampConnectAdvertisingStartResult.Started
                }
                override fun stop() = Unit
            },
            permissionSettings = app.naviamp.app.NaviampConnectPermissionSettingsEffect { opens++; true },
            newOpaqueId = { "id-${++nextId}" }, newPairingCode = { "123456" },
            nowEpochMillis = { testScheduler.currentTime },
        ))
        controller.actions.onStartPairingMode()
        runCurrent()
        assertEquals(app.naviamp.ui.NaviampConnectRecoveryProblem.LocalNetworkPermission, store.state.value.shell.connect.recovery?.problem)
        assertTrue(listeners.single().closed)
        assertNull(store.state.value.shell.connect.pairingCode)
        controller.actions.onOpenPermissionSettings()
        assertEquals(1, opens)
        assertNotNull(store.state.value.shell.connect.recovery) // Opening settings does not grant permission.
        denied = false
        controller.actions.onRetryConnection()
        runCurrent()
        assertNull(store.state.value.shell.connect.recovery)
        assertEquals(NaviampConnectPairingUiPhase.Advertising, store.state.value.shell.connect.pairingPhase)
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.ReadyEnterThisCode,
            store.state.value.shell.connect.statusMessage?.text)
        assertEquals(2, listeners.size)
        assertEquals(42424, store.state.value.shell.connect.listeningPort)
        controller.close()
    }

    private fun secureStorageFixture(
        scope: CoroutineScope,
        store: NaviampCoreStateStore,
        identity: NaviampConnectDeviceIdentityEffect,
        identityDispatcher: kotlinx.coroutines.CoroutineDispatcher,
        listeners: MutableList<WaitingListener>,
        now: () -> Long,
    ) = NaviampCoreConnectController(scope, store, NaviampCoreConnectServices(
        networkDispatcher = identityDispatcher,
        deviceCapabilities = NaviampCorePlaybackTargetConnectCapabilities, displayName = "TV",
        identity = identity, identityVerifier = FakeIdentityVerifier,
        transport = object : NaviampConnectTransportFactory {
            override suspend fun connect(host: String, port: Int) = error("unused")
            override fun listen(port: Int) = WaitingListener(42424).also { listeners += it }
        },
        pake = UnusedPakeFactory, cipher = UnusedCipherFactory,
        trust = NaviampConnectTrustRepository(NaviampConnectTrustStorageEffect {}),
        advertising = object : NaviampConnectAdvertisingEffect {
            override fun start(service: NaviampConnectRegistrationService, listener: NaviampConnectAdvertisingListener)
                : NaviampConnectAdvertisingStartResult {
                listener.onServiceRegistered(service.serviceName)
                return NaviampConnectAdvertisingStartResult.Started
            }
            override fun stop() = Unit
        },
        newOpaqueId = { "opaque" }, newPairingCode = { "123456" },
        nowEpochMillis = now,
    ))

    @Test
    fun constructionDoesNotWaitForASlowSecureStoreAndPairingStartsOnceTheIdentityLoads() = runTest {
        var loads = 0
        val identity = object : NaviampConnectDeviceIdentityEffect {
            override fun loadOrCreate(): NaviampConnectDeviceIdentity { loads++; return FakeIdentity.loadOrCreate() }
            override fun sign(payload: ByteArray) = byteArrayOf(1)
        }
        val store = NaviampCoreStateStore()
        val listeners = mutableListOf<WaitingListener>()
        // The secure store runs on its own dispatcher; nothing on the caller's thread may wait for it.
        val secureStore = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val controller = secureStorageFixture(this, store, identity, secureStore, listeners) { testScheduler.currentTime }
        assertEquals(0, loads, "constructing Connect must not touch the secure store on the caller's thread")
        controller.actions.onStartPairingMode()
        assertTrue(listeners.isEmpty(), "pairing waits for the identity instead of blocking")
        assertNull(store.state.value.shell.connect.recovery)
        runCurrent()
        assertEquals(1, loads)
        assertEquals(1, listeners.size)
        assertEquals(NaviampConnectPairingUiPhase.Advertising, store.state.value.shell.connect.pairingPhase)
        controller.close()
    }

    @Test
    fun unavailableSecureStoreIsARetryableRecoveryProblemInsteadOfACrash() = runTest {
        var locked = true
        var loads = 0
        val identity = object : NaviampConnectDeviceIdentityEffect {
            override fun loadOrCreate(): NaviampConnectDeviceIdentity {
                loads++
                if (locked) throw IllegalStateException("Secure credential service failed with exit code 1")
                return FakeIdentity.loadOrCreate()
            }
            override fun sign(payload: ByteArray) = byteArrayOf(1)
        }
        val store = NaviampCoreStateStore()
        val listeners = mutableListOf<WaitingListener>()
        val controller = secureStorageFixture(this, store, identity, kotlinx.coroutines.Dispatchers.Unconfined, listeners) {
            testScheduler.currentTime
        }
        runCurrent()
        assertEquals(app.naviamp.ui.NaviampConnectRecoveryProblem.SecureStorageUnavailable,
            store.state.value.shell.connect.recovery?.problem)
        controller.actions.onStartPairingMode()
        runCurrent()
        assertTrue(listeners.isEmpty(), "pairing must not start without a device identity")
        locked = false
        controller.actions.onRetryConnection()
        runCurrent()
        assertEquals(2, loads)
        assertNull(store.state.value.shell.connect.recovery)
        controller.actions.onStartPairingMode()
        runCurrent()
        assertEquals(1, listeners.size)
        assertEquals(NaviampConnectPairingUiPhase.Advertising, store.state.value.shell.connect.pairingPhase)
        controller.close()
    }

    @Test
    fun discoveryPermissionRetryPreservesRemoteSessionAndReportsSettingsLaunchFailure() = runTest {
        val discovery = RecordingDiscoveryEffect()
        val (controller, store, _) = remoteFixture(discovery,
            app.naviamp.app.NaviampConnectPermissionSettingsEffect { false }) { }
        discovery.listener.onPermissionDenied()
        runCurrent()
        val selected = store.state.value.shell.connect.selectedPlaybackDeviceId
        controller.actions.onOpenPermissionSettings()
        assertEquals(true, store.state.value.shell.connect.recovery?.settingsOpenFailed)
        val starts = discovery.startCount
        controller.actions.onRetryConnection()
        runCurrent()
        assertEquals(starts + 1, discovery.startCount)
        assertNull(store.state.value.shell.connect.recovery)
        assertEquals(selected, store.state.value.shell.connect.selectedPlaybackDeviceId)
        assertEquals("TV", store.state.value.shell.connect.connectedTargetName)
        controller.close()
    }

    @Test
    fun unavailableDiscoveryHasRetryWithoutPermissionSettings() = runTest {
        val discovery = RecordingDiscoveryEffect()
        val (controller, store, _) = remoteFixture(discovery) { }
        controller.actions.onConnectScreenVisibilityChanged(true)
        discovery.listener.onDiscoveryFailed("native detail")
        runCurrent()
        assertEquals(app.naviamp.ui.NaviampConnectRecoveryProblem.DiscoveryUnavailable, store.state.value.shell.connect.recovery?.problem)
        assertEquals(false, store.state.value.shell.connect.recovery?.canOpenSettings)
        controller.actions.onRetryConnection()
        runCurrent()
        assertNull(store.state.value.shell.connect.recovery)
        controller.close()
    }

    @Test
    fun reconnectResumesAuthorityForActiveTargetButLeavesIdleTargetArmed() {
        val target = NaviampConnectDevice("tv", "Living Room TV", NaviampConnectDeviceRole.Target)

        assertFalse(
            NaviampConnectTargetSnapshot(
                revision = 0,
                target = target,
                capabilities = emptySet(),
                playback = NaviampConnectPlaybackSnapshot(state = NaviampConnectPlaybackState.Idle),
            ).shouldResumeNaviampConnectPlaybackAuthority(),
        )
        assertTrue(
            NaviampConnectTargetSnapshot(
                revision = 0,
                target = target,
                capabilities = emptySet(),
                playback = NaviampConnectPlaybackSnapshot(state = NaviampConnectPlaybackState.Playing),
            ).shouldResumeNaviampConnectPlaybackAuthority(),
        )
        assertTrue(
            NaviampConnectTargetSnapshot(
                revision = 0,
                target = target,
                capabilities = emptySet(),
                playback = NaviampConnectPlaybackSnapshot(state = NaviampConnectPlaybackState.Paused),
            ).shouldResumeNaviampConnectPlaybackAuthority(),
        )
    }

    @Test
    fun armedRemoteUsesTheLocalQueueUntilFirstPlayRegardlessOfTheTargetsOldQueue() {
        assertEquals(
            NaviampCoreConnectPlaybackRoute.Local,
            naviampCoreConnectPlaybackRoute(
                remoteAuthorityActive = false,
                hasLocalCurrent = true,
                action = app.naviamp.ui.NowPlayingPlaybackAction.Pause,
            ),
        )
        assertEquals(
            NaviampCoreConnectPlaybackRoute.InitialHandoff,
            naviampCoreConnectPlaybackRoute(
                remoteAuthorityActive = false,
                hasLocalCurrent = true,
                action = app.naviamp.ui.NowPlayingPlaybackAction.PlayCurrent,
            ),
        )
        assertEquals(
            NaviampCoreConnectPlaybackRoute.InitialHandoff,
            naviampCoreConnectPlaybackRoute(
                remoteAuthorityActive = false,
                hasLocalCurrent = true,
                action = app.naviamp.ui.NowPlayingPlaybackAction.TogglePlayPause,
            ),
        )
        assertEquals(
            NaviampCoreConnectPlaybackRoute.Remote,
            naviampCoreConnectPlaybackRoute(
                remoteAuthorityActive = true,
                hasLocalCurrent = true,
                action = app.naviamp.ui.NowPlayingPlaybackAction.PlayCurrent,
            ),
        )
    }

    @Test
    fun dualCapabilityDeviceListensWithoutSelectingARemotePlaybackTarget() {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        val deviceCapabilities = setOf(
            NaviampConnectDeviceCapability.ControlPlayback,
            NaviampConnectDeviceCapability.PlaybackTarget,
        )
        trust.upsert(
            NaviampConnectTrustRecord(
                trustedDeviceId = "trusted-peer",
                peerDevice = NaviampConnectDevice(
                    deviceId = "peer",
                    displayName = "Other Naviamp",
                    role = NaviampConnectDeviceRole.Target,
                    deviceCapabilities = deviceCapabilities,
                ),
                identityFingerprint = "peer-fingerprint",
                publicKeyBase64 = "peer-key",
                pairedAtEpochMillis = 1L,
            ),
        )
        val credentials = app.naviamp.app.NaviampConnectSessionCredentialRepository(
            object : app.naviamp.app.NaviampConnectSessionCredentialStorageEffect {
                private var credential: ByteArray? = byteArrayOf(1, 2, 3)
                override fun read(peerDeviceId: String) = credential?.copyOf()
                override fun write(peerDeviceId: String, value: ByteArray) { credential = value.copyOf() }
                override fun remove(peerDeviceId: String) { credential = null }
                override fun contains(peerDeviceId: String) = credential != null
            },
        )
        val advertising = RecordingAdvertisingEffect()
        val discovery = RecordingDiscoveryEffect()
        val listener = WaitingListener(42_425)
        var listenCount = 0
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(
            scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            stateStore = store,
            services = NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                deviceCapabilities = deviceCapabilities,
                displayName = "Office Phone",
                identity = FakeIdentity,
                identityVerifier = FakeIdentityVerifier,
                transport = object : NaviampConnectTransportFactory {
                    override suspend fun connect(host: String, port: Int) = error("unused")
                    override fun listen(port: Int): NaviampConnectTransportListener {
                        listenCount += 1
                        return listener
                    }
                },
                pake = UnusedPakeFactory,
                cipher = UnusedCipherFactory,
                trust = trust,
                credentials = credentials,
                discovery = discovery,
                advertising = advertising,
                newOpaqueId = generateSequence(0) { it + 1 }
                    .map { "opaque-$it" }
                    .iterator()::next,
                newPairingCode = { "123456" },
                nowEpochMillis = { 1_000L },
            ),
        )

        assertEquals(1, listenCount)
        assertEquals(0, discovery.startCount)
        assertEquals(
            app.naviamp.ui.NaviampConnectPlaybackDestinationUiStatus.Local,
            store.state.value.shell.connect.playbackDestinationStatus,
        )
        controller.actions.onPlaybackDeviceSelected("trusted-peer")
        assertEquals(1, discovery.startCount)
        assertEquals(
            deviceCapabilities,
            advertising.service?.let { service ->
                NaviampConnectDiscoveryMetadata.decode(
                    attributes = service.textAttributes,
                    port = service.port,
                    expiresAtEpochMillis = Long.MAX_VALUE,
                )?.deviceCapabilities
            },
        )
        assertEquals(NaviampConnectUiRole.ControllerAndTarget, store.state.value.shell.connect.role)
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun trustedTargetListensWithoutShowingACode() = runTest {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        trust.upsert(
            NaviampConnectTrustRecord(
                "trusted-phone",
                NaviampConnectDevice("phone", "Pixel", NaviampConnectDeviceRole.Controller),
                "phone-fingerprint",
                "phone-key",
                1L,
            ),
        )
        val advertising = RecordingAdvertisingEffect()
        val listener = WaitingListener(42425)
        var listenCount = 0
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(
            scope = this,
            stateStore = store,
            services = NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                deviceCapabilities = NaviampCorePlaybackTargetConnectCapabilities,
                displayName = "Living Room TV",
                identity = FakeIdentity,
                identityVerifier = FakeIdentityVerifier,
                transport = object : NaviampConnectTransportFactory {
                    override suspend fun connect(host: String, port: Int) = error("unused")
                    override fun listen(port: Int): NaviampConnectTransportListener {
                        listenCount += 1
                        return listener
                    }
                },
                pake = UnusedPakeFactory,
                cipher = UnusedCipherFactory,
                trust = trust,
                advertising = advertising,
                newOpaqueId = generateSequence(0) { it + 1 }
                    .map { index -> "opaque-$index" }
                    .iterator()::next,
                newPairingCode = { "123456" },
                nowEpochMillis = { testScheduler.currentTime + 1_000L },
                pairingLifetimeMillis = 1_000L,
            ),
        )

        runCurrent()

        val service = assertNotNull(advertising.service)
        assertEquals("0", service.textAttributes["code"], "Trusted presence must not offer a code")
        assertNull(store.state.value.shell.connect.pairingCode)
        assertFalse(store.state.value.shell.connect.codeVisible)
        controller.ensureTrustedTargetListener()
        assertEquals(1, listenCount)
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, listenCount)
        assertNull(store.state.value.shell.connect.pairingCode, "No background code after the old lifetime")
        assertTrue(!listener.closed)
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun showingACodeOnATrustedTargetRegistersAgainOnlyAfterTheOldRegistrationEnds() = runTest {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        trust.upsert(
            NaviampConnectTrustRecord(
                "trusted-phone",
                NaviampConnectDevice("phone", "Pixel", NaviampConnectDeviceRole.Controller),
                "phone-fingerprint",
                "phone-key",
                1L,
            ),
        )
        // Like Android: a stop is confirmed later, through the stopped registration's own listener.
        val calls = mutableListOf<String>()
        val registrations = mutableListOf<NaviampConnectAdvertisingListener>()
        val advertising = object : NaviampConnectAdvertisingEffect {
            override val reportsRegistrationEnd = true
            override fun start(service: NaviampConnectRegistrationService, listener: NaviampConnectAdvertisingListener)
                : NaviampConnectAdvertisingStartResult {
                calls += "start code=${service.textAttributes["code"]}"
                registrations += listener
                return NaviampConnectAdvertisingStartResult.Started
            }
            override fun stop() { calls += "stop" }
        }
        val listener = WaitingListener(42425)
        val store = NaviampCoreStateStore()
        val controller = targetController(
            listener = listener,
            store = store,
            nowEpochMillis = { testScheduler.currentTime + 1_000L },
            pairingHelloTimeoutMillis = 1_000L,
            pairingLifetimeMillis = 60_000L,
            trust = trust,
            advertising = advertising,
        )
        runCurrent()
        registrations.single().onServiceRegistered("Naviamp Living Room TV")
        runCurrent()

        controller.actions.onStartPairingMode()
        runCurrent()
        assertEquals(listOf("start code=0", "stop"), calls)
        assertEquals(NaviampConnectPairingUiPhase.Starting, store.state.value.shell.connect.pairingPhase)

        registrations.first().onRegistrationEnded()
        runCurrent()
        assertEquals(listOf("start code=0", "stop", "start code=1"), calls)

        // Android 8 can still refuse the new registration; the code and its listener survive the retry.
        registrations.last().onRegistrationRefused("error 0")
        runCurrent()
        assertNull(store.state.value.shell.connect.recovery)
        assertFalse(listener.closed)
        advanceTimeBy(5_000L)
        runCurrent()
        registrations.last().onServiceRegistered("Naviamp Living Room TV")
        runCurrent()
        assertEquals(3, registrations.size)
        assertEquals("123456", store.state.value.shell.connect.pairingCode)
        assertEquals(NaviampConnectPairingUiPhase.Advertising, store.state.value.shell.connect.pairingPhase)
        controller.close()
    }

    @Test
    fun trustedControllerStaysLocalUntilTheUserSelectsAPlaybackDevice() {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        val target = NaviampConnectDevice("tv", "Living Room TV", NaviampConnectDeviceRole.Target)
        trust.upsert(NaviampConnectTrustRecord("trusted-tv", target, "fingerprint", "public-key", 1L))
        var storedCredential: ByteArray? = null
        val credentials = app.naviamp.app.NaviampConnectSessionCredentialRepository(
            object : app.naviamp.app.NaviampConnectSessionCredentialStorageEffect {
                override fun read(peerDeviceId: String) = storedCredential?.copyOf()
                override fun write(peerDeviceId: String, value: ByteArray) { storedCredential = value.copyOf() }
                override fun remove(peerDeviceId: String) { storedCredential = null }
                override fun contains(peerDeviceId: String) = storedCredential != null
            },
        )
        credentials.write("tv", byteArrayOf(1, 2, 3))
        val discovery = RecordingDiscoveryEffect()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(
            scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            stateStore = store,
            services = NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback),
                displayName = "Pixel",
                identity = FakeIdentity,
                identityVerifier = FakeIdentityVerifier,
                transport = UnusedTransportFactory,
                pake = UnusedPakeFactory,
                cipher = UnusedCipherFactory,
                trust = trust,
                credentials = credentials,
                discovery = discovery,
                newOpaqueId = { "unused" },
                newPairingCode = { "123456" },
                nowEpochMillis = { 1_000L },
            ),
        )

        assertEquals(0, discovery.startCount)
        assertEquals(
            app.naviamp.ui.NaviampConnectPlaybackDestinationUiStatus.Local,
            store.state.value.shell.connect.playbackDestinationStatus,
        )
        controller.actions.onPlaybackDeviceSelected("trusted-tv")
        assertEquals(1, discovery.startCount)
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.LookingForDeviceStartPairingModeOnTheTvIfNeeded, store.state.value.shell.connect.statusMessage?.text)
        controller.actions.onConnectScreenVisibilityChanged(true)
        assertEquals(0, discovery.stopCount, "Opening the connect panel must not restart a running discovery")
        assertEquals(1, discovery.startCount)
        controller.close()
    }

    private fun lastOutputController(
        trust: NaviampConnectTrustRepository,
        discovery: RecordingDiscoveryEffect,
        store: NaviampCoreStateStore,
    ): NaviampCoreConnectController {
        val credentials = app.naviamp.app.NaviampConnectSessionCredentialRepository(
            object : app.naviamp.app.NaviampConnectSessionCredentialStorageEffect {
                override fun read(peerDeviceId: String) = byteArrayOf(1, 2, 3)
                override fun write(peerDeviceId: String, value: ByteArray) {}
                override fun remove(peerDeviceId: String) {}
                override fun contains(peerDeviceId: String) = true
            },
        )
        return NaviampCoreConnectController(
            scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            stateStore = store,
            services = NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback),
                displayName = "Pixel",
                identity = FakeIdentity,
                identityVerifier = FakeIdentityVerifier,
                transport = UnusedTransportFactory,
                pake = UnusedPakeFactory,
                cipher = UnusedCipherFactory,
                trust = trust,
                credentials = credentials,
                discovery = discovery,
                newOpaqueId = { "unused" },
                newPairingCode = { "123456" },
                nowEpochMillis = { 1_000L },
            ),
        )
    }

    @Test
    fun rememberedOutputIsSuggestedButNeverConnectsAtLaunch() {
        var storedTrust: String? = null
        val storage = object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        }
        val trust = NaviampConnectTrustRepository(storage)
        val target = NaviampConnectDevice("tv", "Living Room TV", NaviampConnectDeviceRole.Target)
        trust.upsert(NaviampConnectTrustRecord("trusted-tv", target, "fingerprint", "public-key", 1L))
        val firstStore = NaviampCoreStateStore()
        val first = lastOutputController(trust, RecordingDiscoveryEffect(), firstStore)
        assertFalse(firstStore.state.value.shell.connect.trustedDevices.single().lastUsed)
        first.actions.onPlaybackDeviceSelected("trusted-tv")
        assertTrue(firstStore.state.value.shell.connect.trustedDevices.single().lastUsed)
        first.close()

        // A restart: a new controller over the same device-local storage.
        val discovery = RecordingDiscoveryEffect()
        val store = NaviampCoreStateStore()
        val restarted = lastOutputController(NaviampConnectTrustRepository(storage), discovery, store)
        assertTrue(store.state.value.shell.connect.trustedDevices.single().lastUsed)
        assertEquals(
            app.naviamp.ui.NaviampConnectPlaybackDestinationUiStatus.Local,
            store.state.value.shell.connect.playbackDestinationStatus,
        )
        assertEquals(0, discovery.startCount, "A remembered output must not look for the device by itself")
        restarted.close()
    }

    @Test
    fun choosingThisDeviceClearsTheSuggestion() {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        val target = NaviampConnectDevice("tv", "Living Room TV", NaviampConnectDeviceRole.Target)
        trust.upsert(NaviampConnectTrustRecord("trusted-tv", target, "fingerprint", "public-key", 1L))
        val store = NaviampCoreStateStore()
        val controller = lastOutputController(trust, RecordingDiscoveryEffect(), store)
        controller.actions.onPlaybackDeviceSelected("trusted-tv")
        assertEquals("trusted-tv", trust.loadLastOutput())

        controller.actions.onPlaybackDeviceSelected(null)

        assertNull(trust.loadLastOutput())
        assertFalse(store.state.value.shell.connect.trustedDevices.single().lastUsed)
        controller.actions.onPlaybackDeviceSelected("trusted-tv")
        controller.actions.onForgetTrustedDevice("trusted-tv")
        assertNull(trust.loadLastOutput(), "Forgetting the remembered device clears it")
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun automaticTrustedReconnectRetriesWhenTheTvIsDiscoveredBeforeItsListenerIsReady() = runTest {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        val target = NaviampConnectDevice("tv", "Living Room TV", NaviampConnectDeviceRole.Target)
        trust.upsert(NaviampConnectTrustRecord("trusted-tv", target, "fingerprint", "public-key", 1L))
        var storedCredential: ByteArray? = null
        val credentials = app.naviamp.app.NaviampConnectSessionCredentialRepository(
            object : app.naviamp.app.NaviampConnectSessionCredentialStorageEffect {
                override fun read(peerDeviceId: String) = storedCredential?.copyOf()
                override fun write(peerDeviceId: String, value: ByteArray) { storedCredential = value.copyOf() }
                override fun remove(peerDeviceId: String) { storedCredential = null }
                override fun contains(peerDeviceId: String) = storedCredential != null
            },
        )
        credentials.write("tv", byteArrayOf(1, 2, 3))
        val discovery = RecordingDiscoveryEffect()
        var connectCount = 0
        val controller = NaviampCoreConnectController(
            scope = this,
            stateStore = NaviampCoreStateStore(),
            services = NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback),
                displayName = "Pixel",
                identity = FakeIdentity,
                identityVerifier = FakeIdentityVerifier,
                transport = object : NaviampConnectTransportFactory {
                    override suspend fun connect(host: String, port: Int): NaviampConnectTransportConnection {
                        connectCount += 1
                        return StalledConnection()
                    }
                    override fun listen(port: Int) = error("unused")
                },
                pake = UnusedPakeFactory,
                cipher = UnusedCipherFactory,
                trust = trust,
                credentials = credentials,
                discovery = discovery,
                newOpaqueId = { "unused" },
                newPairingCode = { "123456" },
                nowEpochMillis = { testScheduler.currentTime + 1_000L },
                pairingHandshakeTimeoutMillis = 100L,
            ),
        )
        controller.actions.onPlaybackDeviceSelected("trusted-tv")
        discovery.listener.onServiceResolved(
            NaviampConnectResolvedService(
                serviceName = "Living Room",
                addresses = listOf("192.0.2.10"),
                port = 42_425,
                textAttributes = NaviampConnectDiscoveryMetadata.encode(
                    NaviampConnectAdvertisement(
                        instanceId = "tv-instance",
                        displayName = "Living Room TV",
                        protocolRange = NaviampConnectProtocolRange(),
                        capabilities = emptySet(),
                        port = 42_425,
                        identityFingerprint = "fingerprint",
                        expiresAtEpochMillis = Long.MAX_VALUE,
                    ),
                ),
            ),
        )

        runCurrent()
        advanceTimeBy(100L)
        runCurrent()
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals(2, connectCount)
        advanceTimeBy(100L)
        runCurrent()
        controller.actions.onConnectScreenVisibilityChanged(true)
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(3, connectCount, "Opening the connect panel must not cancel an automatic reconnect")
        controller.close()
    }

    @Test
    fun stopControllingClosesOnlyTheLiveSessionAndPreservesTrust() = runTest {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        val target = NaviampConnectDevice("tv", "Living Room TV", NaviampConnectDeviceRole.Target)
        val record = NaviampConnectTrustRecord("trusted-tv", target, "fingerprint", "public-key", 1L)
        trust.upsert(record)
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(
            scope = this,
            stateStore = store,
            services = NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback),
                displayName = "Pixel",
                identity = FakeIdentity,
                identityVerifier = FakeIdentityVerifier,
                transport = UnusedTransportFactory,
                pake = UnusedPakeFactory,
                cipher = UnusedCipherFactory,
                trust = trust,
                newOpaqueId = { "unused" },
                newPairingCode = { "123456" },
                nowEpochMillis = { 1L },
            ),
        )
        val session = NaviampConnectControllerSession(
            transport = NaviampConnectSessionTransport {},
            requestIds = NaviampConnectRequestIdFactory { "request" },
        )
        session.connect("session", 1, target, emptySet(), NaviampConnectTargetSnapshot(0, target, emptySet()))
        controller.adoptControllerSession(session)

        controller.actions.onStopControlling()

        assertEquals(NaviampConnectControllerConnectionStatus.Disconnected, session.state.value.status)
        assertEquals(listOf(record), trust.load())
        assertNull(store.state.value.shell.connect.connectedTargetName)
        assertEquals(
            app.naviamp.ui.NaviampConnectStatusText.StoppedControllingDeviceTheTvWillKeepPlaying,
            store.state.value.shell.connect.statusMessage?.text,
        )
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun outboundCommandFailureImmediatelyEntersTheReconnectLifecycle() = runTest {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        val target = NaviampConnectDevice("tv", "Living Room TV", NaviampConnectDeviceRole.Target)
        trust.upsert(NaviampConnectTrustRecord("trusted-tv", target, "fingerprint", "public-key", 1L))
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(
            scope = this,
            stateStore = store,
            services = NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback),
                displayName = "Pixel",
                identity = FakeIdentity,
                identityVerifier = FakeIdentityVerifier,
                transport = UnusedTransportFactory,
                pake = UnusedPakeFactory,
                cipher = UnusedCipherFactory,
                trust = trust,
                newOpaqueId = { "unused" },
                newPairingCode = { "123456" },
                nowEpochMillis = { 1L },
            ),
        )
        val session = NaviampConnectControllerSession(
            transport = NaviampConnectSessionTransport { error("socket write failed") },
            requestIds = NaviampConnectRequestIdFactory { "request" },
        )
        session.connect(
            "session",
            1,
            target,
            setOf(app.naviamp.domain.connect.NaviampConnectCapability.TransportControls),
            NaviampConnectTargetSnapshot(0, target, emptySet()),
        )
        controller.adoptControllerSession(session)

        controller.actions.onRemotePlayPause()
        runCurrent()

        assertEquals(NaviampConnectControllerConnectionStatus.Disconnected, session.state.value.status)
        assertEquals(
            app.naviamp.ui.NaviampConnectPlaybackDestinationUiStatus.Reconnecting,
            store.state.value.shell.connect.playbackDestinationStatus,
        )
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.Reconnecting, store.state.value.shell.connect.statusMessage?.text)
        controller.close()
    }

    @Test
    fun trustedReconnectUsesTheLastWorkingEndpointUntilDiscoveryRefreshesIt() {
        val recent = NaviampConnectDiscoveredTarget(
            serviceName = "Living Room",
            addresses = listOf("192.0.2.10"),
            advertisement = NaviampConnectAdvertisement(
                instanceId = "recent",
                displayName = "Living Room TV",
                protocolRange = NaviampConnectProtocolRange(),
                capabilities = emptySet(),
                port = 42_425,
                identityFingerprint = "fingerprint",
                expiresAtEpochMillis = 2_000L,
            ),
        )
        val refreshed = recent.copy(
            addresses = listOf("192.0.2.11"),
            advertisement = recent.advertisement.copy(instanceId = "refreshed", expiresAtEpochMillis = 3_000L),
        )

        assertEquals(
            recent,
            selectNaviampConnectReconnectTarget("fingerprint", emptyList(), recent),
        )
        assertEquals(
            refreshed,
            selectNaviampConnectReconnectTarget("fingerprint", listOf(refreshed), recent),
        )
        assertEquals(
            recent,
            selectNaviampConnectReconnectTarget("fingerprint", emptyList(), recent),
        )
    }

    @Test
    fun queueHandoffExplainsWhyAnEmptyLocalQueueCannotBeSent() {
        assertEquals(
            app.naviamp.ui.NaviampConnectStatusText.StartSomethingBeforeSendingQueue,
            naviampCoreConnectQueueHandoffProblem(
                hasPlayback = true,
                hasCurrentQueueItem = false,
                hasSourceIdentity = true,
                connected = true,
            ),
        )
        assertNull(
            naviampCoreConnectQueueHandoffProblem(
                hasPlayback = true,
                hasCurrentQueueItem = true,
                hasSourceIdentity = true,
                connected = true,
            ),
        )
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun socketOperationDeadlineClosesANonCooperativeNativeEffect() = runTest {
        var closed = false
        val result = async {
            awaitNaviampConnectSocketOperation(
                scope = this@runTest,
                timeoutMillis = 1_000L,
                close = { closed = true },
            ) {
                awaitCancellation()
            }
        }

        advanceTimeBy(1_000L)
        runCurrent()

        assertNull(result.await())
        assertTrue(closed)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun targetStartsRealListenerAdvertisesItsPortAndPublishesCode() = runTest {
        val advertising = RecordingAdvertisingEffect()
        val listener = WaitingListener(42425)
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(
            scope = this,
            stateStore = store,
            services = NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                deviceCapabilities = NaviampCorePlaybackTargetConnectCapabilities,
                displayName = "Living Room TV",
                identity = FakeIdentity,
                identityVerifier = FakeIdentityVerifier,
                transport = object : NaviampConnectTransportFactory {
                    override suspend fun connect(host: String, port: Int) = error("unused")
                    override fun listen(port: Int) = listener
                },
                pake = UnusedPakeFactory,
                cipher = UnusedCipherFactory,
                trust = NaviampConnectTrustRepository(NaviampConnectTrustStorageEffect {}),
                advertising = advertising,
                newOpaqueId = sequenceOf("instance", "session").iterator()::next,
                newPairingCode = { "123456" },
                nowEpochMillis = { 1_000L },
            ),
        )

        controller.actions.onStartPairingMode()
        runCurrent()

        val service = assertNotNull(advertising.service)
        assertEquals(42425, service.port)
        assertTrue(service.serviceName.contains("Living Room TV"))
        assertEquals("123456", store.state.value.shell.connect.pairingCode)
        assertEquals(NaviampConnectPairingUiPhase.Advertising, store.state.value.shell.connect.pairingPhase)
        assertTrue(service.textAttributes.isNotEmpty())

        controller.close()
        assertTrue(listener.closed)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun aTrustedTargetListensOnTheDefaultPort() = runTest {
        val advertising = RecordingAdvertisingEffect()
        val transport = PortRecordingTransport(busyPorts = emptySet(), portForZero = 51_000)
        val store = NaviampCoreStateStore()
        val controller = portRecordingController(transport, advertising, store)

        controller.actions.onStartPairingMode()
        runCurrent()

        assertEquals(42_430, transport.requestedPorts.first())
        assertEquals(42_430, store.state.value.shell.connect.listeningPort)
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun aBusyDefaultPortFallsBackAndAdvertisesTheBoundPort() = runTest {
        val advertising = RecordingAdvertisingEffect()
        val transport = PortRecordingTransport(busyPorts = setOf(42_430), portForZero = 51_000)
        val store = NaviampCoreStateStore()
        val controller = portRecordingController(transport, advertising, store)

        controller.actions.onStartPairingMode()
        runCurrent()

        assertEquals(listOf(42_430, 0), transport.requestedPorts)
        assertEquals(51_000, store.state.value.shell.connect.listeningPort)
        assertEquals(51_000, assertNotNull(advertising.service).port)
        val link = assertNotNull(store.state.value.shell.connect.pairingLink)
        val parsed = app.naviamp.domain.connect.parseNaviampConnectLink(link)
        assertEquals(51_000, assertIs<app.naviamp.domain.connect.NaviampConnectLinkParse.Offer>(parsed).offer.port)
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun aLinkOpenedOnATargetOnlyDeviceSaysToUseTheCodeInstead() = runTest {
        val transport = PortRecordingTransport(busyPorts = emptySet(), portForZero = 51_000)
        val store = NaviampCoreStateStore()
        val controller = portRecordingController(transport, RecordingAdvertisingEffect(), store)
        fun connect() = store.state.value.shell.connect
        val valid = app.naviamp.domain.connect.NaviampConnectLinkOffer("Pixel", listOf("192.168.1.20"), 42_430,
            "0f".repeat(32), "offer-1", app.naviamp.domain.connect.naviampConnectLinkSecret(ByteArray(16) { 5 })).toUri()

        // A target cannot tell whether an offer expired without connecting, so every link has one answer.
        listOf(valid, "naviamp://connect?v=9#n=Pixel", "naviamp://connect", "not a link").forEach { link ->
            controller.openConnectLink(link, fromOutsideApp = true)
            runCurrent()
            assertEquals(app.naviamp.ui.NaviampConnectStatusText.LinkNotSupported, connect().linkStatus?.text, link)
            assertNull(connect().linkConfirmationDeviceName, "Nothing is offered that cannot work")
            assertNull(connect().statusMessage, "The devices page keeps its own status")
            controller.actions.onDismissLinkStatus()
            assertNull(connect().linkStatus)
        }
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun showingTheCodeDoesNotReplaceTheAnswerToALink() = runTest {
        val transport = PortRecordingTransport(busyPorts = emptySet(), portForZero = 51_000)
        val store = NaviampCoreStateStore()
        val controller = portRecordingController(transport, RecordingAdvertisingEffect(), store)

        // A cold start on the setup screen handles the link and creates its code at the same time.
        controller.openConnectLink("naviamp://connect?v=1#x", fromOutsideApp = true)
        controller.actions.onStartPairingMode()
        runCurrent()

        val connect = store.state.value.shell.connect
        assertEquals("123456", connect.pairingCode)
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.LinkNotSupported, connect.linkStatus?.text)
        controller.actions.onDismissLinkStatus()
        assertEquals("123456", store.state.value.shell.connect.pairingCode, "Dismissing keeps the code on screen")
        controller.close()
    }

    private fun CoroutineScope.portRecordingController(
        transport: PortRecordingTransport,
        advertising: NaviampConnectAdvertisingEffect,
        store: NaviampCoreStateStore,
    ) = NaviampCoreConnectController(
        scope = this,
        stateStore = store,
        services = NaviampCoreConnectServices(
            networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            deviceCapabilities = NaviampCorePlaybackTargetConnectCapabilities,
            displayName = "Living Room TV",
            identity = LinkableIdentity,
            identityVerifier = LinkableIdentityVerifier,
            transport = transport,
            pake = UnusedPakeFactory,
            cipher = UnusedCipherFactory,
            trust = NaviampConnectTrustRepository(NaviampConnectTrustStorageEffect {}),
            advertising = advertising,
            newOpaqueId = generateSequence(0) { it + 1 }.map { "opaque-$it" }.iterator()::next,
            newPairingCode = { "123456" },
            newLinkSecret = { app.naviamp.domain.connect.naviampConnectLinkSecret(ByteArray(16) { it.toByte() }) },
            nowEpochMillis = { 1_000L },
        ),
    )

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun incompletePairingClientTimesOutClosesAndDoesNotMonopolizeListener() = runTest {
        val listener = QueuedListener(42425)
        val stalled = StalledConnection()
        listener.connections.trySend(stalled)
        val store = NaviampCoreStateStore()
        val controller = targetController(
            listener = listener,
            store = store,
            nowEpochMillis = { testScheduler.currentTime + 1_000L },
            pairingHelloTimeoutMillis = 1_000L,
            pairingLifetimeMillis = 10_000L,
        )

        controller.actions.onStartPairingMode()
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()

        assertTrue(stalled.closed)
        assertEquals(2, listener.acceptCount)
        assertEquals(NaviampConnectPairingUiPhase.Advertising, store.state.value.shell.connect.pairingPhase)
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.IncompleteConnectionRequestTimedOut, store.state.value.shell.connect.statusMessage?.text)
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun clientThatClosesBeforeHelloDoesNotTearDownListener() = runTest {
        val listener = QueuedListener(42425)
        val closedClient = ClosedConnection()
        listener.connections.trySend(closedClient)
        val store = NaviampCoreStateStore()
        val controller = targetController(
            listener = listener,
            store = store,
            nowEpochMillis = { testScheduler.currentTime + 1_000L },
            pairingHelloTimeoutMillis = 1_000L,
            pairingLifetimeMillis = 10_000L,
        )

        controller.actions.onStartPairingMode()
        runCurrent()

        assertTrue(closedClient.closed)
        assertEquals(2, listener.acceptCount)
        assertTrue(!listener.closed)
        assertEquals(NaviampConnectPairingUiPhase.Advertising, store.state.value.shell.connect.pairingPhase)
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun stoppingPairingClosesAnAcceptedStalledConnection() = runTest {
        val listener = QueuedListener(42425)
        val stalled = StalledConnection()
        listener.connections.trySend(stalled)
        val controller = targetController(
            listener = listener,
            store = NaviampCoreStateStore(),
            nowEpochMillis = { testScheduler.currentTime + 1_000L },
            pairingHelloTimeoutMillis = 10_000L,
            pairingLifetimeMillis = 20_000L,
        )

        controller.actions.onStartPairingMode()
        runCurrent()
        controller.actions.onStopPairingMode()
        runCurrent()

        assertTrue(stalled.closed)
        assertTrue(listener.closed)
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun visibleCodeRegeneratesOnExpiry() = runTest {
        val listener = WaitingListener(42425)
        val store = NaviampCoreStateStore()
        val codes = sequenceOf("111111", "222222").iterator()
        val controller = targetController(
            listener = listener,
            store = store,
            nowEpochMillis = { testScheduler.currentTime + 1_000L },
            pairingHelloTimeoutMillis = 10_000L,
            pairingLifetimeMillis = 1_000L,
            newPairingCode = codes::next,
        )

        controller.actions.onStartPairingMode()
        runCurrent()
        assertEquals("111111", store.state.value.shell.connect.pairingCode)
        assertTrue(store.state.value.shell.connect.codeVisible)
        assertEquals(2_000L, store.state.value.shell.connect.pairingCodeExpiresAtEpochMillis)
        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals("222222", store.state.value.shell.connect.pairingCode)
        assertFalse(listener.closed)
        controller.actions.onStopPairingMode()
        assertNull(store.state.value.shell.connect.pairingCode)
        assertFalse(store.state.value.shell.connect.codeVisible)
        assertTrue(listener.closed, "Without trust, hiding the code closes the listener")
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun pairingRequestWithoutVisibleCodeIsClosed() = runTest {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        trust.upsert(NaviampConnectTrustRecord("trusted-phone",
            NaviampConnectDevice("phone", "Pixel", NaviampConnectDeviceRole.Controller), "phone-fp", "phone-key", 1L))
        val listener = QueuedListener(42425)
        val stranger = ScriptedConnection(app.naviamp.domain.connect.NaviampConnectEnvelope(
            protocolVersion = 1,
            sequence = 0,
            message = app.naviamp.domain.connect.NaviampConnectHello(
                device = NaviampConnectDevice("stranger", "Stranger", NaviampConnectDeviceRole.Controller),
                identity = app.naviamp.domain.connect.NaviampConnectPublicIdentity("stranger", "stranger-fp", "stranger-key"),
                protocolRange = NaviampConnectProtocolRange(),
                capabilities = emptySet(),
            ),
        ))
        listener.connections.trySend(stranger)
        val store = NaviampCoreStateStore()
        val controller = targetController(
            listener = listener,
            store = store,
            nowEpochMillis = { testScheduler.currentTime + 1_000L },
            pairingHelloTimeoutMillis = 1_000L,
            pairingLifetimeMillis = 10_000L,
            trust = trust,
        )
        runCurrent()

        assertTrue(stranger.closed)
        assertEquals(2, listener.acceptCount)
        assertFalse(listener.closed)
        assertEquals(NaviampConnectPairingUiPhase.Inactive, store.state.value.shell.connect.pairingPhase)
        controller.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun discoveredTargetExpiresWithoutAnotherNativeCallback() = runTest {
        val discovery = RecordingDiscoveryEffect()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(
            scope = this,
            stateStore = store,
            services = NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback),
                displayName = "Pixel",
                identity = FakeIdentity,
                identityVerifier = FakeIdentityVerifier,
                transport = UnusedTransportFactory,
                pake = UnusedPakeFactory,
                cipher = UnusedCipherFactory,
                trust = NaviampConnectTrustRepository(NaviampConnectTrustStorageEffect {}),
                discovery = discovery,
                newOpaqueId = { "unused" },
                newPairingCode = { "123456" },
                nowEpochMillis = { testScheduler.currentTime + 1_000L },
            ),
        )

        controller.actions.onConnectScreenVisibilityChanged(true)
        discovery.listener.onServiceResolved(
            NaviampConnectResolvedService(
                serviceName = "Living Room",
                addresses = listOf("192.0.2.10"),
                port = 42_425,
                textAttributes = NaviampConnectDiscoveryMetadata.encode(
                    NaviampConnectAdvertisement(
                        instanceId = "tv-instance",
                        displayName = "Living Room",
                        protocolRange = NaviampConnectProtocolRange(),
                        capabilities = emptySet(),
                        port = 42_425,
                        identityFingerprint = "tv-fingerprint",
                        expiresAtEpochMillis = Long.MAX_VALUE,
                    ),
                ),
            ),
        )
        runCurrent()
        assertEquals(1, store.state.value.shell.connect.discoveredTargets.size)

        advanceTimeBy(120_000L)
        runCurrent()

        assertTrue(store.state.value.shell.connect.discoveredTargets.isEmpty())
        controller.close()
    }

    @Test
    fun disconnectedRemoteSelectionBlocksPlaybackButAllowsBrowsingAndExplicitLocalOutput() = runTest {
        val (controller, store, _) = remoteFixture { error("write failed") }
        controller.actions.onRemotePlayPause()
        runCurrent()
        val select = NaviampCoreCommand.Media.TrackAction(app.naviamp.ui.SharedTrackRowActionRequest(
            app.naviamp.ui.SharedTrackRowUi("song", "Song", "Artist"), app.naviamp.ui.SharedTrackRowAction.Select))
        val queue = NaviampCoreCommand.Media.TrackAction(app.naviamp.ui.SharedTrackRowActionRequest(
            app.naviamp.ui.SharedTrackRowUi("song", "Song", "Artist"), app.naviamp.ui.SharedTrackRowAction.AddToQueue))
        val resume = NaviampCoreCommand.NowPlaying.Playback(app.naviamp.ui.NowPlayingPlaybackActionRequest(
            app.naviamp.ui.NowPlayingPlaybackAction.Resume))
        assertTrue(controller.routeProductCommand(select))
        assertTrue(controller.routeProductCommand(queue))
        assertTrue(controller.routeProductCommand(resume))
        assertFalse(controller.routeProductCommand(NaviampCoreCommand.Media.TrackAction(
            app.naviamp.ui.SharedTrackRowActionRequest(app.naviamp.ui.SharedTrackRowUi("song", "Song", "Artist"),
                app.naviamp.ui.SharedTrackRowAction.Download))))
        assertEquals(app.naviamp.ui.NaviampConnectStatusNotice.RemoteUnavailable, store.state.value.shell.connect.notice)
        controller.actions.onPlaybackDeviceSelected(null)
        assertFalse(controller.routeProductCommand(select))
        controller.close()
    }

    @Test
    fun deletingAServerStopsOnlyTheDeviceThatPlaysFromIt() = runTest {
        val playing = app.naviamp.domain.connect.NaviampConnectSourceIdentity(
            "navidrome", "https://music.example/", "Demo", listOf("2"))
        val deleted = app.naviamp.ui.NaviampSavedConnectionUi("source", "Home", "https://music.example", "demo")
        for ((server, stops) in listOf(
            deleted to true,
            deleted.copy(username = "someone-else") to false,
            deleted.copy(serverUrl = "https://other.example") to false,
        )) {
            val sent = mutableListOf<app.naviamp.domain.connect.NaviampConnectEnvelope>()
            val (controller, _, _) = remoteFixture(targetPlayingFrom = playing) { sent += it }

            controller.stopRemotePlaybackFrom(server)
            runCurrent()

            val commands = sent.map { (it.message as app.naviamp.domain.connect.NaviampConnectCommandRequest).command }
            assertEquals(listOf(app.naviamp.domain.connect.NaviampConnectStop).takeIf { stops }.orEmpty(), commands)
            controller.close()
        }
    }

    @Test
    fun remoteAlbumTrackSelectionSendsTheChosenTrackWithinItsAlbum() = runTest {
        val sent = mutableListOf<app.naviamp.domain.connect.NaviampConnectEnvelope>()
        val registry = NaviampCoreMediaRegistry()
        val tracks = (1..4).map { n ->
            app.naviamp.domain.Track(id = app.naviamp.domain.TrackId("album-$n"), title = "Track $n", artistName = "Artist",
                albumTitle = "Album", durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null)
        }
        registry.updateAlbum(app.naviamp.domain.AlbumDetails(app.naviamp.domain.Album(app.naviamp.domain.AlbumId("album"),
            "Album", "Artist", coverArtId = null, recentlyAddedAtIso8601 = null), tracks))
        val identity = app.naviamp.domain.connect.NaviampConnectSourceIdentity("navidrome", "https://music.example", "listener")
        val (controller, _, _) = remoteFixture(sourceIdentity = { identity },
            trackSelectionContext = registry::connectTrackSelectionContext) { sent += it }

        assertTrue(controller.routeProductCommand(NaviampCoreCommand.Detail.AlbumTrack(
            app.naviamp.ui.SharedTrackRowActionRequest(app.naviamp.ui.SharedTrackRowUi("album-3", "Track 3", "Artist"),
                app.naviamp.ui.SharedTrackRowAction.Select))))
        runCurrent()

        val start = sent.map { it.message }.filterIsInstance<app.naviamp.domain.connect.NaviampConnectCommandRequest>()
            .map { it.command }.filterIsInstance<app.naviamp.domain.connect.NaviampConnectStartMedia>().single()
        assertEquals(app.naviamp.domain.connect.NaviampConnectMediaType.Track, start.mediaType)
        assertEquals("album-3", start.mediaId)
        assertEquals(app.naviamp.domain.connect.NaviampConnectPlaybackContext(
            app.naviamp.domain.connect.NaviampConnectMediaType.Album, "album"), start.context)
        assertEquals(identity, start.sourceIdentity)
        controller.close()
    }

    @Test
    fun remoteAlbumAndPlaylistStartsCarryTheControllersSavedPlaybackProfile() = runTest {
        val sent = mutableListOf<app.naviamp.domain.connect.NaviampConnectEnvelope>()
        val gapless = app.naviamp.domain.playback.PlaybackProfile(app.naviamp.domain.playback.PlaybackTransitionMode.Gapless)
        val saved = mapOf(
            app.naviamp.domain.playback.PlaybackProfileTarget(app.naviamp.domain.playback.PlaybackProfileTargetType.Album, "album") to gapless,
            app.naviamp.domain.playback.PlaybackProfileTarget(app.naviamp.domain.playback.PlaybackProfileTargetType.Playlist, "inherited") to
                app.naviamp.domain.playback.PlaybackProfile(),
        )
        val identity = app.naviamp.domain.connect.NaviampConnectSourceIdentity("navidrome", "https://music.example", "listener")
        val (controller, _, _) = remoteFixture(sourceIdentity = { identity }, savedPlaybackProfile = { saved[it] }) { sent += it }
        fun starts() = sent.map { it.message }.filterIsInstance<app.naviamp.domain.connect.NaviampConnectCommandRequest>()
            .map { it.command }.filterIsInstance<app.naviamp.domain.connect.NaviampConnectStartMedia>()

        assertTrue(controller.routeProductCommand(NaviampCoreCommand.Detail.Album(app.naviamp.ui.NaviampAlbumDetailActionRequest(
            app.naviamp.ui.SharedMediaItemUi("album", "Album", "Artist"), app.naviamp.ui.NaviampAlbumDetailCommand.Play(shuffle = false)))))
        assertTrue(controller.routeProductCommand(NaviampCoreCommand.Detail.Album(app.naviamp.ui.NaviampAlbumDetailActionRequest(
            app.naviamp.ui.SharedMediaItemUi("album", "Album", "Artist"), app.naviamp.ui.NaviampAlbumDetailCommand.StartRadio))))
        assertTrue(controller.routeProductCommand(NaviampCoreCommand.Playlists.Detail(app.naviamp.ui.NaviampPlaylistDetailActionRequest(
            app.naviamp.ui.SharedMediaItemUi("inherited", "Inherited", ""), app.naviamp.ui.NaviampPlaylistDetailCommand.Play(shuffle = false)))))
        runCurrent()

        val (album, radio, playlist) = starts()
        assertEquals(gapless, album.playbackProfile?.toPlaybackProfile())
        assertEquals(null, radio.playbackProfile, "Radio has no collection profile")
        assertEquals(null, playlist.playbackProfile, "An inherited profile is not sent, so the target keeps its own")
        controller.close()
    }

    @Test
    fun remoteTracksChosenInsideAnAlbumCarryTheAlbumsProfile() = runTest {
        val sent = mutableListOf<app.naviamp.domain.connect.NaviampConnectEnvelope>()
        val gapless = app.naviamp.domain.playback.PlaybackProfile(app.naviamp.domain.playback.PlaybackTransitionMode.Gapless)
        val album = app.naviamp.domain.playback.PlaybackProfileTarget(app.naviamp.domain.playback.PlaybackProfileTargetType.Album, "album")
        val identity = app.naviamp.domain.connect.NaviampConnectSourceIdentity("navidrome", "https://music.example", "listener")
        val (controller, _, _) = remoteFixture(
            sourceIdentity = { identity },
            trackSelectionContext = { app.naviamp.domain.connect.NaviampConnectPlaybackContext(
                app.naviamp.domain.connect.NaviampConnectMediaType.Album, "album") },
            savedPlaybackProfile = { gapless.takeIf { _ -> it == album } },
        ) { sent += it }
        fun commands() = sent.map { it.message }.filterIsInstance<app.naviamp.domain.connect.NaviampConnectCommandRequest>()
            .map { it.command }

        assertTrue(controller.routeProductCommand(NaviampCoreCommand.Detail.AlbumTrack(
            app.naviamp.ui.SharedTrackRowActionRequest(app.naviamp.ui.SharedTrackRowUi("album-3", "Track 3", "Artist"),
                app.naviamp.ui.SharedTrackRowAction.Select))))
        runCurrent()

        val start = commands().filterIsInstance<app.naviamp.domain.connect.NaviampConnectStartMedia>().single()
        assertEquals(gapless, start.playbackProfile?.toPlaybackProfile(), "A track chosen in the album carries the album's profile")
        controller.close()
    }

    @Test
    fun homeMixOnARemoteTargetIsSentAsSeedTrackRadioAndNeverAsTheAlbum() = runTest {
        val sent = mutableListOf<app.naviamp.domain.connect.NaviampConnectEnvelope>()
        val identity = app.naviamp.domain.connect.NaviampConnectSourceIdentity("navidrome", "https://music.test", "me")
        val (controller, _, _) = remoteFixture(sourceIdentity = { identity },
            extraCapabilities = setOf(app.naviamp.domain.connect.NaviampConnectCapability.CatalogPlayback)) { sent += it }
        val local = mutableListOf<NaviampCoreCommand>()
        val handler = NaviampCoreConnectCommandHandler(object : NaviampCoreCommandHandler {
            override fun dispatch(command: NaviampCoreCommand) { local += command }
            override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult {
                local += command
                return NaviampCoreCommandResult.Completed
            }
        }, controller)
        val album = app.naviamp.domain.Album(app.naviamp.domain.AlbumId("single"), "Single", "Artist", null, null)
        val seed = app.naviamp.domain.Track(
            id = app.naviamp.domain.TrackId("seed"), title = "Seed", artistName = "Artist", albumId = album.id,
            albumTitle = album.title, durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null,
        )
        val tile = NaviampCoreCommand.Media.ItemAction(app.naviamp.ui.NaviampMediaItemActionRequest(
            app.naviamp.ui.SharedMediaItemUi("single", "Single", "Artist"), app.naviamp.ui.NaviampMediaItemCommand.PlayAlbumMix))

        // The tile is resolved locally first (seed lookup), then the resolved mix goes to the target.
        handler.execute(tile)
        handler.execute(NaviampCoreCommand.Home.StartAlbumMix(album, seed))
        runCurrent()

        assertEquals(listOf<NaviampCoreCommand>(tile), local)
        val started = sent.map { it.message }.filterIsInstance<app.naviamp.domain.connect.NaviampConnectCommandRequest>()
            .map { it.command }.filterIsInstance<app.naviamp.domain.connect.NaviampConnectStartMedia>().single()
        assertEquals(app.naviamp.domain.connect.NaviampConnectMediaType.Track, started.mediaType)
        assertEquals("seed", started.mediaId)
        assertTrue(started.startRadio)
        controller.close()
    }

    @Test
    fun anIdlePeerThatStopsRespondingTriggersReconnect() = runTest {
        val sent = mutableListOf<app.naviamp.domain.connect.NaviampConnectEnvelope>()
        val (controller, store, session) = remoteFixture { sent += it }
        advanceTimeBy(15_001); runCurrent()
        assertTrue(sent.any { it.message is app.naviamp.domain.connect.NaviampConnectPing })
        assertEquals(NaviampConnectControllerConnectionStatus.Disconnected, session.state.value.status)
        assertEquals(app.naviamp.ui.NaviampConnectPlaybackDestinationUiStatus.Reconnecting,
            store.state.value.shell.connect.playbackDestinationStatus)
        assertEquals(app.naviamp.ui.NaviampConnectStatusNotice.ConnectionTimedOut, store.state.value.shell.connect.notice)
        controller.close()
    }

    @Test
    fun ordinaryCommandsHaveAcknowledgementDeadlinesEvenWhenThePeerAnswersHeartbeats() = runTest {
        val sent = mutableListOf<app.naviamp.domain.connect.NaviampConnectEnvelope>()
        val (controller, store, session) = remoteFixture { sent += it }
        controller.actions.onRemotePlayPause()
        runCurrent()
        advanceTimeBy(5_001); runCurrent()
        val ping = sent.map { it.message }.filterIsInstance<app.naviamp.domain.connect.NaviampConnectPing>().single()
        session.receive(app.naviamp.domain.connect.NaviampConnectEnvelope(1, sessionId = "session", sequence = 0,
            message = app.naviamp.domain.connect.NaviampConnectPong(ping.sentAtEpochMillis)))
        advanceTimeBy(5_000); runCurrent()
        assertEquals(app.naviamp.ui.NaviampConnectStatusNotice.ConnectionTimedOut, store.state.value.shell.connect.notice)
        assertEquals(app.naviamp.app.NaviampConnectRequestTerminalResult.TimedOut,
            session.state.value.terminalResults[sent.first().requestId])
        controller.close()
    }

    @Test
    fun aBlockedWriteHasADeadlineAndCannotLeaveTheOutputConnected() = runTest {
        val (controller, store, session) = remoteFixture { awaitCancellation() }
        controller.actions.onRemotePlayPause()
        runCurrent()
        advanceTimeBy(10_001); runCurrent()
        assertEquals(NaviampConnectControllerConnectionStatus.Disconnected, session.state.value.status)
        assertEquals(app.naviamp.ui.NaviampConnectStatusNotice.ConnectionTimedOut, store.state.value.shell.connect.notice)
        controller.close()
    }

    @Test
    fun selectingLocalCancelsHeartbeatAndOldCommandDeadlines() = runTest {
        val (controller, store, _) = remoteFixture { }
        controller.actions.onRemotePlayPause()
        runCurrent()
        controller.actions.onPlaybackDeviceSelected(null)
        advanceTimeBy(30_000); runCurrent()
        assertEquals(app.naviamp.ui.NaviampConnectPlaybackDestinationUiStatus.Local,
            store.state.value.shell.connect.playbackDestinationStatus)
        assertNull(store.state.value.shell.connect.notice)
        controller.close()
    }

    @Test
    fun missingSetupCredentialCanBeCancelledAndRetriedWithoutSendingAnOffer() = runTest {
        val port = SetupSourcePort("")
        val sent = mutableListOf<app.naviamp.domain.connect.NaviampConnectEnvelope>()
        val (controller, store, _) = remoteFixture(providerSessions = port) { sent += it }
        controller.actions.onProvisionTarget()
        runCurrent()
        assertTrue(store.state.value.shell.connect.needsProvisioningCredential)
        assertFalse(store.state.value.shell.connect.provisioningBusy)
        assertTrue(sent.isEmpty())
        controller.actions.onCancelProvisioningCredential()
        assertFalse(store.state.value.shell.connect.needsProvisioningCredential)
        controller.actions.onProvisionTarget()
        runCurrent()
        assertTrue(store.state.value.shell.connect.needsProvisioningCredential)
        controller.close()
    }

    @Test
    fun provisioningHasOneOutstandingOfferAndATimeoutAllowsRecovery() = runTest {
        val sent = mutableListOf<app.naviamp.domain.connect.NaviampConnectEnvelope>()
        lateinit var session: NaviampConnectControllerSession
        var sequence = 0L
        val fixture = remoteFixture(providerSessions = SetupSourcePort("secret")) { envelope ->
            val ping = envelope.message as? app.naviamp.domain.connect.NaviampConnectPing
            if (ping == null) sent += envelope else session.receive(app.naviamp.domain.connect.NaviampConnectEnvelope(
                1, "session", ++sequence, message = app.naviamp.domain.connect.NaviampConnectPong(ping.sentAtEpochMillis)))
        }
        val (controller, store, connectedSession) = fixture
        session = connectedSession
        controller.actions.onProvisionTarget()
        controller.actions.onProvisionTarget()
        runCurrent()
        assertTrue(store.state.value.shell.connect.provisioningBusy)
        val request = sent.single().message as app.naviamp.domain.connect.NaviampConnectCommandRequest
        val offer = request.command as app.naviamp.domain.connect.NaviampConnectOfferConnectionProvisioning
        assertFalse(offer.initialSetup, "An adopted/trusted session has no initial setup grant")
        assertNotNull(offer.setupId)
        assertEquals("secret", offer.profile.password)
        advanceTimeBy(60_001)
        runCurrent()
        assertFalse(store.state.value.shell.connect.provisioningBusy)
        assertFalse(store.state.value.shell.connect.needsProvisioningCredential)
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.SetupTimedOut, store.state.value.shell.connect.statusMessage?.text)
        controller.close()
    }

    @Test
    fun disconnectCancelsCredentialLoadingWithoutPublishingIntoTheClosedSession() = runTest {
        val port = SetupSourcePort("secret", suspendExport = true)
        val (controller, store, _) = remoteFixture(providerSessions = port) { error("must not send") }
        controller.actions.onProvisionTarget()
        runCurrent()
        assertTrue(store.state.value.shell.connect.provisioningBusy)
        controller.actions.onStopControlling()
        runCurrent()
        assertTrue(port.cancelled)
        assertFalse(store.state.value.shell.connect.provisioningBusy)
        assertFalse(store.state.value.shell.connect.needsProvisioningCredential)
        assertNull(store.state.value.shell.connect.connectedTargetName)
        controller.close()
    }

    @Test fun companionTransferRequiresTargetSupportAndSendsTheIndependentAccount() = runTest {
        val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "companion-secret")
        for (supported in listOf(false, true)) {
            val sent = mutableListOf<app.naviamp.domain.connect.NaviampConnectEnvelope>()
            val (controller, store, _) = remoteFixture(providerSessions = SetupSourcePort("primary-secret", companion = companion),
                companionProvisioningSupported = supported) { sent += it }
            controller.actions.onProvisionTarget()
            runCurrent()
            if (supported) {
                val request = sent.single().message as app.naviamp.domain.connect.NaviampConnectCommandRequest
                val offer = request.command as app.naviamp.domain.connect.NaviampConnectOfferConnectionProvisioning
                assertEquals("companion-secret", offer.profile.aurralCompanion?.password)
                assertEquals("primary-secret", offer.profile.password)
            } else {
                assertTrue(sent.isEmpty(), "An older target must not silently receive only the primary connection")
                assertFalse(store.state.value.shell.connect.provisioningBusy)
            }
            controller.close()
        }
    }

    private fun kotlinx.coroutines.test.TestScope.remoteFixture(
        discovery: NaviampConnectDiscoveryEffect? = null,
        permissionSettings: app.naviamp.app.NaviampConnectPermissionSettingsEffect? = null,
        providerSessions: NaviampCoreProviderSessionPort? = null,
        companionProvisioningSupported: Boolean = false,
        sourceIdentity: () -> app.naviamp.domain.connect.NaviampConnectSourceIdentity? = { null },
        trackSelectionContext: (NaviampCoreCommand) -> app.naviamp.domain.connect.NaviampConnectPlaybackContext? = { null },
        savedPlaybackProfile: (app.naviamp.domain.playback.PlaybackProfileTarget) -> app.naviamp.domain.playback.PlaybackProfile? = { null },
        extraCapabilities: Set<app.naviamp.domain.connect.NaviampConnectCapability> = emptySet(),
        targetPlayingFrom: app.naviamp.domain.connect.NaviampConnectSourceIdentity? = null,
        send: suspend (app.naviamp.domain.connect.NaviampConnectEnvelope) -> Unit,
    ): Triple<NaviampCoreConnectController, NaviampCoreStateStore, NaviampConnectControllerSession> {
        var stored: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = stored
            override fun write(value: String) { stored = value }
        })
        val target = NaviampConnectDevice("tv", "TV", NaviampConnectDeviceRole.Target)
        trust.upsert(NaviampConnectTrustRecord("trusted-tv", target, "fingerprint", "public-key", 1L))
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(this, store, NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback), displayName = "Controller",
            identity = FakeIdentity, identityVerifier = FakeIdentityVerifier, transport = UnusedTransportFactory,
            pake = UnusedPakeFactory, cipher = UnusedCipherFactory, trust = trust,
            discovery = discovery, permissionSettings = permissionSettings,
            newOpaqueId = { "unused" }, newPairingCode = { "123456" }, nowEpochMillis = { testScheduler.currentTime },
        ), providerSessions = providerSessions, sourceIdentity = sourceIdentity,
            trackSelectionContext = trackSelectionContext, savedPlaybackProfile = savedPlaybackProfile)
        if (discovery != null) controller.actions.onConnectScreenVisibilityChanged(true)
        var next = 0
        val session = NaviampConnectControllerSession(NaviampConnectSessionTransport(send),
            NaviampConnectRequestIdFactory { "request-${++next}" })
        session.connect("session", 1, target, setOf(app.naviamp.domain.connect.NaviampConnectCapability.TransportControls,
                app.naviamp.domain.connect.NaviampConnectCapability.ConnectionProvisioning,
                app.naviamp.domain.connect.NaviampConnectCapability.CatalogPlayback) + extraCapabilities,
            NaviampConnectTargetSnapshot(0, target, emptySet(), sourceIdentity = targetPlayingFrom,
                playback = NaviampConnectPlaybackSnapshot(state = if (targetPlayingFrom == null)
                    NaviampConnectPlaybackState.Idle else NaviampConnectPlaybackState.Playing)))
        controller.adoptControllerSession(session, companionProvisioningSupported)
        return Triple(controller, store, session)
    }

    @Test
    fun openingConnectScreenStartsAndClosingStopsDiscovery() = runTest {
        val fixture = connectScreenFixture()
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        assertEquals(1, fixture.discovery.startCount)
        assertTrue(fixture.store.state.value.shell.connect.connectScreenVisible)
        fixture.controller.actions.onConnectScreenVisibilityChanged(false)
        assertTrue(fixture.discovery.stopCount >= 1)
        assertFalse(fixture.store.state.value.shell.connect.connectScreenVisible)
        fixture.controller.close()
    }

    @Test
    fun closingConnectScreenKeepsDiscoveryForAPendingTrustedReconnect() = runTest {
        val fixture = connectScreenFixture(trustedTv = true)
        fixture.controller.actions.onTrustedDeviceSelected(fixture.store.state.value.shell.connect.trustedDevices.single())
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        val stops = fixture.discovery.stopCount
        fixture.controller.actions.onConnectScreenVisibilityChanged(false)
        assertEquals(stops, fixture.discovery.stopCount, "A pending trusted reconnect still needs discovery")
        fixture.controller.close()
    }

    @Test
    fun sixthDigitSubmitsToTheOnlyDeviceShowingACode() = runTest {
        val fixture = connectScreenFixture()
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        fixture.resolve("Living Room", "192.0.2.10", "tv-fp", pairable = true)
        fixture.resolve("Kitchen", "192.0.2.11", "kitchen-fp", pairable = false)
        runCurrent()
        assertEquals(listOf("Living Room"), fixture.store.state.value.shell.connect.discoveredTargets.map { it.displayName })
        fixture.controller.actions.onPairingCodeChanged("12345")
        runCurrent()
        assertTrue(fixture.attempts.isEmpty())
        fixture.controller.actions.onPairingCodeChanged("123456")
        runCurrent()
        assertEquals(listOf("192.0.2.10" to 42_425), fixture.attempts)
        fixture.controller.close()
    }

    @Test
    fun aTypedCodeThatCannotReachItsDeviceDoesNotSayTheCodeIsWrong() = runTest {
        val fixture = connectScreenFixture()
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        fixture.resolve("Living Room", "192.0.2.10", "tv-fp", pairable = true)
        runCurrent()
        fixture.controller.actions.onPairingCodeChanged("123456")
        runCurrent()
        assertEquals(listOf("192.0.2.10" to 42_425), fixture.attempts)
        // The socket never opened, so the device never saw the code; asking to recheck it would mislead.
        assertEquals(
            app.naviamp.ui.NaviampConnectStatusText.DeviceNoLongerAvailable,
            fixture.store.state.value.shell.connect.statusMessage?.text,
        )
        fixture.controller.close()
    }

    @Test
    fun codeTypedBeforeDiscoveryWaitsForTheDevice() = runTest {
        val fixture = connectScreenFixture()
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        fixture.controller.actions.onPairingCodeChanged("123456")
        advanceTimeBy(2_000L)
        runCurrent()
        assertTrue(fixture.attempts.isEmpty())
        fixture.resolve("Living Room", "192.0.2.10", "tv-fp", pairable = true)
        runCurrent()
        assertEquals(listOf("192.0.2.10" to 42_425), fixture.attempts)
        fixture.controller.close()
    }

    @Test
    fun codeTypedWithNoDeviceShowingACodeReportsItAfterWaiting() = runTest {
        val fixture = connectScreenFixture()
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        fixture.controller.actions.onPairingCodeChanged("123456")
        advanceTimeBy(5_001L)
        runCurrent()
        assertTrue(fixture.attempts.isEmpty())
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.NoDeviceShowingACode,
            fixture.store.state.value.shell.connect.statusMessage?.text)
        fixture.controller.close()
    }

    @Test
    fun multipleDevicesShowingCodesRequireAChoice() = runTest {
        val fixture = connectScreenFixture()
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        fixture.resolve("Living Room", "192.0.2.10", "tv-fp", pairable = true)
        fixture.resolve("Bedroom", "192.0.2.12", "bedroom-fp", pairable = true)
        runCurrent()
        fixture.controller.actions.onPairingCodeChanged("123456")
        runCurrent()
        assertTrue(fixture.attempts.isEmpty())
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.ChooseTheDeviceShowingThisCode,
            fixture.store.state.value.shell.connect.statusMessage?.text)
        assertEquals("123456", fixture.store.state.value.shell.connect.enteredPairingCode)
        fixture.controller.actions.onTargetSelected(
            fixture.store.state.value.shell.connect.discoveredTargets.single { it.displayName == "Bedroom" })
        runCurrent()
        assertEquals(listOf("192.0.2.12" to 42_425), fixture.attempts)
        fixture.controller.close()
    }

    @Test
    fun aRequestArrivingAfterExpiryKeepsAcceptingConnectionsAndShowsANewCode() = runTest {
        var wallClock = 1_000L
        val listener = QueuedListener(42425)
        val store = NaviampCoreStateStore()
        val codes = sequenceOf("111111", "222222").iterator()
        val controller = targetController(
            listener = listener,
            store = store,
            nowEpochMillis = { wallClock },
            pairingHelloTimeoutMillis = 1_000L,
            pairingLifetimeMillis = 10_000L,
            newPairingCode = codes::next,
        )
        controller.actions.onStartPairingMode()
        runCurrent()
        assertEquals("111111", store.state.value.shell.connect.pairingCode)
        wallClock = 20_000L // The wall clock jumped past expiry before the expiry job ran.
        listener.connections.trySend(ScriptedConnection(app.naviamp.domain.connect.NaviampConnectEnvelope(
            protocolVersion = 1,
            sequence = 0,
            message = app.naviamp.domain.connect.NaviampConnectHello(
                device = NaviampConnectDevice("late", "Late phone", NaviampConnectDeviceRole.Controller),
                identity = app.naviamp.domain.connect.NaviampConnectPublicIdentity("late", "late-fp", "late-key"),
                protocolRange = NaviampConnectProtocolRange(),
                capabilities = emptySet(),
            ),
        )))
        runCurrent()
        val next = ClosedConnection()
        listener.connections.trySend(next)
        runCurrent()
        assertTrue(next.closed, "The listener must keep accepting after a late request")
        assertEquals("222222", store.state.value.shell.connect.pairingCode)
        controller.close()
    }

    @Test
    fun typingACodeStopsAutomaticReconnectToAnotherDevice() = runTest {
        val fixture = connectScreenFixture(trustedTv = true)
        fixture.controller.actions.onTrustedDeviceSelected(fixture.store.state.value.shell.connect.trustedDevices.single())
        fixture.resolve("Living Room", "192.0.2.10", "tv-fp", pairable = false)
        runCurrent()
        advanceTimeBy(100L)
        runCurrent()
        assertTrue(fixture.attempts.any { it.first == "192.0.2.10" }, "The selected TV is being reconnected")
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        fixture.resolve("Bedroom", "192.0.2.12", "bedroom-fp", pairable = true)
        runCurrent()
        fixture.controller.actions.onPairingCodeChanged("123456")
        runCurrent()
        fixture.attempts.clear()
        advanceTimeBy(6_000L)
        runCurrent()
        assertTrue(fixture.attempts.none { it.first == "192.0.2.10" }, "Entering a code for another device stops the old reconnect")
        fixture.controller.close()
    }

    @Test
    fun theOneDeviceAnnouncingACodeIsChosenOverOlderDevices() = runTest {
        val fixture = connectScreenFixture()
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        fixture.resolve("Living Room", "192.0.2.10", "tv-fp", pairable = true)
        fixture.resolveLegacy("Old Bedroom TV", "192.0.2.13", "old-fp")
        runCurrent()
        assertEquals(2, fixture.store.state.value.shell.connect.discoveredTargets.size)
        fixture.controller.actions.onPairingCodeChanged("123456")
        runCurrent()
        assertEquals(listOf("192.0.2.10" to 42_425), fixture.attempts)
        fixture.controller.close()
    }

    @Test
    fun aCodeIsNeverSentToAnOlderDeviceWithoutATap() = runTest {
        val fixture = connectScreenFixture()
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        // The device showing the code is briefly missing; only an older device is listed.
        fixture.resolveLegacy("Old Bedroom TV", "192.0.2.13", "old-fp")
        runCurrent()
        fixture.controller.actions.onPairingCodeChanged("123456")
        advanceTimeBy(5_001L)
        runCurrent()
        assertTrue(fixture.attempts.isEmpty(), "An older device cannot say it shows this code")
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.ChooseTheDeviceShowingThisCode,
            fixture.store.state.value.shell.connect.statusMessage?.text)
        fixture.controller.actions.onTargetSelected(fixture.store.state.value.shell.connect.discoveredTargets.single())
        runCurrent()
        assertEquals(listOf("192.0.2.13" to 42_425), fixture.attempts, "Tapping it sends the code")
        fixture.controller.close()
    }

    @Test
    fun theDeviceShowingTheCodeIsUsedOnceItReappears() = runTest {
        val fixture = connectScreenFixture()
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        fixture.resolveLegacy("Old Bedroom TV", "192.0.2.13", "old-fp")
        runCurrent()
        fixture.controller.actions.onPairingCodeChanged("123456")
        runCurrent()
        fixture.resolve("Living Room", "192.0.2.10", "tv-fp", pairable = true)
        runCurrent()
        assertEquals(listOf("192.0.2.10" to 42_425), fixture.attempts)
        fixture.controller.close()
    }

    @Test
    fun aTrustedDeviceWhoseSecretCannotBeReadAsksForANewCode() = runTest {
        val fixture = connectScreenFixture(trustedTv = true, readableCredential = false)
        val device = fixture.store.state.value.shell.connect.trustedDevices.single()
        fixture.controller.actions.onManualTrustedEndpointSelected(device, "192.0.2.10:42425")
        runCurrent()
        assertTrue(fixture.attempts.isEmpty())
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.ConnectAgainWithANewCode,
            fixture.store.state.value.shell.connect.statusMessage?.text)
        fixture.controller.close()
    }

    @Test
    fun closingTheConnectPanelClearsTheSearchingStatus() = runTest {
        val fixture = connectScreenFixture()
        fixture.controller.actions.onConnectScreenVisibilityChanged(true)
        assertEquals(app.naviamp.ui.NaviampConnectStatusText.SearchingThisLocalNetwork,
            fixture.store.state.value.shell.connect.statusMessage?.text)
        fixture.controller.actions.onConnectScreenVisibilityChanged(false)
        assertNull(fixture.store.state.value.shell.connect.statusMessage)
        fixture.controller.close()
    }

    @Test
    fun closingThePanelWhileTheIdentityLoadsStartsNoOffer() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val identity = object : NaviampConnectDeviceIdentityEffect {
            override fun loadOrCreate(): NaviampConnectDeviceIdentity {
                kotlinx.coroutines.runBlocking { gate.await() }
                return FakeIdentity.loadOrCreate()
            }
            override fun sign(payload: ByteArray) = byteArrayOf(1)
        }
        val store = NaviampCoreStateStore()
        val listeners = mutableListOf<WaitingListener>()
        val identityDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val controller = secureStorageFixture(this, store, identity, identityDispatcher, listeners) { testScheduler.currentTime }
        controller.actions.onStartPairingMode()
        controller.actions.onStopPairingMode()
        gate.complete(Unit)
        runCurrent()
        assertTrue(listeners.isEmpty(), "A panel closed before the identity loaded must not start an offer")
        assertNull(store.state.value.shell.connect.pairingCode)
        controller.close()
    }

    @Test
    fun retryingSecureStorageShowsTheCodeForTheStillOpenPanel() = runTest {
        var locked = true
        val identity = object : NaviampConnectDeviceIdentityEffect {
            override fun loadOrCreate(): NaviampConnectDeviceIdentity {
                if (locked) throw IllegalStateException("locked")
                return FakeIdentity.loadOrCreate()
            }
            override fun sign(payload: ByteArray) = byteArrayOf(1)
        }
        val store = NaviampCoreStateStore()
        val listeners = mutableListOf<WaitingListener>()
        val controller = secureStorageFixture(this, store, identity, kotlinx.coroutines.Dispatchers.Unconfined, listeners) {
            testScheduler.currentTime
        }
        runCurrent()
        controller.actions.onStartPairingMode()
        runCurrent()
        locked = false
        controller.actions.onRetryConnection()
        runCurrent()
        assertEquals("123456", store.state.value.shell.connect.pairingCode)
        controller.close()
    }

    @Test
    fun aValidRequestJustAfterExpiryStillLeavesANewCode() = runTest {
        var wallClock = 1_000L
        val listener = QueuedListener(42425)
        val store = NaviampCoreStateStore()
        val codes = sequenceOf("111111", "222222").iterator()
        val controller = targetController(
            listener = listener, store = store, nowEpochMillis = { wallClock },
            pairingHelloTimeoutMillis = 1_000L, pairingLifetimeMillis = 10_000L, newPairingCode = codes::next,
        )
        controller.actions.onStartPairingMode()
        runCurrent()
        wallClock = 20_000L
        listener.connections.trySend(ScriptedConnection(app.naviamp.domain.connect.NaviampConnectEnvelope(
            protocolVersion = 1, sequence = 0,
            message = app.naviamp.domain.connect.NaviampConnectHello(
                device = NaviampConnectDevice("late", "Late phone", NaviampConnectDeviceRole.Controller),
                // FakeIdentityVerifier fingerprints every key as "fingerprint": this hello is valid.
                identity = app.naviamp.domain.connect.NaviampConnectPublicIdentity("late", "fingerprint", "late-key"),
                protocolRange = NaviampConnectProtocolRange(),
                capabilities = emptySet(),
            ),
        )))
        runCurrent()
        assertEquals("222222", store.state.value.shell.connect.pairingCode)
        controller.close()
    }

    @Test
    fun aStalledHandshakeReleasesCodeEntry() = runTest {
        val stalled = StalledConnection()
        val discovery = RecordingDiscoveryEffect()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(this, store, NaviampCoreConnectServices(
            networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback),
            displayName = "Pixel", identity = FakeIdentity, identityVerifier = FakeIdentityVerifier,
            transport = object : NaviampConnectTransportFactory {
                override suspend fun connect(host: String, port: Int): NaviampConnectTransportConnection = stalled
                override fun listen(port: Int): NaviampConnectTransportListener = error("unused")
            },
            pake = UnusedPakeFactory, cipher = UnusedCipherFactory,
            trust = NaviampConnectTrustRepository(NaviampConnectTrustStorageEffect {}), discovery = discovery,
            newOpaqueId = { "opaque" }, newPairingCode = { "123456" },
            nowEpochMillis = { testScheduler.currentTime + 1_000L }, pairingHandshakeTimeoutMillis = 1_000L,
        ))
        controller.actions.onConnectScreenVisibilityChanged(true)
        discovery.listener.onServiceResolved(NaviampConnectResolvedService(
            serviceName = "Living Room", addresses = listOf("192.0.2.10"), port = 42_425,
            textAttributes = NaviampConnectDiscoveryMetadata.encode(NaviampConnectAdvertisement(
                instanceId = "tv-instance", displayName = "Living Room", protocolRange = NaviampConnectProtocolRange(),
                capabilities = emptySet(), port = 42_425, identityFingerprint = "tv-fp", expiresAtEpochMillis = Long.MAX_VALUE,
            )),
        ))
        runCurrent()
        controller.actions.onPairingCodeChanged("123456")
        runCurrent()
        assertTrue(store.state.value.shell.connect.codeEntryBusy)
        advanceTimeBy(1_001L)
        runCurrent()
        assertFalse(store.state.value.shell.connect.codeEntryBusy, "A peer that stops responding must not block code entry")
        assertTrue(stalled.closed)
        controller.close()
    }

    @Test
    fun backgroundStopsAdvertisingButKeepsTheListener() = runTest {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "tv", network)
        val tv = connectPeer("tv", "phone", network, configure = playbackTargetOnly)
        try {
            runCurrent()
            // A control session records the TV's endpoint; then the phone stops controlling it.
            phone.connectActions.onTrustedDeviceSelected(phone.trustedDevice("tv"))
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            phone.connectActions.onStopControlling()
            runCurrent()
            assertNotNull(network.advertisement("tv"), "A trusted TV in use advertises")

            tv.onAppForegroundChanged(false)
            runCurrent()

            assertNull(network.advertisement("tv"), "Out of use, the TV withdraws its DNS-SD registration")
            assertEquals(1, network.advertisingStops["tv"])
            val before = network.connectCount
            phone.connectActions.onTrustedDeviceSelected(phone.trustedDevice("tv"))
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName,
                "The listener stays open, so a trusted controller resumes at the last known address")
            assertEquals(before + 1, network.connectCount)
            assertEquals(42424, network.connectedPorts.last())
            assertNotNull(network.advertisement("tv"), "A live session puts the TV back in use")

            phone.connectActions.onStopControlling()
            runCurrent()
            assertNull(network.advertisement("tv"), "The session ended while the TV is still in the background")
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun playingInTheBackgroundKeepsAdvertising() = runTest {
        val network = ConnectTestNetwork()
        val tv = connectPeer("tv", "phone", network, configure = playbackTargetOnly)
        try {
            runCurrent()
            tv.playLocally("Song", app.naviamp.domain.playback.PlaybackState.Playing)
            runCurrent()
            tv.onAppForegroundChanged(false)
            runCurrent()
            assertNotNull(network.advertisement("tv"), "Playing in the background is still in use")
            assertNull(network.advertisingStops["tv"])

            tv.playLocally("Next song", app.naviamp.domain.playback.PlaybackState.Loading)
            runCurrent()
            assertNotNull(network.advertisement("tv"), "Loading the next track does not withdraw presence")
            assertNull(network.advertisingStops["tv"])

            tv.playLocally("Next song", app.naviamp.domain.playback.PlaybackState.Paused)
            runCurrent()
            assertNull(network.advertisement("tv"), "Paused in the background is out of use")
        } finally { tv.close(); runCurrent() }
    }

    @Test
    fun aLaunchWithoutUiStaysUndiscoverableUntilItIsInUse() = runTest {
        val network = ConnectTestNetwork()
        // A playback service starts the app with no Activity, so nothing reports the foreground.
        val tv = connectPeer("tv", "phone", network, configure = { services ->
            playbackTargetOnly(services).copy(initiallyForeground = false)
        })
        try {
            runCurrent()
            assertNull(network.advertisement("tv"), "A trusted, idle device launched without UI does not advertise")

            tv.playLocally("Song", app.naviamp.domain.playback.PlaybackState.Playing)
            runCurrent()
            assertNotNull(network.advertisement("tv"), "Playing puts it in use")
            tv.playLocally("Song", app.naviamp.domain.playback.PlaybackState.Paused)
            runCurrent()
            assertNull(network.advertisement("tv"))

            tv.onAppForegroundChanged(true)
            runCurrent()
            assertNotNull(network.advertisement("tv"), "Its UI starting puts it in use")
        } finally { tv.close(); runCurrent() }
    }

    @Test
    fun returningToTheForegroundRegistersTheSamePresenceAgain() = runTest {
        val network = ConnectTestNetwork()
        val tv = connectPeer("tv", "phone", network, configure = playbackTargetOnly)
        try {
            runCurrent()
            val registered = assertNotNull(network.advertisement("tv"))
            val starts = network.advertisingStarts.getValue("tv")
            tv.onAppForegroundChanged(false)
            runCurrent()
            assertNull(network.advertisement("tv"))

            tv.onAppForegroundChanged(true)
            runCurrent()

            val restored = assertNotNull(network.advertisement("tv"), "The foreground puts the TV back in use")
            assertEquals(registered.instanceId, restored.instanceId)
            assertEquals(registered.port, restored.port)
            assertEquals(starts + 1, network.advertisingStarts.getValue("tv"))
            tv.onAppForegroundChanged(true)
            runCurrent()
            assertEquals(starts + 1, network.advertisingStarts.getValue("tv"), "An unchanged state registers nothing")
        } finally { tv.close(); runCurrent() }
    }

    @Test
    fun aVisibleCodeKeepsAdvertisingInTheBackground() = runTest {
        val network = ConnectTestNetwork()
        val tv = connectPeer("tv", "phone", network, configure = playbackTargetOnly)
        try {
            runCurrent()
            tv.connectActions.onStartPairingMode()
            runCurrent()
            tv.onAppForegroundChanged(false)
            runCurrent()
            assertTrue(assertNotNull(network.advertisement("tv"), "A shown code keeps the TV in use").pairable)
            assertNotNull(tv.state.value.shell.connect.pairingCode)

            tv.connectActions.onStopPairingMode()
            runCurrent()
            assertNull(network.advertisement("tv"), "Hiding the code in the background withdraws presence")
        } finally { tv.close(); runCurrent() }
    }

    @Test
    fun aDeviceNothingTrustsIsNotRegisteredAgainOnReturn() = runTest {
        val network = ConnectTestNetwork()
        val tv = connectPeer("tv", "phone", network, configure = playbackTargetOnly)
        try {
            runCurrent()
            assertNotNull(network.advertisement("tv"))
            tv.connectActions.onForgetTrustedDevice(tv.trustedDevice("phone").deviceId)
            runCurrent()
            assertTrue(tv.state.value.shell.connect.trustedDevices.isEmpty())

            tv.onAppForegroundChanged(false)
            runCurrent()
            tv.onAppForegroundChanged(true)
            runCurrent()
            tv.playLocally("Song", app.naviamp.domain.playback.PlaybackState.Playing)
            runCurrent()

            assertNull(network.advertisement("tv"), "Presence is only for trusted devices or a shown code")
        } finally { tv.close(); runCurrent() }
    }

    private val playbackTargetOnly = { services: NaviampCoreConnectServices ->
        services.copy(deviceCapabilities = NaviampCorePlaybackTargetConnectCapabilities)
    }

    private val NaviampCore.connectActions: app.naviamp.ui.NaviampConnectSettingsActions
        get() = actions.shell.connectActions!!

    private fun NaviampCore.trustedDevice(name: String): app.naviamp.ui.NaviampConnectTrustedDeviceUi =
        state.value.shell.connect.trustedDevices.first { it.displayName == name }

    private fun NaviampCore.playLocally(title: String, state: app.naviamp.domain.playback.PlaybackState) {
        val track = app.naviamp.domain.Track(id = app.naviamp.domain.TrackId(title), title = title, artistName = "Singer",
            albumTitle = "Album", durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null)
        updateLivePlayback {
            it.copy(currentTrack = track, queue = app.naviamp.domain.queue.PlaybackQueue(listOf(track), 0), playbackState = state)
        }
    }

    private class ConnectScreenFixture(
        val controller: NaviampCoreConnectController,
        val store: NaviampCoreStateStore,
        val discovery: RecordingDiscoveryEffect,
        val attempts: MutableList<Pair<String, Int>>,
    ) {
        /** A protocol-v1 device: its TXT has no "showing a code" flag at all. */
        fun resolveLegacy(name: String, address: String, fingerprint: String) {
            discovery.listener.onServiceResolved(NaviampConnectResolvedService(
                serviceName = name, addresses = listOf(address), port = 42_425,
                textAttributes = NaviampConnectDiscoveryMetadata.encode(NaviampConnectAdvertisement(
                    instanceId = "$fingerprint-instance", displayName = name,
                    protocolRange = NaviampConnectProtocolRange(), capabilities = emptySet(), port = 42_425,
                    identityFingerprint = fingerprint, expiresAtEpochMillis = Long.MAX_VALUE,
                )) - "code",
            ))
        }

        fun resolve(name: String, address: String, fingerprint: String, pairable: Boolean) {
            discovery.listener.onServiceResolved(NaviampConnectResolvedService(
                serviceName = name, addresses = listOf(address), port = 42_425,
                textAttributes = NaviampConnectDiscoveryMetadata.encode(NaviampConnectAdvertisement(
                    instanceId = "$fingerprint-instance", displayName = name,
                    protocolRange = NaviampConnectProtocolRange(), capabilities = emptySet(), port = 42_425,
                    identityFingerprint = fingerprint, expiresAtEpochMillis = Long.MAX_VALUE, pairable = pairable,
                )),
            ))
        }
    }

    private fun kotlinx.coroutines.test.TestScope.connectScreenFixture(
        trustedTv: Boolean = false,
        readableCredential: Boolean = true,
    ): ConnectScreenFixture {
        var storedTrust: String? = null
        val trust = NaviampConnectTrustRepository(object : NaviampConnectTrustStorageEffect {
            override fun read() = storedTrust
            override fun write(value: String) { storedTrust = value }
        })
        if (trustedTv) trust.upsert(NaviampConnectTrustRecord("trusted-tv",
            NaviampConnectDevice("tv", "Living Room", NaviampConnectDeviceRole.Target), "tv-fp", "tv-key", 1L))
        val discovery = RecordingDiscoveryEffect()
        val attempts = mutableListOf<Pair<String, Int>>()
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectController(this, store, NaviampCoreConnectServices(
            networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            deviceCapabilities = setOf(NaviampConnectDeviceCapability.ControlPlayback),
            displayName = "Pixel", identity = FakeIdentity, identityVerifier = FakeIdentityVerifier,
            transport = object : NaviampConnectTransportFactory {
                override suspend fun connect(host: String, port: Int): NaviampConnectTransportConnection {
                    attempts += host to port
                    error("unreachable")
                }
                override fun listen(port: Int): NaviampConnectTransportListener = error("unused")
            },
            pake = UnusedPakeFactory, cipher = UnusedCipherFactory, trust = trust,
            credentials = app.naviamp.app.NaviampConnectSessionCredentialRepository(
                object : app.naviamp.app.NaviampConnectSessionCredentialStorageEffect {
                    override fun read(peerDeviceId: String) = byteArrayOf(1, 2, 3).takeIf { readableCredential }
                    override fun write(peerDeviceId: String, value: ByteArray) = Unit
                    override fun remove(peerDeviceId: String) = Unit
                    override fun contains(peerDeviceId: String) = true
                },
            ),
            discovery = discovery,
            newOpaqueId = { "opaque" }, newPairingCode = { "123456" },
            nowEpochMillis = { testScheduler.currentTime + 1_000L },
        ))
        return ConnectScreenFixture(controller, store, discovery, attempts)
    }

    private fun CoroutineScope.targetController(
        listener: NaviampConnectTransportListener,
        store: NaviampCoreStateStore,
        nowEpochMillis: () -> Long,
        pairingHelloTimeoutMillis: Long,
        pairingLifetimeMillis: Long,
        newPairingCode: () -> String = { "123456" },
        trust: NaviampConnectTrustRepository = NaviampConnectTrustRepository(NaviampConnectTrustStorageEffect {}),
        advertising: NaviampConnectAdvertisingEffect = RecordingAdvertisingEffect(),
    ) = NaviampCoreConnectController(
        scope = this,
        stateStore = store,
        services = NaviampCoreConnectServices(
                networkDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            deviceCapabilities = NaviampCorePlaybackTargetConnectCapabilities,
            displayName = "Living Room TV",
            identity = FakeIdentity,
            identityVerifier = FakeIdentityVerifier,
            transport = object : NaviampConnectTransportFactory {
                override suspend fun connect(host: String, port: Int) = error("unused")
                override fun listen(port: Int) = listener
            },
            pake = UnusedPakeFactory,
            cipher = UnusedCipherFactory,
            trust = trust,
            advertising = advertising,
            newOpaqueId = generateSequence(0) { it + 1 }.map { "opaque-$it" }.iterator()::next,
            newPairingCode = newPairingCode,
            nowEpochMillis = nowEpochMillis,
            pairingLifetimeMillis = pairingLifetimeMillis,
            pairingHelloTimeoutMillis = pairingHelloTimeoutMillis,
        ),
    )
}

private class RecordingAdvertisingEffect : NaviampConnectAdvertisingEffect {
    var service: NaviampConnectRegistrationService? = null

    override fun start(
        service: NaviampConnectRegistrationService,
        listener: NaviampConnectAdvertisingListener,
    ): NaviampConnectAdvertisingStartResult {
        this.service = service
        listener.onServiceRegistered(service.serviceName)
        return NaviampConnectAdvertisingStartResult.Started
    }

    override fun stop() = Unit
}

private class PortRecordingTransport(
    private val busyPorts: Set<Int>,
    private val portForZero: Int,
) : NaviampConnectTransportFactory {
    val requestedPorts = mutableListOf<Int>()
    override suspend fun connect(host: String, port: Int) = error("unused")
    override fun listen(port: Int): NaviampConnectTransportListener {
        requestedPorts += port
        if (port in busyPorts) error("Address already in use")
        return WaitingListener(if (port == 0) portForZero else port, listOf("192.168.1.20"))
    }
}

private class WaitingListener(
    override val port: Int,
    private val addresses: List<String> = emptyList(),
) : NaviampConnectTransportListener {
    var closed = false
    override fun localAddresses(): List<String> = addresses
    override suspend fun accept(): NaviampConnectTransportConnection = awaitCancellation()
    override fun close() { closed = true }
}

private class QueuedListener(override val port: Int) : NaviampConnectTransportListener {
    val connections = Channel<NaviampConnectTransportConnection>(Channel.UNLIMITED)
    var acceptCount = 0
    var closed = false

    override suspend fun accept(): NaviampConnectTransportConnection {
        acceptCount += 1
        return connections.receive()
    }

    override fun close() {
        closed = true
        connections.close()
    }
}

private class StalledConnection : NaviampConnectTransportConnection {
    override val remoteAddress = "stalled.test"
    var closed = false

    override suspend fun send(frame: ByteArray) = Unit
    override suspend fun receive(): ByteArray? = awaitCancellation()
    override fun close() { closed = true }
}

private class ScriptedConnection(envelope: app.naviamp.domain.connect.NaviampConnectEnvelope) : NaviampConnectTransportConnection {
    override val remoteAddress = "scripted.test"
    var closed = false
    private val frames = ArrayDeque(listOf(app.naviamp.app.NaviampConnectTransportPacketCodec.encode(
        app.naviamp.app.NaviampConnectTransportPacket.Plaintext(envelope))))

    override suspend fun send(frame: ByteArray) = Unit
    override suspend fun receive(): ByteArray? = if (closed) null else frames.removeFirstOrNull() ?: awaitCancellation()
    override fun close() { closed = true }
}

private class ClosedConnection : NaviampConnectTransportConnection {
    override val remoteAddress = "closed.test"
    var closed = false

    override suspend fun send(frame: ByteArray) = Unit
    override suspend fun receive(): ByteArray? = null
    override fun close() { closed = true }
}

private class RecordingDiscoveryEffect : NaviampConnectDiscoveryEffect {
    lateinit var listener: NaviampConnectDiscoveryListener
    var startCount = 0
    var stopCount = 0

    override fun start(listener: NaviampConnectDiscoveryListener): NaviampConnectDiscoveryStartResult {
        this.listener = listener
        startCount += 1
        return NaviampConnectDiscoveryStartResult.Started
    }

    override fun stop() {
        stopCount += 1
    }
}

internal object UnusedTransportFactory : NaviampConnectTransportFactory {
    override suspend fun connect(host: String, port: Int): NaviampConnectTransportConnection = error("unused")
    override fun listen(port: Int): NaviampConnectTransportListener = error("unused")
}

internal object FakeIdentity : NaviampConnectDeviceIdentityEffect {
    override fun loadOrCreate() = NaviampConnectDeviceIdentity("target-id", "fingerprint", "public-key")
    override fun sign(payload: ByteArray) = byteArrayOf(1)
}

private const val LinkableFingerprint = "abababababababababababababababababababababababababababababababab"

private object LinkableIdentity : NaviampConnectDeviceIdentityEffect {
    override fun loadOrCreate() = NaviampConnectDeviceIdentity("target-id", LinkableFingerprint, "public-key")
    override fun sign(payload: ByteArray) = byteArrayOf(1)
}

private object LinkableIdentityVerifier : NaviampConnectIdentityVerifier {
    override fun fingerprint(publicKeyBase64: String) = LinkableFingerprint
    override fun verify(publicKeyBase64: String, payload: ByteArray, signature: ByteArray) = true
}

internal object FakeIdentityVerifier : NaviampConnectIdentityVerifier {
    override fun fingerprint(publicKeyBase64: String) = "fingerprint"
    override fun verify(publicKeyBase64: String, payload: ByteArray, signature: ByteArray) = true
}

internal object UnusedPakeFactory : NaviampConnectPakeFactory {
    override fun create(
        pairingSessionId: String,
        protocolVersion: Int,
        localRole: NaviampConnectPakeRole,
        localDeviceId: String,
        remoteDeviceId: String,
        pairingCode: CharArray,
    ): NaviampConnectPakeSession = error("unused")
}

internal object UnusedCipherFactory : NaviampConnectAuthenticatedCipherFactory {
    override fun create(
        sessionSecret: NaviampConnectSessionSecret,
        role: NaviampConnectPakeRole,
        protocolVersion: Int,
        sessionId: String,
    ): NaviampConnectAuthenticatedCipher = error("unused")
}

private class SetupSourcePort(private val password: String, private val suspendExport: Boolean = false,
    private val companion: app.naviamp.domain.source.AurralCompanion? = null) : NaviampCoreProviderSessionPort {
    var cancelled = false
    override fun currentSourceId() = "source"
    override suspend fun currentProvisioningConnection(): NaviampCoreEditableConnection {
        if (suspendExport) try { awaitCancellation() } finally { cancelled = true }
        return editableConnection("source")
    }
    override suspend fun editableConnection(id: String) = NaviampCoreEditableConnection(
        app.naviamp.domain.settings.ConnectionFormState(serverUrl = "https://fixture.invalid", username = "fixture", password = password,
            aurralCompanion = companion))
    override suspend fun connect(request: NaviampCoreConnectionRequest, plan: app.naviamp.app.NaviampConnectionAttemptPlan): NaviampCoreConnectedSession = error("unused")
    override suspend fun deleteConnection(id: String) = NaviampCoreConnectionInventory()
    override suspend fun smartPlaylistProvider(password: String?) = null
    override suspend fun refreshActiveSession() = true
    override suspend fun persistActiveSession() = Unit
    override suspend fun clearActiveSession() = Unit
}
