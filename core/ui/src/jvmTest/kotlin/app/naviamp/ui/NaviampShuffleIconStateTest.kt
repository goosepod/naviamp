package app.naviamp.ui

import androidx.compose.runtime.Composable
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
    private fun nowPlaying(shuffleActive: Boolean, repeat: NaviampRepeatMode) =
        NowPlayingUi(id = "track", title = "Title", subtitle = "Artist", stateLabel = "Paused",
            isPaused = true, canPlayPause = true, shuffleEnabled = true, shuffleActive = shuffleActive,
            canRepeat = true, repeatMode = repeat)

    private fun brightestIconPixel(
        width: Int,
        height: Int,
        label: String,
        content: @Composable () -> Unit,
    ): Float {
        var brightest = 0f
        runDesktopComposeUiTest(width, height) {
            setContent { content() }
            val pixels = onNodeWithContentDescription(label).captureToImage().toPixelMap()
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) {
                val pixel: Color = pixels[x, y]
                // The capture can be transparent behind the icon, so weigh colour by coverage.
                brightest = maxOf(brightest, (pixel.red + pixel.green + pixel.blue) / 3f * pixel.alpha)
            }
        }
        return brightest
    }

    private fun assertShuffleMatchesRepeat(shuffleOff: Float, shuffleOn: Float, repeatOff: Float, repeatOn: Float) {
        assertTrue(shuffleOn > shuffleOff + 0.2f, "Shuffle must brighten when turned on: off=$shuffleOff on=$shuffleOn")
        assertEquals(repeatOff, shuffleOff, 0.03f, "Shuffle off must match Repeat off")
        assertEquals(repeatOn, shuffleOn, 0.03f, "Shuffle on must match Repeat on")
    }

    @Test fun nowPlayingShuffleIsDimmedWhileOffAndBrightWhileOnLikeRepeat() {
        fun brightest(label: String, shuffleActive: Boolean, repeat: NaviampRepeatMode) =
            brightestIconPixel(412, 818, label) {
                NaviampNowPlayingPanel(
                    nowPlaying(shuffleActive, repeat),
                    colors = NaviampColors.Dark,
                    actions = NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
                )
            }
        assertShuffleMatchesRepeat(
            shuffleOff = brightest("Shuffle Up Next", shuffleActive = false, NaviampRepeatMode.Off),
            shuffleOn = brightest("Turn shuffle off", shuffleActive = true, NaviampRepeatMode.Off),
            repeatOff = brightest("Repeat off", shuffleActive = false, NaviampRepeatMode.Off),
            repeatOn = brightest("Repeat queue", shuffleActive = false, NaviampRepeatMode.Queue),
        )
    }

    @Test fun televisionShuffleIsDimmedWhileOffAndBrightWhileOnLikeRepeat() {
        fun brightest(label: String, shuffleActive: Boolean, repeat: NaviampRepeatMode) =
            brightestIconPixel(1920, 1080, label) {
                TelevisionNowPlaying(
                    nowPlaying(shuffleActive, repeat), null, NaviampColors.Dark,
                    actions = NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
                    onClose = {}, onOpenSettings = {},
                )
            }
        assertShuffleMatchesRepeat(
            shuffleOff = brightest("Shuffle", shuffleActive = false, NaviampRepeatMode.Off),
            shuffleOn = brightest("Shuffle", shuffleActive = true, NaviampRepeatMode.Off),
            repeatOff = brightest("Repeat off", shuffleActive = false, NaviampRepeatMode.Off),
            repeatOn = brightest("Repeat all", shuffleActive = false, NaviampRepeatMode.Queue),
        )
    }
}
