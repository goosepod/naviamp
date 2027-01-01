package app.naviamp.storage

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.Properties
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class StorageLeftoverCleanupTest {
    @Test fun removesResponsesOfPreviouslyDeletedServersAndPreservesOtherNamespaces() = withLeftovers { fixture ->
        // A separate account or folder can still be saved on the same server.
        val saved = "navidrome:https://server.invalid:user:folders=2"
        fixture.driver.run("UPDATE media_source SET cache_namespace = '$saved' WHERE id = 'b'")
        val queries = NaviampStorageDatabase(fixture.driver).naviampStorageQueries
        val responses = StorageProviderResponseStore(queries)
        val deleted = listOf("navidrome:https://server.invalid:user:folders=1", "jellyfin:HTTP://old.invalid:user")
        val kept = listOf(saved, "navidrome", "jellyfin")
        (deleted + kept).forEach { namespace ->
            responses.upsertResponse(namespace, namespace, "playlist", "1", "{}", 1, 1)
        }

        fixture.cleanUp()

        assertEquals(kept.sorted(), fixture.driver.queryRows("SELECT cache_key FROM cached_response ORDER BY 1", 1)
            .mapNotNull { it.single() }.filter { it in deleted || it in kept })
        assertTrue(fixture.isDone())
    }

    @Test fun removesEveryRowOfADeletedServer() = withLeftovers { fixture ->
        val kept = fixture.driver.rowsWithoutSource("a")
        assertTrue(kept.getValue("downloaded_audio").isNotEmpty())

        fixture.cleanUp()

        assertEquals(emptyList(), fixture.driver.orphans())
        assertEquals(kept, fixture.driver.rowsWithoutSource("a"))
        assertEquals(emptyMap(), fixture.driver.tablesWithSource().associateWith { table ->
            fixture.driver.queryLong("SELECT COUNT(*) FROM $table WHERE source_id = 'a'")
        }.filterValues { it > 0 })
        assertEquals(setOf("/downloads/b.flac", "/cache/b.flac"), fixture.files.present)
        assertEquals(emptyList(), fixture.journaledPaths())
    }

    @Test fun removesChildrenWhoseParentIsGone() = withLeftovers { fixture ->
        fixture.cleanUp()
        fixture.reopenWithoutForeignKeys { driver ->
            driver.run("DELETE FROM storage_conversion")
            driver.run("INSERT INTO library_track_artist_credit VALUES ('b', 'gone', 'x', 'X')")
            driver.run("INSERT INTO offline_playlist_entry VALUES ('b', 'gone', 0, 't', '{}')")
        }
        val kept = fixture.driver.queryRows("SELECT remote_track_id FROM library_track_artist_credit WHERE remote_track_id <> 'gone'", 1)

        fixture.cleanUp()

        assertEquals(emptyList(), fixture.driver.orphans())
        assertEquals(kept, fixture.driver.queryRows("SELECT remote_track_id FROM library_track_artist_credit", 1))
        assertEquals(0L, fixture.driver.queryLong("SELECT COUNT(*) FROM offline_playlist_entry WHERE playlist_id = 'gone'"))
    }

    /** Installing the genre list again without foreign keys leaves matches to genres it no longer has. */
    @Test fun aSavedServersGenreKeepsItsRowWhenItsMatchIsGone() = withLeftovers { fixture ->
        fixture.reopenWithoutForeignKeys { driver ->
            driver.run("INSERT INTO library_genre_inventory VALUES ('b', 'Rock', 'rock', 'gone', 'Exact')")
        }

        fixture.cleanUp()

        assertEquals(emptyList(), fixture.driver.orphans())
        assertEquals(
            listOf(listOf("Rock", null)),
            fixture.driver.queryRows("SELECT source_name, matched_genre_id FROM library_genre_inventory WHERE normalized_name = 'rock'", 2),
        )
    }

    @Test fun keepsAFileAnotherRowUses() = withLeftovers { fixture ->
        fixture.driver.run("UPDATE downloaded_audio SET file_path = '/downloads/a.flac' WHERE source_id = 'b'")
        fixture.driver.run("UPDATE cached_audio SET file_path = '/cache/a.flac' WHERE source_id = 'b'")

        fixture.cleanUp()

        assertEquals(emptyList(), fixture.driver.orphans())
        assertTrue(fixture.files.present.containsAll(listOf("/downloads/a.flac", "/cache/a.flac")))
        assertEquals(emptyList(), fixture.files.deleted.filter { "/a.flac" in it })
        assertEquals(emptyList(), fixture.journaledPaths())
    }

    @Test fun retriesAFileItCouldNotDeleteOnTheNextStart() = withLeftovers { fixture ->
        fixture.files.locked += "/downloads/a.flac"

        fixture.cleanUp()

        assertEquals(emptyList(), fixture.driver.orphans())
        assertEquals(listOf("/downloads/a.flac"), fixture.journaledPaths())
        assertTrue(fixture.isDone())

        // Nothing else runs in the later start: it neither caches nor downloads.
        fixture.files.locked.clear()
        fixture.cleanUp()
        assertTrue("/downloads/a.flac" !in fixture.files.present)
        assertEquals(emptyList(), fixture.journaledPaths())
    }

    /** Playback may still read a file this session replaced, whichever of the two settled the earlier ones. */
    @Test fun aStartSettlesOnceWhetherTheCleanupOrAnAudioWriteComesFirst() = withLeftovers { original ->
        listOf(true, false).forEach { cleanupFirst ->
            original.copy().use { fixture ->
                fixture.keepFromAnEarlierStart("/cache/kept.flac")
                val journal = fixture.journal()

                if (cleanupFirst) fixture.cleanUp(journal = journal) else fixture.replaceCachedAudio(journal, "/cache/first.flac")
                assertTrue("/cache/kept.flac" !in fixture.files.present, "cleanup first: $cleanupFirst")
                fixture.replaceCachedAudio(journal, "/cache/replaced.flac")
                fixture.cleanUp(journal = journal)
                fixture.replaceCachedAudio(journal, "/cache/last.flac")

                val replaced = listOfNotNull("/cache/first.flac".takeUnless { cleanupFirst }, "/cache/last.flac", "/cache/replaced.flac")
                assertEquals<List<String?>>(replaced, fixture.journaledPaths(), "cleanup first: $cleanupFirst")
                assertTrue(fixture.files.present.containsAll(replaced), "cleanup first: $cleanupFirst")
            }
        }
    }

    @Test fun aStartSettlesOnceWhenTheCleanupAndAnAudioWriteRace() = withLeftovers { original ->
        val replaced = (1..5).map { "/cache/replaced$it.flac" }
        repeat(20) { round ->
            original.copy().use { fixture ->
                fixture.keepFromAnEarlierStart("/cache/kept.flac")
                openRaw(fixture.file).use { driver ->
                    val journal = fixture.journal(driver)
                    val executor = NaviampStorageExecutor(Dispatchers.Default)
                    runBlocking(Dispatchers.Default) {
                        val work = listOf<suspend () -> Unit>(
                            { fixture.cleanup(driver, journal, executor).run() },
                            { replaced.forEach { fixture.replaceCachedAudio(journal, it, executor) } },
                        )
                        (if (round % 2 == 0) work else work.reversed()).forEach { launch { it() } }
                    }
                }
                assertEquals(1, fixture.files.deleted.count { it == "/cache/kept.flac" }, "round $round")
                assertTrue(fixture.files.present.containsAll(replaced), "round $round")
                assertEquals<List<String?>>(replaced, fixture.journaledPaths(), "round $round")
                assertTrue(fixture.isDone())
            }
        }
    }

    @Test fun aCleanupCancelledBeforeItRanLeavesTheKeptFilesToTheFirstAudioWrite() = withLeftovers { fixture ->
        fixture.keepFromAnEarlierStart("/cache/kept.flac")
        val journal = fixture.journal()
        runBlocking {
            launch {
                cancel()
                fixture.cleanup(fixture.driver, journal).run()
            }.join()
        }
        assertTrue("/cache/kept.flac" in fixture.files.present)

        fixture.replaceCachedAudio(journal, "/cache/replaced.flac")

        assertTrue("/cache/kept.flac" !in fixture.files.present)
        assertEquals(listOf<String?>("/cache/replaced.flac"), fixture.journaledPaths())
    }

    @Test fun aPassStoppedPartwayIsFinishedByTheFirstAudioWrite() = withLeftovers { fixture ->
        val kept = (0..FilesPerWrite).map { "/cache/kept$it.flac" }
        kept.forEach(fixture::keepFromAnEarlierStart)
        val journal = fixture.journal()
        runBlocking {
            launch {
                fixture.files.afterDelete = { cancel() }
                fixture.cleanup(fixture.driver, journal).run()
            }.join()
        }
        assertEquals(1, fixture.journaledPaths().size)
        assertEquals(1, (fixture.files.present intersect kept.toSet()).size)

        fixture.files.afterDelete = {}
        fixture.replaceCachedAudio(journal, "/cache/replaced.flac")

        assertEquals(emptySet(), fixture.files.present intersect kept.toSet())
        assertEquals(listOf<String?>("/cache/replaced.flac"), fixture.journaledPaths())
    }

    /** With one write for all of them, playback would wait for the last file. */
    @Test fun otherWritesGetATurnBetweenTheKeptFiles() = withLeftovers { fixture ->
        val kept = (1..3 * FilesPerWrite).map { "/cache/kept$it.flac" }
        kept.forEach(fixture::keepFromAnEarlierStart)
        val executor = NaviampStorageExecutor(Dispatchers.Default)
        val leftAtTheOtherWrite = mutableListOf<Int>()
        runBlocking {
            fixture.files.afterDelete = {
                launch(start = CoroutineStart.UNDISPATCHED) {
                    executor.write { leftAtTheOtherWrite += (fixture.files.present intersect kept.toSet()).size }
                }
            }
            fixture.journal().settleAll(executor)
        }
        assertTrue(leftAtTheOtherWrite.any { it > 0 }, "$leftAtTheOtherWrite")
        assertEquals(emptySet(), fixture.files.present intersect kept.toSet())
    }

    @Test fun aFileThatCannotBeCheckedDoesNotKeepTheOthers() = withLeftovers { fixture ->
        fixture.keepFromAnEarlierStart("/cache/broken.flac")
        fixture.keepFromAnEarlierStart("/cache/kept.flac")
        fixture.files.broken += "/cache/broken.flac"

        fixture.settleAsANewStart()

        assertEquals(listOf<String?>("/cache/broken.flac"), fixture.journaledPaths())
        assertTrue("/cache/kept.flac" !in fixture.files.present)
    }

    @Test fun stopsWhenAPassChangesNothing() = withLeftovers { fixture ->
        val unchanging = IgnoringDeletes(fixture.driver)

        assertFailsWith<IllegalStateException> { fixture.cleanUp(unchanging) }

        assertEquals(2, unchanging.checks)
        assertFalse(fixture.isDone())
    }

    /** A store that still writes beside the executor holds the lock for a while. */
    @Test fun aBatchWaitsForAnotherConnectionsWrite() = withLeftovers { fixture ->
        fixture.driver.queryRows("PRAGMA journal_mode = WAL", 1)
        // Only a batch whose rows own files reads before it writes.
        fixture.reopenWithoutForeignKeys { driver ->
            (driver.tablesWithSource() - "cached_audio").forEach { driver.run("DELETE FROM $it WHERE source_id = 'a'") }
        }
        lateinit var other: CompletableFuture<Void>
        val busy = AfterForeignKeyCheck(fixture.driver) { other = fixture.writeForAWhileFromAnotherConnection() }

        fixture.cleanUp(busy)

        other.get(20, TimeUnit.SECONDS)
        assertEquals(emptyList(), fixture.driver.orphans())
        assertEquals(emptyList(), fixture.journaledPaths())
    }

    @Test fun settlingFilesWaitsForAnotherConnectionsWrite() = withLeftovers { fixture ->
        fixture.driver.queryRows("PRAGMA journal_mode = WAL", 1)
        fixture.keepFromAnEarlierStart("/cache/kept.flac")
        val other = fixture.writeForAWhileFromAnotherConnection()

        fixture.settleAsANewStart()

        other.get(20, TimeUnit.SECONDS)
        assertTrue("/cache/kept.flac" !in fixture.files.present)
        assertEquals(emptyList(), fixture.journaledPaths())
    }

    @Test fun triesABatchAgainAfterAPassingDatabaseError() = withLeftovers { fixture ->
        val interrupted = BeforeDelete(fixture.driver, "cached_audio", times = 2) { throw SQLException("disk I/O error") }

        fixture.cleanUp(interrupted)

        assertEquals(3, interrupted.attempts)
        assertEquals(emptyList(), fixture.driver.orphans())
        assertTrue("/cache/a.flac" !in fixture.files.present)
        assertEquals(emptyList(), fixture.journaledPaths())
    }

    @Test fun givesUpABatchThatAlwaysFails() = withLeftovers { fixture ->
        val interrupted = BeforeDelete(fixture.driver, "cached_audio", times = Int.MAX_VALUE) { throw SQLException("disk I/O error") }

        assertFailsWith<SQLException> { fixture.cleanUp(interrupted) }

        assertEquals(3, interrupted.attempts)
        assertTrue("/cache/a.flac" in fixture.files.present)
        assertFalse(fixture.isDone())
        fixture.cleanUp()
        assertEquals(emptyList(), fixture.driver.orphans())
    }

    @Test fun keepsPathsWhileTheDownloadFolderIsMissing() = withLeftovers { fixture ->
        fixture.files.unavailable += DownloadStoreKind

        fixture.cleanUp()

        assertEquals(emptyList(), fixture.driver.orphans())
        assertEquals(setOf("/downloads/a.flac", "/fixture/t1.flac", "/fixture/t2.flac"), fixture.journaledPaths().toSet())
        assertTrue("/cache/a.flac" !in fixture.files.present)
        assertTrue(fixture.isDone())

        // A start without the drive changes nothing.
        fixture.settleAsANewStart()
        assertEquals(3, fixture.journaledPaths().size)

        fixture.files.unavailable.clear()
        fixture.settleAsANewStart()
        assertEquals(setOf("/downloads/b.flac", "/cache/b.flac"), fixture.files.present)
        assertEquals(emptyList(), fixture.journaledPaths())
    }

    @Test fun aServerSavedAgainAfterTheCheckKeepsItsRowsAndFiles() = withLeftovers { fixture ->
        val rows = fixture.driver.tablesWithSource().associateWith { fixture.driver.rowsOf(it) }
        val files = fixture.files.present.toSet()
        val savingAgain = AfterForeignKeyCheck(fixture.driver) { fixture.saveServerAgain() }

        fixture.cleanUp(savingAgain)

        assertEquals(rows, fixture.driver.tablesWithSource().associateWith { fixture.driver.rowsOf(it) })
        assertEquals(files, fixture.files.present)
        assertEquals(emptyList(), fixture.journaledPaths())
        assertTrue(fixture.isDone())
    }

    /** Playback may still read a file that this session replaced; only the next start may delete it. */
    @Test fun leavesWhatThisSessionRecordedAlone() = withLeftovers { fixture ->
        fixture.files.present += "/cache/replaced.flac"
        val journal = fixture.journal()
        journal.record("/cache/replaced.flac", CacheStoreKind)
        journal.record("/cache/a.flac", CacheStoreKind)

        fixture.cleanUp(journal = journal)

        assertEquals(setOf("/cache/a.flac", "/cache/replaced.flac"), fixture.journaledPaths().toSet())
        assertTrue(fixture.files.present.containsAll(listOf("/cache/a.flac", "/cache/replaced.flac")))
    }

    @Test fun resumesAfterBeingStopped() = withLeftovers { original ->
        val kept = original.driver.rowsWithoutSource("a")
        var stop = 1
        while (true) {
            val stopped = original.copy().use { fixture ->
                val failure = runCatching {
                    fixture.cleanUp(FailingDriver(fixture.driver, stop, onlyInTransaction = false))
                }.exceptionOrNull()
                failure?.let { assertIs<StoppedUpgrade>(it, "stop $stop: $it") }

                // Every file still on disk is one a row uses or one the journal remembers.
                val known = fixture.driver.queryRows("SELECT file_path FROM downloaded_audio UNION SELECT file_path FROM cached_audio " +
                    "UNION SELECT file_path FROM pending_file", 1).map { it.single() }
                assertEquals(emptySet(), fixture.files.present - known.toSet(), "stop $stop")

                fixture.cleanUp()
                assertEquals(emptyList(), fixture.driver.orphans(), "stop $stop")
                assertEquals(kept, fixture.driver.rowsWithoutSource("a"), "stop $stop")
                assertEquals(setOf("/downloads/b.flac", "/cache/b.flac"), fixture.files.present, "stop $stop")
                assertEquals(emptyList(), fixture.journaledPaths(), "stop $stop")
                failure != null
            }
            if (!stopped) break
            stop++
        }
        assertTrue(stop > 50, "stopped only $stop times")
    }

    @Test fun doesNothingTheSecondTime() = withLeftovers { fixture ->
        fixture.cleanUp()
        val second = FailingDriver(fixture.driver, failAtStatement = 0, onlyInTransaction = false)

        fixture.cleanUp(second)

        assertEquals(emptyList(), second.completed)
        // Whether files wait to be deleted, and whether the cleanup is done.
        assertEquals(2, second.queried.size, second.queried.toString())
    }

    @Test fun removesMoreRowsThanFitInOneTransaction() = withLeftovers { fixture ->
        fixture.reopenWithoutForeignKeys { driver ->
            driver.run("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 1201) " +
                "INSERT INTO keep_downloaded_managed_track SELECT 'a', 'many-' || i FROM n")
        }
        val counting = FailingDriver(fixture.driver, failAtStatement = 0, onlyInTransaction = false)

        fixture.cleanUp(counting)

        assertEquals(emptyList(), fixture.driver.orphans())
        assertEquals(3, counting.completed.count { it.startsWith("DELETE FROM \"keep_downloaded_managed_track\"") })
    }

    /** `foreign_key_check` cannot say which row of a WITHOUT ROWID table it means. */
    @Test fun everyTableHasRowIdsAndARuleForAMissingParent() = withTempDatabase { file ->
        openRaw(file).use { driver ->
            initializeNaviampStorageDatabase(driver)
            assertEquals(
                emptyList(),
                driver.queryRows("SELECT name FROM sqlite_master WHERE type = 'table' AND sql LIKE '%WITHOUT%ROWID%'", 1),
            )
            val references = driver.queryRows("SELECT name FROM sqlite_master WHERE type = 'table'", 1)
                .flatMap { (table) -> driver.queryRows("PRAGMA foreign_key_list($table)", 7).map { listOf(table, it[2], it[6]) } }
            assertEquals(setOf<String?>("CASCADE", "SET NULL"), references.map { it[2] }.toSet())
            // Their files are recorded only when they are deleted themselves, not when a parent's deletion cascades.
            listOf("cached_audio", "downloaded_audio").forEach { table ->
                assertEquals(listOf<String?>("media_source"), references.filter { it[0] == table }.map { it[1] })
            }
        }
    }
}

/** The audio folders of a computer. */
private class FakeAudioFiles(val present: MutableSet<String> = mutableSetOf()) {
    val locked = mutableSetOf<String>()
    val broken = mutableSetOf<String>()
    val unavailable = mutableSetOf<String>()
    val deleted = mutableListOf<String>()
    var afterDelete = {}

    fun exists(kind: String, path: String): Boolean {
        require(path !in broken) { "Not a path: $path" }
        return kind !in unavailable && path in present
    }

    fun delete(path: String): Boolean {
        if (path in locked) return false
        deleted += path
        present -= path
        afterDelete()
        return true
    }
}

private class LeftoverFixture(val file: Path, val files: FakeAudioFiles) : AutoCloseable {
    val driver: SqlDriver = OneConnectionDriver(file)

    /** The journal as a new start of the app creates it. */
    fun journal(driver: SqlDriver = this.driver) = StorageFileJournal(
        queries = NaviampStorageDatabase(driver).naviampStorageQueries,
        cachedAudioFileExists = { files.exists(CacheStoreKind, it) },
        downloadedAudioFileExists = { files.exists(DownloadStoreKind, it) },
        deleteKnownAudioCacheFile = files::delete,
        deleteKnownDownloadFile = files::delete,
        folderAvailable = { (if (it.startsWith("/cache/")) CacheStoreKind else DownloadStoreKind) !in files.unavailable },
        nowEpochMillis = { 1L },
    )

    fun cleanup(
        driver: SqlDriver,
        journal: StorageFileJournal,
        executor: NaviampStorageExecutor = NaviampStorageExecutor(InlineDispatcher),
    ) = StorageLeftoverCleanup(NaviampStorageDatabase(driver).naviampStorageQueries, driver, executor, journal, { 1L })

    fun cleanUp(driver: SqlDriver = this.driver, journal: StorageFileJournal = journal(driver)) =
        runBlocking { cleanup(driver, journal).run() }

    fun settleAsANewStart() = runBlocking { journal().settleAll(NaviampStorageExecutor(InlineDispatcher)) }

    fun keepFromAnEarlierStart(path: String) {
        files.present += path
        journal().record(path, CacheStoreKind)
    }

    /** What the audio store does with its journal when it caches a track again. */
    suspend fun replaceCachedAudio(journal: StorageFileJournal, path: String, executor: NaviampStorageExecutor) {
        journal.settleAll(executor)
        executor.write {
            files.present += path
            journal.record(path, CacheStoreKind)
        }
    }

    fun replaceCachedAudio(journal: StorageFileJournal, path: String) =
        runBlocking { replaceCachedAudio(journal, path, NaviampStorageExecutor(InlineDispatcher)) }

    /** Has the write lock when this returns, and commits half a second later. */
    fun writeForAWhileFromAnotherConnection(): CompletableFuture<Void> {
        val connection = DriverManager.getConnection("jdbc:sqlite:$file")
        fun run(sql: String) = connection.createStatement().use { it.execute(sql) }
        run("BEGIN IMMEDIATE")
        run("UPDATE media_source SET created_at_epoch_millis = created_at_epoch_millis + 1")
        return CompletableFuture.runAsync({ connection.use { run("COMMIT") } }, CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS))
    }

    fun journaledPaths(): List<String?> = driver.queryRows("SELECT file_path FROM pending_file ORDER BY 1", 1).map { it.single() }

    fun isDone() = driver.queryLong("SELECT COUNT(*) FROM storage_conversion WHERE name = 'leftovers' AND state = 'done'") == 1L

    fun saveServerAgain() = driver.run("INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, " +
        "token, salt, created_at_epoch_millis) VALUES ('a', 'navidrome', 'again', 'A', 'https://a.invalid', 'u', '', '', 1)")

    fun reopenWithoutForeignKeys(change: (SqlDriver) -> Unit) = openRaw(file).use(change)

    fun copy() = LeftoverFixture(
        Files.copy(file, file.resolveSibling("copy.db"), StandardCopyOption.REPLACE_EXISTING),
        FakeAudioFiles(files.present.toMutableSet()),
    )

    override fun close() = driver.close()
}

/** With foreign keys, as the desktop opens it. One connection and no waiting for the disk keep the many stops quick. */
internal class OneConnectionDriver(file: Path) : JdbcDriver() {
    private val connection = DriverManager.getConnection("jdbc:sqlite:$file", Properties().apply {
        setProperty("foreign_keys", "true")
        setProperty("synchronous", "OFF")
    })

    override fun getConnection(): Connection = connection
    override fun closeConnection(connection: Connection) = Unit
    override fun close() = connection.close()
    override fun Connection.beginTransaction() { autoCommit = false }
    override fun Connection.endTransaction() { autoCommit = true }
    override fun Connection.rollbackTransaction() { rollback(); autoCommit = true }
    override fun addListener(vararg queryKeys: String, listener: Query.Listener) = Unit
    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) = Unit
    override fun notifyListeners(vararg queryKeys: String) = Unit
}

private fun withLeftovers(test: (LeftoverFixture) -> Unit) = withTempDatabase { file ->
    Files.write(file, databaseWithLeftovers)
    val present = listOf("/downloads/a.flac", "/downloads/b.flac", "/cache/a.flac", "/cache/b.flac", "/fixture/t1.flac", "/fixture/t2.flac")
    LeftoverFixture(file, FakeAudioFiles(present.toMutableSet())).use(test)
}

/** Server `a` deleted without foreign keys, so that every table still holds its rows; server `b` still saved. */
private val databaseWithLeftovers: ByteArray by lazy {
    lateinit var bytes: ByteArray
    withTempDatabase { file ->
        createDatabaseWithLeftovers(file)
        bytes = Files.readAllBytes(file)
    }
    bytes
}

private fun createDatabaseWithLeftovers(file: Path) {
    createReleaseDatabase(file, ReleaseSchema.V2_13_3)
    openRaw(file).use { driver ->
        upgradeNaviampStorage(driver)
        driver.tablesWithSource().forEach { table ->
            listOf("a", "b").forEach { source -> driver.addRow(table, source) }
        }
        listOf("downloaded_audio" to "/downloads", "cached_audio" to "/cache").forEach { (table, folder) ->
            listOf("a", "b").forEach { source ->
                driver.run("UPDATE $table SET file_path = '$folder/$source.flac' WHERE source_id = '$source' AND remote_track_id = '$source'")
            }
        }
        driver.run("DELETE FROM media_source WHERE id = 'a'")
        driver.tablesWithSource().forEach { table ->
            assertTrue(driver.queryLong("SELECT COUNT(*) FROM $table WHERE source_id = 'a'") > 0, table)
        }
        assertEquals(emptyList(), driver.orphans().filterNot { (table, row) ->
            driver.queryLong("SELECT COUNT(*) FROM $table WHERE rowid = $row AND source_id = 'a'") == 1L
        })
    }
}

/** Fills every required column, with the source as text, so that rows of one source refer to each other. */
private fun SqlDriver.addRow(table: String, source: String) {
    val required = queryRows("PRAGMA table_info($table)", 6)
        .filter { (_, name, _, notNull, default) -> notNull == "1" && default == null && !(table == "pending_provider_action" && name == "id") }
    run("INSERT OR IGNORE INTO $table(${required.joinToString { it[1]!! }}) VALUES (${
        required.joinToString { (_, _, type) -> if (type == "TEXT") "'$source'" else "1" }
    })")
}

private fun SqlDriver.run(sql: String) { execute(null, sql, 0) }

private fun SqlDriver.orphans(): List<List<String?>> = queryRows("PRAGMA foreign_key_check", 4)

private fun SqlDriver.tables(): List<String> =
    queryRows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name", 1).map { it.single()!! }

private fun SqlDriver.columns(table: String): List<String> = queryRows("PRAGMA table_info($table)", 2).map { it[1]!! }

/** Tables whose rows belong to a server. */
private fun SqlDriver.tablesWithSource(): List<String> = tables().filter { "source_id" in columns(it) && it != "storage_conversion" }

private fun SqlDriver.rowsOf(table: String, where: String = "1"): List<List<String?>> =
    queryRows("SELECT * FROM $table WHERE $where ORDER BY rowid", columns(table).size)

/** Everything that does not belong to [source], except what the cleanup itself keeps. */
private fun SqlDriver.rowsWithoutSource(source: String): Map<String, List<List<String?>>> =
    (tables() - setOf("storage_conversion", "pending_file")).associateWith { table ->
        rowsOf(table, if ("source_id" in columns(table)) "source_id <> '$source'" else "1")
    }

/** Rows this driver is told to delete stay. */
private class IgnoringDeletes(private val delegate: SqlDriver) : SqlDriver by delegate {
    var checks = 0

    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> =
        if (sql.startsWith("DELETE FROM \"")) QueryResult.Value(0L) else delegate.execute(identifier, sql, parameters, binders)

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        if (sql == "PRAGMA foreign_key_check" && ++checks > 5) throw AssertionError("Checks without end")
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }
}

/** Runs [change] right before each of the first [times] deletions from [table]. */
private class BeforeDelete(
    private val delegate: SqlDriver,
    private val table: String,
    private val times: Int,
    private val change: () -> Unit,
) : SqlDriver by delegate {
    var attempts = 0

    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
        if (sql.startsWith("DELETE FROM \"$table\"") && ++attempts <= times) change()
        return delegate.execute(identifier, sql, parameters, binders)
    }
}

/** Runs [change] once, right after the first check for rows without a parent. */
private class AfterForeignKeyCheck(private val delegate: SqlDriver, private val change: () -> Unit) : SqlDriver by delegate {
    private var changed = false

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> = delegate.executeQuery(identifier, sql, mapper, parameters, binders).also {
        if (sql == "PRAGMA foreign_key_check" && !changed) {
            changed = true
            change()
        }
    }
}
