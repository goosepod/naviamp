package app.naviamp.presentation

import app.naviamp.app.NaviampSettingsSyncController
import app.naviamp.domain.settings.CurrentSettingsSyncSchemaVersion
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.SettingsSyncJson
import app.naviamp.domain.settings.SettingsSyncDocument
import app.naviamp.domain.settings.SettingsSyncLocalSnapshot
import app.naviamp.domain.settings.SettingsSyncOperationKind
import app.naviamp.domain.settings.SettingsSyncRuntimeState
import app.naviamp.ui.NaviampSettingsSyncStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Two complete app cores that share one folder, the way two installations do (#934). */
@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreSettingsSyncDevicesTest {
    @Test
    fun aDeviceStartsWithTheChangesAnotherOneMadeWhileItWasClosed() = devicesTest {
        syncedDevices()
        phone.close()
        desktop.change { it.copy(keepScreenAwake = true) }

        phone.open()

        assertTrue(phone.settings.keepScreenAwake)
        assertTrue(phone.shownSettings.keepScreenAwake)
        assertEquals(NaviampSettingsSyncStatus.Reconciled(SettingsSyncOperationKind.Imported), phone.status)
    }

    @Test
    fun aDeviceStartsByPublishingWhatItCouldNotWriteBefore() = devicesTest {
        syncedDevices()
        folder.available = false
        phone.change { it.copy(keepScreenAwake = true) }
        assertEquals(NaviampSettingsSyncStatus.Failed, phone.status)
        phone.close()
        folder.available = true

        phone.open()

        assertTrue(folder.settings.keepScreenAwake)
    }

    @Test
    fun anAutomaticSyncKeepsWhatAnotherDeviceChangedSinceTheLastOne() = devicesTest {
        syncedDevices()
        desktop.change { it.copy(keepScreenAwake = true) }

        phone.change { it.copy(showDesktopTooltips = false) }

        assertTrue(folder.settings.keepScreenAwake)
        assertFalse(folder.settings.showDesktopTooltips)
        assertEquals(folder.settings, phone.settings)
        assertEquals(folder.settings, phone.shownSettings)
        desktop.syncNow()
        assertEquals(folder.settings, desktop.settings)
    }

    @Test
    fun syncNowKeepsWhatAnotherDeviceChangedSinceTheLastOne() = devicesTest {
        syncedDevices()
        phone.changeAutoSync(false)
        phone.change { it.copy(showDesktopTooltips = false) }
        desktop.change { it.copy(keepScreenAwake = true) }

        phone.syncNow()

        assertEquals(folder.settings, phone.settings)
        assertTrue(folder.settings.keepScreenAwake)
        assertFalse(folder.settings.showDesktopTooltips)
    }

    @Test
    fun theDeviceThatSyncsLastDecidesASettingBothChanged() = devicesTest {
        syncedDevices()
        phone.changeAutoSync(false)
        phone.change { it.copy(albumBlurRadiusDp = 40) }
        desktop.change { it.copy(albumBlurRadiusDp = 30) }

        phone.syncNow()

        assertEquals(40, folder.settings.albumBlurRadiusDp)
    }

    @Test
    fun aDeviceWhoseClockIsBehindStillExchangesChanges() = devicesTest {
        phone.clockOffset = -86_400_000L
        syncedDevices()

        phone.change { it.copy(showDesktopTooltips = false) }
        desktop.syncNow()
        assertFalse(desktop.settings.showDesktopTooltips)

        desktop.change { it.copy(keepScreenAwake = true) }
        phone.syncNow()
        assertTrue(phone.settings.keepScreenAwake)
    }

    @Test
    fun syncingWithoutChangesLeavesTheFileAlone() = devicesTest {
        syncedDevices()
        val before = folder.text

        phone.syncNow()
        desktop.syncNow()
        phone.close()
        phone.open()

        assertEquals(before, folder.text)
        assertEquals(NaviampSettingsSyncStatus.Reconciled(SettingsSyncOperationKind.NoOp), desktop.status)
    }

    @Test
    fun aDeviceWithItsOwnSettingsAsksBeforeJoiningAFolder() = devicesTest {
        desktop.open()
        desktop.change { it.copy(keepScreenAwake = true) }
        desktop.changeAutoSync(true)
        phone.open()
        phone.change { it.copy(showDesktopTooltips = false) }
        val before = folder.text

        phone.changeAutoSync(true)

        assertEquals(NaviampSettingsSyncStatus.Reconciled(SettingsSyncOperationKind.NeedsSetupChoice), phone.status)
        assertEquals(before, folder.text)
        assertFalse(phone.settings.showDesktopTooltips)

        // Importing the folder's file answers the question, also for the syncs that follow.
        phone.importFile()
        assertTrue(phone.settings.showDesktopTooltips)
        phone.syncNow()
        assertEquals(NaviampSettingsSyncStatus.Reconciled(SettingsSyncOperationKind.NoOp), phone.status)
    }

    @Test
    fun exportingAnswersTheSameQuestionWithThisDevicesSettings() = devicesTest {
        desktop.open()
        desktop.change { it.copy(keepScreenAwake = true) }
        desktop.changeAutoSync(true)
        phone.open()
        phone.change { it.copy(showDesktopTooltips = false) }

        phone.exportToFolder()

        assertEquals(phone.settings, folder.settings)
        desktop.syncNow()
        assertEquals(phone.settings, desktop.settings)
    }

    @Test
    fun aFileFromANewerVersionIsNeitherAppliedNorReplaced() = devicesTest {
        syncedDevices()
        folder.text = """{"schemaVersion":${CurrentSettingsSyncSchemaVersion + 1},"preferences":"another shape"}"""
        val newer = folder.text
        val unsupported = NaviampSettingsSyncStatus.Reconciled(SettingsSyncOperationKind.UnsupportedSyncFile)

        phone.change { it.copy(keepScreenAwake = true) }
        assertEquals(unsupported, phone.status)
        listOf<suspend () -> Unit>(phone::syncNow, phone::importFile, phone::exportToFolder).forEach { action ->
            action()
            assertEquals(unsupported, phone.status)
            assertEquals(newer, folder.text)
        }
        phone.close()
        phone.open()

        assertEquals(unsupported, phone.status)
        assertEquals(newer, folder.text)
        assertTrue(phone.settings.keepScreenAwake)
    }

    @Test
    fun aDamagedFileIsOnlyReplacedByAnExport() = devicesTest {
        syncedDevices()
        folder.text = "{ half a file"

        phone.change { it.copy(keepScreenAwake = true) }
        assertEquals(NaviampSettingsSyncStatus.Failed, phone.status)
        assertEquals("{ half a file", folder.text)

        phone.syncNow()
        assertEquals(NaviampSettingsSyncStatus.Failed, phone.status)
        assertEquals("{ half a file", folder.text)

        phone.exportToFolder()
        assertTrue(folder.settings.keepScreenAwake)
    }

    @Test
    fun aChangeSurvivesAFailedWriteAndAnotherDevicesNextOne() = devicesTest {
        syncedDevices()
        desktop.change { it.copy(keepScreenAwake = true) }
        folder.writable = false
        phone.change { it.copy(showDesktopTooltips = false) }
        assertEquals(NaviampSettingsSyncStatus.Failed, phone.status)
        folder.writable = true
        desktop.change { it.copy(albumBlurRadiusDp = 30) }

        phone.syncNow()

        assertFalse(folder.settings.showDesktopTooltips)
        assertTrue(folder.settings.keepScreenAwake)
        assertEquals(30, folder.settings.albumBlurRadiusDp)
        assertEquals(folder.settings, phone.settings)
    }

    @Test
    fun aSettingChangedWhileTheFileIsWrittenIsKeptAndSentNext() = devicesTest {
        syncedDevices()
        phone.changeAutoSync(false)
        phone.change { it.copy(showDesktopTooltips = false) }
        desktop.change { it.copy(keepScreenAwake = true) }
        folder.duringNextWrite = { phone.changeStored { it.copy(albumBlurRadiusDp = 40) } }

        phone.syncNow()

        assertEquals(40, phone.settings.albumBlurRadiusDp)
        assertTrue(phone.settings.keepScreenAwake)
        phone.syncNow()
        assertEquals(phone.settings, folder.settings)
    }

    @Test
    fun aMissingFileIsOnlyReplacedWhenAsked() = devicesTest {
        syncedDevices()
        phone.close()
        folder.text = null

        phone.open()
        phone.change { it.copy(keepScreenAwake = true) }

        assertEquals(null, folder.text)
        assertEquals(NaviampSettingsSyncStatus.Failed, phone.status)
        phone.syncNow()
        assertTrue(folder.settings.keepScreenAwake)
    }

    @Test
    fun withAutomaticSyncOffNothingHappensUntilAsked() = devicesTest {
        syncedDevices()
        phone.changeAutoSync(false)
        phone.close()
        desktop.change { it.copy(keepScreenAwake = true) }

        phone.open()

        assertFalse(phone.settings.keepScreenAwake)
    }

    @Test
    fun clearingADevicesDataDoesNotRemoveItFromTheFolder() = devicesTest {
        syncedDevices()
        val before = folder.text

        phone.clearDatabase()
        phone.syncNow()

        assertEquals(before, folder.text)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun devicesTest(body: suspend Devices.() -> Unit) = runTest {
    val devices = Devices(this)
    try {
        devices.body()
    } finally {
        devices.phone.close()
        devices.desktop.close()
    }
}

private class SharedFolder {
    var text: String? = null
    var available = true
    var writable = true
    var duringNextWrite: () -> Unit = {}
    val settings get() = SettingsSyncJson.decode(requireNotNull(text)).preferences.interfaceSettings
}

private class Devices(scope: TestScope) {
    val folder = SharedFolder()
    private var now = 1_800_000_000_000L
    val phone = Device("phone", folder, scope) { ++now }
    val desktop = Device("desktop", folder, scope) { ++now }

    /** Both devices open, syncing automatically, and holding the same settings. */
    suspend fun syncedDevices() {
        desktop.open()
        desktop.changeAutoSync(true)
        phone.open()
        phone.changeAutoSync(true)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private class Device(
    private val id: String,
    private val folder: SharedFolder,
    private val scope: TestScope,
    private val clock: () -> Long,
) {
    var clockOffset = 0L
    var settings = InterfaceSettings()
        private set
    private var runtime = SettingsSyncRuntimeState()
    private var configuration = NaviampCoreSettingsSyncConfiguration(directoryPath = FolderPath)
    private var core: NaviampCore? = null

    val shownSettings get() = requireNotNull(core).state.value.shell.general.interfaceSettings
    val status get() = requireNotNull(core).state.value.settingsSync.status

    fun open() {
        val services = fakeCoreServices()
        val initial = NaviampCoreInitialState()
        core = NaviampCore.create(
            scope = CoroutineScope(scope.coroutineContext),
            services = services.copy(
                settings = services.settings.copy(
                    interfaceSettings = NaviampCoreInterfaceSettingsStore { settings = it },
                    sync = sync(),
                ),
            ),
            initialState = initial.copy(
                product = initial.product.copy(
                    shell = initial.product.shell.copy(
                        general = initial.product.shell.general.copy(interfaceSettings = settings),
                    ),
                ),
            ),
        ).also { it.startRuntimeServices() }
        scope.runCurrent()
    }

    fun close() {
        core?.close()
        core = null
    }

    suspend fun change(transform: (InterfaceSettings) -> InterfaceSettings) =
        run(NaviampCoreCommand.Settings.ChangeInterface(transform(shownSettings)))
    fun changeStored(transform: (InterfaceSettings) -> InterfaceSettings) {
        settings = transform(settings)
    }
    suspend fun changeAutoSync(enabled: Boolean) = run(NaviampCoreCommand.SettingsSync.ChangeAutoExport(enabled))
    suspend fun syncNow() = run(NaviampCoreCommand.SettingsSync.SyncNow)
    suspend fun importFile() = run(NaviampCoreCommand.SettingsSync.ImportFile)
    suspend fun exportToFolder() = run(NaviampCoreCommand.SettingsSync.ExportFolder)
    suspend fun clearDatabase() = run(NaviampCoreCommand.Settings.ResetDatabase)

    private fun run(command: NaviampCoreCommand) {
        requireNotNull(core).dispatch(command)
        scope.runCurrent()
    }

    private fun sync() = NaviampCoreSettingsSyncServices(
        pickerTitle = { it.name },
        controller = NaviampSettingsSyncController(
            deviceId = id,
            state = { runtime },
            saveState = { runtime = it },
            nowEpochMillis = { clock() + clockOffset },
            snapshot = { SettingsSyncLocalSnapshot(interfaceSettings = settings) },
            applyDocument = { settings = it.preferences.interfaceSettings },
        ),
        port = object : NaviampCoreSettingsSyncPort {
            override val available = true
            override fun configuration() = configuration
            override fun saveConfiguration(configuration: NaviampCoreSettingsSyncConfiguration) {
                this@Device.configuration = configuration
            }
            override suspend fun readDocument(directoryPath: String): SettingsSyncDocument? {
                check(folder.available) { "The folder is offline." }
                return folder.text?.let(SettingsSyncJson::decode)
            }
            override suspend fun readDocumentFile(filePath: String) = readDocument(FolderPath)
            override suspend fun writeDocument(directoryPath: String, document: SettingsSyncDocument): String {
                check(folder.available && folder.writable) { "The folder cannot be written." }
                folder.text = SettingsSyncJson.encode(document)
                folder.duringNextWrite.also { folder.duringNextWrite = {} }()
                return "naviamp-settings.json"
            }
            override suspend fun chooseDirectory(currentPath: String?, title: String) = FolderPath
            override suspend fun chooseDocument(currentPath: String?, title: String) = "$FolderPath/naviamp-settings.json"
            override fun defaultDirectory() = FolderPath
        },
    )

    private companion object {
        const val FolderPath = "/sync"
    }
}
