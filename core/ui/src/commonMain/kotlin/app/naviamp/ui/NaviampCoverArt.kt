package app.naviamp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.naviamp.domain.network.OfflineSessionGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.min
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal data class NaviampDecodedCoverArt(
    val image: ImageBitmap,
    val rgbSamples: List<NaviampRgbSample>,
)

/** Loads encoded artwork through the host/provider boundary. */
internal expect suspend fun platformCoverArtBytes(url: String): ByteArray?

/** Decodes bytes through the target graphics ABI while returning platform-neutral color samples. */
internal expect fun decodePlatformCoverArt(
    bytes: ByteArray,
    targetSidePx: Int,
): NaviampDecodedCoverArt?

@Composable
fun NaviampCoverArt(
    url: String?,
    colors: NaviampColors,
    size: Dp,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    decodeSize: Dp = size,
    fallbackUrl: String? = null,
    mediaKind: SharedMediaItemKind,
    diagnosticLabel: String? = null,
    onImageLoaded: ((String?) -> Unit)? = null,
) {
    val targetSidePx = with(LocalDensity.current) {
        naviampCoverArtDecodeSidePx(decodeSize.toPx())
    }
    val currentOnImageLoaded by rememberUpdatedState(onImageLoaded)
    // Keep the displayed bitmap while a new URL or decode size is loading. Resetting this
    // state by size exposes the placeholder again after the incoming cover has faded in.
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var outgoingImage by remember { mutableStateOf<ImageBitmap?>(null) }
    val incomingAlpha = remember { Animatable(1f) }
    LaunchedEffect(url, fallbackUrl, targetSidePx) {
        if (url == null && fallbackUrl == null) {
            // Playback can briefly publish no artwork between adjacent queue items. Do not let that
            // transient state expose the placeholder in the middle of a song transition.
            delay(CurrentMediaEmptyGraceMillis)
            image = null
            outgoingImage = null
            incomingAlpha.snapTo(1f)
            currentOnImageLoaded?.invoke(null)
            return@LaunchedEffect
        }
        // The mini player's cover stays composed, so a load blocked while offline is retried on reconnect.
        val (loadedUrl, loadedImage) = OfflineSessionGate.loadAcrossReconnects(
            onMissing = {
                currentOnImageLoaded?.invoke(null)
                image = null
                outgoingImage = null
                incomingAlpha.snapTo(1f)
            },
        ) {
            listOfNotNull(url, fallbackUrl)
                .distinct()
                .firstNotNullOfOrNull { candidate ->
                    NaviampCoverArtCache.image(candidate, targetSidePx, diagnosticLabel)?.let { candidate to it }
                }
        }
        // Tell the caller which candidate is on screen.
        currentOnImageLoaded?.invoke(loadedUrl)
        if (loadedImage == image) return@LaunchedEffect
        outgoingImage = image
        image = loadedImage
        if (outgoingImage == null) {
            incomingAlpha.snapTo(1f)
        } else {
            incomingAlpha.snapTo(0f)
            incomingAlpha.animateTo(1f, tween(CoverArtTransitionMillis))
            outgoingImage = null
        }
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(resolvedMediaArtworkCornerRadius(mediaKind, size, cornerRadius)))
            .background(colors.albumArtPlaceholder),
    ) {
        outgoingImage?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        image?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = incomingAlpha.value,
                modifier = Modifier.fillMaxSize().testTag("cover-art-image"),
            )
        }
    }
}

@Composable
fun NaviampExpandedMediaImage(
    url: String?,
    colors: NaviampColors,
    maxWidth: Dp,
    maxHeight: Dp,
    fallbackUrl: String? = null,
) {
    val targetSidePx = with(LocalDensity.current) {
        naviampCoverArtDecodeSidePx(maxOf(maxWidth.toPx(), maxHeight.toPx()))
    }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url, fallbackUrl, targetSidePx) {
        val candidates = listOfNotNull(url, fallbackUrl).distinct()
        if (candidates.isEmpty()) {
            image = null
            return@LaunchedEffect
        }
        image = OfflineSessionGate.loadAcrossReconnects(onMissing = { image = null }) {
            candidates.firstNotNullOfOrNull { candidate -> NaviampCoverArtCache.image(candidate, targetSidePx) }
        }
    }
    val imageWidth = image?.width?.takeIf { it > 0 } ?: 1
    val imageHeight = image?.height?.takeIf { it > 0 } ?: 1
    val scale = min(maxWidth.value / imageWidth, maxHeight.value / imageHeight)
    val placeholder = if (image == null) {
        Modifier.background(colors.albumArtPlaceholder)
    } else {
        Modifier
    }
    Box(
        modifier = Modifier
            .size((imageWidth * scale).dp, (imageHeight * scale).dp)
            .then(placeholder),
    ) {
        image?.let {
            Image(
                bitmap = it,
                contentDescription = stringResource(Res.string.misc2_enlarged_image),
                // The parent already has the bitmap's exact aspect ratio. FillBounds avoids
                // density/rounding differences exposing the placeholder as letterbox bars.
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun rememberNaviampCoverArtGradientColors(
    url: String?,
    colors: NaviampColors,
): List<Color> = rememberNaviampCoverArtPlayerColors(url, colors).gradientColors

@Composable
fun rememberNaviampCoverArtPlayerColors(
    url: String?,
    colors: NaviampColors,
): NaviampPlayerColors {
    var playerColors by remember(colors) {
        mutableStateOf(NaviampPlayerColors.fallback(colors))
    }
    LaunchedEffect(url, colors) {
        playerColors = if (url == null) {
            delay(CurrentMediaEmptyGraceMillis)
            NaviampPlayerColors.fallback(colors)
        } else {
            OfflineSessionGate.loadAcrossReconnects(
                onMissing = { playerColors = NaviampPlayerColors.fallback(colors) },
            ) { NaviampCoverArtCache.loadedPlayerColors(url, colors) }
        }
    }
    return playerColors
}

@Composable
internal fun PreloadNaviampNowPlayingArtwork(nowPlaying: NowPlayingUi?) {
    val upcomingUrls = remember(nowPlaying?.id, nowPlaying?.upNext) {
        nowPlaying?.upNext
            .orEmpty()
            .asSequence()
            .filter { it.id != nowPlaying?.id }
            .mapNotNull { it.coverArtUrl }
            .distinct()
            .take(2)
            .toList()
    }
    LaunchedEffect(upcomingUrls) {
        preloadNaviampCoverArt(upcomingUrls)
    }
}

internal suspend fun preloadNaviampCoverArt(urls: Iterable<String>) {
    urls.distinct().forEach { url -> NaviampCoverArtCache.image(url, MaxCoverArtSidePx) }
}

internal suspend fun naviampCoverArtPlayerColors(
    url: String,
    colors: NaviampColors = NaviampColors.Dark,
): NaviampPlayerColors = NaviampCoverArtCache.playerColors(url, colors)

internal fun resetNaviampCoverArtCache() = NaviampCoverArtCache.clear()

/** Loads an image through the shared artwork cache, keeping its alpha and aspect ratio. */
internal suspend fun naviampArtworkImage(url: String, targetSidePx: Int): ImageBitmap? =
    NaviampCoverArtCache.image(url, targetSidePx)

private object NaviampCoverArtCache {
    private const val MaxImages = 240
    private const val MaxPalettes = 240
    private const val MaxConcurrentLoads = 4
    private val images = NaviampArtworkMemoryCache<ImageBitmap>(64L * 1024 * 1024, MaxImages) { image ->
        val bytesPerPixel = when (image.config) {
            ImageBitmapConfig.Argb8888 -> 4
            ImageBitmapConfig.Rgb565 -> 2
            ImageBitmapConfig.Alpha8 -> 1
            else -> 8 // F16 and unknown native formats.
        }
        image.width.toLong() * image.height * bytesPerPixel
    }
    private val palettes = linkedMapOf<String, List<NaviampRgbSample>>()
    private val mutex = Mutex()
    private val loadPermits = Semaphore(MaxConcurrentLoads)
    private class PendingLoad(val lock: Mutex = Mutex(), var users: Int = 0)
    private val pendingLoads = mutableMapOf<String, PendingLoad>()

    suspend fun image(url: String, targetSidePx: Int, diagnosticLabel: String? = null): ImageBitmap? {
        val cacheKey = "$url#$targetSidePx"
        mutex.withLock { touchImage(cacheKey) }?.let { return it }
        // Join identical requests before taking a network/decode slot. A cancelled, off-screen
        // owner releases its lock so a still-visible waiter can finish the request itself.
        val pending = mutex.withLock {
            pendingLoads.getOrPut(cacheKey) { PendingLoad() }.also { it.users++ }
        }
        try {
            return pending.lock.withLock {
                mutex.withLock { touchImage(cacheKey) }?.let { return@withLock it }
                loadPermits.withPermit {
                    val decoded = withContext(Dispatchers.Default) {
                        try {
                            platformCoverArtBytes(url)
                                ?.takeIf { it.isNotEmpty() }
                                ?.let { bytes ->
                                    val image = decodePlatformCoverArt(bytes, targetSidePx) ?: run {
                                        logArtworkDecodeFailure(targetSidePx, diagnosticLabel, null)
                                        return@let null
                                    }
                                    // Palette input has a fixed resolution, independent of which
                                    // thumbnail or player cover won the loading race.
                                    val samples = mutex.withLock { palettes[url] } ?:
                                        if (targetSidePx == PaletteCoverArtSidePx) image.rgbSamples else
                                            decodePlatformCoverArt(bytes, PaletteCoverArtSidePx)?.rgbSamples ?: image.rgbSamples
                                    image.copy(rgbSamples = samples)
                                }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            logArtworkDecodeFailure(targetSidePx, diagnosticLabel, failure)
                            null
                        }
                    } ?: return@withPermit null
                    mutex.withLock {
                        images.put(cacheKey, decoded.image)
                        putBounded(palettes, url, decoded.rgbSamples, MaxPalettes)
                    }
                    decoded.image
                }
            }
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    if (--pending.users == 0) pendingLoads.remove(cacheKey)
                }
            }
        }
    }

    private fun touchImage(key: String): ImageBitmap? = images[key]

    suspend fun playerColors(url: String, colors: NaviampColors): NaviampPlayerColors =
        loadedPlayerColors(url, colors) ?: NaviampPlayerColors.fallback(colors)

    /** Null when the cover could not be loaded; a loaded cover without a usable palette gets the fallback. */
    suspend fun loadedPlayerColors(url: String, colors: NaviampColors): NaviampPlayerColors? {
        if (mutex.withLock { palettes[url] } == null) image(url, PaletteCoverArtSidePx)
        val samples = mutex.withLock { palettes[url] } ?: return null
        return naviampAlbumPalette(samples)?.let { NaviampPlayerColors.from(it, colors) }
            ?: NaviampPlayerColors.fallback(colors)
    }

    fun clear() {
        images.clear()
        palettes.clear()
    }

    private fun <T> putBounded(map: MutableMap<String, T>, key: String, value: T, maximum: Int) {
        map.remove(key)
        map[key] = value
        while (map.size > maximum) map.remove(map.keys.first())
    }
}

private const val CoverArtTransitionMillis = 280
private const val CurrentMediaEmptyGraceMillis = 750L

private const val MinCoverArtSidePx = 128
private val MaxCoverArtSidePx = app.naviamp.domain.provider.CoverArtSize.Hero.pixels
private const val PaletteCoverArtSidePx = 128

internal fun naviampCoverArtDecodeSidePx(requestedPixels: Float): Int =
    ceil(requestedPixels).toInt().coerceIn(MinCoverArtSidePx, MaxCoverArtSidePx)

/** The item title is music metadata (filtered); the cover URL is never logged. */
internal fun logArtworkDecodeFailure(targetSidePx: Int, title: String?, failure: Throwable?) {
    app.naviamp.domain.diagnostics.NaviampLog.warn(
        "artwork.decode.failed",
        *listOfNotNull(
            "px" to app.naviamp.domain.diagnostics.NaviampLogField.Count(targetSidePx.toLong()),
            title?.let { "title" to app.naviamp.domain.diagnostics.NaviampLogField.MusicText(it) },
        ).toTypedArray(),
        "code" to app.naviamp.domain.diagnostics.NaviampLogField.Code(
            app.naviamp.domain.diagnostics.NaviampDiagnosticCode.ArtworkDecodeFailed,
        ),
        throwable = failure,
    )
}
