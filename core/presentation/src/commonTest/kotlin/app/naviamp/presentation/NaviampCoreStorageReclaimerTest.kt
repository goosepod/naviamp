package app.naviamp.presentation

import app.naviamp.app.NaviampConnectionAttemptPlan
import app.naviamp.app.NaviampLivePlaybackState
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.ui.NowPlayingUi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreStorageReclaimerTest {
    private val playback = MutableStateFlow(NaviampLivePlaybackState())
    private val downloading = MutableStateFlow(false)
    private val librarySyncs = MutableStateFlow(0)
    private val state = MutableStateFlow(NaviampCoreState())
    private val idleWhenCalled = mutableListOf<Boolean>()
    private var result: () -> Boolean = { true }
    private var conversions = 0
    private var convert: suspend () -> Unit = {}
    private val convertSavedLibrary: suspend () -> Unit = { conversions++; convert() }
    private var cleanups = 0
    private var cleanUp: () -> Unit = {}
    private val removeLeftovers: suspend () -> Unit = { cleanups++; cleanUp() }
    private val restore = Job()
    private val reclaimer = NaviampCoreStorageReclaimer(playback, downloading, librarySyncs, state, convertSavedLibrary, removeLeftovers) { isIdle ->
        idleWhenCalled += isIdle()
        result()
    }

    @Test
    fun removesLeftoversOnceAfterTheRestoreHasEndedHoweverItEnded() = runTest {
        reclaimer.start(backgroundScope, after = restore)
        reclaimer.start(backgroundScope, after = restore)
        wait(10 * QuietMillis)
        assertEquals(0, cleanups)
        assertEquals(0, idleWhenCalled.size)

        restore.cancel()
        runCurrent()
        assertEquals(1, cleanups)
        wait(10 * QuietMillis)
        assertEquals(1, cleanups)
        assertEquals(1, idleWhenCalled.size)
    }

    @Test
    fun convertsTheSavedLibraryOnceWithoutWaitingForTheRestoreAndBeforeTheCleanup() = runTest {
        val converted = Job()
        convert = { converted.join() }
        reclaimer.start(backgroundScope, after = restore)
        reclaimer.start(backgroundScope, after = restore)
        runCurrent()
        assertEquals(1, conversions)

        restore.complete()
        runCurrent()
        assertEquals(0, cleanups)

        converted.complete()
        runCurrent()
        assertEquals(1, cleanups)
        assertEquals(1, conversions)
    }

    @Test
    fun aFailedConversionIsNotShownOrRepeatedAndTheCleanupStillRuns() = runTest {
        convert = { error("database or disk is full") }
        start()

        wait(10 * QuietMillis)

        assertEquals(1, conversions)
        assertEquals(1, cleanups)
        assertEquals(1, idleWhenCalled.size)
    }

    @Test
    fun aStartWithoutASavedServerRemovesLeftoversToo() = runTest {
        val core = core(NaviampCoreInitialState()) { error("There is no server to connect to") }

        core.startRuntimeServices()
        runCurrent()

        assertEquals(1, cleanups)
        core.close()
    }

    @Test
    fun closingWhileTheFirstConnectionIsRestoredRemovesNothing() = runTest {
        val saved = NaviampCoreSavedConnectionRecord("saved", "Saved", "https://example.test", "user")
        val core = core(NaviampCoreInitialState(connectionInventory = NaviampCoreConnectionInventory(listOf(saved), "saved"))) {
            awaitCancellation()
        }

        core.startRuntimeServices()
        runCurrent()
        assertEquals(1, conversions)
        assertEquals(0, cleanups)
        core.close()
        runCurrent()

        assertEquals(0, cleanups)
    }

    @Test
    fun aFailedCleanupIsNotShownOrRepeatedAndSpaceIsStillReclaimed() = runTest {
        cleanUp = { error("database or disk is full") }
        start()

        wait(10 * QuietMillis)

        assertEquals(1, cleanups)
        assertEquals(1, idleWhenCalled.size)
    }

    @Test
    fun reclaimsOnceAfterAQuietMinute() = runTest {
        start()
        wait(QuietMillis - 1)
        assertEquals(0, idleWhenCalled.size)

        wait(1)
        reclaimer.start(backgroundScope, after = restore)
        wait(10 * QuietMillis)

        assertEquals(listOf(true), idleWhenCalled)
    }

    @Test
    fun playingLoadingDownloadingOrSyncingStartsTheWaitAgain() = runTest {
        val busy = listOf(
            { on: Boolean -> play(if (on) PlaybackState.Playing else PlaybackState.Paused) },
            { on: Boolean -> play(if (on) PlaybackState.Loading else PlaybackState.Stopped) },
            { on: Boolean -> downloading.value = on },
            { on: Boolean -> librarySyncs.value = if (on) 1 else 0 },
            { on: Boolean -> playOnAnotherDevice(on) },
        )
        start()
        busy.forEach { change ->
            wait(QuietMillis - 1)
            change(true)
            wait(10 * QuietMillis)
            assertEquals(0, idleWhenCalled.size)
            change(false)
            runCurrent()
        }
        wait(QuietMillis - 1)
        assertEquals(0, idleWhenCalled.size)

        wait(1)
        assertEquals(1, idleWhenCalled.size)
    }

    @Test
    fun waitsForAnotherQuietMinuteWhenItWasBusyAfterAll() = runTest {
        result = { idleWhenCalled.size == 2 }
        start()
        wait(QuietMillis)
        assertEquals(1, idleWhenCalled.size)

        wait(QuietMillis - 1)
        assertEquals(1, idleWhenCalled.size)
        wait(1)
        assertEquals(2, idleWhenCalled.size)
    }

    @Test
    fun theCheckItPassesOnFollowsTheApp() = runTest {
        lateinit var isIdle: () -> Boolean
        NaviampCoreStorageReclaimer(playback, downloading, librarySyncs, state, convertSavedLibrary, removeLeftovers) { isIdle = it; true }.start(backgroundScope, restore)
        restore.complete()
        wait(QuietMillis)
        assertTrue(isIdle())

        downloading.value = true
        assertFalse(isIdle())
        downloading.value = false
        librarySyncs.value = 2
        assertFalse(isIdle())
        librarySyncs.value = 0
        playOnAnotherDevice(true)
        assertFalse(isIdle())
        playOnAnotherDevice(false)
        assertTrue(isIdle())
        play(PlaybackState.Playing)
        assertFalse(isIdle())
    }

    @Test
    fun aFailureIsNotShownOrRepeated() = runTest {
        result = { error("database or disk is full") }
        start()

        wait(10 * QuietMillis)

        assertEquals(1, idleWhenCalled.size)
    }

    private fun TestScope.core(initialState: NaviampCoreInitialState, connect: suspend () -> NaviampCoreConnectedSession): NaviampCore {
        val defaults = fakeCoreServices(FakeCoreMediaProvider())
        return NaviampCore.create(
            backgroundScope,
            defaults.copy(
                connection = object : NaviampCoreProviderSessionPort by defaults.connection {
                    override suspend fun connect(request: NaviampCoreConnectionRequest, plan: NaviampConnectionAttemptPlan) = connect()
                },
                settings = defaults.settings.copy(convertSavedLibrary = convertSavedLibrary, removeStorageLeftovers = removeLeftovers),
            ),
            initialState,
        )
    }

    private fun play(state: PlaybackState) {
        playback.value = playback.value.copy(playbackState = state)
    }

    private fun playOnAnotherDevice(playing: Boolean) {
        val shell = state.value.shell
        val remote = NowPlayingUi(title = "Song", subtitle = "Artist", isPlaying = playing)
        state.value = state.value.copy(shell = shell.copy(connect = shell.connect.copy(remoteNowPlaying = remote)))
    }

    private fun TestScope.start() {
        restore.complete()
        reclaimer.start(backgroundScope, after = restore)
        runCurrent()
    }

    private fun TestScope.wait(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }
}
