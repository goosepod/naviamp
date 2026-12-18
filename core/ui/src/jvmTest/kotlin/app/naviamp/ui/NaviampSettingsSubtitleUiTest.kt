package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceLanguage
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertTrue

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

    @Test
    fun singleLineRowsKeepSeparateFullSizeTouchTargets() = runDesktopComposeUiTest(360, 800) {
        setContent {
            Column {
                StreamingQualitySettings(
                    colors = NaviampColors(), playbackSettings = PlaybackSettings(),
                    showMobileNetworkQuality = true, onPlaybackSettingsChanged = {},
                )
                SettingsCheckboxRow(colors = NaviampColors(), checked = false, label = "Toggle", onCheckedChange = {})
            }
        }
        val minimum = with(density) { NaviampMinimumTouchTarget.toPx() }
        val rows = listOf("Wi-Fi / wired", "Mobile data", "Upgrade cached audio on Wi-Fi", "Toggle")
            .map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        rows.forEach { assertTrue(it.height >= minimum - 0.5f, "Row is only ${it.height}px tall; needs $minimum") }
        rows.zipWithNext().forEach { (above, below) ->
            assertTrue(below.top >= above.bottom - 0.5f, "Rows overlap: $above and $below")
        }
    }

    @Test
    fun restartFirstExplainsWhenPreviousRestartsTheTrack() = runDesktopComposeUiTest(600, 900) {
        setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                NaviampExperienceSettingsSection(NaviampColors(), installedVersion = "v2.14.0",
                    interfaceSettings = InterfaceSettings(), playbackSettings = PlaybackSettings(), cacheSettings = CacheSettings(),
                    showQueueBehavior = true, showLrclibLyrics = true, showSoftwareVolumePreference = false,
                    supportsSonicSimilarity = false, onInterfaceSettingsChanged = {},
                    onPlaybackSettingsChanged = {}, onCacheSettingsChanged = {})
            }
        }
        onNodeWithText("Player").performClick()
        onNodeWithText("Previous Click").performScrollTo().performClick()
        onNodeWithText("After three seconds, Previous restarts the current track. Press again to go back.", substring = false)
            .assertIsDisplayed()
        onNodeWithText("Always previous").assertIsDisplayed()
    }

    /** The main Settings page keeps these descriptive category subtitles (#857). */
    @Test
    fun mainSettingsCategoriesKeepTheirSubtitles() = runDesktopComposeUiTest(600, 900) {
        val expected = mapOf(
            NaviampSettingsCategory.Playback to "Make your ears happy",
            NaviampSettingsCategory.Downloads to "Music on the go",
            NaviampSettingsCategory.AudioCache to "Prefetch and playback cache",
            NaviampSettingsCategory.Devices to "Connect and control your devices",
            NaviampSettingsCategory.About to "Version, libraries, changelog",
        )
        setContent {
            val languagePack = naviampLanguagePack(InterfaceLanguage.entries.first())
            Column {
                expected.keys.forEach { category ->
                    SettingsCategoryRow(category, languagePack, NaviampColors(), enabled = true,
                        subtitle = languagePack.categorySubtitle(category), onClick = {})
                }
            }
        }
        expected.values.forEach { onNodeWithText(it, useUnmergedTree = true).assertIsDisplayed() }
    }
}
