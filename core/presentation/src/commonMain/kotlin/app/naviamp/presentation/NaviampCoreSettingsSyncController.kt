package app.naviamp.presentation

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
    // Receives the saved connection the document's first server profile resolved to, if any.
    private val onDocumentApplied: suspend (SettingsSyncLocalSnapshot, SavedMediaSource?) -> Unit = { _, _ -> },
) : NaviampCoreCommandController {
    private var status: NaviampSettingsSyncStatus? = null
        set(value) {
            field = value
            locationNeedsReselection = false
        }
    private var locationNeedsReselection = false

    init {
        services.controller.setAutoExportEnabled(configuration().autoExportEnabled)
        publish()
    }

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult =
        if (command is NaviampCoreCommand.SettingsSync) NaviampCoreImmediateCommandResult.Deferred
        else NaviampCoreImmediateCommandResult.Unhandled

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        when (command) {
            is NaviampCoreCommand.SettingsSync.ChangeDirectory -> changeDirectory(command.path)
            is NaviampCoreCommand.SettingsSync.SelectImportDirectory -> selectImportDirectory(command.path)
            is NaviampCoreCommand.SettingsSync.ChangeAutoExport -> changeAutoExport(command.enabled)
            NaviampCoreCommand.SettingsSync.Export -> export()
            NaviampCoreCommand.SettingsSync.Import -> import()
            NaviampCoreCommand.SettingsSync.ImportFile -> selectAndImportFile()
            is NaviampCoreCommand.SettingsSync.ImportFilePath -> importFile(command.path)
            NaviampCoreCommand.SettingsSync.ChooseFolder -> chooseFolder()
            NaviampCoreCommand.SettingsSync.ImportFolder -> selectAndImport()
            NaviampCoreCommand.SettingsSync.ExportFolder -> exportFolder()
            else -> return null
        }
        publish()
        return NaviampCoreCommandResult.Completed
    }

    suspend fun localSettingsChanged() {
        services.controller.markLocalChanged()
        write(services.controller.autoExport()?.documentToWrite, automatic = true)
        publish()
    }

    private fun changeDirectory(path: String?) {
        save(configuration().copy(directoryPath = path))
        status = NaviampSettingsSyncStatus.Location(configuration().directoryPath != null)
    }

    private suspend fun selectImportDirectory(path: String) {
        save(configuration().copy(directoryPath = path))
        import()
    }

    private suspend fun changeAutoExport(enabled: Boolean) {
        save(configuration().copy(autoExportEnabled = enabled))
        services.controller.setAutoExportEnabled(configuration().autoExportEnabled)
        status = NaviampSettingsSyncStatus.AutoExport(configuration().autoExportEnabled)
        if (configuration().autoExportEnabled) write(services.controller.autoExport()?.documentToWrite, automatic = true)
    }

    private suspend fun export() {
        write(services.controller.exportCurrent(markChanged = true).documentToWrite, automatic = false)
    }

    private suspend fun import() {
        val configured = configuredDirectory() ?: return missingDirectory()
        val directory = accessibleLocation(configured, persist = true) ?: return
        val document = services.port.readDocument(directory)
            ?: error("No settings sync file found in that folder.")
        status = services.controller.applySyncedDocument(document).status()
        publishAppliedSnapshot(services.controller.localSnapshot(), document)
    }

    /**
     * Applies the portable preferences of a Connect account transfer (#714) with the same
     * normalization and defaults as a file import. Accounts are handled by Connect itself, so
     * server profiles are ignored here and no import follow-up (reconnect or password editor) runs.
     */
    fun applyTransferredPreferences(document: SettingsSyncDocument) {
        services.controller.applySyncedDocument(document.copy(serverProfiles = emptyList()))
        val snapshot = services.controller.localSnapshot()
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

    private suspend fun chooseFolder() {
        val selected = pickDirectory(NaviampSettingsSyncPicker.ChooseFolder) ?: return
        changeDirectory(selected)
    }

    private suspend fun selectAndImport() {
        val selected = pickDirectory(NaviampSettingsSyncPicker.Import) ?: return
        selectImportDirectory(selected)
    }

    private suspend fun selectAndImportFile() {
        val selected = services.port.chooseDocument(
            currentPath = configuredDirectory() ?: services.port.defaultDirectory(),
            title = services.pickerTitle(NaviampSettingsSyncPicker.Import),
        ) ?: return
        importFile(selected)
    }

    private suspend fun importFile(selectedPath: String) {
        val path = accessibleLocation(selectedPath, persist = false) ?: return
        val document = services.port.readDocumentFile(path)
            ?: error("The selected file is not a Naviamp settings document.")
        status = services.controller.applySyncedDocument(document).status()
        publishAppliedSnapshot(services.controller.localSnapshot(), document)
    }

    private suspend fun exportFolder() {
        val selected = pickDirectory(NaviampSettingsSyncPicker.Export) ?: return
        save(configuration().copy(directoryPath = selected))
        export()
    }

    private suspend fun write(document: SettingsSyncDocument?, automatic: Boolean) {
        document ?: return
        val directory = configuredDirectory()
        // Hosts without settings documents have no file to write, even with a stale saved folder.
        if (directory == null || !services.port.available) {
            missingDirectory()
            return
        }
        val accessible = accessibleLocation(directory, persist = true) ?: return
        val displayName = services.port.writeDocument(accessible, document)
        services.controller.documentWritten(document)
        status = NaviampSettingsSyncStatus.Exported(displayName, automatic)
    }

    private suspend fun pickDirectory(picker: NaviampSettingsSyncPicker): String? = services.port.chooseDirectory(
        currentPath = configuredDirectory() ?: services.port.defaultDirectory(),
        title = services.pickerTitle(picker),
    )

    private fun configuration() = services.port.configuration().normalized()

    private fun configuredDirectory() = configuration().directoryPath

    private fun save(configuration: NaviampCoreSettingsSyncConfiguration) {
        services.port.saveConfiguration(configuration.normalized())
    }

    private fun missingDirectory() {
        status = NaviampSettingsSyncStatus.MissingLocation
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

    private suspend fun publishAppliedSnapshot(snapshot: SettingsSyncLocalSnapshot, document: SettingsSyncDocument) {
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
        onDocumentApplied(snapshot, settingsSyncImportedConnection(document, snapshot.serverProfiles))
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
