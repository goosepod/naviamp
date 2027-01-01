package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver

/**
 * Removes the rows and audio files of deleted servers that earlier desktop versions, which did not enforce foreign
 * keys, left behind. Now that every connection enforces them, no new ones appear, so this runs once per database.
 *
 * It removes only what SQLite reports as pointing to a missing parent, and only if the parent is still missing in
 * the transaction that removes it. A run that stops early leaves nothing half done; the next one finds the rest.
 *
 * Every run, also when nothing is left over, first settles the files an earlier start could not delete.
 */
class StorageLeftoverCleanup(
    private val queries: NaviampStorageQueries,
    private val driver: SqlDriver,
    private val executor: NaviampStorageExecutor,
    private val journal: StorageFileJournal,
    private val nowEpochMillis: () -> Long,
) {
    suspend fun run() {
        journal.settleAll(executor)
        if (executor.read { queries.selectStorageConversion(LeftoversName, NoSource).executeAsOneOrNull()?.state == DoneState }) return
        var previous = emptyMap<Reference, List<Long>>()
        while (true) {
            // Reads every table, so it takes no turn from other writes. Android runs a PRAGMA on its writing connection
            // all the same, so there a write waits until it ends.
            val found = executor.read(::rowsWithoutParent)
            if (found.isEmpty()) break
            // A row that was removed or changed is not found again.
            check(found != previous) { "Rows without a parent stay after removing them: ${found.keys.map { it.table }}" }
            previous = found
            found.forEach { (reference, rowIds) -> rowIds.chunked(RowsPerTransaction).forEach { remove(reference, it) } }
        }
        // Files that could not be deleted yet are recorded in the journal, so they are no reason to look again.
        executor.write {
            retryingInterrupted {
                queries.transaction {
                    // Provider response namespaces have no foreign key for the check above to find.
                    queries.deleteResponsesWithoutSource()
                    queries.upsertStorageConversion(LeftoversName, NoSource, DoneState, null, nowEpochMillis())
                }
            }
        }
    }

    private suspend fun remove(reference: Reference, rowIds: List<Long>) {
        val unusedFiles = executor.write { retryingInterrupted { removeInOneTransaction(reference, rowIds) } }
        journal.settle(unusedFiles, executor)
    }

    /** Returns the files that no row uses any more. */
    private fun removeInOneTransaction(reference: Reference, rowIds: List<Long>): List<String> = queries.transactionWithResult {
        queries.takeWriteLock()
        // A server may have been saved again since the rows were found.
        val leftovers = "rowid IN (${rowIds.joinToString()}) AND ${reference.parentIsMissing}"
        val table = reference.table.quoted()
        if (reference.clearsColumns) {
            // The row belongs to something that still exists; only its reference is out of date.
            driver.execute(null, "UPDATE $table SET ${reference.columns.joinToString { "${it.quoted()} = NULL" }} WHERE $leftovers", 0)
            return@transactionWithResult emptyList()
        }
        val storeKind = AudioFileTables[reference.table]
        val files = if (storeKind == null) emptyList() else {
            driver.queryRows("SELECT DISTINCT file_path FROM $table WHERE $leftovers") { it.getString(0)!! }
        }
        driver.execute(null, "DELETE FROM $table WHERE $leftovers", 0)
        if (storeKind == null) emptyList() else files.filter(::isUnused).onEach { path -> journal.record(path, storeKind) }
    }

    /** Files another row uses stay. One recorded already may be in use by playback and is left to the next start. */
    private fun isUnused(path: String): Boolean =
        queries.audioFileReferenceCount(path).executeAsOne() == 0L &&
            queries.selectPendingFile(path).executeAsOneOrNull() == null

    private fun rowsWithoutParent(): Map<Reference, List<Long>> =
        driver.queryRows("PRAGMA foreign_key_check", MaximumRowsPerCheck) { row ->
            // SQLite has no row id to report for a WITHOUT ROWID table; the schema has none.
            (row.getString(0)!! to row.getLong(3)!!) to checkNotNull(row.getLong(1)) { "${row.getString(0)} has no row ids" }
        }.groupBy({ it.first }, { it.second }).mapKeys { (key) -> reference(table = key.first, id = key.second) }

    private fun reference(table: String, id: Long): Reference {
        val parts = driver.queryRows("PRAGMA foreign_key_list(${table.quoted()})") { row ->
            ReferencePart(row.getLong(0)!!, row.getString(2)!!, row.getString(3)!!, row.getString(4)!!, row.getString(6)!!)
        }.filter { it.id == id }
        val action = parts.first().onDelete
        check(action == "CASCADE" || action == "SET NULL") { "$table: no rule for rows without a parent ($action)" }
        return Reference(table, parts.first().parent, parts.map { it.column }, parts.map { it.parentColumn }, action == "SET NULL")
    }
}

private class ReferencePart(val id: Long, val parent: String, val column: String, val parentColumn: String, val onDelete: String)

/** A foreign key of [table], which SQLite would have followed with ON DELETE CASCADE or, if [clearsColumns], SET NULL. */
private data class Reference(
    val table: String,
    val parent: String,
    val columns: List<String>,
    val parentColumns: List<String>,
    val clearsColumns: Boolean,
) {
    /** What `foreign_key_check` tests. A null column refers to nothing. */
    val parentIsMissing: String
        get() {
            val own = columns.map { "${table.quoted()}.${it.quoted()}" }
            val sameKey = own.zip(parentColumns) { column, parentColumn -> "parent.${parentColumn.quoted()} = $column" }
            return own.joinToString("") { "$it IS NOT NULL AND " } +
                "NOT EXISTS (SELECT 1 FROM ${parent.quoted()} AS parent WHERE ${sameKey.joinToString(" AND ")})"
        }
}

private fun String.quoted() = "\"$this\""

internal fun <T> SqlDriver.queryRows(sql: String, limit: Int = Int.MAX_VALUE, map: (SqlCursor) -> T): List<T> =
    executeQuery(null, sql, { cursor ->
        val rows = mutableListOf<T>()
        while (rows.size < limit && cursor.next().value) rows += map(cursor)
        QueryResult.Value(rows)
    }, 0).value

/** The tables whose rows own a file, with its store. No other table's rows cascade to them. */
private val AudioFileTables = mapOf("cached_audio" to CacheStoreKind, "downloaded_audio" to DownloadStoreKind)

private const val LeftoversName = "leftovers"
private const val RowsPerTransaction = 500

/** Bounds the memory for a large library that was left behind; the next check finds the rest. */
private const val MaximumRowsPerCheck = 100_000
