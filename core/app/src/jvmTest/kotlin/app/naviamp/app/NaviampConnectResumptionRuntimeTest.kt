package app.naviamp.app

import app.naviamp.domain.connect.NaviampConnectAdvertisement
import app.naviamp.domain.connect.NaviampConnectCapability
import app.naviamp.domain.connect.NaviampConnectDevice
import app.naviamp.domain.connect.NaviampConnectDeviceRole
import app.naviamp.domain.connect.NaviampConnectErrorCode
import app.naviamp.domain.connect.NaviampConnectPing
import app.naviamp.domain.connect.NaviampConnectResumeRefusal
import app.naviamp.domain.connect.NaviampConnectProtocolRange
import app.naviamp.domain.connect.NaviampConnectResumeHello
import app.naviamp.domain.connect.NaviampConnectResumePurpose
import app.naviamp.domain.connect.NaviampConnectTrustRecord
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class NaviampConnectResumptionRuntimeTest {
    @Test
    fun aPresencePurposeResumesWithTheSameAuthentication(): Unit = runBlocking {
        val resumed = resume(NaviampConnectResumePurpose.Presence)
        try {
            assertEquals(NaviampConnectResumePurpose.Presence, resumed.controller.purpose)
            assertEquals(NaviampConnectResumePurpose.Presence, resumed.target.purpose)
            resumed.controller.session.send(NaviampConnectPing(7))
            assertEquals(NaviampConnectPing(7), resumed.target.session.receive().message)
        } finally {
            resumed.close()
        }
    }

    @Test
    fun aForgetPurposeIsCarriedToTheTarget(): Unit = runBlocking {
        val resumed = resume(NaviampConnectResumePurpose.Forget)
        try {
            assertEquals(NaviampConnectResumePurpose.Forget, resumed.controller.purpose)
            assertEquals(NaviampConnectResumePurpose.Forget, resumed.target.purpose)
        } finally {
            resumed.close()
        }
    }

    @Test
    fun aControlResumeCarriesNoPurpose(): Unit = runBlocking {
        val resumed = resume(null)
        try {
            assertNull(resumed.controller.purpose)
            assertNull(resumed.target.purpose)
        } finally {
            resumed.close()
        }
    }

    @Test
    fun aPurposeRewrittenInTransitFailsTheConfirmation(): Unit = runBlocking {
        val cases = listOf(
            null to NaviampConnectResumePurpose.Forget,
            NaviampConnectResumePurpose.Presence to NaviampConnectResumePurpose.Forget,
            NaviampConnectResumePurpose.Forget to null,
        )
        for ((sent, received) in cases) {
            val attempt = attemptResume(sent, rewritePurpose = { received })
            try {
                assertIs<NaviampConnectResumptionResult.Failed>(attempt.controller, "sent $sent, received $received")
                assertIs<NaviampConnectResumptionResult.Failed>(attempt.target, "sent $sent, received $received")
            } finally {
                attempt.close()
            }
        }
    }

    @Test
    fun aRefusalSignedByTheSavedTargetIsNotTrusted(): Unit = runBlocking {
        val target = TestIdentityEffect()
        assertEquals(NaviampConnectResumptionResult.Failed(NaviampConnectErrorCode.NotTrusted),
            refusedBy(savedTarget = target, refusingIdentity = target))
    }

    @Test
    fun aRefusalFromAnotherDeviceAtTheSavedAddressIsNotDefinitive(): Unit = runBlocking {
        // DHCP gave the TV's saved address to another Naviamp device that does not know this phone.
        assertEquals(NaviampConnectResumptionResult.Failed(NaviampConnectErrorCode.TargetUnavailable),
            refusedBy(savedTarget = TestIdentityEffect(), refusingIdentity = TestIdentityEffect()))
    }

    @Test
    fun aRefusalAboutAnotherKeyForThisDeviceIdIsNotDefinitive(): Unit = runBlocking {
        // The TV genuinely refuses, but the controller it looked up and refused had this phone's device ID
        // with a different key. That says nothing about this phone's own trust, so it keeps retrying.
        val target = TestIdentityEffect()
        assertEquals(NaviampConnectResumptionResult.Failed(NaviampConnectErrorCode.TargetUnavailable),
            refusedBy(savedTarget = target, refusingIdentity = target, signedControllerKey = TestIdentityEffect()))
    }

    @Test
    fun aReplayedOrForgedRefusalIsNotDefinitive(): Unit = runBlocking {
        val target = TestIdentityEffect()
        // A refusal the TV once signed for another nonce, replayed to this attempt.
        assertEquals(NaviampConnectResumptionResult.Failed(NaviampConnectErrorCode.TargetUnavailable),
            refusedBy(savedTarget = target, refusingIdentity = target, rewrite = { it.copy(controllerNonce = "controller-nonce") },
                signedNonce = "an-earlier-nonce"))
        // The saved identity claimed, but signed by another key.
        val other = TestIdentityEffect()
        assertEquals(NaviampConnectResumptionResult.Failed(NaviampConnectErrorCode.TargetUnavailable),
            refusedBy(savedTarget = target, refusingIdentity = other, rewrite = { it.copy(identity = target.identity.asPublicIdentity()) }))
    }

    /** The controller resumes [savedTarget]; whoever answers refuses with [refusingIdentity]'s key. */
    private suspend fun refusedBy(
        savedTarget: TestIdentityEffect,
        refusingIdentity: TestIdentityEffect,
        signedNonce: String? = null,
        signedControllerKey: TestIdentityEffect? = null,
        rewrite: (NaviampConnectResumeRefusal) -> NaviampConnectResumeRefusal = { it },
    ): NaviampConnectResumptionResult {
        val controllerIdentity = TestIdentityEffect()
        val controllerDevice = NaviampConnectDevice(controllerIdentity.identity.deviceId, "Pixel", NaviampConnectDeviceRole.Controller)
        val targetDevice = NaviampConnectDevice(savedTarget.identity.deviceId, "Living Room", NaviampConnectDeviceRole.Target)
        val factory = JvmNaviampConnectTcpTransportFactory()
        val listener = factory.listen()
        try {
            val advertisement = NaviampConnectAdvertisement(
                instanceId = "living-room-instance", displayName = "Living Room",
                protocolRange = NaviampConnectProtocolRange(),
                capabilities = setOf(NaviampConnectCapability.TransportControls),
                port = listener.port, identityFingerprint = savedTarget.identity.identityFingerprint,
                expiresAtEpochMillis = 60_000,
            )
            val trust = NaviampConnectTrustRecord("target-trust", targetDevice,
                savedTarget.identity.identityFingerprint, savedTarget.identity.publicKeyBase64, 1_000)
            val answering = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).async {
                val connection = listener.accept()
                val envelope = connection.receivePlaintext()
                val hello = envelope.message as NaviampConnectResumeHello
                val signed = hello.copy(
                    controllerNonce = signedNonce ?: hello.controllerNonce,
                    identity = signedControllerKey?.let {
                        hello.identity.copy(
                            identityFingerprint = it.identity.identityFingerprint,
                            publicKeyBase64 = it.identity.publicKeyBase64,
                        )
                    } ?: hello.identity,
                )
                val capture = CapturingConnection(connection)
                refuseNaviampConnectUntrustedResume(capture, envelope.protocolVersion, signed, refusingIdentity)
                val refusal = capture.sent.message as NaviampConnectResumeRefusal
                connection.sendPlaintext(capture.sent.copy(message = rewrite(refusal)))
                connection.close()
            }
            val result = NaviampConnectControllerResumptionRuntime(
                controllerDevice, controllerIdentity, JvmNaviampConnectIdentityVerifier, factory,
                JvmNaviampConnectAuthenticatedCipherFactory,
            ).reconnect(
                host = "127.0.0.1", advertisement = advertisement, trust = trust,
                credential = ByteArray(32), controllerNonce = "controller-nonce",
            )
            answering.await()
            return result
        } finally {
            listener.close()
        }
    }

    /** Holds the refusal instead of sending it, so a test can alter it in transit. */
    private class CapturingConnection(private val real: NaviampConnectTransportConnection) :
        NaviampConnectTransportConnection by real {
        lateinit var sent: app.naviamp.domain.connect.NaviampConnectEnvelope
        override suspend fun send(frame: ByteArray) {
            sent = (NaviampConnectTransportPacketCodec.decode(frame) as NaviampConnectTransportPacket.Plaintext).envelope
        }
        override fun close() = Unit
    }

    private class Attempt(
        val controller: NaviampConnectResumptionResult,
        val target: NaviampConnectResumptionResult,
        val listener: NaviampConnectTransportListener,
    ) {
        fun close() {
            (controller as? NaviampConnectResumptionResult.Connected)?.session?.close()
            (target as? NaviampConnectResumptionResult.Connected)?.session?.close()
            listener.close()
        }
    }

    private class Resumed(
        val controller: NaviampConnectResumptionResult.Connected,
        val target: NaviampConnectResumptionResult.Connected,
        val listener: NaviampConnectTransportListener,
    ) {
        fun close() {
            controller.session.close()
            target.session.close()
            listener.close()
        }
    }

    private suspend fun resume(purpose: NaviampConnectResumePurpose?): Resumed {
        val attempt = attemptResume(purpose)
        return Resumed(
            assertIs<NaviampConnectResumptionResult.Connected>(attempt.controller),
            assertIs<NaviampConnectResumptionResult.Connected>(attempt.target),
            attempt.listener,
        )
    }

    /** [rewritePurpose] changes the hello's purpose on its way to the target, as an attacker could. */
    private suspend fun attemptResume(
        purpose: NaviampConnectResumePurpose?,
        rewritePurpose: ((NaviampConnectResumePurpose?) -> NaviampConnectResumePurpose?)? = null,
    ): Attempt {
        val controllerIdentity = TestIdentityEffect()
        val targetIdentity = TestIdentityEffect()
        val controllerDevice = NaviampConnectDevice(
            controllerIdentity.identity.deviceId,
            "Pixel",
            NaviampConnectDeviceRole.Controller,
        )
        val targetDevice = NaviampConnectDevice(
            targetIdentity.identity.deviceId,
            "Living Room",
            NaviampConnectDeviceRole.Target,
        )
        val factory = JvmNaviampConnectTcpTransportFactory()
        val listener = factory.listen()
        val advertisement = NaviampConnectAdvertisement(
            instanceId = "living-room-instance",
            displayName = "Living Room",
            protocolRange = NaviampConnectProtocolRange(),
            capabilities = setOf(NaviampConnectCapability.TransportControls),
            port = listener.port,
            identityFingerprint = targetIdentity.identity.identityFingerprint,
            expiresAtEpochMillis = 60_000,
        )
        val credential = ByteArray(32) { it.toByte() }
        val controllerTrust = NaviampConnectTrustRecord(
            "target-trust", targetDevice, targetIdentity.identity.identityFingerprint,
            targetIdentity.identity.publicKeyBase64, 1_000,
        )
        val targetTrust = NaviampConnectTrustRecord(
            "controller-trust", controllerDevice, controllerIdentity.identity.identityFingerprint,
            controllerIdentity.identity.publicKeyBase64, 1_000,
        )
        val target = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).async {
            val connection = listener.accept()
            NaviampConnectTargetResumptionRuntime(
                targetDevice,
                targetIdentity,
                JvmNaviampConnectIdentityVerifier,
                JvmNaviampConnectAuthenticatedCipherFactory,
            ).reconnect(
                connection = connection,
                helloEnvelope = connection.receivePlaintext().let { envelope ->
                    val hello = envelope.message as NaviampConnectResumeHello
                    if (rewritePurpose == null) envelope
                    else envelope.copy(message = hello.copy(purpose = rewritePurpose(hello.purpose)))
                },
                advertisement = advertisement,
                trust = targetTrust,
                credential = credential.copyOf(),
                targetNonce = "target-nonce",
            )
        }
        val controller = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).async {
            NaviampConnectControllerResumptionRuntime(
                controllerDevice,
                controllerIdentity,
                JvmNaviampConnectIdentityVerifier,
                factory,
                JvmNaviampConnectAuthenticatedCipherFactory,
            ).reconnect(
                host = "127.0.0.1",
                advertisement = advertisement,
                trust = controllerTrust,
                credential = credential.copyOf(),
                controllerNonce = "controller-nonce",
                purpose = purpose,
            )
        }
        return Attempt(controller.await(), target.await(), listener)
    }

    private class TestIdentityEffect : NaviampConnectDeviceIdentityEffect {
        private val keyPair = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }
        val identity = NaviampConnectDeviceIdentity(
            deviceId = MessageDigest.getInstance("SHA-256").digest(keyPair.public.encoded).toHex().take(32),
            identityFingerprint = MessageDigest.getInstance("SHA-256").digest(keyPair.public.encoded).toHex(),
            publicKeyBase64 = Base64.getEncoder().encodeToString(keyPair.public.encoded),
        )

        override fun loadOrCreate(): NaviampConnectDeviceIdentity = identity

        override fun sign(payload: ByteArray): ByteArray =
            Signature.getInstance("SHA256withECDSA").run {
                initSign(keyPair.private)
                update(payload)
                sign()
            }

        private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte) }
    }
}
