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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.PreviousButtonBehavior
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.domain.settings.UpNextSelectionBehavior
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsPlaybackPageUiTest {
    private val back = NaviampSystemBackDispatcher()
    private val writes = mutableListOf<PlaybackSettings>()
    private val interfaceWrites = mutableListOf<InterfaceSettings>()
    private var playback by mutableStateOf(PlaybackSettings())
    private var interfaceSettings by mutableStateOf(InterfaceSettings())
    private var capabilities by mutableStateOf(AllPlaybackCapabilities)
    private var height by mutableStateOf(1500)

    @Test fun sectionsAppearInOrderFollowedByTheAudioQualityLink() = runComposeUiTest {
        openPage()
        val headings = listOf("Between songs", "Volume & sound", "Playback defaults", "Queue & controls")
            .map { onNode(isHeading() and hasText(it)).fetchSemanticsNode().positionInRoot.y }
        val link = onNodeWithTag(LinkTag).assertTextContains("Audio quality").assertTextContains("Maximum")
        val tops = headings + link.fetchSemanticsNode().positionInRoot.y
        assertEquals(tops.sorted(), tops)

        link.performClick()
        waitForIdle()
        onNode(isHeading() and hasText("Audio quality")).assertExists()
    }

    @Test fun theFirstSectionStandsClearOfTheSearchField() = runComposeUiTest {
        openPage()
        val field = onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        val heading = onNode(isHeading() and hasText("Between songs")).getUnclippedBoundsInRoot()
        assertTrue(heading.top - field.bottom >= 16.dp, "gap ${heading.top - field.bottom}")
    }

    @Test fun theCrossfadeLengthIsShownOnlyWhileTransitionIsCrossfade() = runComposeUiTest {
        playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5)
        openPage()
        row(NaviampSettingIds.PlaybackTransition).assertState("Crossfade")
        lengthSlider().assertState("5 s")

        playback = PlaybackSettings(gaplessEnabled = true)
        waitForIdle()
        row(NaviampSettingIds.PlaybackTransition).assertState("Gapless")
        row(NaviampSettingIds.PlaybackCrossfadeLength).assertDoesNotExist()

        playback = PlaybackSettings(gaplessEnabled = false)
        waitForIdle()
        row(NaviampSettingIds.PlaybackTransition).assertState("Off")
        row(NaviampSettingIds.PlaybackCrossfadeLength).assertDoesNotExist()
    }

    @Test fun choosingATransitionWritesBothOfItsStoredFields() = runComposeUiTest {
        openPage()
        choose(NaviampSettingIds.PlaybackTransition, "Crossfade")
        assertEquals(PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5), writes.single())
        choose(NaviampSettingIds.PlaybackTransition, "Off")
        assertEquals(PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 0), writes.last())
        choose(NaviampSettingIds.PlaybackTransition, "Gapless")
        assertEquals(PlaybackSettings(gaplessEnabled = true, crossfadeDurationSeconds = 0), writes.last())

        writes.clear()
        choose(NaviampSettingIds.PlaybackTransition, "Gapless")
        assertEquals(emptyList(), writes)
    }

    @Test fun choosingCrossfadeKeepsAStoredLength() = runComposeUiTest {
        playback = PlaybackSettings(gaplessEnabled = true, crossfadeDurationSeconds = 7)
        openPage()
        choose(NaviampSettingIds.PlaybackTransition, "Crossfade")
        assertEquals(PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 7), writes.single())
        lengthSlider().assertState("7 s")
    }

    @Test fun theLastCrossfadeLengthComesBackAfterAnotherTransition() = runComposeUiTest {
        playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 12)
        openPage()
        listOf("Gapless", "Off").forEach { other ->
            choose(NaviampSettingIds.PlaybackTransition, other)
            choose(NaviampSettingIds.PlaybackTransition, "Crossfade")
            assertEquals(12, writes.last().crossfadeDurationSeconds, other)
        }
    }

    @Test fun theEqualizerListsOpenAtTheirTopWithABackTheSizeOfATouchTarget() = runComposeUiTest {
        height = 500
        openPage()
        row(NaviampSettingIds.PlaybackEqualizer).performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Preset").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Preset").assertIsDisplayed()
        onAllNodesWithContentDescription("Back").assertCountEquals(1)
        onNodeWithContentDescription("Back").assertIsDisplayed()
            .assertWidthIsAtLeast(NaviampMinimumTouchTarget)
            .assertHeightIsAtLeast(NaviampMinimumTouchTarget)
    }

    @Test fun aLengthThatIsNotOfferedIsKeptUntilTheUserDrags() = runComposeUiTest {
        playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 7)
        openPage()
        lengthSlider().assertState("7 s")
        onNodeWithText("7 s", useUnmergedTree = true).assertExists()
        assertEquals(emptyList(), writes)

        lengthSlider().performTouchInput {
            // Where 7 s sits on the 3 to 12 s track.
            down(Offset(width * 4f / 9f, height / 2f))
            moveBy(Offset(viewConfiguration.touchSlop + width * 0.08f, 0f))
            up()
        }
        waitForIdle()
        assertEquals(listOf(playback.copy(crossfadeDurationSeconds = 8)), writes)
        lengthSlider().assertState("8 s")
    }

    @Test fun crossfadeWhileStrictAsksFirstAndCancelWritesNothing() = runComposeUiTest {
        playback = PlaybackSettings(sampleRateMatching = SampleRateMatching.Strict)
        openPage()
        choose(NaviampSettingIds.PlaybackTransition, "Crossfade")
        onNodeWithText("Change Sample Rate Matching?").assertIsDisplayed()
        assertEquals(emptyList(), writes)
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        onNodeWithText("Change Sample Rate Matching?").assertDoesNotExist()
        assertEquals(emptyList(), writes)
        row(NaviampSettingIds.PlaybackTransition).assertState("Gapless")

        choose(NaviampSettingIds.PlaybackTransition, "Crossfade")
        onNodeWithText("Use Smart").performClick()
        waitForIdle()
        val smart = PlaybackSettings(
            gaplessEnabled = false, crossfadeDurationSeconds = 5, sampleRateMatching = SampleRateMatching.Smart,
        )
        assertEquals(listOf(smart), writes)
        onNodeWithText("Change Sample Rate Matching?").assertDoesNotExist()
    }

    @Test fun aLengthChangeWhileStrictAsksFirstToo() = runComposeUiTest {
        // An import can hold both.
        playback = PlaybackSettings(
            gaplessEnabled = false, crossfadeDurationSeconds = 5, sampleRateMatching = SampleRateMatching.Strict,
        )
        openPage()
        lengthSlider().performTouchInput { down(Offset(width - 12f, height / 2f)); up() }
        waitForIdle()
        assertEquals(emptyList(), writes)
        onNodeWithText("Use Disabled").performClick()
        waitForIdle()
        assertEquals(
            listOf(playback.copy(crossfadeDurationSeconds = 12, sampleRateMatching = SampleRateMatching.Disabled)), writes,
        )
    }

    @Test fun resolvingAConflictKeepsWhatChangedWhileTheDialogWasOpen() = runComposeUiTest {
        playback = PlaybackSettings(volumePercent = 80, sampleRateMatching = SampleRateMatching.Strict)
        openPage()
        choose(NaviampSettingIds.PlaybackTransition, "Crossfade")
        onNodeWithText("Change Sample Rate Matching?").assertIsDisplayed()
        // The volume shortcuts work while a dialog is open.
        playback = playback.copy(volumePercent = 35)
        waitForIdle()
        onNodeWithText("Use Smart").performClick()
        waitForIdle()
        assertEquals(
            listOf(
                PlaybackSettings(
                    volumePercent = 35, gaplessEnabled = false, crossfadeDurationSeconds = 5,
                    sampleRateMatching = SampleRateMatching.Smart,
                ),
            ),
            writes,
        )
    }

    @Test fun draggingTheLengthWhileStrictAsksOnlyAfterRelease() = runComposeUiTest {
        playback = PlaybackSettings(
            gaplessEnabled = false, crossfadeDurationSeconds = 5, sampleRateMatching = SampleRateMatching.Strict,
        )
        openPage()
        val question = onNodeWithText("Change Sample Rate Matching?")
        fun drag(back: Boolean) {
            lengthSlider().performTouchInput {
                down(Offset(9f + (width - 18f) * 2f / 9f, height / 2f))
                moveBy(Offset(viewConfiguration.touchSlop, 0f))
                moveBy(Offset((width - 18f) * 7f / 9f, 0f))
            }
            waitForIdle()
            lengthSlider().assertState("12 s")
            question.assertDoesNotExist()
            lengthSlider().performTouchInput { if (back) moveBy(Offset(-(width - 18f) * 7f / 9f, 0f)); up() }
            waitForIdle()
        }
        drag(back = true)
        question.assertDoesNotExist()
        drag(back = false)
        question.assertIsDisplayed()
        assertEquals(emptyList(), writes)
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        lengthSlider().assertState("5 s")
        assertEquals(emptyList(), writes)
    }

    @Test fun backFromTheAudioQualityLinkReturnsToPlaybackAndThenTheList() = runComposeUiTest {
        openPage()
        onNodeWithTag(LinkTag).performClick()
        waitForIdle()
        onNode(isHeading() and hasText("Audio quality")).assertExists()
        pressBack()
        row(NaviampSettingIds.PlaybackTransition).assertExists()
        pressBack()
        onNodeWithTag(NaviampSettingsRootTag).assertIsDisplayed()
    }

    @Test fun theOtherConflictOffersToTurnCrossfadeOff() = runComposeUiTest {
        val change = app.naviamp.domain.settings.PlaybackTransitionChange.NeedsChoice(
            app.naviamp.domain.settings.PlaybackTransitionRequest.Matching(SampleRateMatching.Strict),
            listOf(app.naviamp.domain.settings.PlaybackTransitionResolution.TurnCrossfadeOff),
        )
        val resolved = mutableListOf<app.naviamp.domain.settings.PlaybackTransitionResolution>()
        setContent { NaviampTransitionConflictDialog(change, { resolved += it }, {}) }
        onNodeWithText("Disable Crossfade?").assertIsDisplayed()
        onNodeWithText("Use Smart").assertDoesNotExist()
        onNodeWithText("Disable Crossfade").performClick()
        assertEquals(change.options, resolved)
    }

    @Test fun transitionOffersOnlyWhatTheEngineCanDo() = runComposeUiTest {
        capabilities = AllPlaybackCapabilities.copy(crossfade = false)
        playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5)
        openPage()
        row(NaviampSettingIds.PlaybackCrossfadeLength).assertDoesNotExist()
        row(NaviampSettingIds.PlaybackTransition).assertIsEnabled().performClick()
        option("Off").assertExists()
        option("Gapless").assertExists()
        option("Crossfade").assertDoesNotExist()
        option("Gapless").performClick()
        waitForIdle()

        capabilities = AllPlaybackCapabilities.copy(gapless = false)
        waitForIdle()
        row(NaviampSettingIds.PlaybackTransition).assertIsEnabled().performClick()
        option("Crossfade").assertExists()
        option("Gapless").assertDoesNotExist()
        option("Off").performClick()
        waitForIdle()

        capabilities = AllPlaybackCapabilities.copy(gapless = false, crossfade = false)
        waitForIdle()
        row(NaviampSettingIds.PlaybackTransition).assertIsNotEnabled().assertTextContains(Unavailable)
    }

    @Test fun loudnessRowsAreDisabledWithoutReplayGain() = runComposeUiTest {
        val ids = listOf(
            NaviampSettingIds.PlaybackLoudnessLeveling, NaviampSettingIds.PlaybackReplayGainPreamp,
            NaviampSettingIds.PlaybackReplayGainInspector,
        )
        openPage()
        ids.forEach { row(it).assertIsEnabled() }
        capabilities = AllPlaybackCapabilities.copy(replayGain = false)
        waitForIdle()
        ids.forEach { row(it).assertIsNotEnabled().assertTextContains(Unavailable) }
    }

    @Test fun theEqualizerOpensItsEditorAndBackReturnsToTheSamePlace() = runComposeUiTest {
        height = 400
        openPage()
        val equalizer = row(NaviampSettingIds.PlaybackEqualizer).performScrollTo()
        val before = equalizer.fetchSemanticsNode().positionInRoot.y
        equalizer.performClick()
        waitForIdle()
        onNodeWithText("Enable Equalizer").assertExists()
        row(NaviampSettingIds.PlaybackTransition).assertDoesNotExist()

        // A list inside the editor takes over the title, so there is one Back at each level.
        onNodeWithText("Preset").performScrollTo().performClick()
        waitForIdle()
        onAllNodesWithContentDescription("Back").assertCountEquals(1)
        pressBack()
        onNodeWithText("Enable Equalizer").assertExists()
        onAllNodesWithContentDescription("Back").assertCountEquals(1)

        pressBack()
        onNodeWithText("Enable Equalizer").assertDoesNotExist()
        assertEquals(before, row(NaviampSettingIds.PlaybackEqualizer).fetchSemanticsNode().positionInRoot.y, 1f)
        assertEquals(emptyList(), writes)
    }

    @Test fun theEqualizerStaysReachableWithoutItsCapability() = runComposeUiTest {
        capabilities = AllPlaybackCapabilities.copy(equalizer = false)
        openPage()
        row(NaviampSettingIds.PlaybackEqualizer).assertTextContains(Unavailable).performClick()
        waitForIdle()
        onNodeWithText("Enable Equalizer").assertExists()
    }

    @Test fun togglesWriteTheirOwnField() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.PlaybackReplayGainInspector).assertIsOff().performClick()
        assertEquals(PlaybackSettings(replayGainInspectorEnabled = true), writes.last())
        playback = PlaybackSettings()
        row(NaviampSettingIds.PlaybackRemovePlayedTracks).assertIsOff().performClick()
        assertEquals(PlaybackSettings(removePlayedTracksFromQueue = true), writes.last())
        playback = PlaybackSettings()
        row(NaviampSettingIds.PlaybackResumeOnOutputReconnect).assertIsOff().performClick()
        assertEquals(PlaybackSettings(resumeOnOutputReconnect = true), writes.last())
        assertEquals(3, writes.size)
        row(NaviampSettingIds.PlaybackStartOnLaunch).assertIsOff().performClick()
        assertEquals(listOf(InterfaceSettings(startPlayingOnLaunch = true)), interfaceWrites)
        assertEquals(3, writes.size)
    }

    @Test fun choicesWriteTheirOwnField() = runComposeUiTest {
        openPage()
        fun chosen(id: NaviampSettingId, option: String): PlaybackSettings {
            playback = PlaybackSettings()
            waitForIdle()
            choose(id, option)
            return writes.last()
        }
        assertEquals(PlaybackSettings(sleepTimerFadeMinutes = 3), chosen(NaviampSettingIds.PlaybackSleepTimerFade, "3 min"))
        assertEquals(PlaybackSettings(replayGainMode = ReplayGainMode.Album), chosen(NaviampSettingIds.PlaybackLoudnessLeveling, "Album"))
        assertEquals(PlaybackSettings(replayGainPreampDb = -3f), chosen(NaviampSettingIds.PlaybackReplayGainPreamp, "-3 dB"))
        assertEquals(
            PlaybackSettings(previousButtonBehavior = PreviousButtonBehavior.AlwaysPrevious),
            chosen(NaviampSettingIds.PlaybackPreviousButton, "Always previous"),
        )
        assertEquals(
            PlaybackSettings(upNextSelectionBehavior = UpNextSelectionBehavior.SkipToSelected),
            chosen(NaviampSettingIds.PlaybackUpNextSelection, "Skip to selected"),
        )
        assertEquals(5, writes.size)
    }

    @Test fun choicesKeepTheExplanationsOfTheirOptions() = runComposeUiTest {
        openPage()
        fun explained(id: NaviampSettingId, option: String, explanation: String) {
            row(id).performClick()
            option(option).assertTextContains(explanation).performClick()
            waitForIdle()
        }
        explained(NaviampSettingIds.PlaybackLoudnessLeveling, "Album", "Keep album-relative loudness intact.")
        explained(NaviampSettingIds.PlaybackPreviousButton, "Restart first",
            "After three seconds, Previous restarts the current track. Press again to go back.")
        explained(NaviampSettingIds.PlaybackUpNextSelection, "Move selected",
            "Play the selected song now and preserve earlier Up Next songs.")
        explained(NaviampSettingIds.PlaybackReplayGainPreamp, "0 dB", "Default")
    }

    @Test fun aPreampBetweenTheOfferedLevelsIsShownAsStored() = runComposeUiTest {
        playback = PlaybackSettings(replayGainPreampDb = 2.5f)
        openPage()
        row(NaviampSettingIds.PlaybackReplayGainPreamp).assertState("+2.5 dB")
        assertEquals(emptyList(), writes)
    }

    @Test fun resumeOnReconnectIsAbsentWithoutItsCapability() = runComposeUiTest {
        capabilities = AllPlaybackCapabilities.copy(resumeOnOutputReconnect = false)
        openPage()
        row(NaviampSettingIds.PlaybackResumeOnOutputReconnect).assertDoesNotExist()
        row(NaviampSettingIds.PlaybackStartOnLaunch).assertExists()
    }

    private fun ComposeUiTest.openPage() {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.Playback.id).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.row(id: NaviampSettingId) = onNodeWithTag(id.value)

    private fun ComposeUiTest.lengthSlider() = onNode(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo) and
            hasAnyAncestor(hasTestTag(NaviampSettingIds.PlaybackCrossfadeLength.value)),
    )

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
        Box(Modifier.requiredSize(390.dp, height.dp)) {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                playbackSettings = playback,
                interfaceSettings = interfaceSettings,
                onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                onInterfaceSettingsChanged = { interfaceWrites += it; interfaceSettings = it },
                onPlaybackSettingsChanged = { writes += it; playback = it },
                onPlaybackSettingsChangedAndRedownload = { error("Unexpected download change") },
                onCacheSettingsChanged = { error("Unexpected cache change") },
                onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
                supportsReplayGain = capabilities.replayGain,
                supportsGapless = capabilities.gapless,
                supportsCrossfade = capabilities.crossfade,
                supportsEqualizer = capabilities.equalizer,
                supportsResumeOnOutputReconnect = capabilities.resumeOnOutputReconnect,
            )
        }
    }

    private companion object {
        const val Unavailable = "Unavailable with this playback engine."
        val LinkTag = "link.${NaviampSettingsCategory.AudioQuality.id}"
    }
}

internal val AllPlaybackCapabilities = NaviampShellCapabilitiesUi(
    replayGain = true, gapless = true, crossfade = true, equalizer = true, resumeOnOutputReconnect = true,
)

/** The Playback page on its own, for tests of a single row. */
@Composable
internal fun PlaybackPageUnderTest(
    playback: PlaybackSettings,
    capabilities: NaviampShellCapabilitiesUi = AllPlaybackCapabilities,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        NaviampSettingsPlaybackPage(
            context = NaviampSettingsContext(
                capabilities = capabilities, television = false, connectAvailable = false, screenAwakeAvailable = false,
                interfaceSettings = InterfaceSettings(), playback = playback, cache = CacheSettings(),
            ),
            onPlaybackSettingsChanged = onPlaybackSettingsChanged,
            onInterfaceSettingsChanged = {},
            onOpenNested = {},
            onOpenLinkedCategory = {},
        )
    }
}
