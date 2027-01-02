package app.naviamp.storage

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.settings.PlaybackSessionSettings
import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackProfileTarget
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.playback.PlaybackTransitionMode
import app.naviamp.domain.queue.PlaybackQueueGroup
import java.util.Properties
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking

class StoragePlaybackSessionStoreTest {
    @Test
    fun reopeningTheDatabasePreservesDuplicateOccurrencesCursorAndQueueProfiles() = runBlocking {
        val directory = java.nio.file.Files.createTempDirectory("naviamp-session-restart").toFile()
        val url = "jdbc:sqlite:${directory.resolve("session.db").absolutePath}"
        val session = PlaybackSessionSettings.fromTracks(
            tracks = listOf(testTrack("duplicate"), testTrack("duplicate"), testTrack("next")),
            currentIndex = 1, playNextCount = 1, positionSeconds = 73.0,
            queueGroups = listOf(PlaybackQueueGroup(
                id = "album", target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album"),
                label = "Album", startIndex = 0, endIndexExclusive = 3,
                profile = PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless),
            )),
        )!!.copy(nowPlayingOpen = true)
        try {
            val first = JdbcSqliteDriver(url)
            try {
                NaviampStorageDatabase.Schema.create(first)
                first.addServer("source")
                store(first).savePlaybackSession(session, "source")
            } finally { first.close() }
            val reopened = JdbcSqliteDriver(url)
            try {
                val store = store(reopened)
                assertEquals(session, store.loadPlaybackSession("source"))
                assertNull(store.loadPlaybackSession("different-source"))
            } finally { reopened.close() }
        } finally { directory.deleteRecursively() }
    }

    @Test
    fun storesRestoresAndDeletesASourceScopedSession() = withServer { driver ->
        val store = store(driver)
        val session = PlaybackSessionSettings.fromTracks(
            tracks = listOf(testTrack("track")),
            currentIndex = 0,
            queueGroups = listOf(
                PlaybackQueueGroup(
                    id = "album-group",
                    target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album"),
                    label = "Album",
                    startIndex = 0,
                    endIndexExclusive = 1,
                    profile = PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless),
                ),
            ),
            positionSeconds = 12.5,
        )!!

        store.savePlaybackSession(session, "source")

        assertEquals(session, store.loadPlaybackSession("source"))
        val performance = store.performanceSnapshot()
        assertTrue(assertNotNull(performance.readMillis) >= 0.0)
        assertTrue(assertNotNull(performance.decodeMillis) >= 0.0)
        assertTrue(assertNotNull(performance.encodeMillis) >= 0.0)
        assertTrue(assertNotNull(performance.writeMillis) >= 0.0)
        assertTrue((performance.payloadCharacters ?: 0) > 0)

        store.savePlaybackSession(null, "source")

        assertNull(store.loadPlaybackSession("source"))
        assertNull(store.loadPlaybackSession(null))
        assertNull(store.loadPlaybackSession(""))
        store.savePlaybackSession(session, "")
        assertNull(store.loadPlaybackSession(""))
    }

    @Test
    fun updatesCursorStateWithoutRewritingAnUnchangedQueue() = withServer { driver ->
        val store = store(driver)
        val first = PlaybackSessionSettings.fromTracks(
            tracks = listOf(testTrack("one"), testTrack("two")),
            currentIndex = 0,
            positionSeconds = 10.0,
        )!!

        store.savePlaybackSession(first, "source")
        assertEquals(true, store.performanceSnapshot().queueRewritten)

        val second = first.copy(currentIndex = 1, positionSeconds = 20.0)
        store.savePlaybackSession(second, "source")

        assertEquals(false, store.performanceSnapshot().queueRewritten)
        assertEquals(second, store.loadPlaybackSession("source"))
    }

    @Test
    fun readsLegacyJsonAndConvertsItOnTheNextSave() = withServer { driver ->
        val queries = NaviampStorageDatabase(driver).naviampStorageQueries
        val store = store(driver)
        val session = PlaybackSessionSettings.fromTracks(
            tracks = listOf(testTrack("legacy")),
            currentIndex = 0,
            positionSeconds = 12.0,
        )!!
        queries.upsertPlaybackSession("source", kotlinx.serialization.json.Json.encodeToString(session), 1L)

        assertEquals(session, store.loadPlaybackSession("source"))

        store.savePlaybackSession(session.copy(positionSeconds = 15.0), "source")

        assertNull(queries.selectPlaybackSession("source").executeAsOneOrNull())
        assertEquals(listOf("legacy"), queries.selectPlaybackSessionQueueTrackIds("source").executeAsList())
        assertEquals(15.0, store.loadPlaybackSession("source")?.positionSeconds)
    }

    /** A save can wait for the writer while the server is deleted, and the server can be added again later. */
    @Test
    fun aSessionOfADeletedServerIsNotWritten() = withServer { driver ->
        val queries = NaviampStorageDatabase(driver).naviampStorageQueries
        val store = store(driver)
        val session = PlaybackSessionSettings.fromTracks(listOf(testTrack("one")), currentIndex = 0)!!
        store.savePlaybackSession(session, "source")
        driver.execute(null, "DELETE FROM media_source", 0)

        store.savePlaybackSession(session.copy(positionSeconds = 9.0), "source")
        store.savePlaybackSession(null, "source")
        store.savePlaybackSession(session.copy(positionSeconds = 9.0), "source")

        assertNull(store.loadPlaybackSession("source"))
        assertEquals(emptyList(), queries.selectPlaybackSessionQueueTrackIds("source").executeAsList())

        driver.addServer("source")
        store.savePlaybackSession(session, "source")
        assertEquals(session, store.loadPlaybackSession("source"))
    }

    @Test
    fun noSessionIsReadOrWrittenOnTheCallersThread() {
        val threads = Executors.newSingleThreadExecutor { Thread(it, StorageThread).apply { isDaemon = true } }
        try {
            withServer { driver ->
                val used = mutableSetOf<String>()
                val store = store(NotingDriver(driver) { used += Thread.currentThread().name.substringBefore(" @") }, threads.asCoroutineDispatcher())
                val session = PlaybackSessionSettings.fromTracks(listOf(testTrack("one")), currentIndex = 0)
                listOf<Pair<String, suspend () -> Unit>>(
                    "save" to { store.savePlaybackSession(session, "source") },
                    "load" to { store.loadPlaybackSession("source") },
                    "clear" to { store.savePlaybackSession(null, "source") },
                ).forEach { (name, use) ->
                    used.clear()
                    use()
                    assertEquals(setOf(StorageThread), used, name)
                }
            }
        } finally {
            threads.shutdown()
        }
    }

    private fun withServer(test: suspend (SqlDriver) -> Unit) =
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { setProperty("foreign_keys", "true") }).use { driver ->
            NaviampStorageDatabase.Schema.create(driver)
            driver.addServer("source")
            runBlocking { test(driver) }
        }

    private fun store(driver: SqlDriver, dispatcher: CoroutineDispatcher = InlineDispatcher) =
        StoragePlaybackSessionStore(NaviampStorageDatabase(driver).naviampStorageQueries, NaviampStorageExecutor(dispatcher), { 42L })
}

private fun testTrack(id: String) = Track(
    id = TrackId(id),
    title = "Track",
    artistName = "Artist",
    albumTitle = null,
    durationSeconds = null,
    coverArtId = null,
    audioInfo = null,
    replayGain = null,
)
