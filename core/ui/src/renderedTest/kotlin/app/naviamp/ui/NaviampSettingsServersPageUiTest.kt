package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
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
    private var pendingDeletion by mutableStateOf<NaviampServerDeletionUi?>(null)
    private var deletingSourceIds by mutableStateOf(emptySet<String>())
    /** Now Playing takes the place of the settings in a wide window, without a change of route. */
    private var coveredByNowPlaying by mutableStateOf(false)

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

    @Test fun aConnectionSaysWhichLibrariesItUses() = runComposeUiTest {
        connections = listOf(Home.copy(allLibrariesSelected = true), Work.copy(selectedLibrarySummary = "Jazz"))
        openPage()
        onNodeWithText("Libraries: All accessible libraries").assertExists()
        onNodeWithText("Libraries: Jazz").assertExists()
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
        waitForIdle()
        // The dialog waits for Core to say what would be deleted.
        assertEquals(listOf("requestDelete:work"), calls)
        onNodeWithText("Delete").assertDoesNotExist()
    }

    // Core has no way to tell that the page is gone, also while it is still reading what would be deleted.
    @Test fun leavingThePageDropsTheConfirmationAlsoWhileItIsStillBeingRead() = runComposeUiTest {
        width = 850
        openPage()
        onAllNodesWithContentDescription("Delete connection")[1].performClick()
        onNodeWithTag(NaviampSettingsCategory.Playback.id).performClick()
        waitForIdle()
        assertEquals(listOf("requestDelete:work", "cancelDelete"), calls)

        calls.clear()
        onNodeWithTag(NaviampSettingsCategory.ServersLibraries.id).performClick()
        waitForIdle()
        coveredByNowPlaying = true
        waitForIdle()
        assertEquals(listOf("cancelDelete"), calls)
    }

    @Test fun openingTheFormDropsTheConfirmationAlsoWhileItIsStillBeingRead() = runComposeUiTest {
        openPage()
        onAllNodesWithContentDescription("Delete connection")[1].performClick()
        formOpen = true
        waitForIdle()
        assertEquals(listOf("requestDelete:work", "cancelDelete"), calls)
    }

    @Test fun theConfirmationStartsOnCancel() = runComposeUiTest {
        lateinit var inputMode: InputModeManager
        setContent {
            inputMode = LocalInputModeManager.current
            Settings()
        }
        // Buttons take focus only for a keyboard or remote.
        runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        onNodeWithTag(NaviampSettingsCategory.ServersLibraries.id).performClick()
        waitForIdle()
        pendingDeletion = NaviampServerDeletionUi(Work, downloadCount = 0, downloadBytes = 0, unsentChangeCount = 0)
        waitForIdle()
        onNodeWithText("Cancel").assertIsFocused()
    }

    @Test fun theConfirmationSaysEverythingThatWillGoAndDeletesOnlyWhenConfirmed() = runComposeUiTest {
        pendingDeletion = NaviampServerDeletionUi(Work, downloadCount = 12, downloadBytes = 3L * 1024 * 1024, unsentChangeCount = 2)
        openPage()
        onNodeWithText(REMOVES).assertExists()
        onNodeWithText("12 downloaded songs will be deleted (3 MB).").assertExists()
        onNodeWithText("2 changes have not reached the server yet and will be lost.").assertExists()
        onNodeWithText(KEEPS_SERVER).assertExists()
        onNodeWithText("Cancel").assertExists()
        assertEquals(emptyList(), calls)
        onNodeWithText("Delete").performClick()
        assertEquals(listOf("delete:work"), calls)
    }

    @Test fun theConfirmationLeavesOutWhatDoesNotApplyAndCanBeDismissed() = runComposeUiTest {
        pendingDeletion = NaviampServerDeletionUi(Work, downloadCount = 0, downloadBytes = 0, unsentChangeCount = 0)
        openPage()
        onNodeWithText(REMOVES).assertExists()
        onNodeWithText(KEEPS_SERVER).assertExists()
        onNodeWithText("downloaded", substring = true).assertDoesNotExist()
        onNodeWithText("reached the server", substring = true).assertDoesNotExist()

        onNodeWithText("Cancel").performClick()
        runOnIdle { assertNotNull(back.currentHandler).invoke() }
        waitForIdle()
        assertEquals(listOf("cancelDelete", "cancelDelete"), calls)
    }

    @Test fun oneSongAndOneChangeAreSaidInTheSingular() = runComposeUiTest {
        pendingDeletion = NaviampServerDeletionUi(Work, downloadCount = 1, downloadBytes = 512, unsentChangeCount = 1)
        openPage()
        onNodeWithText("1 downloaded song will be deleted (512 B).").assertExists()
        onNodeWithText("1 change has not reached the server yet and will be lost.").assertExists()
    }

    @Test fun aServerBeingDeletedSaysSoAndOffersNoActions() = runComposeUiTest {
        deletingSourceIds = setOf("work", "work-folder")
        openPage()
        onNodeWithText("Deleting Work server...").assertExists()
        onNodeWithText("Connect").assertIsNotEnabled()
        onAllNodesWithContentDescription("Edit connection")[1].assertIsNotEnabled()
        onAllNodesWithContentDescription("Delete connection")[1].assertIsNotEnabled()
        onAllNodesWithContentDescription("Edit connection")[0].assertIsEnabled()
        onNodeWithText("Reconnect").assertIsEnabled()

        deletingSourceIds = emptySet()
        waitForIdle()
        onNodeWithText("Deleting", substring = true).assertDoesNotExist()
        onNodeWithText("Connect").assertIsEnabled()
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
        assertEquals(listOf("cancelDelete", "cancel", "cancelDelete"), calls)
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
        assertEquals(listOf("cancelDelete", "cancel", "cancelDelete"), calls)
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
        assertEquals(emptyList(), calls.filter { it != "cancelDelete" })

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
            if (!coveredByNowPlaying) NaviampSharedSettingsContent(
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
                pendingDeletion = pendingDeletion,
                deletingSourceIds = deletingSourceIds,
                onRequestDeleteSavedConnection = { calls += "requestDelete:${it.id}" },
                onCancelDeleteSavedConnection = { calls += "cancelDelete" },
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
        const val REMOVES = "Delete Work server? This removes the server and everything Naviamp saved for it, " +
            "including its library, favorites, history and play queue."
        const val KEEPS_SERVER = "Nothing on the server itself is changed."
        val Home = NaviampSavedConnectionUi("home", "Home server", "https://home.example", "me", current = true)
        val Work = NaviampSavedConnectionUi("work", "Work server", "https://work.example", "me")
    }
}
