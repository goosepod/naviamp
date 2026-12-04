package app.naviamp.ui

import app.naviamp.domain.provider.SearchStatus
import app.naviamp.ui.generated.resources.*

/** What the Library page reports beside its items, worded by the UI in the selected language. */
sealed class NaviampLibraryStatus : NaviampLabel.Status {
    data object Disconnected : NaviampLibraryStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.library_status_disconnected)
    }
    data object Loading : NaviampLibraryStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.tv_loading)
    }
    data object Refreshing : NaviampLibraryStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.tv_loading)
    }
    data object Scanning : NaviampLibraryStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.library_status_scanning)
    }
    data class LoadFailed(val providerMessage: String? = null) : NaviampLibraryStatus() {
        override val label: NaviampLabel get() =
            providerMessageOr(providerMessage) { naviampLabel(Res.string.library_status_load_failed) }
    }
}

/** A search's status in the selected language; a provider's own failure message is shown as it is. */
fun SearchStatus.label(): NaviampLabel = when (this) {
    SearchStatus.Searching -> naviampLabel(Res.string.search_searching)
    SearchStatus.Disconnected -> naviampLabel(Res.string.search_status_disconnected)
    SearchStatus.NoMatches -> naviampLabel(Res.string.search_no_matches)
    is SearchStatus.Matches -> naviampPluralLabel(Res.plurals.search_status_matches, count)
    is SearchStatus.Failed -> providerMessageOr(providerMessage) { naviampLabel(Res.string.search_status_failed) }
}
