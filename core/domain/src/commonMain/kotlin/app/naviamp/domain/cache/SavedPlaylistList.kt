package app.naviamp.domain.cache

import app.naviamp.domain.Playlist
import app.naviamp.domain.provider.MediaProvider
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The last playlist list a connection loaded, so the Playlists page and the playlist picker can
 * show it before the server answers. Kept per connection, in memory and, when a [cache] is given,
 * across restarts.
 */
class SavedPlaylistList(
    private val cache: ProviderResponseCacheRepository? = null,
    private val json: Json = ProviderResponseJson,
) {
    private val lists = mutableMapOf<String, List<Playlist>>()

    /** The saved list for [provider]'s connection, or null when it never loaded one. */
    fun saved(provider: MediaProvider): List<Playlist>? {
        lists[provider.cacheNamespace]?.let { return it }
        val payload = cache?.cachedProviderPayload(provider, ResourceType, ResourceId)?.payload ?: return null
        val playlists = try {
            json.decodeFromString<List<PlaylistDto>>(payload).map(PlaylistDto::toPlaylist)
        } catch (_: Exception) {
            return null
        }
        return playlists.also { lists[provider.cacheNamespace] = it }
    }

    /**
     * Replaces the saved list. A list holding a playlist of unresolved kind is not saved: that
     * state belongs to a lapsed session and must not outlive it.
     */
    fun store(provider: MediaProvider, playlists: List<Playlist>) {
        if (playlists.any(Playlist::kindUnresolved)) return
        lists[provider.cacheNamespace] = playlists
        cache?.storeProviderPayload(provider, ResourceType, ResourceId,
            json.encodeToString(playlists.map(PlaylistDto::fromPlaylist)))
    }

    private companion object {
        const val ResourceType = "savedPlaylistList"
        const val ResourceId = "all"
    }
}
