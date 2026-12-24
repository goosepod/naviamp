package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import app.naviamp.domain.settings.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampRadioMethodSettingsTest {
    @Test fun radioIsVisibleWithoutSonicOrDiagnosticsAndUnavailableSonicCannotBeSelected() = runDesktopComposeUiTest(480, 800) {
        val harness = phoneHarness()
        with(harness) {
            sonicSimilarity = false
            openPage()
            open(NaviampSettingIds.RadioMethod)
            option("Sonic Similarity").assertIsNotEnabled()
            option("Instant Mix").assertIsSelected().assertIsEnabled()
            option("Instant Mix").performClick()
            open(NaviampSettingIds.RadioAutoplay)
            runOnIdle { assertTrue(playback.sonicAutoplayEnabled); assertFalse(playback.sonicSimilarityEnabled) }
            row(NaviampSettingIds.RadioAutoplayMinimumTracks).performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun methodsAreExclusiveAndCapabilityLossSelectsInstantMixWithoutLosingTheSavedPreference() = runDesktopComposeUiTest(480, 800) {
        val harness = phoneHarness()
        with(harness) {
            openPage()
            fun assertMethod(expected: String) = assertEquals(
                expected,
                row(NaviampSettingIds.RadioMethod).fetchSemanticsNode().config[SemanticsProperties.StateDescription],
            )
            assertMethod("Instant Mix")
            choose(NaviampSettingIds.RadioMethod, "Sonic Similarity")
            assertMethod("Sonic Similarity")
            open(NaviampSettingIds.RadioMethod)
            option("Sonic Similarity").assertIsSelected()
            option("Instant Mix").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            option("Sonic Similarity").performClick()
            runOnIdle { sonicSimilarity = false }
            waitForIdle()
            assertMethod("Instant Mix")
            open(NaviampSettingIds.RadioMethod)
            option("Sonic Similarity").assertIsNotEnabled()
            option("Instant Mix").assertIsSelected()
            // Support returns while the menu is open, and the saved preference applies again.
            runOnIdle { assertTrue(playback.sonicSimilarityEnabled); sonicSimilarity = true }
            waitForIdle()
            option("Sonic Similarity").assertIsEnabled().assertIsSelected().performClick()
            waitForIdle()
            assertMethod("Sonic Similarity")
            choose(NaviampSettingIds.RadioMethod, "Instant Mix")
            assertMethod("Instant Mix")
            runOnIdle { assertFalse(playback.effectiveSonicSimilarityEnabled()) }
        }
        System.getenv("NAVIAMP_RADIO_METHOD_QA_DIR")?.let { path ->
            val directory = java.io.File(path).apply { mkdirs() }
            val image = org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap())
            java.io.File(directory, "radio-method-settings.png").writeBytes(image.encodeToData()!!.bytes)
        }
    }

    /** The TV sheet draws the method with [RadioSettingsSection] rather than the Settings page row. */
    @Test fun televisionSectionDisablesSonicWithoutSupportAndKeepsTheSavedPreference() = runDesktopComposeUiTest(480, 800) {
        val settings = mutableStateOf(PlaybackSettings())
        val supportsSonic = mutableStateOf(true)
        setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                RadioSettingsSection(NaviampColors(), settings.value, supportsSonic.value,
                    NaviampSimilarityTestUi(), null, {}, { settings.value = it })
            }
        }
        onNodeWithText("Instant Mix").assertIsSelected()
        onNodeWithText("Sonic Similarity").performClick().assertIsSelected()
        onNodeWithText("Instant Mix").assertIsNotSelected()
        runOnIdle { supportsSonic.value = false }
        onNodeWithText("Sonic Similarity").assertIsNotSelected().assertIsNotEnabled()
        onNodeWithText("Instant Mix").assertIsSelected()
        runOnIdle { assertTrue(settings.value.sonicSimilarityEnabled); supportsSonic.value = true }
        onNodeWithText("Sonic Similarity").assertIsSelected().assertIsEnabled()
        onNodeWithText("Instant Mix").performClick().assertIsSelected()
        runOnIdle { assertFalse(settings.value.effectiveSonicSimilarityEnabled()) }
    }

    private fun phoneHarness() = LibraryRadioSettingsHarness().apply {
        density = Density(1f)
        width = 480
        height = 800
    }
}
