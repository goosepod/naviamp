package app.naviamp.storage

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
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class StorageFavoriteStoreTest {
    // In memory, so every statement shares the one connection that has foreign keys on.
    private val memory = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { driver ->
        NaviampStorageDatabase.Schema.create(driver)
        driver.execute(null, "PRAGMA foreign_keys=ON", 0)
    }
    private val driver = FailingDriver(memory, failAtStatement = 0, onlyInTransaction = false)
    private var now = 1_000L
    private val catalog = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(InlineDispatcher), PassthroughStorageCredentialProtector,
        { now }, "test.db", cachedAudioFileExists = { true }, downloadedAudioFileExists = { true },
        deleteKnownAudioCacheFile = { true }, deleteKnownDownloadFile = { true }, audioFolderAvailable = { true },
    )
    private val favorites = catalog.favorites
    private val home = saveServer("home")
    private val work = saveServer("work")

    @AfterTest fun close() = memory.close()

    @Test fun aHeartIsOneRow() = runBlocking {
        driver.completed.clear()
        val before = changedRows()

        favorites.setFavorite(home, FavoriteKind.Album, "one", New)

        assertEquals(1L, changedRows() - before)
        assertEquals(listOf("INSERT INTO favorite_item"), writes())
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
        mapOf(
            FavoriteKind.Artist to PendingActionArtistFavorite,
            FavoriteKind.Album to PendingActionAlbumFavorite,
            FavoriteKind.Track to PendingActionTrackFavorite,
        ).forEach { (kind, action) ->
            favorites.setFavorite(home, kind, "added", New)
            favorites.setFavorite(home, kind, "removed", null)
            catalog.pendingProviderActions.enqueuePendingProviderAction(home, action, "added", boolValue = true)
            catalog.pendingProviderActions.enqueuePendingProviderAction(home, action, "removed", boolValue = false)
            // Neither belongs to the item that is answered.
            catalog.pendingProviderActions.enqueuePendingProviderAction(work, action, "other", boolValue = false)
            catalog.pendingProviderActions.enqueuePendingProviderAction(home, "submit_listen", "other", longValue = 1)
            val before = rows()

            val changed = answer(ServerHeart("added", null), ServerHeart("removed", Newer), ServerHeart("other", Newer), kind = kind)

            assertEquals(setOf("other"), changed, kind.name)
            assertEquals(mapOf("added" to New, "other" to Newer), favorites.allFavorites(home, kind), kind.name)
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

    @Test fun moreHeartsThanOneStatementHoldsAreAllCompared() = runBlocking {
        val ids = (1..1_201).map { "album-$it" }
        assertEquals(ids.toSet(), answer(*ids.map { ServerHeart(it, New) }.toTypedArray()))
        assertEquals(emptySet(), answer(*ids.map { ServerHeart(it, New) }.toTypedArray()))

        assertEquals(ids.toSet(), albums().keys)
        // An ID asked twice, in different statements too, is no problem.
        assertEquals(ids.associateWith { New }, favorites.favorites(home, FavoriteKind.Album, ids + "missing" + ids))
        assertEquals(emptyMap(), favorites.favorites(home, FavoriteKind.Album, emptyList()))
    }

    @Test fun twoServersKeepTheirOwnHearts() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)
        favorites.setFavorite(work, FavoriteKind.Album, "one", Newer)
        favorites.setFavorite(work, FavoriteKind.Track, "one", New)

        favorites.setFavorite(home, FavoriteKind.Album, "one", null)

        assertEquals(emptyMap(), favorites.favorites(home, FavoriteKind.Album, listOf("one")))
        assertEquals(mapOf("one" to Newer), favorites.favorites(work, FavoriteKind.Album, listOf("one")))
        assertEquals(mapOf("one" to New), favorites.allFavorites(work, FavoriteKind.Track))
    }

    @Test fun deletingAServerRemovesItsHearts() = runBlocking {
        favorites.setFavorite(home, FavoriteKind.Album, "one", New)
        favorites.setFavorite(work, FavoriteKind.Album, "one", New)

        catalog.serverData.deleteServer(home)

        assertEquals(listOf(listOf(work, "album", "one", New, "", null)), rows())
    }

    private suspend fun answer(
        vararg hearts: ServerHeart,
        kind: FavoriteKind = FavoriteKind.Album,
        requestedAt: Long = 1_001,
    ): Set<String> = favorites.saveServerHearts(home, kind, Scope, hearts.toList(), requestedAt)

    private suspend fun albums() = favorites.allFavorites(home, FavoriteKind.Album)

    private fun rows() = memory.queryRows(
        "SELECT source_id, kind, remote_id, favorited_at_iso8601, catalog_key, last_verified_at_epoch_millis FROM favorite_item",
        columns = 6,
    )

    private fun changedRows(): Long = memory.queryLong("SELECT total_changes()")

    /** The first three words of every statement that writes, without the one that only takes the write lock. */
    private fun writes() = driver.completed.filterNot { it.startsWith("DELETE FROM pending_file WHERE 0") }
        .map { sql -> sql.split(Regex("""[\s(]+""")).take(3).joinToString(" ") }

    private fun saveServer(name: String): String = catalog.mediaSources.upsertProviderMediaSource(
        ProviderMediaSourceConnection(displayName = name, baseUrl = "https://$name.example.test", username = "listener",
            token = "token", salt = "salt"),
        cacheNamespace = name, providerId = "navidrome",
    ).id
}

private const val New = "2026-01-01T00:00:00Z"
private const val Newer = "2026-02-02T00:00:00Z"
private const val Scope = "folders"
