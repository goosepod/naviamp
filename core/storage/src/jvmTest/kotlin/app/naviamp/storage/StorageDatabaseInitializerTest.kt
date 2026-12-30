package app.naviamp.storage

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StorageDatabaseInitializerTest {
    @Test
    fun v280ReleaseDatabasePreservesDownloadsAndOverlappingMemberships() = withTempDatabase { file ->
        createReleaseDatabase(file, ReleaseSchema.V2_8_0)
        openRaw(file).use { driver ->
            // One track in two qualities and in two kept collections.
            driver.execute(null, """INSERT INTO downloaded_audio(source_id, remote_track_id, quality_key, file_path,
                size_bytes, title, artist_name, album_id, downloaded_at_epoch_millis)
                VALUES ('a', 't1', 'transcoded:mp3:192', '/fixture/t1.mp3', 80, 'One', 'Artist', 'al1', 32)""", 0)
            driver.execute(null, """INSERT INTO keep_downloaded_collection(source_id, collection_kind, collection_id,
                name, updated_at_epoch_millis) VALUES ('a', 'Favorites', 'favorite-tracks', 'Favorite tracks', 41)""", 0)
            driver.execute(null, """INSERT INTO keep_downloaded_collection_track(source_id, collection_kind,
                collection_id, remote_track_id) VALUES ('a', 'Favorites', 'favorite-tracks', 't1')""", 0)

            val database = initializeNaviampStorageDatabase(driver)
            val queries = database.naviampStorageQueries
            val downloads = queries.selectDownloadedAudio("a").executeAsList()
            assertEquals(setOf("/fixture/t1.flac", "/fixture/t1.mp3", "/fixture/t2.flac"),
                downloads.map { it.file_path }.toSet())
            assertEquals(300L, downloads.sumOf { it.size_bytes })
            assertTrue(downloads.all { it.disc_number == null && it.track_number == null && it.disc_title == null && it.disc_cover_art_id == null })
            assertEquals(setOf("al1"), downloads.mapNotNull { it.album_id }.toSet())
            val store = StorageKeepDownloadedStore(queries, nowEpochMillis = { 7L })
            assertEquals(emptyList(), store.savedDownloadJobs("a"))
            assertEquals(setOf("t1", "t2"), store.manuallyRetainedTrackIds("a"))
            assertEquals(setOf("t2"), store.managedKeepDownloadedTrackIds("a"))
            assertEquals(setOf("t1", "t2"), store.keepDownloadedTrackIds(
                "a", app.naviamp.domain.cache.KeepDownloadedCollectionKind.Playlist, "p1"))
            assertEquals(setOf("t1"), store.keepDownloadedTrackIds(
                "a", app.naviamp.domain.cache.KeepDownloadedCollectionKind.Favorites, "favorite-tracks"))

            initializeNaviampStorageDatabase(driver)
            assertEquals(setOf("t1", "t2"), store.manuallyRetainedTrackIds("a"))
            assertEquals(3, queries.selectDownloadedAudio("a").executeAsList().size)
        }
    }

    @Test
    fun existingDownloadsUpgradeWithoutMovingFilesOrLosingMultipleQualities() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // Recreate main's immediate pre-migration schema from the canonical schema.
            driver.createSchemaWithoutAcquisitions()
            driver.removeDiscMetadataColumns()
            driver.execute(null, "DROP TABLE download_retention", 0)
            driver.execute(null, "ALTER TABLE keep_downloaded_collection DROP COLUMN artist_album_scope", 0)
            driver.execute(null, """
                INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url,
                    username, token, salt, created_at_epoch_millis, authentication_mode)
                VALUES ('source', 'navidrome', 'cache', 'Server', 'https://example.test',
                    'user', '', '', 1, 'token')
            """.trimIndent(), 0)
            listOf("original" to "/music/original.flac", "transcoded:mp3:192" to "/music/copy.mp3")
                .forEach { (quality, path) ->
                    driver.execute(null, """
                        INSERT INTO downloaded_audio(source_id, remote_track_id, quality_key,
                            file_path, size_bytes, title, artist_name, downloaded_at_epoch_millis)
                        VALUES ('source', 'track', '$quality', '$path', 123, 'Song', 'Artist', 2)
                    """.trimIndent(), 0)
                }
            driver.execute(null, "PRAGMA user_version = 27", 0)

            val database = initializeNaviampStorageDatabase(driver)
            val downloads = database.naviampStorageQueries.selectDownloadedAudio("source").executeAsList()
            assertEquals(setOf("/music/original.flac", "/music/copy.mp3"), downloads.map { it.file_path }.toSet())
            assertEquals(246L, downloads.sumOf { it.size_bytes })
            val retained = driver.executeQuery(null,
                "SELECT source_id, remote_track_id, retention_kind, retention_id FROM download_retention",
                mapper = { cursor ->
                    val rows = mutableListOf<List<String>>()
                    while (cursor.next().value) {
                        rows += (0..3).map { index -> requireNotNull(cursor.getString(index)) }
                    }
                    QueryResult.Value(rows)
                },
                parameters = 0,
            ).value
            assertEquals(listOf(listOf("source", "track", "Manual", "legacy")), retained)
            assertEquals(NaviampStorageSchema.version, driver.userVersion())
        } finally {
            driver.close()
        }
    }

    @Test
    fun versionTwentySixAddsAuthenticationModeAndPreservesSavedCredentials() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.createSchemaWithoutAcquisitions()
            driver.removeDiscMetadataColumns()
            driver.execute(null, "ALTER TABLE media_source DROP COLUMN authentication_mode", 0)
            driver.execute(null, "ALTER TABLE keep_downloaded_collection DROP COLUMN artist_album_scope", 0)
            driver.execute(null, """
                INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url,
                    username, token, salt, password, created_at_epoch_millis)
                VALUES ('source', 'navidrome', 'cache', 'Server', 'https://example.test',
                    'user', '', '', 'saved-password', 1)
            """.trimIndent(), 0)
            driver.execute(null, "PRAGMA user_version = 26", 0)
            val database = initializeNaviampStorageDatabase(driver)
            val source = database.naviampStorageQueries.selectMediaSourceById("source").executeAsOne()
            assertEquals("token", source.authentication_mode)
            assertEquals("saved-password", source.password)
            assertEquals("", source.token)
        } finally {
            driver.close()
        }
    }

    @Test
    fun acceptedMainSchemaAddsAcquisitionsWithoutChangingExistingLibrary() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.createSchemaWithoutAcquisitions()
            driver.execute(null, "PRAGMA user_version = 29", 0)
            driver.execute(null, """
                INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url,
                    username, token, salt, created_at_epoch_millis, authentication_mode)
                VALUES ('source', 'aurral', 'cache', 'Server', 'https://example.test',
                    'user', 'token', 'salt', 1, 'token')
            """.trimIndent(), 0)
            driver.execute(null, """
                INSERT INTO library_album(source_id, remote_album_id, title, artist_name,
                    search_title, search_artist_name, updated_at_epoch_millis, original_release_year)
                VALUES ('source', 'album', 'Album', 'Artist', 'album', 'artist', 1, 1977)
            """.trimIndent(), 0)

            repeat(2) {
                val database = initializeNaviampStorageDatabase(driver)
                assertEquals(NaviampStorageSchema.version, driver.userVersion())
                assertEquals("token", database.naviampStorageQueries.selectMediaSourceById("source")
                    .executeAsOne().token)
                assertEquals(1L, driver.queryLong("SELECT COUNT(*) FROM library_album WHERE remote_album_id = 'album' AND original_release_year = 1977"))
                assertEquals(0L, driver.queryLong("SELECT COUNT(*) FROM discovery_acquisition"))
            }
        } finally {
            driver.close()
        }
    }

    @Test
    fun mainBaselineAddsThePendingAudioJournalWithoutChangingDownloads() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.createReleasedSchema()
            driver.execute(null, "PRAGMA user_version = 31", 0)
            driver.execute(null, """
                INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url,
                    username, token, salt, created_at_epoch_millis, authentication_mode)
                VALUES ('source', 'navidrome', 'cache', 'Server', 'https://example.test',
                    'user', 'token', 'salt', 1, 'token')
            """.trimIndent(), 0)
            driver.execute(null, """
                INSERT INTO downloaded_audio(source_id, remote_track_id, quality_key, file_path, size_bytes,
                    content_type, title, artist_name, downloaded_at_epoch_millis)
                VALUES ('source', 'track', 'original', '/downloads/old.flac', 10, 'audio/flac', 'Track', 'Artist', 1)
            """.trimIndent(), 0)

            val database = initializeNaviampStorageDatabase(driver)

            assertEquals(NaviampStorageSchema.version, driver.userVersion())
            assertEquals("/downloads/old.flac", database.naviampStorageQueries.selectAllDownloadedAudio().executeAsOne().file_path)
            assertEquals(0L, driver.queryLong("SELECT COUNT(*) FROM pending_file"))
            assertEquals(0L, driver.queryLong("SELECT COUNT(*) FROM offline_playlist"))
        } finally {
            driver.close()
        }
    }

    @Test
    fun mainVersionThirtyTwoAddsEmptyOfflinePlaylistsAndKeepsDownloads() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.createMainSchema()
            driver.execute(null, "PRAGMA user_version = 32", 0)
            driver.execute(null, """
                INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url,
                    username, token, salt, created_at_epoch_millis)
                VALUES ('source', 'navidrome', 'cache', 'Server', 'https://example.test', 'user', '', '', 1)
            """.trimIndent(), 0)
            driver.execute(null, """
                INSERT INTO downloaded_audio(source_id, remote_track_id, quality_key, file_path, size_bytes,
                    title, artist_name, downloaded_at_epoch_millis)
                VALUES ('source', 'one', 'original', '/fixture/one.flac', 100, 'One', 'Artist', 1)
            """.trimIndent(), 0)

            repeat(2) {
                val database = initializeNaviampStorageDatabase(driver)
                assertEquals(NaviampStorageSchema.version, driver.userVersion())
                assertEquals(1, database.naviampStorageQueries.selectDownloadedAudio("source").executeAsList().size)
                assertEquals(0L, driver.queryLong("SELECT COUNT(*) FROM offline_playlist"))
                assertEquals(0L, driver.queryLong("SELECT COUNT(*) FROM offline_playlist_entry"))
            }
        } finally {
            driver.close()
        }
    }

    @Test
    fun mainVersionThirtyThreeAddsOriginalFileFacts() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            NaviampStorageDatabase.Schema.create(driver)
            driver.dropServedOriginalFileColumn()
            driver.execute(null, "PRAGMA user_version = 33", 0)
            driver.execute(null, """
                INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url,
                    username, token, salt, created_at_epoch_millis)
                VALUES ('source', 'navidrome', 'cache', 'Server', 'https://example.test', 'user', '', '', 1)
            """.trimIndent(), 0)
            driver.execute(null, """
                INSERT INTO cached_audio(source_id, remote_track_id, quality_key, file_path, size_bytes,
                    content_type, created_at_epoch_millis, last_accessed_epoch_millis)
                VALUES ('source', 'one', 'mp3-320', '/fixture/one.mp3', 100, 'audio/mpeg', 1, 1)
            """.trimIndent(), 0)

            repeat(2) {
                val database = initializeNaviampStorageDatabase(driver)
                assertEquals(NaviampStorageSchema.version, driver.userVersion())
                val row = database.naviampStorageQueries.selectCachedAudio("source", "one", "mp3-320").executeAsOne()
                // Older cache entries never recorded what the server sent, so they keep the requested quality.
                assertEquals(0L, row.served_original_file)
                // Indexed tracks learn their original size at the next library refresh.
                assertTrue("audio_size_bytes" in driver.tableColumns("library_track"))
            }
        } finally {
            driver.close()
        }
    }

    @Test
    fun createsAndVersionsAFreshDatabase() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val database = initializeNaviampStorageDatabase(driver)

            assertEquals(0L, database.naviampStorageQueries.storageStats().executeAsOne().media_source_count)
            assertEquals(NaviampStorageDatabase.Schema.version, driver.userVersion())
            assertEquals(1L, driver.foreignKeysEnabled())
        } finally {
            driver.close()
        }
    }

    @Test
    fun aCurrentDatabaseOpensNoTransaction() = withTempDatabase { file ->
        openRaw(file).use(::upgradeNaviampStorage)
        openRaw(file).use { driver ->
            upgradeNaviampStorage(object : SqlDriver by driver {
                override fun newTransaction() = error("A current database needs no write lock.")
            })
        }
    }

    @Test
    fun anUpgradeAnotherStartFinishedFirstIsNotRepeated() = withTempDatabase { file ->
        createReleaseDatabase(file, ReleaseSchema.V2_8_0)
        openRaw(file).use { driver ->
            upgradeNaviampStorage(object : SqlDriver by driver {
                override fun newTransaction(): QueryResult<Transacter.Transaction> {
                    openRaw(file).use(::upgradeNaviampStorage)
                    return driver.newTransaction()
                }
            })
            assertEquals(NaviampStorageSchema.version, driver.userVersion())
        }
    }

    @Test
    fun rejectsUnversionedExistingAndNewerSchemas() {
        val unversioned = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            unversioned.execute(null, "CREATE TABLE legacy_data (id INTEGER NOT NULL)", 0)
            val failure = assertFailsWith<IllegalStateException> {
                initializeNaviampStorageDatabase(unversioned)
            }
            assertTrue(failure.message.orEmpty().contains("predates versioned shared storage"))
        } finally {
            unversioned.close()
        }

        val newer = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            newer.execute(null, "PRAGMA user_version = ${NaviampStorageDatabase.Schema.version + 1}", 0)
            assertFailsWith<IllegalStateException> { initializeNaviampStorageDatabase(newer) }
        } finally {
            newer.close()
        }
    }

    @Test
    fun sharedCompatibilityPolicyMaintainsAnOpenedDriver() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            NaviampStorageDatabase.Schema.create(driver)
            driver.execute(null, "DROP TABLE track_lyrics_offset", 0)

            prepareNaviampStorageDriver(driver)

            assertTrue("offset_millis" in driver.tableColumns("track_lyrics_offset"))
            assertEquals(0L, driver.foreignKeysEnabled(), "the platform decides this for all its connections")
            assertTrue(shouldReplaceNaviampStorageDatabase(NaviampStorageDatabase.Schema.version + 1))
            assertTrue(!shouldReplaceNaviampStorageDatabase(NaviampStorageDatabase.Schema.version))
            assertTrue(!shouldReplaceNaviampStorageDatabase(null))
        } finally {
            driver.close()
        }
    }

    @Test
    fun versionTwentyOneDatabaseMissingSelectedLibrariesIsRepairedDuringMigration() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.createVersionTwentyOneSchema(includeSelectedMusicFolders = false)

            initializeNaviampStorageDatabase(driver)

            assertEquals(NaviampStorageSchema.version, driver.userVersion())
            assertTrue(driver.tableColumns("media_source").contains("selected_music_folder_ids_json"))
        } finally {
            driver.close()
        }
    }

    @Test
    fun versionTwentyOneDatabasePreservesExistingSelectedLibrariesDuringMigration() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.createVersionTwentyOneSchema(includeSelectedMusicFolders = true)
            driver.execute(
                null,
                """
                INSERT INTO media_source(
                  id, provider_id, cache_namespace, display_name, base_url, username, token, salt,
                  created_at_epoch_millis, selected_music_folder_ids_json
                ) VALUES ('source', 'jellyfin', 'cache', 'Server', 'https://example.test', 'user',
                  'token', 'salt', 1, '["music"]')
                """.trimIndent(),
                0,
            )
            driver.execute(null, "PRAGMA user_version = 21", 0)

            val database = initializeNaviampStorageDatabase(driver)

            assertEquals(
                "[\"music\"]",
                database.naviampStorageQueries.selectMediaSourceById("source")
                    .executeAsOne()
                    .selected_music_folder_ids_json,
            )
        } finally {
            driver.close()
        }
    }

    @Test
    fun releasedVersionTwentyFiveAddsConnectPasswordWithoutChangingExistingData() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.createSchemaWithoutAcquisitions()
            driver.removeDiscMetadataColumns()
            driver.execute(null, "ALTER TABLE media_source DROP COLUMN password", 0)
            driver.execute(null, "ALTER TABLE media_source DROP COLUMN authentication_mode", 0)
            driver.execute(null, "ALTER TABLE keep_downloaded_collection DROP COLUMN artist_album_scope", 0)
            driver.execute(null, """
                INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url,
                    username, token, salt, created_at_epoch_millis)
                VALUES ('source', 'navidrome', 'cache', 'Server', 'https://example.test',
                    'user', 'token', 'salt', 1)
            """.trimIndent(), 0)
            driver.execute(null, "PRAGMA user_version = 25", 0)

            val database = initializeNaviampStorageDatabase(driver)

            assertEquals(NaviampStorageSchema.version, driver.userVersion())
            val source = database.naviampStorageQueries.selectMediaSourceById("source").executeAsOne()
            assertEquals("token", source.token)
            assertEquals("salt", source.salt)
            assertEquals(null, source.password)
            assertTrue(driver.tableColumns("favorite_artist_activity").contains("artist_name"))
            assertTrue(driver.tableColumns("album_catalog_snapshot").contains("albums_json"))
        } finally {
            driver.close()
        }
    }

    @Test
    fun releaseBaselineDatabaseAddsBranchTablesAndPreservesExistingLibrary() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.createSchemaWithoutAcquisitions()
            driver.removeDiscMetadataColumns()
            driver.execute(null, "DROP TABLE favorite_artist_activity", 0)
            driver.execute(null, "DROP TABLE album_catalog_snapshot", 0)
            driver.execute(null, "DROP TABLE library_track_artist_credit", 0)
            driver.execute(null, "ALTER TABLE media_source DROP COLUMN password", 0)
            driver.execute(null, "ALTER TABLE media_source DROP COLUMN authentication_mode", 0)
            driver.execute(null, "ALTER TABLE keep_downloaded_collection DROP COLUMN artist_album_scope", 0)
            driver.execute(null, "PRAGMA user_version = 24", 0)
            driver.execute(null, """
                INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url,
                  username, token, salt, created_at_epoch_millis, selected_music_folder_ids_json)
                VALUES ('source', 'jellyfin', 'cache', 'Existing server', 'https://example.test',
                  'user', 'token', 'salt', 1, '["music"]')
            """.trimIndent(), 0)
            driver.execute(null, """
                INSERT INTO library_album(source_id, remote_album_id, title, artist_name,
                  search_title, search_artist_name, updated_at_epoch_millis, original_release_year)
                VALUES ('source', 'album', 'Existing album', 'Artist', 'existing album', 'artist', 1, 1977)
            """.trimIndent(), 0)

            val database = initializeNaviampStorageDatabase(driver)

            assertEquals(NaviampStorageSchema.version, driver.userVersion())
            assertEquals("Existing server", database.naviampStorageQueries.selectMediaSourceById("source").executeAsOne().display_name)
            assertEquals("[\"music\"]", database.naviampStorageQueries.selectMediaSourceById("source").executeAsOne().selected_music_folder_ids_json)
            assertEquals(1L, driver.queryLong("SELECT COUNT(*) FROM library_album WHERE remote_album_id = 'album' AND original_release_year = 1977"))
            assertEquals(1L, driver.queryLong("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'album_catalog_snapshot'"))
            assertEquals(
                1L,
                driver.queryLong(
                    "SELECT COUNT(*) FROM sqlite_master " +
                        "WHERE type = 'table' AND name = 'favorite_artist_activity'",
                ),
            )
            assertEquals(
                1L,
                driver.queryLong(
                    "SELECT COUNT(*) FROM sqlite_master " +
                        "WHERE type = 'table' AND name = 'library_track_artist_credit'",
                ),
            )
        } finally {
            driver.close()
        }
    }
}

private fun JdbcSqliteDriver.createVersionTwentyOneSchema(includeSelectedMusicFolders: Boolean) {
    createSchemaWithoutAcquisitions()
    removeDiscMetadataColumns()
    execute(null, "ALTER TABLE keep_downloaded_collection DROP COLUMN artist_album_scope", 0)
    execute(null, "ALTER TABLE library_album DROP COLUMN original_release_year", 0)
    execute(null, "ALTER TABLE library_track DROP COLUMN music_folder_id", 0)
    execute(null, "ALTER TABLE library_track DROP COLUMN album_release_year", 0)
    execute(null, "ALTER TABLE library_track DROP COLUMN original_release_year", 0)
    execute(null, "ALTER TABLE downloaded_audio DROP COLUMN original_release_year", 0)
    execute(null, "ALTER TABLE playback_history DROP COLUMN original_release_year", 0)
    execute(null, "ALTER TABLE playback_session_state DROP COLUMN queue_groups_payload", 0)
    execute(null, "ALTER TABLE media_source DROP COLUMN password", 0)
    execute(null, "ALTER TABLE media_source DROP COLUMN authentication_mode", 0)
    execute(null, "DROP TABLE playback_profile", 0)
    execute(null, "DROP TABLE favorite_artist_activity", 0)
    execute(null, "DROP TABLE album_catalog_snapshot", 0)
    execute(null, "DROP TABLE library_track_artist_credit", 0)
    if (!includeSelectedMusicFolders) {
        execute(null, "ALTER TABLE media_source DROP COLUMN selected_music_folder_ids_json", 0)
    }
    execute(null, "PRAGMA user_version = 21", 0)
}

private fun JdbcSqliteDriver.foreignKeysEnabled(): Long = queryLong("PRAGMA foreign_keys")

private fun JdbcSqliteDriver.tableColumns(tableName: String): Set<String> =
    executeQuery(null, "PRAGMA table_info($tableName)", { cursor ->
        val columns = mutableSetOf<String>()
        while (cursor.next().value) cursor.getString(1)?.let(columns::add)
        app.cash.sqldelight.db.QueryResult.Value(columns)
    }, 0).value

private fun JdbcSqliteDriver.removeDiscMetadataColumns() {
    listOf("library_track", "downloaded_audio", "playback_history").forEach { table ->
        listOf("disc_number", "track_number", "disc_title", "disc_cover_art_id").forEach { column ->
            execute(null, "ALTER TABLE $table DROP COLUMN $column", 0)
        }
    }
}
/** Rewind the branch-only table before assigning a historical user_version to a fixture. */
private fun JdbcSqliteDriver.createSchemaWithoutAcquisitions() {
    createReleasedSchema()
    execute(null, "DROP TABLE discovery_acquisition", 0)
    execute(null, "ALTER TABLE media_source DROP COLUMN aurral_companion", 0)
}

/** Version 31, the v2.12.0 schema, before the unreleased pending audio journal and offline playlists. */
private fun JdbcSqliteDriver.createReleasedSchema() {
    createMainSchema()
    execute(null, "DROP TABLE pending_audio_file", 0)
}

/** Main's latest migration (database version 32), before the unreleased offline playlist tables. */
private fun JdbcSqliteDriver.createMainSchema() {
    NaviampStorageDatabase.Schema.create(this)
    execute(null, "DROP INDEX offline_playlist_entry_track", 0)
    execute(null, "DROP TABLE offline_playlist_entry", 0)
    execute(null, "DROP TABLE offline_playlist", 0)
    dropServedOriginalFileColumn()
}

/** The cached-audio and library-track tables as main had them before migration 33. */
private fun JdbcSqliteDriver.dropServedOriginalFileColumn() {
    undoMigration34()
    execute(null, "ALTER TABLE cached_audio DROP COLUMN served_original_file", 0)
    execute(null, "ALTER TABLE library_track DROP COLUMN audio_size_bytes", 0)
}
