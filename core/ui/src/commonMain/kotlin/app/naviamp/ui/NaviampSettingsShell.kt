package app.naviamp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.toUpperCase
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.common_back
import app.naviamp.ui.generated.resources.naviamp
import app.naviamp.ui.generated.resources.settings3_search_results
import app.naviamp.ui.generated.resources.settings_title
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

internal const val NaviampSettingsSidebarTag = "settings.sidebar"
internal const val NaviampSettingsDetailTag = "settings.detail"
internal const val NaviampSettingsRootTag = "settings.root"

private val SettingsPaneShape = RoundedCornerShape(12.dp)
/** Longer lines are hard to read, so a wide detail pane centers its page instead of stretching it. */
private val ReadablePageWidth = 764.dp

/** The scrolling area around the page on screen, for pages that drag or that replace the page header. */
@Stable
internal class NaviampSettingsPageFrame(val scrollState: ScrollState, headerHiddenState: MutableState<Boolean>) {
    var viewport by mutableStateOf(Rect.Zero)

    /** An editor with a title and Back of its own hides the ones the shell draws. */
    var headerHidden by headerHiddenState
}

internal val LocalNaviampSettingsPageFrame = compositionLocalOf<NaviampSettingsPageFrame?> { null }

/** The layout the page on screen is shown in. */
internal val LocalNaviampSettingsPresentation = compositionLocalOf { NaviampSettingsPresentation.SinglePane }

/**
 * Settings in the space it is given: the category list and its pages one at a time, or a sidebar beside the
 * open page. The page on screen keeps its place in the composition across layouts, so resizing never
 * recreates it. [searchField] sits below the Settings title, and below the page title when there is no sidebar;
 * there it stays in the same place as pages change, so that typing into it keeps its focus. TV has none.
 */
@Composable
internal fun NaviampSettingsShell(
    colors: NaviampColors,
    context: NaviampSettingsContext,
    navigation: NaviampSettingsNavigationState,
    categorySubtitle: @Composable (NaviampSettingsCategory) -> String?,
    page: @Composable (NaviampSettingsCategory) -> Unit,
    nested: @Composable (NaviampSettingsDestination.Nested) -> Unit,
    searchResults: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    searchField: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(colors.background.copy(alpha = 0.82f), SettingsPaneShape),
    ) {
        val presentation = naviampSettingsPresentation(maxWidth.value, context.television, LocalDensity.current.fontScale)
        val categories = remember(context) { NaviampSettingsCatalog.categories(context) }
        LaunchedEffect(presentation, navigation.current, context) { navigation.ensureSelection(presentation, context) }
        ForgetLostDestinations(context, navigation)
        LaunchedEffect(navigation.highlighted) {
            if (navigation.highlighted != null) {
                delay(NaviampSettingsHighlightMillis)
                navigation.clearHighlight()
            }
        }

        // Pages that still keep navigation of their own register here, so that one handler decides for all
        // of Settings and a layout change cannot put the shell in front of the page it shows.
        val pageBack = remember { NaviampSystemBackDispatcher() }
        NaviampSystemBackHandler(enabled = pageBack.currentHandler != null || navigation.canGoBack(presentation)) {
            pageBack.currentHandler?.invoke() ?: navigation.back(presentation)
        }

        val appBack = LocalNaviampSystemBackDispatcher.current
        // Moving the one field, rather than composing another, keeps its focus and cursor when a resize adds
        // or removes the sidebar.
        val currentSearchField by rememberUpdatedState(searchField)
        val movableSearchField = remember { movableContentOf { currentSearchField?.invoke() } }
        val search: (@Composable () -> Unit)? = movableSearchField.takeUnless {
            searchField == null || presentation == NaviampSettingsPresentation.Television
        }
        val settingsBack = NaviampSettingsBack(
            enabled = { appBack?.currentHandler != null || navigation.canGoBack(presentation) },
            invoke = { appBack?.currentHandler?.invoke() ?: navigation.back(presentation) },
        )

        CompositionLocalProvider(
            LocalNaviampSettingsColors provides colors,
            LocalNaviampSettingsHighlight provides navigation.highlighted,
            LocalNaviampSystemBackDispatcher provides pageBack,
            LocalNaviampSettingsPresentation provides presentation,
            LocalNaviampSettingsBack provides settingsBack,
        ) {
            val listScroll = rememberScrollState()
            val selected = navigation.selectedCategory(presentation)
            // The page two panes show by default, until the state holder has put it on the stack.
            val shown = navigation.current.takeIf { it != NaviampSettingsDestination.Root }
                ?: selected?.let { NaviampSettingsDestination.Category(it) }
                ?: NaviampSettingsDestination.Root
            Row(Modifier.fillMaxSize()) {
                if (presentation.twoPane) {
                    Column(
                        Modifier
                            .width(presentation.sidebarWidthDp.dp)
                            .fillMaxHeight()
                            .background(
                                colors.background.copy(alpha = 0.55f),
                                RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp),
                            )
                            .testTag(NaviampSettingsSidebarTag),
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingsHomeTitle()
                            search?.invoke()
                        }
                        SettingsCategoryList(
                            categories, listScroll, sidebar = true, selected, categorySubtitle, navigation::openCategory,
                            Modifier.weight(1f),
                        )
                    }
                    VerticalDivider(color = colors.border.copy(alpha = 0.4f))
                }
                DetailPane(
                    shown,
                    presentation,
                    navigation,
                    search.takeUnless { presentation.twoPane },
                    Modifier.weight(1f).fillMaxHeight(),
                    list = { listModifier ->
                        SettingsCategoryList(
                            categories, listScroll, sidebar = false, selected, categorySubtitle, navigation::openCategory,
                            listModifier,
                        )
                    },
                ) { destination ->
                    when (destination) {
                        is NaviampSettingsDestination.Category -> page(destination.category)
                        is NaviampSettingsDestination.Nested -> nested(destination)
                        NaviampSettingsDestination.SearchResults -> searchResults()
                        NaviampSettingsDestination.Root -> Unit
                    }
                }
            }
        }
    }
}

/**
 * The category list or the page on screen, under its title and, without a sidebar, the search field. The field
 * keeps its place here whatever is shown below it.
 */
@Composable
private fun DetailPane(
    shown: NaviampSettingsDestination,
    presentation: NaviampSettingsPresentation,
    navigation: NaviampSettingsNavigationState,
    searchField: (@Composable () -> Unit)?,
    modifier: Modifier,
    list: @Composable (Modifier) -> Unit,
    page: @Composable (NaviampSettingsDestination) -> Unit,
) {
    val root = shown == NaviampSettingsDestination.Root
    val headerHidden = remember { mutableStateOf(false) }
    val outerPadding = if (presentation.twoPane) 24.dp else 4.dp
    val headerShown = root || !headerHidden.value
    val column = if (root) Modifier else Modifier.widthIn(max = ReadablePageWidth)

    // A result opened from a search takes the focus off the field, which also puts the keyboard away.
    val opened = !root && shown != NaviampSettingsDestination.SearchResults &&
        NaviampSettingsDestination.SearchResults in navigation.stack
    val pageFocus = remember { FocusRequester() }
    LaunchedEffect(opened, shown) {
        if (opened) {
            withFrameNanos {}
            pageFocus.requestFocus()
        }
    }

    Column(
        modifier.testTag(if (root) NaviampSettingsRootTag else NaviampSettingsDetailTag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (headerShown) {
            Box(Modifier.padding(horizontal = outerPadding).then(column).fillMaxWidth()) {
                if (root) {
                    SettingsHomeTitle()
                } else {
                    val fromSearch = NaviampSettingsDestination.SearchResults in navigation.stack
                    SettingsPageTitle(shown, presentation, fromSearch) { navigation.back(presentation) }
                }
            }
        }
        if (headerShown && searchField != null) {
            Box(Modifier.padding(horizontal = outerPadding).padding(top = 8.dp).then(column).fillMaxWidth()) {
                searchField()
            }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .focusRequester(pageFocus)
                .focusProperties { canFocus = opened }
                .focusable(),
        ) {
            if (root) {
                list(Modifier.fillMaxSize().padding(horizontal = outerPadding))
            } else {
                KeptPage(shown, navigation.stack) {
                    // Below the search field the first section needs more room than below the page title.
                    val topPadding = if (headerShown && searchField != null) 16.dp else 4.dp
                    SettingsPage(outerPadding, topPadding, headerHidden) { page(shown) }
                }
            }
        }
    }
}

/** Shows a page and, while another one is open on top of it, remembers where it was scrolled to. */
@Composable
private fun KeptPage(
    shown: NaviampSettingsDestination,
    stack: List<NaviampSettingsDestination>,
    content: @Composable () -> Unit,
) {
    val pages = rememberSaveableStateHolder()
    var kept by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(stack) {
        val open = stack.mapTo(mutableSetOf()) { it.savedKey() }
        (kept - open).forEach(pages::removeState)
        kept = open
    }
    key(shown.savedKey()) { pages.SaveableStateProvider(shown.savedKey()) { content() } }
}

/**
 * Leaves a page whose setting or category went away while Settings is open. Something that was never there
 * may still be loading, as after a restart, so a restored page is given the time to appear.
 */
@Composable
private fun ForgetLostDestinations(context: NaviampSettingsContext, navigation: NaviampSettingsNavigationState) {
    val available = remember(context) { NaviampSettingsCatalog.available(context).mapTo(mutableSetOf()) { it.id } }
    var previous by remember { mutableStateOf<Set<NaviampSettingId>>(available) }
    LaunchedEffect(available) {
        if (!available.containsAll(previous)) navigation.reconcile(context)
        previous = available
    }
}

@Composable
private fun SettingsHomeTitle() {
    SettingsTitleRow {
        Image(painterResource(Res.drawable.naviamp), contentDescription = null, modifier = Modifier.size(28.dp))
        SettingsTitle(stringResource(Res.string.settings_title), Modifier.weight(1f), oneLine = true)
    }
}

/** The categories under their group labels: cards that fill the pane, or the compact rows of a sidebar. */
@Composable
private fun SettingsCategoryList(
    categories: List<NaviampSettingsCategory>,
    scrollState: ScrollState,
    sidebar: Boolean,
    selected: NaviampSettingsCategory?,
    subtitle: @Composable (NaviampSettingsCategory) -> String?,
    onOpen: (NaviampSettingsCategory) -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(horizontal = if (sidebar) 8.dp else 0.dp)
            .padding(bottom = 12.dp)
            .then(if (sidebar) Modifier.selectableGroup() else Modifier),
    ) {
        categories.groupBy { it.group }.forEach { (group, members) ->
            NaviampSettingsGroupLabel(stringResource(group.title))
            if (sidebar) {
                members.forEach { category ->
                    NaviampSettingsCategoryRow(category, null, category == selected, compact = true) { onOpen(category) }
                }
            } else {
                NaviampSettingsGroupCard(title = null) {
                    members.forEach { category ->
                        NaviampSettingsCategoryRow(category, subtitle(category), selected = false, compact = false) { onOpen(category) }
                    }
                }
            }
        }
    }
}

/** Names a group of categories. Drawn in capitals, but read and found as it is written. */
@Composable
internal fun NaviampSettingsGroupLabel(title: String) {
    Text(
        title.toUpperCase(LocaleList.current),
        color = LocalNaviampSettingsColors.current.secondaryText.copy(alpha = 0.8f),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 1.2.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .padding(start = 10.dp, end = 10.dp, top = 16.dp, bottom = 8.dp)
            .clearAndSetSemantics {
                text = AnnotatedString(title)
                heading()
            },
    )
}

@Composable
private fun SettingsPage(
    outerPadding: Dp,
    topPadding: Dp,
    headerHidden: MutableState<Boolean>,
    content: @Composable () -> Unit,
) {
    val scrollState = rememberScrollState()
    val frame = remember(scrollState) { NaviampSettingsPageFrame(scrollState, headerHidden) }
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { frame.viewport = it.boundsInRoot() }
            .verticalScroll(scrollState)
            .padding(horizontal = outerPadding)
            .padding(top = topPadding, bottom = 12.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = ReadablePageWidth).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CompositionLocalProvider(LocalNaviampSettingsPageFrame provides frame) { content() }
        }
    }
}

@Composable
private fun SettingsPageTitle(
    destination: NaviampSettingsDestination,
    presentation: NaviampSettingsPresentation,
    fromSearch: Boolean,
    onBack: () -> Unit,
) {
    val colors = LocalNaviampSettingsColors.current
    val category = (destination as? NaviampSettingsDestination.Category)?.category
    SettingsTitleRow {
        // Beside the category list a category page has nothing to go back to, so it shows its icon instead,
        // unless it was opened from the search results.
        if (presentation.twoPane && category != null && !fromSearch) {
            NaviampSettingsCategoryIcon(category, 40.dp)
        } else {
            IconButton(onClick = onBack, modifier = Modifier.size(NaviampMinimumTouchTarget)) {
                Box(
                    Modifier
                        .size(36.dp)
                        .background(colors.primaryText.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                        .border(1.dp, colors.border.copy(alpha = 0.4f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NaviampIcons.Back,
                        contentDescription = stringResource(Res.string.common_back),
                        tint = colors.primaryText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        val title = when (destination) {
            is NaviampSettingsDestination.Category -> destination.category.title
            is NaviampSettingsDestination.Nested -> {
                val definition = NaviampSettingsCatalog.definition(destination.setting)
                definition?.section?.takeIf { it.ownPage }?.title ?: definition?.title ?: destination.category.title
            }
            NaviampSettingsDestination.SearchResults -> Res.string.settings3_search_results
            NaviampSettingsDestination.Root -> Res.string.settings_title
        }
        SettingsTitle(stringResource(title), Modifier.weight(1f))
    }
}

@Composable
private fun SettingsTitleRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** [oneLine] shrinks a single long word to the width of a sidebar instead of breaking it. */
@Composable
private fun SettingsTitle(title: String, modifier: Modifier, oneLine: Boolean = false) {
    BasicText(
        title,
        style = LocalTextStyle.current.merge(
            color = LocalNaviampSettingsColors.current.primaryText,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.Bold,
        ),
        maxLines = if (oneLine) 1 else Int.MAX_VALUE,
        softWrap = !oneLine,
        autoSize = if (oneLine) TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 22.sp, stepSize = 0.5.sp) else null,
        modifier = modifier.semantics { heading() },
    )
}
