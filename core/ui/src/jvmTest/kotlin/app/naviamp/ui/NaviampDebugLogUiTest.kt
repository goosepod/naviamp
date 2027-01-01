package app.naviamp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import app.naviamp.domain.diagnostics.NaviampIncidentKind
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals

@Suppress("DEPRECATION")
@OptIn(ExperimentalTestApi::class)
class NaviampDebugLogUiTest {
    private class FakeClipboard : ClipboardManager {
        var copied: AnnotatedString? = null
        override fun getText(): AnnotatedString? = copied
        override fun setText(annotatedString: AnnotatedString) { copied = annotatedString }
    }

    @Test
    fun aboutShowsNoCrashesAndDispatchesPreviewAndConfirmedClear() = runComposeUiTest {
        var opened = 0
        var cleared = 0
        setContent { DebugLogPage(NaviampDebugLogSummaryUi(), { opened++ }, { cleared++ }) }
        onNodeWithTag(NaviampSettingIds.DiagnosticsDebugLog.value).performScrollTo()
            .assertTextContains("No crashes recorded.")
            .assertTextContains("Preview report")
            .performClick()
        assertEquals(1, opened)
        onNodeWithTag(NaviampSettingIds.DiagnosticsClearDebugLog.value).performScrollTo().performClick()
        assertEquals(0, cleared)
        onNodeWithText("Delete the debug log and the last crash report from this device?").assertIsDisplayed()
        onNodeWithText("Delete").performClick()
        assertEquals(1, cleared)
    }

    @Test
    fun aboutShowsTheLastUnexpectedClose() = runComposeUiTest {
        setContent {
            DebugLogPage(NaviampDebugLogSummaryUi(1_800_000_000_000L, NaviampIncidentKind.UnexpectedClose), {}, {})
        }
        onNodeWithTag(NaviampSettingIds.DiagnosticsDebugLog.value).performScrollTo()
            .assertTextContains("Last unexpected close:", substring = true)
    }

    @Composable
    private fun DebugLogPage(summary: NaviampDebugLogSummaryUi, onOpen: () -> Unit, onClear: () -> Unit) =
        NaviampSharedSettingsContent(
            colors = NaviampColors.Dark,
            playbackSettings = PlaybackSettings(),
            debugLog = summary,
            onOpenDebugReport = onOpen,
            onClearDebugLog = onClear,
            onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
            onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
            onInterfaceSettingsChanged = {}, onPlaybackSettingsChanged = {}, onPlaybackSettingsChangedAndRedownload = {},
            onCacheSettingsChanged = {}, onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
            categoryRequest = remember { NaviampSettingsRequest(NaviampSettingsCategory.AboutDiagnostics) },
        )

    @Test
    fun reportCopiesExactlyTheSnapshotAndSharesItsId() = runComposeUiTest {
        val clipboard = FakeClipboard()
        var sharedId: Long? = null
        var closed = 0
        val report = NaviampDebugReportUi(snapshotId = 7, text = "Naviamp debug report\nline two", saveInsteadOfShare = false)
        setContent {
            CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                NaviampDebugReportContent(NaviampColors.Dark, report, NaviampDebugReportActions({ closed++ }, { sharedId = it }))
            }
        }
        onNodeWithText("line two", substring = true).assertIsDisplayed()
        onNodeWithText("Copy").performClick()
        assertEquals(report.text, clipboard.copied?.text)
        onNodeWithText("Share").performClick()
        assertEquals(7L, sharedId)
        onNodeWithText("Close").performClick()
        assertEquals(1, closed)
    }

    @Test
    fun desktopReportOffersSaveInsteadOfShare() = runComposeUiTest {
        var sharedId: Long? = null
        setContent {
            NaviampDebugReportContent(
                NaviampColors.Dark,
                NaviampDebugReportUi(3, "text", saveInsteadOfShare = true),
                NaviampDebugReportActions({}, { sharedId = it }),
            )
        }
        onNodeWithText("Save").performClick()
        assertEquals(3L, sharedId)
    }

    @Test
    fun crashNoticeWordingFollowsTheKindAndBothButtonsDispatch() = runComposeUiTest {
        var opened = 0
        var dismissed = 0
        val kind = androidx.compose.runtime.mutableStateOf(NaviampIncidentKind.UnexpectedClose)
        setContent {
            NaviampCrashNotice(NaviampColors.Dark, NaviampCrashNoticeUi("id", kind.value), NaviampCrashNoticeActions({ opened++ }, { dismissed++ }))
        }
        onNodeWithText("Naviamp closed unexpectedly.").assertIsDisplayed()
        onNodeWithText("View report").performClick()
        onNodeWithText("Close").performClick()
        assertEquals(1, opened)
        assertEquals(1, dismissed)
        runOnIdle { kind.value = NaviampIncidentKind.ForegroundMemoryKill }
        onNodeWithText("Android closed Naviamp while it was in use, likely to free memory.").assertIsDisplayed()
    }
}
