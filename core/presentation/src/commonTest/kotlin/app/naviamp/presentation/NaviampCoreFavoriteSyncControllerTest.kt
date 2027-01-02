package app.naviamp.presentation

import app.naviamp.app.NaviampConnectionAttemptPlan
import app.naviamp.app.NaviampProviderActionController
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.TrackId
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteChecker
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.PendingActionSubmitListen
import app.naviamp.domain.provider.PendingProviderAction
import app.naviamp.domain.provider.PendingProviderActionRepository
import app.naviamp.domain.provider.ProviderFailure
import app.naviamp.domain.provider.ProviderFailureKind
import app.naviamp.domain.provider.favoriteKindOfAction
import app.naviamp.domain.provider.pendingAction
import app.naviamp.ui.NaviampSavedConnectionUi
import app.naviamp.ui.NaviampStatusMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

private const val Date = "2026-12-31T00:00:00Z"
private const val Minute = 60_000L
private const val Hour = 60 * Minute

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreFavoriteSyncControllerTest {
    private class Failure(override val failureKind: ProviderFailureKind) : Exception("https://nd.home.lan/rest?u=me"), ProviderFailure

    private class Server(name: String = "home") : MediaProvider by NowPlayingTestProvider() {
        override val cacheNamespace = name
        override var selectedMusicFolderIds = emptyList<String>()
        override var capabilities = NowPlayingTestProvider().capabilities
        /** Every request about favorites and plays, in order. */
        val requests = mutableListOf<String>()
        val checks get() = requests.count { it == "favorites" }
        var favorites = emptyList<String>()
        var gone = emptySet<String>()
        var beforeRequest: suspend (String) -> Unit = {}

        private suspend fun request(name: String) {
            requests += name
            beforeRequest(name)
        }

        override suspend fun favorites(): FavoritesAnswer {
            request("favorites")
            return FavoritesAnswer(emptyList(), favorites.map { ServerHeart(it, Date) }, emptyList(), failure = null)
        }

        override suspend fun lookUpFavorite(key: FavoriteKey): ServerHeart? {
            request("look up ${key.id}")
            return if (key.id in gone) null else ServerHeart(key.id, null)
        }

        override suspend fun setArtistFavorite(artistId: ArtistId, favorite: Boolean) = request("heart ${artistId.value}")
        override suspend fun setAlbumFavorite(albumId: AlbumId, favorite: Boolean) = request("heart ${albumId.value}")
        override suspend fun setTrackFavorite(trackId: TrackId, favorite: Boolean) = request("heart ${trackId.value}")
        override suspend fun submitListen(trackId: TrackId, startedAtEpochMillis: Long) {
            request("listen ${trackId.value}")
            if (trackId.value in gone) throw Failure(ProviderFailureKind.Gone)
        }
    }

    /** Changes that were not sent yet, without the rules for hearts of the real storage. */
    private class Unsent : PendingProviderActionRepository {
        val rows = mutableListOf<PendingProviderAction>()
        var isBroken = false
        private var lastId = 0L

        fun add(type: String, id: String, favorite: Boolean? = null, startedAt: Long? = null, sourceId: String = "source") {
            rows += PendingProviderAction(++lastId, sourceId, type, id, favorite, startedAt, createdAtEpochMillis = 0)
        }
        fun heart(kind: FavoriteKind, id: String, favorite: Boolean = true) = add(kind.pendingAction, id, favorite)
        fun listen(id: String) = add(PendingActionSubmitListen, id, startedAt = 1)

        override suspend fun enqueuePendingProviderAction(
            sourceId: String, actionType: String, entityId: String, boolValue: Boolean?, longValue: Long?, replaceMatchingEntityAction: Boolean,
        ) = add(actionType, entityId, boolValue, longValue, sourceId)
        override suspend fun pendingProviderActions(sourceId: String): List<PendingProviderAction> {
            check(!isBroken) { StorageProblem }
            return rows.filter { it.sourceId == sourceId }
        }
        override suspend fun pendingProviderAction(id: Long) = rows.firstOrNull { it.id == id }
        override suspend fun deletePendingProviderAction(id: Long) { rows.removeAll { it.id == id } }
        override suspend fun deletePendingProviderActions(sourceId: String, actionType: String, entityId: String) {
            rows.removeAll { it.sourceId == sourceId && it.actionType == actionType && it.entityId == entityId }
        }
        override suspend fun settlePendingProviderAction(id: Long, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges {
            val change = rows.firstOrNull { it.id == id } ?: return FavoriteChanges.None
            rows -= change
            val kind = favoriteKindOfAction(change.actionType) ?: return FavoriteChanges.None
            return if (heart == null) FavoriteChanges.None else FavoriteChanges(mapOf(kind to mapOf(heart.id to heart.favoritedAtIso8601)))
        }
        override suspend fun postponePendingProviderAction(id: Long) = Unit
        override suspend fun refusePendingProviderAction(id: Long, nextTryAtEpochMillis: Long) {
            val index = rows.indexOfFirst { it.id == id }
            rows[index] = rows[index].copy(refusalCount = rows[index].refusalCount + 1, nextTryAtEpochMillis = nextTryAtEpochMillis)
        }
    }

    private inner class App(private val scope: TestScope, var provider: Server = Server()) {
        val saved = FakeSavedLibrary()
        val unsent = Unsent()
        val store = NaviampCoreStateStore()
        val shown = mutableListOf<Pair<String, Map<FavoriteKind, Map<String, String?>>>>()
        val notices get() = store.state.value.overlays.statusSequence
        val notice get() = store.state.value.overlays.status?.message
        private var screen: Job? = null
        private val sync = controller()

        init { connect("source") }

        /** Counts how often the loop looked for a provider that is gone. */
        private var looksForProvider = 0
        var hasProvider = true

        private fun currentProvider() = if (hasProvider) provider else {
            check(++looksForProvider < 100) { "The loop does not pause" }
            null
        }

        private fun now() = 1_000 * Hour + scope.testScheduler.currentTime

        fun controller() = NaviampCoreFavoriteSyncController(
            store, ::currentProvider, NaviampProviderActionController(unsent) { now() }, FavoriteChecker(saved) { now() },
            savedName = saved::savedName, onHeartsChanged = { source, changes -> shown += source to changes.byKind },
            onChecked = { _, _ -> },
        )

        fun connect(sourceId: String?, offline: Boolean = false, isConnecting: Boolean = false) = store.updateShell {
            it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = sourceId,
                connection = it.connectionSettings.connection.copy(connected = true, offline = offline, isConnecting = isConnecting)))
        }

        fun open(sync: NaviampCoreFavoriteSyncController = this.sync) {
            screen = scope.launch { sync.keepInSync() }
            scope.runCurrent()
        }
        /** Without waiting for what that stops. */
        fun leave() { screen?.cancel() }
        fun close() { leave(); scope.runCurrent() }
        fun refresh() = sync.syncNow()
        suspend fun sendOnly(sourceId: String = "source") = sync.sendOnly(sourceId)
        fun after(millis: Long) { scope.advanceTimeBy(millis); scope.runCurrent() }
    }

    @Test
    fun aCheckRunsOnConnectAndThenHourly() = runTest {
        val app = App(this)
        app.provider.favorites = listOf("album")
        app.open()
        app.after(59 * Minute)
        assertEquals(1, app.provider.checks)
        assertEquals(listOf("source" to mapOf(FavoriteKind.Album to mapOf<String, String?>("album" to Date))), app.shown.toList())
        app.after(2 * Minute)
        assertEquals(2, app.provider.checks)
        assertEquals(1, app.shown.size)
        app.close()
    }

    @Test
    fun returningWithinTheHourChecksNothing() = runTest {
        val app = App(this)
        app.open()
        app.close()
        app.after(40 * Minute)
        app.open()
        assertEquals(1, app.provider.checks)
        app.close()
        app.after(21 * Minute)
        assertEquals(1, app.provider.checks)
        app.open()
        assertEquals(2, app.provider.checks)
        app.close()
    }

    @Test
    fun aNewControllerKeepsTheHour() = runTest {
        val app = App(this)
        app.open()
        app.close()
        app.open(app.controller())
        assertEquals(1, app.provider.checks)
        app.close()
    }

    @Test
    fun nothingRunsInTheBackground() = runTest {
        val app = App(this)
        app.open()
        app.close()
        app.provider.requests.clear()
        app.refresh()
        app.after(2 * Hour)
        assertEquals(emptyList(), app.provider.requests.toList())

        app.unsent.heart(FavoriteKind.Track, "sent")
        app.unsent.heart(FavoriteKind.Track, "gone")
        app.provider.gone = setOf("gone")
        app.sendOnly()
        assertEquals(listOf("look up sent", "heart sent", "look up gone"), app.provider.requests.toList())
        // Nobody would see the notice.
        assertEquals(listOf("gone"), app.unsent.rows.map { it.entityId })
        assertEquals(0L, app.notices)
    }

    /** No later check would find it different. */
    @Test
    fun aCheckStoppedHalfwayHasShownWhatItSaved() = runTest {
        val stops = mapOf<String, App.() -> Unit>("left" to { leave() }, "other folders" to {
            provider.selectedMusicFolderIds = listOf("other")
            store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(
                connection = it.connectionSettings.connection.copy(serverVersion = "other"))) }
        })
        for ((case, stop) in stops) {
            val app = App(this)
            app.provider.favorites = listOf("new")
            app.saved.setFavorite("source", FavoriteKind.Album, "one", Date)
            app.saved.setFavorite("source", FavoriteKind.Album, "two", Date)
            var lookUps = 0
            app.provider.beforeRequest = { if (it.startsWith("look up") && ++lookUps == 2) { app.stop(); awaitCancellation() } }
            app.open()
            assertEquals(listOf("new", "one"), app.shown.take(2).flatMap { it.second.getValue(FavoriteKind.Album).keys }, case)
            app.provider.beforeRequest = {}
            app.close()
        }
    }

    /** The server may have it already, and would count it twice. */
    @Test
    fun aListenOnItsWayIsNotSentAgainWhenTheAppReturns() = runTest {
        val stops = mapOf<String, App.() -> Unit>(
            "left" to { close(); open() },
            "reconnected" to { connect("source", isConnecting = true); runCurrent(); connect("source"); runCurrent() },
        )
        for ((case, stopAndReturn) in stops) {
            val app = App(this)
            listOf("song", "next").forEach { app.unsent.listen(it) }
            val answered = CompletableDeferred<Unit>()
            app.provider.beforeRequest = { if (it == "listen song") answered.await() }
            app.open()
            app.stopAndReturn()
            assertEquals(listOf("listen song"), app.provider.requests.toList(), case)
            answered.complete(Unit)
            runCurrent()
            assertEquals(listOf("listen song", "listen next", "favorites"), app.provider.requests.toList(), case)
            assertEquals(emptyList(), app.unsent.rows.toList(), case)
            app.close()
        }
    }

    @Test
    fun aStorageErrorDoesNotEndTheLoop() = runTest {
        NaviampLog.resetForTest()
        try {
            val app = App(this)
            app.unsent.isBroken = true
            app.saved.isBroken = true
            app.open()
            assertEquals(0, app.provider.checks)
            app.sendOnly()
            val log = NaviampLog.ringText()
            assertTrue("code=UnsentChangesStorageFailed" in log, log)
            assertTrue("code=FavoriteCheckFailed" in log, log)
            app.unsent.isBroken = false
            app.saved.isBroken = false
            app.unsent.listen("song")
            app.after(5 * Minute)
            assertEquals(listOf("listen song", "favorites"), app.provider.requests.toList())

            // Storage fails just when the app leaves the screen, which would reach the crash handler.
            NaviampLog.resetForTest()
            app.saved.beforeSaveCheck = { app.leave(); yield(); error(StorageProblem) }
            app.after(Hour)
            assertTrue("code=FavoriteCheckFailed" in NaviampLog.ringText(), NaviampLog.ringText())
        } finally {
            NaviampLog.resetForTest()
        }
    }

    @Test
    fun aProviderWithoutFavoritesIsNeverAsked() = runTest {
        val app = App(this)
        app.provider.capabilities = app.provider.capabilities.copy(
            supportsTrackFavorites = false, supportsArtistFavorites = false, supportsAlbumFavorites = false)
        app.unsent.listen("song")
        app.open()
        app.refresh()
        app.after(2 * Hour)
        assertEquals(listOf("listen song"), app.provider.requests.toList())
        app.close()
    }

    @Test
    fun aManualRefreshChecksAtOnceAndOnlyOnce() = runTest {
        val app = App(this)
        app.open()
        app.after(Minute)
        app.refresh()
        app.refresh()
        runCurrent()
        assertEquals(2, app.provider.checks)
        app.after(Minute)
        assertEquals(2, app.provider.checks)

        // While one is running, by hand or by itself.
        for (wait in listOf(Minute, 2 * Hour)) {
            val released = CompletableDeferred<Unit>()
            app.provider.beforeRequest = { released.await() }
            val before = app.provider.checks
            if (wait == Minute) { app.after(wait); app.refresh(); runCurrent() } else app.after(wait)
            assertEquals(before + 1, app.provider.checks)
            app.refresh()
            runCurrent()
            released.complete(Unit)
            app.after(Minute)
            assertEquals(before + 1, app.provider.checks, "$wait")
        }
        app.close()
    }

    /** What the server has refused waits, but not when the user asks. */
    @Test
    fun aManualRefreshSendsWhatWaitsAlsoWhenACheckIsRunning() = runTest {
        for (isRunning in listOf(false, true)) {
            val app = App(this)
            val released = CompletableDeferred<Unit>()
            app.provider.beforeRequest = { if (it == "favorites" && isRunning) released.await() else if (it == "heart one") throw Failure(ProviderFailureKind.Refused) }
            app.unsent.heart(FavoriteKind.Track, "one")
            app.open()
            assertEquals(1, app.unsent.rows.single().refusalCount)
            app.provider.beforeRequest = {}
            app.refresh()
            released.complete(Unit)
            runCurrent()
            assertEquals(emptyList(), app.unsent.rows.toList(), "$isRunning")
            assertEquals(if (isRunning) 1 else 2, app.provider.checks)
            app.close()
        }
    }

    @Test
    fun anUnreachableServerIsTriedAgainAfterFiveMinutes() = runTest {
        val app = App(this)
        app.provider.beforeRequest = { throw Failure(ProviderFailureKind.Connection) }
        app.open()
        app.after(4 * Minute)
        assertEquals(1, app.provider.checks)
        app.after(Minute)
        assertEquals(2, app.provider.checks)

        app.provider.beforeRequest = {}
        app.connect("source", offline = true)
        app.after(Minute)
        assertEquals(2, app.provider.checks)
        app.connect("source")
        runCurrent()
        assertEquals(3, app.provider.checks)
        app.close()
    }

    /** A database reset takes it away before the state says so. */
    @Test
    fun theLoopPausesAlsoWithoutAProvider() = runTest {
        val app = App(this)
        app.open()
        app.refresh()
        app.hasProvider = false
        app.after(Hour)
        app.hasProvider = true
        app.after(5 * Minute)
        assertEquals(2, app.provider.checks)
        app.close()
    }

    @Test
    fun offlineAsksNothing() = runTest {
        val app = App(this)
        app.unsent.listen("song")
        app.connect("source", offline = true)
        app.open()
        app.refresh()
        app.sendOnly()
        app.after(2 * Hour)
        assertEquals(emptyList(), app.provider.requests.toList())
        app.connect("source")
        runCurrent()
        assertEquals(listOf("listen song", "favorites"), app.provider.requests.toList())

        // Turned on while changes are sent: what has not begun stays.
        listOf("first", "second").forEach { app.unsent.listen(it) }
        app.provider.beforeRequest = { app.connect("source", offline = true) }
        app.sendOnly()
        assertEquals(listOf("second"), app.unsent.rows.map { it.entityId })
        app.close()
    }

    @Test
    fun storedChangesGoFirst() = runTest {
        val app = App(this)
        app.unsent.heart(FavoriteKind.Album, "album")
        app.unsent.listen("song")
        app.open()
        assertEquals(listOf("look up album", "heart album", "listen song", "favorites"), app.provider.requests.toList())
        app.close()
    }

    @Test
    fun oneNoticeForAllThatWasLost() = runTest {
        val app = App(this)
        app.provider.gone = setOf("one", "two", "three", "unliked")
        listOf("one", "two", "three").forEach { app.unsent.heart(FavoriteKind.Track, it) }
        app.unsent.heart(FavoriteKind.Track, "unliked", favorite = false)
        app.open()
        assertEquals(1L, app.notices)
        assertEquals(NaviampStatusMessage.ChangesNotSaved, app.notice)
        // The server does not have them, so their hearts go.
        assertEquals(setOf("one", "two", "three", "unliked"), app.shown.single().second.getValue(FavoriteKind.Track).keys)
        app.refresh()
        app.after(Hour)
        assertEquals(1L, app.notices)

        // An unfavorite of something that is gone is no loss.
        app.unsent.heart(FavoriteKind.Track, "unliked", favorite = false)
        app.after(5 * Minute)
        assertEquals(emptyList(), app.unsent.rows.toList())
        assertEquals(1L, app.notices)
        app.close()
    }

    @Test
    fun oneLostFavoriteIsNamed() = runTest {
        suspend fun noticeFor(breaksNames: Boolean = false, store: App.() -> Unit): NaviampStatusMessage? {
            val app = App(this)
            FavoriteKind.entries.forEach { app.saved.names[FavoriteKey(it, "one")] = "100% $it" }
            app.provider.gone = setOf("one", "nameless")
            app.store()
            if (breaksNames) app.provider.beforeRequest = { app.saved.isBroken = true }
            app.open()
            app.close()
            assertEquals(1L, app.notices)
            return app.notice
        }
        FavoriteKind.entries.forEach { kind ->
            assertEquals(NaviampStatusMessage.FavoriteNotSaved("100% $kind"), noticeFor { unsent.heart(kind, "one") })
        }
        assertEquals(NaviampStatusMessage.ChangesNotSaved, noticeFor { unsent.heart(FavoriteKind.Track, "nameless") })
        assertEquals(NaviampStatusMessage.ChangesNotSaved, noticeFor { unsent.listen("one") })
        assertEquals(NaviampStatusMessage.ChangesNotSaved, noticeFor { unsent.heart(FavoriteKind.Track, "one"); unsent.listen("one") })
        assertEquals(NaviampStatusMessage.ChangesNotSaved, noticeFor(breaksNames = true) { unsent.heart(FavoriteKind.Track, "one") })
    }

    /** It is not stored any more by then, so this is the only time to tell. */
    @Test
    fun aLossIsToldAlsoWhenTheAppLeavesJustThen() = runTest {
        val app = App(this)
        app.saved.names[FavoriteKey(FavoriteKind.Track, "one")] = "One"
        app.unsent.heart(FavoriteKind.Track, "one")
        app.provider.gone = setOf("one")
        app.saved.beforeName = { app.leave(); yield() }
        app.open()
        assertEquals(NaviampStatusMessage.FavoriteNotSaved("One"), app.notice)
        assertEquals(1, app.shown.size)
    }

    @Test
    fun switchingServersEndsTheOldCheck() = runTest {
        val home = Server("home")
        val app = App(this, home)
        home.favorites = listOf("at home")
        home.beforeRequest = { awaitCancellation() }
        app.open()
        assertEquals(1, home.checks)

        // The provider is the new one before the state names its server.
        val work = Server("work").apply { favorites = listOf("at work") }
        app.connect("source", isConnecting = true)
        app.provider = work
        app.after(10 * Minute)
        assertEquals(0, work.checks)
        app.connect("work")
        runCurrent()

        assertEquals(1, work.checks)
        assertEquals(listOf("work" to mapOf(FavoriteKind.Album to mapOf<String, String?>("at work" to Date))), app.shown.toList())
        assertEquals(emptyMap(), app.saved.allFavorites("source", FavoriteKind.Album))
        app.after(10 * Minute)
        assertEquals(1, home.checks)
        app.close()
    }

    /** Also with the app off screen, where no loop runs. */
    @Test
    fun connectingSendsWhatIsStored() = runTest {
        val server = Server()
        val unsent = Unsent().apply { listen("song") }
        val defaults = fakeCoreServices(server, providerActions = NaviampProviderActionController(unsent) { 0L })
        val core = NaviampCore.create(this, defaults.copy(connection = object : NaviampCoreProviderSessionPort by defaults.connection {
            override suspend fun connect(request: NaviampCoreConnectionRequest, plan: NaviampConnectionAttemptPlan) =
                NaviampCoreConnectedSession(sourceId = "source", displayName = "Home", serverVersion = "1",
                    inventory = NaviampCoreConnectionInventory(currentSourceId = "source"))
        }))
        runCurrent()
        assertEquals(emptyList(), server.requests.toList())

        core.execute(NaviampCoreCommand.Connection.ConnectSaved(NaviampSavedConnectionUi(
            id = "source", displayName = "Home", serverUrl = "https://music.example", username = "demo")))
        runCurrent()

        assertEquals(listOf("listen song"), server.requests.toList())
        core.close()
    }

    /** As the app builds it, with the loop and each of the ways to refresh by hand. */
    @Test
    fun everyManualRefreshOfTheAppChecks() = runTest {
        val server = Server()
        val saved = FakeSavedLibrary()
        val defaults = fakeCoreServices(server)
        val core = NaviampCore.create(this, defaults.copy(content = defaults.content.copy(
            libraryIndex = CatalogIndexRepository().apply { favorites = saved })), NaviampCoreInitialState().withSource("source"))
        server.favorites = listOf("album")
        val screen = launch { core.keepFavoritesInSync() }
        runCurrent()
        assertEquals(1, server.checks)
        assertEquals(mapOf("album" to Date), saved.allFavorites("source", FavoriteKind.Album))

        listOf(NaviampCoreCommand.Home.Refresh, NaviampCoreCommand.Library.Refresh, NaviampCoreCommand.Settings.RefreshLibrary)
            .forEachIndexed { index, command ->
                core.dispatch(command)
                runCurrent()
                assertEquals(index + 2, server.checks, "$command")
            }
        screen.cancel()
        core.close()
    }
}
