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
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackState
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
import app.naviamp.domain.provider.ProviderFailure
import app.naviamp.domain.provider.ProviderFailureKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampProviderActionControllerTest {
    @Test
    fun failedOfflineCapableMutationIsQueuedWithSharedPolicy() = runTest {
        val repository = RecordingPendingActions()
        val provider = RecordingProvider(failReports = true)
        val controller = NaviampProviderActionController(repository) { 0L }

        controller.offlineCapable(provider, "source", scope = this).submitListen(TrackId("track"), 1234L)

        assertEquals(listOf("source:$PendingActionSubmitListen:track:null:false"), repository.enqueued)
    }

    @Test
    fun offlineProviderReportsNothingAndKeepsListensAndFavoritesForReplay() = runTest {
        val repository = RecordingPendingActions()
        val provider = RecordingProvider(failReports = false)
        var offline = true
        val wrapped = NaviampProviderActionController(repository) { 0L }.offlineCapable(provider, "source", scope = this) { offline }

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
        NaviampProviderActionController(repository) { 0L }.send("source", provider)
        assertEquals(listOf("listen"), provider.nowPlayingReports, "The saved listen is sent after reconnecting")
    }

    @Test
    fun offlineCapableProviderForwardsPlaylistTrackReplacement() = runTest {
        val provider = RecordingProvider(failReports = false)
        val wrapped = NaviampProviderActionController(RecordingPendingActions()) { 0L }
            .offlineCapable(provider, "source", scope = this)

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
        val wrapped = NaviampProviderActionController(RecordingPendingActions()) { 0L }
            .offlineCapable(provider, "source", scope = this)

        val info = wrapped.albumInfo(AlbumId("album"))

        assertEquals("Album notes", info?.notes)
        assertEquals(listOf("album"), provider.albumInfoRequests)
    }

    @Test
    fun offlineCapableProviderForwardsFavoritesAndLookUps() = runTest {
        val answer = FavoritesAnswer(emptyList(), emptyList(), emptyList(), failure = null)
        val provider = object : RecordingProvider(failReports = false) {
            override suspend fun favorites() = answer
            override suspend fun lookUpFavorite(key: FavoriteKey) = ServerHeart(key.id, "2026-01-01T00:00:00Z")
        }
        val wrapped = NaviampProviderActionController(RecordingPendingActions()) { 0L }.offlineCapable(provider, "source", scope = this)

        assertSame(answer, wrapped.favorites())
        assertEquals(
            ServerHeart("track", "2026-01-01T00:00:00Z"),
            wrapped.lookUpFavorite(FavoriteKey(FavoriteKind.Track, "track")),
        )
    }

    @Test
    fun offlineCapableProviderForwardsAlphabeticalLibraryOffsets() = runTest {
        val provider = RecordingProvider(failReports = false)
        val wrapped = NaviampProviderActionController(RecordingPendingActions()) { 0L }
            .offlineCapable(provider, "source", scope = this)

        val offset = wrapped.alphabeticalLibraryOffset(AlphabeticalLibraryKind.Tracks, 'S')

        assertEquals(123, offset)
        assertEquals(listOf(AlphabeticalLibraryKind.Tracks to 'S'), provider.alphabeticalOffsetRequests)
    }

    @Test
    fun offlineCapableProviderExposesTheRealProvidersDiscoveryCapabilities() = runTest {
        val provider = DiscoveryProvider()
        var offline = false
        val wrapped = NaviampProviderActionController(RecordingPendingActions()) { 0L }
            .offlineCapable(provider, "source", scope = this) { offline }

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
        val wrapped = NaviampProviderActionController(RecordingPendingActions()) { 0L }
            .offlineCapable(provider, "source", scope = this) { offline }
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
    fun aChangeMadeWhileTheOldOneIsSentWins() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer()
        val controller = NaviampProviderActionController(repository) { 0L }
        var offline = true
        val wrapped = controller.offlineCapable(server, "source", scope = this) { offline }
        wrapped.setTrackFavorite(TrackId("one"), true)
        offline = false
        val released = CompletableDeferred<Unit>()
        server.beforeLookUp = { released.await() }
        val run = launch(start = CoroutineStart.UNDISPATCHED) { controller.send("source", server) }

        val change = launch(start = CoroutineStart.UNDISPATCHED) { wrapped.setTrackFavorite(TrackId("one"), false) }
        runCurrent()
        assertEquals(listOf("look up one"), server.requests, "The same item waits")
        wrapped.setTrackFavorite(TrackId("other"), true)
        wrapped.setAlbumFavorite(AlbumId("one"), true)
        assertEquals(listOf("look up one", "track other true", "album one true"), server.requests, "Another item does not wait")

        released.complete(Unit)
        run.join()
        change.join()
        assertEquals(listOf("track one true", "track one false"), server.requests.drop(3))
        assertEquals(emptyList(), repository.pending)
        controller.send("source", server)
        assertEquals("track one false", server.requests.last())
    }

    @Test
    fun aDirectChangeRemovesTheStoredOne() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer()
        val controller = NaviampProviderActionController(repository) { 0L }
        var offline = true
        val wrapped = controller.offlineCapable(server, "source", scope = this) { offline }
        wrapped.setTrackFavorite(TrackId("one"), true)
        wrapped.setTrackFavorite(TrackId("other"), true)
        offline = false

        wrapped.setTrackFavorite(TrackId("one"), false)

        assertEquals(listOf("other"), repository.pending.map { it.entityId })
        server.requests.clear()
        controller.send("source", server)
        assertEquals(listOf("look up other", "track other true"), server.requests)
    }

    /** The stored one is out of date as soon as the user has changed the item again. */
    @Test
    fun aDirectChangeThatFailsReplacesTheStoredOne() = runTest {
        val failures = listOf(
            Failure(ProviderFailureKind.Connection), Failure(ProviderFailureKind.SignIn), Failure(ProviderFailureKind.Refused),
            CancellationException("The client was closed"),
        )
        for (failure in failures) {
            val repository = RecordingPendingActions()
            repository.enqueuePendingProviderAction("source", PendingActionTrackFavorite, "one", boolValue = true)
            val server = HeartServer().apply { failWith = failure }
            NaviampProviderActionController(repository) { 0L }.offlineCapable(server, "source", scope = this).setTrackFavorite(TrackId("one"), false)
            assertEquals(listOf<Boolean?>(false), repository.pending.map { it.boolValue }, "$failure")
        }
    }

    @Test
    fun anOfflineChangeNeverWaits() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer().apply { beforeLookUp = { awaitCancellation() } }
        val controller = NaviampProviderActionController(repository) { 0L }
        val wrapped = controller.offlineCapable(server, "source", scope = this) { true }
        wrapped.setTrackFavorite(TrackId("one"), true)
        val run = launch(start = CoroutineStart.UNDISPATCHED) { controller.send("source", server) }

        wrapped.setTrackFavorite(TrackId("one"), false)

        assertEquals(listOf<Boolean?>(false), repository.pending.map { it.boolValue })
        assertEquals(listOf("look up one"), server.requests)
        run.cancel()
    }

    @Test
    fun aDirectChangeOfAGoneItemFails() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer().apply { failWith = Failure(ProviderFailureKind.Gone) }
        val wrapped = NaviampProviderActionController(repository) { 0L }.offlineCapable(server, "source", scope = this)
        assertFailsWith<Failure> { wrapped.setArtistFavorite(ArtistId("one"), true) }
        assertEquals(emptyList(), repository.pending)
    }

    @Test
    fun aCancelledSendKeepsTheChange() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer().apply { beforeSending = { awaitCancellation() } }
        val controller = NaviampProviderActionController(repository) { 0L }
        controller.offlineCapable(server, "source", scope = this) { true }.setTrackFavorite(TrackId("one"), true)
        val run = launch(start = CoroutineStart.UNDISPATCHED) { controller.send("source", server) }
        run.cancel()
        run.join()
        val kept = repository.pending.single()
        assertEquals(0, kept.refusalCount)
        assertNull(kept.lastAttemptAtEpochMillis)

        server.beforeSending = {}
        controller.send("source", server)
        assertEquals("track one true", server.requests.last())
        assertEquals(emptyList(), repository.pending)
    }

    @Test
    fun aListenIsStoredWhileALongRunIsSending() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer()
        val controller = NaviampProviderActionController(repository) { 0L }
        controller.offlineCapable(server, "source", scope = this) { true }.setTrackFavorite(TrackId("slow"), true)
        val released = CompletableDeferred<Unit>()
        server.beforeLookUp = { released.await() }
        val run = launch(start = CoroutineStart.UNDISPATCHED) { controller.send("source", server) }
        val wrapped = controller.offlineCapable(server, "source", scope = this)

        // As in the real storage, reading and writing wait for their turn.
        repository.beforeUse = { yield() }
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { wrapped.submitListen(TrackId("waits"), 1) }
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) { wrapped.submitListen(TrackId("cancelled"), 2) }
        // The player observes the same play again before the first time was stored.
        val again = launch(start = CoroutineStart.UNDISPATCHED) { wrapped.submitListen(TrackId("waits"), 1) }
        cancelled.cancel()
        runCurrent()
        assertEquals(listOf("slow", "waits", "cancelled"), repository.pending.map { it.entityId })

        released.complete(Unit)
        listOf(run, waiting, cancelled, again).forEach { it.join() }
        controller.send("source", server)
        assertEquals(listOf("listen waits 1", "listen cancelled 2"), server.requests.filter { it.startsWith("listen") })
        assertEquals(emptyList(), repository.pending)
    }

    @Test
    fun aStorageErrorOnAnotherChangeDoesNotSendAListenTwice() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer()
        val wrapped = NaviampProviderActionController(repository) { 0L }.offlineCapable(server, "source", scope = this)
        repository.pending += pendingAction(id = 1, entityId = "older").copy(lastAttemptAtEpochMillis = 1)
        server.failListen = "older"
        repository.failPostponing = true

        val track = song("new")
        val reporting = NaviampListenReporting()
        listOf(0, 30, 40, 50).forEach { second ->
            reporting.observe(wrapped, track, PlaybackState.Playing, PlaybackProgress(second.toDouble(), 60.0), now = second * 1_000L)
            runCurrent()
        }

        assertEquals(listOf("listen new 0"), server.requests.filter { it.startsWith("listen new") })
        assertEquals(listOf("older"), repository.pending.map { it.entityId })
        assertEquals("None", reporting.diagnostics().toMap()["Last listen reporting failure"])
    }

    /** The player waits for each of its reports, so the next song's would not even be looked at. */
    @Test
    fun theNextListenIsStoredWhileARunIsSending() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer()
        val wrapped = NaviampProviderActionController(repository) { 0L }.offlineCapable(server, "source", scope = this)
        val released = CompletableDeferred<Unit>()
        server.beforeListen = { released.await() }
        val reporting = NaviampListenReporting()
        suspend fun play(id: String) = listOf(0, 30).forEach { second ->
            reporting.observe(wrapped, song(id), PlaybackState.Playing, PlaybackProgress(second.toDouble(), 60.0), now = second * 1_000L)
        }

        play("first")
        runCurrent()
        assertEquals(listOf("listen first 0"), server.requests, "Online, a listen is sent at once")
        listOf("second", "third", "fourth").forEach { play(it); runCurrent() }
        assertEquals(listOf("first", "second", "third", "fourth"), repository.pending.map { it.entityId })
        assertEquals(1, server.requests.size)

        repository.timesRead = 0
        released.complete(Unit)
        runCurrent()
        assertEquals(1, repository.timesRead, "One more run sends them all")
        assertEquals(listOf("first", "second", "third", "fourth").map { "listen $it 0" }, server.requests)
        assertEquals(emptyList(), repository.pending)
        // A run that is over makes no later listen wait.
        play("fifth")
        runCurrent()
        assertEquals("listen fifth 0", server.requests.last())
        assertEquals("None", reporting.diagnostics().toMap()["Last listen reporting failure"])
    }

    /** After a new sign-in the server would turn the old one's requests down. */
    @Test
    fun aWaitingRunSendsToTheNewestProvider() = runTest {
        val controller = NaviampProviderActionController(RecordingPendingActions()) { 0L }
        val released = CompletableDeferred<Unit>()
        val old = HeartServer().apply { beforeListen = { released.await() } }
        val new = HeartServer()
        for ((id, provider) in listOf("first" to old, "second" to old, "third" to new)) {
            controller.offlineCapable(provider, "source", scope = this).submitListen(TrackId(id), 1)
            runCurrent()
        }
        released.complete(Unit)
        runCurrent()
        assertEquals(listOf("listen first 1"), old.requests)
        assertEquals(listOf("listen second 1", "listen third 1"), new.requests)
    }

    @Test
    fun turningOfflineModeOnStopsWhatHasNotBegun() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer()
        var offline = false
        val wrapped = NaviampProviderActionController(repository) { 0L }.offlineCapable(server, "source", scope = this) { offline }
        val released = CompletableDeferred<Unit>()
        server.beforeListen = { released.await() }
        listOf("first", "second").forEach { wrapped.submitListen(TrackId(it), 1); runCurrent() }
        offline = true
        released.complete(Unit)
        runCurrent()
        assertEquals(listOf("listen first 1"), server.requests)
        assertEquals(listOf("second"), repository.pending.map { it.entityId })
    }

    @Test
    fun nothingIsSentBeforeTheHeartsOfEarlierVersionsAreSaved() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer()
        val converted = CompletableDeferred<Unit>()
        val controller = NaviampProviderActionController(repository, awaitSavedHearts = { converted.await() }) { 0L }
        repository.pending += pendingAction(id = 1, entityId = "older")
        val send = launch { controller.send("source", server) }
        controller.offlineCapable(server, "source", scope = this).submitListen(TrackId("new"), 1)
        runCurrent()
        assertEquals(emptyList(), server.requests)
        converted.complete(Unit)
        send.join()
        runCurrent()
        assertEquals(listOf("listen older 0", "listen new 1"), server.requests)
    }

    /** Only the listen that is on its way is still settled. */
    @Test
    fun aRunForAListenEndsWithTheApp() = runTest {
        val repository = RecordingPendingActions()
        val answered = CompletableDeferred<Unit>()
        val server = HeartServer().apply { beforeListen = { answered.await() } }
        val controller = NaviampProviderActionController(repository) { 0L }
        val app = CoroutineScope(coroutineContext + Job())
        val wrapped = controller.offlineCapable(server, "source", app)
        listOf("first", "second").forEach { wrapped.submitListen(TrackId(it), 1); runCurrent() }
        app.cancel()
        runCurrent()
        wrapped.submitListen(TrackId("third"), 1)
        runCurrent()
        answered.complete(Unit)
        runCurrent()
        assertEquals(listOf("listen first 1"), server.requests)
        assertEquals(listOf("second", "third"), repository.pending.map { it.entityId })

        // The run that waited does not keep later ones from starting.
        controller.offlineCapable(server, "source", scope = this).submitListen(TrackId("fourth"), 1)
        runCurrent()
        assertEquals(emptyList(), repository.pending)
    }

    @Test
    fun aRunForAListenSendsNothingMoreToADeletedServer() = runTest {
        val repository = RecordingPendingActions()
        val server = HeartServer()
        val wrapped = NaviampProviderActionController(repository) { 0L }.offlineCapable(server, "source", scope = this)
        repository.pending += pendingAction(id = 1, entityId = "older")
        // Storage deletes the changes together with their server.
        server.beforeListen = { repository.pending.clear() }
        wrapped.submitListen(TrackId("new"), 1)
        runCurrent()
        assertEquals(listOf("listen older 0"), server.requests)
    }

    @Test
    fun onlyTheStoredChangesOfTheServerAreSent() = runTest {
        val repository = RecordingPendingActions().apply {
            pending += pendingAction(id = 1, entityId = "current")
            pending += pendingAction(id = 2, entityId = "other", sourceId = "other-source")
        }
        val provider = RecordingProvider(failReports = false)
        NaviampProviderActionController(repository) { 0L }.send("source", provider)
        assertEquals(listOf("current"), provider.nowPlayingReports)
        assertEquals(listOf(2L), repository.pending.map { it.id })
    }
}

internal class RecordingPendingActions : PendingProviderActionRepository {
    val enqueued = mutableListOf<String>()
    val pending = mutableListOf<PendingProviderAction>()
    /** Runs before each use, as the real storage waits for its turn. */
    var beforeUse: suspend () -> Unit = {}
    var failPostponing = false
    var timesRead = 0

    override suspend fun enqueuePendingProviderAction(
        sourceId: String,
        actionType: String,
        entityId: String,
        boolValue: Boolean?,
        longValue: Long?,
        replaceMatchingEntityAction: Boolean,
    ) {
        beforeUse()
        if (replaceMatchingEntityAction) deletePendingProviderActions(sourceId, actionType, entityId)
        enqueued += "$sourceId:$actionType:$entityId:$boolValue:$replaceMatchingEntityAction"
        pending += PendingProviderAction((pending.maxOfOrNull { it.id } ?: 0L) + 1,
            sourceId, actionType, entityId, boolValue, longValue, createdAtEpochMillis = 0)
    }

    override suspend fun pendingProviderActions(sourceId: String): List<PendingProviderAction> {
        timesRead++
        beforeUse()
        return pending.filter { it.sourceId == sourceId }.sortedWith(
            compareBy({ it.lastAttemptAtEpochMillis ?: -1L }, { it.actionType == PendingActionSubmitListen }),
        )
    }

    override suspend fun pendingProviderAction(id: Long) = pending.firstOrNull { it.id == id }

    override suspend fun deletePendingProviderAction(id: Long) {
        pending.removeAll { it.id == id }
    }

    override suspend fun deletePendingProviderActions(sourceId: String, actionType: String, entityId: String) {
        pending.removeAll { it.sourceId == sourceId && it.actionType == actionType && it.entityId == entityId }
    }

    override suspend fun settlePendingProviderAction(id: Long, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges {
        deletePendingProviderAction(id)
        return FavoriteChanges.None
    }

    override suspend fun postponePendingProviderAction(id: Long) {
        check(!failPostponing) { "The storage is unavailable" }
        val index = pending.indexOfFirst { it.id == id }
        if (index >= 0) pending[index] = pending[index].copy(lastAttemptAtEpochMillis = 1)
    }

    override suspend fun refusePendingProviderAction(id: Long, nextTryAtEpochMillis: Long) = error("Not used")
}

private class Failure(override val failureKind: ProviderFailureKind) : Exception(), ProviderFailure

private class HeartServer : RecordingProvider(failReports = false) {
    override val capabilities = ProviderCapabilities(false, false, false, false, false, supportsPlayReporting = true, supportsListenSubmission = true)
    val requests = mutableListOf<String>()
    private val hearts = mutableSetOf<FavoriteKey>()
    var failWith: Exception? = null
    var failListen: String? = null
    var beforeLookUp: suspend () -> Unit = {}
    var beforeSending: suspend () -> Unit = {}
    var beforeListen: suspend () -> Unit = {}

    override suspend fun lookUpFavorite(key: FavoriteKey): ServerHeart {
        requests += "look up ${key.id}"
        beforeLookUp()
        return ServerHeart(key.id, "2026-01-01T00:00:00Z".takeIf { key in hearts })
    }

    override suspend fun setTrackFavorite(trackId: TrackId, favorite: Boolean) = set(FavoriteKey(FavoriteKind.Track, trackId.value), favorite)
    override suspend fun setArtistFavorite(artistId: ArtistId, favorite: Boolean) = set(FavoriteKey(FavoriteKind.Artist, artistId.value), favorite)
    override suspend fun setAlbumFavorite(albumId: AlbumId, favorite: Boolean) = set(FavoriteKey(FavoriteKind.Album, albumId.value), favorite)

    private suspend fun set(key: FavoriteKey, favorite: Boolean) {
        requests += "${key.kind.stored} ${key.id} $favorite"
        beforeSending()
        failWith?.let { throw it }
        if (favorite) hearts += key else hearts -= key
    }

    override suspend fun submitListen(trackId: TrackId, startedAtEpochMillis: Long) {
        requests += "listen ${trackId.value} $startedAtEpochMillis"
        beforeListen()
        if (trackId.value == failListen) throw Failure(ProviderFailureKind.Connection)
    }
}

private fun song(id: String) = Track(id = TrackId(id), title = id, artistName = "Artist", albumTitle = null, durationSeconds = 60,
    coverArtId = null, audioInfo = null, replayGain = null)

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
