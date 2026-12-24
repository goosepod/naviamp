package app.naviamp.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.settings.DesktopShortcutPlatform
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.settings3_search_no_results
import app.naviamp.ui.generated.resources.settings3_search_result_count
import app.naviamp.ui.generated.resources.settings3_search_settings
import app.naviamp.ui.generated.resources.settings3_search_shortcut_command
import app.naviamp.ui.generated.resources.settings3_search_shortcut_control
import app.naviamp.ui.generated.resources.settings_language_title
import app.naviamp.ui.generated.resources.settings_title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal const val NaviampSettingsSearchFieldTag = "settings.search.field"
internal const val NaviampSettingsSearchCountTag = "settings.search.count"

internal fun naviampSettingsSearchResultTag(id: NaviampSettingId): String = "settings.search.result:${id.value}"

/**
 * The search field's focus, for the key handling of a window. The window provides it, the Settings shell
 * attaches it to the field, and [LocalNaviampSettingsSearchAttached] says whether there is a field to focus.
 */
internal val LocalNaviampSettingsSearchFocus: ProvidableCompositionLocal<FocusRequester?> = compositionLocalOf { null }

internal val LocalNaviampSettingsSearchAttached: ProvidableCompositionLocal<MutableState<Boolean>?> =
    compositionLocalOf { null }

/** Words the index; a new [language] discards what was built in the earlier one. */
internal class NaviampSettingsSearchResolver(
    val language: Any,
    val resolve: suspend (StringResource) -> String,
)

/** Replaced in tests; Settings otherwise words the index in the language on screen. */
internal val LocalNaviampSettingsSearchResolver = compositionLocalOf<NaviampSettingsSearchResolver?> { null }

/**
 * The index for [context], built off the main thread. Null until there is one in the language on screen;
 * after a change of capabilities or connection the earlier one stays until the next is ready.
 */
@Composable
internal fun rememberNaviampSettingsSearchIndex(
    context: NaviampSettingsContext,
    connection: String?,
): List<NaviampSettingsSearchEntry>? {
    // These words change with the chosen language and with the system's.
    val onScreen = listOf(
        context.interfaceSettings.language,
        stringResource(Res.string.settings_title),
        stringResource(Res.string.settings_language_title),
    )
    val resolver = LocalNaviampSettingsSearchResolver.current
    val language = resolver?.language ?: onScreen
    val available = remember(context) { NaviampSettingsCatalog.available(context).map { it.id } }
    var built by remember { mutableStateOf<Pair<Any, List<NaviampSettingsSearchEntry>>?>(null) }
    LaunchedEffect(language, context.capabilities, connection, available) {
        val resolve: suspend (StringResource) -> String = resolver?.resolve ?: { naviampString(it) }
        built = language to withContext(Dispatchers.Default) { buildSettingsSearchIndex(context, resolve) }
    }
    return built?.takeIf { it.first == language }?.second
}

/** Moves between the field and the results, which sit in different parts of the layout. */
internal class NaviampSettingsSearchFocusTargets(val field: FocusRequester) {
    val firstResult = FocusRequester()
    var hasResults by mutableStateOf(false)
}

/** Escape on an empty field does what Back does, and is left to the window when there is nothing to go back to. */
@Composable
internal fun NaviampSettingsSearchField(
    colors: NaviampColors,
    navigation: NaviampSettingsNavigationState,
    shortcutPlatform: DesktopShortcutPlatform?,
    focus: NaviampSettingsSearchFocusTargets,
) {
    val label = stringResource(Res.string.settings3_search_settings)
    val back = LocalNaviampSettingsBack.current
    val attached = LocalNaviampSettingsSearchAttached.current
    DisposableEffect(attached) {
        attached?.value = true
        onDispose { attached?.value = false }
    }
    // Only a window has the key handling the hint speaks of.
    val hint = shortcutPlatform.takeIf { attached != null }?.let {
        stringResource(
            if (it == DesktopShortcutPlatform.MacOS) {
                Res.string.settings3_search_shortcut_command
            } else {
                Res.string.settings3_search_shortcut_control
            },
        )
    }
    // A resize that adds or removes the sidebar moves the field, which drops its focus. Whether it had it is
    // read while composing, before the move.
    val presentation = LocalNaviampSettingsPresentation.current
    var focused by remember { mutableStateOf(false) }
    val refocus = remember(presentation) { focused }
    LaunchedEffect(presentation) {
        if (refocus) {
            withFrameNanos {}
            focus.field.requestFocus()
        }
    }
    NaviampCompactSearchField(
        value = navigation.query,
        placeholder = label,
        colors = colors,
        onValueChange = navigation::updateQuery,
        onClear = { navigation.updateQuery("") },
        showClear = navigation.query.isNotEmpty(),
        height = NaviampMinimumTouchTarget,
        shortcutHint = hint,
        modifier = Modifier
            .testTag(NaviampSettingsSearchFieldTag)
            .focusRequester(focus.field)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                when (event.key) {
                    Key.DirectionDown -> focus.hasResults &&
                        navigation.current == NaviampSettingsDestination.SearchResults &&
                        event.onKeyDown { focus.firstResult.requestFocus() }
                    Key.Escape -> handleSearchEscape(event, navigation, focus, back)
                    else -> false
                }
            }
            .semantics { contentDescription = label },
    )
}

/** Runs [action] on the press and keeps the release from reaching anything else. */
private fun KeyEvent.onKeyDown(action: () -> Unit): Boolean {
    if (type == KeyEventType.KeyDown) action()
    return true
}

/** Clears a query, and otherwise does what Back does. */
private fun handleSearchEscape(
    event: KeyEvent,
    navigation: NaviampSettingsNavigationState,
    focus: NaviampSettingsSearchFocusTargets,
    back: NaviampSettingsBack,
): Boolean {
    if (navigation.query.isNotEmpty()) {
        return event.onKeyDown {
            // The focused row goes with the results.
            focus.field.requestFocus()
            navigation.updateQuery("")
        }
    }
    if (!back.enabled()) return false
    return event.onKeyDown(back.invoke)
}

/** What Back does where Settings is shown, including leaving it. */
internal class NaviampSettingsBack(val enabled: () -> Boolean, val invoke: () -> Unit)

internal val LocalNaviampSettingsBack = compositionLocalOf { NaviampSettingsBack({ false }, {}) }

/** The matches for the query. Choosing one only navigates. */
@Composable
internal fun NaviampSettingsSearchResults(
    context: NaviampSettingsContext,
    navigation: NaviampSettingsNavigationState,
    index: List<NaviampSettingsSearchEntry>?,
    focus: NaviampSettingsSearchFocusTargets,
) {
    val colors = LocalNaviampSettingsColors.current
    val query = navigation.query
    val results = remember(index, query, context) {
        if (index == null) return@remember null
        val available = NaviampSettingsCatalog.available(context).mapTo(mutableSetOf()) { it.id }
        searchSettings(index, query).filter { it.id in available }
    }
    KeepSearchScroll(query, ready = results != null)
    DisposableEffect(focus, results.isNullOrEmpty()) {
        focus.hasResults = !results.isNullOrEmpty()
        onDispose { focus.hasResults = false }
    }
    if (results == null) return
    Text(
        if (results.isEmpty()) {
            stringResource(Res.string.settings3_search_no_results)
        } else {
            pluralStringResource(Res.plurals.settings3_search_result_count, results.size, results.size)
        },
        color = colors.primaryText,
        fontSize = SettingsDetailTitleSize,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .padding(horizontal = 2.dp, vertical = 8.dp)
            .testTag(NaviampSettingsSearchCountTag)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (results.isEmpty()) return
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val back = LocalNaviampSettingsBack.current
    Column(Modifier.semantics { collectionInfo = CollectionInfo(results.size, 1) }) {
        NaviampSettingsGroupCard(title = null) {
            results.forEachIndexed { position, entry ->
                val definition = NaviampSettingsCatalog.definition(entry.id) ?: return@forEachIndexed
                key(entry.id) {
                    val own = remember { FocusRequester() }
                    val requester = if (position == 0) focus.firstResult else own
                    if (navigation.resultToFocus == entry.id) {
                        LaunchedEffect(Unit) {
                            withFrameNanos {}
                            requester.requestFocus()
                            navigation.consumeResultFocus()
                        }
                    }
                    SearchResultRow(
                        entry = entry,
                        definition = definition,
                        context = context,
                        position = position,
                        modifier = Modifier
                            .focusRequester(requester)
                            .onPreviewKeyEvent { event ->
                                when (event.key) {
                                    Key.DirectionDown -> event.onKeyDown { focusManager.moveFocus(FocusDirection.Down) }
                                    Key.DirectionUp -> event.onKeyDown {
                                        if (position == 0) {
                                            focus.field.requestFocus()
                                        } else {
                                            focusManager.moveFocus(FocusDirection.Up)
                                        }
                                    }
                                    Key.Escape -> handleSearchEscape(event, navigation, focus, back)
                                    else -> false
                                }
                            },
                        onClick = {
                            keyboard?.hide()
                            navigation.rememberAnchor(entry.id)
                            navigation.openSetting(usableSettingFor(entry.id, context))
                        },
                    )
                }
            }
        }
    }
}

/**
 * A new query starts at the top, and the same one stays where it was. The position is held here as well as in
 * the page's scroll state, which drops to the top while there is no index to list, as after Settings is
 * recreated or the language changes.
 */
@Composable
private fun KeepSearchScroll(query: String, ready: Boolean) {
    val scrollState = LocalNaviampSettingsPageFrame.current?.scrollState ?: return
    var scrolledQuery by rememberSaveable { mutableStateOf(query) }
    var position by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(query, ready) {
        if (scrolledQuery != query) {
            scrolledQuery = query
            position = 0
            scrollState.scrollTo(0)
        }
        if (!ready) return@LaunchedEffect
        // The list has to have its height before it can be scrolled.
        withFrameNanos {}
        scrollState.scrollTo(position)
        snapshotFlow { scrollState.value }.collect { position = it }
    }
}

/** Whether [this] setting is on its page and can be used there. */
private fun NaviampSettingDefinition.isUsable(context: NaviampSettingsContext): Boolean =
    visible(context) && enabled(context)

/** [id] itself when it can be used, or else the nearest setting above it that decides whether it can. */
private fun usableSettingFor(id: NaviampSettingId, context: NaviampSettingsContext): NaviampSettingId {
    var target = NaviampSettingsCatalog.definition(id) ?: return id
    while (!target.isUsable(context)) {
        target = target.dependsOn?.let(NaviampSettingsCatalog::definition)?.takeIf { it.available(context) } ?: break
    }
    return target.id
}

@Composable
private fun SearchResultRow(
    entry: NaviampSettingsSearchEntry,
    definition: NaviampSettingDefinition,
    context: NaviampSettingsContext,
    position: Int,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalNaviampSettingsColors.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shown = definition.visible(context)
    // A setting its page hides has no value in use. Hidden or disabled, the row says what would bring it back.
    val value = definition.value.takeIf { shown && !definition.private }?.invoke(context)?.resolve()
    val explanation = definition.dependencyExplanation
        ?.takeUnless { definition.isUsable(context) }
        ?.let { explanation ->
            definition.dependsOn?.let(NaviampSettingsCatalog::definition)
                ?.let { parent -> stringResource(explanation, stringResource(parent.title)) }
        }
    Row(
        modifier
            .fillMaxWidth()
            .testTag(naviampSettingsSearchResultTag(entry.id))
            .then(if (focused) Modifier.border(2.dp, colors.settingsValue) else Modifier)
            .semantics { collectionItemInfo = CollectionItemInfo(position, 1, 0, 1) }
            .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onClick)
            .heightIn(min = NaviampMinimumTouchTarget)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(entry.path, color = colors.settingsValue, fontSize = 12.sp, lineHeight = 16.sp)
            Text(
                entry.title,
                color = colors.primaryText,
                fontSize = SettingsDetailRowTitleSize,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            explanation?.let {
                Text(
                    it,
                    color = colors.secondaryText,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
        }
        value?.let {
            Text(
                it,
                color = colors.settingsValue,
                fontSize = 13.sp,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(max = 140.dp),
            )
        }
        Icon(NaviampIcons.ChevronRight, contentDescription = null, tint = colors.secondaryText, modifier = Modifier.size(18.dp))
    }
}
