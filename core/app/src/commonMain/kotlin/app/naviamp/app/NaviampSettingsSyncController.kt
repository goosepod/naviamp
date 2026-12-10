package app.naviamp.app

import app.naviamp.domain.settings.SettingsSyncCoordinator
import app.naviamp.domain.settings.SettingsSyncDocument
import app.naviamp.domain.settings.SettingsSyncLocalSnapshot
import app.naviamp.domain.settings.SettingsSyncMirrorDocumentSelection
import app.naviamp.domain.settings.SettingsSyncOperationResult
import app.naviamp.domain.settings.SettingsSyncRuntimeState
import app.naviamp.domain.settings.buildSettingsSyncDocument
import app.naviamp.domain.settings.settingsSyncImportNeedsCredentials
import app.naviamp.domain.settings.selectSettingsSyncMirrorDocument

data class NaviampSettingsSyncReconciliation(
    val selection: SettingsSyncMirrorDocumentSelection,
    val result: SettingsSyncOperationResult,
)

/** Shared application owner for settings snapshots, timestamps, import, export, and reconciliation. */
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
        deviceId = deviceId,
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

    fun setAutoExportEnabled(enabled: Boolean) = coordinator.setAutoExportEnabled(enabled)

    fun localSnapshot(): SettingsSyncLocalSnapshot = snapshot()

    fun applySyncedDocument(document: SettingsSyncDocument): SettingsSyncOperationResult =
        coordinator.applySyncedDocument(document)

    fun exportCurrent(markChanged: Boolean = false): SettingsSyncOperationResult =
        coordinator.exportCurrent(markChanged)

    fun documentWritten(document: SettingsSyncDocument) = coordinator.documentWritten(document)

    fun autoExport(): SettingsSyncOperationResult? = coordinator.autoExport()

    fun reconcileStartup(
        syncedDocument: SettingsSyncDocument?,
        syncLocationConfigured: Boolean,
    ): SettingsSyncOperationResult = coordinator.reconcileStartup(syncedDocument, syncLocationConfigured)

    fun reconcileDocuments(
        localMirrorDocument: SettingsSyncDocument?,
        providerDocument: SettingsSyncDocument?,
        syncLocationConfigured: Boolean,
    ): NaviampSettingsSyncReconciliation {
        val selection = selectSettingsSyncMirrorDocument(localMirrorDocument, providerDocument)
        return NaviampSettingsSyncReconciliation(
            selection = selection,
            result = reconcileStartup(selection.document, syncLocationConfigured),
        )
    }
}

fun settingsSyncAutoExportEnabled(requested: Boolean, locationConfigured: Boolean): Boolean =
    requested && locationConfigured
