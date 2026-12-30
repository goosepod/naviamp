package app.naviamp.presentation

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import app.naviamp.app.NaviampSettingsSyncController
import app.naviamp.app.settingsSyncAutoExportEnabled
import app.naviamp.domain.access.PersistedGrantAccess
import app.naviamp.domain.access.PersistedGrantEffect
import app.naviamp.domain.access.resolvePersistedGrant
import app.naviamp.domain.settings.SettingsSyncDocument
import app.naviamp.domain.settings.SettingsSyncLocalSnapshot
import app.naviamp.domain.settings.settingsSyncImportedConnection
import app.naviamp.domain.source.SavedMediaSource
import app.naviamp.domain.settings.SettingsSyncOperationResult
import app.naviamp.domain.settings.SettingsSyncPlan
import app.naviamp.ui.NaviampSettingsSyncPicker
import app.naviamp.ui.NaviampSettingsSyncStatus
import app.naviamp.ui.NaviampSettingsSyncUi
import app.naviamp.ui.load
import app.naviamp.ui.naviampVisualizerFromName

data class NaviampCoreSettingsSyncConfiguration(
    val directoryPath: String? = null,
    val autoExportEnabled: Boolean = false,
) {
    fun normalized(): NaviampCoreSettingsSyncConfiguration {
        val directory = directoryPath?.trim()?.takeIf(String::isNotEmpty)
        return copy(
            directoryPath = directory,
            autoExportEnabled = settingsSyncAutoExportEnabled(autoExportEnabled, directory != null),
        )
    }
}

/** Core-owned serialization over a host's opaque settings value effect. */
class NaviampCoreSettingsSyncConfigurationStore(
    private val values: NaviampCoreSettingsValueStore,
    private val legacy: NaviampCoreLegacySettingsValueStore? = values as? NaviampCoreLegacySettingsValueStore,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    fun load(): NaviampCoreSettingsSyncConfiguration {
        val directory = values.read(KeySettingsSyncDirectory)
            ?: values.read(LegacyIosSettingsSyncDirectoryKey)
        val autoExport = (
            values.read(KeySettingsSyncAutoExport)
                ?: values.read(LegacyIosSettingsSyncAutoExportKey)
            )?.toBooleanStrictOrNull()
        if (directory != null || autoExport != null) {
            return NaviampCoreSettingsSyncConfiguration(directory, autoExport ?: false).normalized()
        }
        val old = legacy?.let { legacyValues ->
            listOf(LegacyDesktopSettingsSyncKey, LegacySettingsSyncConfigurationKey)
                .firstNotNullOfOrNull { key ->
                    legacyValues.read(key)
                        ?.let { encoded -> runCatching { json.parseToJsonElement(encoded).jsonObject }.getOrNull() }
                }
        }
        return NaviampCoreSettingsSyncConfiguration(
            directoryPath = old?.get("directoryPath")?.jsonPrimitive?.contentOrNull,
            autoExportEnabled = old?.get("autoExportEnabled")?.jsonPrimitive?.booleanOrNull ?: false,
        ).normalized()
    }

    fun save(configuration: NaviampCoreSettingsSyncConfiguration) {
        val normalized = configuration.normalized()
        values.write(KeySettingsSyncDirectory, normalized.directoryPath.orEmpty())
        values.write(KeySettingsSyncAutoExport, normalized.autoExportEnabled.toString())
    }
}

private const val KeySettingsSyncDirectory = "naviamp.sync.directory"
private const val KeySettingsSyncAutoExport = "naviamp.sync.autoExport"
private const val LegacyDesktopSettingsSyncKey = "settingsSync"
private const val LegacySettingsSyncConfigurationKey = "settingsSyncConfiguration"
private const val LegacyIosSettingsSyncDirectoryKey = "settingsSyncDirectoryReference"
private const val LegacyIosSettingsSyncAutoExportKey = "settingsSyncAutoExportEnabled"

/** Native settings-document effects. Core owns all workflow, status, and presentation decisions. */
interface NaviampCoreSettingsSyncPort {
    fun configuration(): NaviampCoreSettingsSyncConfiguration
    fun saveConfiguration(configuration: NaviampCoreSettingsSyncConfiguration)
    suspend fun readDocument(directoryPath: String): SettingsSyncDocument?
    suspend fun readDocumentFile(filePath: String): SettingsSyncDocument?
    suspend fun writeDocument(directoryPath: String, document: SettingsSyncDocument): String
    suspend fun chooseDirectory(currentPath: String?, title: String): String?
    suspend fun chooseDocument(currentPath: String?, title: String): String?
    fun defaultDirectory(): String
    val available: Boolean

    /**
     * Resolves and recreates persisted location grants when the host issues them (Apple
     * security-scoped bookmarks). Null when saved locations are plain paths that never go stale.
     */
    val locationGrants: PersistedGrantEffect? get() = null
}

/** Default for hosts without a native document picker; network settings transfer remains shared. */
object UnavailableNaviampCoreSettingsSyncPort : NaviampCoreSettingsSyncPort {
    override val available = false
    override fun configuration() = NaviampCoreSettingsSyncConfiguration()
    override fun saveConfiguration(configuration: NaviampCoreSettingsSyncConfiguration) = Unit
    override suspend fun readDocument(directoryPath: String): SettingsSyncDocument? = null
    override suspend fun readDocumentFile(filePath: String): SettingsSyncDocument? = null
    // Core never writes when [available] is false; reaching this is a host wiring error.
    override suspend fun writeDocument(directoryPath: String, document: SettingsSyncDocument): String =
        error("Settings documents are unavailable on this host")
    override suspend fun chooseDirectory(currentPath: String?, title: String): String? = null
    override suspend fun chooseDocument(currentPath: String?, title: String): String? = null
    override fun defaultDirectory() = ""
}

data class NaviampCoreSettingsSyncServices(
    val controller: NaviampSettingsSyncController,
    val port: NaviampCoreSettingsSyncPort,
    /** Words a native picker title in the selected language. */
    val pickerTitle: suspend (NaviampSettingsSyncPicker) -> String = { it.label.load() },
)

/** Owns every settings-sync transaction and publishes its common state. */
class NaviampCoreSettingsSyncController(
    private val stateStore: NaviampCoreStateStore,
    private val services: NaviampCoreSettingsSyncServices,
    // Also receives the saved connection to continue with: the one the document's first server
    // profile resolved to, or null to keep the current one.
    private val onDocumentApplied: suspend (SettingsSyncLocalSnapshot, SavedMediaSource?) -> Unit = { _, _ -> },
) : NaviampCoreCommandController {
    private var status: NaviampSettingsSyncStatus? = null
        set(value) {
            field = value
            locationNeedsReselection = false
        }
    private var locationNeedsReselection = false

    private val transactions = Mutex()
    private var automaticSyncWaiting = false

    init {
        publish()
    }

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult =
        if (command is NaviampCoreCommand.SettingsSync) NaviampCoreImmediateCommandResult.Deferred
        else NaviampCoreImmediateCommandResult.Unhandled

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        if (command !is NaviampCoreCommand.SettingsSync) return null
        // A picker can stay open for as long as the listener likes, so it opens before the lock.
        val transaction: suspend () -> Unit = when (command) {
            is NaviampCoreCommand.SettingsSync.ChangeDirectory -> ({ changeDirectory(command.path) })
            is NaviampCoreCommand.SettingsSync.SelectImportDirectory -> ({ selectImportDirectory(command.path) })
            is NaviampCoreCommand.SettingsSync.ChangeAutoExport -> ({ changeAutoExport(command.enabled) })
            NaviampCoreCommand.SettingsSync.SyncNow -> ({ sync(automatic = false) })
            NaviampCoreCommand.SettingsSync.Import -> ({ import() })
            is NaviampCoreCommand.SettingsSync.ImportFilePath -> ({ importFile(command.path) })
            NaviampCoreCommand.SettingsSync.ImportFile -> pickDocument()?.let { file -> { importFile(file) } }
            NaviampCoreCommand.SettingsSync.ChooseFolder ->
                pickDirectory(NaviampSettingsSyncPicker.ChooseFolder)?.let { folder -> { changeDirectory(folder) } }
            NaviampCoreCommand.SettingsSync.ImportFolder ->
                pickDirectory(NaviampSettingsSyncPicker.Import)?.let { folder -> { selectImportDirectory(folder) } }
            NaviampCoreCommand.SettingsSync.ExportFolder ->
                pickDirectory(NaviampSettingsSyncPicker.Export)?.let { folder -> { exportTo(folder) } }
        } ?: return NaviampCoreCommandResult.Completed
        transactions.withLock {
            transact(transaction)
        }
        return NaviampCoreCommandResult.Completed
    }

    /** Also picks up what other devices changed while this one was closed. */
    suspend fun syncAutomatically() {
        if (!configuration().autoExportEnabled || automaticSyncWaiting) return
        // One waiting sync covers every change made until it starts.
        automaticSyncWaiting = true
        transactions.withLock {
            automaticSyncWaiting = false
            if (configuration().autoExportEnabled) transact { sync(automatic = true) }
        }
    }

    suspend fun localSettingsChanged() {
        services.controller.markLocalChanged()
        syncAutomatically()
    }

    /** A failure is only shown: what changed stays recorded here, and the next sync includes it. */
    private suspend fun transact(transaction: suspend () -> Unit) {
        try {
            transaction()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = NaviampSettingsSyncStatus.Failed
        }
        publish()
    }

    /** Compares both copies first, so neither replaces changes the other has not seen. */
    private suspend fun sync(automatic: Boolean) {
        val directory = documentDirectory() ?: return
        val shared = services.port.readDocument(directory)
        // A file that is not downloaded yet, or on a drive that is not connected, looks missing too.
        if (shared == null && automatic && services.controller.hasSynced) error("The settings sync file is missing.")
        // Someone using a connection keeps it; only a device without one continues with the file's.
        val connected = stateStore.state.value.shell.connectionSettings.currentSourceId != null
        complete(directory, services.controller.planSync(shared), automatic, continueWithConnection = !automatic && !connected)
    }

    private suspend fun complete(
        directory: String,
        plan: SettingsSyncPlan,
        automatic: Boolean,
        continueWithConnection: Boolean = false,
    ) {
        val written = plan.documentToWrite?.let { services.port.writeDocument(directory, it) }
        val result = services.controller.finish(plan)
        status = written?.let { NaviampSettingsSyncStatus.Exported(it, automatic) } ?: result.status()
        result.appliedDocument?.let { publishAppliedSnapshot(it, continueWithConnection) }
    }

    private suspend fun changeDirectory(path: String?) {
        useDirectory(path)
        status = NaviampSettingsSyncStatus.Location(configuration().directoryPath != null)
        if (configuration().autoExportEnabled) sync(automatic = true)
    }

    private fun useDirectory(path: String?) {
        val previous = configuredDirectory()
        save(configuration().copy(directoryPath = path))
        if (configuredDirectory() != previous) services.controller.forgetLastSync()
    }

    private suspend fun selectImportDirectory(path: String) {
        useDirectory(path)
        import()
    }

    private suspend fun changeAutoExport(enabled: Boolean) {
        save(configuration().copy(autoExportEnabled = enabled))
        status = NaviampSettingsSyncStatus.AutoExport(configuration().autoExportEnabled)
        if (configuration().autoExportEnabled) sync(automatic = true)
    }

    private suspend fun import() {
        val directory = documentDirectory() ?: return
        val document = services.port.readDocument(directory)
            ?: error("No settings sync file found in that folder.")
        publishImport(services.controller.applySyncedDocument(document))
    }

    private suspend fun publishImport(result: SettingsSyncOperationResult) {
        status = result.status()
        result.appliedDocument?.let { publishAppliedSnapshot(it, continueWithConnection = true) }
    }

    /**
     * Applies the portable preferences of a Connect account transfer (#714) with the same
     * normalization and defaults as a file import. Accounts are handled by Connect itself, so
     * server profiles are ignored here and no import follow-up (reconnect or password editor) runs.
     */
    fun applyTransferredPreferences(document: SettingsSyncDocument) {
        services.controller.applyOtherDocument(document.copy(serverProfiles = emptyList()))
        showSnapshot(services.controller.localSnapshot())
    }

    private fun showSnapshot(snapshot: SettingsSyncLocalSnapshot) {
        stateStore.updateShell { shell ->
            shell.copy(
                general = shell.general.copy(interfaceSettings = snapshot.interfaceSettings),
                playback = shell.playback.copy(settings = snapshot.playback),
                cache = snapshot.cache?.let { shell.cache.copy(settings = it) } ?: shell.cache,
                shellChrome = shell.shellChrome.copy(
                    selectedVisualizer = naviampVisualizerFromName(snapshot.visualizer.selectedVisualizer),
                ),
            )
        }
    }

    private suspend fun importFile(selectedPath: String) {
        val path = accessibleLocation(selectedPath, persist = false) ?: return
        val document = services.port.readDocumentFile(path)
            ?: error("The selected file is not a Naviamp settings document.")
        // Picking the sync folder's own file is how a listener chooses that copy.
        val shared = configuredDirectory()?.let { directory ->
            accessibleLocation(directory, persist = true)?.let { readableDocument(it) }
        }
        publishImport(
            if (document == shared) services.controller.applySyncedDocument(document)
            else services.controller.applyOtherDocument(document),
        )
    }

    /** Null also when the file cannot be read: a deliberate choice may replace a damaged file. */
    private suspend fun readableDocument(directory: String): SettingsSyncDocument? =
        try {
            services.port.readDocument(directory)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private suspend fun exportTo(folder: String) {
        useDirectory(folder)
        val directory = documentDirectory() ?: return
        complete(directory, services.controller.planExport(replacing = readableDocument(directory)), automatic = false)
    }

    /** The folder with the shared file, or null after publishing why there is none to use. */
    private fun documentDirectory(): String? {
        val directory = configuredDirectory()
        // Hosts without settings documents have no file, even with a stale saved folder.
        if (directory == null || !services.port.available) {
            status = NaviampSettingsSyncStatus.MissingLocation
            return null
        }
        return accessibleLocation(directory, persist = true)
    }

    private suspend fun pickDirectory(picker: NaviampSettingsSyncPicker): String? = services.port.chooseDirectory(
        currentPath = configuredDirectory() ?: services.port.defaultDirectory(),
        title = services.pickerTitle(picker),
    )

    private suspend fun pickDocument(): String? = services.port.chooseDocument(
        currentPath = configuredDirectory() ?: services.port.defaultDirectory(),
        title = services.pickerTitle(NaviampSettingsSyncPicker.Import),
    )

    private fun configuration() = services.port.configuration().normalized()

    private fun configuredDirectory() = configuration().directoryPath

    private fun save(configuration: NaviampCoreSettingsSyncConfiguration) {
        services.port.saveConfiguration(configuration.normalized())
    }

    /**
     * Applies the shared grant policy before a document transaction. A refreshed grant replaces the
     * saved folder when [persist] is set; an unreachable one asks the user to choose it again.
     */
    private fun accessibleLocation(reference: String, persist: Boolean): String? {
        val grants = services.port.locationGrants ?: return reference
        return when (val access = resolvePersistedGrant(reference, grants)) {
            is PersistedGrantAccess.Valid -> access.token
            is PersistedGrantAccess.Refreshed -> {
                if (persist) save(configuration().copy(directoryPath = access.token))
                access.token
            }
            PersistedGrantAccess.NeedsReselection -> {
                status = null
                locationNeedsReselection = true
                null
            }
        }
    }

    private suspend fun publishAppliedSnapshot(document: SettingsSyncDocument, continueWithConnection: Boolean) {
        val snapshot = services.controller.localSnapshot()
        showSnapshot(snapshot)
        onDocumentApplied(
            snapshot,
            if (continueWithConnection) settingsSyncImportedConnection(document, snapshot.serverProfiles) else null,
        )
    }

    private fun publish() {
        val configuration = configuration()
        stateStore.update { state ->
            state.copy(
                settingsSync = NaviampSettingsSyncUi(
                    directoryPath = configuration.directoryPath,
                    autoExportEnabled = configuration.autoExportEnabled,
                    status = status,
                    available = services.port.available,
                    locationNeedsReselection = locationNeedsReselection,
                ),
            )
        }
    }
}

private fun SettingsSyncOperationResult.status(): NaviampSettingsSyncStatus =
    NaviampSettingsSyncStatus.Reconciled(kind, needsCredentials)
