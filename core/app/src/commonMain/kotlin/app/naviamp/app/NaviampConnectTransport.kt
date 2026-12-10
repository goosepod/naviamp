package app.naviamp.app

/**
 * A single ordered Naviamp Connect byte stream.
 *
 * Core owns connection lifecycle and interpretation of every frame. Implementations only provide
 * the platform socket effect and preserve message boundaries.
 */
interface NaviampConnectTransportConnection {
    val remoteAddress: String

    suspend fun send(frame: ByteArray)

    /** Returns null only when the peer has closed the connection cleanly. */
    suspend fun receive(): ByteArray?

    fun close()
}

/**
 * A bound listener. Passing port zero to the factory requests an ephemeral port; a target first
 * asks for the fixed default port and falls back to zero when that port cannot be bound.
 */
interface NaviampConnectTransportListener {
    val port: Int

    /** This device's reachable addresses for a QR link (#715); empty when unknown. */
    fun localAddresses(): List<String> = emptyList()

    suspend fun accept(): NaviampConnectTransportConnection

    fun close()
}

interface NaviampConnectTransportFactory {
    suspend fun connect(host: String, port: Int): NaviampConnectTransportConnection

    fun listen(port: Int = 0): NaviampConnectTransportListener
}

/**
 * Replaces selected unroutable discovery hosts before invoking the real transport.
 *
 * This is intended for development environments such as an Android TV AVD whose DNS-SD record
 * contains an emulator-private NAT address. Core retains the routing rule while the host supplies
 * the reachable development endpoint.
 */
class NaviampConnectEndpointOverrideTransportFactory(
    private val delegate: NaviampConnectTransportFactory,
    private val overriddenHosts: Set<String>,
    private val overriddenHostPrefixes: Set<String> = emptySet(),
    private val replacementHost: String,
    private val replacementPort: Int? = null,
) : NaviampConnectTransportFactory {
    init {
        require(overriddenHosts.isNotEmpty() || overriddenHostPrefixes.isNotEmpty()) {
            "At least one overridden host or host prefix is required."
        }
        require(overriddenHosts.none(String::isBlank)) { "Overridden hosts must not be blank." }
        require(overriddenHostPrefixes.none(String::isBlank)) { "Overridden host prefixes must not be blank." }
        require(replacementHost.isNotBlank()) { "The replacement host must not be blank." }
        require(replacementPort == null || replacementPort in 1..65_535) {
            "The replacement port must be a valid TCP port."
        }
    }

    override suspend fun connect(host: String, port: Int): NaviampConnectTransportConnection {
        val shouldOverride = host in overriddenHosts || overriddenHostPrefixes.any { prefix ->
            host.substringBefore('%').startsWith(prefix, ignoreCase = true)
        }
        return delegate.connect(
            host = if (shouldOverride) replacementHost else host,
            port = if (shouldOverride) replacementPort ?: port else port,
        )
    }

    override fun listen(port: Int): NaviampConnectTransportListener = delegate.listen(port)
}

enum class NaviampConnectTransportFailure {
    InvalidAddress,
    InvalidFrame,
    ConnectionFailed,
    Closed,
}

class NaviampConnectTransportException(
    val failure: NaviampConnectTransportFailure,
    cause: Throwable? = null,
) : IllegalStateException("Naviamp Connect transport failed: $failure", cause)
