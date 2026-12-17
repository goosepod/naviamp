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
/**
 * Saved addresses asked per query of an undiscovered device, each bounded by [PresenceQueryTimeoutMillis].
 * A device with more saved addresses is asked at the next ones on each refresh, and is shown offline
 * only after every saved address has failed since it last answered.
 */
internal const val PresenceMaxEndpointAddresses = 4

/**
 * After presence starts, how long discovery has to resolve devices before an undiscovered device is
 * asked at its last known endpoint.
 */
internal const val PresenceDiscoveryGraceMillis = 2_000L

/**
 * Missed answers in a row after which a device that discovery still lists is shown offline.
 * Discovery can keep a device that left the network listed for minutes, so a listing alone does
 * not keep a device available; one missed answer is tolerated as a transient failure.
 */
internal const val PresenceDiscoveredMissesBeforeOffline = 2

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
 * A device discovered at any time is asked at once; an undiscovered one is asked at its last known
 * endpoint only after [PresenceDiscoveryGraceMillis]. A device is shown offline when a query to it
 * failed while it was not discovered, or when it missed [PresenceDiscoveredMissesBeforeOffline]
 * answers in a row while discovery still listed it; one that cannot be asked at all stays unknown.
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

    /** Where the next query of each undiscovered device starts in its saved addresses, and how many failed. */
    private val endpointProbes = mutableMapOf<String, EndpointProbe>()

    private data class EndpointProbe(val offset: Int = 0, val failed: Int = 0)

    /** Missed answers in a row from each device while it was discovered. */
    private val discoveredMisses = mutableMapOf<String, Int>()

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
            endpointProbes.clear()
            discoveredMisses.clear()
            onStopped()
            onChanged()
        }
    }

    private fun start() {
        discovery?.start()
        job = scope.launch {
            // Discovery resolves asynchronously: during the grace period a device is asked only once
            // it is discovered, and nothing is shown offline or asked at a possibly stale address.
            withTimeoutOrNull(PresenceDiscoveryGraceMillis) { queryAppearingPeers() }
            queryPeers(QueryScope.Unanswered)
            withTimeoutOrNull(PresenceRefreshMillis - PresenceDiscoveryGraceMillis) { queryAppearingPeers() }
            while (true) {
                discovery?.refresh()
                queryPeers(QueryScope.All)
                withTimeoutOrNull(PresenceRefreshMillis) { queryAppearingPeers() }
            }
        }
    }

    /** Asks each device as soon as it is discovered and has no answer from its discovered address; never returns. */
    private suspend fun queryAppearingPeers(): Nothing {
        val state = discovery?.state ?: awaitCancellation()
        while (true) {
            state.first { current -> queryable(current.targets).any { (trust, _) -> isNew(trust, current.targets) } }
            queryPeers(QueryScope.Appeared)
        }
    }

    private enum class QueryScope {
        /** Every device; an undiscovered device that cannot be asked loses any earlier result. */
        All,

        /** Devices without any result yet, after the discovery grace period. */
        Unanswered,

        /** Devices that are discovered now and have no answer from a discovered address. */
        Appeared,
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
                    // Each refresh asks the next saved addresses, so every route is tried in turn.
                    addresses = endpointWindow(trust.trustedDeviceId, endpoint.addresses),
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

    /**
     * Discovered now, and either not asked during this watch or last missed while undiscovered.
     * Every query stores a result with the discovered flag set, so a device is new at most once per
     * appearance and the waiting loop cannot spin.
     */
    private fun isNew(trust: NaviampConnectTrustRecord, targets: List<NaviampConnectDiscoveredTarget>): Boolean {
        if (discoveredTarget(trust, targets) == null) return false
        val (result, wasDiscovered) = results[trust.trustedDeviceId] ?: return true
        return result == NaviampCoreConnectPresenceQueryResult.Unreachable && !wasDiscovered
    }

    private suspend fun queryPeers(which: QueryScope) {
        val targets = discoveredTargets()
        val peers = queryable(targets)
        var changed = false
        if (which == QueryScope.All) {
            trustedPeers().forEach { trust ->
                // An undiscovered device that cannot be asked (an older device, or one reached only by an
                // address) is unknown, not offline: nothing tried it. An earlier result no longer applies.
                if (discoveredTarget(trust, targets) == null &&
                    peers.none { it.first.trustedDeviceId == trust.trustedDeviceId } &&
                    results.remove(trust.trustedDeviceId) != null
                ) {
                    changed = true
                }
            }
        }
        for ((trust, target) in peers) {
            when (which) {
                QueryScope.All -> Unit
                QueryScope.Unanswered -> if (trust.trustedDeviceId in results) continue
                QueryScope.Appeared -> if (!isNew(trust, targets)) continue
            }
            val discovered = discoveredTarget(trust) != null
            val result = query(trust, target)
            when (result) {
                NaviampCoreConnectPresenceQueryResult.NotTrusted -> connectAgain += trust.trustedDeviceId
                is NaviampCoreConnectPresenceQueryResult.Answered -> connectAgain -= trust.trustedDeviceId
                else -> Unit
            }
            results[trust.trustedDeviceId] = result to discovered
            if (discovered && result == NaviampCoreConnectPresenceQueryResult.Unreachable) {
                discoveredMisses[trust.trustedDeviceId] = (discoveredMisses[trust.trustedDeviceId] ?: 0) + 1
            } else {
                discoveredMisses.remove(trust.trustedDeviceId)
            }
            if (!discovered) recordEndpointProbe(trust, target.addresses.size, result)
            changed = true
        }
        if (changed) onChanged()
    }

    /** The next saved addresses to ask, starting where the last failed query of this device stopped. */
    private fun endpointWindow(trustedDeviceId: String, addresses: List<String>): List<String> {
        if (addresses.size <= PresenceMaxEndpointAddresses) return addresses
        val offset = (endpointProbes[trustedDeviceId]?.offset ?: 0) % addresses.size
        return List(PresenceMaxEndpointAddresses) { addresses[(offset + it) % addresses.size] }
    }

    /** A failure moves on to the following addresses; any answer starts the count of failures again. */
    private fun recordEndpointProbe(
        trust: NaviampConnectTrustRecord,
        asked: Int,
        result: NaviampCoreConnectPresenceQueryResult,
    ) {
        val saved = trust.lastKnownEndpoint?.addresses?.size ?: return
        val probe = endpointProbes[trust.trustedDeviceId] ?: EndpointProbe()
        endpointProbes[trust.trustedDeviceId] = if (result == NaviampCoreConnectPresenceQueryResult.Unreachable) {
            EndpointProbe(offset = (probe.offset + asked) % saved, failed = (probe.failed + asked).coerceAtMost(saved))
        } else {
            probe.copy(failed = 0)
        }
    }

    /** True while some saved address of an undiscovered device has not failed since it last answered. */
    private fun untriedAddressesRemain(trust: NaviampConnectTrustRecord): Boolean {
        val saved = trust.lastKnownEndpoint?.addresses?.size ?: return false
        return (endpointProbes[trust.trustedDeviceId]?.failed ?: 0) < saved
    }

    /** The presence shown for [trust]; [controlledSnapshot] is the session snapshot when it is controlled. */
    fun presence(
        trust: NaviampConnectTrustRecord,
        controlledSnapshot: NaviampConnectTargetSnapshot?,
    ): Pair<NaviampConnectPeerPresenceUi, String?> {
        // A device that refused this one stays marked even while nothing watches: it is not live status.
        if (trust.trustedDeviceId in connectAgain) return NaviampConnectPeerPresenceUi.ConnectAgain to null
        if (!watching || !trust.peerDevice.canActAs(NaviampConnectDeviceRole.Target)) {
            return NaviampConnectPeerPresenceUi.Unknown to null
        }
        if (trust.peerDevice.deviceId == controlledPeerDeviceId()) {
            return naviampCoreConnectPresenceStatus(controlledSnapshot).toUi()
        }
        if (!hasCredential(trust)) return NaviampConnectPeerPresenceUi.ConnectAgain to null
        val result = results[trust.trustedDeviceId]?.first
        return when {
            result is NaviampCoreConnectPresenceQueryResult.Answered -> result.status.toUi()
            result == NaviampCoreConnectPresenceQueryResult.NoCredential -> NaviampConnectPeerPresenceUi.ConnectAgain to null
            discoveredTarget(trust) != null &&
                (discoveredMisses[trust.trustedDeviceId] ?: 0) >= PresenceDiscoveredMissesBeforeOffline ->
                NaviampConnectPeerPresenceUi.Offline to null
            discoveredTarget(trust) != null -> NaviampConnectPeerPresenceUi.Available to null
            result != null && !untriedAddressesRemain(trust) -> NaviampConnectPeerPresenceUi.Offline to null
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
