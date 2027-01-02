package app.naviamp.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ProviderId
import app.naviamp.domain.TrackId
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteCheckResult
import app.naviamp.domain.library.FavoriteChecker
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.PendingActionSubmitListen
import app.naviamp.domain.provider.ProviderFailure
import app.naviamp.domain.provider.ProviderFailureKind
import app.naviamp.domain.provider.UnsentChangeSender
import app.naviamp.domain.provider.pendingAction
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Checks with the real store, for a server that sends dates and one that does not. */
class FavoriteCheckStorageTest {
    private val memory = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { driver ->
        NaviampStorageDatabase.Schema.create(driver)
        driver.execute(null, "PRAGMA foreign_keys=ON", 0)
    }
    private val driver = RecordingDriver(memory)
    private var now = 1_000 * Hour
    private val catalog = start()
    private val navidrome = ScriptedServer("navidrome", sendsDates = true)
    private val jellyfin = ScriptedServer("jellyfin", sendsDates = false)

    init {
        driver.addServer(navidrome.name)
        driver.addServer(jellyfin.name)
    }

    /** The stores as a start of the app makes them. */
    private fun start() = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(InlineDispatcher), PassthroughStorageCredentialProtector,
        { now }, "test.db", cachedAudioFileExists = { true }, downloadedAudioFileExists = { true },
        deleteKnownAudioCacheFile = { true }, deleteKnownDownloadFile = { true }, audioFolderAvailable = { true },
    )

    @AfterTest fun close() = memory.close()

    @Test fun changesOnEachSideComeTogether() = onEachServer { server ->
        listOf("removed there", "removed here", "kept").forEach { server.hearts[it] = Old }
        assertEquals(setOf("removed there", "removed here", "kept"), check(server).keys)

        server.hearts -= "removed there"
        server.hearts["added there"] = New
        changeHere(server, "removed here", null)
        server.hearts -= "removed here"
        changeHere(server, "added here", New)
        server.hearts["added here"] = New

        // Only what this device did not know yet.
        assertEquals(setOf("removed there", "added there"), check(server).keys)
        assertEquals(setOf("kept", "added there", "added here"), saved(server).keys)
        assertEquals(emptyMap(), check(server))
    }

    @Test fun changesMadeOfflineWinUntilTheyAreSent() = onEachServer { server ->
        server.hearts["removed here"] = Old
        check(server)
        val unsent = catalog.pendingProviderActions
        changeOffline(server)

        assertEquals(emptyMap(), check(server))
        assertEquals(mapOf("added here" to New), saved(server))
        assertEquals(emptyList(), server.lookedUp)

        unsent.pendingProviderActions(server.name).forEach { unsent.deletePendingProviderAction(it.id) }
        server.hearts -= "removed here"
        server.hearts["added here"] = Newer
        check(server)
        assertEquals(mapOf("added here" to if (server.sendsDates) Newer else New), saved(server))
    }

    /** Three lost connections end a run, and these would be the first three each time. */
    @Test fun heartsThatNeverGetThroughDoNotBlockListens() = runBlocking {
        val listens = mutableListOf<String>()
        val server = object : MediaProvider by navidrome {
            override suspend fun lookUpFavorite(key: FavoriteKey) = error("The look-up found another item")
            override suspend fun submitListen(trackId: TrackId, startedAtEpochMillis: Long) { listens += trackId.value }
        }
        val unsent = catalog.pendingProviderActions
        FavoriteKind.entries.forEach { unsent.enqueuePendingProviderAction(navidrome.name, it.pendingAction, "stuck", boolValue = true) }
        unsent.enqueuePendingProviderAction(navidrome.name, PendingActionSubmitListen, "song", longValue = 7)
        val sender = UnsentChangeSender(unsent) { now }

        repeat(2) { now += Hour; sender.send(navidrome.name, server) }

        assertEquals(listOf("song"), listens)
        assertEquals(listOf("stuck"), unsent.pendingProviderActions(navidrome.name).map { it.entityId }.distinct())
    }

    @Test fun aChangeThatIsGivenUpMakesWayForTheServersHeart() = onEachServer { server ->
        server.hearts["removed here"] = Old
        check(server)
        changeOffline(server)
        val refusing = object : MediaProvider by server {
            override suspend fun setArtistFavorite(artistId: ArtistId, favorite: Boolean) = throw Refusal()
            override suspend fun setAlbumFavorite(albumId: AlbumId, favorite: Boolean) = throw Refusal()
            override suspend fun setTrackFavorite(trackId: TrackId, favorite: Boolean) = throw Refusal()
        }
        val sender = UnsentChangeSender(catalog.pendingProviderActions) { now }
        repeat(4) {
            now += 24 * Hour
            assertTrue(sender.send(server.name, refusing, mayGiveUp = true).changes.isEmpty)
        }
        assertEquals(setOf("added here"), saved(server).keys)
        now += 24 * Hour

        val result = sender.send(server.name, refusing, mayGiveUp = true)

        assertEquals(6, result.lost.size)
        FavoriteKind.entries.forEach { assertEquals(setOf("removed here", "added here"), result.changes.byKind[it]?.keys) }
        assertEquals(setOf("removed here"), saved(server).keys)
        assertEquals(emptyList(), catalog.pendingProviderActions.pendingProviderActions(server.name))
        assertEquals(emptyMap(), check(server))
    }

    @Test fun favoritesOfOtherFoldersStayAsLongAsTheServerHasThem() = onEachServer { server ->
        mapOf("in a" to "a", "removed in a" to "a", "in b" to "b").forEach { (id, folder) ->
            server.hearts[id] = Old
            server.folderOf[id] = folder
        }
        server.folders = listOf("a")
        assertEquals(setOf("in a", "removed in a"), check(server).keys)

        server.folders = listOf("b")
        assertEquals(0, checker().millisUntilDue(server.name, server))
        server.hearts -= "removed in a"
        assertEquals(setOf("removed in a", "in b"), check(server).keys)
        assertEquals(setOf("in a", "in b"), saved(server).keys)

        server.folders = listOf("a")
        server.hearts -= "in a"
        assertEquals(setOf("in a"), check(server).keys)
        assertEquals(setOf("in b"), saved(server).keys)
    }

    @Test fun anAnswerWithoutDatesKeepsTheSavedDates() = runBlocking {
        changeHere(jellyfin, "liked here", Old)
        listOf("liked here", "liked there", "elsewhere").forEach { jellyfin.hearts[it] = Newer }
        check(jellyfin)
        val dates = saved(jellyfin)
        assertEquals(Old, dates["liked here"])
        assertEquals(setOf("liked here", "liked there", "elsewhere"), dates.keys)

        // The second check looks it up.
        jellyfin.folders = listOf("a")
        jellyfin.folderOf += mapOf("liked here" to "a", "liked there" to "a", "elsewhere" to "b")
        assertEquals(emptyMap(), check(jellyfin))

        assertEquals(setOf("elsewhere"), jellyfin.lookedUp.map { it.id }.toSet())
        assertEquals(dates, saved(jellyfin))
    }

    @Test fun theHourSurvivesARestart() = onEachServer { server ->
        check(server)
        now += Hour / 4
        assertEquals(Hour * 3 / 4, FavoriteChecker(start().favorites) { now }.millisUntilDue(server.name, server))
    }

    @Test fun aServerDeletedDuringTheCheckEndsIt() = onEachServer { server ->
        server.hearts["one"] = Old
        server.beforeAnswer = { catalog.serverData.deleteServer(server.name) }

        assertEquals(FavoriteCheckResult.Ended, checker().check(server.name, server, { true }) { error("Nothing was saved") })

        assertEquals(emptyMap(), saved(server))
        assertEquals(0L, driver.queryLong("SELECT COUNT(*) FROM favorite_sync_state WHERE source_id = '${server.name}'"))
    }

    @Test fun aPartOfTheFavoritesRemovesNothing() = onEachServer { server ->
        server.hearts["not sent"] = Old
        check(server)
        server.hearts -= "not sent"
        server.hearts["sent"] = New
        server.failure = Exception("Cut short")

        assertEquals(setOf("sent"), check(server).keys)
        assertEquals(setOf("not sent", "sent"), saved(server).keys)
        assertEquals(Hour, checker().millisUntilDue(server.name, server))

        server.failure = null
        assertEquals(setOf("not sent"), check(server).keys)
    }

    @Test fun aLostConnectionInALookUpKeepsWhatCameBefore() = onEachServer { server ->
        mapOf("in a" to "a", "in b" to "b").forEach { (id, folder) ->
            server.hearts[id] = Old
            server.folderOf[id] = folder
        }
        server.folders = listOf("a")
        check(server)
        server.folders = listOf("b")
        server.beforeLookUp = { error("No connection") }

        assertEquals(setOf("in b"), check(server).keys)
        assertEquals(1, server.lookedUp.size)
        assertEquals(setOf("in a", "in b"), saved(server).keys)
        assertEquals(Hour, checker().millisUntilDue(server.name, server))
    }

    @Test fun aChangeMadeDuringARequestStays() = onEachServer { server ->
        listOf("removed here", "elsewhere").forEach { server.hearts[it] = Old }
        check(server)
        server.folders = listOf("a")
        server.folderOf["removed here"] = "a"
        server.beforeAnswer = {
            now += 1
            changeHere(server, "removed here", null)
            changeHere(server, "added here", New)
        }
        // The server has neither this nor "added here", but the user changes each again during its look-up.
        server.hearts -= "elsewhere"
        server.beforeLookUp = { key ->
            now += 1
            catalog.favorites.setFavorite(server.name, key.kind, key.id, New)
        }

        assertEquals(emptyMap(), check(server))
        assertEquals(mapOf("added here" to New, "elsewhere" to New), saved(server))
    }

    /** Storage finishes a write that has begun, and then cancels its caller. */
    @Test fun aCheckCancelledWhileItIsWrittenHandsOutWhatItSaved() = onEachServer { server ->
        server.hearts["one"] = Old
        val changes = mutableListOf<FavoriteChanges>()
        coroutineScope {
            lateinit var check: Job
            driver.beforeStatement = { if (it.startsWith("INSERT INTO favorite_sync_state")) check.cancel() }
            check = launch(start = CoroutineStart.LAZY) { checker().check(server.name, server, { true }) { changes += it } }
            check.join()
        }
        assertEquals(setOf("one"), saved(server).keys)
        assertEquals(FavoriteKind.entries.toSet(), changes.single().byKind.keys)
    }

    private fun onEachServer(test: suspend (ScriptedServer) -> Unit) = runBlocking { listOf(navidrome, jellyfin).forEach { test(it) } }

    private fun checker() = FavoriteChecker(catalog.favorites) { now }

    /** Every item is an artist, an album and a track at once; returns the changes, which are the same for all three. */
    private suspend fun check(server: ScriptedServer): Map<String, String?> {
        now += Hour
        var changes = FavoriteChanges.None
        val result = checker().check(server.name, server, { true }) { changes += it }
        assertEquals(FavoriteCheckResult.Answered(isWhole = server.failure == null), result)
        return FavoriteKind.entries.map { changes.byKind[it].orEmpty() }.distinct().single()
    }

    private suspend fun changeHere(server: ScriptedServer, id: String, date: String?) =
        FavoriteKind.entries.forEach { catalog.favorites.setFavorite(server.name, it, id, date) }

    private suspend fun changeOffline(server: ScriptedServer) {
        changeHere(server, "removed here", null)
        changeHere(server, "added here", New)
        FavoriteKind.entries.forEach {
            catalog.pendingProviderActions.enqueuePendingProviderAction(server.name, it.pendingAction, "removed here", boolValue = false)
            catalog.pendingProviderActions.enqueuePendingProviderAction(server.name, it.pendingAction, "added here", boolValue = true)
        }
    }

    private fun saved(server: ScriptedServer) = FavoriteKind.entries.map { driver.savedHearts(server.name, it) }.distinct().single()
}

private class ScriptedServer(val name: String, val sendsDates: Boolean) : MediaProvider by AlbumServer(emptyList()) {
    val hearts = mutableMapOf<String, String>()
    val folderOf = mutableMapOf<String, String>()
    var folders = emptyList<String>()
    /** Why the next answers are not whole. */
    var failure: Exception? = null
    var beforeAnswer: suspend () -> Unit = {}
    var beforeLookUp: suspend (FavoriteKey) -> Unit = {}
    val lookedUp = mutableListOf<FavoriteKey>()

    override val id = ProviderId(name)
    override val selectedMusicFolderIds get() = folders

    override suspend fun favorites(): FavoritesAnswer {
        beforeAnswer()
        val listed = hearts.keys.filter { folders.isEmpty() || folderOf[it] in folders }.map(::heart)
        return FavoritesAnswer(listed.map { Artist(ArtistId(it.id), it.id, it.favoritedAtIso8601) }, listed, listed, failure)
    }

    override suspend fun lookUpFavorite(key: FavoriteKey): ServerHeart {
        lookedUp += key
        beforeLookUp(key)
        return heart(key.id)
    }

    /** "favorite" is what Jellyfin's provider puts in place of a date. */
    private fun heart(id: String) = ServerHeart(id, hearts[id]?.let { if (sendsDates) it else "favorite" })
}

private class Refusal : Exception(), ProviderFailure {
    override val failureKind = ProviderFailureKind.Refused
}

private const val Hour = 60 * 60 * 1_000L
private const val Old = "2026-01-01T00:00:00Z"
private const val New = "2026-02-02T00:00:00Z"
private const val Newer = "2026-03-03T00:00:00Z"
