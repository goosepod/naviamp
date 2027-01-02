package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.home.FavoriteArtistsStatus
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.library.libraryCatalogKey
import app.naviamp.domain.provider.AlbumListType
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.HomeSectionIds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val Date = "2026-12-31T00:00:00Z"
private const val Minute = 60_000L

/** The favorite artists on Home, in the app as Core builds it. Only the check asks the server for them. */
@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreHomeFavoriteArtistsTest {
    private class Server : MediaProvider by NowPlayingTestProvider() {
        var artists = emptyList<Artist>()
        var homeLoads = 0
        var beforeAnswer: suspend () -> Unit = {}
        var beforeLookUp: suspend () -> Unit = {}
        var cutShort: Exception? = null
        var requests = 0
        var lookedUpDate: String? = Date
        var folders = emptyList<String>()
        override val selectedMusicFolderIds get() = folders

        override suspend fun favorites(): FavoritesAnswer {
            requests++
            beforeAnswer()
            return FavoritesAnswer(artists, emptyList(), emptyList(), cutShort)
        }

        override suspend fun lookUpFavorite(key: FavoriteKey): ServerHeart {
            beforeLookUp()
            return ServerHeart(key.id, lookedUpDate)
        }

        override suspend fun albumList(type: AlbumListType, limit: Int): List<Album> {
            if (type == AlbumListType.Newest) homeLoads++
            return if (type == AlbumListType.Frequent) frequentAlbums else emptyList()
        }
        var frequentAlbums = emptyList<Album>()
    }

    private inner class App(private val scope: TestScope, val saved: FakeSavedLibrary = FakeSavedLibrary()) {
        val server = Server()
        val core = fakeCoreServices(server).let { defaults ->
            NaviampCore.create(scope, defaults.copy(
                content = defaults.content.copy(
                    libraryIndex = CatalogIndexRepository().apply { favorites = saved },
                    homeSupplement = { NaviampCoreHomeSupplement(sourceId = "source") },
                ),
                clockEpochMillis = { 1_000 * 60 * Minute + scope.testScheduler.currentTime },
            ), NaviampCoreInitialState().withSource("source"))
        }
        private var screen: Job? = null
        val section get() = core.state.value.shell.home.content.collectionSections.firstOrNull { it.id == HomeSectionIds.FavoriteArtists }
        val names get() = section?.items?.map { it.mediaItem.title }
        /** What the row has said, one after the other. */
        val statuses = mutableListOf<FavoriteArtistsStatus?>()
        /** Whether the page has said that the server has no favorite artists. */
        var hasSaidNone = false
        var readings = 0

        init {
            saved.beforeFavoriteArtists = { readings++ }
        }

        suspend fun save(name: String, scopeKey: String? = server.libraryCatalogKey) {
            val id = name.lowercase()
            saved.artistNames[id] = name
            saved.setFavorite("source", FavoriteKind.Artist, id, Date)
            scopeKey?.let { saved.heartScopes[Triple("source", FavoriteKind.Artist, id)] = it }
        }

        suspend fun loadHome() {
            core.execute(NaviampCoreCommand.Home.Refresh)
            scope.runCurrent()
            scope.backgroundScope.launch { core.state.map { section?.favoriteArtistsStatus }.distinctUntilChanged().collect { statuses += it } }
            scope.backgroundScope.launch {
                core.state.collect {
                    if (names?.isEmpty() == true && section?.favoriteArtistsStatus == FavoriteArtistsStatus.Ready) hasSaidNone = true
                }
            }
            scope.runCurrent()
        }

        fun open() {
            screen = scope.launch { core.keepFavoritesInSync() }
            scope.runCurrent()
        }

        fun leave() {
            screen?.cancel()
            scope.runCurrent()
        }

        fun after(millis: Long) {
            scope.advanceTimeBy(millis)
            scope.runCurrent()
        }

        fun offlineMode(enabled: Boolean) {
            core.dispatch(NaviampCoreCommand.Settings.ChangeCache(core.state.value.shell.cache.settings.copy(offlineModeEnabled = enabled)))
            scope.runCurrent()
        }

        fun close() {
            leave()
            core.close()
        }
    }

    private fun artist(name: String) = Artist(ArtistId(name.lowercase()), name, Date)

    @Test
    fun homeShowsNewFavoriteArtistsAfterACheck() = runTest {
        val app = App(this)
        app.save("Old")
        app.loadHome()
        assertEquals(listOf("Old"), app.names)

        app.server.artists = listOf(artist("New"))
        app.open()

        assertEquals(listOf("New"), app.names)
        assertEquals("https://art.example/new", app.section?.items?.single()?.mediaItem?.coverArtUrl)
        assertEquals(1, app.server.homeLoads)
        app.close()
    }

    /** The album's heart came with an old copy, and storage has none that could change. */
    @Test
    fun afterTheFirstWholeCheckHomeShowsNoHeartThatTheServerDoesNotHave() = runTest {
        val checks = mapOf<String, App.(maySave: CompletableDeferred<Unit>) -> Unit>(
            "ended" to {},
            "a look-up could not be saved" to { server.beforeLookUp = { saved.refusesHearts = true } },
            // It is saved all the same, and the next one is not due for an hour.
            "stopped in a look-up" to { server.beforeLookUp = { awaitCancellation() } },
            "stopped while it was saved" to { maySave -> saved.beforeSaveCheck = { maySave.await() } },
        )
        for ((check, prepare) in checks) {
            val app = App(this)
            app.save("Elsewhere", scopeKey = "other folders")
            app.server.frequentAlbums = listOf(Album(AlbumId("album"), "Album", "Artist", null, null, favoritedAtIso8601 = Date))
            app.loadHome()
            fun isShown() = app.core.state.value.shell.home.content.frequentAlbums.single().favoriteActive
            assertEquals(true, isShown(), check)
            val maySave = CompletableDeferred<Unit>()
            app.prepare(maySave)
            // Storage is still being read when the check has ended.
            app.saved.afterFavorites = { delay(1_000) }

            app.open()
            app.leave()
            maySave.complete(Unit)
            app.after(10_000)

            assertEquals(false, isShown(), check)
            app.close()
        }
    }

    /** The heart does not change, only the folders that the artist was seen in. */
    @Test
    fun afterAChangeOfFoldersTheRowFillsByItself() = runTest {
        for (isStopped in listOf(false, true)) {
            val app = App(this)
            app.save("One", scopeKey = "other folders")
            app.save("Elsewhere", scopeKey = "other folders")
            app.loadHome()
            assertNull(app.section)

            app.server.artists = listOf(artist("One"))
            // It is not due again for an hour when the app returns.
            if (isStopped) app.server.beforeLookUp = { awaitCancellation() }
            app.open()
            app.leave()

            assertEquals(listOf("One"), app.names, "stopped: $isStopped")
            assertEquals(FavoriteArtistsStatus.Ready, app.section?.favoriteArtistsStatus)
            app.close()
        }
    }

    /** Within the hour of the first check, whose favorites have got the other folders. */
    @Test
    fun goingBackToTheFoldersFromBeforeFillsTheRowAgain() = runTest {
        val app = App(this)
        app.server.artists = listOf(artist("One"))
        app.server.folders = listOf("1")
        app.loadHome()
        app.open()
        for (folders in listOf(listOf("1", "2"), listOf("1"))) {
            app.offlineMode(true)
            app.server.folders = folders
            app.core.execute(NaviampCoreCommand.Home.Refresh)
            runCurrent()
            assertEquals(emptyList(), app.names, "$folders")
            assertEquals(FavoriteArtistsStatus.Failed, app.section?.favoriteArtistsStatus, "$folders")

            app.offlineMode(false)
            assertEquals(listOf("One"), app.names, "$folders")
            assertEquals(FavoriteArtistsStatus.Ready, app.section?.favoriteArtistsStatus, "$folders")
        }
        assertEquals(3, app.server.requests)
        assertFalse(app.hasSaidNone)
        app.close()
    }

    /** No check of both folders is ever whole, for example because one of them is gone on the server. */
    @Test
    fun favoritesStayAlsoWhenOneOfTheFoldersCannotBeRead() = runTest {
        val app = App(this)
        app.server.artists = listOf(artist("One"))
        app.server.folders = listOf("1")
        app.loadHome()
        app.open()

        app.offlineMode(true)
        app.server.folders = listOf("1", "2")
        app.server.cutShort = TestProviderFailure("not found")
        app.core.execute(NaviampCoreCommand.Home.Refresh)
        app.offlineMode(false)

        assertEquals(2, app.server.requests)
        assertEquals(listOf("One"), app.names)
        assertEquals(FavoriteArtistsStatus.Cached, app.section?.favoriteArtistsStatus)
        app.close()
    }

    @Test
    fun aRestartKeepsSayingThatTheLastCheckWasCutShort() = runTest {
        val first = App(this)
        first.save("One")
        first.server.cutShort = TestProviderFailure("timeout")
        first.open()
        first.close()

        val app = App(this, first.saved)
        app.loadHome()
        assertEquals(listOf("One"), app.names)
        assertEquals(listOf<FavoriteArtistsStatus?>(FavoriteArtistsStatus.Cached), app.statuses.toList())
        app.close()
    }

    @Test
    fun manyChangesAtOnceAreReadTogether() = runTest {
        val app = App(this)
        listOf("A", "B", "C", "D").forEach { app.save(it, scopeKey = null) }
        app.loadHome()
        app.readings = 0
        val mayRead = CompletableDeferred<Unit>()
        app.saved.beforeFavoriteArtists = { app.readings++; mayRead.await() }
        app.server.artists = listOf(artist("New"))
        // They are no favorites any more.
        app.server.lookedUpDate = null

        app.open()
        assertEquals(1, app.readings)
        mayRead.complete(Unit)
        runCurrent()

        assertEquals(2, app.readings)
        assertEquals(listOf("New"), app.names)
        app.close()
    }

    @Test
    fun nothingIsReadBeforeHomeIsLoaded() = runTest {
        val app = App(this)
        app.server.artists = listOf(artist("New"))
        app.open()
        assertEquals(1, app.server.requests)
        assertEquals(0, app.readings)
        app.close()
    }

    @Test
    fun aNewServerDoesNotSayThatItHasNoneBeforeItWasAsked() = runTest {
        val app = App(this)
        app.loadHome()
        assertNull(app.section)
        app.open()
        assertEquals(emptyList(), app.names)
        assertEquals(FavoriteArtistsStatus.Ready, app.section?.favoriteArtistsStatus)
        app.close()
    }

    @Test
    fun aFailedCheckSaysThatSavedFavoritesAreShown() = runTest {
        val failures = mapOf<String, Server.() -> Unit>(
            "not reached" to { beforeAnswer = { throw TestProviderFailure("timeout") } },
            "cut short" to { cutShort = TestProviderFailure("timeout") },
        )
        for ((case, fail) in failures) {
            val app = App(this)
            app.save("One")
            app.loadHome()
            app.server.artists = listOf(artist("One"))
            app.server.fail()
            app.open()
            app.after(4 * Minute)
            assertEquals(listOf("One"), app.names, case)
            assertEquals(listOf<FavoriteArtistsStatus?>(FavoriteArtistsStatus.Ready, FavoriteArtistsStatus.Cached), app.statuses.toList(), case)

            app.server.beforeAnswer = {}
            app.server.cutShort = null
            app.core.execute(NaviampCoreCommand.Home.Refresh)
            runCurrent()
            app.after(60 * Minute)
            assertEquals(listOf(FavoriteArtistsStatus.Ready, FavoriteArtistsStatus.Cached, FavoriteArtistsStatus.Ready), app.statuses.toList(), case)
            app.close()
        }
    }

    @Test
    fun aFailedCheckWithoutSavedFavoritesSaysSo() = runTest {
        val app = App(this)
        app.loadHome()
        app.server.beforeAnswer = { throw TestProviderFailure("timeout") }
        app.open()
        assertEquals(emptyList(), app.names)
        assertEquals(FavoriteArtistsStatus.Failed, app.section?.favoriteArtistsStatus)
        app.close()
    }

    @Test
    fun offlineSaysThatSavedFavoritesAreShown() = runTest {
        val app = App(this)
        app.save("One")
        app.server.artists = listOf(artist("One"))
        app.loadHome()
        app.open()
        app.offlineMode(true)
        assertEquals(FavoriteArtistsStatus.Cached, app.section?.favoriteArtistsStatus)
        app.core.execute(NaviampCoreCommand.Home.Refresh)
        assertEquals(FavoriteArtistsStatus.Cached, app.section?.favoriteArtistsStatus)
        assertEquals(listOf("One"), app.names)
        app.offlineMode(false)
        assertEquals(listOf(FavoriteArtistsStatus.Ready, FavoriteArtistsStatus.Cached, FavoriteArtistsStatus.Ready), app.statuses.toList())
        app.close()
    }

    /** What is shown stays, and the reason is only in the log. */
    @Test
    fun favoritesThatCannotBeReadLeaveTheRowAsItIs() = runTest {
        for (status in listOf(FavoriteArtistsStatus.Ready, FavoriteArtistsStatus.Cached)) {
            val app = App(this)
            app.save("One")
            if (status == FavoriteArtistsStatus.Cached) {
                app.server.cutShort = TestProviderFailure("timeout")
                app.open()
                app.leave()
            }
            app.loadHome()
            app.saved.isBroken = true
            app.core.execute(NaviampCoreCommand.Home.Refresh)
            runCurrent()
            assertEquals(listOf("One"), app.names)
            assertEquals(listOf<FavoriteArtistsStatus?>(status), app.statuses.toList())
            app.close()
        }
    }
}
