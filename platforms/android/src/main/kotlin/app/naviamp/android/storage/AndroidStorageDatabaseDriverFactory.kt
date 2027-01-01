package app.naviamp.android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.naviamp.storage.NaviampStorageSchema
import app.naviamp.storage.StorageDatabaseDriverFactory
import app.naviamp.storage.StorageDatabaseLocation
import app.naviamp.storage.prepareNaviampStorageDriver
import app.naviamp.storage.shouldReplaceNaviampStorageDatabase
import java.io.File

/** Android adapter for Context-backed SQLDelight driver creation and database-file effects. */
class AndroidStorageDatabaseDriverFactory(context: Context) : StorageDatabaseDriverFactory {
    private val context = context.applicationContext

    override fun create(location: StorageDatabaseLocation): SqlDriver {
        val expectedDirectory = context.getDatabasePath(location.fileName).parentFile?.canonicalFile
        require(File(location.directoryPath).canonicalFile == expectedDirectory) {
            "Android storage databases must use the app database directory."
        }
        val databaseFile = context.getDatabasePath(location.fileName)
        replaceUnsupportedFutureSchema(databaseFile, location.fileName)
        return AndroidSqliteDriver(
            schema = NaviampStorageSchema,
            context = context,
            name = location.fileName,
            callback = ConnectionSettingsCallback(),
        ).also(::prepareNaviampStorageDriver)
    }

    private fun replaceUnsupportedFutureSchema(databaseFile: File, databaseName: String) {
        if (!databaseFile.exists()) return
        val installedVersion = runCatching {
            SQLiteDatabase.openDatabase(databaseFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                .use { it.version.toLong() }
        }.getOrNull()
        if (shouldReplaceNaviampStorageDatabase(installedVersion)) context.deleteDatabase(databaseName)
    }
}

/** Settings made here reach every connection Android opens for the database; a `PRAGMA` reaches only one. */
private class ConnectionSettingsCallback : AndroidSqliteDriver.Callback(NaviampStorageSchema) {
    override fun onConfigure(db: SupportSQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    /** Runs after an upgrade: older migrations drop tables, which must not delete rows elsewhere. */
    override fun onOpen(db: SupportSQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }
}

internal const val AndroidStorageDatabaseName = "naviamp-storage.db"
