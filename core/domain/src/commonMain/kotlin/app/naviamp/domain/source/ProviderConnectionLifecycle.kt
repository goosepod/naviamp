package app.naviamp.domain.source

import app.naviamp.domain.cache.CacheMaintenanceRepository
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.cache.ProviderMediaSourceRepository
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider

/** Internal status identity rendered through shared UI string resources. */
const val ConnectionPasswordRequiredStatus = "connection_password_required"

data class ProviderConnectionSession<Connection, Provider : MediaProvider>(
    val connection: Connection,
    val provider: Provider,
    val sourceId: String,
    val validation: ConnectionValidation,
    val smartPlaylistAuthWarning: String? = null,
)

data class ProviderConnectionLifecycleRequest<InputConnection, Connection, PreparedConnection, Provider : MediaProvider>(
    val connection: InputConnection,
    val prepareConnection: suspend (InputConnection) -> PreparedConnection,
    val preparedConnection: (PreparedConnection) -> Connection,
    val provider: (Connection) -> Provider,
    val mediaSourceConnection: (Connection) -> ProviderMediaSourceConnection,
    val sourcePassword: (InputConnection) -> String? = { null },
    val applyTlsDefaults: (Connection) -> Unit = {},
    val smartPlaylistAuthWarning: (PreparedConnection) -> String? = { null },
    val preferredSourceId: String? = null,
    val clearProviderData: Boolean = false,
    val pruneUnusedSourceScopesBeforeEpochMillis: Long? = null,
)

suspend fun <InputConnection, Connection, PreparedConnection, Provider : MediaProvider> openProviderConnectionSession(
    request: ProviderConnectionLifecycleRequest<InputConnection, Connection, PreparedConnection, Provider>,
    cacheMaintenanceRepository: CacheMaintenanceRepository<*>? = null,
    providerMediaSourceRepository: ProviderMediaSourceRepository,
): ProviderConnectionSession<Connection, Provider> {
    val prepared = request.prepareConnection(request.connection)
    val connection = request.preparedConnection(prepared)
    request.applyTlsDefaults(connection)
    val provider = request.provider(connection)
    val validation = provider.validateConnection()
    if (request.clearProviderData) {
        cacheMaintenanceRepository?.clearProviderData()
    }
    val source = providerMediaSourceRepository.upsertProviderMediaSource(
        connection = request.mediaSourceConnection(connection).copy(
            password = request.sourcePassword(request.connection)?.takeIf(String::isNotBlank),
        ),
        cacheNamespace = provider.cacheNamespace,
        providerId = provider.id.value,
        preferredSourceId = request.preferredSourceId,
    )
    request.pruneUnusedSourceScopesBeforeEpochMillis?.let { cutoff ->
        cacheMaintenanceRepository?.pruneUnusedSourceScopes(
            activeSourceIds = setOf(source.id),
            lastConnectedBeforeEpochMillis = cutoff,
        )
    }
    return ProviderConnectionSession(
        connection = connection,
        provider = provider,
        sourceId = source.id,
        validation = validation,
        smartPlaylistAuthWarning = request.smartPlaylistAuthWarning(prepared),
    )
}

fun connectionFailure(error: Throwable): ConnectionFailure {
    val message = error.message?.trim().orEmpty()
    if (message.isEmpty()) return ConnectionFailure.Unknown

    val normalized = message.lowercase()
    if (
        "tls" in normalized ||
        "ssl" in normalized ||
        "certificate" in normalized ||
        "nsurlerrordomain code=-1200" in normalized
    ) {
        return ConnectionFailure.CertificateVerification
    }
    if ("timed out" in normalized || "timeout" in normalized) {
        return ConnectionFailure.Timeout
    }
    if (
        "unknown host" in normalized ||
        "unknownhost" in normalized ||
        "unable to resolve" in normalized ||
        "could not resolve" in normalized
    ) {
        return ConnectionFailure.UnresolvedHost
    }

    // Native networking failures can include full URLs, credentials, certificates, and internal
    // object descriptions. Only pass through a short, plain provider-authored message.
    val containsSensitiveStructure = listOf(
        "://",
        "userinfo=",
        "nsunderlyingerror",
        "nsurlerror",
        "peertrust",
        "<sectrustref",
        "\n",
        "\r",
    ).any { marker -> message.contains(marker, ignoreCase = true) }
    return if (message.length <= 240 && !containsSensitiveStructure) {
        ConnectionFailure.ProviderMessage(message)
    } else {
        ConnectionFailure.Unknown
    }
}

private val HttpStatusPattern = Regex("""\bhttp\s*(?:status\s*)?(\d{3})\b""")

/** Request timeout, too early, rate limiting and server errors: the account itself was not rejected. */
private val TransientHttpStatuses = setOf(408, 425, 429) + (500..599)

/** Network reachability failures may restore the saved source in local-only mode. */
fun connectionFailureAllowsOfflineRestoration(error: Throwable): Boolean {
    val description = generateSequence(error) { it.cause }
        .joinToString(" ") { cause ->
            "${cause::class.simpleName.orEmpty()} ${cause.message.orEmpty()}"
        }
        .lowercase()
    // A temporary server status is an outage whatever the surrounding words: providers such as
    // Jellyfin report every login failure, including an HTTP 503, as "authentication failed".
    if (HttpStatusPattern.findAll(description).any { it.groupValues[1].toInt() in TransientHttpStatuses }) return true
    val requiresReconnect = listOf(
        "authentication",
        "authorization",
        "certificate",
        "credentials",
        "denied",
        "forbidden",
        "http 401",
        "http 403",
        "invalid session",
        "password",
        "permission",
        "session is no longer valid",
        "ssl",
        "tls",
        "unauthorized",
        "username",
    ).any(description::contains)
    return !requiresReconnect
}

/**
 * A provider failure that knows whether the server itself refused the sign-in. Message text cannot
 * tell: a wrong address or an outage can also be reported as a failed authentication.
 */
interface ProviderCredentialFailure {
    val credentialRejected: Boolean
}

/** What the provider says about its failure. Null for other failures, whose texts are not translated and say little to users. */
fun providerFailureMessage(error: Throwable): String? = error.message.takeIf { error is ProviderCredentialFailure }

/** Whether the server confirmed that it refused the username and password. */
fun connectionFailureRejectsCredential(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.any { (it as? ProviderCredentialFailure)?.credentialRejected == true }

/**
 * Whether WWW-Authenticate values ask for HTTP Basic sign-in. Music servers refuse a password without
 * one, so a 401 that carries it comes from a proxy in front and says nothing about the saved password.
 */
fun requestsHttpBasicSignIn(challenges: List<String>): Boolean =
    challenges.any { BasicChallenge.containsMatchIn(it.replace(QuotedChallengeValue, "")) }

private val QuotedChallengeValue = Regex(""""(?:\\.|[^"\\])*"""")
private val BasicChallenge = Regex("""(?:^|,)\s*basic(?=\s|,|$)""", RegexOption.IGNORE_CASE)

const val UnusedSourceScopeRetentionMillis: Long = 30L * 24L * 60L * 60L * 1_000L

fun unusedSourceScopeCleanupCutoff(nowEpochMillis: Long): Long =
    nowEpochMillis - UnusedSourceScopeRetentionMillis
