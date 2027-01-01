package app.naviamp.presentation
import app.naviamp.ui.NaviampConnectStatusMessage
import app.naviamp.ui.NaviampConnectStatusText

import app.naviamp.app.NaviampConnectAdvertisingController
import app.naviamp.app.NaviampConnectAdvertisingEffect
import app.naviamp.app.NaviampConnectAdvertisingStatus
import app.naviamp.app.NaviampConnectAuthenticatedCipherFactory
import app.naviamp.app.NaviampConnectAuthenticatedSession
import app.naviamp.app.NaviampConnectControllerSession
import app.naviamp.app.NaviampConnectDeviceIdentity
import app.naviamp.app.NaviampConnectDeviceIdentityEffect
import app.naviamp.app.NaviampConnectDiscoveredTarget
import app.naviamp.app.NaviampConnectDiscoveryController
import app.naviamp.app.NaviampConnectDiscoveryEffect
import app.naviamp.app.NaviampConnectDiscoveryProblem
import app.naviamp.app.NaviampConnectDiscoveryStatus
import app.naviamp.app.NaviampConnectIdentityVerifier
import app.naviamp.app.NaviampConnectPakeFactory
import app.naviamp.app.NaviampConnectPairingRuntimeResult
import app.naviamp.app.NaviampConnectPlaybackDestination
import app.naviamp.app.NaviampConnectPlaybackDestinationController
import app.naviamp.app.NaviampPlaybackOutputSelectionController
import app.naviamp.app.NaviampConnectRemoteOutputStatus
import app.naviamp.app.NaviampConnectPendingTargetPairing
import app.naviamp.app.NaviampConnectTargetPairingRequestResult
import app.naviamp.app.NaviampConnectTargetPairingRuntime
import app.naviamp.app.NaviampConnectTargetSession
import app.naviamp.app.NaviampConnectSessionTransport
import app.naviamp.app.NaviampConnectTransportFactory
import app.naviamp.app.NaviampConnectTransportConnection
import app.naviamp.app.NaviampConnectTransportListener
import app.naviamp.app.NaviampConnectTrustRepository
import app.naviamp.app.NaviampConnectControllerPairingRuntime
import app.naviamp.app.NaviampLivePlaybackState
import app.naviamp.app.receivePlaintext
import app.naviamp.domain.connect.NaviampConnectAdvertisement
import app.naviamp.domain.connect.NaviampConnectCapability
import app.naviamp.domain.connect.NaviampConnectHandoffQueue
import app.naviamp.domain.connect.NaviampConnectOfferConnectionProvisioning
import app.naviamp.domain.connect.NaviampConnectPause
import app.naviamp.domain.connect.NaviampConnectPlay
import app.naviamp.domain.connect.NaviampConnectDevice
import app.naviamp.domain.connect.NaviampConnectDeviceCapability
import app.naviamp.domain.connect.NaviampConnectDeviceRole
import app.naviamp.domain.connect.NaviampConnectErrorCode
import app.naviamp.domain.connect.NaviampConnectProtocolRange
import app.naviamp.domain.connect.NaviampConnectManualEndpoint
import app.naviamp.domain.connect.parseNaviampConnectManualEndpoint
import app.naviamp.domain.connect.NaviampConnectTargetPairingController
import app.naviamp.domain.connect.NaviampConnectTrustRecord
import app.naviamp.domain.connect.NaviampConnectTrustedEndpoint
import app.naviamp.domain.connect.visibleDisplayName
import app.naviamp.domain.connect.NaviampConnectSourceIdentity
import app.naviamp.domain.connect.NaviampConnectTargetSnapshot
import app.naviamp.domain.connect.NaviampConnectWelcome
import app.naviamp.domain.connect.NaviampConnectNext
import app.naviamp.domain.connect.NaviampConnectPrevious
import app.naviamp.domain.connect.NaviampConnectTogglePlayPause
import app.naviamp.ui.NaviampConnectDiscoveredTargetUi
import app.naviamp.ui.NaviampConnectPairingUiPhase
import app.naviamp.ui.NaviampConnectPlaybackDestinationUiStatus
import app.naviamp.ui.NaviampConnectSettingsActions
import app.naviamp.ui.NaviampConnectSettingsUi
import app.naviamp.ui.NaviampConnectSourceMismatchUi
import app.naviamp.ui.NaviampConnectTrustedDeviceUi
import app.naviamp.ui.NaviampConnectUiRole
import app.naviamp.ui.NowPlayingPlaybackAction
import app.naviamp.ui.disambiguateNaviampConnectDeviceNames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Shared product policy: standard clients are bidirectional; Television remains target-only. */
val NaviampCoreBidirectionalConnectCapabilities: Set<NaviampConnectDeviceCapability> = setOf(
    NaviampConnectDeviceCapability.ControlPlayback,
    NaviampConnectDeviceCapability.PlaybackTarget,
)

val NaviampCorePlaybackTargetConnectCapabilities: Set<NaviampConnectDeviceCapability> =
    setOf(NaviampConnectDeviceCapability.PlaybackTarget)

private val NaviampCoreConnectMonotonicOrigin = kotlin.time.TimeSource.Monotonic.markNow()
private val NaviampCoreConnectMonotonicClock: () -> Long =
    { NaviampCoreConnectMonotonicOrigin.elapsedNow().inWholeMilliseconds }

/** Native effects and host facts required by the shared Connect product controller. */
data class NaviampCoreConnectServices(
    val deviceCapabilities: Set<NaviampConnectDeviceCapability>,
    val displayName: String,
    val identity: NaviampConnectDeviceIdentityEffect,
    val identityVerifier: NaviampConnectIdentityVerifier,
    val transport: NaviampConnectTransportFactory,
    val pake: NaviampConnectPakeFactory,
    val cipher: NaviampConnectAuthenticatedCipherFactory,
    val trust: NaviampConnectTrustRepository,
    val credentials: app.naviamp.app.NaviampConnectSessionCredentialRepository? = null,
    val discovery: NaviampConnectDiscoveryEffect? = null,
    val advertising: NaviampConnectAdvertisingEffect? = null,
    /** CSPRNG-backed, collision-resistant value used for pairing IDs, challenges, and target nonces. */
    val newOpaqueId: () -> String,
    val newPairingCode: () -> String,
    /** CSPRNG-backed QR link secret of at least 128 bits (#715); null shows no QR code. */
    val newLinkSecret: (() -> String)? = null,
    val nowEpochMillis: () -> Long,
    val pairingLifetimeMillis: Long = 5 * 60_000L,
    val pairingHelloTimeoutMillis: Long = 10_000L,
    val pairingHandshakeTimeoutMillis: Long = 30_000L,
    val pairingListenPort: Int = app.naviamp.domain.connect.NaviampConnectDefaultListenPort,
    val targetCapabilities: Set<NaviampConnectCapability> = emptySet(),
    val permissionSettings: app.naviamp.app.NaviampConnectPermissionSettingsEffect? = null,
    val networkDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
    val trace: (NaviampCoreConnectTraceEvent) -> Unit = { println(it.logLine()) },
    /** Monotonic milliseconds for playback timelines; wall-clock changes must not look like seeks. */
    val monotonicMillis: () -> Long = NaviampCoreConnectMonotonicClock,
    /** False reproduces a previous release that copies only the active account (#714 compatibility). */
    val fullAccountTransfer: Boolean = true,
    /**
     * Whether the app is in front when Core starts. A host whose UI reports start and stop through
     * [NaviampCoreConnectController.onAppForegroundChanged] starts false, so a launch without UI
     * (for example a playback service) stays undiscoverable until something puts it in use.
     */
    val initiallyForeground: Boolean = true,
) {
    init {
        require(pairingLifetimeMillis > 0) { "The pairing lifetime must be positive." }
        require(pairingHelloTimeoutMillis > 0) { "The pairing hello timeout must be positive." }
        require(pairingHandshakeTimeoutMillis > 0) { "The pairing handshake timeout must be positive." }
        require(pairingListenPort in 0..65_535) { "The pairing listener port is invalid." }
        require(deviceCapabilities.isNotEmpty()) { "Connect services require at least one device capability." }
    }
}

/** Shared discovery, approval, authentication, trust, and Connect settings state owner. */
class NaviampCoreConnectController(
    private val scope: CoroutineScope,
    private val stateStore: NaviampCoreStateStore,
    private val services: NaviampCoreConnectServices,
    private val targetPlayback: NaviampCorePlaybackController? = null,
    private val targetNowPlaying: NaviampCoreNowPlayingMediaController? = null,
    private val targetCatalog: NaviampCoreConnectCatalogController? = null,
    private val localPlayback: NaviampCorePlaybackController? = targetPlayback,
    private val sourceIdentity: () -> NaviampConnectSourceIdentity? = { null },
    private val providerSessions: NaviampCoreProviderSessionPort? = null,
    private val targetConnection: NaviampCoreConnectionController? = null,
    private val localConnection: NaviampCoreConnectionController? = null,
    private val targetSettings: NaviampCoreSettingsController? = null,
    private val revealTargetNowPlaying: () -> Unit = {},
    private val playbackOutputs: NaviampPlaybackOutputSelectionController = NaviampPlaybackOutputSelectionController(),
    private val trackSelectionContext: (NaviampCoreCommand) -> app.naviamp.domain.connect.NaviampConnectPlaybackContext? =
        { null },
    /** This device's saved profile for an album or playlist, sent with remote starts (#666). */
    private val savedPlaybackProfile: (app.naviamp.domain.playback.PlaybackProfileTarget) -> app.naviamp.domain.playback.PlaybackProfile? =
        { null },
    /** This device's accounts (with secrets) and portable settings for a full account transfer (#714). */
    private val localSettingsSnapshot: () -> app.naviamp.domain.settings.SettingsSyncLocalSnapshot? = { null },
    /** Applies transferred portable settings with the settings-sync normalization. */
    private val applyTransferredPreferences: ((app.naviamp.domain.settings.SettingsSyncDocument) -> Unit)? = null,
) {
    private val controllerScope = CoroutineScope(
        scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]),
    )
    /**
     * The device identity lives behind the OS secure store, which can block on a keyring unlock
     * prompt or fail outright. It is loaded off the caller's thread so constructing Core never waits
     * on it; identity-dependent work waits for it, and a failure is a retryable recovery problem.
     */
    private sealed interface IdentityState {
        data object Loading : IdentityState
        data class Ready(val identity: NaviampConnectDeviceIdentity) : IdentityState
        data object Unavailable : IdentityState
    }
    private val identityState = kotlinx.coroutines.flow.MutableStateFlow<IdentityState>(IdentityState.Loading)
    private val localIdentity: NaviampConnectDeviceIdentity
        get() = (identityState.value as? IdentityState.Ready)?.identity
            ?: error("The Naviamp Connect device identity is not available.")
    private val canControl = NaviampConnectDeviceCapability.ControlPlayback in services.deviceCapabilities
    private val canPlayRemotely = NaviampConnectDeviceCapability.PlaybackTarget in services.deviceCapabilities
    private val localControllerDevice: NaviampConnectDevice
        get() = localDevice(NaviampConnectDeviceRole.Controller)
    private val localTargetDevice: NaviampConnectDevice
        get() = localDevice(NaviampConnectDeviceRole.Target)
    private val networkEffects = app.naviamp.app.NaviampConnectNetworkEffects(
        controllerScope, services.discovery, services.advertising, services.networkDispatcher,
    )
    private val discovery = networkEffects.discovery?.let {
        NaviampConnectDiscoveryController(it, nowEpochMillis = services.nowEpochMillis)
    }
    private val advertising = networkEffects.advertising?.let {
        NaviampConnectAdvertisingController(it, services.nowEpochMillis)
    }
    private val targetPairing = NaviampConnectTargetPairingController()
    private val playbackDestination = NaviampConnectPlaybackDestinationController(playbackOutputs)
    private var listener: NaviampConnectTransportListener? = null
    private var listenerJob: Job? = null
    /** Registered endpoint for trusted resume; it exists without any code being shown. */
    private var presenceAdvertisement: NaviampConnectAdvertisement? = null
    /** True while the user keeps the code panel open; only then does a code exist. */
    private var codeVisible = false
    /** The host's app is in front of the user. Hosts without a background state leave it true. */
    private var appForeground = services.initiallyForeground
    /** Local playback is playing (or loading its next item), which keeps this device in use. */
    private var localPlaybackActive = false
    /** This device's addresses, read when an offer is issued, for the QR link (#715). */
    private var linkHosts: List<String> = emptyList()
    /** A link opened from outside the app shows its progress and outcome app-wide until dismissed. */
    private var linkStatusVisible = false
    /** The answer to a link this device can never use; kept apart from [status], which setup also writes. */
    private var linkNotice: NaviampConnectStatusMessage? = null
    /**
     * Why the setup the user started did not finish, when no password prompt or sign-in sheet is left
     * to say so. Shown app-wide until dismissed or retried, whatever reconnecting reports meanwhile.
     */
    private var setupNotice: NaviampConnectStatusMessage? = null
    /** A link from outside the app, waiting for the user to confirm the device it names. */
    private var pendingLinkConfirmation: app.naviamp.domain.connect.NaviampConnectLinkOffer? = null
    /** Failed code attempts while the panel stays open; each failure rotates the code. */
    private var codeFailures = 0
    private var codeRetryJob: Job? = null
    private var connectScreenVisible = false
    private var codeTargetWaitJob: Job? = null
    /** An outgoing code handshake is running; a background trusted reconnect does not count. */
    private var codePairingInFlight = false
    /** The code chose [selectedTarget] itself; a failed attempt drops it so the next code uses fresh discovery. */
    private var codeTargetAutoSelected = false
    private var acceptedPairingConnection: NaviampConnectTransportConnection? = null
    private var pairingExpiryJob: Job? = null
    private var activePairingHandshake: NaviampConnectPendingTargetPairing? = null
    private var pairingHandshakeJob: Job? = null
    private var authenticatedSession: NaviampConnectAuthenticatedSession? = null
    private var authenticatedSessionJob: Job? = null
    private var heartbeatJob: Job? = null
    private var advertisingFailure: NaviampConnectAdvertisingStatus.Failed? = null
    private var settingsOpenFailed = false
    private var notice: app.naviamp.ui.NaviampConnectStatusNotice? = null
    private var targetSession: NaviampConnectTargetSession? = null
    private var targetSnapshotFactory: NaviampCoreConnectTargetSnapshotFactory? = null
    private var targetSnapshotPublishJob: Job? = null
    private var lastObservedTargetPlayback: NaviampLivePlaybackState? = null
    private var targetTimeline: NaviampConnectTargetTimeline? = null
    private var targetTimelineRevision = -1L
    private var controllerSession: NaviampConnectControllerSession? = null
    private var retryableRemoteCommands = emptyList<app.naviamp.domain.connect.NaviampConnectCommand>()
    private val targetSessionMutex = Mutex()
    private var pendingTargetPairing: NaviampConnectPendingTargetPairing? = null
    private var selectedTarget: NaviampConnectDiscoveredTarget? = null
    private var selectedManualEndpoint: NaviampConnectManualEndpoint? = null
    private var activeManualPairingConnection: NaviampConnectTransportConnection? = null
    private var pendingTrustedDeviceId: String? = null
    private val recentlyResolvedTargets = services.trust.load().mapNotNull { trust ->
        trust.lastKnownEndpoint?.takeIf {
            it.advertisement.identityFingerprint == trust.identityFingerprint
        }?.let { endpoint ->
            trust.identityFingerprint to NaviampConnectDiscoveredTarget(
                serviceName = trust.displayName,
                addresses = endpoint.addresses,
                advertisement = endpoint.advertisement,
            )
        }
    }.toMap().toMutableMap()
    private var reconnectJob: Job? = null
    /** The trusted device [reconnectJob] is reconnecting to, so forgetting it can cancel the attempt. */
    private var reconnectingTrustedDeviceId: String? = null
    /**
     * Trusted device IDs that refused this device as not trusted. In memory only: a later successful
     * resume (presence or control) or a new pairing with the device removes it.
     */
    private val connectAgainDeviceIds = mutableSetOf<String>()

    /**
     * Trusted devices being forgotten while the peer is told; each is deleted within [ForgetTimeoutMillis].
     * Until then they are hidden, never reconnected, and never queried.
     */
    private val forgettingDeviceIds = mutableSetOf<String>()
    private val presence = NaviampCoreConnectPresenceMonitor(
        scope = controllerScope,
        discovery = discovery,
        trustedPeers = { services.trust.load().filterNot { it.trustedDeviceId in forgettingDeviceIds } },
        hasCredential = { trust -> services.credentials?.contains(trust.peerDevice.deviceId) == true },
        controlledPeerDeviceId = { controllerSession?.state?.value?.target?.deviceId },
        connectAgain = connectAgainDeviceIds,
        query = ::queryPresence,
        onChanged = { publish() },
        onStopped = {
            if (!connectScreenVisible && pendingTrustedDeviceId == null && reconnectJob?.isActive != true) {
                discovery?.stop()
            }
        },
    )
    private var automaticReconnectRetryJob: Job? = null
    private var activeReconnectConnection: NaviampConnectTransportConnection? = null
    private var automaticReconnectSuppressed = false
    private var enteredCode = ""
    private var phase = NaviampConnectPairingUiPhase.Inactive
    private var statusMessage: NaviampConnectStatusMessage? = null
    // Retain diagnostic text for callers; UI uses the typed resource message when available.
    private var status: String? = null
        set(value) {
            field = value
            statusMessage = null
        }
    private var pendingProvisioning: NaviampConnectOfferConnectionProvisioning? = null
    private var pendingProvisioningSession: NaviampConnectAuthenticatedSession? = null
    private var needsProvisioningCredential = false
    private var provisioningCredentialSourceId: String? = null
    private var controllerInitialSetupAllowed = false
    private var postConnectOpen = false
    private var postConnectSignIn = false
    private var postConnectDeviceHasAccounts = false
    private var postConnectSignInFailed = false
    private var controllerTargetHasSavedAccounts = false
    /** Set while sheet-started sign-in runs: true = then play on the device, false = then stop. */
    private var postConnectPendingPlay: Boolean? = null
    private var controllerCompanionProvisioningSupported = false
    private var controllerSetupNeedsNewCode = false
    private var controllerProvisioningBusy = false
    private var controllerProvisioningJob: Job? = null
    private var controllerProvisioningAttemptId: String? = null
    private var targetProvisioningJob: Job? = null
    private var provisioningResult: Pair<String, kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.connect.NaviampConnectConnectionProvisioningResult>>? = null
    private var sourceMismatchRecoveryVisible = false
    /** "Continue on" from the output picker, waiting for its device's control session. */
    private var pendingContinue: NaviampCoreConnectContinueRequest? = null
    /** The picker's Continue the device refused for a missing account; the picker offers sign-in. */
    private var pickerSignInFirst: NaviampCoreConnectContinueRequest? = null
    /** Sign-in started from the picker; a successful copy retries that Continue once. */
    private var signInFirstRetry: NaviampCoreConnectContinueRequest? = null
    /** The retry after sign-in, waiting for the device to report this device's source. */
    private var continueRetryJob: Job? = null
    /** The connected target receives and serves full account transfers (#714). */
    private var controllerAccountTransferSupported = false
    /** The sheet signs this device in from the other one. */
    private var postConnectPull = false
    private var postConnectChoosing = false
    private var postConnectIncludeSettings = false
    private val postConnectDeselected = mutableSetOf<String>()
    /** Passwords typed on this device for accounts with none stored; cleared with the sheet. */
    private val postConnectTypedSecrets = mutableMapOf<String, String>()
    private var postConnectResults: List<app.naviamp.domain.connect.NaviampConnectAccountResult> = emptyList()
    /** Your devices asked for an account copy once this trusted device connects: true = pull. */
    private var accountCopyRequest: Pair<String, Boolean>? = null
    private var accountTransferWaiter:
        Pair<String, kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.connect.NaviampConnectMessage?>>? = null
    private var targetAccountTransferJob: Job? = null
    private val accountImporter: NaviampCoreAccountTransferImporter? = (localConnection ?: targetConnection)
        ?.let { connection ->
            NaviampCoreAccountTransferImporter(
                connection = connection,
                localSnapshot = localSettingsSnapshot,
                applyPreferences = applyTransferredPreferences,
                currentInterface = { stateStore.state.value.shell.general.interfaceSettings },
                currentPlayback = { stateStore.state.value.shell.playback.settings },
                currentSourceId = { providerSessions?.currentSourceId() },
            )
        }
    private val supportedTargetCapabilities: Set<NaviampConnectCapability> =
        NaviampCoreSupportedConnectTargetCapabilities + if (
            targetConnection != null && targetSettings != null
        ) {
            setOf(NaviampConnectCapability.ConnectionProvisioning)
        } else {
            emptySet()
        }

    /** This device can export, import, and serve full account transfers. */
    private fun accountTransfersAvailable(): Boolean =
        services.fullAccountTransfer && accountImporter != null && localSettingsSnapshot() != null

    private fun localHasAccounts(): Boolean =
        stateStore.state.value.shell.connectionSettings.connection.savedConnections.isNotEmpty() ||
            providerSessions?.currentSourceId() != null

    private fun targetIsEmpty(): Boolean = providerSessions != null &&
        providerSessions.currentSourceId() == null &&
        stateStore.state.value.shell.connectionSettings.connection.savedConnections.isEmpty() &&
        !stateStore.state.value.shell.connectionSettings.connection.isConnecting

    private fun trace(kind: NaviampCoreConnectTraceKind, setupId: String? = null) {
        val event = NaviampCoreConnectTraceEvent(services.nowEpochMillis(), kind,
            authenticatedSession?.sessionId, setupId)
        runCatching { services.trace(event) }
    }

    private fun localDevice(role: NaviampConnectDeviceRole): NaviampConnectDevice = NaviampConnectDevice(
        deviceId = localIdentity.deviceId,
        displayName = services.trust.selfName() ?: services.displayName,
        role = role,
        deviceCapabilities = services.deviceCapabilities,
    )

    val actions = NaviampConnectSettingsActions(
        onStartPairingMode = ::startPairingMode,
        onRetryConnection = ::retryConnection,
        onOpenPermissionSettings = ::openPermissionSettings,
        onStopPairingMode = ::stopPairingMode,
        onConnectScreenVisibilityChanged = ::changeConnectScreenVisibility,
        onPostConnectSignInChanged = { selected ->
            postConnectSignIn = selected && postConnectCanSignIn()
            // Ticking it again after a failed attempt asks for another one.
            if (postConnectSignIn) postConnectSignInFailed = false
            publish()
        },
        onPostConnectPlayOnDevice = { finishPostConnect(playOnDevice = true) },
        onPostConnectDone = { finishPostConnect(playOnDevice = false) },
        onPostConnectDismiss = ::dismissPostConnect,
        onPostConnectChoose = {
            if (postConnectOpen && !controllerProvisioningBusy && controllerAccountTransferSupported) {
                postConnectChoosing = !postConnectChoosing
                publish()
            }
        },
        onPostConnectAccountSelected = { id, selected ->
            if (selected) postConnectDeselected.remove(id) else postConnectDeselected.add(id)
            publish()
        },
        onPostConnectSettingsChanged = { include -> postConnectIncludeSettings = include; publish() },
        onPostConnectAccountPassword = { id, password ->
            if (password.isBlank()) postConnectTypedSecrets.remove(id) else postConnectTypedSecrets[id] = password
            publish()
        },
        onSendAccountsToDevice = { device -> copyAccountsWith(device, pull = false) },
        onGetAccountsFromDevice = { device -> copyAccountsWith(device, pull = true) },
        onPresenceWatchChanged = ::watchPresence,
        onTargetSelected = ::selectTarget,
        onManualEndpointSelected = ::selectManualEndpoint,
        onConnectLinkScanned = { link -> openConnectLink(link) },
        onDismissLinkStatus = ::dismissLinkStatus,
        onConfirmConnectLink = ::confirmConnectLink,
        onManualTrustedEndpointSelected = ::reconnectTrustedDeviceAtAddress,
        onTrustedDeviceSelected = ::reconnectTrustedDevice,
        onPlaybackDeviceSelected = ::selectPlaybackDevice,
        onLocalDeviceNameChanged = ::changeLocalDeviceName,
        onTrustedDeviceAliasChanged = ::changeTrustedDeviceAlias,
        onForgetTrustedDevice = ::forgetTrustedDevice,
        onPairingCodeChanged = ::changePairingCode,
        onSubmitPairingCode = ::submitPairingCode,
        onRemotePrevious = { sendRemoteCommand(NaviampConnectPrevious) },
        onRemotePlayPause = { sendRemoteCommand(NaviampConnectTogglePlayPause) },
        onRemoteNext = { sendRemoteCommand(NaviampConnectNext) },
        onStopControlling = ::stopControlling,
        onRemoteHandoffQueue = ::handoffLocalQueue,
        onReceiveRemoteQueue = ::receiveRemoteQueue,
        onProvisionTarget = { provisionTarget() },
        onSubmitProvisioningCredential = { password ->
            if (needsProvisioningCredential && password.isNotBlank()) provisionTarget(password)
        },
        onCancelProvisioningCredential = {
            controllerProvisioningJob?.cancel()
            controllerProvisioningAttemptId = null
            controllerProvisioningBusy = false
            needsProvisioningCredential = false
            provisioningCredentialSourceId = null
            publish()
        },
        onDismissSourceMismatchRecovery = ::dismissSourceMismatchRecovery,
        remoteNowPlayingActions = createNaviampCoreConnectRemoteNowPlayingActions(
            snapshot = { controllerSession?.state?.value?.snapshot },
            send = ::sendRemoteCommand,
            onStopControlling = ::stopControlling,
        ),
    )

    /**
     * The output picker's choice of device. A choice made while nothing plays here just selects the
     * device; [continueOn] moves what plays here.
     */
    internal fun choosePlaybackDevice(trustedDeviceId: String?) = selectPlaybackDevice(trustedDeviceId)

    /** Something is loaded here and this device, not a remote one, plays it: a device choice can continue it. */
    internal fun canContinueLocalQueue(): Boolean =
        canControl && localPlayback?.connectLiveState()?.queue?.current != null &&
            !playbackDestination.hasRemotePlaybackAuthority()

    /**
     * "Continue on <device>": select and connect to the device, then hand it this device's queue,
     * position and play state once the session is adopted. A failed connection leaves local
     * playback untouched.
     */
    internal fun continueOn(trustedDeviceId: String) {
        if (!canControl || trustedDeviceId in forgettingDeviceIds) return
        val trust = services.trust.load().firstOrNull { it.trustedDeviceId == trustedDeviceId } ?: return
        val request = NaviampCoreConnectContinueRequest(
            trustedDeviceId = trustedDeviceId,
            peerDeviceId = trust.peerDevice.deviceId,
            currentOccurrence = localContinueOccurrence(),
            confirmedAtEpochMillis = services.nowEpochMillis(),
        )
        pickerSignInFirst = null
        signInFirstRetry = null
        continueRetryJob?.cancel()
        continueRetryJob = null
        if (controllerSession != null &&
            controllerSession?.state?.value?.target?.deviceId == trust.peerDevice.deviceId
        ) {
            pendingContinue = null
            services.trust.saveLastOutput(trustedDeviceId)
            handoffLocalQueue(playing = localPlaying(), continued = request)
            return
        }
        pendingContinue = request
        selectPlaybackDevice(trustedDeviceId)
    }

    /** The picker was closed: its inline sign-in offer goes with it. */
    internal fun dismissPickerSignInFirst() {
        if (pickerSignInFirst == null) return
        pickerSignInFirst = null
        publish()
    }

    /**
     * "Sign in <device> first": the send-accounts flow to the device that refused the queue; once
     * the device is signed in the Continue is retried once.
     */
    internal fun signInFirst(trustedDeviceId: String) {
        val request = pickerSignInFirst?.takeIf { it.trustedDeviceId == trustedDeviceId } ?: return
        val trust = services.trust.load().firstOrNull { it.trustedDeviceId == trustedDeviceId } ?: return
        pickerSignInFirst = null
        // The retry is armed only while this sheet, for this connected device, is open.
        val connected = controllerSession?.state?.value?.target?.deviceId == request.peerDeviceId
        if (connected && copyAccountsWith(trust.toUi(reconnectAvailable = true), pull = false) && postConnectOpen) {
            signInFirstRetry = request
        }
        publish()
    }

    /**
     * A successful sign-in started from the picker retries its Continue once; true when it did.
     * It waits (bounded) for the device to report this device's source, since the device switches
     * to the copied account after acknowledging it.
     */
    private fun retryContinueAfterSignIn(): Boolean {
        val request = signInFirstRetry ?: return false
        val connected = controllerSession ?: return false
        if (connected.state.value.target?.deviceId != request.peerDeviceId) return false
        signInFirstRetry = null
        postConnectOpen = false
        postConnectPendingPlay = null
        postConnectSignIn = false
        postConnectSignInFailed = false
        resetAccountChoices()
        continueRetryJob?.cancel()
        continueRetryJob = controllerScope.launch {
            withTimeoutOrNull(NaviampConnectContinueSourceWaitMillis) {
                connected.state.first { state ->
                    val local = sourceIdentity()
                    local != null && state.snapshot?.sourceIdentity?.let(local::isCompatibleWith) == true
                }
            }
            continueRetryJob = null
            if (controllerSession !== connected) return@launch
            // The user changed what plays here while signing in: that queue was never asked to move.
            if (localContinueOccurrence() != request.currentOccurrence) {
                publish()
                return@launch
            }
            handoffLocalQueue(playing = localPlaying(), continued = request)
        }
        return true
    }

    /**
     * Whether this device plays now. A Continue reads it when the queue is handed over, not when it
     * was confirmed: a pause here while the device was still being found arrives paused.
     */
    /** Playing, or buffering on the way to playing, as the Cast handoff counts it. */
    private fun localPlaying(): Boolean =
        localPlayback?.connectLiveState()?.playbackState?.let(::naviampConnectPlayIntent) == true

    /** The queue item playing here, so a Continue never moves a different one. */
    private fun localContinueOccurrence(): String? = localPlayback?.connectLiveState()?.queue?.let { queue ->
        queue.current?.let { "${queue.currentIndex}:${it.id.value}" }
    }

    /** A Continue that reached its device still applies: same item here, and not too late. */
    private fun continueStillWanted(request: NaviampCoreConnectContinueRequest): Boolean =
        localContinueOccurrence() == request.currentOccurrence &&
            services.nowEpochMillis() - request.confirmedAtEpochMillis <= NaviampConnectContinueRequestTimeoutMillis

    private fun selectPlaybackDevice(trustedDeviceId: String?) {
        if (trustedDeviceId != null && trustedDeviceId in forgettingDeviceIds) return
        notice = null
        retryableRemoteCommands = emptyList()
        pendingContinue = pendingContinue?.takeIf { it.trustedDeviceId == trustedDeviceId }
        // Only the user's own choice is remembered; automatic reconnects and presence never are.
        services.trust.saveLastOutput(trustedDeviceId)
        if (trustedDeviceId == null) {
            if (controllerSession != null) stopControlling() else {
                automaticReconnectSuppressed = true
                pendingTrustedDeviceId = null
                playbackDestination.selectLocal()
                status = "Playback will stay on ${services.trust.selfName() ?: services.displayName}."
                statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.PlaybackWillStayOnDevice, listOf(services.trust.selfName() ?: services.displayName))
                publish()
            }
            return
        }
        services.trust.load().firstOrNull { it.trustedDeviceId == trustedDeviceId }
            ?.toUi(reconnectAvailable = true)
            ?.let(::reconnectTrustedDevice)
    }

    private fun changeLocalDeviceName(name: String) {
        runCatching { services.trust.setSelfName(name) }
            .onSuccess {
                status = "This device is now named ${it ?: services.displayName}."
                statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ThisDeviceIsNowNamedDevice, listOf(it ?: services.displayName))
                // The advertised name is part of presence; a visible code is reissued with it.
                when {
                    codeVisible -> issueCode()
                    presenceAdvertisement != null -> {
                        ensurePresence(pairable = false)
                        publish()
                    }
                    else -> publish()
                }
            }
            .onFailure {
                report(NaviampConnectStatusText.RequestFailed)
                publish()
            }
    }

    private fun changeTrustedDeviceAlias(trustedDeviceId: String, alias: String) {
        runCatching { services.trust.setAlias(trustedDeviceId, alias) }
            .onSuccess { publish() }
            .onFailure {
                report(NaviampConnectStatusText.RequestFailed)
                publish()
            }
    }

    /**
     * Forgets a trusted device on both sides: a device that answers forget is told first, at most
     * for [ForgetTimeoutMillis], and the local trust is deleted whether or not that succeeds.
     */
    private fun forgetTrustedDevice(trustedDeviceId: String) {
        val trust = services.trust.load().firstOrNull { it.trustedDeviceId == trustedDeviceId } ?: return
        if (trustedDeviceId in forgettingDeviceIds) return
        val target = forgetTarget(trust)
        if (target == null) {
            finishForget(trust)
            return
        }
        forgettingDeviceIds += trustedDeviceId
        // Nothing keeps using the device while it is told, and its ending a session is not a reason to reconnect.
        releaseTrustedPeer(trust)
        if (pendingContinue?.trustedDeviceId == trustedDeviceId) pendingContinue = null
        publish()
        controllerScope.launch {
            try {
                withTimeoutOrNull(ForgetTimeoutMillis) { tellPeerToForget(trust, target) }
            } finally {
                forgettingDeviceIds -= trustedDeviceId
                finishForget(trust)
            }
        }
    }

    private fun finishForget(trust: NaviampConnectTrustRecord) {
        // A device paired again while it was being told keeps its new trust and credential.
        val current = services.trust.load().firstOrNull { it.peerDevice.deviceId == trust.peerDevice.deviceId }
        if (current != null && (current.trustedDeviceId != trust.trustedDeviceId ||
                current.pairedAtEpochMillis != trust.pairedAtEpochMillis ||
                current.publicKeyBase64 != trust.publicKeyBase64)
        ) {
            publish()
            return
        }
        removeTrustedPeer(trust)
        status = "Forgot ${trust.visibleDisplayName()}."
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ForgotDevice, listOf(trust.visibleDisplayName()))
        publish()
    }

    /**
     * Where [trust]'s device can be told to forget this one: its discovered advertisement, or else
     * its last known endpoint, and only when that says it answers presence and forget. An older
     * device would take the resume as a control session.
     */
    private fun forgetTarget(trust: NaviampConnectTrustRecord): NaviampConnectDiscoveredTarget? {
        if (services.credentials?.contains(trust.peerDevice.deviceId) != true) return null
        val target = discovery?.state?.value?.targets?.firstOrNull {
            it.advertisement.identityFingerprint == trust.identityFingerprint
        } ?: trust.lastKnownEndpoint?.let { endpoint ->
            NaviampConnectDiscoveredTarget(
                serviceName = trust.displayName,
                addresses = endpoint.addresses,
                advertisement = endpoint.advertisement,
            )
        }
        return target?.takeIf {
            it.advertisement.identityFingerprint == trust.identityFingerprint &&
                NaviampConnectCapability.Presence in it.advertisement.capabilities &&
                it.addresses.isNotEmpty()
        }
    }

    /** A best-effort forget-purpose resume at each address until one answers; failures are ignored. */
    private suspend fun tellPeerToForget(trust: NaviampConnectTrustRecord, target: NaviampConnectDiscoveredTarget) {
        if (!awaitIdentity()) return
        for (address in target.addresses) {
            val credential = services.credentials?.read(trust.peerDevice.deviceId) ?: return
            var opened: NaviampConnectTransportConnection? = null
            val answered = try {
                awaitNaviampConnectSocketOperation(
                    scope = controllerScope,
                    timeoutMillis = ForgetTimeoutMillis,
                    close = { opened?.close() },
                ) {
                    withContext(services.networkDispatcher) {
                        val runtime = app.naviamp.app.NaviampConnectControllerResumptionRuntime(
                            localDevice = localControllerDevice,
                            identityEffect = services.identity,
                            identityVerifier = services.identityVerifier,
                            transportFactory = services.transport,
                            cipherFactory = services.cipher,
                        )
                        val resumed = runtime.reconnect(
                            address,
                            target.advertisement,
                            trust,
                            credential,
                            controllerNonce = services.newOpaqueId(),
                            purpose = app.naviamp.domain.connect.NaviampConnectResumePurpose.Forget,
                            onConnectionOpened = { opened = it },
                        )
                        when (resumed) {
                            is app.naviamp.app.NaviampConnectResumptionResult.Connected -> try {
                                runCatching { resumed.session.receive() }
                                true
                            } finally {
                                resumed.session.close()
                            }
                            // A device that already forgot this one needs nothing more.
                            is app.naviamp.app.NaviampConnectResumptionResult.Failed -> resumed.refusedAsNotTrusted()
                        }
                    }
                } == true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            } finally {
                credential.fill(0)
            }
            if (answered) return
        }
    }

    /**
     * Ends everything this device holds with [trust]'s peer in either role, so no session,
     * pending reconnect, or playback destination uses it; the trust itself is kept.
     */
    private fun releaseTrustedPeer(trust: NaviampConnectTrustRecord) {
        val peerDeviceId = trust.peerDevice.deviceId
        val controllingPeer = controllerSession?.state?.value?.target?.deviceId == peerDeviceId
        if (controllingPeer || playbackDestination.selectedTrustedDeviceId() == trust.trustedDeviceId) {
            if (controllerSession != null) stopControlling() else playbackDestination.selectLocal()
        }
        if (pendingTrustedDeviceId == trust.trustedDeviceId) pendingTrustedDeviceId = null
        // A reconnect still in its handshake has no controller session yet: cancel it and close its
        // socket, so a late success cannot save the forgotten trust again or take control.
        if (reconnectingTrustedDeviceId == trust.trustedDeviceId) {
            reconnectJob?.cancel()
            reconnectJob = null
            reconnectingTrustedDeviceId = null
            activeReconnectConnection?.close()
            activeReconnectConnection = null
            playbackDestination.selectLocal()
            phase = NaviampConnectPairingUiPhase.Inactive
            status = null
            statusMessage = null
        }
        // A forgotten controller does not keep controlling this device.
        endTargetSessionWith(peerDeviceId)
    }

    /** [trust] is still saved and not being forgotten, so a result that used it may be kept. */
    private fun trustStillCurrent(trust: NaviampConnectTrustRecord): Boolean =
        trust.trustedDeviceId !in forgettingDeviceIds && services.trust.load().any {
            it.trustedDeviceId == trust.trustedDeviceId && it.identityFingerprint == trust.identityFingerprint
        }

    /**
     * Deletes [trust] and its session credential after [releaseTrustedPeer], so nothing refers to
     * removed trust. Used by a local forget and by a forget the peer requested.
     */
    private fun removeTrustedPeer(trust: NaviampConnectTrustRecord) {
        releaseTrustedPeer(trust)
        connectAgainDeviceIds -= trust.trustedDeviceId
        services.credentials?.remove(trust.peerDevice.deviceId)
        services.trust.remove(trust.trustedDeviceId)
        if (services.trust.loadLastOutput() == trust.trustedDeviceId) services.trust.saveLastOutput(null)
        // Forgetting the last trusted device withdraws presence unless a code is shown.
        updatePresenceRegistration()
    }

    init {
        loadIdentity()
        publish()
        discovery?.let { controller ->
            controllerScope.launch {
                controller.state.collectLatest { discoveryState ->
                    publish()
                    attemptPendingTrustedReconnect(discoveryState.targets)
                    val expiresAt = discoveryState.targets.minOfOrNull {
                        it.advertisement.expiresAtEpochMillis
                    } ?: return@collectLatest
                    delay((expiresAt - services.nowEpochMillis()).coerceAtLeast(0L))
                    controller.refreshExpiry()
                }
            }
        }
        advertising?.let { controller ->
            controllerScope.launch {
                controller.state.collectLatest { value ->
                    if (phase == NaviampConnectPairingUiPhase.Starting ||
                        phase == NaviampConnectPairingUiPhase.Advertising
                    ) {
                        when (value) {
                            is NaviampConnectAdvertisingStatus.Advertising -> {
                                phase = NaviampConnectPairingUiPhase.Advertising
                                status = "Ready for a controller on this local network."
                                statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ReadyEnterThisCode)
                            }
                            is NaviampConnectAdvertisingStatus.Failed -> {
                                handleAdvertisingFailure(value)
                            }
                            NaviampConnectAdvertisingStatus.Idle -> Unit
                            is NaviampConnectAdvertisingStatus.Starting -> Unit
                        }
                        publish()
                    } else if (value is NaviampConnectAdvertisingStatus.Failed && presenceAdvertisement != null) {
                        handleAdvertisingFailure(value)
                        publish()
                    }
                }
            }
        }
        if (canPlayRemotely) ensureTrustedTargetListener()
    }

    private fun loadIdentity() {
        if (identityState.value is IdentityState.Ready) return
        identityState.value = IdentityState.Loading
        // Undispatched: a dispatcher that runs inline (tests) settles before construction returns.
        controllerScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            val loaded = try {
                withContext(services.networkDispatcher) { services.identity.loadOrCreate() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            identityState.value = loaded?.let(IdentityState::Ready) ?: IdentityState.Unavailable
            publish()
        }
    }

    /** Suspends until the identity load settles; false means secure storage is unavailable. */
    private suspend fun awaitIdentity(): Boolean {
        val settled = identityState.first { it !is IdentityState.Loading }
        if (settled is IdentityState.Ready) return true
        publish()
        return false
    }

    /** Runs [action] now when the identity is ready, or once it loads; never on failure. */
    private fun withIdentity(action: () -> Unit) {
        if (identityState.value is IdentityState.Ready) {
            action()
            return
        }
        controllerScope.launch { if (awaitIdentity()) action() }
    }

    fun close() {
        codeVisible = false
        pendingTargetPairing?.reject()
        pendingTargetPairing = null
        closeTargetResources()
        targetPairing.stop()
        automaticReconnectRetryJob?.cancel()
        automaticReconnectRetryJob = null
        closeAuthenticatedSession()
        discovery?.stop()
        networkEffects.close()
        controllerScope.cancel()
    }

    /** The host's app came to or left the foreground; presence is registered only while in use. */
    fun onAppForegroundChanged(foreground: Boolean) {
        if (appForeground == foreground) return
        appForeground = foreground
        updatePresenceRegistration()
    }

    fun onLocalPlaybackChanged(live: NaviampLivePlaybackState) {
        val previous = lastObservedTargetPlayback
        lastObservedTargetPlayback = live
        // Only play/stop transitions matter here; progress ticks never touch DNS-SD.
        val active = live.playbackState == app.naviamp.domain.playback.PlaybackState.Playing ||
            live.playbackState == app.naviamp.domain.playback.PlaybackState.Loading
        if (active != localPlaybackActive) {
            localPlaybackActive = active
            updatePresenceRegistration()
        }
        val connectedTarget = targetSession
        if (connectedTarget == null) {
            targetTimeline = null
            targetTimelineRevision = -1L
            publish()
            return
        }
        val now = services.monotonicMillis()
        val published = connectedTarget.snapshot()
        if (published.revision != targetTimelineRevision) {
            // Command results and local publishes both advance the revision the controller holds.
            targetTimelineRevision = published.revision
            targetTimeline = NaviampConnectTargetTimeline(
                positionSeconds = published.playback.positionMillis / 1_000.0,
                playing = published.playback.state == app.naviamp.domain.connect.NaviampConnectPlaybackState.Playing,
                anchoredAtMillis = now,
            )
        }
        if (!shouldPublishNaviampConnectTargetSnapshot(previous, live, targetTimeline, now)) return
        // Re-anchor at once so ticks before the debounced publish do not restart it indefinitely.
        live.toConnectTargetTimeline(now)?.let { targetTimeline = it }
        targetSnapshotPublishJob?.cancel()
        targetSnapshotPublishJob = controllerScope.launch {
            delay(TargetSnapshotDebounceMillis)
            publishTargetPlaybackSnapshot()
        }
    }

    /**
     * Where a media start issued now would play, by the same conditions as [routeProductCommand]
     * and without its side effects, for callers that must report the outcome truthfully.
     */
    internal fun mediaStartRoute(): NaviampCoreConnectMediaStartRoute = when {
        !canControl || playbackDestination.selectedTrustedDeviceId() == null -> NaviampCoreConnectMediaStartRoute.Local
        controllerSession == null || !playbackDestination.isConnectedRemote() || sourceIdentity() == null ->
            NaviampCoreConnectMediaStartRoute.RemoteUnavailable
        else -> NaviampCoreConnectMediaStartRoute.Remote
    }

    /** Redirects shared catalog playback intents to the connected TV while browsing locally. */
    internal fun routeProductCommand(command: NaviampCoreCommand): Boolean {        if (!canControl || playbackDestination.selectedTrustedDeviceId() == null) return false
        if (controllerSession == null || !playbackDestination.isConnectedRemote()) {
            val playbackIntent = command is NaviampCoreCommand.NowPlaying.Playback ||
                command.connectMediaSelectionOrNull() != null || command.connectQueueSelectionOrNull() != null
            if (playbackIntent) {
                notice = app.naviamp.ui.NaviampConnectStatusNotice.RemoteUnavailable
                publish()
            }
            return playbackIntent
        }
        val remoteAuthorityActive = playbackDestination.hasRemotePlaybackAuthority()
        val playbackRequest = (command as? NaviampCoreCommand.NowPlaying.Playback)?.request
        if (playbackRequest != null) {
            when (
                naviampCoreConnectPlaybackRoute(
                    remoteAuthorityActive = remoteAuthorityActive,
                    hasLocalCurrent = localPlayback?.connectLiveState()?.queue?.current != null,
                    action = playbackRequest.action,
                )
            ) {
                NaviampCoreConnectPlaybackRoute.Local -> return false
                NaviampCoreConnectPlaybackRoute.InitialHandoff -> {
                    handoffLocalQueue(playing = true)
                    return true
                }
                NaviampCoreConnectPlaybackRoute.Remote -> Unit
            }
            val remoteSnapshot = controllerSession?.state?.value?.snapshot
            remoteSnapshot?.let(playbackRequest::toNaviampConnectPlaybackCommand)?.let(::sendRemoteCommand)
            return true
        }
        val queued = command.connectQueueSelectionOrNull()
        if (queued != null) {
            if (!remoteAuthorityActive) return false
            val identity = sourceIdentity()
            if (identity == null) {
                status = "Connect this device to the same music source before editing the TV queue."
                statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ConnectThisDeviceToTheSameMusicSourceBeforeEditingTheTvQueue)
                publish()
                return true
            }
            sendRemoteCommand(queued.toCommand(identity, queued.playbackProfileTarget()?.let(::sendableProfile)))
            return true
        }
        val selection = command.connectMediaSelectionOrNull()
            ?.withTrackListContext(trackSelectionContext(command))
            ?: return false
        val identity = sourceIdentity()
        if (identity == null) {
            status = "Connect this device to the same music source before playing on the TV."
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ConnectThisDeviceToTheSameMusicSourceBeforePlayingOnTheTv)
            publish()
            return true
        }
        val profile = selection.playbackProfileTarget()?.let(::sendableProfile)
        sendRemoteCommand(selection.toCommand(identity, profile), activatesPlaybackAuthority = true)
        return true
    }

    /** Stops the controlled device while it plays from [server]; what it plays from another server goes on. */
    internal fun stopRemotePlaybackFrom(server: app.naviamp.ui.NaviampSavedConnectionUi) {
        if (!playbackDestination.hasRemotePlaybackAuthority()) return
        val playing = controllerSession?.state?.value?.snapshot?.sourceIdentity ?: return
        // The device may use other libraries of the same account.
        val deleted = NaviampConnectSourceIdentity(server.providerId, server.serverUrl, server.username, playing.libraryIds)
        if (playing.isCompatibleWith(deleted)) sendRemoteCommand(app.naviamp.domain.connect.NaviampConnectStop)
    }

    /** An inherited profile is not sent, so the target keeps its own saved one. */
    private fun sendableProfile(target: app.naviamp.domain.playback.PlaybackProfileTarget) =
        savedPlaybackProfile(target)?.normalized()?.takeUnless { it.isInherited }

    /** Shows a code while the user keeps this device's "Let another device connect" panel open. */
    private fun startPairingMode() {
        if (!canPlayRemotely || advertising == null) return
        // Record the panel's state now; a still-loading identity only delays the code.
        codeVisible = true
        if (identityState.value !is IdentityState.Ready) {
            withIdentity { if (codeVisible) showFreshCode() }
            return
        }
        showFreshCode()
    }

    private fun showFreshCode() {
        codeFailures = 0
        advertisingFailure = null
        settingsOpenFailed = false
        issueCode()
    }

    /** Replaces any current offer with a fresh code on the persistent presence endpoint. */
    private fun issueCode() {
        val advertisingController = advertising ?: return
        codeRetryJob?.cancel()
        codeRetryJob = null
        resetPairingOfferKeepingListener()
        val code = services.newPairingCode().filter(Char::isDigit).take(6)
        if (code.length != 6) {
            fail(NaviampConnectStatusText.CouldNotCreateCode)
            return
        }
        val presence = ensurePresence(pairable = true) ?: return
        val now = services.nowEpochMillis()
        // The offer shares the presence identity but carries its own lifetime; rotating the code
        // never re-registers DNS-SD, so a live session is not disturbed by a DNS goodbye.
        val offer = presence.copy(expiresAtEpochMillis = now + services.pairingLifetimeMillis)
        val pairingSessionId = services.newOpaqueId()
        // The QR secret is issued with the code: one offer, one lifetime, both replaced together.
        val qrSecret = services.newLinkSecret?.let { next -> runCatching(next).getOrNull() }.orEmpty()
        linkHosts = listener?.localAddresses().orEmpty().take(MaxLinkHosts)
        targetPairing.start(offer, pairingSessionId, code, now, qrSecret = qrSecret)
        if (advertisingController.state.value is NaviampConnectAdvertisingStatus.Advertising) {
            phase = NaviampConnectPairingUiPhase.Advertising
            status = "Ready for a controller on this local network."
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ReadyEnterThisCode)
        } else {
            phase = NaviampConnectPairingUiPhase.Starting
            status = "Starting secure pairing…"
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.StartingSecurePairing)
        }
        pairingExpiryJob = controllerScope.launch {
            delay((offer.expiresAtEpochMillis - services.nowEpochMillis()).coerceAtLeast(0L))
            pairingExpiryJob = null
            if (targetPairing.expireIfNeeded(services.nowEpochMillis()) && codeVisible) issueCode()
        }
        publish()
    }

    /**
     * Keeps the listener and DNS-SD registration alive for trusted resume. [pairable] only changes
     * the advertised "showing a code" flag; it never creates a code.
     */
    private fun ensurePresence(pairable: Boolean): NaviampConnectAdvertisement? {
        val advertisingController = advertising ?: return null
        if (identityState.value !is IdentityState.Ready) return null
        return try {
            val boundListener = listener ?: runCatching { services.transport.listen(services.pairingListenPort) }
                .getOrElse { if (services.pairingListenPort != 0) services.transport.listen(0) else throw it }
                .also { listener = it }
            val name = localTargetDevice.displayName
            val current = presenceAdvertisement?.takeIf { it.port == boundListener.port && it.displayName == name }
            val presence = (current ?: NaviampConnectAdvertisement(
                instanceId = services.newOpaqueId(),
                displayName = name,
                protocolRange = NaviampConnectProtocolRange(),
                deviceCapabilities = localTargetDevice.deviceCapabilities,
                // Presence tells controllers this device answers presence and forget resumes.
                capabilities = (if (targetPlayback != null) supportedTargetCapabilities else services.targetCapabilities) +
                    NaviampConnectCapability.Presence,
                port = boundListener.port,
                identityFingerprint = localIdentity.identityFingerprint,
                expiresAtEpochMillis = Long.MAX_VALUE,
            )).copy(pairable = pairable)
            presenceAdvertisement = presence
            if (!presenceRegistrable()) {
                // Out of use only DNS-SD is withdrawn; the listener keeps answering trusted devices
                // at their last known address, and the same presence is registered again on return.
                if (registeredAdvertisement() != null) advertisingController.stop()
            } else {
                if (registeredAdvertisement() != presence) {
                    advertisingFailure = null
                    advertisingController.start(presence)
                }
                (advertisingController.state.value as? NaviampConnectAdvertisingStatus.Failed)?.let {
                    handleAdvertisingFailure(it)
                    publish()
                    return null
                }
            }
            if (listenerJob?.isActive != true) {
                listenerJob = controllerScope.launch { acceptPairingRequests(boundListener) }
            }
            presence
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            handleAdvertisingFailure(NaviampConnectAdvertisingStatus.Failed(
                failure.message ?: "Could not start Naviamp Connect pairing.",
            ))
            publish()
            null
        }
    }

    /**
     * Naviamp is in use while it is in the foreground, playing, in a Connect session, or showing a
     * code. Only then is presence registered on the network (#716).
     */
    private fun presenceInUse(): Boolean =
        appForeground || localPlaybackActive || authenticatedSession != null || codeVisible

    /** Presence is registered while in use, and only for a trusted device or a shown code. */
    private fun presenceRegistrable(): Boolean =
        presenceInUse() && (codeVisible || services.trust.load().isNotEmpty())

    /** Re-applies [presenceRegistrable] to established presence, keeping its current "showing a code" flag. */
    private fun updatePresenceRegistration() {
        val presence = presenceAdvertisement ?: return
        if (!canPlayRemotely || advertising == null) return
        val registeredBefore = registeredAdvertisement()
        ensurePresence(pairable = presence.pairable)
        if (registeredAdvertisement() != registeredBefore) publish()
    }

    private fun registeredAdvertisement(): NaviampConnectAdvertisement? = when (val current = advertising?.state?.value) {
        is NaviampConnectAdvertisingStatus.Starting -> current.advertisement
        is NaviampConnectAdvertisingStatus.Advertising -> current.advertisement
        else -> null
    }

    private suspend fun acceptPairingRequests(boundListener: NaviampConnectTransportListener) {
        try {
            while (listener === boundListener) {
                val connection = boundListener.accept()
                acceptedPairingConnection = connection
                var initialFailure: NaviampConnectStatusText? = null
                val initialEnvelope = try {
                    receiveInitialConnectEnvelopeWithDeadline(connection)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    initialFailure = NaviampConnectStatusText.IncompleteConnectionRequestClosed
                    null
                }
                if (initialEnvelope == null) {
                    connection.close()
                    acceptedPairingConnection = null
                    if (listener !== boundListener) return
                    if (codeVisible) phase = NaviampConnectPairingUiPhase.Advertising
                    report(initialFailure ?: NaviampConnectStatusText.IncompleteConnectionRequestTimedOut)
                    publish()
                    continue
                }
                if (initialEnvelope.message is app.naviamp.domain.connect.NaviampConnectResumeHello) {
                    val resumed = resumeTrustedController(connection, initialEnvelope)
                    acceptedPairingConnection = null
                    if (listener !== boundListener) return
                    // Presence and forget answers, and their refusals, never change what this device shows.
                    if (resumed != TrustedResumeOutcome.Failed) continue
                    phase = NaviampConnectPairingUiPhase.Advertising
                    status = "A trusted reconnect could not be authenticated. Still waiting for a controller."
                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.KnownDeviceCouldNotReconnect)
                    publish()
                    continue
                }
                if (targetPairing.state !is app.naviamp.domain.connect.NaviampConnectTargetPairingState.Advertising) {
                    // New connections are accepted only while this device shows a code. A scanned QR
                    // is told its offer is gone, so the scanner does not report a wrong secret.
                    val scanned = (initialEnvelope.message as? app.naviamp.domain.connect.NaviampConnectHello)?.pairingOfferId
                    if (scanned != null) {
                        app.naviamp.app.refuseNaviampConnectScannedOffer(connection, initialEnvelope.protocolVersion)
                    }
                    connection.close()
                    acceptedPairingConnection = null
                    if (listener !== boundListener) return
                    continue
                }
                val runtime = NaviampConnectTargetPairingRuntime(
                    localTargetDevice,
                    services.identity,
                    services.identityVerifier,
                    targetPairing,
                    services.pake,
                    services.cipher,
                )
                val result = receivePairingRequestWithDeadline(runtime, connection, initialEnvelope)
                if (result == null) {
                    connection.close()
                    acceptedPairingConnection = null
                    if (listener !== boundListener) return
                    phase = NaviampConnectPairingUiPhase.Advertising
                    status = "An incomplete pairing request timed out. Still waiting for a controller."
                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.IncompleteConnectionRequestTimedOut)
                    publish()
                    continue
                }
                when (result) {
                    is NaviampConnectTargetPairingRequestResult.AwaitingApproval -> {
                        acceptedPairingConnection = null
                        pendingTargetPairing?.reject()
                        pendingTargetPairing = result.request
                        // A request exists only while this device shows its code: that is the consent.
                        approveController()
                        return
                    }
                    is NaviampConnectTargetPairingRequestResult.Rejected -> {
                        acceptedPairingConnection = null
                        if (result.code == NaviampConnectErrorCode.PairingExpired &&
                            targetPairing.state is app.naviamp.domain.connect.NaviampConnectTargetPairingState.Advertising &&
                            !targetPairing.expireIfNeeded(services.nowEpochMillis())
                        ) {
                            // An old QR was scanned; the current code and QR stay on screen unchanged.
                            continue
                        }
                        // This loop also serves trusted resume: an expired offer is replaced, never fatal.
                        // The handshake may already have marked the offer expired; either way show a new code.
                        if (targetPairing.state !is app.naviamp.domain.connect.NaviampConnectTargetPairingState.Advertising ||
                            targetPairing.expireIfNeeded(services.nowEpochMillis())
                        ) {
                            val limited = (targetPairing.state as? app.naviamp.domain.connect.NaviampConnectTargetPairingState.Failed)
                                ?.code == NaviampConnectErrorCode.RateLimited
                            // A rate-limited offer counts toward the lockout instead of rotating freely.
                            if (limited) codeAttemptFailed() else if (codeVisible && codeRetryJob == null) issueCode()
                            publish()
                            continue
                        }
                        phase = NaviampConnectPairingUiPhase.Advertising
                        status = "Pairing request rejected. Still waiting for a controller."
                        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ConnectionAttemptDeclined)
                        publish()
                    }
                }
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            if (listener === boundListener) {
                fail(NaviampConnectStatusText.RequestFailed)
                restorePresenceLater()
            }
        } finally {
            acceptedPairingConnection?.close()
            acceptedPairingConnection = null
        }
    }

    private suspend fun receivePairingRequestWithDeadline(
        runtime: NaviampConnectTargetPairingRuntime,
        connection: NaviampConnectTransportConnection,
        initialEnvelope: app.naviamp.domain.connect.NaviampConnectEnvelope,
    ): NaviampConnectTargetPairingRequestResult? {
        // Keep the blocking native receive in a sibling job so a Core timeout can close the socket
        // immediately instead of waiting for a platform read to become cooperatively cancellable.
        return awaitNaviampConnectSocketOperation(
            scope = controllerScope,
            timeoutMillis = services.pairingHelloTimeoutMillis,
            close = connection::close,
        ) {
            runtime.receiveRequest(connection, services.nowEpochMillis(), initialEnvelope)
        }
    }

    private suspend fun receiveInitialConnectEnvelopeWithDeadline(
        connection: NaviampConnectTransportConnection,
    ): app.naviamp.domain.connect.NaviampConnectEnvelope? = awaitNaviampConnectSocketOperation(
        scope = controllerScope,
        timeoutMillis = services.pairingHelloTimeoutMillis,
        close = connection::close,
        operation = connection::receivePlaintext,
    )

    private enum class TrustedResumeOutcome {
        /** The controller now holds this device's control session. */
        Controlled,

        /**
         * A presence or forget resume was answered or refused, or an unknown controller was refused;
         * nothing visible changes.
         */
        Answered,

        /** A control resume could not be authenticated. */
        Failed,
    }

    private suspend fun resumeTrustedController(
        connection: NaviampConnectTransportConnection,
        initialEnvelope: app.naviamp.domain.connect.NaviampConnectEnvelope,
    ): TrustedResumeOutcome {
        val hello = initialEnvelope.message as? app.naviamp.domain.connect.NaviampConnectResumeHello
            ?: return TrustedResumeOutcome.Failed
        val unsuccessful = if (hello.purpose == null) TrustedResumeOutcome.Failed else TrustedResumeOutcome.Answered
        val trust = services.trust.load().firstOrNull { record ->
            record.peerDevice.deviceId == hello.device.deviceId &&
                record.identityFingerprint == hello.identity.identityFingerprint &&
                record.publicKeyBase64 == hello.identity.publicKeyBase64
        }
        if (trust == null) {
            // An unknown or forgotten controller is told so, quietly: this is not a pairing attempt,
            // and its retries must not keep reporting a failed reconnect here.
            awaitNaviampConnectSocketOperation(
                scope = controllerScope,
                timeoutMillis = services.pairingHelloTimeoutMillis,
                close = connection::close,
            ) {
                app.naviamp.app.refuseNaviampConnectUntrustedResume(
                    connection, initialEnvelope.protocolVersion, hello, services.identity,
                )
            }
            connection.close()
            return TrustedResumeOutcome.Answered
        }
        // A trusted controller whose secret cannot be read now (possibly a transient keystore
        // failure) is not told it is forgotten, which would make it drop this device.
        val credential = services.credentials?.read(trust.peerDevice.deviceId) ?: run {
            connection.close()
            return unsuccessful
        }
        val advertisement = presenceAdvertisement ?: run {
            credential.fill(0)
            connection.close()
            return unsuccessful
        }
        val runtime = app.naviamp.app.NaviampConnectTargetResumptionRuntime(
            localDevice = localTargetDevice,
            identityEffect = services.identity,
            identityVerifier = services.identityVerifier,
            cipherFactory = services.cipher,
        )
        // A presence or forget resume is small and answered at once; it must not hold the accept loop.
        val handshakeTimeoutMillis = if (hello.purpose == null) {
            services.pairingHandshakeTimeoutMillis
        } else {
            minOf(NaviampConnectPurposeResumeTimeoutMillis, services.pairingHandshakeTimeoutMillis)
        }
        val result = awaitNaviampConnectSocketOperation(
            scope = controllerScope,
            timeoutMillis = handshakeTimeoutMillis,
            close = connection::close,
        ) {
            runtime.reconnect(
                connection = connection,
                helloEnvelope = initialEnvelope,
                advertisement = advertisement,
                trust = trust,
                credential = credential,
                targetNonce = services.newOpaqueId(),
            )
        } ?: return unsuccessful
        val purpose = (result as? app.naviamp.app.NaviampConnectResumptionResult.Connected)?.purpose
        if (result is app.naviamp.app.NaviampConnectResumptionResult.Connected && purpose != null) {
            // Branch before anything control-related: these resumes never take or replace a session.
            acceptedPairingConnection = null
            when (purpose) {
                app.naviamp.domain.connect.NaviampConnectResumePurpose.Presence ->
                    answerAndClose(result.session, naviampCoreConnectPresenceStatus(presenceSnapshot()))
                app.naviamp.domain.connect.NaviampConnectResumePurpose.Forget -> {
                    removeTrustedPeer(trust)
                    answerAndClose(result.session, app.naviamp.domain.connect.NaviampConnectForgetComplete)
                    publish()
                }
            }
            return TrustedResumeOutcome.Answered
        }
        return when (result) {
            is app.naviamp.app.NaviampConnectResumptionResult.Connected -> {
                acceptedPairingConnection = null
                services.trust.upsert(result.trust)
                val connected = replaceTargetSession(result.session)
                if (connected) {
                    phase = NaviampConnectPairingUiPhase.Paired
                    status = "Reconnected to ${trust.displayName}."
                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ReconnectedToDevice, listOf(trust.displayName))
                } else {
                    result.session.close()
                    phase = NaviampConnectPairingUiPhase.Failed
                    status = "The trusted controller did not start a compatible session."
                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.TheTrustedControllerDidNotStartACompatibleSession)
                }
                publish()
                if (connected) TrustedResumeOutcome.Controlled else TrustedResumeOutcome.Failed
            }
            is app.naviamp.app.NaviampConnectResumptionResult.Failed -> unsuccessful
        }
    }

    /** Sends one reply on a presence or forget session, then closes it; failures are not reported. */
    private suspend fun answerAndClose(
        session: NaviampConnectAuthenticatedSession,
        message: app.naviamp.domain.connect.NaviampConnectMessage,
    ) {
        awaitNaviampConnectSocketOperation(
            scope = controllerScope,
            timeoutMillis = minOf(NaviampConnectPurposeResumeTimeoutMillis, services.pairingHandshakeTimeoutMillis),
            close = session::close,
        ) {
            runCatching { session.send(message) }
        }
        session.close()
    }

    /** This device's playback as its controllers see it, without starting a control session. */
    private fun presenceSnapshot(): NaviampConnectTargetSnapshot? {
        val playback = targetPlayback ?: return null
        return runCatching {
            NaviampCoreConnectTargetSnapshotFactory(
                target = localTargetDevice,
                capabilities = supportedTargetCapabilities,
            ).create(
                revision = 0,
                live = playback.connectLiveState(),
                volumePercent = stateStore.state.value.shell.playback.settings.volumePercent,
            )
        }.getOrNull()
    }

    /** Ends this device's control session when [peerDeviceId] holds it; true when one ended. */
    private fun endTargetSessionWith(peerDeviceId: String): Boolean {
        if (targetSession == null || authenticatedSession?.trust?.peerDevice?.deviceId != peerDeviceId) return false
        sessionEnded(NaviampConnectStatusText.ControllerDisconnected)
        return true
    }

    private fun approveController() {
        val pending = pendingTargetPairing ?: return
        pendingTargetPairing = null
        phase = NaviampConnectPairingUiPhase.Handshaking
        status = "Authenticating ${pending.controller.displayName}…"
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.AuthenticatingDevice, listOf(pending.controller.displayName))
        publish()
        activePairingHandshake = pending
        pairingHandshakeJob = controllerScope.launch {
            val result = awaitNaviampConnectSocketOperation(
                scope = controllerScope,
                timeoutMillis = services.pairingHandshakeTimeoutMillis,
                close = { pending.cancel(services.nowEpochMillis()) },
            ) {
                pending.approve(services.nowEpochMillis(), services.newOpaqueId())
            }
            activePairingHandshake = null
            pairingHandshakeJob = null
            finishPairing(
                result ?: NaviampConnectPairingRuntimeResult.Failed(
                    NaviampConnectErrorCode.AuthenticationRequired,
                ),
                localRole = NaviampConnectDeviceRole.Target,
            )
        }
    }

    private fun handleAdvertisingFailure(failure: NaviampConnectAdvertisingStatus.Failed) {
        advertisingFailure = failure
        phase = NaviampConnectPairingUiPhase.Failed
        status = failure.message
        closeTargetResources()
        targetPairing.stop()
    }

    private fun recoveryProblem(): app.naviamp.ui.NaviampConnectRecoveryProblem? {
        val problem = discovery?.state?.value?.problem
        return when {
            identityState.value is IdentityState.Unavailable ->
                app.naviamp.ui.NaviampConnectRecoveryProblem.SecureStorageUnavailable
            advertisingFailure?.permissionDenied == true || problem is NaviampConnectDiscoveryProblem.PermissionDenied ->
                app.naviamp.ui.NaviampConnectRecoveryProblem.LocalNetworkPermission
            advertisingFailure != null -> app.naviamp.ui.NaviampConnectRecoveryProblem.AdvertisingUnavailable
            problem is NaviampConnectDiscoveryProblem.Failed || problem is NaviampConnectDiscoveryProblem.Unavailable ->
                app.naviamp.ui.NaviampConnectRecoveryProblem.DiscoveryUnavailable
            else -> null
        }
    }

    private fun openPermissionSettings() {
        if (recoveryProblem() != app.naviamp.ui.NaviampConnectRecoveryProblem.LocalNetworkPermission) return
        val effect = services.permissionSettings ?: return
        settingsOpenFailed = !runCatching { effect.open() }.getOrDefault(false)
        publish()
    }

    private fun retryConnection() {
        settingsOpenFailed = false
        if (identityState.value is IdentityState.Unavailable) {
            loadIdentity()
            withIdentity {
                if (codeVisible) showFreshCode() else ensureTrustedTargetListener()
                if (canControl) beginAutomaticTrustedReconnect()
            }
            publish()
            return
        }
        // Retry only failed native operations. Keep authenticated sessions and playback authority intact.
        val retryAdvertising = advertisingFailure != null
        when (discovery?.state?.value?.problem) {
            is NaviampConnectDiscoveryProblem.PermissionDenied,
            is NaviampConnectDiscoveryProblem.Unavailable,
            is NaviampConnectDiscoveryProblem.Failed -> {
                discovery.stop()
                discovery.start()
            }
            else -> Unit
        }
        if (retryAdvertising) { if (codeVisible) issueCode() else ensureTrustedTargetListener() }
        publish()
    }

    /** Discovery runs while the "Connect a device" panel is open (or a trusted reconnect needs it). */
    private fun changeConnectScreenVisibility(visible: Boolean) {
        if (!canControl || discovery == null) return
        connectScreenVisible = visible
        codeTargetWaitJob?.cancel()
        codeTargetWaitJob = null
        if (authenticatedSession == null) {
            selectedTarget = null
            selectedManualEndpoint = null
            enteredCode = ""
            if (phase == NaviampConnectPairingUiPhase.AwaitingCode) phase = NaviampConnectPairingUiPhase.Inactive
        }
        if (visible) {
            status = "Searching this local network…"
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.SearchingThisLocalNetwork)
            discovery.start()
        } else {
            // Panel-only messages must not outlive the panel.
            if (statusMessage?.text in ConnectPanelStatuses) report(null)
            if (pendingTrustedDeviceId == null && reconnectJob?.isActive != true && !presence.watching) discovery.stop()
        }
        publish()
    }

    /**
     * A screen showing trusted devices ("picker", "devices", "connect") became visible or hidden.
     * Presence runs while any is visible, and only on a device that can control another.
     */
    fun watchPresence(owner: String, visible: Boolean) {
        if (!canControl) return
        presence.watch(owner, visible)
    }

    /**
     * A presence-purpose resume, answered with the device's status and never a control session.
     * Like a control reconnect, each of the target's addresses is tried until one answers.
     */
    private suspend fun queryPresence(
        trust: NaviampConnectTrustRecord,
        target: NaviampConnectDiscoveredTarget,
    ): NaviampCoreConnectPresenceQueryResult {
        if (!awaitIdentity()) return NaviampCoreConnectPresenceQueryResult.Unreachable
        var result: NaviampCoreConnectPresenceQueryResult = NaviampCoreConnectPresenceQueryResult.Unreachable
        for (address in target.addresses) {
            result = queryPresenceAt(trust, target, address)
            if (result != NaviampCoreConnectPresenceQueryResult.Unreachable) break
        }
        return result
    }

    private suspend fun queryPresenceAt(
        trust: NaviampConnectTrustRecord,
        target: NaviampConnectDiscoveredTarget,
        address: String,
    ): NaviampCoreConnectPresenceQueryResult {
        val credential = services.credentials?.read(trust.peerDevice.deviceId)
            ?: return NaviampCoreConnectPresenceQueryResult.NoCredential
        var opened: NaviampConnectTransportConnection? = null
        return try {
            awaitNaviampConnectSocketOperation(
                scope = controllerScope,
                timeoutMillis = PresenceQueryTimeoutMillis,
                close = { opened?.close() },
            ) {
                withContext(services.networkDispatcher) {
                    val runtime = app.naviamp.app.NaviampConnectControllerResumptionRuntime(
                        localDevice = localControllerDevice,
                        identityEffect = services.identity,
                        identityVerifier = services.identityVerifier,
                        transportFactory = services.transport,
                        cipherFactory = services.cipher,
                    )
                    val resumed = runtime.reconnect(
                        address,
                        target.advertisement,
                        trust,
                        credential,
                        controllerNonce = services.newOpaqueId(),
                        purpose = app.naviamp.domain.connect.NaviampConnectResumePurpose.Presence,
                        onConnectionOpened = { opened = it },
                    )
                    when (resumed) {
                        is app.naviamp.app.NaviampConnectResumptionResult.Connected -> try {
                            (resumed.session.receive().message as? app.naviamp.domain.connect.NaviampConnectPresenceStatus)
                                ?.let(NaviampCoreConnectPresenceQueryResult::Answered)
                                ?: NaviampCoreConnectPresenceQueryResult.Unreachable
                        } finally {
                            resumed.session.close()
                        }
                        is app.naviamp.app.NaviampConnectResumptionResult.Failed ->
                            if (resumed.code == NaviampConnectErrorCode.NotTrusted) {
                                NaviampCoreConnectPresenceQueryResult.NotTrusted
                            } else {
                                NaviampCoreConnectPresenceQueryResult.Unreachable
                            }
                    }
                }
            } ?: NaviampCoreConnectPresenceQueryResult.Unreachable
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            NaviampCoreConnectPresenceQueryResult.Unreachable
        } finally {
            credential.fill(0)
        }
    }

    /** Devices that are showing a code right now, excluding this device. */
    private fun pairableTargets(
        targets: List<NaviampConnectDiscoveredTarget> = discovery?.state?.value?.targets.orEmpty(),
    ): List<NaviampConnectDiscoveredTarget> {
        val ownFingerprint = (identityState.value as? IdentityState.Ready)?.identity?.identityFingerprint
        return targets.filter { it.advertisement.pairable && it.advertisement.identityFingerprint != ownFingerprint }
    }

    /** Devices that explicitly say they show a code; only these receive a typed code without a tap. */
    private fun codeAnnouncingTargets(
        targets: List<NaviampConnectDiscoveredTarget> = discovery?.state?.value?.targets.orEmpty(),
    ): List<NaviampConnectDiscoveredTarget> = pairableTargets(targets).filter { it.advertisement.codeFlagAdvertised }

    /** A code typed before discovery found its device waits briefly for one to appear. */
    private fun awaitCodeTarget() {
        val discoveryController = discovery ?: return
        if (codeTargetWaitJob?.isActive == true) return
        discoveryController.start()
        status = "Searching this local network…"
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.SearchingThisLocalNetwork)
        publish()
        codeTargetWaitJob = controllerScope.launch {
            val found = withTimeoutOrNull(CodeTargetWaitMillis) {
                discoveryController.state.first { codeAnnouncingTargets(it.targets).isNotEmpty() }
            }
            codeTargetWaitJob = null
            if (enteredCode.length != 6) return@launch
            if (found == null) {
                status = null
                // Older devices cannot say whether they show this code, so the user taps the right one.
                statusMessage = NaviampConnectStatusMessage(
                    if (pairableTargets().isNotEmpty()) NaviampConnectStatusText.ChooseTheDeviceShowingThisCode
                    else NaviampConnectStatusText.NoDeviceShowingACode,
                )
                publish()
            } else {
                submitPairingCode()
            }
        }
    }

    private fun reconnectTrustedDevice(device: NaviampConnectTrustedDeviceUi) {
        if (!canControl || device.deviceId in forgettingDeviceIds) return
        retryableRemoteCommands = emptyList()
        val discoveryController = discovery ?: run { pendingContinue = null; return }
        val trust = services.trust.load().firstOrNull { it.trustedDeviceId == device.deviceId }
            ?: run { pendingContinue = null; return }
        if (services.credentials?.contains(trust.peerDevice.deviceId) != true) {
            pendingContinue = null
            report(NaviampConnectStatusText.ConnectAgainWithANewCode, trust.visibleDisplayName())
            publish()
            return
        }
        reconnectJob?.cancel()
        reconnectJob = null
        automaticReconnectRetryJob?.cancel()
        automaticReconnectRetryJob = null
        automaticReconnectSuppressed = false
        playbackDestination.select(trust)
        playbackDestination.connecting(trust.trustedDeviceId)
        closeAuthenticatedSession()
        pendingTrustedDeviceId = trust.trustedDeviceId
        selectedTarget = null
        enteredCode = ""
        phase = NaviampConnectPairingUiPhase.Starting
        status = "Looking for ${trust.displayName}… Start pairing mode on the TV if needed."
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.LookingForDeviceStartPairingModeOnTheTvIfNeeded, listOf(trust.displayName))
        discoveryController.start()
        publish()
        attemptPendingTrustedReconnect(discoveryController.state.value.targets)
    }

    private fun attemptPendingTrustedReconnect(targets: List<NaviampConnectDiscoveredTarget>) {
        val trustedDeviceId = pendingTrustedDeviceId ?: return
        if (reconnectJob?.isActive == true) return
        val trust = services.trust.load().firstOrNull { it.trustedDeviceId == trustedDeviceId } ?: run {
            pendingTrustedDeviceId = null
            return
        }
        targets.forEach { target ->
            recentlyResolvedTargets[target.advertisement.identityFingerprint] = target
        }
        val target = selectNaviampConnectReconnectTarget(
            identityFingerprint = trust.identityFingerprint,
            discoveredTargets = targets,
            recentlyResolvedTarget = recentlyResolvedTargets[trust.identityFingerprint],
        ) ?: return
        startTrustedReconnect(trust, target)
    }

    private fun reconnectTrustedDeviceAtAddress(device: NaviampConnectTrustedDeviceUi, value: String) {
        if (!canControl || device.deviceId in forgettingDeviceIds) return
        val endpoint = parseNaviampConnectManualEndpoint(value)
        if (endpoint == null) {
            status = null
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ManualEndpointInvalid)
            publish()
            return
        }
        val trust = services.trust.load().firstOrNull { it.trustedDeviceId == device.deviceId } ?: return
        if (services.credentials?.contains(trust.peerDevice.deviceId) != true) return
        suspendAutomaticReconnectForManualPairing()
        playbackDestination.select(trust)
        closeAuthenticatedSession()
        pendingTrustedDeviceId = trust.trustedDeviceId
        val version = trust.lastKnownEndpoint?.advertisement?.protocolRange?.maximum
            ?: NaviampConnectProtocolRange().maximum
        startTrustedReconnect(trust, trust.toManualTarget(endpoint, version, services.nowEpochMillis()), manual = true)
    }

    private fun startTrustedReconnect(
        trust: NaviampConnectTrustRecord,
        target: NaviampConnectDiscoveredTarget,
        manual: Boolean = false,
    ) {
        if (trust.trustedDeviceId in forgettingDeviceIds) {
            pendingTrustedDeviceId = null
            return
        }
        if (identityState.value !is IdentityState.Ready) {
            withIdentity { startTrustedReconnect(trust, target, manual) }
            return
        }
        // A secret that exists but cannot be read (for example restored from a backup without its
        // Keystore key) can never resume; ask for a new code instead of retrying an "unreachable" peer.
        val storedSecret = services.credentials?.read(trust.peerDevice.deviceId)
        if (storedSecret == null) {
            pendingTrustedDeviceId = null
            pendingContinue = null
            playbackDestination.unavailable()
            phase = NaviampConnectPairingUiPhase.Failed
            report(NaviampConnectStatusText.ConnectAgainWithANewCode, trust.visibleDisplayName())
            publish()
            return
        }
        storedSecret.fill(0)
        pendingTrustedDeviceId = null
        phase = NaviampConnectPairingUiPhase.Handshaking
        playbackDestination.connecting(trust.trustedDeviceId)
        status = "Securely reconnecting to ${trust.displayName}…"
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.SecurelyReconnectingToDevice, listOf(trust.displayName))
        publish()
        reconnectingTrustedDeviceId = trust.trustedDeviceId
        reconnectJob = controllerScope.launch {
            val runtime = app.naviamp.app.NaviampConnectControllerResumptionRuntime(
                localDevice = localControllerDevice,
                identityEffect = services.identity,
                identityVerifier = services.identityVerifier,
                transportFactory = services.transport,
                cipherFactory = services.cipher,
            )
            var result: app.naviamp.app.NaviampConnectResumptionResult =
                app.naviamp.app.NaviampConnectResumptionResult.Failed(NaviampConnectErrorCode.TargetUnavailable)
            var reachedEndpoint = false
            for (address in target.addresses) {
                val credential = services.credentials?.read(trust.peerDevice.deviceId) ?: break
                val attempt = awaitNaviampConnectSocketOperation(
                    scope = controllerScope,
                    timeoutMillis = services.pairingHandshakeTimeoutMillis,
                    close = { activeReconnectConnection?.close() },
                ) {
                    runtime.reconnect(
                        address,
                        target.advertisement,
                        trust,
                        credential,
                        controllerNonce = services.newOpaqueId(),
                        onConnectionOpened = { connection ->
                            reachedEndpoint = true
                            activeReconnectConnection = connection
                        },
                    )
                } ?: app.naviamp.app.NaviampConnectResumptionResult.Failed(
                    NaviampConnectErrorCode.TargetUnavailable,
                )
                activeReconnectConnection = null
                result = attempt
                if (attempt is app.naviamp.app.NaviampConnectResumptionResult.Connected || attempt.refusedAsNotTrusted()) break
            }
            // Forgotten while the handshake ran: keep nothing from the late result.
            if (!trustStillCurrent(trust)) {
                (result as? app.naviamp.app.NaviampConnectResumptionResult.Connected)?.session?.close()
                if (reconnectingTrustedDeviceId == trust.trustedDeviceId) reconnectingTrustedDeviceId = null
                if (reconnectJob === coroutineContext[Job]) reconnectJob = null
                publish()
                return@launch
            }
            when (result) {
                is app.naviamp.app.NaviampConnectResumptionResult.Connected -> {
                    connectAgainDeviceIds -= trust.trustedDeviceId
                    services.trust.upsert(result.trust.withLastKnownEndpoint(target))
                    // The open Connect screen keeps finding devices that show a code.
                    if (!connectScreenVisible && !presence.watching) discovery?.stop()
                    val connected = awaitNaviampConnectSocketOperation(
                        scope = controllerScope,
                        timeoutMillis = services.pairingHandshakeTimeoutMillis,
                        close = result.session::close,
                    ) {
                        startControllerSession(result.session)
                    } == true
                    if (connected) {
                        automaticReconnectRetryJob?.cancel()
                        automaticReconnectRetryJob = null
                        phase = NaviampConnectPairingUiPhase.Paired
                        status = "Reconnected to ${trust.displayName}."
                        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ReconnectedToDevice, listOf(trust.displayName))
                        accountCopyRequest?.takeIf { it.first == trust.peerDevice.deviceId }?.let { (_, pull) ->
                            accountCopyRequest = null
                            openAccountCopySheet(pull)
                        }
                        pendingContinue?.takeIf { it.peerDeviceId == trust.peerDevice.deviceId }?.let { request ->
                            pendingContinue = null
                            // A late device, or a different track here, only selects the device.
                            if (continueStillWanted(request)) {
                                handoffLocalQueue(playing = localPlaying(), continued = request)
                            } else {
                                trace(NaviampCoreConnectTraceKind.ContinueDropped)
                            }
                        }
                    } else {
                        pendingContinue = null
                        result.session.close()
                        playbackDestination.incompatible()
                        phase = NaviampConnectPairingUiPhase.Failed
                        status = "The trusted TV did not start a compatible control session."
                        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.TheTrustedTvDidNotStartACompatibleControlSession)
                    }
                }
                is app.naviamp.app.NaviampConnectResumptionResult.Failed -> if (result.refusedAsNotTrusted()) {
                    pendingContinue = null
                    // The device forgot this one: retrying cannot succeed until the user connects again.
                    accountCopyRequest = null
                    connectAgainDeviceIds += trust.trustedDeviceId
                    automaticReconnectRetryJob?.cancel()
                    automaticReconnectRetryJob = null
                    // Nothing can play there any more: playback falls back to this device.
                    pendingTrustedDeviceId = null
                    if (services.trust.loadLastOutput() == trust.trustedDeviceId) services.trust.saveLastOutput(null)
                    playbackDestination.selectLocal()
                    phase = NaviampConnectPairingUiPhase.Failed
                    report(NaviampConnectStatusText.PeerForgotThisDevice, trust.visibleDisplayName())
                } else {
                    // Continue never runs on a later automatic reconnect: local playback stays as it is.
                    pendingContinue = null
                    accountCopyRequest = null
                    playbackDestination.unavailable()
                    phase = NaviampConnectPairingUiPhase.Failed
                    status = if (manual) null else "Could not securely reconnect to ${trust.displayName}. Naviamp will retry when the TV is available."
                    statusMessage = if (manual) NaviampConnectStatusMessage(
                        if (reachedEndpoint) NaviampConnectStatusText.ManualEndpointRejected
                        else NaviampConnectStatusText.ManualEndpointUnreachable,
                    ) else NaviampConnectStatusMessage(NaviampConnectStatusText.CouldNotSecurelyReconnectToDeviceNaviampWillRetryWhenTheTvIsAvailable, listOf(trust.displayName))
                }
            }
            reconnectJob = null
            if (reconnectingTrustedDeviceId == trust.trustedDeviceId) reconnectingTrustedDeviceId = null
            publish()
            if (!manual && result is app.naviamp.app.NaviampConnectResumptionResult.Failed && !result.refusedAsNotTrusted()) {
                scheduleAutomaticTrustedReconnect()
            }
        }
    }

    private fun selectTarget(targetUi: NaviampConnectDiscoveredTargetUi) {
        suspendAutomaticReconnectForManualPairing()
        selectedManualEndpoint = null
        codeTargetAutoSelected = false
        selectedTarget = discovery?.state?.value?.targets?.firstOrNull {
            it.advertisement.instanceId == targetUi.instanceId
        }?.also { target ->
            recentlyResolvedTargets[target.advertisement.identityFingerprint] = target
        } ?: return
        // Digits typed before choosing a device are kept and submitted to the chosen one.
        if (enteredCode.length == 6) {
            submitPairingCode()
            return
        }
        phase = NaviampConnectPairingUiPhase.AwaitingCode
        status = "Enter the six-digit code shown on ${targetUi.displayName}."
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.EnterTheSixDigitCodeShownOnDevice, listOf(targetUi.displayName))
        publish()
    }

    private fun selectManualEndpoint(value: String) {
        if (!canControl) return
        val endpoint = parseNaviampConnectManualEndpoint(value)
        if (endpoint == null) {
            selectedManualEndpoint = null
            selectedTarget = null
            enteredCode = ""
            if (phase == NaviampConnectPairingUiPhase.AwaitingCode) phase = NaviampConnectPairingUiPhase.Failed
            status = null
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ManualEndpointInvalid)
            publish()
            return
        }
        suspendAutomaticReconnectForManualPairing()
        selectedTarget = null
        codeTargetAutoSelected = false
        selectedManualEndpoint = endpoint
        enteredCode = ""
        phase = NaviampConnectPairingUiPhase.AwaitingCode
        status = null
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ManualEndpointEnterCode)
        publish()
    }

    private fun suspendAutomaticReconnectForManualPairing() {
        automaticReconnectSuppressed = true
        pendingTrustedDeviceId = null
        automaticReconnectRetryJob?.cancel()
        automaticReconnectRetryJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        activeReconnectConnection?.close()
        activeReconnectConnection = null
    }

    private fun changePairingCode(value: String) {
        enteredCode = value.filter(Char::isDigit).take(6)
        // The sixth digit submits; there is no separate confirmation step.
        if (enteredCode.length == 6) submitPairingCode() else publish()
    }

    private fun submitPairingCode() {
        // Only an outgoing code handshake blocks entry; a background trusted reconnect does not.
        if (codePairingInFlight) return
        val manualEndpoint = selectedManualEndpoint
        if (selectedTarget == null && manualEndpoint == null && enteredCode.length == 6) {
            // Only a device that says it shows a code is chosen automatically; an older device needs a tap,
            // so a briefly missing device never sends the code somewhere else.
            val candidates = codeAnnouncingTargets()
            when {
                candidates.size == 1 -> {
                    selectedTarget = candidates.single().also { target ->
                        recentlyResolvedTargets[target.advertisement.identityFingerprint] = target
                    }
                    codeTargetAutoSelected = true
                }
                candidates.size > 1 -> {
                    status = null
                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ChooseTheDeviceShowingThisCode)
                    publish()
                    return
                }
                else -> {
                    awaitCodeTarget()
                    return
                }
            }
        }
        val target = selectedTarget
        if (target == null && manualEndpoint == null) return
        // Entering a code chooses a new device: stop reconnecting to the previous one.
        suspendAutomaticReconnectForManualPairing()
        codeTargetWaitJob?.cancel()
        codeTargetWaitJob = null
        if (identityState.value !is IdentityState.Ready) {
            withIdentity(::submitPairingCode)
            return
        }
        if (enteredCode.length != 6) {
            status = "Enter all six digits shown on the TV."
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.EnterAllSixDigitsShownOnTheTv)
            publish()
            return
        }
        phase = NaviampConnectPairingUiPhase.Handshaking
        status = if (target != null) "Authenticating ${target.advertisement.displayName}…" else null
        statusMessage = if (target != null) {
            NaviampConnectStatusMessage(NaviampConnectStatusText.AuthenticatingDevice, listOf(target.advertisement.displayName))
        } else NaviampConnectStatusMessage(NaviampConnectStatusText.ManualEndpointAuthenticating)
        val code = enteredCode.toCharArray()
        enteredCode = ""
        // Mark the handshake before publishing so code entry is disabled while it runs.
        codePairingInFlight = true
        publish()
        controllerScope.launch {
            val runtime = NaviampConnectControllerPairingRuntime(
                localControllerDevice,
                services.identity,
                services.identityVerifier,
                services.transport,
                services.pake,
                services.cipher,
            )
            var result: NaviampConnectPairingRuntimeResult =
                NaviampConnectPairingRuntimeResult.Failed(NaviampConnectErrorCode.TargetUnavailable)
            for (address in target?.addresses ?: listOf(checkNotNull(manualEndpoint).host)) {
                val attempt = try {
                    // Discovered and manual handshakes share one deadline that closes a stalled socket.
                    if (target != null) awaitNaviampConnectSocketOperation(
                        scope = controllerScope,
                        timeoutMillis = services.pairingHandshakeTimeoutMillis,
                        close = { activeManualPairingConnection?.close() },
                    ) {
                        runtime.pair(
                            address, target.advertisement, code.copyOf(), services.nowEpochMillis(), services.newOpaqueId(),
                            onConnectionOpened = { activeManualPairingConnection = it },
                        )
                    }.also { activeManualPairingConnection = null } else awaitNaviampConnectSocketOperation(
                        scope = controllerScope,
                        timeoutMillis = services.pairingHandshakeTimeoutMillis,
                        close = { activeManualPairingConnection?.close() },
                    ) {
                        runtime.pairManual(
                            address, checkNotNull(manualEndpoint).port, code.copyOf(),
                            services.nowEpochMillis(), services.newOpaqueId(),
                            onConnectionOpened = { activeManualPairingConnection = it },
                        )
                    }.also { activeManualPairingConnection = null }
                } catch (_: Exception) {
                    null
                }
                if (attempt != null) result = attempt
                if (attempt is NaviampConnectPairingRuntimeResult.Paired) {
                    break
                }
                // Only an unreachable address moves on; a device that answered has decided.
                if (attempt is NaviampConnectPairingRuntimeResult.Failed &&
                    attempt.stage != app.naviamp.app.NaviampConnectPairingFailureStage.TransportConnect
                ) break
            }
            code.fill('\u0000')
            activeManualPairingConnection = null
            (result as? NaviampConnectPairingRuntimeResult.Failed)?.let { failed ->
                // A code that never reached the device was not wrong: report the device as unreachable.
                if (failed.stage == app.naviamp.app.NaviampConnectPairingFailureStage.TransportConnect) {
                    result = NaviampConnectPairingRuntimeResult.Failed(NaviampConnectErrorCode.TargetUnavailable, failed.stage)
                }
            }
            if (manualEndpoint != null && result is NaviampConnectPairingRuntimeResult.Paired) {
                selectedTarget = result.trust.toManualTarget(manualEndpoint, result.session.protocolVersion, services.nowEpochMillis())
            }
            codePairingInFlight = false
            if (result is NaviampConnectPairingRuntimeResult.Failed && codeTargetAutoSelected &&
                selectedTarget === target
            ) {
                // The device this code chose did not accept it; the next code must choose again.
                selectedTarget = null
            }
            // Kept through finishPairing: a session that never starts also drops the automatic choice.
            finishPairing(result, localRole = NaviampConnectDeviceRole.Controller)
            codeTargetAutoSelected = false
            if (manualEndpoint != null && result is NaviampConnectPairingRuntimeResult.Failed &&
                (result.code == NaviampConnectErrorCode.TargetUnavailable ||
                    result.stage == app.naviamp.app.NaviampConnectPairingFailureStage.TransportConnect)
            ) {
                statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ManualEndpointUnreachable)
                publish()
            }
        }.invokeOnCompletion {
            // However the attempt ends (including cancellation), code entry is released.
            if (codePairingInFlight) {
                codePairingInFlight = false
                publish()
            }
        }
    }

    private suspend fun finishPairing(
        result: NaviampConnectPairingRuntimeResult,
        localRole: NaviampConnectDeviceRole,

    ) {
        when (result) {
            is NaviampConnectPairingRuntimeResult.Paired -> {
                val persistedTrust = if (localRole == NaviampConnectDeviceRole.Controller) {
                    selectedTarget?.let(result.trust::withLastKnownEndpoint) ?: result.trust
                } else {
                    result.trust
                }
                services.trust.upsert(persistedTrust)
                // A new pairing re-establishes trust in both directions.
                services.trust.load().filter { it.peerDevice.deviceId == persistedTrust.peerDevice.deviceId }
                    .forEach { connectAgainDeviceIds -= it.trustedDeviceId }
                val credentialSaved = try {
                    services.credentials?.write(
                        result.trust.peerDevice.deviceId,
                        result.resumptionCredential,
                    ) != null
                } catch (_: Exception) {
                    false
                } finally {
                    result.resumptionCredential.fill(0)
                }
                val connected = when (localRole) {
                    NaviampConnectDeviceRole.Target -> replaceTargetSession(result.session)
                    NaviampConnectDeviceRole.Controller -> {
                        playbackDestination.select(persistedTrust)
                        playbackDestination.connecting(persistedTrust.trustedDeviceId)
                        if (!connectScreenVisible && !presence.watching) discovery?.stop()
                        if (codeVisible) stopPairingMode()
                        ensureTrustedTargetListener()
                        // One session at a time: a previous session (or a late reconnect) must not leak.
                        if (authenticatedSession != null) closeAuthenticatedSession()
                        // Same bounded Welcome wait as a trusted reconnect: a silent target closes the socket.
                        awaitNaviampConnectSocketOperation(
                            scope = controllerScope,
                            timeoutMillis = services.pairingHandshakeTimeoutMillis,
                            close = result.session::close,
                        ) {
                            startControllerSession(result.session)
                        } == true
                    }
                }
                if (connected) {
                    phase = NaviampConnectPairingUiPhase.Paired
                    report(if (credentialSaved) NaviampConnectStatusText.ConnectedToDevice
                        else NaviampConnectStatusText.ConnectedWithoutSecureReconnect, result.trust.displayName)
                    when (localRole) {
                        NaviampConnectDeviceRole.Target -> {
                            // The used offer is replaced at once while the panel stays open, so the device never
                            // advertises a code it no longer has; presence (and its registration) is kept for resume.
                            ensurePresence(pairable = codeVisible)
                            replaceUsedCode()
                            phase = NaviampConnectPairingUiPhase.Paired
                            report(if (credentialSaved) NaviampConnectStatusText.ConnectedToDevice
                                else NaviampConnectStatusText.ConnectedWithoutSecureReconnect, result.trust.displayName)
                        }
                        NaviampConnectDeviceRole.Controller -> {
                            openPostConnectSheet()
                            // The attempt is finished: the next code must find its own device.
                            selectedTarget = null
                            selectedManualEndpoint = null
                            if (connectScreenVisible) discovery?.start()
                        }
                    }
                } else {
                    result.session.close()
                    if (localRole == NaviampConnectDeviceRole.Controller) {
                        playbackDestination.incompatible()
                        // The code was accepted but no session started: the next code must find its own
                        // device, and discovery (stopped for this attempt) resumes while the panel is open.
                        if (codeTargetAutoSelected) selectedTarget = null
                        if (connectScreenVisible) discovery?.start()
                    }
                    phase = NaviampConnectPairingUiPhase.Failed
                    status = "The paired device did not start a compatible control session."
                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ThePairedDeviceDidNotStartACompatibleControlSession)
                    if (localRole == NaviampConnectDeviceRole.Target) {
                        ensurePresence(pairable = codeVisible)
                        replaceUsedCode()
                    }
                }
            }
            is NaviampConnectPairingRuntimeResult.Failed -> {
                val retryingCode = localRole == NaviampConnectDeviceRole.Target && codeAttemptFailed()
                phase = if (retryingCode) NaviampConnectPairingUiPhase.Advertising else NaviampConnectPairingUiPhase.Failed
                report(result.code.statusText())
            }
        }
        publish()
    }

    /** The connecting device chooses sign-in, playback, or neither right after a code connection. */
    private fun openPostConnectSheet() {
        postConnectSignInFailed = false
        val remote = controllerSession?.state?.value ?: return
        setupNotice = null
        val hasAccounts = controllerTargetHasSavedAccounts
        postConnectDeviceHasAccounts = hasAccounts
        resetAccountChoices()
        // A device without accounts is signed in from one that has them, in either direction.
        postConnectPull = controllerAccountTransferSupported && !localHasAccounts() && hasAccounts
        postConnectSignIn = postConnectCanSignIn() && (postConnectPull || !hasAccounts)
        // Settings follow the accounts onto an empty device only.
        postConnectIncludeSettings = postConnectPull || !hasAccounts
        postConnectOpen = true
    }

    /** The accounts this device would send, read only while the user is choosing. */
    private fun transferAccountChoices(): List<app.naviamp.ui.NaviampConnectTransferAccountUi> {
        val sources = localSettingsSnapshot()?.serverProfiles.orEmpty()
        val readiness = app.naviamp.domain.connect.naviampConnectTransferReadiness(
            sources, providerSessions?.currentSourceId(), postConnectTypedSecrets)
        return sources.filter { it.id in readiness }.map { source ->
            app.naviamp.ui.NaviampConnectTransferAccountUi(
                id = source.id,
                displayName = source.displayName,
                providerId = source.providerId,
                selected = source.id !in postConnectDeselected,
                status = when (readiness.getValue(source.id)) {
                    app.naviamp.domain.connect.NaviampConnectTransferReadiness.Ready ->
                        app.naviamp.ui.NaviampConnectTransferAccountStatus.Ready
                    app.naviamp.domain.connect.NaviampConnectTransferReadiness.NeedsPassword ->
                        app.naviamp.ui.NaviampConnectTransferAccountStatus.NeedsPassword
                    app.naviamp.domain.connect.NaviampConnectTransferReadiness.SetUpOnDevice ->
                        app.naviamp.ui.NaviampConnectTransferAccountStatus.SetUpOnDevice
                },
            )
        }
    }

    /**
     * Your devices → Send my accounts / Get accounts: connect to the trusted device (if needed) and
     * open the post-connect sheet in that direction with sign-in selected.
     */
    /** Returns false when nothing started (busy, or not a trusted device). */
    private fun copyAccountsWith(device: NaviampConnectTrustedDeviceUi, pull: Boolean): Boolean {
        if (!canControl || controllerProvisioningBusy) return false
        val connectedId = controllerSession?.state?.value?.target?.deviceId
        val trust = services.trust.load().firstOrNull { it.trustedDeviceId == device.deviceId } ?: return false
        if (connectedId == trust.peerDevice.deviceId && controllerSession != null) {
            openAccountCopySheet(pull)
            publish()
            return true
        }
        accountCopyRequest = trust.peerDevice.deviceId to pull
        reconnectTrustedDevice(device)
        return true
    }

    private fun openAccountCopySheet(pull: Boolean) {
        openPostConnectSheet()
        if (!postConnectOpen) return
        postConnectPull = pull && controllerAccountTransferSupported
        postConnectSignIn = postConnectCanSignIn()
        postConnectIncludeSettings = if (pull) !localHasAccounts() else !postConnectDeviceHasAccounts
    }

    private fun resetAccountChoices() {
        postConnectPull = false
        postConnectChoosing = false
        postConnectIncludeSettings = false
        postConnectDeselected.clear()
        postConnectTypedSecrets.clear()
        postConnectResults = emptyList()
    }

    private fun postConnectCanSignIn(): Boolean =
        controllerSession?.state?.value?.capabilities?.contains(NaviampConnectCapability.ConnectionProvisioning) == true &&
            when {
                postConnectPull -> controllerAccountTransferSupported
                controllerAccountTransferSupported -> localHasAccounts()
                else -> providerSessions?.currentSourceId() != null
            }

    private fun finishPostConnect(playOnDevice: Boolean) {
        if (!postConnectOpen || controllerProvisioningBusy) return
        // After a failed attempt the choice finishes without retrying; the password prompt retries.
        if (postConnectSignIn && postConnectCanSignIn() && !postConnectSignInFailed) {
            postConnectPendingPlay = playOnDevice
            if (controllerAccountTransferSupported) transferAccounts() else provisionTarget()
            return
        }
        completePostConnect(playOnDevice)
    }

    /** Back, Escape or tapping outside closes the sheet without sending anything. */
    private fun dismissPostConnect() {
        if (!postConnectOpen || controllerProvisioningBusy) return
        postConnectSignIn = false
        completePostConnect(playOnDevice = false)
    }

    private fun completePostConnect(playOnDevice: Boolean) {
        // Closing the sheet any way but its sign-in succeeding disarms a picker's Continue retry.
        signInFirstRetry = null
        postConnectOpen = false
        postConnectPendingPlay = null
        resetAccountChoices()
        if (playOnDevice) {
            if (localPlayback?.connectLiveState()?.queue?.current != null) handoffLocalQueue() else publish()
        } else {
            stopControlling()
        }
    }

    /** Sign-in started from the sheet finishes the user's choice once the device confirms it. */
    private fun postConnectSignInFinished(succeeded: Boolean) {
        if (!postConnectOpen) return
        postConnectSignInFailed = !succeeded
        if (!succeeded) return // Keep the pending choice: a corrected password completes it.
        if (!postConnectPull && retryContinueAfterSignIn()) return
        postConnectSignIn = false
        postConnectSignInFailed = false
        val pending = postConnectPendingPlay ?: return
        completePostConnect(pending)
    }

    private suspend fun startTargetSession(session: NaviampConnectAuthenticatedSession): Boolean {
        val playback = targetPlayback ?: return false
        val nowPlaying = targetNowPlaying ?: return false
        val catalog = targetCatalog ?: return false
        val snapshots = NaviampCoreConnectTargetSnapshotFactory(
            target = localTargetDevice,
            capabilities = supportedTargetCapabilities,
            sourceIdentity = sourceIdentity,
        )
        val live = playback.connectLiveState()
        val snapshot = snapshots.create(
            revision = 0,
            live = live,
            volumePercent = stateStore.state.value.shell.playback.settings.volumePercent,
        )
        session.send(
            NaviampConnectWelcome(
                sessionId = session.sessionId,
                protocolVersion = session.protocolVersion,
                target = localTargetDevice,
                capabilities = supportedTargetCapabilities,
                snapshot = snapshot,
                companionProvisioningSupported = NaviampConnectCapability.ConnectionProvisioning in supportedTargetCapabilities,
                // Protocol v1 controllers set up an empty target only when this is true.
                // Protocol-v1 controllers set this device up automatically only when it has no accounts.
                initialSetupAllowed = NaviampConnectCapability.ConnectionProvisioning in supportedTargetCapabilities && targetIsEmpty(),
                hasSavedAccounts = stateStore.state.value.shell.connectionSettings.connection.savedConnections.isNotEmpty(),
                accountTransferSupported = NaviampConnectCapability.ConnectionProvisioning in supportedTargetCapabilities &&
                    accountTransfersAvailable(),
            ),
        )
        // An authenticated incoming controller makes this device the playback owner. Retaining an
        // old outgoing selection would misroute local actions and let its reconnect displace this session.
        suspendAutomaticReconnectForManualPairing()
        playbackDestination.selectLocal()
        retryableRemoteCommands = emptyList()
        selectedTarget = null
        notice = null
        val connectedTarget = NaviampConnectTargetSession(
            sessionId = session.sessionId,
            protocolVersion = session.protocolVersion,
            initialSnapshot = snapshot,
            transport = NaviampConnectSessionTransport(session::sendOrderedEnvelope),
            executor = NaviampCoreConnectTargetCommandExecutor(
                playback,
                nowPlaying,
                catalog,
                stateStore,
                snapshots,
                offerProvisioning = { offer ->
                    trace(NaviampCoreConnectTraceKind.SetupOfferReceived, offer.setupId)
                    // Every authenticated session came from a displayed code or a trusted device.
                    if (pendingProvisioning != null || targetProvisioningJob?.isActive == true) {
                        false
                    } else {
                        pendingProvisioning = offer
                        pendingProvisioningSession = session
                        applyProvisioning()
                        true
                    }
                },
                accountTransfer = { command ->
                    // One copy at a time; it runs after the acknowledgement so the session stays responsive.
                    if (!accountTransfersAvailable() || targetAccountTransferJob?.isActive == true ||
                        targetProvisioningJob?.isActive == true
                    ) {
                        false
                    } else {
                        targetAccountTransferJob = controllerScope.launch { runTargetAccountTransfer(session, command) }
                        true
                    }
                },
                revealNowPlaying = revealTargetNowPlaying,
            ),
            initialOutboundSequence = session.nextOutboundSequence(),
        )
        authenticatedSession = session
        targetSession = connectedTarget
        trace(NaviampCoreConnectTraceKind.TargetSessionStarted)
        targetSnapshotFactory = snapshots
        lastObservedTargetPlayback = live
        updatePresenceRegistration()
        authenticatedSessionJob = controllerScope.launch { receiveTargetSession(session, connectedTarget) }
        return true
    }

    private suspend fun replaceTargetSession(session: NaviampConnectAuthenticatedSession): Boolean =
        targetSessionMutex.withLock {
            authenticatedSession?.let { previous ->
                runCatching {
                    targetSession?.notifySessionReplaced()
                        ?: previous.send(app.naviamp.domain.connect.NaviampConnectSessionReplaced)
                }
                closeAuthenticatedSession()
            }
            startTargetSession(session)
        }

    private suspend fun startControllerSession(session: NaviampConnectAuthenticatedSession): Boolean {
        val welcomeEnvelope = runCatching { session.receive() }.getOrNull() ?: return false
        val welcome = welcomeEnvelope.message as? NaviampConnectWelcome ?: return false
        if (welcome.sessionId != session.sessionId ||
            welcome.protocolVersion != session.protocolVersion ||
            welcome.target.deviceId != session.trust?.peerDevice?.deviceId
        ) {
            playbackDestination.incompatible()
            return false
        }
        val connectedController = NaviampConnectControllerSession(
            transport = NaviampConnectSessionTransport(session::sendOrderedEnvelope),
            requestIds = app.naviamp.app.NaviampConnectRequestIdFactory(services.newOpaqueId),
        )
        connectedController.connect(
            sessionId = session.sessionId,
            protocolVersion = session.protocolVersion,
            target = welcome.target,
            capabilities = welcome.capabilities,
            snapshot = welcome.snapshot,
            nextOutboundSequence = session.nextOutboundSequence(),
            lastReceivedSequence = welcomeEnvelope.sequence,
        )
        authenticatedSession = session
        updatePresenceRegistration()
        controllerTargetHasSavedAccounts = welcome.hasSavedAccounts ?: (welcome.snapshot.sourceIdentity != null)
        controllerAccountTransferSupported = welcome.accountTransferSupported &&
            NaviampConnectCapability.ConnectionProvisioning in welcome.capabilities && accountTransfersAvailable()
        controllerInitialSetupAllowed = welcome.initialSetupAllowed &&
            NaviampConnectCapability.ConnectionProvisioning in welcome.capabilities && welcome.snapshot.sourceIdentity == null
        adoptControllerSession(connectedController, welcome.companionProvisioningSupported)
        trace(NaviampCoreConnectTraceKind.ControllerSessionStarted)
        if (controllerInitialSetupAllowed) trace(NaviampCoreConnectTraceKind.InitialSetupAuthorized)
        authenticatedSessionJob = controllerScope.launch { receiveControllerSession(session, connectedController) }
        val retries = retryableRemoteCommands
        retryableRemoteCommands = emptyList()
        retries.forEach(::sendRemoteCommand)
        return true
    }

    internal fun adoptControllerSession(session: NaviampConnectControllerSession, companionProvisioningSupported: Boolean = false) {
        controllerCompanionProvisioningSupported = companionProvisioningSupported
        val connectedState = session.state.value
        connectedState.target?.let { target ->
            if (playbackDestination.selectedTrustedDeviceId() == null) {
                services.trust.load()
                    .firstOrNull { it.peerDevice.deviceId == target.deviceId }
                    ?.let(playbackDestination::select)
            }
            playbackDestination.connected(target)
            if (connectedState.snapshot.shouldResumeNaviampConnectPlaybackAuthority()) {
                playbackDestination.selectedTrustedDeviceId()
                    ?.let(playbackDestination::activatePlaybackAuthority)
            }
        }
        controllerSession = session
        notice = null
        startHeartbeat(session)
        publish()
    }

    private fun startHeartbeat(connected: NaviampConnectControllerSession) {
        heartbeatJob?.cancel()
        heartbeatJob = controllerScope.launch {
            while (controllerSession === connected) {
                delay(5_000L)
                val alive = try {
                    awaitNaviampConnectSocketOperation(controllerScope, 10_000L,
                        close = { if (controllerSession === connected) authenticatedSession?.close() },
                    ) { connected.heartbeat(); true } == true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) { false }
                if (!alive) {
                    expireControllerSession(connected)
                    return@launch
                }
                if (controllerProvisioningBusy) trace(NaviampCoreConnectTraceKind.SetupHeartbeatConfirmed,
                    provisioningResult?.first)
            }
        }
    }

    private fun expireControllerSession(connected: NaviampConnectControllerSession) {
        if (controllerSession !== connected) return
        trace(NaviampCoreConnectTraceKind.HeartbeatOrWriteTimedOut)
        notice = app.naviamp.ui.NaviampConnectStatusNotice.ConnectionTimedOut
        sessionEnded(null)
    }

    private suspend fun sendBounded(
        connected: NaviampConnectControllerSession,
        command: app.naviamp.domain.connect.NaviampConnectCommand,
    ): app.naviamp.app.NaviampConnectCommandSendResult? {
        val result = awaitNaviampConnectSocketOperation(controllerScope, 10_000L,
            close = { if (controllerSession === connected) authenticatedSession?.close() },
        ) { connected.send(command) }
        if (result == null) expireControllerSession(connected)
        return result
    }

    private suspend fun receiveTargetSession(
        session: NaviampConnectAuthenticatedSession,
        connectedTarget: NaviampConnectTargetSession,
    ) {
        runCatching {
            while (authenticatedSession === session) {
                val envelope = session.receive()
                if (envelope.message is app.naviamp.domain.connect.NaviampConnectPing && pendingProvisioning != null)
                    trace(NaviampCoreConnectTraceKind.SetupHeartbeatReceived, pendingProvisioning?.setupId)
                targetSessionMutex.withLock { connectedTarget.receive(envelope) }
            }
        }
        if (authenticatedSession === session) {
            trace(NaviampCoreConnectTraceKind.TargetReceiveEnded)
            // After an account copy the other device usually leaves at once; its result stays shown.
            val copyResult = statusMessage?.takeIf { it.text in AccountCopyResultStatuses }
            sessionEnded(NaviampConnectStatusText.ControllerDisconnected)
            if (copyResult != null) {
                statusMessage = copyResult
                publish()
            }
        }
    }

    private suspend fun receiveControllerSession(
        session: NaviampConnectAuthenticatedSession,
        connectedController: NaviampConnectControllerSession,
    ) {
        runCatching {
            while (authenticatedSession === session) {
                val envelope = session.receive()
                val message = envelope.message
                if (message is app.naviamp.domain.connect.NaviampConnectSessionReplaced) {
                    automaticReconnectSuppressed = true
                    sessionEnded(NaviampConnectStatusText.AnotherDeviceTookControl, reconnectAutomatically = false)
                    return
                }
                if (message is app.naviamp.domain.connect.NaviampConnectConnectionProvisioningResult) {
                    val pending = provisioningResult
                    if (pending != null && (message.setupId == pending.first ||
                            (message.setupId == null && !controllerInitialSetupAllowed))) {
                        trace(NaviampCoreConnectTraceKind.SetupResultReceived, message.setupId)
                        pending.second.complete(message)
                    }
                    continue
                }
                val transferId = when (message) {
                    is app.naviamp.domain.connect.NaviampConnectAccountTransferResult -> message.transferId
                    is app.naviamp.domain.connect.NaviampConnectAccountTransferPayload -> message.transferId
                    else -> null
                }
                if (transferId != null) {
                    accountTransferWaiter?.takeIf { it.first == transferId }?.second?.complete(message)
                    continue
                }
                if (message is app.naviamp.domain.connect.NaviampConnectErrorMessage) {
                    // A refused or failed transfer request ends the wait instead of timing out.
                    val transferCommand = connectedController.state.value.pendingRequests
                        .firstOrNull { it.requestId == envelope.responseToRequestId }?.command
                    val refusedId = (transferCommand as? app.naviamp.domain.connect.NaviampConnectOfferAccountTransfer)?.transferId
                        ?: (transferCommand as? app.naviamp.domain.connect.NaviampConnectRequestAccountTransfer)?.transferId
                    accountTransferWaiter?.takeIf { it.first == refusedId }?.second?.complete(null)
                    val offer = connectedController.state.value.pendingRequests
                        .firstOrNull { it.requestId == envelope.responseToRequestId }?.command as? NaviampConnectOfferConnectionProvisioning
                    val pending = provisioningResult
                    if (offer != null && pending != null && offer.setupId == pending.first) {
                        controllerSetupNeedsNewCode = offer.initialSetup
                        pending.second.complete(app.naviamp.domain.connect.NaviampConnectConnectionProvisioningResult(
                            false, "", pending.first, rejected = true))
                    }
                }
                connectedController.receive(envelope)
                if (connectedController.state.value.status ==
                    app.naviamp.app.NaviampConnectControllerConnectionStatus.Disconnected
                ) {
                    sessionEnded(NaviampConnectStatusText.Reconnecting)
                    return
                }
                if (connectedController.state.value.snapshot.shouldResumeNaviampConnectPlaybackAuthority()) {
                    playbackDestination.selectedTrustedDeviceId()
                        ?.let(playbackDestination::activatePlaybackAuthority)
                }
                publish()
            }
        }
        if (authenticatedSession === session) {
            trace(NaviampCoreConnectTraceKind.ControllerReceiveEnded)
            sessionEnded(NaviampConnectStatusText.DeviceDisconnected)
        }
    }

    private fun sessionEnded(message: NaviampConnectStatusText?, reconnectAutomatically: Boolean = true) {
        // Closing the session ends a waiting prompt or running setup with it, so say what happened.
        if (needsProvisioningCredential || controllerProvisioningBusy) {
            controllerSession?.state?.value?.target?.displayName?.let { name ->
                setupNotice = NaviampConnectStatusMessage(NaviampConnectStatusText.SetupInterrupted, listOf(name))
            }
        }
        // A picker's Continue belongs to the session it was asked in.
        pickerSignInFirst = null
        signInFirstRetry = null
        continueRetryJob?.cancel()
        continueRetryJob = null
        if (reconnectAutomatically) {
            retryableRemoteCommands += controllerSession
                ?.state
                ?.value
                ?.pendingRequests
                .orEmpty()
                .filter { it.idempotent }
                .map { it.command }
        } else {
            retryableRemoteCommands = emptyList()
        }
        closeAuthenticatedSession()
        if (reconnectAutomatically) playbackDestination.reconnecting() else playbackDestination.selectLocal()
        phase = NaviampConnectPairingUiPhase.Inactive
        report(message)
        publish()
        if (!reconnectAutomatically) return
        controllerScope.launch {
            delay(AutomaticReconnectDelayMillis)
            if (canPlayRemotely) ensureTrustedTargetListener()
            if (canControl) beginAutomaticTrustedReconnect()
        }
    }

    /** Keeps presence for trusted resume (and the open code panel's flag); never creates a code. */
    internal fun ensureTrustedTargetListener() {
        if (!canPlayRemotely || advertising == null) return
        if (!codeVisible && services.trust.load().isEmpty()) return
        if (identityState.value !is IdentityState.Ready) {
            withIdentity(::ensureTrustedTargetListener)
            return
        }
        ensurePresence(pairable = codeVisible)
        replaceUsedCode()
        publish()
    }

    private fun beginAutomaticTrustedReconnect() {
        if (automaticReconnectSuppressed || !canControl) return
        val discoveryController = discovery ?: return
        val trustedDeviceId = playbackDestination.selectedTrustedDeviceId() ?: return
        val trust = services.trust.load().firstOrNull {
            it.trustedDeviceId == trustedDeviceId &&
                it.peerDevice.canActAs(NaviampConnectDeviceRole.Target) &&
                services.credentials?.contains(it.peerDevice.deviceId) == true
        }
            ?: return
        if (controllerSession != null || reconnectJob?.isActive == true) return
        if (trust.trustedDeviceId in connectAgainDeviceIds) {
            // The device forgot this one; only the user's own reconnect or a new pairing tries again.
            playbackDestination.unavailable()
            publish()
            return
        }
        pendingTrustedDeviceId = trust.trustedDeviceId
        playbackDestination.connecting(trust.trustedDeviceId)
        phase = NaviampConnectPairingUiPhase.Starting
        status = "Looking for ${trust.displayName}…"
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.LookingForDevice, listOf(trust.displayName))
        discoveryController.start()
        publish()
        attemptPendingTrustedReconnect(discoveryController.state.value.targets)
    }

    private fun scheduleAutomaticTrustedReconnect() {
        if (automaticReconnectSuppressed || !canControl) return
        if (automaticReconnectRetryJob?.isActive == true) return
        automaticReconnectRetryJob = controllerScope.launch {
            delay(AutomaticReconnectRetryMillis)
            automaticReconnectRetryJob = null
            beginAutomaticTrustedReconnect()
        }
    }

    private fun closeAuthenticatedSession() {
        if (authenticatedSession != null) trace(NaviampCoreConnectTraceKind.SessionClosed)
        controllerProvisioningJob?.cancel()
        controllerProvisioningJob = null
        controllerProvisioningAttemptId = null
        targetProvisioningJob?.cancel()
        targetProvisioningJob = null
        provisioningResult?.second?.cancel()
        provisioningResult = null
        controllerProvisioningBusy = false
        needsProvisioningCredential = false
        provisioningCredentialSourceId = null
        controllerInitialSetupAllowed = false
        postConnectOpen = false
        postConnectSignIn = false
        postConnectPendingPlay = null
        postConnectSignInFailed = false
        controllerCompanionProvisioningSupported = false
        controllerSetupNeedsNewCode = false
        heartbeatJob?.cancel()
        heartbeatJob = null
        activeReconnectConnection?.close()
        activeReconnectConnection = null
        targetSnapshotPublishJob?.cancel()
        targetSnapshotPublishJob = null
        authenticatedSessionJob?.cancel()
        authenticatedSessionJob = null
        authenticatedSession?.close()
        authenticatedSession = null
        targetSession = null
        targetSnapshotFactory = null
        lastObservedTargetPlayback = null
        controllerSession?.disconnect()
        controllerSession = null
        pendingProvisioning = null
        pendingProvisioningSession = null
        updatePresenceRegistration()
    }

    private fun stopControlling() {
        notice = null
        retryableRemoteCommands = emptyList()
        pendingContinue = null
        pickerSignInFirst = null
        signInFirstRetry = null
        continueRetryJob?.cancel()
        continueRetryJob = null
        val targetName = controllerSession?.state?.value?.target?.displayName ?: return
        automaticReconnectSuppressed = true
        automaticReconnectRetryJob?.cancel()
        automaticReconnectRetryJob = null
        pendingTrustedDeviceId = null
        // Watched presence keeps discovering the devices it shows.
        if (!presence.watching) discovery?.stop()
        closeAuthenticatedSession()
        playbackDestination.selectLocal()
        phase = NaviampConnectPairingUiPhase.Inactive
        status = "Stopped controlling $targetName. The TV will keep playing."
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.StoppedControllingDeviceTheTvWillKeepPlaying, listOf(targetName))
        publish()
    }

    private fun sendRemoteCommand(
        command: app.naviamp.domain.connect.NaviampConnectCommand,
        activatesPlaybackAuthority: Boolean = false,
    ) {
        val connected = controllerSession ?: return
        val trustedDeviceId = playbackDestination.selectedTrustedDeviceId()
        controllerScope.launch {
            when (val result = sendBounded(connected, command)) {
                is app.naviamp.app.NaviampConnectCommandSendResult.Sent -> {
                    val completed = awaitRemoteCommand(connected, result.requestId)
                    if (controllerSession !== connected) return@launch
                    if (completed is app.naviamp.app.NaviampConnectRequestTerminalResult.Acknowledged) {
                        if (activatesPlaybackAuthority) trustedDeviceId?.let(playbackDestination::activatePlaybackAuthority)
                        status = null
                    } else if (completed is app.naviamp.app.NaviampConnectRequestTerminalResult.ProtocolRejected) {
                        applyRemoteCommandError(completed.error)
                    }
                }
                is app.naviamp.app.NaviampConnectCommandSendResult.Rejected -> applyRemoteCommandError(result.error)
                is app.naviamp.app.NaviampConnectCommandSendResult.Failed -> handleControllerWriteFailure(connected, result.result)
                null -> return@launch
            }
            publish()
        }
    }

    /**
     * Sends this device's queue to the connected device. [continued] is the picker's Continue: a
     * device without this account then offers "Sign in <device> first" in the picker instead of
     * the source-mismatch dialog.
     */
    private fun handoffLocalQueue(playing: Boolean? = null, continued: NaviampCoreConnectContinueRequest? = null) {
        val playback = localPlayback
        val live = playback?.connectLiveState()
        val identity = sourceIdentity()
        val problem = naviampCoreConnectQueueHandoffProblem(
            hasPlayback = playback != null,
            hasCurrentQueueItem = live?.queue?.current != null,
            hasSourceIdentity = identity != null,
            connected = controllerSession != null,
        )
        if (problem != null) {
            trace(NaviampCoreConnectTraceKind.QueueHandoffBlocked)
            report(problem)
            publish()
            return
        }
        val connected = checkNotNull(controllerSession)
        val trustedDeviceId = playbackDestination.selectedTrustedDeviceId()
        controllerScope.launch {
            status = "Sending this queue to ${connected.state.value.target?.displayName ?: "the TV"}…"
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.SendingThisQueueToDevice, listOf(connected.state.value.target?.displayName))
            publish()
            val handoff = if (playing == null) {
                naviampCoreConnectQueueHandoff(checkNotNull(live), checkNotNull(identity))
            } else {
                naviampCoreConnectQueueHandoff(checkNotNull(live), checkNotNull(identity), playing)
            }
            trace(NaviampCoreConnectTraceKind.QueueHandoffSent)
            when (val sent = sendBounded(connected, handoff)) {
                null -> return@launch
                is app.naviamp.app.NaviampConnectCommandSendResult.Rejected ->
                    if (!offerSignInFirst(continued, sent.error)) applyRemoteCommandError(sent.error)
                is app.naviamp.app.NaviampConnectCommandSendResult.Failed ->
                    handleControllerWriteFailure(connected, sent.result)
                is app.naviamp.app.NaviampConnectCommandSendResult.Sent -> {
                    val completed = awaitRemoteCommand(connected, sent.requestId)
                    if (controllerSession !== connected) return@launch
                    trace(
                        if (completed is app.naviamp.app.NaviampConnectRequestTerminalResult.Acknowledged) {
                            NaviampCoreConnectTraceKind.QueueHandoffAcknowledged
                        } else {
                            NaviampCoreConnectTraceKind.QueueHandoffNotAcknowledged
                        },
                    )
                    if (completed is app.naviamp.app.NaviampConnectRequestTerminalResult.Acknowledged) {
                        trustedDeviceId?.let(playbackDestination::activatePlaybackAuthority)
                        // The target now plays this queue; stop this device's own audio. Pause is not
                        // accepted while buffering, so a buffering stream is stopped, as for Cast.
                        localPlayback?.let { local ->
                            if (!local.executeConnectPlayback(NaviampConnectPause)) {
                                local.executeConnectPlayback(app.naviamp.domain.connect.NaviampConnectStop)
                            }
                        }
                        status = "Queue sent to ${connected.state.value.target?.displayName ?: "the playback device"}."
                        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.QueueSentToDevice, listOf(connected.state.value.target?.displayName))
                    } else if (!offerSignInFirst(continued,
                            (completed as? app.naviamp.app.NaviampConnectRequestTerminalResult.ProtocolRejected)?.error)) {
                        applyRemoteCommandFailure(
                            completed,
                            NaviampConnectStatusText.PlaybackDeviceDidNotRespond,
                        )
                    }
                }
            }
            publish()
        }
    }

    /** The picker's Continue reached a device without this account: offer sign-in inline. */
    private fun offerSignInFirst(
        continued: NaviampCoreConnectContinueRequest?,
        error: app.naviamp.domain.connect.NaviampConnectErrorMessage?,
    ): Boolean {
        if (continued == null || error?.code != NaviampConnectErrorCode.SourceMismatch) return false
        pickerSignInFirst = continued
        status = null
        statusMessage = null
        return true
    }

    private fun provisionTarget(password: String? = null) {
        val sessions = providerSessions ?: return
        val connected = controllerSession ?: return
        if (controllerProvisioningBusy) return
        if (controllerSetupNeedsNewCode) {
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.SetupNewCodeRequired)
            publish()
            return
        }
        val sourceId = sessions.currentSourceId()
        if (sourceId == null) {
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ConnectThisDeviceToTheServerYouWantToConfigureOnTheTv)
            publish()
            return
        }
        if (password != null && sourceId != provisioningCredentialSourceId) return
        sourceMismatchRecoveryVisible = false
        setupNotice = null
        controllerProvisioningBusy = true
        val attemptId = services.newOpaqueId()
        controllerProvisioningAttemptId = attemptId
        status = null
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.PreparingThisConnectionForSecureTvSetup)
        publish()
        controllerProvisioningJob = controllerScope.launch {
            var signedIn = false
            val pending = services.newOpaqueId() to kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.connect.NaviampConnectConnectionProvisioningResult>()
            try {
                if (password != null && localConnection?.updateProvisioningCredential(sourceId, password) != true) {
                    provisioningFailed()
                    return@launch
                }
                val editable = sessions.currentProvisioningConnection()
                if (controllerSession !== connected) return@launch
                if (editable == null || sessions.currentSourceId() != sourceId) {
                    // A prompt for a source that is no longer active could not be answered.
                    needsProvisioningCredential = false
                    provisioningCredentialSourceId = null
                    provisioningFailed()
                    return@launch
                }
                val saved = localSettingsSnapshot()?.serverProfiles?.firstOrNull { it.id == sourceId }
                when (val exported = editable.form.toConnectProvisioningExport(saved)) {
                    NaviampCoreConnectProvisioningExport.ApiKeyAccount -> {
                        needsProvisioningCredential = false
                        provisioningCredentialSourceId = null
                        signedIn = provisionApiKeyAccount(connected, sourceId)
                    }
                    is NaviampCoreConnectProvisioningExport.Unsupported -> {
                        needsProvisioningCredential = exported.credentialUnavailable
                        provisioningCredentialSourceId = sourceId.takeIf { exported.credentialUnavailable }
                        status = null
                        statusMessage = NaviampConnectStatusMessage(if (exported.credentialUnavailable)
                            NaviampConnectStatusText.SetupPasswordRequired else
                            NaviampConnectStatusText.CouldNotValidateThatConnectionCheckTheServerAndCredentialThenRetry)
                    }
                    is NaviampCoreConnectProvisioningExport.Ready -> {
                        if (exported.profile.aurralCompanion != null && !controllerCompanionProvisioningSupported) {
                            provisioningFailed()
                            return@launch
                        }
                        needsProvisioningCredential = false
                        provisioningCredentialSourceId = null
                        provisioningResult = pending
                        when (val sent = sendBounded(connected, NaviampConnectOfferConnectionProvisioning(
                            profile = exported.profile,
                            portableSettings = stateStore.state.value.toConnectPortableSettings(),
                            initialSetup = controllerInitialSetupAllowed,
                            setupId = pending.first,
                        ))) {
                            is app.naviamp.app.NaviampConnectCommandSendResult.Sent -> {
                                trace(NaviampCoreConnectTraceKind.SetupOfferSent, pending.first)
                                statusMessage = NaviampConnectStatusMessage(if (controllerInitialSetupAllowed)
                                    NaviampConnectStatusText.PreparingThisConnectionForSecureTvSetup else
                                    NaviampConnectStatusText.ApproveSetupOnDevice,
                                    listOf(connected.state.value.target?.displayName))
                                publish()
                                val result = withTimeoutOrNull(60_000L) { pending.second.await() }
                                if (controllerSession !== connected) return@launch
                                if (result?.succeeded == true) {
                                    signedIn = true
                                    controllerInitialSetupAllowed = false
                                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.TvSetupCompletedSecurely)
                                } else if (controllerSetupNeedsNewCode) {
                                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.SetupNewCodeRequired)
                                } else if (result == null) {
                                    trace(NaviampCoreConnectTraceKind.SetupResultTimedOut, pending.first)
                                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.SetupTimedOut)
                                } else if (result.rejected) {
                                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ConnectionSetupRequestRejected)
                                } else {
                                    // The target does not say why it failed. Ask for a password only when
                                    // the source refuses this one here too; a typed one was just accepted.
                                    val credential = if (password != null) NaviampCoreCredentialCheck.Accepted
                                        else checkSentCredential(sourceId, exported.profile.password)
                                    if (controllerSession !== connected) return@launch
                                    if (sessions.currentSourceId() != sourceId) {
                                        provisioningFailed()
                                        return@launch
                                    }
                                    if (credential == NaviampCoreCredentialCheck.Accepted) {
                                        statusMessage = NaviampConnectStatusMessage(
                                            NaviampConnectStatusText.SetupTargetCouldNotConnect,
                                            listOf(connected.state.value.target?.displayName))
                                    } else {
                                        provisioningFailed()
                                    }
                                    if (credential == NaviampCoreCredentialCheck.Rejected) {
                                        needsProvisioningCredential = true
                                        provisioningCredentialSourceId = sourceId
                                    }
                                }
                            }
                            null -> Unit // The bounded write already entered connection recovery.
                            is app.naviamp.app.NaviampConnectCommandSendResult.Rejected ->
                                statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ConnectionSetupRequestRejected)
                            is app.naviamp.app.NaviampConnectCommandSendResult.Failed ->
                                handleControllerWriteFailure(connected, sent.result)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (controllerSession === connected) provisioningFailed()
            } finally {
                if (provisioningResult === pending) provisioningResult = null
                pending.second.cancel()
                if (controllerSession === connected && controllerProvisioningAttemptId == attemptId) {
                    controllerProvisioningAttemptId = null
                    controllerProvisioningBusy = false
                    // The sheet and the password prompt show the outcome themselves.
                    if (!signedIn && !needsProvisioningCredential && !postConnectOpen) setupNotice = statusMessage
                    postConnectSignInFinished(signedIn)
                    publish()
                }
            }
        }
    }

    private suspend fun checkSentCredential(sourceId: String, password: String): NaviampCoreCredentialCheck =
        withTimeoutOrNull(SavedCredentialCheckTimeoutMillis) {
            localConnection?.checkSavedProvisioningCredential(sourceId, password)
        } ?: NaviampCoreCredentialCheck.Unknown

    /**
     * Sets the target up with an account that signs in with an API key: a setup offer carries only a
     * password, so the one account travels as an account transfer. Returns whether it arrived.
     */
    private suspend fun provisionApiKeyAccount(connected: NaviampConnectControllerSession, sourceId: String): Boolean {
        if (!controllerAccountTransferSupported) {
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.SetupApiKeyUnsupported,
                listOf(connected.state.value.target?.displayName))
            return false
        }
        val waiter = services.newOpaqueId() to
            kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.connect.NaviampConnectMessage?>()
        val outcome = try {
            accountTransferWaiter = waiter
            // As in the post-connect sheet, settings follow the account onto an empty device only.
            sendAccounts(connected, waiter, includeSettings = !controllerTargetHasSavedAccounts, onlySourceId = sourceId)
        } finally {
            if (accountTransferWaiter === waiter) accountTransferWaiter = null
            waiter.second.cancel()
        }
        if (controllerSession !== connected) return false
        val arrived = outcome is AccountCopyOutcome.Copied && outcome.results.any { it.copied() }
        if (arrived) {
            controllerInitialSetupAllowed = false
            statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.TvSetupCompletedSecurely)
        } else {
            provisioningFailed()
        }
        return arrived
    }

    /**
     * Copies every chosen account (and the settings when chosen) to the connected device, or pulls
     * the connected device's accounts onto this one (#714). One transfer runs at a time.
     */
    private fun transferAccounts() {
        val connected = controllerSession ?: return
        val importer = accountImporter ?: return
        if (controllerProvisioningBusy) return
        val deviceName = connected.state.value.target?.displayName
        val pull = postConnectPull
        controllerProvisioningBusy = true
        postConnectResults = emptyList()
        status = null
        statusMessage = NaviampConnectStatusMessage(
            if (pull) NaviampConnectStatusText.GettingAccountsFromDevice else NaviampConnectStatusText.SigningInDevice,
            listOf(deviceName),
        )
        publish()
        val transferId = services.newOpaqueId()
        val waiter = transferId to kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.connect.NaviampConnectMessage?>()
        controllerProvisioningJob = controllerScope.launch {
            var outcome: AccountCopyOutcome = AccountCopyOutcome.Failed
            try {
                accountTransferWaiter = waiter
                outcome = if (pull) pullAccounts(connected, importer, waiter) else sendAccounts(connected, waiter)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                outcome = AccountCopyOutcome.Failed
            } finally {
                if (accountTransferWaiter === waiter) accountTransferWaiter = null
                waiter.second.cancel()
                if (controllerSession === connected) {
                    controllerProvisioningBusy = false
                    accountCopyFinished(outcome, deviceName, pull)
                    publish()
                }
            }
        }
    }

    private sealed interface AccountCopyOutcome {
        data object Failed : AccountCopyOutcome
        data object Nothing : AccountCopyOutcome
        data class Copied(val results: List<app.naviamp.domain.connect.NaviampConnectAccountResult>) : AccountCopyOutcome
    }

    /** Sends the accounts chosen in the post-connect sheet, or only [onlySourceId] when it is given. */
    private suspend fun sendAccounts(
        connected: NaviampConnectControllerSession,
        waiter: Pair<String, kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.connect.NaviampConnectMessage?>>,
        includeSettings: Boolean = postConnectIncludeSettings,
        onlySourceId: String? = null,
    ): AccountCopyOutcome {
        val snapshot = localSettingsSnapshot() ?: return AccountCopyOutcome.Failed
        val visibleIds = app.naviamp.domain.connect.naviampConnectTransferReadiness(
            snapshot.serverProfiles, providerSessions?.currentSourceId()).keys
        val transfer = app.naviamp.domain.connect.buildNaviampConnectAccountTransfer(
            snapshot = snapshot,
            activeSourceId = providerSessions?.currentSourceId(),
            includeSettings = includeSettings,
            selectedSourceIds = onlySourceId?.let(::setOf) ?: (visibleIds - postConnectDeselected),
            typedSecrets = postConnectTypedSecrets.toMap(),
            nowEpochMillis = services.nowEpochMillis(),
            deviceId = localIdentity.deviceId,
        )
        if (transfer.credentials.isEmpty()) {
            // Nothing can travel; report each chosen account so the user sees why.
            return if (transfer.skipped.isEmpty()) AccountCopyOutcome.Nothing
            else AccountCopyOutcome.Copied(transfer.skipped.map(::skippedResult))
        }
        return when (val sent = sendBounded(connected,
            app.naviamp.domain.connect.NaviampConnectOfferAccountTransfer(waiter.first, transfer))) {
            is app.naviamp.app.NaviampConnectCommandSendResult.Sent -> {
                trace(NaviampCoreConnectTraceKind.SetupOfferSent, waiter.first)
                val result = withTimeoutOrNull(naviampCoreAccountTransferTimeoutMillis(transfer.credentials.size)) {
                    waiter.second.await()
                } as? app.naviamp.domain.connect.NaviampConnectAccountTransferResult
                if (result == null) AccountCopyOutcome.Failed else {
                    trace(NaviampCoreConnectTraceKind.SetupResultReceived, waiter.first)
                    AccountCopyOutcome.Copied(result.results)
                }
            }
            is app.naviamp.app.NaviampConnectCommandSendResult.Failed -> {
                handleControllerWriteFailure(connected, sent.result)
                AccountCopyOutcome.Failed
            }
            else -> AccountCopyOutcome.Failed
        }
    }

    private suspend fun pullAccounts(
        connected: NaviampConnectControllerSession,
        importer: NaviampCoreAccountTransferImporter,
        waiter: Pair<String, kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.connect.NaviampConnectMessage?>>,
    ): AccountCopyOutcome {
        val sent = sendBounded(connected, app.naviamp.domain.connect.NaviampConnectRequestAccountTransfer(
            waiter.first, includeSettings = postConnectIncludeSettings))
        if (sent !is app.naviamp.app.NaviampConnectCommandSendResult.Sent) {
            if (sent is app.naviamp.app.NaviampConnectCommandSendResult.Failed) handleControllerWriteFailure(connected, sent.result)
            return AccountCopyOutcome.Failed
        }
        val payload = withTimeoutOrNull(NaviampCoreAccountTransferAccountTimeoutMillis) { waiter.second.await() }
            as? app.naviamp.domain.connect.NaviampConnectAccountTransferPayload
            ?: return AccountCopyOutcome.Failed
        val transfer = payload.transfer ?: return AccountCopyOutcome.Nothing
        if (transfer.credentials.isEmpty() && transfer.skipped.isEmpty()) return AccountCopyOutcome.Nothing
        return AccountCopyOutcome.Copied(importer.import(transfer).results)
    }

    private fun skippedResult(skipped: app.naviamp.domain.connect.NaviampConnectSkippedAccount) =
        app.naviamp.domain.connect.NaviampConnectAccountResult(
            displayName = skipped.displayName,
            providerId = skipped.providerId,
            outcome = when (skipped.reason) {
                app.naviamp.domain.connect.NaviampConnectAccountSkipReason.NeedsPassword ->
                    app.naviamp.domain.connect.NaviampConnectAccountOutcome.NeedsPassword
                app.naviamp.domain.connect.NaviampConnectAccountSkipReason.SetUpOnDevice ->
                    app.naviamp.domain.connect.NaviampConnectAccountOutcome.SetUpOnDevice
            },
        )

    /**
     * A copy where every account arrived finishes the user's choice (Done or Play on). Anything left
     * to do keeps the sheet open with each account's outcome; the next tap finishes without retrying.
     */
    private fun accountCopyFinished(outcome: AccountCopyOutcome, deviceName: String?, pull: Boolean) {
        val succeeded = outcome is AccountCopyOutcome.Copied && outcome.results.any { it.copied() }
        val complete = outcome is AccountCopyOutcome.Copied && outcome.results.all { it.copied() }
        status = null
        statusMessage = when {
            complete -> NaviampConnectStatusMessage(
                if (pull) NaviampConnectStatusText.SignedInFromDevice else NaviampConnectStatusText.DeviceIsSignedIn,
                listOf(deviceName))
            outcome is AccountCopyOutcome.Copied -> NaviampConnectStatusMessage(NaviampConnectStatusText.SomeAccountsNeedAttention)
            outcome is AccountCopyOutcome.Nothing -> NaviampConnectStatusMessage(NaviampConnectStatusText.NoAccountsToCopy, listOf(
                if (pull) deviceName else services.trust.selfName() ?: services.displayName))
            else -> NaviampConnectStatusMessage(NaviampConnectStatusText.AccountCopyFailed)
        }
        if (succeeded && !pull) controllerTargetHasSavedAccounts = true
        if (!postConnectOpen) return
        if (complete && !pull && retryContinueAfterSignIn()) return
        if (complete) {
            val pending = postConnectPendingPlay
            val signedIn = statusMessage
            postConnectSignIn = false
            postConnectSignInFailed = false
            if (pending != null) completePostConnect(pending)
            // Done leaves the other device alone; the sign-in result is the useful message.
            if (pending == false) statusMessage = signedIn
            return
        }
        postConnectResults = (outcome as? AccountCopyOutcome.Copied)?.results.orEmpty()
        postConnectSignInFailed = true
        postConnectChoosing = false
    }

    private fun app.naviamp.domain.connect.NaviampConnectAccountResult.copied(): Boolean =
        outcome == app.naviamp.domain.connect.NaviampConnectAccountOutcome.Added ||
            outcome == app.naviamp.domain.connect.NaviampConnectAccountOutcome.Updated

    private fun provisioningFailed() {
        status = null
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.CouldNotValidateThatConnectionCheckTheServerAndCredentialThenRetry)
    }

    /**
     * The target's side of a full account transfer (#714): a sent copy is imported and answered with
     * each account's outcome; a pull request is answered with this device's accounts. The other
     * device is authenticated by a displayed code or an existing trust, so no prompt is shown.
     */
    private suspend fun runTargetAccountTransfer(
        session: NaviampConnectAuthenticatedSession,
        command: app.naviamp.domain.connect.NaviampConnectCommand,
    ) {
        val requester = session.trust?.peerDevice?.displayName
        try {
            when (command) {
                is app.naviamp.domain.connect.NaviampConnectOfferAccountTransfer -> {
                    val importer = accountImporter ?: return
                    trace(NaviampCoreConnectTraceKind.SetupValidationStarted, command.transferId)
                    status = null
                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ValidatingDevice, listOf(requester))
                    publish()
                    val imported = importer.import(command.transfer)
                    trace(NaviampCoreConnectTraceKind.SetupValidationSucceeded, command.transferId)
                    statusMessage = NaviampConnectStatusMessage(
                        if (imported.results.any { it.copied() }) NaviampConnectStatusText.SignedInFromDevice
                        else NaviampConnectStatusText.AccountCopyFailed,
                        listOf(requester),
                    )
                    publishTargetPlaybackSnapshot()
                    awaitNaviampConnectSocketOperation(controllerScope, 10_000L, session::close) {
                        session.send(app.naviamp.domain.connect.NaviampConnectAccountTransferResult(
                            transferId = command.transferId,
                            results = imported.results,
                            settingsApplied = imported.settingsApplied,
                            activated = imported.activated,
                        ))
                    }
                }
                is app.naviamp.domain.connect.NaviampConnectRequestAccountTransfer -> {
                    val snapshot = localSettingsSnapshot()
                    val transfer = snapshot?.let {
                        app.naviamp.domain.connect.buildNaviampConnectAccountTransfer(
                            snapshot = it,
                            activeSourceId = providerSessions?.currentSourceId(),
                            includeSettings = command.includeSettings,
                            nowEpochMillis = services.nowEpochMillis(),
                            deviceId = localIdentity.deviceId,
                        )
                    }?.takeIf { it.credentials.isNotEmpty() || it.skipped.isNotEmpty() }
                    awaitNaviampConnectSocketOperation(controllerScope, 10_000L, session::close) {
                        session.send(app.naviamp.domain.connect.NaviampConnectAccountTransferPayload(
                            command.transferId, transfer))
                    }
                    if (transfer != null && transfer.credentials.isNotEmpty()) {
                        // The serving device shows what it sent.
                        status = null
                        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.SentAccountsToDevice, listOf(requester))
                    }
                }
                else -> Unit
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (authenticatedSession === session) statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.AccountCopyFailed)
        } finally {
            if (authenticatedSession === session) publish()
        }
    }

    /** Applies a setup offer from an authenticated session; no approval is needed. */
    private fun applyProvisioning() {
        val offer = pendingProvisioning ?: return
        val requestingSession = pendingProvisioningSession ?: return
        if (requestingSession !== authenticatedSession || targetProvisioningJob?.isActive == true) return
        val connection = targetConnection ?: return
        val settings = targetSettings ?: return
        trace(NaviampCoreConnectTraceKind.SetupValidationStarted, offer.setupId)
        status = null
        statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ValidatingDevice,
            listOf(offer.profile.displayName.ifBlank { offer.profile.serverUrl }))
        publish()
        targetProvisioningJob = controllerScope.launch {
            try {
                val connected = withTimeoutOrNull(45_000L) {
                    connection.provisionConnect(offer.profile.toConnectionFormState())
                } == true
                if (authenticatedSession !== requestingSession || pendingProvisioning !== offer) return@launch
                trace(if (connected) NaviampCoreConnectTraceKind.SetupValidationSucceeded
                    else NaviampCoreConnectTraceKind.SetupValidationFailed, offer.setupId)
                if (connected) {
                    offer.portableSettings?.let(settings::applyConnectPortableSettings)
                    statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.TvSetupCompletedSecurely)
                    publishTargetPlaybackSnapshot()
                } else provisioningFailed()
                // Failed validation can be retried with a corrected offer during the live code grant.
                pendingProvisioning = null
                pendingProvisioningSession = null
                awaitNaviampConnectSocketOperation(controllerScope, 10_000L, requestingSession::close) {
                    requestingSession.send(app.naviamp.domain.connect.NaviampConnectConnectionProvisioningResult(
                        succeeded = connected, message = "", setupId = offer.setupId,
                    ))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (authenticatedSession === requestingSession) {
                    pendingProvisioning = null
                    pendingProvisioningSession = null
                    provisioningFailed()
                }
            } finally {
                if (authenticatedSession === requestingSession) publish()
            }
        }
    }

    private fun receiveRemoteQueue() {
        val connected = controllerSession ?: return
        val playback = localPlayback ?: return
        val remote = connected.state.value.snapshot ?: return
        val localIdentity = sourceIdentity() ?: return
        val remoteIdentity = remote.sourceIdentity ?: return
        if (!localIdentity.isCompatibleWith(remoteIdentity)) {
            sourceMismatchRecoveryVisible = true
            status = null
            publish()
            return
        }
        controllerScope.launch {
            val wasPlaying = remote.playback.state ==
                app.naviamp.domain.connect.NaviampConnectPlaybackState.Playing
            if (wasPlaying && !sendRemoteCommandAndAwait(NaviampConnectPause)) {
                status = "The TV did not pause, so its queue was left in place."
                statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.TheTvDidNotPauseSoItsQueueWasLeftInPlace)
                publish()
                return@launch
            }
            val accepted = playback.handoffConnectQueue(
                NaviampConnectHandoffQueue(
                    sourceIdentity = remoteIdentity,
                    queue = remote.queue,
                    positionMillis = remote.playback.positionMillis,
                    repeatMode = remote.playback.repeatMode,
                    shuffled = remote.playback.shuffled,
                    playing = wasPlaying,
                ),
            )
            if (!accepted) {
                if (wasPlaying) sendRemoteCommand(NaviampConnectPlay)
                status = "This device could not resolve every track, so the TV kept playback authority."
                statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.ThisDeviceCouldNotResolveEveryTrackSoTheTvKeptPlaybackAuthority)
            } else {
                status = "The TV queue is now playing on this device."
                statusMessage = NaviampConnectStatusMessage(NaviampConnectStatusText.TheTvQueueIsNowPlayingOnThisDevice)
            }
            publish()
        }
    }

    private suspend fun sendRemoteCommandAndAwait(
        command: app.naviamp.domain.connect.NaviampConnectCommand,
    ): Boolean {
        val connected = controllerSession ?: return false
        return when (val sent = sendBounded(connected, command)) {
            null -> false
            is app.naviamp.app.NaviampConnectCommandSendResult.Sent ->
                awaitRemoteCommand(connected, sent.requestId) is
                    app.naviamp.app.NaviampConnectRequestTerminalResult.Acknowledged
            is app.naviamp.app.NaviampConnectCommandSendResult.Rejected -> false
            is app.naviamp.app.NaviampConnectCommandSendResult.Failed -> {
                handleControllerWriteFailure(connected, sent.result)
                false
            }
        }
    }

    private suspend fun awaitRemoteCommand(
        connected: NaviampConnectControllerSession,
        requestId: String,
    ): app.naviamp.app.NaviampConnectRequestTerminalResult {
        val result = connected.awaitTerminalResult(requestId, 10_000L, retainOnTimeout = true)
        if (result == app.naviamp.app.NaviampConnectRequestTerminalResult.TimedOut) expireControllerSession(connected)
        return result
    }

    private fun applyRemoteCommandError(error: app.naviamp.domain.connect.NaviampConnectErrorMessage) {
        if (error.code == NaviampConnectErrorCode.SourceMismatch) {
            sourceMismatchRecoveryVisible = true
            status = null
        } else {
            report(error.code.statusText())
        }
    }

    private fun applyRemoteCommandFailure(
        result: app.naviamp.app.NaviampConnectRequestTerminalResult,
        fallback: NaviampConnectStatusText,
    ) {
        val rejection = result as? app.naviamp.app.NaviampConnectRequestTerminalResult.ProtocolRejected
        if (rejection?.error?.code == NaviampConnectErrorCode.SourceMismatch) {
            applyRemoteCommandError(rejection.error)
        } else {
            report(result.remoteCommandFailureText(fallback))
        }
    }

    private fun dismissSourceMismatchRecovery() {
        sourceMismatchRecoveryVisible = false
        status = null
        publish()
    }

    private fun handleControllerWriteFailure(
        connected: NaviampConnectControllerSession,
        failure: app.naviamp.app.NaviampConnectRequestTerminalResult.WriteFailed,
    ) {
        if (controllerSession !== connected) return
        sessionEnded(NaviampConnectStatusText.Reconnecting)
    }

    private suspend fun publishTargetPlaybackSnapshot() {
        val connectedTarget = targetSession ?: return
        val snapshots = targetSnapshotFactory ?: return
        val playback = targetPlayback ?: return
        targetSessionMutex.withLock {
            if (targetSession !== connectedTarget) return@withLock
            val current = connectedTarget.snapshot()
            val projected = snapshots.create(
                revision = current.revision,
                live = playback.connectLiveState(),
                volumePercent = stateStore.state.value.shell.playback.settings.volumePercent,
                visibleSurface = current.playback.visibleSurface,
            )
            if (projected != current) {
                connectedTarget.publishLocalSnapshot(projected.copy(revision = current.revision + 1))
            }
        }
    }

    /** Closing the code panel ends the offer only; a live session and trusted presence continue. */
    private fun stopPairingMode() {
        codeVisible = false
        codeFailures = 0
        codeRetryJob?.cancel()
        codeRetryJob = null
        advertisingFailure = null
        resetPairingOfferKeepingListener()
        if (canPlayRemotely && services.trust.load().isNotEmpty()) {
            ensurePresence(pairable = false)
        } else if (authenticatedSession == null) {
            closeTargetResources()
        }
        phase = NaviampConnectPairingUiPhase.Inactive
        status = null
        publish()
    }

    /** The listener failed: bring presence (and a visible code) back after a short pause. */
    private fun restorePresenceLater() {
        if (!canPlayRemotely) return
        controllerScope.launch {
            delay(AutomaticReconnectRetryMillis)
            if (listener != null) return@launch
            if (codeVisible) issueCode() else ensureTrustedTargetListener()
        }
    }

    /** The offer is used or gone while the panel is still open: show the next code. */
    private fun replaceUsedCode() {
        if (codeVisible && targetPairing.displayCode() == null && codeRetryJob == null) issueCode()
    }

    /**
     * A failed code attempt rotates the code while the panel stays open. After
     * [MaximumCodeFailures] failures new codes pause for [CodeFailureLockoutMillis].
     * Returns true when a new code is (or will be) shown.
     */
    private fun codeAttemptFailed(): Boolean {
        if (!codeVisible) {
            resetPairingOfferKeepingListener()
            ensureTrustedTargetListener()
            return false
        }
        codeFailures += 1
        if (codeFailures < MaximumCodeFailures) {
            issueCode()
            return true
        }
        resetPairingOfferKeepingListener()
        ensurePresence(pairable = false)
        codeRetryJob = controllerScope.launch {
            delay(CodeFailureLockoutMillis)
            codeRetryJob = null
            codeFailures = 0
            if (codeVisible) issueCode()
        }
        report(NaviampConnectStatusText.TooManyAttempts)
        return false
    }

    private fun resetPairingOfferKeepingListener() {
        pendingTargetPairing?.reject()
        pendingTargetPairing = null
        pairingExpiryJob?.cancel()
        pairingExpiryJob = null
        pairingHandshakeJob?.cancel()
        pairingHandshakeJob = null
        activePairingHandshake?.cancel(services.nowEpochMillis())
        activePairingHandshake = null
        acceptedPairingConnection?.close()
        acceptedPairingConnection = null
        targetPairing.stop()
    }

    private fun closeTargetResources() {
        presenceAdvertisement = null
        advertising?.stop()
        pairingExpiryJob?.cancel()
        pairingExpiryJob = null
        pairingHandshakeJob?.cancel()
        pairingHandshakeJob = null
        activePairingHandshake?.cancel(services.nowEpochMillis())
        activePairingHandshake = null
        listenerJob?.cancel()
        listenerJob = null
        acceptedPairingConnection?.close()
        acceptedPairingConnection = null
        listener?.close()
        listener = null
    }

    /** Sets the shown status; the diagnostic text only names the message for traces. */
    /** The QR link for the offer on screen; it exists only while the matching code is shown. */
    private fun pairingLink(): String? {
        val advertising = targetPairing.state as? app.naviamp.domain.connect.NaviampConnectTargetPairingState.Advertising
            ?: return null
        if (advertising.qrSecret.isBlank()) return null
        return runCatching {
            app.naviamp.domain.connect.NaviampConnectLinkOffer(
                displayName = localTargetDevice.displayName,
                hosts = linkHosts,
                port = advertising.advertisement.port,
                identityFingerprint = advertising.advertisement.identityFingerprint,
                offerId = advertising.pairingSessionId,
                secret = advertising.qrSecret,
            ).toUri()
        }.getOrNull()
    }

    /**
     * A scanned QR code or an opened `naviamp://connect` link (#715). It connects to the device that
     * showed it with no typing, then continues into the same post-connect sheet as a code. Another app
     * can hand Naviamp a link, so a link from outside the app connects nothing and trusts no one until
     * the user confirms the device it names. Opening a link takes the controller role, so a target-only
     * device (a TV) answers every link by pointing to its own code instead (#889).
     */
    fun openConnectLink(text: String, fromOutsideApp: Boolean = false) {
        if (!canControl) {
            linkNotice = NaviampConnectStatusMessage(NaviampConnectStatusText.LinkNotSupported)
            publish()
            return
        }
        if (codePairingInFlight) return
        linkStatusVisible = fromOutsideApp
        setupNotice = null
        pendingLinkConfirmation = null
        val offer = when (val parsed = app.naviamp.domain.connect.parseNaviampConnectLink(text)) {
            is app.naviamp.domain.connect.NaviampConnectLinkParse.Offer -> parsed.offer
            app.naviamp.domain.connect.NaviampConnectLinkParse.UnsupportedVersion -> {
                report(NaviampConnectStatusText.QrNeedsNewerVersion)
                publish()
                return
            }
            app.naviamp.domain.connect.NaviampConnectLinkParse.Invalid -> {
                report(NaviampConnectStatusText.QrNotRecognized)
                publish()
                return
            }
        }
        if (identityState.value !is IdentityState.Ready) {
            withIdentity { openConnectLink(text, fromOutsideApp) }
            return
        }
        val ownFingerprint = (identityState.value as? IdentityState.Ready)?.identity?.identityFingerprint
        if (offer.identityFingerprint == ownFingerprint) {
            report(NaviampConnectStatusText.QrIsThisDevice)
            publish()
            return
        }
        if (fromOutsideApp) {
            pendingLinkConfirmation = offer
            publish()
            return
        }
        connectWithLink(offer)
    }

    /** The user confirmed the device an outside link named; only now does pairing start. */
    private fun confirmConnectLink() {
        val offer = pendingLinkConfirmation ?: return
        pendingLinkConfirmation = null
        connectWithLink(offer)
    }

    /** Dismissing the confirmation or the result leaves nothing connected and nothing trusted. */
    private fun dismissLinkStatus() {
        pendingLinkConfirmation = null
        linkNotice = null
        linkStatusVisible = false
        setupNotice = null
        publish()
    }

    private fun connectWithLink(offer: app.naviamp.domain.connect.NaviampConnectLinkOffer) {
        if (!canControl || codePairingInFlight) return
        suspendAutomaticReconnectForManualPairing()
        codeTargetWaitJob?.cancel()
        codeTargetWaitJob = null
        selectedManualEndpoint = null
        enteredCode = ""
        phase = NaviampConnectPairingUiPhase.Handshaking
        report(NaviampConnectStatusText.AuthenticatingDevice, offer.displayName)
        codePairingInFlight = true
        publish()
        controllerScope.launch {
            // A discovered advertisement with the scanned identity has the freshest addresses; with
            // no address in the QR either, look for that device on this network for a moment.
            fun discoveredWithIdentity() = discovery?.state?.value?.targets.orEmpty()
                .firstOrNull { it.advertisement.identityFingerprint == offer.identityFingerprint }
            var discovered = discoveredWithIdentity()
            // Discovery started only for this attempt is released when the attempt ends.
            var temporaryDiscovery = false
            if (discovered == null && offer.hosts.isEmpty()) {
                discovery?.let { controller ->
                    temporaryDiscovery = !connectScreenVisible
                    controller.start()
                    discovered = withTimeoutOrNull(CodeTargetWaitMillis) {
                        controller.state.first { state ->
                            state.targets.any { it.advertisement.identityFingerprint == offer.identityFingerprint }
                        }
                        discoveredWithIdentity()
                    }
                }
            }
            selectedTarget = discovered
            codeTargetAutoSelected = false
            val addresses = (discovered?.addresses.orEmpty() + offer.hosts).distinct()
            val runtime = NaviampConnectControllerPairingRuntime(
                localControllerDevice, services.identity, services.identityVerifier,
                services.transport, services.pake, services.cipher,
            )
            var result: NaviampConnectPairingRuntimeResult =
                NaviampConnectPairingRuntimeResult.Failed(NaviampConnectErrorCode.TargetUnavailable)
            var pairedAddress: String? = null
            try {
                for (address in addresses) {
                    val attempt = try {
                        awaitNaviampConnectSocketOperation(
                            scope = controllerScope,
                            timeoutMillis = services.pairingHandshakeTimeoutMillis,
                            close = { activeManualPairingConnection?.close() },
                        ) {
                            runtime.pairWithLink(address, offer, services.nowEpochMillis(), services.newOpaqueId(),
                                onConnectionOpened = { activeManualPairingConnection = it })
                        }.also { activeManualPairingConnection = null }
                    } catch (_: Exception) {
                        null
                    }
                    if (attempt != null) result = attempt
                    if (attempt is NaviampConnectPairingRuntimeResult.Paired) {
                        pairedAddress = address
                        break
                    }
                    // Only an unreachable address moves on; a device that answered has decided.
                    if (attempt is NaviampConnectPairingRuntimeResult.Failed &&
                        attempt.stage != app.naviamp.app.NaviampConnectPairingFailureStage.TransportConnect
                    ) break
                }
                activeManualPairingConnection = null
                val paired = result as? NaviampConnectPairingRuntimeResult.Paired
                val provenEndpointSelected = selectedTarget?.let { target ->
                    pairedAddress in target.addresses && target.advertisement.port == offer.port
                } == true
                if (paired != null && !provenEndpointSelected) {
                    // Trusted reconnect starts from the host and port that worked; a discovered entry can
                    // hold the same host with the port of a listener that no longer exists.
                    val endpoint = app.naviamp.domain.connect.NaviampConnectManualEndpoint(checkNotNull(pairedAddress), offer.port)
                    selectedTarget = paired.trust.toManualTarget(endpoint, paired.session.protocolVersion, services.nowEpochMillis())
                }
                codePairingInFlight = false
                finishPairing(result, localRole = NaviampConnectDeviceRole.Controller)
                // The link dialog gives way to the post-connect sheet only once the session has opened;
                // a session that never starts keeps the dialog with its failure.
                if (postConnectOpen) linkStatusVisible = false
                (result as? NaviampConnectPairingRuntimeResult.Failed)?.let { failed ->
                    if (selectedTarget === discovered) selectedTarget = null
                    report(when {
                        failed.code == NaviampConnectErrorCode.PairingExpired -> NaviampConnectStatusText.QrNoLongerShown
                        failed.code == NaviampConnectErrorCode.RateLimited -> NaviampConnectStatusText.TooManyAttempts
                        failed.stage == app.naviamp.app.NaviampConnectPairingFailureStage.TransportConnect ||
                            failed.code == NaviampConnectErrorCode.TargetUnavailable -> NaviampConnectStatusText.QrDeviceNotFound
                        else -> NaviampConnectStatusText.QrNotVerified
                    }, offer.displayName)
                }
            } finally {
                if (temporaryDiscovery && !connectScreenVisible && pendingTrustedDeviceId == null &&
                    reconnectJob?.isActive != true && !presence.watching
                ) discovery?.stop()
                publish()
            }
        }.invokeOnCompletion {
            if (codePairingInFlight) {
                codePairingInFlight = false
                publish()
            }
        }
    }

    private fun report(text: NaviampConnectStatusText?, vararg arguments: String?) {
        status = text?.name
        statusMessage = text?.let { NaviampConnectStatusMessage(it, arguments.toList()) }
    }

    private fun fail(text: NaviampConnectStatusText) {
        closeTargetResources()
        phase = NaviampConnectPairingUiPhase.Failed
        report(text)
        publish()
    }

    private fun publish() {
        val discovered = discovery?.state?.value
        val remote = controllerSession?.state?.value
        val remoteSnapshot = remote?.snapshot
        val remoteCurrent = remoteSnapshot?.let { snapshot ->
            snapshot.queue.occurrences.firstOrNull {
                it.occurrenceId == snapshot.playback.currentOccurrenceId
            }
        }
        val effectiveStatusMessage = discovered?.problem?.let { NaviampConnectStatusMessage(it.statusText()) }
            ?: statusMessage
            ?: remote?.lastError?.let { NaviampConnectStatusMessage(it.code.statusText()) }
        // A device being forgotten is already gone for the user: nothing can be chosen on it.
        val trusts = services.trust.load().filterNot { it.trustedDeviceId in forgettingDeviceIds }
        val lastOutputDeviceId = services.trust.loadLastOutput()
        val trustDisplayNames = disambiguateNaviampConnectDeviceNames(trusts.map { it.visibleDisplayName() })
        val destination = playbackDestination.snapshot()
        val remoteDestination = destination as? NaviampConnectPlaybackDestination.Remote
        stateStore.updateShell { shell ->
            shell.copy(
                connect = NaviampConnectSettingsUi(
                    available = true,
                    role = when {
                        canControl && canPlayRemotely -> NaviampConnectUiRole.ControllerAndTarget
                        canPlayRemotely -> NaviampConnectUiRole.Target
                        else -> NaviampConnectUiRole.Controller
                    },
                    pairingPhase = phase,
                    pairingCode = targetPairing.displayCode(),
                    codeVisible = codeVisible,
                    pairingCodeExpiresAtEpochMillis = targetPairing.displayCode()?.let {
                        (targetPairing.state as? app.naviamp.domain.connect.NaviampConnectTargetPairingState.Advertising)
                            ?.advertisement?.expiresAtEpochMillis
                    },
                    listeningPort = listener?.port,
                    pairingLink = pairingLink(),
                    linkStatus = linkNotice ?: (setupNotice ?: statusMessage?.takeIf { linkStatusVisible })
                        ?.takeIf { pendingLinkConfirmation == null },
                    linkConfirmationDeviceName = pendingLinkConfirmation?.displayName,
                    enteredPairingCode = enteredCode,
                    connectScreenVisible = connectScreenVisible,
                    codeEntryBusy = codePairingInFlight,
                    manualEndpointAwaitingCode = selectedManualEndpoint != null &&
                        phase in setOf(NaviampConnectPairingUiPhase.AwaitingCode, NaviampConnectPairingUiPhase.Handshaking),
                    selectedTargetId = selectedTarget?.advertisement?.instanceId,
                    statusMessage = effectiveStatusMessage,
                    notice = notice,
                    recovery = recoveryProblem()?.let { problem ->
                        app.naviamp.ui.NaviampConnectRecoveryUi(
                            problem = problem,
                            canOpenSettings = services.permissionSettings != null &&
                                problem == app.naviamp.ui.NaviampConnectRecoveryProblem.LocalNetworkPermission,
                            settingsOpenFailed = settingsOpenFailed,
                        )
                    },
                    selectedPlaybackDeviceId = remoteDestination?.device?.trustedDeviceId,
                    selectedPlaybackDeviceName = remoteDestination?.let { selected ->
                        trusts.firstOrNull { it.trustedDeviceId == selected.device.trustedDeviceId }
                            ?.visibleDisplayName()
                            ?: selected.device.displayName
                    },
                    localDeviceName = services.trust.selfName() ?: services.displayName,
                    playbackDestinationStatus = destination.toUiStatus(),
                    remotePlaybackAuthorityActive = playbackDestination.hasRemotePlaybackAuthority(),
                    connectedTargetName = remote?.target?.displayName,
                    connectedControllerDeviceId = targetSession
                        ?.let { authenticatedSession?.trust?.peerDevice?.deviceId },
                    connectedControllerName = targetSession
                        ?.let { authenticatedSession?.trust?.peerDevice?.displayName },
                    remoteTrackTitle = remoteCurrent?.title,
                    remoteArtistName = remoteCurrent?.artistName,
                    remotePlaying = remoteSnapshot?.playback?.state ==
                        app.naviamp.domain.connect.NaviampConnectPlaybackState.Playing,
                    remoteHasPrevious = remoteSnapshot?.queue?.currentIndex?.let { it > 0 } == true,
                    remoteHasNext = remoteSnapshot?.queue?.let { it.currentIndex in 0 until it.occurrences.lastIndex } == true,
                    remoteNowPlaying = if (playbackDestination.hasRemotePlaybackAuthority()) {
                        remote?.target?.let { target ->
                            val provider = providerSessions?.currentProvider()
                            remoteSnapshot?.toRemoteNowPlayingUiOrNull(target.displayName) { artworkId ->
                                artworkId?.let { provider?.coverArtUrl(it) }
                            }
                        }
                    } else {
                        null
                    },
                    canHandoffLocalQueue = remote?.capabilities?.contains(
                        NaviampConnectCapability.QueueHandoff,
                    ) == true && naviampCoreConnectQueueHandoffProblem(
                        hasPlayback = localPlayback != null,
                        hasCurrentQueueItem = localPlayback?.connectLiveState()?.queue?.current != null,
                        hasSourceIdentity = sourceIdentity() != null,
                        connected = controllerSession != null,
                    ) == null,
                    canReceiveRemoteQueue = remote?.capabilities?.contains(
                        NaviampConnectCapability.QueueHandoff,
                    ) == true && remoteSnapshot?.queue?.currentIndex?.let { it >= 0 } == true &&
                        sourceIdentity()?.let { local ->
                            remoteSnapshot.sourceIdentity?.let(local::isCompatibleWith)
                        } == true,
                    canProvisionTarget = remote?.capabilities?.contains(
                        NaviampConnectCapability.ConnectionProvisioning,
                    ) == true && providerSessions?.currentSourceId() != null,
                    sourceMismatchRecovery = if (sourceMismatchRecoveryVisible) {
                        NaviampConnectSourceMismatchUi(
                            targetName = remote?.target?.displayName,
                            canProvisionTarget = remote?.capabilities?.contains(
                                NaviampConnectCapability.ConnectionProvisioning,
                            ) == true && providerSessions?.currentSourceId() != null,
                        )
                    } else {
                        null
                    },
                    postConnect = remote?.target?.takeIf { postConnectOpen }?.let { target ->
                        app.naviamp.ui.NaviampConnectPostConnectUi(
                            deviceName = target.displayName,
                            canSignIn = postConnectCanSignIn(),
                            signInSelected = postConnectSignIn,
                            deviceHasAccounts = postConnectDeviceHasAccounts,
                            canPlayOn = target.canActAs(NaviampConnectDeviceRole.Target),
                            busy = controllerProvisioningBusy,
                            pull = postConnectPull,
                            canChoose = controllerAccountTransferSupported && !postConnectPull,
                            choosing = postConnectChoosing,
                            includeSettings = postConnectIncludeSettings,
                            accounts = if (postConnectChoosing && !postConnectPull) transferAccountChoices() else emptyList(),
                            results = postConnectResults.map { result ->
                                app.naviamp.ui.NaviampConnectTransferResultUi(
                                    displayName = result.displayName,
                                    providerId = result.providerId,
                                    outcome = app.naviamp.ui.NaviampConnectTransferOutcome.valueOf(result.outcome.name),
                                )
                            },
                        )
                    },
                    pickerSignInFirstDeviceId = pickerSignInFirst?.trustedDeviceId,
                    needsProvisioningCredential = needsProvisioningCredential,
                    provisioningBusy = controllerProvisioningBusy,
                    discoveredTargets = pairableTargets(discovered?.targets.orEmpty()).map { target ->
                        NaviampConnectDiscoveredTargetUi(
                            instanceId = target.advertisement.instanceId,
                            displayName = target.advertisement.displayName,
                            detail = target.addresses.firstOrNull().orEmpty(),
                        )
                    },
                    trustedDevices = trusts.mapIndexed { index, trust ->
                        val (peerPresence, nowPlayingTitle) = presence.presence(trust, remoteSnapshot)
                        trust.toUi(
                            displayName = trustDisplayNames[index],
                            reconnectAvailable = canControl &&
                                trust.peerDevice.canActAs(NaviampConnectDeviceRole.Target) &&
                                services.credentials?.contains(trust.peerDevice.deviceId) == true,
                        ).copy(
                            presence = peerPresence,
                            nowPlayingTitle = nowPlayingTitle,
                            lastUsed = trust.trustedDeviceId == lastOutputDeviceId,
                        )
                    },
                ),
            )
        }
    }
}

/**
 * The output picker's "Continue on": which device, which queue item was current when the user
 * confirmed, and when. The play state is read again at handoff.
 */
internal data class NaviampCoreConnectContinueRequest(
    val trustedDeviceId: String,
    val peerDeviceId: String,
    val currentOccurrence: String? = null,
    val confirmedAtEpochMillis: Long = 0L,
)

/** A Continue still waiting for its device after this long is dropped: it never moves a later queue. */
internal const val NaviampConnectContinueRequestTimeoutMillis = 30_000L

/** Checking the saved sign-in after a failed setup must not hold the setup up for long. */
private const val SavedCredentialCheckTimeoutMillis = 20_000L

/** A sign-in-first retry waits this long for the device to report the same source before giving up. */
internal const val NaviampConnectContinueSourceWaitMillis = 15_000L

/** A deliberate reconnect adopts playback already in progress, but leaves an idle target armed. */
internal fun NaviampConnectTargetSnapshot?.shouldResumeNaviampConnectPlaybackAuthority(): Boolean =
    this != null && playback.state != app.naviamp.domain.connect.NaviampConnectPlaybackState.Idle

private fun app.naviamp.app.NaviampConnectRequestTerminalResult.remoteCommandFailureText(
    fallback: NaviampConnectStatusText,
): NaviampConnectStatusText = when (this) {
    app.naviamp.app.NaviampConnectRequestTerminalResult.Acknowledged -> fallback
    is app.naviamp.app.NaviampConnectRequestTerminalResult.ProtocolRejected -> error.code.statusText()
    app.naviamp.app.NaviampConnectRequestTerminalResult.TimedOut -> fallback
    app.naviamp.app.NaviampConnectRequestTerminalResult.Disconnected ->
        NaviampConnectStatusText.PlaybackDeviceDisconnectedBeforeConfirming
    is app.naviamp.app.NaviampConnectRequestTerminalResult.WriteFailed -> NaviampConnectStatusText.Reconnecting
}

/** Where a media start would play for the selected playback destination. */
internal enum class NaviampCoreConnectMediaStartRoute { Local, Remote, RemoteUnavailable }

internal enum class NaviampCoreConnectPlaybackRoute {
    Local,
    InitialHandoff,
    Remote,
}

internal fun naviampCoreConnectPlaybackRoute(
    remoteAuthorityActive: Boolean,
    hasLocalCurrent: Boolean,
    action: NowPlayingPlaybackAction,
): NaviampCoreConnectPlaybackRoute = when {
    remoteAuthorityActive -> NaviampCoreConnectPlaybackRoute.Remote
    hasLocalCurrent && (
        action == NowPlayingPlaybackAction.PlayCurrent ||
            action == NowPlayingPlaybackAction.Resume ||
            action == NowPlayingPlaybackAction.TogglePlayPause
    ) -> NaviampCoreConnectPlaybackRoute.InitialHandoff
    else -> NaviampCoreConnectPlaybackRoute.Local
}

internal fun selectNaviampConnectReconnectTarget(
    identityFingerprint: String,
    discoveredTargets: List<NaviampConnectDiscoveredTarget>,
    recentlyResolvedTarget: NaviampConnectDiscoveredTarget?,
): NaviampConnectDiscoveredTarget? =
    discoveredTargets.firstOrNull {
        it.advertisement.identityFingerprint == identityFingerprint
    } ?: recentlyResolvedTarget?.takeIf {
        it.advertisement.identityFingerprint == identityFingerprint
    }

/** The device answered that it no longer trusts this one, which retrying cannot change. */
private fun app.naviamp.app.NaviampConnectResumptionResult.refusedAsNotTrusted(): Boolean =
    this is app.naviamp.app.NaviampConnectResumptionResult.Failed && code == NaviampConnectErrorCode.NotTrusted

private fun NaviampConnectTrustRecord.toManualTarget(
    endpoint: NaviampConnectManualEndpoint,
    protocolVersion: Int,
    nowEpochMillis: Long,
): NaviampConnectDiscoveredTarget = NaviampConnectDiscoveredTarget(
    serviceName = endpoint.displayAddress,
    addresses = listOf(endpoint.host),
    advertisement = NaviampConnectAdvertisement(
        instanceId = "manual-$trustedDeviceId",
        displayName = peerDevice.displayName,
        protocolRange = NaviampConnectProtocolRange(protocolVersion, protocolVersion),
        deviceCapabilities = peerDevice.deviceCapabilities,
        // An address is a route only: what the device said it supports (such as answering presence
        // and forget) is kept from its last authenticated advertisement, which a manual endpoint lacks.
        capabilities = lastKnownEndpoint?.advertisement
            ?.takeIf { it.identityFingerprint == identityFingerprint }
            ?.capabilities.orEmpty(),
        port = endpoint.port,
        identityFingerprint = identityFingerprint,
        expiresAtEpochMillis = nowEpochMillis + 120_000L,
    ),
)

private fun NaviampConnectTrustRecord.withLastKnownEndpoint(
    target: NaviampConnectDiscoveredTarget,
): NaviampConnectTrustRecord = copy(
    lastKnownEndpoint = NaviampConnectTrustedEndpoint(
        addresses = target.addresses,
        advertisement = target.advertisement,
    ),
)

internal fun naviampCoreConnectQueueHandoffProblem(
    hasPlayback: Boolean,
    hasCurrentQueueItem: Boolean,
    hasSourceIdentity: Boolean,
    connected: Boolean,
): NaviampConnectStatusText? = when {
    !hasPlayback -> NaviampConnectStatusText.QueueHandoffUnavailable
    !hasCurrentQueueItem -> NaviampConnectStatusText.StartSomethingBeforeSendingQueue
    !hasSourceIdentity -> NaviampConnectStatusText.ConnectSameSourceBeforeSendingQueue
    !connected -> NaviampConnectStatusText.ConnectBeforeSendingQueue
    else -> null
}

internal suspend fun <T> awaitNaviampConnectSocketOperation(
    scope: CoroutineScope,
    timeoutMillis: Long,
    close: () -> Unit,
    operation: suspend () -> T,
): T? {
    require(timeoutMillis > 0) { "The socket operation timeout must be positive." }
    val operationJob = scope.async { operation() }
    return try {
        withTimeoutOrNull(timeoutMillis) { operationJob.await() }
    } finally {
        if (!operationJob.isCompleted) close()
        operationJob.cancel()
    }
}

private const val MaxLinkHosts = 4

private fun NaviampConnectTargetPairingController.displayCode(): String? =
    when (val current = state) {
        is app.naviamp.domain.connect.NaviampConnectTargetPairingState.Advertising -> current.displayCode
        is app.naviamp.domain.connect.NaviampConnectTargetPairingState.AwaitingApproval -> current.advertising.displayCode
        else -> null
    }

private fun NaviampConnectPlaybackDestination.toUiStatus(): NaviampConnectPlaybackDestinationUiStatus =
    when (this) {
        NaviampConnectPlaybackDestination.Local -> NaviampConnectPlaybackDestinationUiStatus.Local
        is NaviampConnectPlaybackDestination.Remote -> when (status) {
            NaviampConnectRemoteOutputStatus.Armed -> NaviampConnectPlaybackDestinationUiStatus.Armed
            NaviampConnectRemoteOutputStatus.Connecting -> NaviampConnectPlaybackDestinationUiStatus.Connecting
            NaviampConnectRemoteOutputStatus.Connected -> NaviampConnectPlaybackDestinationUiStatus.Connected
            NaviampConnectRemoteOutputStatus.Reconnecting -> NaviampConnectPlaybackDestinationUiStatus.Reconnecting
            NaviampConnectRemoteOutputStatus.Unavailable -> NaviampConnectPlaybackDestinationUiStatus.Unavailable
            NaviampConnectRemoteOutputStatus.Incompatible -> NaviampConnectPlaybackDestinationUiStatus.Incompatible
        }
    }

private fun NaviampConnectTrustRecord.toUi(
    reconnectAvailable: Boolean,
    displayName: String = visibleDisplayName(),
) = NaviampConnectTrustedDeviceUi(
    deviceId = trustedDeviceId,
    displayName = displayName,
    localAlias = localAlias,
    reconnectAvailable = reconnectAvailable,
    playbackTarget = peerDevice.canActAs(NaviampConnectDeviceRole.Target),
)

private fun NaviampConnectDiscoveryProblem.statusText(): NaviampConnectStatusText = when (this) {
    NaviampConnectDiscoveryProblem.PermissionDenied -> NaviampConnectStatusText.LocalNetworkPermissionRequired
    is NaviampConnectDiscoveryProblem.Unavailable -> NaviampConnectStatusText.DiscoveryFailed
    is NaviampConnectDiscoveryProblem.Failed -> NaviampConnectStatusText.DiscoveryFailed
    is NaviampConnectDiscoveryProblem.TargetIdentityChanged -> NaviampConnectStatusText.DeviceIdentityChanged
}

private fun NaviampConnectErrorCode.statusText(): NaviampConnectStatusText = when (this) {
    NaviampConnectErrorCode.IncompatibleProtocol -> NaviampConnectStatusText.IncompatibleVersion
    NaviampConnectErrorCode.AuthenticationRequired -> NaviampConnectStatusText.CodeNotVerified
    NaviampConnectErrorCode.PairingExpired -> NaviampConnectStatusText.CodeExpired
    NaviampConnectErrorCode.RateLimited -> NaviampConnectStatusText.TooManyAttempts
    NaviampConnectErrorCode.TargetUnavailable -> NaviampConnectStatusText.DeviceNoLongerAvailable
    NaviampConnectErrorCode.InvalidRequest -> NaviampConnectStatusText.InvalidRequest
    else -> NaviampConnectStatusText.RequestFailed
}

private const val TargetSnapshotDebounceMillis = 250L
private const val AutomaticReconnectDelayMillis = 750L
private const val AutomaticReconnectRetryMillis = 2_000L
/** The longest a local forget waits to tell the other device before deleting the trust anyway. */
private const val ForgetTimeoutMillis = 3_000L

/**
 * On a playback device, the longest a presence or forget resume (named by its hello) may take to
 * authenticate and to be answered. Incoming connections are handled one at a time, so a stalled
 * query must not hold up a control resume for the full pairing handshake timeout.
 */
internal const val NaviampConnectPurposeResumeTimeoutMillis = 3_000L
private const val MaximumCodeFailures = 5
private const val CodeFailureLockoutMillis = 30_000L
private const val CodeTargetWaitMillis = 5_000L
private val AccountCopyResultStatuses = setOf(
    NaviampConnectStatusText.SignedInFromDevice,
    NaviampConnectStatusText.SentAccountsToDevice,
)

private val ConnectPanelStatuses = setOf(
    NaviampConnectStatusText.SearchingThisLocalNetwork,
    NaviampConnectStatusText.NoDeviceShowingACode,
    NaviampConnectStatusText.ChooseTheDeviceShowingThisCode,
    // Results of a typed code are shown in the code-entry panel and close with it.
    NaviampConnectStatusText.CodeNotVerified,
    NaviampConnectStatusText.CodeExpired,
    NaviampConnectStatusText.TooManyAttempts,
    NaviampConnectStatusText.EnterAllSixDigitsShownOnTheTv,
)
