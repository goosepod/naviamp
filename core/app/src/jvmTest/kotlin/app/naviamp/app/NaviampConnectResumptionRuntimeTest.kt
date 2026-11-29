package app.naviamp.app

import app.naviamp.domain.connect.NaviampConnectAdvertisement
import app.naviamp.domain.connect.NaviampConnectCapability
import app.naviamp.domain.connect.NaviampConnectDevice
import app.naviamp.domain.connect.NaviampConnectDeviceRole
import app.naviamp.domain.connect.NaviampConnectPing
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
