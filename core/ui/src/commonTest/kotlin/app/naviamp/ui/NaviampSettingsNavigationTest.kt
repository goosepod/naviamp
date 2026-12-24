package app.naviamp.ui

import androidx.compose.runtime.saveable.SaverScope
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.ui.NaviampSettingsCategory.AudioQuality
import app.naviamp.ui.NaviampSettingsCategory.ConnectedDevices
import app.naviamp.ui.NaviampSettingsCategory.Playback
import app.naviamp.ui.NaviampSettingsDestination.Category
import app.naviamp.ui.NaviampSettingsDestination.Nested
import app.naviamp.ui.NaviampSettingsDestination.Root
import app.naviamp.ui.NaviampSettingsDestination.SearchResults
import app.naviamp.ui.NaviampSettingsPresentation.CompactSidebar
import app.naviamp.ui.NaviampSettingsPresentation.SinglePane
import app.naviamp.ui.NaviampSettingsPresentation.Television
import app.naviamp.ui.NaviampSettingsPresentation.WideSidebar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampSettingsNavigationTest {
    private val context = NaviampSettingsContext(
        capabilities = NaviampShellCapabilitiesUi(equalizer = true),
        television = false,
        connectAvailable = true,
        screenAwakeAvailable = true,
        interfaceSettings = InterfaceSettings(),
        playback = PlaybackSettings(),
        cache = CacheSettings(),
        host = NaviampSettingsHostState(trustedDevices = true),
    )
    private val state = NaviampSettingsNavigationState()
    private val equalizer = NaviampSettingIds.PlaybackEqualizer
    private val sampleRate = NaviampSettingIds.AudioQualitySampleRateMatching
    private val trusted = NaviampSettingIds.DevicesTrustedDevices

    @Test fun startsAtTheRoot() {
        assertEquals(listOf<NaviampSettingsDestination>(Root), state.stack)
        assertEquals(Root, state.current)
        assertEquals("", state.query)
        assertNull(state.highlighted)
        assertNull(state.selectedCategory(SinglePane))
        assertNull(state.selectedCategory(Television))
    }

    @Test fun backPopsOneLevelAtATime() {
        state.openCategory(Playback)
        state.openNested(equalizer)
        assertEquals(listOf(Root, Category(Playback), Nested(Playback, equalizer)), state.stack)

        assertTrue(state.back(SinglePane))
        assertEquals(Category(Playback), state.current)
        assertTrue(state.back(SinglePane))
        assertEquals(Root, state.current)
        assertFalse(state.back(SinglePane))
        assertEquals(listOf<NaviampSettingsDestination>(Root), state.stack)
    }

    @Test fun televisionWalksBackThroughEveryLevel() {
        state.openCategory(Playback)
        assertTrue(state.back(Television))
        assertEquals(Root, state.current)
        assertFalse(state.back(Television))
    }

    @Test fun backCancelsAPendingDraftBeforePopping() {
        state.openCategory(Playback)
        var cancelled = 0
        state.registerPendingCancel { cancelled++ }

        assertTrue(state.back(SinglePane))
        assertEquals(1, cancelled)
        assertEquals(Category(Playback), state.current)

        assertTrue(state.back(SinglePane))
        assertEquals(1, cancelled)
        assertEquals(Root, state.current)
    }

    @Test fun aWithdrawnDraftDoesNotHoldBack() {
        state.openCategory(Playback)
        state.registerPendingCancel { error("withdrawn") }
        state.registerPendingCancel(null)

        assertTrue(state.back(SinglePane))
        assertEquals(Root, state.current)
    }

    @Test fun aPendingDraftDoesNotOutliveItsPage() {
        val leavingThePage = listOf<() -> Unit>(
            { state.openCategory(NaviampSettingsCategory.Appearance) },
            { state.openNested(equalizer) },
            { state.openSetting(sampleRate) },
            { state.updateQuery("gain") },
        )
        leavingThePage.forEach { leave ->
            state.openCategory(Playback)
            state.registerPendingCancel { error("belongs to a page that is gone") }
            leave()
            val left = state.current

            assertTrue(state.back(SinglePane))
            assertTrue(state.current != left)
        }
    }

    @Test fun choosingThePageAlreadyOpenKeepsItsPendingDraft() {
        state.openCategory(Playback)
        var cancelled = false
        state.registerPendingCancel { cancelled = true }
        state.openCategory(Playback)

        assertTrue(state.back(SinglePane))
        assertTrue(cancelled)
        assertEquals(Category(Playback), state.current)
    }

    @Test fun aPendingDraftIsCancelledBeforeLeavingSettings() {
        var cancelled = false
        state.registerPendingCancel { cancelled = true }

        assertTrue(state.back(WideSidebar))
        assertTrue(cancelled)
        assertFalse(state.back(WideSidebar))
    }

    @Test fun twoPaneDefaultsToPlaybackAndBackLeavesSettings() {
        assertEquals(listOf<NaviampSettingsDestination>(Root), state.stack)
        assertEquals(Playback, state.selectedCategory(WideSidebar))
        assertEquals(Playback, state.selectedCategory(CompactSidebar))
        assertFalse(state.back(WideSidebar))
        assertFalse(state.back(CompactSidebar))
    }

    @Test fun twoPanesPutTheDefaultCategoryOnTheStack() {
        state.ensureSelection(WideSidebar, context)

        assertEquals(listOf(Root, Category(Playback)), state.stack)
        assertFalse(state.back(WideSidebar))
    }

    @Test fun theDefaultPageSurvivesNarrowingToOnePane() {
        state.ensureSelection(CompactSidebar, context)
        state.rememberAnchor(equalizer)

        assertEquals(equalizer, state.anchorFor(Category(Playback)))
        assertEquals(Category(Playback), state.current)
        assertEquals(Playback, state.selectedCategory(SinglePane))
        assertTrue(state.back(SinglePane))
        assertEquals(Root, state.current)
    }

    @Test fun onePaneAndTelevisionAreNotGivenASelection() {
        state.ensureSelection(SinglePane, context)
        state.ensureSelection(Television, context)

        assertEquals(listOf<NaviampSettingsDestination>(Root), state.stack)
    }

    @Test fun ensuringASelectionLeavesASearchAlone() {
        state.updateQuery("gain")

        state.ensureSelection(WideSidebar, context)

        assertEquals("gain", state.query)
        assertEquals(listOf(Root, SearchResults), state.stack)
    }

    @Test fun ensuringASelectionTwiceChangesNothingMore() {
        state.toggleSection("audio_quality.advanced_audio")
        state.ensureSelection(WideSidebar, context)
        val stack = state.stack

        state.ensureSelection(WideSidebar, context)

        assertEquals(stack, state.stack)
        assertEquals(setOf("audio_quality.advanced_audio"), state.expandedSections)
    }

    @Test fun backFromAChosenCategoryInTwoPaneLeavesSettings() {
        state.openCategory(AudioQuality)

        assertFalse(state.back(WideSidebar))
        assertEquals(AudioQuality, state.selectedCategory(WideSidebar))
    }

    @Test fun aNestedPageOpenedFromTheDefaultCategoryReturnsToIt() {
        state.openNested(equalizer)
        assertEquals(listOf(Root, Category(Playback), Nested(Playback, equalizer)), state.stack)

        assertTrue(state.back(WideSidebar))
        assertEquals(Category(Playback), state.current)
        assertFalse(state.back(WideSidebar))
    }

    @Test fun choosingAnotherCategoryReplacesThePreviousOne() {
        state.openCategory(Playback)
        state.openNested(equalizer)
        state.openCategory(AudioQuality)

        assertEquals(listOf(Root, Category(AudioQuality)), state.stack)
    }

    @Test fun returningToOnePaneShowsThePageWithARouteBack() {
        state.openCategory(AudioQuality)
        assertEquals(AudioQuality, state.selectedCategory(WideSidebar))

        assertEquals(Category(AudioQuality), state.current)
        assertEquals(AudioQuality, state.selectedCategory(SinglePane))
        assertTrue(state.back(SinglePane))
        assertEquals(Root, state.current)
    }

    @Test fun openSettingExpandsItsAdvancedSectionAndHighlights() {
        state.openSetting(sampleRate)

        assertEquals(listOf(Root, Category(AudioQuality)), state.stack)
        assertEquals(setOf("audio_quality.advanced_audio"), state.expandedSections)
        assertEquals(sampleRate, state.highlighted)

        state.clearHighlight()
        assertNull(state.highlighted)
        assertEquals(setOf("audio_quality.advanced_audio"), state.expandedSections)
    }

    @Test fun openSettingLeavesOrdinarySectionsAlone() {
        state.openSetting(NaviampSettingIds.PlaybackTransition)

        assertEquals(emptySet(), state.expandedSections)
        assertEquals(NaviampSettingIds.PlaybackTransition, state.highlighted)
    }

    @Test fun oneBackFromAResultOnItsOwnPageReturnsToTheResults() {
        val slot = NaviampSettingIds.NowPlayingSwipeQueueLeft
        state.updateQuery("swipe")
        state.rememberAnchor(slot)
        state.openSetting(slot)

        assertEquals(3, state.stack.size)
        assertEquals(SearchResults, state.stack[1])
        assertTrue(state.current is Nested)
        assertEquals(slot, state.highlighted)
        assertEquals(NaviampSettingsCategory.NowPlayingLyrics, state.selectedCategory(WideSidebar))

        assertTrue(state.back(WideSidebar))
        assertEquals(SearchResults, state.current)
        assertEquals("swipe", state.query)
        assertEquals(slot, state.anchorFor(SearchResults))
        assertEquals(slot, state.resultToFocus)
    }

    @Test fun backFromAPageOfItsOwnReachedWithoutASearchGoesToItsCategory() {
        val category = Category(NaviampSettingsCategory.NowPlayingLyrics)
        val slot = NaviampSettingIds.NowPlayingSwipeQueueLeft

        // As a request from elsewhere in the app opens it.
        state.openCategory(NaviampSettingsCategory.NowPlayingLyrics)
        state.openSetting(slot)
        assertTrue(state.back(SinglePane))
        assertEquals(category, state.current)

        // As the entry row on the category page opens it.
        state.openNested(NaviampSettingIds.NowPlayingSwipeLibraryRight)
        assertTrue(state.back(SinglePane))
        assertEquals(category, state.current)
    }

    @Test fun clearingTheQueryOnAResultsOwnPageLeavesItsCategoryBehindIt() {
        state.updateQuery("swipe")
        state.openSetting(NaviampSettingIds.NowPlayingSwipeQueueLeft)

        state.updateQuery("")

        assertTrue(state.back(SinglePane))
        assertEquals(Category(NaviampSettingsCategory.NowPlayingLyrics), state.current)
    }

    @Test fun openSettingGoesToTheOwnPageOfASectionThatHasOne() {
        val slot = NaviampSettingIds.NowPlayingSwipeQueueLeft
        state.openSetting(slot)

        assertEquals(
            listOf(
                Root,
                Category(NaviampSettingsCategory.NowPlayingLyrics),
                NaviampSettingsDestination.Nested(
                    NaviampSettingsCategory.NowPlayingLyrics, NaviampSettingIds.NowPlayingSwipeLibraryRight,
                ),
            ),
            state.stack,
        )
        assertEquals(slot, state.highlighted)
    }

    @Test fun sectionsToggle() {
        state.toggleSection("audio_quality.advanced_audio")
        assertEquals(setOf("audio_quality.advanced_audio"), state.expandedSections)
        state.toggleSection("audio_quality.advanced_audio")
        assertEquals(emptySet(), state.expandedSections)
    }

    @Test fun backFromASearchResultRestoresQueryAndAnchor() {
        state.updateQuery("cross")
        state.updateQuery("crossfade")
        assertEquals(listOf(Root, SearchResults), state.stack)
        val result = NaviampSettingIds.PlaybackCrossfadeLength
        state.rememberAnchor(result)
        state.openSetting(result)
        assertEquals(listOf(Root, SearchResults, Category(Playback)), state.stack)

        assertTrue(state.back(WideSidebar))
        assertEquals(SearchResults, state.current)
        assertEquals("crossfade", state.query)
        assertEquals(result, state.anchorFor(SearchResults))
        assertNull(state.highlighted)

        assertTrue(state.back(WideSidebar))
        assertEquals(Root, state.current)
        assertEquals("", state.query)
        assertNull(state.anchorFor(SearchResults))
    }

    @Test fun aChangedQueryForgetsTheResultLastChosen() {
        state.updateQuery("cross")
        state.rememberAnchor(equalizer)
        state.openSetting(equalizer)

        state.updateQuery("crossf")

        assertEquals(SearchResults, state.current)
        assertNull(state.anchorFor(SearchResults))
    }

    @Test fun onlyBackAsksForTheChosenResultAndOnlyOnce() {
        state.updateQuery("gain")
        state.rememberAnchor(equalizer)
        state.openSetting(equalizer)
        assertNull(state.resultToFocus)

        state.back(WideSidebar)
        assertEquals(equalizer, state.resultToFocus)

        state.consumeResultFocus()
        assertNull(state.resultToFocus)
        assertEquals(equalizer, state.anchorFor(SearchResults))
    }

    @Test fun anchorsAreKeptPerDestination() {
        state.openCategory(Playback)
        state.rememberAnchor(equalizer)
        state.openCategory(AudioQuality)
        state.rememberAnchor(sampleRate)

        assertEquals(equalizer, state.anchorFor(Category(Playback)))
        assertEquals(sampleRate, state.anchorFor(Category(AudioQuality)))
        assertNull(state.anchorFor(Root))
    }

    @Test fun clearingTheQueryLeavesSearchResults() {
        state.openCategory(AudioQuality)
        state.updateQuery("gain")
        assertEquals(SearchResults, state.current)

        state.updateQuery("  ")

        assertEquals("  ", state.query)
        assertEquals(listOf(Root, Category(AudioQuality)), state.stack)
    }

    @Test fun typingOnAResultPageReturnsToTheResults() {
        state.updateQuery("gain")
        state.openSetting(equalizer)
        state.updateQuery("gain p")

        assertEquals(listOf(Root, SearchResults), state.stack)
    }

    @Test fun clearingTheQueryOnAResultPageKeepsThePage() {
        state.openCategory(AudioQuality)
        state.updateQuery("equalizer")
        state.openSetting(equalizer)

        state.updateQuery("")

        assertEquals(listOf(Root, Category(Playback)), state.stack)
    }

    @Test fun choosingACategoryEndsTheSearch() {
        state.updateQuery("gain")
        state.openCategory(AudioQuality)

        assertEquals("", state.query)
        assertEquals(listOf(Root, Category(AudioQuality)), state.stack)
    }

    @Test fun reconcileDropsAnUnavailableCategory() {
        state.openCategory(ConnectedDevices)
        state.openNested(trusted)

        state.reconcile(context.copy(connectAvailable = false))

        assertEquals(listOf<NaviampSettingsDestination>(Root), state.stack)
    }

    @Test fun reconcileFallsBackToTheParentWhenANestedSettingDisappears() {
        state.openCategory(ConnectedDevices)
        state.openNested(trusted)
        var cancelled = false
        state.registerPendingCancel { cancelled = true }

        state.reconcile(context.copy(host = NaviampSettingsHostState()))

        assertEquals(listOf(Root, Category(ConnectedDevices)), state.stack)
        // The editor left with its page, so its draft no longer holds Back.
        assertTrue(state.back(SinglePane))
        assertFalse(cancelled)
        assertEquals(Root, state.current)
    }

    @Test fun reconcileKeepsWhatIsStillAvailable() {
        state.updateQuery("equalizer")
        state.openSetting(equalizer)
        state.openNested(equalizer)
        val stack = state.stack

        state.reconcile(context)

        assertEquals(stack, state.stack)
        assertEquals("equalizer", state.query)
    }

    @Test fun reconcileForgetsAHighlightThatDisappears() {
        state.openSetting(trusted)

        state.reconcile(context.copy(host = NaviampSettingsHostState()))

        assertNull(state.highlighted)
        assertEquals(Category(ConnectedDevices), state.current)
    }

    @Test fun stateSurvivesSaveAndRestore() {
        state.updateQuery("sample")
        state.rememberAnchor(sampleRate)
        state.openSetting(sampleRate)
        assertEquals(sampleRate, restore(save(state)).highlighted)
        state.openNested(sampleRate)
        state.rememberAnchor(sampleRate)

        val restored = restore(save(state))

        assertEquals(state.stack, restored.stack)
        assertEquals("sample", restored.query)
        assertNull(restored.highlighted)
        assertEquals(setOf("audio_quality.advanced_audio"), restored.expandedSections)
        assertEquals(sampleRate, restored.anchorFor(SearchResults))
        assertEquals(sampleRate, restored.anchorFor(Nested(AudioQuality, sampleRate)))
        assertNull(restored.anchorFor(Category(AudioQuality)))
    }

    @Test fun restoreSkipsDestinationsThisBuildDoesNotKnow() {
        val saved = listOf(
            listOf("root", "category:retired", "nested:playback:retired.setting", "category:playback"),
            listOf("", "retired.setting"),
            listOf("audio_quality.advanced_audio"),
            listOf("category:retired", equalizer.value),
        )

        val restored = restore(saved)

        assertEquals(listOf(Root, Category(Playback)), restored.stack)
        assertNull(restored.highlighted)
        assertNull(restored.anchorFor(Category(Playback)))
    }

    private fun save(state: NaviampSettingsNavigationState): Any =
        with(NaviampSettingsNavigationState.Saver) { SaverScope { true }.save(state)!! }

    private fun restore(saved: Any): NaviampSettingsNavigationState =
        NaviampSettingsNavigationState.Saver.restore(saved)!!

    @Test fun inOnePaneALinkedCategoryLeadsBackToWhereItCameFrom() {
        val state = NaviampSettingsNavigationState()
        state.openCategory(Playback)
        state.openLinkedCategory(AudioQuality, SinglePane)
        assertEquals(AudioQuality, state.selectedCategory(SinglePane))
        assertTrue(state.back(SinglePane))
        assertEquals(NaviampSettingsDestination.Category(Playback), state.current)
        assertTrue(state.back(SinglePane))
        assertEquals(NaviampSettingsDestination.Root, state.current)
    }

    @Test fun linksThatLeadInACircleListEachPageOnce() {
        val state = NaviampSettingsNavigationState()
        state.openCategory(Playback)
        state.openLinkedCategory(AudioQuality, SinglePane)
        state.openLinkedCategory(Playback, SinglePane)
        assertEquals(
            listOf(
                NaviampSettingsDestination.Root,
                NaviampSettingsDestination.Category(AudioQuality),
                NaviampSettingsDestination.Category(Playback),
            ),
            state.stack,
        )
    }

    @Test fun besideTheSidebarALinkedCategoryOpensLikeAnyOther() {
        listOf(NaviampSettingsPresentation.CompactSidebar, WideSidebar).forEach { panes ->
            val state = NaviampSettingsNavigationState()
            state.openCategory(Playback)
            state.openLinkedCategory(AudioQuality, panes)
            assertEquals(
                listOf(
                    NaviampSettingsDestination.Root,
                    NaviampSettingsDestination.Category(AudioQuality),
                ),
                state.stack,
            )
            assertFalse(state.canGoBack(panes))
        }
    }

    @Test fun besideTheSidebarALinkFollowedFromASearchResultLeadsBackToTheSearch() {
        listOf(NaviampSettingsPresentation.CompactSidebar, WideSidebar).forEach { panes ->
            val state = NaviampSettingsNavigationState()
            state.openCategory(Playback)
            state.updateQuery("crossfade")
            state.openSetting(NaviampSettingIds.PlaybackTransition)
            state.openLinkedCategory(AudioQuality, panes)
            assertEquals(AudioQuality, state.selectedCategory(panes))
            assertEquals("crossfade", state.query)

            assertTrue(state.back(panes))
            assertEquals(NaviampSettingsDestination.Category(Playback), state.current)
            assertTrue(state.back(panes))
            assertEquals(NaviampSettingsDestination.SearchResults, state.current)
            assertEquals("crossfade", state.query)
        }
    }

    @Test fun aLinkedCategorySurvivesSavingWithThePageBelowIt() {
        val state = NaviampSettingsNavigationState()
        state.openCategory(Playback)
        state.openLinkedCategory(AudioQuality, SinglePane)
        val restored = restore(save(state))
        assertEquals(3, restored.stack.size)
        assertEquals(state.stack, restored.stack)
        assertEquals(AudioQuality, restored.selectedCategory(SinglePane))
    }
}
