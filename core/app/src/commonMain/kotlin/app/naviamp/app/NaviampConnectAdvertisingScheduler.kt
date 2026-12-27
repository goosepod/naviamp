package app.naviamp.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long a new registration waits for the platform to finish removing the previous one. */
internal const val ConnectUnregistrationTimeoutMillis = 2_000L
/** How long a registration may stay unanswered before it is replaced. */
internal const val ConnectRegistrationTimeoutMillis = 8_000L
/** Pauses before each repeated attempt; their number bounds the retries. */
internal val ConnectRegistrationRetryDelaysMillis = listOf(500L, 1_500L)

/**
 * Decides when a requested advertisement is registered natively.
 *
 * Changing an advertisement (showing or hiding a code, renaming the device) removes one registration
 * and adds another. Some platforms remove it asynchronously and can then refuse the new one or never
 * answer it, so the new one waits a bounded time for the old one to end, and a refused or unanswered
 * one is repeated a bounded number of times. The last attempt may stay unanswered: a platform can
 * hold a valid registration until a network is available.
 *
 * Requests, waits, and listener calls belong to the owner's context. Native calls go through
 * [runNative], which keeps their order; waiting here never blocks it.
 */
internal class NaviampConnectAdvertisingScheduler(
    private val owner: CoroutineScope,
    private val native: NaviampConnectAdvertisingEffect,
    private val isClosed: () -> Boolean,
    private val runNative: (() -> Unit) -> Unit,
) : NaviampConnectAdvertisingEffect {
    private var request: Job? = null
    /** The registration whose answers still count; every other one is obsolete. */
    private val current = MutableStateFlow<Registration?>(null)
    /** A stopped registration whose end the platform has not reported yet. */
    private var ending: Registration? = null

    override fun start(
        service: NaviampConnectRegistrationService,
        listener: NaviampConnectAdvertisingListener,
    ): NaviampConnectAdvertisingStartResult {
        if (isClosed()) return NaviampConnectAdvertisingStartResult.Started
        request?.cancel()
        if (current.value != null) release()
        request = owner.launch(start = CoroutineStart.UNDISPATCHED) { register(service, listener) }
        return NaviampConnectAdvertisingStartResult.Started
    }

    override fun stop() {
        request?.cancel()
        release()
    }

    /** Ends pending waits and retries; the caller stops the native registration. */
    fun cancel() {
        request?.cancel()
    }

    private suspend fun register(service: NaviampConnectRegistrationService, listener: NaviampConnectAdvertisingListener) {
        for (retryDelayMillis in ConnectRegistrationRetryDelaysMillis) {
            awaitPreviousEnd()
            val registration = begin(service)
            val answer = withTimeoutOrNull(ConnectRegistrationTimeoutMillis) { registration.answer.await() }
            if (answer != null && answer !is Answer.Refused) return deliver(registration, answer, listener)
            release()
            delay(retryDelayMillis)
        }
        awaitPreviousEnd()
        val registration = begin(service)
        deliver(registration, registration.answer.await(), listener)
    }

    private suspend fun awaitPreviousEnd() {
        val previous = ending ?: return
        withTimeoutOrNull(ConnectUnregistrationTimeoutMillis) { previous.ended.await() }
        ending = null
    }

    private fun begin(service: NaviampConnectRegistrationService): Registration {
        val registration = Registration()
        current.value = registration
        runNative {
            if (isClosed() || current.value !== registration) {
                registration.onRegistrationEnded()
            } else {
                when (val result = runCatching { native.start(service, registration) }.getOrElse {
                    NaviampConnectAdvertisingStartResult.Unavailable(it.message.orEmpty())
                }) {
                    NaviampConnectAdvertisingStartResult.Started -> Unit
                    NaviampConnectAdvertisingStartResult.PermissionDenied -> registration.onPermissionDenied()
                    is NaviampConnectAdvertisingStartResult.Unavailable -> registration.onRegistrationFailed(result.message)
                }
            }
        }
        return registration
    }

    private fun release() {
        val registration = current.value
        current.value = null
        if (registration != null && native.reportsRegistrationEnd) ending = registration
        runNative {
            // A failed removal reports nothing more, so it must not hold back the next registration.
            runCatching { native.stop() }.onFailure { registration?.onRegistrationEnded() }
        }
    }

    private fun deliver(registration: Registration, answer: Answer, listener: NaviampConnectAdvertisingListener) {
        owner.launch {
            if (isClosed() || current.value !== registration) return@launch
            when (answer) {
                is Answer.Registered -> listener.onServiceRegistered(answer.serviceName)
                is Answer.Failed -> listener.onRegistrationFailed(answer.message)
                is Answer.Refused -> listener.onRegistrationFailed(answer.message)
                Answer.PermissionDenied -> listener.onPermissionDenied()
            }
        }
    }

    private sealed interface Answer {
        data class Registered(val serviceName: String) : Answer
        data class Failed(val message: String) : Answer
        data class Refused(val message: String) : Answer
        data object PermissionDenied : Answer
    }

    /** One native registration. The platform may call it from any thread, late, or more than once. */
    private class Registration : NaviampConnectAdvertisingListener {
        val answer = CompletableDeferred<Answer>()
        val ended = CompletableDeferred<Unit>()

        override fun onServiceRegistered(registeredServiceName: String) {
            answer.complete(Answer.Registered(registeredServiceName))
        }
        override fun onRegistrationFailed(message: String) = finish(Answer.Failed(message))
        override fun onRegistrationRefused(message: String) = finish(Answer.Refused(message))
        override fun onPermissionDenied() = finish(Answer.PermissionDenied)
        override fun onRegistrationEnded() { ended.complete(Unit) }

        private fun finish(result: Answer) {
            answer.complete(result)
            ended.complete(Unit)
        }
    }
}
