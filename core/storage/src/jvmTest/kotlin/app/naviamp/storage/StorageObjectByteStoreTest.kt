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

class StorageObjectByteStoreTest {
    @Test
    fun aCoverLargerThanAnAndroidRowIsReadBackUnchanged() = withStore { store, _ ->
        val cover = Random(923).nextBytes(AndroidRowLimitBytes * 2 + 12_345)
        store.writeObjectBytes("cover", cover)
        assertContentEquals(cover, store.objectBytes("cover"))
    }

    @Test
    fun aSmallCoverIsReadWithOneQuery() = withStore { store, driver ->
        val cover = Random(1).nextBytes(200_000)
        store.writeObjectBytes("cover", cover)
        driver.imageReads = 0
        assertContentEquals(cover, store.objectBytes("cover"))
        assertEquals(1, driver.imageReads)
    }

    @Test
    fun coversAroundThePartSizeAreReadBackUnchanged() = withStore { store, _ ->
        listOf(0, 1, PartBytes - 1, PartBytes, PartBytes + 1, PartBytes * 2)
            .forEach { size ->
                val cover = Random(size).nextBytes(size)
                store.writeObjectBytes("cover-$size", cover)
                assertContentEquals(cover, store.objectBytes("cover-$size"), "size $size")
            }
    }

    @Test
    fun aDriverWithoutARowLimitReadsALargeCoverWithOneQuery() = withStore(partBytes = null) { store, driver ->
        val cover = Random(924).nextBytes(AndroidRowLimitBytes * 2)
        store.writeObjectBytes("cover", cover)
        driver.imageReads = 0
        assertContentEquals(cover, store.objectBytes("cover"))
        assertEquals(1, driver.imageReads)
    }

    @Test
    fun aMissingCoverIsNull() = withStore { store, _ ->
        assertNull(store.objectBytes("missing"))
    }

    private fun withStore(
        partBytes: Int? = PartBytes,
        test: suspend (StorageObjectByteStore, AndroidRowLimitDriver) -> Unit,
    ) {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { jdbc ->
            NaviampStorageDatabase.Schema.create(jdbc)
            val driver = AndroidRowLimitDriver(jdbc, limited = partBytes != null)
            val queries = NaviampStorageDatabase(driver).naviampStorageQueries
            runBlocking {
                val store = StorageObjectByteStore(
                    queries,
                    nowMillis = { 1L },
                    maxImageCacheBytes = Long.MAX_VALUE,
                    imagePartBytes = partBytes,
                )
                test(store, driver)
            }
        }
    }
}

/** Android's CursorWindow holds 2 MB, and a row that does not fit in it cannot be read. */
private const val AndroidRowLimitBytes = 2 * 1024 * 1024
private const val PartBytes = 1024 * 1024

/** Runs real SQLite and counts image reads. When [limited], refuses the rows that Android refuses. */
private class AndroidRowLimitDriver(
    private val driver: SqlDriver,
    private val limited: Boolean,
) : SqlDriver by driver {
    var imageReads = 0

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        if ("bytes" in sql && "FROM cached_image" in sql && "size_bytes" !in sql) imageReads++
        return driver.executeQuery(identifier, sql, { mapper(if (limited) RowLimitCursor(it) else it) }, parameters, binders)
    }

    private class RowLimitCursor(private val cursor: SqlCursor) : SqlCursor by cursor {
        override fun getBytes(index: Int): ByteArray? = cursor.getBytes(index)?.also { bytes ->
            check(bytes.size < AndroidRowLimitBytes) { "Row too big to fit into CursorWindow" }
        }
    }
}
