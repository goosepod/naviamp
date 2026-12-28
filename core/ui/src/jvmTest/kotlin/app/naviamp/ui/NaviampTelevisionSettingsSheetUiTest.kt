package app.naviamp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceFontFamily
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.domain.settings.withBundledFontFamily
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The TV sheet, driven with the remote: rows are found by setting ID and focus must never be lost. */
@OptIn(ExperimentalTestApi::class)
class NaviampTelevisionSettingsSheetUiTest {
    private var state by mutableStateOf(NaviampAppShellUiState())
    private var open by mutableStateOf(true)
    private val writes = mutableListOf<Any>()

    private val actions = stubAppShellActions().let { stub ->
        stub.copy(
            valueActions = stub.valueActions.copy(
                onPlaybackSettingsChanged = { updated ->
                    writes += updated
                    state = state.copy(playback = state.playback.copy(settings = updated))
                },
                onInterfaceSettingsChanged = { updated ->
                    writes += updated
                    state = state.copy(general = state.general.copy(interfaceSettings = updated))
                },
                onCacheSettingsChanged = { writes += it },
            ),
            connectActions = stubOf(NaviampConnectSettingsActions::class.java),
        )
    }

    @Test fun okOpensACategoryAndPlaybackStartsOnItsFirstRow() = sheet {
        assertFocused(Sources)
        focusOn(Playback)
        ok()
        assertFocused(NaviampSettingIds.RadioMethod.value)
        assertEquals(emptyList(), writes)
    }

    @Test fun aChoiceListOpensOnTheSavedValueAndConfirmingReturnsToTheRowThatOpenedIt() = sheet(
        playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5),
    ) {
        openCategory(Playback)
        val crossfade = NaviampSettingIds.PlaybackCrossfadeLength.value
        focusOn(crossfade)
        ok()
        onNode(isFocused()).assert(hasText("5 seconds")).assert(hasText("✓"))
        focusText("8 seconds")
        ok()
        assertFocused(crossfade)
        row(crossfade).assert(hasText("8 seconds"))
        assertEquals(8, state.playback.settings.crossfadeDurationSeconds)
        assertEquals(1, writes.size)
    }

    @Test fun confirmingTheSavedValueAndBackFromAChoiceListWriteNothing() = sheet(
        playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5),
    ) {
        openCategory(Playback)
        val crossfade = NaviampSettingIds.PlaybackCrossfadeLength.value
        focusOn(crossfade)
        ok()
        focusText("8 seconds")
        back()
        assertFocused(crossfade)
        row(crossfade).assert(hasText("5 seconds"))
        ok()
        ok()
        assertFocused(crossfade)
        assertEquals(emptyList(), writes)
    }

    @Test fun backStepsOutOneLevelAtATimeAndThenDismisses() = sheet {
        openCategory(Display)
        focusOn(NaviampSettingIds.LibraryAlbumSortOrder.value)
        ok()
        back()
        assertFocused(NaviampSettingIds.LibraryAlbumSortOrder.value)
        back()
        assertFocused(Display)
        assertTrue(open)
        back()
        assertTrue(!open)
    }

    @Test fun reopeningTheSheetStartsAtTheRoot() = sheet {
        openCategory(Lyrics)
        open = false
        waitForIdle()
        open = true
        waitForIdle()
        assertFocused(Sources)
    }

    @Test fun strictMatchingOverCrossfadeAsksOnAChoicePageAndBackWritesNothing() = sheet(
        playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5),
    ) {
        openCategory(Playback)
        val matching = NaviampSettingIds.AudioQualitySampleRateMatching.value
        focusOn(matching)
        ok()
        focusText("Strict")
        ok()
        onNodeWithText("Disable Crossfade?").assertExists()
        onNode(isFocused()).assert(hasText("Disable Crossfade"))
        onAllNodes(isDialog()).assertCountEquals(0)
        back()
        onNode(isFocused()).assert(hasText("Strict"))
        back()
        assertFocused(matching)
        assertEquals(emptyList(), writes)
    }

    @Test fun resolvingTheConflictAppliesItToTheSettingsOfThatMoment() = sheet(
        playback = PlaybackSettings(gaplessEnabled = false, sampleRateMatching = SampleRateMatching.Strict),
    ) {
        openCategory(Playback)
        val crossfade = NaviampSettingIds.PlaybackCrossfadeLength.value
        focusOn(crossfade)
        ok()
        focusText("8 seconds")
        ok()
        onNodeWithText("Change Sample Rate Matching?").assertExists()
        assertEquals(emptyList(), writes)
        state = state.copy(playback = state.playback.copy(settings = state.playback.settings.copy(volumePercent = 37)))
        waitForIdle()
        focusText("Use Smart")
        ok()
        assertFocused(crossfade)
        val saved = state.playback.settings
        assertEquals(8, saved.crossfadeDurationSeconds)
        assertEquals(SampleRateMatching.Smart, saved.sampleRateMatching)
        assertEquals(37, saved.volumePercent)
        assertEquals(1, writes.size)
    }

    @Test fun aToggleRowFlipsOnOkAndStaysOnThePage() = sheet {
        openCategory(Playback)
        val removePlayed = NaviampSettingIds.PlaybackRemovePlayedTracks.value
        focusOn(removePlayed)
        val before = state.playback.settings.removePlayedTracksFromQueue
        ok()
        assertEquals(!before, state.playback.settings.removePlayedTracksFromQueue)
        assertFocused(removePlayed)
    }

    @Test fun aHomeMoveCommitsOnSelectAndCancelsOnBack() = sheet {
        openCategory(Home)
        val sections = state.general.interfaceSettings.televisionHomeSectionOptions()
        val move = "Move " + sectionTitle(0)
        focusDescription(move)
        ok()
        onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
        back()
        assertEquals(emptyList(), writes)
        assertFocused(NaviampSettingIds.LibraryHomeSections.value)
        onNodeWithText("Home").assertExists()
        focusDescription(move)
        ok()
        onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
        ok()
        assertEquals(sections[0].id, state.general.interfaceSettings.televisionHomeSectionOptions()[1].id)
        assertEquals(1, writes.size)
        assertFocused(NaviampSettingIds.LibraryHomeSections.value)
    }

    @Test fun theLegendShowsOkAndBackOnEveryLevel() = sheet {
        fun legend() {
            onNodeWithText("OK").assertIsDisplayed()
            onNodeWithText("Select").assertIsDisplayed()
            onNodeWithText("Back").assertIsDisplayed()
        }
        legend()
        openCategory(Display)
        legend()
        focusOn(NaviampSettingIds.AppLanguage.value)
        ok()
        legend()
    }

    @Test fun losingTheDevicesCategoryWhileItIsOpenReturnsToTheNearestRootRow() = sheet(connect = connect()) {
        openCategory(Devices)
        assertFocused(NaviampSettingIds.DevicesDeviceName.value)
        state = state.copy(connect = NaviampConnectSettingsUi())
        waitForIdle()
        row(Devices).assertDoesNotExist()
        assertFocused("television.diagnostics")
    }

    @Test fun losingTheFocusedRowMovesFocusToTheRowThatTookItsPlace() = sheet {
        openCategory(Playback)
        focusOn(NaviampSettingIds.AudioQualityStereoDownmix.value)
        state = state.copy(playback = state.playback.copy(stereoDownmixAvailable = false))
        waitForIdle()
        assertFocused(NaviampSettingIds.PlaybackRemovePlayedTracks.value)
    }

    @Test fun losingTheCapabilityBehindAnOpenChoiceListReturnsToTheNearestRow() = sheet {
        openCategory(Playback)
        focusOn(NaviampSettingIds.PlaybackCrossfadeLength.value)
        ok()
        state = state.copy(playback = state.playback.copy(crossfadeAvailable = false))
        waitForIdle()
        assertFocused(NaviampSettingIds.PlaybackAlbumDefaults.value)
        assertEquals(emptyList(), writes)
    }

    @Test fun closingADialogReturnsFocusToTheRowThatOpenedIt() = sheet(connect = connect()) {
        openCategory(Playback)
        focusOn(NaviampSettingIds.PlaybackAlbumDefaults.value)
        ok()
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        assertFocused(NaviampSettingIds.PlaybackAlbumDefaults.value)
        back()
        openCategory(Devices)
        focusOn(NaviampSettingIds.DevicesDeviceName.value)
        ok()
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        assertFocused(NaviampSettingIds.DevicesDeviceName.value)
    }

    @Test fun televisionHasNoSearchField() = sheet(connect = connect()) {
        listOf(Sources, Home, Display, Playback, Lyrics, Devices, Diagnostics, About).forEach { category ->
            onAllNodes(hasSetTextAction()).assertCountEquals(0)
            onAllNodesWithText("Search", substring = true).assertCountEquals(0)
            openCategory(category)
            onAllNodes(hasSetTextAction()).assertCountEquals(0)
            back()
        }
    }

    @Test fun aRecoveryButtonThatGoesAwayLeavesFocusOnTheOtherOne() = sheet(
        connect = connect().copy(recovery = NaviampConnectRecoveryUi(
            NaviampConnectRecoveryProblem.LocalNetworkPermission, canOpenSettings = true)),
    ) {
        openCategory(Devices)
        focusOn("connect-recovery-settings")
        assertFocused("connect-recovery-settings")
        state = state.copy(connect = state.connect.copy(
            recovery = NaviampConnectRecoveryUi(NaviampConnectRecoveryProblem.DiscoveryUnavailable)))
        waitForIdle()
        onNodeWithTag("connect-recovery-settings").assertDoesNotExist()
        assertFocused("connect-recovery-retry")
    }

    @Test fun aRadioMethodThatStopsBeingSupportedLeavesFocusOnTheOtherOne() = sheet {
        state = state.copy(playback = state.playback.copy(sonicSimilarityAvailable = true))
        openCategory(Playback)
        focusText("Sonic Similarity", substring = true)
        onNode(isFocused()).assert(hasText("Sonic Similarity", substring = true))
        state = state.copy(playback = state.playback.copy(sonicSimilarityAvailable = false))
        waitForIdle()
        onNode(isFocused()).assert(hasText("Instant Mix", substring = true))
        assertFocused(NaviampSettingIds.RadioMethod.value)
        assertEquals(emptyList(), writes)
    }

    @Test fun noRowTakesFocusFromADialogWhenTheControlBehindItGoesAway() = sheet {
        state = state.copy(playback = state.playback.copy(similarityDiagnosticsAvailable = true))
        openCategory(Playback)
        focusText("Test similarity")
        ok()
        onNodeWithText("Close").assertExists()
        // The button that opened the dialog is disabled behind it.
        state = state.copy(playback = state.playback.copy(similarityDiagnosticsAvailable = false))
        waitForIdle()
        onAllNodes(isFocused() and inASheetItem, useUnmergedTree = true).assertCountEquals(0)
        onNodeWithText("Close").performClick()
        waitForIdle()
        onAllNodes(isFocused() and inASheetItem, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test fun cancellingALongHomeMoveBringsTheFocusedRowBackIntoView() = sheet(height = 360) {
        openCategory(Home)
        val move = "Move " + sectionTitle(0)
        focusDescription(move)
        ok()
        repeat(state.general.interfaceSettings.televisionHomeSectionOptions().size) {
            onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
            waitForIdle()
        }
        back()
        onNodeWithContentDescription(move).assertIsDisplayed()
        assertFocused(NaviampSettingIds.LibraryHomeSections.value)
    }

    @Test fun confirmingTheSavedCrossfadeUnderStrictMatchingAsksNothing() = sheet(
        playback = PlaybackSettings(
            gaplessEnabled = false, crossfadeDurationSeconds = 5, sampleRateMatching = SampleRateMatching.Strict,
        ),
    ) {
        openCategory(Playback)
        focusOn(NaviampSettingIds.PlaybackCrossfadeLength.value)
        ok()
        ok()
        // Back on the row itself: the conflict page's options carry the same setting ID.
        onNodeWithText("Change Sample Rate Matching?").assertDoesNotExist()
        onNodeWithText("Gapless playback").assertExists()
        assertFocused(NaviampSettingIds.PlaybackCrossfadeLength.value)
        row(NaviampSettingIds.PlaybackCrossfadeLength.value).assert(hasText("5 seconds"))
        assertEquals(emptyList(), writes)
    }

    @Test fun theFontPageOpensOnTheSavedTypeface() {
        InterfaceFontFamily.entries.forEach { family ->
            sheet {
                state = state.copy(general = state.general.copy(
                    interfaceSettings = state.general.interfaceSettings.withBundledFontFamily(family)))
                openCategory(Display)
                focusOn(NaviampSettingIds.AppearanceFont.value)
                ok()
                onNode(isFocused()).assert(hasText("✓")).assertIsDisplayed()
                assertEquals(emptyList(), writes)
            }
        }
    }

    /** The TV counterpart of the parity check for the other layouts. */
    @Test fun everyTelevisionSettingHasARowWithItsIdInTheInventoryOrder() {
        val seen = mutableSetOf<String>()
        parity(everything(), ::fullContext) { seen += it }
        val definitions = NaviampSettingsCatalog.definitions
        assertEquals(definitions.filter { it.televisionCategory != null }.map { it.id.value }.toSet(), seen)
        TelevisionOnly.forEach { id ->
            val definition = NaviampSettingsCatalog.definition(id)!!
            assertTrue(id.value in seen, id.value)
            assertTrue(!definition.available(fullContext().copy(television = false)), id.value)
        }
        assertEquals(TelevisionOnly, definitions.filter {
            it.available(fullContext()) && !it.available(fullContext().copy(television = false))
        }.map { it.id }.toSet())
    }

    @Test fun aTelevisionWithNoOptionalCapabilitiesShowsOnlyWhatItCanDo() {
        val seen = mutableSetOf<String>()
        parity(nothing(), ::minimalContext) { seen += it }
        listOf(
            NaviampSettingIds.PlaybackCrossfadeLength, NaviampSettingIds.PlaybackTransition,
            NaviampSettingIds.PlaybackLoudnessLeveling, NaviampSettingIds.AudioQualityStereoDownmix,
            NaviampSettingIds.ServersStatus,
            NaviampSettingIds.DiagnosticsServerVersion, NaviampSettingIds.DevicesDeviceName,
            NaviampSettingIds.AboutUpdateOffer, NaviampSettingIds.LibraryArtistLogos,
        ).forEach { assertTrue(it.value !in seen, it.value) }
    }

    private fun parity(
        start: NaviampAppShellUiState,
        context: () -> NaviampSettingsContext,
        record: (List<String>) -> Unit,
    ) = runDesktopComposeUiTest(1280, 4000) {
        state = start
        val offer = if (context().host.updateOffer) updateOffer() else null
        setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(0.5f, 1f),
                LocalNaviampScreenAwakeUi provides NaviampScreenAwakeUi(available = context().screenAwakeAvailable),
                LocalNaviampUpdateOffer provides mutableStateOf(offer),
            ) { Sheet() }
        }
        waitForIdle()
        assertOnlyNamedItemsLackASettingId()
        televisionSettingsCategories(controllersAvailable = start.connect.available).forEach { category ->
            openCategory("television." + category.name.lowercase())
            assertOnlyNamedItemsLackASettingId()
            val rows = anchors()
            assertEquals(expected(category, context()), rows, category.name)
            record(rows)
            if (category == TelevisionSettingsCategory.Display) {
                AppBackgroundStyle.entries.forEach { style ->
                    state = state.copy(general = state.general.copy(
                        interfaceSettings = state.general.interfaceSettings.copy(appBackgroundStyle = style)))
                    waitForIdle()
                    focusOn(NaviampSettingIds.AppearanceBackground.value)
                    ok()
                    assertOnlyNamedItemsLackASettingId()
                    val inside = anchors()
                    assertEquals(expectedBackground(context()), inside, "$style")
                    record(inside)
                    back()
                }
            }
            back()
        }
    }

    /**
     * Every item of a page either carries a catalog ID or is named here, so that a row which is not a setting
     * cannot be added without saying so.
     */
    private fun ComposeUiTest.assertOnlyNamedItemsLackASettingId() {
        val items = onAllNodes(SemanticsMatcher("is a sheet item") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(TelevisionSettingsItemTag) == true
        }, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(items.isNotEmpty())
        fun settingIds(node: SemanticsNode): List<String> =
            listOfNotNull(node.config.getOrNull(NaviampSettingAnchorKey)) + node.children.flatMap(::settingIds)
        items.forEach { item ->
            val key = item.config[SemanticsProperties.TestTag].removePrefix(TelevisionSettingsItemTag)
            val ids = settingIds(item)
            if (ids.isEmpty()) {
                assertTrue(ItemsWithoutASetting.any { it.matches(key) }, "Unnamed item without a setting ID: $key")
            } else {
                ids.forEach { assertTrue(NaviampSettingsCatalog.definition(NaviampSettingId(it)) != null, it) }
            }
        }
    }

    @Test fun backAtTheRootReturnsFocusToTheSettingsButton() = runDesktopComposeUiTest(1280, 720) {
        state = NaviampAppShellUiState(
            connectionSettings = state.connectionSettings.copy(
                connection = state.connectionSettings.connection.copy(connected = true)),
        )
        setContent {
            NaviampTelevisionAppShell(uiState = state, actions = actions, syncActions = stubOf(NaviampSettingsSyncActions::class.java))
        }
        waitForIdle()
        val settingsButton = hasContentDescription("Settings") or hasText("Settings")
        onAllNodes(settingsButton and hasClickAction()).onFirst()
            .performSemanticsAction(SemanticsActions.RequestFocus)
        ok()
        assertFocused(Sources)
        back()
        onNodeWithTag(Sources).assertDoesNotExist()
        onNode(isFocused()).assert(settingsButton)
    }

    private fun sheet(
        playback: PlaybackSettings = PlaybackSettings(),
        connect: NaviampConnectSettingsUi = NaviampConnectSettingsUi(),
        height: Int = 720,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(1280, height) {
        state = NaviampAppShellUiState(
            playback = NaviampPlaybackSettingsUi(
                settings = playback, replayGainAvailable = true, crossfadeAvailable = true,
            ),
            connect = connect,
        )
        setContent { Sheet() }
        waitForIdle()
        block()
    }

    @androidx.compose.runtime.Composable
    private fun Sheet() {
        if (open) TelevisionSettingsSheet(state, NaviampTelevisionColors, actions) { open = false }
    }

    private fun connect() = NaviampConnectSettingsUi(
        available = true, role = NaviampConnectUiRole.Target, localDeviceName = "Living Room TV",
    )

    private fun everything() = NaviampAppShellUiState(
        connectionSettings = NaviampAppShellUiState().connectionSettings.let { settings ->
            settings.copy(connection = settings.connection.copy(
                connected = true,
                serverVersion = "0.60.0",
                status = app.naviamp.domain.source.NaviampConnectionStatus.Connected("Home"),
                savedConnections = listOf(
                    NaviampSavedConnectionUi("home", "Home server", "https://home.example", "me", current = true),
                ),
            ))
        },
        general = NaviampGeneralSettingsUi(about = NaviampAboutUi(
            version = "v2.13.0", buildNumber = "7",
            changelog = listOf(NaviampChangelogSectionUi("Changes", listOf("One", "Two"))),
        ), interfaceSettings = InterfaceSettings(
            artistPage = ArtistPageDisplaySettings(style = ArtistPageStyle.Immersive),
        )),
        playback = NaviampPlaybackSettingsUi(
            replayGainAvailable = true, crossfadeAvailable = true, similarityDiagnosticsAvailable = true,
        ),
        cache = NaviampAppShellUiState().cache.copy(diagnostics = NaviampDiagnosticsUi(
            sections = listOf(NaviampDiagnosticsSectionUi("Cache", listOf("Tracks" to "3"))),
        )),
        connect = NaviampConnectSettingsUi(
            available = true,
            role = NaviampConnectUiRole.ControllerAndTarget,
            localDeviceName = "Living Room TV",
            recovery = NaviampConnectRecoveryUi(NaviampConnectRecoveryProblem.DiscoveryUnavailable),
            connectedTargetName = "Bedroom",
            trustedDevices = listOf(NaviampConnectTrustedDeviceUi("phone", "Pixel")),
        ),
    )

    private fun updateOffer(): NaviampUpdateOffer {
        val url = "https://github.com/goosepod/naviamp/releases/tag/v9.0.0"
        val release = NaviampAvailableUpdate("v9.0.0", "Naviamp v9.0.0", url)
        return NaviampUpdateOffer(release, naviampUpdateRoute(NaviampInstallation.Unknown, url), announced = null)
    }

    private fun nothing() = NaviampAppShellUiState(
        cache = everything().cache,
        connectionSettings = everything().connectionSettings.let { settings ->
            settings.copy(connection = settings.connection.copy(connected = false, serverVersion = null, status = null))
        },
        playback = NaviampPlaybackSettingsUi(
            replayGainAvailable = false, gaplessAvailable = false, crossfadeAvailable = false,
            stereoDownmixAvailable = false,
        ),
    )

    private fun context(
        screenAwake: Boolean,
        connect: Boolean,
        host: NaviampSettingsHostState,
    ) = NaviampSettingsContext(
        capabilities = NaviampShellCapabilitiesUi(
            replayGain = state.playback.replayGainAvailable, gapless = state.playback.gaplessAvailable,
            crossfade = state.playback.crossfadeAvailable, stereoDownmix = state.playback.stereoDownmixAvailable,
            sonicSimilarity = state.playback.sonicSimilarityAvailable,
        ),
        television = true,
        connectAvailable = connect,
        screenAwakeAvailable = screenAwake,
        interfaceSettings = state.general.interfaceSettings,
        playback = state.playback.settings,
        cache = CacheSettings(),
        host = host,
    )

    private fun fullContext() = context(screenAwake = true, connect = true, host = NaviampSettingsHostState(
        connected = true, sourceStatus = true, serverVersion = true, connectProblem = true, canAdvertise = true,
        canDiscover = true, controllingDevice = true, trustedDevices = true, statsForNerds = true,
        debugReport = true, updateOffer = true,
    ))

    private fun minimalContext() = context(
        screenAwake = false, connect = false, host = NaviampSettingsHostState(statsForNerds = true),
    )

    private fun inOrder(ids: List<NaviampSettingId>, context: NaviampSettingsContext): List<String> = ids
        .filter { id ->
            val definition = NaviampSettingsCatalog.definition(id)!!
            definition.available(context) && definition.visible(context)
        }
        .map { it.value }

    private fun expected(category: TelevisionSettingsCategory, context: NaviampSettingsContext): List<String> =
        inOrder(InventoryOrder.getValue(category), context)

    private fun expectedBackground(context: NaviampSettingsContext): List<String> =
        inOrder(listOf(NaviampSettingIds.AppearanceBackground) + InventoryBackgroundOrder, context)

    /** Setting IDs from the top of the page down, once each. */
    private fun ComposeUiTest.anchors(): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(NaviampSettingAnchorKey), useUnmergedTree = true)
            .fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map { it.config[NaviampSettingAnchorKey] }.distinct()

    private val inASheetItem = hasAnyAncestor(SemanticsMatcher("is a sheet item") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(TelevisionSettingsItemTag) == true
    })

    private fun ComposeUiTest.row(tag: String) = onNodeWithTag(tag)

    private fun ComposeUiTest.focusOn(tag: String) {
        // Rows far down a page are composed only once the list has scrolled to them.
        if (onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) {
            onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
        }
        onAllNodes((hasTestTag(tag) and hasRequestFocusAction()) or (hasAnyAncestor(hasTestTag(tag)) and hasRequestFocusAction()))
            .onFirst().performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
    }

    private fun ComposeUiTest.focusText(text: String, substring: Boolean = false) {
        onNode(hasText(text, substring = substring) and hasRequestFocusAction()).performScrollTo()
            .performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
    }

    private fun ComposeUiTest.focusDescription(description: String) {
        onNodeWithContentDescription(description).performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
    }

    private fun ComposeUiTest.sectionTitle(index: Int): String =
        onAllNodes(hasContentDescription("Move ", substring = true)).fetchSemanticsNodes()[index]
            .config.getOrNull(SemanticsProperties.ContentDescription)!!.single().removePrefix("Move ")

    private fun ComposeUiTest.assertFocused(tag: String) {
        onNode(isFocused() and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag)))).assertExists(
            "Expected focus on $tag",
        )
    }

    private fun ComposeUiTest.ok() {
        onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionCenter) }
        waitForIdle()
    }

    private fun ComposeUiTest.back() {
        onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
    }

    private fun ComposeUiTest.openCategory(tag: String) {
        focusOn(tag)
        ok()
    }

    private companion object {
        const val Sources = "television.sources"
        const val Home = "television.home"
        const val Display = "television.display"
        const val Playback = "television.playback"
        const val Lyrics = "television.lyrics"
        const val Devices = "television.devices"
        const val Diagnostics = "television.diagnostics"
        const val About = "television.about"

        /** The items of the sheet that stand for no setting: root rows, one message, and headings and previews. */
        val ItemsWithoutASetting = listOf(
            "television\\.(sources|home|display|playback|lyrics|devices|diagnostics|about):",
            "television\\.devices_unavailable:",
            "pairing-qr", "background-options-divider", "color-preview", "font-preview", "conflict-message",
            "(general|now-playing)-font-size-title",
            "update-heading", "changelog-heading", "changelog-section:\\d+", "artwork-heading",
        ).map(::Regex)

        /** The "TV sheet rows" table of the settings inventory. */
        val InventoryOrder: Map<TelevisionSettingsCategory, List<NaviampSettingId>> = with(NaviampSettingIds) {
            mapOf(
                TelevisionSettingsCategory.Sources to
                    listOf(ServersConnections, ServersEditCurrent, ServersNewConnection, ServersStatus),
                TelevisionSettingsCategory.Home to listOf(LibraryHomeSections),
                TelevisionSettingsCategory.Display to listOf(
                    AppLanguage, AppearanceFont, AppKeepScreenAwake, AppearanceBackground, LibraryAlbumSortOrder,
                    AppearanceSquareAlbumArtwork, LibrarySeparateReleaseTypes, LibraryArtistPageStyle, LibraryArtistLogos,
                    NowPlayingWaveformDetail,
                    NowPlayingShowAlbumYear, NowPlayingShowAudioInfo, NowPlayingShowPlaybackSource,
                    NowPlayingShowTrackCover, NowPlayingKeepTvControlsVisible,
                ),
                TelevisionSettingsCategory.Playback to listOf(
                    RadioMethod, RadioMinimumTracks, RadioAutoplay, RadioAutoplayMinimumTracks, RadioSimilarityTest,
                    PlaybackLoudnessLeveling, PlaybackTransition, PlaybackCrossfadeLength, PlaybackAlbumDefaults,
                    PlaybackSleepTimerFade, AudioQualitySampleRateMatching, AudioQualityStereoDownmix,
                    PlaybackRemovePlayedTracks,
                ),
                TelevisionSettingsCategory.Lyrics to listOf(LyricsOnline, LyricsDownloadTiming, LyricsDisplayTiming),
                TelevisionSettingsCategory.Devices to listOf(
                    DevicesDeviceName, DevicesRecovery, DevicesShowCode, DevicesStopControlling, DevicesConnectDevice,
                    DevicesTrustedDevices,
                ),
                TelevisionSettingsCategory.Diagnostics to listOf(
                    DiagnosticsStatsForNerds, DiagnosticsRefreshLibrary, DiagnosticsServerVersion,
                    DiagnosticsConnectionStatus, DiagnosticsReport,
                ),
                TelevisionSettingsCategory.About to listOf(
                    AboutVersion, AboutInstallSource, AboutUpdateOffer, AboutThanks, AboutChangelog, AboutFanartTvCredit,
                ),
            )
        }
        val InventoryBackgroundOrder = with(NaviampSettingIds) {
            listOf(
                AppearanceAuroraTone, AppearanceAuroraColorSteps, AppearanceAuroraAngle, AppearanceAlbumBlur,
                AppearanceColorHue, AppearanceColorSaturation, AppearanceColorBrightness,
            )
        }

        /** The settings no other layout offers. */
        val TelevisionOnly = setOf(
            NaviampSettingIds.NowPlayingKeepTvControlsVisible,
            NaviampSettingIds.ServersEditCurrent,
            NaviampSettingIds.ServersStatus,
            NaviampSettingIds.DiagnosticsServerVersion,
            NaviampSettingIds.DiagnosticsConnectionStatus,
        )
    }
}

/** The shell needs every action; none of them matters here unless a test replaces it. */
internal fun stubAppShellActions(): NaviampAppShellActions = stubOf(NaviampAppShellActions::class.java)

internal fun <T> stubOf(type: Class<T>): T {
    if (type.isInterface) {
        @Suppress("UNCHECKED_CAST")
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, arguments ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === arguments?.firstOrNull()
                "toString" -> "stub"
                else -> Unit
            }
        } as T
    }
    val constructor = type.constructors
        .filter { candidate -> candidate.parameterTypes.none { it.simpleName == "DefaultConstructorMarker" } }
        .maxBy { it.parameterCount }
    @Suppress("UNCHECKED_CAST")
    return constructor.newInstance(*constructor.parameterTypes.map { stubOf(it) }.toTypedArray()) as T
}
