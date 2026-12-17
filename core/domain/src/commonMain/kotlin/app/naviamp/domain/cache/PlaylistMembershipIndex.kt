package app.naviamp.domain.cache

import app.naviamp.domain.Playlist
import app.naviamp.domain.provider.MediaProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Saved copy of a connection's editable playlists and the song ids each one holds.
 *
 * Media servers do not push playlist changes, so the copy is revalidated against the playlist
 * list instead: a playlist is read again only when its change time or song count differs from the
 * saved copy, or when the provider reports no change time. The copy is kept per connection, in
 * memory and, when a [cache] is given, across restarts.
 */
class PlaylistMembershipIndex(
    private val cache: ProviderResponseCacheRepository? = null,
    private val json: Json = ProviderResponseJson,
) {
    /** The saved editable playlists, in server order, and the song ids of each one read so far. */
    data class Snapshot(
        val playlists: List<Playlist>,
        val truncated: Boolean,
        val trackIds: Map<String, Set<String>>,
    )

    private class Saved(val changedIso8601: String?, val trackCount: Int, val trackIds: Set<String>)

    private val lists = mutableMapOf<String, Pair<List<Playlist>, Boolean>>()
    private val contents = mutableMapOf<String, MutableMap<String, Saved?>>()

    /** The saved copy for [provider]'s connection, or null when its playlists were never listed. */
    fun saved(provider: MediaProvider): Snapshot? {
        val (playlists, truncated) = list(provider) ?: return null
        val trackIds = playlists.mapNotNull { playlist -> saved(provider, playlist.id)?.let { playlist.id to it.trackIds } }.toMap()
        return Snapshot(playlists, truncated, trackIds)
    }

    /** True when [playlist], as listed by the server now, may hold different songs than the saved copy. */
    fun needsRead(provider: MediaProvider, playlist: Playlist): Boolean {
        val saved = saved(provider, playlist.id) ?: return true
        return playlist.changedIso8601 == null || saved.changedIso8601 != playlist.changedIso8601 ||
            saved.trackCount != playlist.trackCount
    }

    /** Replaces the saved playlist list; songs of playlists no longer listed are forgotten. */
    fun storeList(provider: MediaProvider, playlists: List<Playlist>, truncated: Boolean) {
        val namespace = provider.cacheNamespace
        val removed = list(provider)?.first.orEmpty().map(Playlist::id).toSet() - playlists.map(Playlist::id).toSet()
        lists[namespace] = playlists to truncated
        savedCopyOrNull {
            cache?.storeProviderPayload(provider, ListResourceType, ListResourceId,
                json.encodeToString(ListDto(playlists.map(PlaylistDto::fromPlaylist), truncated)))
        }
        removed.forEach { id ->
            contents.getOrPut(namespace) { mutableMapOf() }[id] = null
            savedCopyOrNull { cache?.invalidateProviderResponse(provider, ContentsResourceType, id) }
        }
    }

    /** Saves the songs [playlist], as listed by the server, holds. */
    fun storeContents(provider: MediaProvider, playlist: Playlist, trackIds: Collection<String>) =
        store(provider, playlist.id, Saved(playlist.changedIso8601, playlist.trackCount, trackIds.toSet()))

    /**
     * Saves the songs a playlist holds after Naviamp changed it. Its new change time is not known
     * yet, so the copy is shown at once and read again at the next revalidation.
     */
    fun storeChanged(provider: MediaProvider, playlistId: String, trackIds: Collection<String>) =
        store(provider, playlistId, Saved(changedIso8601 = null, trackCount = trackIds.size, trackIds = trackIds.toSet()))

    private fun store(provider: MediaProvider, playlistId: String, saved: Saved) {
        contents.getOrPut(provider.cacheNamespace) { mutableMapOf() }[playlistId] = saved
        savedCopyOrNull {
            cache?.storeProviderPayload(provider, ContentsResourceType, playlistId,
                json.encodeToString(ContentsDto(saved.changedIso8601, saved.trackCount, saved.trackIds.toList())))
        }
    }

    /** Adds a playlist Naviamp created, holding [trackIds], to the saved copy. */
    fun storeCreated(provider: MediaProvider, playlist: Playlist, trackIds: Collection<String>) {
        val (playlists, truncated) = list(provider) ?: (emptyList<Playlist>() to false)
        storeList(provider, playlists.filterNot { it.id == playlist.id } + playlist, truncated)
        storeChanged(provider, playlist.id, trackIds)
    }

    /** Records a rename Naviamp made; nothing changes when this connection's playlists were never listed. */
    fun storeRenamed(provider: MediaProvider, playlistId: String, name: String) {
        val (playlists, truncated) = list(provider) ?: return
        storeList(provider, playlists.map { if (it.id == playlistId) it.copy(name = name) else it }, truncated)
    }

    /** Records a deletion Naviamp made, forgetting the playlist's songs. */
    fun storeDeleted(provider: MediaProvider, playlistId: String) {
        val (playlists, truncated) = list(provider) ?: return
        storeList(provider, playlists.filterNot { it.id == playlistId }, truncated)
    }

    /**
     * Records a playlist Naviamp created or whose details it learned, keeping any saved songs.
     * Its songs stay unknown until read; a playlist that cannot take songs is dropped.
     */
    fun storeListed(provider: MediaProvider, playlist: Playlist) {
        val (playlists, truncated) = list(provider) ?: return
        val editable = playlist.canEdit && !playlist.isSmart
        val updated = when {
            !editable -> playlists.filterNot { it.id == playlist.id }
            playlists.any { it.id == playlist.id } -> playlists.map { if (it.id == playlist.id) playlist else it }
            else -> playlists + playlist
        }
        storeList(provider, updated, truncated)
    }

    /**
     * Forgets a playlist's songs after Naviamp changed them without learning the result; the
     * playlist shows as unknown until it is read again.
     */
    fun forget(provider: MediaProvider, playlistId: String) {
        contents.getOrPut(provider.cacheNamespace) { mutableMapOf() }[playlistId] = null
        savedCopyOrNull { cache?.invalidateProviderResponse(provider, ContentsResourceType, playlistId) }
    }

    private fun list(provider: MediaProvider): Pair<List<Playlist>, Boolean>? {
        val namespace = provider.cacheNamespace
        lists[namespace]?.let { return it }
        val dto = savedCopyOrNull { cache?.cachedProviderPayload(provider, ListResourceType, ListResourceId) }
            ?.let { decodeOrNull<ListDto>(it.payload) } ?: return null
        return (dto.playlists.map(PlaylistDto::toPlaylist) to dto.truncated).also { lists[namespace] = it }
    }

    private fun saved(provider: MediaProvider, playlistId: String): Saved? {
        val known = contents.getOrPut(provider.cacheNamespace) { mutableMapOf() }
        if (playlistId in known) return known[playlistId]
        val dto = savedCopyOrNull { cache?.cachedProviderPayload(provider, ContentsResourceType, playlistId) }
            ?.let { decodeOrNull<ContentsDto>(it.payload) }
        return dto?.let { Saved(it.changedIso8601, it.trackCount, it.trackIds.toSet()) }.also { known[playlistId] = it }
    }

    private inline fun <reified T> decodeOrNull(payload: String): T? =
        try {
            json.decodeFromString<T>(payload)
        } catch (_: Exception) {
            null
        }

    @Serializable
    private data class ListDto(val playlists: List<PlaylistDto>, val truncated: Boolean = false)

    @Serializable
    private data class ContentsDto(val changedIso8601: String? = null, val trackCount: Int, val trackIds: List<String>)

    private companion object {
        const val ListResourceType = "playlistMembershipList"
        const val ListResourceId = "editable"
        const val ContentsResourceType = "playlistMembershipContents"
    }
}
