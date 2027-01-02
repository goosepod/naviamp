package app.naviamp.presentation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.provider.MediaProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation

@OptIn(ExperimentalTestApi::class)
class NaviampFavoriteSyncEffectTest {
    /** On iOS no frame comes any more once the app has left the screen, although it may go on playing. */
    @Test
    fun theLoopRunsOnlyOnScreenAndNeedsNoFrameToStop() = runComposeUiTest {
        var started = 0
        var running = 0
        val server = object : MediaProvider by NowPlayingTestProvider() {
            override suspend fun favorites(): FavoritesAnswer {
                started++
                running++
                try { awaitCancellation() } finally { running-- }
            }
        }
        val defaults = fakeCoreServices(server)
        val core = NaviampCore.create(CoroutineScope(Dispatchers.Unconfined), defaults.copy(content = defaults.content.copy(
            libraryIndex = CatalogIndexRepository().apply { favorites = FakeSavedLibrary() })), NaviampCoreInitialState().withSource("source"))
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) { NaviampFavoriteSyncEffect(core) } }
        waitForIdle()
        assertEquals(0 to 0, started to running)
        runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        waitForIdle()
        assertEquals(1 to 1, started to running)
        mainClock.autoAdvance = false
        val frames = mainClock.currentTime

        fun switchTo(state: Lifecycle.State): Pair<Int, Int> {
            runOnUiThread { owner.lifecycle.currentState = state }
            mainClock.scheduler.runCurrent()
            return started to running
        }

        // Without the focus it is still on screen.
        assertEquals(1 to 1, switchTo(Lifecycle.State.RESUMED))
        assertEquals(1 to 1, switchTo(Lifecycle.State.STARTED))
        assertEquals(1 to 0, switchTo(Lifecycle.State.CREATED))
        assertEquals(2 to 1, switchTo(Lifecycle.State.STARTED))
        assertEquals(2 to 0, switchTo(Lifecycle.State.DESTROYED))
        assertEquals(frames, mainClock.currentTime)
        core.close()
    }
}
