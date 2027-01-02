package app.naviamp.domain.library

import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderFailure
import app.naviamp.domain.provider.ProviderFailureKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

class FavoriteCheckerTest {
    private var now = 1_000 * Hour
    private val saved = FakeFavorites()
    private val server = FavoriteServer()
    private val checker = FavoriteChecker(saved) { now }
    private var isCurrent = true
    /** What the last check handed out, in order. */
    private val handedOut = mutableListOf<Map<FavoriteKind, Map<String, String?>>>()

    @Test
    fun theHourSurvivesARestartAndAWrongClock() = runTest {
        assertEquals(0, checker.millisUntilDue("home", server))
        check()
        assertEquals(Hour, checker.millisUntilDue("home", server))

        val restarted = FavoriteChecker(saved) { now }
        now += 20 * Minute
        assertEquals(40 * Minute, restarted.millisUntilDue("home", server))
        now += 40 * Minute - 1
        assertEquals(1, restarted.millisUntilDue("home", server))
        now += 1
        assertEquals(0, restarted.millisUntilDue("home", server))
        now += 100 * Hour
        assertEquals(0, restarted.millisUntilDue("home", server))

        // The clock was wrong at the last check, or is now.
        now -= 101 * Hour + 1
        assertEquals(0, restarted.millisUntilDue("home", server))
    }

    /** It can stay in the future until the next whole answer, and would make every look at the clock a check. */
    @Test
    fun onlyTheLastCheckDecides() = runTest {
        saved.checks[server.libraryCatalogKey] = FavoriteCheckTimes(now - 10 * Minute, lastWholeAtEpochMillis = now + Hour)
        assertEquals(50 * Minute, checker.millisUntilDue("home", server))
    }

    @Test
    fun anotherFolderScopeIsDueAtOnce() = runTest {
        server.folders = listOf("a")
        check()
        server.folders = listOf("b")
        assertEquals(0, checker.millisUntilDue("home", server))
        check()
        assertEquals(Hour, checker.millisUntilDue("home", server))
        // Also those from before, whose favorites have got the other folders.
        server.folders = listOf("a")
        assertEquals(0, checker.millisUntilDue("home", server))
    }

    @Test
    fun aCheckThatDidNotReachTheServerDoesNotCount() = runTest {
        listOf(ProviderFailureKind.Connection, ProviderFailureKind.SignIn).forEach { kind ->
            server.answer = { throw Failure(kind) }
            assertEquals(FavoriteCheckResult.NotReached(kind), check())
            assertEquals(0, checker.millisUntilDue("home", server), "$kind")
        }
        // The server refused, and sent a part.
        listOf(favoritesOf(failure = Failure(ProviderFailureKind.Refused)), favoritesOf("one", failure = Exception("Cut short"))).forEach { partial ->
            saved.checks.clear()
            server.answer = { partial }
            assertEquals(false, answered().isWhole)
            assertEquals(Hour, checker.millisUntilDue("home", server))
        }
        assertEquals(setOf("one"), albums())
    }

    @Test
    fun theStartTimeIsTakenBeforeTheRequest() = runTest {
        val startedAt = now
        server.answer = {
            now += Minute
            changeHere("added here", isFavorite = true)
            changeHere("removed here", isFavorite = false)
            now += Minute
            favoritesOf("removed here", "other")
        }
        // Without the time of the change, the check would remove it.
        saved.scopes[FavoriteKind.Album to "added here"] = server.libraryCatalogKey

        assertEquals(listOf(albumChanges("other" to New)), changes())

        assertEquals(setOf("added here", "other"), albums())
        assertEquals(startedAt, saved.checks.getValue(server.libraryCatalogKey).lastCheckAtEpochMillis)
    }

    @Test
    fun aHeartChangedDuringItsLookUpStays() = runTest {
        elsewhere("one")
        server.lookUp = {
            now += 1
            changeHere("one", isFavorite = true)
            null
        }
        assertEquals(emptyList(), changes())
        assertEquals(1, server.lookedUp.size)
        assertEquals(setOf("one"), albums())
    }

    @Test
    fun atMostTwentyItemsAreLookedUp() = runTest {
        val ids = List(45) { it.toString().padStart(2, '0') }
        elsewhere(*ids.toTypedArray())
        val rounds = List(3) {
            now += Hour
            server.lookedUp.clear()
            check()
            server.lookedUp.map { it.id }
        }
        assertEquals(listOf(LookUpsPerCheck, LookUpsPerCheck, LookUpsPerCheck), rounds.map { it.size })
        assertEquals(ids.toSet(), rounds.flatten().toSet())
    }

    @Test
    fun onlyAWholeAnswerLeadsToLookUps() = runTest {
        elsewhere("one")
        server.answer = { favoritesOf(failure = Exception("Cut short")) }
        assertEquals(false, answered().isWhole)
        assertEquals(emptyList(), server.lookedUp)

        server.answer = { favoritesOf() }
        assertEquals(true, answered().isWhole)
        assertEquals(listOf(FavoriteKey(FavoriteKind.Album, "one")), server.lookedUp)
    }

    @Test
    fun aRefusedLookUpDoesNotStopTheOthers() = runTest {
        elsewhere("refused", "gone")
        server.lookUp = { if (it.id == "refused") throw Failure(ProviderFailureKind.Refused) else null }

        assertEquals(listOf(albumChanges("gone" to null)), changes())

        assertEquals(setOf("refused"), albums())
        assertEquals(setOf("refused", "gone"), saved.lookedUpAt.keys.map { it.id }.toSet())
    }

    @Test
    fun aLostConnectionEndsTheLookUps() = runTest {
        listOf(ProviderFailureKind.Connection, ProviderFailureKind.SignIn).forEach { kind ->
            saved.hearts.clear()
            saved.lookedUpAt.clear()
            elsewhere("gone", "failing", "next")
            server.answer = { favoritesOf("new $kind") }
            server.lookUp = { if (it.id == "failing") throw Failure(kind) else null }
            suspend fun lookedUp(): List<String> {
                server.lookedUp.clear()
                assertTrue(answered().isWhole)
                assertEquals(Hour, checker.millisUntilDue("home", server))
                return server.lookedUp.map { it.id }
            }

            assertEquals(listOf("gone", "failing"), lookedUp(), "$kind")
            assertEquals(listOf(albumChanges("new $kind" to New), albumChanges("gone" to null)), handedOut)
            assertTrue(albums().containsAll(setOf("failing", "next")))
            // The server may fail after some requests, whatever they ask for. So the item comes first now.
            assertEquals(listOf("failing"), lookedUp(), "$kind")
            // It failed again, so it may be the reason, and would keep the others from their turn.
            assertEquals(listOf("next", "failing"), lookedUp(), "$kind")
        }
    }

    @Test
    fun aGoneItemLosesItsHeart() = runTest {
        elsewhere("gone", "no favorite", "dated")
        server.lookUp = { key ->
            when (key.id) {
                "gone" -> null
                "dated" -> ServerHeart(key.id, New)
                else -> ServerHeart(key.id, null)
            }
        }
        assertEquals(listOf("gone" to null, "no favorite" to null, "dated" to New).map { albumChanges(it) }, changes())
        assertEquals(setOf("dated"), albums())
    }

    @Test
    fun aServerSwitchEndsTheCheck() = runTest {
        elsewhere("one", "two")
        val before = albums()

        server.answer = { favoritesOf("new").also { isCurrent = false } }
        assertEquals(FavoriteCheckResult.Ended, check())
        // What the old server's failure says does not concern the new one.
        server.answer = { isCurrent = false; throw Failure(ProviderFailureKind.Connection) }
        assertEquals(FavoriteCheckResult.Ended, check())
        assertEquals(before, albums())
        assertEquals(emptyMap(), saved.checks.toMap())

        server.answer = { favoritesOf("new") }
        server.lookUp = { isCurrent = false; null }
        assertEquals(FavoriteCheckResult.Ended, check())
        assertEquals(before + "new", albums())
        assertEquals(1, server.lookedUp.size)

        server.lookUp = { isCurrent = false; throw Failure(ProviderFailureKind.Connection) }
        assertEquals(FavoriteCheckResult.Ended, check())
        assertEquals(2, server.lookedUp.size)
        assertEquals(emptyMap(), saved.lookedUpAt.toMap())

        saved.onCheckWritten = { isCurrent = false }
        assertEquals(FavoriteCheckResult.Ended, check())
        assertEquals(2, server.lookedUp.size)
    }

    /** The next check finds no difference any more, so nobody would ever hear of it. */
    @Test
    fun everySavedChangeIsHandedOut() = runTest {
        val saving = "new" to New
        suspend fun assertHandedOut(case: String, vararg expected: Pair<String, String?>, stoppedCheck: suspend () -> Unit) {
            saved.hearts.clear()
            saved.scopes.clear()
            saved.lookedUpAt.clear()
            elsewhere("gone", "next", "last")
            stoppedCheck()
            assertEquals(expected.map { albumChanges(it) }, handedOut, case)
        }
        server.answer = { favoritesOf("new") }
        /** Does [stop] in the second look-up. */
        fun inALookUp(stop: suspend () -> Unit) {
            server.lookUp = { if (it.id == "next") stop(); null }
        }

        assertHandedOut("cancelled in a look-up", saving, "gone" to null) {
            inALookUp { awaitCancellation() }
            launch(start = CoroutineStart.UNDISPATCHED) { check() }.also { it.cancel(); it.join() }
        }
        assertHandedOut("another server", saving, "gone" to null) {
            inALookUp { isCurrent = false }
            assertEquals(FavoriteCheckResult.Ended, check())
        }
        assertHandedOut("storage error", saving, "gone" to null) {
            inALookUp { saved.isBroken = true }
            assertFailsWith<IllegalStateException> { check() }
            saved.isBroken = false
        }
        assertHandedOut("cancelled while the check is written", saving) {
            server.lookedUp.clear()
            // As the real storage does: it finishes the write, and only then is the caller cancelled.
            lateinit var check: Job
            saved.onCheckWritten = { check.cancel(); yield() }
            check = launch(start = CoroutineStart.LAZY) { check() }
            check.join()
            assertEquals(emptyList(), server.lookedUp)
        }
    }

    /** Saving cannot be cancelled, and would wait for it too. */
    @Test
    fun aCheckCancelledWhileOldHeartsAreConvertedEndsAtOnce() = runTest {
        var requests = 0
        server.answer = { requests++; favoritesOf() }
        saved.awaitConversion = { awaitCancellation() }
        val check = launch(start = CoroutineStart.UNDISPATCHED) { check() }
        check.cancel()
        check.join()
        assertEquals(0, requests)
    }

    @Test
    fun anAnswerThatIsNotWholeIsLoggedWithoutItsMessage() = runTest {
        NaviampLog.resetForTest()
        try {
            check()
            assertEquals("", NaviampLog.ringText())
            server.answer = { favoritesOf(failure = Exception("https://nd.home.lan/rest?u=me")) }
            check()
            val log = NaviampLog.ringText()
            assertTrue("favorite.check.notWhole kind=Connection code=FavoriteCheckNotWhole" in log, log)
            assertFalse("nd.home.lan" in log, log)
        } finally {
            NaviampLog.resetForTest()
        }
    }

    @Test
    fun aDeletedServerEndsTheCheck() = runTest {
        saved.isServerSaved = false
        assertEquals(FavoriteCheckResult.Ended, check())
    }

    @Test
    fun aServerWithoutFavoritesEndsTheCheck() = runTest {
        server.answer = { null }
        assertEquals(FavoriteCheckResult.Ended, check())
        assertEquals(emptyMap(), saved.checks.toMap())
    }

    /** It is no lost connection, although it would count as one. */
    @Test
    fun aCancelledCheckSavesNothingMore() = runTest {
        elsewhere("one")
        server.answer = { awaitCancellation() }
        var result: FavoriteCheckResult? = null
        launch(start = CoroutineStart.UNDISPATCHED) { result = check() }.also { it.cancel(); it.join() }
        assertEquals(null, result)
        assertEquals(emptyMap(), saved.checks.toMap())

        server.answer = { favoritesOf() }
        server.lookUp = { awaitCancellation() }
        launch(start = CoroutineStart.UNDISPATCHED) { result = check() }.also { it.cancel(); it.join() }
        assertEquals(null, result)
        assertEquals(emptyMap(), saved.lookedUpAt.toMap())
    }

    /** Ktor and withTimeout report a closed client and a time-out with one. Only the check's own ends the check. */
    @Test
    fun aRequestThatWasCancelledForItsOwnReasonIsALostConnection() = runTest {
        server.answer = { throw CancellationException("The client was closed") }
        assertEquals(FavoriteCheckResult.NotReached(ProviderFailureKind.Connection), check())

        elsewhere("one", "two")
        server.answer = { favoritesOf() }
        server.lookUp = { throw CancellationException("The client was closed") }
        assertTrue(answered().isWhole)
        assertEquals(1, server.lookedUp.size)
        assertEquals(setOf("one", "two"), albums())
    }

    private suspend fun check(): FavoriteCheckResult {
        isCurrent = true
        handedOut.clear()
        return checker.check("home", server, { isCurrent }) { handedOut += it.byKind }
    }

    private suspend fun changes(): List<Map<FavoriteKind, Map<String, String?>>> {
        check()
        return handedOut
    }

    private fun albumChanges(change: Pair<String, String?>) = mapOf(FavoriteKind.Album to mapOf(change))

    private suspend fun answered() = check() as FavoriteCheckResult.Answered

    private fun albums() = saved.dates(FavoriteKind.Album).keys

    /** Favorites that no whole answer had. */
    private fun elsewhere(vararg ids: String) = ids.forEach { saved.hearts[FavoriteKind.Album to it] = Old }

    private fun changeHere(id: String, isFavorite: Boolean) {
        val key = FavoriteKind.Album to id
        if (isFavorite) saved.hearts[key] = Old else saved.hearts -= key
        saved.changedAt[key] = now
    }
}

private class FavoriteServer : MediaProvider by ListServer() {
    var folders = emptyList<String>()
    var answer: suspend () -> FavoritesAnswer? = { favoritesOf() }
    var lookUp: suspend (FavoriteKey) -> ServerHeart? = { ServerHeart(it.id, Old) }
    val lookedUp = mutableListOf<FavoriteKey>()

    override val selectedMusicFolderIds get() = folders
    override suspend fun favorites() = answer.invoke()
    override suspend fun lookUpFavorite(key: FavoriteKey): ServerHeart? {
        lookedUp += key
        return lookUp(key)
    }
}

internal class Failure(override val failureKind: ProviderFailureKind) : Exception(), ProviderFailure

private fun favoritesOf(vararg albums: String, failure: Exception? = null) =
    FavoritesAnswer(emptyList(), albums.map { ServerHeart(it, New) }, emptyList(), failure)

private const val Minute = 60 * 1_000L
private const val Hour = 60 * Minute
private const val Old = "2026-01-01T00:00:00Z"
private const val New = "2026-02-02T00:00:00Z"
