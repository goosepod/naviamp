package app.naviamp.android

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.VisibleForTesting
import app.naviamp.app.NaviampConnectDiscoveryEffect
import app.naviamp.app.NaviampConnectDiscoveryListener
import app.naviamp.app.NaviampConnectDiscoveryStartResult
import app.naviamp.app.NaviampConnectResolvedService
import app.naviamp.domain.connect.NaviampConnectServiceType

/** Android DNS-SD callback adapter. Discovery policy and result interpretation remain in Core. */
class AndroidNaviampConnectDiscoveryEffect @VisibleForTesting internal constructor(
    context: Context,
    private val resolveTimeoutMillis: Long,
    private val busyRetryMillis: Long = ResolverBusyRetryMillis,
    nativeResolver: NativeResolver? = null,
) : NaviampConnectDiscoveryEffect {
    constructor(context: Context) : this(context, ResolveTimeoutMillis)

    /** The one native resolve call, replaceable so a test can make the native slot busy. */
    internal fun interface NativeResolver {
        fun resolve(service: NsdServiceInfo, listener: NsdManager.ResolveListener)
    }

    private val nsdManager = context.applicationContext.getSystemService(NsdManager::class.java)
    @Suppress("DEPRECATION")
    private val resolver = nativeResolver ?: NativeResolver { service, listener -> nsdManager.resolveService(service, listener) }
    private val watchdogs = Handler(Looper.getMainLooper())
    private val busyRetry = Runnable { synchronized(this) { busyRetryPending = false; resolveNextLocked() } }
    private var busyRetryPending = false
    /**
     * Resolves this adapter abandoned that Android may still hold. Before API 34 there is no way
     * to cancel one, and Android refuses any other resolve until it calls back.
     */
    private val abandonedResolutions = mutableSetOf<NativeResolution>()
    private val pendingResolutions = ArrayDeque<NsdServiceInfo>()
    /** Services the current browse found and has not lost; a refresh resolves each of them again. */
    private val foundServices = LinkedHashMap<String, NsdServiceInfo>()
    /**
     * The current discovery of each found service. Each found or lost report starts a new one, so a
     * late resolve of a lost service, or of an earlier discovery of the same name, is never published.
     */
    private val serviceGenerations = HashMap<String, Long>()
    private var nextServiceGeneration = 0L
    private var discovery: NativeDiscovery? = null
    // Legacy NsdManager.resolveService permits only one in-flight resolution. Keep that native
    // lifetime across browse restarts; its callback, or its watchdog, releases the slot.
    private var activeResolution: NativeResolution? = null

    private inner class NativeDiscovery(val listener: NaviampConnectDiscoveryListener) : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            synchronized(this@AndroidNaviampConnectDiscoveryEffect) {
                if (discovery !== this || serviceInfo.serviceType.trimEnd('.') != NaviampConnectServiceType) return
                foundServices[serviceInfo.serviceName] = serviceInfo
                serviceGenerations[serviceInfo.serviceName] = ++nextServiceGeneration
                pendingResolutions.addLast(serviceInfo)
                resolveNextLocked()
            }
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            synchronized(this@AndroidNaviampConnectDiscoveryEffect) {
                if (discovery !== this) return
                foundServices.remove(serviceInfo.serviceName)
                serviceGenerations.remove(serviceInfo.serviceName)
                pendingResolutions.removeAll { it.serviceName == serviceInfo.serviceName }
                listener.onServiceLost(serviceInfo.serviceName)
            }
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            failDiscovery(this, "Android could not start local target discovery (error $errorCode).",
                permissionDenied = errorCode == AndroidNsdPermissionDenied)
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            failDiscovery(this, "Android could not stop local target discovery (error $errorCode).")
        }
    }

    /**
     * One native resolve. A legacy resolve of a service that has left the network can stay pending
     * with no callback, so a watchdog abandons it; a callback from an abandoned resolve is ignored.
     */
    private inner class NativeResolution(
        val request: NativeDiscovery,
        val service: NsdServiceInfo,
        val generation: Long?,
    ) : NsdManager.ResolveListener {
        val watchdog = Runnable { abandon(this) }

        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            synchronized(this@AndroidNaviampConnectDiscoveryEffect) {
                if (abandonedResolutions.remove(this)) {
                    // The abandoned resolve has ended natively: the slot is free again.
                    resolveNextLocked()
                    return
                }
                if (activeResolution !== this) return
                if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE) {
                    // Android still holds an earlier resolve. This service was not tried: keep it
                    // first in line and try again shortly, instead of dropping it.
                    releaseBusyResolution(this)
                    return
                }
                if (errorCode == AndroidNsdPermissionDenied) {
                    failDiscovery(request, "Permission denied", permissionDenied = true)
                }
                finishResolution(this, null)
            }
        }

        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
            synchronized(this@AndroidNaviampConnectDiscoveryEffect) {
                if (abandonedResolutions.remove(this)) {
                    // The slot is free again. A late answer counts only while the same discovery of
                    // the service is current: not after it was lost, or lost and found again.
                    if (isCurrent(this)) serviceInfo.toNaviampConnectResolvedService()?.let(request.listener::onServiceResolved)
                    resolveNextLocked()
                    return
                }
                if (activeResolution !== this) return
                finishResolution(this, serviceInfo.toNaviampConnectResolvedService())
            }
        }
    }

    @Synchronized
    override fun start(listener: NaviampConnectDiscoveryListener): NaviampConnectDiscoveryStartResult {
        if (discovery != null) return NaviampConnectDiscoveryStartResult.Started
        val request = NativeDiscovery(listener)
        discovery = request
        return try {
            nsdManager.discoverServices(NaviampConnectServiceType, NsdManager.PROTOCOL_DNS_SD, request)
            NaviampConnectDiscoveryStartResult.Started
        } catch (_: SecurityException) {
            discovery = null
            NaviampConnectDiscoveryStartResult.PermissionDenied
        } catch (error: RuntimeException) {
            discovery = null
            NaviampConnectDiscoveryStartResult.Unavailable(
                error.message ?: "Android network service discovery is unavailable.",
            )
        }
    }

    @Synchronized
    override fun stop() {
        val request = discovery
        discovery = null
        pendingResolutions.clear()
        foundServices.clear()
        serviceGenerations.clear()
        watchdogs.removeCallbacks(busyRetry)
        busyRetryPending = false
        if (request != null) runCatching { nsdManager.stopServiceDiscovery(request) }
    }

    /**
     * NsdManager reports a found service once and does not report its TXT changing, so each found
     * service is resolved again through the one-at-a-time queue; none is queued twice. A service
     * whose resolve was abandoned stays found, so the next refresh tries it again.
     */
    @Synchronized
    override fun refresh() {
        if (discovery == null) return
        foundServices.values.forEach { service ->
            if (pendingResolutions.none { it.serviceName == service.serviceName }) pendingResolutions.addLast(service)
        }
        resolveNextLocked()
    }

    /** Feeds a native found-service callback to the current browse, as NsdManager would. */
    @VisibleForTesting
    internal fun deliverServiceFound(serviceInfo: NsdServiceInfo) {
        val request = synchronized(this) { discovery } ?: return
        request.onServiceFound(serviceInfo)
    }

    /** Feeds a native lost-service callback to the current browse, as NsdManager would. */
    @VisibleForTesting
    internal fun deliverServiceLost(serviceInfo: NsdServiceInfo) {
        val request = synchronized(this) { discovery } ?: return
        request.onServiceLost(serviceInfo)
    }

    /** The resolve belongs to the current browse and the current discovery of its service. */
    private fun isCurrent(resolution: NativeResolution): Boolean =
        discovery === resolution.request &&
            resolution.generation != null &&
            serviceGenerations[resolution.service.serviceName] == resolution.generation

    private fun resolveNextLocked() {
        val request = discovery ?: return
        if (activeResolution != null || busyRetryPending) return
        val service = pendingResolutions.removeFirstOrNull() ?: return
        val resolution = NativeResolution(request, service, serviceGenerations[service.serviceName])
        activeResolution = resolution
        watchdogs.postDelayed(resolution.watchdog, resolveTimeoutMillis)
        try {
            resolver.resolve(service, resolution)
        } catch (_: SecurityException) {
            failDiscovery(request, "Permission denied", permissionDenied = true)
            finishResolution(resolution, null)
        } catch (_: RuntimeException) {
            finishResolution(resolution, null)
        }
    }

    @Synchronized
    private fun finishResolution(resolution: NativeResolution, service: NaviampConnectResolvedService?) {
        if (activeResolution !== resolution) return
        activeResolution = null
        watchdogs.removeCallbacks(resolution.watchdog)
        if (service != null && isCurrent(resolution)) resolution.request.listener.onServiceResolved(service)
        resolveNextLocked()
    }

    /** The native slot was busy: requeue the untried service first and retry after a short delay. */
    @Synchronized
    private fun releaseBusyResolution(resolution: NativeResolution) {
        if (activeResolution !== resolution) return
        activeResolution = null
        watchdogs.removeCallbacks(resolution.watchdog)
        if (discovery === resolution.request && pendingResolutions.none { it.serviceName == resolution.service.serviceName } &&
            foundServices.containsKey(resolution.service.serviceName)
        ) {
            pendingResolutions.addFirst(resolution.service)
        }
        if (!busyRetryPending) {
            busyRetryPending = true
            watchdogs.postDelayed(busyRetry, busyRetryMillis)
        }
    }

    /**
     * Releases a resolve that produced no callback in time; API 34+ also cancels it natively.
     * When Android keeps it (before API 34, or when it refuses the cancel), a later callback from it
     * frees the native slot.
     */
    @Synchronized
    private fun abandon(resolution: NativeResolution) {
        if (activeResolution !== resolution) return
        val cancelled = Build.VERSION.SDK_INT >= 34 && try {
            nsdManager.stopServiceResolution(resolution)
            true
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        if (!cancelled) abandonedResolutions += resolution
        finishResolution(resolution, null)
    }

    @Synchronized
    private fun failDiscovery(request: NativeDiscovery, message: String, permissionDenied: Boolean = false) {
        if (discovery !== request) return
        stop()
        if (permissionDenied) request.listener.onPermissionDenied() else request.listener.onDiscoveryFailed(message)
    }
}

internal fun NsdServiceInfo.toNaviampConnectResolvedService(): NaviampConnectResolvedService? {
    val resolvedAddresses = if (Build.VERSION.SDK_INT >= 34) {
        hostAddresses.mapNotNull { it.hostAddress }
    } else {
        @Suppress("DEPRECATION")
        listOfNotNull(host?.hostAddress)
    }.distinct()
    if (resolvedAddresses.isEmpty()) return null
    val decodedAttributes = attributes.mapValues { (_, value) -> value.toString(Charsets.UTF_8) }
    return runCatching {
        NaviampConnectResolvedService(
            serviceName = serviceName,
            addresses = resolvedAddresses,
            port = port,
            textAttributes = decodedAttributes,
        )
    }.getOrNull()
}

// A legacy resolve with no callback in this time is abandoned so later services can resolve.
private const val ResolveTimeoutMillis = 10_000L

// While Android still holds an earlier resolve, the next one is retried after this delay.
private const val ResolverBusyRetryMillis = 2_000L

// NsdManager.FAILURE_PERMISSION_DENIED (API 37 / T Extensions 22). Keep the native value
// while compiling against SDK 36; this is an OS error translation, not permission policy.
private const val AndroidNsdPermissionDenied = 7
