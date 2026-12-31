package app.naviamp.storage

import app.cash.sqldelight.db.SqlDriver

/**
 * Deletes the saved artists, albums and tracks of [sourceId], or those of every server if it is null, with the
 * tracks' credits. Call it inside a transaction that has the write lock.
 *
 * Foreign keys make SQLite delete such rows one at a time, each from its table and from every index. The IDs of a
 * server are in no order, so that reads and writes pages all over the file: 40 seconds for 100,000 tracks. Instead the
 * tables are dropped and created again, with the rows of the other servers copied. That takes under a second when
 * there are none, and longer the more there are, so a server with fewer tracks than the others has its rows deleted.
 */
internal fun SqlDriver.deleteLibraryRows(queries: NaviampStorageQueries, sourceId: String?) {
    if (sourceId != null) {
        val tracks = queries.libraryTrackCountForSource(sourceId).executeAsOne()
        val tracksOfOthers = queryRows("SELECT COUNT(*) FROM library_track") { it.getLong(0)!! }.single() - tracks
        if (tracks < tracksOfOthers) {
            queries.clearLibraryForSource(sourceId)
            queries.clearLibraryAlbumsForSource(sourceId)
            queries.clearLibraryArtistsForSource(sourceId)
            return
        }
    }
    // As the database has them, so that nothing changes for an upgraded one either.
    val definitions = LibraryTables.associateWith { table ->
        queryRows("SELECT sql FROM sqlite_master WHERE tbl_name = '$table' AND sql IS NOT NULL ORDER BY type = 'table' DESC") {
            it.getString(0)!!
        }
    }
    if (sourceId != null) LibraryTables.forEach { table ->
        execute(null, "CREATE TEMP TABLE kept_$table AS SELECT * FROM $table WHERE source_id <> ?", 1) { bindString(0, sourceId) }
    }
    // The credits first: dropping a table that others refer to deletes its rows one at a time.
    LibraryTables.asReversed().forEach { execute(null, "DROP TABLE $it", 0) }
    definitions.forEach { (table, statements) ->
        execute(null, statements.first(), 0)
        if (sourceId != null) {
            execute(null, "INSERT INTO $table SELECT * FROM kept_$table", 0)
            execute(null, "DROP TABLE kept_$table", 0)
        }
        // The indexes are faster to build from all rows than row by row.
        statements.drop(1).forEach { execute(null, it, 0) }
    }
}

/** Each after those it refers to. */
private val LibraryTables = listOf("library_artist", "library_album", "library_track", "library_track_artist_credit")
