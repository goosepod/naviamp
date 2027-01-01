package app.naviamp.ui

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import app.naviamp.domain.settings.HomeSectionIds
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NaviampTelevisionHomeCollectionTest {
    @Test fun aurralHomeEntryMovesBetweenRailsAndRemainsRemoteReachable() = runDesktopComposeUiTest(1000, 900) {
        val content = mutableStateOf(SharedHomeUi(collectionSections = listOf(section())))
        setContent {
            TelevisionHome(NaviampHomeScreenUi(content = content.value, providerDiscovery = SharedProviderDiscoveryUi(
                app.naviamp.domain.provider.ProviderIdAurral, isCompanion = true)), NaviampColors.Dark,
                homeActions(), mediaActions(), DiscoverySamplePlaybackUi(), entryFocusGeneration = 1)
        }
        onNodeWithText("Aurral companion").assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        onNode(isFocused()).assert(hasAnyDescendant(hasText("Album")))
        onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        onNodeWithText("Aurral companion").assertIsFocused()
        runOnIdle { content.value = content.value.copy(homeSectionOrder = listOf(HomeSectionIds.RecentAlbums, HomeSectionIds.Aurral)) }
        kotlin.test.assertTrue(onNodeWithText("Aurral companion").fetchSemanticsNode().boundsInRoot.top >
            onNodeWithText("Album").fetchSemanticsNode().boundsInRoot.top)
        runOnIdle { content.value = content.value.copy(aurralHomeVisible = false) }
        onNodeWithText("Aurral companion").assertDoesNotExist()
    }

    @Test
    fun homeRailExposesRemoteReachableViewAllAction() = runComposeUiTest {
        val opened = mutableListOf<String>()
        val section = section()
        setContent {
            TelevisionHome(
                home = NaviampHomeScreenUi(content = SharedHomeUi(collectionSections = listOf(section))),
                colors = NaviampColors.Dark,
                actions = homeActions(onCollectionSelected = opened::add),
                mediaActions = mediaActions(),
                discoveryPlayback = DiscoverySamplePlaybackUi(),
            )
        }

        onNodeWithTag("$TelevisionHomeViewAllTestTagPrefix${section.id}").performClick()

        assertEquals(listOf(section.id), opened)
    }

    @Test
    fun dedicatedCollectionFocusesFirstItemAndReturnsToBackControl() = runComposeUiTest {
        mainClock.autoAdvance = false
        var backCount = 0
        val selections = mutableListOf<NaviampMediaItemActionRequest>()
        setContent {
            TelevisionHomeCollection(
                page = SharedHomeCollectionPageUi(section()),
                colors = NaviampColors.Dark,
                actions = homeActions(onCollectionBack = { backCount += 1 }),
                mediaActions = mediaActions(onMediaItemAction = selections::add),
                topNavigationFocusRequester = FocusRequester(),
            )
        }
        mainClock.advanceTimeBy(300)

        onNodeWithTag(TelevisionHomeCollectionTestTag).assertExists()
        onNodeWithTag("${TelevisionHomeCollectionItemTestTagPrefix}0").assertIsFocused().performClick()
        assertEquals(1, selections.size)

        onNodeWithTag("${TelevisionHomeCollectionItemTestTagPrefix}0").performKeyInput {
            pressKey(Key.DirectionUp)
        }
        onNodeWithTag(TelevisionHomeCollectionBackTestTag).assertIsFocused().performClick()
        assertEquals(1, backCount)
    }

    @Test
    fun dedicatedCollectionKeepsTheColumnGoingDownAndUp() = runComposeUiTest {
        val item = section().items.single()
        val columns = televisionHomeCollectionColumnCount(760.dp)
        val items = List(2 * columns + 1) { item.copy(mediaItem = item.mediaItem.copy(id = "$it")) }
        val opened = mutableListOf<NaviampMediaItemActionRequest>()
        setContent {
            NaviampRemoteFocusHost(760.dp, 270.dp) {
                TelevisionHomeCollection(SharedHomeCollectionPageUi(section().copy(items = items)), NaviampColors.Dark,
                    homeActions(), mediaActions(opened::add), remember { FocusRequester() })
            }
        }
        fun press(key: Key, expected: Int) {
            waitForIdle()
            onNode(isFocused()).performKeyInput { pressKey(key) }
            waitForIdle()
            onNode(isFocused()).assert(hasTestTag("$TelevisionHomeCollectionItemTestTagPrefix$expected"))
        }
        for (index in 1..2) press(Key.DirectionRight, index)
        press(Key.DirectionDown, columns + 2)
        press(Key.DirectionDown, 2 * columns)
        press(Key.DirectionUp, columns)
        press(Key.DirectionUp, 0)
        mainClock.autoAdvance = false
        onNode(isFocused()).performKeyInput {
            for (key in listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter)) {
                keyDown(key)
                keyUp(key)
            }
        }
        mainClock.advanceTimeBy(500)
        mainClock.autoAdvance = true
        waitForIdle()
        onNode(isFocused()).assert(hasTestTag("$TelevisionHomeCollectionItemTestTagPrefix${2 * columns}"))
        assertEquals(listOf(items.last().mediaItem.albumActionRequest(NaviampArtistAlbumCommand.Select)), opened)
        for (index in listOf(columns, 0)) press(Key.DirectionUp, index)
        onNode(isFocused()).performKeyInput { pressKey(Key.DirectionUp) }
        onNodeWithTag(TelevisionHomeCollectionBackTestTag).assertIsFocused()
    }

    private fun section() = SharedHomeCollectionSectionUi(
        id = "recent-albums",
        title = "Recent albums",
        items = listOf(
            SharedHomeCollectionItemUi(
                mediaItem = SharedMediaItemUi("album-1", "Album", "Artist"),
                mediaKind = SharedMediaItemKind.Album,
                action = SharedHomeCollectionItemAction.OpenAlbum,
            ),
        ),
    )

    private fun homeActions(
        onCollectionSelected: (String) -> Unit = {},
        onCollectionBack: () -> Unit = {},
    ) = NaviampHomeActions(
        onRefresh = {},
        onRecentRadioSelected = {},
        onInternetRadioStationSelected = {},
        onMixBuilderSelected = {},
        onStationSelected = {},
        onSonicDiscoveryTrackAction = {},
        onRecentlyPlayedTrackAction = {},
        onCollectionSelected = onCollectionSelected,
        onCollectionBack = onCollectionBack,
        onCollectionPageLayoutChanged = { _, _ -> },
    )

    private fun mediaActions(
        onMediaItemAction: (NaviampMediaItemActionRequest) -> Unit = {},
    ) = NaviampMediaActions(
        onTrackAction = {},
        onMediaItemAction = onMediaItemAction,
    )
}
