package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.settings.DesktopShortcutPlatform
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.settings3_search_settings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.compose.resources.getString

/** A text field of a Settings page, not the search field that is always above it. */
internal fun hasPageTextInput(): SemanticsMatcher = hasSetTextAction() and !hasTestTag(NaviampSettingsSearchFieldTag)

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsSearchUiTest {
    private val back = NaviampSystemBackDispatcher()
    private var width by mutableStateOf(390)
    private var height by mutableStateOf(800)
    private var fontScale by mutableStateOf(1f)
    private var playback by mutableStateOf(
        PlaybackSettings(
            gaplessEnabled = false,
            crossfadeDurationSeconds = 5,
            sampleRateMatching = SampleRateMatching.Smart,
        ),
    )
    private var settingsShown by mutableStateOf(true)
    private var cache by mutableStateOf(CacheSettings())
    private var interfaceSettings by mutableStateOf(InterfaceSettings())
    private var resolver by mutableStateOf<NaviampSettingsSearchResolver?>(null)
    private var writes = 0

    private val crossfadeResults = listOf(
        NaviampSettingIds.PlaybackCrossfadeLength,
        NaviampSettingIds.PlaybackTransition,
        NaviampSettingIds.PlaybackAlbumDefaults,
        NaviampSettingIds.AudioQualitySampleRateMatching,
    )

    @Test fun typingListsTheMatchesWithTheirCountPathAndValue() = runComposeUiTest {
        setContent { Settings() }
        search("crossfade")
        onNodeWithTag(NaviampSettingsSearchCountTag).assertTextEquals("4 matching settings")
        listOf(
            Triple(NaviampSettingIds.PlaybackCrossfadeLength, "Playback › Between songs", "Crossfade length" to "5 s"),
            Triple(NaviampSettingIds.PlaybackTransition, "Playback › Between songs", "Transition" to "Crossfade"),
            Triple(NaviampSettingIds.PlaybackAlbumDefaults, "Playback › Playback defaults", "Album playback" to "Use global setting"),
            Triple(
                NaviampSettingIds.AudioQualitySampleRateMatching, "Audio quality › Advanced audio",
                "Sample Rate Matching" to "Smart",
            ),
        ).forEach { (id, path, wording) ->
            result(id).assertTextEquals(path, wording.first, wording.second)
        }
        assertEquals(0, writes)
    }

    @Test fun theFieldKeepsItsFocusAndTextWhileTheFirstLettersOpenTheResults() = runComposeUiTest {
        setContent { Settings() }
        onNodeWithContentDescription("Search settings").assertExists()
        field().performClick()
        field().performTextInput("c")
        field().assertIsFocused()
        field().performTextInput("ro")
        field().assertIsFocused().assertTextContains("cro")

        // The same from a category page, where the results take over the pane.
        field().performTextClearance()
        onNodeWithTag(NaviampSettingsCategory.Playback.id).performClick()
        field().performClick()
        field().performTextInput("g")
        field().assertIsFocused()
        field().performTextInput("ain")
        field().assertIsFocused().assertTextContains("gain")
    }

    @Test fun backFromAResultRestoresTheQueryScrollAndFocus() = runComposeUiTest {
        height = 300
        setContent { Settings() }
        search("show")
        val chosen = scrollToTheMiddle()
        val offset = scrollOffset()
        result(chosen).performClick()
        waitForIdle()
        onNodeWithTag(chosen.value).assertExists()

        pressBack()
        waitForResults()
        field().assertTextContains("show")
        assertEquals(offset, scrollOffset(), 1f)
        result(chosen).assertIsFocused().assertIsDisplayed()
        assertEquals(0, writes)
    }

    @Test fun theScrolledResultsSurviveLeavingSettingsAndAChangeOfLanguage() = runComposeUiTest {
        height = 300
        resolver = NaviampSettingsSearchResolver("first") { getString(it) }
        setContent { Settings() }
        search("show")
        scrollToTheMiddle()
        val offset = scrollOffset()

        // The index is rebuilt each time, so the list is empty for a moment.
        val returned = CompletableDeferred<Unit>()
        resolver = NaviampSettingsSearchResolver("first") { returned.await(); getString(it) }
        settingsShown = false
        waitForIdle()
        settingsShown = true
        waitForIdle()
        returned.complete(Unit)
        waitForResults()
        assertEquals(offset, scrollOffset(), 1f)

        val translated = CompletableDeferred<Unit>()
        resolver = NaviampSettingsSearchResolver("second") { translated.await(); getString(it) }
        waitForIdle()
        translated.complete(Unit)
        waitForResults()
        assertEquals(offset, scrollOffset(), 1f)

        // A new query starts at the top again.
        search("scroll")
        assertEquals(0f, scrollOffset())
    }

    @Test fun aRestoredResultTakesTheFocusOnlyOnce() = runComposeUiTest {
        resolver = NaviampSettingsSearchResolver("first") { getString(it) }
        setContent { Settings() }
        search("crossfade")
        result(NaviampSettingIds.PlaybackTransition).performClick()
        waitForIdle()
        pressBack()
        waitForResults()
        result(NaviampSettingIds.PlaybackTransition).assertIsFocused()

        field().performClick()
        resolver = NaviampSettingsSearchResolver("second") { getString(it) }
        waitForResults()
        field().assertIsFocused()
    }

    @Test fun crossingTheSidebarWidthWhileTypingKeepsTheQueryFocusAndResults() = runComposeUiTest {
        setContent { Settings() }
        field().performClick()
        search("crossfade")
        listOf(1160 to " ", 390 to "l").forEach { (next, typed) ->
            width = next
            waitForIdle()
            field().assertIsFocused()
            crossfadeResults.forEach { result(it).assertExists() }
            // The cursor stayed at the end.
            field().performTextInput(typed)
        }
        field().assertTextContains("crossfade l")
        onNodeWithTag(NaviampSettingsSidebarTag).assertDoesNotExist()
        assertEquals(0, writes)
    }

    @Test fun aResultDisabledByItsParentExplainsWhyAndOpensTheParent() = runComposeUiTest {
        cache = CacheSettings(audioCachingEnabled = false)
        setContent { Settings() }
        search("prefetch")
        val result = result(NaviampSettingIds.CachePrefetchUnmetered)
        result.assertTextContains("Turn on “Enable audio prefetch” to use this setting.")
        result.performClick()
        waitForIdle()
        pageTitle("Downloads & cache").assertExists()
        onNodeWithTag(NaviampSettingIds.CacheEnabled.value).assertIsDisplayed()
        assertEquals(0, writes)
    }

    @Test fun aPrivateSettingShowsNoValue() = runComposeUiTest {
        interfaceSettings = InterfaceSettings(
            artistPage = ArtistPageDisplaySettings(style = ArtistPageStyle.Immersive, fanartTvPersonalKey = "secret-key"),
        )
        setContent { Settings() }
        search("fanart")
        // Its path and title, and nothing that was typed into it.
        val texts = result(NaviampSettingIds.LibraryFanartTvKey).fetchSemanticsNode()
            .config[SemanticsProperties.Text].map { it.text }
        assertEquals(2, texts.size, "$texts")
        onNode(hasText("secret-key", substring = true)).assertDoesNotExist()
    }

    @Test fun theShortcutLeavesTheDeviceNameFieldAlone() = runComposeUiTest {
        setContent { Window() }
        onNodeWithTag(NaviampSettingsCategory.ConnectedDevices.id).performScrollTo().performClick()
        waitForIdle()
        val name = onNode(hasPageTextInput())
        name.performClick()
        name.assertIsFocused()
        name.performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.K); keyUp(Key.CtrlLeft) }
        name.assertIsFocused()
        field().assertIsNotFocused()
    }

    @Test fun aResultOpensItsRowHighlightedAndScrolledIntoView() = runComposeUiTest {
        height = 320
        setContent { Settings() }
        search("crossfade")
        mainClock.autoAdvance = false
        result(NaviampSettingIds.PlaybackCrossfadeLength).performScrollTo().performClick()
        repeat(20) { mainClock.advanceTimeByFrame(); waitForIdle() }
        val row = onNodeWithTag(NaviampSettingIds.PlaybackCrossfadeLength.value)
        pageTitle("Playback").assertExists()
        row.assertIsDisplayed()
        fun corner(): Color = row.captureToImage().toPixelMap()[1, 1]
        val during = corner()
        mainClock.advanceTimeBy(3_000)
        waitForIdle()
        assertNotEquals(during, corner())
        assertEquals(0, writes)
    }

    @Test fun besideTheSidebarAResultPageOffersBackToTheResults() = runComposeUiTest {
        width = 1160
        setContent { Settings() }
        search("crossfade")
        onNode(hasTestTag(NaviampSettingsSearchFieldTag) and hasAnyAncestor(hasTestTag(NaviampSettingsSidebarTag))).assertExists()
        result(NaviampSettingIds.PlaybackCrossfadeLength).performClick()
        waitForIdle()
        onNodeWithTag(NaviampSettingIds.PlaybackCrossfadeLength.value).assertIsDisplayed()
        onNodeWithContentDescription("Back").performClick()
        waitForResults()
        result(NaviampSettingIds.PlaybackCrossfadeLength).assertIsFocused()
        field().assertTextContains("crossfade")
    }

    @Test fun aResultInACollapsedSectionExpandsIt() = runComposeUiTest {
        setContent { Settings() }
        search("sample rate")
        result(NaviampSettingIds.AudioQualitySampleRateMatching).performClick()
        waitForIdle()
        pageTitle("Audio quality").assertExists()
        onNodeWithTag(NaviampSettingIds.AudioQualitySampleRateMatching.value).assertIsDisplayed()
        assertEquals(0, writes)
    }

    @Test fun aResultHiddenByItsParentExplainsWhyAndOpensTheParent() = runComposeUiTest {
        playback = playback.copy(crossfadeDurationSeconds = 0, gaplessEnabled = true)
        setContent { Settings() }
        search("crossfade length")
        result(NaviampSettingIds.PlaybackCrossfadeLength)
            .assertTextContains("Set “Transition” to “Crossfade” to use this setting.")
            // A length that is not in use is not shown as the current one.
            .assert(!hasText("0 s"))
        result(NaviampSettingIds.PlaybackCrossfadeLength).performClick()
        waitForIdle()
        pageTitle("Playback").assertExists()
        onNodeWithTag(NaviampSettingIds.PlaybackTransition.value).assertIsDisplayed()
        onNodeWithTag(NaviampSettingIds.PlaybackCrossfadeLength.value).assertDoesNotExist()
        assertEquals(0, writes)

        // Back still points at the result that was chosen, not at the row it led to.
        pressBack()
        waitForResults()
        result(NaviampSettingIds.PlaybackCrossfadeLength).assertIsFocused()
    }

    @Test fun aResultOnAPageOfItsOwnOpensThatPage() = runComposeUiTest {
        setContent { Settings() }
        search("swipe")
        result(NaviampSettingIds.NowPlayingSwipeQueueLeft).performScrollTo().performClick()
        waitForIdle()
        pageTitle("Swipe Actions").assertExists()
        onNodeWithTag(NaviampSettingIds.NowPlayingSwipeQueueLeft.value).assertIsDisplayed()

        pressBack()
        waitForResults()
        field().assertTextContains("swipe")
        result(NaviampSettingIds.NowPlayingSwipeQueueLeft).assertIsFocused().assertIsDisplayed()
        assertEquals(0, writes)
    }

    @Test fun clearingReturnsToThePageTheSearchStartedOnAndNoMatchSaysSo() = runComposeUiTest {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.LibraryRadio.id).performScrollTo().performClick()
        search("zzzzz")
        onNodeWithTag(NaviampSettingsSearchCountTag).assertTextEquals("No matching settings")
        onNodeWithContentDescription("Clear search").assertHasClickAction().performClick()
        waitForIdle()
        pageTitle("Library & radio").assertExists()
        onNodeWithTag(NaviampSettingsSearchCountTag).assertDoesNotExist()
        assertEquals("", queryText())

        listOf("   ", "?!.", "g".repeat(400)).forEach { query ->
            field().performTextReplacement(query)
            waitForIdle()
            crossfadeResults.forEach { result(it).assertDoesNotExist() }
        }
        assertEquals(0, writes)
    }

    @Test fun oneMatchIsCountedInTheSingular() = runComposeUiTest {
        setContent { Settings() }
        search("normalize")
        onNodeWithTag(NaviampSettingsSearchCountTag).assertTextEquals("1 matching setting")
    }

    @Test fun nothingIsListedUntilTheIndexIsReady() = runComposeUiTest {
        val ready = CompletableDeferred<Unit>()
        resolver = NaviampSettingsSearchResolver("slow") { ready.await(); getString(it) }
        setContent { Settings() }
        field().performTextInput("crossfade")
        waitForIdle()
        onNodeWithTag(NaviampSettingsSearchCountTag).assertDoesNotExist()
        crossfadeResults.forEach { result(it).assertDoesNotExist() }
        ready.complete(Unit)
        waitForResults()
        crossfadeResults.forEach { result(it).assertExists() }
    }

    @Test fun changingLanguageKeepsTheSameResultsUnderTheirNewTitles() = runComposeUiTest {
        resolver = NaviampSettingsSearchResolver("first") { getString(it) }
        setContent { Settings() }
        search("crossfade")
        result(NaviampSettingIds.PlaybackCrossfadeLength).assertTextContains("Crossfade length")

        val ready = CompletableDeferred<Unit>()
        resolver = NaviampSettingsSearchResolver("second") {
            ready.await()
            // The field's own label stays findable; every other word changes.
            if (it == Res.string.settings3_search_settings) getString(it) else "» " + getString(it)
        }
        waitForIdle()
        // Nothing in the earlier language stays on screen while the new index is built.
        crossfadeResults.forEach { result(it).assertDoesNotExist() }
        ready.complete(Unit)
        waitForResults()
        crossfadeResults.forEach { result(it).assertExists() }
        result(NaviampSettingIds.PlaybackCrossfadeLength).assertTextContains("» Crossfade length")
        field().assertTextContains("crossfade")
    }

    @Test fun arrowsEnterAndEscapeDriveTheResultsFromTheKeyboard() = runComposeUiTest {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.AudioQuality.id).performClick()
        search("crossfade")
        field().performClick()
        field().performKeyInput { pressKey(Key.DirectionDown) }
        result(crossfadeResults[0]).assertIsFocused()
        result(crossfadeResults[0]).performKeyInput { pressKey(Key.DirectionDown) }
        result(crossfadeResults[1]).assertIsFocused()
        result(crossfadeResults[1]).performKeyInput { pressKey(Key.DirectionUp) }
        result(crossfadeResults[0]).assertIsFocused()
        result(crossfadeResults[0]).performKeyInput { pressKey(Key.DirectionUp) }
        field().assertIsFocused()
        field().performKeyInput { pressKey(Key.DirectionDown) }
        result(crossfadeResults[0]).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        pageTitle("Playback").assertExists()

        pressBack()
        waitForResults()
        result(crossfadeResults[0]).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        pageTitle("Audio quality").assertExists()
        assertEquals("", queryText())
        field().assertIsFocused()

        // With nothing typed, Escape does what Back does.
        field().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag(NaviampSettingsRootTag).assertExists()
        assertEquals(0, writes)
    }

    @Test fun controlKAndCommandKFocusTheFieldWhileSettingsIsShowing() = runComposeUiTest {
        var unused = 0
        setContent { Window(onUnusedK = { unused++ }) }
        listOf(Key.CtrlLeft, Key.MetaLeft).forEach { modifier ->
            field().assertIsNotFocused()
            shortcut(modifier)
            field().assertIsFocused()
            // Leaving Settings and coming back drops the focus again.
            settingsShown = false
            waitForIdle()
            settingsShown = true
            waitForIdle()
            onNodeWithTag("application-window").performSemanticsAction(SemanticsActions.RequestFocus)
        }
        runOnIdle { assertEquals(0, unused) }

        settingsShown = false
        waitForIdle()
        onNodeWithTag("application-window").performSemanticsAction(SemanticsActions.RequestFocus)
        shortcut(Key.CtrlLeft)
        shortcut(Key.MetaLeft)
        runOnIdle { assertEquals(2, unused) }
        assertEquals(0, writes)
    }

    @Test fun openingAResultLeavesTheFieldAndTheShortcutReturnsToIt() = runComposeUiTest {
        setContent { Window() }
        field().performClick()
        search("crossfade")
        result(NaviampSettingIds.PlaybackCrossfadeLength).performClick()
        waitForIdle()
        field().assertIsNotFocused()
        onNodeWithTag("application-window").performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.K); keyUp(Key.CtrlLeft) }
        field().assertIsFocused()
    }

    @Test fun theShortcutLeavesAnotherTextFieldAlone() = runComposeUiTest {
        setContent { Window(otherField = true) }
        onNodeWithTag("other-field").performClick()
        onNodeWithTag("other-field").assertIsFocused()
        onNodeWithTag("other-field").performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.K); keyUp(Key.CtrlLeft) }
        onNodeWithTag("other-field").assertIsFocused()
        field().assertIsNotFocused()
    }

    @Test fun theShortcutHintShowsWhereItFitsAndNeverOverThePlaceholder() = runComposeUiTest {
        width = 1160
        setContent { Window() }
        onNodeWithTag(NaviampSettingsSearchHintTag, useUnmergedTree = true).assertIsDisplayed()
        val hint = onNodeWithTag(NaviampSettingsSearchHintTag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val placeholder = onNodeWithTag(NaviampSettingsSearchPlaceholderTag, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue(placeholder.right <= hint.left, "$placeholder runs into $hint")

        // Larger text in the narrower sidebar leaves no room for both.
        width = 850
        fontScale = 1.3f
        waitForIdle()
        onNodeWithTag(NaviampSettingsSidebarTag).assertExists()
        onNodeWithTag(NaviampSettingsSearchHintTag, useUnmergedTree = true).assertIsNotDisplayed()
        onNodeWithTag(NaviampSettingsSearchPlaceholderTag, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun aHostWithoutAKeyboardShortcutShowsNoHint() = runComposeUiTest {
        width = 1160
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsSearchHintTag, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun televisionHasNoSearchField() = runComposeUiTest {
        val context = NaviampSettingsContext(
            capabilities = NaviampShellCapabilitiesUi(), television = true, connectAvailable = false,
            screenAwakeAvailable = false, interfaceSettings = InterfaceSettings(), playback = PlaybackSettings(),
            cache = CacheSettings(),
        )
        setContent {
            Sized {
                NaviampSettingsShell(
                    NaviampColors.Dark, context, NaviampSettingsNavigationState(), { null }, {}, {}, {},
                    searchField = { Box(Modifier.testTag(NaviampSettingsSearchFieldTag).width(10.dp)) },
                )
            }
        }
        onNodeWithTag(NaviampSettingsRootTag).assertExists()
        field().assertDoesNotExist()
    }

    private fun ComposeUiTest.field() = onNodeWithTag(NaviampSettingsSearchFieldTag)

    private fun ComposeUiTest.result(id: NaviampSettingId) = onNodeWithTag(naviampSettingsSearchResultTag(id))

    private fun ComposeUiTest.queryText(): String =
        field().fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun ComposeUiTest.search(query: String) {
        field().performTextReplacement(query)
        waitForResults()
    }

    /** The index is built off the main thread. */
    private fun ComposeUiTest.waitForResults() {
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag(NaviampSettingsSearchCountTag).fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
    }

    private fun ComposeUiTest.page() = onNode(hasScrollAction() and hasAnyAncestor(hasTestTag(NaviampSettingsDetailTag)))

    private fun ComposeUiTest.scrollOffset(): Float =
        page().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** Scrolls to an offset no row lines up with, and returns a result that is wholly in view there. */
    private fun ComposeUiTest.scrollToTheMiddle(): NaviampSettingId {
        page().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 67f) }
        waitForIdle()
        assertTrue(scrollOffset() > 0f)
        val view = page().fetchSemanticsNode().boundsInRoot
        return NaviampSettingsCatalog.definitions.map { it.id }.first { id ->
            val node = onAllNodesWithTag(naviampSettingsSearchResultTag(id)).fetchSemanticsNodes().singleOrNull()
            node != null && node.positionInRoot.y > view.top + 4 && node.positionInRoot.y + node.size.height < view.bottom - 4
        }
    }

    private fun ComposeUiTest.shortcut(modifier: Key) {
        onNodeWithTag("application-window").performKeyInput { keyDown(modifier); pressKey(Key.K); keyUp(modifier) }
        waitForIdle()
    }

    private fun ComposeUiTest.pressBack() {
        runOnIdle { assertNotNull(back.currentHandler).invoke() }
        waitForIdle()
    }

    private fun ComposeUiTest.pageTitle(title: String) =
        onNode(isHeading() and hasText(title) and hasAnyAncestor(hasTestTag(NaviampSettingsDetailTag)))

    /** Half density, so that a 1160 dp wide Settings fits in the test window. */
    @Composable
    private fun Sized(content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalDensity provides Density(0.5f, fontScale),
            LocalNaviampSystemBackDispatcher provides back,
        ) {
            Box(Modifier.requiredSize(width.dp, height.dp)) { content() }
        }
    }

    /** Settings below the desktop window's key handling, which reports any K it leaves unused. */
    @Composable
    private fun Window(otherField: Boolean = false, onUnusedK: () -> Unit = {}) {
        val controller = androidx.compose.runtime.remember {
            NaviampWindowController({ true }, NaviampWindowSnapshot())
        }
        Box(
            Modifier.onKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key == Key.K) onUnusedK()
                false
            },
        ) {
            NaviampWindowEnvironment(controller, DesktopShortcutPlatform.Linux) {
                Column {
                    if (otherField) {
                        BasicTextField("", {}, Modifier.testTag("other-field").width(100.dp).naviampTextInputFocus())
                    }
                    Settings(DesktopShortcutPlatform.Linux)
                }
            }
        }
    }

    @Composable
    private fun Settings(shortcutPlatform: DesktopShortcutPlatform? = null) = Sized {
        val routes = rememberSaveableStateHolder()
        if (settingsShown) routes.SaveableStateProvider("settings") {
            CompositionLocalProvider(LocalNaviampSettingsSearchResolver provides resolver) {
                NaviampSharedSettingsContent(
                    colors = NaviampColors.Dark,
                    playbackSettings = playback,
                    cacheSettings = cache,
                    interfaceSettings = interfaceSettings,
                    connect = NaviampConnectSettingsUi(available = true, localDeviceName = "Desk"),
                    connectActions = TestConnectActions,
                    connectionForm = ConnectionFormState(),
                    onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                    onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                    onInterfaceSettingsChanged = { writes++ },
                    onPlaybackSettingsChanged = { writes++ },
                    onPlaybackSettingsChangedAndRedownload = { writes++ },
                    onCacheSettingsChanged = { writes++ },
                    onDownloadLocationChanged = { writes++ },
                    onAudioCacheLocationChanged = { writes++ },
                    supportsReplayGain = true, supportsCrossfade = true, supportsEqualizer = true,
                    desktopShortcutPlatform = shortcutPlatform,
                )
            }
        }
    }
}

internal val TestConnectActions = NaviampConnectSettingsActions(
    onStartPairingMode = {}, onStopPairingMode = {}, onTargetSelected = {}, onTrustedDeviceSelected = {},
    onPlaybackDeviceSelected = {}, onLocalDeviceNameChanged = {}, onTrustedDeviceAliasChanged = { _, _ -> },
    onForgetTrustedDevice = {}, onPairingCodeChanged = {}, onSubmitPairingCode = {}, onRemotePrevious = {},
    onRemotePlayPause = {}, onRemoteNext = {}, onStopControlling = {}, onRemoteHandoffQueue = {},
    onReceiveRemoteQueue = {}, onProvisionTarget = {}, onDismissSourceMismatchRecovery = {},
    remoteNowPlayingActions = NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
)
