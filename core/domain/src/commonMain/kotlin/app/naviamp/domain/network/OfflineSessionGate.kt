package app.naviamp.domain.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * Whether the session is offline, for work that must not reach the server then: artwork fetches and
 * now-playing details. Core sets it from the connection state and Offline Mode. Artwork caches are
 * built by the host before Core exists, so the gate is shared by the process rather than passed in.
 */
object OfflineSessionGate {
    private data class Session(val offline: Boolean = false, val reconnects: Long = 0)

    private val session = MutableStateFlow(Session())

    var offline: Boolean
        get() = session.value.offline
        set(value) = session.update { current ->
            Session(value, if (current.offline && !value) current.reconnects + 1 else current.reconnects)
        }

    /**
     * Runs [load] until it returns a value, trying again each time the session comes back online.
     * For content that stays on screen, which would otherwise keep a failure from being offline.
     */
    suspend fun <T : Any> loadAcrossReconnects(onMissing: suspend () -> Unit = {}, load: suspend () -> T?): T {
        while (true) {
            // Read first, so a reconnect while [load] is failing is not missed.
            val reconnects = session.value.reconnects
            load()?.let { return it }
            onMissing()
            session.first { it.reconnects != reconnects }
        }
    }
}
