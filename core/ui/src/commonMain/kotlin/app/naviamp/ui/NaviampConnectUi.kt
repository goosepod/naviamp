package app.naviamp.ui

import app.naviamp.ui.generated.resources.connect_remote_unavailable
import app.naviamp.ui.generated.resources.connect_connection_timed_out

enum class NaviampConnectRecoveryProblem { LocalNetworkPermission, DiscoveryUnavailable, AdvertisingUnavailable, SecureStorageUnavailable }

data class NaviampConnectRecoveryUi(
    val problem: NaviampConnectRecoveryProblem,
    val canOpenSettings: Boolean = false,
    val settingsOpenFailed: Boolean = false,
)

enum class NaviampConnectStatusNotice { RemoteUnavailable, ConnectionTimedOut }

@androidx.compose.runtime.Composable
internal fun NaviampConnectSettingsUi.displayStatus(): String? = recovery?.description() ?: when (notice) {
    NaviampConnectStatusNotice.RemoteUnavailable -> org.jetbrains.compose.resources.stringResource(
        app.naviamp.ui.generated.resources.Res.string.connect_remote_unavailable)
    NaviampConnectStatusNotice.ConnectionTimedOut -> org.jetbrains.compose.resources.stringResource(
        app.naviamp.ui.generated.resources.Res.string.connect_connection_timed_out)
    null -> statusMessage?.localized()
}

enum class NaviampConnectUiRole {
    Controller,
    Target,
    ControllerAndTarget,
}

enum class NaviampConnectPairingUiPhase {
    Inactive,
    Starting,
    Advertising,
    AwaitingCode,
    Handshaking,
    Paired,
    Failed,
}

enum class NaviampConnectPlaybackDestinationUiStatus {
    Local,
    Armed,
    Connecting,
    Connected,
    Reconnecting,
    Unavailable,
    Incompatible,
}

data class NaviampConnectDiscoveredTargetUi(
    val instanceId: String,
    val displayName: String,
    val detail: String,
    val compatible: Boolean = true,
)

data class NaviampConnectTrustedDeviceUi(
    val deviceId: String,
    val displayName: String,
    val localAlias: String? = null,
    val reconnectAvailable: Boolean = false,
    val playbackTarget: Boolean = false,
    /**
     * Live status while a screen watches presence; [NaviampConnectPeerPresenceUi.Unknown] otherwise,
     * except that [NaviampConnectPeerPresenceUi.ConnectAgain] is shown whenever it is known.
     */
    val presence: NaviampConnectPeerPresenceUi = NaviampConnectPeerPresenceUi.Unknown,
    /** What the device is playing or has paused, when it reports it. */
    val nowPlayingTitle: String? = null,
    /** The device the user last chose to play on, remembered on this device across restarts. */
    val lastUsed: Boolean = false,
)

/** A trusted device's presence as the controlling device sees it, without a control session. */
enum class NaviampConnectPeerPresenceUi {
    /** Not watched yet, or the device cannot be played on. */
    Unknown,
    /** Reachable and not playing. */
    Available,
    Playing,
    Paused,
    /** Not found on this network and not reachable at its last address. */
    Offline,
    /** The device no longer trusts this one; a new code is needed. */
    ConnectAgain,
}

/** Shown on the connecting device right after a code connection. */
data class NaviampConnectPostConnectUi(
    val deviceName: String,
    /** The other device can be set up and this device has a current account to send. */
    val canSignIn: Boolean,
    val signInSelected: Boolean,
    val deviceHasAccounts: Boolean,
    val canPlayOn: Boolean,
    val busy: Boolean = false,
    /** Sign this device in from the other one instead of signing the other one in (#714). */
    val pull: Boolean = false,
    /** Accounts and settings can be chosen ("Change…"); false for older devices that take one account. */
    val canChoose: Boolean = false,
    val choosing: Boolean = false,
    val includeSettings: Boolean = false,
    val accounts: List<NaviampConnectTransferAccountUi> = emptyList(),
    /** Per-account outcomes once a transfer finished with something left to do. */
    val results: List<NaviampConnectTransferResultUi> = emptyList(),
)

enum class NaviampConnectTransferAccountStatus { Ready, NeedsPassword, SetUpOnDevice }

data class NaviampConnectTransferAccountUi(
    val id: String,
    val displayName: String,
    val providerId: String,
    val selected: Boolean,
    val status: NaviampConnectTransferAccountStatus,
)

enum class NaviampConnectTransferOutcome { Added, Updated, NeedsPassword, SetUpOnDevice, Failed }

data class NaviampConnectTransferResultUi(
    val displayName: String,
    val providerId: String,
    val outcome: NaviampConnectTransferOutcome,
)

data class NaviampConnectSourceMismatchUi(
    val targetName: String?,
    val canProvisionTarget: Boolean,
)

data class NaviampConnectSettingsUi(
    val available: Boolean = false,
    val role: NaviampConnectUiRole = NaviampConnectUiRole.Controller,
    val pairingPhase: NaviampConnectPairingUiPhase = NaviampConnectPairingUiPhase.Inactive,
    val pairingCode: String? = null,
    /** True while this device's "Let another device connect" panel is open. */
    val codeVisible: Boolean = false,
    val pairingCodeExpiresAtEpochMillis: Long? = null,
    val enteredPairingCode: String = "",
    /** True while the "Connect a device" panel is open; discovery runs only then. */
    val connectScreenVisible: Boolean = false,
    /** An outgoing code handshake is running; code entry waits for its result. */
    val codeEntryBusy: Boolean = false,
    val selectedTargetId: String? = null,
    val statusMessage: NaviampConnectStatusMessage? = null,
    val notice: NaviampConnectStatusNotice? = null,
    val recovery: NaviampConnectRecoveryUi? = null,
    val localDeviceName: String = "This device",
    val selectedPlaybackDeviceId: String? = null,
    val selectedPlaybackDeviceName: String? = null,
    val remotePlaybackAuthorityActive: Boolean = false,
    val playbackDestinationStatus: NaviampConnectPlaybackDestinationUiStatus =
        NaviampConnectPlaybackDestinationUiStatus.Local,
    val connectedTargetName: String? = null,
    val connectedControllerDeviceId: String? = null,
    val connectedControllerName: String? = null,
    val remoteTrackTitle: String? = null,
    val remoteArtistName: String? = null,
    val remotePlaying: Boolean = false,
    val remoteHasPrevious: Boolean = false,
    val remoteHasNext: Boolean = false,
    val remoteNowPlaying: NowPlayingUi? = null,
    val canHandoffLocalQueue: Boolean = false,
    val canReceiveRemoteQueue: Boolean = false,
    val canProvisionTarget: Boolean = false,
    val sourceMismatchRecovery: NaviampConnectSourceMismatchUi? = null,
    val postConnect: NaviampConnectPostConnectUi? = null,
    /** The trusted device that refused the picker's Continue for a missing account; the picker offers sign-in. */
    val pickerSignInFirstDeviceId: String? = null,
    val needsProvisioningCredential: Boolean = false,
    val provisioningBusy: Boolean = false,
    val discoveredTargets: List<NaviampConnectDiscoveredTargetUi> = emptyList(),
    val trustedDevices: List<NaviampConnectTrustedDeviceUi> = emptyList(),
    val listeningPort: Int? = null,
    /** `naviamp://connect` link for the offer on screen, drawn as a QR code next to the code (#715). */
    val pairingLink: String? = null,
    /**
     * Progress or failure of a Connect link opened from outside the app, e.g. by the system camera
     * (#715); shown app-wide because the user is not on the Connect screen.
     */
    val linkStatus: NaviampConnectStatusMessage? = null,
    /** A link from outside the app names this device; nothing connects until the user confirms. */
    val linkConfirmationDeviceName: String? = null,
    val manualEndpointAwaitingCode: Boolean = false,
) {
    val remoteOutputSelected: Boolean
        get() = playbackDestinationStatus != NaviampConnectPlaybackDestinationUiStatus.Local

    val canAdvertise: Boolean
        get() = role == NaviampConnectUiRole.Target || role == NaviampConnectUiRole.ControllerAndTarget

    val canDiscover: Boolean
        get() = role == NaviampConnectUiRole.Controller || role == NaviampConnectUiRole.ControllerAndTarget

    val pairingActive: Boolean
        get() = pairingPhase != NaviampConnectPairingUiPhase.Inactive &&
            pairingPhase != NaviampConnectPairingUiPhase.Failed

    /** This device controls others and trusts at least one that plays music: the "Play on" picker lists them. */
    val connectOutputsAvailable: Boolean
        get() = available && canDiscover && trustedDevices.any { it.playbackTarget }
}

data class NaviampConnectSettingsActions(
    val onStartPairingMode: () -> Unit,
    val onStopPairingMode: () -> Unit,
    val onTargetSelected: (NaviampConnectDiscoveredTargetUi) -> Unit,
    val onTrustedDeviceSelected: (NaviampConnectTrustedDeviceUi) -> Unit,
    val onPlaybackDeviceSelected: (String?) -> Unit,
    val onLocalDeviceNameChanged: (String) -> Unit,
    val onTrustedDeviceAliasChanged: (String, String) -> Unit,
    val onForgetTrustedDevice: (String) -> Unit,
    val onPairingCodeChanged: (String) -> Unit,
    val onSubmitPairingCode: () -> Unit,
    val onRemotePrevious: () -> Unit,
    val onRemotePlayPause: () -> Unit,
    val onRemoteNext: () -> Unit,
    val onStopControlling: () -> Unit,
    val onRemoteHandoffQueue: () -> Unit,
    val onReceiveRemoteQueue: () -> Unit,
    val onProvisionTarget: () -> Unit,
    val onDismissSourceMismatchRecovery: () -> Unit,
    val remoteNowPlayingActions: NaviampNowPlayingActions,
    val onSubmitProvisioningCredential: (String) -> Unit = {},
    val onCancelProvisioningCredential: () -> Unit = {},
    val onRetryConnection: () -> Unit = {},
    val onOpenPermissionSettings: () -> Unit = {},
    val onManualEndpointSelected: (String) -> Unit = {},
    /** A scanned QR code's text (#715); the shared controller validates it. */
    val onConnectLinkScanned: (String) -> Unit = {},
    val onDismissLinkStatus: () -> Unit = {},
    val onConfirmConnectLink: () -> Unit = {},
    val onManualTrustedEndpointSelected: (NaviampConnectTrustedDeviceUi, String) -> Unit = { _, _ -> },
    val onConnectScreenVisibilityChanged: (Boolean) -> Unit = {},
    val onPostConnectSignInChanged: (Boolean) -> Unit = {},
    val onPostConnectPlayOnDevice: () -> Unit = {},
    val onPostConnectDone: () -> Unit = {},
    /** Back, Escape or tapping outside: close the sheet without sending anything. */
    val onPostConnectDismiss: () -> Unit = {},
    val onPostConnectChoose: () -> Unit = {},
    val onPostConnectAccountSelected: (String, Boolean) -> Unit = { _, _ -> },
    val onPostConnectSettingsChanged: (Boolean) -> Unit = {},
    /** A password typed on this (sending) device for an account that has none stored. */
    val onPostConnectAccountPassword: (String, String) -> Unit = { _, _ -> },
    /** Your devices: send this device's accounts to a trusted device, or get its accounts. */
    val onSendAccountsToDevice: (NaviampConnectTrustedDeviceUi) -> Unit = {},
    val onGetAccountsFromDevice: (NaviampConnectTrustedDeviceUi) -> Unit = {},
    /**
     * A screen that shows trusted devices' presence ("picker", "devices", "connect") became visible
     * or hidden; presence runs while any is visible.
     */
    val onPresenceWatchChanged: (owner: String, visible: Boolean) -> Unit = { _, _ -> },
)

fun disambiguateNaviampConnectDeviceNames(names: List<String>): List<String> {
    val totals = names.groupingBy { it.lowercase() }.eachCount()
    val seen = mutableMapOf<String, Int>()
    return names.map { name ->
        val key = name.lowercase()
        if (totals[key] == 1) name else "$name (${(seen[key] ?: 0) + 1})".also {
            seen[key] = (seen[key] ?: 0) + 1
        }
    }
}
