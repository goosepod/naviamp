package app.naviamp.ui

/** A Cast device the shared "Play on" picker can list. */
data class NaviampCastPickerTargetUi(val id: String, val displayName: String)

enum class NaviampCastPickerProblemUi { Discovery, Connection, TargetLost }

/** In-app Cast discovery as the shared "Play on" picker shows it. */
data class NaviampCastPickerUi(
    val visible: Boolean = false,
    val targets: List<NaviampCastPickerTargetUi> = emptyList(),
    val connectingTargetId: String? = null,
    val selectedTargetId: String? = null,
    val problem: NaviampCastPickerProblemUi? = null,
)
