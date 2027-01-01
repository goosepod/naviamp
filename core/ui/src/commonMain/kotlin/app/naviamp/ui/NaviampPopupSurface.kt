package app.naviamp.ui

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/** A host fact, not a platform-specific menu/dialog implementation. */
internal val LocalNaviampOwnedPopupWindows = staticCompositionLocalOf { false }

/** Fixed native bounds separate surface geometry from hover, shadows and entrance transitions. */
private object WindowOrigin : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
        layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset.Zero
}

@Composable
private fun NaviampViewportPopup(onDismissRequest: () -> Unit, properties: PopupProperties,
    scrim: Color = Color.Transparent, content: @Composable BoxScope.() -> Unit) {
    val nativeSurface = LocalNaviampOwnedDialogSurface.current
    val viewport = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val size = with(density) { DpSize(viewport.width.toDp(), viewport.height.toDp()) }
    val body: @Composable () -> Unit = {
        NaviampOwnedWindowFocusScope {
            val initialFocus = remember { FocusRequester() }
            var containsFocus by remember { mutableStateOf(false) }
            // The surface itself takes the focus only until its content has it, so that Tab does not stop there.
            var takesFocus by remember { mutableStateOf(true) }
            val windowFocused = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(windowFocused, properties.focusable) {
                // A native owned surface does not provide Popup's initial focus. Give Escape a
                // target immediately, without taking focus from a child editor on reactivation.
                if (windowFocused && properties.focusable) {
                    // Its composition can precede native attachment. Wait for this surface's
                    // first frame before asking its focus owner to accept keyboard input.
                    withFrameNanos { }
                    if (!containsFocus) {
                        takesFocus = true
                        initialFocus.requestFocus()
                    }
                }
            }
            Box(Modifier.fillMaxSize().clipToBounds().onKeyEvent { event ->
                if (properties.dismissOnBackPress && event.type == KeyEventType.KeyDown &&
                    (event.key == Key.Escape || event.key == Key.Back)) {
                    onDismissRequest()
                    true
                } else false
            }.focusRequester(initialFocus).onFocusChanged {
                containsFocus = it.hasFocus
                if (it.hasFocus && !it.isFocused) takesFocus = false
            }.focusProperties { canFocus = takesFocus }
                .focusable(enabled = properties.focusable).drawBehind {
                // Keep the native surface's recorded extent fixed from its first frame,
                // including before the dialog entrance and floating labels have settled.
                drawRect(Color.Transparent, blendMode = BlendMode.Src)
            }.background(scrim), content = content)
        }
    }
    if (nativeSurface == null) {
        Popup(popupPositionProvider = WindowOrigin, onDismissRequest = onDismissRequest,
            properties = properties, content = body)
    } else {
        nativeSurface.Render(size, properties, { if (properties.dismissOnBackPress) onDismissRequest() }, body)
    }
}

/** Reserve the complete drawing extent before animated or hovered content is recorded. */
@Composable
internal fun NaviampWindowDropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit,
    modifier: Modifier, offset: DpOffset, containerColor: Color, shape: Shape,
    shadowElevation: Dp, properties: PopupProperties,
    content: @Composable ColumnScope.() -> Unit) {
    val expandedState = remember { MutableTransitionState(false) }
    expandedState.targetState = expanded
    var anchor by remember { mutableStateOf(IntRect.Zero) }
    if (!expandedState.currentState && !expandedState.targetState) return
    val density = LocalDensity.current
    val pixelOffset = with(density) { IntOffset(offset.x.roundToPx(), offset.y.roundToPx()) }
    val margin = with(density) { 48.dp.roundToPx() }
    val shadowPadding = with(density) { 32.dp.roundToPx() }
    // Observe the same parent anchor as Popup, independently of the presentation surface. The
    // desktop scene-layer popup can refit to hover drawing outside its cached picture bounds.
    Layout(content = {}, modifier = Modifier.onGloballyPositioned { coordinates ->
        val parent = coordinates.parentLayoutCoordinates ?: coordinates
        val position = parent.positionInWindow()
        anchor = IntRect(position.round(), IntSize(parent.size.width, parent.size.height))
    }) { _, _ -> layout(0, 0) {} }
    val scroll = rememberScrollState()
    var moveFocus by remember { mutableStateOf<(FocusDirection) -> Boolean>({ false }) }
    val menuKeys = Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) false
            else when (event.key) {
                Key.DirectionDown -> moveFocus(FocusDirection.Next)
                Key.DirectionUp -> moveFocus(FocusDirection.Previous)
                Key.Escape, Key.Back -> if (properties.dismissOnBackPress) {
                    onDismissRequest()
                    true
                } else false
                else -> false
            }
        }
    NaviampViewportPopup(onDismissRequest = onDismissRequest, properties = properties) {
        // Entrance motion belongs to the popup's frame clock, independently of cached parent drawing.
        val transition = updateTransition(expandedState, label = "Naviamp menu")
        val alpha by transition.animateFloat(transitionSpec = { tween(120) }, label = "opacity") { if (it) 1f else 0f }
        val scale by transition.animateFloat(transitionSpec = { tween(150) }, label = "scale") { if (it) 1f else .8f }
        val focus = LocalFocusManager.current
        SideEffect { moveFocus = focus::moveFocus }
        NaviampPopupPresence()
        NaviampMenuActivationEffect(onDismissRequest, properties.dismissOnBackPress)
        var menuBounds by remember { mutableStateOf(Rect.Zero) }
        Layout(content = {
            Box(Modifier.padding(32.dp)) {
                Surface(color = containerColor, shape = shape, shadowElevation = shadowElevation,
                    modifier = Modifier.onGloballyPositioned { menuBounds = it.boundsInWindow() }) {
                    Column(modifier.padding(vertical = 8.dp).width(IntrinsicSize.Max).verticalScroll(scroll), content = content)
                }
            }
        }, modifier = menuKeys.fillMaxSize().naviampMouseBack { if (properties.dismissOnBackPress) onDismissRequest() }.clipToBounds().drawBehind {
            // Record the complete fixed viewport before transformed content. Native popup geometry
            // must not resize and translate a cached graphics layer after its first picture.
            drawRect(Color.Transparent, blendMode = BlendMode.Src)
        }.pointerInput(onDismissRequest, properties.dismissOnClickOutside) {
            detectTapGestures { position ->
                if (properties.dismissOnClickOutside && !menuBounds.contains(position)) onDismissRequest()
            }
        }) { measurables, constraints ->
            val menu = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
            val windowSize = IntSize(constraints.maxWidth, constraints.maxHeight)
            val geometry = naviampMenuGeometry(anchor, windowSize, IntSize(menu.width, menu.height),
                layoutDirection, pixelOffset, margin, shadowPadding)
            layout(windowSize.width, windowSize.height) {
                menu.placeWithLayer(geometry.paddedPosition.x, geometry.paddedPosition.y) {
                    this.alpha = alpha
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = geometry.transformOrigin
                }
            }
        }
    }
}

/**
 * Starts keyboard and remote users on this control of a dialog. It asks for the focus from inside the dialog, whose
 * window may open after the page that shows it is drawn.
 */
internal fun Modifier.naviampInitialDialogFocus(requester: FocusRequester? = null): Modifier = composed {
    val focus = requester ?: remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    focusRequester(focus)
}

@Composable
internal fun NaviampDialog(onDismissRequest: () -> Unit, properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit) {
    val back = { if (properties.dismissOnBackPress) onDismissRequest() }
    val dispatcher = LocalNaviampSystemBackDispatcher.current
    val dialogContent: @Composable () -> Unit = {
        NaviampSystemBackHandler(enabled = true, onBack = back)
        Box(Modifier.naviampMouseBack { dispatcher?.currentHandler?.invoke() ?: back() }, propagateMinConstraints = true) { content() }
    }
    if (!LocalNaviampOwnedPopupWindows.current) {
        Dialog(onDismissRequest, properties, dialogContent)
        return
    }
    NaviampViewportPopup(onDismissRequest, PopupProperties(focusable = true,
        dismissOnBackPress = properties.dismissOnBackPress, dismissOnClickOutside = false)) {
        // Animate on the popup's frame clock, rather than the cached owner window's clock.
        val entered = remember { MutableTransitionState(false).apply { targetState = true } }
        val transition = updateTransition(entered, label = "Naviamp dialog")
        val alpha by transition.animateFloat(transitionSpec = { tween(200) }, label = "opacity") { if (it) 1f else .2f }
        val scale by transition.animateFloat(transitionSpec = { tween(200) }, label = "scale") { if (it) 1f else .95f }
        var dialogBounds by remember { mutableStateOf(Rect.Zero) }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .6f * alpha))
            .pointerInput(onDismissRequest, properties.dismissOnClickOutside) {
            if (properties.dismissOnClickOutside) awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Content clicks belong to child controls, including editable menu anchors.
                // An unconditional tap detector here consumes their opening gesture.
                if (!dialogBounds.contains(down.position)) {
                    down.consume()
                    val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
                    if (up != null) {
                        up.consume()
                        onDismissRequest()
                    }
                }
            }
        }.padding(24.dp), contentAlignment = Alignment.Center) {
            Box((if (properties.usePlatformDefaultWidth) Modifier.widthIn(max = 560.dp) else Modifier)
                .onGloballyPositioned { dialogBounds = Rect(it.positionInWindow(), it.size.toSize()) }
                .graphicsLayer { this.alpha = alpha; scaleX = scale; scaleY = scale }
                .semantics { dialog() }, propagateMinConstraints = true) { dialogContent() }
        }
    }
}

/** Preserve Material's content slots and styling; only replace the popup surface owner. */
@Composable
internal fun NaviampAlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier, dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null, title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null, shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties()) {
    if (!LocalNaviampOwnedPopupWindows.current) {
        val back = { if (properties.dismissOnBackPress) onDismissRequest() }
        val dispatcher = LocalNaviampSystemBackDispatcher.current
        NaviampSystemBackHandler(enabled = true, onBack = back)
        AlertDialog(onDismissRequest, confirmButton, modifier.naviampMouseBack { dispatcher?.currentHandler?.invoke() ?: back() }, dismissButton, icon, title, text, shape,
            containerColor, iconContentColor, titleContentColor, textContentColor, tonalElevation, properties)
        return
    }
    NaviampDialog(onDismissRequest, properties) {
        Surface(modifier.widthIn(min = 280.dp, max = 560.dp), shape = shape,
            color = containerColor, tonalElevation = tonalElevation) {
            Column(Modifier.padding(24.dp)) {
                icon?.let {
                    CompositionLocalProvider(LocalContentColor provides iconContentColor) {
                        Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 16.dp)) { it() }
                    }
                }
                title?.let {
                    CompositionLocalProvider(LocalContentColor provides titleContentColor) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                            Box(Modifier.align(if (icon == null) Alignment.Start else Alignment.CenterHorizontally)
                                .padding(bottom = 16.dp)) { it() }
                        }
                    }
                }
                text?.let {
                    CompositionLocalProvider(LocalContentColor provides textContentColor) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                            Box(Modifier.weight(1f, fill = false).padding(bottom = 24.dp)) { it() }
                        }
                    }
                }
                FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}
