package app.naviamp.domain.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsSyncCoordinatorTest {
    @Test fun documentAndSyncStampCommitBeforeLiveEffectsAndFailedBatchDoesNotRunThem() {
        var runtime = SettingsSyncRuntimeState()
        val events = mutableListOf<String>()
        var fail = false
        val coordinator = SettingsSyncCoordinator(
            state = { runtime }, saveState = { events += "stamp"; runtime = it }, nowEpochMillis = { 1L },
            buildLocalDocument = { document(it) }, applyDocument = { events += "document" },
            persistenceTransaction = { body ->
                events += "begin"
                if (fail) error("storage rejected")
                body(); events += "commit"
            }, afterDocumentApplied = { events += "effects" },
        )
        coordinator.applySyncedDocument(document(20))
        assertEquals(listOf("begin", "document", "stamp", "commit", "effects"), events)
        events.clear(); fail = true
        kotlin.test.assertFailsWith<IllegalStateException> { coordinator.applySyncedDocument(document(30)) }
        assertEquals(listOf("begin"), events)
        assertEquals(20L, runtime.lastAppliedSyncUpdateEpochMillis)
    }
    @Test
    fun appliesImportedDocumentAndMarksItApplied() {
        var runtime = SettingsSyncRuntimeState(lastLocalUpdateEpochMillis = 10L)
        var applied: SettingsSyncDocument? = null
        val coordinator = coordinator(
            state = { runtime },
            saveState = { runtime = it },
            apply = { applied = it },
        )
        val document = document(
            updatedAt = 20L,
            serverProfiles = listOf(profile("source")),
        )

        val result = coordinator.applySyncedDocument(document)

        assertEquals(document, applied)
        assertEquals(20L, runtime.lastLocalUpdateEpochMillis)
        assertEquals(20L, runtime.lastAppliedSyncUpdateEpochMillis)
        assertTrue(result.needsCredentials)
    }

    @Test
    fun importOfAProfileThisDeviceAlreadyHoldsCredentialsForNeedsNoPassword() {
        var runtime = SettingsSyncRuntimeState()
        val coordinator = SettingsSyncCoordinator(
            state = { runtime },
            saveState = { runtime = it },
            nowEpochMillis = { 100L },
            buildLocalDocument = { updatedAt -> document(updatedAt) },
            applyDocument = {},
            importNeedsCredentials = { false },
        )

        val result = coordinator.applySyncedDocument(document(updatedAt = 20L, serverProfiles = listOf(profile("source"))))

        assertFalse(result.needsCredentials)
    }

    @Test
    fun combinesChangesFromBothSidesOneSettingAtATime() {
        val base = document(1L)
        val shared = base.copy(
            updatedAtEpochMillis = 2L,
            preferences = base.preferences.copy(
                interfaceSettings = InterfaceSettings(keepScreenAwake = true, albumBlurRadiusDp = 30),
            ),
        )
        val local = base.copy(
            serverProfiles = listOf(profile("source")),
            preferences = base.preferences.copy(
                interfaceSettings = InterfaceSettings(showDesktopTooltips = false, albumBlurRadiusDp = 40),
            ),
        )

        val combined = shared.withLocalChanges(base = base, local = local)

        assertEquals(
            InterfaceSettings(keepScreenAwake = true, showDesktopTooltips = false, albumBlurRadiusDp = 40).normalized(),
            combined.preferences.interfaceSettings,
        )
        assertEquals(listOf("source"), combined.serverProfiles.map { it.id })
    }

    @Test
    fun anEntryRemovedHereStaysRemovedNextToOneAddedElsewhere() {
        val carousel = HomeSectionPresentationSettings()
        fun with(vararg sections: String) = document(1L).copy(
            preferences = SettingsSyncPreferences(
                interfaceSettings = InterfaceSettings(homeSectionPresentations = sections.associateWith { carousel }),
            ),
        )

        val combined = with("recent", "random", "added").withLocalChanges(
            base = with("recent", "random"),
            local = with("recent"),
        )

        assertEquals(setOf("recent", "added"), combined.preferences.interfaceSettings.homeSectionPresentations.keys)
    }

    @Test
    fun aSyncAddsServersButNeverEditsOneThisDeviceHas() {
        val here = profile("here").copy(tls = SettingsSyncTlsSettings(customCertificatePath = "/here.pem"))
        val there = profile("there").copy(displayName = "Renamed", tls = SettingsSyncTlsSettings(customCertificatePath = "C:/there.pem"))
        val second = profile("second").copy(primaryUrl = "https://second.example")
        val local = document(1L, listOf(here))
        var runtime = SettingsSyncRuntimeState(lastLocalUpdateEpochMillis = 1L, lastAppliedSyncUpdateEpochMillis = 1L, settingsAtLastSync = local)
        var applied: SettingsSyncDocument? = null
        val coordinator = SettingsSyncCoordinator(
            state = { runtime }, saveState = { runtime = it }, nowEpochMillis = { 100L },
            buildLocalDocument = { document(it, listOf(here) + applied?.serverProfiles.orEmpty()) },
            applyDocument = { applied = it },
        )

        val plan = coordinator.planSync(document(20L, listOf(there, second)))
        coordinator.finish(plan)

        assertEquals(SettingsSyncOperationKind.Imported, plan.kind)
        assertEquals(listOf(second), applied?.serverProfiles)
        // The other device's own details stay in the file until they change here.
        assertEquals(SettingsSyncOperationKind.NoOp, coordinator.planSync(document(20L, listOf(there, second))).kind)
    }

    @Test
    fun theOrderAndIdsOfServersAreNotChanges() {
        val second = profile("b").copy(primaryUrl = "https://second.example")
        var runtime = SettingsSyncRuntimeState(lastLocalUpdateEpochMillis = 5L)
        val coordinator = SettingsSyncCoordinator(
            state = { runtime }, saveState = { runtime = it }, nowEpochMillis = { 100L },
            buildLocalDocument = { document(it, listOf(profile("a"), second)) }, applyDocument = {},
        )

        assertEquals(
            SettingsSyncOperationKind.NoOp,
            coordinator.planSync(document(20L, listOf(second.copy(id = "x"), profile("y")))).kind,
        )
    }

    @Test
    fun aSettingAnOlderVersionDoesNotKnowKeepsItsValueHere() {
        val local = document(1L).copy(
            preferences = SettingsSyncPreferences(interfaceSettings = InterfaceSettings(keepScreenAwake = true)),
        )
        val shared = SettingsSyncJson.decode(
            """{"updatedAtEpochMillis":20,"preferences":{"interfaceSettings":{"showDesktopTooltips":false}}}""",
        )

        val combined = shared.withLocalChanges(base = local, local = local).preferences.interfaceSettings

        assertTrue(combined.keepScreenAwake)
        assertFalse(combined.showDesktopTooltips)
    }

    @Test
    fun aDeviceUpgradedFromAnEarlierVersionAsksOnlyWhenBothSidesChanged() {
        // Earlier versions recorded when they last synced, but not the settings of that moment.
        fun kind(localUpdate: Long, file: Long, servers: List<SettingsSyncServerProfile> = listOf(profile("source"))): SettingsSyncOperationKind {
            var runtime = SettingsSyncRuntimeState(lastLocalUpdateEpochMillis = localUpdate, lastAppliedSyncUpdateEpochMillis = 10L)
            return coordinator(state = { runtime }, saveState = { runtime = it })
                .planSync(document(file, servers)).kind
        }

        assertEquals(SettingsSyncOperationKind.NoOp, kind(localUpdate = 10L, file = 10L, servers = emptyList()))
        assertEquals(SettingsSyncOperationKind.Exported, kind(localUpdate = 20L, file = 10L))
        assertEquals(SettingsSyncOperationKind.Imported, kind(localUpdate = 10L, file = 20L))
        assertEquals(SettingsSyncOperationKind.NeedsSetupChoice, kind(localUpdate = 20L, file = 30L))
    }

    private fun coordinator(
        state: () -> SettingsSyncRuntimeState,
        saveState: (SettingsSyncRuntimeState) -> Unit,
        now: () -> Long = { 100L },
        apply: (SettingsSyncDocument) -> Unit = {},
    ): SettingsSyncCoordinator =
        SettingsSyncCoordinator(
            state = state,
            saveState = saveState,
            nowEpochMillis = now,
            buildLocalDocument = { updatedAt -> document(updatedAt) },
            applyDocument = apply,
        )

    private fun document(
        updatedAt: Long,
        serverProfiles: List<SettingsSyncServerProfile> = emptyList(),
    ): SettingsSyncDocument =
        SettingsSyncDocument(
            updatedAtEpochMillis = updatedAt,
            serverProfiles = serverProfiles,
        )

    private fun profile(id: String): SettingsSyncServerProfile =
        SettingsSyncServerProfile(
            id = id,
            displayName = "Goosepod",
            username = "ursasmar",
            primaryUrl = "https://navidrome.example",
        )
}
