package app.naviamp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalPointerSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.settings3_state_collapsed
import app.naviamp.ui.generated.resources.settings3_state_expanded
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** The colors every Settings row draws with. */
internal val LocalNaviampSettingsColors = staticCompositionLocalOf { NaviampColors.Dark }

/** The setting a search result or deep link just opened; its row scrolls into view and lights up once. */
internal val LocalNaviampSettingsHighlight: ProvidableCompositionLocal<NaviampSettingId?> = compositionLocalOf { null }

internal const val NaviampSettingsChevronTag = "settings.chevron"
internal const val NaviampSettingsChoiceControlTag = "settings.choice_control"
internal const val NaviampSettingsSliderThumbTag = "settings.slider_thumb"

private val GroupCardShape = RoundedCornerShape(14.dp)
private val ControlShape = RoundedCornerShape(8.dp)
private val RowVerticalPadding = 12.dp
private val RowSummarySize = 12.sp
private val RowSummaryLineHeight = 17.sp
private val RowTitleLineHeight = 20.sp
/** A label squeezed below this width reads badly, so its control moves to the next line instead. */
private val MinimumLabelWidth = 120.sp
private val SliderMaximumWidth = 420.dp
private val SliderThumbSize = 18.dp
/** In text units, so that large text keeps the slider on its own line for longer. */
private val SliderBesideLabelFrom = 600.sp
private val SliderBesideLabelWidth = 220.sp
private const val HighlightHoldMillis = 900L
private const val HighlightFadeMillis = 700

/** How long a row stays pointed out, after which its highlight can be forgotten. */
internal const val NaviampSettingsHighlightMillis = HighlightHoldMillis + HighlightFadeMillis

/** The theme accent is a fill color; text and thin lines on the dark surface need a lighter one. */
internal val NaviampColors.settingsValue: Color
    get() = lerp(accent, primaryText, 0.5f)

private val BlueTint = Color(0xFF8CC8FF)
private val PurpleTint = Color(0xFFC3A6F5)
private val GreenTint = Color(0xFF7FD6B0)

private val NaviampSettingsCategory.tint: Color
    get() = when (this) {
        NaviampSettingsCategory.Playback,
        NaviampSettingsCategory.Appearance,
        NaviampSettingsCategory.ServersLibraries,
        NaviampSettingsCategory.AboutDiagnostics,
        -> BlueTint
        NaviampSettingsCategory.AudioQuality,
        NaviampSettingsCategory.NowPlayingLyrics,
        NaviampSettingsCategory.ConnectedDevices,
        -> PurpleTint
        NaviampSettingsCategory.DownloadsCache,
        NaviampSettingsCategory.LibraryRadio,
        NaviampSettingsCategory.AppLanguage,
        -> GreenTint
    }

/** Marks the rows that stand for a setting, so that they can be told from everything else with a tag. */
internal val NaviampSettingAnchorKey = SemanticsPropertyKey<String>("NaviampSettingAnchor")

/** Tags a row with its setting ID, and scrolls to it and lights it up while it is the highlighted setting. */
internal fun Modifier.naviampSettingAnchor(id: NaviampSettingId): Modifier = testTag(id.value)
    .semantics { this[NaviampSettingAnchorKey] = id.value }
    .composed {
        if (LocalNaviampSettingsHighlight.current != id) return@composed Modifier
        val color = LocalNaviampSettingsColors.current.settingsValue
        val reducedMotion = naviampReducedMotion()
        val requester = remember { BringIntoViewRequester() }
        val emphasis = remember { Animatable(1f) }
        LaunchedEffect(Unit) {
            // A page that just opened has no positions until its first frame.
            withFrameNanos {}
            requester.bringIntoView()
            delay(HighlightHoldMillis)
            if (reducedMotion) emphasis.snapTo(0f) else emphasis.animateTo(0f, tween(HighlightFadeMillis))
        }
        Modifier.bringIntoViewRequester(requester).drawBehind {
            val strength = emphasis.value
            if (strength > 0f) drawRect(color, alpha = 0.24f * strength)
        }
    }

/** A titled card; it draws a divider between neighbouring rows, so rows never draw their own. */
@Composable
internal fun NaviampSettingsGroupCard(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalNaviampSettingsColors.current
    val rows = remember { DividedRows() }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        title?.let {
            Text(
                it,
                color = colors.primaryText,
                fontSize = SettingsDetailTitleSize,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 2.dp).semantics { heading() },
            )
        }
        Column(
            verticalArrangement = rows,
            modifier = Modifier
                .fillMaxWidth()
                .clip(GroupCardShape)
                .background(colors.primaryText.copy(alpha = 0.06f))
                .border(1.dp, colors.border.copy(alpha = 0.4f), GroupCardShape)
                .drawBehind {
                    rows.dividers.forEach { y ->
                        drawLine(colors.border.copy(alpha = 0.4f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    }
                },
            content = content,
        )
    }
}

/** The settings a category page shows now, in one card per section; [row] draws each of them. */
@Composable
internal fun NaviampSettingsSectionCards(
    category: NaviampSettingsCategory,
    context: NaviampSettingsContext,
    row: @Composable (NaviampSettingDefinition) -> Unit,
) {
    NaviampSettingsSectionCards(NaviampSettingsCatalog.shown(category, context), row)
}

/** [settings] in one card per section, for a page that lays some of its sections out another way. */
@Composable
internal fun NaviampSettingsSectionCards(
    settings: List<NaviampSettingDefinition>,
    row: @Composable (NaviampSettingDefinition) -> Unit,
) {
    settings.groupBy { it.section }.forEach { (section, members) ->
        key(section.id) {
            NaviampSettingsGroupCard(section.title?.let { stringResource(it) }) {
                members.forEach { setting -> key(setting.id) { row(setting) } }
            }
        }
    }
}

/** What a row says under its title: how to enable it while its parent setting has it off, else its summary. */
@Composable
internal fun NaviampSettingDefinition.summaryText(context: NaviampSettingsContext): String? {
    val explanation = dependencyExplanation
    val dependency = dependsOn?.let(NaviampSettingsCatalog::definition)
    return if (!enabled(context) && explanation != null && dependency != null) {
        stringResource(explanation, stringResource(dependency.title))
    } else {
        summary?.let { stringResource(it) }
    }
}

/** Stacks rows like a plain column and remembers where one row meets the next. */
private class DividedRows : Arrangement.Vertical {
    var dividers by mutableStateOf(emptyList<Float>())
        private set

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        var y = 0
        val found = mutableListOf<Float>()
        sizes.forEachIndexed { index, size ->
            outPositions[index] = y
            if (size > 0 && y > 0) found += y.toFloat()
            y += size
        }
        dividers = found
    }
}

/** Opens a category. [compact] is the sidebar form: selectable, without subtitle or chevron. */
@Composable
internal fun NaviampSettingsCategoryRow(
    category: NaviampSettingsCategory,
    subtitle: String?,
    selected: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalNaviampSettingsColors.current
    val shape = RoundedCornerShape(if (compact) 8.dp else 0.dp)
    SettingRowFrame(
        Modifier
            .testTag(category.id)
            .clip(shape)
            .background(if (selected) colors.accent.copy(alpha = 0.45f) else Color.Transparent)
            .semantics { if (compact || selected) this.selected = selected }
            .clickable(role = if (compact) Role.Tab else Role.Button, onClick = onClick),
        verticalPadding = if (compact) 6.dp else RowVerticalPadding,
        horizontalPadding = if (compact) 8.dp else SettingsRowHorizontalPadding,
    ) {
        NaviampSettingsCategoryIcon(category, if (compact) 30.dp else 36.dp)
        SettingLabel(
            stringResource(category.title),
            subtitle.takeUnless { compact },
            enabled = true,
            Modifier.weight(1f),
            titleColor = if (selected) colors.settingsValue else colors.primaryText,
        )
        if (!compact) SettingChevron()
    }
}

/** The category's symbol on a tile in its own tint. */
@Composable
internal fun NaviampSettingsCategoryIcon(category: NaviampSettingsCategory, size: Dp) {
    Box(
        Modifier.size(size).background(category.tint.copy(alpha = 0.22f), ControlShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(category.icon, contentDescription = null, tint = category.tint, modifier = Modifier.size(if (size < 40.dp) 18.dp else 22.dp))
    }
}

@Composable
internal fun NaviampSettingToggleRow(
    id: NaviampSettingId,
    title: String,
    summary: String?,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    SettingRowFrame(
        Modifier
            .naviampSettingAnchor(id)
            .naviampToggleRow(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange),
    ) {
        SettingLabel(title, summary, enabled, Modifier.weight(1f))
        CompactSettingsSwitch(LocalNaviampSettingsColors.current, checked = checked, enabled = enabled)
    }
}

/**
 * The whole row opens the menu; the drawn control shows the value that the row reports as its state.
 * [description] explains an option inside the menu.
 */
@Composable
internal fun <T> NaviampSettingChoiceRow(
    id: NaviampSettingId,
    title: String,
    summary: String?,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    enabled: Boolean = true,
    description: @Composable (T) -> String? = { null },
    optionEnabled: (T) -> Boolean = { true },
    onSelected: (T) -> Unit,
) {
    val colors = LocalNaviampSettingsColors.current
    var expanded by remember { mutableStateOf(false) }
    val value = label(selected)
    val contentColor = if (enabled) colors.primaryText else colors.mutedText
    SettingRowFrame(
        Modifier
            .naviampSettingAnchor(id)
            .semantics { stateDescription = value }
            .clickable(enabled = enabled, role = Role.DropdownList) { expanded = true },
    ) {
        LabelWithTrailing(
            modifier = Modifier.weight(1f),
            label = { SettingLabel(title, summary, enabled) },
        ) {
            Row(
                Modifier
                    // The row already reports the value.
                    .clearAndSetSemantics { testTag = NaviampSettingsChoiceControlTag }
                    .background(colors.primaryText.copy(alpha = 0.08f), ControlShape)
                    .border(1.dp, colors.border.copy(alpha = 0.7f), ControlShape)
                    .heightIn(min = 38.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    value,
                    color = contentColor,
                    fontSize = SettingsDetailRowTitleSize,
                    lineHeight = RowTitleLineHeight,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(NaviampIcons.ChevronDown, contentDescription = null, tint = contentColor, modifier = Modifier.size(16.dp))
            }
            NaviampDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    NaviampDropdownMenuItem(
                        label = label(option),
                        enabled = optionEnabled(option),
                        description = description(option),
                        selected = option == selected,
                    ) {
                        expanded = false
                        onSelected(option)
                    }
                }
            }
        }
    }
}

/**
 * A slider that writes only values from [steps]. A stored [value] between or beyond them is drawn where
 * it belongs and stays as it is until the user moves the slider. A drag only previews its value here and
 * writes it once on release; one that ends on the stored value writes nothing. [onPreview] follows the
 * drag, ending with null, for a page that shows the dragged value elsewhere.
 */
@Composable
internal fun NaviampSettingSliderRow(
    id: NaviampSettingId,
    title: String,
    summary: String?,
    value: Int,
    steps: List<Int>,
    valueLabel: @Composable (Int) -> String,
    enabled: Boolean = true,
    onPreview: (Int?) -> Unit = {},
    onValueChange: (Int) -> Unit,
) {
    val colors = LocalNaviampSettingsColors.current
    val detents = remember(steps) { SliderDetents(steps) }
    val gesture = remember { SliderGesture() }
    val label = valueLabel(gesture.preview ?: value)
    SliderRowLayout(
        Modifier
            .fillMaxWidth()
            .naviampSettingAnchor(id)
            .heightIn(min = NaviampMinimumTouchTarget)
            .padding(horizontal = SettingsRowHorizontalPadding),
    ) {
        SettingLabel(title, summary, enabled)
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DetentSlider(title, value, gesture, detents, label, enabled, onPreview, onValueChange, Modifier.weight(1f))
            Text(
                label,
                color = if (enabled) colors.settingsValue else colors.mutedText,
                fontSize = SettingsDetailRowTitleSize,
                lineHeight = RowTitleLineHeight,
                fontWeight = FontWeight.SemiBold,
                // The slider already reports the value.
                modifier = Modifier.semantics { hideFromAccessibility() },
            )
        }
    }
}

/**
 * Puts the slider beside its label in a wide row and on its own line below in a narrower one. Both keep
 * their place in the composition, so a resize does not take the focus from the slider.
 */
@Composable
private fun SliderRowLayout(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { (label, slider), constraints ->
        val width = constraints.maxWidth
        val padding = RowVerticalPadding.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        if (width >= SliderBesideLabelFrom.roundToPx()) {
            val end = slider.measure(loose.copy(maxWidth = SliderBesideLabelWidth.roundToPx()))
            val start = label.measure(loose.copy(maxWidth = width - end.width - 24.dp.roundToPx()))
            // The slider's own 48 dp touch area already leaves room around its track.
            val height = maxOf(start.height + padding * 2, end.height, constraints.minHeight)
            layout(width, height) {
                start.placeRelative(0, (height - start.height) / 2)
                end.placeRelative(width - end.width, (height - end.height) / 2)
            }
        } else {
            val start = label.measure(loose)
            val end = slider.measure(loose.copy(maxWidth = minOf(width, SliderMaximumWidth.roundToPx())))
            layout(width, maxOf(padding + start.height + end.height, constraints.minHeight)) {
                start.placeRelative(0, padding)
                end.placeRelative(0, padding + start.height)
            }
        }
    }
}

/**
 * Material's slider keeps a drag in pixels of the width the track had, so the value jumps when the row
 * changes its layout under the finger. This one keeps it in units of the value.
 */
@Composable
private fun DetentSlider(
    title: String,
    value: Int,
    gesture: SliderGesture,
    detents: SliderDetents,
    valueLabel: String,
    enabled: Boolean,
    onPreview: (Int?) -> Unit,
    onValueChange: (Int) -> Unit,
    modifier: Modifier,
) {
    val colors = LocalNaviampSettingsColors.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val usable = enabled && detents.steps.size > 1
    val lineColor = if (usable) colors.settingsValue else colors.mutedText
    val restColor = colors.border.copy(alpha = 0.6f)
    // The track covers a stored value beyond the steps, and keeps its scale once the value changes:
    // a new scale would move the track under the finger.
    val scale = remember(detents) { SliderScale(detents.steps.firstOrNull() ?: value, detents.steps.lastOrNull() ?: value) }
    scale.include(value)
    val shown = gesture.preview ?: value
    val fraction = scale.fraction(shown)

    fun change(target: Int?): Boolean {
        if (target == null || target == value) return false
        onValueChange(target)
        return true
    }

    gesture.scale = scale
    gesture.value = value
    gesture.onTap = { raw -> change(detents.nearest(raw)) }
    // Where the stored value is, the drag offers it again, even when it is not one of the steps.
    gesture.onDragged = { raw ->
        gesture.preview = if (raw.roundToInt() == value) value else detents.nearest(raw)
        onPreview(gesture.preview)
    }
    gesture.onReleased = { released -> change(released) }
    gesture.onDropped = { onPreview(null) }
    // Disabling the slider under the finger ends the drag without a release or a cancel.
    DisposableEffect(gesture, usable) { onDispose { gesture.drop() } }
    gesture.offStep = value !in detents.steps
    gesture.rtl = rtl

    Layout(
        content = {
            Box(
                Modifier
                    .size(SliderThumbSize)
                    .testTag(NaviampSettingsSliderThumbTag)
                    .background(lineColor, CircleShape)
                    .then(if (focused) Modifier.border(3.dp, colors.primaryText, CircleShape) else Modifier),
            )
        },
        modifier = modifier
            .semantics {
                contentDescription = title
                stateDescription = valueLabel
                if (!usable) disabled()
                // Counted in steps, however unevenly spaced they are, so that one screen reader
                // adjustment is one step.
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = detents.position(shown),
                    range = 0f..detents.steps.lastIndex.coerceAtLeast(1).toFloat(),
                    steps = (detents.steps.size - 2).coerceAtLeast(0),
                )
                setProgress { target -> usable && change(detents.adjusted(value, target)) }
            }
            .onPreviewKeyEvent { event ->
                val target = when (event.key) {
                    Key.DirectionUp, Key.PageUp -> detents.next(value)
                    Key.DirectionDown, Key.PageDown -> detents.previous(value)
                    Key.DirectionRight -> if (rtl) detents.previous(value) else detents.next(value)
                    Key.DirectionLeft -> if (rtl) detents.next(value) else detents.previous(value)
                    Key.MoveHome -> detents.steps.firstOrNull()
                    Key.MoveEnd -> detents.steps.lastOrNull()
                    else -> return@onPreviewKeyEvent false
                }
                if (usable && event.type == KeyEventType.KeyDown) change(target)
                usable
            }
            .focusable(usable, interaction)
            .then(
                if (usable) {
                    Modifier.pointerInput(gesture) {
                        gesture.grabRadius = NaviampMinimumTouchTarget.toPx() / 2
                        detectTapGestures(onPress = { gesture.press(it.x) }, onTap = { gesture.tap() })
                    }
                } else {
                    Modifier
                },
            )
            .then(if (usable) Modifier.pointerInput(gesture) { detectSliderDrags(gesture) } else Modifier)
            .drawBehind {
                val inset = SliderThumbSize.toPx() / 2
                val length = size.width - inset * 2
                val filled = length * fraction
                fun line(color: Color, from: Float, to: Float) {
                    val x = { along: Float -> if (rtl) size.width - inset - along else inset + along }
                    drawLine(color, Offset(x(from), center.y), Offset(x(to), center.y), 6.dp.toPx(), StrokeCap.Round)
                }
                line(restColor, 0f, length)
                if (filled > 0f) line(lineColor, 0f, filled)
            },
    ) { (thumb), constraints ->
        val handle = thumb.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = constraints.maxWidth
        val height = maxOf(constraints.minHeight, NaviampMinimumTouchTarget.roundToPx())
        gesture.trackStart = handle.width / 2f
        gesture.trackLength = (width - handle.width).toFloat()
        layout(width, height) {
            handle.placeRelative(((width - handle.width) * fraction).roundToInt(), (height - handle.height) / 2)
        }
    }
}

/**
 * Follows horizontal drags. Unlike draggable(), it tells a finger that lifted from a gesture the system took
 * away, such as an edge swipe, which must not choose a value.
 */
private suspend fun PointerInputScope.detectSliderDrags(gesture: SliderGesture) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    var overSlop = 0f
    // The pointer's own slop: a mouse drags almost at once, a finger only once it is clearly not scrolling.
    val first = awaitHorizontalPointerSlopOrCancellation(down.id, down.type) { change, over ->
        change.consume()
        overSlop = over
    } ?: return@awaitEachGesture
    try {
        gesture.startDrag()
        gesture.dragBy(overSlop)
        val ended = horizontalDrag(first.id) { change ->
            gesture.dragBy(change.positionChange().x)
            change.consume()
        }
        // A cancelled gesture can arrive as a lift that something has already consumed.
        if (ended && currentEvent.changes.none { it.changedToUpIgnoreConsumed() && it.isConsumed }) {
            gesture.release()
        }
    } finally {
        // Also when the gesture is restarted mid-drag, as by a change of density, which sends no event.
        gesture.drop()
    }
}

/** One press on a slider, kept while the slider changes its size. Positions run from the start of the track. */
private class SliderGesture {
    /** The value under the thumb during a drag, before it is written. */
    var preview by mutableStateOf<Int?>(null)
    lateinit var scale: SliderScale
    var value = 0
    var offStep = false
    var rtl = false
    var grabRadius = 0f
    var trackStart = 0f
    var trackLength = 0f
    var onTap: (Float) -> Unit = {}
    var onDragged: (Float) -> Unit = {}
    var onReleased: (Int) -> Unit = {}
    var onDropped: () -> Unit = {}

    private var pressed = 0f
    private var raw = 0f

    fun dragBy(delta: Float) {
        if (trackLength > 0f) {
            raw += (if (rtl) -delta else delta) / trackLength * scale.span
            onDragged(raw)
        }
    }

    /** The finger lifted: what it was dragged to is chosen. */
    fun release() {
        val released = preview
        drop()
        released?.let(onReleased)
    }

    /** Ends a drag without choosing anything. */
    fun drop() {
        if (preview == null) return
        preview = null
        onDropped()
    }

    fun press(x: Float) {
        pressed = (if (rtl) trackStart * 2 + trackLength - x else x) - trackStart
    }

    /** A tap on the thumb of a value between the steps leaves it alone, however near another step is. */
    fun tap() {
        if (!(offStep && onThumb())) onTap(pressedValue())
    }

    /** A drag that takes hold of the thumb moves it from where it is; one from elsewhere brings it along. */
    fun startDrag() {
        raw = if (onThumb()) value.toFloat() else pressedValue()
        onDragged(raw)
    }

    private fun onThumb() = abs(pressed - scale.fraction(value) * trackLength) <= grabRadius

    private fun pressedValue() = if (trackLength > 0f) scale.valueAt(pressed / trackLength) else value.toFloat()
}

private class SliderScale(private var low: Int, private var high: Int) {
    fun include(value: Int) {
        low = minOf(low, value)
        high = maxOf(high, value)
    }

    val span: Float
        get() = (high - low).coerceAtLeast(1).toFloat()

    fun fraction(value: Int): Float = (value - low) / span

    fun valueAt(fraction: Float): Float = low + fraction * span
}

private class SliderDetents(steps: List<Int>) {
    val steps = steps.distinct().sorted()

    fun next(value: Int): Int? = steps.firstOrNull { it > value }

    fun previous(value: Int): Int? = steps.lastOrNull { it < value }

    fun nearest(raw: Float): Int? = steps.minByOrNull { abs(it - raw) }

    /** Where [value] sits among the steps, counted in steps; between two of them it is a fraction. */
    fun position(value: Int): Float {
        val upper = steps.indexOfFirst { it >= value }
        return when {
            upper < 0 -> steps.lastIndex.coerceAtLeast(0).toFloat()
            upper == 0 || steps[upper] == value -> upper.toFloat()
            else -> upper - (steps[upper] - value).toFloat() / (steps[upper] - steps[upper - 1])
        }
    }

    /** The step for a requested [target] position: a neighbour for a single adjustment, else the nearest. */
    fun adjusted(value: Int, target: Float): Int? {
        if (!target.isFinite()) return null
        val distance = target - position(value)
        return when {
            distance == 0f -> null
            abs(distance) > 1.001f -> steps.getOrNull(target.roundToInt().coerceIn(0, steps.lastIndex.coerceAtLeast(0)))
            distance > 0f -> next(value)
            else -> previous(value)
        }
    }
}

/**
 * The header of a section that starts collapsed. While closed, [hiddenSummary] names what is inside;
 * once open, [content] shows its rows in their own card.
 */
@Composable
internal fun NaviampSettingDisclosureRow(
    sectionId: String,
    title: String,
    hiddenSummary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalNaviampSettingsColors.current
    val state = stringResource(if (expanded) Res.string.settings3_state_expanded else Res.string.settings3_state_collapsed)
    Column(Modifier.fillMaxWidth()) {
        SettingRowFrame(
            Modifier
                .testTag(sectionId)
                .semantics {
                    stateDescription = state
                    if (expanded) collapse { onToggle(); true } else expand { onToggle(); true }
                }
                .clickable(role = Role.Button, onClick = onToggle),
        ) {
            Icon(
                if (expanded) NaviampIcons.ChevronDown else NaviampIcons.ChevronRight,
                contentDescription = null,
                tint = colors.secondaryText,
                modifier = Modifier.size(18.dp),
            )
            SettingLabel(title, hiddenSummary.takeUnless { expanded }, enabled = true, Modifier.weight(1f))
        }
        if (expanded) NaviampSettingsGroupCard(title = null, content = content)
    }
}

/** Opens an editor or runs an action. A [destructive] one is drawn in the warning color, without a chevron. */
@Composable
internal fun NaviampSettingActionRow(
    id: NaviampSettingId,
    title: String,
    summary: String?,
    value: String? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LocalNaviampSettingsColors.current
    SettingRowFrame(Modifier.naviampSettingAnchor(id).clickable(enabled = enabled, role = Role.Button, onClick = onClick)) {
        LabelWithTrailing(
            modifier = Modifier.weight(1f),
            label = {
                SettingLabel(title, summary, enabled, titleColor = if (destructive) colors.favorite else colors.primaryText)
            },
            trailing = settingValue(value),
        )
        if (!destructive) SettingChevron()
    }
}

/** A figure to read; there is nothing to do with it. Without a [value] the title stands alone. */
@Composable
internal fun NaviampSettingInfoRow(id: NaviampSettingId, title: String, value: String?) {
    SettingRowFrame(Modifier.naviampSettingAnchor(id).semantics(mergeDescendants = true) {}) {
        LabelWithTrailing(
            modifier = Modifier.weight(1f),
            label = { SettingLabel(title, null, enabled = true) },
            trailing = settingValue(value),
        )
    }
}

/** Leads from one category page to another. Its tag differs from the category's own row, which a sidebar also shows. */
@Composable
internal fun NaviampSettingLinkRow(target: NaviampSettingsCategory, value: String?, onClick: () -> Unit) {
    val colors = LocalNaviampSettingsColors.current
    SettingRowFrame(Modifier.testTag("link.${target.id}").clickable(role = Role.Button, onClick = onClick)) {
        Icon(target.icon, contentDescription = null, tint = colors.secondaryText, modifier = Modifier.size(18.dp))
        LabelWithTrailing(
            modifier = Modifier.weight(1f),
            label = { SettingLabel(stringResource(target.title), null, enabled = true) },
            trailing = settingValue(value),
        )
        SettingChevron()
    }
}

/** Shared size and padding. [modifier] carries the row's tag and click, so both cover the whole row. */
@Composable
private fun SettingRowFrame(
    modifier: Modifier,
    verticalPadding: Dp = RowVerticalPadding,
    horizontalPadding: Dp = SettingsRowHorizontalPadding,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(modifier)
            .heightIn(min = NaviampMinimumTouchTarget)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun SettingLabel(
    title: String,
    summary: String?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    titleColor: Color = LocalNaviampSettingsColors.current.primaryText,
) {
    val colors = LocalNaviampSettingsColors.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            title,
            color = if (enabled) titleColor else colors.mutedText,
            fontSize = SettingsDetailRowTitleSize,
            lineHeight = RowTitleLineHeight,
            fontWeight = FontWeight.SemiBold,
        )
        summary?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                color = if (enabled) colors.secondaryText else colors.mutedText,
                fontSize = RowSummarySize,
                lineHeight = RowSummaryLineHeight,
            )
        }
    }
}

private fun settingValue(value: String?): (@Composable () -> Unit)? = value?.takeIf { it.isNotBlank() }?.let {
    {
        Text(
            it,
            color = LocalNaviampSettingsColors.current.settingsValue,
            fontSize = SettingsDetailRowTitleSize,
            lineHeight = RowTitleLineHeight,
        )
    }
}

@Composable
private fun SettingChevron() {
    Icon(
        NaviampIcons.ChevronRight,
        contentDescription = null,
        tint = LocalNaviampSettingsColors.current.secondaryText,
        modifier = Modifier.size(18.dp).testTag(NaviampSettingsChevronTag),
    )
}

/** Puts [trailing] at the end of the line, or on its own line below when that leaves the label too little room. */
@Composable
private fun LabelWithTrailing(
    modifier: Modifier,
    label: @Composable () -> Unit,
    trailing: (@Composable () -> Unit)?,
) {
    Layout(
        content = {
            Box { label() }
            if (trailing != null) Box { trailing() }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val width = constraints.maxWidth
        val end = measurables.getOrNull(1)?.measure(loose)
        val labelMeasurable = measurables.first()
        val beside = if (end == null) width else width - end.width - 12.dp.roundToPx()
        val inline = end == null || beside >= MinimumLabelWidth.roundToPx() ||
            beside >= labelMeasurable.maxIntrinsicWidth(constraints.maxHeight)
        val start = labelMeasurable.measure(loose.copy(maxWidth = if (inline) beside.coerceAtLeast(0) else width))
        val endTop = if (inline) 0 else start.height + 8.dp.roundToPx()
        val height = if (inline) maxOf(start.height, end?.height ?: 0) else endTop + end.height
        layout(width, height) {
            start.placeRelative(0, if (inline) (height - start.height) / 2 else 0)
            end?.placeRelative(
                x = if (inline) width - end.width else 0,
                y = if (inline) (height - end.height) / 2 else endTop,
            )
        }
    }
}
