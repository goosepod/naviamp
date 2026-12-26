package app.naviamp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import kotlin.jvm.JvmName
import kotlin.math.roundToLong
import kotlin.time.TimeMark
import kotlinx.coroutines.delay

/**
 * Shared sRGB pixels and motion; hosts only present these declarative layers. Coordinates are pixels
 * measured from the window content's top-left, including when a native parent changes size.
 * Native decoding must preserve these pixel values and alpha semantics. Display color matching
 * belongs to the native presentation boundary, including its choice of premultiplied storage.
 */
internal data class NaviampRasterLayer(
    val image: ImageBitmap,
    val origin: Offset = Offset.Zero,
    val translation: NaviampLayerMotion? = null,
    val reveal: Float = 1f,
    val revealMotion: NaviampLayerMotion? = null,
    val clipFromStart: Boolean = false,
    /** When [revealMotion], [offsetYMotion] and [opacityMotion] began, if not at presentation. */
    val revealStarted: TimeMark? = null,
    /**
     * Vertical displacement in pixels, down positive, and opacity of the layer's pixels. Only a
     * presenter with [NaviampRasterPresenter.presentsVerticalMotion] or
     * [NaviampRasterPresenter.presentsOpacity] carries each out; shared owners must not submit
     * one to any other.
     */
    val offsetY: Float = 0f,
    val offsetYMotion: NaviampLayerMotion? = null,
    val opacity: Float = 1f,
    val opacityMotion: NaviampLayerMotion? = null,
)

internal fun NaviampRasterLayer.forPresentation(): NaviampRasterLayer {
    val elapsed = revealStarted?.elapsedNow()?.inWholeMilliseconds ?: return this
    if (revealMotion == null && offsetYMotion == null && opacityMotion == null) return this
    return copy(
        reveal = revealMotion?.valueAt(elapsed) ?: reveal, revealMotion = revealMotion?.remainingAfter(elapsed),
        offsetY = offsetYMotion?.valueAt(elapsed) ?: offsetY, offsetYMotion = offsetYMotion?.remainingAfter(elapsed),
        opacity = opacityMotion?.valueAt(elapsed) ?: opacity, opacityMotion = opacityMotion?.remainingAfter(elapsed),
        revealStarted = null,
    )
}

/** Vertical motion is carried out in quarter pixels and opacity in 64 levels; finer changes draw nothing new. */
internal fun naviampOffsetYStep(value: Float): Long = (value * 4f).roundToLong()
internal fun naviampOpacityStep(value: Float): Long = (value.coerceIn(0f, 1f) * 64f).roundToLong()

internal interface NaviampRasterPresenter {
    /** True only when native pixels are intrinsically below the host's owned popup windows. */
    val contentBelowOwnedWindows: Boolean get() = false
    /** True when layers' [NaviampRasterLayer.offsetY] is carried out. */
    val presentsVerticalMotion: Boolean get() = false
    /** True when layers' [NaviampRasterLayer.opacity] is carried out. */
    val presentsOpacity: Boolean get() = false
    /**
     * False when a layer's transparent pixels hide the layers under it instead of showing them, as
     * with stacked native windows. Shared owners then submit only layers that are complete alone.
     */
    val blendsOverlappingLayers: Boolean get() = true
    fun create(): NaviampRasterRegion
    /** Optional native anchor hosted at the shared region's layout position. */
    @Composable fun Content(region: NaviampRasterRegion) {}
}

internal interface NaviampRasterRegion {
    /** True when native presentation prepares changes that must be committed in a drawing pass. */
    val requiresDrawSynchronization: Boolean get() = false
    /**
     * Bounds and clipping are in window pixels, including a non-zero window origin.
     * Adapters translate these into their native parent coordinate system and own the layers
     * they mutate; a host-owned parent is only an attachment point.
     */
    fun present(layers: List<NaviampRasterLayer>, bounds: Rect, clip: Rect, cornerRadius: Float): Boolean
    /**
     * Reposition the most recently presented layers without changing pixels, size or motion.
     * The shared owner calls this only when content, sizes and the bounds-to-clip offset are
     * unchanged. Return false to request a complete [present].
     */
    fun move(bounds: Rect, clip: Rect): Boolean = false
    /**
     * Notify the shared owner after native attachment commits. This also requests one parent
     * refresh when attachment changes its presentation, even if [present] already returned true.
     */
    fun whenReady(callback: () -> Unit) {}
    /** Commit prepared native changes; only drawing-dependent regions defer this to a draw pass. */
    fun synchronizeDraw() {}
    /**
     * Take the presented pixels off screen, keeping nothing visible of the region. The shared owner
     * calls this once when the region leaves the visible window (for example scrolled out of its
     * clipping parent); a later [present] shows it again.
     */
    fun hide()
    fun setOpacity(opacity: Float) {}
    fun translationX(layerIndex: Int): Float? = null
    fun close()
}

internal val LocalNaviampRasterPresenter = staticCompositionLocalOf<NaviampRasterPresenter?> { null }
internal val LocalNaviampRasterOpacity = staticCompositionLocalOf<(() -> Float)?> { null }
internal val LocalNaviampAnimationVisible = staticCompositionLocalOf { true }
private val LocalNaviampWindowVisible = staticCompositionLocalOf { true }

internal class NaviampRasterPosition {
    var translationX: () -> Float = { 0f }
}

private data class RasterSubmission(
    val layers: List<NaviampRasterLayer>, val bounds: Rect, val clip: Rect, val cornerRadius: Float,
)

/** True when [next] only translates this submission, so presented pixels and motion still apply. */
private fun RasterSubmission.isTranslatedTo(next: RasterSubmission): Boolean =
    layers == next.layers && cornerRadius == next.cornerRadius &&
        bounds.size == next.bounds.size && clip.size == next.clip.size &&
        next.bounds.topLeft - bounds.topLeft == next.clip.topLeft - clip.topLeft
private class RasterSubmissionState {
    var latest: RasterSubmission? = null
    /** Nothing is on screen until the first presentation, so there is nothing to hide yet. */
    var hidden = true
    var fallbackRevealOffsets = emptyList<Long>()
}
private class RasterContentState {
    var layers: List<NaviampRasterLayer> = emptyList()
    /** The source and value already rendered during the first composition, until first collected. */
    var initial: Pair<Any?, Any?>? = null
}

/** Read changing shared values without subscribing the surrounding composition to them. */
internal class NaviampRasterContent<T>(val value: () -> T, val render: (T) -> List<NaviampRasterLayer>)

/** Compose retains all input/semantics. Presentation effects never install an input surface. */
@Composable
internal fun NaviampAnimatedRaster(layers: List<NaviampRasterLayer>, modifier: Modifier, cornerRadius: Float = 0f, position: NaviampRasterPosition? = null) {
    val content = remember(layers) { NaviampRasterContent({ layers }, { it }) }
    NaviampAnimatedRaster(content, modifier, cornerRadius, position)
}

/**
 * [onPresented] reports whether the native presenter, rather than the shared fallback, shows the layers.
 * With [fallback] false nothing is drawn in the window while the presenter declines: the caller
 * then draws the same layers itself, once.
 */
@Composable
internal fun <T> NaviampAnimatedRaster(
    content: NaviampRasterContent<T>, modifier: Modifier, cornerRadius: Float = 0f, position: NaviampRasterPosition? = null,
    onPresented: ((Boolean) -> Unit)? = null,
    fallback: Boolean = true,
) {
    val visible = LocalNaviampAnimationVisible.current
    val windowVisible = LocalNaviampWindowVisible.current
    val presenter = LocalNaviampRasterPresenter.current.takeIf { visible }
    val region = remember(presenter) { presenter?.create() }
    val opacity by rememberUpdatedState(LocalNaviampRasterOpacity.current)
    LaunchedEffect(region) {
        if (region != null) snapshotFlow { opacity?.invoke() ?: 1f }.collect(region::setOpacity)
    }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    var clip by remember { mutableStateOf(Rect.Zero) }
    var presented by remember(region) { mutableStateOf(false) }
    val currentOnPresented by rememberUpdatedState(onPresented)
    LaunchedEffect(region) { snapshotFlow { presented }.collect { currentOnPresented?.invoke(it) } }
    var elapsed by remember { mutableLongStateOf(0L) }
    // Pixels belong to the shared component, so changing its native binding must not discard
    // the content needed by the very first fallback frame (for example when opening a popup).
    // They are rendered with the first composition: a component that appears in place of other
    // drawing must not leave its first frame empty.
    val rasterContent = remember {
        RasterContentState().also { state ->
            Snapshot.withoutReadObservation {
                val value = content.value()
                state.layers = content.render(value)
                state.initial = content to value
            }
        }
    }
    val submission = remember(region) { RasterSubmissionState() }
    var readyRevision by remember(region) { mutableIntStateOf(0) }
    var drawRevision by remember(region) { mutableIntStateOf(0) }
    var fallbackRevision by remember(region) { mutableIntStateOf(0) }
    val currentContent by rememberUpdatedState(content)
    SideEffect { position?.translationX = {
        if (presented) region?.translationX(0) ?: 0f else rasterContent.layers.firstOrNull()?.translation?.valueAt(elapsed) ?: 0f
    } }
    val submit by rememberUpdatedState {
        val next = RasterSubmission(rasterContent.layers, bounds, clip, cornerRadius)
        val previous = submission.latest
        if (previous != next) {
            submission.latest = next
            // Moving unchanged pixels (for example a TV pixel shift) must not re-decode them or
            // restart native motion.
            if (naviampRasterOffScreen(bounds, clip)) {
                // Nothing of the region is visible; native pixels must not stay at their last place.
                if (!submission.hidden) region?.hide()
                submission.hidden = true
                presented = false
            } else {
                submission.hidden = false
                val moved = presented && previous?.isTranslatedTo(next) == true && region?.move(bounds, clip) == true
                if (!moved) presented = region?.present(rasterContent.layers.map { it.forPresentation() }, bounds, clip, cornerRadius) == true
            }
            if (region?.requiresDrawSynchronization == true) drawRevision++
            else region?.synchronizeDraw()
            if (!presented) {
                elapsed = 0L
                submission.fallbackRevealOffsets = rasterContent.layers.map { it.revealStarted?.elapsedNow()?.inWholeMilliseconds ?: 0L }
                fallbackRevision++
            }
        }
    }
    DisposableEffect(region) {
        region?.whenReady { submission.latest = null; submit(); readyRevision++ }
        onDispose { region?.close() }
    }
    SideEffect { submit() }
    LaunchedEffect(Unit) {
        snapshotFlow { currentContent.let { it to it.value() } }.collect { (source, value) ->
            // Rasterization happens outside snapshotFlow's read-only snapshot. Native updates
            // do not change composition/drawing state unless a fallback or deferred commit needs it.
            val initial = rasterContent.initial
            rasterContent.initial = null
            if (initial != null && initial.first === source && initial.second == value) return@collect
            rasterContent.layers = source.render(value)
            submit()
        }
    }
    val presentationModifier = remember(region) { Modifier.onGloballyPositioned {
        bounds = Rect(it.positionInWindow(), androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))
        clip = it.boundsInWindow()
        // Layout must reach the presenter before this frame is drawn, not via a later coroutine.
        submit()
    }.drawWithContent {
        // A native surface may become ready without changing pixels or layout.
        readyRevision
        drawRevision
        // An immediate native update needs no parent repaint. Keep the callback stable and
        // avoid observing its changing submission closure as drawing state. Deferred native
        // backends explicitly request the drawing pass needed to commit their changes.
        Snapshot.withoutReadObservation {
            submit()
            region?.synchronizeDraw()
        }
        drawContent()
    } }
    Box(modifier.then(presentationModifier)) {
        if (region != null) presenter?.Content(region)
        if (fallback && !presented && windowVisible) {
            LaunchedEffect(fallbackRevision, visible, clip.isEmpty) {
                if (!visible || clip.isEmpty) return@LaunchedEffect
                val motions = rasterContent.layers.flatMap {
                    listOfNotNull(it.translation, it.revealMotion, it.offsetYMotion, it.opacityMotion)
                }
                if (motions.isEmpty()) return@LaunchedEffect
                val start = withFrameNanos { it }
                var now = 0L
                while (true) {
                    // Redraw the window only when the fallback's drawn pixels change. A slow
                    // progress reveal reaches its next pixel about once a second, not every frame.
                    val next = naviampFallbackNextDrawMillis(rasterContent.layers,
                        submission.fallbackRevealOffsets, now, bounds.width) ?: break
                    if (next > now) delay(next - now)
                    now = withFrameNanos { (it - start) / 1_000_000L }
                    elapsed = now
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                fallbackRevision
                val frameElapsed = elapsed
                rasterContent.layers.forEachIndexed { index, layer ->
                    val sinceStarted = frameElapsed + submission.fallbackRevealOffsets.getOrElse(index) { 0L }
                    val fraction = layer.revealMotion?.valueAt(sinceStarted) ?: layer.reveal
                    val edge = naviampRevealEdge(fraction, size.width)
                    val offsetY = naviampOffsetYStep(layer.offsetYMotion?.valueAt(sinceStarted) ?: layer.offsetY) / 4f
                    val opacity = naviampOpacityStep(layer.opacityMotion?.valueAt(sinceStarted) ?: layer.opacity) / 64f
                    clipRect(left = if (layer.clipFromStart) edge else 0f,
                        right = if (layer.clipFromStart) size.width else edge) {
                        drawImage(layer.image, alpha = opacity,
                            topLeft = layer.origin + Offset(layer.translation?.valueAt(frameElapsed) ?: 0f, offsetY))
                    }
                }
            }
        }
    }
}

/** True when no part of a region is inside the window, such as when it is scrolled out of its clip. */
internal fun naviampRasterOffScreen(bounds: Rect, clip: Rect): Boolean = bounds.isEmpty || clip.isEmpty

/** Visibility policy stays shared; native hosts publish only window/overlay facts. */
@Composable
internal fun NaviampRasterEnvironment(
    presenter: NaviampRasterPresenter?, windowVisible: Boolean, overlayVisible: Boolean,
    content: @Composable () -> Unit,
) = NaviampRasterEnvironment(presenter, windowVisible, overlayVisible, false, content)

@Composable
internal fun NaviampRasterEnvironment(
    presenter: NaviampRasterPresenter?, windowVisible: Boolean, overlayVisible: Boolean,
    popupsInOwnedWindows: Boolean,
    content: @Composable () -> Unit,
) {
    val popups = remember { NaviampPopupRegistry() }
    CompositionLocalProvider(
        LocalNaviampPopupRegistry provides popups,
        LocalNaviampWindowVisible provides windowVisible,
        LocalNaviampOwnedPopupWindows provides popupsInOwnedWindows,
        // Same-canvas overlays require the shared fallback. Owned popup windows intrinsically
        // stack above native pixels and draw their own scrim, so the original scene can continue.
        LocalNaviampRasterPresenter provides presenter.takeUnless { popups.visible && !popupsInOwnedWindows },
        LocalNaviampAnimationVisible provides (windowVisible && (!overlayVisible || presenter?.contentBelowOwnedWindows == true)),
        content = content,
    )
}

/**
 * Fallback reveal edges move in whole-pixel steps, like the native Linux compositor regions,
 * so a slow progress reveal repaints the window only when its edge reaches the next pixel.
 */
internal fun naviampRevealEdge(fraction: Float, widthPixels: Float): Float = naviampRevealStep(fraction, widthPixels).toFloat()

internal fun naviampRevealStep(fraction: Float, widthPixels: Float): Long = (fraction * widthPixels).roundToLong()

/**
 * Elapsed time of the next fallback frame whose pixels differ from the current one, or null when
 * every motion has finished. Translations (such as a marquee) move every frame; reveals only when
 * their drawn edge reaches the next step.
 */
internal fun naviampFallbackNextDrawMillis(
    layers: List<NaviampRasterLayer>, revealOffsets: List<Long>, elapsedMillis: Long, widthPixels: Float,
): Long? = naviampFallbackNextDrawMillis(
    layers.map { NaviampFallbackLayerMotion(it.translation, it.revealMotion, it.offsetYMotion, it.opacityMotion) },
    revealOffsets, elapsedMillis, widthPixels,
)

/** The motions of one fallback layer; the schedule depends on nothing else about the layer. */
internal data class NaviampFallbackLayerMotion(
    val translation: NaviampLayerMotion? = null,
    val reveal: NaviampLayerMotion? = null,
    val offsetY: NaviampLayerMotion? = null,
    val opacity: NaviampLayerMotion? = null,
)

@JvmName("naviampFallbackNextDrawMillisForMotions")
internal fun naviampFallbackNextDrawMillis(
    motions: List<NaviampFallbackLayerMotion>, revealOffsets: List<Long>, elapsedMillis: Long, widthPixels: Float,
): Long? = motions.withIndex().mapNotNull { (index, layer) ->
    val translation = layer.translation?.takeIf { it.repeat || elapsedMillis < it.durationMillis }
    if (translation != null) return@mapNotNull elapsedMillis
    val offset = revealOffsets.getOrElse(index) { 0L }
    listOfNotNull(
        layer.reveal?.nextQuantizedChangeMillis(elapsedMillis + offset) { naviampRevealStep(it, widthPixels) },
        layer.offsetY?.nextQuantizedChangeMillis(elapsedMillis + offset, ::naviampOffsetYStep),
        layer.opacity?.nextQuantizedChangeMillis(elapsedMillis + offset, ::naviampOpacityStep),
    ).minOrNull()?.minus(offset)
}.minOrNull()
