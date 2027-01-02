package app.naviamp.storage

import app.cash.sqldelight.db.SqlDriver
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Queries that a page or a loop runs, and the index and columns each must use without sorting. */
class StorageQueryPlanTest {
    private val expected = listOf(
        "selectLibraryTracksForAlbum" to "library_track_source_album (source_id=? AND remote_album_id=?)",
        "selectLibraryTracksForAlbumTitle" to "library_track_source_album_title (source_id=? AND search_album_title=?)",
        "selectLibraryTracksForArtist" to "library_track_source_artist_id (source_id=? AND remote_artist_id=?)",
        "deleteResponsesByProviderAndType" to "cached_response_type (provider_id=? AND resource_type=?)",
        "oldestCachedAudio" to "cached_audio_access",
        "oldestImages" to "cached_image_access",
        // Covers the query, so the images are not read.
        "imageCacheSize" to "cached_image_access",
        "deletePendingProviderActionsForEntity" to "pending_provider_action_entity (source_id=? AND action_type=? AND entity_id=?)",
        "selectEntitiesOfPendingAction" to "pending_provider_action_entity (source_id=? AND action_type=?)",
        "audioFileReferenceCount" to "cached_audio_path (file_path=?)",
        "audioFileReferenceCount" to "downloaded_audio_path (file_path=?)",
        // Migration 34 drops the indexes that only repeated the start of these primary keys.
        "selectManualDownloadRetentionTrackIds" to "sqlite_autoindex_download_retention_1 (source_id=?)",
        "deleteDownloadRetentionForTrack" to "sqlite_autoindex_download_retention_1 (source_id=? AND remote_track_id=?)",
        "selectCachedSidecarStatus" to
            "sqlite_autoindex_cached_sidecar_status_1 (source_id=? AND remote_track_id=? AND quality_key=?)",
    )

    @Test fun loopedAndPageQueriesUseTheirIndex() = withTempDatabase { file ->
        createReleaseDatabase(file, ReleaseSchema.V2_13_3)
        openRaw(file).use { driver ->
            upgradeNaviampStorage(driver)
            driver.addTracks(2_000)

            val wrong = expected.mapNotNull { (query, index) ->
                val plan = driver.explain(query)
                // As a whole word, because one index name is the start of another.
                val usesIndex = Regex("""\b${Regex.escape(index)}(?!\w)""").containsMatchIn(plan)
                "$query: $plan".takeUnless { usesIndex && "USE TEMP B-TREE" !in plan }
            }
            assertEquals("", wrong.joinToString("\n"))
        }
    }

    /**
     * A page reads its keys from the list's index alone, then only those rows, and sorts nothing but those. The other
     * queries of the lists read no row at all or only the rows that are asked for.
     */
    @Test fun listQueriesReadOnlyTheRowsTheyNeed() = withTempDatabase { file ->
        openRaw(file).use { driver ->
            NaviampStorageDatabase.Schema.create(driver)

            // SQLite numbers its subqueries.
            fun plan(query: String) = "$query: " + driver.explain(query).split("; ").map { it.replace(Regex("""SUBQUERY \d+"""), "SUBQUERY") }.sorted()
            assertEquals(
                listQueries.map { (query, expected) -> "$query: ${expected.sorted()}" }.joinToString("\n"),
                listQueries.keys.joinToString("\n", transform = ::plan),
            )
        }
    }

    /** Each saved track and download gets its heart by the key of that one heart. */
    @Test fun heartsAreFoundByTheirKey() = withTempDatabase { file ->
        openRaw(file).use { driver ->
            NaviampStorageDatabase.Schema.create(driver)
            val heart = "SEARCH heart USING INDEX sqlite_autoindex_favorite_item_1 (source_id=? AND kind=? AND remote_id=?) LEFT-JOIN"
            val wrong = heartQueries.map { it to driver.explain(it) }.filterNot { (_, plan) ->
                heart in plan && listOf("SCAN", "CO-ROUTINE", "MATERIALIZE").none { it in plan }
            }
            assertEquals("", wrong.joinToString("\n"))
        }
    }

    /** The favorites of one server, and for each the unsent changes of that one item. */
    @Test fun favoritesToLookUpAreFoundByTheirServer() = withTempDatabase { file ->
        openRaw(file).use { driver ->
            NaviampStorageDatabase.Schema.create(driver)
            val plan = driver.explain("selectFavoritesToLookUp")
            val searches = listOf(
                "SEARCH heart USING INDEX sqlite_autoindex_favorite_item_1 (source_id=?)",
                "SEARCH change USING COVERING INDEX pending_provider_action_entity (source_id=? AND action_type=? AND entity_id=?)",
            )
            assertTrue(searches.all { it in plan } && "SCAN" !in plan, plan)
        }
    }

    /** An artist appears on a few of the tracks, and the tracks of a large library take long to go through. */
    @Test fun anArtistsAppearancesAreFoundByTheirCredits() = withTempDatabase { file ->
        createReleaseDatabase(file, ReleaseSchema.V2_13_3)
        openRaw(file).use { driver ->
            upgradeNaviampStorage(driver)
            driver.addTracks(2_000)
            assertEquals(
                listOf(
                    "SEARCH credit USING INDEX library_track_artist_credit_source_artist (source_id=? AND remote_artist_id=?)",
                    "SEARCH track USING INDEX sqlite_autoindex_library_track_1 (source_id=? AND remote_track_id=?)",
                ),
                driver.explain("selectLibraryTracksCreditedToArtist").split("; ").take(2),
            )
        }
    }

    private val heartQueries = listOf(
        "selectLibraryTracks", "selectLibraryTrackById", "selectLibraryTracksCreditedToArtist", "selectRandomLibraryTrackForAlbum",
        "selectLibraryTracksForAlbum", "selectRandomLibraryTrackForArtist", "selectLibraryTracksForArtist",
        "selectLibraryTracksForArtistName", "selectLibraryTracksForAlbumTitle", "selectLibraryTracksForAlbumTitleAndArtist",
        "searchLibraryTracks", "selectArtistPopularTracks", "selectDownloadedAudio",
    )

    private val listQueries: Map<String, List<String>> = run {
        val state = "SEARCH list USING INDEX sqlite_autoindex_library_catalog_state_1 (source_id=? AND kind=?)"
        val heart = "SEARCH heart USING INDEX sqlite_autoindex_favorite_item_1 (source_id=? AND kind=? AND remote_id=?) LEFT-JOIN"
        fun page(rows: String, key: String, index: String) = listOf(
            state,
            "SEARCH $rows USING INDEX sqlite_autoindex_library_${rows}_1 (source_id=? AND $key=?) LEFT-JOIN",
            "LIST SUBQUERY",
            "SEARCH page USING COVERING INDEX $index (source_id=? AND in_catalog=?)",
            heart,
            "USE TEMP B-TREE FOR ORDER BY",
        )
        fun position(table: String, key: String, index: String, sort: String) = listOf(
            state,
            "SEARCH item USING INDEX sqlite_autoindex_${table}_1 (source_id=? AND $key=?)",
            "CORRELATED SCALAR SUBQUERY",
            "SEARCH earlier USING COVERING INDEX $index (source_id=? AND in_catalog=? AND $sort<?)",
        )
        fun letter(index: String) = listOf(
            state, "CORRELATED SCALAR SUBQUERY", "SEARCH earlier USING COVERING INDEX $index (source_id=? AND in_catalog=? AND sort_letter<?)",
        )
        fun count(table: String, index: String) =
            listOf("CORRELATED SCALAR SUBQUERY", "SEARCH library_$table USING COVERING INDEX $index (source_id=? AND in_catalog=?)")
        mapOf(
            "selectAlbumsInListOrArriving" to listOf("SEARCH library_album USING COVERING INDEX library_album_list_added (source_id=? AND in_catalog=?)"),
            "selectArtistsInListOrArriving" to listOf("SEARCH library_artist USING COVERING INDEX library_artist_list (source_id=? AND in_catalog=?)"),
            "takeAllAlbumsOutOfList" to listOf("SEARCH library_album USING INDEX library_album_list_added (source_id=? AND in_catalog=?)"),
            "selectAlbumIdsWithTextByTitle" to listOf("SEARCH library_album USING INDEX library_album_list_title (source_id=? AND in_catalog=?)"),
            "selectAlbumIdsWithTextByDateAdded" to listOf("SEARCH library_album USING INDEX library_album_list_added (source_id=? AND in_catalog=?)"),
            "selectArtistIdsWithText" to listOf("SEARCH library_artist USING INDEX library_artist_list (source_id=? AND in_catalog=?)"),
            "takeAllArtistsOutOfList" to listOf("SEARCH library_artist USING INDEX library_artist_list (source_id=? AND in_catalog=?)"),
            "takeArrivingAlbumsIntoList" to listOf("SEARCH library_album USING INDEX library_album_list_added (source_id=? AND in_catalog=?)"),
            "takeArrivingArtistsIntoList" to listOf("SEARCH library_artist USING INDEX library_artist_list (source_id=? AND in_catalog=?)"),
            "countLibraryCatalogAgain" to
                listOf("SEARCH library_catalog_state USING INDEX sqlite_autoindex_library_catalog_state_1 (source_id=? AND kind=?)") +
                count("artist", "library_artist_list") + count("album", "library_album_list_added"),
            "selectAlbumPageByTitle" to page("album", "remote_album_id", "library_album_list_title"),
            "selectAlbumPageByDateAdded" to page("album", "remote_album_id", "library_album_list_added"),
            "selectArtistPage" to page("artist", "remote_artist_id", "library_artist_list"),
            "selectAlbumPositionByTitle" to position("library_album", "remote_album_id", "library_album_list_title", "sort_letter"),
            "selectAlbumPositionByDateAdded" to position("library_album", "remote_album_id", "library_album_list_added", "added_sort"),
            "selectArtistPosition" to position("library_artist", "remote_artist_id", "library_artist_list", "sort_letter"),
            "selectAlbumLetterPosition" to letter("library_album_list_title"),
            "selectArtistLetterPosition" to letter("library_artist_list"),
            "selectLibraryAlbumsById" to
                listOf("SEARCH library_album USING INDEX sqlite_autoindex_library_album_1 (source_id=? AND remote_album_id=?)"),
            "selectLibraryArtistsById" to
                listOf("SEARCH library_artist USING INDEX sqlite_autoindex_library_artist_1 (source_id=? AND remote_artist_id=?)"),
            "deleteLibraryAlbums" to
                listOf("SEARCH library_album USING INDEX sqlite_autoindex_library_album_1 (source_id=? AND remote_album_id=?)"),
            "deleteLibraryArtists" to
                listOf("SEARCH library_artist USING INDEX sqlite_autoindex_library_artist_1 (source_id=? AND remote_artist_id=?)"),
        )
    }

    private fun SqlDriver.explain(query: String): String =
        queryRows("EXPLAIN QUERY PLAN ${namedQuery(query)}", columns = 4).joinToString("; ") { it[3].orEmpty() }

    /** The text of a query in the schema file, with a value for every parameter. */
    private fun namedQuery(name: String): String {
        val schema = File("src/commonMain/sqldelight/app/naviamp/storage/NaviampStorage.sq").readText().replace("\r\n", "\n")
        check("\n$name:\n" in schema) { "No query named $name" }
        return schema.substringAfter("\n$name:\n").substringBefore(';')
            .replace(Regex("""\bIN (\?|:\w+)"""), List(200) { it }.joinToString(prefix = "IN (", postfix = ")"))
            .replace(Regex("""\?|:\w+"""), "1")
    }

    private fun SqlDriver.addTracks(count: Int) = execute(
        null,
        """
        WITH RECURSIVE number(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM number WHERE n < $count)
        INSERT INTO library_track(source_id, remote_track_id, remote_album_id, remote_artist_id, title, artist_name,
            album_title, search_title, search_artist_name, search_album_title, updated_at_epoch_millis)
        SELECT 'a', 'plan-' || n, 'album-' || (n / 10), 'artist-' || (n / 50), 'Song ' || n, 'Artist ' || (n / 50),
            'Album ' || (n / 10), 'song ' || n, 'artist ' || (n / 50), 'album ' || (n / 10), 1
        FROM number
        """.trimIndent(),
        0,
    )
}
