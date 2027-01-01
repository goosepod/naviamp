package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.*
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertTrue
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsSubtitleUiTest {
    private fun ComposeUiTest.showEqualizer(supportsEqualizer: Boolean) {
        setContent {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                playbackSettings = PlaybackSettings(),
                supportsEqualizer = supportsEqualizer,
                onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                onInterfaceSettingsChanged = {}, onPlaybackSettingsChanged = {},
                onPlaybackSettingsChangedAndRedownload = {}, onCacheSettingsChanged = {},
                onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
            )
        }
        onNodeWithTag(NaviampSettingsCategory.Playback.id).performClick()
        onNodeWithTag(NaviampSettingIds.PlaybackEqualizer.value).performScrollTo().performClick()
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
                AudioQualityPageUnderTest(
                    playback = PlaybackSettings(),
                    capabilities = NaviampShellCapabilitiesUi(showMobileNetworkQuality = true, stereoDownmix = false),
                ) {}
                SettingsCheckboxRow(colors = NaviampColors(), checked = false, label = "Toggle", onCheckedChange = {})
            }
        }
        val minimum = with(density) { NaviampMinimumTouchTarget.toPx() }
        val rows = listOf(
            NaviampSettingIds.AudioQualityWifi,
            NaviampSettingIds.AudioQualityMobileData,
            NaviampSettingIds.AudioQualityUpgradeCached,
        ).map { onNodeWithTag(it.value).fetchSemanticsNode().boundsInRoot } +
            onNodeWithText("Toggle").fetchSemanticsNode().boundsInRoot
        rows.forEach { assertTrue(it.height >= minimum - 0.5f, "Row is only ${it.height}px tall; needs $minimum") }
        rows.zipWithNext().forEach { (above, below) ->
            assertTrue(below.top >= above.bottom - 0.5f, "Rows overlap: $above and $below")
        }
    }

    @Test
    fun restartFirstExplainsWhenPreviousRestartsTheTrack() = runDesktopComposeUiTest(600, 900) {
        setContent { PlaybackPageUnderTest(PlaybackSettings()) {} }
        onNodeWithTag(NaviampSettingIds.PlaybackPreviousButton.value).performScrollTo().performClick()
        onNodeWithText("After three seconds, Previous restarts the current track. Press again to go back.", substring = false)
            .assertIsDisplayed()
        onNodeWithText("Always previous").assertIsDisplayed()
    }

    /** The main Settings page keeps descriptive category subtitles (#857). */
    @Test
    fun mainSettingsCategoriesKeepTheirSubtitles() = runDesktopComposeUiTest(600, 900) {
        val expected = mapOf(
            NaviampSettingsCategory.Playback to "Transitions, volume and equalizer",
            NaviampSettingsCategory.DownloadsCache to "Offline music and temporary files",
            NaviampSettingsCategory.ConnectedDevices to "Naviamp Connect and trusted devices",
            NaviampSettingsCategory.AboutDiagnostics to "Version, logs and local data",
        )
        setContent {
            Column {
                expected.keys.forEach { category ->
                    NaviampSettingsCategoryRow(category, stringResource(category.subtitle), selected = false, compact = false) {}
                }
            }
        }
        expected.values.forEach { onNodeWithText(it, useUnmergedTree = true).assertIsDisplayed() }
    }
}
