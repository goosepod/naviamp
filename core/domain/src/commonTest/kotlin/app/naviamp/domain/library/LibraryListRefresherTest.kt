package app.naviamp.domain.library

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.LibraryScanStatus
import app.naviamp.domain.provider.MediaPage
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

class LibraryListRefresherTest {
    private var now = 1_000 * Day
    private val lists = SavedList()
    private val hearts = SavedHearts()
    private val server = ListServer()
    private val refresher = LibraryListRefresher(lists, hearts) { now }
    private val albums = refresher.scope("home", LibraryListKind.Albums, server)

    @Test
    fun theScopeCoversTheChosenFolders() {
        server.folders = listOf("2", "1")
        assertEquals(
            LibraryListScope("home", LibraryListKind.Artists, libraryCatalogKey("test", "test", listOf("1", "2"))),
            refresher.scope("home", LibraryListKind.Artists, server),
        )
    }

    @Test
    fun aListThatNeverFinishedIsDue() = runTest {
        assertTrue(refresher.isDue(albums, server))
        lists.save(albums, LibraryListState(40, null, null))
        assertTrue(refresher.isDue(albums, server))
        assertEquals(0, server.scanRequests)
    }

    @Test
    fun aListOfOtherFoldersIsDue() = runTest {
        saveList(age = 0, signature = "scan")
        assertTrue(refresher.isDue(albums.copy(catalogKey = "other"), server))
    }

    @Test
    fun underAnHourTheServerIsNotAsked() = runTest {
        server.scan = scan("new")
        listOf(0, 1, Hour - 1).forEach { age ->
            saveList(age, "old")
            assertFalse(refresher.isDue(albums, server), "$age")
        }
        assertEquals(0, server.scanRequests)
    }

    @Test
    fun afterAnHourOnlyAnotherScanMakesItDue() = runTest {
        listOf(Hour, Day - 1).forEach { age ->
            saveList(age, "old")
            server.scan = scan("old")
            assertFalse(refresher.isDue(albums, server), "same, $age")
            server.scan = scan("new")
            assertTrue(refresher.isDue(albums, server), "another, $age")
            server.scan = scan("new", scanning = true)
            assertFalse(refresher.isDue(albums, server), "still scanning, $age")

            saveList(age, null)
            server.scan = scan("first")
            assertTrue(refresher.isDue(albums, server), "none saved, $age")
        }
    }

    @Test
    fun withoutAScanSignatureItIsDueOnceADay() = runTest {
        val answers = listOf<() -> LibraryScanStatus?>({ null }, { scan(null) }, { scan(" ") }, { error("Offline") })
        answers.forEachIndexed { index, answer ->
            server.scanStatus = answer
            listOf("old", null).forEach { saved ->
                saveList(Day - 1, saved)
                assertFalse(refresher.isDue(albums, server), "answer $index, $saved saved")
                saveList(Day, saved)
                assertTrue(refresher.isDue(albums, server), "answer $index, $saved saved")
            }
        }
    }

    /** Play counts change without a scan. */
    @Test
    fun afterADayItIsDueWithoutAskingTheServer() = runTest {
        server.scan = scan("old")
        saveList(Day, "old")
        assertTrue(refresher.isDue(albums, server))
        assertEquals(0, server.scanRequests)
    }

    @Test
    fun aRefreshInTheFutureIsNotBelieved() = runTest {
        server.scan = scan("old")
        saveList(-1, "old")
        assertTrue(refresher.isDue(albums, server))
    }

    @Test
    fun askingForTheScanCanBeCancelled() = runTest {
        saveList(Hour, "old")
        server.scanStatus = { throw CancellationException("Stopped") }
        assertFailsWith<CancellationException> { refresher.isDue(albums, server) }
        assertFailsWith<CancellationException> { refresh() }
    }

    @Test
    fun aListArrivesInPagesOf200() = runTest {
        server.titles = names(450)
        server.scan = scan("scan")
        server.beforePage = { now += 1_000 }
        val seen = mutableListOf<Int>()

        val result = refresher.refresh(albums, server, { true }, {}) { count ->
            // What is reported is saved.
            assertEquals(count, lists.rows.size)
            seen += count
        }

        // The first load of a list adds nothing that is worth a notice.
        assertEquals(LibraryListRefreshResult(450, emptySet()), result)
        assertEquals(listOf(200, 400, 450), seen)
        assertEquals(listOf(0 to 200, 200 to 200, 400 to 200), server.requests)
        assertEquals(listOf(null, "after 200", "after 400"), server.tokens)
        assertEquals(server.titles, lists.rows)
        assertEquals(LibraryListState(450, now, "scan"), lists.state(albums))
    }

    @Test
    fun artistsAreRefreshedLikeAlbums() = runTest {
        val artists = refresher.scope("home", LibraryListKind.Artists, server)
        server.titles = names(201)
        server.hearts = mapOf("id-3" to "2026-01-01")

        val handedOut = mutableListOf<FavoriteChanges>()

        val result = refresher.refresh(artists, server, { true }, { handedOut += it }) {}

        assertEquals(LibraryListRefreshResult(201, emptySet()), result)
        assertEquals(mapOf(FavoriteKind.Artist to mapOf<String, String?>("id-3" to "2026-01-01")), handedOut.single().byKind)
        assertEquals(server.titles, lists.rows)
        assertEquals(setOf(FavoriteKind.Artist), hearts.answers.map { it.kind }.toSet())
    }

    @Test
    fun whatIsGoneFromTheServerLeavesAtTheEnd() = runTest {
        server.titles = names(450)
        refresh()
        server.titles = names(450) - "id-0" - "id-449" + ("new" to "New")
        var saved = 0

        val result = refresher.refresh(albums, server, { true }, {}) { seen ->
            saved = seen
            assertTrue(lists.rows.keys.containsAll(names(450).keys), "$seen")
        }

        // Also after the last page.
        assertEquals(449, saved)

        assertEquals(LibraryListRefreshResult(449, setOf("new")), result)
        assertEquals(server.titles, lists.rows)
    }

    @Test
    fun anEmptyLibraryEmptiesTheList() = runTest {
        server.titles = names(3)
        refresh()
        server.titles = emptyMap()

        assertEquals(LibraryListRefreshResult(0, emptySet()), refresh())
        assertEquals(LibraryListState(0, now, null), lists.state(albums))
        assertEquals(emptyMap(), lists.rows)
    }

    @Test
    fun aRefreshThatIsCutShortRemovesNothing() = runTest {
        server.titles = names(450)
        refresh()
        val saved = lists.state(albums)
        // Without the first item, which would be the one to go.
        server.titles = names(450) - "id-0"

        server.beforePage = { offset -> if (offset == 200) error("Offline") }
        assertFailsWith<IllegalStateException> { refresh() }
        server.beforePage = { offset -> if (offset == 200) throw CancellationException("Stopped") }
        assertFailsWith<CancellationException> { refresh() }
        server.beforePage = {}

        // The first page again, a page with nothing on it, and both as the last page.
        val first = server.titles.entries.take(200)
        listOf(first to true, emptyList<Map.Entry<String, String>>() to true, first to false).forEachIndexed { index, (rows, hasMore) ->
            server.page = { offset -> (rows to hasMore).takeIf { offset == 200 } }
            assertFailsWith<IllegalStateException>("page $index") { refresh() }
        }
        server.page = { null }

        assertEquals(names(450), lists.rows)
        assertEquals(saved, lists.state(albums))
    }

    /** An album that is added while the pages arrive moves a known one to the last page. */
    @Test
    fun aLastPageWithOnlyKnownItemsEndsTheList() = runTest {
        server.titles = names(200)
        server.page = { offset ->
            if (offset == 0) names(200).entries.toList() to true else listOf(names(200).entries.last()) to false
        }
        assertEquals(200, refresh()?.itemCount)
        assertEquals(LibraryListState(200, now, null), lists.state(albums))

        server.page = { offset ->
            if (offset == 0) names(200).entries.toList() to true else listOf(names(200).entries.last()) to true
        }
        assertFailsWith<IllegalStateException> { refresh() }
    }

    @Test
    fun anEmptyPageBeforeTheReportedTotalIsNotTheEnd() = runTest {
        server.titles = names(450)
        refresh()
        val saved = lists.state(albums)
        server.total = { offset -> 450.takeIf { offset < 400 } }
        server.page = { offset -> (emptyList<Map.Entry<String, String>>() to false).takeIf { offset == 400 } }

        assertFailsWith<IllegalStateException> { refresh() }
        assertEquals(names(450), lists.rows)
        assertEquals(saved, lists.state(albums))

        // Everything that was reported has arrived.
        server.total = { offset -> 400.takeIf { offset < 400 } }
        assertEquals(400, refresh()?.itemCount)
    }

    @Test
    fun aShortLastPageBeforeTheReportedTotalIsNotTheEnd() = runTest {
        server.titles = names(450)
        refresh()
        val saved = lists.state(albums)
        now += Day
        server.total = { offset -> 450.takeIf { offset == 0 } }
        server.page = { offset -> (names(220).entries.drop(200) to false).takeIf { offset == 200 } }

        assertFailsWith<IllegalStateException> { refresh() }

        assertEquals(names(450), lists.rows)
        assertEquals(saved, lists.state(albums))
        assertTrue(refresher.isDue(albums, server))
    }

    @Test
    fun aTotalThatFallsWhilePagesArriveIsReached() = runTest {
        server.titles = names(430)
        server.total = { offset -> if (offset == 0) 450 else 430 }
        assertEquals(430, refresh()?.itemCount)
    }

    /** An album that is added meanwhile moves a known one to the next page, and some servers list one twice. */
    @Test
    fun anItemThatArrivesTwiceCountsTwiceTowardsTheTotal() = runTest {
        server.total = { 401 }
        val rows = names(400).entries.toList()
        server.page = { offset ->
            when (offset) {
                0 -> rows.take(200) to true
                200 -> rows.subList(199, 399) to true
                else -> rows.takeLast(1) to false
            }
        }
        assertEquals(400, refresh()?.itemCount)
    }

    @Test
    fun aCancelledRefreshStops() = runTest {
        server.titles = names(450)
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            refresher.refresh(albums, server, { true }, {}) { awaitCancellation() }
        }
        job.cancel()
        job.join()
        assertEquals(1, server.requests.size)
        assertNull(lists.state(albums)?.refreshedAtEpochMillis)

        // A server that does not notice the cancellation changes nothing any more either.
        lateinit var second: Job
        val before = lists.rows.toMap()
        server.titles = mapOf("other" to "Other")
        server.beforePage = { second.cancel() }
        second = launch { refresh() }
        second.join()
        assertEquals(before, lists.rows)
    }

    @Test
    fun aRefreshThatIsNotCurrentAnyMoreStops() = runTest {
        server.titles = names(450)
        refresh()
        val saved = lists.state(albums)
        server.titles = mapOf("other" to "Other") + names(449)

        assertNull(refresher.refresh(albums, server, { false }, {}) { error("Not current") })
        assertEquals(3, server.requests.size)

        var current = true
        server.beforePage = { current = false }
        assertNull(refresher.refresh(albums, server, { current }, {}) { error("Not current") })
        assertEquals(names(450), lists.rows)

        // The last page is saved, but the list is not finished.
        server.beforePage = {}
        current = true
        assertNull(refresher.refresh(albums, server, { current }, {}) { seen -> if (seen == 450) current = false })
        assertEquals(names(450), lists.rows)
        assertEquals(saved, lists.state(albums))

        // The next one that finishes still tells what is new.
        assertEquals(setOf("other"), refresh()?.addedIds)
        assertEquals(server.titles, lists.rows)
    }

    /** So a server that cannot be reached does not cost the list of the folders chosen before. */
    @Test
    fun otherFoldersReplaceTheListWhenTheirFirstPageArrives() = runTest {
        server.titles = names(3)
        refresh()
        val other = albums.copy(catalogKey = "other")
        server.beforePage = { error("Offline") }
        assertFailsWith<IllegalStateException> { refresher.refresh(other, server, { true }, {}) {} }
        assertEquals(names(3), lists.rows)

        server.beforePage = {}
        server.titles = names(5) - "id-0"
        assertEquals(LibraryListRefreshResult(4, emptySet()), refresher.refresh(other, server, { true }, {}) {})
        assertEquals(server.titles, lists.rows)
    }

    @Test
    fun aListClearedDuringTheRefreshIsNotFinished() = runTest {
        server.titles = names(450)
        assertNull(refresher.refresh(albums, server, { true }, {}) { seen -> if (seen == 200) lists.clear() })
        assertTrue(refresher.isDue(albums, server))
    }

    @Test
    fun aDeletedServerIsNotCurrent() = runTest {
        server.titles = names(3)
        lists.isServerSaved = false
        assertNull(refresher.refresh(albums, server, { true }, {}) { error("Nothing is saved") })
        assertEquals(emptyList(), hearts.answers)
    }

    @Test
    fun theScanBeforeTheFirstPageIsRecorded() = runTest {
        server.titles = names(450)
        server.scan = scan("before")
        server.beforePage = { server.scan = scan("during") }
        refresh()
        assertEquals("before", lists.state(albums)?.scanSignature)
        now += Hour
        assertTrue(refresher.isDue(albums, server))
    }

    @Test
    fun aListIsRefreshedWhenTheScanIsUnknown() = runTest {
        server.titles = names(3)
        server.scanStatus = { error("Offline") }
        refresh()
        assertEquals(LibraryListState(3, now, null), lists.state(albums))
    }

    @Test
    fun heartsAreSavedAfterTheirRowsWithTheTimeBeforeTheFirstPage() = runTest {
        now = 1_000
        server.titles = names(201)
        server.hearts = mapOf("id-1" to "2026-01-01", "id-200" to "favorite")
        server.beforePage = { now += 10 }
        hearts.beforeSave = { ids -> assertTrue(lists.rows.keys.containsAll(ids)) }

        refresh()

        assertEquals(
            listOf(
                Answer("home", FavoriteKind.Album, albums.catalogKey, names(200).keys.map { ServerHeart(it, server.hearts[it]) }, 1_000),
                Answer("home", FavoriteKind.Album, albums.catalogKey, listOf(ServerHeart("id-200", "favorite")), 1_000),
            ),
            hearts.answers,
        )
    }

    /** No later refresh finds them different any more, so nobody else would show them. */
    @Test
    fun everyHeartThatAPageChangesIsHandedOut() = runTest {
        val handedOut = mutableListOf<Map<String, String?>>()
        suspend fun refresh(isCurrent: () -> Boolean = { true }, onPageSaved: suspend (Int) -> Unit = {}) =
            refresher.refresh(albums, server, isCurrent, { handedOut += it.of(FavoriteKind.Album) }, onPageSaved)
        fun handedOut() = handedOut.toList().also { handedOut.clear() }
        server.titles = names(201)
        server.hearts = mapOf("id-1" to "2026-01-01", "id-200" to "2026-01-02")
        refresh()
        assertEquals(listOf<Map<String, String?>>(mapOf("id-1" to "2026-01-01"), mapOf("id-200" to "2026-01-02")), handedOut())
        refresh()
        assertEquals(emptyList(), handedOut())

        // Another server is shown by the time the page is saved.
        var isCurrent = true
        server.hearts = mapOf("id-1" to "2026-01-03", "id-200" to "2026-01-02")
        hearts.beforeSave = { isCurrent = false }
        refresh({ isCurrent })
        assertEquals(listOf<Map<String, String?>>(mapOf("id-1" to "2026-01-03")), handedOut())

        // As the real storage does: it finishes the write, and only then is the caller cancelled.
        lateinit var job: Job
        server.hearts = emptyMap()
        hearts.beforeSave = { job.cancel() }
        hearts.afterSave = { yield() }
        job = launch(start = CoroutineStart.LAZY) { refresh() }
        job.join()
        assertEquals(listOf<Map<String, String?>>(mapOf("id-1" to null)), handedOut())

        // The server fails later.
        hearts.beforeSave = {}
        hearts.afterSave = {}
        server.hearts = mapOf("id-1" to "2026-01-04")
        server.beforePage = { if (server.requests.size > 1) error("Offline") }
        server.requests.clear()
        assertFailsWith<IllegalStateException> { refresh() }
        assertEquals(listOf<Map<String, String?>>(mapOf("id-1" to "2026-01-04")), handedOut())
    }

    private suspend fun refresh() = refresher.refresh(albums, server, { true }, {}) {}

    private fun saveList(age: Long, signature: String?) = lists.save(albums, LibraryListState(3, now - age, signature))

    private fun saveList(age: Int, signature: String?) = saveList(age.toLong(), signature)
}

private const val Hour = 60 * 60 * 1_000L
private const val Day = 24 * Hour

private fun names(count: Int) = (0 until count).associate { "id-$it" to "Name $it" }

private fun scan(signature: String?, scanning: Boolean? = false) = LibraryScanStatus(scanning, 1, signature, 1)

/** One list, with the rules that [LibraryListRepository] promises. */
private class SavedList : LibraryListRepository {
    val rows = linkedMapOf<String, String>()
    private val arriving = linkedMapOf<String, String>()
    var isServerSaved = true
    private var savedScope: LibraryListScope? = null
    private var savedState: LibraryListState? = null

    fun save(scope: LibraryListScope, state: LibraryListState) {
        savedScope = scope
        savedState = state
    }

    fun clear() {
        rows.clear()
        arriving.clear()
        savedScope = null
        savedState = null
    }

    override suspend fun state(scope: LibraryListScope) = savedState.takeIf { scope == savedScope }

    override suspend fun beginRefresh(scope: LibraryListScope): LibraryListState? {
        if (!isServerSaved) return null
        if (scope != savedScope) {
            clear()
            save(scope, LibraryListState(0, null, null))
        }
        return savedState
    }

    override suspend fun saveAlbums(scope: LibraryListScope, albums: List<Album>) =
        saveRows(scope, albums.associate { it.id.value to it.title })

    override suspend fun saveArtists(scope: LibraryListScope, artists: List<Artist>) =
        saveRows(scope, artists.associate { it.id.value to it.name })

    private fun saveRows(scope: LibraryListScope, items: Map<String, String>): Set<String> {
        if (scope != savedScope) return emptySet()
        val new = items - rows.keys
        rows += items - new.keys
        if (savedState?.refreshedAtEpochMillis == null) rows += new else arriving += new
        return new.keys
    }

    override suspend fun finishRefresh(scope: LibraryListScope, seen: Set<String>, state: LibraryListState): Boolean {
        if (scope != savedScope || !(rows.keys + arriving.keys).containsAll(seen)) return false
        rows += arriving
        arriving.clear()
        rows.keys.retainAll(seen)
        savedState = state
        return true
    }

    override suspend fun albums(scope: LibraryListScope, order: LibraryAlbumSortOrder, offset: Int, limit: Int) = error("Unused")
    override suspend fun artists(scope: LibraryListScope, offset: Int, limit: Int) = error("Unused")
    override suspend fun albumsWithText(scope: LibraryListScope, order: LibraryAlbumSortOrder, text: String, limit: Int) = error("Unused")
    override suspend fun artistsWithText(scope: LibraryListScope, text: String, limit: Int) = error("Unused")
    override suspend fun selectedScope(sourceId: String, kind: LibraryListKind) = error("Unused")
    override suspend fun positionOfLetter(scope: LibraryListScope, letter: Char) = error("Unused")
    override suspend fun positionOf(scope: LibraryListScope, order: LibraryAlbumSortOrder, id: String) = error("Unused")
    override suspend fun inListOrder(scope: LibraryListScope, order: LibraryAlbumSortOrder, ids: Set<String>) = error("Unused")
}

private data class Answer(
    val sourceId: String,
    val kind: FavoriteKind,
    val catalogKey: String,
    val hearts: List<ServerHeart>,
    val requestedAtEpochMillis: Long,
)

private class SavedHearts : FavoriteRepository {
    val answers = mutableListOf<Answer>()
    var beforeSave: (ids: List<String>) -> Unit = {}
    var afterSave: suspend () -> Unit = {}
    private val saved = mutableMapOf<String, String?>()

    override suspend fun saveServerHearts(
        sourceId: String,
        kind: FavoriteKind,
        catalogKey: String,
        hearts: List<ServerHeart>,
        requestedAtEpochMillis: Long,
    ): FavoriteChanges {
        beforeSave(hearts.map { it.id })
        answers += Answer(sourceId, kind, catalogKey, hearts, requestedAtEpochMillis)
        val changed = hearts.filter { saved[it.id] != it.favoritedAtIso8601 }
        changed.forEach { saved[it.id] = it.favoritedAtIso8601 }
        afterSave()
        return FavoriteChanges(mapOf(kind to changed.associate { it.id to it.favoritedAtIso8601 }))
    }

    override suspend fun setFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?) = error("Unused")
    override suspend fun savePageHearts(
        sourceId: String, catalogKey: String, received: Map<FavoriteKind, List<ServerHeart>>, requestedAtEpochMillis: Long,
    ) = error("Unused")
    override suspend fun checkTimes(sourceId: String, catalogKey: String) = error("Unused")
    override suspend fun saveCheck(sourceId: String, catalogKey: String, answer: FavoritesAnswer, requestedAtEpochMillis: Long) = error("Unused")
    override suspend fun favoritesToLookUp(sourceId: String, catalogKey: String, limit: Int) = error("Unused")
    override suspend fun saveLookUp(sourceId: String, key: FavoriteKey, heart: ServerHeart?, requestedAtEpochMillis: Long) = error("Unused")
    override suspend fun addHearts(sourceId: String, kind: FavoriteKind, hearts: Map<String, String>) = error("Unused")
    override suspend fun favoriteArtists(sourceId: String, catalogKey: String) = error("Unused")
    override suspend fun saveArtistNames(sourceId: String, artists: List<Artist>) = error("Unused")
    override suspend fun savedName(sourceId: String, key: FavoriteKey) = error("Unused")
    override suspend fun awaitSavedHearts() = error("Unused")
    override suspend fun heartsToShow(sourceId: String, kind: FavoriteKind, received: List<ServerHeart>) = error("Unused")
    override suspend fun favorites(sourceId: String, kind: FavoriteKind, ids: Collection<String>) = error("Unused")
    override suspend fun unsentChanges(sourceId: String, kind: FavoriteKind, ids: Collection<String>) = error("Unused")
}

internal class ListServer : MediaProvider {
    /** Name by ID, for albums and artists alike. */
    var titles = emptyMap<String, String>()
    var hearts = emptyMap<String, String>()
    var folders = emptyList<String>()
    var scan: LibraryScanStatus? = null
    var scanStatus: () -> LibraryScanStatus? = { scan }
    var scanRequests = 0
    val requests = mutableListOf<Pair<Int, Int>>()
    val tokens = mutableListOf<String?>()
    var total: (offset: Int) -> Int? = { null }
    var beforePage: (offset: Int) -> Unit = {}
    /** A wrong page and whether it says that more follow; null for the right one. */
    var page: (offset: Int) -> Pair<List<Map.Entry<String, String>>, Boolean>? = { null }

    override val id = ProviderId("test")
    override val displayName = "Test"
    override val capabilities = ProviderCapabilities(false, false, false, false, false)
    override val selectedMusicFolderIds get() = folders

    override suspend fun libraryScanStatus(): LibraryScanStatus? {
        scanRequests++
        return scanStatus()
    }

    override suspend fun albumsPage(request: MediaPageRequest) =
        page(request) { id, name -> Album(AlbumId(id), name, "Artist", null, null, favoritedAtIso8601 = hearts[id]) }

    override suspend fun artistsPage(request: MediaPageRequest) =
        page(request) { id, name -> Artist(ArtistId(id), name, hearts[id]) }

    private fun <T> page(request: MediaPageRequest, item: (id: String, name: String) -> T): MediaPage<T> {
        requests += request.offset to request.limit
        tokens += request.continuationToken
        beforePage(request.offset)
        val end = request.offset + request.limit
        val (rows, hasMore) = page(request.offset)
            ?: (titles.entries.drop(request.offset).take(request.limit) to (end < titles.size))
        return MediaPage(
            rows.map { item(it.key, it.value) }, request.offset, request.limit, hasMore,
            nextContinuationToken = "after $end".takeIf { hasMore }, totalItemCount = total(request.offset),
        )
    }

    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<Album>()
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("Unused")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("Unused")
    override suspend fun artists(limit: Int) = emptyList<Artist>()
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun search(query: String, limit: Int) = MediaSearchResults()
    override suspend fun streamUrl(request: StreamRequest) = ""
    override fun coverArtUrl(coverArtId: String) = ""
}
