package app.naviamp.android

import android.net.ConnectivityManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.naviamp.app.NaviampConnectDiscoveryListener
import app.naviamp.app.NaviampConnectDiscoveryStartResult
import app.naviamp.app.NaviampConnectAdvertisingEffect
import app.naviamp.app.NaviampConnectAdvertisingListener
import app.naviamp.app.NaviampConnectAdvertisingStartResult
import app.naviamp.app.NaviampConnectNetworkEffects
import app.naviamp.app.NaviampConnectRegistrationService
import app.naviamp.app.NaviampConnectResolvedService
import app.naviamp.domain.connect.NaviampConnectAdvertisement
import app.naviamp.domain.connect.NaviampConnectCapability
import app.naviamp.domain.connect.NaviampConnectDiscoveryMetadata
import app.naviamp.domain.connect.NaviampConnectProtocolRange
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.fail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidNaviampConnectDiscoveryInstrumentedTest {
    @Test
    fun nativeRegistrationPreservesSharedServiceDefinition() {
        val service = registrationService()

        val serviceInfo = service.toAndroidNsdServiceInfo()

        assertEquals(service.serviceName, serviceInfo.serviceName)
        assertEquals("_naviamp-connect._tcp", serviceInfo.serviceType)
        assertEquals(service.port, serviceInfo.port)
        assertEquals(
            service.textAttributes,
            serviceInfo.attributes.mapValues { (_, value) -> value.toString(Charsets.UTF_8) },
        )
    }

    @Test
    fun nativeDnsSdRegistrationCanStartAndStop() {
        val registration = RegistrationOutcome()
        val effect: NaviampConnectAdvertisingEffect = AndroidNaviampConnectAdvertisingEffect(
            ApplicationProvider.getApplicationContext(),
        )

        val result = effect.start(
            registrationService("Naviamp Registration Test"), registration,
        )

        try {
            assertEquals(NaviampConnectAdvertisingStartResult.Started, result)
            registration.awaitSuccess("initial registration")
        } finally {
            effect.stop()
        }
        // Core waits for this report before it registers a replacement.
        registration.awaitEnd("initial registration")
    }

    @Test
    fun registrationCanRestartRightAfterAStop() {
        val effect = CoreAdvertising(ApplicationProvider.getApplicationContext())
        try {
            repeat(3) { index ->
                val registration = RegistrationOutcome()
                assertEquals(
                    NaviampConnectAdvertisingStartResult.Started,
                    effect.start(registrationService("Naviamp Restart Test"), registration),
                    "restart cycle ${index + 1} did not start: ${registration.diagnostics()}",
                )
                registration.awaitSuccess("restart cycle ${index + 1}")
                // Start the next cycle immediately, as Core does when the advertised details change.
                effect.stop()
            }
            val finalRegistration = RegistrationOutcome()
            assertEquals(NaviampConnectAdvertisingStartResult.Started,
                effect.start(registrationService("Naviamp Restart Test"), finalRegistration))
            finalRegistration.awaitSuccess("final restart")
        } finally { effect.close() }
    }

    @Test
    fun nativeDnsSdDiscoveryCanStartAndStop() {
        val effect = AndroidNaviampConnectDiscoveryEffect(ApplicationProvider.getApplicationContext())

        val result = effect.start(
            object : NaviampConnectDiscoveryListener {
                override fun onServiceResolved(service: NaviampConnectResolvedService) = Unit
                override fun onServiceLost(serviceName: String) = Unit
                override fun onDiscoveryFailed(message: String) = Unit
            },
        )
        effect.stop()

        assertEquals(NaviampConnectDiscoveryStartResult.Started, result)
    }

    @Test
    fun refreshResolvesAServiceWhoseTxtChanged() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val advertising = CoreAdvertising(context)
        val discovery = AndroidNaviampConnectDiscoveryEffect(context)
        val serviceName = "Naviamp Refresh Test"
        val resolved = java.util.concurrent.LinkedBlockingQueue<NaviampConnectResolvedService>()
        // Every browse event, so a failure says what Android reported instead of only what was missing.
        val events = java.util.concurrent.ConcurrentLinkedQueue<String>()
        fun awaitCodeFlag(registeredName: String, expected: String, stage: String) {
            val deadline = SystemClock.elapsedRealtime() + 30_000
            var nextRefresh = SystemClock.elapsedRealtime() + 5_000
            while (SystemClock.elapsedRealtime() < deadline) {
                // Core refreshes discovery periodically; do the same so one slow resolve is retried.
                if (SystemClock.elapsedRealtime() >= nextRefresh) {
                    discovery.refresh()
                    nextRefresh = SystemClock.elapsedRealtime() + 5_000
                }
                val service = resolved.poll(1, TimeUnit.SECONDS) ?: continue
                if (service.serviceName == registeredName && service.textAttributes["code"] == expected) return
            }
            fail("$stage did not resolve $registeredName with code=$expected; sdk=${Build.VERSION.SDK_INT}, events=$events")
        }
        try {
            val shown = RegistrationOutcome()
            assertEquals(NaviampConnectAdvertisingStartResult.Started,
                advertising.start(registrationService(serviceName, pairable = false), shown))
            val shownName = shown.awaitSuccess("initial registration")
            assertEquals(NaviampConnectDiscoveryStartResult.Started, discovery.start(object : NaviampConnectDiscoveryListener {
                override fun onServiceResolved(service: NaviampConnectResolvedService) {
                    events += "resolved ${service.serviceName} code=${service.textAttributes["code"]}"
                    resolved += service
                }
                override fun onServiceLost(serviceName: String) { events += "lost $serviceName" }
                override fun onDiscoveryFailed(message: String) { events += "failed $message" }
            }))
            awaitCodeFlag(shownName, "0", "initial resolution")

            // The same service now shows a code: only its TXT record changes. Android may register
            // it under a new name while the previous registration is still leaving the network.
            advertising.stop()
            val changed = RegistrationOutcome()
            assertEquals(NaviampConnectAdvertisingStartResult.Started,
                advertising.start(registrationService(serviceName, pairable = true), changed))
            val changedName = changed.awaitSuccess("changed registration")
            events += "registered $changedName"
            resolved.clear()
            discovery.refresh()
            awaitCodeFlag(changedName, "1", "refresh")
        } finally {
            discovery.stop()
            advertising.close()
        }
    }

    @Test
    fun refreshResolvesAFoundServiceAgainWithoutAnotherFoundReport() {
        val held = java.util.concurrent.LinkedBlockingQueue<Pair<NsdServiceInfo, android.net.nsd.NsdManager.ResolveListener>>()
        val discovery = heldResolverDiscovery(held)
        val resolved = java.util.concurrent.LinkedBlockingQueue<NaviampConnectResolvedService>()
        val serviceName = "$LateTestServicePrefix Refresh"
        fun answer(code: String): NaviampConnectResolvedService {
            val (service, listener) = assertNotNull(held.poll(5, TimeUnit.SECONDS), "No resolve was requested for code=$code")
            listener.onServiceResolved(resolvedTestService(service, "192.0.2.40").apply { setAttribute("code", code) })
            return assertNotNull(resolved.poll(5, TimeUnit.SECONDS), "code=$code was not published")
        }
        try {
            startCollecting(discovery, resolved)
            // NsdManager reports the service once; a TXT change produces no second found report.
            discovery.deliverServiceFound(lateTestService(serviceName))
            assertEquals("0", answer("0").textAttributes["code"])

            discovery.refresh()
            val refreshed = answer("1")
            assertEquals(serviceName, refreshed.serviceName)
            assertEquals("1", refreshed.textAttributes["code"])
            assertNull(held.poll(500, TimeUnit.MILLISECONDS), "One refresh resolved the service more than once")
        } finally {
            discovery.stop()
        }
    }

    @Test
    fun aBusyNativeResolverKeepsTheServiceQueuedAndRetriesIt() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        // Android still holds an abandoned resolve: the first attempt is refused as already active.
        // Real devices the browse finds on the network fail at once and are not counted.
        val discovery = AndroidNaviampConnectDiscoveryEffect(context, resolveTimeoutMillis = 10_000, busyRetryMillis = 200,
            nativeResolver = { service, listener ->
                if (service.serviceName != "Naviamp Busy Test") {
                    listener.onResolveFailed(service, android.net.nsd.NsdManager.FAILURE_INTERNAL_ERROR)
                } else if (attempts.incrementAndGet() == 1) {
                    listener.onResolveFailed(service, android.net.nsd.NsdManager.FAILURE_ALREADY_ACTIVE)
                } else {
                    listener.onServiceResolved(NsdServiceInfo().apply {
                        serviceName = service.serviceName
                        serviceType = service.serviceType
                        port = 42_430
                        if (Build.VERSION.SDK_INT >= 34) {
                            hostAddresses = listOf(InetAddress.getByName("192.0.2.20"))
                        } else {
                            @Suppress("DEPRECATION")
                            host = InetAddress.getByName("192.0.2.20")
                        }
                    })
                }
            })
        val resolved = java.util.concurrent.LinkedBlockingQueue<NaviampConnectResolvedService>()
        try {
            assertEquals(NaviampConnectDiscoveryStartResult.Started, discovery.start(object : NaviampConnectDiscoveryListener {
                override fun onServiceResolved(service: NaviampConnectResolvedService) { resolved += service }
                override fun onServiceLost(serviceName: String) = Unit
                override fun onDiscoveryFailed(message: String) = Unit
            }))
            discovery.deliverServiceFound(NsdServiceInfo().apply {
                serviceName = "Naviamp Busy Test"
                serviceType = "_naviamp-connect._tcp."
            })
            val deadline = SystemClock.elapsedRealtime() + 10_000
            while (SystemClock.elapsedRealtime() < deadline) {
                val service = resolved.poll(1, TimeUnit.SECONDS) ?: continue
                if (service.serviceName == "Naviamp Busy Test") {
                    assertEquals(2, attempts.get(), "Retried once after the busy slot")
                    return
                }
            }
            fail("A service refused by a busy native resolver was dropped (attempts=${attempts.get()})")
        } finally {
            discovery.stop()
        }
    }

    @Test
    fun aLateResolveOfALostServiceIsNotPublished() {
        val held = java.util.concurrent.LinkedBlockingQueue<Pair<NsdServiceInfo, android.net.nsd.NsdManager.ResolveListener>>()
        val discovery = heldResolverDiscovery(held)
        val resolved = java.util.concurrent.LinkedBlockingQueue<NaviampConnectResolvedService>()
        try {
            startCollecting(discovery, resolved)
            // The resolve times out with no callback, and the device leaves the network.
            discovery.deliverServiceFound(lateTestService("$LateTestServicePrefix Lost"))
            val (lost, lostListener) = assertNotNull(held.poll(5, TimeUnit.SECONDS))
            SystemClock.sleep(LateTestTimeoutMillis * 3)
            discovery.deliverServiceLost(lateTestService("$LateTestServicePrefix Lost"))
            // Android finally answers the abandoned resolve.
            lostListener.onServiceResolved(resolvedTestService(lost, "192.0.2.30"))
            // The native slot is free again: a later service still resolves.
            discovery.deliverServiceFound(lateTestService("$LateTestServicePrefix Later"))
            val (later, laterListener) = assertNotNull(held.poll(5, TimeUnit.SECONDS))
            laterListener.onServiceResolved(resolvedTestService(later, "192.0.2.31"))
            val first = assertNotNull(resolved.poll(5, TimeUnit.SECONDS))
            assertEquals("$LateTestServicePrefix Later", first.serviceName, "The lost service came back")
            assertNull(resolved.poll(500, TimeUnit.MILLISECONDS))
        } finally {
            discovery.stop()
        }
    }

    @Test
    fun aLateResolveFromAnEarlierDiscoveryOfTheSameNameIsNotPublished() {
        val held = java.util.concurrent.LinkedBlockingQueue<Pair<NsdServiceInfo, android.net.nsd.NsdManager.ResolveListener>>()
        val discovery = heldResolverDiscovery(held)
        val resolved = java.util.concurrent.LinkedBlockingQueue<NaviampConnectResolvedService>()
        try {
            startCollecting(discovery, resolved)
            discovery.deliverServiceFound(lateTestService("$LateTestServicePrefix Returning"))
            val (old, oldListener) = assertNotNull(held.poll(5, TimeUnit.SECONDS))
            SystemClock.sleep(LateTestTimeoutMillis * 3)
            // Lost, then found again under the same name at a new address.
            discovery.deliverServiceLost(lateTestService("$LateTestServicePrefix Returning"))
            discovery.deliverServiceFound(lateTestService("$LateTestServicePrefix Returning"))
            val (current, currentListener) = assertNotNull(held.poll(5, TimeUnit.SECONDS))
            currentListener.onServiceResolved(resolvedTestService(current, "192.0.2.41"))
            // The resolve from the earlier discovery answers late with the old address.
            oldListener.onServiceResolved(resolvedTestService(old, "192.0.2.40"))
            val first = assertNotNull(resolved.poll(5, TimeUnit.SECONDS))
            assertEquals(listOf("192.0.2.41"), first.addresses)
            assertNull(resolved.poll(500, TimeUnit.MILLISECONDS), "The earlier discovery's answer was published")
        } finally {
            discovery.stop()
        }
    }

    /**
     * A discovery whose native resolves of this test's services never answer on their own; the test
     * answers each one. Real devices the browse finds on the network fail at once, so they cannot
     * take the test's place in the queue.
     */
    private fun heldResolverDiscovery(
        held: java.util.concurrent.BlockingQueue<Pair<NsdServiceInfo, android.net.nsd.NsdManager.ResolveListener>>,
    ) = AndroidNaviampConnectDiscoveryEffect(
        ApplicationProvider.getApplicationContext(),
        resolveTimeoutMillis = LateTestTimeoutMillis,
        nativeResolver = { service, listener ->
            if (service.serviceName.startsWith(LateTestServicePrefix)) {
                held += service to listener
            } else {
                listener.onResolveFailed(service, android.net.nsd.NsdManager.FAILURE_INTERNAL_ERROR)
            }
        },
    )

    private fun startCollecting(
        discovery: AndroidNaviampConnectDiscoveryEffect,
        resolved: java.util.concurrent.BlockingQueue<NaviampConnectResolvedService>,
    ) {
        assertEquals(NaviampConnectDiscoveryStartResult.Started, discovery.start(object : NaviampConnectDiscoveryListener {
            override fun onServiceResolved(service: NaviampConnectResolvedService) { resolved += service }
            override fun onServiceLost(serviceName: String) = Unit
            override fun onDiscoveryFailed(message: String) = Unit
        }))
    }

    private fun lateTestService(name: String) = NsdServiceInfo().apply {
        serviceName = name
        serviceType = "_naviamp-connect._tcp."
    }

    private fun resolvedTestService(service: NsdServiceInfo, address: String) = NsdServiceInfo().apply {
        serviceName = service.serviceName
        serviceType = service.serviceType
        port = 42_430
        if (Build.VERSION.SDK_INT >= 34) {
            hostAddresses = listOf(InetAddress.getByName(address))
        } else {
            @Suppress("DEPRECATION")
            host = InetAddress.getByName(address)
        }
    }

    @Test
    fun aVanishedServiceDoesNotBlockLaterResolutions() {
        // Only API 34+ can cancel a pending resolve. Before that Android holds it until it ends, so
        // later services wait in the queue (covered by the busy-resolver test above); a real vanished
        // resolve here would also hold the slot for every later test in this process.
        org.junit.Assume.assumeTrue(Build.VERSION.SDK_INT >= 34)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val advertising = AndroidNaviampConnectAdvertisingEffect(context)
        val discovery = AndroidNaviampConnectDiscoveryEffect(context, resolveTimeoutMillis = 2_000)
        val serviceName = "Naviamp Unblocked Test"
        val resolved = java.util.concurrent.LinkedBlockingQueue<NaviampConnectResolvedService>()
        try {
            assertEquals(NaviampConnectDiscoveryStartResult.Started, discovery.start(object : NaviampConnectDiscoveryListener {
                override fun onServiceResolved(service: NaviampConnectResolvedService) { resolved += service }
                override fun onServiceLost(serviceName: String) = Unit
                override fun onDiscoveryFailed(message: String) = Unit
            }))
            // A cached service that is no longer on the network resolves first; its legacy
            // resolve may never call back.
            discovery.deliverServiceFound(NsdServiceInfo().apply {
                this.serviceName = "Naviamp Vanished Test"
                serviceType = "_naviamp-connect._tcp."
            })
            val shown = RegistrationOutcome()
            assertEquals(NaviampConnectAdvertisingStartResult.Started,
                advertising.start(registrationService(serviceName), shown))
            shown.awaitSuccess("registration")

            val deadline = SystemClock.elapsedRealtime() + 30_000
            while (SystemClock.elapsedRealtime() < deadline) {
                val service = resolved.poll(1, TimeUnit.SECONDS) ?: continue
                if (service.serviceName == serviceName) return
            }
            fail("$serviceName was not resolved after a vanished service")
        } finally {
            discovery.stop()
            advertising.stop()
        }
    }

    @Test
    fun nativeServiceInfoIsTranslatedWithoutInterpretingConnectMetadata() {
        val advertisement = NaviampConnectAdvertisement(
            instanceId = "target-instance",
            displayName = "Living Room",
            protocolRange = NaviampConnectProtocolRange(),
            capabilities = setOf(NaviampConnectCapability.TransportControls),
            port = 42_424,
            identityFingerprint = "target-fingerprint",
            expiresAtEpochMillis = Long.MAX_VALUE,
        )
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "Naviamp Living Room"
            serviceType = "_naviamp-connect._tcp"
            port = 42_424
            if (Build.VERSION.SDK_INT >= 34) {
                hostAddresses = listOf(InetAddress.getByName("192.0.2.10"))
            } else {
                @Suppress("DEPRECATION")
                host = InetAddress.getByName("192.0.2.10")
            }
            NaviampConnectDiscoveryMetadata.encode(advertisement).forEach(::setAttribute)
        }

        val translated = assertNotNull(serviceInfo.toNaviampConnectResolvedService())

        assertEquals("Naviamp Living Room", translated.serviceName)
        assertEquals(listOf("192.0.2.10"), translated.addresses)
        assertEquals(42_424, translated.port)
        assertEquals(NaviampConnectDiscoveryMetadata.encode(advertisement), translated.textAttributes)
    }

    /**
     * Advertises through Core's own policy, as the app does: a replacement waits for the previous
     * registration to end, and one that Android refuses or never answers is repeated.
     */
    private class CoreAdvertising(context: android.content.Context) {
        private val owner = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private val effects = NaviampConnectNetworkEffects(owner, null, AndroidNaviampConnectAdvertisingEffect(context))
        private val advertising = checkNotNull(effects.advertising)

        fun start(service: NaviampConnectRegistrationService, listener: NaviampConnectAdvertisingListener) =
            runBlocking(Dispatchers.Main) { advertising.start(service, listener) }

        fun stop() = runBlocking(Dispatchers.Main) { advertising.stop() }

        fun close() = runBlocking {
            effects.close()
            effects.awaitClosed()
            owner.cancel()
        }
    }

    private class RegistrationOutcome : NaviampConnectAdvertisingListener {
        private val completed = CountDownLatch(1)
        private val ended = CountDownLatch(1)
        private val startedAt = SystemClock.elapsedRealtime()
        @Volatile private var serviceName: String? = null
        @Volatile private var failure: String? = null

        override fun onServiceRegistered(registeredServiceName: String) {
            serviceName = registeredServiceName
            completed.countDown()
        }

        override fun onRegistrationFailed(message: String) {
            failure = message
            completed.countDown()
        }

        override fun onRegistrationEnded() = ended.countDown()

        fun awaitEnd(stage: String) {
            if (!ended.await(30, TimeUnit.SECONDS)) fail("$stage did not report its end after a stop: ${diagnostics()}")
        }

        /** Waits for the registration and returns the name Android registered, which may be renamed. */
        fun awaitSuccess(stage: String): String {
            if (!completed.await(30, TimeUnit.SECONDS)) {
                fail("$stage timed out waiting for Android DNS-SD registration: ${diagnostics()}")
            }
            failure?.let { fail("$stage failed: ${diagnostics()}") }
            return serviceName ?: fail("$stage returned no registered service name: ${diagnostics()}")
        }

        @Suppress("DEPRECATION")
        fun diagnostics(): String {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val networks = runCatching {
                val connectivity = context.getSystemService(ConnectivityManager::class.java)
                connectivity.allNetworks.joinToString { network ->
                    "$network:${connectivity.getNetworkCapabilities(network)}"
                }
            }.getOrElse { error -> "unavailable (${error.javaClass.simpleName}: ${error.message})" }
            return "sdk=${Build.VERSION.SDK_INT}, elapsedMs=${SystemClock.elapsedRealtime() - startedAt}, " +
                "registered=$serviceName, failure=$failure, networks=[$networks]"
        }
    }

    private fun registrationService(
        serviceName: String = "Naviamp Instrumented TV",
        pairable: Boolean = false,
    ): NaviampConnectRegistrationService {
        val advertisement = NaviampConnectAdvertisement(
            instanceId = "instrumented-target",
            displayName = "Instrumented TV",
            protocolRange = NaviampConnectProtocolRange(),
            capabilities = setOf(NaviampConnectCapability.TransportControls),
            port = 42_424,
            identityFingerprint = "instrumented-fingerprint",
            expiresAtEpochMillis = Long.MAX_VALUE,
            pairable = pairable,
        )
        return NaviampConnectRegistrationService(
            serviceName = serviceName,
            port = advertisement.port,
            textAttributes = NaviampConnectDiscoveryMetadata.encode(advertisement),
        )
    }
}

// Short enough that a held resolve is abandoned quickly in the late-answer tests.
private const val LateTestTimeoutMillis = 200L
private const val LateTestServicePrefix = "Naviamp Late Answer Test"
