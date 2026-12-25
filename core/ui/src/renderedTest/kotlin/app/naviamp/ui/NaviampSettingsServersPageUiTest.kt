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
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsServersPageUiTest {
    private val back = NaviampSystemBackDispatcher()
    private val calls = mutableListOf<String>()
    private var connecting by mutableStateOf(false)
    private var formOpen by mutableStateOf(false)
    private var width by mutableStateOf(390)
    private val formPresence = NaviampSettingsConnectionFormPresence()
    private var connections by mutableStateOf(listOf(Home, Work))

    @Test fun theConnectionCardsStandInForTheTelevisionRowsAndSettingsSyncIsElsewhere() = runComposeUiTest {
        openPage()
        // The television forms of these are text and buttons of the connection cards here.
        row(NaviampSettingIds.ServersEditCurrent).assertDoesNotExist()
        row(NaviampSettingIds.ServersStatus).assertDoesNotExist()
        onNodeWithText("Settings Sync").assertDoesNotExist()
        onNodeWithText("Sync now").assertDoesNotExist()
        onNodeWithText("Home server").assertExists()
        onNodeWithText("https://work.example").assertExists()
        assertEquals(emptyList(), calls)
    }

    @Test fun anEmptyListSaysSoAndStillOffersANewConnection() = runComposeUiTest {
        connections = emptyList()
        openPage()
        onNodeWithText("No saved connections yet.").assertExists()
        row(NaviampSettingIds.ServersNewConnection).performClick()
        assertEquals(listOf("new"), calls)
    }

    @Test fun savedConnectionsKeepTheirActionsAndDeletingAsksFirst() = runComposeUiTest {
        openPage()
        onNodeWithText("Connect").performClick()
        onNodeWithText("Reconnect").performClick()
        onAllNodesWithContentDescription("Edit connection")[0].performClick()
        assertEquals(listOf("connect:work", "connect:home", "edit:home"), calls)

        calls.clear()
        onAllNodesWithContentDescription("Delete connection")[1].performClick()
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        assertEquals(emptyList(), calls)
        onAllNodesWithContentDescription("Delete connection")[1].performClick()
        onNodeWithText("Delete").performClick()
        assertEquals(listOf("delete:work"), calls)
    }

    @Test fun nothingCanBeChangedWhileConnecting() = runComposeUiTest {
        connecting = true
        openPage()
        row(NaviampSettingIds.ServersNewConnection).assertIsNotEnabled()
        onAllNodesWithContentDescription("Edit connection")[0].assertIsNotEnabled()
        onAllNodesWithContentDescription("Delete connection")[0].assertIsNotEnabled()
        onNodeWithText("Connect").assertIsNotEnabled()
    }

    @Test fun theConnectionFormTakesThePageAndBackCancelsIt() = runComposeUiTest {
        openPage()
        formOpen = true
        waitForIdle()
        onNodeWithTag(ConnectionNameFieldTestTag).assertExists()
        row(NaviampSettingIds.ServersConnections).assertDoesNotExist()
        row(NaviampSettingIds.ServersNewConnection).assertDoesNotExist()
        runOnIdle { assertNotNull(back.currentHandler).invoke() }
        waitForIdle()
        assertEquals(listOf("cancel"), calls)
        row(NaviampSettingIds.ServersConnections).assertExists()
    }

    @Test fun theOpenFormHasOneBackAndItCancels() = runComposeUiTest {
        openPage()
        formOpen = true
        waitForIdle()
        onAllNodesWithContentDescription("Back").assertCountEquals(1)
        // The form's own Back would be a second one under the title.
        onNodeWithTag(ConnectionBackButtonTestTag).assertDoesNotExist()
        onNodeWithTag(ConnectionNameFieldTestTag).assertExists()
        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
        assertEquals(listOf("cancel"), calls)
        row(NaviampSettingIds.ServersConnections).assertExists()
        onAllNodesWithContentDescription("Back").assertCountEquals(1)
    }

    @Test fun theFormCountsAsOnScreenOnlyWhileItsPageIsShown() = runComposeUiTest {
        width = 850
        openPage()
        assertEquals(false, formPresence.onScreen)
        formOpen = true
        waitForIdle()
        assertEquals(true, formPresence.onScreen)

        onNodeWithTag(NaviampSettingsCategory.Playback.id).performClick()
        waitForIdle()
        assertEquals(false, formPresence.onScreen)
        assertEquals(emptyList(), calls)

        onNodeWithTag(NaviampSettingsCategory.ServersLibraries.id).performClick()
        waitForIdle()
        assertEquals(true, formPresence.onScreen)
        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
        assertEquals(false, formPresence.onScreen)
    }

    private fun ComposeUiTest.openPage() {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.ServersLibraries.id).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.row(id: NaviampSettingId) = onNodeWithTag(id.value)

    @Composable
    private fun Settings() = CompositionLocalProvider(
        LocalDensity provides Density(0.5f, 1f),
        LocalNaviampSystemBackDispatcher provides back,
        LocalNaviampSettingsConnectionFormPresence provides formPresence,
    ) {
        Box(Modifier.requiredSize(width.dp, 1500.dp)) {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                playbackSettings = PlaybackSettings(),
                savedConnections = connections,
                isConnecting = connecting,
                isConnectionFormOpen = formOpen,
                connectionForm = ConnectionFormState(),
                onEditConnection = {},
                onNewConnection = { calls += "new" },
                onEditSavedConnection = { calls += "edit:${it.id}" },
                onConnectSavedConnection = { calls += "connect:${it.id}" },
                onDeleteSavedConnection = { calls += "delete:${it.id}" },
                onConnectionFormChanged = {}, onConnect = {},
                onCancelConnectionForm = { calls += "cancel"; formOpen = false },
                onSyncSettingsNow = {},
                onInterfaceSettingsChanged = {}, onPlaybackSettingsChanged = {},
                onPlaybackSettingsChangedAndRedownload = {}, onCacheSettingsChanged = {},
                onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
            )
        }
    }

    private companion object {
        val Home = NaviampSavedConnectionUi("home", "Home server", "https://home.example", "me", current = true)
        val Work = NaviampSavedConnectionUi("work", "Work server", "https://work.example", "me")
    }
}
