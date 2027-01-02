package app.naviamp.presentation

import app.naviamp.app.NaviampConnectionAttemptPlan
import app.naviamp.app.NaviampPlaybackSessionController
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.PlaybackSessionRepository
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.settings.PlaybackSessionSettings
import app.naviamp.ui.NaviampLibraryView
import app.naviamp.ui.NaviampSavedConnectionUi
import app.naviamp.ui.SharedRoute
import app.naviamp.ui.SharedTrackRowAction
import app.naviamp.ui.SharedTrackRowActionRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** The saved session is read in the background, so anything can happen before it is there. */
@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreSessionRestoreTest {
    @Test
    fun theSavedSessionComesBackWithNowPlayingAfterOneRead() = runTest {
        val app = App(this)
        runCurrent()

        app.assertRestoredOnce()
        assertEquals(1, app.reads)
    }

    @Test
    fun aTrackStartedWhileTheSavedSessionIsReadKeepsPlaying() = startedWhileReadingKeepsPlaying { playFromPhone() }

    @Test
    fun aQueueStartedInTheCarWhileTheSavedSessionIsReadKeepsPlaying() = startedWhileReadingKeepsPlaying { playFromCar() }

    private fun startedWhileReadingKeepsPlaying(start: suspend App.() -> Unit) = runTest {
        val app = App(this)
        val read = app.holdReads()
        runCurrent()
        assertEquals("alice", app.sourceId)

        app.start()
        app.openLibrary()
        read.complete(Unit)
        runCurrent()

        app.assertKeepsPlayingWhatStarted()
    }

    /** The main thread may handle the tap before it gets to anything that the switch has started. */
    @Test
    fun aQueueStartedRightAfterASwitchKeepsPlaying() = runTest {
        val app = App(this)
        runCurrent()
        val read = app.holdReads()
        app.effects.restoredQueues = 0

        app.switchTo("bob")
        app.playFromCar()
        app.openLibrary()
        runCurrent()
        read.complete(Unit)
        runCurrent()

        app.assertKeepsPlayingWhatStarted()
    }

    /** Android Auto, an edited password and the end of an outage connect again and keep what plays. */
    @Test
    fun aReconnectWhileTheSavedSessionIsReadKeepsTheRestore() = runTest {
        val app = App(this)
        val read = app.holdReads()
        runCurrent()

        app.select("alice", reconnect = true)
        assertEquals(2, app.connects)
        read.complete(Unit)
        runCurrent()

        app.assertRestoredOnce()
        assertEquals(1, app.reads)
    }

    @Test
    fun theEndOfAnOutageWhileTheSavedSessionIsReadKeepsTheRestore() = runTest {
        val app = App(this)
        app.isReachable = false
        val read = app.holdReads()
        runCurrent()
        assertTrue(app.isOffline)

        app.startRecovery()
        app.isReachable = true
        advanceTimeBy(10_000)
        runCurrent()
        assertFalse(app.isOffline)
        read.complete(Unit)
        runCurrent()

        app.assertRestoredOnce()
        assertEquals(1, app.reads)
    }

    @Test
    fun aQueueStartedBeforeAReconnectKeepsPlaying() = startedWhileReadingKeepsPlaying { playFromCar(); select("alice", reconnect = true) }

    @Test
    fun selectingAnotherServerEndsTheRestoreOfTheFirst() = runTest {
        val app = App(this)
        val read = app.holdReads()
        runCurrent()

        app.select("bob")
        read.complete(Unit)
        runCurrent()

        assertEquals("bob", app.sourceId)
        assertEquals(1, app.effects.restoredQueues)
        assertEquals(listOf<String?>("alice"), app.cancelledReads.toList())
    }

    @Test
    fun whatPlaysAfterARestoreStoppedWhileReadingIsSaved() = whatPlaysAfterAStoppedRestoreIsSaved { runCurrent() }

    @Test
    fun whatPlaysAfterARestoreStoppedAtOnceIsSaved() = whatPlaysAfterAStoppedRestoreIsSaved {}

    /** Deleting the shown server stops its restore. When the deletion fails, the server stays and plays on. */
    private fun whatPlaysAfterAStoppedRestoreIsSaved(beforeStopping: TestScope.() -> Unit) = runTest {
        val app = App(this)
        runCurrent()
        val read = app.holdReads()

        app.switchTo("bob")
        beforeStopping()
        app.failToDelete("bob")
        runCurrent()
        read.complete(Unit)
        runCurrent()
        assertEquals("bob", app.sourceId)
        app.playFromCar()
        runCurrent()

        assertEquals("core-track", app.saved.getValue("bob")?.currentTrack()?.id?.value)
    }

    /** Two saved servers, each with a session in which Now Playing was open. The app connects to Alice's when it starts. */
    private class App(scope: TestScope) {
        private val provider = FakeCoreMediaProvider()
        private val records = listOf("alice", "bob").map { NaviampCoreSavedConnectionRecord(it, it, "https://$it.example", it) }
        private var readIsHeld: CompletableDeferred<Unit>? = null
        private val savedTrack = provider.track.copy(id = TrackId("saved"))
        val saved = records.associateTo(mutableMapOf<String?, PlaybackSessionSettings?>()) { server ->
            server.id to assertNotNull(PlaybackSessionSettings.fromTracks(listOf(savedTrack), 0)).copy(nowPlayingOpen = true)
        }
        var reads = 0
        val cancelledReads = mutableListOf<String?>()
        var connects = 0
        var isReachable = true
        val effects = Effects()
        private val defaults = fakeCoreServices(provider, effects)
        private val connection = object : NaviampCoreProviderSessionPort by defaults.connection {
            override suspend fun connect(request: NaviampCoreConnectionRequest, plan: NaviampConnectionAttemptPlan): NaviampCoreConnectedSession {
                connects += 1
                if (!isReachable) error("Connection refused")
                val id = (request as NaviampCoreConnectionRequest.Saved).id
                return NaviampCoreConnectedSession(id, id, inventory = NaviampCoreConnectionInventory(records, id))
            }

            override suspend fun deleteConnection(id: String): NaviampCoreConnectionInventory = error("disk full")
        }
        private val sessions = NaviampPlaybackSessionController(object : PlaybackSessionRepository {
            override suspend fun loadPlaybackSession(sourceId: String?): PlaybackSessionSettings? {
                reads += 1
                try {
                    readIsHeld?.await()
                } catch (cancelled: CancellationException) {
                    cancelledReads += sourceId
                    throw cancelled
                }
                return saved[sourceId]
            }

            override suspend fun savePlaybackSession(session: PlaybackSessionSettings?, sourceId: String?) {
                saved[sourceId] = session
            }
        }, scope.backgroundScope)
        private val core = NaviampCore.create(
            scope.backgroundScope,
            defaults.copy(connection = connection, playback = defaults.playback.copy(effects = effects, sessions = sessions)),
            NaviampCoreInitialState(connectionInventory = NaviampCoreConnectionInventory(records, "alice")),
            onAsyncFailure = { _, _ -> },
        )
        val sourceId get() = core.state.value.shell.connectionSettings.currentSourceId
        val shownTrack get() = core.state.value.shell.nowPlaying?.id
        val isOffline get() = core.state.value.isOffline()
        val nowPlayingOpen get() = core.state.value.shell.shellChrome.nowPlayingOpen

        fun holdReads() = CompletableDeferred<Unit>().also { readIsHeld = it }

        suspend fun switchTo(id: String) { core.execute(NaviampCoreCommand.Connection.SwitchAccount(connection(id))) }

        fun startRecovery() = core.startRuntimeServices()

        suspend fun select(id: String, reconnect: Boolean = false) {
            assertEquals(NaviampCoreCommandResult.SavedSourceSelected(true),
                core.execute(NaviampCoreCommand.Connection.SelectSavedSource(id, reconnect)))
        }

        suspend fun failToDelete(id: String) { core.execute(NaviampCoreCommand.Connection.Delete(connection(id))) }

        suspend fun playFromPhone() {
            core.execute(NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Songs))
            val song = core.state.value.shell.library.songs.tracks.single()
            core.execute(NaviampCoreCommand.Library.TrackAction(SharedTrackRowActionRequest(song, SharedTrackRowAction.Select)))
        }

        suspend fun playFromCar() {
            val playlist = core.vehicleCollections.load(NaviampVehicleCollectionReference(
                NaviampVehicleCollectionKind.Playlist, provider.playlist.id, provider.playlist.name))
            assertTrue(playlist.play())
        }

        /** Leaves Now Playing, which every start opens. */
        suspend fun openLibrary() { core.execute(NaviampCoreCommand.Navigation.SelectRoute(SharedRoute.Library)) }

        fun assertRestoredOnce() {
            assertEquals("saved", shownTrack)
            assertTrue(nowPlayingOpen)
            assertEquals(1, effects.restoredQueues)
        }

        fun assertKeepsPlayingWhatStarted() {
            assertEquals(listOf("core-track"), effects.selections.map { it.current?.id?.value })
            assertEquals(0, effects.restoredQueues)
            assertEquals("core-track", shownTrack)
            assertFalse(nowPlayingOpen)
            assertEquals("core-track", saved.getValue(sourceId)?.currentTrack()?.id?.value)
        }

        private fun connection(id: String) = NaviampSavedConnectionUi(id, id, "https://$id.example", id)
    }

    private class Effects(private val fake: FakeCorePlaybackEffects = FakeCorePlaybackEffects()) : NaviampCorePlaybackEffectPort by fake {
        val selections get() = fake.selections
        var restoredQueues = 0
        override fun restoreQueue(queue: PlaybackQueue, startPositionSeconds: Double?) { restoredQueues += 1 }
    }
}
