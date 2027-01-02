package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteCheckTimes
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.PageHearts
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.PendingActionAlbumFavorite
import app.naviamp.domain.provider.PendingActionArtistFavorite
import app.naviamp.domain.provider.PendingActionTrackFavorite
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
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
    private fun start(dispatcher: CoroutineDispatcher = InlineDispatcher) = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(dispatcher), PassthroughStorageCredentialProtector,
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

    /** Else the server would be ignored until the clock has caught up. */
    @Test fun aChangeFromWhenTheClockWasAheadKeepsNoAnswerOut() = runBlocking {
        now = 1_000 + Day
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)
        favorites.setFavorite(home, FavoriteKind.Album, "two", null)
        now = 2_000

        assertEquals(setOf("one", "two"), answer(ServerHeart("one", null), ServerHeart("two", Newer), requestedAt = 2_000))
        assertEquals(mapOf("two" to Newer), albums())

        now = 3_000
        favorites.setFavorite(home, FavoriteKind.Album, "two", null)
        assertEquals(emptySet(), answer(ServerHeart("two", Newer), requestedAt = 2_500))
    }

    /** A copy can be from before any change, whatever the clock said. */
    @Test fun aHeartRemovedWhileTheClockWasAheadIsNotBroughtBackByACopy() = runBlocking {
        now = 1_000 + Day
        favorites.setFavorite(home, FavoriteKind.Album, "one", null)
        now = 2_000

        assertEquals(mapOf<String, String?>("one" to null), shown("one" to New))
        favorites.addHearts(home, FavoriteKind.Album, mapOf("one" to New))
        assertEquals(emptyMap(), albums())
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

    @Test fun aSentChangeStillWinsOverAnOlderAnswer() = runBlocking {
        // The app that sends the changes is the one that made them, or one started later.
        listOf("same" to { catalog }, "restarted" to { start() }).forEach { (name, sender) ->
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

                assertEquals(emptySet(), app.favorites.saveServerHearts(home, kind, Scope, old, 200).of(kind).keys, "$name $kind")
                assertEquals(expected, memory.savedHearts(home, kind), "$name $kind")
                assertEquals(New, expected[added], "$name $kind")
                assertEquals(null, expected[removed], "$name $kind")
                // Asked after it was sent, the server is right again.
                assertEquals(setOf(added, removed), app.favorites.saveServerHearts(home, kind, Scope, old, 301).of(kind).keys, "$name $kind")
            }
        }
    }

    /** The page notes its heart a moment later; an answer that comes in between does not know the change. */
    @Test fun aChangeSentDirectlyWinsOverAnOlderAnswer() = runBlocking {
        PendingActions.forEach { (kind, action) ->
            now = 100
            favorites.setFavorite(home, kind, "one", New)
            catalog.pendingProviderActions.enqueuePendingProviderAction(home, action, "one", boolValue = true)
            val app = start()

            now = 300
            app.pendingProviderActions.deletePendingProviderActions(home, action, "one")

            assertEquals(emptySet(), app.favorites.saveServerHearts(home, kind, Scope, listOf(ServerHeart("one", null)), 200).of(kind).keys, kind.name)
            assertEquals(setOf("one"), app.favorites.saveServerHearts(home, kind, Scope, listOf(ServerHeart("one", null)), 301).of(kind).keys, kind.name)
        }
    }

    @Test fun aSettledChangeTakesTheServersHeartAndDate() = runBlocking {
        FavoriteKind.entries.forEach { kind ->
            check(mapOf("agreed" to New, "given up" to New), requestedAt = 50)
            now = 100
            favorites.setFavorite(home, kind, "agreed", New)
            favorites.setFavorite(home, kind, "given up", null)
            val agreed = unsent(kind, "agreed", true)
            val givenUp = unsent(kind, "given up", false)
            val removed = unsent(kind, "removed", false)
            val undated = unsent(kind, "undated", true)
            now = 300

            assertEquals(mapOf(kind to mapOf<String, String?>("agreed" to Newer)), settle(agreed, ServerHeart("agreed", Newer), 200), kind.name)
            assertEquals(mapOf(kind to mapOf<String, String?>("given up" to New)), settle(givenUp, ServerHeart("given up", New), 200), kind.name)
            assertEquals(emptyMap(), settle(removed, ServerHeart("removed", null), 200), kind.name)
            assertEquals(mapOf(kind to setOf("undated")), settle(undated, ServerHeart("undated", "favorite"), 200).mapValues { it.value.keys }, kind.name)

            assertEquals(mapOf("agreed" to Newer, "given up" to New, "undated" to "1970-01-01T00:00:00.300Z"), memory.savedHearts(home, kind), kind.name)
            // One heart says nothing about folders.
            assertEquals(listOf(Scope, "200"), rows().single { it[1] == kind.stored && it[2] == "agreed" }.takeLast(2), kind.name)
            assertEquals(emptyList(), catalog.pendingProviderActions.pendingProviderActions(home), kind.name)
            now = 1_000
        }
    }

    /** Nobody knows the heart: it stays, and the next answer decides. A listen has none. */
    @Test fun aChangeSettledWithoutAHeartOnlyGoes() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Track, "one", New)
        val change = unsent(FavoriteKind.Track, "one", true)
        catalog.pendingProviderActions.enqueuePendingProviderAction(home, "submit_listen", "one", longValue = 1)
        val listen = catalog.pendingProviderActions.pendingProviderActions(home).last().id
        val before = rows()
        now = 3_000

        assertEquals(emptyMap(), settle(change, null, 2_000))
        assertEquals(emptyMap(), settle(listen, null, 2_000))

        assertEquals(before, rows())
        assertEquals(emptyList(), catalog.pendingProviderActions.pendingProviderActions(home))
        assertEquals(setOf("one"), answer(ServerHeart("one", null), kind = FavoriteKind.Track, requestedAt = 1_500))
    }

    /** Only the change itself is one, so an answer that was asked for between it and the settling is right. */
    @Test fun aSettledChangeIsNotAChangeOfTheUser() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)
        val change = unsent(FavoriteKind.Album, "one", true)
        now = 5_000
        settle(change, ServerHeart("one", New), 2_000)

        assertEquals(setOf("one"), answer(ServerHeart("one", null), requestedAt = 3_000))
        assertEquals(emptyMap(), albums())
    }

    /** What the server was asked for counts like every other answer. */
    @Test fun settlingHasTheRulesOfOtherAnswers() = runBlocking {
        val asked = unsent(FavoriteKind.Album, "asked", true)
        settle(asked, ServerHeart("asked", New), 500)
        assertEquals(emptySet(), answer(ServerHeart("asked", null), requestedAt = 400))

        // Changed again directly while the server was asked.
        val changed = unsent(FavoriteKind.Album, "changed", true)
        now = 2_000
        favorites.setFavorite(home, FavoriteKind.Album, "changed", Newer)
        assertEquals(emptyMap(), settle(changed, ServerHeart("changed", null), 1_500))

        assertEquals(mapOf("asked" to New, "changed" to Newer), albums())
        assertEquals(emptyList(), catalog.pendingProviderActions.pendingProviderActions(home))
    }

    @Test fun settlingLeavesANewerChangeAlone() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)
        val old = unsent(FavoriteKind.Album, "one", true)
        now = 2_000
        favorites.setFavorite(home, FavoriteKind.Album, "one", null)
        val new = unsent(FavoriteKind.Album, "one", false)
        val app = start()
        val before = rows()

        assertTrue(app.pendingProviderActions.settlePendingProviderAction(old, ServerHeart("one", New), 3_000).isEmpty)

        assertEquals(before, rows())
        assertEquals(listOf(new), app.pendingProviderActions.pendingProviderActions(home).map { it.id })
        // It was no answer either.
        assertEquals(setOf("one"), settle(new, ServerHeart("one", New), 2_500)[FavoriteKind.Album]?.keys)
    }

    @Test fun aSettlingThatFailsKeepsTheChange() = runBlocking {
        val change = unsent(FavoriteKind.Album, "one", true)
        driver.beforeStatement = { sql -> if (sql.startsWith("INSERT INTO favorite_item")) error("Stopped") }
        assertFailsWith<IllegalStateException> { settle(change, ServerHeart("one", New), 500) }
        driver.beforeStatement = {}
        assertEquals(listOf(change), catalog.pendingProviderActions.pendingProviderActions(home).map { it.id })
    }

    /** Between the two rows an answer would find none. */
    @Test fun aReplacedUnsentChangeIsNeverMissing() = runBlocking {
        val pending = catalog.pendingProviderActions
        suspend fun enqueue(favorite: Boolean) = pending.enqueuePendingProviderAction(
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

    /** The pages get them from here, and a favorite must not show a date that is not saved. */
    @Test fun whatChangedHasTheSavedDates() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "removed", New)
        favorites.setFavorite(home, FavoriteKind.Album, "same", New)

        val changes = favorites.saveServerHearts(
            home, FavoriteKind.Album, Scope, listOf(ServerHeart("undated", "favorite"), ServerHeart("removed", null), ServerHeart("same", "favorite")), 1_001,
        )

        assertEquals(mapOf("undated" to albums().getValue("undated"), "removed" to null), changes.of(FavoriteKind.Album))
        assertTrue(changes.of(FavoriteKind.Album)["undated"] != "favorite")
    }

    @Test fun anItemHasTheNameItIsSavedWith() = runBlocking {
        suspend fun names(sourceId: String = home) = FavoriteKind.entries.map { favorites.savedName(sourceId, FavoriteKey(it, "one")) }
        assertEquals(listOf(null, null, null), names())

        favorites.saveArtistNames(home, listOf(Artist(ArtistId("one"), "From the favorites")))
        assertEquals("From the favorites", names().first())
        catalog.libraryIndex.upsertLibraryArtists(home, listOf(Artist(ArtistId("one"), "100% Artist")))
        catalog.libraryIndex.upsertLibraryAlbums(home, listOf(Album(AlbumId("one"), "An album", "Artist", null, null)))
        catalog.libraryIndex.upsertLibraryTracks(home, listOf(Track(
            TrackId("one"), "A song", artistName = "Artist", albumTitle = null, durationSeconds = null, coverArtId = null, audioInfo = null,
            replayGain = null,
        )))

        assertEquals(listOf("100% Artist", "An album", "A song"), names())
        assertEquals(listOf(null, null, null), names(work))
        assertEquals(null, favorites.savedName(home, FavoriteKey(FavoriteKind.Track, "another")))
    }

    @Test fun aChangeCountsOnlyForItsOwnItem() = runBlocking {
        now = 5_000
        favorites.setFavorite(home, FavoriteKind.Album, "one", null)

        val heart = listOf(ServerHeart("one", New))
        assertEquals(setOf("one"), favorites.saveServerHearts(home, FavoriteKind.Artist, Scope, heart, 100).of(FavoriteKind.Artist).keys)
        assertEquals(setOf("one"), favorites.saveServerHearts(work, FavoriteKind.Album, Scope, heart, 100).of(FavoriteKind.Album).keys)
        assertEquals(emptySet(), favorites.saveServerHearts(home, FavoriteKind.Album, Scope, heart, 100).of(FavoriteKind.Album).keys)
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

    @Test fun aCheckAppliesWhatTheServerAddedAndRemoved() = runBlocking {
        FavoriteKind.entries.forEach { kind -> favorites.setFavorite(work, kind, "removed", New) }
        val before = mapOf("kept" to New, "removed" to New, "dated anew" to New, "undated" to New)
        check(before, requestedAt = 100)
        assertEquals(setOf("Name of kept", "Name of removed", "Name of dated anew", "Name of undated"), artistNames())

        // Jellyfin sends no date.
        val changes = check(
            mapOf("kept" to New, "dated anew" to Newer, "undated" to "favorite", "added" to Newer, "no heart" to null), requestedAt = 200,
        )

        val expected = mapOf("removed" to null, "dated anew" to Newer, "added" to Newer)
        assertEquals(FavoriteKind.entries.associateWith { expected }, changes.byKind)
        FavoriteKind.entries.forEach { kind ->
            assertEquals(mapOf("kept" to New, "dated anew" to Newer, "undated" to New, "added" to Newer), memory.savedHearts(home, kind), kind.name)
            assertEquals(mapOf("removed" to New), memory.savedHearts(work, kind), kind.name)
        }
        assertEquals(FavoriteCheckTimes(200, 200), favorites.checkTimes(home, Scope))
        assertEquals(null, favorites.checkTimes(home, "other"))
        assertEquals(null, favorites.checkTimes(work, Scope))

        // No favorites at all are an answer too.
        assertEquals(setOf("kept", "dated anew", "undated", "added"), check(emptyMap(), requestedAt = 300).byKind.getValue(FavoriteKind.Track).keys)
        assertEquals(emptyMap(), albums())
    }

    /** Only an item that is not listed is none any more. One listed without a heart shows nothing new. */
    @Test fun aListedFavoriteWithoutAHeartStaysAsItIs() = runBlocking {
        val current = mapOf("in scope" to New, "twice" to New)
        check(current, requestedAt = 100)
        check(mapOf("of other folders" to New), scope = "other", requestedAt = 150)
        val items = listOf(
            ServerHeart("in scope", null), ServerHeart("of other folders", null), ServerHeart("never stored", null),
            // An album can be listed for two folders.
            ServerHeart("twice", Newer), ServerHeart("twice", null),
        )
        val artists = items.map { Artist(ArtistId(it.id), "Name of ${it.id}", it.favoritedAtIso8601) }

        listOf(200L to Exception("Cut short"), 300L to null).forEach { (requestedAt, failure) ->
            val changes = favorites.saveCheck(home, Scope, FavoritesAnswer(artists, items, items, failure), requestedAt)
            val expected = mapOf<String, String?>("twice" to Newer)
            assertEquals(if (failure == null) emptyMap() else FavoriteKind.entries.associateWith { expected }, changes.byKind)
            FavoriteKind.entries.forEach {
                assertEquals(mapOf("in scope" to New, "of other folders" to New, "twice" to Newer), memory.savedHearts(home, it), "$it $failure")
            }
        }

        // The whole answer showed that all are in its folders, so none has to be looked up, and the next one decides.
        assertEquals(emptyList(), favorites.favoritesToLookUp(home, Scope, 20))
        assertEquals(setOf("of other folders"), check(current + ("twice" to Newer), requestedAt = 400).byKind.getValue(FavoriteKind.Album).keys)
    }

    @Test fun anOlderCheckSavedLaterKeepsTheTimesOfTheNewerOne() = runBlocking {
        val partial = Exception("Cut short")
        suspend fun timesAfter(requestedAt: Long, failure: Exception? = null): FavoriteCheckTimes? {
            check(emptyMap(), requestedAt = requestedAt, failure = failure)
            return favorites.checkTimes(home, Scope)
        }
        assertEquals(FavoriteCheckTimes(200, 200), timesAfter(200))
        assertEquals(FavoriteCheckTimes(200, 200), timesAfter(100))
        assertEquals(FavoriteCheckTimes(200, 200), timesAfter(150, partial))
        assertEquals(FavoriteCheckTimes(400, 200), timesAfter(400, partial))
        assertEquals(FavoriteCheckTimes(400, 300), timesAfter(300))

        // A time in the future is from a wrong clock and would stand for too long.
        now = 1_000_000
        assertEquals(FavoriteCheckTimes(1_000_000, 1_000_000), timesAfter(1_000_000))
        now = 5_000
        assertEquals(FavoriteCheckTimes(4_000, 4_000), timesAfter(4_000))
    }

    @Test fun aCheckWithNothingChangedWritesNoFavorites() = runBlocking {
        val hearts = mapOf("one" to New, "two" to "favorite")
        assertFalse(check(hearts, requestedAt = 100).isEmpty)
        driver.statements.clear()

        assertTrue(check(hearts, requestedAt = 200).isEmpty)

        assertEquals(listOf(TakeWriteLock, "UPDATE favorite_sync_state SET"), driver.writes())
        assertEquals(TakeWriteLock, driver.statements.first().take(TakeWriteLock.length))
        assertEquals(FavoriteCheckTimes(200, 200), favorites.checkTimes(home, Scope))
    }

    @Test fun aCheckIsSavedWholeOrNotAtAll() = runBlocking {
        check(mapOf("one" to New), requestedAt = 100)
        val before = rows()
        val names = artistNames()
        driver.beforeStatement = { sql -> if (sql.startsWith("INSERT INTO favorite_item") && rows().any { it[1] == "album" && it[2] == "two" }) error("Stopped") }

        assertFailsWith<IllegalStateException> { check(mapOf("two" to New), requestedAt = 200) }

        driver.beforeStatement = {}
        assertEquals(before, rows())
        assertEquals(names, artistNames())
        assertEquals(FavoriteCheckTimes(100, 100), favorites.checkTimes(home, Scope))
        // Nor does it count as an answer.
        assertEquals(setOf("two"), answer(ServerHeart("two", New), requestedAt = 150))
    }

    @Test fun anAnswerThatIsNotWholeOnlyAdds() = runBlocking {
        check(mapOf("one" to New, "two" to New), requestedAt = 100)

        val changes = check(mapOf("one" to Newer, "two" to null, "three" to New), requestedAt = 200, failure = Exception("Cut short"))

        assertEquals(FavoriteKind.entries.associateWith { mapOf<String, String?>("one" to Newer, "three" to New) }, changes.byKind)
        assertEquals(mapOf("one" to Newer, "two" to New, "three" to New), albums())
        assertEquals(FavoriteCheckTimes(200, 100), favorites.checkTimes(home, Scope))
        assertEquals(listOf(Scope, Scope, Scope), listOf("one", "two", "three").map(::scopeOf))

        check(mapOf("one" to New), scope = "never whole", requestedAt = 300, failure = Exception("Cut short"))
        assertEquals(FavoriteCheckTimes(300, null), favorites.checkTimes(home, "never whole"))
    }

    @Test fun anUnsentChangeAndANewerChangeWinOverACheck() = runBlocking {
        val ids = listOf("added, unsent", "removed, unsent", "added since", "removed since")
        // All four were seen in the scope, so that one left out would be removed.
        check(ids.associateWith { New }, requestedAt = 100)
        now = 5_000
        PendingActions.forEach { (kind, action) ->
            ids.forEach { favorites.setFavorite(home, kind, it, Newer.takeIf { _ -> it.startsWith("added") }) }
            listOf("added, unsent" to true, "removed, unsent" to false).forEach { (id, favorite) ->
                catalog.pendingProviderActions.enqueuePendingProviderAction(home, action, id, boolValue = favorite)
            }
        }
        val expected = mapOf("added, unsent" to Newer, "added since" to Newer)

        // As the server has them from before the change, and with the hearts left out.
        listOf(mapOf("removed, unsent" to New, "removed since" to New), emptyMap(), ids.associateWith { New }).forEach { server ->
            assertEquals(emptyMap(), check(server, requestedAt = 4_000).byKind, "$server")
            FavoriteKind.entries.forEach { assertEquals(expected, memory.savedHearts(home, it), "$it $server") }
        }

        // An unsent change is newer than every answer; a change that was sent is not.
        val changes = check(mapOf("removed, unsent" to New, "removed since" to New), requestedAt = 6_000)
        assertEquals(FavoriteKind.entries.associateWith { mapOf("added since" to null, "removed since" to New) }, changes.byKind)
        assertEquals(mapOf("added, unsent" to Newer, "removed since" to New), albums())
    }

    /** A page tells about its items, also that one is no favorite; a check leaves those out. */
    @Test fun aLateListPageDoesNotUndoACheck() = runBlocking {
        check(mapOf("gone" to New, "dated" to New), requestedAt = 50)
        check(mapOf("new" to New, "dated" to Newer), requestedAt = 200)

        val page = arrayOf(ServerHeart("gone", New), ServerHeart("new", null), ServerHeart("dated", New), ServerHeart("never saved", New))
        FavoriteKind.entries.forEach { kind ->
            assertEquals(emptySet(), answer(*page, kind = kind, requestedAt = 100), kind.name)
            assertEquals(mapOf("new" to New, "dated" to Newer), memory.savedHearts(home, kind), kind.name)
        }
        // A check says nothing about what it leaves out of other folders.
        assertEquals(setOf("never saved"), favorites.saveServerHearts(home, FavoriteKind.Album, "other", listOf(ServerHeart("never saved", New)), 100).of(FavoriteKind.Album).keys)
        // Nor about another server.
        assertEquals(setOf("never saved"), favorites.saveServerHearts(work, FavoriteKind.Album, Scope, listOf(ServerHeart("never saved", New)), 100).of(FavoriteKind.Album).keys)
        // A page that was asked for later is right again.
        assertEquals(setOf("gone", "new"), answer(ServerHeart("gone", New), ServerHeart("new", null), kind = FavoriteKind.Track, requestedAt = 300))
    }

    @Test fun aLateCheckDoesNotUndoAListPageOrANewerCheck() = runBlocking {
        check(mapOf("gone" to New, "kept" to New), requestedAt = 50)
        FavoriteKind.entries.forEach {
            answer(ServerHeart("gone", null), ServerHeart("kept", New), ServerHeart("new", New), kind = it, requestedAt = 200)
        }
        assertEquals(emptyMap(), check(mapOf("gone" to New), requestedAt = 100).byKind)
        assertEquals(mapOf("kept" to New, "new" to New), albums())

        check(mapOf("kept" to New), requestedAt = 400)
        assertEquals(emptyMap(), check(mapOf("gone" to New, "never saved" to New), requestedAt = 300).byKind)
        assertEquals(setOf("kept", "new"), albums().keys)
    }

    @Test fun aCheckOfOtherFoldersRemovesNothing() = runBlocking {
        check(mapOf("of a" to New, "of both" to New), scope = "a", requestedAt = 100)

        val changes = check(mapOf("of b" to New, "of both" to New), scope = "b", requestedAt = 200)

        assertEquals(FavoriteKind.entries.associateWith { mapOf<String, String?>("of b" to New) }, changes.byKind)
        assertEquals(setOf("of a", "of both", "of b"), albums().keys)
        assertEquals(FavoriteKind.entries.map { FavoriteKey(it, "of a") }.toSet(), favorites.favoritesToLookUp(home, "b", 20).toSet())
        assertEquals(emptyList(), favorites.favoritesToLookUp(work, "b", 20))
        assertEquals(FavoriteCheckTimes(200, 200), favorites.checkTimes(home, "b"))
    }

    /** It gives its favorites the other folders, so what was known about the first ones does not hold any more. */
    @Test fun goingBackToTheFoldersFromBeforeNeedsACheck() = runBlocking {
        check(mapOf("one" to New), scope = "a", requestedAt = 100)
        favorites.saveCheck(work, "a", FavoritesAnswer(emptyList(), emptyList(), emptyList(), failure = null), 100)
        // It lists none, so all stay where they were.
        check(emptyMap(), scope = "b", requestedAt = 200, failure = Exception("Cut short"))
        assertEquals(FavoriteCheckTimes(100, 100), favorites.checkTimes(home, "a"))
        assertEquals(listOf("one"), favorites.favoriteArtists(home, "a").map { it.id.value })

        check(mapOf("one" to New), scope = "b", requestedAt = 300)
        assertEquals(null, favorites.checkTimes(home, "a"))
        assertEquals(FavoriteCheckTimes(300, 300), favorites.checkTimes(home, "b"))
        assertEquals(FavoriteCheckTimes(100, 100), favorites.checkTimes(work, "a"))

        check(mapOf("one" to New), scope = "a", requestedAt = 400)
        assertEquals(listOf("one"), favorites.favoriteArtists(home, "a").map { it.id.value })
        assertEquals(null, favorites.checkTimes(home, "b"))
    }

    /** Folder 2 always refuses, for example because it is gone on the server, so no answer for both is whole. */
    @Test fun aPartialCheckGivesListedFavoritesItsFolders() = runBlocking {
        val refused = Exception("No such folder")
        suspend fun artists(scope: String) = favorites.favoriteArtists(home, scope).map { it.id.value }.toSet()
        check(mapOf("of 1" to New, "dated since" to New), scope = "1", requestedAt = 100)
        check(mapOf("of 2" to New), scope = "2", requestedAt = 200)

        val changes = check(mapOf("of 1" to New, "dated since" to Newer, "new" to New), scope = "1 and 2", requestedAt = 300, failure = refused)

        assertEquals(mapOf<String, String?>("dated since" to Newer, "new" to New), changes.of(FavoriteKind.Artist))
        assertEquals(setOf("of 1", "dated since", "new"), artists("1 and 2"))
        assertEquals(setOf("of 1", "dated since", "of 2", "new"), albums().keys)
        assertEquals(FavoriteCheckTimes(300, null), favorites.checkTimes(home, "1 and 2"))
        // What was known about the folders from before does not hold any more, so going back to them is due at once.
        assertEquals(null, favorites.checkTimes(home, "2"))
        // A late answer for them does not take the favorites back.
        check(mapOf("of 1" to New), scope = "1", requestedAt = 250)
        assertEquals(setOf("of 1", "dated since", "new"), artists("1 and 2"))

        check(mapOf("of 1" to New, "dated since" to Newer), scope = "1", requestedAt = 400)
        assertEquals(setOf("of 1", "dated since"), artists("1"))
        assertEquals(null, favorites.checkTimes(home, "1 and 2"))
    }

    /** That the server was once asked for everything stays known, whichever times are removed. */
    @Test fun aPartialCheckDoesNotForgetTheFirstWholeOne() = runBlocking {
        check(mapOf("one" to New), scope = "1", requestedAt = 100)
        check(mapOf("one" to New), scope = "1 and 2", requestedAt = 200, failure = Exception("No such folder"))
        check(mapOf("one" to New), scope = "3", requestedAt = 300, failure = Exception("No such folder"))

        favorites.addHearts(home, FavoriteKind.Track, mapOf("from a download" to New))

        assertEquals(setOf("one"), memory.savedHearts(home, FavoriteKind.Track).keys)
        assertEquals(null, favorites.checkTimes(home, "1"))
    }

    @Test fun aLateCheckOfTheFoldersFromBeforeChangesNoFolders() = runBlocking {
        check(mapOf("one" to New, "gone" to New), scope = "a", requestedAt = 100)
        check(mapOf("one" to New), scope = "b", requestedAt = 300)

        for (failure in listOf(null, Exception("Cut short"))) {
            check(mapOf("one" to New, "late" to New), scope = "a", requestedAt = 200, failure = failure)

            assertEquals(FavoriteCheckTimes(300, 300), favorites.checkTimes(home, "b"))
            assertEquals(null, favorites.checkTimes(home, "a"))
            assertEquals(listOf("b", "a", ""), listOf("one", "gone", "late").map(::scopeOf))
        }

        // A time in the future is from a wrong clock.
        now = 250
        check(mapOf("one" to New), scope = "a", requestedAt = 250)
        assertEquals(FavoriteCheckTimes(250, 250), favorites.checkTimes(home, "a"))
        assertEquals(null, favorites.checkTimes(home, "b"))
    }

    private suspend fun shown(vararg received: Pair<String, String?>) =
        favorites.heartsToShow(home, FavoriteKind.Album, received.map { (id, date) -> ServerHeart(id, date) })

    /** The rest is not known to storage, which may just not have been asked for it yet. */
    @Test fun beforeTheFirstWholeCheckReceivedHeartsAreShown() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "saved", New)
        unsent(FavoriteKind.Album, "unsent removal", favorite = false)
        favorites.setFavorite(home, FavoriteKind.Album, "removed", null)
        check(emptyMap(), requestedAt = 100, failure = Exception("Cut short"))

        assertEquals(
            mapOf("one" to New, "two" to null, "saved" to New, "unsent removal" to null, "removed" to null),
            shown("one" to New, "two" to null, "saved" to null, "unsent removal" to New, "removed" to New),
        )
        assertEquals(emptyMap(), shown())
    }

    @Test fun afterAWholeCheckOfAnyFoldersTheSavedHeartsAreShown() = runBlocking {
        check(mapOf("added" to New), scope = "1", requestedAt = 100)
        listOf("1 and 2" to 200L, "1 and 2" to 300L).forEach { (scope, requestedAt) ->
            assertEquals(mapOf("added" to New, "removed" to null), shown("added" to null, "removed" to New))
            // Not whole, and it replaces the times of the other folders.
            check(mapOf("added" to New), scope, requestedAt, failure = Exception("No such folder"))
        }
    }

    /** At most 999 values fit in one statement, and there is none for each item. */
    @Test fun aPlaylistOf5000TracksIsReadInParts() = runBlocking {
        val received = List(5_000) { ServerHeart("$it", Newer) }
        favorites.setFavorite(home, FavoriteKind.Track, "4999", New)
        unsent(FavoriteKind.Track, "4998", favorite = false)
        for (isChecked in listOf(false, true)) {
            if (isChecked) check(mapOf("4999" to New), requestedAt = 2_000)
            driver.statements.clear()

            val shown = favorites.heartsToShow(home, FavoriteKind.Track, received + received)

            assertTrue(driver.statements.size <= 10, "${driver.statements.size}")
            assertEquals(emptyList(), driver.writes())
            assertEquals(5_000, shown.size)
            assertEquals(mapOf("4999" to New, "4998" to null), shown.filterKeys { it in setOf("4999", "4998") })
            assertEquals(if (isChecked) 1 else 4_999, shown.values.count { it != null })
        }

        val callers = Thread.currentThread()
        val threads = mutableSetOf<Thread>()
        driver.beforeStatement = { threads += Thread.currentThread() }
        start(kotlinx.coroutines.Dispatchers.Default).favorites.heartsToShow(home, FavoriteKind.Track, received)
        assertTrue(threads.isNotEmpty() && callers !in threads)
    }

    /** A page waits for each of them, behind everything else that storage has to do. */
    @Test fun anOpenedPageNeedsOneStorageCall() = runBlocking {
        val calls = CountingDispatcher()
        val stored = start(calls).favorites.also { it.awaitSavedHearts() }
        val pageHearts = PageHearts(stored) { _, _ -> }
        val heart = listOf(ServerHeart("one", New))
        val album = mapOf(FavoriteKind.Artist to emptyList(), FavoriteKind.Album to heart, FavoriteKind.Track to heart)
        val artist = FavoriteKind.entries.associateWith { heart }
        for (page in listOf(album, artist)) {
            calls.dispatched = 0
            val shown = pageHearts.ofAnswer(home, server, page, 1_001)
            assertEquals(1, calls.dispatched, "An answer with ${page.filterValues { it.isNotEmpty() }.keys}")
            assertEquals(page.filterValues { it.isNotEmpty() }.mapValues { mapOf<String, String?>("one" to New) }, shown.byKind)
        }

        calls.dispatched = 0
        pageHearts.ofCopies(home, server, mapOf(FavoriteKind.Track to heart))
        assertEquals(1, calls.dispatched, "Saved tracks")
    }

    /** Else the pages would get some changes of an answer twice, or never. */
    @Test fun aPageIsSavedWholeOrNotAtAll() = runBlocking {
        val handedOut = mutableListOf<Map<FavoriteKind, Map<String, String?>>>()
        val pageHearts = PageHearts(favorites) { _, changes -> handedOut += changes.byKind }
        val page = FavoriteKind.entries.associateWith { listOf(ServerHeart("one", New)) }
        var tracks = 0
        driver.beforeStatement = { if (it.startsWith("INSERT INTO favorite_item") && ++tracks % 3 == 0) error("disk I/O error") }

        assertTrue(pageHearts.ofAnswer(home, server, page, 1_001).isEmpty)
        assertEquals(emptyList(), rows())
        assertEquals(emptyList(), handedOut)

        driver.beforeStatement = {}
        // The answer that failed does not count as one.
        assertEquals(page.mapValues { mapOf<String, String?>("one" to New) }, pageHearts.ofAnswer(home, server, page, 1_000).byKind)
        assertEquals(3, rows().size)
        assertEquals(1, handedOut.size)
    }

    /** With and without a whole check, and in every kind at once. */
    @Test fun aPageShowsWhatStorageKnowsBetter() = runBlocking {
        val handedOut = mutableListOf<Map<FavoriteKind, Map<String, String?>>>()
        val pageHearts = PageHearts(favorites) { _, changes -> handedOut += changes.byKind }
        for (isChecked in listOf(false, true)) {
            now = 1_000
            FavoriteKind.entries.forEach { kind ->
                favorites.setFavorite(home, kind, "unsent", New)
                unsent(kind, "unsent", favorite = true)
                favorites.setFavorite(home, kind, "undated", New)
            }
            if (isChecked) check(mapOf("undated" to New), requestedAt = 1_001)
            now = 3_000
            FavoriteKind.entries.forEach { kind ->
                favorites.setFavorite(home, kind, "added", New)
                favorites.setFavorite(home, kind, "removed", null)
            }
            handedOut.clear()

            val page = listOf("unsent" to null, "added" to null, "removed" to New, "undated" to "favorite", "server" to Newer, "gone" to null)
            val shown = pageHearts.ofAnswer(home, server, FavoriteKind.entries.associateWith { page.map { (id, date) -> ServerHeart(id, date) } }, 2_000)

            val expected = mapOf("unsent" to New, "added" to New, "removed" to null, "undated" to New, "server" to Newer, "gone" to null)
            assertEquals(FavoriteKind.entries.associateWith { expected }, shown.byKind, "checked $isChecked")
            val changed = if (isChecked) emptyList() else listOf(FavoriteKind.entries.associateWith { mapOf<String, String?>("server" to Newer) })
            assertEquals(changed, handedOut, "checked $isChecked")
        }
    }

    @Test fun anAnswerWith5000TracksIsSavedInParts() = runBlocking {
        val tracks = List(5_000) { ServerHeart("$it", if (it % 1_000 == 0) New else null) }
        favorites.awaitSavedHearts()
        driver.statements.clear()

        val shown = PageHearts(favorites) { _, _ -> }.ofAnswer(home, server, mapOf(FavoriteKind.Track to tracks + tracks), 1_001)

        assertEquals(5_000, shown.of(FavoriteKind.Track).size)
        assertEquals(setOf("0", "1000", "2000", "3000", "4000"), shown.of(FavoriteKind.Track).filterValues { it != null }.keys)
        assertEquals(6, driver.queriesOf("pending_provider_action"))
        assertEquals(12, driver.queriesOf("favorite_item"))
    }

    @Test fun aHeartSeenOnAPageOfAnotherFolderSurvivesTheNextCheck() = runBlocking {
        answer(ServerHeart("elsewhere", New), ServerHeart("here", New), requestedAt = 100)
        check(mapOf("here" to New), requestedAt = 200)
        assertEquals(mapOf("elsewhere" to New, "here" to New), albums())
        assertEquals(listOf(FavoriteKey(FavoriteKind.Album, "elsewhere")), favorites.favoritesToLookUp(home, Scope, 20))

        // Seen again, also by the scope that is selected now, it is still not known to be in it.
        answer(ServerHeart("elsewhere", Newer), requestedAt = 300)
        check(mapOf("here" to New), requestedAt = 400)
        assertEquals(mapOf("elsewhere" to Newer, "here" to New), albums())
    }

    /** It says where a check saw the item, which neither a page nor the user's own change can tell. */
    @Test fun onlyACheckChangesTheFolderScope() = runBlocking {
        now = 50
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)
        assertEquals(emptyMap(), check(mapOf("one" to New), requestedAt = 100).byKind.filterKeys { it == FavoriteKind.Album })
        assertEquals(listOf(home, "album", "one", New, Scope, "100"), rows().single { it[1] == "album" })

        favorites.setFavorite(home, FavoriteKind.Album, "one", Newer)
        now = 2_000
        favorites.saveServerHearts(home, FavoriteKind.Album, "other", listOf(ServerHeart("one", New)), 1_500)
        assertEquals(listOf(home, "album", "one", New, Scope, "1500"), rows().single { it[1] == "album" })
    }

    @Test fun lookUpsTakeTurns() = runBlocking {
        val ids = List(45) { "%02d".format(it) }
        answer(*ids.map { ServerHeart(it, New) }.toTypedArray(), requestedAt = 100)
        suspend fun round(): List<String> {
            now += 1_000
            return favorites.favoritesToLookUp(home, Scope, 20).map { key ->
                assertTrue(favorites.saveLookUp(home, key, ServerHeart(key.id, New), now).isEmpty)
                key.id
            }
        }

        val rounds = List(3) { round() }

        assertEquals(List(3) { 20 }, rounds.map { it.size })
        assertEquals(ids.toSet(), rounds.flatten().toSet())
        assertEquals(40, rounds.take(2).flatten().toSet().size)
        // The third had the last five and began again with the first.
        assertEquals(rounds[0].take(15).toSet(), rounds[2].toSet() - (ids.toSet() - rounds.take(2).flatten().toSet()))

        // Never verified comes before all of them.
        favorites.setFavorite(home, FavoriteKind.Track, "never verified", New)
        assertEquals("never verified", favorites.favoritesToLookUp(home, Scope, 20).first().id)
    }

    /** Else those looked up since would be the longest ago for years, and the others never have a turn. */
    @Test fun aTimeInTheFutureKeepsNoTurn() = runBlocking {
        now = 1_000_000
        answer(ServerHeart("one", New), ServerHeart("two", New), requestedAt = now)
        now = 5_000
        val order = List(3) {
            now += 1_000
            favorites.favoritesToLookUp(home, Scope, 1).single().also { favorites.saveLookUp(home, it, null, now) }.id
        }
        assertEquals(listOf("one", "two", "one"), order)
    }

    @Test fun whatWaitsToBeSentIsNotLookedUp() = runBlocking {
        PendingActions.forEach { (kind, action) ->
            listOf("unsent", "sent").forEach { favorites.setFavorite(home, kind, "$it ${kind.name}", New) }
            catalog.pendingProviderActions.enqueuePendingProviderAction(home, action, "unsent ${kind.name}", boolValue = true)
            // Neither is about this item.
            catalog.pendingProviderActions.enqueuePendingProviderAction(work, action, "sent ${kind.name}", boolValue = true)
            catalog.pendingProviderActions.enqueuePendingProviderAction(home, "submit_listen", "sent ${kind.name}", longValue = 1)
        }
        assertEquals(FavoriteKind.entries.map { FavoriteKey(it, "sent ${it.name}") }.toSet(), favorites.favoritesToLookUp(home, Scope, 20).toSet())
    }

    @Test fun aRefusedLookUpLosesItsTurn() = runBlocking {
        answer(ServerHeart("one", New), ServerHeart("two", New), requestedAt = 100)
        val one = FavoriteKey(FavoriteKind.Album, "one")
        assertEquals(listOf(one), favorites.favoritesToLookUp(home, Scope, 1))

        now = 2_000
        assertTrue(favorites.saveLookUp(home, one, heart = null, requestedAtEpochMillis = 2_000).isEmpty)

        assertEquals(listOf(FavoriteKey(FavoriteKind.Album, "two"), one), favorites.favoritesToLookUp(home, Scope, 20))
        assertEquals(mapOf("one" to New, "two" to New), albums())
        // It was no answer about the heart.
        assertEquals(setOf("one"), answer(ServerHeart("one", null), requestedAt = 1_500))
    }

    @Test fun aLookUpKeepsTheFolderScope() = runBlocking {
        check(mapOf("dated" to New, "gone" to New), scope = "a", requestedAt = 100)
        now = 2_000
        suspend fun lookUp(id: String, heart: String?, requestedAt: Long = 2_000) =
            favorites.saveLookUp(home, FavoriteKey(FavoriteKind.Album, id), ServerHeart(id, heart), requestedAt).byKind

        assertEquals(mapOf(FavoriteKind.Album to mapOf<String, String?>("dated" to Newer)), lookUp("dated", Newer))
        assertEquals(mapOf(FavoriteKind.Album to mapOf<String, String?>("gone" to null)), lookUp("gone", null))

        assertEquals(listOf(listOf(home, "album", "dated", Newer, "a", "2000")), rows().filter { it[1] == "album" })
        // It has the rules of every other answer.
        assertEquals(emptyMap(), lookUp("gone", New, requestedAt = 1_500))
        now = 3_000
        favorites.setFavorite(home, FavoriteKind.Album, "dated", New)
        assertEquals(emptyMap(), lookUp("dated", null, requestedAt = 2_500))
        assertEquals(mapOf("dated" to New), albums())
        assertEquals("2500", rows().single { it[1] == "album" }[5])
    }

    @Test fun anOldDownloadDoesNotBringBackARemovedHeart() = runBlocking {
        check(mapOf("one" to New), requestedAt = 100, failure = Exception("Cut short"))
        favorites.addHearts(home, FavoriteKind.Track, mapOf("before the first whole check" to New))
        assertEquals(setOf("one", "before the first whole check"), memory.savedHearts(home, FavoriteKind.Track).keys)

        check(mapOf("removed" to New), requestedAt = 200)
        check(emptyMap(), requestedAt = 300)
        val before = rows()
        // Also for other folders, and when nobody remembers the answers.
        start().favorites.addHearts(home, FavoriteKind.Track, mapOf("removed" to New, "unknown" to New))
        assertEquals(before, rows())

        favorites.addHearts(work, FavoriteKind.Track, mapOf("of another server" to New))
        assertEquals(setOf("of another server"), memory.savedHearts(work, FavoriteKind.Track).keys)
    }

    @Test fun aCheckOfADeletedServerSavesNothing() = runBlocking {
        check(mapOf("one" to New), requestedAt = 100)
        catalog.serverData.deleteServer(home)

        assertTrue(check(mapOf("one" to New), requestedAt = 200).isEmpty)
        assertTrue(favorites.saveLookUp(home, FavoriteKey(FavoriteKind.Album, "one"), ServerHeart("one", New), 300).isEmpty)

        assertEquals(emptyList(), rows())
        assertEquals(0L, memory.queryLong("SELECT COUNT(*) FROM favorite_sync_state"))
        assertEquals(emptySet(), artistNames())
    }

    @Test fun moreHeartsThanOneStatementHoldsAreAllCompared() = runBlocking {
        val ids = (1..2_001).map { "album-$it" }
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
    ): Set<String> = favorites.saveServerHearts(home, kind, Scope, hearts.toList(), requestedAt).of(kind).keys

    /** An answer with the same [hearts] of every kind. */
    private suspend fun check(hearts: Map<String, String?>, scope: String = Scope, requestedAt: Long, failure: Exception? = null): FavoriteChanges {
        val items = hearts.map { (id, date) -> ServerHeart(id, date) }
        val artists = hearts.map { (id, date) -> Artist(ArtistId(id), "Name of $id", date) }
        return favorites.saveCheck(home, scope, FavoritesAnswer(artists, items, items, failure), requestedAt)
    }

    private fun artistNames() = memory.queryRows("SELECT artist_name FROM favorite_artist_activity", columns = 1).map { it.single() }.toSet()

    private fun scopeOf(album: String) = rows().single { it[1] == "album" && it[2] == album }[4]

    private fun albums() = memory.savedHearts(home, FavoriteKind.Album)

    private fun rows() = memory.queryRows(
        "SELECT source_id, kind, remote_id, favorited_at_iso8601, catalog_key, last_verified_at_epoch_millis FROM favorite_item",
        columns = 6,
    )

    private fun changedRows(): Long = memory.queryLong("SELECT total_changes()")

    /** Stores a change in place of an older one, and returns its ID. */
    private suspend fun unsent(kind: FavoriteKind, id: String, favorite: Boolean): Long {
        val action = PendingActions.getValue(kind)
        val pending = catalog.pendingProviderActions
        pending.enqueuePendingProviderAction(home, action, id, boolValue = favorite, replaceMatchingEntityAction = true)
        return pending.pendingProviderActions(home).single { it.actionType == action && it.entityId == id }.id
    }

    private suspend fun settle(id: Long, heart: ServerHeart?, requestedAt: Long): Map<FavoriteKind, Map<String, String?>> =
        catalog.pendingProviderActions.settlePendingProviderAction(id, heart, requestedAt).byKind

    private suspend fun StorageCoreRepositoryCatalog.sendPendingActions() =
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
private const val Day = 24 * 60 * 60 * 1_000L

private val server = object : MediaProvider by AlbumServer(emptyList()) {
    override val capabilities = AlbumServer(emptyList()).capabilities.copy(
        supportsArtistFavorites = true, supportsAlbumFavorites = true, supportsTrackFavorites = true)
}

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
