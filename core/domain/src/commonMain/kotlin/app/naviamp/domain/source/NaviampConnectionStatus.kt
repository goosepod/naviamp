package app.naviamp.domain.source

/** The connection status Core publishes; the shared UI words it in the selected language. */
sealed interface NaviampConnectionStatus {
    data object Connecting : NaviampConnectionStatus
    data class Connected(val name: String) : NaviampConnectionStatus
    data object Offline : NaviampConnectionStatus
    data object DatabaseReset : NaviampConnectionStatus
    data class Deleting(val name: String) : NaviampConnectionStatus
    data class Deleted(val name: String) : NaviampConnectionStatus
    data class DeleteFailed(val name: String) : NaviampConnectionStatus
    data object NoActiveConnection : NaviampConnectionStatus
    data class NotFound(val providerMessage: String? = null) : NaviampConnectionStatus
    data class Failed(val failure: ConnectionFailure) : NaviampConnectionStatus

    /** A shared status identity, such as a form validation error, worded from the string resource it names. */
    data class Key(val key: String) : NaviampConnectionStatus
}

/** Why a connection attempt failed. [ProviderMessage] is a short, plain message from the server or provider. */
sealed interface ConnectionFailure {
    data object CertificateVerification : ConnectionFailure
    data object Timeout : ConnectionFailure
    data object UnresolvedHost : ConnectionFailure
    data object Unknown : ConnectionFailure
    data class ProviderMessage(val text: String) : ConnectionFailure
}
