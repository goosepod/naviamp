package app.naviamp.ui

import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun NaviampCompactSearchField(
    value: String,
    placeholder: String,
    colors: NaviampColors,
    onValueChange: (String) -> Unit,
    onClear: () -> Unit,
    showClear: Boolean = value.isNotBlank(),
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    /** A key hint at the end of the empty field, left out where it would run into the placeholder. */
    shortcutHint: String? = null,
) {
    // A field tall enough to be a touch target gives its clear action one too.
    val clearTarget = if (height >= NaviampMinimumTouchTarget) NaviampMinimumTouchTarget else 18.dp
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.primaryText),
        cursorBrush = SolidColor(colors.primaryText),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = modifier
            .naviampTextInputFocus()
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(7.dp))
            .background(colors.primaryText.copy(alpha = 0.13f)),
        decorationBox = { innerTextField ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 10.dp, end = if (showClear && clearTarget > 18.dp) 0.dp else 10.dp),
            ) {
                Icon(
                    imageVector = NaviampIcons.Search,
                    contentDescription = null,
                    tint = colors.secondaryText,
                    modifier = Modifier.size(17.dp),
                )
                Box(modifier = Modifier.weight(1f).padding(horizontal = 9.dp)) {
                    if (value.isEmpty()) {
                        if (shortcutHint == null) {
                            Text(placeholder, color = colors.secondaryText, style = MaterialTheme.typography.bodyMedium)
                        } else {
                            SearchPlaceholderWithHint(placeholder, shortcutHint, colors)
                        }
                    }
                    innerTextField()
                }
                if (showClear) {
                    val clearSearchLabel = stringResource(Res.string.misc2_clear_search)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(clearTarget)
                            .semantics { contentDescription = clearSearchLabel }
                            .clickable(role = Role.Button, onClick = onClear),
                    ) {
                        Icon(
                            imageVector = NaviampIcons.Close,
                            contentDescription = null,
                            tint = colors.secondaryText,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        },
    )
}

internal const val NaviampSettingsSearchPlaceholderTag = "settings.search.placeholder"
internal const val NaviampSettingsSearchHintTag = "settings.search.hint"

/** Places the hint only when the whole placeholder fits beside it. */
@Composable
private fun SearchPlaceholderWithHint(placeholder: String, hint: String, colors: NaviampColors) {
    Layout(
        content = {
            Text(
                placeholder,
                color = colors.secondaryText,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                modifier = Modifier.testTag(NaviampSettingsSearchPlaceholderTag),
            )
            Text(
                hint,
                color = colors.secondaryText,
                fontSize = 11.sp,
                maxLines = 1,
                modifier = Modifier
                    .testTag(NaviampSettingsSearchHintTag)
                    .border(1.dp, colors.border.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        },
        modifier = Modifier.fillMaxWidth(),
    ) { (text, key), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val keyPlaceable = key.measure(loose)
        val width = constraints.maxWidth
        val fits = text.maxIntrinsicWidth(constraints.maxHeight) + 6.dp.roundToPx() + keyPlaceable.width <= width
        val textPlaceable = text.measure(loose)
        val height = maxOf(textPlaceable.height, if (fits) keyPlaceable.height else 0)
        layout(width, height) {
            textPlaceable.placeRelative(0, (height - textPlaceable.height) / 2)
            if (fits) keyPlaceable.placeRelative(width - keyPlaceable.width, (height - keyPlaceable.height) / 2)
        }
    }
}

@Composable
internal fun NaviampTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    colors: NaviampColors,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
    isPassword: Boolean = false,
    inputKind: NaviampTextInputKind = NaviampTextInputKind.NaturalLanguage,
    forceFloatingLabel: Boolean = false,
    onSubmit: (() -> Unit)? = null,
    imeAction: ImeAction = if (onSubmit != null) ImeAction.Search else ImeAction.Default,
    onImeAction: (() -> Unit)? = null,
) {
    val displayValue = if (forceFloatingLabel && value.isEmpty()) FloatingLabelSentinel else value
    OutlinedTextField(
        colors = naviampOutlinedTextFieldColors(colors),
        value = displayValue,
        onValueChange = { nextValue ->
            onValueChange(nextValue.replace(FloatingLabelSentinel, ""))
        },
        label = { Text(label, color = colors.secondaryText) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (isPassword && value.isNotEmpty()) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        keyboardOptions = (if (isPassword) NaviampTextInputKind.Password else inputKind).keyboardOptions(
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onNext = { onImeAction?.invoke() },
            onDone = { onImeAction?.invoke() },
            onSearch = { onSubmit?.invoke() ?: onImeAction?.invoke() },
        ),
        modifier = modifier.naviampTextInputFocus().then(
            if (onSubmit != null) {
                Modifier.onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyUp && event.key == Key.Enter) {
                        onSubmit()
                        true
                    } else {
                        false
                    }
                }
            } else {
                Modifier
            },
        ),
    )
}

internal enum class NaviampTextInputKind {
    NaturalLanguage,
    Technical,
    Url,
    Password,
}

internal fun NaviampTextInputKind.keyboardOptions(imeAction: ImeAction): KeyboardOptions =
    when (this) {
        NaviampTextInputKind.NaturalLanguage -> KeyboardOptions(imeAction = imeAction)
        NaviampTextInputKind.Technical -> KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = imeAction,
        )
        NaviampTextInputKind.Url -> KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = imeAction,
        )
        NaviampTextInputKind.Password -> KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Password,
            imeAction = imeAction,
        )
    }

private const val FloatingLabelSentinel = "\u200B"

@Composable
internal fun PrimaryButton(
    label: String,
    colors: NaviampColors,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.accent,
            contentColor = colors.onAccent,
            disabledContainerColor = colors.controlSurface,
            disabledContentColor = colors.mutedText,
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(label)
    }
}

@Composable
internal fun SmallPill(label: String, colors: NaviampColors, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        modifier = Modifier.height(40.dp),
    ) {
        Text(label)
    }
}

@Composable
fun SharedTransportControls(
    colors: NaviampColors,
    isPlaying: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    shuffleEnabled: Boolean = false,
    repeatEnabled: Boolean = false,
    onShuffle: (() -> Unit)? = null,
    onPrevious: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    onRepeat: (() -> Unit)? = null,
) {
    val transportSize = if (compact) 38.dp else 46.dp
    val sideSize = if (compact) 32.dp else 36.dp
    NaviampPlaybackDirection { Row(
        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        TransportIconButton(
            icon = NaviampTransportIcons.Shuffle,
            contentDescription = stringResource(Res.string.transport_shuffle),
            colors = colors,
            onClick = onShuffle ?: {},
            enabled = onShuffle != null,
            toggled = shuffleEnabled,
            size = sideSize,
        )
        TransportIconButton(
            icon = NaviampTransportIcons.Previous,
            contentDescription = stringResource(Res.string.transport_previous),
            colors = colors,
            onClick = onPrevious ?: {},
            enabled = onPrevious != null,
            size = sideSize,
        )
        TransportIconButton(
            icon = if (isPlaying) NaviampTransportIcons.Pause else NaviampTransportIcons.Play,
            contentDescription = if (isPlaying) {
                stringResource(Res.string.transport_pause)
            } else {
                stringResource(Res.string.transport_play)
            },
            colors = colors,
            onClick = if (isPlaying) onPause else onResume,
            size = transportSize,
        )
        TransportIconButton(
            icon = NaviampTransportIcons.Stop,
            contentDescription = stringResource(Res.string.transport_stop),
            colors = colors,
            onClick = onStop,
            size = sideSize,
        )
        TransportIconButton(
            icon = NaviampTransportIcons.Next,
            contentDescription = stringResource(Res.string.transport_next),
            colors = colors,
            onClick = onNext ?: {},
            enabled = onNext != null,
            size = sideSize,
        )
        TransportIconButton(
            icon = NaviampTransportIcons.Repeat,
            contentDescription = stringResource(Res.string.transport_repeat),
            colors = colors,
            onClick = onRepeat ?: {},
            enabled = onRepeat != null,
            toggled = repeatEnabled,
            inactive = !repeatEnabled,
            size = sideSize,
        )
    } }
}

@Composable
private fun TransportIconButton(
    icon: ImageVector,
    contentDescription: String,
    colors: NaviampColors,
    onClick: () -> Unit,
    enabled: Boolean = true,
    /** The on/off state of a toggle such as shuffle, reported to accessibility services; null for plain buttons. */
    toggled: Boolean? = null,
    inactive: Boolean = false,
    size: Dp = 46.dp,
) {
    val selected = toggled == true
    NaviampTooltip(contentDescription, colors) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .size(size)
                .then(if (toggled != null) Modifier.semantics { this.selected = toggled } else Modifier)
                .clip(RoundedCornerShape(size / 2))
                .background(
                    when {
                        !enabled -> colors.controlSurface.copy(alpha = 0.55f)
                        selected -> colors.primaryText
                        inactive -> colors.controlSurface
                        else -> colors.accent
                    },
                ),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = when {
                    !enabled -> colors.mutedText
                    inactive -> naviampTransportIconTint(colors, enabled = true, inactive = true)
                    selected -> colors.background
                    else -> colors.onAccent
                },
                modifier = Modifier.size(size * 0.48f),
            )
        }
    }
}

@Composable
internal fun MiniPlayerIconButton(
    colors: NaviampColors,
    enabled: Boolean,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    size: Dp = 38.dp,
) {
    NaviampTooltip(contentDescription, colors) {
        IconButton(
            enabled = enabled,
            onClick = onClick,
            modifier = Modifier
                .size(size)
                .semantics { this.selected = selected }
                .clip(RoundedCornerShape(size / 2f))
                .background(if (selected && enabled && icon != NaviampTransportIcons.HeartFilled) colors.primaryText.copy(alpha = 0.14f) else Color.Transparent),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = when {
                    icon == NaviampTransportIcons.HeartFilled -> colors.favorite
                    !enabled -> colors.mutedText
                    else -> colors.primaryText
                },
                modifier = Modifier.size(size * 0.58f),
            )
        }
    }
}

@Composable
internal fun SectionHeader(text: String, colors: NaviampColors) {
    Text(text, color = colors.primaryText, fontWeight = FontWeight.Bold, fontSize = 15.sp)
}

@Composable
internal fun PlaceholderTile(text: String, colors: NaviampColors) {
    Text(
        text,
        color = colors.secondaryText,
        fontSize = 13.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.2f))
            .padding(12.dp),
    )
}

@Composable
fun SharedBottomNavigationBar(
    colors: NaviampColors,
    selectedRoute: SharedRoute,
    supportsDownloads: Boolean = false,
    onRouteSelected: (SharedRoute) -> Unit,
    queueSelected: Boolean = false,
    onQueueSelected: (() -> Unit)? = null,
    bottomPadding: Dp = 0.dp,
) {
    val bottomRoutes = sharedBottomNavigationRoutes(supportsDownloads)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = bottomPadding)) {
        val surface = if (onQueueSelected == null && (selectedRoute == SharedRoute.Settings || maxWidth >= 900.dp)) readableSurfaceColor(colors) else Color.Transparent
        Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            // Narrow navigation keeps the user's selected page background continuous.
            modifier = Modifier
                .fillMaxWidth()
                .background(surface)
                .testTag("bottom-navigation-row")
                .padding(vertical = 2.dp),
        ) {
            bottomRoutes.forEach { route ->
                val routeLabel = stringResource(route.label)
                NaviampTooltip(routeLabel, colors) {
                    IconButton(onClick = { onRouteSelected(route) }, modifier = Modifier.size(42.dp).semantics { selected = !queueSelected && route == selectedRoute }) {
                        Icon(
                            route.icon,
                            contentDescription = routeLabel,
                            tint = if (!queueSelected && route == selectedRoute) colors.primaryText else colors.mutedText,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
            NaviampWindowFullscreenButton(colors)
            if (onQueueSelected != null) {
                val label = stringResource(Res.string.player_queue)
                NaviampTooltip(label, colors) {
                    IconButton(onClick = onQueueSelected, modifier = Modifier.size(42.dp).semantics { selected = queueSelected }) {
                        Icon(NaviampIcons.Queue, contentDescription = label,
                            tint = if (queueSelected) colors.primaryText else colors.mutedText, modifier = Modifier.size(21.dp))
                    }
                }
            }
        }
    }
}

internal fun sharedBottomNavigationRoutes(supportsDownloads: Boolean): List<SharedRoute> =
    listOf(
        SharedRoute.Home,
        SharedRoute.Playlists,
        SharedRoute.Library,
        SharedRoute.Search,
        SharedRoute.Radio,
        SharedRoute.Downloads,
        SharedRoute.Settings,
    ).filter { route -> supportsDownloads || route != SharedRoute.Downloads }

@Composable
fun NaviampDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    containerColor: Color = MenuBackground,
    properties: PopupProperties = PopupProperties(focusable = true),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalNaviampOwnedPopupWindows.current) {
        NaviampWindowDropdownMenu(expanded, onDismissRequest, modifier.widthIn(min = 220.dp),
            offset, containerColor, RoundedCornerShape(4.dp), 8.dp, properties, content)
        return
    }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = offset,
        shape = RoundedCornerShape(4.dp),
        containerColor = containerColor,
        properties = properties,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        modifier = modifier.widthIn(min = 220.dp).naviampMouseBack { if (properties.dismissOnBackPress) onDismissRequest() }.onPreviewKeyEvent { event ->
            if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                onDismissRequest()
                true
            } else false
        },
        content = {
            NaviampPopupPresence()
            NaviampMenuActivationEffect(onDismissRequest, properties.dismissOnBackPress)
            content()
        },
    )
}

@Composable
fun NaviampDropdownMenuItem(
    label: String,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
    description: String? = null,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            if (description == null) {
                Text(label, fontSize = 13.sp)
            } else {
                Column(Modifier.widthIn(max = 280.dp).padding(vertical = 6.dp)) {
                    Text(label, fontSize = 13.sp)
                    Text(
                        description,
                        color = LocalContentColor.current.copy(alpha = 0.7f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Normal,
                    )
                }
            }
        },
        leadingIcon = icon?.let {
            {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = if (it == NaviampTransportIcons.HeartFilled) NaviampColors.Dark.favorite else if (enabled) MenuText else MenuText.copy(alpha = 0.42f),
                    modifier = Modifier.size(17.dp),
                )
            }
        },
        enabled = enabled,
        modifier = Modifier
            .background(if (selected) MenuText.copy(alpha = 0.12f) else Color.Transparent)
            .semantics { if (selected) this.selected = true },
        colors = MenuDefaults.itemColors(
            textColor = MenuText,
            disabledTextColor = MenuText.copy(alpha = 0.42f),
        ),
        onClick = onClick,
    )
}

data class NaviampRowMenuItem(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val dividerBefore: Boolean = false,
)

data class NaviampDetailAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val selected: Boolean = false,
)

internal fun responsiveVisibleActionCount(
    availableWidthDp: Float,
    actionCount: Int,
    actionSlotWidthDp: Float = 44f,
): Int {
    if (actionCount <= 0 || availableWidthDp <= 0f) return 0
    val availableSlots = (availableWidthDp / actionSlotWidthDp).toInt().coerceAtLeast(1)
    return if (actionCount <= availableSlots) actionCount else (availableSlots - 1).coerceAtLeast(0)
}

@Composable
fun NaviampResponsiveActionRow(
    colors: NaviampColors,
    actions: List<NaviampDetailAction>,
    modifier: Modifier = Modifier,
) {
    if (actions.isEmpty()) return
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val visibleCount = responsiveVisibleActionCount(maxWidth.value, actions.size)
        val visibleActions = actions.take(visibleCount)
        val hiddenActions = actions.drop(visibleCount)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            visibleActions.forEach { action ->
                MiniPlayerIconButton(
                    colors = colors,
                    enabled = action.enabled,
                    icon = action.icon,
                    contentDescription = action.label,
                    onClick = action.onClick,
                    selected = action.selected,
                )
            }
            if (hiddenActions.isNotEmpty()) {
                NaviampRowOverflowMenu(
                    colors = colors,
                    items = hiddenActions.map { action ->
                        NaviampRowMenuItem(action.label, action.icon, action.onClick, action.enabled)
                    },
                    buttonSize = 38.dp,
                    iconSize = 22.dp,
                    selected = hiddenActions.any { it.selected },
                )
            }
        }
    }
}

@Composable
fun NaviampRowOverflowMenu(
    colors: NaviampColors,
    items: List<NaviampRowMenuItem>,
    modifier: Modifier = Modifier,
    buttonSize: androidx.compose.ui.unit.Dp = 28.dp,
    iconSize: androidx.compose.ui.unit.Dp = 17.dp,
    selected: Boolean = false,
    contentDescription: String = stringResource(Res.string.playlist_item_more_actions),
) {
    if (items.isEmpty()) return

    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        NaviampTooltip(contentDescription, colors) {
            IconButton(
                onClick = { expanded = !expanded },
                modifier = Modifier
                    .size(buttonSize)
                    .clip(RoundedCornerShape(buttonSize / 2))
                    .background(if (selected) colors.primaryText.copy(alpha = 0.14f) else Color.Transparent),
            ) {
                Icon(
                    imageVector = NaviampTransportIcons.MoreVertical,
                    contentDescription = contentDescription,
                    tint = if (selected) colors.primaryText else colors.mutedText,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
        NaviampDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            items.forEach { item ->
                if (item.dividerBefore) androidx.compose.material3.HorizontalDivider()
                NaviampDropdownMenuItem(
                    label = item.label,
                    icon = item.icon,
                    enabled = item.enabled,
                    onClick = {
                        expanded = false
                        item.onClick()
                    },
                )
            }
        }
    }
}

private val MenuBackground = Color(0xFF292C36)
private val MenuText = Color(0xFFE7E8EF)
