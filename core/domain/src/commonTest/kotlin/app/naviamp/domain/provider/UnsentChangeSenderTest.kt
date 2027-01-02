package app.naviamp.domain.provider

import app.naviamp.domain.AlbumId
import app.naviamp.domain.ArtistId
import app.naviamp.domain.TrackId
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.library.Failure
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.ListServer
import app.naviamp.domain.library.ServerHeart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

class UnsentChangeSenderTest {
    private var now = 1_000 * Day
    private val stored = FakeUnsentChanges { now }
    private val server = HeartServer()
    private val sender = UnsentChangeSender(stored) { now }

    @Test
    fun aChangeTheServerHasAlreadyIsNotSent() = runTest {
        FavoriteKind.entries.forEach { kind ->
            server.hearts[FavoriteKey(kind, "liked")] = ServerDate
            stored.heart(kind, "liked", true)
            stored.heart(kind, "not liked", false)
            stored.hearts[FavoriteKey(kind, "not liked")] = LocalDate
        }

        val result = send()

        assertEquals(emptyList(), server.sent)
        assertEquals(emptyList(), stored.rows.toList())
        FavoriteKind.entries.forEach { kind ->
            assertEquals(mapOf("liked" to ServerDate, "not liked" to null), result.changes.byKind[kind])
        }
        assertEquals(emptyList(), result.lost)
        assertEquals(now, stored.settledAt)
    }

    @Test
    fun aChangeTheServerLacksIsSent() = runTest {
        FavoriteKind.entries.forEach { kind ->
            server.hearts[FavoriteKey(kind, "liked")] = ServerDate
            stored.heart(kind, "liked", false)
            stored.heart(kind, "not liked", true)
        }

        val result = send()

        assertEquals(
            FavoriteKind.entries.flatMap { listOf(FavoriteKey(it, "liked") to false, FavoriteKey(it, "not liked") to true) }, server.sent,
        )
        assertEquals(6, stored.sentIds.size)
        assertTrue(result.changes.isEmpty)
    }

    @Test
    fun aLostConnectionOrSignInNeverCounts() = runTest {
        stored.heart(FavoriteKind.Track, "one", true)
        stored.listen("two", startedAt = 7)
        for (kind in listOf(ProviderFailureKind.Connection, ProviderFailureKind.SignIn)) {
            server.beforeRequest = { throw Failure(kind) }
            repeat(20) {
                now += Day
                assertEquals(emptyList(), send(mayGiveUp = true).lost)
            }
        }
        assertEquals(listOf(0, 0), stored.rows.map { it.refusalCount })
        assertEquals(listOf(null, null), stored.rows.map { it.nextTryAtEpochMillis })
        assertEquals(now, stored.rows.maxOf { it.lastAttemptAtEpochMillis ?: 0 })
        // The first answer about the sign-in goes for the whole server.
        server.asked.clear()
        send()
        assertEquals(1, server.asked.size)
    }

    /** No provider knows what it means, so nobody can say that the server refused. */
    @Test
    fun aHotspotPageIsNoRefusal() = runTest {
        stored.heart(FavoriteKind.Album, "one", true)
        server.beforeRequest = { throw IllegalStateException("<html>Sign in</html>") }
        repeat(6) { now += Day; send(mayGiveUp = true) }
        server.beforeRequest = {}
        server.beforeSending = { throw IllegalStateException("<html>Sign in</html>") }
        repeat(6) { now += Day; send(mayGiveUp = true) }
        assertEquals(0, stored.rows.single().refusalCount)
    }

    /** Ktor and withTimeout report a closed client and a time-out with one. Only the run's own ends the run. */
    @Test
    fun aRequestThatWasCancelledForItsOwnReasonIsALostConnection() = runTest {
        stored.heart(FavoriteKind.Album, "one", true)
        stored.heart(FavoriteKind.Album, "two", true)
        server.beforeRequest = { if (it == "one") throw CancellationException("The client was closed") }
        send()
        val left = stored.rows.single()
        assertEquals("one", left.entityId)
        assertEquals(0, left.refusalCount)
        assertEquals(now, left.lastAttemptAtEpochMillis)
    }

    @Test
    fun refusalsWaitLongerEachTime() = runTest {
        refuse()
        stored.heart(FavoriteKind.Track, "one", true)
        for ((index, wait) in listOf(Hour / 4, Hour, 6 * Hour, 18 * Hour, Day, Day).withIndex()) {
            send()
            assertEquals(index + 1, stored.rows.single().refusalCount)
            assertEquals(now + wait, stored.rows.single().nextTryAtEpochMillis)
            server.asked.clear()
            now += wait - 1
            send()
            assertEquals(emptyList(), server.asked, "after refusal ${index + 1}")
            now += 1
        }
    }

    @Test
    fun aWrongClockDoesNotMakeAChangeWaitForEver() = runTest {
        refuse()
        stored.heart(FavoriteKind.Track, "one", true)
        now += 400 * Day
        send()
        now -= 400 * Day
        repeat(3) {
            assertEquals(emptyList(), send(mayGiveUp = true).lost)
            now += Day
        }
        // Only the times since then count for giving up, and every refusal counts.
        stored.heart(FavoriteKind.Track, "two", true)
        assertEquals(listOf("one"), send(mayGiveUp = true).lost.map { it.entityId })
        server.refusal = null
        now += Hour

        send()

        assertEquals(1, server.sent.size)
        assertEquals(emptyList(), stored.rows.toList())
    }

    @Test
    fun aManualRefreshTriesWhatStillWaits() = runTest {
        refuse()
        stored.heart(FavoriteKind.Track, "one", true)
        send()
        server.refusal = null
        send()
        assertEquals(1, stored.rows.size)
        send(includesWaiting = true)
        assertEquals(emptyList(), stored.rows.toList())
    }

    @Test
    fun fiveRefusalsInAnHourDoNotGiveUp() = runTest {
        refuse()
        stored.heart(FavoriteKind.Track, "one", true)
        repeat(7) {
            assertEquals(emptyList(), send(includesWaiting = true, mayGiveUp = true).lost)
            now += 5 * Minute
        }
        assertEquals(7, stored.rows.single().refusalCount)
        // It waits now although someone would see the notice, or the server would be asked at every look.
        server.asked.clear()
        send(mayGiveUp = true)
        assertEquals(emptyList(), server.asked)
    }

    @Test
    fun fiveRefusalsOverADayDo() = runTest {
        server.refusal = Failure(ProviderFailureKind.Refused)
        stored.heart(FavoriteKind.Track, "liked", true)
        stored.heart(FavoriteKind.Album, "not liked", false)
        stored.hearts[FavoriteKey(FavoriteKind.Track, "liked")] = LocalDate
        server.hearts[FavoriteKey(FavoriteKind.Album, "not liked")] = ServerDate
        val changes = stored.rows.toList()
        for (wait in listOf(Hour / 4, Hour, 6 * Hour, 18 * Hour)) {
            assertEquals(emptyList(), send(mayGiveUp = true).lost)
            now += wait
        }

        val result = send(mayGiveUp = true)

        assertEquals(changes.map { it.id }.toSet(), result.lost.map { it.id }.toSet())
        assertEquals(mapOf("liked" to null), result.changes.byKind[FavoriteKind.Track])
        assertEquals(mapOf("not liked" to ServerDate), result.changes.byKind[FavoriteKind.Album])
        assertEquals(emptyList(), stored.rows.toList())
        // One notice, once.
        assertEquals(emptyList(), send(mayGiveUp = true).lost)
    }

    @Test
    fun aChangeWhoseLookUpIsRefusedGoesWithoutAHeart() = runTest {
        refuse()
        stored.heart(FavoriteKind.Track, "one", true)
        stored.hearts[FavoriteKey(FavoriteKind.Track, "one")] = LocalDate
        repeat(4) { send(); now += Day }
        val result = send(mayGiveUp = true)
        assertEquals(listOf("one"), result.lost.map { it.entityId })
        assertTrue(result.changes.isEmpty)
        assertEquals(emptyList(), stored.rows.toList())
        assertEquals(emptyList(), server.sent)
    }

    @Test
    fun aGoneItemIsGivenUpAtOnce() = runTest {
        NaviampLog.resetForTest()
        try {
            server.gone += listOf("liked", "not liked", "played")
            stored.heart(FavoriteKind.Track, "liked", true)
            stored.heart(FavoriteKind.Track, "not liked", false)
            stored.hearts[FavoriteKey(FavoriteKind.Track, "liked")] = LocalDate
            stored.listen("played", startedAt = 7)
            // Gone only after it was looked up.
            stored.heart(FavoriteKind.Album, "going", true)
            server.beforeSending = { if (it == "going") throw Failure(ProviderFailureKind.Gone) }

            val result = send(mayGiveUp = true)

            assertEquals(listOf("liked", "going", "played"), result.lost.map { it.entityId })
            assertEquals(mapOf(FavoriteKind.Track to mapOf<String, String?>("liked" to null)), result.changes.byKind)
            assertEquals(emptyList(), stored.rows.toList())
            val log = NaviampLog.ringText()
            assertTrue("unsentChange.givenUp kind=Gone code=UnsentChangeGivenUp" in log, log)
            assertFalse("liked" in log, log)
        } finally {
            NaviampLog.resetForTest()
        }
    }

    @Test
    fun nothingIsGivenUpInTheBackground() = runTest {
        server.gone += "gone"
        stored.heart(FavoriteKind.Track, "gone", true)
        stored.heart(FavoriteKind.Track, "refused", true)
        server.beforeSending = { throw Failure(ProviderFailureKind.Refused) }
        repeat(5) {
            assertEquals(emptyList(), send().lost)
            assertEquals(now + Day, stored.row("gone").nextTryAtEpochMillis)
            server.asked.clear()
            send()
            assertEquals(emptyList(), server.asked, "both wait, also in the background")
            now += Day
        }
        // Refused for good by now, and just tried again in the background.
        send()
        now += Minute
        assertEquals(setOf("gone", "refused"), stored.rows.map { it.entityId }.toSet())

        assertEquals(setOf("gone", "refused"), send(mayGiveUp = true).lost.map { it.entityId }.toSet())
        assertEquals(emptyList(), stored.rows.toList())
    }

    @Test
    fun whatIsGoneIsGivenUpWhenTheAppIsOpenedSoonAfter() = runTest {
        server.gone += "one"
        stored.heart(FavoriteKind.Track, "one", true)
        send()
        now += Minute
        // A try that did not reach the server changes nothing about that.
        server.beforeRequest = { throw Failure(ProviderFailureKind.Connection) }
        send(includesWaiting = true)
        server.beforeRequest = {}
        now += Minute
        assertEquals(listOf("one"), send(mayGiveUp = true).lost.map { it.entityId })
    }

    @Test
    fun fiftyStuckChangesDoNotBlockANewOne() = runTest {
        server.beforeSending = { if (it != "new") throw Failure(ProviderFailureKind.Refused) }
        repeat(60) { stored.heart(FavoriteKind.Track, "stuck-$it", true) }
        send()
        now += Hour
        stored.heart(FavoriteKind.Track, "new", true)

        send()

        assertEquals(listOf(FavoriteKey(FavoriteKind.Track, "new") to true), server.sent)
        assertEquals(60, stored.rows.size)
        assertTrue(stored.rows.all { it.refusalCount == 2 })
    }

    @Test
    fun threeLostConnectionsInARowEndTheRun() = runTest {
        repeat(5) { stored.heart(FavoriteKind.Track, "$it", true) }
        server.beforeRequest = { throw Failure(ProviderFailureKind.Connection) }
        send()
        assertEquals(listOf("0", "1", "2"), server.asked)

        // Single bad items, also more than three of them.
        server.asked.clear()
        stored.rows.clear()
        repeat(10) { stored.heart(FavoriteKind.Track, "$it", true) }
        server.beforeRequest = { if (it.toInt() % 2 == 0) throw Failure(ProviderFailureKind.Connection) }
        now += 1
        send()
        assertEquals(10, server.asked.size)
        assertEquals(5, stored.rows.size)
    }

    @Test
    fun aListenIsSentWithoutALookUpAndWaitsLikeAHeart() = runTest {
        stored.listen("song", startedAt = 1_234)
        server.beforeRequest = { throw Failure(ProviderFailureKind.Refused) }
        send()
        assertEquals(1, stored.rows.single().refusalCount)
        assertEquals(now + Hour / 4, stored.rows.single().nextTryAtEpochMillis)
        server.beforeRequest = {}
        send()
        assertEquals(emptyList(), server.listens)
        now += Hour / 4

        send()

        assertEquals(listOf("song" to 1_234L), server.listens)
        assertEquals(emptyList(), server.lookedUp)
        assertEquals(emptyList(), stored.rows.toList())
    }

    @Test
    fun anUnknownChangeIsRefusedAndNotRepeatedForEver() = runTest {
        stored.add("rate_track", "one")
        stored.heart(FavoriteKind.Track, "two", true)
        repeat(4) { assertEquals(emptyList(), send(mayGiveUp = true).lost); now += Day }
        assertEquals("rate_track", stored.rows.single().actionType)

        // It is no favorite and no listen, and nobody could say what was lost.
        assertEquals(emptyList(), send(mayGiveUp = true).lost)
        assertEquals(emptyList(), stored.rows.toList())
        assertEquals(1, server.asked.size)
    }

    /** Earlier versions could store several, and two items can become one when a server is replaced. */
    @Test
    fun onlyTheNewestOfAnItemCounts() = runTest {
        stored.heart(FavoriteKind.Track, "one", true)
        stored.heart(FavoriteKind.Track, "one", false)
        stored.listen("one", startedAt = 7)
        stored.listen("one", startedAt = 7)
        stored.listen("one", startedAt = 8)
        // The newest was tried before and so comes last.
        stored.rows[1] = stored.rows[1].copy(lastAttemptAtEpochMillis = now)
        server.hearts[FavoriteKey(FavoriteKind.Track, "one")] = ServerDate

        send()

        assertEquals(listOf(FavoriteKey(FavoriteKind.Track, "one") to false), server.sent)
        assertEquals(setOf("one" to 7L, "one" to 8L), server.listens.toSet())
        assertEquals(2, server.listens.size)
        assertEquals(emptyList(), stored.rows.toList())
    }

    /** Offline, the new change is stored at once, in place of the one that is on its way. */
    @Test
    fun aChangeStoredWhileTheOldOneIsOnItsWayStays() = runTest {
        val key = FavoriteKey(FavoriteKind.Track, "one")
        val answers = listOf<Pair<String, () -> Unit>>(
            "sent" to {},
            "agreed" to { server.hearts[key] = ServerDate },
            "gone" to { server.gone += "one" },
            "refused" to { server.refusal = Failure(ProviderFailureKind.Refused) },
            "not reached" to { server.beforeSending = { throw Failure(ProviderFailureKind.Connection) } },
        )
        for ((name, prepare) in answers) {
            stored.rows.clear()
            server.reset()
            prepare()
            stored.heart(FavoriteKind.Track, "one", true)
            val beforeSending = server.beforeSending
            server.beforeRequest = {
                server.beforeRequest = {}
                stored.enqueuePendingProviderAction(Home, PendingActionTrackFavorite, "one", false, replaceMatchingEntityAction = true)
            }
            server.beforeSending = beforeSending

            val result = send(mayGiveUp = true)

            val left = stored.rows.single()
            assertEquals(false to 0, left.boolValue to left.refusalCount, name)
            assertEquals(emptyList(), result.lost, name)
            assertTrue(result.changes.isEmpty, name)
        }
    }

    @Test
    fun aRunCancelledAfterTheAnswerStillSavesIt() = runTest {
        stored.yieldsBeforeWriting = true
        stored.listen("song", startedAt = 7)
        stored.listen("next", startedAt = 8)
        lateinit var run: Job
        server.afterRequest = { run.cancel() }
        run = launch(start = CoroutineStart.LAZY) { send() }
        run.join()
        assertEquals(listOf("song" to 7L), server.listens)
        assertEquals(listOf("next"), stored.rows.map { it.entityId })
    }

    @Test
    fun aCancelledRunKeepsTheChangeUntouched() = runTest {
        stored.heart(FavoriteKind.Track, "one", true)
        val before = stored.rows.toList()
        server.beforeRequest = { awaitCancellation() }
        val run = launch(start = CoroutineStart.UNDISPATCHED) { send() }
        run.cancel()
        run.join()
        assertEquals(before, stored.rows.toList())
        // Nor does it keep the next run or a change of the item waiting.
        server.beforeRequest = {}
        sender.inOrder(Home, PendingActionTrackFavorite, "other") {}
        send()
        assertEquals(emptyList(), stored.rows.toList())
    }

    /** Nobody can ask the server later whether it has a listen, and a second one would count twice. */
    @Test
    fun aListenThatHasBegunIsSettledAlthoughTheRunIsCancelled() = runTest {
        stored.yieldsBeforeWriting = true
        stored.listen("song", startedAt = 7)
        stored.listen("next", startedAt = 8)
        cancelWhileTheServerAnswers()
        assertEquals(listOf("song" to 7L), server.listens)
        assertEquals(listOf("next"), stored.rows.map { it.entityId })

        send()
        assertEquals(listOf("song" to 7L, "next" to 8L), server.listens)
        assertEquals(emptyList(), stored.rows.toList())
    }

    @Test
    fun aListenThatFailsAfterTheRunIsCancelledIsStoredForLater() = runTest {
        for ((failure, refusals) in listOf(
            Failure(ProviderFailureKind.Refused) to 1, Failure(ProviderFailureKind.Connection) to 0,
            CancellationException("The client was closed") to 0,
        )) {
            stored.yieldsBeforeWriting = true
            stored.listen("song", startedAt = 7)
            stored.listen("next", startedAt = 8)
            val next = stored.row("next")
            cancelWhileTheServerAnswers { throw failure }
            assertEquals(refusals, stored.row("song").refusalCount, "$failure")
            assertEquals(now, stored.row("song").lastAttemptAtEpochMillis, "$failure")
            assertEquals(next, stored.row("next"))
            stored.rows.clear()
        }
    }

    @Test
    fun aListenDoesNotBeginForACancelledRun() = runTest {
        stored.listen("song", startedAt = 7)
        val before = stored.rows.toList()
        lateinit var run: Job
        stored.beforeReadingOne = { run.cancel() }
        run = launch(start = CoroutineStart.LAZY) { send() }
        run.join()
        assertEquals(emptyList(), server.asked)
        assertEquals(before, stored.rows.toList())
    }

    @Test
    fun aCancelledRunLeavesItsHeartsToTheNext() = runTest {
        server.hearts[FavoriteKey(FavoriteKind.Track, "agreed")] = ServerDate
        stored.heart(FavoriteKind.Track, "agreed", true)
        stored.heart(FavoriteKind.Track, "hangs", true)
        cancelAtTheHangingOne()

        assertEquals(mapOf(FavoriteKind.Track to mapOf<String, String?>("agreed" to ServerDate)), send().changes.byKind)
        assertTrue(send().changes.isEmpty)
    }

    /** The app can be closed for good right after, so nobody would ever be told. */
    @Test
    fun aRunStoppedHalfwayKeepsWhatItWouldGiveUp() = runTest {
        NaviampLog.resetForTest()
        server.gone += "gone"
        server.beforeSending = { if (it == "refused") throw Failure(ProviderFailureKind.Refused) }
        stored.hearts[FavoriteKey(FavoriteKind.Track, "gone")] = LocalDate
        stored.heart(FavoriteKind.Track, "refused", true)
        repeat(4) { send(); now += Day }
        stored.heart(FavoriteKind.Track, "gone", true)
        stored.heart(FavoriteKind.Track, "hangs", true)
        stored.rows[2] = stored.rows[2].copy(lastAttemptAtEpochMillis = now)
        cancelAtTheHangingOne()

        assertEquals(setOf("refused", "gone", "hangs"), stored.rows.map { it.entityId }.toSet())
        assertEquals(mapOf(FavoriteKey(FavoriteKind.Track, "gone") to LocalDate), stored.hearts.toMap())
        assertFalse("givenUp" in NaviampLog.ringText())

        val restarted = UnsentChangeSender(stored) { now }
        val result = restarted.send(Home, server, mayGiveUp = true)
        assertEquals(setOf("refused", "gone"), result.lost.map { it.entityId }.toSet())
        assertEquals(mapOf<String, String?>("gone" to null), result.changes.byKind[FavoriteKind.Track]?.toMap())
        assertEquals(emptyList(), stored.rows.toList())
        assertEquals(emptyList(), restarted.send(Home, server, mayGiveUp = true).lost)
    }

    /** Otherwise the many that are gone would take every turn of runs that are always stopped soon. */
    @Test
    fun whatAStoppedRunWouldGiveUpMovesBehindTheOthers() = runTest {
        server.gone += "gone"
        stored.heart(FavoriteKind.Track, "gone", true)
        stored.heart(FavoriteKind.Track, "hangs", true)
        cancelAtTheHangingOne()
        server.asked.clear()
        send(mayGiveUp = true)
        assertEquals(listOf("hangs", "gone"), server.asked)
    }

    @Test
    fun aRunThatTheConnectionEndsStillTellsWhatItGaveUp() = runTest {
        for (kind in listOf(ProviderFailureKind.Connection, ProviderFailureKind.SignIn)) {
            server.gone += "gone"
            stored.heart(FavoriteKind.Track, "gone", true)
            repeat(3) { stored.heart(FavoriteKind.Track, "$kind $it", true) }
            server.beforeRequest = { if (it != "gone") throw Failure(kind) }
            assertEquals(listOf("gone"), send(mayGiveUp = true).lost.map { it.entityId })
            assertEquals(3, stored.rows.size)
            stored.rows.clear()
        }
    }

    @Test
    fun whatTheUserChangesBeforeTheEndOfTheRunIsNotGivenUp() = runTest {
        server.gone += listOf("directly", "offline", "untouched")
        listOf("directly", "offline", "untouched", "last").forEach { stored.heart(FavoriteKind.Track, it, true) }
        server.beforeRequest = {
            if (it == "last") {
                sender.inOrder(Home, PendingActionTrackFavorite, "directly") {
                    stored.deletePendingProviderActions(Home, PendingActionTrackFavorite, "directly")
                }
                stored.enqueuePendingProviderAction(Home, PendingActionTrackFavorite, "offline", false, replaceMatchingEntityAction = true)
            }
        }
        assertEquals(listOf("untouched"), send(mayGiveUp = true).lost.map { it.entityId })
        assertEquals(listOf<Pair<String, Boolean?>>("offline" to false), stored.rows.map { it.entityId to it.boolValue })
    }

    /** A server can get new IDs while the run goes on. */
    @Test
    fun whatIsAboutAnotherItemByTheEndOfTheRunIsNotGivenUp() = runTest {
        server.gone += "old"
        listOf("old", "last").forEach { stored.heart(FavoriteKind.Track, it, true) }
        server.beforeRequest = { if (it == "last") stored.rename("old", "new") }
        assertEquals(emptyList(), send(mayGiveUp = true).lost)
        assertEquals(listOf<Pair<String, Boolean?>>("new" to true), stored.rows.map { it.entityId to it.boolValue })
    }

    @Test
    fun aRunCancelledWhileItGivesUpStillReturnsIt() = runTest {
        server.gone += listOf("one", "two")
        listOf("one", "two").forEach { stored.heart(FavoriteKind.Track, it, true) }
        stored.yieldsBeforeWriting = true
        lateinit var run: Job
        stored.beforeSettling = { run.cancel() }
        var result: UnsentChangeResult? = null
        run = launch(start = CoroutineStart.LAZY) { result = send(mayGiveUp = true) }
        run.join()
        assertEquals(listOf("one", "two"), result?.lost?.map { it.entityId })
        assertEquals(emptyList(), stored.rows.toList())
    }

    @Test
    fun aStorageErrorWhileGivingUpKeepsTheNoticeOfTheOthers() = runTest {
        server.gone += listOf("one", "two", "three")
        listOf("one", "two", "three").forEach { stored.heart(FavoriteKind.Track, it, true) }
        stored.beforeSettling = { if (it.entityId == "two") stored.isBroken = true }
        assertEquals(listOf("one"), send(mayGiveUp = true).lost.map { it.entityId })
        assertEquals(listOf("two", "three"), stored.rows.map { it.entityId })

        // With nobody to tell, the caller learns of the storage.
        stored.isBroken = false
        assertFailsWith<IllegalStateException> { send(mayGiveUp = true) }
        stored.isBroken = false
        stored.beforeSettling = {}
        assertEquals(setOf("two", "three"), send(mayGiveUp = true).lost.map { it.entityId }.toSet())
    }

    @Test
    fun aRunWithoutAResultLeavesItToTheNext() = runTest {
        server.hearts[FavoriteKey(FavoriteKind.Track, "one")] = ServerDate
        stored.heart(FavoriteKind.Track, "one", true)
        sender.sendWithoutResult(Home, server)
        assertEquals(emptyList(), stored.rows.toList())
        assertEquals(mapOf("one" to ServerDate), send().changes.byKind[FavoriteKind.Track]?.toMap())
        assertTrue(send().changes.isEmpty)
    }

    /** It would put the older heart back on the pages. */
    @Test
    fun aResultLeavesOutWhatWasChangedSince() = runTest {
        for (id in listOf("directly", "offline", "sent", "same")) {
            server.hearts[FavoriteKey(FavoriteKind.Track, id)] = ServerDate
            stored.heart(FavoriteKind.Track, id, true)
        }
        sender.sendWithoutResult(Home, server)

        sender.inOrder(Home, PendingActionTrackFavorite, "directly") {}
        stored.heart(FavoriteKind.Track, "sent", false)
        sender.sendWithoutResult(Home, server)
        stored.heart(FavoriteKind.Track, "offline", false)
        server.beforeRequest = { throw Failure(ProviderFailureKind.Connection) }

        assertEquals(mapOf(FavoriteKind.Track to mapOf<String, String?>("same" to ServerDate)), send().changes.byKind)
    }

    /** Each run would send it again, and the server would count it each time. */
    @Test
    fun aListenThatStorageCannotDeleteIsSentOnce() = runTest {
        stored.listen("song", startedAt = 7)
        stored.isBroken = true
        repeat(3) { assertFailsWith<IllegalStateException> { send() } }
        stored.isBroken = false
        send()
        assertEquals(listOf("song" to 7L), server.listens)
        assertEquals(emptyList(), stored.rows.toList())
    }

    @Test
    fun aServerThatHangsDoesNotHoldUpAnother() = runTest {
        stored.heart(FavoriteKind.Track, "one", true)
        stored.heart(FavoriteKind.Track, "one", true, sourceId = "work")
        val released = CompletableDeferred<Unit>()
        server.beforeRequest = { released.await() }
        val hanging = launch(start = CoroutineStart.UNDISPATCHED) { send() }
        val work = HeartServer()
        sender.send("work", work)
        assertEquals(1, work.sent.size)
        released.complete(Unit)
        hanging.join()
        assertEquals(emptyList(), stored.rows.toList())
    }

    @Test
    fun twoRunsAtOnceSendEachChangeOnce() = runTest {
        stored.listen("song", startedAt = 7)
        val released = CompletableDeferred<Unit>()
        server.beforeRequest = { released.await() }
        val runs = List(2) { launch(start = CoroutineStart.UNDISPATCHED) { send() } }
        released.complete(Unit)
        runs.forEach { it.join() }
        assertEquals(1, server.listens.size)
    }

    /** As when Offline Mode is turned on. Nobody would hear of what is given up then. */
    @Test
    fun aRunThatMayNotGoOnSendsNothingMore() = runTest {
        server.gone += "gone"
        listOf("gone", "first", "second").forEach { stored.heart(FavoriteKind.Track, it, true) }
        var mayGoOn = true
        server.beforeSending = { if (it == "first") mayGoOn = false }

        assertEquals(emptyList(), sender.send(Home, server, mayGiveUp = true, mayGoOn = { mayGoOn }).lost)

        assertEquals(listOf("gone", "first"), server.asked)
        assertEquals(setOf("gone", "second"), stored.rows.map { it.entityId }.toSet())
        sender.sendWithoutResult(Home, server) { mayGoOn }
        assertEquals(2, server.asked.size)
        // The next one that may has all of it.
        mayGoOn = true
        assertEquals(listOf("gone"), sender.send(Home, server, mayGiveUp = true, mayGoOn = { mayGoOn }).lost.map { it.entityId })
        assertEquals(emptyList(), stored.rows.toList())
    }

    /** Starts a run that may give up, and stops it when it has come to the item "hangs". */
    private suspend fun cancelAtTheHangingOne() = coroutineScope {
        server.beforeRequest = { if (it == "hangs") awaitCancellation() }
        launch(start = CoroutineStart.UNDISPATCHED) { send(mayGiveUp = true) }.also { it.cancel(); it.join() }
        server.beforeRequest = {}
    }

    /** Starts a run, and stops it when the server has recorded the first listen and not answered yet. */
    private suspend fun cancelWhileTheServerAnswers(answer: () -> Unit = {}) = coroutineScope {
        val answers = CompletableDeferred<Unit>()
        server.afterRequest = { answers.await(); answer() }
        val run = launch(start = CoroutineStart.UNDISPATCHED) { send() }
        run.cancel()
        yield()
        answers.complete(Unit)
        run.join()
        assertTrue(run.isCancelled)
        server.afterRequest = {}
    }

    /** Looking an item up is refused, so nothing is sent. */
    private fun refuse() { server.refusal = Failure(ProviderFailureKind.Refused); server.refusesLookUps = true }

    private suspend fun send(includesWaiting: Boolean = false, mayGiveUp: Boolean = false) =
        sender.send(Home, server, includesWaiting, mayGiveUp)
}

/** The stored changes in memory, in the order and with the rules of the real storage. */
private class FakeUnsentChanges(private val now: () -> Long) : PendingProviderActionRepository {
    val rows = mutableListOf<PendingProviderAction>()
    val hearts = mutableMapOf<FavoriteKey, String>()
    val sentIds = mutableListOf<Long>()
    var settledAt: Long? = null
    var isBroken = false
    /** As the real storage, where a cancelled caller does not get past this unless it is protected. */
    var yieldsBeforeWriting = false
    var beforeSettling: (PendingProviderAction) -> Unit = {}
    var beforeReadingOne: () -> Unit = {}
    private var lastId = 0L

    fun row(entityId: String) = rows.single { it.entityId == entityId }
    fun heart(kind: FavoriteKind, id: String, favorite: Boolean, sourceId: String = Home) = add(kind.pendingAction, id, favorite, sourceId = sourceId)
    fun listen(id: String, startedAt: Long) = add(PendingActionSubmitListen, id, longValue = startedAt)

    /** The row stays the same one. */
    fun rename(from: String, to: String) { rows[rows.indexOf(row(from))] = row(from).copy(entityId = to) }

    fun add(type: String, id: String, boolValue: Boolean? = null, longValue: Long? = null, sourceId: String = Home) {
        rows += PendingProviderAction(++lastId, sourceId, type, id, boolValue, longValue, createdAtEpochMillis = now())
    }

    override suspend fun enqueuePendingProviderAction(
        sourceId: String, actionType: String, entityId: String, boolValue: Boolean?, longValue: Long?, replaceMatchingEntityAction: Boolean,
    ) {
        if (replaceMatchingEntityAction) deletePendingProviderActions(sourceId, actionType, entityId)
        add(actionType, entityId, boolValue, longValue, sourceId)
    }

    override suspend fun pendingProviderActions(sourceId: String) = rows.filter { it.sourceId == sourceId }.sortedWith(
        compareBy({ it.lastAttemptAtEpochMillis ?: -1L }, { it.actionType == PendingActionSubmitListen }, { it.createdAtEpochMillis }, { it.id }),
    )

    override suspend fun pendingProviderAction(id: Long): PendingProviderAction? {
        beforeReadingOne()
        return rows.firstOrNull { it.id == id }
    }

    override suspend fun deletePendingProviderAction(id: Long) {
        beforeWriting()
        if (rows.removeAll { it.id == id }) sentIds += id
    }

    override suspend fun deletePendingProviderActions(sourceId: String, actionType: String, entityId: String) {
        rows.removeAll { it.sourceId == sourceId && it.actionType == actionType && it.entityId == entityId }
    }

    override suspend fun settlePendingProviderAction(id: Long, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges {
        pendingProviderAction(id)?.let(beforeSettling)
        beforeWriting()
        val change = pendingProviderAction(id) ?: return FavoriteChanges.None
        rows -= change
        settledAt = requestedAtEpochMillis
        val key = FavoriteKey(favoriteKindOfAction(change.actionType) ?: return FavoriteChanges.None, change.entityId)
        val date = (heart ?: return FavoriteChanges.None).favoritedAtIso8601
        val before = if (date == null) hearts.remove(key) else hearts.put(key, date)
        return if (before == date) FavoriteChanges.None else FavoriteChanges(mapOf(key.kind to mapOf(key.id to date)))
    }

    override suspend fun postponePendingProviderAction(id: Long) = update(id) { it.copy(lastAttemptAtEpochMillis = now()) }

    override suspend fun refusePendingProviderAction(id: Long, nextTryAtEpochMillis: Long) = update(id) {
        it.copy(
            lastAttemptAtEpochMillis = now(), refusalCount = it.refusalCount + 1,
            firstRefusedAtEpochMillis = it.firstRefusedAtEpochMillis?.takeIf { first -> first <= now() } ?: now(), nextTryAtEpochMillis = nextTryAtEpochMillis,
        )
    }

    private suspend fun update(id: Long, change: (PendingProviderAction) -> PendingProviderAction) {
        beforeWriting()
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) rows[index] = change(rows[index])
    }

    private suspend fun beforeWriting() {
        if (yieldsBeforeWriting) yield()
        check(!isBroken) { "The storage is unavailable" }
    }
}

private class HeartServer : MediaProvider by ListServer() {
    val hearts = mutableMapOf<FavoriteKey, String>()
    val gone = mutableSetOf<String>()
    /** Every request that came first for its item, by ID. */
    val asked = mutableListOf<String>()
    val lookedUp = mutableListOf<FavoriteKey>()
    val sent = mutableListOf<Pair<FavoriteKey, Boolean>>()
    val listens = mutableListOf<Pair<String, Long>>()
    var refusal: Exception? = null
    var refusesLookUps = false
    var beforeRequest: suspend (id: String) -> Unit = {}
    /** Only for a favorite, after its look-up. */
    var beforeSending: suspend (id: String) -> Unit = {}
    /** Only for a listen, which the server has by then. */
    var afterRequest: suspend () -> Unit = {}

    fun reset() {
        hearts.clear(); gone.clear(); sent.clear(); refusal = null; beforeRequest = {}; beforeSending = {}
    }

    override suspend fun lookUpFavorite(key: FavoriteKey): ServerHeart? {
        asked += key.id
        lookedUp += key
        beforeRequest(key.id)
        if (refusesLookUps) refusal?.let { throw it }
        return if (key.id in gone) null else ServerHeart(key.id, hearts[key])
    }

    override suspend fun setTrackFavorite(trackId: TrackId, favorite: Boolean) = set(FavoriteKey(FavoriteKind.Track, trackId.value), favorite)
    override suspend fun setArtistFavorite(artistId: ArtistId, favorite: Boolean) = set(FavoriteKey(FavoriteKind.Artist, artistId.value), favorite)
    override suspend fun setAlbumFavorite(albumId: AlbumId, favorite: Boolean) = set(FavoriteKey(FavoriteKind.Album, albumId.value), favorite)

    private suspend fun set(key: FavoriteKey, favorite: Boolean) {
        beforeSending(key.id)
        refusal?.let { throw it }
        sent += key to favorite
        if (favorite) hearts[key] = ServerDate else hearts -= key
    }

    override suspend fun submitListen(trackId: TrackId, startedAtEpochMillis: Long) {
        asked += trackId.value
        beforeRequest(trackId.value)
        if (trackId.value in gone) throw Failure(ProviderFailureKind.Gone)
        listens += trackId.value to startedAtEpochMillis
        afterRequest()
    }
}

private const val Home = "home"
private const val Minute = 60 * 1_000L
private const val Hour = 60 * Minute
private const val Day = 24 * Hour
private const val LocalDate = "2026-01-01T00:00:00Z"
private const val ServerDate = "2026-02-02T00:00:00Z"
