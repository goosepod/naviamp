package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import app.naviamp.domain.settings.InterfaceSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Immersive artist page on TV, laid out on a 960 x 540 dp screen like a 1080p TV. */
@OptIn(ExperimentalTestApi::class)
class NaviampTelevisionArtistImmersiveTest {
    @BeforeTest fun bindLoader() {
        resetNaviampCoverArtCache()
        val backdrop = previewBackdropPng()
        setJvmPlatformCoverArtByteLoader { url -> if (url == "backdrop://artist") backdrop else ByteArray(0) }
    }

    @AfterTest fun unbindLoader() {
        resetJvmPlatformCoverArtByteLoader()
        resetNaviampCoverArtCache()
    }

    private fun ComposeUiTest.showTelevisionArtist(style: ArtistPageStyle) = setContent {
        val viewport = rememberSaveableStateHolder()
        // The same page padding the TV shell puts around connected screens.
        Box(
            Modifier.fillMaxSize().background(NaviampColors.Dark.background)
                .padding(horizontal = TelevisionContentHorizontalPadding, vertical = TelevisionContentVerticalPadding),
        ) {
            viewport.SaveableStateProvider("artist") {
                TelevisionArtistDetail(
                    screen = NaviampArtistDetailScreenUi(
                        detail = SharedArtistDetailUi(
                            artist = SharedMediaItemUi("artist", "The Example Band", ""),
                            albums = listOf(SharedMediaItemUi("album", "First Album", "The Example Band")),
                            artwork = SharedArtistArtworkUi(backdropUrl = "backdrop://artist"),
                        ),
                    ),
                    colors = NaviampColors.Dark,
                    actions = NaviampArtistDetailActions({}, {}, {}, {}),
                    topNavigationFocusRequester = remember { FocusRequester() },
                    artistPage = ArtistPageDisplaySettings(style = style),
                )
            }
        }
    }

    @Test fun immersiveShowsTheBackdropAndNameWithPlayFocusedAndOnScreen() = runDesktopComposeUiTest(960, 540) {
        showTelevisionArtist(ArtistPageStyle.Immersive)
        waitForIdle()

        onNodeWithTag("artist-immersive-backdrop").assertExists()
        assertEquals(1, onAllNodesWithText("The Example Band").fetchSemanticsNodes().size)
        // The remote's Back key leaves the screen; the touch Back button would only be a focus stop.
        assertTrue(onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isEmpty())
        val play = onNode(hasClickAction() and hasText("Play"))
        play.assertIsFocused()
        val playBottom = play.fetchSemanticsNode().boundsInRoot.bottom
        val screenBottom = onRoot().fetchSemanticsNode().size.height
        assertTrue(playBottom <= screenBottom, "Play ends at $playBottom px, below the $screenBottom px screen")
    }

    @Test fun immersiveBackdropReachesTheEdgesOfTheContentArea() = runDesktopComposeUiTest(960, 540) {
        showTelevisionArtist(ArtistPageStyle.Immersive)
        waitForIdle()

        val backdrop = onNodeWithTag("artist-immersive-backdrop").fetchSemanticsNode()
        val screenWidth = onRoot().fetchSemanticsNode().size.width
        assertTrue(backdrop.positionInRoot.x <= 0.5f, "backdrop starts ${backdrop.positionInRoot.x} px from the left")
        assertTrue(backdrop.size.width >= screenWidth, "backdrop is ${backdrop.size.width} of $screenWidth px wide")
        assertTrue(backdrop.positionInRoot.y <= 0.5f, "backdrop starts ${backdrop.positionInRoot.y} px from the top")
    }

    @Test fun standardKeepsTheTelevisionHeroWithoutABackdrop() = runDesktopComposeUiTest(960, 540) {
        showTelevisionArtist(ArtistPageStyle.Standard)
        waitForIdle()

        assertTrue(onAllNodesWithTag("artist-immersive-backdrop").fetchSemanticsNodes().isEmpty())
        onNode(hasClickAction() and hasText("Play")).assertIsFocused()
    }

    @Test fun displaySettingsSwitchTheArtistPageStyleAndShowLogosOnlyWhenImmersive() = runDesktopComposeUiTest(960, 2400) {
        val settings = mutableStateOf(InterfaceSettings())
        val actions = NaviampSettingsValueActions({ settings.value = it }, {}, {}, {}, {}, {})
        setContent {
            TelevisionDisplaySettings(
                NaviampAppShellUiState(general = NaviampGeneralSettingsUi(interfaceSettings = settings.value)),
                NaviampColors.Dark, actions, FocusRequester(), FocusRequester(), null,
            ) {}
        }
        val style = onNodeWithTag("tv-artist-page-style")
        style.assertExists()
        assertTrue(onAllNodesWithText("Show artist logos").fetchSemanticsNodes().isEmpty())

        style.performClick()
        waitForIdle()
        assertEquals(ArtistPageStyle.Immersive, settings.value.artistPage.style)
        assertEquals(1, onAllNodesWithText("Immersive").fetchSemanticsNodes().size)
        onNode(hasClickAction() and hasText("Show artist logos")).performClick()
        waitForIdle()
        assertEquals(!ArtistPageDisplaySettings().showArtistLogos, settings.value.artistPage.showArtistLogos)

        style.performClick()
        waitForIdle()
        assertEquals(ArtistPageStyle.Standard, settings.value.artistPage.style)
        assertTrue(onAllNodesWithText("Show artist logos").fetchSemanticsNodes().isEmpty())
    }
}
