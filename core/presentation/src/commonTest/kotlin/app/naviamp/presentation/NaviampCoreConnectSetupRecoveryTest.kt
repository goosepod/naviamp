package app.naviamp.presentation

import app.naviamp.app.NaviampConnectionAttemptPlan
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.ui.NaviampConnectStatusText
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NaviampCoreConnectSetupRecoveryTest {
    @Test
    fun trustedDeviceSetupAppliesWithoutApproval() = runTest {
        val network = ConnectTestNetwork()
        val events = mutableListOf<NaviampCoreConnectTraceEvent>()
        val source = ConnectTestSource(configured = true)
        val destination = ConnectTestSource(configured = false, validationDelayMillis = 20_000)
        val phone = connectPeer("phone", "mac", network, source) { it.copy(trace = events::add) }
        val mac = connectPeer("mac", "phone", network, destination) { it.copy(trace = events::add) }
        try {
            runCurrent()
            val actions = phone.actions.shell.connectActions!!
            actions.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            actions.onProvisionTarget()
            runCurrent()
            advanceTimeBy(16_000)
            runCurrent()
            assertEquals("mac", phone.state.value.shell.connect.connectedTargetName, "Validation must not block heartbeat replies")
            assertTrue(phone.state.value.shell.connect.provisioningBusy)
            advanceTimeBy(4_001)
            runCurrent()
            assertEquals(NaviampConnectStatusText.TvSetupCompletedSecurely, phone.state.value.shell.connect.statusMessage?.text)
            assertFalse(phone.state.value.shell.connect.needsProvisioningCredential)
            assertEquals(1, destination.connects, "A trusted device setup applies without approval on the target")
            assertEquals("fixture", destination.currentSourceId())
            assertEquals(1, source.exports)
            assertTrue(events.none { it.kind == NaviampCoreConnectTraceKind.SetupRejected })
            assertTrue(events.none { it.kind == NaviampCoreConnectTraceKind.HeartbeatOrWriteTimedOut })
            assertTrue(events.none { it.logLine().contains("fixture-password") || it.logLine().contains("example.invalid") })
        } finally { phone.close(); mac.close() }
    }

    @Test
    fun aSavedCredentialTheServerRejectsStillOffersRecoveryAndPreservesTheTargetSource() = runTest {
        val network = ConnectTestNetwork()
        val source = ConnectTestSource(configured = true, savedCredentialFailure = RefusedSignIn())
        val destination = ConnectTestSource(configured = true, sourceId = "existing", failValidation = true)
        val phone = connectPeer("phone", "mac", network, source)
        val mac = connectPeer("mac", "phone", network, destination)
        try {
            runCurrent()
            val actions = phone.actions.shell.connectActions!!
            actions.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            actions.onProvisionTarget()
            runCurrent()
            runCurrent()
            assertEquals(NaviampConnectStatusText.CouldNotValidateThatConnectionCheckTheServerAndCredentialThenRetry,
                phone.state.value.shell.connect.statusMessage?.text)
            assertTrue(phone.state.value.shell.connect.needsProvisioningCredential)
            assertFalse(phone.state.value.shell.connect.provisioningBusy)
            assertEquals("existing", destination.currentSourceId())
            assertEquals("existing", mac.state.value.shell.connectionSettings.currentSourceId)
            assertEquals("mac", phone.state.value.shell.connect.connectedTargetName)
        } finally { phone.close(); mac.close() }
    }

    @Test
    fun aTargetThatCannotReachTheServerDoesNotAskForAPasswordThatStillWorks() = runTest {
        val source = ConnectTestSource(configured = true)
        val destination = ConnectTestSource(configured = false, failValidation = true)
        setUp(source, destination) { phone, _, _ ->
            val connect = phone.state.value.shell.connect
            assertFalse(connect.needsProvisioningCredential)
            assertFalse(connect.provisioningBusy)
            assertEquals(NaviampConnectStatusText.SetupTargetCouldNotConnect, connect.statusMessage?.text)
            assertEquals(listOf<String?>("mac"), connect.statusMessage?.arguments)
            assertEquals(connect.statusMessage, connect.linkStatus, "The outcome is explained outside Connect settings too")
            assertEquals(listOf("fixture-password"), source.receivedForms.map { it.password },
                "The saved sign-in is checked here before blaming the target")
            assertEquals("fixture", source.currentSourceId())
        }
    }

    @Test
    fun anUncheckableSavedCredentialReportsTheFailureWithoutAskingForAPassword() = runTest {
        for (failure in listOf("Connection timed out", "HTTP 503", "SSL certificate verification failed",
            // A wrong address, worded by the provider as a failed sign-in.
            "Jellyfin authentication failed. Check that the server address points to Jellyfin.")) setUp(
            ConnectTestSource(configured = true, savedCredentialFailure = IllegalStateException(failure)),
            ConnectTestSource(configured = false, failValidation = true),
        ) { phone, _, _ ->
            assertFalse(phone.state.value.shell.connect.needsProvisioningCredential, failure)
            assertEquals(NaviampConnectStatusText.CouldNotValidateThatConnectionCheckTheServerAndCredentialThenRetry,
                phone.state.value.shell.connect.statusMessage?.text)
        }
    }

    @Test
    fun aFormWithoutThePasswordUsesTheOneSavedForThatAccount() = runTest {
        val accounts = ConnectTestAccounts(listOf(testAccount("home", "https://home.example")), formPassword = "")
        val destination = ConnectTestSource(configured = false)
        setUp(accounts, destination) { phone, _, _ ->
            assertFalse(phone.state.value.shell.connect.needsProvisioningCredential)
            assertEquals(NaviampConnectStatusText.TvSetupCompletedSecurely, phone.state.value.shell.connect.statusMessage?.text)
            assertEquals("pw-home", destination.receivedForms.single().password)
        }
    }

    @Test
    fun aSavedCredentialIsNeverSentForAnotherServerOrAccount() = runTest {
        for (edit in listOf<(ConnectionFormState) -> ConnectionFormState>(
            { it.copy(serverUrl = "https://elsewhere.example") },
            { it.copy(username = "someone-else") },
            { it.copy(providerId = "jellyfin") },
        )) for (account in listOf(
            testAccount("home", "https://home.example"),
            testAccount("home", "https://home.example", password = null, apiKey = "api-key"),
        )) {
            val accounts = ConnectTestAccounts(listOf(account), formPassword = "", editForm = edit)
            val destination = ConnectTestAccounts()
            setUp(accounts, destination) { phone, _, _ ->
                // Only a password account can be completed by typing one.
                assertEquals(account.password != null, phone.state.value.shell.connect.needsProvisioningCredential)
                assertTrue(destination.validatedSecrets.isEmpty())
            }
        }
    }

    @Test
    fun anApiKeyAccountSignsTheTargetInWithoutAPasswordPrompt() = runTest {
        val accounts = ConnectTestAccounts(listOf(
            testAccount("keyed", "https://keyed.example", password = null, apiKey = "api-key"),
            testAccount("other", "https://other.example"),
        ))
        val destination = ConnectTestAccounts()
        setUp(accounts, destination) { phone, _, _ ->
            assertFalse(phone.state.value.shell.connect.needsProvisioningCredential)
            assertFalse(phone.state.value.shell.connect.provisioningBusy)
            assertEquals(NaviampConnectStatusText.TvSetupCompletedSecurely, phone.state.value.shell.connect.statusMessage?.text)
            assertEquals(listOf("https://keyed.example"), destination.sources.map { it.baseUrl }, "Only the account being set up travels")
            assertEquals("api-key", destination.sources.single().token)
            assertEquals(destination.sources.single().id, destination.activeId)
        }
    }

    @Test
    fun anApiKeyAccountIsExplainedWhenTheTargetCannotReceiveIt() = runTest {
        val accounts = ConnectTestAccounts(listOf(
            testAccount("keyed", "https://keyed.example", password = null, apiKey = "api-key")))
        val destination = ConnectTestSource(configured = false)
        setUp(accounts, destination) { phone, _, _ ->
            assertFalse(phone.state.value.shell.connect.needsProvisioningCredential, "No password could complete this setup")
            assertEquals(NaviampConnectStatusText.SetupApiKeyUnsupported, phone.state.value.shell.connect.statusMessage?.text)
            assertEquals(0, destination.connects)
        }
    }

    @Test
    fun aDroppedConnectionExplainsWhyThePasswordPromptClosed() = runTest {
        val accounts = ConnectTestAccounts(listOf(testAccount("home", "https://home.example", password = null, token = "session")))
        setUp(accounts, ConnectTestSource(configured = false)) { phone, _, network ->
            assertTrue(phone.state.value.shell.connect.needsProvisioningCredential)
            assertNull(phone.state.value.shell.connect.linkStatus)
            network.disconnect()
            runCurrent()
            assertFalse(phone.state.value.shell.connect.needsProvisioningCredential)
            fun notice() = phone.state.value.shell.connect.linkStatus
            assertEquals(NaviampConnectStatusText.SetupInterrupted, notice()?.text)
            assertEquals(listOf<String?>("mac"), notice()?.arguments)
            advanceTimeBy(20_000)
            runCurrent()
            assertEquals("mac", phone.state.value.shell.connect.connectedTargetName, "The device reconnects by itself")
            assertEquals(NaviampConnectStatusText.SetupInterrupted, notice()?.text, "Reconnecting must not replace the explanation")
            phone.actions.shell.connectActions!!.onDismissLinkStatus()
            assertNull(notice())
        }
    }

    @Test
    fun aConnectionDroppedWhileTheTargetSignsInIsExplainedAndCanBeRetried() = runTest {
        val destination = ConnectTestSource(configured = false, validationDelayMillis = 5_000)
        setUp(ConnectTestSource(configured = true), destination) { phone, _, network ->
            assertTrue(phone.state.value.shell.connect.provisioningBusy)
            network.disconnect()
            runCurrent()
            assertFalse(phone.state.value.shell.connect.provisioningBusy)
            assertEquals(NaviampConnectStatusText.SetupInterrupted, phone.state.value.shell.connect.linkStatus?.text)
            advanceTimeBy(20_000)
            runCurrent()
            assertEquals("mac", phone.state.value.shell.connect.connectedTargetName)
            phone.actions.shell.connectActions!!.onProvisionTarget()
            runCurrent()
            assertNull(phone.state.value.shell.connect.linkStatus, "A retry replaces the explanation")
            advanceTimeBy(5_001)
            runCurrent()
            assertEquals(NaviampConnectStatusText.TvSetupCompletedSecurely, phone.state.value.shell.connect.statusMessage?.text)
            assertNull(phone.state.value.shell.connect.linkStatus)
        }
    }

    @Test
    fun aConnectionDroppedWhileTheConnectSheetSendsAccountsIsExplainedAndCanBeRetried() =
        accountCopyInterrupted(pull = false)

    @Test
    fun aConnectionDroppedWhileTheConnectSheetGetsAccountsIsExplainedAndCanBeRetried() =
        accountCopyInterrupted(pull = true)

    private fun accountCopyInterrupted(pull: Boolean) = runTest {
        val network = ConnectTestNetwork()
        val signedIn = ConnectTestAccounts(listOf(testAccount("home", "https://home.example")))
        val empty = ConnectTestAccounts(validationDelayMillis = 5_000)
        val (phoneAccounts, macAccounts) = if (pull) empty to signedIn else signedIn to empty
        val phone = connectPeer("phone", "mac", network, phoneAccounts, accounts = phoneAccounts)
        val mac = connectPeer("mac", "phone", network, macAccounts, accounts = macAccounts)
        try {
            runCurrent()
            fun connect() = phone.state.value.shell.connect
            val actions = phone.actions.shell.connectActions!!
            fun copyAccounts() {
                val device = connect().trustedDevices.single()
                if (pull) actions.onGetAccountsFromDevice(device) else actions.onSendAccountsToDevice(device)
                runCurrent()
                assertTrue(assertNotNull(connect().postConnect).signInSelected)
                actions.onPostConnectDone()
                repeat(3) { runCurrent() }
            }
            copyAccounts()
            assertTrue(connect().provisioningBusy)
            network.disconnect()
            runCurrent()
            assertFalse(connect().provisioningBusy)
            assertNull(connect().postConnect)
            assertFalse(connect().needsProvisioningCredential)
            assertEquals(NaviampConnectStatusText.SetupInterrupted, connect().linkStatus?.text)
            assertEquals(listOf<String?>("mac"), connect().linkStatus?.arguments)
            advanceTimeBy(20_000)
            runCurrent()
            assertEquals("mac", connect().connectedTargetName, "The device reconnects by itself")
            copyAccounts()
            assertNull(connect().linkStatus, "A retry replaces the explanation")
            advanceTimeBy(5_001)
            runCurrent()
            assertEquals(1, empty.sources.size)
            assertNull(connect().linkStatus)
        } finally { phone.close(); mac.close(); runCurrent() }
    }

    @Test
    fun aTypedPasswordFinishesTheSetup() = runTest {
        val accounts = ConnectTestAccounts(listOf(testAccount("home", "https://home.example", password = null, token = "session")),
            rejectedSecrets = setOf("wrong"))
        val destination = ConnectTestSource(configured = false)
        setUp(accounts, destination) { phone, _, _ ->
            val actions = phone.actions.shell.connectActions!!
            actions.onSubmitProvisioningCredential("wrong")
            repeat(3) { runCurrent() }
            assertTrue(phone.state.value.shell.connect.needsProvisioningCredential, "A refused password can be corrected")
            assertEquals(0, destination.connects)
            actions.onSubmitProvisioningCredential("typed-secret")
            repeat(3) { runCurrent() }
            assertFalse(phone.state.value.shell.connect.needsProvisioningCredential)
            assertEquals("typed-secret", destination.receivedForms.single().password)
            assertFalse(phone.state.value.toString().contains("typed-secret"), "The password never reaches the published state")
        }
    }

    @Test
    fun aConnectionUsingCertificateFilesIsNeverSentOrPromptedFor() = runTest {
        val accounts = ConnectTestAccounts(listOf(testAccount("home", "https://home.example")),
            editForm = { it.copy(clientCertificatePath = "/certs/client.p12", clientCertificatePassword = "secret") })
        val destination = ConnectTestSource(configured = false)
        setUp(accounts, destination) { phone, _, _ ->
            assertFalse(phone.state.value.shell.connect.needsProvisioningCredential)
            assertFalse(phone.state.value.shell.connect.provisioningBusy)
            assertNotNull(phone.state.value.shell.connect.linkStatus)
            assertEquals(0, destination.connects)
        }
    }

    @Test
    fun aDroppedConnectionAfterSetupShowsNoSetupNotice() = runTest {
        setUp(ConnectTestSource(configured = true), ConnectTestSource(configured = false)) { phone, _, network ->
            network.disconnect()
            runCurrent()
            assertNull(phone.state.value.shell.connect.linkStatus)
        }
    }

    /** Connects a trusted phone to a trusted Mac and asks the phone to set the Mac up. */
    private suspend fun TestScope.setUp(
        source: NaviampCoreProviderSessionPort,
        destination: NaviampCoreProviderSessionPort,
        check: suspend (phone: NaviampCore, mac: NaviampCore, network: ConnectTestNetwork) -> Unit,
    ) {
        val network = ConnectTestNetwork()
        val phone = connectPeer("phone", "mac", network, source, accounts = source as? ConnectTestAccounts)
        val mac = connectPeer("mac", "phone", network, destination, accounts = destination as? ConnectTestAccounts)
        try {
            runCurrent()
            val actions = phone.actions.shell.connectActions!!
            actions.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            actions.onProvisionTarget()
            repeat(3) { runCurrent() }
            check(phone, mac, network)
        } finally { phone.close(); mac.close(); runCurrent() }
    }
}

private class RefusedSignIn : IllegalStateException("Refused"), app.naviamp.domain.source.ProviderCredentialFailure {
    override val credentialRejected = true
}

internal class ConnectTestSource(
    configured: Boolean,
    private val sourceId: String = "fixture",
    private val validationDelayMillis: Long = 0,
    private val failValidation: Boolean = false,
    /** Why checking the saved credential again fails; null accepts it. */
    private val savedCredentialFailure: Exception? = null,
) : NaviampCoreProviderSessionPort {
    private var inventory = if (configured) configuredInventory() else NaviampCoreConnectionInventory()
    var exports = 0
        private set
    var connects = 0
        private set
    val receivedForms = mutableListOf<ConnectionFormState>()
    private fun configuredInventory() = NaviampCoreConnectionInventory(listOf(NaviampCoreSavedConnectionRecord(
        sourceId, "Fixture source", "https://$sourceId.example.invalid", "fixture-user")), sourceId)
    override fun initialInventory() = inventory
    override suspend fun editableConnection(id: String) = NaviampCoreEditableConnection(ConnectionFormState(
        displayName = "Fixture source", serverUrl = "https://$sourceId.example.invalid", username = "fixture-user",
        password = "fixture-password",
    ))
    override suspend fun currentProvisioningConnection(): NaviampCoreEditableConnection {
        exports++
        return editableConnection(sourceId)
    }
    override suspend fun connect(request: NaviampCoreConnectionRequest, plan: NaviampConnectionAttemptPlan): NaviampCoreConnectedSession {
        connects++
        (request as? NaviampCoreConnectionRequest.Form)?.let { receivedForms += it.form }
        delay(validationDelayMillis)
        savedCredentialFailure?.let { throw it }
        check(!failValidation) { "Synthetic validation failure" }
        inventory = configuredInventory()
        return NaviampCoreConnectedSession(sourceId, "Fixture source", "test", inventory)
    }
    override suspend fun deleteConnection(id: String) = inventory
    override suspend fun smartPlaylistProvider(password: String?) = null
    override suspend fun refreshActiveSession() = true
    override suspend fun persistActiveSession() = Unit
    override suspend fun clearActiveSession() = Unit
}
