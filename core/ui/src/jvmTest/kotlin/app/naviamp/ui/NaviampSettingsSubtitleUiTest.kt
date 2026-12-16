package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsSubtitleUiTest {
    private fun ComposeUiTest.showEqualizer(supportsEqualizer: Boolean) {
        setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                NaviampPlaybackSettingsSection(
                    colors = NaviampColors(), playbackSettings = PlaybackSettings(),
                    supportsReplayGain = true, supportsGapless = true, supportsCrossfade = true,
                    supportsStereoDownmix = true, supportsEqualizer = supportsEqualizer,
                    onPlaybackSettingsChanged = {},
                )
            }
        }
        onNodeWithText("Equalizer").performClick()
    }

    @Test
    fun equalizerToggleExplainsItselfOnlyWhenUnavailable() = runDesktopComposeUiTest(600, 900) {
        showEqualizer(supportsEqualizer = false)
        onNodeWithText("Enable Equalizer").performScrollTo().assertIsDisplayed()
        onNodeWithText("Unavailable with this playback engine.").assertIsDisplayed()
    }

    @Test
    fun availableEqualizerRowsShowOnlyTheirTitles() = runDesktopComposeUiTest(600, 900) {
        showEqualizer(supportsEqualizer = true)
        onNodeWithText("Unavailable with this playback engine.").assertDoesNotExist()
        onNodeWithText("Enable Equalizer").performScrollTo().assertIsDisplayed()
        onNodeWithText("Preset").performScrollTo().performClick()
        onNodeWithText("Flat").assertExists()
    }
}
