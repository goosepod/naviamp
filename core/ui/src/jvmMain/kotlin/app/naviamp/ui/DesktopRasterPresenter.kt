package app.naviamp.ui

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.window.WindowState
import java.awt.AWTEvent
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.AWTEventListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.JWindow
import org.jetbrains.skia.Image
import org.jetbrains.skia.RRect
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.GraphicsApi
import org.jetbrains.skiko.SkikoRenderDelegate

/** Compose Desktop owns native popup windows; Core owns their geometry and overlay behavior. */
fun configureNaviampDesktopRasterLayers() {
    if (System.getProperty("compose.layers.type") == null) {
        System.setProperty("compose.layers.type", "WINDOW")
    }
}

/** AWT publishes visibility/owned-window facts; shared UI owns motion and fallback behavior. */
@Composable
fun NaviampDesktopRasterHost(window: Window, windowState: WindowState, content: @Composable () -> Unit) {
    val presentation = remember(window) { NaviampSurfacePresentation() }
    val presenter = remember(window) {
        configureNaviampDesktopPopupRenderer(window)
        val os = System.getProperty("os.name")
        val forceSkia = System.getenv("NAVIAMP_RASTER_FORCE_SKIA") == "true"
        // A forced-Skia diagnostic run must not search for or load any native raster library.
        val probeNative = !forceSkia
        val facts = NaviampDesktopRasterFacts(
            operatingSystem = os,
            environment = mapOf(
                "WAYLAND_DISPLAY" to System.getenv("WAYLAND_DISPLAY"),
                "XDG_SESSION_TYPE" to System.getenv("XDG_SESSION_TYPE"),
                "XDG_CURRENT_DESKTOP" to System.getenv("XDG_CURRENT_DESKTOP"),
            ),
            forceSkia = forceSkia,
            macLayerAvailable = probeNative && os.contains("Mac") && NativeMetalVisualizerHost.libraryAvailable(),
            windowsOverlayAvailable = probeNative && os.startsWith("Windows") &&
                NativeOpenGlVisualizerHost.libraryAvailable(),
            linuxX11OverlayAvailable = probeNative && os.contains("Linux") && LinuxRasterPresenter.libraryAvailable(),
        )
        when (naviampDesktopRasterBackend(facts)) {
            NaviampDesktopRasterBackend.MacLayer -> MacRasterPresenter(window)
            NaviampDesktopRasterBackend.Skia -> DesktopSkiaRasterPresenter(window)
            NaviampDesktopRasterBackend.WindowsOverlay -> WindowsRasterPresenter(window)
            NaviampDesktopRasterBackend.LinuxX11Overlay -> LinuxRasterPresenter(window)
            NaviampDesktopRasterBackend.LinuxManagedX11Overlay ->
                LinuxRasterPresenter(window, LinuxRasterAttachment.Transient)
            NaviampDesktopRasterBackend.LinuxGroupedX11Overlay ->
                LinuxRasterPresenter(window, LinuxRasterAttachment.GroupHub)
            NaviampDesktopRasterBackend.SharedFallback -> null
        }
    }
    var visible by remember(window) { mutableStateOf(window.isShowing) }
    var overlay by remember(window) { mutableStateOf(false) }
    SideEffect {
        if (presentation.contentAttached(window.isShowing && !windowState.isMinimized)) {
            requestNaviampDesktopSurfaceFrame(window)
        }
    }
    DisposableEffect(window) {
        fun update() {
            visible = window.isShowing
            if (presentation.visibilityChanged(visible && !windowState.isMinimized)) {
                requestNaviampDesktopSurfaceFrame(window)
            }
            fun hasOverlay(owner: Window): Boolean = owner.ownedWindows.any {
                it.name != RasterOverlayWindowName && (it.isShowing || hasOverlay(it))
            }
            overlay = hasOverlay(window)
            (presenter as? DesktopSkiaRasterPresenter)?.reposition()
            (presenter as? LinuxRasterPresenter)?.reposition()
        }
        val listener = AWTEventListener { event ->
            val source = event.source as? Component
            if (source is Window || source == window) EventQueue.invokeLater {
                update()
            }
        }
        Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.WINDOW_EVENT_MASK or
            AWTEvent.WINDOW_STATE_EVENT_MASK or AWTEvent.WINDOW_FOCUS_EVENT_MASK or AWTEvent.COMPONENT_EVENT_MASK)
        update()
        onDispose { Toolkit.getDefaultToolkit().removeAWTEventListener(listener) }
    }
    // AWT does not always emit a deiconify event for programmatic Frame state changes.
    // Compose Desktop's native WindowState reports those transitions as well as WM input.
    val dialogSurface = remember(window) { DesktopOwnedDialogSurface(window) }
    androidx.compose.runtime.CompositionLocalProvider(LocalNaviampOwnedDialogSurface provides dialogSurface) {
        NaviampRasterEnvironment(presenter, visible && !windowState.isMinimized, overlay,
            System.getProperty("compose.layers.type") == "WINDOW", content)
    }
}

/** AWT peer visibility and Skiko's native frame queue must be observed after the current commit. */
private fun requestNaviampDesktopSurfaceFrame(window: Window) {
    EventQueue.invokeLater {
        if (window.isDisplayable && window.isShowing) findSkiaLayer(window)?.needRedraw()
    }
}

/** Native Skiko/AWT boundary: the primary layer already captured its hardware renderer.
 * Select the default for future transparent window constructors; never switch a live surface. */
internal fun configureNaviampDesktopPopupRenderer(window: Window,
    requestedApi: String? = System.getProperty("naviamp.desktop.popupRenderApi")) {
    val requested = requestedApi?.trim()
        ?.takeUnless { it.isEmpty() || it.equals("DEFAULT", ignoreCase = true) } ?: return
    require(EventQueue.isDispatchThread()) { "Popup renderer initialization requires the AWT event thread" }
    require(window.owner == null && window.isOpaque) { "Popup renderer initialization requires the primary AWT window" }
    checkNotNull(findSkiaLayer(window)) { "Primary Skiko layer is unavailable" }
    System.setProperty("skiko.renderApi", GraphicsApi.valueOf(requested).name)
}

/** Windows and Linux isolate animation in small transparent Skia hardware surfaces. */
private class DesktopSkiaRasterPresenter(private val window: Window) : NaviampRasterPresenter {
    override val contentBelowOwnedWindows = true
    override val presentsVerticalMotion = true
    override val presentsOpacity = true
    private val regions = mutableSetOf<DesktopSkiaRasterRegion>()
    override fun create(): NaviampRasterRegion = DesktopSkiaRasterRegion(window) { regions.remove(it) }.also(regions::add)
    fun reposition() = regions.forEach(DesktopSkiaRasterRegion::reposition)
}

private class DesktopSkiaRasterRegion(
    private val window: Window,
    private val removed: (DesktopSkiaRasterRegion) -> Unit,
) : NaviampRasterRegion {
    private data class Layer(val image: Image, val spec: NaviampRasterLayer)
    private data class Scene(
        val layers: List<Layer>, val originX: Float, val originY: Float, val viewportWidth: Float,
        val cornerRadius: Float, val startedAtNanos: Long,
    )

    @Volatile private var scene: Scene? = null
    private var clip = Rect.Zero
    private var scale = 1f
    private val surface = SkiaLayer().apply {
        transparency = true
        background = Color(0, 0, 0, 0)
        isFocusable = false
    }
    private val overlay = JWindow(window).apply {
        name = RasterOverlayWindowName
        background = Color(0, 0, 0, 0)
        focusableWindowState = false
        contentPane.layout = BorderLayout()
        contentPane.add(surface, BorderLayout.CENTER)
    }

    init {
        surface.renderDelegate = object : SkikoRenderDelegate {
            override fun onRender(canvas: org.jetbrains.skia.Canvas, width: Int, height: Int, nanoTime: Long) {
                canvas.clear(0x00000000)
                val current = scene ?: return
                val elapsed = (nanoTime - current.startedAtNanos) / 1_000_000L
                canvas.save()
                if (current.cornerRadius > 0f) {
                    canvas.clipRRect(RRect.makeXYWH(0f, 0f, width.toFloat(), height.toFloat(),
                        current.cornerRadius, current.cornerRadius), true)
                }
                var animateAgain = false
                current.layers.forEach { layer ->
                    val spec = layer.spec
                    val reveal = spec.revealMotion?.valueAt(elapsed) ?: spec.reveal
                    val edge = current.originX + current.viewportWidth * reveal
                    canvas.save()
                    canvas.clipRect(org.jetbrains.skia.Rect.makeLTRB(
                        if (spec.clipFromStart) edge else 0f, 0f,
                        if (spec.clipFromStart) width.toFloat() else edge, height.toFloat(),
                    ))
                    val opacity = spec.opacityMotion?.valueAt(elapsed) ?: spec.opacity
                    val paint = if (opacity >= 1f) null else
                        org.jetbrains.skia.Paint().apply { alpha = (opacity.coerceIn(0f, 1f) * 255).toInt() }
                    canvas.drawImage(layer.image,
                        current.originX + spec.origin.x + (spec.translation?.valueAt(elapsed) ?: 0f),
                        current.originY + spec.origin.y + (spec.offsetYMotion?.valueAt(elapsed) ?: spec.offsetY), paint)
                    paint?.close()
                    canvas.restore()
                    animateAgain = animateAgain || listOfNotNull(
                        spec.translation ?: spec.revealMotion, spec.offsetYMotion, spec.opacityMotion,
                    ).any { it.repeat || elapsed < it.durationMillis }
                }
                canvas.restore()
                if (animateAgain) surface.needRender()
            }
        }
        val forwarding = object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) = forward(event)
            override fun mouseReleased(event: MouseEvent) = forward(event)
            override fun mouseClicked(event: MouseEvent) = forward(event)
            override fun mouseMoved(event: MouseEvent) = forward(event)
            override fun mouseDragged(event: MouseEvent) = forward(event)
            override fun mouseWheelMoved(event: MouseWheelEvent) = forward(event)
        }
        listOf(surface, surface.canvas).forEach {
            it.addMouseListener(forwarding)
            it.addMouseMotionListener(forwarding)
            it.addMouseWheelListener(forwarding)
        }
    }

    override fun present(layers: List<NaviampRasterLayer>, bounds: Rect, clip: Rect, cornerRadius: Float): Boolean {
        val parent = findSkiaLayer(window) ?: return false
        if (!window.isShowing || bounds.isEmpty || clip.isEmpty) return false
        scale = parent.contentScale.coerceAtLeast(1f)
        this.clip = clip
        reposition()
        scene = Scene(
            layers.map { Layer(Image.makeFromBitmap(it.image.asSkiaBitmap()), it) },
            bounds.left - clip.left, bounds.top - clip.top, bounds.width, cornerRadius, System.nanoTime(),
        )
        overlay.isVisible = true
        surface.needRender()
        return true
    }

    override fun translationX(layerIndex: Int): Float? {
        val current = scene ?: return null
        val motion = current.layers.getOrNull(layerIndex)?.spec?.translation ?: return 0f
        return motion.valueAt((System.nanoTime() - current.startedAtNanos) / 1_000_000L)
    }

    override fun hide() {
        scene = null
        overlay.isVisible = false
    }

    override fun close() {
        scene = null
        overlay.dispose()
        surface.dispose()
        removed(this)
    }

    fun reposition() {
        if (!window.isShowing || clip.isEmpty) return
        val location = window.locationOnScreen
        val nextBounds = java.awt.Rectangle(
            location.x + window.insets.left + (clip.left / scale).toInt(),
            location.y + window.insets.top + (clip.top / scale).toInt(),
            (clip.width / scale).toInt().coerceAtLeast(1),
            (clip.height / scale).toInt().coerceAtLeast(1),
        )
        if (overlay.bounds != nextBounds) overlay.bounds = nextBounds
    }

    private fun forward(event: MouseEvent) {
        val target = findSkiaLayer(window) ?: return
        val screen = event.locationOnScreen
        val targetScreen = target.locationOnScreen
        val x = screen.x - targetScreen.x
        val y = screen.y - targetScreen.y
        val forwarded = if (event is MouseWheelEvent) MouseWheelEvent(target, event.id, event.`when`,
            event.modifiersEx, x, y, event.xOnScreen, event.yOnScreen, event.clickCount,
            event.isPopupTrigger, event.scrollType, event.scrollAmount, event.wheelRotation,
            event.preciseWheelRotation) else MouseEvent(target, event.id, event.`when`, event.modifiersEx,
            x, y, event.xOnScreen, event.yOnScreen, event.clickCount, event.isPopupTrigger, event.button)
        target.dispatchEvent(forwarded)
    }
}

internal const val RasterOverlayWindowName = "naviamp-raster-overlay"

/** Only the JAWT/CALayer lifetime and image/JNI type conversions live here. */
private class MacRasterPresenter(private val window: Window) : NaviampRasterPresenter {
    // CALayers attached to the main AWT window remain below owned AppKit popup windows.
    override val contentBelowOwnedWindows = true
    override val presentsVerticalMotion = true
    override val presentsOpacity = true
    override fun create(): NaviampRasterRegion = object : NaviampRasterRegion {
        var handle = 0L
        var cachedImages = emptyList<ImageBitmap>()
        var encoded = emptyArray<ByteArray>()
        var presentedLayers = emptyList<NaviampRasterLayer>()
        var startedAtNanos = 0L

        override fun present(layers: List<NaviampRasterLayer>, bounds: Rect, clip: Rect, cornerRadius: Float): Boolean {
            val layer = findSkiaLayer(window) ?: return false
            return try {
                if (handle == 0L) handle = DesktopRasterNative.create(layer.canvas)
                if (handle == 0L) {
                    if (System.getenv("NAVIAMP_RASTER_DIAGNOSTICS") == "true") println("NaviampRaster native surface not attached")
                    return false
                }
                val images = layers.map { it.image }
                if (images != cachedImages) {
                    encoded = images.map { bitmap ->
                        Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image -> image.encodeToData()!!.use { it.bytes } }
                    }.toTypedArray()
                    cachedImages = images
                }
                val motions = layers.map { it.translation ?: it.revealMotion }
                val accepted = DesktopRasterNative.presentNormalized(handle,
                    doubleArrayOf(bounds.left.toDouble(), bounds.top.toDouble(), clip.left.toDouble(), clip.top.toDouble(),
                        clip.width.toDouble(), clip.height.toDouble(), cornerRadius.toDouble(), layer.contentScale.toDouble(),
                        bounds.width.toDouble(), bounds.height.toDouble()), encoded,
                    layers.map { doubleArrayOf(it.origin.x.toDouble(), it.origin.y.toDouble(), it.image.width.toDouble(),
                        it.image.height.toDouble(), it.reveal.toDouble(), if (it.clipFromStart) 1.0 else 0.0) }.toTypedArray(),
                    motions.map { motion -> motion?.values?.map(Float::toDouble)?.toDoubleArray() ?: doubleArrayOf() }.toTypedArray(),
                    motions.map { motion -> motion?.timesMillis?.map { it.toDouble() / motion.durationMillis }?.toDoubleArray() ?: doubleArrayOf() }.toTypedArray(),
                    motions.map { (it?.durationMillis ?: 1L) / 1000.0 }.toDoubleArray(),
                    layers.map { if (it.translation != null || (it.revealMotion == null && it.reveal == 1f && !it.clipFromStart)) 0 else 1 }.toIntArray(),
                    motions.map { it?.repeat ?: false }.toBooleanArray(),
                    // Per layer: vertical offset, opacity, then each one's timeline as duration in
                    // seconds, point count, values and normalized times.
                    layers.map { layer ->
                        fun timeline(motion: NaviampLayerMotion?) = if (motion == null) listOf(0.0, 0.0) else
                            listOf(motion.durationMillis / 1000.0, motion.values.size.toDouble()) +
                                motion.values.map(Float::toDouble) +
                                motion.timesMillis.map { it.toDouble() / motion.durationMillis }
                        (listOf(layer.offsetY.toDouble(), layer.opacity.toDouble()) +
                            timeline(layer.offsetYMotion) + timeline(layer.opacityMotion)).toDoubleArray()
                    }.toTypedArray())
                if (!accepted) { close(); return false }
                presentedLayers = layers
                startedAtNanos = System.nanoTime()
                true
            } catch (failure: UnsatisfiedLinkError) {
                if (System.getenv("NAVIAMP_RASTER_DIAGNOSTICS") == "true") println("NaviampRaster native linkage: ${failure.message}")
                close()
                false
            }
        }

        override fun translationX(layerIndex: Int): Float? {
            if (handle == 0L) return null
            val motion = presentedLayers.getOrNull(layerIndex)?.translation ?: return 0f
            return motion.valueAt((System.nanoTime() - startedAtNanos) / 1_000_000L)
        }

        // Releasing the CALayer is the only way to take its pixels off screen.
        override fun hide() = close()

        override fun close() {
            if (handle != 0L) DesktopRasterNative.close(handle)
            handle = 0L
            cachedImages = emptyList()
            encoded = emptyArray()
            presentedLayers = emptyList()
        }
    }
}

internal fun findSkiaLayer(component: Component): SkiaLayer? = when (component) {
    is SkiaLayer -> component
    is Container -> component.components.firstNotNullOfOrNull(::findSkiaLayer)
    else -> null
}

private object DesktopRasterNative {
    external fun create(component: Component): Long
    external fun presentNormalized(handle: Long, region: DoubleArray, pngs: Array<ByteArray>, geometry: Array<DoubleArray>,
        values: Array<DoubleArray>, times: Array<DoubleArray>, durations: DoubleArray, kinds: IntArray, repeats: BooleanArray,
        emphasis: Array<DoubleArray>): Boolean
    external fun translationX(handle: Long, index: Int): Double
    external fun close(handle: Long)
}
