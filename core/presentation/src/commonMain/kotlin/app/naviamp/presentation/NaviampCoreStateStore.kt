package app.naviamp.presentation

import app.naviamp.ui.NaviampAppShellUiState
import app.naviamp.ui.NaviampSettingsSyncUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The complete host-independent state rendered by a Naviamp application. */
data class NaviampCoreState(
    val shell: NaviampAppShellUiState = NaviampAppShellUiState(),
    val settingsSync: NaviampSettingsSyncUi = NaviampSettingsSyncUi(),
    val overlays: NaviampCoreOverlayState = NaviampCoreOverlayState(),
    val sourceGeneration: Long = 0L,
    val playbackSelectionGeneration: Long = 0L,
    val readyPlaybackSelectionGeneration: Long = -1L,
    val failedPlaybackSelectionGeneration: Long = -1L,
    val playbackIntentGeneration: Long = 0L,
)

data class NaviampCoreOverlayState(
    val statsForNerdsVisible: Boolean = false,
    /** The one owner of transient status messages; rendered by the shared bottom notice stack. */
    val status: app.naviamp.ui.NaviampStatusNotice? = null,
    val statusSequence: Long = 0L,
    val busyMessage: app.naviamp.ui.NaviampLabel? = null,
    val radioNotice: app.naviamp.domain.radio.RadioBuildDiagnostics? = null,
    val queueUndo: app.naviamp.ui.NaviampQueueUndoUi? = null,
    val somethingNewNotice: app.naviamp.ui.NaviampSomethingNewNotice? = null,
    val debugReport: app.naviamp.ui.NaviampDebugReportUi? = null,
    val crashNotice: app.naviamp.ui.NaviampCrashNoticeUi? = null,
)

/** Whether the session is offline; server-side changes such as playlist edits are not attempted then. */
internal fun NaviampCoreStateStore.connectionOffline(): Boolean = state.value.shell.connectionSettings.connection.offline

/** Offline, or with Offline Mode on, which can be before the saved session is restored. */
internal fun NaviampCoreState.isOffline(): Boolean =
    shell.connectionSettings.connection.offline || shell.cache.settings.offlineModeEnabled

/**
 * Single state owner for the product graph. Feature controllers update slices through this store;
 * hosts only collect [state].
 */
class NaviampCoreStateStore(initialState: NaviampCoreState = NaviampCoreState()) {
    private val mutableState = MutableStateFlow(initialState)

    val state: StateFlow<NaviampCoreState> = mutableState.asStateFlow()

    fun update(transform: (NaviampCoreState) -> NaviampCoreState) {
        mutableState.update(transform)
    }

    fun updateShell(transform: (NaviampAppShellUiState) -> NaviampAppShellUiState) {
        update { current -> current.copy(shell = transform(current.shell)) }
    }

    fun replace(state: NaviampCoreState) {
        mutableState.value = state
    }
}
