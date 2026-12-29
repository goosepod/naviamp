package app.naviamp.app

import app.naviamp.domain.settings.SettingsSyncCoordinator
import app.naviamp.domain.settings.SettingsSyncDocument
import app.naviamp.domain.settings.SettingsSyncLocalSnapshot
import app.naviamp.domain.settings.SettingsSyncOperationResult
import app.naviamp.domain.settings.SettingsSyncPlan
import app.naviamp.domain.settings.SettingsSyncRuntimeState
import app.naviamp.domain.settings.buildSettingsSyncDocument
import app.naviamp.domain.settings.settingsSyncImportNeedsCredentials

/** Shared application owner for settings snapshots, import, export, and sync. */
class NaviampSettingsSyncController(
    deviceId: String,
    state: () -> SettingsSyncRuntimeState,
    saveState: (SettingsSyncRuntimeState) -> Unit,
    nowEpochMillis: () -> Long,
    private val snapshot: () -> SettingsSyncLocalSnapshot,
    applyDocument: (SettingsSyncDocument) -> Unit,
    persistenceTransaction: (() -> Unit) -> Unit = { it() },
    afterDocumentApplied: (SettingsSyncDocument) -> Unit = {},
) {
    private val coordinator = SettingsSyncCoordinator(
        state = state,
        saveState = saveState,
        nowEpochMillis = nowEpochMillis,
        buildLocalDocument = { updatedAtEpochMillis ->
            buildSettingsSyncDocument(
                snapshot = snapshot(),
                nowEpochMillis = updatedAtEpochMillis,
                deviceId = deviceId,
            )
        },
        applyDocument = applyDocument,
        persistenceTransaction = persistenceTransaction,
        afterDocumentApplied = afterDocumentApplied,
        importNeedsCredentials = { document -> settingsSyncImportNeedsCredentials(document, snapshot().serverProfiles) },
    )

    fun markLocalChanged() = coordinator.markLocalChanged()

    fun forgetLastSync() = coordinator.forgetLastSync()

    fun localSnapshot(): SettingsSyncLocalSnapshot = snapshot()

    /** Whether this device has used the shared file in the current folder before. */
    val hasSynced: Boolean get() = coordinator.hasSynced

    fun planSync(synced: SettingsSyncDocument?): SettingsSyncPlan = coordinator.planSync(synced)

    fun planExport(replacing: SettingsSyncDocument? = null): SettingsSyncPlan = coordinator.planExport(replacing)

    fun finish(plan: SettingsSyncPlan): SettingsSyncOperationResult = coordinator.finish(plan)

    fun applySyncedDocument(document: SettingsSyncDocument): SettingsSyncOperationResult =
        coordinator.applySyncedDocument(document)

    fun applyOtherDocument(document: SettingsSyncDocument): SettingsSyncOperationResult =
        coordinator.applyOtherDocument(document)
}

fun settingsSyncAutoExportEnabled(requested: Boolean, locationConfigured: Boolean): Boolean =
    requested && locationConfigured
