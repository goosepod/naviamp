package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampGpuVisualizerSurfaceTest {
    @Test fun aPausedSurfaceDrawsOnceMoreWhenScrollingRevealsMoreOfIt() = runComposeUiTest {
        val region = RecordingRegion()
        val offset = mutableIntStateOf(60)
        setContent {
            CompositionLocalProvider(LocalNaviampGpuVisualizerPresenter provides Presenter(region)) {
                // The surface keeps its size; only how much of it the parent shows changes.
                Box(Modifier.size(100.dp)) {
                    Surface(active = false, tempo = 120, modifier = Modifier.offset(y = offset.intValue.dp).size(100.dp))
                }
            }
        }
        waitUntil(timeoutMillis = 5_000) { region.submits == 1 }
        val partial = region.clip
        settle()
        assertEquals(1, region.submits, "a paused surface draws one frame and goes idle")

        offset.intValue = 0
        waitUntil(timeoutMillis = 5_000) { region.submits == 2 }
        assertTrue(region.clip.height > partial.height, "the newly exposed crop reaches the native surface")
        assertEquals(region.bounds.size, region.clip.size)
        settle()
        assertEquals(2, region.submits, "after redrawing the new crop the surface is idle again")
    }

    @Test fun aHiddenWindowStaysHiddenThroughRecompositionAndLayout() = runComposeUiTest {
        val region = RecordingRegion()
        val window = MutableStateFlow(true)
        val tempo = mutableIntStateOf(120)
        val offset = mutableStateOf(0)
        setContent {
            CompositionLocalProvider(
                LocalNaviampGpuVisualizerPresenter provides Presenter(region),
                LocalNaviampWindowVisibility provides window,
            ) {
                Box(Modifier.size(200.dp)) {
                    Surface(active = true, tempo = tempo.intValue, modifier = Modifier.offset(x = offset.value.dp).size(100.dp))
                }
            }
        }
        waitUntil(timeoutMillis = 5_000) { region.visible == true }

        // Only the live flow reports the hide; Compose's own visibility flags still read true.
        window.value = false
        waitUntil(timeoutMillis = 5_000) { region.visible == false }
        val hiddenAt = region.visibility.size
        tempo.intValue = 90
        waitForIdle()
        offset.value = 20
        waitForIdle()
        assertFalse(region.visibility.drop(hiddenAt).any { it }, "nothing showed the hidden region again")
        assertEquals(false, region.visible)

        window.value = true
        waitUntil(timeoutMillis = 5_000) { region.visible == true }
    }

    @androidx.compose.runtime.Composable
    private fun Surface(active: Boolean, tempo: Int, modifier: Modifier) = NaviampPresentedVisualizerSurface(
        coverArtUrl = null, bandsProvider = { List(8) { .5f } }, visualizer = NaviampVisualizer.AudioSphere,
        visualizerColors = NaviampPlayerColors(Color(0xff3d285c), Color(0xff176b72), Color(0xffa14b68), Color(0xff69e3e9)), active = active, tempoBpm = tempo, colors = NaviampColors(),
        lyricStage = LyricMirrorTunnelStage(), modifier = modifier,
    )

    private fun settle() = Thread.sleep(300)

    private class Presenter(val region: NaviampGpuVisualizerRegion) : NaviampGpuVisualizerPresenter {
        override fun create(shader: NaviampGpuVisualizerShader) = region
    }

    private class RecordingRegion : NaviampGpuVisualizerRegion {
        @Volatile var submits = 0
        @Volatile var bounds = Rect.Zero
        @Volatile var clip = Rect.Zero
        val visibility = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        val visible: Boolean? get() = visibility.lastOrNull()
        override fun place(bounds: Rect, clip: Rect, cornerRadius: Float) { this.bounds = bounds; this.clip = clip }
        override fun setVisible(visible: Boolean) { visibility += visible }
        override fun submit(frame: NaviampGpuVisualizerFrame): NaviampGpuSubmission {
            submits++
            return NaviampGpuSubmission.Accepted
        }
        override fun close() = Unit
    }
}
