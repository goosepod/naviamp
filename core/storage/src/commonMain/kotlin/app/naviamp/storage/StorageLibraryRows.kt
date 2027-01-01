package app.naviamp.storage

import app.cash.sqldelight.db.SqlDriver

/**
 * Deletes the saved artists, albums and tracks of [sourceIds], or those of every server if it is null, with the
 * tracks' credits. Call it inside a transaction that has the write lock.
 *
 * Foreign keys make SQLite delete such rows one at a time, each from its table and from every index. The IDs of a
 * server are in no order, so that reads and writes pages all over the file: 40 seconds for 100,000 tracks. Instead the
 * tables are dropped and created again, with the rows of the other servers copied. That takes under a second when
 * there are none. Copying a row takes about half as long as deleting one, so with more than twice as many tracks to
 * copy as to delete, the rows are deleted.
 */
internal fun SqlDriver.deleteLibraryRows(queries: NaviampStorageQueries, sourceIds: Collection<String>?) {
    if (sourceIds != null && sourceIds.isEmpty()) return
    fun tracksOf(ids: Collection<String>) = ids.sumOf { queries.libraryTrackCountForSource(it).executeAsOne() }
    val keptIds = if (sourceIds == null) emptyList() else queryRows("SELECT id FROM media_source") { it.getString(0)!! } - sourceIds.toSet()
    if (sourceIds != null && tracksOf(sourceIds) * 2 < tracksOf(keptIds)) {
        sourceIds.forEach { sourceId ->
            queries.clearLibraryForSource(sourceId)
            queries.clearLibraryAlbumsForSource(sourceId)
            queries.clearLibraryArtistsForSource(sourceId)
        }
        return
    }
    createAgain("library_artist", keptIds)
    createAgain("library_album", keptIds)
    // The credits go first and come back last: dropping a table that others refer to deletes its rows one at a time.
    createAgain("library_track_artist_credit", keptIds, onlyRowsWith = "library_track USING(source_id, remote_track_id)") {
        createAgain("library_track", keptIds)
    }
}

/**
 * Drops [table] and creates it again with the rows of [keptIds]. An earlier version may have left rows whose server
 * or, with [onlyRowsWith], whose track is gone; the new table would refuse those.
 */
private fun SqlDriver.createAgain(table: String, keptIds: List<String>, onlyRowsWith: String? = null, whileGone: () -> Unit = {}) {
    // As the database has it, so that nothing changes for an upgraded one either.
    val definitions = queryRows("SELECT sql FROM sqlite_master WHERE tbl_name = '$table' AND sql IS NOT NULL ORDER BY type = 'table' DESC") {
        it.getString(0)!!
    }
    if (keptIds.isNotEmpty()) {
        execute(null, "CREATE TEMP TABLE kept_$table AS SELECT * FROM $table WHERE source_id IN (${keptIds.joinToString { "?" }})", keptIds.size) {
            keptIds.forEachIndexed { index, id -> bindString(index, id) }
        }
    }
    execute(null, "DROP TABLE $table", 0)
    whileGone()
    execute(null, definitions.first(), 0)
    if (keptIds.isNotEmpty()) {
        val join = onlyRowsWith?.let { " JOIN $it" }.orEmpty()
        execute(null, "INSERT INTO $table SELECT kept_$table.* FROM kept_$table$join", 0)
        execute(null, "DROP TABLE kept_$table", 0)
    }
    // The indexes are faster to build from all rows than row by row.
    definitions.drop(1).forEach { execute(null, it, 0) }
}
