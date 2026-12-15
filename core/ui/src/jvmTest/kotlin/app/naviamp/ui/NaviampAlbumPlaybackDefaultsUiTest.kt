package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.*
import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackTransitionMode
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.SampleRateMatching
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NaviampAlbumPlaybackDefaultsUiTest {
    private fun ComposeUiTest.showPlaybackSettings(settings: androidx.compose.runtime.MutableState<PlaybackSettings>) {
        setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                NaviampPlaybackSettingsSection(
                    colors = NaviampColors(), playbackSettings = settings.value,
                    supportsReplayGain = true, supportsGapless = true, supportsCrossfade = true,
                    supportsStereoDownmix = true, supportsEqualizer = true,
                    onPlaybackSettingsChanged = { settings.value = it },
                )
            }
        }
        onNodeWithText("Fades").performClick()
        onNodeWithText("Album playback").performScrollTo().performClick()
    }

    @Test
    fun albumPlaybackRowOpensDefaultsEditor() = runDesktopComposeUiTest(600, 1100) {
        val settings = mutableStateOf(PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 6))
        showPlaybackSettings(settings)

        onAllNodesWithText("Use global setting").onFirst().assertExists()
        onAllNodesWithText("Gapless").onLast().performClick()
        onNodeWithText("Save").performClick()

        runOnIdle {
            assertEquals(PlaybackTransitionMode.Gapless, settings.value.albumDefaults.transitionMode)
            assertEquals(6, settings.value.crossfadeDurationSeconds, "global crossfade is unchanged")
        }
    }

    @Test
    fun albumPlaybackRowSummarizesReplayGainDefault() = runDesktopComposeUiTest(600, 1100) {
        setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                NaviampPlaybackSettingsSection(
                    colors = NaviampColors(),
                    playbackSettings = PlaybackSettings(albumDefaults = PlaybackProfile(
                        transitionMode = PlaybackTransitionMode.Gapless,
                        replayGainMode = app.naviamp.domain.playback.PlaybackReplayGainMode.Album,
                    )),
                    supportsReplayGain = true, supportsGapless = true, supportsCrossfade = true,
                    supportsStereoDownmix = true, supportsEqualizer = true,
                    onPlaybackSettingsChanged = {},
                )
            }
        }
        onNodeWithText("Fades").performClick()
        onNodeWithText("Gapless · ReplayGain Album").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun albumDefaultsCrossfadeUnderStrictShowsDialog() = runDesktopComposeUiTest(600, 1100) {
        val settings = mutableStateOf(PlaybackSettings(sampleRateMatching = SampleRateMatching.Strict))
        showPlaybackSettings(settings)

        onAllNodesWithText("Crossfade").onLast().performClick()
        onNodeWithText("Save").performClick()

        onNodeWithText("Change Sample Rate Matching?").assertIsDisplayed()
        runOnIdle { assertEquals(PlaybackProfile(), settings.value.albumDefaults) }
        onNodeWithText("Use Smart").performClick()
        runOnIdle {
            assertEquals(PlaybackTransitionMode.Crossfade, settings.value.albumDefaults.transitionMode)
            assertEquals(SampleRateMatching.Smart, settings.value.sampleRateMatching)
        }
    }

    @Test
    fun albumProfileEditorShowsAlbumDefaultLabel() = runDesktopComposeUiTest(600, 1100) {
        setContent {
            PlaybackProfileDialog(
                title = "Album settings",
                initialProfile = PlaybackProfile(),
                colors = NaviampColors(),
                onDismissRequest = {},
                onSave = {},
                inheritedFrom = PlaybackProfileInheritance.AlbumDefaults(
                    PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless),
                ),
            )
        }
        onNodeWithText("Album default (Gapless)").assertExists()
        onNodeWithText("Album default (global setting)").assertExists()
        onNodeWithText("Use album defaults").assertExists()
    }

    @Test
    fun playlistProfileEditorKeepsGlobalWording() = runDesktopComposeUiTest(600, 1100) {
        setContent {
            PlaybackProfileDialog(
                title = "Playlist settings",
                initialProfile = PlaybackProfile(),
                colors = NaviampColors(),
                onDismissRequest = {},
                onSave = {},
            )
        }
        onNodeWithText("Use global settings").assertExists()
        onAllNodesWithText("Album default", substring = true).assertCountEquals(0)
    }

    @Test
    fun televisionPlaybackSettingsOfferAlbumPlayback() = runDesktopComposeUiTest(1280, 1080) {
        setContent {
            TelevisionPlaybackSettings(
                uiState = NaviampAppShellUiState(playback = NaviampPlaybackSettingsUi(
                    settings = PlaybackSettings(albumDefaults = PlaybackProfile(PlaybackTransitionMode.Gapless)))),
                colors = NaviampTelevisionColors,
                actions = NaviampSettingsValueActions({}, {}, {}, {}, {}, {}),
                onTestSimilarity = {}, firstFocusRequester = FocusRequester(), returnFocusRequester = FocusRequester(),
                returnChoice = null, onChoiceSelected = {},
            )
        }
        onNodeWithText("Album playback").performScrollTo().performClick()
        onNodeWithText("Use album defaults").assertDoesNotExist()
        onAllNodesWithText("Use global setting").onFirst().assertExists()
    }
}
