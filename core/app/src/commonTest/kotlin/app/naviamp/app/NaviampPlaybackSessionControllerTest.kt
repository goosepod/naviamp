package app.naviamp.app

import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.PlaybackSessionRepository
import app.naviamp.domain.cache.PlaybackSessionRepositoryPerformance
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.settings.PlaybackSessionRestorePlan
import app.naviamp.domain.settings.PlaybackSessionSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampPlaybackSessionControllerTest {
    private val repository = RecordingPlaybackSessionRepository()

    @Test
    fun savingReturnsWhileTheDatabaseIsBusy() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        repository.isBusy = CompletableDeferred()

        assertTrue(controller.save("one", 1.0))
        runCurrent()
        assertTrue(controller.save("one", 2.0))

        assertEquals(emptyList(), repository.saved)
        assertEquals(2.0, controller.load("source")?.positionSeconds, "What is read includes what waits")
        repository.isBusy?.complete(Unit)
        controller.awaitSaved()
        assertEquals(2.0, repository.sessions["source"]?.positionSeconds)
    }

    @Test
    fun onlyTheNewestWaitingSessionIsWritten() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        repository.isBusy = CompletableDeferred()
        controller.save("one", 1.0)
        runCurrent()

        controller.save("other", 5.0, sourceId = "other")
        for (position in 2..9) controller.save("one", position.toDouble())
        repository.isBusy?.complete(Unit)
        controller.awaitSaved()

        assertEquals(
            listOf("source" to 1.0, "other" to 5.0, "source" to 9.0), repository.saved.map { it.first to it.second?.positionSeconds },
        )
        assertEquals("other", repository.sessions["other"]?.currentTrack()?.id?.value)
    }

    @Test
    fun clearingWinsOverAnEarlierSave() = runTest {
        for (isBeingWritten in listOf(false, true)) {
            val controller = NaviampPlaybackSessionController(repository, backgroundScope)
            val busy = CompletableDeferred<Unit>().also { repository.isBusy = it }
            controller.save("one", 1.0)
            if (isBeingWritten) runCurrent()

            controller.clear("source")
            assertNull(controller.load("source"))
            busy.complete(Unit)
            controller.awaitSaved()

            assertNull(repository.sessions["source"])
            assertNull(controller.load("source"))
        }
    }

    @Test
    fun aSaveAfterClearingKeepsNothingOfTheClearedSession() = runTest {
        repository.sessions["source"] = session("one", 40.0).copy(nowPlayingOpen = true)
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)

        controller.clear("source")
        controller.save("one", position = null)
        controller.awaitSaved()

        assertEquals(session("one", null), repository.sessions["source"])
    }

    @Test
    fun aFailedSaveIsTriedWithTheNextProgress() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        repository.failure = IllegalStateException("disk full")
        assertTrue(controller.save("one", 1.0, force = false, nowMillis = 10_000L))
        runCurrent()
        assertEquals(1.0, controller.load("source")?.positionSeconds)

        repository.failure = null
        assertTrue(controller.save("one", 2.0, force = false, nowMillis = 10_001L), "A failed save does not throttle")
        controller.awaitSaved()
        assertEquals(2.0, repository.sessions["source"]?.positionSeconds)
        assertFalse(controller.save("one", 3.0, force = false, nowMillis = 10_002L))
    }

    @Test
    fun waitingForTheSavesTriesAFailedOneOnceMore() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        repository.failure = IllegalStateException("disk full")
        controller.save("one", 1.0)
        runCurrent()
        controller.awaitSaved()
        assertNull(repository.sessions["source"])

        repository.failure = null
        controller.awaitSaved()
        assertEquals(1.0, repository.sessions["source"]?.positionSeconds)
    }

    @Test
    fun aSaveBeforeTheFirstLoadKeepsWhetherNowPlayingWasOpen() = runTest {
        repository.sessions["source"] = session("one", 40.0).copy(nowPlayingOpen = true)
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)

        controller.save("two", 1.0)
        controller.awaitSaved()

        assertEquals(session("two", 1.0).copy(nowPlayingOpen = true), repository.sessions["source"])
    }

    @Test
    fun anUnknownPositionStaysThatOfTheSameTrack() = runTest {
        repository.sessions["source"] = session("one", 40.0)
        for (waits in listOf(false, true)) {
            val controller = NaviampPlaybackSessionController(repository, backgroundScope)
            controller.save("one", position = null)
            controller.awaitSaved()
            assertEquals(40.0, repository.sessions["source"]?.positionSeconds)

            controller.save("two", 7.0)
            if (!waits) controller.awaitSaved()
            controller.save("two", position = null)
            if (!waits) controller.awaitSaved()
            assertEquals(7.0, controller.load("source")?.positionSeconds)
            controller.save("one", position = null)
            controller.awaitSaved()
            assertEquals(session("one", null), repository.sessions["source"])
            repository.sessions["source"] = session("one", 40.0)
        }
    }

    @Test
    fun awaitSavedCanBeGivenUpWhileTheDatabaseIsBusy() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        repository.isBusy = CompletableDeferred()
        controller.save("one", 1.0)

        assertNull(withTimeoutOrNull(3_000) { controller.awaitSaved() })

        assertEquals(3_000, currentTime)
        repository.isBusy?.complete(Unit)
        controller.awaitSaved()
        assertEquals(1.0, repository.sessions["source"]?.positionSeconds)
    }

    @Test
    fun aSaveThatWaitsIsWrittenAfterItsPageCloses() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        repository.isBusy = CompletableDeferred()
        val page = launch { controller.save("one", 1.0) }
        page.join()

        repository.isBusy?.complete(Unit)
        runCurrent()
        assertEquals(1.0, repository.sessions["source"]?.positionSeconds)
    }

    @Test
    fun aReadThatASaveOvertakesShowsTheSave() = runTest {
        repository.sessions["source"] = session("one", 40.0)
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        val read = CompletableDeferred<Unit>().also { repository.readIsBusy = it }
        val loaded = async { controller.load("source") }
        runCurrent()
        repository.readIsBusy = null
        controller.save("two", 2.0)
        controller.awaitSaved()
        read.complete(Unit)

        assertEquals(session("two", 2.0), loaded.await())
        assertEquals(session("two", 2.0), controller.load("source"))
    }

    @Test
    fun exposesSharedSessionPersistencePerformanceDiagnostics() = runTest {
        repository.performance = PlaybackSessionRepositoryPerformance(
            readMillis = 1.25,
            decodeMillis = 2.5,
            encodeMillis = 3.75,
            writeMillis = 4.0,
            payloadCharacters = 12_345,
        )
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        controller.load("source")
        controller.save("current", 0.0)
        assertFalse("Session plan total" in controller.performanceDiagnostics().toMap(), "The queue is converted in the background")
        controller.awaitSaved()

        val diagnostics = controller.performanceDiagnostics().toMap()

        assertEquals("1.25 ms", diagnostics["Session database read"])
        assertEquals("2.5 ms", diagnostics["Session JSON decode"])
        assertEquals("3.75 ms", diagnostics["Session JSON encode"])
        assertEquals("4.0 ms", diagnostics["Session database write"])
        assertEquals("12345", diagnostics["Session payload characters"])
        assertEquals("Database", diagnostics["Session load source"])
        assertTrue(diagnostics.containsKey("Session load total"))
        assertTrue(diagnostics.containsKey("Session plan total"))
        assertTrue(diagnostics.containsKey("Session save total"))
    }

    @Test
    fun persistsAndRestoresTrackSessionWithinSourceScope() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        controller.save("one", 42.0)
        controller.awaitSaved()

        assertEquals("source", repository.saved.single().first)
        for (restarted in listOf(controller, NaviampPlaybackSessionController(repository, backgroundScope))) {
            val restorePlan = assertIs<PlaybackSessionRestorePlan.TrackSession>(restarted.restorePlan("source"))
            assertEquals("one", restorePlan.currentTrack.id.value)
            assertEquals(queue("one"), restorePlan.playbackQueue)
            assertEquals(42.0, restorePlan.restoredStartPositionSeconds)
            assertEquals(PlaybackSessionRestorePlan.None, restarted.restorePlan("other"))
        }
    }

    @Test
    fun reusesLoadedSessionInsteadOfParsingTheQueueForEverySave() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        for (position in 1..3) {
            controller.save("one", position.toDouble())
            controller.awaitSaved()
        }
        controller.load("source")

        assertEquals(1, repository.loadCount)
        assertEquals("Memory", controller.performanceDiagnostics().toMap()["Session load source"])
    }

    @Test
    fun missingPlaybackTargetDoesNotOverwriteExistingSession() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)
        controller.save("one", 1.0)

        val nothing = NaviampPlaybackSessionSaveRequest("source", null, null, PlaybackQueue(), null)
        assertFalse(controller.planAndSaveThrottled(nothing, force = true, nowMillis = 1L, saveIntervalMillis = 1L))
        controller.awaitSaved()

        assertEquals(session("one", 1.0), repository.sessions["source"])
    }

    @Test
    fun nowPlayingVisibilitySurvivesLaterPlaybackSessionSaves() = runTest {
        repository.sessions["source"] = session("current", null)
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)

        controller.updateNowPlayingOpen(open = true, sourceId = "source")
        controller.awaitSaved()
        assertEquals(session("current", null).copy(nowPlayingOpen = true), repository.sessions["source"])
        controller.updateNowPlayingOpen(open = true, sourceId = "source")
        controller.awaitSaved()
        assertEquals(1, repository.saved.size)

        controller.save("current", 12.0)
        controller.awaitSaved()
        assertEquals(session("current", 12.0).copy(nowPlayingOpen = true), repository.sessions["source"])
    }

    @Test
    fun visibilityUpdateRequiresAnExistingPlaybackSession() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)

        controller.updateNowPlayingOpen(open = true, sourceId = "source")
        controller.awaitSaved()

        assertNull(controller.load("source"))
        assertEquals(emptyList(), repository.saved)
    }

    @Test
    fun timedSaveGateIsSharedAndForceBypassesItsInterval() = runTest {
        val controller = NaviampPlaybackSessionController(repository, backgroundScope)

        assertTrue(controller.save("one", 12.0, force = false, nowMillis = 10_000L))
        assertFalse(controller.save("one", 12.5, force = false, nowMillis = 10_500L))
        controller.awaitSaved()
        assertTrue(controller.save("one", 13.0, force = true, nowMillis = 10_500L))
        controller.awaitSaved()

        assertEquals(listOf<Double?>(12.0, 13.0), repository.saved.map { it.second?.positionSeconds })
    }

    private fun NaviampPlaybackSessionController.save(
        track: String,
        position: Double?,
        sourceId: String = "source",
        force: Boolean = true,
        nowMillis: Long = 10_000L,
    ): Boolean = planAndSaveThrottled(
        NaviampPlaybackSessionSaveRequest(
            sourceId = sourceId,
            station = null,
            currentTrack = track(track),
            playbackQueue = queue(track),
            progressPositionSeconds = position,
        ),
        force = force,
        nowMillis = nowMillis,
        saveIntervalMillis = 1_000L,
    )

    private fun session(track: String, position: Double?) =
        PlaybackSessionSettings.fromTracks(queue(track).tracks, currentIndex = 0, positionSeconds = position)!!

    private fun queue(track: String) = PlaybackQueue(listOf(track(track), track("last")), currentIndex = 0)

    private fun track(id: String) = Track(
        id = TrackId(id),
        title = "Track $id",
        artistName = "Artist",
        albumTitle = "Album",
        durationSeconds = 180,
        coverArtId = null,
        audioInfo = null,
        replayGain = null,
    )
}

private class RecordingPlaybackSessionRepository : PlaybackSessionRepository {
    val sessions = mutableMapOf<String?, PlaybackSessionSettings?>()
    val saved = mutableListOf<Pair<String?, PlaybackSessionSettings?>>()
    var performance = PlaybackSessionRepositoryPerformance()
    var loadCount = 0
    var failure: Exception? = null

    /** Writes wait until it is completed. */
    var isBusy: CompletableDeferred<Unit>? = null
    var readIsBusy: CompletableDeferred<Unit>? = null

    override suspend fun loadPlaybackSession(sourceId: String?): PlaybackSessionSettings? {
        loadCount += 1
        return sessions[sourceId].also { readIsBusy?.await() }
    }

    override suspend fun savePlaybackSession(session: PlaybackSessionSettings?, sourceId: String?) {
        isBusy?.await()
        failure?.let { throw it }
        saved += sourceId to session
        sessions[sourceId] = session
    }

    override fun performanceSnapshot(): PlaybackSessionRepositoryPerformance = performance
}
