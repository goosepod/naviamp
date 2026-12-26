package app.naviamp.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampMixerFreeSettingsUiTest {
    @Test
    fun audioOutputHidesUnavailableDownmixWithoutChangingTheSavedPreference() = runDesktopComposeUiTest(600, 900) {
        val available = mutableStateOf(true)
        val saved = PlaybackSettings(stereoDownmixEnabled = true)
        setContent {
            AudioQualityPageUnderTest(
                playback = saved,
                capabilities = NaviampShellCapabilitiesUi(stereoDownmix = available.value),
                onPlaybackSettingsChanged = { error("Capability changes must not write settings") },
            )
        }
        val downmix = NaviampSettingIds.AudioQualityStereoDownmix.value
        onNodeWithTag(downmix).performScrollTo().assertIsDisplayed()
        runOnIdle { available.value = false }
        onNodeWithTag(downmix).assertDoesNotExist()
        runOnIdle { assertTrue(saved.stereoDownmixEnabled); available.value = true }
        onNodeWithTag(downmix).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun televisionOnlyOffersMixerControlsWhenTheSharedCapabilitiesAllowThem() = runDesktopComposeUiTest(1280, 1080) {
        val available = mutableStateOf(true)
        val saved = PlaybackSettings(stereoDownmixEnabled = true)
        setContent {
            TelevisionPlaybackSettings(
                uiState = NaviampAppShellUiState(playback = NaviampPlaybackSettingsUi(settings = saved,
                    gaplessAvailable = available.value, crossfadeAvailable = available.value,
                    stereoDownmixAvailable = available.value)),
                colors = NaviampTelevisionColors,
                actions = NaviampSettingsValueActions({}, { error("Unexpected settings write") }, {}, {}, {}, {}),
                onTestSimilarity = {}, onChoiceSelected = {},
            )
        }
        onNodeWithText("Stereo downmix").performScrollTo().assertIsDisplayed()
        runOnIdle { available.value = false }
        onNodeWithText("Stereo downmix").assertDoesNotExist()
        onNodeWithText("Gapless playback").assertDoesNotExist()
        onNodeWithText("Crossfade").assertDoesNotExist()
        runOnIdle { assertTrue(saved.stereoDownmixEnabled); available.value = true }
        onNodeWithText("Stereo downmix").performScrollTo().assertIsDisplayed()
    }
}
