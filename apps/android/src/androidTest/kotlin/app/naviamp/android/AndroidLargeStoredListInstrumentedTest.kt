package app.naviamp.android

import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.library.AlbumCatalogScope
import app.naviamp.domain.library.AlbumCatalogSnapshot
import app.naviamp.storage.NaviampStorageDatabase
import app.naviamp.storage.NaviampStorageExecutor
import app.naviamp.storage.NaviampStorageSchema
import app.naviamp.storage.StorageLibraryIndexStore
import app.naviamp.storage.StorageMediaSourceStore
import app.naviamp.storage.StorageObjectByteStore
import app.naviamp.storage.StorageProviderResponseStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Only Android limits the size of a row that can be read, so this needs its real database (#938). */
class AndroidLargeStoredListInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun valuesLargerThanTheCursorWindowAreReadBackUnchanged(): Unit = runBlocking {
        val name = "large-stored-list-test.db"
        context.deleteDatabase(name)
        val driver = AndroidSqliteDriver(NaviampStorageSchema, context, name)
        try {
            val queries = NaviampStorageDatabase(driver).naviampStorageQueries
            val sources = StorageMediaSourceStore(queries, { 1L })
            val source = sources.upsertProviderMediaSource(
                ProviderMediaSourceConnection("Server", "https://fixture.invalid", "user", "token", "salt"),
                "cache", "navidrome",
            )
            val scope = AlbumCatalogScope(source.id, "all")
            val snapshot = AlbumCatalogSnapshot(
                (0 until 20_000).map { Album(AlbumId("album-$it"), "Título 🎵 $it", "Artist ${it % 700}", "cover-$it", null) },
                2L,
            )
            val catalog = StorageLibraryIndexStore(queries, sources, { 1L }).albumCatalog
            catalog.replaceAlbumCatalog(scope, snapshot)
            assertEquals(snapshot, catalog.readAlbumCatalog(scope))

            val responses = StorageProviderResponseStore(queries)
            val payload = "🎵".repeat(1_500_000)
            responses.upsertResponse("key", "cache", "tracks", "playlist", payload, 1L, 1L)
            assertTrue(payload == responses.cachedResponse("key")?.payload)
            assertTrue(payload == responses.responsePayloads("cache", "tracks")["key"])

            val images = StorageObjectByteStore(queries, { 1L }, Long.MAX_VALUE, NaviampStorageExecutor(Dispatchers.IO))
            val image = ByteArray(5_000_000) { it.toByte() }
            images.writeObjectBytes("cover", image)
            assertTrue(image.contentEquals(images.objectBytes("cover")))
        } finally {
            driver.close()
            context.deleteDatabase(name)
        }
    }
}
