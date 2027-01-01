package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.provider.PendingActionAlbumFavorite
import app.naviamp.domain.provider.PendingActionArtistFavorite
import app.naviamp.domain.provider.PendingActionTrackFavorite
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class StorageFavoriteStoreTest {
    // In memory, so every statement shares the one connection that has foreign keys on.
    private val memory = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { driver ->
        NaviampStorageDatabase.Schema.create(driver)
        driver.execute(null, "PRAGMA foreign_keys=ON", 0)
    }
    private val driver = RecordingDriver(memory)
    private var now = 1_000L
    private val catalog = start()
    private val favorites = catalog.favorites
    private val home = saveServer("home")
    private val work = saveServer("work")

    /** The stores as a start of the app makes them. */
    private fun start() = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(InlineDispatcher), PassthroughStorageCredentialProtector,
        { now }, "test.db", cachedAudioFileExists = { true }, downloadedAudioFileExists = { true },
        deleteKnownAudioCacheFile = { true }, deleteKnownDownloadFile = { true }, audioFolderAvailable = { true },
    )

    @AfterTest fun close() = memory.close()

    @Test fun aHeartIsOneRow() = runBlocking {
        driver.statements.clear()
        val before = changedRows()

        favorites.setFavorite(home, FavoriteKind.Album, "one", New)

        assertEquals(1L, changedRows() - before)
        assertEquals(listOf(TakeWriteLock, "INSERT INTO favorite_item"), driver.writes())
        assertEquals(listOf(listOf(home, "album", "one", New, "", null)), rows())

        favorites.setFavorite(home, FavoriteKind.Album, "one", Newer)
        assertEquals(2L, changedRows() - before)
        assertEquals(listOf(listOf(home, "album", "one", Newer, "", null)), rows())

        favorites.setFavorite(home, FavoriteKind.Album, "one", null)
        assertEquals(3L, changedRows() - before)
        assertEquals(emptyList(), rows())
    }

    @Test fun theServersDateReplacesTheAppsDateAndAMissingOneKeepsIt() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)

        listOf("favorite", "", " ", "1970-01-01T00:00:00Z").forEach { noDate ->
            assertEquals(emptySet(), answer(ServerHeart("one", noDate)), "\"$noDate\"")
            assertEquals(mapOf("one" to New), albums(), "\"$noDate\"")
        }

        assertEquals(setOf("one"), answer(ServerHeart("one", Newer)))
        assertEquals(mapOf("one" to Newer), albums())
    }

    @Test fun aHeartWithoutADateGetsTheTimeItWasFirstSeen() = runBlocking {
        now = 60_000
        assertEquals(setOf("one"), answer(ServerHeart("one", "favorite")))
        favorites.setFavorite(home, FavoriteKind.Album, "two", "favorite")

        now = 120_000
        assertEquals(emptySet(), answer(ServerHeart("one", "favorite"), ServerHeart("two", ""), requestedAt = 120_000))
        assertEquals(mapOf("one" to "1970-01-01T00:01:00Z", "two" to "1970-01-01T00:01:00Z"), albums())
    }

    @Test fun anUnsentChangeWinsOverTheServer() = runBlocking {
        PendingActions.forEach { (kind, action) ->
            favorites.setFavorite(home, kind, "added", New)
            favorites.setFavorite(home, kind, "removed", null)
            catalog.pendingProviderActions.enqueuePendingProviderAction(home, action, "added", boolValue = true)
            catalog.pendingProviderActions.enqueuePendingProviderAction(home, action, "removed", boolValue = false)
            // Neither belongs to the item that is answered.
            catalog.pendingProviderActions.enqueuePendingProviderAction(work, action, "other", boolValue = false)
            catalog.pendingProviderActions.enqueuePendingProviderAction(home, "submit_listen", "other", longValue = 1)
            assertEquals(setOf("added", "removed"), favorites.unsentChanges(home, kind, listOf("added", "removed", "other")), kind.name)
            val before = rows()

            val changed = answer(ServerHeart("added", null), ServerHeart("removed", Newer), ServerHeart("other", Newer), kind = kind)

            assertEquals(setOf("other"), changed, kind.name)
            assertEquals(mapOf("added" to New, "other" to Newer), memory.savedHearts(home, kind), kind.name)
            assertTrue(rows().containsAll(before), kind.name)
        }
    }

    @Test fun aChangeMadeAfterTheRequestWins() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "removed", New)
        now = 2_000
        favorites.setFavorite(home, FavoriteKind.Album, "added", New)
        favorites.setFavorite(home, FavoriteKind.Album, "removed", null)
        val old = arrayOf(ServerHeart("added", null), ServerHeart("removed", New))

        listOf(1_500L, 2_000L).forEach { requestedAt ->
            assertEquals(emptySet(), answer(*old, requestedAt = requestedAt))
            assertEquals(mapOf("added" to New), albums())
        }

        // Asked later, the server knows the change; if it still says otherwise, it is right.
        assertEquals(setOf("added", "removed"), answer(*old, requestedAt = 2_001))
        assertEquals(mapOf("removed" to New), albums())
    }

    /** The write may have to wait; an answer that was asked for meanwhile knows nothing of the change. */
    @Test fun aChangeCountsFromWhenItIsWritten() = runBlocking {
        driver.beforeStatement = { sql -> if ("INTO favorite_item" in sql || sql.startsWith("DELETE FROM favorite_item")) now = 2_000 }
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)
        assertEquals(emptySet(), answer(ServerHeart("one", null), requestedAt = 1_500))

        now = 1_000
        favorites.setFavorite(home, FavoriteKind.Album, "one", null)
        assertEquals(emptySet(), answer(ServerHeart("one", New), requestedAt = 1_500))
    }

    @Test fun aChangeSentWhileAnAnswerIsOnItsWayWins() = runBlocking {
        // The app that sends the changes is the one that made them, or one started later.
        listOf("same" to { catalog }, "restarted" to ::start).forEach { (name, sender) ->
            FavoriteKind.entries.forEach { kind ->
                val action = PendingActions.getValue(kind)
                val added = "added-$name"
                val removed = "removed-$name"
                now = 50
                favorites.setFavorite(home, kind, removed, New)
                now = 100
                favorites.setFavorite(home, kind, added, New)
                favorites.setFavorite(home, kind, removed, null)
                catalog.pendingProviderActions.enqueuePendingProviderAction(home, action, added, boolValue = true)
                catalog.pendingProviderActions.enqueuePendingProviderAction(home, action, removed, boolValue = false)
                val app = sender()

                now = 300
                app.sendPendingActions()
                val old = listOf(ServerHeart(added, null), ServerHeart(removed, New))
                val expected = memory.savedHearts(home, kind)

                assertEquals(emptySet(), app.favorites.saveServerHearts(home, kind, Scope, old, 200), "$name $kind")
                assertEquals(expected, memory.savedHearts(home, kind), "$name $kind")
                assertEquals(New, expected[added], "$name $kind")
                assertEquals(null, expected[removed], "$name $kind")
                // Asked after it was sent, the server is right again.
                assertEquals(setOf(added, removed), app.favorites.saveServerHearts(home, kind, Scope, old, 301), "$name $kind")
            }
        }
    }

    /** Sending runs beside the writes, so the row can disappear just before the answer looks for it. */
    @Test fun aChangeSentJustBeforeTheAnswerIsSavedWins() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)
        catalog.pendingProviderActions.enqueuePendingProviderAction(home, PendingActionAlbumFavorite, "one", boolValue = true)
        val app = start()
        now = 3_000
        driver.beforeStatement = { sql ->
            if ("SELECT DISTINCT entity_id" in sql) {
                driver.beforeStatement = {}
                app.sendPendingActions()
            }
        }

        assertEquals(emptySet(), app.favorites.saveServerHearts(home, FavoriteKind.Album, Scope, listOf(ServerHeart("one", null)), 2_000))
        assertEquals(mapOf("one" to New), albums())
    }

    /** The clock tells the two apart: it is set back when the row goes. */
    @Test fun aSentChangeIsNotedBeforeItsRowGoes() = runBlocking {
        catalog.pendingProviderActions.enqueuePendingProviderAction(home, PendingActionAlbumFavorite, "one", boolValue = false)
        now = 3_000
        driver.beforeStatement = { sql -> if (sql.startsWith("DELETE FROM pending_provider_action")) now = 1_000 }

        catalog.sendPendingActions()

        assertEquals(emptySet(), answer(ServerHeart("one", New), requestedAt = 2_000))
    }

    /** Between the two rows an answer would find none. */
    @Test fun aReplacedUnsentChangeIsNeverMissing() {
        val pending = catalog.pendingProviderActions
        fun enqueue(favorite: Boolean) = pending.enqueuePendingProviderAction(
            home, PendingActionAlbumFavorite, "one", boolValue = favorite, replaceMatchingEntityAction = true,
        )
        enqueue(true)
        driver.beforeStatement = { sql -> if (sql.startsWith("INSERT INTO pending_provider_action")) error("Stopped") }

        assertFailsWith<IllegalStateException> { enqueue(false) }
        assertEquals(listOf<Boolean?>(true), pending.pendingProviderActions(home).map { it.boolValue })

        driver.beforeStatement = {}
        enqueue(false)
        assertEquals(listOf<Boolean?>(false), pending.pendingProviderActions(home).map { it.boolValue })
    }

    @Test fun theNewerOfTwoOverlappingRequestsWins() = runBlocking {
        now = 1_000
        // What is saved, what the older request is answered, and the newer one.
        val cases = mapOf(
            "added" to listOf(null, null, New), "removed" to listOf(New, New, null),
            "still a favorite" to listOf(New, null, New), "still none" to listOf(null, New, null),
        )
        FavoriteKind.entries.forEach { kind ->
            cases.forEach { (name, hearts) ->
                val (saved, older, newer) = hearts
                listOf(true, false).forEach { newerComesFirst ->
                    val id = "$name, newer first: $newerComesFirst"
                    suspend fun answer(heart: String?, requestedAt: Long) = answer(ServerHeart(id, heart), kind = kind, requestedAt = requestedAt)
                    answer(saved, 100)

                    if (newerComesFirst) answer(newer, 300) else answer(older, 200)
                    val changed = if (newerComesFirst) answer(older, 200) else answer(newer, 300)

                    assertEquals(newer, memory.savedHearts(home, kind)[id], "$kind $id")
                    assertEquals(if (newerComesFirst) emptySet() else setOf(id), changed, "$kind $id")
                }
            }
        }
    }

    /** The pages of one refresh all have its time. */
    @Test fun ofTwoAnswersWithTheSameTimeTheLaterOneWins() = runBlocking {
        now = 1_000
        answer(ServerHeart("one", New), requestedAt = 300)
        assertEquals(setOf("one"), answer(ServerHeart("one", null), requestedAt = 300))
        assertEquals(setOf("one"), answer(ServerHeart("one", New), requestedAt = 300))
    }

    /** Home asks for all favorite artists, while the artist list tells about every artist. */
    @Test fun homeAndTheArtistListKeepTheNewerAnswer() = runBlocking {
        now = 1_000
        suspend fun list(requestedAt: Long, vararg hearts: ServerHeart) = answer(*hearts, kind = FavoriteKind.Artist, requestedAt = requestedAt)
        suspend fun home(requestedAt: Long, vararg ids: String) = favorites.saveServerHearts(
            home, FavoriteKind.Artist, Scope, ids.map { ServerHeart(it, New) }, requestedAt, hasAllFavorites = true,
        )
        fun saved() = memory.savedHearts(home, FavoriteKind.Artist).keys

        // Home is newer: "gone" and "never saved" are left out of it.
        listOf(true, false).forEach { homeComesFirst ->
            val offset = if (homeComesFirst) 0L else 300L
            list(offset + 100, ServerHeart("gone", New), ServerHeart("new", null))
            val answers = listOf<suspend () -> Unit>(
                { home(offset + 300, "new") },
                { list(offset + 200, ServerHeart("gone", New), ServerHeart("new", null), ServerHeart("never saved", New)) },
            )
            (if (homeComesFirst) answers else answers.reversed()).forEach { it() }
            assertEquals(setOf("new"), saved(), "Home first: $homeComesFirst")
        }

        // The list is newer.
        listOf(true, false).forEach { listComesFirst ->
            val offset = if (listComesFirst) 1_000L else 1_300L
            now = 2_000
            list(offset + 100, ServerHeart("gone", New), ServerHeart("new", null))
            val answers = listOf<suspend () -> Unit>(
                { list(offset + 300, ServerHeart("gone", null), ServerHeart("new", New)) },
                { home(offset + 200, "gone") },
            )
            (if (listComesFirst) answers else answers.reversed()).forEach { it() }
            assertEquals(setOf("new"), saved(), "List first: $listComesFirst")
        }
    }

    @Test fun anAnswerWithAllFavoritesSaysNothingAboutAnotherScope() = runBlocking {
        now = 1_000
        favorites.saveServerHearts(home, FavoriteKind.Album, Scope, emptyList(), 300, hasAllFavorites = true)

        val heart = listOf(ServerHeart("one", New))
        assertEquals(emptySet(), favorites.saveServerHearts(home, FavoriteKind.Album, Scope, heart, 200))
        assertEquals(setOf("one"), favorites.saveServerHearts(home, FavoriteKind.Album, "other", heart, 200))
        assertEquals(setOf("one"), favorites.saveServerHearts(home, FavoriteKind.Artist, Scope, heart, 200))
        assertEquals(setOf("one"), favorites.saveServerHearts(work, FavoriteKind.Album, Scope, heart, 200))
    }

    @Test fun onlyAnAnswerThatWasSavedCountsAsNewer() = runBlocking {
        now = 1_000
        driver.beforeStatement = { sql -> if (sql.startsWith("INSERT INTO favorite_item")) error("Stopped") }
        assertFailsWith<IllegalStateException> { answer(ServerHeart("failed", null), ServerHeart("other", New), requestedAt = 300) }
        driver.beforeStatement = {}
        assertEquals(setOf("failed"), answer(ServerHeart("failed", New), requestedAt = 200))

        catalog.pendingProviderActions.enqueuePendingProviderAction(home, PendingActionAlbumFavorite, "unsent", boolValue = false)
        assertEquals(emptySet(), answer(ServerHeart("unsent", null), requestedAt = 300))
        memory.execute(null, "DELETE FROM pending_provider_action", 0)
        assertEquals(setOf("unsent"), answer(ServerHeart("unsent", New), requestedAt = 200))

        catalog.serverData.deleteServer(home)
        assertEquals(emptySet(), answer(ServerHeart("one", null), requestedAt = 300))
        assertEquals(home, saveServer("home"), "Added again")
        assertEquals(setOf("one"), answer(ServerHeart("one", New), requestedAt = 200))
    }

    @Test fun aNewerAnswerCountsForAnHourAndNotWhenTheClockIsSetBack() = runBlocking {
        val hour = 60 * 60 * 1_000L
        now = 2 * hour
        answer(ServerHeart("one", null), requestedAt = now)
        now = 3 * hour
        assertEquals(emptySet(), answer(ServerHeart("one", New), requestedAt = 2 * hour - 1))
        now++
        assertEquals(setOf("one"), answer(ServerHeart("one", New), requestedAt = 2 * hour - 1))

        answer(ServerHeart("one", null), requestedAt = now)
        now = hour
        assertEquals(setOf("one"), answer(ServerHeart("one", New), requestedAt = now))
    }

    @Test fun aHeartOfUnknownAgeNeverBeatsAnAnswer() = runBlocking {
        now = 1_000
        answer(ServerHeart("none", null), ServerHeart("dated", New), requestedAt = 300)

        favorites.addHearts(home, FavoriteKind.Album, mapOf("none" to Newer, "dated" to Newer, "unknown" to Newer))
        assertEquals(mapOf("dated" to New, "unknown" to Newer), albums())

        // And it is no answer itself.
        assertEquals(setOf("unknown"), answer(ServerHeart("unknown", null), requestedAt = 200))
    }

    @Test fun aChangeOfTheUserTakesTheWriteLockFirst() = runBlocking {
        // The first call of a start looks for older hearts to convert.
        favorites.awaitSavedHearts()
        listOf(New, Newer, null).forEach { date ->
            driver.statements.clear()
            favorites.setFavorite(home, FavoriteKind.Album, "one", date)
            assertEquals(TakeWriteLock, driver.statements.first().take(TakeWriteLock.length), "$date")
        }
    }

    @Test fun anAnswerTakesTheWriteLockFirst() = runBlocking {
        favorites.awaitSavedHearts()
        driver.statements.clear()
        answer(ServerHeart("one", New))
        assertEquals(TakeWriteLock, driver.statements.first().take(TakeWriteLock.length))
    }

    @Test fun aChangeCountsOnlyForItsOwnItem() = runBlocking {
        now = 5_000
        favorites.setFavorite(home, FavoriteKind.Album, "one", null)

        val heart = listOf(ServerHeart("one", New))
        assertEquals(setOf("one"), favorites.saveServerHearts(home, FavoriteKind.Artist, Scope, heart, 100))
        assertEquals(setOf("one"), favorites.saveServerHearts(work, FavoriteKind.Album, Scope, heart, 100))
        assertEquals(emptySet(), favorites.saveServerHearts(home, FavoriteKind.Album, Scope, heart, 100))
    }

    @Test fun anAnswerSaysNothingAboutOtherItems() = runBlocking {
        answer(ServerHeart("one", New), ServerHeart("two", New))

        assertEquals(setOf("two"), answer(ServerHeart("two", null), ServerHeart("three", null)))
        assertEquals(emptySet(), answer())

        assertEquals(mapOf("one" to New), albums())
    }

    @Test fun anUnchangedAnswerWritesNoHeart() = runBlocking {
        val hearts = arrayOf(ServerHeart("one", New), ServerHeart("two", "favorite"), ServerHeart("three", null))
        assertEquals(setOf("one", "two"), answer(*hearts))
        val before = changedRows()

        now += 60_000
        assertEquals(emptySet(), answer(*hearts))
        assertEquals(emptySet(), answer(*hearts, requestedAt = now))

        assertEquals(0L, changedRows() - before)
    }

    @Test fun theFolderScopeIsRecordedWithoutBeingAChange() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)

        assertEquals(emptySet(), answer(ServerHeart("one", New), requestedAt = 3_000))
        assertEquals(listOf(listOf(home, "album", "one", New, Scope, "3000")), rows())

        val other = favorites.saveServerHearts(home, FavoriteKind.Album, "other", listOf(ServerHeart("one", New)), 4_000)
        assertEquals(emptySet(), other)
        assertEquals(listOf(listOf(home, "album", "one", New, "other", "4000")), rows())

        // The scope says where a check saw the item, which the user's own change does not touch.
        favorites.setFavorite(home, FavoriteKind.Album, "one", Newer)
        assertEquals(listOf(listOf(home, "album", "one", Newer, "other", "4000")), rows())
    }

    @Test fun anAnswerWithAllFavoritesRemovesOnlyWhatWasSeenInItsScope() = runBlocking {
        suspend fun seen(scope: String, vararg ids: String) =
            favorites.saveServerHearts(home, FavoriteKind.Album, scope, ids.map { ServerHeart(it, New) }, 1_001)
        seen("a", "of a", "of both")
        seen("b", "kept", "gone", "unsent", "changed since", "of both")
        favorites.setFavorite(home, FavoriteKind.Album, "never checked", New)
        favorites.setFavorite(work, FavoriteKind.Album, "of another server", New)
        catalog.pendingProviderActions.enqueuePendingProviderAction(home, PendingActionAlbumFavorite, "unsent", boolValue = true)
        now = 5_000
        favorites.setFavorite(home, FavoriteKind.Album, "changed since", Newer)

        val changed = favorites.saveServerHearts(
            home, FavoriteKind.Album, "b", listOf(ServerHeart("kept", New)), requestedAtEpochMillis = 4_000, hasAllFavorites = true,
        )

        assertEquals(setOf("gone", "of both"), changed)
        assertEquals(setOf("of a", "kept", "unsent", "changed since", "never checked"), albums().keys)
        assertEquals(mapOf("of another server" to New), memory.savedHearts(work, FavoriteKind.Album))

        // A scope without favorites is an answer too.
        assertEquals(setOf("of a"), favorites.saveServerHearts(home, FavoriteKind.Album, "a", emptyList(), 6_000, hasAllFavorites = true))
        // But an answer about no item in particular says nothing.
        assertEquals(emptySet(), favorites.saveServerHearts(home, FavoriteKind.Album, "b", emptyList(), 6_000))
    }

    @Test fun moreHeartsThanOneStatementHoldsAreAllCompared() = runBlocking {
        val ids = (1..1_201).map { "album-$it" }
        assertEquals(ids.toSet(), answer(*ids.map { ServerHeart(it, New) }.toTypedArray()))
        driver.statements.clear()
        assertEquals(emptySet(), answer(*ids.map { ServerHeart(it, New) }.toTypedArray()))
        assertEquals(3, driver.queriesOf("favorite_item"))
        assertEquals(3, driver.queriesOf("pending_provider_action"))

        assertEquals(ids.toSet(), albums().keys)
        driver.statements.clear()
        // An ID asked twice, in different statements too, is no problem.
        assertEquals(ids.associateWith { New }, favorites.favorites(home, FavoriteKind.Album, ids + "missing" + ids))
        assertEquals(3, driver.queriesOf("favorite_item"))
        assertEquals(emptyMap(), favorites.favorites(home, FavoriteKind.Album, emptyList()))
    }

    @Test fun twoServersKeepTheirOwnHearts() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)
        favorites.setFavorite(work, FavoriteKind.Album, "one", Newer)
        favorites.setFavorite(work, FavoriteKind.Track, "one", New)

        favorites.setFavorite(home, FavoriteKind.Album, "one", null)

        assertEquals(emptyMap(), favorites.favorites(home, FavoriteKind.Album, listOf("one")))
        assertEquals(mapOf("one" to Newer), favorites.favorites(work, FavoriteKind.Album, listOf("one")))
        assertEquals(mapOf("one" to New), memory.savedHearts(work, FavoriteKind.Track))
    }

    @Test fun deletingAServerRemovesItsHearts() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)
        favorites.setFavorite(work, FavoriteKind.Album, "one", New)

        catalog.serverData.deleteServer(home)

        assertEquals(listOf(listOf(work, "album", "one", New, "", null)), rows())
        // An answer that was on its way does no harm.
        assertEquals(emptySet(), answer(ServerHeart("one", New)))
        assertEquals(listOf(listOf(work, "album", "one", New, "", null)), rows())
    }

    private suspend fun answer(
        vararg hearts: ServerHeart,
        kind: FavoriteKind = FavoriteKind.Album,
        requestedAt: Long = 1_001,
    ): Set<String> = favorites.saveServerHearts(home, kind, Scope, hearts.toList(), requestedAt)

    private fun albums() = memory.savedHearts(home, FavoriteKind.Album)

    private fun rows() = memory.queryRows(
        "SELECT source_id, kind, remote_id, favorited_at_iso8601, catalog_key, last_verified_at_epoch_millis FROM favorite_item",
        columns = 6,
    )

    private fun changedRows(): Long = memory.queryLong("SELECT total_changes()")

    private fun StorageCoreRepositoryCatalog.sendPendingActions() =
        pendingProviderActions.pendingProviderActions(home).forEach { pendingProviderActions.deletePendingProviderAction(it.id) }

    private fun saveServer(name: String): String = catalog.mediaSources.upsertProviderMediaSource(
        ProviderMediaSourceConnection(displayName = name, baseUrl = "https://$name.example.test", username = "listener",
            token = "token", salt = "salt"),
        cacheNamespace = name, providerId = "navidrome",
    ).id
}

private const val New = "2026-01-01T00:00:00Z"
private const val Newer = "2026-02-02T00:00:00Z"
private const val Scope = "folders"

/** Changes nothing; only takes the lock. */
internal const val TakeWriteLock = "DELETE FROM pending_file"

private val PendingActions = mapOf(
    FavoriteKind.Artist to PendingActionArtistFavorite,
    FavoriteKind.Album to PendingActionAlbumFavorite,
    FavoriteKind.Track to PendingActionTrackFavorite,
)

/** Keeps every statement and query in order, and runs [beforeStatement] ahead of each. */
internal class RecordingDriver(private val delegate: SqlDriver) : SqlDriver by delegate {
    val statements = mutableListOf<String>()
    var beforeStatement: (String) -> Unit = {}

    /** The first three words of everything that is no query. */
    fun writes() = statements.filterNot { it.startsWith("SELECT") }
        .map { sql -> sql.split(Regex("""[\s(]+""")).take(3).joinToString(" ") }

    fun queriesOf(table: String) = statements.count { it.startsWith("SELECT") && Regex("""FROM $table\b""") in it }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        note(sql)
        return delegate.execute(identifier, sql, parameters, binders)
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        note(sql)
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }

    private fun note(sql: String) {
        statements += sql
        beforeStatement(sql)
    }
}
