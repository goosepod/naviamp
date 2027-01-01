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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.ApplicationUpdateChannel
import app.naviamp.domain.settings.DesktopShortcutPlatform
import app.naviamp.domain.settings.InterfaceLanguage
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsAppLanguagePageUiTest {
    private val back = NaviampSystemBackDispatcher()
    private var settings by mutableStateOf(InterfaceSettings())
    private val writes = mutableListOf<InterfaceSettings>()
    private val calls = mutableListOf<String>()
    private var sync by mutableStateOf(false)
    private var syncStatus by mutableStateOf<String?>(null)
    private var connecting by mutableStateOf(false)
    private var platform by mutableStateOf<DesktopShortcutPlatform?>(null)
    private var screenAwake by mutableStateOf(NaviampScreenAwakeUi())

    @Test fun settingsSyncAppearsOnlyWithASyncActionAndEachRowRunsItsOwn() = runComposeUiTest {
        openPage()
        SyncRows.forEach { row(it).assertDoesNotExist() }
        onNodeWithText("Settings sync and transfer").assertDoesNotExist()

        sync = true
        syncStatus = "Settings sync is up to date."
        waitForIdle()
        onNode(isHeading() and hasText("Settings sync and transfer")).assertExists()
        onNodeWithText("Use a folder managed by", substring = true).assertExists()
        onNodeWithText("Settings sync is up to date.").assertExists()
        row(NaviampSettingIds.AppSyncAuto).assertIsOff().performClick()
        row(NaviampSettingIds.AppSyncChooseFolder).performClick()
        row(NaviampSettingIds.AppSyncNow).performClick()
        row(NaviampSettingIds.AppSyncExportLocal).performClick()
        row(NaviampSettingIds.AppSyncImport).performClick()
        assertEquals(listOf("auto:true", "choose", "sync", "export", "import"), calls)

        connecting = true
        waitForIdle()
        SyncRows.forEach { row(it).assertIsNotEnabled() }
        assertEquals(emptyList(), writes)
    }

    @Test fun keyboardShortcutsNeedADesktopPlatformAndOpenTheirOwnPage() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.AppKeyboardShortcuts).assertDoesNotExist()

        platform = DesktopShortcutPlatform.entries.first()
        waitForIdle()
        row(NaviampSettingIds.AppKeyboardShortcuts).assertTextContains("Off").performClick()
        waitForIdle()
        row(NaviampSettingIds.AppLanguage).assertDoesNotExist()
        onNode(isHeading() and hasText("Keyboard Shortcuts")).assertExists()
        assertEquals(emptyList(), writes)

        onNodeWithText("Play/Pause").performClick()
        onNodeWithText("Press a key together with at least one modifier").assertIsDisplayed()
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        assertEquals(emptyList(), writes)
        onNodeWithText("Global keyboard shortcuts").performClick()
        assertEquals(true, writes.single().globalKeyboardShortcuts.enabled)

        pressBack()
        row(NaviampSettingIds.AppKeyboardShortcuts).assertTextContains("On")
    }

    @Test fun keepScreenAwakeIsOfferedOnlyWhereTheHostCanDoIt() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.AppKeepScreenAwake).assertDoesNotExist()

        screenAwake = NaviampScreenAwakeUi(available = true)
        waitForIdle()
        row(NaviampSettingIds.AppKeepScreenAwake).assertTextContains("Prevent automatic display sleep", substring = true)
        screenAwake = NaviampScreenAwakeUi(available = true, failed = true)
        waitForIdle()
        row(NaviampSettingIds.AppKeepScreenAwake)
            .assertTextContains("Could not change display sleep prevention", substring = true)
            .assertIsOff()
            .performClick()
        assertEquals(InterfaceSettings(keepScreenAwake = true), writes.single())
    }

    @Test fun theReleaseChannelShowsOnlyWithNotificationsAndIsStoredOnlyWhenChosen() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.AppUpdateNotifications).assertIsOn()
        row(NaviampSettingIds.AppUpdateChannel).assertState("Stable")
        assertEquals(emptyList(), writes)

        row(NaviampSettingIds.AppUpdateChannel).performClick()
        option("Beta").assertTextContains("Notify about beta releases as well as finished public releases.").performClick()
        waitForIdle()
        assertEquals(ApplicationUpdateChannel.Beta, writes.single().applicationUpdateChannel)

        row(NaviampSettingIds.AppUpdateNotifications).performClick()
        waitForIdle()
        row(NaviampSettingIds.AppUpdateChannel).assertDoesNotExist()
        assertEquals(false, writes.last().checkForUpdates)
        assertEquals(ApplicationUpdateChannel.Beta, writes.last().applicationUpdateChannel)
    }

    @Test fun theLanguageRowShowsTheStoredLanguageAndWritesTheChosenOne() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.AppLanguage).assertState("System Default")
        assertEquals(emptyList(), writes)
        row(NaviampSettingIds.AppLanguage).performClick()
        option("English").performScrollTo().performClick()
        waitForIdle()
        assertEquals(InterfaceSettings(language = InterfaceLanguage.English), writes.single())
        row(NaviampSettingIds.AppLanguage).assertState("English")
    }

    private fun ComposeUiTest.openPage() {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.AppLanguage.id).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.row(id: NaviampSettingId) = onNodeWithTag(id.value)

    private fun ComposeUiTest.option(name: String) = onNode(hasText(name) and hasClickAction() and hasAnyAncestor(isPopup()))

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
        LocalNaviampScreenAwakeUi provides screenAwake,
    ) {
        fun action(name: String): (() -> Unit)? = if (sync) ({ calls += name }) else null
        Box(Modifier.requiredSize(390.dp, 1500.dp)) {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                interfaceSettings = settings,
                playbackSettings = PlaybackSettings(),
                isConnecting = connecting,
                settingsSyncStatus = syncStatus,
                onSyncSettingsNow = action("sync"),
                onChooseSettingsSyncFolder = action("choose"),
                onExportSettingsSyncFolder = action("export"),
                onImportSettingsSyncFile = action("import"),
                onSettingsSyncAutoExportChanged = if (sync) ({ calls += "auto:$it" }) else null,
                onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                onInterfaceSettingsChanged = { writes += it; settings = it },
                onPlaybackSettingsChanged = { error("Unexpected playback change") },
                onPlaybackSettingsChangedAndRedownload = { error("Unexpected download change") },
                onCacheSettingsChanged = { error("Unexpected cache change") },
                onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
                desktopShortcutPlatform = platform,
            )
        }
    }

    private companion object {
        val SyncRows = listOf(
            NaviampSettingIds.AppSyncAuto, NaviampSettingIds.AppSyncChooseFolder, NaviampSettingIds.AppSyncNow,
            NaviampSettingIds.AppSyncExportLocal, NaviampSettingIds.AppSyncImport,
        )
    }
}
