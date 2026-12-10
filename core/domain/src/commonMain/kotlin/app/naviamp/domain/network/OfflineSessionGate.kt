package app.naviamp.domain.network

/**
 * Whether the session is offline, for work that must not reach the server then: artwork fetches and
 * now-playing details. Core sets it from the connection state and Offline Mode. Artwork caches are
 * built by the host before Core exists, so the gate is shared by the process rather than passed in.
 */
object OfflineSessionGate {
    @kotlin.concurrent.Volatile
    var offline: Boolean = false
}
