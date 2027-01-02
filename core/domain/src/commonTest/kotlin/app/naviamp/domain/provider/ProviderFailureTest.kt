package app.naviamp.domain.provider

import kotlin.test.Test
import kotlin.test.assertEquals

class ProviderFailureTest {
    private class Failure(override val failureKind: ProviderFailureKind, cause: Throwable? = null) :
        RuntimeException("Failed", cause), ProviderFailure

    @Test
    fun theKindIsFoundThroughTheCauses() {
        for (kind in ProviderFailureKind.entries) {
            assertEquals(kind, providerFailureKind(Failure(kind)))
            assertEquals(kind, providerFailureKind(IllegalStateException(RuntimeException(Failure(kind)))))
        }
    }

    @Test
    fun theOuterFailureDecides() = assertEquals(
        ProviderFailureKind.Refused,
        providerFailureKind(Failure(ProviderFailureKind.Refused, Failure(ProviderFailureKind.SignIn))),
    )

    @Test
    fun anUnknownFailureIsAConnectionFailure() =
        assertEquals(ProviderFailureKind.Connection, providerFailureKind(IllegalArgumentException("Unexpected JSON")))
}
