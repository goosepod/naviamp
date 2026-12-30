package app.naviamp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import app.naviamp.domain.settings.PlaybackSettings
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The delete confirmation on a small screen with large text in a long language. */
@OptIn(ExperimentalTestApi::class)
class NaviampServerDeletionDialogUiTest {
    @Test fun everyLineCanBeScrolledToAndTheButtonsStayOnScreen() = smallScreen {
        LINES.forEach { onNodeWithText(it).assertExists() }
        assertFalse(endShown(LINES.last()), "The text must not fit, or this proves nothing")

        repeat(40) { onNodeWithTag(NaviampServerDeletionTextTestTag).performTouchInput { swipeUp() } }

        assertTrue(endShown(LINES.last()))
        onNodeWithText(CANCEL).assertIsDisplayed()
        onNodeWithText(DELETE).assertIsDisplayed()
    }

    @Test fun aKeyboardOrRemoteCanScrollTheText() = smallScreen {
        onNodeWithText(CANCEL).assertIsFocused().performKeyInput {
            withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) }
        }
        val text = onNodeWithTag(NaviampServerDeletionTextTestTag)
        text.assertIsFocused()

        pressUntil(Key.DirectionDown) { endShown(LINES.last()) }
        pressUntil(Key.DirectionUp) { onNodeWithText(LINES.first()).fetchSemanticsNode().positionInRoot.y >=
            text.fetchSemanticsNode().positionInRoot.y }

        text.assertIsFocused()
    }

    @Test fun upFromEitherButtonReachesTheTextAndDownAtItsEndReturnsToCancel() = smallScreen {
        val text = onNodeWithTag(NaviampServerDeletionTextTestTag)
        onNodeWithText(CANCEL).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        text.assertIsFocused()

        pressUntil(Key.DirectionDown) { endShown(LINES.last()) }
        pressDownAtTheEnd()
        onNodeWithText(CANCEL).assertIsFocused().performKeyInput { pressKey(Key.Tab) }

        onNodeWithText(DELETE).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        text.assertIsFocused()
        pressDownAtTheEnd()
        onNodeWithText(CANCEL).assertIsFocused()
    }

    @Test fun upStaysOnTheButtonWhenTheTextFits() = screen(width = 480, height = 900) {
        assertTrue(endShown(LINES.last()))
        onNodeWithText(CANCEL).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        onNodeWithText(CANCEL).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithText(CANCEL).assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(DELETE).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        onNodeWithText(DELETE).assertIsFocused()
    }

    /** The desktop app draws the dialog in its own window. */
    @Test fun tabVisitsOnlyTheButtonsAndTheTextInTheDesktopDialog() = screen(width = 480, height = 320, ownedWindows = true) {
        val text = onNodeWithTag(NaviampServerDeletionTextTestTag)
        onNodeWithText(CANCEL).assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(DELETE).assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        text.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(CANCEL).assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        text.assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        onNodeWithText(DELETE).assertIsFocused()
    }

    /** More than once, because an animation may still have a fraction of a pixel left to scroll. */
    private fun ComposeUiTest.pressDownAtTheEnd() = repeat(3) {
        focused().performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
        onNodeWithText(DELETE).assertIsNotFocused()
    }

    private fun ComposeUiTest.focused() = onNode(isFocused() and (hasTestTag(NaviampServerDeletionTextTestTag) or hasClickAction()))

    private fun ComposeUiTest.pressUntil(key: Key, done: () -> Boolean) {
        repeat(60) {
            if (done()) return
            onNodeWithTag(NaviampServerDeletionTextTestTag).performKeyInput { pressKey(key) }
            waitForIdle()
        }
        assertTrue(done(), "Pressing $key did not get there")
    }

    /** Whether the last row of a paragraph, which may be taller than the visible text, is in view. */
    private fun ComposeUiTest.endShown(line: String): Boolean {
        val text = onNodeWithTag(NaviampServerDeletionTextTestTag).fetchSemanticsNode().boundsInRoot
        val paragraph = onNodeWithText(line).fetchSemanticsNode()
        val end = paragraph.positionInRoot.y + paragraph.size.height
        return paragraph.size.height > 0 && end > text.top && end <= text.bottom + 0.5f
    }

    private fun smallScreen(test: ComposeUiTest.() -> Unit) = screen(width = 480, height = 320, test = test)

    private fun screen(width: Int, height: Int, ownedWindows: Boolean = false, test: ComposeUiTest.() -> Unit) {
        val language = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ru"))
        try {
            runDesktopComposeUiTest(width, height) {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(1f, 2f), LocalNaviampOwnedPopupWindows provides ownedWindows) {
                        val work = NaviampSavedConnectionUi("work", "Work", "https://work.example", "me")
                        NaviampSharedSettingsContent(
                            colors = NaviampColors.Dark,
                            playbackSettings = PlaybackSettings(),
                            savedConnections = listOf(work),
                            pendingDeletion = NaviampServerDeletionUi(work, downloadCount = 12,
                                downloadBytes = 3L * 1024 * 1024, unsentChangeCount = 2),
                            categoryRequest = NaviampSettingsRequest(NaviampSettingsCategory.ServersLibraries),
                            onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {},
                            onConnectSavedConnection = {}, onRequestDeleteSavedConnection = {},
                            onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {},
                            onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                            onInterfaceSettingsChanged = {}, onPlaybackSettingsChanged = {},
                            onPlaybackSettingsChangedAndRedownload = {}, onCacheSettingsChanged = {},
                            onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
                        )
                    }
                }
                waitForIdle()
                test()
            }
        } finally { Locale.setDefault(language) }
    }

    private companion object {
        const val CANCEL = "Отмена"
        const val DELETE = "Удалить"
        val LINES = listOf(
            "Удалить Work? Будут удалены сервер и всё, что Naviamp сохранил для него, включая медиатеку, " +
                "избранное, историю воспроизведения и очередь.",
            "Будет удалено 12 загруженных треков (3 MB).",
            "2 изменения ещё не переданы на сервер и будут потеряны.",
            "На самом сервере ничего не изменится.",
        )
    }
}
