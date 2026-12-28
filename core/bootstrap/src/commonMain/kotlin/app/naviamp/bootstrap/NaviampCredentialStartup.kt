package app.naviamp.bootstrap

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.storage.StorageCredentialServiceException
import app.naviamp.storage.StorageCredentialServiceFailure
import app.naviamp.ui.NaviampRecoveryFailureScreen
import app.naviamp.ui.NaviampRecoveryFailureUi
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface NaviampCredentialStartupState {
    data object Preparing : NaviampCredentialStartupState
    data object Ready : NaviampCredentialStartupState
    data class Failed(val failure: NaviampRecoveryFailureUi) : NaviampCredentialStartupState
}

/**
 * Holds application startup until stored credentials can be read. Opening the application without
 * them would show signed-out connections that a later save could store over the real ones.
 *
 * [prepare] may block on a keyring prompt, so it runs in [workContext]. Hosts whose secure store is
 * always present pass null and are ready immediately.
 */
class NaviampCredentialStartupController(
    private val scope: CoroutineScope,
    private val workContext: CoroutineContext,
    private val prepare: (() -> Unit)?,
) {
    private val mutableState = MutableStateFlow<NaviampCredentialStartupState>(
        if (prepare == null) NaviampCredentialStartupState.Ready else NaviampCredentialStartupState.Preparing,
    )
    val state: StateFlow<NaviampCredentialStartupState> = mutableState.asStateFlow()

    init {
        attempt()
    }

    fun retry() {
        if (mutableState.value !is NaviampCredentialStartupState.Failed) return
        mutableState.value = NaviampCredentialStartupState.Preparing
        attempt()
    }

    private fun attempt() {
        val prepare = prepare ?: return
        scope.launch {
            // The failure stays a value inside the work context, so it can never escape the scope.
            val failure = withContext(workContext) {
                try {
                    prepare()
                    null
                } catch (failure: Exception) {
                    failure
                }
            }
            mutableState.value = if (failure == null) {
                NaviampCredentialStartupState.Ready
            } else {
                val (event, status) = when ((failure as? StorageCredentialServiceException)?.reason) {
                    StorageCredentialServiceFailure.Locked ->
                        "credentials.startup.locked" to NaviampRecoveryFailureUi.SecureStorageLocked
                    StorageCredentialServiceFailure.InvalidKey ->
                        "credentials.startup.invalid-key" to NaviampRecoveryFailureUi.SecureStorageKeyInvalid
                    StorageCredentialServiceFailure.Unavailable, null ->
                        "credentials.startup.unavailable" to NaviampRecoveryFailureUi.SecureStorageUnavailable
                }
                NaviampLog.warn(event)
                NaviampCredentialStartupState.Failed(status)
            }
        }
    }
}

/** What the window shows until the application can open. */
@Composable
fun NaviampCredentialStartupScreen(controller: NaviampCredentialStartupController) {
    val state by controller.state.collectAsState()
    val failure = (state as? NaviampCredentialStartupState.Failed)?.failure
    NaviampRecoveryFailureScreen(
        failure = failure, starting = failure == null, overlay = false,
        confirmReset = false, resetAvailable = false,
        onRetry = controller::retry, onDismiss = {}, onRequestReset = {}, onConfirmReset = {}, onCancelReset = {},
        // An open keyring answers almost at once; only a real wait deserves a progress indicator.
        progressDelayMillis = 400,
    )
}
