package app.naviamp.ui

/** How Settings is laid out. Derived from the space and surface it has, never stored. */
internal enum class NaviampSettingsPresentation {
    SinglePane,
    CompactSidebar,
    WideSidebar,
    Television;

    /** The category list stays on screen beside the selected page. */
    val twoPane: Boolean
        get() = this == CompactSidebar || this == WideSidebar

    val sidebarWidthDp: Float
        get() = when (this) {
            CompactSidebar -> CompactSidebarWidthDp
            WideSidebar -> WideSidebarWidthDp
            SinglePane, Television -> 0f
        }
}

private const val CompactSidebarFromDp = 760f
private const val WideSidebarFromDp = 970f
private const val CompactSidebarWidthDp = 236f
private const val WideSidebarWidthDp = 280f
private const val NaviampSettingsMinimumDetailWidthDp = 420f

/**
 * [availableWidthDp] is the width measured inside the Settings area. Where a sidebar would leave the detail
 * pane narrower than its minimum at [fontScale], the next smaller layout is used.
 */
internal fun naviampSettingsPresentation(
    availableWidthDp: Float,
    television: Boolean,
    fontScale: Float = 1f,
): NaviampSettingsPresentation {
    if (television) return NaviampSettingsPresentation.Television
    fun fits(presentation: NaviampSettingsPresentation, fromDp: Float) = availableWidthDp >= fromDp &&
        availableWidthDp - presentation.sidebarWidthDp >= NaviampSettingsMinimumDetailWidthDp * fontScale
    return when {
        fits(NaviampSettingsPresentation.WideSidebar, WideSidebarFromDp) -> NaviampSettingsPresentation.WideSidebar
        fits(NaviampSettingsPresentation.CompactSidebar, CompactSidebarFromDp) -> NaviampSettingsPresentation.CompactSidebar
        else -> NaviampSettingsPresentation.SinglePane
    }
}
