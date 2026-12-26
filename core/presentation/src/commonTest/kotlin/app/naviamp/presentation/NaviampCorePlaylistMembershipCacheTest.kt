package app.naviamp.presentation

import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.CachedProviderResponse
import app.naviamp.domain.cache.PlaylistMembershipIndex
import app.naviamp.domain.cache.ProviderResponseCacheService
import app.naviamp.domain.cache.ProviderResponseStore
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.ui.NaviampTrackPlaylistMembershipUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampCorePlaylistMembershipCacheTest {
    /** A server that reports each playlist's change time and can hold its list response. */
    private class ChangeReportingProvider(
        val base: NowPlayingTestProvider = NowPlayingTestProvider(),
        override val cacheNamespace: String = "account",
    ) : MediaProvider by base {
        val changed = mutableMapOf("playlist" to "t1", "playlist-2" to "t1")
        val contentReads = mutableListOf<String>()
        var listGate: CompletableDeferred<Unit>? = null
        var listFailure: Throwable? = null
        val failingContents = mutableSetOf<String>()

        override suspend fun playlists(limit: Int): List<Playlist> {
            listGate?.await()
            listFailure?.let { throw it }
            return base.playlistContents.map { (id, tracks) -> Playlist(id, id, tracks.size, changedIso8601 = changed[id]) }
        }

        override suspend fun playlistTracks(playlistId: String): List<Track> {
            contentReads += playlistId
            if (playlistId in failingContents) error("timeout")
            return base.playlistTracks(playlistId)
        }

        /** Changes a playlist on the server behind Naviamp's back. */
        fun changeOnServer(playlistId: String, vararg trackIds: String) {
            base.playlistContents.getValue(playlistId).addAll(trackIds.map(::nowPlayingTrack))
            changed[playlistId] = changed.getValue(playlistId) + "'"
        }
    }

    private class Editor(provider: () -> MediaProvider, val savedMemberships: PlaylistMembershipIndex = PlaylistMembershipIndex()) {
        var state: NaviampTrackPlaylistMembershipUi? = null
        val coordinator = NaviampCorePlaylistMembershipCoordinator(provider, { state }, { state = it }, savedMemberships = savedMemberships)
        fun selected(id: String) = state!!.rows.single { it.playlist.id == id }.selected
    }

    @Test
    fun reopeningShowsSavedMembershipsAtOnceAndRereadsOnlyChangedPlaylists() = runTest {
        val provider = ChangeReportingProvider()
        val editor = Editor({ provider })
        editor.coordinator.open(nowPlayingTrack("past"))
        assertEquals(setOf("playlist", "playlist-2"), provider.contentReads.toSet())
        editor.coordinator.dismiss()

        provider.changeOnServer("playlist", "fresh")
        provider.contentReads.clear()
        val gate = CompletableDeferred<Unit>().also { provider.listGate = it }
        val opening = launch { editor.coordinator.open(nowPlayingTrack("fresh")) }
        runCurrent()
        // The saved copy is usable before the server answers.
        val shown = editor.state!!
        assertFalse(shown.loading)
        assertTrue(shown.refreshing)
        assertEquals(listOf("playlist", "playlist-2"), shown.rows.map { it.playlist.id })
        assertFalse(editor.selected("playlist"))
        editor.coordinator.toggle("playlist-2")
        assertTrue(editor.selected("playlist-2"))

        gate.complete(Unit)
        opening.join()
        assertEquals(listOf("playlist"), provider.contentReads)
        assertFalse(editor.state!!.refreshing)
        assertTrue(editor.selected("playlist"))
        assertTrue(editor.state!!.rows.single { it.playlist.id == "playlist" }.originallySelected)
        // A choice made during the refresh is kept.
        assertTrue(editor.selected("playlist-2"))
    }

    @Test
    fun failedRefreshKeepsTheSavedMembershipsUsable() = runTest {
        val provider = ChangeReportingProvider()
        val editor = Editor({ provider })
        editor.coordinator.open(nowPlayingTrack("current"))
        editor.coordinator.dismiss()

        provider.listFailure = IllegalStateException("timeout")
        editor.coordinator.open(nowPlayingTrack("current"))
        assertFalse(editor.state!!.loadingFailed)
        assertFalse(editor.state!!.refreshing)
        assertTrue(editor.selected("playlist"))
        assertFalse(editor.state!!.rows.any { it.failed })
        editor.coordinator.dismiss()

        // A changed playlist that cannot be read keeps its saved state instead of failing.
        provider.listFailure = null
        provider.changeOnServer("playlist", "next")
        provider.failingContents += "playlist"
        editor.coordinator.open(nowPlayingTrack("current"))
        assertTrue(editor.selected("playlist"))
        assertFalse(editor.state!!.rows.any { it.failed })
    }

    @Test
    fun firstOpenWithNothingSavedStillReportsItsFailures() = runTest {
        val provider = ChangeReportingProvider()
        provider.listFailure = IllegalStateException("timeout")
        val editor = Editor({ provider })
        editor.coordinator.open(nowPlayingTrack("current"))
        assertTrue(editor.state!!.loadingFailed)

        provider.listFailure = null
        provider.failingContents += "playlist-2"
        editor.coordinator.retry()
        assertFalse(editor.state!!.loadingFailed)
        assertFalse(editor.state!!.loading)
        assertTrue(editor.state!!.rows.single { it.playlist.id == "playlist-2" }.failed)
    }

    @Test
    fun savingUpdatesTheSavedCopyAndRemovedPlaylistsAreForgotten() = runTest {
        val provider = ChangeReportingProvider()
        val editor = Editor({ provider })
        editor.coordinator.open(nowPlayingTrack("next"))
        editor.coordinator.toggle("playlist-2")
        editor.coordinator.apply()
        assertTrue(provider.base.playlistContents.getValue("playlist-2").any { it.id == TrackId("next") })
        editor.coordinator.dismiss()

        provider.base.playlistContents.remove("playlist")
        val gate = CompletableDeferred<Unit>().also { provider.listGate = it }
        val opening = launch { editor.coordinator.open(nowPlayingTrack("next")) }
        runCurrent()
        assertTrue(editor.selected("playlist-2"))
        gate.complete(Unit)
        opening.join()
        assertEquals(listOf("playlist-2"), editor.state!!.rows.map { it.playlist.id })
        assertTrue(editor.selected("playlist-2"))
    }

    @Test
    fun aRefreshReadFromBeforeASaveCannotOverwriteTheSavedResult() = runTest {
        val provider = ChangeReportingProvider()
        val editor = Editor({ provider })
        editor.coordinator.open(nowPlayingTrack("fresh"))
        editor.coordinator.dismiss()

        // Hold a read of the pre-save contents while the save runs and reconciles.
        provider.changeOnServer("playlist-2")
        val heldRead = CompletableDeferred<Unit>()
        val gated = object : MediaProvider by provider {
            var holdNext = true
            override suspend fun playlistTracks(playlistId: String): List<Track> {
                // A copy: the server's answer must not follow later changes.
                val before = provider.playlistTracks(playlistId).toList()
                if (holdNext && playlistId == "playlist-2") { holdNext = false; heldRead.await() }
                return before
            }
        }
        val gatedEditor = Editor({ gated }, editor.savedMemberships)
        val opening = launch { gatedEditor.coordinator.open(nowPlayingTrack("fresh")) }
        runCurrent()
        gatedEditor.coordinator.toggle("playlist-2")
        gatedEditor.coordinator.apply()
        assertTrue(gatedEditor.selected("playlist-2"))
        heldRead.complete(Unit)
        opening.join()
        gatedEditor.coordinator.dismiss()

        // With the list unreachable, the reopened editor shows the saved result of the save.
        provider.listFailure = IllegalStateException("timeout")
        gatedEditor.coordinator.open(nowPlayingTrack("fresh"))
        assertTrue(gatedEditor.selected("playlist-2"))
    }

    @Test
    fun aSaveWhoseCheckReadFailsLeavesThePlaylistUnknown() = runTest {
        val store = MemoryResponseStore()
        fun index() = PlaylistMembershipIndex(ProviderResponseCacheService(store) { 0L })
        val provider = ChangeReportingProvider()
        // The add lands, then the read that checks it times out.
        val checkFails = object : MediaProvider by provider {
            override suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) {
                provider.addTracksToPlaylist(playlistId, trackIds)
                provider.failingContents += playlistId
            }
        }
        val shared = index()
        val editor = Editor({ checkFails }, shared)
        editor.coordinator.open(nowPlayingTrack("fresh"))
        editor.coordinator.toggle("playlist-2")
        editor.coordinator.apply()
        assertTrue(editor.state!!.rows.single { it.playlist.id == "playlist-2" }.failed)
        assertTrue(provider.base.playlistContents.getValue("playlist-2").any { it.id == TrackId("fresh") })
        editor.coordinator.dismiss()

        provider.listFailure = IllegalStateException("timeout")
        for (reopened in listOf(Editor({ provider }, shared), Editor({ provider }, index()))) { // And after a restart.
            reopened.coordinator.open(nowPlayingTrack("fresh"))
            assertTrue(reopened.state!!.rows.single { it.playlist.id == "playlist-2" }.failed)
        }
    }

    @Test
    fun aSavedCopyThatCannotBeWrittenStillShowsAndSavesMemberships() = runTest {
        val full = object : ProviderResponseStore by MemoryResponseStore() {
            override fun upsertResponse(
                cacheKey: String, providerId: String, resourceType: String, resourceId: String,
                payload: String, createdAtEpochMillis: Long, lastAccessedEpochMillis: Long,
            ): Unit = error("database or disk is full")
            override fun deleteResponseByProviderTypeAndId(providerId: String, resourceType: String, resourceId: String): Unit =
                error("database or disk is full")
        }
        val provider = ChangeReportingProvider()
        val editor = Editor({ provider }, PlaylistMembershipIndex(ProviderResponseCacheService(full) { 0L }))
        editor.coordinator.open(nowPlayingTrack("fresh"))
        assertFalse(editor.state!!.loading)
        assertEquals(listOf("playlist", "playlist-2"), editor.state!!.rows.map { it.playlist.id })
        assertTrue(editor.state!!.rows.none { it.failed })
        editor.coordinator.toggle("playlist-2")
        editor.coordinator.apply()
        assertTrue(provider.base.playlistContents.getValue("playlist-2").any { it.id == TrackId("fresh") })
        assertTrue(editor.state!!.rows.none { it.failed })
        assertTrue(editor.selected("playlist-2"))
    }

    @Test
    fun aSaveThatTimesOutBeforeWritingKeepsTheLastKnownMembership() = runTest {
        val store = MemoryResponseStore()
        fun index() = PlaylistMembershipIndex(ProviderResponseCacheService(store) { 0L })
        val provider = ChangeReportingProvider()
        val shared = index()
        val editor = Editor({ provider }, shared)
        editor.coordinator.open(nowPlayingTrack("fresh"))
        editor.coordinator.toggle("playlist-2")
        // Both reads in the save time out, so nothing is written.
        provider.failingContents += "playlist-2"
        editor.coordinator.apply()
        assertTrue(editor.state!!.rows.single { it.playlist.id == "playlist-2" }.failed)
        assertFalse(provider.base.playlistContents.getValue("playlist-2").any { it.id == TrackId("fresh") })
        editor.coordinator.dismiss()

        provider.listFailure = IllegalStateException("timeout")
        for (reopened in listOf(Editor({ provider }, shared), Editor({ provider }, index()))) { // And after a restart.
            // The last known membership stays, for this song and for one the playlist holds.
            reopened.coordinator.open(nowPlayingTrack("fresh"))
            val row = reopened.state!!.rows.single { it.playlist.id == "playlist-2" }
            assertFalse(row.failed)
            assertFalse(row.selected)
            reopened.coordinator.dismiss()
            reopened.coordinator.open(nowPlayingTrack("past"))
            assertTrue(reopened.selected("playlist-2"))
        }
    }

    @Test
    fun aSaveFindingTheSongAlreadyAddedKeepsThatConfirmedState() = runTest {
        val store = MemoryResponseStore()
        fun index() = PlaylistMembershipIndex(ProviderResponseCacheService(store) { 0L })
        val provider = ChangeReportingProvider()
        var reads = 0
        // The first read in the save succeeds; any later read times out.
        val secondReadFails = object : MediaProvider by provider {
            override suspend fun playlistTracks(playlistId: String): List<Track> {
                if (playlistId == "playlist-2" && ++reads > 1) error("timeout")
                return provider.playlistTracks(playlistId)
            }
            override suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) = error("No duplicate add")
        }
        val shared = index()
        val editor = Editor({ provider }, shared)
        editor.coordinator.open(nowPlayingTrack("fresh"))
        editor.coordinator.dismiss()
        val saving = Editor({ secondReadFails }, shared)
        saving.coordinator.open(nowPlayingTrack("fresh"))
        reads = 0
        saving.coordinator.toggle("playlist-2")
        // Another client adds the song before the save.
        provider.base.playlistContents.getValue("playlist-2").add(nowPlayingTrack("fresh"))
        saving.coordinator.apply()
        val row = saving.state!!.rows.single { it.playlist.id == "playlist-2" }
        assertTrue(row.selected)
        assertFalse(row.failed)
        assertEquals(1, reads)
        saving.coordinator.dismiss()

        provider.listFailure = IllegalStateException("timeout")
        for (reopened in listOf(Editor({ provider }, shared), Editor({ provider }, index()))) { // And after a restart.
            reopened.coordinator.open(nowPlayingTrack("fresh"))
            assertTrue(reopened.selected("playlist-2"))
        }
    }

    @Test
    fun aPlaylistNeverReadIsUnknownRatherThanUnchecked() = runTest {
        val provider = ChangeReportingProvider()
        provider.failingContents += "playlist-2"
        val editor = Editor({ provider })
        editor.coordinator.open(nowPlayingTrack("past"))
        editor.coordinator.dismiss()

        provider.listFailure = IllegalStateException("timeout")
        editor.coordinator.open(nowPlayingTrack("past"))
        val row = editor.state!!.rows.single { it.playlist.id == "playlist-2" }
        assertTrue(row.failed)
        editor.coordinator.toggle("playlist-2")
        assertFalse(editor.selected("playlist-2"))

        provider.failingContents.clear()
        editor.coordinator.retry()
        assertFalse(editor.state!!.rows.single { it.playlist.id == "playlist-2" }.failed)
        assertTrue(editor.selected("playlist-2"))
    }

    @Test
    fun savedMembershipsSurviveRestartAndStayWithTheirAccount() = runTest {
        val store = MemoryResponseStore()
        val provider = ChangeReportingProvider()
        Editor({ provider }, PlaylistMembershipIndex(ProviderResponseCacheService(store) { 0L }))
            .coordinator.open(nowPlayingTrack("current"))

        val gate = CompletableDeferred<Unit>().also { provider.listGate = it }
        val restarted = Editor({ provider }, PlaylistMembershipIndex(ProviderResponseCacheService(store) { 0L }))
        val opening = launch { restarted.coordinator.open(nowPlayingTrack("current")) }
        runCurrent()
        assertFalse(restarted.state!!.loading)
        assertTrue(restarted.selected("playlist"))
        assertFalse(restarted.selected("playlist-2"))
        gate.complete(Unit)
        opening.join()

        val other = ChangeReportingProvider(cacheNamespace = "other-account")
        val otherGate = CompletableDeferred<Unit>().also { other.listGate = it }
        val otherEditor = Editor({ other }, PlaylistMembershipIndex(ProviderResponseCacheService(store) { 0L }))
        val otherOpening = launch { otherEditor.coordinator.open(nowPlayingTrack("current")) }
        runCurrent()
        assertTrue(otherEditor.state!!.loading)
        assertTrue(otherEditor.state!!.rows.isEmpty())
        otherGate.complete(Unit)
        otherOpening.join()
    }
}

/** An in-memory response store standing in for the app database across a restart. */
internal class MemoryResponseStore : ProviderResponseStore {
    private data class Entry(val providerId: String, val resourceType: String, val resourceId: String, val response: CachedProviderResponse)
    private val entries = mutableMapOf<String, Entry>()
    override fun cachedResponse(cacheKey: String) = entries[cacheKey]?.response
    override fun responsePayloads(providerId: String, resourceType: String) =
        entries.filterValues { it.providerId == providerId && it.resourceType == resourceType }.mapValues { it.value.response.payload }
    override fun updateResponsePayload(cacheKey: String, payload: String) {
        val entry = entries.getValue(cacheKey)
        entries[cacheKey] = entry.copy(response = entry.response.copy(payload = payload))
    }
    override fun touchResponse(cacheKey: String, lastAccessedEpochMillis: Long) = Unit
    override fun upsertResponse(
        cacheKey: String, providerId: String, resourceType: String, resourceId: String,
        payload: String, createdAtEpochMillis: Long, lastAccessedEpochMillis: Long,
    ) {
        entries[cacheKey] = Entry(providerId, resourceType, resourceId, CachedProviderResponse(payload, createdAtEpochMillis))
    }
    override fun deleteResponsesByProviderAndType(providerId: String, resourceType: String) {
        entries.values.removeAll { it.providerId == providerId && it.resourceType == resourceType }
    }
    override fun deleteResponseByProviderTypeAndId(providerId: String, resourceType: String, resourceId: String) {
        entries.values.removeAll { it.providerId == providerId && it.resourceType == resourceType && it.resourceId == resourceId }
    }
}
