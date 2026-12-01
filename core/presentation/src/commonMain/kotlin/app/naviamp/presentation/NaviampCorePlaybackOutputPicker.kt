package app.naviamp.presentation

import app.naviamp.app.NaviampPlaybackOutputSelection
import app.naviamp.app.NaviampPlaybackOutputSelectionController
import app.naviamp.app.NaviampRemoteOutputKind
import app.naviamp.ui.NaviampCastPickerUi
import app.naviamp.ui.NaviampConnectPeerPresenceUi
import app.naviamp.ui.NaviampConnectPlaybackDestinationUiStatus
import app.naviamp.ui.NaviampConnectSettingsUi
import app.naviamp.ui.NaviampPlaybackOutputKind
import app.naviamp.ui.NaviampPlaybackOutputPickerActions
import app.naviamp.ui.NaviampPlaybackOutputPickerUi
import app.naviamp.ui.NaviampPlaybackOutputRowUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The presence watch owner while the "Play on" picker is on screen. */
internal const val NaviampOutputPickerPresenceOwner = "picker"

internal const val NaviampOutputPickerLocalRowId = "local"
internal const val NaviampOutputPickerCastChooserRowId = "cast-chooser"

/**
 * The one "Play on" picker opened from Now Playing: This device, the trusted Connect devices with
 * their live status, and Cast (in-app Cast devices, or the system Cast chooser where the app cannot
 * list them). Choosing a device while something plays here asks to continue it there first.
 */
internal class NaviampCorePlaybackOutputPicker(
    scope: CoroutineScope,
    private val coreState: StateFlow<NaviampCoreState>,
    private val connect: NaviampCoreConnectController?,
    private val castPicker: NaviampCoreCastPickerController?,
    private val showCastRoutePicker: (() -> Unit)?,
    private val outputs: NaviampPlaybackOutputSelectionController,
    private val selectCastTarget: (String, () -> Unit) -> Unit,
    private val selectLocalCast: () -> Unit,
) {
    private val visible = MutableStateFlow(false)
    private val continueTargetId = MutableStateFlow<String?>(null)
    private val currentConnect: NaviampConnectSettingsUi get() = coreState.value.shell.connect
    private val connectState = coreState.map { it.shell.connect }.distinctUntilChanged()

    val state: StateFlow<NaviampPlaybackOutputPickerUi> = combine(
        visible,
        continueTargetId,
        connectState,
        castPicker?.state ?: flowOf<NaviampCastPickerUi?>(null),
        outputs.state,
    ) { shown, continueId, connectUi, cast, output ->
        naviampPlaybackOutputPickerUi(
            visible = shown,
            continueTargetId = continueId,
            connect = connectUi,
            cast = cast,
            castChooser = castPicker == null && showCastRoutePicker != null,
            castSelected = output.isCast(),
        )
    }.stateIn(scope, SharingStarted.Eagerly, NaviampPlaybackOutputPickerUi())

    init {
        // A device that refused Continue for a missing account brings the picker back with sign-in.
        scope.launch {
            connectState.map { it.pickerSignInFirstDeviceId }.distinctUntilChanged().collect { deviceId ->
                if (deviceId != null) show()
            }
        }
    }

    /** Opening from Now Playing: the shared picker, or the system Cast chooser when it is the only output. */
    fun open() {
        if (castPicker != null || currentConnect.connectOutputsAvailable) show() else showCastRoutePicker?.invoke()
    }

    private fun show() {
        if (visible.value) return
        visible.value = true
        connect?.watchPresence(NaviampOutputPickerPresenceOwner, true)
        castPicker?.show()
    }

    fun dismiss() {
        continueTargetId.value = null
        connect?.dismissPickerSignInFirst()
        if (!visible.value) return
        visible.value = false
        connect?.watchPresence(NaviampOutputPickerPresenceOwner, false)
        castPicker?.dismiss()
    }

    fun select(row: NaviampPlaybackOutputRowUi) {
        if (!visible.value || !row.enabled) return
        when (row.kind) {
            NaviampPlaybackOutputKind.Local -> selectLocal()
            NaviampPlaybackOutputKind.Connect -> selectConnect(row)
            NaviampPlaybackOutputKind.Cast -> selectCastTarget(row.id, ::dismiss)
            NaviampPlaybackOutputKind.CastChooser -> {
                dismiss()
                showCastRoutePicker?.invoke()
            }
        }
    }

    private fun selectLocal() {
        val connectUi = currentConnect
        if (outputs.state.value.isCast()) selectLocalCast()
        if (connectUi.selectedPlaybackDeviceId != null || connectUi.trustedDevices.any { it.lastUsed }) {
            connect?.choosePlaybackDevice(null)
        }
        dismiss()
    }

    private fun selectConnect(row: NaviampPlaybackOutputRowUi) {
        val controller = connect ?: return
        when {
            // Something is loaded here and still plays here, even when this device is already
            // connected to an idle one: nothing moves until the user confirms Continue.
            controller.canContinueLocalQueue() -> continueTargetId.value = row.id
            row.selected && currentConnect.playbackDestinationStatus ==
                NaviampConnectPlaybackDestinationUiStatus.Connected -> dismiss()
            else -> {
                controller.choosePlaybackDevice(row.id)
                dismiss()
            }
        }
    }

    fun confirmContinue() {
        val deviceId = continueTargetId.value ?: return
        dismiss()
        connect?.continueOn(deviceId)
    }

    fun cancelContinue() {
        continueTargetId.value = null
    }

    fun signInFirst() {
        val deviceId = state.value.signInFirstTarget ?: return
        // The post-connect sheet takes over; the retry stays pending in the Connect controller.
        connect?.signInFirst(deviceId)
        dismiss()
    }

    fun retryCast() {
        castPicker?.retry()
    }

    val actions = NaviampPlaybackOutputPickerActions(
        onSelect = ::select,
        onConfirmContinue = ::confirmContinue,
        onCancelContinue = ::cancelContinue,
        onSignInFirst = ::signInFirst,
        onRetryCast = ::retryCast,
        onDismiss = ::dismiss,
    )
}

private fun NaviampPlaybackOutputSelection.isCast(): Boolean =
    (this as? NaviampPlaybackOutputSelection.Remote)?.target?.kind == NaviampRemoteOutputKind.Cast

/** Merges This device, the trusted Connect playback devices and Cast into the picker's rows. */
internal fun naviampPlaybackOutputPickerUi(
    visible: Boolean,
    continueTargetId: String?,
    connect: NaviampConnectSettingsUi,
    cast: NaviampCastPickerUi?,
    castChooser: Boolean,
    castSelected: Boolean,
): NaviampPlaybackOutputPickerUi {
    val connectRows = if (!connect.connectOutputsAvailable) emptyList() else connect.trustedDevices
        .filter { it.playbackTarget }
        .map { device ->
            NaviampPlaybackOutputRowUi(
                id = device.deviceId,
                kind = NaviampPlaybackOutputKind.Connect,
                name = device.displayName,
                presence = device.presence,
                nowPlayingTitle = device.nowPlayingTitle,
                lastUsed = device.lastUsed,
                selected = !castSelected && device.deviceId == connect.selectedPlaybackDeviceId,
                enabled = device.reconnectAvailable && device.presence != NaviampConnectPeerPresenceUi.Offline &&
                    device.presence != NaviampConnectPeerPresenceUi.ConnectAgain,
            )
        }
    val rows = buildList {
        add(
            NaviampPlaybackOutputRowUi(
                id = NaviampOutputPickerLocalRowId,
                kind = NaviampPlaybackOutputKind.Local,
                name = connect.localDeviceName,
                selected = !castSelected && connect.selectedPlaybackDeviceId == null,
            ),
        )
        addAll(connectRows)
        cast?.targets?.forEach { target ->
            add(
                NaviampPlaybackOutputRowUi(
                    id = target.id,
                    kind = NaviampPlaybackOutputKind.Cast,
                    name = target.displayName,
                    selected = target.id == cast.selectedTargetId,
                    connecting = target.id == cast.connectingTargetId,
                ),
            )
        }
        if (castChooser && cast == null) {
            add(
                NaviampPlaybackOutputRowUi(
                    id = NaviampOutputPickerCastChooserRowId,
                    kind = NaviampPlaybackOutputKind.CastChooser,
                    name = "",
                    selected = castSelected,
                ),
            )
        }
    }
    return NaviampPlaybackOutputPickerUi(
        visible = visible,
        rows = rows,
        continueTarget = continueTargetId?.let { id -> connectRows.firstOrNull { it.id == id } },
        signInFirstTarget = connect.pickerSignInFirstDeviceId?.takeIf { id -> connectRows.any { it.id == id } },
        castProblem = cast?.problem,
        castSearching = cast != null && cast.targets.isEmpty() && cast.problem == null,
        // The same rule as the Now Playing button's label.
        castOnly = !connect.connectOutputsAvailable,
    )
}
