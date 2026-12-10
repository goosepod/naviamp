package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampArtistImmersiveUiTest {
    private val immersive = ArtistPageDisplaySettings(style = ArtistPageStyle.Immersive)

    private fun detail(title: String = "The Example Band") = SharedArtistDetailUi(
        artist = SharedMediaItemUi("artist", title, ""),
        albums = listOf(SharedMediaItemUi("album", "First Album", title)),
        biography = "A band biography.",
        artwork = SharedArtistArtworkUi(backdropUrl = "backdrop://artist"),
    )

    private fun androidx.compose.ui.test.ComposeUiTest.showArtist(
        width: Dp,
        artistPage: ArtistPageDisplaySettings = immersive,
        detail: SharedArtistDetailUi = detail(),
        padding: Dp = 0.dp,
    ) = setContent {
        Box(Modifier.width(width).height(900.dp).testTag("column").padding(padding)) {
            NaviampArtistDetailContent(
                colors = NaviampColors(),
                screen = NaviampArtistDetailScreenUi(detail = detail),
                albumCollectionLayout = AlbumCollectionLayout.List,
                albumSortOrder = AlbumSortOrder.Title,
                groupAlbumsByReleaseType = true,
                actions = NaviampArtistDetailActions({}, {}, {}, {}),
                artistPage = artistPage,
            )
        }
    }

    @Test fun standardStyleHasNoHero() = runComposeUiTest {
        showArtist(480.dp, artistPage = ArtistPageDisplaySettings())

        onNodeWithTag("artist-immersive-hero").assertDoesNotExist()
    }

    @Test fun immersiveShowsHeroNameActionsAndBiography() = runComposeUiTest {
        showArtist(480.dp)

        onNodeWithTag("artist-immersive-hero").assertIsDisplayed()
        onNodeWithTag("artist-immersive-name", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("The Example Band").assertExists()
        onNodeWithContentDescription("Play artist catalog").assertExists()
        onNodeWithText("A band biography.").assertExists()
    }

    @Test fun heroBleedsToColumnEdges() = runComposeUiTest {
        showArtist(400.dp, padding = 12.dp)

        // Semantics bounds are clipped by the scroll container, so compare the unclipped layout.
        val column = onNodeWithTag("column").fetchSemanticsNode()
        val hero = onNodeWithTag("artist-immersive-hero").fetchSemanticsNode()
        assertEquals(column.positionInRoot.x, hero.positionInRoot.x)
        assertEquals(column.size.width, hero.size.width)
    }

    @Test fun wideHeroIsCappedAt420dp() = runComposeUiTest {
        for ((width, expected) in listOf(1100.dp to 420.dp, 360.dp to 220.dp, 600.dp to 337.5.dp)) {
            showArtistOnce(width)
            val height = onNodeWithTag("artist-immersive-hero").getBoundsInRoot().height
            assertTrue(abs(height.value - expected.value) <= 1f, "$width → $height, expected $expected")
        }
    }

    @Test fun longNameWrapsToTwoLinesInHero() = runComposeUiTest {
        showArtist(360.dp, detail = detail("An Extraordinarily Long Artist Name ".repeat(4).trim()))

        val name = onNodeWithTag("artist-immersive-name", useUnmergedTree = true).getBoundsInRoot()
        val hero = onNodeWithTag("artist-immersive-hero").getBoundsInRoot()
        assertTrue(name.height <= 96.dp, "name is ${name.height} tall")
        assertTrue(name.bottom <= hero.bottom)
        onNodeWithContentDescription("Play artist catalog").assertIsDisplayed()
    }

    @Test fun heroNameUsesTheUsersFont() = runComposeUiTest {
        val userFont = androidx.compose.ui.text.font.FontFamily.Monospace
        setContent {
            androidx.compose.material3.MaterialTheme(
                typography = androidx.compose.material3.Typography(
                    bodyLarge = androidx.compose.ui.text.TextStyle(fontFamily = userFont),
                ),
            ) {
                Box(Modifier.width(360.dp).height(900.dp)) {
                    NaviampArtistDetailContent(
                        colors = NaviampColors(),
                        screen = NaviampArtistDetailScreenUi(detail = detail()),
                        albumCollectionLayout = AlbumCollectionLayout.List,
                        albumSortOrder = AlbumSortOrder.Title,
                        groupAlbumsByReleaseType = true,
                        actions = NaviampArtistDetailActions({}, {}, {}, {}),
                        artistPage = immersive,
                    )
                }
            }
        }

        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        onNodeWithTag("artist-immersive-name", useUnmergedTree = true).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals(userFont, layouts.single().layoutInput.style.fontFamily)
    }

    private var shown = false
    private fun androidx.compose.ui.test.ComposeUiTest.showArtistOnce(width: Dp) {
        // Compose UI tests allow a single setContent; drive width through state instead.
        if (!shown) {
            shown = true
            setContent {
                Box(Modifier.width(heroWidth.value).height(900.dp).padding(12.dp)) {
                    NaviampArtistDetailContent(
                        colors = NaviampColors(),
                        screen = NaviampArtistDetailScreenUi(detail = detail()),
                        albumCollectionLayout = AlbumCollectionLayout.List,
                        albumSortOrder = AlbumSortOrder.Title,
                        groupAlbumsByReleaseType = true,
                        actions = NaviampArtistDetailActions({}, {}, {}, {}),
                        artistPage = immersive,
                    )
                }
            }
        }
        runOnIdle { heroWidth.value = width }
        waitForIdle()
    }

    private val heroWidth = androidx.compose.runtime.mutableStateOf(1100.dp)
}

