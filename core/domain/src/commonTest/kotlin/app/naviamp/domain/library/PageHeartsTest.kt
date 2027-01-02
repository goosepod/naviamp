package app.naviamp.domain.library

import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.provider.MediaProvider
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val Old = "2026-01-01T00:00:00Z"
private const val New = "2026-02-02T00:00:00Z"

@OptIn(ExperimentalCoroutinesApi::class)
class PageHeartsTest {
    private val favorites = FakeFavorites()
    private val handedOut = mutableListOf<Map<FavoriteKind, Map<String, String?>>>()
    private val pageHearts = PageHearts(favorites) { sourceId, changes -> handedOut += changes.byKind.also { assertEquals("source", sourceId) } }
    private val server = server()

    @AfterTest fun clearLog() = NaviampLog.resetForTest()

    private fun server(artists: Boolean = true, albums: Boolean = true, tracks: Boolean = true) = object : MediaProvider by ListServer() {
        override val capabilities = ListServer().capabilities.copy(
            supportsArtistFavorites = artists, supportsAlbumFavorites = albums, supportsTrackFavorites = tracks)
    }

    private fun tracks(vararg hearts: Pair<String, String?>) = mapOf(FavoriteKind.Track to hearts.map { (id, date) -> ServerHeart(id, date) })

    private fun isChecked() { favorites.checks["any folders"] = FavoriteCheckTimes(2, lastWholeAtEpochMillis = 1) }

    @Test
    fun beforeTheFirstWholeCheckHeartsAreShownAsReceived() = runTest {
        favorites.hearts[FavoriteKind.Track to "saved"] = New
        favorites.unsent = setOf("removed")

        val shown = pageHearts.ofCopies("source", server, tracks("one" to Old, "two" to null, "saved" to null, "removed" to Old))

        assertEquals(mapOf("one" to Old, "two" to null, "saved" to New, "removed" to null), shown.of(FavoriteKind.Track))
    }

    /** Their age is unknown, so they are not saved either. */
    @Test
    fun afterItASavedResponseShowsTheSavedHeart() = runTest {
        isChecked()
        favorites.hearts[FavoriteKind.Track to "added"] = New

        val shown = pageHearts.ofCopies("source", server, tracks("added" to null, "removed" to Old))

        assertEquals(mapOf("added" to New, "removed" to null), shown.of(FavoriteKind.Track))
        assertEquals(mapOf("added" to New), favorites.dates(FavoriteKind.Track))
        assertEquals(emptyList(), favorites.answers)
    }

    @Test
    fun anAnswerIsSavedAndThenShown() = runTest {
        favorites.hearts[FavoriteKind.Track to "removed"] = Old

        val shown = pageHearts.ofAnswer("source", server, tracks("added" to New, "removed" to null, "undated" to "favorite"), 5)

        assertEquals(mapOf("added" to New, "removed" to null, "undated" to FakeFavorites.FirstSeen), shown.of(FavoriteKind.Track))
        assertEquals(mapOf("added" to New, "undated" to FakeFavorites.FirstSeen), favorites.dates(FavoriteKind.Track))
        assertEquals(listOf(5L), favorites.answers.map { it.requestedAt })
        assertEquals(listOf(shown.byKind), handedOut)
    }

    /** The other pages are updated once for it, not once for each kind. */
    @Test
    fun anAnswerOfSeveralKindsIsHandedOutOnce() = runTest {
        val received = FavoriteKind.entries.associateWith { listOf(ServerHeart("one", New)) }

        val shown = pageHearts.ofAnswer("source", server, received, 5)

        assertEquals(FavoriteKind.entries.associateWith { mapOf<String, String?>("one" to New) }, shown.byKind)
        assertEquals(listOf(shown.byKind), handedOut)
    }

    @Test
    fun anAnswerOfSeveralKindsThatCannotBeSavedIsLoggedOnce() = runTest {
        favorites.isBroken = true

        val shown = pageHearts.ofAnswer("source", server, FavoriteKind.entries.associateWith { listOf(ServerHeart("one", New)) }, 5)

        assertTrue(shown.isEmpty)
        assertEquals(1, NaviampLog.ringText().split("favorite.save.failed").size - 1, NaviampLog.ringText())
    }

    /** With and without a whole check: the storage did not take it, so what it says does not count. */
    @Test
    fun aLateAnswerDoesNotShowAnOldHeart() = runTest {
        favorites.hearts[FavoriteKind.Track to "added here"] = New
        listOf("added here", "removed here").forEach { favorites.changedAt[FavoriteKind.Track to it] = 7 }
        repeat(2) {
            val shown = pageHearts.ofAnswer("source", server, tracks("added here" to null, "removed here" to Old), 5)
            assertEquals(mapOf("added here" to New, "removed here" to null), shown.of(FavoriteKind.Track))
            isChecked()
        }
    }

    /** As for the library pages, a cancelled page must not keep from the others what nothing else will tell them. */
    @Test
    fun whatWasSavedIsHandedOutAlsoWhenThePageIsGone() = runTest {
        val gate = CompletableDeferred<Unit>()
        favorites.awaitConversion = { gate.await() }
        val page = launch { pageHearts.ofAnswer("source", server, tracks("one" to New), 5) }
        runCurrent()
        page.cancelAndJoin()
        assertEquals(emptyList(), favorites.answers, "Nothing is saved after a page is gone")

        favorites.awaitConversion = {}
        val slow = PageHearts(favorites) { _, changes -> handedOut += changes.byKind }
        lateinit var second: kotlinx.coroutines.Job
        second = launch {
            favorites.onAnswerWritten = { second.cancel(); kotlinx.coroutines.yield() }
            slow.ofAnswer("source", server, tracks("one" to New), 5)
            awaitCancellation()
        }
        second.join()
        assertEquals(listOf(mapOf(FavoriteKind.Track to mapOf<String, String?>("one" to New))), handedOut)
    }

    @Test
    fun aServerWithoutFavoritesIsLeftAlone() = runTest {
        isChecked()
        val received = heartsOf() + tracks("one" to Old) + mapOf(FavoriteKind.Album to listOf(ServerHeart("one", Old)))
        for ((provider, kinds) in listOf(server(artists = false, albums = false, tracks = false) to emptySet(), server(tracks = false) to setOf(FavoriteKind.Album))) {
            assertEquals(kinds, pageHearts.ofCopies("source", provider, received).byKind.keys)
            assertEquals(kinds, pageHearts.ofAnswer("source", provider, received, 5).byKind.keys)
            assertEquals(kinds, favorites.answers.map { it.kind }.toSet())
        }
        assertTrue(PageHearts(null) { _, _ -> }.ofAnswer("source", server, received, 5).isEmpty)
    }

    /** An offline playlist can be open without a connection. */
    @Test
    fun withoutAConnectionSavedHeartsAreShown() = runTest {
        isChecked()
        assertEquals(mapOf<String, String?>("one" to null), pageHearts.ofCopies("source", null, tracks("one" to Old)).of(FavoriteKind.Track))
    }

    @Test
    fun whatStorageCannotSayIsLeftOut() = runTest {
        favorites.isBroken = true

        assertEquals(emptySet(), pageHearts.ofAnswer("source", server, tracks("one" to New), 5).byKind.keys)
        assertEquals(emptySet(), pageHearts.ofCopies("source", server, tracks("one" to New)).byKind.keys)

        val log = NaviampLog.ringText()
        assertTrue("favorite.save.failed kind=Track code=FavoriteSaveFailed" in log, log)
        assertTrue("favorite.readFailed kind=Track code=FavoriteReadFailed" in log, log)
    }
}
