package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Owner preview of the Immersive artist page. Skipped unless NAVIAMP_PREVIEW_DIR names an output
 * directory; then it writes phone, tablet and desktop captures in dark and light themes.
 */
@OptIn(ExperimentalTestApi::class)
class NaviampArtistImmersivePreviewCapture {
    @Test fun captureImmersiveArtistPage() {
        val output = System.getenv("NAVIAMP_PREVIEW_DIR")?.let(::File) ?: return
        output.mkdirs()
        val backdrop = previewBackdropPng()
        val brightBackdrop = previewBrightBackdropPng()
        val logo = previewLogoPng()
        resetNaviampCoverArtCache()
        setJvmPlatformCoverArtByteLoader { url ->
            when {
                url.startsWith("backdrop://") -> backdrop
                url.startsWith("bright://") -> brightBackdrop
                url.startsWith("logo://") -> logo
                else -> ByteArray(0)
            }
        }
        try {
            for ((device, size) in PreviewSizes) for ((theme, colors) in PreviewThemes) for (variant in previewVariants()) {
                runDesktopComposeUiTest(size.first, size.second) {
                    setContent {
                        Box(Modifier.fillMaxSize().background(colors.background).padding(12.dp)) {
                            NaviampArtistDetailContent(
                                colors = colors,
                                screen = NaviampArtistDetailScreenUi(detail = variant.detail),
                                albumCollectionLayout = AlbumCollectionLayout.List,
                                albumSortOrder = AlbumSortOrder.ReleaseYearAscending,
                                groupAlbumsByReleaseType = true,
                                actions = NaviampArtistDetailActions({}, {}, {}, {}),
                                artistPage = ArtistPageDisplaySettings(style = ArtistPageStyle.Immersive),
                            )
                        }
                    }
                    waitForIdle()
                    Thread.sleep(300)
                    waitForIdle()
                    val image = onRoot().captureToImage().toAwtImage()
                    ImageIO.write(image, "png", File(output, "artist-${variant.name}-$device-$theme.png"))
                }
            }
        } finally {
            resetJvmPlatformCoverArtByteLoader()
        }
    }
}

internal data class PreviewVariant(val name: String, val detail: SharedArtistDetailUi)

private val PreviewSizes = listOf("phone" to (390 to 844), "tablet" to (820 to 1180), "desktop" to (1440 to 900))
private val PreviewThemes = listOf("dark" to NaviampColors.Dark, "light" to NaviampColors.Light)

private val PreviewAlbums = listOf(
    SharedMediaItemUi("a1", "Northern Lights", "1998"),
    SharedMediaItemUi("a2", "Harbour Songs", "2003"),
    SharedMediaItemUi("a3", "Late Bloom", "2011"),
)

internal fun previewArtistDetail(title: String, artwork: SharedArtistArtworkUi) = SharedArtistDetailUi(
    artist = SharedMediaItemUi("artist", title, ""),
    albums = PreviewAlbums,
    albumSections = listOf(SharedAlbumSectionUi(app.naviamp.domain.media.AlbumReleaseSection.Albums, PreviewAlbums)),
    biography = "A four-piece from the coast who spent two decades turning field recordings, " +
        "brass and drum machines into slow-burning pop records.",
    artwork = artwork,
)

private fun previewVariants() = listOf(
    PreviewVariant("logo", previewArtistDetail(
        "The Lantern Orchestra",
        SharedArtistArtworkUi(logoUrl = "logo://artist", backdropUrl = "backdrop://artist"),
    )),
    // The hardest case for legibility: a white logo over a pale, bright backdrop.
    PreviewVariant("logo-bright", previewArtistDetail(
        "The Lantern Orchestra",
        SharedArtistArtworkUi(logoUrl = "logo://artist", backdropUrl = "bright://artist"),
    )),
    PreviewVariant("name", previewArtistDetail("The Lantern Orchestra", SharedArtistArtworkUi(backdropUrl = "backdrop://artist"))),
    PreviewVariant("long-name", previewArtistDetail(
        "Professor Longhair and the Extraordinary Midnight Lantern Orchestra",
        SharedArtistArtworkUi(backdropUrl = "backdrop://artist"),
    )),
)

/** A synthetic 1920×1080 photo-like backdrop: a warm sky gradient with a dark horizon. */
internal fun previewBackdropPng(): ByteArray {
    val image = BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB)
    val g = image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.paint = GradientPaint(0f, 0f, Color(0x2B3A67), 0f, 1080f, Color(0xE8A87C))
    g.fillRect(0, 0, 1920, 1080)
    g.color = Color(0xF6D186)
    g.fillOval(1250, 380, 320, 320)
    g.color = Color(0x1B1B2F)
    g.fillPolygon(intArrayOf(0, 380, 760, 1100, 1500, 1920, 1920, 0), intArrayOf(820, 640, 780, 600, 760, 660, 1080, 1080), 8)
    g.dispose()
    return ByteArrayOutputStream().use { ImageIO.write(image, "png", it); it.toByteArray() }
}

/** A pale 1920×1080 backdrop, close to white, like an overexposed beach or snow photo. */
internal fun previewBrightBackdropPng(): ByteArray {
    val image = BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB)
    val g = image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.paint = GradientPaint(0f, 0f, Color(0xDCEBF5), 0f, 1080f, Color(0xFBF7EE))
    g.fillRect(0, 0, 1920, 1080)
    g.color = Color(0xFFFFFF)
    g.fillOval(300, 200, 520, 520)
    g.color = Color(0xEDE3D0)
    g.fillPolygon(intArrayOf(0, 600, 1300, 1920, 1920, 0), intArrayOf(860, 780, 840, 760, 1080, 1080), 6)
    g.dispose()
    return ByteArrayOutputStream().use { ImageIO.write(image, "png", it); it.toByteArray() }
}

/** A white wordmark on a transparent 800×310 canvas, like a typical Jellyfin artist logo. */
internal fun previewLogoPng(): ByteArray {
    val image = BufferedImage(800, 310, BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    g.color = Color.WHITE
    g.font = java.awt.Font(java.awt.Font.SERIF, java.awt.Font.BOLD or java.awt.Font.ITALIC, 150)
    g.drawString("Lantern", 40, 170)
    g.font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 54)
    g.drawString("O R C H E S T R A", 120, 270)
    g.dispose()
    return ByteArrayOutputStream().use { ImageIO.write(image, "png", it); it.toByteArray() }
}
