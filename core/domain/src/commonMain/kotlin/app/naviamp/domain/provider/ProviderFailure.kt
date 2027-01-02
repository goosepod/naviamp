package app.naviamp.domain.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class ProviderFailureKind {
    /** The server itself did not answer: no answer at all, an overload, or a page of something in between. */
    Connection,
    /** The server wants a new sign-in. */
    SignIn,
    /** The server does not have the item. */
    Gone,
    /** The server understood the request and does not do it. */
    Refused;

    /** Whether the server dealt with the request itself. Otherwise the request says nothing about it yet. */
    val isAnswer: Boolean get() = this == Gone || this == Refused
}

/** A provider failure that knows what it means for the request. */
interface ProviderFailure {
    val failureKind: ProviderFailureKind
}

/**
 * Looks through the causes. [ProviderFailureKind.Connection] for everything unknown, so that nothing is given up by mistake.
 * That includes a CancellationException that is not the caller's own; see [requestOr].
 */
fun providerFailureKind(error: Throwable): ProviderFailureKind =
    generateSequence(error) { it.cause }.firstNotNullOfOrNull { (it as? ProviderFailure)?.failureKind }
        ?: ProviderFailureKind.Connection

/**
 * The answer to [request], or what [onFailure] makes of its failure. Only the caller's own cancellation is thrown. A
 * provider's time-out or closed connection is a CancellationException too, and would end the caller without a trace.
 */
suspend inline fun <T> requestOr(onFailure: (Exception) -> T, request: () -> T): T =
    try {
        request()
    } catch (failure: Exception) {
        if (failure is CancellationException) currentCoroutineContext().ensureActive()
        onFailure(failure)
    }
