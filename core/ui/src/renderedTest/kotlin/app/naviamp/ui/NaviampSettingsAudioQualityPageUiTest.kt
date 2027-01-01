package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.playback.AudioOutputDevice
import app.naviamp.domain.settings.AudioOutputDeviceMode
import app.naviamp.domain.settings.AudioOutputDevicePreference
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.SampleRateConverter
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.domain.settings.StreamQualityMode
import app.naviamp.domain.settings.StreamQualityPreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsAudioQualityPageUiTest {
    private val back = NaviampSystemBackDispatcher()
    private val writes = mutableListOf<PlaybackSettings>()
    private var playback by mutableStateOf(PlaybackSettings())
    private var width by mutableStateOf(390)
    private var mobile by mutableStateOf(true)
    private var deviceSelection by mutableStateOf(true)
    private var downmix by mutableStateOf(true)
    private var devices by mutableStateOf(listOf(Speakers, Headphones))
    private var request by mutableStateOf<NaviampSettingsRequest?>(null)

    @Test fun streamingQualityHoldsMobileDataOnlyWithACellularConnection() = runComposeUiTest {
        openPage()
        fun top(text: String) = onNode(isHeading() and hasText(text)).fetchSemanticsNode().positionInRoot.y
        fun top(id: NaviampSettingId) = row(id).fetchSemanticsNode().positionInRoot.y
        val streaming = top("Streaming quality")
        val output = top("Audio output")
        listOf(NaviampSettingIds.AudioQualityWifi, NaviampSettingIds.AudioQualityMobileData, NaviampSettingIds.AudioQualityUpgradeCached)
            .forEach { assertTrue(top(it) in streaming..output, "${it.value} is outside Streaming quality") }

        mobile = false
        waitForIdle()
        row(NaviampSettingIds.AudioQualityMobileData).assertDoesNotExist()
        row(NaviampSettingIds.AudioQualityWifi).assertExists()
        row(NaviampSettingIds.AudioQualityUpgradeCached).assertExists()
    }

    @Test fun theOutputDeviceIsAbsentWithoutDeviceSelection() = runComposeUiTest {
        deviceSelection = false
        openPage()
        row(NaviampSettingIds.AudioQualityOutputDevice).assertDoesNotExist()
        row(NaviampSettingIds.AudioQualityStereoDownmix).assertExists()
        assertEquals(emptyList(), writes)
    }

    @Test fun anUnavailablePinnedDeviceKeepsItsNotice() = runComposeUiTest {
        playback = PlaybackSettings(outputDevice = pinned("gone", "Studio DAC"))
        openPage()
        val notice = "Pinned output unavailable: Studio DAC. Playback is using the OS default."
        row(NaviampSettingIds.AudioQualityOutputDevice).assertState("Studio DAC").assertTextContains(notice)

        // A device that is listed but switched off counts as unavailable too.
        devices = listOf(Speakers, AudioOutputDevice("gone", "Studio DAC", isEnabled = false))
        waitForIdle()
        row(NaviampSettingIds.AudioQualityOutputDevice).assertTextContains(notice)

        devices = listOf(Speakers, AudioOutputDevice("gone", "Studio DAC"))
        waitForIdle()
        onNodeWithText(notice, useUnmergedTree = true).assertDoesNotExist()
        assertEquals(emptyList(), writes)
    }

    @Test fun choosingAnOutputDeviceWritesItAndDefaultFollowsTheSystem() = runComposeUiTest {
        devices = listOf(AudioOutputDevice("default", "Default", isDefault = true), Speakers, Headphones)
        openPage()
        row(NaviampSettingIds.AudioQualityOutputDevice).assertState("Default").performClick()
        onAllNodes(isPopup()).assertCountEquals(1)
        // The system's own placeholder entry is the Default choice.
        onAllNodes(hasClickAction() and hasAnyAncestor(isPopup())).assertCountEquals(3)
        option("Default").assertTextContains("Follows System Output")
        option("Headphones").assertTextContains("Available").performClick()
        waitForIdle()
        assertEquals(PlaybackSettings(outputDevice = pinned("headphones", "Headphones")), writes.single())
        row(NaviampSettingIds.AudioQualityOutputDevice).assertState("Headphones")

        choose(NaviampSettingIds.AudioQualityOutputDevice, "Default")
        assertEquals(PlaybackSettings(), writes.last())
    }

    @Test fun stereoDownmixFollowsItsCapabilityAndKeepsItsStoredValue() = runComposeUiTest {
        playback = PlaybackSettings(stereoDownmixEnabled = true)
        openPage()
        row(NaviampSettingIds.AudioQualityStereoDownmix).assertIsOn()
        downmix = false
        waitForIdle()
        row(NaviampSettingIds.AudioQualityStereoDownmix).assertDoesNotExist()
        assertEquals(emptyList(), writes)
        downmix = true
        waitForIdle()
        row(NaviampSettingIds.AudioQualityStereoDownmix).assertIsOn().performClick()
        assertEquals(PlaybackSettings(stereoDownmixEnabled = false), writes.single())
    }

    @Test fun advancedAudioNamesWhatItHidesAndStaysOpenAcrossAResize() = runComposeUiTest {
        openPage()
        advanced().assertTextContains("Advanced audio").assertTextContains(AdvancedSummary)
        row(NaviampSettingIds.AudioQualitySampleRateMatching).assertDoesNotExist()
        row(NaviampSettingIds.AudioQualityResamplingQuality).assertDoesNotExist()

        advanced().performClick()
        waitForIdle()
        row(NaviampSettingIds.AudioQualitySampleRateMatching).assertExists()
        row(NaviampSettingIds.AudioQualityResamplingQuality).assertExists()
        onNodeWithText(AdvancedSummary, useUnmergedTree = true).assertDoesNotExist()

        listOf(1160, 850, 390).forEach { next ->
            width = next
            waitForIdle()
            row(NaviampSettingIds.AudioQualitySampleRateMatching).assertExists()
        }
        advanced().performClick()
        waitForIdle()
        row(NaviampSettingIds.AudioQualitySampleRateMatching).assertDoesNotExist()
        assertEquals(emptyList(), writes)
    }

    @Test fun aRequestForAnAdvancedSettingOpensTheSectionThatHoldsIt() = runComposeUiTest {
        setContent { Settings() }
        request = NaviampSettingsRequest(
            NaviampSettingsCategory.AudioQuality, NaviampSettingIds.AudioQualityResamplingQuality,
        )
        waitForIdle()
        row(NaviampSettingIds.AudioQualityResamplingQuality).assertExists()
    }

    @Test fun strictWithACrossfadeAsksFirstAndCancelWritesNothing() = runComposeUiTest {
        playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5)
        openAdvanced()
        choose(NaviampSettingIds.AudioQualitySampleRateMatching, "Strict")
        onNodeWithText("Disable Crossfade?").assertIsDisplayed()
        assertEquals(emptyList(), writes)
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        onNodeWithText("Disable Crossfade?").assertDoesNotExist()
        assertEquals(emptyList(), writes)
        row(NaviampSettingIds.AudioQualitySampleRateMatching).assertState("Disabled")

        choose(NaviampSettingIds.AudioQualitySampleRateMatching, "Strict")
        onNodeWithText("Disable Crossfade").performClick()
        waitForIdle()
        assertEquals(
            listOf(PlaybackSettings(gaplessEnabled = false, sampleRateMatching = SampleRateMatching.Strict)), writes,
        )
        row(NaviampSettingIds.AudioQualitySampleRateMatching).assertState("Strict")
    }

    @Test fun confirmingStrictKeepsWhatChangedWhileTheDialogWasOpen() = runComposeUiTest {
        playback = PlaybackSettings(volumePercent = 80, gaplessEnabled = false, crossfadeDurationSeconds = 8)
        openAdvanced()
        choose(NaviampSettingIds.AudioQualitySampleRateMatching, "Strict")
        onNodeWithText("Disable Crossfade?").assertIsDisplayed()
        playback = playback.copy(volumePercent = 35)
        waitForIdle()
        onNodeWithText("Disable Crossfade").performClick()
        waitForIdle()
        assertEquals(
            listOf(
                PlaybackSettings(volumePercent = 35, gaplessEnabled = false, sampleRateMatching = SampleRateMatching.Strict),
            ),
            writes,
        )
    }

    @Test fun choicesAndTheCacheToggleWriteTheirOwnField() = runComposeUiTest {
        openAdvanced()
        choose(NaviampSettingIds.AudioQualitySampleRateMatching, "Strict")
        assertEquals(PlaybackSettings(sampleRateMatching = SampleRateMatching.Strict), writes.last())
        onNodeWithText("Disable Crossfade?").assertDoesNotExist()

        playback = PlaybackSettings()
        waitForIdle()
        choose(NaviampSettingIds.AudioQualityResamplingQuality, "64 point sinc")
        assertEquals(PlaybackSettings(sampleRateConverter = SampleRateConverter.Sinc64), writes.last())

        playback = PlaybackSettings()
        waitForIdle()
        row(NaviampSettingIds.AudioQualityUpgradeCached).assertIsOff().performClick()
        assertEquals(PlaybackSettings(upgradeCachedAudioOnWifi = true), writes.last())
        assertEquals(3, writes.size)
    }

    @Test fun choicesKeepTheExplanationsOfTheirOptions() = runComposeUiTest {
        openAdvanced()
        row(NaviampSettingIds.AudioQualitySampleRateMatching).performClick()
        option("Smart").assertTextContains("Sample rates are adjusted when playback is idle").performClick()
        waitForIdle()
        row(NaviampSettingIds.AudioQualityResamplingQuality).performClick()
        option("32 point sinc").assertTextContains("Audiophile quality")
    }

    @Test fun theQualityEditorsOpenBelowThePageAndBackReturnsToIt() = runComposeUiTest {
        playback = PlaybackSettings(mobileStreamingQuality = StreamQualityPreference())
        openPage()
        listOf(NaviampSettingIds.AudioQualityWifi, NaviampSettingIds.AudioQualityMobileData).forEach { id ->
            row(id).assertTextContains("Maximum").performClick()
            waitForIdle()
            row(NaviampSettingIds.AudioQualityUpgradeCached).assertDoesNotExist()
            onNodeWithText("Codec").assertExists()
            onNodeWithText("Bitrate").assertExists()
            onNodeWithText("192 kbps").performScrollTo().performClick()
            waitForIdle()
            pressBack()
            onNode(isHeading() and hasText("Audio quality")).assertExists()
            row(id).assertTextContains("MP3 192 kbps")
        }
        val limited = StreamQualityPreference(mode = StreamQualityMode.Transcode, bitrateKbps = 192)
        assertEquals(limited, writes.first().wifiStreamingQuality)
        assertEquals(StreamQualityPreference(), writes.first().mobileStreamingQuality)
        assertEquals(limited, writes.last().mobileStreamingQuality)
        assertEquals(2, writes.size)
        pressBack()
        onNodeWithTag(NaviampSettingsRootTag).assertIsDisplayed()
    }

    private fun ComposeUiTest.openPage() {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.AudioQuality.id).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.openAdvanced() {
        openPage()
        advanced().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.advanced() = onNodeWithTag(NaviampSettingsSections.AdvancedAudio.id)

    private fun ComposeUiTest.row(id: NaviampSettingId) = onNodeWithTag(id.value)

    private fun ComposeUiTest.option(name: String) = onNode(hasText(name) and hasClickAction() and hasAnyAncestor(isPopup()))

    private fun ComposeUiTest.choose(id: NaviampSettingId, option: String) {
        row(id).performClick()
        option(option).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.pressBack() {
        runOnIdle { assertNotNull(back.currentHandler).invoke() }
        waitForIdle()
    }

    private fun SemanticsNodeInteraction.assertState(state: String) =
        assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))

    /** Half density, so that the whole page fits in the test window. */
    @Composable
    private fun Settings() = CompositionLocalProvider(
        LocalDensity provides Density(0.5f, 1f),
        LocalNaviampSystemBackDispatcher provides back,
    ) {
        Box(Modifier.requiredSize(width.dp, 1500.dp)) {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                playbackSettings = playback,
                onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                onInterfaceSettingsChanged = { error("Unexpected interface change") },
                onPlaybackSettingsChanged = { writes += it; playback = it },
                onPlaybackSettingsChangedAndRedownload = { error("Unexpected download change") },
                onCacheSettingsChanged = { error("Unexpected cache change") },
                onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
                supportsStereoDownmix = downmix,
                supportsAudioOutputDeviceSelection = deviceSelection,
                audioOutputDevices = devices,
                showMobileNetworkQuality = mobile,
                categoryRequest = request,
                onCategoryRequestShown = { request = null },
            )
        }
    }

    private companion object {
        const val AdvancedSummary = "Sample rate matching and resampling quality"
        val Speakers = AudioOutputDevice("speakers", "Speakers")
        val Headphones = AudioOutputDevice("headphones", "Headphones")
        fun pinned(id: String, name: String) =
            AudioOutputDevicePreference(AudioOutputDeviceMode.Pinned, deviceId = id, deviceName = name)
    }
}

/** The Audio quality page on its own, for tests of a single row. */
@Composable
internal fun AudioQualityPageUnderTest(
    playback: PlaybackSettings,
    capabilities: NaviampShellCapabilitiesUi = NaviampShellCapabilitiesUi(),
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        NaviampSettingsAudioQualityPage(
            context = NaviampSettingsContext(
                capabilities = capabilities, television = false, connectAvailable = false, screenAwakeAvailable = false,
                interfaceSettings = InterfaceSettings(), playback = playback, cache = CacheSettings(),
            ),
            outputDevices = emptyList(),
            expandedSections = expanded,
            onToggleSection = { expanded = if (it in expanded) expanded - it else expanded + it },
            onPlaybackSettingsChanged = onPlaybackSettingsChanged,
            onOpenNested = {},
        )
    }
}
