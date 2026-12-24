package app.naviamp.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NaviampSleepTimerFadeSettingsUiTest {
    @Test
    fun playbackPageChoosesTheSleepTimerFadeLength() = runDesktopComposeUiTest(600, 900) {
        val settings = mutableStateOf(PlaybackSettings())
        setContent { PlaybackPageUnderTest(settings.value) { settings.value = it } }
        onNodeWithTag(NaviampSettingIds.PlaybackSleepTimerFade.value).performScrollTo().performClick()
        fun option(name: String) = onNode(hasText(name) and hasAnyAncestor(isPopup()))
        option("Off").assertIsDisplayed()
        option("3 min").performClick()
        runOnIdle { assertEquals(3, settings.value.sleepTimerFadeMinutes) }
    }

    @Test
    fun televisionPlaybackSettingsOfferTheSleepTimerFade() = runDesktopComposeUiTest(1280, 1080) {
        var opened: TelevisionSettingsChoicePage? = null
        setContent {
            TelevisionPlaybackSettings(
                uiState = NaviampAppShellUiState(playback = NaviampPlaybackSettingsUi(
                    settings = PlaybackSettings(sleepTimerFadeMinutes = 5))),
                colors = NaviampTelevisionColors,
                actions = NaviampSettingsValueActions({}, { error("Unexpected settings write") }, {}, {}, {}, {}),
                onTestSimilarity = {}, onChoiceSelected = { opened = it },
            )
        }
        onNodeWithText("5 min").performScrollTo().assertIsDisplayed()
        onNodeWithText("Sleep timer fade-out").performScrollTo().performClick()
        runOnIdle { assertEquals(TelevisionSettingsChoicePage.SleepTimerFade, opened) }
    }
}
