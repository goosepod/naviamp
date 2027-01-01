package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Reading back images around the part boundaries is covered by [StorageCriticalStoresTest]. */
class StorageObjectByteStoreTest {
    @Test
    fun aLargeImageIsReadInRowsThatAndroidCanReturn() = withStore(readsWholeImages = false) { store, driver ->
        val cover = Random(923).nextBytes(AndroidRowLimitBytes * 2 + 12_345)
        store.writeObjectBytes("cover", cover)
        assertContentEquals(cover, store.objectBytes("cover"))
        assertTrue(driver.imageRowSizes.all { it < AndroidRowLimitBytes }, "${driver.imageRowSizes}")
    }

    @Test
    fun aDriverWithoutARowLimitReadsALargeImageOnce() = withStore(readsWholeImages = true) { store, driver ->
        val cover = Random(924).nextBytes(AndroidRowLimitBytes * 2)
        store.writeObjectBytes("cover", cover)
        assertContentEquals(cover, store.objectBytes("cover"))
        assertEquals(listOf(cover.size), driver.imageRowSizes)
        store.writeObjectBytes("empty", ByteArray(0))
        assertNull(store.objectBytes("empty"))
        assertNull(store.objectBytes("missing"))
    }

    private fun withStore(
        readsWholeImages: Boolean,
        test: suspend (StorageObjectByteStore, ImageRowDriver) -> Unit,
    ) {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { jdbc ->
            NaviampStorageDatabase.Schema.create(jdbc)
            val driver = ImageRowDriver(jdbc)
            val store = StorageObjectByteStore(
                NaviampStorageDatabase(driver).naviampStorageQueries,
                nowMillis = { 1L },
                maxImageCacheBytes = Long.MAX_VALUE,
                executor = NaviampStorageExecutor(InlineDispatcher),
                readsWholeImages = readsWholeImages,
            )
            runBlocking { test(store, driver) }
        }
    }
}

/** Android's CursorWindow holds 2 MB, and a row that does not fit in it cannot be read. */
private const val AndroidRowLimitBytes = 2 * 1024 * 1024

/** Runs real SQLite and records the size of every image row it returns. */
private class ImageRowDriver(private val driver: SqlDriver) : SqlDriver by driver {
    val imageRowSizes = mutableListOf<Int>()

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> = driver.executeQuery(identifier, sql, { mapper(RecordingCursor(it)) }, parameters, binders)

    private inner class RecordingCursor(private val cursor: SqlCursor) : SqlCursor by cursor {
        override fun getBytes(index: Int): ByteArray? = cursor.getBytes(index)?.also { imageRowSizes += it.size }
    }
}
