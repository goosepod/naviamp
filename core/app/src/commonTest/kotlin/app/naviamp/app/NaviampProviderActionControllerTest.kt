package app.naviamp.app

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.AlbumInfo
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.popular.ArtistPopularTrackCandidate
import app.naviamp.domain.popular.ArtistPopularTracksClient
import app.naviamp.domain.popular.ArtistPopularTracksResult
import app.naviamp.domain.popular.ArtistPopularTracksService
import app.naviamp.domain.popular.ProviderArtistPopularTracksClient
import app.naviamp.domain.popular.SessionArtistPopularTracksRepository
import app.naviamp.domain.popular.SimilarArtistCandidate
import app.naviamp.domain.popular.SimilarArtistsClient
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.AlphabeticalLibraryKind
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.PendingActionSubmitListen
import app.naviamp.domain.provider.PendingActionTrackFavorite
import app.naviamp.domain.provider.PendingProviderAction
import app.naviamp.domain.provider.PendingProviderActionRepository
import app.naviamp.domain.provider.ProviderCapabilities
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class NaviampProviderActionControllerTest {
    @Test
    fun failedOfflineCapableMutationIsQueuedWithSharedPolicy() = runTest {
        val repository = RecordingPendingActions()
        val provider = RecordingProvider(failReports = true)
        val controller = NaviampProviderActionController(repository)

        controller.offlineCapable(provider, "source").submitListen(TrackId("track"), 1234L)

        assertEquals(listOf("source:$PendingActionSubmitListen:track:null:false"), repository.enqueued)
    }

    @Test
    fun offlineProviderReportsNothingAndKeepsListensAndFavoritesForReplay() = runTest {
        val repository = RecordingPendingActions()
        val provider = RecordingProvider(failReports = false)
        var offline = true
        val wrapped = NaviampProviderActionController(repository).offlineCapable(provider, "source") { offline }

        wrapped.reportNowPlaying(TrackId("presence"))
        wrapped.reportLegacyNowPlaying(TrackId("presence"))
        wrapped.reportPlaybackState(TrackId("presence"), app.naviamp.domain.provider.PlaybackReportState.Playing, 1.0)
        wrapped.submitListen(TrackId("listen"), 1234L)
        wrapped.setTrackFavorite(TrackId("liked"), true)

        assertEquals(emptyList(), provider.nowPlayingReports, "Nothing reaches the server while offline")
        assertEquals(
            listOf("source:$PendingActionSubmitListen:listen:null:false", "source:$PendingActionTrackFavorite:liked:true:true"),
            repository.enqueued,
        )

        offline = false
        NaviampProviderActionController(repository).replay("source", provider)
        assertEquals(listOf("listen"), provider.nowPlayingReports, "The saved listen is sent after reconnecting")
    }

    @Test
    fun offlineCapableProviderForwardsPlaylistTrackReplacement() = runTest {
        val provider = RecordingProvider(failReports = false)
        val wrapped = NaviampProviderActionController(RecordingPendingActions())
            .offlineCapable(provider, "source")

        wrapped.replacePlaylistTracks(
            playlistId = "playlist",
            currentTrackIds = listOf(TrackId("old")),
            trackIds = listOf(TrackId("new")),
        )

        assertEquals(listOf("playlist:old:new"), provider.playlistReplacements)
    }

    @Test
    fun offlineCapableProviderForwardsAlbumInformation() = runTest {
        val provider = RecordingProvider(failReports = false)
        val wrapped = NaviampProviderActionController(RecordingPendingActions())
            .offlineCapable(provider, "source")

        val info = wrapped.albumInfo(AlbumId("album"))

        assertEquals("Album notes", info?.notes)
        assertEquals(listOf("album"), provider.albumInfoRequests)
    }

    @Test
    fun offlineCapableProviderForwardsAlphabeticalLibraryOffsets() = runTest {
        val provider = RecordingProvider(failReports = false)
        val wrapped = NaviampProviderActionController(RecordingPendingActions())
            .offlineCapable(provider, "source")

        val offset = wrapped.alphabeticalLibraryOffset(AlphabeticalLibraryKind.Tracks, 'S')

        assertEquals(123, offset)
        assertEquals(listOf(AlphabeticalLibraryKind.Tracks to 'S'), provider.alphabeticalOffsetRequests)
    }

    @Test
    fun offlineCapableProviderExposesTheRealProvidersDiscoveryCapabilities() = runTest {
        val provider = DiscoveryProvider()
        var offline = false
        val wrapped = NaviampProviderActionController(RecordingPendingActions())
            .offlineCapable(provider, "source") { offline }

        // A cast sees only the wrapper; the shared accessors must still reach the real provider.
        assertNull(wrapped as? ArtistPopularTracksClient)
        assertNull(wrapped as? SimilarArtistsClient)
        assertEquals(provider.source, wrapped.artistPopularTracksClient?.source)
        assertSame(provider, wrapped.similarArtistsClient)
        val artist = Artist(ArtistId("artist"), "Artist")
        assertEquals(listOf("top"), wrapped.artistPopularTracksClient?.popularTracks(artist)?.candidates?.map { it.sourceTrackId })
        assertEquals(listOf("similar"), wrapped.similarArtistsClient?.similarArtists(artist)?.map { it.sourceArtistId })

        offline = true
        val offlineTopTracks = wrapped.artistPopularTracksClient
        assertEquals(provider.source, offlineTopTracks?.source, "Offline lookups keep the provider's cache key")
        assertEquals(false, offlineTopTracks?.popularTracks(artist)?.lookedUp)
        assertEquals(1, provider.popularTrackRequests, "Nothing reaches the server while offline")
        assertNull(wrapped.similarArtistsClient, "Discovery stays off the network while offline")
    }

    @Test
    fun jellyfinTopTracksSavedOnlineLoadOfflineWithoutARequest() = runTest {
        val provider = DiscoveryProvider(source = "jellyfin")
        var offline = false
        val wrapped = NaviampProviderActionController(RecordingPendingActions())
            .offlineCapable(provider, "source") { offline }
        val repository = SessionArtistPopularTracksRepository()
        val library = listOf(Track(id = TrackId("owned"), title = "Top", artistName = "Artist", albumTitle = "Album", durationSeconds = 200, coverArtId = null, audioInfo = null, replayGain = null))
        fun openArtistPage() = ArtistPopularTracksService(
            repository = repository,
            libraryTracksForArtist = { _, _ -> library },
            client = ProviderArtistPopularTracksClient({ wrapped.artistPopularTracksClient }),
        )
        val artist = Artist(ArtistId("artist"), "Artist")

        val online = openArtistPage().lookupPopularTracks("source", artist, 10, ensureRequestedLimit = true)
        assertEquals(listOf("owned"), online.matches.map { it.matchedTrack.id.value })
        assertEquals(1, provider.popularTrackRequests)

        offline = true
        val offlinePage = openArtistPage()
        assertEquals(listOf("owned"), offlinePage.lookupPopularTracks("source", artist, 10).matches.map { it.matchedTrack.id.value })
        // A larger limit would normally ask the server again; offline it reads the saved tracks.
        assertEquals(listOf("owned"), offlinePage.lookupPopularTracks("source", artist, 50, ensureRequestedLimit = true).matches.map { it.matchedTrack.id.value })
        assertEquals(1, provider.popularTrackRequests, "Offline reads the saved Jellyfin tracks without a request")
    }

    @Test
    fun explicitOfflineActionsUseTheSameGraphOwnedQueuePolicy() {
        val repository = RecordingPendingActions()
        val controller = NaviampProviderActionController(repository)

        controller.enqueueNowPlaying("source", TrackId("track"))
        controller.enqueueTrackFavorite("source", TrackId("track"), favorite = true)

        assertEquals(
            listOf(
                "source:${app.naviamp.domain.provider.PendingActionReportNowPlaying}:track:null:false",
                "source:$PendingActionTrackFavorite:track:true:true",
            ),
            repository.enqueued,
        )
    }

    @Test
    fun replayPublishesSharedSuccessAndFailureStatusPolicy() = runTest {
        val applicationStatus = NaviampApplicationStatusController()
        val repository = RecordingPendingActions().apply {
            pending += pendingAction(id = 1, entityId = "first")
            pending += pendingAction(id = 2, entityId = "second")
        }
        val controller = NaviampProviderActionController(repository, applicationStatus)

        val result = controller.replay("source", RecordingProvider(failReports = true))

        assertEquals(2, result.failed)
        assertEquals(NaviampApplicationStatusArea.ProviderActions, applicationStatus.state.value?.area)
        assertEquals(NaviampApplicationStatusLevel.Warning, applicationStatus.state.value?.level)
        assertEquals(
            "Could not sync 2 offline actions; they remain pending.",
            applicationStatus.state.value?.message,
        )
    }

    @Test
    fun replayWithNoPendingActionsDoesNotPublishStatus() = runTest {
        val applicationStatus = NaviampApplicationStatusController()
        val controller = NaviampProviderActionController(RecordingPendingActions(), applicationStatus)

        controller.replay("source", RecordingProvider(failReports = false))

        assertNull(applicationStatus.state.value)
    }

    @Test
    fun successfulReplayDeliversAndRemovesThePendingAction() = runTest {
        val repository = RecordingPendingActions().apply {
            pending += pendingAction(id = 1, entityId = "track")
        }
        val provider = RecordingProvider(failReports = false)

        val result = NaviampProviderActionController(repository).replay("source", provider)

        assertEquals(1, result.completed)
        assertEquals(listOf("track"), provider.nowPlayingReports)
        assertEquals(emptyList<PendingProviderAction>(), repository.pending)
    }

    @Test
    fun replayIsSourceScopedAndLeavesFailuresPendingWithTheirError() = runTest {
        val repository = RecordingPendingActions().apply {
            pending += pendingAction(id = 1, entityId = "current")
            pending += pendingAction(id = 2, entityId = "other", sourceId = "other-source")
        }
        val controller = NaviampProviderActionController(repository)

        val result = controller.replay("source", RecordingProvider(failReports = true))

        assertEquals(1, result.attempted)
        assertEquals(1, result.failed)
        assertEquals(listOf<Pair<Long, String?>>(1L to "offline"), repository.failures)
        assertEquals(listOf(1L, 2L), repository.pending.map { it.id })
    }
}

internal class RecordingPendingActions : PendingProviderActionRepository {
    val enqueued = mutableListOf<String>()
    val pending = mutableListOf<PendingProviderAction>()
    val failures = mutableListOf<Pair<Long, String?>>()

    override fun enqueuePendingProviderAction(
        sourceId: String,
        actionType: String,
        entityId: String,
        boolValue: Boolean?,
        longValue: Long?,
        replaceMatchingEntityAction: Boolean,
    ) {
        enqueued += "$sourceId:$actionType:$entityId:$boolValue:$replaceMatchingEntityAction"
        pending += PendingProviderAction((pending.maxOfOrNull { it.id } ?: 0L) + 1,
            sourceId, actionType, entityId, boolValue, longValue, createdAtEpochMillis = 0)
    }

    override fun pendingProviderActions(sourceId: String, limit: Int): List<PendingProviderAction> =
        pending.filter { it.sourceId == sourceId }.take(limit)

    override fun deletePendingProviderAction(id: Long) {
        pending.removeAll { it.id == id }
    }
    override fun markPendingProviderActionFailed(id: Long, errorMessage: String?) {
        failures += id to errorMessage
    }
}

internal fun pendingAction(
    id: Long,
    entityId: String,
    sourceId: String = "source",
) = PendingProviderAction(
    id = id,
    sourceId = sourceId,
    actionType = PendingActionSubmitListen,
    entityId = entityId,
    createdAtEpochMillis = 0,
    longValue = 0,
)

internal open class RecordingProvider(private val failReports: Boolean) : MediaProvider {
    override val id = ProviderId("fake")
    override val displayName = "Fake"
    override val capabilities = ProviderCapabilities(false, false, false, false, false)
    val nowPlayingReports = mutableListOf<String>()
    val playlistReplacements = mutableListOf<String>()
    val albumInfoRequests = mutableListOf<String>()
    val alphabeticalOffsetRequests = mutableListOf<Pair<AlphabeticalLibraryKind, Char>>()

    override suspend fun validateConnection(): ConnectionValidation = error("Not used")
    override suspend fun recentlyAddedAlbums(limit: Int): List<Album> = error("Not used")
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("Not used")
    override suspend fun albumInfo(albumId: AlbumId): AlbumInfo {
        albumInfoRequests += albumId.value
        return AlbumInfo(notes = "Album notes")
    }
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("Not used")
    override suspend fun artists(limit: Int): List<Artist> = error("Not used")
    override suspend fun tracks(limit: Int): List<Track> = error("Not used")
    override suspend fun alphabeticalLibraryOffset(kind: AlphabeticalLibraryKind, letter: Char): Int {
        alphabeticalOffsetRequests += kind to letter
        return 123
    }
    override suspend fun search(query: String, limit: Int): MediaSearchResults = error("Not used")
    override suspend fun streamUrl(request: StreamRequest): String = error("Not used")
    override fun coverArtUrl(coverArtId: String): String = error("Not used")

    override suspend fun submitListen(trackId: TrackId, startedAtEpochMillis: Long) = reportNowPlaying(trackId)

    override suspend fun reportNowPlaying(trackId: TrackId) {
        if (failReports) error("offline")
        nowPlayingReports += trackId.value
    }

    override suspend fun replacePlaylistTracks(
        playlistId: String,
        currentTrackIds: List<TrackId>,
        trackIds: List<TrackId>,
    ) {
        playlistReplacements += "$playlistId:" +
            currentTrackIds.joinToString(",") { it.value } + ":" +
            trackIds.joinToString(",") { it.value }
    }
}

private class DiscoveryProvider(override val source: String = "test") :
    RecordingProvider(failReports = false), ArtistPopularTracksClient, SimilarArtistsClient {
    var popularTrackRequests = 0
    override suspend fun popularTracks(artist: Artist, limit: Int): ArtistPopularTracksResult {
        popularTrackRequests++
        return ArtistPopularTracksResult(source, listOf(ArtistPopularTrackCandidate(source, "top", 1, "Top")))
    }
    override suspend fun similarArtists(artist: Artist, limit: Int) =
        listOf(SimilarArtistCandidate(source, "similar", "Similar"))
}
