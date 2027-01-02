package app.naviamp.presentation

import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.PlaylistMembershipIndex
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.ui.NaviampPlaylistMembershipRowUi
import app.naviamp.ui.NaviampTrackPlaylistMembershipUi
import app.naviamp.ui.toPlaylistChoiceUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Source-scoped membership transactions shared by all song entry points. */
class NaviampCorePlaylistMembershipCoordinator(
    private val providerSource: NaviampCoreMediaProviderSource,
    private val currentEditor: () -> NaviampTrackPlaylistMembershipUi?,
    private val publish: (NaviampTrackPlaylistMembershipUi?) -> Unit,
    private val onPlaylistChanged: suspend (String) -> Unit = {},
    private val onPlaylistCreated: (app.naviamp.domain.Playlist) -> Unit = {},
    private val onContentsReconciled: (String, List<app.naviamp.domain.Track>) -> Unit = { _, _ -> },
    /** Memberships are read and changed on the server, so the editor says it needs it while offline. */
    private val offline: () -> Boolean = { false },
    /** Saved memberships the editor opens from before the server copy is revalidated. */
    private val savedMemberships: PlaylistMembershipIndex = PlaylistMembershipIndex(),
    /** Reads the songs for [onContentsReconciled], which shows them. */
    private val readContents: suspend (MediaProvider, playlistId: String) -> List<Track> = { provider, id -> provider.playlistTracks(id) },
) {
    private var generation = 0L
    private var editorSource: Pair<String, String>? = null
    private var track: Track? = null

    suspend fun open(track: Track) {
        if (currentEditor()?.saving == true) return
        this.track = track
        val request = ++generation
        val offline = offline()
        val provider = providerSource.current()?.takeUnless { offline }
        editorSource = provider?.sourceKey()
        val editor = NaviampTrackPlaylistMembershipUi(
            trackId = track.id.value, trackTitle = track.title,
            unavailable = provider == null, offline = offline,
        )
        if (provider == null) {
            publish(editor)
            return
        }
        // The saved copy opens the editor at once; the server copy only revalidates it.
        val saved = savedMemberships.saved(provider)
        publish(if (saved == null) editor.copy(loading = true) else editor.copy(
            // A playlist never read is unknown, not unchecked: it stays disabled and retryable until read.
            rows = saved.playlists.map { playlist ->
                val member = saved.trackIds[playlist.id]?.contains(track.id.value)
                playlist.membershipRow(member, failed = member == null)
            },
            truncated = saved.truncated, refreshing = true,
        ))
        refresh(provider, request, track)
    }

    /**
     * Revalidates the open editor against the server, reading only playlists that changed.
     *
     * A failed list or playlist read keeps its saved state; only an editor with nothing saved to
     * show reports the load as failed. Selections the user made meanwhile are kept.
     */
    private suspend fun refresh(provider: MediaProvider, request: Long, track: Track) {
        val key = provider.sourceKey()
        try {
            val listed = attempt { provider.playlists(MaximumPlaylists + 1) }
            if (!isCurrent(request, key)) return
            val all = listed.getOrElse {
                val editor = currentEditor() ?: return
                publish(if (editor.loading) editor.copy(loading = false, loadingFailed = true) else editor.copy(refreshing = false))
                return
            }
            val choices = all.filter { it.canEdit }.take(MaximumPlaylists)
            val truncated = all.size > MaximumPlaylists
            savedMemberships.storeList(provider, choices, truncated)
            val unread = choices.filter { savedMemberships.needsRead(provider, it) }
            val failed = mutableSetOf<String>()
            fun publishRows(done: Boolean) {
                val editor = currentEditor() ?: return
                val current = editor.rows.associateBy { it.playlist.id }
                val saved = savedMemberships.saved(provider)?.trackIds.orEmpty()
                val rows = choices.mapNotNull { playlist ->
                    val member = saved[playlist.id]?.contains(track.id.value)
                    when {
                        member != null -> playlist.membershipRow(member, failed = false)
                        done || playlist.id in failed -> playlist.membershipRow(null, failed = true)
                        // Not read yet and nothing saved: keep what is shown until its read finishes.
                        else -> current[playlist.id] ?: return@mapNotNull null
                    }.keepingChoice(current[playlist.id])
                }
                publish(editor.copy(rows = rows, truncated = truncated,
                    loading = editor.loading && !done, refreshing = editor.refreshing && !done))
            }
            publishRows(done = false)
            for (chunk in unread.chunked(ConcurrentReads)) {
                if (!isCurrent(request, key)) return
                coroutineScope {
                    chunk.map { playlist -> async {
                        playlist to attempt { provider.playlistTracks(playlist.id) }
                    } }.awaitAll()
                }.also {
                    // A save or newer open may have changed these playlists since the reads began.
                    if (!isCurrent(request, key)) return
                }.forEach { (playlist, contents) ->
                    contents.onSuccess { tracks -> savedMemberships.storeContents(provider, playlist, tracks.map { it.id.value }) }
                        .onFailure { failed += playlist.id }
                }
                if (!isCurrent(request, key)) return
                publishRows(done = false)
            }
            if (isCurrent(request, key)) publishRows(done = true)
        } catch (cause: CancellationException) {
            if (isCurrent(request, key)) currentEditor()?.let { editor ->
                publish(editor.copy(loading = false, refreshing = false, loadingFailed = editor.loading))
            }
            throw cause
        }
    }

    fun toggle(id: String) {
        val editor = currentEditor() ?: return
        if (editor.loading || editor.saving || editor.unavailable) return
        publish(editor.copy(saved = false, rows = editor.rows.map {
            if (it.playlist.id == id && !it.failed && !it.ruleBased) it.copy(selected = !it.selected) else it
        }))
    }

    suspend fun retry() {
        // Retrying reads the failed playlists itself, so it supersedes a running refresh.
        val editor = currentEditor()?.copy(refreshing = false) ?: return
        if (editor.loading || editor.saving) return
        if (editor.loadingFailed || editor.unavailable) {
            track?.let { open(it) }
            return
        }
        if (offline()) return
        val provider = providerSource.current() ?: return
        val key = provider.sourceKey()
        if (key != editorSource) return
        val request = ++generation
        publish(editor.copy(loading = true))
        try {
            val rows = editor.rows.map { row ->
                if (!isCurrent(request, key)) return
                if (!row.failed) row else {
                    val result = attempt { provider.playlistTracks(row.playlist.id) }
                    if (!isCurrent(request, key)) return
                    result.onSuccess { tracks -> savedMemberships.storeChanged(provider, row.playlist.id, tracks.map { it.id.value }) }
                    val selected = result.getOrNull()?.any { it.id.value == editor.trackId }
                    row.copy(selected = selected ?: row.selected,
                        originallySelected = selected ?: row.originallySelected, failed = result.isFailure)
                }
            }
            if (isCurrent(request, key)) publish(editor.copy(rows = rows, loading = false))
        } finally {
            if (isCurrent(request, key)) publish(currentEditor()?.copy(loading = false))
        }
    }

    suspend fun apply() {
        // Saving reads every changed playlist from the server, so it supersedes a running refresh.
        val editor = currentEditor()?.copy(refreshing = false) ?: return
        if (editor.loading || editor.saving || editor.unavailable || editor.loadingFailed) return
        if (offline()) {
            publish(editor.copy(unavailable = true, offline = true))
            return
        }
        val provider = providerSource.current()
        if (provider == null || provider.sourceKey() != editorSource) {
            publish(editor.copy(unavailable = true))
            return
        }
        val key = provider.sourceKey()
        val request = ++generation
        publish(editor.copy(saving = true, saved = false))
        val rows = editor.rows.toMutableList()
        try {
            for ((index, row) in rows.withIndex()) {
                if (!isCurrent(request, key)) return
                if (row.ruleBased || row.failed || row.selected == row.originallySelected) continue
                // Holds the playlist's songs when the first read already shows the requested state,
                // or null once a write was sent and the result still needs a read to confirm it.
                val mutation = attempt {
                    val contents = readContents(provider, row.playlist.id)
                    if (!isCurrent(request, key)) return@attempt null
                    val id = TrackId(editor.trackId)
                    if (contents.any { it.id == id } == row.selected) return@attempt contents
                    // From here the write may land even if its response or the next read is lost, so
                    // the saved songs are unknown until a current read confirms them. A failure
                    // before this point changed nothing and keeps the saved songs.
                    savedMemberships.forget(provider, row.playlist.id)
                    if (row.selected) provider.addTracksToPlaylist(row.playlist.id, listOf(id))
                    else provider.removeTrackFromPlaylist(row.playlist.id, id)
                    null
                }
                if (!isCurrent(request, key)) return
                val contents = mutation.getOrNull()?.let { Result.success(it) }
                    ?: attempt { readContents(provider, row.playlist.id) }
                if (!isCurrent(request, key)) return
                contents.onSuccess { tracks -> savedMemberships.storeChanged(provider, row.playlist.id, tracks.map { it.id.value }) }
                val selected = contents.getOrNull()?.any { it.id.value == editor.trackId }
                rows[index] = row.copy(selected = selected ?: row.selected,
                    originallySelected = selected ?: row.originallySelected,
                    failed = mutation.isFailure || contents.isFailure || selected != row.selected)
                if (!isCurrent(request, key)) return
                // Publish each reconciled result so later failures cannot discard successful work.
                publish(editor.copy(rows = rows.toList(), saving = true))
                contents.getOrNull()?.let { onContentsReconciled(row.playlist.id, it) }
                attempt { onPlaylistChanged(row.playlist.id) }
            }
            if (isCurrent(request, key)) publish(editor.copy(rows = rows.toList(), saved = rows.none { it.failed }))
        } finally {
            if (isCurrent(request, key)) publish(currentEditor()?.copy(saving = false))
        }
    }

    suspend fun create(name: String) {
        val editor = currentEditor()?.copy(refreshing = false) ?: return
        val trimmed = name.trim()
        if (editor.loading || editor.saving || trimmed.isEmpty()) return
        if (offline()) {
            publish(editor.copy(unavailable = true, offline = true))
            return
        }
        val provider = providerSource.current() ?: return
        val key = provider.sourceKey()
        if (key != editorSource) return
        val request = ++generation
        publish(editor.copy(saving = true, creationFailed = false))
        try {
            val created = attempt { provider.createPlaylist(trimmed, listOf(TrackId(editor.trackId))) }
            // Saved for the account that created it, even if the editor has since moved on.
            created.onSuccess { savedMemberships.storeCreated(provider, it, listOf(editor.trackId)) }
            if (!isCurrent(request, key)) return
            created.fold(onSuccess = { playlist ->
                onPlaylistCreated(playlist)
                publish(editor.copy(rows = editor.rows + NaviampPlaylistMembershipRowUi(
                    playlist.toPlaylistChoiceUi(), selected = true, originallySelected = true,
                ), creationFailed = false, saved = true))
            }, onFailure = { publish(editor.copy(creationFailed = true)) })
        } finally {
            if (isCurrent(request, key)) publish(currentEditor()?.copy(saving = false))
        }
    }

    fun dismiss() {
        val editor = currentEditor() ?: return
        if (editor.saving) return
        reset()
    }

    fun reset() {
        generation++
        track = null
        editorSource = null
        publish(null)
    }

    private fun Playlist.membershipRow(member: Boolean?, failed: Boolean) = NaviampPlaylistMembershipRowUi(
        toPlaylistChoiceUi(), selected = member == true, originallySelected = member == true,
        failed = failed, ruleBased = isSmart,
    )

    /** Keeps a selection the user changed while the row was being revalidated. */
    private fun NaviampPlaylistMembershipRowUi.keepingChoice(previous: NaviampPlaylistMembershipRowUi?) =
        if (previous == null || failed || previous.failed || previous.selected == previous.originallySelected) this
        else copy(selected = previous.selected)

    private fun isCurrent(request: Long, key: Pair<String, String>) =
        request == generation && currentEditor() != null && providerSource.current()?.sourceKey() == key

    private fun MediaProvider.sourceKey() = id.value to cacheNamespace

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cause: CancellationException) {
        throw cause
    } catch (cause: Exception) {
        Result.failure(cause)
    }

    private companion object {
        const val MaximumPlaylists = 100
        const val ConcurrentReads = 4
    }
}
