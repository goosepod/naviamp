package app.naviamp.presentation

import app.naviamp.app.NaviampConnectionAttemptPlan
import app.naviamp.app.RecordingProvider
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.ConnectionFormState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertNull

class NaviampCoreProviderSessionRouterTest {
    @Test fun nestedRoutersForwardCompanionEditsToTheSavedAccountsOwnerWithoutConnectingIt() = runTest {
        val subsonic = RecordingSessionPort(inventory())
        val jellyfin = RecordingSessionPort(inventory())
        val inner = router(subsonic, jellyfin)
        val outer = NaviampCoreProviderSessionRouter(listOf(NaviampCoreProviderSessionRoute(setOf("subsonic", "jellyfin"), inner)))
        val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.test", "secondary")
        outer.saveAurralCompanion("jellyfin-source", companion)
        assertEquals(listOf("jellyfin-source" to companion), jellyfin.companions)
        assertEquals(emptyList(), subsonic.companions)
        assertEquals(emptyList(), subsonic.connections + jellyfin.connections)
    }

    @Test fun importedProviderChangesRouteImmediatelyWithoutReplacingTheActiveSession() = runTest {
        val original = inventory().copy(currentSourceId = "subsonic-source")
        val subsonic = RecordingSessionPort(original)
        val jellyfin = RecordingSessionPort(original.copy(currentSourceId = null))
        val router = router(subsonic, jellyfin)
        val active = router.currentProvider()
        val changed = original.connections.map { if (it.id == "subsonic-source") it.copy(providerId = "jellyfin") else it }
        router.replaceSavedConnections(changed)
        assertSame(active, router.currentProvider())
        assertEquals("subsonic-source", router.currentSourceId())
        assertEquals(changed, router.initialInventory().connections)
        router.editableConnection("subsonic-source")
        assertEquals(0, subsonic.editableCalls)
        assertEquals(1, jellyfin.editableCalls)
        router.connect(NaviampCoreConnectionRequest.Saved("subsonic-source"), plan())
        assertEquals(listOf("saved:subsonic-source"), jellyfin.connections)
    }

    @Test fun importedUnknownProviderRemainsUnsupported() = runTest {
        val empty = NaviampCoreConnectionInventory()
        val subsonic = RecordingSessionPort(empty)
        val jellyfin = RecordingSessionPort(empty)
        val router = router(subsonic, jellyfin)
        router.replaceSavedConnections(listOf(NaviampCoreSavedConnectionRecord(
            id = "imported", providerId = "future", displayName = "Future", serverUrl = "https://future.test", username = "demo")))
        val failure = assertFailsWith<IllegalStateException> { router.editableConnection("imported") }
        assertEquals("future support is not available yet.", failure.message)
        assertEquals(0, subsonic.editableCalls + jellyfin.editableCalls)
    }

    @Test
    fun provisioningUsesOnlyTheActiveProvidersDedicatedCredentialExport() = runTest {
        val subsonic = RecordingSessionPort(inventory()).apply {
            provisioning = NaviampCoreEditableConnection(ConnectionFormState(password = "subsonic-secret"))
        }
        val jellyfin = RecordingSessionPort(inventory()).apply {
            provisioning = NaviampCoreEditableConnection(ConnectionFormState(password = "jellyfin-secret"))
        }
        val router = router(subsonic, jellyfin)
        router.connect(NaviampCoreConnectionRequest.Saved("jellyfin-source"), plan())
        assertSame(jellyfin.provisioning, router.currentProvisioningConnection())
        assertEquals(0, subsonic.provisioningCalls)
        assertEquals(0, jellyfin.editableCalls)
        router.connect(NaviampCoreConnectionRequest.Saved("subsonic-source"), plan())
        assertSame(subsonic.provisioning, router.currentProvisioningConnection())
        assertEquals(0, subsonic.editableCalls)
        router.clearActiveSession()
        assertNull(router.currentProvisioningConnection())
    }

    @Test
    fun unavailableProvisioningDoesNotFallBackToAnEditorOrAnotherProvider() = runTest {
        val subsonic = RecordingSessionPort(inventory()).apply {
            provisioning = NaviampCoreEditableConnection(ConnectionFormState(password = "other-secret"))
        }
        val jellyfin = RecordingSessionPort(inventory())
        val router = router(subsonic, jellyfin)
        router.connect(NaviampCoreConnectionRequest.Saved("jellyfin-source"), plan())
        assertNull(router.currentProvisioningConnection())
        assertEquals(1, jellyfin.provisioningCalls)
        assertEquals(0, jellyfin.editableCalls)
        assertEquals(0, subsonic.provisioningCalls)
    }

    @Test
    fun restoresTheActiveSourceFromANonFirstProviderRoute() {
        val base = inventory()
        val subsonic = RecordingSessionPort(base)
        val jellyfin = RecordingSessionPort(base.copy(currentSourceId = "jellyfin-source"))

        val router = router(subsonic, jellyfin)

        assertSame(jellyfin.provider, router.currentProvider())
        assertEquals("jellyfin-source", router.currentSourceId())
        assertEquals("jellyfin-source", router.initialInventory().currentSourceId)
    }

    @Test
    fun routesNewAndSavedConnectionsByProviderIdentity() = runTest {
        val inventory = inventory()
        val subsonic = RecordingSessionPort(inventory)
        val jellyfin = RecordingSessionPort(inventory)
        val router = router(subsonic, jellyfin)

        router.connect(
            NaviampCoreConnectionRequest.Form(
                ConnectionFormState(
                    providerId = "subsonic",
                    serverUrl = "https://subsonic.example",
                    username = "demo",
                    password = "secret",
                ),
            ),
            plan(),
        )
        router.connect(NaviampCoreConnectionRequest.Saved("jellyfin-source"), plan())

        assertEquals(listOf("form:subsonic"), subsonic.connections)
        assertEquals(listOf("saved:jellyfin-source"), jellyfin.connections)
        assertSame(jellyfin.provider, router.currentProvider())
        assertSame(jellyfin.provider, router.providerSource.current())
        assertEquals("jellyfin-source", router.currentSourceId())
    }

    @Test
    fun delegatesActiveSessionLifecycleOnlyToTheSelectedRoute() = runTest {
        val inventory = inventory()
        val subsonic = RecordingSessionPort(inventory)
        val jellyfin = RecordingSessionPort(inventory)
        val router = router(subsonic, jellyfin)
        router.connect(NaviampCoreConnectionRequest.Saved("subsonic-source"), plan())

        router.refreshActiveSession()
        router.persistActiveSession()
        router.smartPlaylistProvider("secret")

        assertEquals(1, subsonic.refreshCalls)
        assertEquals(1, subsonic.persistCalls)
        assertEquals(listOf<String?>("secret"), subsonic.smartPlaylistPasswords)
        assertEquals(0, jellyfin.refreshCalls)
        assertEquals(0, jellyfin.persistCalls)
    }

    @Test
    fun theSummaryComesFromThePortThatHoldsTheServer() = runTest {
        val subsonic = RecordingSessionPort(inventory())
        val jellyfin = RecordingSessionPort(inventory())
        jellyfin.serverData = app.naviamp.domain.cache.ServerDataSummary(3, 30, 1)

        assertEquals(jellyfin.serverData, router(subsonic, jellyfin).serverDataSummary("jellyfin-source"))
        assertNull(router(subsonic, jellyfin).serverDataSummary("subsonic-source"))
    }

    @Test
    fun deletingTheActiveServerUnderAnotherFolderSelectionEndsTheSession() = runTest {
        val subsonic = RecordingSessionPort(inventory())
        val router = router(subsonic, RecordingSessionPort(inventory()))
        router.connect(NaviampCoreConnectionRequest.Saved("subsonic-source"), plan())
        subsonic.serverSourceIds = setOf("subsonic-source")
        router.replaceSavedConnections(inventory().connections +
            inventory().connections.first().copy(id = "subsonic-folder"))
        assertEquals(setOf("subsonic-source", "subsonic-folder"), router.sourceIdsOfServer("subsonic-folder"))
        assertEquals(setOf("subsonic-folder.pem"), router.certificatePathsOnlyOfServer("subsonic-folder"))

        assertNull(router.deleteConnection("subsonic-folder").currentSourceId)

        assertNull(router.currentProvider())
        assertNull(router.currentSourceId())
    }

    @Test
    fun deletingAServerOfAnotherProviderKeepsTheActiveSession() = runTest {
        // The other provider's port still holds the server it was connected to before the switch.
        val subsonic = RecordingSessionPort(inventory().copy(currentSourceId = "subsonic-source"))
        val jellyfin = RecordingSessionPort(inventory())
        val router = router(subsonic, jellyfin)
        router.connect(NaviampCoreConnectionRequest.Saved("jellyfin-source"), plan())

        val updated = router.deleteConnection("subsonic-source")

        assertEquals("jellyfin-source", updated.currentSourceId)
        assertSame(jellyfin.provider, router.currentProvider())
    }

    @Test
    fun rejectsUnregisteredProviderWithoutFallingBackToAnotherProtocol() = runTest {
        val inventory = inventory().copy(
            connections = inventory().connections + NaviampCoreSavedConnectionRecord(
                id = "future-source",
                displayName = "Future",
                serverUrl = "https://future.example",
                username = "demo",
                providerId = "future",
            ),
        )
        val router = router(RecordingSessionPort(inventory), RecordingSessionPort(inventory))

        val failure = assertFailsWith<IllegalStateException> {
            router.connect(NaviampCoreConnectionRequest.Saved("future-source"), plan())
        }

        assertEquals("future support is not available yet.", failure.message)
    }

    private fun router(
        subsonic: RecordingSessionPort,
        jellyfin: RecordingSessionPort,
    ) = NaviampCoreProviderSessionRouter(
        listOf(
            NaviampCoreProviderSessionRoute(setOf("navidrome", "subsonic"), subsonic),
            NaviampCoreProviderSessionRoute(setOf("jellyfin"), jellyfin),
        ),
    )

    private fun inventory() = NaviampCoreConnectionInventory(
        connections = listOf(
            NaviampCoreSavedConnectionRecord(
                id = "subsonic-source",
                displayName = "Subsonic",
                serverUrl = "https://subsonic.example",
                username = "demo",
                providerId = "subsonic",
            ),
            NaviampCoreSavedConnectionRecord(
                id = "jellyfin-source",
                displayName = "Jellyfin",
                serverUrl = "https://jellyfin.example",
                username = "demo",
                providerId = "jellyfin",
            ),
        ),
    )

    private fun plan() = NaviampConnectionAttemptPlan(
        restoreSavedSession = false,
        clearExistingPlayback = false,
        clearProviderData = false,
        runFullLibraryRefresh = false,
    )
}

private class RecordingSessionPort(
    var inventory: NaviampCoreConnectionInventory,
) : NaviampCoreProviderSessionPort {
    var serverSourceIds = emptySet<String>()
    override fun sourceIdsOfServer(id: String): Set<String> = serverSourceIds + id
    override fun certificatePathsOnlyOfServer(id: String): Set<String> = setOf("$id.pem")
    var serverData: app.naviamp.domain.cache.ServerDataSummary? = null
    override suspend fun serverDataSummary(id: String) = serverData
    val provider = RecordingProvider(failReports = false)
    val connections = mutableListOf<String>()
    val companions = mutableListOf<Pair<String, app.naviamp.domain.source.AurralCompanion>>()
    override suspend fun saveAurralCompanion(sourceId: String, companion: app.naviamp.domain.source.AurralCompanion) {
        companions += sourceId to companion
    }
    var refreshCalls = 0
    var persistCalls = 0
    var editableCalls = 0
    var provisioningCalls = 0
    var provisioning: NaviampCoreEditableConnection? = null
    val smartPlaylistPasswords = mutableListOf<String?>()

    override fun currentProvider(): MediaProvider = provider
    override fun initialInventory(): NaviampCoreConnectionInventory = inventory

    override suspend fun connect(
        request: NaviampCoreConnectionRequest,
        plan: NaviampConnectionAttemptPlan,
    ): NaviampCoreConnectedSession {
        val sourceId = when (request) {
            is NaviampCoreConnectionRequest.Form -> {
                connections += "form:${request.form.providerId}"
                "${request.form.providerId}-source"
            }
            is NaviampCoreConnectionRequest.Saved -> {
                connections += "saved:${request.id}"
                request.id
            }
        }
        inventory = inventory.copy(currentSourceId = sourceId)
        return NaviampCoreConnectedSession(sourceId, sourceId, inventory = inventory)
    }

    override suspend fun editableConnection(id: String): NaviampCoreEditableConnection {
        editableCalls += 1
        return NaviampCoreEditableConnection(ConnectionFormState())
    }

    override suspend fun currentProvisioningConnection(): NaviampCoreEditableConnection? {
        provisioningCalls += 1
        return provisioning
    }

    override suspend fun deleteConnection(id: String): NaviampCoreConnectionInventory {
        val deleted = sourceIdsOfServer(id)
        inventory = inventory.copy(
            connections = inventory.connections.filterNot { it.id in deleted },
            currentSourceId = inventory.currentSourceId.takeUnless { it in deleted },
        )
        return inventory
    }

    override suspend fun smartPlaylistProvider(password: String?): MediaProvider {
        smartPlaylistPasswords += password
        return provider
    }

    override suspend fun refreshActiveSession(): Boolean {
        refreshCalls += 1
        return true
    }

    override suspend fun persistActiveSession() {
        persistCalls += 1
    }

    override suspend fun clearActiveSession() = Unit
}
