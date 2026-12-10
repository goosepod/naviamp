package app.naviamp.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ArtistLogoShadowAlpha = 0.45f

/** Pixels at or below this alpha (of 255) count as the logo's transparent margin. */
private const val ArtistLogoVisibleAlpha = 8

/** The part of a logo image that has visible pixels, in image pixels. */
internal data class LogoVisibleBounds(val left: Int, val top: Int, val width: Int, val height: Int)

private class MeasuredLogo(val image: ImageBitmap, val visible: LogoVisibleBounds)

/**
 * Finds the smallest rectangle holding every pixel of [argb] (row-major, [width] × [height]) whose
 * alpha is above [alphaThreshold]. Returns null when the whole image is transparent.
 */
internal fun logoVisibleBounds(
    argb: IntArray,
    width: Int,
    height: Int,
    alphaThreshold: Int = ArtistLogoVisibleAlpha,
): LogoVisibleBounds? {
    var left = width
    var top = height
    var right = -1
    var bottom = -1
    for (y in 0 until height) {
        val row = y * width
        for (x in 0 until width) {
            if ((argb[row + x] ushr 24) > alphaThreshold) {
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
    }
    if (right < 0) return null
    return LogoVisibleBounds(left, top, right - left + 1, bottom - top + 1)
}

private fun ImageBitmap.visibleBounds(): LogoVisibleBounds {
    val whole = LogoVisibleBounds(0, 0, width, height)
    val pixels = IntArray(width * height)
    // A bitmap whose pixels cannot be read keeps its whole frame, as before.
    return runCatching { readPixels(pixels); logoVisibleBounds(pixels, width, height) }.getOrNull() ?: whole
}

/**
 * Draws an artist logo exactly as served, with no clip, background, color filter or alpha. Logo
 * images often carry transparent margins (fanart.tv HD logos are a fixed 800 × 310 frame), so the
 * logo's box is sized to its visible pixels, fitted inside [maxWidth] × [maxHeight] at their own
 * aspect ratio. The whole image is drawn offset so those visible pixels fill the box: placing the
 * box at the bottom start lines the visible logo up with the page edge, while the transparent
 * margin simply extends past the box. A soft dark shadow is drawn behind the visible logo for
 * contrast; it reaches at most [shadowReachBelow] under the logo, so it can fade out before the
 * hero ends. While the logo loads, or if it fails, [fallback] is shown instead.
 */
@Composable
internal fun NaviampArtistLogo(
    url: String,
    artistName: String,
    maxWidth: Dp,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
    shadowReachBelow: Dp = 0.dp,
    fallback: @Composable () -> Unit,
) {
    val sidePx = with(LocalDensity.current) { naviampCoverArtDecodeSidePx(maxOf(maxWidth, maxHeight).toPx()) }
    var measured by remember(url) { mutableStateOf<MeasuredLogo?>(null) }
    LaunchedEffect(url, sidePx) {
        val image = naviampArtworkImage(url, sidePx)
        measured = if (image == null || image.width <= 0 || image.height <= 0) {
            null
        } else {
            MeasuredLogo(image, withContext(Dispatchers.Default) { image.visibleBounds() })
        }
    }
    val logo = measured
    if (logo == null) {
        fallback()
        return
    }
    val visible = logo.visible
    Spacer(
        modifier
            .sizeIn(maxWidth = maxWidth, maxHeight = maxHeight)
            .aspectRatio(visible.width.toFloat() / visible.height)
            .semantics {
                contentDescription = artistName
                role = Role.Image
            }
            .drawBehind {
                // A separate draw under the logo; the logo's own pixels are never touched. A circle
                // stretched into an ellipse fades fully to transparent at its edge, so the shadow
                // has no visible boundary. Vertically it ends [shadowReachBelow] under the logo.
                val radius = size.height / 2f + shadowReachBelow.toPx()
                if (size.height > 0f) {
                    scale(scaleX = size.width * 0.75f / radius, scaleY = 1f, pivot = center) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color.Black.copy(alpha = ArtistLogoShadowAlpha), Color.Transparent),
                                center = center,
                                radius = radius,
                            ),
                            radius = radius,
                            center = center,
                        )
                    }
                }
                // The complete image, scaled so its visible pixels fill this box; nothing is cropped.
                val scale = size.width / visible.width
                drawImage(
                    image = logo.image,
                    dstOffset = IntOffset((-visible.left * scale).roundToInt(), (-visible.top * scale).roundToInt()),
                    dstSize = IntSize((logo.image.width * scale).roundToInt(), (logo.image.height * scale).roundToInt()),
                )
            }
            .testTag("artist-immersive-logo"),
    )
}
