package app.naviamp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue

/** One level of Settings. */
internal sealed interface NaviampSettingsDestination {
    data object Root : NaviampSettingsDestination

    data class Category(val category: NaviampSettingsCategory) : NaviampSettingsDestination

    /** A choice page or dedicated editor below a category. */
    data class Nested(
        val category: NaviampSettingsCategory,
        val setting: NaviampSettingId,
    ) : NaviampSettingsDestination

    data object SearchResults : NaviampSettingsDestination
}

/**
 * Where the user is in Settings, shared by every presentation. It only tracks navigation and never
 * reads or writes a setting.
 */
internal class NaviampSettingsNavigationState {
    /** Never empty; the first entry is always [NaviampSettingsDestination.Root]. */
    var stack: List<NaviampSettingsDestination>
        get() = stackState
        private set(value) {
            // A draft belongs to the page on top and goes away with it.
            if (value.last() != stackState.last()) pendingCancel = null
            stackState = value
        }
    private var stackState by mutableStateOf<List<NaviampSettingsDestination>>(listOf(NaviampSettingsDestination.Root))
    val current: NaviampSettingsDestination
        get() = stack.last()
    var query by mutableStateOf("")
        private set
    var highlighted by mutableStateOf<NaviampSettingId?>(null)
        private set
    var expandedSections by mutableStateOf(emptySet<String>())
        private set
    private var anchors by mutableStateOf(emptyMap<NaviampSettingsDestination, NaviampSettingId>())

    /** The result Back returned to, until the list has focused it. */
    var resultToFocus by mutableStateOf<NaviampSettingId?>(null)
        private set

    /** Belongs to the editor on screen, so it is not saved. */
    private var pendingCancel by mutableStateOf<(() -> Unit)?>(null)

    /** The category whose page is open; two panes show Playback until one is chosen. */
    fun selectedCategory(presentation: NaviampSettingsPresentation): NaviampSettingsCategory? =
        stack.asReversed().firstNotNullOfOrNull { it.category }
            ?: NaviampSettingsCategory.Playback.takeIf { presentation.twoPane }

    /** Choosing from the category list starts over from it, which also ends a search. */
    fun openCategory(category: NaviampSettingsCategory) {
        highlighted = null
        query = ""
        forgetSearchAnchor()
        stack = listOf(NaviampSettingsDestination.Root, NaviampSettingsDestination.Category(category))
    }

    /**
     * Follows a link from one category page to another. In one pane Back returns to the page with the link;
     * beside the sidebar this is the same as choosing the category there, unless the page was opened from a
     * search result, whose way back to the search is kept.
     */
    fun openLinkedCategory(category: NaviampSettingsCategory, presentation: NaviampSettingsPresentation) {
        val fromSearch = NaviampSettingsDestination.SearchResults in stack
        if (presentation.twoPane && !fromSearch) return openCategory(category)
        val destination = NaviampSettingsDestination.Category(category)
        highlighted = null
        // Links can lead in a circle; each page is listed once, where it was last opened.
        stack = stack - destination + destination
    }

    /**
     * Puts the category that two panes show by default on the stack, so its page and anchors carry over
     * when the layout narrows to one pane. Call it whenever the presentation is applied.
     */
    fun ensureSelection(presentation: NaviampSettingsPresentation, context: NaviampSettingsContext) {
        if (!presentation.twoPane || current != NaviampSettingsDestination.Root) return
        val categories = NaviampSettingsCatalog.categories(context)
        val category = NaviampSettingsCategory.Playback.takeIf { it in categories }
            ?: categories.firstOrNull()
            ?: return
        stack = stack + NaviampSettingsDestination.Category(category)
    }

    fun openNested(setting: NaviampSettingId) {
        val category = NaviampSettingsCatalog.definition(setting)?.section?.category ?: return
        val destination = NaviampSettingsDestination.Nested(category, setting)
        if (current == destination) return
        highlighted = null
        val parents = if (current.category == category) {
            stack
        } else {
            stackThroughSearch() + NaviampSettingsDestination.Category(category)
        }
        stack = parents + destination
    }

    /**
     * Goes to the page that holds [setting] and points it out, keeping any search to return to. From a search,
     * a page below its category page opens on the results, so that one Back returns to them.
     */
    fun openSetting(setting: NaviampSettingId) {
        val definition = NaviampSettingsCatalog.definition(setting) ?: return
        if (definition.advanced) expandedSections = expandedSections + definition.section.id
        highlighted = setting
        val page = NaviampSettingsDestination.Category(definition.section.category)
        val parents = stackThroughSearch()
        stack = if (definition.section.ownPage) {
            // The section's page is opened by its first setting, whichever one is being pointed out.
            val opener = NaviampSettingsCatalog.definitions.first { it.section == definition.section }.id
            val own = NaviampSettingsDestination.Nested(page.category, opener)
            if (NaviampSettingsDestination.SearchResults in parents) parents + own else parents + page + own
        } else {
            parents + page
        }
    }

    fun updateQuery(text: String) {
        if (text == query) return
        query = text
        // The result last chosen belongs to the earlier query.
        forgetSearchAnchor()
        val search = stack.indexOf(NaviampSettingsDestination.SearchResults)
        if (text.isNotBlank()) {
            highlighted = null
            stack = if (search < 0) stack + NaviampSettingsDestination.SearchResults else stack.take(search + 1)
        } else if (search >= 0) {
            // A page opened from a result stays on screen; otherwise return to where the search began.
            stack = if (search == stack.lastIndex) {
                stack.take(search)
            } else {
                val opened = stack.drop(search + 1)
                // A page opened straight from a result gets back the category page it sits below.
                val above = (opened.first() as? NaviampSettingsDestination.Nested)
                    ?.let { NaviampSettingsDestination.Category(it.category) }
                listOf(NaviampSettingsDestination.Root) + listOfNotNull(above) + opened
            }
        }
    }

    fun consumeResultFocus() {
        resultToFocus = null
    }

    fun toggleSection(sectionId: String) {
        expandedSections =
            if (sectionId in expandedSections) expandedSections - sectionId else expandedSections + sectionId
    }

    fun rememberAnchor(setting: NaviampSettingId) {
        anchors = anchors + (current to setting)
    }

    fun anchorFor(destination: NaviampSettingsDestination): NaviampSettingId? = anchors[destination]

    /** Registers how to drop a draft or pending choice; pass null when there is none any more. */
    fun registerPendingCancel(cancel: (() -> Unit)?) {
        pendingCancel = cancel
    }

    /** Whether [back] has something to do here; when it has not, Back leaves Settings. */
    fun canGoBack(presentation: NaviampSettingsPresentation): Boolean = when {
        pendingCancel != null -> true
        stack.size == 1 -> false
        else -> !(presentation.twoPane && stack.size == 2 && current is NaviampSettingsDestination.Category)
    }

    /**
     * Cancels a pending draft, or else pops one level. Returns false when Back should leave Settings,
     * which in two panes includes a category page because its list is already on screen.
     */
    fun back(presentation: NaviampSettingsPresentation): Boolean {
        pendingCancel?.let { cancel ->
            pendingCancel = null
            cancel()
            return true
        }
        if (!canGoBack(presentation)) return false
        highlighted = null
        if (current == NaviampSettingsDestination.SearchResults) {
            query = ""
            forgetSearchAnchor()
        }
        stack = stack.dropLast(1)
        if (current == NaviampSettingsDestination.SearchResults) {
            resultToFocus = anchors[NaviampSettingsDestination.SearchResults]
        }
        return true
    }

    /** Drops destinations that no longer exist here, falling back to the nearest one that does. */
    fun reconcile(context: NaviampSettingsContext) {
        val categories = NaviampSettingsCatalog.categories(context)
        val settings = NaviampSettingsCatalog.available(context).mapTo(mutableSetOf()) { it.id }
        val kept = stack.filter { destination ->
            when (destination) {
                NaviampSettingsDestination.Root, NaviampSettingsDestination.SearchResults -> true
                is NaviampSettingsDestination.Category -> destination.category in categories
                is NaviampSettingsDestination.Nested ->
                    destination.category in categories && destination.setting in settings
            }
        }
        stack = kept
        if (highlighted !in settings) highlighted = null
    }

    fun clearHighlight() {
        highlighted = null
    }

    /** The levels a page opened from here sits on: the search to return to, or else the root. */
    private fun stackThroughSearch(): List<NaviampSettingsDestination> {
        val search = stack.indexOf(NaviampSettingsDestination.SearchResults)
        return if (search < 0) listOf(NaviampSettingsDestination.Root) else stack.take(search + 1)
    }

    private fun forgetSearchAnchor() {
        resultToFocus = null
        anchors = anchors - NaviampSettingsDestination.SearchResults
    }

    companion object {
        /** Saves stable IDs only, so the state survives recreation and a change of language. */
        val Saver: Saver<NaviampSettingsNavigationState, Any> = Saver(
            save = { state ->
                arrayListOf(
                    ArrayList(state.stack.map { it.savedKey() }),
                    arrayListOf(state.query, state.highlighted?.value.orEmpty()),
                    ArrayList(state.expandedSections),
                    ArrayList(state.anchors.flatMap { (destination, setting) ->
                        listOf(destination.savedKey(), setting.value)
                    }),
                )
            },
            restore = { saved ->
                val (stack, text, sections, anchors) = (saved as List<*>).map { entry ->
                    (entry as List<*>).map { it as String }
                }
                NaviampSettingsNavigationState().also { state ->
                    state.stack = listOf(NaviampSettingsDestination.Root) +
                        stack.mapNotNull(::destinationFor).filter { it != NaviampSettingsDestination.Root }
                    state.query = text[0]
                    state.highlighted = settingFor(text[1])
                    state.expandedSections = sections.toSet()
                    state.anchors = anchors.chunked(2).mapNotNull { (destinationKey, settingId) ->
                        val destination = destinationFor(destinationKey) ?: return@mapNotNull null
                        val setting = settingFor(settingId) ?: return@mapNotNull null
                        destination to setting
                    }.toMap()
                }
            },
        )
    }
}

private val NaviampSettingsDestination.category: NaviampSettingsCategory?
    get() = when (this) {
        is NaviampSettingsDestination.Category -> category
        is NaviampSettingsDestination.Nested -> category
        NaviampSettingsDestination.Root, NaviampSettingsDestination.SearchResults -> null
    }

/** Stable across launches, languages and releases. */
internal fun NaviampSettingsDestination.savedKey(): String = when (this) {
    NaviampSettingsDestination.Root -> "root"
    NaviampSettingsDestination.SearchResults -> "search"
    is NaviampSettingsDestination.Category -> "category:${category.id}"
    is NaviampSettingsDestination.Nested -> "nested:${setting.value}"
}

/** Null for a category or setting this build does not have. */
private fun destinationFor(key: String): NaviampSettingsDestination? {
    val id = key.substringAfter(':')
    return when (key.substringBefore(':')) {
        "root" -> NaviampSettingsDestination.Root
        "search" -> NaviampSettingsDestination.SearchResults
        "category" -> NaviampSettingsCategory.entries.firstOrNull { it.id == id }
            ?.let { NaviampSettingsDestination.Category(it) }
        "nested" -> NaviampSettingsCatalog.definition(NaviampSettingId(id))
            ?.let { NaviampSettingsDestination.Nested(it.section.category, it.id) }
        else -> null
    }
}

private fun settingFor(id: String): NaviampSettingId? =
    NaviampSettingsCatalog.definition(NaviampSettingId(id))?.id
