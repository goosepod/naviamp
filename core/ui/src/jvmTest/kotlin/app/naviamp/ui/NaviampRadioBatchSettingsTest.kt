package app.naviamp.ui

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampRadioBatchSettingsTest {
    @Test
    fun slidersKeepIndependentSizesAndAutoplayEnablement() = runDesktopComposeUiTest(480, 800) {
        val harness = LibraryRadioSettingsHarness(
            playbackSettings = PlaybackSettings(sonicAutoplayEnabled = true,
                radioMinimumTracks = 20, sonicAutoplayMinimumTracks = 50),
        )
        with(harness) {
            density = Density(1f)
            width = 480
            height = 800
            openPage()
            row(NaviampSettingIds.RadioAutoplayMinimumTracks).performScrollTo()
        }
        onNodeWithText("Autoplay batch size").assertIsDisplayed()
        onNodeWithText("Radio batch size").assertIsDisplayed()
        fun slider(id: NaviampSettingId) = with(harness) { this@runDesktopComposeUiTest.slider(id) }
        fun bounds(id: NaviampSettingId) = with(harness) { this@runDesktopComposeUiTest.row(id).fetchSemanticsNode().boundsInRoot }
        val radio = slider(NaviampSettingIds.RadioMinimumTracks)
        val autoplay = slider(NaviampSettingIds.RadioAutoplayMinimumTracks)
        val method = bounds(NaviampSettingIds.RadioMethod)
        val toggle = bounds(NaviampSettingIds.RadioAutoplay)
        assertTrue(method.bottom <= radio.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(radio.fetchSemanticsNode().boundsInRoot.bottom <= toggle.top)
        assertTrue(toggle.bottom <= autoplay.fetchSemanticsNode().boundsInRoot.top)
        // Slider nodes include extra non-drawing interaction space; inspect their tracks in captures.
        // The labels, values and descriptions stay inside the rows' shared edges.
        for (node in listOf(
            onNodeWithText("Radio batch size"), onNodeWithText("Autoplay batch size"),
            onNodeWithText("20 tracks", useUnmergedTree = true), onNodeWithText("50 tracks", useUnmergedTree = true),
            onNodeWithText("Related tracks requested when starting Radio.", substring = true),
            onNodeWithText("New tracks requested when the queue ends.", substring = true))) {
            val bounds = node.fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.left >= method.left, "Slider text $bounds extends past the row $method left boundary")
            assertTrue(bounds.right <= method.right, "Slider text $bounds extends past the row $method right boundary")
        }
        assertEquals(8, autoplay.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].steps)
        autoplay.performSemanticsAction(SemanticsActions.SetProgress) { it(9f) }
        runOnIdle {
            assertEquals(100, harness.playback.sonicAutoplayMinimumTracks)
            assertEquals(20, harness.playback.radioMinimumTracks)
        }
        radio.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        runOnIdle {
            assertEquals(10, harness.playback.radioMinimumTracks)
            assertEquals(100, harness.playback.sonicAutoplayMinimumTracks)
        }
        System.getenv("NAVIAMP_RADIO_BATCH_QA_DIR")?.let { path ->
            val directory = java.io.File(path).apply { mkdirs() }
            val image = org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap())
            java.io.File(directory, "radio-batch-settings.png").writeBytes(image.encodeToData()!!.bytes)
        }
        with(harness) { this@runDesktopComposeUiTest.open(NaviampSettingIds.RadioAutoplay) }
        autoplay.assertIsNotEnabled()
        radio.assertIsEnabled()
    }
}
