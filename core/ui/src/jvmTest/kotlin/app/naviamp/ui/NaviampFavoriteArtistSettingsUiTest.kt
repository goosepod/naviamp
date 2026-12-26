package app.naviamp.ui

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import app.naviamp.domain.settings.*
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NaviampFavoriteArtistSettingsUiTest {
    @Test
    fun detailSortMenuShowsOnlyTheCurrentChoiceUntilOpened() = runDesktopComposeUiTest(300, 300) {
        val sort = mutableStateOf(FavoriteArtistSort.Name)
        setContent { FavoriteArtistSortMenu(sort.value, NaviampColors()) { sort.value = it } }
        onNodeWithText("Name").assertIsDisplayed()
        onNodeWithText("Date favorited").assertDoesNotExist()
        onNodeWithText("Last radio played").assertDoesNotExist()
        onNodeWithContentDescription("Sorting").performClick()
        onNodeWithText("Last radio played").performClick()
        runOnIdle { assertEquals(FavoriteArtistSort.LastRadioPlayed, sort.value) }
        onNodeWithText("Last radio played").assertIsDisplayed()
        onNodeWithText("Name").assertDoesNotExist()
    }

    @Test
    fun favoriteArtistsHasVisibilityAndLayoutControlsInHomeSettings() = runDesktopComposeUiTest(300, 640) {
        val harness = homeHarness()
        openHomeSections(harness)
        onNodeWithText("Favorite Artists").assertIsDisplayed().performClick()
        onNodeWithText("Last radio played").performScrollTo().performClick()
        runOnIdle { assertEquals(FavoriteArtistSort.LastRadioPlayed, harness.settings.favoriteArtistSort) }
        onNodeWithText("Date favorited").performScrollTo().performClick()
        runOnIdle { assertEquals(FavoriteArtistSort.DateFavorited, harness.settings.favoriteArtistSort) }
        onNodeWithText("Name").performScrollTo().performClick()
        runOnIdle { assertEquals(FavoriteArtistSort.Name, harness.settings.favoriteArtistSort) }
        onNodeWithText("Visible").performScrollTo()
        writeHomeSettingsImage(onRoot().captureToImage(), "section-details")
        onNodeWithText("Visible").performClick()
        runOnIdle { assertFalse(harness.settings.homeSectionPresentation(HomeSectionIds.FavoriteArtists).visible) }
        onAllNodesWithText("Grid")[0].performScrollTo().performClick()
        runOnIdle { assertEquals(HomeSectionLayout.Grid, harness.settings.homeSectionPresentation(HomeSectionIds.FavoriteArtists).homeLayout) }
        onNodeWithContentDescription("Back").performScrollTo().performClick()
        onNodeWithText("Hidden").assertIsDisplayed()
        onNodeWithText("Favorite Artists").performClick()
        onNodeWithText("Visible").performClick()
        runOnIdle { kotlin.test.assertTrue(harness.settings.homeSectionPresentation(HomeSectionIds.FavoriteArtists).visible) }
    }

    @Test
    fun draggingOnTheMainSettingsListSavesOrderWithoutOpeningASection() = runDesktopComposeUiTest(300, 640) {
        val harness = homeHarness()
        openHomeSections(harness)
        onNodeWithContentDescription("Drag Favorite Artists to reorder", useUnmergedTree = true).performTouchInput {
            swipe(center, center + Offset(0f, 110f), 500)
        }
        runOnIdle { assertEquals(3, harness.settings.resolvedHomeSectionOrder().indexOf(HomeSectionIds.FavoriteArtists)) }
        onNodeWithText("Visible").assertDoesNotExist()
        onNodeWithText("Section order").assertDoesNotExist()
    }

    @Test
    fun favoriteArtistsIsIncludedInSectionOrdering() = runDesktopComposeUiTest(300, 640) {
        openHomeSections(homeHarness())
        onNodeWithText("Section order").assertDoesNotExist()
        onNodeWithText("Favorite Artists").assertIsDisplayed()
        onNodeWithContentDescription("Drag Favorite Artists to reorder").assertExists()
        writeHomeSettingsImage(onRoot().captureToImage(), "section-list")
    }

    private fun homeHarness() = LibraryRadioSettingsHarness().apply {
        density = Density(1f)
        width = 300
        height = 600
    }

    private fun ComposeUiTest.openHomeSections(harness: LibraryRadioSettingsHarness) = with(harness) {
        openPage()
        open(NaviampSettingIds.LibraryHomeSections)
    }
}

private fun writeHomeSettingsImage(image: androidx.compose.ui.graphics.ImageBitmap, name: String) {
    val pixels = image.toPixelMap()
    val output = java.awt.image.BufferedImage(pixels.width, pixels.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    for (y in 0 until pixels.height) for (x in 0 until pixels.width) output.setRGB(x, y, pixels[x, y].toArgb())
    val file = java.io.File("build/reports/home-settings/$name.png")
    file.parentFile.mkdirs()
    javax.imageio.ImageIO.write(output, "png", file)
}
