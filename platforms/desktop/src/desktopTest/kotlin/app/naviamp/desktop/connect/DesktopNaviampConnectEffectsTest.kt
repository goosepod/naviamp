package app.naviamp.desktop.connect

import app.naviamp.app.NaviampConnectAdvertisingListener
import app.naviamp.app.NaviampConnectAdvertisingStartResult
import app.naviamp.app.NaviampConnectDiscoveryListener
import app.naviamp.app.NaviampConnectDiscoveryStartResult
import app.naviamp.app.NaviampConnectRegistrationService
import app.naviamp.app.NaviampConnectResolvedService
import app.naviamp.desktop.security.DesktopCredentialProtector
import app.naviamp.presentation.NaviampCoreMutableSettingsValueStore
import app.naviamp.storage.StorageCredentialServiceException
import app.naviamp.storage.StorageCredentialServiceFailure
import java.lang.reflect.Proxy
import javax.crypto.spec.SecretKeySpec
import javax.jmdns.JmDNS
import javax.jmdns.JmmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopNaviampConnectEffectsTest {
    @Test
    fun registrationMapsTheSharedServiceWithoutAddingProductData() {
        val service = registrationService()

        val mapped = service.toDesktopJmDnsServiceInfo()

        assertEquals("_naviamp-connect._tcp.local.", mapped.type)
        assertEquals(service.serviceName, mapped.name)
        assertEquals(service.port, mapped.port)
        assertEquals("device", mapped.getPropertyString("id"))
        assertEquals("playback", mapped.getPropertyString("modes"))
    }

    @Test
    fun browsingAndAdvertisingShareOneNativeLifetime() {
        val calls = mutableListOf<String>()
        val jmDns = Proxy.newProxyInstance(
            JmmDNS::class.java.classLoader,
            arrayOf(JmmDNS::class.java),
        ) { _, method, _ ->
            calls += method.name
            null
        } as JmmDNS
        var closeCount = 0
        val network = DesktopNaviampConnectNetwork(
            createJmDns = { jmDns },
            closeJmDns = { closeCount += 1 },
        )
        val discovery = DesktopNaviampConnectDiscoveryEffect(network)
        val advertising = DesktopNaviampConnectAdvertisingEffect(network)
        var registeredName: String? = null

        assertEquals(
            NaviampConnectDiscoveryStartResult.Started,
            discovery.start(object : NaviampConnectDiscoveryListener {
                override fun onServiceResolved(service: NaviampConnectResolvedService) = Unit
                override fun onServiceLost(serviceName: String) = Unit
                override fun onDiscoveryFailed(message: String) = Unit
            }),
        )
        assertEquals(
            NaviampConnectAdvertisingStartResult.Started,
            advertising.start(
                registrationService(),
                object : NaviampConnectAdvertisingListener {
                    override fun onServiceRegistered(registeredServiceName: String) {
                        registeredName = registeredServiceName
                    }

                    override fun onRegistrationFailed(message: String) = Unit
                },
            ),
        )

        assertEquals("Naviamp Office", registeredName)
        assertTrue("addServiceListener" in calls)
        assertTrue("registerService" in calls)
        advertising.stop()
        assertTrue("unregisterService" in calls)
        assertEquals(0, closeCount)

        discovery.stop()
        assertTrue("removeServiceListener" in calls)
        assertEquals(1, closeCount)
        assertFalse(calls.isEmpty())
    }

    @Test
    fun refreshAsksJmDnsAgainForEveryServiceStillBrowsed() {
        val requested = mutableListOf<String>()
        var serviceListener: ServiceListener? = null
        val jmDns = Proxy.newProxyInstance(
            JmmDNS::class.java.classLoader,
            arrayOf(JmmDNS::class.java),
        ) { _, method, args ->
            when (method.name) {
                "addServiceListener" -> serviceListener = args[1] as ServiceListener
                "requestServiceInfo" -> requested += args[1] as String
            }
            null
        } as JmmDNS
        val discovery = DesktopNaviampConnectDiscoveryEffect(DesktopNaviampConnectNetwork(createJmDns = { jmDns }, closeJmDns = {}))
        discovery.refresh()
        discovery.start(object : NaviampConnectDiscoveryListener {
            override fun onServiceResolved(service: NaviampConnectResolvedService) = Unit
            override fun onServiceLost(serviceName: String) = Unit
            override fun onDiscoveryFailed(message: String) = Unit
        })
        val listener = checkNotNull(serviceListener)
        listener.serviceAdded(browsedEvent("Naviamp Office"))
        listener.serviceAdded(browsedEvent("Naviamp Kitchen"))
        listener.serviceRemoved(browsedEvent("Naviamp Kitchen"))
        requested.clear()

        discovery.refresh()

        assertEquals(listOf("Naviamp Office"), requested, "Only services still browsed are resolved again")
        discovery.stop()
        requested.clear()
        discovery.refresh()
        assertTrue(requested.isEmpty(), "A stopped browse refreshes nothing")
    }

    @Test
    fun unreachableKeyringKeepsTheStoredIdentity() {
        val values = object : NaviampCoreMutableSettingsValueStore {
            val entries = mutableMapOf<String, String>()
            override fun read(key: String) = entries[key]
            override fun write(key: String, value: String) { entries[key] = value }
            override fun remove(key: String) { entries.remove(key) }
        }
        val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        val identity = DesktopNaviampConnectStorageEffects(values, DesktopCredentialProtector { key }).loadOrCreate()
        val stored = values.entries.toMap()

        // The keyring fails for the first use only, so a regenerated identity could be saved.
        var uses = 0
        val recovering = DesktopNaviampConnectStorageEffects(values, DesktopCredentialProtector {
            if (uses++ == 0) throw StorageCredentialServiceException(StorageCredentialServiceFailure.Unavailable, "test")
            key
        })
        assertFailsWith<StorageCredentialServiceException> { recovering.loadOrCreate() }

        assertEquals(stored, values.entries.toMap())
        assertEquals(identity, recovering.loadOrCreate())
    }

    private fun browsedEvent(name: String): ServiceEvent = object : ServiceEvent(Any()) {
        override fun getDNS(): JmDNS? = null
        override fun getType() = "_naviamp-connect._tcp.local."
        override fun getName() = name
        override fun getInfo(): ServiceInfo? = null
        override fun clone(): ServiceEvent = this
    }

    private fun registrationService() = NaviampConnectRegistrationService(
        serviceName = "Naviamp Office",
        port = 42_425,
        textAttributes = mapOf(
            "id" to "device",
            "modes" to "playback",
        ),
    )
}
