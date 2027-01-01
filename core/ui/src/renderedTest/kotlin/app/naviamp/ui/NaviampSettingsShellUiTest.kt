package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.settings.DesktopShortcutPlatform
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsShellUiTest {
    private val back = NaviampSystemBackDispatcher()
    private var width by mutableStateOf(390)
    private var height by mutableStateOf(800)
    private var connect by mutableStateOf(NaviampConnectSettingsUi(available = true, localDeviceName = "Desk"))
    private var formOpen by mutableStateOf(false)
    private var request by mutableStateOf<NaviampSettingsRequest?>(null)
    private var settingsShown by mutableStateOf(true)
    private var requestsShown = 0
    private var writes = 0

    @Test fun onePaneListsTheGroupsAndOpensAPageWithBackToTheList() = runComposeUiTest {
        setContent { Settings() }
        listOf("Listening", "Personalization", "System").forEach { label ->
            onNode(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
        }
        NaviampSettingsCategory.entries.forEach { onNodeWithTag(it.id).assertExists() }
        onNodeWithText("Transitions, volume and equalizer", useUnmergedTree = true).assertExists()
        onNodeWithTag(NaviampSettingsSidebarTag).assertDoesNotExist()
        assertNull(back.currentHandler)

        open(NaviampSettingsCategory.Playback)
        pageTitle("Playback").assertIsDisplayed()
        onNodeWithContentDescription("Back").assertIsDisplayed()
        onNodeWithTag(NaviampSettingsRootTag).assertDoesNotExist()

        pressBack()
        onNodeWithTag(NaviampSettingsRootTag).assertIsDisplayed()
        assertNull(back.currentHandler)

        open(NaviampSettingsCategory.Playback)
        onNodeWithContentDescription("Back").performClick()
        onNodeWithTag(NaviampSettingsRootTag).assertIsDisplayed()
    }

    @Test fun backReturnsToTheSamePlaceInTheCategoryList() = runComposeUiTest {
        height = 400
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.AboutDiagnostics.id).performScrollTo().assertIsDisplayed()
        open(NaviampSettingsCategory.AboutDiagnostics)
        pressBack()
        onNodeWithTag(NaviampSettingsCategory.AboutDiagnostics.id).assertIsDisplayed()
    }

    @Test fun aCompactSidebarSitsBesideThePlaybackPageWithoutSubtitles() = runComposeUiTest {
        width = 850
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsSidebarTag).assertIsDisplayed()
        onNodeWithTag(NaviampSettingsCategory.Playback.id).assertIsSelected()
        onNodeWithTag(NaviampSettingsCategory.AudioQuality.id).assertIsNotSelected()
        pageTitle("Playback").assertIsDisplayed()
        onNodeWithText("Transitions, volume and equalizer", useUnmergedTree = true).assertDoesNotExist()
        // The list is already on screen, so Back leaves Settings.
        onNodeWithContentDescription("Back").assertDoesNotExist()
        assertNull(back.currentHandler)

        open(NaviampSettingsCategory.LibraryRadio)
        onNodeWithTag(NaviampSettingsCategory.LibraryRadio.id).assertIsSelected()
        pageTitle("Library & radio").assertIsDisplayed()
        assertNull(back.currentHandler)
    }

    @Test fun theWideSidebarAndThePageScrollIndependently() = runComposeUiTest {
        width = 1160
        height = 420
        setContent { Settings() }
        fun ComposeUiTest.top(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().positionInRoot.y
        val lastCategory = onNodeWithTag(NaviampSettingsCategory.AboutDiagnostics.id)
        val pageRow = onNodeWithText("Keep screen awake")

        open(NaviampSettingsCategory.AppLanguage)
        val list = top(lastCategory)
        pageRow.performScrollTo().assertIsDisplayed()
        assertEquals(list, top(lastCategory))

        val page = top(pageRow)
        lastCategory.performScrollTo().assertIsDisplayed()
        assertNotEquals(list, top(lastCategory))
        assertEquals(page, top(pageRow))
    }

    @Test fun resizingKeepsTheSelectedCategory() = runComposeUiTest {
        width = 1160
        setContent { Settings() }
        open(NaviampSettingsCategory.AudioQuality)
        resize(390)
        onNodeWithTag(NaviampSettingsSidebarTag).assertDoesNotExist()
        pageTitle("Audio quality").assertIsDisplayed()
        resize(1160)
        onNodeWithTag(NaviampSettingsCategory.AudioQuality.id).assertIsSelected()
        pageTitle("Audio quality").assertIsDisplayed()

        // The page two panes choose by themselves carries over too, with the list behind it.
        resize(390)
        pressBack()
        resize(850)
        resize(390)
        pageTitle("Playback").assertIsDisplayed()
        pressBack()
        onNodeWithTag(NaviampSettingsRootTag).assertIsDisplayed()
        assertEquals(0, writes)
    }

    @Test fun resizingKeepsADraftAndItsFocus() = runComposeUiTest {
        width = 969
        setContent { Settings() }
        open(NaviampSettingsCategory.ConnectedDevices)
        val name = onNode(hasPageTextInput())
        name.performClick()
        name.performTextReplacement("Kitchen")
        name.assertIsFocused()
        listOf(970, 600, 969).forEach { next ->
            resize(next)
            name.assertIsFocused().assertTextContains("Kitchen")
        }
        assertEquals(0, writes)
    }

    @Test fun aSubpageStaysOpenAcrossLayoutsAndBackClosesItBeforeThePage() = runComposeUiTest {
        width = 1160
        setContent { Settings() }
        open(NaviampSettingsCategory.NowPlayingLyrics)
        onNodeWithTag(NaviampSettingsSections.SwipeActions.id).performScrollTo().performClick()
        waitForIdle()
        val fill = NaviampSettingIds.NowPlayingFillArtwork.value
        onNodeWithTag(fill).assertDoesNotExist()

        // One pane adds a level that Back can leave; it must not get ahead of the open subpage.
        resize(390)
        onNodeWithTag(fill).assertDoesNotExist()
        pressBack()
        pageTitle("Now Playing & lyrics").assertIsDisplayed()
        onNodeWithTag(fill).assertExists()
        pressBack()
        onNodeWithTag(NaviampSettingsRootTag).assertIsDisplayed()
    }

    @Test fun aSubpageStandsAloneAndReturnsToTheRowThatOpenedIt() = runComposeUiTest {
        height = 320
        setContent { Settings() }
        open(NaviampSettingsCategory.AppLanguage)
        val row = onNodeWithTag(NaviampSettingIds.AppKeyboardShortcuts.value)
        row.performScrollTo()
        val before = row.fetchSemanticsNode().positionInRoot.y
        row.performClick()
        waitForIdle()
        onNodeWithTag(NaviampSettingIds.AppLanguage.value).assertDoesNotExist()
        // It opens at the top, with its title and first control in view.
        onNodeWithContentDescription("Back").assertIsDisplayed()
        pageTitle("Keyboard Shortcuts").assertIsDisplayed()
        inPage("Global keyboard shortcuts").assertIsDisplayed()

        pressBack()
        assertEquals(before, row.assertIsDisplayed().fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @Test fun aRequestOpensItsPageAndPointsOutTheRowOnce() = runComposeUiTest {
        setContent { Settings() }
        // The user left another page of this category open.
        open(NaviampSettingsCategory.DownloadsCache)
        onNodeWithTag(NaviampSettingIds.DownloadsQuality.value).performClick()
        waitForIdle()
        height = 300
        waitForIdle()

        mainClock.autoAdvance = false
        request = NaviampSettingsRequest(NaviampSettingsCategory.DownloadsCache, NaviampSettingIds.DownloadsStorageBudget)
        repeat(20) { mainClock.advanceTimeByFrame(); waitForIdle() }
        val row = onNodeWithTag(NaviampSettingIds.DownloadsStorageBudget.value)
        row.assertIsDisplayed()
        fun corner(): Color = row.captureToImage().toPixelMap()[1, 1]
        val during = corner()
        mainClock.advanceTimeBy(3_000)
        waitForIdle()
        assertNotEquals(during, corner())
        assertEquals(1, requestsShown)

        // Its emphasis is spent: coming back to the page does not repeat it.
        mainClock.autoAdvance = true
        height = 800
        onNodeWithTag(NaviampSettingIds.DownloadsQuality.value).performScrollTo().performClick()
        waitForIdle()
        mainClock.autoAdvance = false
        back.currentHandler!!.invoke()
        repeat(5) { mainClock.advanceTimeByFrame(); waitForIdle() }
        val returned = corner()
        mainClock.advanceTimeBy(3_000)
        assertEquals(returned, corner())
        assertEquals(1, requestsShown)
        assertEquals(0, writes)
    }

    @Test fun anOpenConnectionFormShowsServersAndLibraries() = runComposeUiTest {
        width = 850
        setContent { Settings() }
        open(NaviampSettingsCategory.Appearance)
        formOpen = true
        waitForIdle()
        onNodeWithTag(NaviampSettingsCategory.ServersLibraries.id).assertIsSelected()
        onNodeWithText("New connection").assertExists()
        pressBack()
        assertEquals(false, formOpen)
        pageTitle("Servers & libraries").assertIsDisplayed()
        onNodeWithText("Connections").assertIsDisplayed()
    }

    @Test fun aPageThatIsNoLongerAvailableGivesWayToTheList() = runComposeUiTest {
        setContent { Settings() }
        open(NaviampSettingsCategory.ConnectedDevices)
        connect = connect.copy(available = false)
        waitForIdle()
        onNodeWithTag(NaviampSettingsRootTag).assertIsDisplayed()
        onNodeWithTag(NaviampSettingsCategory.ConnectedDevices.id).assertDoesNotExist()

        width = 1160
        connect = connect.copy(available = true)
        waitForIdle()
        open(NaviampSettingsCategory.ConnectedDevices)
        connect = connect.copy(available = false)
        waitForIdle()
        onNodeWithTag(NaviampSettingsCategory.Playback.id).assertIsSelected()
        pageTitle("Playback").assertIsDisplayed()
    }

    @Test fun aRestoredPageWaitsForItsHostStateToLoad() = runComposeUiTest {
        setContent { Settings() }
        open(NaviampSettingsCategory.ConnectedDevices)
        settingsShown = false
        waitForIdle()
        connect = connect.copy(available = false)
        settingsShown = true
        waitForIdle()
        pageTitle("Connected devices").assertIsDisplayed()
        connect = connect.copy(available = true)
        waitForIdle()
        pageTitle("Connected devices").assertIsDisplayed()
        onNode(hasPageTextInput()).assertExists()
    }

    @Test fun everyCategoryHoldsTheControlsThatBelongToIt() = runComposeUiTest {
        width = 1160
        setContent { Settings() }
        val rows = mapOf(
            NaviampSettingsCategory.Playback to
                listOf("Transition", "Loudness leveling", "Equalizer", "Album playback", "Previous Click", "Start Playing on Launch"),
            NaviampSettingsCategory.AudioQuality to listOf("Wi-Fi / wired", "Stereo Downmix", "Advanced audio"),
            NaviampSettingsCategory.DownloadsCache to
                listOf("Downloaded Track Playback", "Offline Mode", "Enable audio prefetch", "Audio Cache Budget"),
            NaviampSettingsCategory.Appearance to
                listOf("App Background", "Font", "Square album artwork", "Show hover tooltips"),
            NaviampSettingsCategory.NowPlayingLyrics to
                listOf("Show album year", "Show volume bar", "Generate Waveforms", "Online Lyrics", "Swipe Actions"),
            NaviampSettingsCategory.LibraryRadio to
                listOf("Home Screen", "Presentation", "Artist page style", "Radio method", "Show album information", "Radio DJs"),
            NaviampSettingsCategory.ServersLibraries to listOf("New connection"),
            NaviampSettingsCategory.ConnectedDevices to listOf("Save name"),
            NaviampSettingsCategory.AppLanguage to
                listOf("Language", "Sync now", "Keyboard Shortcuts", "Notify me about updates", "Keep screen awake"),
            NaviampSettingsCategory.AboutDiagnostics to
                listOf("Thanks", "Licenses", "Changelog", "Debug logging", "Open Stats for Nerds", "Clear cache", "Reset database"),
        )
        assertEquals(NaviampSettingsCategory.entries.toSet(), rows.keys)
        rows.forEach { (category, titles) ->
            open(category)
            titles.forEach { title -> inPage(title).assertExists("$title is missing from $category") }
            (rows - category).values.flatten().filterNot { it in titles || it == "Font" }.forEach { title ->
                inPage(title).assertDoesNotExist()
            }
        }

        assertEquals(0, writes)
    }

    @Test fun theRadioDjEditorKeepsItsOwnTitleAndBack() = runComposeUiTest {
        width = 850
        setContent { Settings() }
        open(NaviampSettingsCategory.LibraryRadio)
        inPage("Radio DJs").performScrollTo().performClick()
        waitForIdle()
        onAllNodes(hasText("New DJ") and hasClickAction()).onFirst().performClick()
        waitForIdle()
        onNode(hasPageTextInput()).performTextInput("Evening")
        onNode(isHeading() and hasText("Radio DJs")).assertDoesNotExist()
        resize(600)
        onNode(hasPageTextInput()).assertTextContains("Evening")
        pressBack()
        pageTitle("Radio DJs").assertExists()
        onNode(hasPageTextInput()).assertDoesNotExist()
        pressBack()
        pageTitle("Library & radio").assertExists()
        inPage("Radio DJs").assertExists()
        assertEquals(0, writes)
    }

    @Test fun rowsInsideTheShellUseTheColorsItIsGiven() = runComposeUiTest {
        val colors = NaviampColors(background = Color.White, primaryText = Color.Red, secondaryText = Color.Green, border = Color.Blue)
        var used: NaviampColors? = null
        setContent {
            Sized {
                NaviampSettingsShell(
                    colors = colors,
                    context = context(),
                    navigation = NaviampSettingsNavigationState().apply { openCategory(NaviampSettingsCategory.Playback) },
                    categorySubtitle = { null },
                    page = {
                        used = LocalNaviampSettingsColors.current
                        NaviampSettingActionRow(NaviampSettingId("test.row"), "Row", null) {}
                    },
                    nested = {},
                    searchResults = {},
                )
            }
        }
        waitForIdle()
        assertEquals(colors, used)
        val pixels = onNodeWithTag("test.row").captureToImage().toPixelMap()
        val red = (0 until pixels.width).any { x ->
            (0 until pixels.height).any { y -> pixels[x, y].let { it.red > 0.8f && it.green < 0.3f && it.blue < 0.3f } }
        }
        assertTrue(red, "the row title is not drawn in the given text color")
    }

    @Test fun aSearchFieldGoesUnderTheListTitleOrAboveThePageInOnePane() = runComposeUiTest {
        val navigation = NaviampSettingsNavigationState()
        setContent {
            Sized {
                NaviampSettingsShell(NaviampColors.Dark, context(), navigation, { null }, { Text("page") }, {}, { Text("results") },
                    searchField = { Text("field") })
            }
        }
        onNodeWithText("field").assertIsDisplayed()
        navigation.openCategory(NaviampSettingsCategory.Playback)
        waitForIdle()
        onNodeWithText("field").assertIsDisplayed()
        resize(1160)
        onNode(hasText("field") and hasAnyAncestor(hasTestTag(NaviampSettingsSidebarTag))).assertIsDisplayed()
        onAllNodesWithText("field").assertCountEquals(1)
        navigation.updateQuery("gain")
        waitForIdle()
        onNodeWithText("results").assertIsDisplayed()
    }

    private fun context() = NaviampSettingsContext(
        capabilities = NaviampShellCapabilitiesUi(), television = false, connectAvailable = true, screenAwakeAvailable = true,
        interfaceSettings = InterfaceSettings(), playback = PlaybackSettings(), cache = CacheSettings(),
    )

    private fun ComposeUiTest.open(category: NaviampSettingsCategory) {
        onNodeWithTag(category.id).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.resize(to: Int) {
        width = to
        waitForIdle()
    }

    private fun ComposeUiTest.pressBack() {
        runOnIdle { assertNotNull(back.currentHandler).invoke() }
        waitForIdle()
    }

    private fun ComposeUiTest.pageTitle(title: String) =
        onNode(isHeading() and hasText(title) and hasAnyAncestor(hasTestTag(NaviampSettingsDetailTag)))

    private fun ComposeUiTest.inPage(text: String) =
        onNode(hasText(text) and !isHeading() and hasAnyAncestor(hasTestTag(NaviampSettingsDetailTag)))

    /** Half density, so that a 1160 dp wide Settings fits in the test window. */
    @Composable
    private fun Sized(content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalDensity provides Density(0.5f, 1f),
            LocalNaviampSystemBackDispatcher provides back,
        ) {
            Box(Modifier.requiredSize(width.dp, height.dp)) { content() }
        }
    }

    @Composable
    private fun Settings() = Sized {
        // As in the app: Settings leaves the composition while another route is open, and is restored after.
        val routes = rememberSaveableStateHolder()
        if (settingsShown) routes.SaveableStateProvider("settings") {
            CompositionLocalProvider(LocalNaviampScreenAwakeUi provides NaviampScreenAwakeUi(available = true)) {
                NaviampSharedSettingsContent(
                    colors = NaviampColors.Dark,
                    playbackSettings = PlaybackSettings(),
                    isConnectionFormOpen = formOpen,
                    connectionForm = ConnectionFormState(),
                    onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                    onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {},
                    onCancelConnectionForm = { formOpen = false },
                    onSyncSettingsNow = {},
                    onInterfaceSettingsChanged = { writes++ },
                    onPlaybackSettingsChanged = { writes++ },
                    onPlaybackSettingsChangedAndRedownload = { writes++ },
                    onCacheSettingsChanged = { writes++ },
                    onDownloadLocationChanged = { writes++ },
                    onAudioCacheLocationChanged = { writes++ },
                    onOpenStatsForNerds = {},
                    supportsReplayGain = true, supportsCrossfade = true, supportsEqualizer = true,
                    supportsResumeOnOutputReconnect = true, showTooltipPreference = true,
                    desktopShortcutPlatform = DesktopShortcutPlatform.entries.first(),
                    connect = connect,
                    connectActions = NoConnectActions,
                    categoryRequest = request,
                    onCategoryRequestShown = { requestsShown++; request = null },
                )
            }
        }
    }

    private companion object {
        val NoConnectActions = NaviampConnectSettingsActions(
            onStartPairingMode = {}, onStopPairingMode = {}, onTargetSelected = {}, onTrustedDeviceSelected = {},
            onPlaybackDeviceSelected = {}, onLocalDeviceNameChanged = {}, onTrustedDeviceAliasChanged = { _, _ -> },
            onForgetTrustedDevice = {}, onPairingCodeChanged = {}, onSubmitPairingCode = {}, onRemotePrevious = {},
            onRemotePlayPause = {}, onRemoteNext = {}, onStopControlling = {}, onRemoteHandoffQueue = {},
            onReceiveRemoteQueue = {}, onProvisionTarget = {}, onDismissSourceMismatchRecovery = {},
            remoteNowPlayingActions = NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
        )
    }
}
