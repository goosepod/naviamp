package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.library.FavoriteKind
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** Released schemas that upgrades are tested from. v2.14.3 has the same tables as v2.13.3. */
internal enum class ReleaseSchema(val resource: String, val version: Long) {
    V2_8_0("v2.8.0", 27),
    V2_11_2("v2.11.2", 30),
    V2_12_2("v2.12.2", 31),
    V2_13_3("v2.13.3", 34),
}

internal fun openRaw(file: Path, properties: Properties = Properties()): JdbcSqliteDriver =
    JdbcSqliteDriver("jdbc:sqlite:$file", properties)

internal fun withTempDatabase(block: (Path) -> Unit) {
    val directory = Files.createTempDirectory("naviamp-upgrade")
    try {
        block(directory.resolve("naviamp.db"))
    } finally {
        directory.toFile().deleteRecursively()
    }
}

/** Writes a database as [release] left it: its schema, user data and schema version. */
internal fun createReleaseDatabase(file: Path, release: ReleaseSchema) {
    openRaw(file).use { driver ->
        driver.executeScript(release.resource)
        driver.executeScript("seed")
        // Each later release can also hold what it added.
        ReleaseSchema.entries.drop(1).filter { it <= release }.forEach { driver.executeScript("seed-${it.resource}") }
        driver.execute(null, "PRAGMA user_version = ${release.version}", 0)
    }
}

/** Leaves a current schema as version 34 had it, for tests that build an older one from it. */
internal fun SqlDriver.undoMigration34() {
    undoMigration35()
    listOf(
        "DROP TABLE storage_conversion",
        "ALTER TABLE pending_file RENAME TO pending_audio_file",
        "DROP INDEX library_track_source_album",
        "DROP INDEX library_track_source_artist_id",
        "DROP INDEX library_track_source_album_title",
        "DROP INDEX cached_audio_access",
        "DROP INDEX cached_audio_path",
        "DROP INDEX downloaded_audio_path",
        "DROP INDEX cached_response_type",
        "DROP INDEX pending_provider_action_entity",
        "DROP INDEX cached_image_access",
        "CREATE INDEX download_retention_track ON download_retention(source_id, remote_track_id)",
        "CREATE INDEX cached_sidecar_status_track ON cached_sidecar_status(source_id, remote_track_id, quality_key)",
    ).forEach { execute(null, it, 0) }
}

private fun SqlDriver.undoMigration35() {
    undoMigration36()
    val indexes = listOf("library_album_list_title", "library_album_list_added", "library_artist_list")
    val tables = listOf("favorite_item", "library_catalog_state")
    val columns = listOf("library_album" to AlbumListColumns, "library_artist" to ArtistListColumns)
        .flatMap { (table, added) -> added.keys.map { "ALTER TABLE $table DROP COLUMN $it" } }
    val views = listOf("library_track_with_heart", "downloaded_audio_with_heart")
    (views.map { "DROP VIEW $it" } + indexes.map { "DROP INDEX $it" } + tables.map { "DROP TABLE $it" } + columns).forEach { execute(null, it, 0) }
}

private fun SqlDriver.undoMigration36() {
    execute(null, "DROP TABLE favorite_sync_state", 0)
    RefusalColumns.keys.forEach { execute(null, "ALTER TABLE pending_provider_action DROP COLUMN $it", 0) }
}

internal fun SqlDriver.userVersion(): Long = queryLong("PRAGMA user_version")

internal fun SqlDriver.queryLong(sql: String): Long =
    queryRows(sql, columns = 1).firstOrNull()?.single()?.toLong() ?: 0L

/** Every table and index with its definition, so anything a stopped upgrade left behind shows. */
internal fun readSchema(driver: SqlDriver): List<List<String?>> =
    driver.queryRows("SELECT name, sql FROM sqlite_master ORDER BY name", columns = 2)

/** Full contents of the tables an upgrade must keep, so a changed value fails as surely as a lost row. */
internal data class KeptData(val rows: Map<String, List<List<String?>>>)

internal fun readKeptData(driver: SqlDriver): KeptData =
    KeptData(KeptTables.associate { table -> table.name to table.read(driver) })

/** Kept by the upgrade, and changed when the hearts and lists in them are converted afterwards. */
internal val ConvertedTables = setOf(
    "library_artist", "library_album", "favorite_item", "library_catalog_state", "album_catalog_snapshot",
)

/** Kept tables and added columns that [driver] does not have. An upgraded database must have none. */
internal fun missingKeptStorage(driver: SqlDriver): List<String> = KeptTables.flatMap { it.missing(driver) }

private class KeptTable(
    val name: String,
    private val primaryKey: String,
    private val columns: String,
    /** What the upgrade must produce, for a release that predates the table and whose migration creates it. */
    private val beforeCreated: ((SqlDriver) -> List<List<String?>>)? = null,
    /** Columns a migration adds, each with the SQL value it gives the rows that were already there. */
    private val addedColumns: Map<String, String> = emptyMap(),
    /** Columns that a migration empties. */
    private val clearedColumns: Set<String> = emptySet(),
    /** Which rows stay, when the migration that adds the columns also deletes some. */
    private val keptRows: String = "1",
) {
    fun missing(driver: SqlDriver): List<String> =
        if (!driver.hasTable(name)) listOf(name)
        else addedColumns.keys.filterNot { driver.hasColumn(name, it) }.map { "$name.$it" }

    fun read(driver: SqlDriver): List<List<String?>> {
        // Asked of the database, not the version number, so the same reader works before and after an upgrade.
        if (beforeCreated != null && !driver.hasTable(name)) return beforeCreated.invoke(driver)
        val selected = "$primaryKey, $columns".trimEnd(',', ' ').split(", ")
        val isUpgraded = addedColumns.keys.all { driver.hasColumn(name, it) }
        val expressions = selected.map { column ->
            if (!isUpgraded && column in clearedColumns) "NULL"
            else addedColumns[column]?.takeUnless { driver.hasColumn(name, column) } ?: column
        }
        return driver.queryRows(
            "SELECT ${expressions.joinToString()} FROM $name WHERE ${if (isUpgraded) "1" else keptRows} ORDER BY $primaryKey",
            columns = selected.size,
        )
    }
}

/** What 35.sqm adds to the albums and artists, with the value it gives the rows that were already there. */
private val AlbumListColumns = mapOf(
    "in_catalog" to "0",
    "sort_letter" to "''",
    "sort_title" to "''",
    "sort_artist" to "''",
    "added_at_iso8601" to "NULL",
    "added_sort" to "${Long.MAX_VALUE}",
    "release_types_json" to "NULL",
    "explicit_status" to "NULL",
    "artist_credits_json" to "NULL",
    "play_count" to "NULL",
    "last_played_at_iso8601" to "NULL",
)
private val ArtistListColumns = mapOf("in_catalog" to "0", "sort_letter" to "''", "sort_name" to "''")

/** What 36.sqm adds to the unsent changes: none was refused yet. */
private val RefusalColumns = mapOf(
    "refusal_count" to "0",
    "first_refused_at_epoch_millis" to "NULL",
    "next_try_at_epoch_millis" to "NULL",
)

private val KeptTables = listOf(
    KeptTable(
        "media_source", "id",
        "provider_id, cache_namespace, display_name, base_url, username, token, salt, password, native_token, " +
            "authentication_mode, insecure_skip_tls_verification, custom_certificate_path, " +
            "client_certificate_keystore_path, client_certificate_keystore_password, secondary_urls_json, " +
            "custom_headers_json, selected_music_folder_ids_json, created_at_epoch_millis, aurral_companion",
        addedColumns = mapOf("aurral_companion" to "NULL"), // 30.sqm
    ),
    KeptTable(
        "playback_session_state", "source_id",
        "current_index, play_next_count, position_seconds, internet_radio_payload, now_playing_open, " +
            "updated_at_epoch_millis, queue_groups_payload",
    ),
    KeptTable("playback_session_queue", "source_id, queue_index", "remote_track_id, payload"),
    KeptTable(
        "library_artist", "source_id, remote_artist_id",
        "name, search_name, updated_at_epoch_millis, " + ArtistListColumns.keys.joinToString(),
        addedColumns = ArtistListColumns,
    ),
    KeptTable(
        "library_album", "source_id, remote_album_id",
        "remote_artist_id, title, artist_name, search_title, search_artist_name, cover_art_id, release_year, " +
            "updated_at_epoch_millis, original_release_year, " + AlbumListColumns.keys.joinToString(),
        addedColumns = AlbumListColumns,
    ),
    KeptTable(
        "library_track", "source_id, remote_track_id",
        "remote_album_id, remote_artist_id, title, artist_name, album_title, search_title, search_artist_name, " +
            "favorited_at_iso8601, user_rating, updated_at_epoch_millis",
    ),
    KeptTable("library_track_artist_credit", "source_id, remote_track_id, remote_artist_id", "artist_name"),
    KeptTable(
        "downloaded_audio", "source_id, remote_track_id, quality_key",
        "file_path, size_bytes, content_type, title, artist_id, artist_name, album_id, album_title, " +
            "favorited_at_iso8601, downloaded_at_epoch_millis",
    ),
    KeptTable(
        "download_job", "source_id, job_id", "request_json",
        beforeCreated = { emptyList() },
    ),
    KeptTable(
        "download_retention", "source_id, remote_track_id, retention_kind, retention_id", "",
        // Migration 27 keeps every file downloaded before retention existed.
        beforeCreated = { driver ->
            driver.queryRows(
                "SELECT DISTINCT source_id, remote_track_id, 'Manual', 'legacy' FROM downloaded_audio " +
                    "ORDER BY source_id, remote_track_id",
                columns = 4,
            )
        },
    ),
    KeptTable(
        "keep_downloaded_collection", "source_id, collection_kind, collection_id",
        "name, remove_unneeded_files, updated_at_epoch_millis, artist_album_scope",
        addedColumns = mapOf("artist_album_scope" to "'FullCatalog'"), // 27.sqm
    ),
    KeptTable("keep_downloaded_collection_track", "source_id, collection_kind, collection_id, remote_track_id", ""),
    KeptTable("keep_downloaded_managed_track", "source_id, remote_track_id", ""),
    KeptTable(
        "pending_provider_action", "id",
        "source_id, action_type, entity_id, bool_value, long_value, created_at_epoch_millis, " +
            "last_attempt_at_epoch_millis, attempt_count, last_error, " + RefusalColumns.keys.joinToString(),
        addedColumns = RefusalColumns,
        clearedColumns = setOf("last_error"),
        keptRows = "action_type != 'report_now_playing'",
    ),
    KeptTable(
        "playback_history", "source_id, remote_track_id, played_at_epoch_millis",
        "title, artist_name, album_title, duration_seconds",
    ),
    KeptTable("track_lyrics_offset", "source_id, remote_track_id", "offset_millis, updated_at_epoch_millis"),
    KeptTable(
        "playback_profile", "source_id, target_type, target_id",
        "transition_mode, crossfade_duration_seconds, replay_gain_mode, updated_at_epoch_millis",
    ),
    KeptTable(
        "radio_dj_preset", "id",
        "name, familiarity, artist_spread, same_decade_only, artist_run_mode, same_artist_run_length, " +
            "other_artist_run_length, sort_order, created_at_epoch_millis, updated_at_epoch_millis",
    ),
    KeptTable(
        "discovery_acquisition", "source_id, account_key, request_key", "payload, created_at_epoch_millis",
        beforeCreated = { emptyList() }, // 29.sqm creates it empty.
    ),
    // Migration 32 creates both offline playlist tables empty.
    KeptTable(
        "offline_playlist", "source_id, playlist_id",
        "name, cover_art_id, duration_seconds, is_smart, comment, owner, retention, saved_at_epoch_millis",
        beforeCreated = { emptyList() },
    ),
    KeptTable(
        "offline_playlist_entry", "source_id, playlist_id, position", "remote_track_id, payload",
        beforeCreated = { emptyList() },
    ),
    KeptTable(
        "favorite_artist_activity", "source_id, remote_artist_id",
        "artist_name, favorited_at_iso8601, favorite_active, last_radio_played_at_iso8601, updated_at_epoch_millis",
    ),
    // Migration 35 creates both tables empty.
    KeptTable(
        "favorite_item", "source_id, kind, remote_id",
        "favorited_at_iso8601, catalog_key, last_verified_at_epoch_millis",
        beforeCreated = { emptyList() },
    ),
    KeptTable(
        "library_catalog_state", "source_id, kind",
        "catalog_key, refreshed_at_epoch_millis, scan_signature, item_count",
        beforeCreated = { emptyList() },
    ),
    // Migration 36 creates it empty.
    KeptTable(
        "favorite_sync_state", "source_id, catalog_key", "last_check_at_epoch_millis, last_complete_at_epoch_millis",
        beforeCreated = { emptyList() },
    ),
    KeptTable("album_catalog_snapshot", "source_id, catalog_key", "albums_json, refreshed_at_epoch_millis"),
    KeptTable(
        "cached_response", "cache_key",
        "provider_id, resource_type, resource_id, payload, created_at_epoch_millis, last_accessed_epoch_millis",
    ),
    KeptTable(
        "cached_lyrics", "source_id, remote_track_id",
        "lyric_source, synced, lines_json, display_artist, display_title, language, offset_millis, size_bytes, " +
            "created_at_epoch_millis, last_accessed_epoch_millis",
    ),
    KeptTable(
        "cached_online_lyrics", "source_id, remote_track_id, online_provider_id",
        "lyric_source, synced, lines_json, display_artist, display_title, language, offset_millis, size_bytes, " +
            "created_at_epoch_millis, last_accessed_epoch_millis",
    ),
    KeptTable(
        "cached_audio_waveform", "source_id, remote_track_id, quality_key",
        "audio_file_path, bucket_count, amplitudes_json, size_bytes, created_at_epoch_millis, " +
            "last_accessed_epoch_millis",
    ),
    // As hex, because reading an image as text would not compare its bytes.
    KeptTable("cached_image", "url", "hex(bytes), size_bytes, created_at_epoch_millis, last_accessed_epoch_millis"),
)

private fun SqlDriver.executeScript(name: String) {
    val script = checkNotNull(ReleaseSchema::class.java.getResource("/upgrade/$name.sql")) { name }.readText()
    script.lineSequence().filterNot { it.startsWith("--") }.joinToString("\n")
        .split(';').map(String::trim).filter(String::isNotEmpty)
        .forEach { statement -> execute(null, statement, 0) }
}

private fun SqlDriver.hasTable(name: String): Boolean =
    queryRows("SELECT name FROM sqlite_master WHERE type = 'table' AND name = '$name'", columns = 1).isNotEmpty()

private fun SqlDriver.hasColumn(table: String, column: String): Boolean =
    queryRows("SELECT name FROM pragma_table_info('$table') WHERE name = '$column'", columns = 1).isNotEmpty()

/** Not saved through the store, so there is nothing to convert and the ID is plain. */
internal fun SqlDriver.addServer(id: String) = execute(
    null,
    "INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, salt, created_at_epoch_millis) " +
        "VALUES ('$id', 'navidrome', '$id', '$id', 'https://$id.example.test', 'listener', 'token', 'salt', 1)",
    0,
)

/** The saved hearts by ID, with their dates. */
internal fun SqlDriver.savedHearts(sourceId: String, kind: FavoriteKind): Map<String, String> =
    queryRows("SELECT remote_id, favorited_at_iso8601 FROM favorite_item WHERE source_id = '$sourceId' AND kind = '${kind.stored}'", columns = 2)
        .associate { it[0]!! to it[1]!! }

internal fun SqlDriver.queryRows(sql: String, columns: Int): List<List<String?>> =
    executeQuery(null, sql, { cursor ->
        val rows = mutableListOf<List<String?>>()
        while (cursor.next().value) rows += List(columns, cursor::getString)
        QueryResult.Value(rows)
    }, 0).value

/** The album list as earlier versions saved it. */
internal fun SqlDriver.saveAlbumCatalog(sourceId: String, catalogKey: String, albumsJson: String, refreshedAt: Long) {
    execute(null, "INSERT OR REPLACE INTO album_catalog_snapshot VALUES (?, ?, ?, ?)", 4) {
        bindString(0, sourceId)
        bindString(1, catalogKey)
        bindString(2, albumsJson)
        bindLong(3, refreshedAt)
    }.value
}
