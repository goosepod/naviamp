package app.naviamp.storage

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumExplicitStatus
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.ArtistId
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListPage
import app.naviamp.domain.library.LibraryListScope
import app.naviamp.domain.library.LibraryListState
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.library.libraryCatalogKey
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.domain.cache.AudioByteStore
import app.naviamp.domain.cache.AudioByteStoreService
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json

/** Server `a` has what the release databases are seeded with; `b` has almost nothing, so most rules are tested there. */
class StorageLibraryConversionTest {
    @Test fun everyReleaseKeepsItsListsAndHeartsAndEverythingElse() = ReleaseSchema.entries.forEach { release ->
        withUpgraded(release) { fixture ->
            val before = readKeptData(fixture.driver).rows - ConvertedTables

            fixture.convert()

            val lists = fixture.catalog.libraryLists
            runBlocking {
                assertEquals(
                    LibraryListPage(
                        2, 0,
                        listOf(
                            Album(AlbumId("al3"), "99 Ways", "Guest", null, "2025-05-05T00:00:00Z"),
                            Album(
                                AlbumId("al1"), "Album", "Artist", "c1", "2024-04-04T00:00:00Z", 2001, 1999, "2026-01-02T00:00:00Z",
                                listOf("album", "live"), AlbumExplicitStatus.Clean,
                                listOf(ArtistCredit(ArtistId("ar1"), "Artist"), ArtistCredit(null, "Guest")), 7, "2026-01-03T00:00:00Z",
                            ),
                        ),
                    ),
                    lists.albums(AlbumsOfA, LibraryAlbumSortOrder.Title, 0, 10), release.name,
                )
                assertEquals(LibraryListState(2, 101, null), lists.state(AlbumsOfA), release.name)
                assertEquals(LibraryListState(1, 102, null), lists.state(AlbumsOfB), release.name)
                assertEquals(
                    LibraryListPage(2, 0, listOf(Artist(ArtistId("ar1"), "Artist"), Artist(ArtistId("ar2"), "Guest", "2026-02-02T00:00:00Z"))),
                    lists.artists(ArtistsOfA, 0, 10), release.name,
                )
                assertEquals(LibraryListState(2, 20, null), lists.state(ArtistsOfA), release.name)
                assertEquals(LibraryListState(1, 21, null), lists.state(ArtistsOfB), release.name)
            }
            assertEquals(
                listOf(
                    listOf("a", "album", "al1", "2026-01-02T00:00:00Z", "", null),
                    listOf("a", "album", "al9", "1970-01-01T00:00:00.090Z", "", null),
                    listOf("a", "artist", "ar2", "2026-02-02T00:00:00Z", "", null),
                    listOf("a", "track", "t1", "2026-01-01T00:00:00Z", "", null),
                    listOf("a", "track", "t2", "1970-01-01T00:00:00.050Z", "", null),
                    listOf("a", "track", "t4", "2026-04-04T00:00:00Z", "", null),
                    listOf("a", "track", "t5", "2026-05-05T00:00:00Z", "", null),
                ),
                fixture.driver.queryRows("SELECT * FROM favorite_item ORDER BY source_id, kind, remote_id", 6), release.name,
            )
            assertEquals(0L, fixture.driver.queryLong("SELECT COUNT(*) FROM album_catalog_snapshot"), release.name)
            assertEquals("ar1", fixture.driver.queryRows("SELECT remote_artist_id FROM library_album WHERE source_id = 'a' AND remote_album_id = 'al1'", 1).single().single())
            assertEquals(before, readKeptData(fixture.driver).rows - ConvertedTables, release.name)
        }
    }

    @Test fun theNextStartDoesNothing() = withUpgraded { fixture ->
        fixture.convert()
        // Until pages use the rows, the app still writes a new one.
        fixture.saveAlbumList(listOf(album("new", favoritedAt = Date)), refreshedAt = 900)
        val before = fixture.everything()
        val next = FailingDriver(fixture.driver, failAtStatement = 0, onlyInTransaction = false)

        fixture.startAgain(next).convert()

        assertEquals(emptyList(), next.completed)
        assertEquals(2, next.queried.size, next.queried.toString())
        assertEquals(before, fixture.everything())
    }

    /** A download has the heart of the time it was asked for, but the time at which its file was complete. */
    @Test fun theLibraryDecidesAndADownloadCanOnlyAddAHeart() = withUpgraded { fixture ->
        fixture.libraryTrack("library last", Date, 20)
        fixture.download("library last", null, 10)
        fixture.libraryTrack("library last without", null, 20)
        fixture.download("library last without", Date, 10)
        fixture.libraryTrack("download last", null, 10)
        fixture.download("download last", Date, 20)
        fixture.libraryTrack("download last without", Date, 10)
        fixture.download("download last without", null, 20)
        fixture.libraryTrack("together", null, 10)
        fixture.download("together", Date, 10)
        fixture.download("two qualities", Date, 10)
        fixture.download("two qualities", Later, 30, quality = "mp3")
        fixture.download("two qualities", null, 40, quality = "opus")
        fixture.libraryTrack("only library", Date, 10)
        fixture.libraryTrack("only library without", null, 10)

        assertEquals(
            mapOf(
                "library last" to Date, "download last" to Date, "download last without" to Date, "together" to Date,
                "two qualities" to Later, "only library" to Date,
            ),
            fixture.convertedHearts(FavoriteKind.Track),
        )
    }

    @Test fun theAlbumListSavedLastDecidesAlsoForOtherFolders() = withUpgraded { fixture ->
        fixture.saveAlbumList(listOf(album("removed"), album("added", Later), album("both", Later)), refreshedAt = 200)
        fixture.saveAlbumList(
            listOf(album("removed", Date), album("added"), album("both", Date), album("only there", Date)), refreshedAt = 150, key = "other folders",
        )

        assertEquals(mapOf("added" to Later, "both" to Later, "only there" to Date), fixture.convertedHearts(FavoriteKind.Album))
        assertEquals(listOf("added", "both", "removed"), fixture.albumsOfB().map { it.id.value })
    }

    @Test fun onlyActiveArtistsAreFavorites() = withUpgraded { fixture ->
        fixture.artistActivity("active", Date, active = 1)
        fixture.artistActivity("no date", null, active = 1)
        fixture.artistActivity("not any more", Date, active = 0)

        assertEquals(mapOf("active" to Date, "no date" to at(70)), fixture.convertedHearts(FavoriteKind.Artist))
    }

    @Test fun playedQueuedAndOfflineTracksOnlyAddHeartsNothingElseKnows() = withUpgraded { fixture ->
        listOf("played", "queued", "offline").forEach { place ->
            fixture.libraryTrack("$place, in library", null, 1)
            fixture.download("$place, downloaded", null, 1)
        }
        fun ids(place: String) = listOf("$place, in library", "$place, downloaded", "$place, unknown")
        ids("played").forEach { fixture.played(it, Date, 50) }
        fixture.queue(ids("queued").map { it to Date } + ("queued without" to null), savedAt = 60)
        fixture.offlinePlaylist(ids("offline").map { it to Date }, savedAt = 70)
        // A later copy without a heart does not take it away; the later of two hearts gives the date.
        fixture.played("played, unknown", null, 90)
        fixture.played("played, unknown", Later, 80)
        fixture.driver.run("INSERT INTO playback_session_queue VALUES ('b', 99, 'damaged', '{\"id\":')")

        assertEquals(
            mapOf("played, unknown" to Later, "queued, unknown" to Date, "offline, unknown" to Date),
            fixture.convertedHearts(FavoriteKind.Track),
        )
    }

    @Test fun aSessionOfAnOldVersionAddsHeartsUnlessThereIsANewerOne() = listOf(false, true).forEach { newer ->
        withUpgraded { fixture ->
            // Larger than one row that Android can read.
            val title = "x".repeat(700)
            val tracks = (1..4_000).joinToString(",") { """{"id":"old $it","title":"$title","artistName":"A"${if (it == 4_000) ",\"favoritedAtIso8601\":\"favorite\"" else ""}}""" }
            NaviampStorageDatabase(fixture.driver).naviampStorageQueries.upsertPlaybackSession("b", "{\"tracks\":[$tracks]}", 40)
            if (newer) fixture.queue(listOf("new" to Date), savedAt = 60)

            assertEquals(if (newer) mapOf("new" to Date) else mapOf("old 4000" to at(40)), fixture.convertedHearts(FavoriteKind.Track))
        }
    }

    @Test fun unsentChangesDecideLast() = withUpgraded { fixture ->
        val types = mapOf(FavoriteKind.Track to "track_favorite", FavoriteKind.Album to "album_favorite", FavoriteKind.Artist to "artist_favorite")
        listOf("removed", "kept").forEach { fixture.libraryTrack(it, Date, 5_000); fixture.artistActivity(it, Date, active = 1) }
        fixture.saveAlbumList(listOf(album("removed", Date), album("kept", Date), album("added")), refreshedAt = 5_000)
        types.values.forEach { type ->
            fixture.unsent(type, "removed", 0, 60)
            fixture.unsent(type, "kept", 1, 60)
            fixture.unsent(type, "added", 1, 60)
            // The one sent last counts.
            fixture.unsent(type, "twice", 0, 62)
            fixture.unsent(type, "twice", 1, 61)
        }
        fixture.unsent("submit_listen", "listened", null, 60)

        fixture.convert()

        types.keys.forEach { assertEquals(mapOf("kept" to Date, "added" to at(60)), fixture.hearts(it), it.name) }
    }

    @Test fun aFavoriteWithoutADateGetsTheTimeOfItsCopy() = withUpgraded { fixture ->
        val noDates = listOf("favorite", "", " ", "1970-01-01T00:00:00Z")
        noDates.forEachIndexed { index, noDate ->
            fixture.libraryTrack("library $index", noDate, 31)
            fixture.download("download $index", noDate, 32)
            fixture.played("played $index", noDate, 33)
            fixture.artistActivity("artist $index", noDate, active = 1)
        }
        fixture.queue(noDates.mapIndexed { index, noDate -> "queued $index" to noDate }, savedAt = 34)
        fixture.offlinePlaylist(noDates.mapIndexed { index, noDate -> "offline $index" to noDate }, savedAt = 35)
        fixture.saveAlbumList(noDates.mapIndexed { index, noDate -> album("album $index", noDate) }, refreshedAt = 36)

        val times = listOf("library", "download", "played", "queued", "offline").zip(31L..35L)
        assertEquals(
            times.flatMap { (name, time) -> noDates.indices.map { "$name $it" to at(time) } }.toMap(),
            fixture.convertedHearts(FavoriteKind.Track),
        )
        assertEquals(noDates.indices.associate { "album $it" to at(36) }, fixture.hearts(FavoriteKind.Album))
        assertEquals(noDates.indices.associate { "artist $it" to at(70) }, fixture.hearts(FavoriteKind.Artist))
    }

    @Test fun aListLargerThanTwoMegabytesKeepsItsOrder() = withUpgraded { fixture ->
        val albums = (0 until 6_000).map {
            album("album-$it", Date.takeIf { _ -> it % 7 == 0 }).copy(
                title = "${'A' + it * 7 % 26} ${"title ".repeat(60)}ü$it", artistName = "Artist ${it % 50}",
                recentlyAddedAtIso8601 = "2025-0${1 + it % 9}-1${it % 10}T00:00:00Z".takeIf { _ -> it % 5 != 0 },
            )
        }
        fixture.saveAlbumList(albums, refreshedAt = 900)
        assertTrue(fixture.driver.queryLong("SELECT MAX(length(albums_json)) FROM album_catalog_snapshot") > 2 * 1024 * 1024)

        fixture.convert()

        LibraryAlbumSortOrder.entries.forEach { assertEquals(inOrder(albums, it), fixture.albumsOfB(it), it.name) }
        assertEquals(LibraryListState(albums.size, 900, null), runBlocking { fixture.catalog.libraryLists.state(AlbumsOfB) })
    }

    @Test fun aDamagedListIsDeletedAndTheNextRefreshBeginsIt() = withUpgraded { fixture ->
        listOf("[{\"id\":", "", "[{\"id\":\"al1\"}]", "{}").forEach { damaged ->
            fixture.copy().use { copy ->
                copy.driver.run("UPDATE album_catalog_snapshot SET albums_json = '$damaged' WHERE source_id = 'b'")

                copy.convert()

                val lists = copy.catalog.libraryLists
                runBlocking {
                    assertNull(lists.state(AlbumsOfB), damaged)
                    assertEquals(LibraryListState(2, 101, null), lists.state(AlbumsOfA))
                    assertEquals(LibraryListState(1, 21, null), lists.state(ArtistsOfB))
                    assertEquals(0L, copy.driver.queryLong("SELECT COUNT(*) FROM album_catalog_snapshot"))
                    lists.beginRefresh(AlbumsOfB)
                    assertEquals(LibraryListState(0, null, null), lists.state(AlbumsOfB))
                }
            }
        }
    }

    @Test fun aListThatCannotBeReadStillGivesItsHearts() = withUpgraded { fixture ->
        fixture.driver.run("UPDATE album_catalog_snapshot SET albums_json = '[{\"id\":\"al1\",\"favoritedAtIso8601\":\"$Date\"}]' WHERE source_id = 'b'")

        assertEquals(mapOf("al1" to Date), fixture.convertedHearts(FavoriteKind.Album))
        assertNull(runBlocking { fixture.catalog.libraryLists.state(AlbumsOfB) })
    }

    @Test fun aListOfOtherFoldersIsNotShown() = withUpgraded { fixture ->
        fixture.driver.run("UPDATE media_source SET selected_music_folder_ids_json = '[\"folder-2\",\" folder-1 \"]' WHERE id = 'a'")
        fixture.convert()

        val key = libraryCatalogKey("navidrome", "namespace-a", listOf("folder-1", "folder-2"))
        runBlocking {
            assertNull(fixture.catalog.libraryLists.state(AlbumsOfA))
            assertNull(fixture.catalog.libraryLists.state(AlbumsOfA.copy(catalogKey = key)))
            assertEquals(LibraryListState(2, 20, null), fixture.catalog.libraryLists.state(ArtistsOfA.copy(catalogKey = key)))
        }
        assertEquals(0L, fixture.driver.queryLong("SELECT COUNT(*) FROM album_catalog_snapshot"))
        assertEquals(setOf("al1", "al9"), fixture.hearts(FavoriteKind.Album, "a").keys)
    }

    /** Released versions saved the album list under the folders in the order in which they were selected. */
    @Test fun theOrderInWhichFoldersWereSelectedKeepsTheAlbumList() = listOf("1" to "2", "2" to "1").forEach { (first, second) ->
        withUpgraded { fixture ->
            val namespace = "namespace-b:folders=$first,$second"
            fixture.driver.run("UPDATE media_source SET cache_namespace = '$namespace', selected_music_folder_ids_json = '[\"$first\",\"$second\"]' WHERE id = 'b'")
            fixture.driver.run("UPDATE album_catalog_snapshot SET catalog_key = '9:navidrome${namespace.length}:$namespace' || '1:11:2' WHERE source_id = 'b'")

            fixture.convert()

            val scope = AlbumsOfB.copy(catalogKey = libraryCatalogKey("navidrome", "namespace-b:folders=1,2", listOf("1", "2")))
            assertEquals(LibraryListState(1, 102, null), runBlocking { fixture.catalog.libraryLists.state(scope) }, namespace)
        }
    }

    @Test fun anEmptyListIsKnownToBeEmpty() = withUpgraded { fixture ->
        fixture.saveAlbumList(emptyList(), refreshedAt = 900)
        fixture.driver.run("DELETE FROM library_artist WHERE source_id = 'b'")

        fixture.convert()

        assertEquals(LibraryListState(0, 900, null), runBlocking { fixture.catalog.libraryLists.state(AlbumsOfB) })
        assertNull(runBlocking { fixture.catalog.libraryLists.state(ArtistsOfB) })
    }

    @Test fun itFinishesAfterAStopAtAnyBatch() = withUpgraded { original ->
        // Three batches of each.
        original.saveAlbumList((0 until 450).map { album("album-$it", Date.takeIf { _ -> it % 3 == 0 }) }, refreshedAt = 900)
        (0 until 450).forEach { original.driver.run("INSERT INTO library_artist(source_id, remote_artist_id, name, search_name, updated_at_epoch_millis) VALUES ('b', 'artist-$it', 'Artist $it', 'artist $it', 22)") }
        original.libraryTrack("track", Date, 10)
        val expected = original.copy().use { it.convert(); it.everything() }
        val heartsOf = listOf("a", "b").associateWith { source ->
            original.copy().use { it.convert(); FavoriteKind.entries.map { kind -> it.hearts(kind, source) } }
        }
        val statements = original.copy().use { fixture ->
            TransactionPositions(fixture.driver).also { fixture.startAgain(it).convert() }
        }
        // The begin, the middle and the end of every transaction, and what is outside them.
        val positions = statements.locks.flatMap { listOf(it - 1, it, it + 1) } +
            statements.locks.zipWithNext { lock, next -> (lock + next) / 2 } + (1..100) + statements.count
        assertTrue(statements.locks.size >= 16, "${statements.locks.size} transactions")
        positions.filter { it in 1..statements.count }.distinct().forEach { stop ->
            original.copy().use { fixture ->
                assertFailsWith<StoppedUpgrade>("stop $stop") {
                    fixture.startAgain(FailingDriver(fixture.driver, stop, onlyInTransaction = false)).convert()
                }

                heartsOf.forEach { (source, hearts) ->
                    val saved = FavoriteKind.entries.map { fixture.hearts(it, source) }
                    assertTrue(saved == hearts || saved.all { it.isEmpty() }, "stop $stop: part of the hearts of $source")
                }
                // A list that looks whole is, and until then its old value is there.
                val whole = fixture.driver.queryRows("SELECT source_id, kind, item_count FROM library_catalog_state WHERE refreshed_at_epoch_millis IS NOT NULL", 3)
                val sizes = mapOf("a" to "2", "b" to "450")
                whole.filter { it[1] == "album" }.forEach { (source, _, count) -> assertEquals(sizes[source], count, "stop $stop") }
                whole.filter { it[1] == "artist" }.forEach { (source, _, count) -> assertEquals(if (source == "a") "2" else "451", count, "stop $stop") }
                (setOf("a", "b") - whole.filter { it[1] == "album" }.map { it[0] }.toSet()).forEach { source ->
                    assertTrue(fixture.driver.queryLong("SELECT COUNT(*) FROM album_catalog_snapshot WHERE source_id = '$source'") > 0, "stop $stop")
                }

                fixture.startAgain().convert()
                assertEquals(expected, fixture.everything(), "stop $stop")
            }
        }
    }

    @Test fun aHeartChangedDuringTheConversionComesAfterItAndWins() = withUpgraded { fixture ->
        listOf("removed", "dated").forEach { fixture.libraryTrack(it, Date, 10) }
        val paused = PausingDriver(fixture.driver, "INSERT INTO favorite_item")
        val app = fixture.startAgain(paused, Dispatchers.Default)
        runBlocking(Dispatchers.Default) {
            withTimeout(20_000) {
                val conversion = launch { app.maintenance.convertSavedLibrary() }
                paused.awaitPause()
                val changes = listOf(
                    async { app.favorites.setFavorite("b", FavoriteKind.Track, "removed", null) },
                    async { app.favorites.setFavorite("b", FavoriteKind.Track, "dated", Later) },
                    async { app.favorites.saveServerHearts("b", FavoriteKind.Track, "key", listOf(ServerHeart("answered", Later)), 5) },
                )
                val read = async { app.favorites.favorites("b", FavoriteKind.Track, listOf("dated")) }
                delay(100)
                assertTrue((changes + read).none { it.isCompleted })
                paused.goOn()
                changes.forEach { it.await() }
                read.await()
                conversion.join()
            }
        }
        assertEquals(mapOf("dated" to Later, "answered" to Later), fixture.hearts(FavoriteKind.Track))
    }

    @Test fun listReadsAndRefreshesWaitForTheLists() = withUpgraded { fixture ->
        val paused = PausingDriver(fixture.driver, "UPDATE library_catalog_state")
        val app = fixture.startAgain(paused, Dispatchers.Default)
        runBlocking(Dispatchers.Default) {
            withTimeout(20_000) {
                val conversion = launch { app.maintenance.convertSavedLibrary() }
                paused.awaitPause()
                val state = async { app.libraryLists.state(AlbumsOfA) }
                val refresh = async { app.libraryLists.beginRefresh(AlbumsOfB) }
                delay(100)
                assertFalse(state.isCompleted || refresh.isCompleted)
                paused.goOn()
                assertEquals(LibraryListState(2, 101, null), state.await())
                assertEquals(LibraryListState(1, 102, null), refresh.await())
                conversion.join()
            }
        }
    }

    /** Pages may ask before the app has begun the conversion. */
    @Test fun aCallThatComesBeforeTheConversionBeginsIt() = withUpgraded { fixture ->
        runBlocking {
            withTimeout(20_000) {
                assertEquals(mapOf("al1" to "2026-01-02T00:00:00Z"), fixture.catalog.favorites.favorites("a", FavoriteKind.Album, listOf("al1")))
                assertEquals(3L, fixture.driver.queryLong("SELECT COUNT(*) FROM album_catalog_snapshot"))
                assertEquals(LibraryListState(2, 101, null), fixture.catalog.libraryLists.state(AlbumsOfA))
            }
        }
        val before = fixture.everything()
        fixture.convert()
        assertEquals(before, fixture.everything())
    }

    @Test fun afterAFailureCallsGoOnAndTheNextStartKeepsWhatChangedMeanwhile() = withUpgraded { fixture ->
        listOf("removed", "removed by the server", "dated", "untouched").forEach { fixture.libraryTrack(it, Date, 10) }
        fixture.unsent("track_favorite", "added", 1, 60)
        val failing = FailingWrites(fixture.driver, "INSERT INTO favorite_item")
        val app = fixture.startAgain(failing)
        runBlocking {
            withTimeout(20_000) {
                // A call begins it, and [run] still reports why it failed.
                assertEquals(emptyMap(), app.favorites.favorites("b", FavoriteKind.Track, listOf("untouched")))
                assertFailsWith<StoppedUpgrade> { app.maintenance.convertSavedLibrary() }
                assertNull(app.libraryLists.state(AlbumsOfB))
                // The hearts in it are not saved anywhere else yet.
                assertEquals(3L, fixture.driver.queryLong("SELECT COUNT(*) FROM album_catalog_snapshot"))

                failing.isFailing = false
                app.favorites.setFavorite("b", FavoriteKind.Track, "removed", null)
                app.favorites.setFavorite("b", FavoriteKind.Track, "dated", Later)
                app.favorites.setFavorite("b", FavoriteKind.Track, "back again", Date)
                app.favorites.setFavorite("b", FavoriteKind.Track, "back again", null)
                app.favorites.setFavorite("b", FavoriteKind.Track, "back again", Later)
                app.favorites.setFavorite("b", FavoriteKind.Track, "removed by the server", Later)
                app.favorites.saveServerHearts("b", FavoriteKind.Track, "key", listOf(ServerHeart("removed by the server", null)), Long.MAX_VALUE)
                assertEquals(mapOf("dated" to Later, "back again" to Later), fixture.hearts(FavoriteKind.Track))
            }
        }

        fixture.startAgain().convert()

        assertEquals(
            mapOf("dated" to Later, "back again" to Later, "untouched" to Date, "added" to at(60)),
            fixture.hearts(FavoriteKind.Track),
        )
        assertEquals(LibraryListState(1, 102, null), runBlocking { fixture.catalog.libraryLists.state(AlbumsOfB) })
    }

    /** Nobody noted that the server said "no", so the next start converts the old hearts after all. */
    @Test fun aCheckCorrectsAFailedConversion() = withUpgraded { fixture ->
        listOf("removed", "kept").forEach { fixture.libraryTrack(it, Date, 10) }
        fixture.failToConvert()
        val app = fixture.startAgain(FailingWrites(fixture.driver, "INSERT INTO favorite_item"))
        val removed = FavoriteKey(FavoriteKind.Track, "removed")
        suspend fun StorageCoreRepositoryCatalog.check(at: Long, vararg tracks: ServerHeart) =
            favorites.saveCheck("b", "key", FavoritesAnswer(emptyList(), emptyList(), tracks.toList(), failure = null), at)
        runBlocking {
            app.check(at = 100)
            val next = fixture.startAgain()
            next.convert()
            assertEquals(mapOf("removed" to Date, "kept" to Date), fixture.hearts(FavoriteKind.Track))

            next.check(at = 200, ServerHeart("kept", Date))
            assertEquals(listOf(removed), next.favorites.favoritesToLookUp("b", "key", 20).filter { it.kind == FavoriteKind.Track })
            next.favorites.saveLookUp("b", removed, ServerHeart("removed", null), 300)
            assertEquals(mapOf("kept" to Date), fixture.hearts(FavoriteKind.Track))
        }
    }

    @Test fun aFailureOfOneServerDoesNotKeepTheOthersWaiting() = withUpgraded { fixture ->
        fixture.driver.run("CREATE TRIGGER broken BEFORE INSERT ON favorite_item WHEN NEW.source_id = 'a' BEGIN SELECT RAISE(ABORT, 'broken'); END")
        fixture.libraryTrack("track", Date, 10)

        assertTrue("broken" in assertFailsWith<Exception> { fixture.convert() }.message.orEmpty())

        assertEquals(mapOf("track" to Date), fixture.hearts(FavoriteKind.Track))
        assertEquals(LibraryListState(1, 102, null), runBlocking { fixture.catalog.libraryLists.state(AlbumsOfB) })
        assertEquals(2L, fixture.driver.queryLong("SELECT COUNT(*) FROM album_catalog_snapshot WHERE source_id = 'a'"))

        fixture.driver.run("DROP TRIGGER broken")
        fixture.startAgain().convert()
        assertEquals(setOf("al1", "al9"), fixture.hearts(FavoriteKind.Album, "a").keys)
        assertEquals(LibraryListState(2, 101, null), runBlocking { fixture.catalog.libraryLists.state(AlbumsOfA) })
    }

    /** The list that a refresh began after the failure is newer than the saved one, whether or not the refresh ended. */
    @Test fun aRefreshAfterAFailureIsNotOverwritten() = listOf(false, true).forEach { finished ->
        withUpgraded { fixture ->
            val failing = FailingWrites(fixture.driver, "INSERT OR REPLACE INTO library_catalog_state")
            val app = fixture.startAgain(failing)
            val state = LibraryListState(1, 5_000, "scan")
            runBlocking {
                assertNull(app.libraryLists.state(AlbumsOfB))
                failing.isFailing = false
                app.libraryLists.beginRefresh(AlbumsOfB)
                app.libraryLists.saveAlbums(AlbumsOfB, listOf(album("fresh")))
                if (finished) assertTrue(app.libraryLists.finishRefresh(AlbumsOfB, setOf("fresh"), state))
            }

            fixture.startAgain().convert()

            assertEquals(listOf("fresh"), fixture.albumsOfB().map { it.id.value })
            assertEquals(if (finished) state else LibraryListState(1, null, null), runBlocking { fixture.catalog.libraryLists.state(AlbumsOfB) })
            assertEquals(0L, fixture.driver.queryLong("SELECT COUNT(*) FROM album_catalog_snapshot"))
        }
    }

    /** After a failure, or at the first start before the conversion has had its turn. */
    @Test fun aClearedLibraryKeepsItsHearts() = listOf("a", "b", null).forEach { cleared ->
        withUpgraded { fixture ->
            fixture.libraryTrack("only in the library", Date, 10)
            fixture.saveAlbumList(listOf(album("only in the list", Date)), refreshedAt = 900)
            val expected = fixture.copy().use { it.convert(); it.heartsOfAll() }
            fixture.failToConvert()

            runBlocking { fixture.catalog.libraryIndex.clearLibraryData(cleared) }
            fixture.startAgain().convert()

            assertEquals(expected, fixture.heartsOfAll(), "cleared $cleared")
            assertTrue("only in the library" in fixture.hearts(FavoriteKind.Track) && "only in the list" in fixture.hearts(FavoriteKind.Album))
        }
    }

    /** Each holds the only copy of a heart. */
    @Test fun whatIsDeletedAfterAFailureKeepsItsHeart() = mapOf<String, ConversionFixture.(StorageCoreRepositoryCatalog) -> Unit>(
        "a download" to { audioStore(it).removeDownloadedAudio("b", TrackId("track")) },
        "a download in one quality" to { audioStore(it).removeDownloadedAudio("b", TrackId("track"), StreamQuality.Original) },
        "all downloads" to { runBlocking { it.maintenance.clearDownloadData() } },
        "an offline playlist" to { it.keepDownloaded.deleteOfflinePlaylist("b", "p") },
        "an offline playlist without downloads" to { it.keepDownloaded.pruneOrphanedOfflinePlaylists("b") },
    ).forEach { (deleted, delete) ->
        withUpgraded { fixture ->
            when {
                "playlist" in deleted -> fixture.offlinePlaylist(listOf("track" to Date), savedAt = 10)
                else -> fixture.download("track", Date, 10)
            }
            fixture.failToConvert()

            fixture.delete(fixture.catalog)

            val left = listOf("downloaded_audio", "offline_playlist_entry")
                .sumOf { fixture.driver.queryLong("SELECT COUNT(*) FROM $it WHERE source_id = 'b' AND remote_track_id = 'track'") }
            assertEquals(0L, left, deleted)
            fixture.startAgain().convert()
            assertEquals(mapOf("track" to Date), fixture.hearts(FavoriteKind.Track), deleted)
        }
    }

    /**
     * What the app saves before the conversion has run says nothing about hearts, so it must not count as a newer copy.
     * An earlier version would have saved them there.
     */
    @Test fun whatIsSavedBeforeTheConversionIsNoOldHeart() = listOf(false, true).forEach { hasFailed ->
        withUpgraded { fixture ->
            fixture.libraryTrack("in library", Date, 10)
            fixture.download("downloaded", Date, 10)
            fixture.download("replaced", Date, 10)
            fixture.libraryTrack("no favorite", null, 10)
            fixture.artistActivity("artist", Date, active = 1)
            if (hasFailed) fixture.failToConvert()
            val library = fixture.catalog.libraryIndex

            library.upsertLibraryTracks("b", listOf("in library", "downloaded", "replaced", "no favorite", "new").map { testTrack(it, Later) })
            runBlocking {
                library.recordArtistRadioPlayed("b", Artist(ArtistId("artist"), "Artist"), Later)
                library.recordArtistRadioPlayed("b", Artist(ArtistId("no favorite"), "Artist"), Later)
                fixture.downloadStore(fixture.catalog).replaceDownloadedAudioTrack(
                    "b", FakeTransport(flac()), testTrack("replaced", null), StreamQuality.Original, Long.MAX_VALUE,
                )
            }
            fixture.startAgain().convert()

            assertEquals(mapOf("in library" to Date, "downloaded" to Date, "replaced" to Date), fixture.hearts(FavoriteKind.Track))
            assertEquals(mapOf("artist" to Date), fixture.hearts(FavoriteKind.Artist))
            assertEquals(
                mapOf(ArtistId("artist") to Later, ArtistId("no favorite") to Later), runBlocking { library.favoriteArtistRadioLastPlayed("b") },
            )
        }
    }

    /**
     * A refresh of the library goes on although no heart can be converted. What it saves and would remove decides nothing
     * about the hearts, which the next start still finds as they were.
     */
    @Test fun aRefreshOfTheLibraryAfterAFailureGoesOnAndChangesNoOldHeart() = withUpgraded { fixture ->
        fixture.libraryTrack("older heart", Date, 10)
        fixture.download("older heart", Later, 20)
        fixture.libraryTrack("removed later", null, 20)
        fixture.download("removed later", Date, 10)
        fixture.libraryTrack("not listed any more", Date, 10)
        fixture.download("only downloaded", Date, 10)
        fixture.played("only played", Date, 10)
        val expected = fixture.copy().use { it.convertedHearts(FavoriteKind.Track) }
        assertEquals(mapOf("older heart" to Later, "not listed any more" to Date, "only downloaded" to Date, "only played" to Date), expected)
        val app = fixture.startAgain(FailingWrites(fixture.driver, "INSERT INTO favorite_item"))
        assertFailsWith<StoppedUpgrade> { app.convert() }

        val listed = listOf("older heart", "removed later", "only downloaded", "only played")
        repeat(2) { app.libraryIndex.upsertLibraryTracks("b", listed.map { testTrack(it, null) }) }
        app.libraryIndex.replaceArtistPopularTracks("b", ArtistId("artist"), "charts", emptyList(), mapOf("1" to testTrack("only played", null)), 1)
        app.libraryIndex.pruneLibraryTracks("b", listed.map(::TrackId).toSet())
        assertEquals("T", app.libraryIndex.libraryTracksForArtistName("b", "A", 10).first { it.id.value == "older heart" }.title)

        fixture.startAgain().convert()
        assertEquals(expected, fixture.hearts(FavoriteKind.Track))
        fixture.startAgain().libraryIndex.pruneLibraryTracks("b", listed.map(::TrackId).toSet())
        assertEquals(0L, fixture.driver.queryLong("SELECT COUNT(*) FROM library_track WHERE remote_track_id = 'not listed any more'"))
    }

    /** Playback asks for the file, so it must not have to convert first. */
    @Test fun theRowOfALostDownloadStaysUntilItsHeartIsConverted() = withUpgraded { fixture ->
        fixture.download("track", Date, 10)
        fixture.failToConvert()
        val app = fixture.startAgain(downloadedFileExists = { false })
        fun rows() = fixture.driver.queryLong("SELECT COUNT(*) FROM downloaded_audio WHERE source_id = 'b'")

        assertNull(runBlocking { fixture.audioStore(app).downloadedAudioFile("b", TrackId("track")) })
        assertEquals(1L, rows())

        app.convert()
        assertNull(runBlocking { fixture.audioStore(app).downloadedAudioFile("b", TrackId("track")) })
        assertEquals(0L, rows())
        assertEquals(mapOf("track" to Date), fixture.hearts(FavoriteKind.Track))
    }

    /** The first connection sends what was not sent, and its rows go. */
    @Test fun aChangeThatIsSentBeforeTheConversionStillDecides() = withUpgraded { fixture ->
        listOf("removed", "removed and added", "kept").forEach { fixture.libraryTrack(it, Date, 10) }
        fixture.unsent("track_favorite", "removed", 0, 50)
        fixture.unsent("track_favorite", "added", 1, 60)
        fixture.unsent("track_favorite", "removed and added", 0, 70)
        fixture.unsent("track_favorite", "removed and added", 1, 80)
        fixture.unsent("track_favorite", "added and removed", 1, 81)
        fixture.unsent("track_favorite", "added and removed", 0, 82)
        fixture.unsent("track_rating", "kept", 0, 90)

        runBlocking { fixture.catalog.pendingProviderActions.run { pendingProviderActions("b").forEach { deletePendingProviderAction(it.id) } } }
        fixture.convert()

        assertEquals(mapOf("added" to at(60), "removed and added" to at(80), "kept" to Date), fixture.hearts(FavoriteKind.Track))
    }

    /** The next start would take the old copy for the heart, because the change that says otherwise is gone. */
    @Test fun aRemovalTheServerAgreedToAfterAFailedConversionIsNotUndone() = withUpgraded { fixture ->
        listOf("removed", "kept").forEach { fixture.libraryTrack(it, Date, 10) }
        fixture.unsent("track_favorite", "removed", 0, 50)
        val app = fixture.startAgain(FailingWrites(fixture.driver, "INSERT INTO favorite_item"))
        assertFailsWith<StoppedUpgrade> { app.convert() }

        runBlocking {
            val change = app.pendingProviderActions.pendingProviderActions("b").single()
            app.pendingProviderActions.settlePendingProviderAction(change.id, ServerHeart("removed", null), 60)
        }
        fixture.startAgain().convert()

        assertEquals(mapOf("kept" to Date), fixture.hearts(FavoriteKind.Track))
    }

    /** On Android the app connects at the same moment, and writes on the main thread. */
    @Test fun othersCanWriteWhileTheHeartsAreRead() = withUpgraded { fixture ->
        // Large enough to be read in parts, which otherwise takes a transaction, and on Android with it the write lock.
        fixture.saveAlbumList((0 until 4_000).map { album("album-$it title title title title title", Date) }, refreshedAt = 900)
        val copies = listOf(
            "album_catalog_snapshot", "favorite_artist_activity", "library_track", "playback_history", "playback_session_queue",
            "playback_session", "offline_playlist_entry",
        )
        val read = mutableSetOf<String>()
        val watched = BeforeQueries(fixture.driver) { sql ->
            // Until the first hearts are saved. The lists come after them.
            if (fixture.driver.queryLong("SELECT COUNT(*) FROM favorite_item") == 0L) {
                copies.filter { Regex("FROM $it\\b") in sql }.forEach { table ->
                    assertNull(fixture.driver.currentTransaction(), "a transaction reads $table")
                    read += table
                    OneConnectionDriver(fixture.file).use { it.run("UPDATE media_source SET display_name = '$table' WHERE id = 'a'") }
                }
            }
        }

        fixture.startAgain(watched).convert()

        assertEquals(copies.toSet(), read)
        assertEquals(4_000, fixture.hearts(FavoriteKind.Album).size)
    }

    @Test fun aClearBetweenTheReadAndTheLockLosesNothingAndIsNotUndone() = withUpgraded { fixture ->
        fixture.libraryTrack("track", Date, 10)
        val expected = fixture.copy().use { it.convert(); it.heartsOfAll() }
        val clearing = BeforeFirstTransaction(fixture.driver) {
            runBlocking { listOf("a", "b").forEach { fixture.catalog.libraryIndex.clearLibraryData(it) } }
            assertEquals(expected, fixture.heartsOfAll())
            // What changes from here on is newer than what was read.
            fixture.driver.run("DELETE FROM favorite_item WHERE remote_id IN ('al9', 'track')")
        }

        fixture.startAgain(clearing).convert()

        assertTrue(clearing.hasRun)
        assertEquals(expected.map { it - listOf("al9", "track") }, fixture.heartsOfAll())
    }

    @Test fun aServerDeletedBetweenTheReadAndTheLockLeavesNothing() = withUpgraded { fixture ->
        val queries = NaviampStorageDatabase(fixture.driver).naviampStorageQueries
        val deleting = BeforeFirstTransaction(fixture.driver) {
            queries.transaction { fixture.driver.deleteSources(queries, listOf("a", "b"), certificates = null) { _, _ -> } }
        }

        fixture.startAgain(deleting).convert()

        assertTrue(deleting.hasRun)
        assertEquals(0L, fixture.driver.queryLong("SELECT (SELECT COUNT(*) FROM favorite_item) + (SELECT COUNT(*) FROM storage_conversion WHERE source_id <> '')"))
    }

    @Test fun aListThatIsBegunOverHasNothingOfTheStoppedTry() = withUpgraded { fixture ->
        fixture.saveAlbumList((0 until 450).map { album("album-$it") }, refreshedAt = 900)
        val failing = FailingWrites(fixture.driver, "INSERT INTO library_album").apply { isFailing = false }
        assertFailsWith<StoppedUpgrade> { fixture.startAgain(AfterFirstBatch(failing) { failing.isFailing = true }).convert() }
        assertEquals(200L, fixture.driver.queryLong("SELECT COUNT(*) FROM library_album WHERE source_id = 'b' AND in_catalog = 1"))

        fixture.saveAlbumList(listOf(album("later")), refreshedAt = 901)
        fixture.startAgain().convert()

        assertEquals(listOf("later"), fixture.albumsOfB().map { it.id.value })
        assertEquals(LibraryListState(1, 901, null), runBlocking { fixture.catalog.libraryLists.state(AlbumsOfB) })
    }

    @Test fun aWaitingCallContinuesWhatACancelledOneBegan() = withUpgraded { fixture ->
        val paused = PausingDriver(fixture.driver, "UPDATE library_catalog_state")
        val app = fixture.startAgain(paused, Dispatchers.Default)
        runBlocking(Dispatchers.Default) {
            withTimeout(20_000) {
                val conversion = launch { app.maintenance.convertSavedLibrary() }
                paused.awaitPause()
                val state = async { app.libraryLists.state(ArtistsOfB) }
                val cancelledWait = async { app.libraryLists.state(ArtistsOfA) }
                delay(50)
                conversion.cancel()
                cancelledWait.cancel()
                paused.goOn()
                assertEquals(LibraryListState(1, 21, null), state.await())
            }
        }
        assertEquals(0L, fixture.driver.queryLong("SELECT COUNT(*) FROM storage_conversion WHERE state <> 'done'"))
    }

    @Test fun aLibraryClearedDuringTheConversionStaysEmpty() = withUpgraded { fixture ->
        fixture.saveAlbumList((0 until 450).map { album("album-$it") }, refreshedAt = 900)
        val clearing = AfterFirstBatch(fixture.driver) {
            runBlocking { fixture.catalog.libraryIndex.clearLibraryData("b") }
        }

        fixture.startAgain(clearing).convert()

        assertTrue(clearing.hasRun)
        assertEquals(0L, fixture.driver.queryLong("SELECT COUNT(*) FROM library_album WHERE source_id = 'b'"))
        assertEquals(0L, fixture.driver.queryLong("SELECT COUNT(*) FROM library_catalog_state WHERE source_id = 'b'"))
    }

    /** Its old columns get hearts from servers too, and would bring back one that the user has removed since. */
    @Test fun aServerSavedAfterTheUpgradeIsNotConverted() = withUpgraded { fixture ->
        fixture.convert()
        fixture.driver.run("INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, salt, created_at_epoch_millis) VALUES ('c', 'navidrome', 'c', 'C', 'https://c.invalid', 'u', '', '', 1)")
        fixture.libraryTrack("track", Date, 10, source = "c")

        fixture.startAgain().convert()

        assertEquals(emptyMap(), fixture.hearts(FavoriteKind.Track, "c"))
    }

    @Test fun aDeletedServerIsNotConvertedWhenItIsSavedAgain() = withUpgraded { fixture ->
        runBlocking { fixture.catalog.serverData.deleteServer("b") }
        assertEquals(0L, fixture.driver.queryLong("SELECT COUNT(*) FROM storage_conversion WHERE source_id = 'b'"))
        assertEquals(2L, fixture.driver.queryLong("SELECT COUNT(*) FROM storage_conversion WHERE source_id = 'a'"))
        fixture.convert()
    }

    /** Or a failed one is tried again. */
    @Test fun otherFoldersBeforeTheConversionKeepTheHeartsAndShowNothingOld() = listOf(false, true).forEach { hasFailed ->
        withUpgraded { fixture ->
            fixture.saveAlbumList(listOf(album("only in the list", Date)), refreshedAt = 900)
            val expected = fixture.copy().use { it.convert(); it.heartsOfAll() }
            if (hasFailed) fixture.failToConvert()

            fixture.catalog.mediaSources.upsertProviderMediaSource(
                ProviderMediaSourceConnection("B", "https://b.example.test", "listener", "token", "salt", selectedMusicFolderIds = listOf("2")),
                cacheNamespace = "namespace-b", providerId = "navidrome", preferredSourceId = "b",
            )
            fixture.startAgain().convert()

            assertEquals(expected, fixture.heartsOfAll())
            val shown = fixture.catalog.libraryIndex.searchLibrary("b", "", 100, 0)
            assertEquals(emptyList(), shown.albums.map { it.title } + shown.artists.map { it.name })
            assertEquals(LibraryListState(2, 101, null), runBlocking { fixture.catalog.libraryLists.state(AlbumsOfA) })
        }
    }

    /** Connecting can change every ID and clear the library before the conversion has had its turn. */
    @Test fun newProviderIdsKeepTheHearts() = withUpgraded { fixture ->
        fixture.catalog.mediaSources.migrateProviderIdentities("a", "navidrome", 9) { "new-$it" }
        assertEquals(setOf("new-al1", "new-al9"), fixture.hearts(FavoriteKind.Album, "a").keys)

        fixture.convert()

        assertEquals(setOf("new-al1", "new-al9"), fixture.hearts(FavoriteKind.Album, "a").keys)
        assertEquals(setOf("new-ar2"), fixture.hearts(FavoriteKind.Artist, "a").keys)
        assertEquals(setOf("new-t1", "new-t2", "new-t4", "new-t5"), fixture.hearts(FavoriteKind.Track, "a").keys)
        assertNull(runBlocking { fixture.catalog.libraryLists.state(AlbumsOfA) })
    }
}

private class ConversionFixture(val file: Path) : AutoCloseable {
    val driver: SqlDriver = OneConnectionDriver(file)
    val catalog = startAgain()

    /** The stores as a start of the app makes them. */
    fun startAgain(
        driver: SqlDriver = this.driver,
        dispatcher: CoroutineDispatcher = InlineDispatcher,
        downloadedFileExists: (String) -> Boolean = { true },
    ) = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(dispatcher), PassthroughStorageCredentialProtector,
        { 1_000L }, "test.db", cachedAudioFileExists = { true }, downloadedAudioFileExists = downloadedFileExists,
        deleteKnownAudioCacheFile = { true }, deleteKnownDownloadFile = { true }, audioFolderAvailable = { true },
    )

    fun convert() = catalog.convert()

    /** Leaves everything as it was, as a full disk does. */
    fun failToConvert() {
        assertFailsWith<StoppedUpgrade> { startAgain(FailingWrites(driver, "INSERT INTO favorite_item")).convert() }
        assertTrue(heartsOfAll().all { it.isEmpty() })
    }

    fun heartsOfAll(): List<Map<String, String>> = listOf("a", "b").flatMap { source -> FavoriteKind.entries.map { hearts(it, source) } }

    fun copy() = ConversionFixture(Files.copy(file, file.resolveSibling("copy.db"), StandardCopyOption.REPLACE_EXISTING))

    fun hearts(kind: FavoriteKind, source: String = "b"): Map<String, String> = driver.savedHearts(source, kind)

    fun convertedHearts(kind: FavoriteKind): Map<String, String> {
        convert()
        return hearts(kind)
    }

    /** Without the hearts, which are read from their own table. */
    fun albumsOfB(order: LibraryAlbumSortOrder = LibraryAlbumSortOrder.Title): List<Album> =
        runBlocking { catalog.libraryLists.albums(AlbumsOfB, order, 0, 10_000).items }

    /** What the conversion may change, without the time it did so. */
    fun everything(): Map<String, List<List<String?>>> = readKeptData(driver).rows +
        ("storage_conversion" to driver.queryRows("SELECT name, source_id, state, cursor FROM storage_conversion ORDER BY 1, 2", 4))

    fun saveAlbumList(albums: List<Album>, refreshedAt: Long, key: String = AlbumsOfB.catalogKey) {
        driver.saveAlbumCatalog("b", key, Json.encodeToString(albums), refreshedAt)
    }

    fun libraryTrack(id: String, favoritedAt: String?, savedAt: Long, source: String = "b") = driver.run(
        "INSERT INTO library_track(source_id, remote_track_id, title, artist_name, search_title, search_artist_name, favorited_at_iso8601, " +
            "updated_at_epoch_millis) VALUES ('$source', '$id', 'T', 'A', 't', 'a', ${favoritedAt.sql()}, $savedAt)",
    )

    fun download(id: String, favoritedAt: String?, savedAt: Long, quality: String = "original") = driver.run(
        "INSERT INTO downloaded_audio(source_id, remote_track_id, quality_key, file_path, size_bytes, title, artist_name, favorited_at_iso8601, " +
            "downloaded_at_epoch_millis) VALUES ('b', '$id', '$quality', '/b/$id.$quality', 1, 'T', 'A', ${favoritedAt.sql()}, $savedAt)",
    )

    fun artistActivity(id: String, favoritedAt: String?, active: Int) = driver.run(
        "INSERT INTO favorite_artist_activity VALUES ('b', '$id', 'A', ${favoritedAt.sql()}, $active, NULL, 70)",
    )

    fun played(id: String, favoritedAt: String?, playedAt: Long) = driver.run(
        "INSERT INTO playback_history(source_id, remote_track_id, title, artist_name, favorited_at_iso8601, played_at_epoch_millis) " +
            "VALUES ('b', '$id', 'T', 'A', ${favoritedAt.sql()}, $playedAt)",
    )

    fun queue(tracks: List<Pair<String, String?>>, savedAt: Long) {
        driver.run("INSERT INTO playback_session_state(source_id, current_index, play_next_count, now_playing_open, updated_at_epoch_millis) VALUES ('b', 0, 0, 0, $savedAt)")
        tracks.forEachIndexed { index, (id, favoritedAt) ->
            driver.run("INSERT INTO playback_session_queue VALUES ('b', $index, '$id', '${payload(id, favoritedAt)}')")
        }
    }

    fun offlinePlaylist(tracks: List<Pair<String, String?>>, savedAt: Long) {
        driver.run("INSERT INTO offline_playlist(source_id, playlist_id, name, retention, saved_at_epoch_millis) VALUES ('b', 'p', 'P', 'Manual', $savedAt)")
        tracks.forEachIndexed { index, (id, favoritedAt) ->
            driver.run("INSERT INTO offline_playlist_entry VALUES ('b', 'p', $index, '$id', '${payload(id, favoritedAt)}')")
        }
    }

    fun unsent(type: String, id: String, value: Int?, createdAt: Long) = driver.run(
        "INSERT INTO pending_provider_action(source_id, action_type, entity_id, bool_value, created_at_epoch_millis) VALUES ('b', '$type', '$id', $value, $createdAt)",
    )

    override fun close() = driver.close()
}

private fun ConversionFixture.audioStore(app: StorageCoreRepositoryCatalog): StorageAudioStore {
    val bytes = AudioByteStoreService(notUsed<AudioByteStore>(), notUsed<SharedHttpClient>())
    return StorageAudioStore(
        NaviampStorageDatabase(driver).naviampStorageQueries, bytes, bytes, { 1_000L }, NaviampStorageExecutor(InlineDispatcher), app.fileJournal, 1L,
    )
}

private fun ConversionFixture.downloadStore(app: StorageCoreRepositoryCatalog): StorageAudioStore {
    val bytes = AudioByteStoreService(MemoryAudioByteStore("/b"), NoHttp)
    return StorageAudioStore(
        NaviampStorageDatabase(driver).naviampStorageQueries, bytes, bytes, { 1_000L }, NaviampStorageExecutor(InlineDispatcher), app.fileJournal, 1L,
    )
}

private fun testTrack(id: String, favoritedAt: String?) = Track(
    id = TrackId(id), title = "T", artistName = "A", albumTitle = null, durationSeconds = 60, coverArtId = null, audioInfo = null,
    replayGain = null, favoritedAtIso8601 = favoritedAt,
)

private inline fun <reified T : Any> notUsed(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("${method.name} is not used here") } as T

private fun StorageCoreRepositoryCatalog.convert() = runBlocking { maintenance.convertSavedLibrary() }

private fun SqlDriver.run(sql: String) { execute(null, sql, 0) }

private fun String?.sql() = this?.let { "'$it'" } ?: "NULL"

private fun payload(id: String, favoritedAt: String?) =
    """{"id":"$id","title":"T","artistName":"A","favoritedAtIso8601":${favoritedAt?.let { "\"$it\"" }}}"""

private fun album(id: String, favoritedAt: String? = null) = Album(AlbumId(id), id, "Artist", null, null, favoritedAtIso8601 = favoritedAt)

private fun at(epochMillis: Long) = kotlin.time.Instant.fromEpochMilliseconds(epochMillis).toString()

private fun withUpgraded(release: ReleaseSchema = ReleaseSchema.V2_13_3, test: (ConversionFixture) -> Unit) = withTempDatabase { file ->
    Files.write(file, upgradedDatabases.getOrPut(release) { upgradedDatabase(release) })
    ConversionFixture(file).use(test)
}

private val upgradedDatabases = mutableMapOf<ReleaseSchema, ByteArray>()

private fun upgradedDatabase(release: ReleaseSchema): ByteArray {
    lateinit var bytes: ByteArray
    withTempDatabase { file ->
        createReleaseDatabase(file, release)
        openRaw(file).use(::initializeNaviampStorageDatabase)
        bytes = Files.readAllBytes(file)
    }
    return bytes
}

/** Stops once right before the first statement that starts with [statement], until [goOn]. */
private class PausingDriver(private val delegate: SqlDriver, private val statement: String) : SqlDriver by delegate {
    private val reached = CountDownLatch(1)
    private val released = CountDownLatch(1)

    fun awaitPause() = assertTrue(reached.await(20, TimeUnit.SECONDS))
    fun goOn() = released.countDown()

    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
        if (sql.startsWith(statement) && reached.count > 0) {
            reached.countDown()
            released.await(20, TimeUnit.SECONDS)
        }
        return delegate.execute(identifier, sql, parameters, binders)
    }
}

/** Counts statements and queries as [FailingDriver] does, and notes which take the write lock. */
private class TransactionPositions(private val delegate: SqlDriver) : SqlDriver by delegate {
    var count = 0
    val locks = mutableListOf<Int>()

    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
        count++
        if (sql.startsWith("DELETE FROM pending_file WHERE 0")) locks += count
        return delegate.execute(identifier, sql, parameters, binders)
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        count++
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }
}

/** Runs [change] once, after the transaction that saved the first batch of a list. */
private class AfterFirstBatch(private val delegate: SqlDriver, private val change: () -> Unit) : SqlDriver by delegate {
    var hasRun = false

    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
        if (!hasRun && sql.startsWith("UPDATE library_catalog_state") && "item_count + " in sql) {
            hasRun = true
            delegate.currentTransaction()!!.afterCommit(change)
        }
        return delegate.execute(identifier, sql, parameters, binders)
    }
}

/** Runs [look] before every query. */
private class BeforeQueries(private val delegate: SqlDriver, private val look: (sql: String) -> Unit) : SqlDriver by delegate {
    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        look(sql)
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }
}

/** Runs [change] once, before the first transaction begins: a server's hearts are read by then, but not saved. */
private class BeforeFirstTransaction(private val delegate: SqlDriver, private val change: () -> Unit) : SqlDriver by delegate {
    var hasRun = false

    override fun newTransaction(): QueryResult<Transacter.Transaction> {
        if (!hasRun) {
            hasRun = true
            change()
        }
        return delegate.newTransaction()
    }
}

/** While [isFailing], every statement that starts with [statement] fails. */
private class FailingWrites(private val delegate: SqlDriver, private val statement: String) : SqlDriver by delegate {
    var isFailing = true

    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
        if (isFailing && sql.startsWith(statement)) throw StoppedUpgrade(sql)
        return delegate.execute(identifier, sql, parameters, binders)
    }
}

private val AlbumsOfA = LibraryListScope("a", LibraryListKind.Albums, "9:navidrome11:namespace-a8:folder-1")
private val ArtistsOfA = AlbumsOfA.copy(kind = LibraryListKind.Artists)
private val AlbumsOfB = LibraryListScope("b", LibraryListKind.Albums, "9:navidrome11:namespace-b")
private val ArtistsOfB = AlbumsOfB.copy(kind = LibraryListKind.Artists)
private const val Date = "2026-06-06T00:00:00Z"
private const val Later = "2026-07-07T00:00:00Z"
