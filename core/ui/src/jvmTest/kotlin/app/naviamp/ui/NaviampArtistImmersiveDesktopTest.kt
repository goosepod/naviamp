package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import java.awt.Color
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampArtistImmersiveDesktopTest {
    @BeforeTest fun bindLoader() {
        resetNaviampCoverArtCache()
        val backdrop = previewBackdropPng()
        setJvmPlatformCoverArtByteLoader { url -> if (url == "backdrop://artist") backdrop else ByteArray(0) }
    }

    @AfterTest fun unbindLoader() {
        resetJvmPlatformCoverArtByteLoader()
        resetNaviampCoverArtCache()
    }

    private fun ComposeUiTest.showArtist(
        colors: NaviampColors = NaviampColors.Light,
        artwork: SharedArtistArtworkUi = SharedArtistArtworkUi(backdropUrl = "backdrop://artist"),
    ) = setContent {
        Box(Modifier.fillMaxSize().background(colors.background).padding(12.dp)) {
            NaviampArtistDetailContent(
                colors = colors,
                screen = NaviampArtistDetailScreenUi(
                    detail = SharedArtistDetailUi(
                        artist = SharedMediaItemUi("artist", "The Example Band", ""),
                        albums = listOf(SharedMediaItemUi("album", "First Album", "The Example Band")),
                        artwork = artwork,
                    ),
                ),
                albumCollectionLayout = AlbumCollectionLayout.List,
                albumSortOrder = AlbumSortOrder.Title,
                groupAlbumsByReleaseType = true,
                actions = NaviampArtistDetailActions({}, {}, {}, {}),
                artistPage = ArtistPageDisplaySettings(style = ArtistPageStyle.Immersive),
            )
        }
    }

    @Test fun enlargedBackdropUsesTheWindowNotTheSmallPortraitDialog() = runDesktopComposeUiTest(1100, 900) {
        showArtist()
        waitForIdle()

        onNodeWithTag("artist-immersive-hero").performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithContentDescription("Enlarged image").fetchSemanticsNodes().isNotEmpty()
        }
        val width = onNodeWithContentDescription("Enlarged image").fetchSemanticsNode().size.width / density.density
        assertTrue(width > 800f, "enlarged backdrop is only $width dp wide")
    }

    @Test fun keyboardFocusOnTheBackdropDrawsAnOutline() = runDesktopComposeUiTest(1100, 900) {
        showArtist(NaviampColors.Dark)
        waitForIdle()
        Thread.sleep(500)
        waitForIdle()
        val hero = onNodeWithTag("artist-immersive-hero")
        val node = hero.fetchSemanticsNode()
        // The bottom edge is always on screen; the hero bleeds past the window at the top and sides.
        val x = (node.positionInRoot.x + node.size.width / 2).toInt()
        val y = (node.positionInRoot.y + node.size.height - 4 * density.density).toInt()
        val before = Color(onRoot().captureToImage().toAwtImage().getRGB(x, y))

        hero.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        waitForIdle()
        hero.assertIsFocused()
        val focused = Color(onRoot().captureToImage().toAwtImage().getRGB(x, y))

        assertEquals(Color.WHITE, Color(focused.red, focused.green, focused.blue), "no focus outline; was $before")
        assertTrue(before.red < 250 || before.green < 250 || before.blue < 250, "the outline must not be there before focus")
    }

    @Test fun hoveringTheBackdropDrawsNoOverlay() = runDesktopComposeUiTest(1100, 900) {
        showArtist(NaviampColors.Dark)
        waitForIdle()
        Thread.sleep(500)
        waitForIdle()
        val hero = onNodeWithTag("artist-immersive-hero")
        hero.assertIsEnabled()
        val bounds = hero.fetchSemanticsNode().boundsInRoot
        val x = (bounds.left + bounds.width * 0.75f).toInt()
        val y = (bounds.top + bounds.height * 0.5f).toInt()
        val before = onRoot().captureToImage().toAwtImage().getRGB(x, y)

        hero.performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(bounds.width * 0.75f, bounds.height * 0.5f)) }
        waitForIdle()
        Thread.sleep(300)
        waitForIdle()

        assertEquals(before, onRoot().captureToImage().toAwtImage().getRGB(x, y), "hovering the backdrop changed its pixels")
    }

    @Test fun heroStartsAtTheTopEdgeOfThePage() = runDesktopComposeUiTest(400, 900) {
        showArtist()
        waitForIdle()

        val hero = onNodeWithTag("artist-immersive-hero").fetchSemanticsNode()
        assertTrue(hero.positionInRoot.y <= 0.5f, "hero starts ${hero.positionInRoot.y / density.density} dp below the top")
    }

    @Test fun backdropFadesIntoThePageWithoutAnEdgeBelowTheHero() = runDesktopComposeUiTest(400, 900) {
        showArtist(NaviampColors.Dark)
        waitForIdle()
        Thread.sleep(500)
        waitForIdle()

        val hero = onNodeWithTag("artist-immersive-hero").fetchSemanticsNode()
        val backdrop = onNodeWithTag("artist-immersive-backdrop").fetchSemanticsNode()
        val heroBottom = hero.positionInRoot.y + hero.size.height
        val backdropBottom = backdrop.positionInRoot.y + backdrop.size.height
        val fadeDp = (backdropBottom - heroBottom) / density.density
        assertTrue(fadeDp >= 120f, "backdrop fades over only $fadeDp dp below the hero")

        val release = onNodeWithText("1 release").fetchSemanticsNode()
        assertTrue(release.positionInRoot.y < backdropBottom, "release count does not sit over the fading backdrop")

        val image = onRoot().captureToImage().toAwtImage()
        val x = image.width - 4 // clear of text and actions
        val step = (2 * density.density).toInt()
        fun near(a: Color, b: Color, tolerance: Int) =
            abs(a.red - b.red) <= tolerance && abs(a.green - b.green) <= tolerance && abs(a.blue - b.blue) <= tolerance
        val aboveHeroEnd = Color(image.getRGB(x, heroBottom.toInt() - step))
        val belowHeroEnd = Color(image.getRGB(x, heroBottom.toInt() + step))
        assertTrue(near(aboveHeroEnd, belowHeroEnd, 16), "hard edge at the hero bottom: $aboveHeroEnd vs $belowHeroEnd")
        val aboveFadeEnd = Color(image.getRGB(x, backdropBottom.toInt() - step))
        val belowFadeEnd = Color(image.getRGB(x, backdropBottom.toInt() + step))
        assertTrue(near(aboveFadeEnd, belowFadeEnd, 6), "hard edge where the fade ends: $aboveFadeEnd vs $belowFadeEnd")
    }

    @Test fun lightThemeTextOverTheFadeStaysReadable() = runDesktopComposeUiTest(400, 900) {
        showArtist(NaviampColors.Light)
        waitForIdle()
        Thread.sleep(500)
        waitForIdle()

        val release = onNodeWithText("1 release").fetchSemanticsNode()
        val play = onNodeWithContentDescription("Play artist catalog").fetchSemanticsNode()
        val image = onRoot().captureToImage().toAwtImage()
        val x = image.width - 4 // the page behind the text, clear of the glyphs
        fun luminance(c: Color): Double {
            fun channel(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
            return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
        }
        fun contrast(a: Color, b: Color): Double {
            val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
            return (hi + 0.05) / (lo + 0.05)
        }
        val text = NaviampColors.Light.secondaryText.let { Color(it.red, it.green, it.blue) }
        for ((label, node) in listOf("release count" to release, "actions" to play)) {
            val y = (node.positionInRoot.y + node.size.height / 2).toInt()
            val behind = Color(image.getRGB(x, y))
            val ratio = contrast(text, behind)
            assertTrue(ratio >= 3.0, "$label is unreadable: contrast ${"%.2f".format(ratio)} against $behind")
        }
    }

    @Test fun tintReachesTheScreenEdgesLikeTheHero() = runDesktopComposeUiTest(400, 900) {
        showArtist()
        waitForIdle()
        Thread.sleep(500)
        waitForIdle()

        val backdrop = onNodeWithTag("artist-immersive-backdrop").fetchSemanticsNode()
        val image = onRoot().captureToImage().toAwtImage()
        val y = ((backdrop.positionInRoot.y + backdrop.size.height) + 3 * density.density).toInt() // just below the faded backdrop
        val edge = Color(image.getRGB(2, y))
        val inside = Color(image.getRGB(image.width / 2, y))
        assertTrue(
            abs(edge.red - inside.red) <= 3 && abs(edge.green - inside.green) <= 3 && abs(edge.blue - inside.blue) <= 3,
            "tint stops short of the edge: edge $edge vs inside $inside",
        )
    }

    @Test fun backdropThatFailsToLoadCannotBeEnlarged() = runDesktopComposeUiTest(400, 900) {
        showArtist(artwork = SharedArtistArtworkUi(backdropUrl = "missing://artist"))
        waitForIdle()
        Thread.sleep(500)
        waitForIdle()

        onNodeWithTag("artist-immersive-hero").assertIsNotEnabled()
    }

    @Test fun fallbackBackdropCanBeEnlargedWhenThePrimaryFails() = runDesktopComposeUiTest(400, 900) {
        showArtist(artwork = SharedArtistArtworkUi(backdropUrl = "missing://artist", backdropFallbackUrl = "backdrop://artist"))
        waitForIdle()
        Thread.sleep(500)
        waitForIdle()

        onNodeWithTag("artist-immersive-hero").assertIsEnabled()
    }

    @Test fun tintComesFromTheBackdropThatActuallyLoaded() {
        fun tintBelowBackdrop(artwork: SharedArtistArtworkUi): Color {
            var rgb = 0
            runDesktopComposeUiTest(400, 900) {
                showArtist(NaviampColors.Dark, artwork)
                waitForIdle()
                Thread.sleep(800)
                waitForIdle()
                val backdrop = onNodeWithTag("artist-immersive-backdrop").fetchSemanticsNode()
                val image = onRoot().captureToImage().toAwtImage()
                val y = ((backdrop.positionInRoot.y + backdrop.size.height) + 3 * density.density).toInt()
                rgb = image.getRGB(image.width - 4, y)
            }
            return Color(rgb)
        }
        val primary = tintBelowBackdrop(SharedArtistArtworkUi(backdropUrl = "backdrop://artist"))
        val fallback = tintBelowBackdrop(
            SharedArtistArtworkUi(backdropUrl = "missing://artist", backdropFallbackUrl = "backdrop://artist"),
        )
        assertEquals(primary, fallback, "page tint ignores the fallback backdrop that is on screen")
    }
}
