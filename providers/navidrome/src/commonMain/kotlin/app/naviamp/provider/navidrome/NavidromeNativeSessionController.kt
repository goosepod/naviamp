package app.naviamp.provider.navidrome

import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.cache.ProviderMediaSourceRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Provider-common owner for Navidrome's rotating native JWT.
 *
 * Core decides when to renew. A host supplies only its active-provider slot, protected repository,
 * and any platform TLS initialization required before the password exchange.
 */
class NavidromeNativeSessionController(
    private val currentProvider: () -> NavidromeProvider?,
    private val currentSourceId: () -> String? = { null },
    private val savedConnection: () -> NavidromeConnection?,
    private val replaceProvider: (NavidromeProvider) -> Unit,
    private val repository: ProviderMediaSourceRepository?,
    private val prepareConnection: (NavidromeConnection) -> Unit = {},
    private val authenticate: suspend (NavidromeConnection, String) -> NavidromeConnection = { connection, password ->
        connection.withNativeTokenFromPassword(password, required = true)
    },
    private val createProvider: (NavidromeConnection) -> NavidromeProvider = { NavidromeProvider(it) },
) {
    private var connectsRunning = 0
    private var isSaveHeld = false

    /**
     * Runs [connect], which saves a connection itself. The session that is open meanwhile must not be saved over that one,
     * so its save waits, and is done only when that session stays.
     */
    suspend fun <T> holdingSaves(connect: suspend () -> T): T {
        connectsRunning++
        return try {
            connect().also { endConnect() }
        } catch (failure: Throwable) {
            val held = currentProvider().takeIf { endConnect() }
            try {
                held?.let { persist(it) }
            } catch (unsaved: Exception) {
                failure.addSuppressed(unsaved)
            }
            throw failure
        }
    }

    /** Whether a save has waited for the last connect that was running. */
    private fun endConnect(): Boolean {
        if (--connectsRunning > 0) return false
        return isSaveHeld.also { isSaveHeld = false }
    }

    suspend fun provider(password: String?): NavidromeProvider? {
        val active = currentProvider() ?: return null
        val suppliedPassword = password?.takeIf { it.isNotBlank() } ?: return active
        val saved = savedConnection() ?: return active
        val sourceId = currentSourceId()
        prepareConnection(saved)
        val refreshedConnection = authenticate(saved, suppliedPassword)
        val refreshedProvider = createProvider(refreshedConnection)
        // Native authentication alone does not negotiate OpenSubsonic capabilities. Publish only
        // a fully initialized provider, just as for the initial connection.
        refreshedProvider.validateConnection()
        currentCoroutineContext().ensureActive()
        if (currentProvider() !== active || currentSourceId() != sourceId) return null
        return refreshedProvider.also {
            replaceProvider(refreshedProvider)
            persist(refreshedProvider)
        }
    }

    suspend fun refresh(): Boolean {
        val active = currentProvider() ?: return false
        return try {
            active.refreshNativeSession().also { refreshed -> if (refreshed) persist(active) }
        } catch (error: Throwable) {
            // A rejected native JWT is cleared by the provider. Persist that state so background
            // refresh does not retry the same invalid credential after every app restart.
            persist(active)
            throw error
        }
    }

    suspend fun persist() {
        currentProvider()?.let { persist(it) }
    }

    private suspend fun persist(active: NavidromeProvider) {
        if (!isSaved(active)) return
        if (connectsRunning > 0) {
            isSaveHeld = true
            return
        }
        try {
            // The server has already replaced or rejected the saved token, also when the caller is cancelled.
            withContext(NonCancellable) {
                repository?.saveProviderMediaSource(
                    connection = active.connectionWithCurrentNativeToken().toProviderMediaSourceConnection(),
                    cacheNamespace = active.cacheNamespace,
                    providerId = active.id.value,
                    preferredSourceId = currentSourceId(),
                )
            }
        } catch (failure: Exception) {
            // Deleted while the save waited.
            if (isSaved(active)) throw failure
        }
    }

    /** A server switched or deleted meanwhile must not be saved again, least of all as the current one. */
    private fun isSaved(active: NavidromeProvider): Boolean =
        currentProvider() === active && (currentSourceId() == null || savedConnection() != null)
}

fun NavidromeConnection.toProviderMediaSourceConnection(): ProviderMediaSourceConnection =
    ProviderMediaSourceConnection(
        displayName = resolvedDisplayName(),
        baseUrl = baseUrl,
        username = username,
        token = token,
        salt = salt,
        authenticationMode = authenticationMode,
        nativeToken = nativeToken,
        tlsSettings = tlsSettings,
        secondaryUrls = secondaryUrls,
        customHeaders = customHeaders,
        selectedMusicFolderIds = selectedMusicFolderIds,
    )
