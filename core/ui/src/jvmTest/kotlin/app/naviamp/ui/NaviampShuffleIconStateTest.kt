package app.naviamp.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.runDesktopComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Shuffle reads like Repeat: a dimmed icon while off and a full-strength icon while on. */
@OptIn(ExperimentalTestApi::class)
class NaviampShuffleIconStateTest {
    private fun brightestIconPixel(label: String, shuffleActive: Boolean, repeat: NaviampRepeatMode): Float {
        var brightest = 0f
        runDesktopComposeUiTest(412, 818) {
            setContent {
                NaviampNowPlayingPanel(
                    NowPlayingUi(id = "track", title = "Title", subtitle = "Artist", stateLabel = "Paused",
                        isPaused = true, canPlayPause = true, shuffleEnabled = true, shuffleActive = shuffleActive,
                        canRepeat = true, repeatMode = repeat),
                    colors = NaviampColors.Dark,
                    actions = NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
                )
            }
            val pixels = onNodeWithContentDescription(label).captureToImage().toPixelMap()
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) {
                val pixel: Color = pixels[x, y]
                // The capture can be transparent behind the icon, so weigh colour by coverage.
                brightest = maxOf(brightest, (pixel.red + pixel.green + pixel.blue) / 3f * pixel.alpha)
            }
        }
        return brightest
    }

    @Test fun shuffleIsDimmedWhileOffAndBrightWhileOnLikeRepeat() {
        val shuffleOff = brightestIconPixel("Shuffle Up Next", shuffleActive = false, NaviampRepeatMode.Off)
        val shuffleOn = brightestIconPixel("Turn shuffle off", shuffleActive = true, NaviampRepeatMode.Off)
        val repeatOff = brightestIconPixel("Repeat off", shuffleActive = false, NaviampRepeatMode.Off)
        val repeatOn = brightestIconPixel("Repeat queue", shuffleActive = false, NaviampRepeatMode.Queue)

        assertTrue(shuffleOn > shuffleOff + 0.2f, "Shuffle must brighten when turned on: off=$shuffleOff on=$shuffleOn")
        assertEquals(repeatOff, shuffleOff, 0.03f, "Shuffle off must match Repeat off")
        assertEquals(repeatOn, shuffleOn, 0.03f, "Shuffle on must match Repeat on")
    }
}
