package app.naviamp.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NaviampPlaybackOutputPickerDialogTest {
    private val local = NaviampPlaybackOutputRowUi("local", NaviampPlaybackOutputKind.Local, "Phone", selected = true)
    private val den = NaviampPlaybackOutputRowUi("den", NaviampPlaybackOutputKind.Connect, "Den TV",
        presence = NaviampConnectPeerPresenceUi.Playing, nowPlayingTitle = "Blue Monday", lastUsed = true)
    private val attic = NaviampPlaybackOutputRowUi("attic", NaviampPlaybackOutputKind.Connect, "Attic",
        presence = NaviampConnectPeerPresenceUi.Offline, enabled = false)
    private val kitchen = NaviampPlaybackOutputRowUi("cast-1", NaviampPlaybackOutputKind.Cast, "Kitchen speaker")

    private class Recorded {
        val selected = mutableListOf<String>()
        var continued = 0
        var cancelled = 0
        var signIn = 0
        var retried = 0
        var dismissed = 0
        val actions = NaviampPlaybackOutputPickerActions(
            onSelect = { selected += it.id },
            onConfirmContinue = { continued++ },
            onCancelContinue = { cancelled++ },
            onSignInFirst = { signIn++ },
            onRetryCast = { retried++ },
            onDismiss = { dismissed++ },
        )
    }

    @Test
    fun pickerListsThisDeviceTrustedDevicesAndCast() = runDesktopComposeUiTest(520, 720) {
        val recorded = Recorded()
        setContent {
            MaterialTheme {
                NaviampPlaybackOutputPickerDialog(
                    NaviampPlaybackOutputPickerUi(visible = true, rows = listOf(local, den, attic, kitchen)),
                    recorded.actions,
                )
            }
        }
        onNodeWithText("Play on").assertIsDisplayed()
        onNodeWithText("This device").assertIsDisplayed().assertIsSelected()
        onNodeWithText("Den TV").assertIsDisplayed()
        onNodeWithText("Kitchen speaker").assertIsDisplayed().performClick()
        onNodeWithTag(naviampPlaybackOutputRowTestTag("den")).performClick()
        onNodeWithTag(naviampPlaybackOutputRowTestTag("attic")).assertIsNotEnabled().performClick()
        onNodeWithTag(naviampPlaybackOutputRowTestTag("local")).performClick()
        assertEquals(listOf("cast-1", "den", "local"), recorded.selected, "An offline device cannot be chosen")
        onNodeWithText("Close").performClick()
        assertEquals(1, recorded.dismissed)
        waitForIdle()
        val image = org.jetbrains.skia.Image.makeFromBitmap(onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap())
        image.encodeToData()?.use { png ->
            File("build/output-picker.png").also { it.parentFile.mkdirs() }.writeBytes(png.bytes)
        }
        image.close()
    }

    @Test
    fun withOnlyCastThePickerIsTitledLikeTheCastButton() = runDesktopComposeUiTest(520, 720) {
        setContent {
            MaterialTheme {
                NaviampPlaybackOutputPickerDialog(
                    NaviampPlaybackOutputPickerUi(visible = true, rows = listOf(local, kitchen), castOnly = true),
                    Recorded().actions,
                )
            }
        }
        onNodeWithText("Cast to a device").assertIsDisplayed()
        onNodeWithText("Play on").assertDoesNotExist()
        onNodeWithText("Kitchen speaker").assertIsDisplayed()
    }

    @Test
    fun pickerShowsPresenceAndLastUsed() = runDesktopComposeUiTest(520, 720) {
        val recorded = Recorded()
        setContent {
            MaterialTheme {
                NaviampPlaybackOutputPickerDialog(
                    NaviampPlaybackOutputPickerUi(visible = true, rows = listOf(local, den, attic)),
                    recorded.actions,
                )
            }
        }
        onNodeWithText("Playing Blue Monday", substring = true).assertIsDisplayed()
        onNodeWithText("Last used", substring = true).assertIsDisplayed()
        onNodeWithText("Offline").assertIsDisplayed()
        onAllNodesWithText("Last used", substring = true).assertCountEquals(1)
    }

    @Test
    fun continueAndSignInFirstAreOfferedInsideThePicker() = runDesktopComposeUiTest(520, 720) {
        val recorded = Recorded()
        var state by mutableStateOf(
            NaviampPlaybackOutputPickerUi(visible = true, rows = listOf(local, den), continueTarget = den))
        setContent {
            MaterialTheme { NaviampPlaybackOutputPickerDialog(state, recorded.actions) }
        }
        onNodeWithText("Continue on Den TV").assertIsDisplayed().performClick()
        assertEquals(1, recorded.continued)
        onNodeWithText("Cancel").performClick()
        assertEquals(1, recorded.cancelled)
        state = state.copy(continueTarget = null, signInFirstTarget = "den")
        waitForIdle()
        onNodeWithText("Sign in Den TV first").assertIsDisplayed().performClick()
        assertEquals(1, recorded.signIn)
        onAllNodesWithText("Continue on Den TV").assertCountEquals(0)
    }

    @Test
    fun androidPickerOpensTheSystemCastChooser() = runDesktopComposeUiTest(520, 720) {
        val recorded = Recorded()
        setContent {
            MaterialTheme {
                NaviampPlaybackOutputPickerDialog(
                    NaviampPlaybackOutputPickerUi(visible = true, rows = listOf(local, den,
                        NaviampPlaybackOutputRowUi("cast-chooser", NaviampPlaybackOutputKind.CastChooser, ""))),
                    recorded.actions,
                )
            }
        }
        onNodeWithText("Cast to a device").assertIsDisplayed().performClick()
        assertEquals(listOf("cast-chooser"), recorded.selected)
    }

    @Test
    fun nowPlayingShowsThePlayOnButtonForConnectDevicesWithoutCast() = runDesktopComposeUiTest(1000, 740) {
        var pickerRequests = 0
        val connectOutputs = mutableStateOf(true)
        setContent {
            NaviampWindowEnvironment(NaviampWindowController({ true }, NaviampWindowSnapshot()),
                app.naviamp.domain.settings.DesktopShortcutPlatform.MacOS) {
                NaviampNowPlayingPanel(
                    nowPlaying = NowPlayingUi(id = "song", title = "Song", subtitle = "Artist", stateLabel = "Paused",
                        castAvailable = false, connectOutputsAvailable = connectOutputs.value),
                    colors = NaviampColors(),
                    actions = NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}, onCastPicker = { pickerRequests++ }),
                )
            }
        }
        onNodeWithContentDescription("Play on").assertIsDisplayed().performClick()
        runOnIdle { assertEquals(1, pickerRequests); connectOutputs.value = false }
        onNodeWithContentDescription("Play on").assertDoesNotExist()
        onNodeWithContentDescription("Cast to a device").assertDoesNotExist()
    }

    @Test
    fun desktopCastProblemsKeepTheirRetry() = runDesktopComposeUiTest(520, 720) {
        val recorded = Recorded()
        setContent {
            MaterialTheme {
                NaviampPlaybackOutputPickerDialog(
                    NaviampPlaybackOutputPickerUi(visible = true, rows = listOf(local),
                        castProblem = NaviampCastPickerProblemUi.Discovery),
                    recorded.actions,
                )
            }
        }
        onNodeWithText("Could not search for Cast devices. Check your network and retry.").assertIsDisplayed()
        onNodeWithText("Retry").performClick()
        assertEquals(1, recorded.retried)
    }
}
