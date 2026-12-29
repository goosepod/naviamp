package app.naviamp.bootstrap

import app.naviamp.storage.StorageCredentialServiceException
import app.naviamp.storage.StorageCredentialServiceFailure
import app.naviamp.ui.NaviampRecoveryFailureUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCredentialStartupControllerTest {
    @Test
    fun hostWithoutASeparateSecureServiceIsReadyImmediately() = runTest {
        val controller = NaviampCredentialStartupController(this, StandardTestDispatcher(testScheduler), null)

        assertEquals(NaviampCredentialStartupState.Ready, controller.state.value)
    }

    @Test
    fun staysPreparingUntilTheStoreAnswers() = runTest {
        val controller = NaviampCredentialStartupController(this, StandardTestDispatcher(testScheduler)) {}

        assertEquals(NaviampCredentialStartupState.Preparing, controller.state.value)
        runCurrent()
        assertEquals(NaviampCredentialStartupState.Ready, controller.state.value)
    }

    @Test
    fun failuresAreReportedAndRetryRecoversWhenTheServiceReturns() = runTest {
        var failure: Exception? = service(StorageCredentialServiceFailure.Unavailable)
        var attempts = 0
        val controller = NaviampCredentialStartupController(this, StandardTestDispatcher(testScheduler)) {
            attempts++
            failure?.let { throw it }
        }
        runCurrent()
        assertEquals(failed(NaviampRecoveryFailureUi.SecureStorageUnavailable), controller.state.value)

        failure = service(StorageCredentialServiceFailure.Locked)
        controller.retry()
        controller.retry()
        assertEquals(NaviampCredentialStartupState.Preparing, controller.state.value)
        runCurrent()
        assertEquals(failed(NaviampRecoveryFailureUi.SecureStorageLocked), controller.state.value)
        assertEquals(2, attempts)

        failure = service(StorageCredentialServiceFailure.InvalidKey)
        controller.retry()
        runCurrent()
        assertEquals(failed(NaviampRecoveryFailureUi.SecureStorageKeyInvalid), controller.state.value)

        failure = null
        controller.retry()
        runCurrent()
        assertEquals(NaviampCredentialStartupState.Ready, controller.state.value)

        controller.retry()
        runCurrent()
        assertEquals(4, attempts)
    }

    @Test
    fun unexpectedFailureIsAStatusInsteadOfAnUncaughtError() = runTest {
        val controller = NaviampCredentialStartupController(this, StandardTestDispatcher(testScheduler)) {
            error("unexpected")
        }
        runCurrent()

        assertEquals(failed(NaviampRecoveryFailureUi.SecureStorageUnavailable), controller.state.value)
    }

    private fun service(reason: StorageCredentialServiceFailure) = StorageCredentialServiceException(reason, "test")

    private fun failed(failure: NaviampRecoveryFailureUi) = NaviampCredentialStartupState.Failed(failure)
}
