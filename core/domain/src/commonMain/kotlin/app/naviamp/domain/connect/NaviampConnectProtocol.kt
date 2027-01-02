package app.naviamp.domain.connect

import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val NaviampConnectCurrentProtocolVersion: Int = 1
const val NaviampConnectMinimumProtocolVersion: Int = 1
const val NaviampConnectServiceType: String = "_naviamp-connect._tcp"

/** The TCP port a Connect target tries first; a busy port falls back to any free one. */
const val NaviampConnectDefaultListenPort: Int = 42_430

@Serializable
data class NaviampConnectProtocolRange(
    val minimum: Int = NaviampConnectMinimumProtocolVersion,
    val maximum: Int = NaviampConnectCurrentProtocolVersion,
) {
    init {
        require(minimum > 0) { "The minimum protocol version must be positive." }
        require(maximum >= minimum) { "The maximum protocol version must not precede the minimum." }
    }
}

fun negotiateNaviampConnectProtocol(
    local: NaviampConnectProtocolRange,
    remote: NaviampConnectProtocolRange,
): Int? {
    val minimum = maxOf(local.minimum, remote.minimum)
    val maximum = minOf(local.maximum, remote.maximum)
    return maximum.takeIf { it >= minimum }
}

@Serializable
enum class NaviampConnectDeviceRole {
    Controller,
    Target,
}

/**
 * Stable capabilities of a Naviamp installation, independent of the role it takes in one session.
 *
 * [NaviampConnectDeviceRole] remains part of the session transcript because command direction and
 * key derivation require an unambiguous controller and target. It must not be used as a permanent
 * classification of a phone or Desktop installation.
 */
@Serializable
enum class NaviampConnectDeviceCapability {
    ControlPlayback,
    PlaybackTarget,
}

fun NaviampConnectDeviceRole.requiredDeviceCapability(): NaviampConnectDeviceCapability = when (this) {
    NaviampConnectDeviceRole.Controller -> NaviampConnectDeviceCapability.ControlPlayback
    NaviampConnectDeviceRole.Target -> NaviampConnectDeviceCapability.PlaybackTarget
}

@Serializable
enum class NaviampConnectCapability {
    TransportControls,
    Seeking,
    Favorites,
    Repeat,
    Shuffle,
    QueueRead,
    QueueSelect,
    QueueEdit,
    QueueReorder,
    QueueClear,
    CatalogPlayback,
    InternetRadio,
    DisplayControl,
    QueueHandoff,
    ConnectionProvisioning,
    Presence,
}

@Serializable
data class NaviampConnectDevice(
    val deviceId: String,
    val displayName: String,
    /** The role this device has in the current pairing or authenticated session. */
    val role: NaviampConnectDeviceRole,
    val deviceCapabilities: Set<NaviampConnectDeviceCapability> = setOf(role.requiredDeviceCapability()),
) {
    init {
        require(deviceId.isNotBlank()) { "A Connect device ID is required." }
        require(displayName.isNotBlank()) { "A Connect display name is required." }
        require(role.requiredDeviceCapability() in deviceCapabilities) {
            "A Connect device must support its active session role."
        }
    }

    fun canActAs(role: NaviampConnectDeviceRole): Boolean =
        role.requiredDeviceCapability() in deviceCapabilities
}

/** Public, non-secret half of a durable Connect device identity. */
@Serializable
data class NaviampConnectPublicIdentity(
    val deviceId: String,
    val identityFingerprint: String,
    val publicKeyBase64: String,
) {
    init {
        require(deviceId.isNotBlank()) { "A public identity requires a device ID." }
        require(identityFingerprint.isNotBlank()) { "A public identity requires a fingerprint." }
        require(publicKeyBase64.isNotBlank()) { "A public identity requires a public key." }
    }
}

/**
 * The complete metadata permitted in unauthenticated DNS-SD discovery.
 *
 * Provider identity, account details, library names, credentials, and media URLs deliberately have
 * no representation here.
 */
@Serializable
data class NaviampConnectAdvertisement(
    val instanceId: String,
    val displayName: String,
    val protocolRange: NaviampConnectProtocolRange,
    val deviceCapabilities: Set<NaviampConnectDeviceCapability> =
        setOf(NaviampConnectDeviceCapability.PlaybackTarget),
    val capabilities: Set<NaviampConnectCapability>,
    val port: Int,
    val identityFingerprint: String,
    val expiresAtEpochMillis: Long,
    /** True while the device is showing a code that accepts new connections. */
    val pairable: Boolean = true,
    /** True when the advertisement carried the flag; protocol-v1 targets omit it. */
    val codeFlagAdvertised: Boolean = false,
) {
    init {
        require(instanceId.isNotBlank()) { "A discovery instance ID is required." }
        require(displayName.isNotBlank()) { "A discovery display name is required." }
        require(port in 1..65_535) { "A discovery port must be valid." }
        require(identityFingerprint.isNotBlank()) { "An identity fingerprint is required." }
        require(NaviampConnectDeviceCapability.PlaybackTarget in deviceCapabilities) {
            "A Connect target advertisement requires playback-target capability."
        }
    }
}

/** Canonical provider identity used to decide whether a queue may be handed to a target. */
@Serializable
data class NaviampConnectSourceIdentity(
    val providerId: String,
    val canonicalServerOrigin: String,
    val accountIdentity: String,
    /** Empty when the device uses all libraries of the account. */
    val libraryIds: List<String> = emptyList(),
) {
    fun normalized(): NaviampConnectSourceIdentity = copy(
        providerId = providerId.trim().lowercase(),
        canonicalServerOrigin = canonicalServerOrigin.trim().trimEnd('/').lowercase(),
        accountIdentity = accountIdentity.trim().lowercase(),
        libraryIds = libraryIds.map(String::trim).filter(String::isNotEmpty).distinct().sorted(),
    )

    /** The same account, with the same libraries or with all of them on one of the devices. */
    fun isCompatibleWith(other: NaviampConnectSourceIdentity): Boolean {
        val own = normalized()
        val others = other.normalized()
        return own.copy(libraryIds = emptyList()) == others.copy(libraryIds = emptyList()) &&
            (own.libraryIds.isEmpty() || others.libraryIds.isEmpty() || own.libraryIds == others.libraryIds)
    }
}

@Serializable
data class NaviampConnectEnvelope(
    val protocolVersion: Int,
    val sessionId: String? = null,
    val sequence: Long,
    val requestId: String? = null,
    val responseToRequestId: String? = null,
    val message: NaviampConnectMessage,
) {
    init {
        require(protocolVersion > 0) { "The protocol version must be positive." }
        require(sequence >= 0) { "The message sequence must not be negative." }
    }
}

@Serializable
sealed interface NaviampConnectMessage

@Serializable
@SerialName("hello")
data class NaviampConnectHello(
    val device: NaviampConnectDevice,
    val identity: NaviampConnectPublicIdentity,
    val protocolRange: NaviampConnectProtocolRange,
    val capabilities: Set<NaviampConnectCapability>,
    val trustedDeviceId: String? = null,
    /**
     * Additive (#715): the offer a scanned QR code named. The target then authenticates with that
     * offer's QR secret instead of the six digits. Only targets that show a QR code receive it.
     */
    val pairingOfferId: String? = null,
) : NaviampConnectMessage {
    init {
        require(identity.deviceId == device.deviceId) { "The hello identity must belong to the device." }
        require(pairingOfferId == null || pairingOfferId.isNotBlank() && pairingOfferId.length <= 120) {
            "A scanned offer ID must be present and bounded."
        }
    }
}

/** Requests a fresh encrypted session using credentials established by an earlier approved pairing. */
@Serializable
@SerialName("resume_hello")
data class NaviampConnectResumeHello(
    val device: NaviampConnectDevice,
    val identity: NaviampConnectPublicIdentity,
    val protocolRange: NaviampConnectProtocolRange,
    /** Fresh controller contribution that prevents replay of an earlier target resume offer. */
    val controllerNonce: String,
    /** Additive (#716): null is a control resume, so older builds read it as one. */
    val purpose: NaviampConnectResumePurpose? = null,
) : NaviampConnectMessage {
    init {
        require(identity.deviceId == device.deviceId) { "The resume identity must belong to the device." }
        require(device.role == NaviampConnectDeviceRole.Controller) { "Only a controller may resume a target session." }
        require(controllerNonce.isNotBlank()) { "A resume hello requires a fresh controller nonce." }
        require(controllerNonce.length <= 120) { "The resume controller nonce is too large." }
    }
}

/** Why a trusted controller is resuming: a lightweight presence probe, or asking to be forgotten. */
@Serializable
enum class NaviampConnectResumePurpose {
    @SerialName("presence")
    Presence,

    @SerialName("forget")
    Forget,
}

@Serializable
enum class NaviampConnectPresencePlayback {
    Idle,
    Playing,
    Paused,
}

/** Minimal playback summary a target sends to a presence-purpose resume. */
@Serializable
@SerialName("presence_status")
data class NaviampConnectPresenceStatus(
    val state: NaviampConnectPresencePlayback,
    val title: String? = null,
    val artist: String? = null,
) : NaviampConnectMessage {
    init {
        require(title == null || title.length <= 200) { "The presence title is too large." }
        require(artist == null || artist.length <= 200) { "The presence artist is too large." }
    }
}

/**
 * A target that has no trust for a resuming controller says so (#716), signed with its durable
 * identity over the controller's fresh nonce, so the controller can tell its saved device refused
 * from another device that now answers at the same address.
 */
@Serializable
@SerialName("resume_refused")
data class NaviampConnectResumeRefusal(
    val controllerNonce: String,
    val identity: NaviampConnectPublicIdentity,
    val signatureBase64: String,
) : NaviampConnectMessage {
    init {
        require(controllerNonce.isNotBlank() && controllerNonce.length <= 120) { "A refusal echoes the controller nonce." }
        require(signatureBase64.isNotBlank() && signatureBase64.length <= 1_024) { "A refusal requires a signature." }
    }
}

/** Acknowledges that a target removed the controller's trust after a forget resume. */
@Serializable
@SerialName("forget_complete")
data object NaviampConnectForgetComplete : NaviampConnectMessage

/** Fresh target-selected session binding for a trusted reconnect. */
@Serializable
@SerialName("resume_offer")
data class NaviampConnectResumeOffer(
    val sessionId: String,
    /** Echo of the fresh challenge from the initiating controller. */
    val controllerNonce: String,
    val protocolVersion: Int,
    val target: NaviampConnectDevice,
    val identity: NaviampConnectPublicIdentity,
) : NaviampConnectMessage {
    init {
        require(sessionId.isNotBlank()) { "A resume offer requires a session ID." }
        require(sessionId.encodeToByteArray().size <= 256) { "The resume session ID is too large." }
        require(controllerNonce.isNotBlank()) { "A resume offer requires the controller nonce." }
        require(controllerNonce.length <= 120) { "The resume controller nonce is too large." }
        require(protocolVersion > 0) { "A resume offer requires a protocol version." }
        require(target.role == NaviampConnectDeviceRole.Target) { "A resume offer must identify a target." }
        require(identity.deviceId == target.deviceId) { "The resume identity must belong to the target." }
    }
}

@Serializable
@SerialName("pairing_offer")
data class NaviampConnectPairingOffer(
    val pairingSessionId: String,
    val target: NaviampConnectDevice,
    val identity: NaviampConnectPublicIdentity,
) : NaviampConnectMessage {
    init {
        require(pairingSessionId.isNotBlank()) { "A pairing offer requires a session ID." }
        require(target.role == NaviampConnectDeviceRole.Target) { "A pairing offer must identify a target." }
        require(identity.deviceId == target.deviceId) { "The pairing identity must belong to the target." }
    }
}

@Serializable
@SerialName("welcome")
data class NaviampConnectWelcome(
    val sessionId: String,
    val protocolVersion: Int,
    val target: NaviampConnectDevice,
    val capabilities: Set<NaviampConnectCapability>,
    val snapshot: NaviampConnectTargetSnapshot,
    /** This code-authenticated session may perform initial setup of an empty target. */
    val initialSetupAllowed: Boolean = false,
    /** Additive negotiation: older targets must not silently discard an attached account. */
    val companionProvisioningSupported: Boolean = false,
    /** Additive: whether the target has any saved account; null from targets that predate it. */
    val hasSavedAccounts: Boolean? = null,
    /** Additive (#714): the target receives and serves full account transfers. */
    val accountTransferSupported: Boolean = false,
) : NaviampConnectMessage

/** An opaque PAKE exchange payload. A short code is never placed in a wire message. */
@Serializable
@SerialName("pairing_handshake")
data class NaviampConnectPairingHandshake(
    val pairingSessionId: String,
    val step: Int,
    val payloadBase64: String,
) : NaviampConnectMessage

/** Sent only inside the PAKE-authenticated channel. */
@Serializable
@SerialName("pairing_identity_proof")
data class NaviampConnectPairingIdentityProof(
    val identity: NaviampConnectPublicIdentity,
    val signatureBase64: String,
) : NaviampConnectMessage {
    init {
        require(signatureBase64.isNotBlank()) { "An identity proof requires a signature." }
    }
}

/** Final encrypted acknowledgement that the peer's durable identity proof was accepted. */
@Serializable
@SerialName("pairing_confirmation")
data class NaviampConnectPairingConfirmation(
    val verifiedIdentityFingerprint: String,
) : NaviampConnectMessage {
    init {
        require(verifiedIdentityFingerprint.isNotBlank()) { "A pairing confirmation requires a fingerprint." }
    }
}

@Serializable
@SerialName("pairing_complete")
data class NaviampConnectPairingComplete(
    val trustedDeviceId: String,
    val target: NaviampConnectDevice,
) : NaviampConnectMessage

@Serializable
@SerialName("command")
data class NaviampConnectCommandRequest(
    val command: NaviampConnectCommand,
    val expectedRevision: Long? = null,
) : NaviampConnectMessage

@Serializable
@SerialName("acknowledgement")
data class NaviampConnectAcknowledgement(
    val revision: Long,
) : NaviampConnectMessage

@Serializable
@SerialName("snapshot")
data class NaviampConnectSnapshotMessage(
    val snapshot: NaviampConnectTargetSnapshot,
) : NaviampConnectMessage

/** Sent by a target immediately before a newly authenticated controller takes ownership. */
@Serializable
@SerialName("session_replaced")
data object NaviampConnectSessionReplaced : NaviampConnectMessage

@Serializable
@SerialName("error")
data class NaviampConnectErrorMessage(
    val code: NaviampConnectErrorCode,
    val message: String,
    val retryable: Boolean = false,
    val currentRevision: Long? = null,
) : NaviampConnectMessage

@Serializable
@SerialName("ping")
data class NaviampConnectPing(val sentAtEpochMillis: Long) : NaviampConnectMessage

@Serializable
@SerialName("pong")
data class NaviampConnectPong(val sentAtEpochMillis: Long) : NaviampConnectMessage

@Serializable
enum class NaviampConnectErrorCode {
    IncompatibleProtocol,
    AuthenticationRequired,
    PairingExpired,
    PairingRejected,
    RateLimited,
    ReplayRejected,
    InvalidRequest,
    UnsupportedCapability,
    RevisionConflict,
    SourceMismatch,
    MediaUnavailable,
    TargetUnavailable,
    InternalFailure,

    @SerialName("not_trusted")
    NotTrusted,
}

@Serializable
sealed interface NaviampConnectCommand

@Serializable
@SerialName("play")
data object NaviampConnectPlay : NaviampConnectCommand

@Serializable
@SerialName("pause")
data object NaviampConnectPause : NaviampConnectCommand

@Serializable
@SerialName("toggle_play_pause")
data object NaviampConnectTogglePlayPause : NaviampConnectCommand

@Serializable
@SerialName("previous")
data object NaviampConnectPrevious : NaviampConnectCommand

@Serializable
@SerialName("next")
data object NaviampConnectNext : NaviampConnectCommand

@Serializable
@SerialName("stop")
data object NaviampConnectStop : NaviampConnectCommand

@Serializable
@SerialName("seek")
data class NaviampConnectSeek(val positionMillis: Long) : NaviampConnectCommand {
    init {
        require(positionMillis >= 0) { "A seek position must not be negative." }
    }
}

@Serializable
@SerialName("set_favorite")
data class NaviampConnectSetFavorite(
    val mediaId: String,
    val favorite: Boolean,
) : NaviampConnectCommand

@Serializable
@SerialName("set_repeat")
data class NaviampConnectSetRepeat(val mode: NaviampConnectRepeatMode) : NaviampConnectCommand

@Serializable
@SerialName("set_shuffle")
data class NaviampConnectSetShuffle(val enabled: Boolean) : NaviampConnectCommand

@Serializable
@SerialName("select_queue_occurrence")
data class NaviampConnectSelectQueueOccurrence(val occurrenceId: String) : NaviampConnectCommand

@Serializable
@SerialName("move_queue_occurrence")
data class NaviampConnectMoveQueueOccurrence(
    val occurrenceId: String,
    val beforeOccurrenceId: String? = null,
) : NaviampConnectCommand

@Serializable
@SerialName("remove_queue_occurrence")
data class NaviampConnectRemoveQueueOccurrence(val occurrenceId: String) : NaviampConnectCommand

@Serializable
@SerialName("clear_up_next")
data object NaviampConnectClearUpNext : NaviampConnectCommand

@Serializable
@SerialName("request_snapshot")
data object NaviampConnectRequestSnapshot : NaviampConnectCommand

@Serializable
@SerialName("show_surface")
data class NaviampConnectShowSurface(val surface: NaviampConnectTargetSurface) : NaviampConnectCommand

@Serializable
@SerialName("start_media")
data class NaviampConnectStartMedia(
    val mediaType: NaviampConnectMediaType,
    val mediaId: String,
    val startRadio: Boolean = false,
    val shuffle: Boolean = false,
    val sourceIdentity: NaviampConnectSourceIdentity,
    /**
     * The catalog list a selected track was chosen from. The target resolves that list itself and
     * starts at [mediaId], matching local track selection. The field is optional for backward
     * compatibility: older targets ignore the unknown key and play only the selected track, and
     * commands from older controllers omit it and keep single-track behavior.
     */
    val context: NaviampConnectPlaybackContext? = null,
    /**
     * The controller's saved playback profile for the album or playlist being started (directly or
     * as [context]). The target applies it in preference to its own saved profile, so a profile set
     * on the phone follows the music. Optional for backward compatibility: older targets ignore the
     * key, and commands without it fall back to the target's own profile.
     */
    val playbackProfile: NaviampConnectPlaybackProfile? = null,
) : NaviampConnectCommand

/**
 * Wire form of a playback profile. Modes travel as plain strings so that a mode added by a newer
 * controller can never fail to decode: a failed decode would reject the frame and close the secure
 * session. An unrecognized value makes [toPlaybackProfile] null, and the target uses its own profile.
 */
@Serializable
data class NaviampConnectPlaybackProfile(
    val transitionMode: String,
    val crossfadeDurationSeconds: Int? = null,
    val replayGainMode: String,
) {
    fun toPlaybackProfile(): app.naviamp.domain.playback.PlaybackProfile? {
        val transition = app.naviamp.domain.playback.PlaybackTransitionMode.entries
            .firstOrNull { it.name == transitionMode } ?: return null
        val replayGain = app.naviamp.domain.playback.PlaybackReplayGainMode.entries
            .firstOrNull { it.name == replayGainMode } ?: return null
        return app.naviamp.domain.playback.PlaybackProfile(transition, crossfadeDurationSeconds, replayGain)
            .normalized()
    }

    companion object {
        fun from(profile: app.naviamp.domain.playback.PlaybackProfile): NaviampConnectPlaybackProfile =
            profile.normalized().let {
                NaviampConnectPlaybackProfile(it.transitionMode.name, it.crossfadeDurationSeconds, it.replayGainMode.name)
            }
    }
}

/**
 * A provider catalog list that a target resolves by ID; controller metadata is never trusted.
 * Only [NaviampConnectMediaType.Album] and [NaviampConnectMediaType.Playlist] are meaningful;
 * targets treat any other type as absent so a newer controller cannot make the decode fail.
 */
@Serializable
data class NaviampConnectPlaybackContext(
    val mediaType: NaviampConnectMediaType,
    val mediaId: String,
)

@Serializable
@SerialName("queue_media")
data class NaviampConnectQueueMedia(
    val mediaType: NaviampConnectMediaType,
    val mediaId: String,
    val placement: NaviampConnectQueuePlacement,
    val sourceIdentity: NaviampConnectSourceIdentity,
    /** As [NaviampConnectStartMedia.playbackProfile], for an album or playlist added to the queue. */
    val playbackProfile: NaviampConnectPlaybackProfile? = null,
) : NaviampConnectCommand {
    init {
        require(mediaType != NaviampConnectMediaType.InternetRadioStation) {
            "Internet radio stations cannot be appended to a track queue."
        }
        require(mediaId.isNotBlank()) { "Queued media requires an ID." }
    }
}

@Serializable
enum class NaviampConnectQueuePlacement {
    AddToQueue,
    PlayNext,
    PlayNextTrack,
}

@Serializable
data class NaviampConnectProvisioningEndpoint(
    val url: String,
    val label: String = "",
)

@Serializable
data class NaviampConnectProvisioningHeader(
    val name: String,
    val value: String,
    val secret: Boolean = false,
)

/** Sensitive connection data permitted only inside the authenticated encrypted session. */
@Serializable
data class NaviampConnectProvisioningProfile(
    val providerId: String,
    val displayName: String,
    val serverUrl: String,
    val username: String,
    val password: String,
    val skipTlsVerification: Boolean = false,
    val secondaryUrls: List<NaviampConnectProvisioningEndpoint> = emptyList(),
    val customHeaders: List<NaviampConnectProvisioningHeader> = emptyList(),
    val selectedLibraryIds: List<String> = emptyList(),
    val aurralCompanion: NaviampConnectProvisioningCompanion? = null,
) {
    init {
        require(providerId.isNotBlank()) { "A provisioning provider ID is required." }
        require(serverUrl.isNotBlank()) { "A provisioning server URL is required." }
        require(username.isNotBlank()) { "A provisioning account is required." }
        require(password.isNotBlank()) { "A provisioning credential is required." }
    }

    override fun toString(): String =
        "NaviampConnectProvisioningProfile(providerId=$providerId, displayName=$displayName, " +
            "serverUrl=$serverUrl, username=$username, password=<redacted>, " +
            "skipTlsVerification=$skipTlsVerification, secondaryUrls=${secondaryUrls.size}, " +
            "customHeaders=${customHeaders.size}, selectedLibraryIds=$selectedLibraryIds, " +
            "aurralCompanion=${aurralCompanion != null})"
}

/** Secrets travel only in the encrypted setup offer; device-local certificate files have no representation. */
@Serializable
data class NaviampConnectProvisioningCompanion(
    val enabled: Boolean,
    val serverUrl: String,
    val username: String,
    val password: String,
    val skipTlsVerification: Boolean = false,
    val customHeaders: List<NaviampConnectProvisioningHeader> = emptyList(),
) {
    override fun toString(): String = "NaviampConnectProvisioningCompanion(enabled=$enabled, credentials=<redacted>)"
}

@Serializable
data class NaviampConnectPortableSettings(
    val interfaceSettings: InterfaceSettings,
    val playbackSettings: PlaybackSettings,
)

@Serializable
@SerialName("offer_connection_provisioning")
data class NaviampConnectOfferConnectionProvisioning(
    val profile: NaviampConnectProvisioningProfile,
    val portableSettings: NaviampConnectPortableSettings? = null,
    val initialSetup: Boolean = false,
    val setupId: String? = null,
) : NaviampConnectCommand

@Serializable
@SerialName("connection_provisioning_result")
data class NaviampConnectConnectionProvisioningResult(
    val succeeded: Boolean,
    val message: String,
    val setupId: String? = null,
    /** Additive: older peers report only validation success/failure. Never infer rejection from copy. */
    val rejected: Boolean = false,
) : NaviampConnectMessage

@Serializable
@SerialName("handoff_queue")
data class NaviampConnectHandoffQueue(
    val sourceIdentity: NaviampConnectSourceIdentity,
    val queue: NaviampConnectQueueSnapshot,
    val positionMillis: Long,
    val repeatMode: NaviampConnectRepeatMode,
    val shuffled: Boolean,
    val playing: Boolean = true,
    val playbackProfileIntent: String? = null,
) : NaviampConnectCommand {
    init {
        require(positionMillis >= 0) { "A handoff position must not be negative." }
    }
}

@Serializable
enum class NaviampConnectMediaType {
    Track,
    Album,
    Artist,
    Playlist,
    InternetRadioStation,
}

@Serializable
enum class NaviampConnectTargetSurface {
    NowPlaying,
    Lyrics,
    Queue,
}

fun NaviampConnectCommand.requiredCapability(): NaviampConnectCapability? = when (this) {
    NaviampConnectPlay,
    NaviampConnectPause,
    NaviampConnectTogglePlayPause,
    NaviampConnectPrevious,
    NaviampConnectNext,
    NaviampConnectStop,
    -> NaviampConnectCapability.TransportControls
    is NaviampConnectSeek -> NaviampConnectCapability.Seeking
    is NaviampConnectSetFavorite -> NaviampConnectCapability.Favorites
    is NaviampConnectSetRepeat -> NaviampConnectCapability.Repeat
    is NaviampConnectSetShuffle -> NaviampConnectCapability.Shuffle
    is NaviampConnectSelectQueueOccurrence -> NaviampConnectCapability.QueueSelect
    is NaviampConnectMoveQueueOccurrence -> NaviampConnectCapability.QueueReorder
    is NaviampConnectRemoveQueueOccurrence -> NaviampConnectCapability.QueueEdit
    NaviampConnectClearUpNext -> NaviampConnectCapability.QueueClear
    NaviampConnectRequestSnapshot -> NaviampConnectCapability.QueueRead
    is NaviampConnectShowSurface -> NaviampConnectCapability.DisplayControl
    is NaviampConnectStartMedia -> when (mediaType) {
        NaviampConnectMediaType.InternetRadioStation -> NaviampConnectCapability.InternetRadio
        else -> NaviampConnectCapability.CatalogPlayback
    }
    is NaviampConnectQueueMedia -> NaviampConnectCapability.QueueEdit
    is NaviampConnectOfferConnectionProvisioning -> NaviampConnectCapability.ConnectionProvisioning
    is NaviampConnectOfferAccountTransfer,
    is NaviampConnectRequestAccountTransfer,
    -> NaviampConnectCapability.ConnectionProvisioning
    is NaviampConnectHandoffQueue -> NaviampConnectCapability.QueueHandoff
}

@Serializable
data class NaviampConnectTargetSnapshot(
    val revision: Long,
    val target: NaviampConnectDevice,
    val capabilities: Set<NaviampConnectCapability>,
    val sourceIdentity: NaviampConnectSourceIdentity? = null,
    val playback: NaviampConnectPlaybackSnapshot = NaviampConnectPlaybackSnapshot(),
    val queue: NaviampConnectQueueSnapshot = NaviampConnectQueueSnapshot(),
) {
    init {
        require(revision >= 0) { "A target revision must not be negative." }
        require(target.role == NaviampConnectDeviceRole.Target) { "A target snapshot requires a target device." }
    }
}

@Serializable
data class NaviampConnectPlaybackSnapshot(
    val state: NaviampConnectPlaybackState = NaviampConnectPlaybackState.Idle,
    val currentOccurrenceId: String? = null,
    val positionMillis: Long = 0,
    val durationMillis: Long? = null,
    val repeatMode: NaviampConnectRepeatMode = NaviampConnectRepeatMode.Off,
    val shuffled: Boolean = false,
    val volumePercent: Int? = null,
    val visibleSurface: NaviampConnectTargetSurface = NaviampConnectTargetSurface.NowPlaying,
) {
    init {
        require(positionMillis >= 0) { "Playback position must not be negative." }
        require(durationMillis == null || durationMillis >= 0) { "Playback duration must not be negative." }
        require(volumePercent == null || volumePercent in 0..100) { "Volume must be between 0 and 100." }
    }
}

@Serializable
enum class NaviampConnectPlaybackState {
    Idle,
    Buffering,
    Playing,
    Paused,
    Failed,
}

@Serializable
enum class NaviampConnectRepeatMode {
    Off,
    All,
    One,
}

@Serializable
data class NaviampConnectQueueSnapshot(
    val occurrences: List<NaviampConnectQueueOccurrence> = emptyList(),
    val currentIndex: Int = -1,
    val playNextCount: Int = 0,
    val groups: List<NaviampConnectQueueGroup> = emptyList(),
) {
    init {
        require(
            (occurrences.isEmpty() && currentIndex == -1) || currentIndex in occurrences.indices,
        ) { "A queue current index must identify an occurrence, or be -1 for an empty queue." }
        require(occurrences.map { it.occurrenceId }.distinct().size == occurrences.size) {
            "Queue occurrence IDs must be unique."
        }
        val upcomingCount = (occurrences.size - currentIndex - 1).coerceAtLeast(0)
        require(playNextCount in 0..upcomingCount) { "Play Next count exceeds the upcoming queue." }
        require(groups.all { it.startIndex >= 0 && it.endIndexExclusive in 1..occurrences.size && it.startIndex < it.endIndexExclusive }) {
            "Queue group bounds must identify non-empty occurrence ranges."
        }
    }
}

@Serializable
data class NaviampConnectQueueOccurrence(
    val occurrenceId: String,
    val mediaId: String,
    val title: String,
    val artistName: String,
    val artistId: String? = null,
    val albumId: String? = null,
    val albumTitle: String? = null,
    val durationMillis: Long? = null,
    val artworkId: String? = null,
    val favorite: Boolean = false,
) {
    init {
        require(occurrenceId.isNotBlank()) { "A queue occurrence ID is required." }
        require(mediaId.isNotBlank()) { "A provider media ID is required." }
    }
}

@Serializable
data class NaviampConnectQueueGroup(
    val groupId: String,
    val label: String? = null,
    val startIndex: Int,
    val endIndexExclusive: Int,
    val targetType: PlaybackProfileTargetType,
    val targetId: String,
    val playbackProfile: PlaybackProfile = PlaybackProfile(),
    /** The group's tracks are shuffled, so only its ReplayGain applies. Older targets ignore it. */
    val shuffled: Boolean = false,
) {
    init {
        require(groupId.isNotBlank()) { "A queue group ID is required." }
        require(targetId.isNotBlank()) { "A queue group target ID is required." }
    }
}

object NaviampConnectWireCodec {
    private val json = Json {
        classDiscriminator = "type"
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = true
    }

    fun encode(envelope: NaviampConnectEnvelope): String = json.encodeToString(envelope)

    fun decode(payload: String): NaviampConnectEnvelope = json.decodeFromString(payload)
}
