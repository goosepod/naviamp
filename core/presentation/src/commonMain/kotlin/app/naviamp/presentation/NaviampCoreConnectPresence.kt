package app.naviamp.presentation

import app.naviamp.app.NaviampConnectDiscoveredTarget
import app.naviamp.app.NaviampConnectDiscoveryController
import app.naviamp.domain.connect.NaviampConnectCapability
import app.naviamp.domain.connect.NaviampConnectDeviceRole
import app.naviamp.domain.connect.NaviampConnectPlaybackState
import app.naviamp.domain.connect.NaviampConnectPresencePlayback
import app.naviamp.domain.connect.NaviampConnectPresenceStatus
import app.naviamp.domain.connect.NaviampConnectTargetSnapshot
import app.naviamp.domain.connect.NaviampConnectTrustRecord
import app.naviamp.ui.NaviampConnectPeerPresenceUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val MaxPresenceTextLength = 200

/**
 * The summary a target returns to a presence-purpose resume, taken from the same snapshot a
 * controller receives. A missing snapshot or a stopped player reports Idle with no item.
 */
internal fun naviampCoreConnectPresenceStatus(snapshot: NaviampConnectTargetSnapshot?): NaviampConnectPresenceStatus {
    val state = when (snapshot?.playback?.state) {
        NaviampConnectPlaybackState.Playing, NaviampConnectPlaybackState.Buffering -> NaviampConnectPresencePlayback.Playing
        NaviampConnectPlaybackState.Paused -> NaviampConnectPresencePlayback.Paused
        NaviampConnectPlaybackState.Idle, NaviampConnectPlaybackState.Failed, null -> NaviampConnectPresencePlayback.Idle
    }
    if (state == NaviampConnectPresencePlayback.Idle) return NaviampConnectPresenceStatus(state)
    val current = snapshot?.queue?.occurrences?.getOrNull(snapshot.queue.currentIndex)
    return NaviampConnectPresenceStatus(
        state = state,
        title = current?.title?.presenceText(),
        artist = current?.artistName?.presenceText(),
    )
}

internal const val PresenceRefreshMillis = 15_000L
internal const val PresenceQueryTimeoutMillis = 3_000L

/** What one presence query to a trusted device found. */
internal sealed interface NaviampCoreConnectPresenceQueryResult {
    data class Answered(val status: NaviampConnectPresenceStatus) : NaviampCoreConnectPresenceQueryResult

    /** The device refused this one as not trusted. */
    data object NotTrusted : NaviampCoreConnectPresenceQueryResult

    /** This device's session credential for the peer cannot be read, so no query can be made. */
    data object NoCredential : NaviampCoreConnectPresenceQueryResult

    /** No answer: refused, timed out, closed, or failed to authenticate. */
    data object Unreachable : NaviampCoreConnectPresenceQueryResult
}

/**
 * Shared presence policy on a controlling device: while any owner (a screen showing trusted
 * devices) watches, discovery runs and is refreshed on [PresenceRefreshMillis], and each trusted
 * playback device that answers presence is queried on the same cadence without a control session.
 * It never selects a target, changes the playback destination, reports a status, or writes trust.
 *
 * [connectAgain] holds trusted device IDs that refused this device as not trusted; the controller
 * owns it and also clears entries after a successful control resume or a new pairing.
 */
internal class NaviampCoreConnectPresenceMonitor(
    private val scope: CoroutineScope,
    private val discovery: NaviampConnectDiscoveryController?,
    private val trustedPeers: () -> List<NaviampConnectTrustRecord>,
    private val hasCredential: (NaviampConnectTrustRecord) -> Boolean,
    /** The peer device ID that holds this device's control session, which is never queried. */
    private val controlledPeerDeviceId: () -> String?,
    private val connectAgain: MutableSet<String>,
    private val query: suspend (NaviampConnectTrustRecord, NaviampConnectDiscoveredTarget) -> NaviampCoreConnectPresenceQueryResult,
    private val onChanged: () -> Unit,
    /** Called when the last owner stops watching; the controller stops discovery if nothing else needs it. */
    private val onStopped: () -> Unit,
) {
    private val owners = mutableSetOf<String>()
    private var job: Job? = null

    /** Last result per trusted device ID, with whether the device was discovered when it was queried. */
    private val results = mutableMapOf<String, Pair<NaviampCoreConnectPresenceQueryResult, Boolean>>()

    val watching: Boolean get() = owners.isNotEmpty()

    fun watch(owner: String, visible: Boolean) {
        val changed = if (visible) owners.add(owner) else owners.remove(owner)
        if (!changed) return
        if (watching) {
            if (job?.isActive != true) start()
        } else {
            job?.cancel()
            job = null
            results.clear()
            onStopped()
            onChanged()
        }
    }

    private fun start() {
        discovery?.start()
        job = scope.launch {
            while (true) {
                queryPeers(newOnly = false)
                // Between refreshes, a device that appears on the network is asked at once.
                withTimeoutOrNull(PresenceRefreshMillis) {
                    val state = discovery?.state ?: awaitCancellation()
                    while (true) {
                        state.first { current -> queryable(current.targets).any { (trust, _) -> isNew(trust, current.targets) } }
                        queryPeers(newOnly = true)
                    }
                }
                discovery?.refresh()
            }
        }
    }

    private fun discoveredTargets(): List<NaviampConnectDiscoveredTarget> = discovery?.state?.value?.targets.orEmpty()

    private fun discoveredTarget(
        trust: NaviampConnectTrustRecord,
        targets: List<NaviampConnectDiscoveredTarget> = discoveredTargets(),
    ): NaviampConnectDiscoveredTarget? = targets.firstOrNull {
        it.advertisement.identityFingerprint == trust.identityFingerprint
    }

    /**
     * The trusted playback devices to ask, each with where to ask it. Only a device whose
     * advertisement says it answers presence is asked: an older device would treat the resume as
     * a control session. A device not discovered is asked once at its last known endpoint.
     */
    private fun queryable(
        targets: List<NaviampConnectDiscoveredTarget>,
    ): List<Pair<NaviampConnectTrustRecord, NaviampConnectDiscoveredTarget>> {
        val controlled = controlledPeerDeviceId()
        return trustedPeers().filter { trust ->
            trust.peerDevice.canActAs(NaviampConnectDeviceRole.Target) &&
                trust.peerDevice.deviceId != controlled &&
                hasCredential(trust)
        }.mapNotNull { trust ->
            val target = discoveredTarget(trust, targets) ?: trust.lastKnownEndpoint?.let { endpoint ->
                NaviampConnectDiscoveredTarget(
                    serviceName = trust.displayName,
                    addresses = endpoint.addresses.take(1),
                    advertisement = endpoint.advertisement,
                )
            }
            target?.takeIf {
                NaviampConnectCapability.Presence in it.advertisement.capabilities &&
                    it.advertisement.identityFingerprint == trust.identityFingerprint &&
                    it.addresses.isNotEmpty()
            }?.let { trust to it }
        }
    }

    /** Not asked during this watch, or last missed while undiscovered and now discovered. */
    private fun isNew(trust: NaviampConnectTrustRecord, targets: List<NaviampConnectDiscoveredTarget>): Boolean {
        val (result, wasDiscovered) = results[trust.trustedDeviceId] ?: return true
        return result == NaviampCoreConnectPresenceQueryResult.Unreachable && !wasDiscovered &&
            discoveredTarget(trust, targets) != null
    }

    private suspend fun queryPeers(newOnly: Boolean) {
        val targets = discoveredTargets()
        val peers = queryable(targets)
        var changed = false
        if (!newOnly) {
            val controlled = controlledPeerDeviceId()
            trustedPeers().forEach { trust ->
                // An undiscovered device that cannot be asked has nothing to wait for: it is offline.
                if (trust.peerDevice.deviceId != controlled && discoveredTarget(trust, targets) == null &&
                    peers.none { it.first.trustedDeviceId == trust.trustedDeviceId }
                ) {
                    results[trust.trustedDeviceId] = NaviampCoreConnectPresenceQueryResult.Unreachable to false
                    changed = true
                }
            }
        }
        for ((trust, target) in peers) {
            if (newOnly && !isNew(trust, targets)) continue
            val discovered = discoveredTarget(trust) != null
            val result = query(trust, target)
            when (result) {
                NaviampCoreConnectPresenceQueryResult.NotTrusted -> connectAgain += trust.trustedDeviceId
                is NaviampCoreConnectPresenceQueryResult.Answered -> connectAgain -= trust.trustedDeviceId
                else -> Unit
            }
            results[trust.trustedDeviceId] = result to discovered
            changed = true
        }
        if (changed) onChanged()
    }

    /** The presence shown for [trust]; [controlledSnapshot] is the session snapshot when it is controlled. */
    fun presence(
        trust: NaviampConnectTrustRecord,
        controlledSnapshot: NaviampConnectTargetSnapshot?,
    ): Pair<NaviampConnectPeerPresenceUi, String?> {
        if (!watching || !trust.peerDevice.canActAs(NaviampConnectDeviceRole.Target)) {
            return NaviampConnectPeerPresenceUi.Unknown to null
        }
        if (trust.trustedDeviceId in connectAgain) return NaviampConnectPeerPresenceUi.ConnectAgain to null
        if (trust.peerDevice.deviceId == controlledPeerDeviceId()) {
            return naviampCoreConnectPresenceStatus(controlledSnapshot).toUi()
        }
        if (!hasCredential(trust)) return NaviampConnectPeerPresenceUi.ConnectAgain to null
        val result = results[trust.trustedDeviceId]?.first
        return when {
            result is NaviampCoreConnectPresenceQueryResult.Answered -> result.status.toUi()
            result == NaviampCoreConnectPresenceQueryResult.NoCredential -> NaviampConnectPeerPresenceUi.ConnectAgain to null
            discoveredTarget(trust) != null -> NaviampConnectPeerPresenceUi.Available to null
            result != null -> NaviampConnectPeerPresenceUi.Offline to null
            else -> NaviampConnectPeerPresenceUi.Unknown to null
        }
    }
}

private fun NaviampConnectPresenceStatus.toUi(): Pair<NaviampConnectPeerPresenceUi, String?> = when (state) {
    NaviampConnectPresencePlayback.Idle -> NaviampConnectPeerPresenceUi.Available to null
    NaviampConnectPresencePlayback.Playing -> NaviampConnectPeerPresenceUi.Playing to title
    NaviampConnectPresencePlayback.Paused -> NaviampConnectPeerPresenceUi.Paused to title
}

/** Bounded to the wire limit without splitting a surrogate pair; blank text is omitted. */
private fun String.presenceText(): String? {
    if (isBlank()) return null
    if (length <= MaxPresenceTextLength) return this
    val cut = take(MaxPresenceTextLength)
    return if (cut.last().isHighSurrogate()) cut.dropLast(1) else cut
}
