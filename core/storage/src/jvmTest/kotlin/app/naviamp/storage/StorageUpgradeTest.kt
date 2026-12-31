package app.naviamp.storage

import kotlin.test.Test
import kotlin.test.assertEquals

class StorageUpgradeTest {
    @Test fun everyReleaseKeepsUserDataAndReopens() = ReleaseSchema.entries.forEach { release ->
        withTempDatabase { file ->
            createReleaseDatabase(file, release)
            val before = openRaw(file).use(::readKeptData)
            repeat(2) {
                openRaw(file).use { driver ->
                    initializeNaviampStorageDatabase(driver)
                    assertEquals(NaviampStorageSchema.version, driver.userVersion(), release.name)
                    assertEquals(emptyList(), missingKeptStorage(driver), release.name)
                    assertEquals(before, readKeptData(driver), release.name)
                }
            }
        }
    }

    /** A database from a restored backup or an upgrade that an old version left half done. */
    @Test fun aDatabaseWithoutAnIndexThatIsDroppedStillUpgrades() {
        fun upgradedWithout(vararg indexes: String): List<List<String?>> {
            lateinit var schema: List<List<String?>>
            withTempDatabase { file ->
                createReleaseDatabase(file, ReleaseSchema.V2_13_3)
                openRaw(file).use { driver ->
                    indexes.forEach { driver.execute(null, "DROP INDEX $it", 0) }
                    upgradeNaviampStorage(driver)
                    schema = readSchema(driver)
                }
            }
            return schema
        }
        val expected = upgradedWithout()
        listOf("download_retention_track", "cached_sidecar_status_track").forEach { assertEquals(expected, upgradedWithout(it), it) }
    }

    /** These statements name their columns, so the list columns get their defaults. */
    @Test fun albumsAndArtistsAreSavedAsBeforeAfterTheUpgrade() = ReleaseSchema.entries.forEach { release ->
        withTempDatabase { file ->
            createReleaseDatabase(file, release)
            openRaw(file).use { driver ->
                val queries = initializeNaviampStorageDatabase(driver).naviampStorageQueries

                listOf("al1", "new").forEach { id ->
                    queries.upsertLibraryAlbum("a", id, "ar2", "Title", "Guest", "title", "guest", "c2", 2011, 2009, 30)
                }
                listOf("ar1", "new").forEach { id -> queries.upsertLibraryArtist("a", id, "Name", "name", 30) }

                assertEquals(
                    listOf("al1", "new").map { id ->
                        listOf(id, "ar2", "Title", "Guest", "title", "guest", "c2", "2011", "30", "2009",
                            "0", "", "", "", null, "${Long.MAX_VALUE}", null, null, null, null, null)
                    },
                    driver.queryRows(
                        "SELECT remote_album_id, remote_artist_id, title, artist_name, search_title, search_artist_name, cover_art_id, " +
                            "release_year, updated_at_epoch_millis, original_release_year, in_catalog, sort_letter, sort_title, " +
                            "sort_artist, added_at_iso8601, added_sort, release_types_json, explicit_status, artist_credits_json, " +
                            "play_count, last_played_at_iso8601 FROM library_album WHERE source_id = 'a' ORDER BY remote_album_id",
                        columns = 21,
                    ),
                    release.name,
                )
                assertEquals(
                    listOf("ar1" to "Name", "ar2" to "Guest", "new" to "Name").map { (id, name) ->
                        listOf<String?>(id, name, name.lowercase(), if (id == "ar2") "20" else "30", "0", "", "")
                    },
                    driver.queryRows(
                        "SELECT remote_artist_id, name, search_name, updated_at_epoch_millis, in_catalog, sort_letter, sort_name " +
                            "FROM library_artist WHERE source_id = 'a' ORDER BY remote_artist_id",
                        columns = 7,
                    ),
                    release.name,
                )
            }
        }
    }

    @Test fun audioFilesThatWaitForDeletionAreStillRecorded() = withTempDatabase { file ->
        createReleaseDatabase(file, ReleaseSchema.V2_13_3)
        openRaw(file).use { driver ->
            driver.execute(null, "INSERT INTO pending_audio_file VALUES ('/downloads/a.flac', 'download', 5)", 0)

            val pending = initializeNaviampStorageDatabase(driver).naviampStorageQueries.selectPendingFiles().executeAsOne()

            assertEquals(Pending_file("/downloads/a.flac", "download", 5), pending)
        }
    }
}
