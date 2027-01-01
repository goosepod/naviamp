package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.diagnostics.NaviampIncidentKind
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsAboutDiagnosticsPageUiTest {
    private val back = NaviampSystemBackDispatcher()
    private var playback by mutableStateOf(PlaybackSettings())
    private val writes = mutableListOf<PlaybackSettings>()
    private val calls = mutableListOf<String>()
    private var report by mutableStateOf(true)
    private var stats by mutableStateOf(true)
    private var running by mutableStateOf<NaviampSettingId?>(null)
    private var debugLog by mutableStateOf(NaviampDebugLogSummaryUi())
    private var diagnostics by mutableStateOf(NaviampDiagnosticsUi())
    private var about = NaviampAboutUi(version = "v9.8.7", buildNumber = "65")

    @Test fun aboutNamesTheVersionAndSourceAndCreditsFanartTv() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.AboutVersion).assertTextContains("Version").assertTextContains("v9.8.7 Build 65")
        row(NaviampSettingIds.AboutInstallSource).assertTextContains("Install source").assertTextContains("Unknown")
        row(NaviampSettingIds.AboutUpdateOffer).assertDoesNotExist()
        row(NaviampSettingIds.AboutFanartTvCredit).assertExists()
        onNodeWithTag("fanart_tv_credit").assertHasClickAction()
        onNodeWithText("A GoosePod Production").assertExists()
    }

    @Test fun thanksLicensesAndChangelogOpenBelowThePageAndBackReturnsToIt() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.AboutThanks).performClick()
        waitForIdle()
        onNodeWithText("Libraries").assertExists()
        onNodeWithText(about.libraries.first()).assertExists()
        onNodeWithTag("fanart_tv_credit").assertExists()
        pressBack()

        row(NaviampSettingIds.AboutLicenses).performClick()
        waitForIdle()
        onNodeWithText(NaviampLegalNotices.first().body).assertExists()
        pressBack()

        row(NaviampSettingIds.AboutChangelog).performClick()
        waitForIdle()
        onNode(isHeading() and hasText("Changelog")).assertExists()
        onNodeWithText("Latest Changes").assertExists()
        about.changelog.flatMap { it.entries }.forEach { onNodeWithText(it).assertExists() }
        row(NaviampSettingIds.DiagnosticsResetDatabase).assertDoesNotExist()
        pressBack()
        row(NaviampSettingIds.AboutChangelog).assertExists()
    }

    @Test fun theDebugLogRowsNeedTheReportActionsAndClearingAsksFirst() = runComposeUiTest {
        report = false
        openPage()
        row(NaviampSettingIds.DiagnosticsDebugLog).assertDoesNotExist()
        row(NaviampSettingIds.DiagnosticsClearDebugLog).assertDoesNotExist()

        report = true
        waitForIdle()
        row(NaviampSettingIds.DiagnosticsDebugLog).assertTextContains("No crashes recorded.").performClick()
        assertEquals(listOf("open"), calls)
        debugLog = NaviampDebugLogSummaryUi(1_800_000_000_000L, NaviampIncidentKind.UnexpectedClose)
        waitForIdle()
        row(NaviampSettingIds.DiagnosticsDebugLog).assertTextContains("Last unexpected close:", substring = true)

        confirm(NaviampSettingIds.DiagnosticsClearDebugLog, "Delete the debug log and the last crash report from this device?", "Delete")
        assertEquals(listOf("open", "clearLog"), calls)
        assertEquals(emptyList(), writes)
    }

    @Test fun debugLoggingDiagnosticsAndStats() = runComposeUiTest {
        stats = false
        openPage()
        row(NaviampSettingIds.DiagnosticsStatsForNerds).assertDoesNotExist()
        row(NaviampSettingIds.DiagnosticsReport).assertTextContains("Diagnostics will appear after the app initializes.")
        row(NaviampSettingIds.DiagnosticsDebugLogging)
            .assertTextContains("Records more detail for troubleshooting. Crashes are always recorded.")
            .assertIsOff()
            .performClick()
        assertEquals(PlaybackSettings(debugLoggingEnabled = true), writes.single())

        diagnostics = NaviampDiagnosticsUi(listOf(NaviampDiagnosticsSectionUi("Server", listOf("Type" to "Navidrome"))))
        stats = true
        waitForIdle()
        row(NaviampSettingIds.DiagnosticsReport).assertTextContains("Navidrome")
        row(NaviampSettingIds.DiagnosticsStatsForNerds).performClick()
        assertEquals(listOf("stats"), calls)
    }

    @Test fun theLocalDataActionsSitInTheirOwnCardAndEachAsksFirst() = runComposeUiTest {
        openPage()
        val card = hasAnyAncestor(hasTestTag(NaviampSettingsDestructiveDataTag))
        listOf(
            NaviampSettingIds.DiagnosticsClearCache, NaviampSettingIds.DiagnosticsClearLibrary,
            NaviampSettingIds.DiagnosticsResetDatabase,
        ).forEach { onNode(hasTestTag(it.value) and card).assertExists(it.value) }
        onNode(card and SemanticsMatcher.keyIsDefined(NaviampSettingAnchorKey) and
            hasTestTag(NaviampSettingIds.DiagnosticsRefreshLibrary.value)).assertDoesNotExist()

        row(NaviampSettingIds.DiagnosticsRefreshLibrary).performClick()
        assertEquals(listOf("refresh"), calls)

        confirm(NaviampSettingIds.DiagnosticsClearCache, "This removes cached images", "Clear cache")
        confirm(NaviampSettingIds.DiagnosticsClearLibrary, "This removes the local library index", "Clear library")
        confirm(NaviampSettingIds.DiagnosticsResetDatabase, "This removes saved servers", "Reset database")
        assertEquals(listOf("refresh", "cache", "library", "database"), calls)
    }

    @Test fun aRunningActionShowsAndNoOtherCanStart() = runComposeUiTest {
        openPage()
        val rows = listOf(
            NaviampSettingIds.DiagnosticsRefreshLibrary, NaviampSettingIds.DiagnosticsClearCache,
            NaviampSettingIds.DiagnosticsClearLibrary, NaviampSettingIds.DiagnosticsResetDatabase,
        )
        rows.forEach { row(it).assertIsEnabled() }

        running = NaviampSettingIds.DiagnosticsClearLibrary
        waitForIdle()
        rows.forEach { row(it).assertIsNotEnabled() }
        onAllNodesWithText("Working…", substring = true).assertCountEquals(1)
        row(NaviampSettingIds.DiagnosticsClearLibrary).assertTextContains("Working…").performClick()
        onNode(isDialog()).assertDoesNotExist()

        running = null
        waitForIdle()
        rows.forEach { row(it).assertIsEnabled() }
        onNodeWithText("Working…").assertDoesNotExist()
    }

    /** Opens the row's confirmation, first turning it down and then accepting it. */
    private fun ComposeUiTest.confirm(id: NaviampSettingId, message: String, button: String) {
        val before = calls.toList()
        val dialogButton = hasClickAction() and hasAnyAncestor(isDialog())
        row(id).performClick()
        onNodeWithText(message, substring = true).assertIsDisplayed()
        onNode(dialogButton and hasText("Cancel")).performClick()
        waitForIdle()
        onNode(isDialog()).assertDoesNotExist()
        assertEquals(before, calls)

        row(id).performClick()
        onNode(dialogButton and hasText(button)).performClick()
        waitForIdle()
        onNode(isDialog()).assertDoesNotExist()
    }

    private fun ComposeUiTest.openPage() {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.AboutDiagnostics.id).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.row(id: NaviampSettingId) = onNodeWithTag(id.value)

    private fun ComposeUiTest.pressBack() {
        runOnIdle { assertNotNull(back.currentHandler).invoke() }
        waitForIdle()
    }

    /** Half density, so that the whole page fits in the test window. */
    @Composable
    private fun Settings() = CompositionLocalProvider(
        LocalDensity provides Density(0.5f, 1f),
        LocalNaviampSystemBackDispatcher provides back,
    ) {
        fun action(name: String): () -> Unit = { calls += name }
        Box(Modifier.requiredSize(390.dp, 1500.dp)) {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                playbackSettings = playback,
                about = about,
                diagnostics = diagnostics,
                debugLog = debugLog,
                onOpenDebugReport = action("open").takeIf { report },
                onClearDebugLog = action("clearLog").takeIf { report },
                onOpenStatsForNerds = action("stats").takeIf { stats },
                onClearCache = action("cache"), onClearLibrary = action("library"),
                onRefreshLibrary = action("refresh"), onResetDatabase = action("database"),
                runningMaintenance = running,
                onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                onInterfaceSettingsChanged = { error("Unexpected interface change") },
                onPlaybackSettingsChanged = { writes += it; playback = it },
                onPlaybackSettingsChangedAndRedownload = { error("Unexpected download change") },
                onCacheSettingsChanged = { error("Unexpected cache change") },
                onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
            )
        }
    }
}
