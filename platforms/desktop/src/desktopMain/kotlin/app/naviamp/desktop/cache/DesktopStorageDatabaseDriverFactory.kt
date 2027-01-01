package app.naviamp.desktop

import app.cash.sqldelight.db.SqlDriver
import app.naviamp.storage.StorageDatabaseDriverFactory
import app.naviamp.storage.StorageDatabaseLocation
import app.naviamp.storage.upgradeNaviampStorage
import java.nio.file.Files
import java.nio.file.Path
import java.sql.SQLException
import java.util.Properties

/** JVM host adapter for Desktop's SQLite driver and connection-level configuration. */
object DesktopStorageDatabaseDriverFactory : StorageDatabaseDriverFactory {
    override fun create(location: StorageDatabaseLocation): SqlDriver {
        val directory = Path.of(location.directoryPath).toAbsolutePath()
        Files.createDirectories(directory)
        Class.forName("org.sqlite.JDBC")
        val url = "jdbc:sqlite:${directory.resolve(location.fileName)}"
        openForUpgrade(url).use(::upgradeNaviampStorage)
        return DesktopStorageSqlDriver(url, connectionProperties("foreign_keys" to "true", "journal_mode" to "WAL"))
            .also(::openFirstConnection)
    }
}

/**
 * Foreign keys stay off here because older migrations drop tables. Taking the write lock up front makes a second
 * start wait for the first one's upgrade instead of failing when the schema changes under it.
 */
internal fun openForUpgrade(url: String) =
    DesktopStorageSqlDriver(url, connectionProperties("transaction_mode" to "IMMEDIATE"))

private fun connectionProperties(vararg settings: Pair<String, String>) = Properties().apply {
    setProperty("busy_timeout", SqliteBusyTimeoutMillis.toString())
    settings.forEach { (name, value) -> setProperty(name, value) }
}

/**
 * The first connection switches a new database to write-ahead logging. SQLite fails that at once, whatever the
 * busy timeout, while another start uses the database, so this waits instead.
 */
private fun openFirstConnection(driver: DesktopStorageSqlDriver) {
    val deadline = System.nanoTime() + SqliteBusyTimeoutMillis * 1_000_000L
    while (true) {
        try {
            return driver.closeConnection(driver.getConnection())
        } catch (failure: SQLException) {
            if (failure.errorCode != SqliteBusyErrorCode || System.nanoTime() > deadline) throw failure
        }
        Thread.sleep(20)
    }
}

private const val SqliteBusyTimeoutMillis = 10_000

/** SQLITE_BUSY; the JDBC driver's own constants are not on the compile classpath. */
private const val SqliteBusyErrorCode = 5
