package app.naviamp.android

import android.content.Context
import android.net.Uri
import app.naviamp.domain.settings.SettingsSyncDocument
import app.naviamp.domain.settings.SettingsSyncJson
import app.naviamp.presentation.NaviampCoreSettingsSyncConfiguration
import app.naviamp.presentation.NaviampCoreSettingsSyncPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun interface AndroidCoreUriPicker {
    suspend fun choose(currentUri: String?, title: String): String?
}

/** ContentResolver and Activity-result effects for Core-owned settings-sync transactions. */
class AndroidCoreSettingsSyncPort(
    context: Context,
    private val settingsStore: AndroidSettingsStore,
    private val directoryPicker: AndroidCoreUriPicker,
    private val documentPicker: AndroidCoreUriPicker,
) : NaviampCoreSettingsSyncPort {
    private val appContext = context.applicationContext

    override fun configuration(): NaviampCoreSettingsSyncConfiguration =
        settingsStore.loadSettingsSync()

    override fun saveConfiguration(configuration: NaviampCoreSettingsSyncConfiguration) {
        settingsStore.saveSettingsSync(configuration)
    }

    override suspend fun readDocument(directoryPath: String): SettingsSyncDocument? = withContext(Dispatchers.IO) {
        AndroidSettingsSyncFile.read(appContext, Uri.parse(directoryPath))
    }

    override suspend fun readDocumentFile(filePath: String): SettingsSyncDocument? = withContext(Dispatchers.IO) {
        appContext.contentResolver.openInputStream(Uri.parse(filePath))
            ?.bufferedReader()
            ?.use { SettingsSyncJson.decode(it.readText()) }
    }

    override suspend fun writeDocument(
        directoryPath: String,
        document: SettingsSyncDocument,
    ): String = withContext(Dispatchers.IO) {
        AndroidSettingsSyncFile.write(appContext, Uri.parse(directoryPath), document)
        app.naviamp.domain.settings.SettingsSyncFileName
    }

    override suspend fun chooseDirectory(currentPath: String?, title: String): String? =
        directoryPicker.choose(currentPath, title)

    override suspend fun chooseDocument(currentPath: String?, title: String): String? =
        documentPicker.choose(currentPath, title)

    override fun defaultDirectory(): String = configuration().directoryPath.orEmpty()

    override val available: Boolean = true
}
