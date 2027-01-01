package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import kotlin.time.Clock

/**
 * Gives the space that deleted content left inside the database file back to the device, once per schema version.
 *
 * Returns true when asking again in this session does not help, and false when [isIdle] said the app is busy; call
 * it again later then. A failure, such as a disk without room for the copy that `VACUUM` writes, is thrown. It
 * changes nothing, so the next start tries again. On a nearly full disk each start then writes until the space runs
 * out; [MaximumContentBytes] also limits that.
 *
 * `VACUUM` holds the only writer until it ends. Reads continue on other connections and see the same rows.
 *
 * Android builds SQLite with `auto_vacuum` on, so a database created there gives pages back with each transaction
 * and has none left to reclaim (read on API 31). This is then only recorded.
 */
suspend fun reclaimStorageSpace(
    driver: SqlDriver,
    executor: NaviampStorageExecutor,
    isIdle: () -> Boolean,
): Boolean {
    if (!isIdle()) return false
    val queries = NaviampStorageDatabase(driver).naviampStorageQueries
    val version = NaviampStorageSchema.version.toString()
    return executor.write {
        val last = queries.selectStorageConversion(ReclaimSpaceName, NoSource).executeAsOneOrNull()
        if (last?.state == DoneState && last.cursor == version) return@write true

        val pages = driver.queryLong("PRAGMA page_count")
        val freePages = driver.queryLong("PRAGMA freelist_count")
        val contentBytes = (pages - freePages) * driver.queryLong("PRAGMA page_size")
        // Not recorded, so that it still happens once the content is smaller.
        if (contentBytes > MaximumContentBytes) return@write true

        val reclaim = freePages >= MinimumFreePages && freePages * 4 >= pages
        if (reclaim) {
            // Work may have started while this waited for the writer.
            if (!isIdle()) return@write false
            // Not in a transaction, where SQLite refuses it.
            driver.execute(null, "VACUUM", 0)
        }
        queries.upsertStorageConversion(ReclaimSpaceName, NoSource, DoneState, version, Clock.System.now().toEpochMilliseconds())
        // The copy went through the write-ahead log, which would otherwise stay as large as the database. A read that
        // is still open makes this wait, at most for the busy timeout, and then leaves the log as it is.
        if (reclaim) driver.queryLong("PRAGMA wal_checkpoint(TRUNCATE)")
        true
    }
}

private fun SqlDriver.queryLong(sql: String): Long =
    executeQuery(null, sql, { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L) }, 0).value

private const val ReclaimSpaceName = "reclaim_space"
internal const val NoSource = ""
internal const val DoneState = "done"

/**
 * 4 MB at SQLite's usual page size of 4 KB. SQLite fills free pages again as content is saved, so fewer are not
 * worth writing the whole database once more. They must also be a quarter of the file.
 */
private const val MinimumFreePages = 1_024L

/**
 * `VACUUM` writes all content again, and until it ends every other write waits, also those of stores that still
 * write on the UI thread. 64 MB keeps that short.
 */
private const val MaximumContentBytes = 64L * 1_024 * 1_024
