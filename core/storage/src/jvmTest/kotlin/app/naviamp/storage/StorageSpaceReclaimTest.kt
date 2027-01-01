package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StorageSpaceReclaimTest {
    @Test fun doesNotReclaimWhileBusy() = withFreedSpace { driver ->
        assertFalse(driver.reclaim(isIdle = { false }))

        assertEquals(0, driver.vacuums)
        assertTrue(driver.reclaim())
        assertEquals(1, driver.vacuums)
    }

    @Test fun doesNotReclaimWhenWorkStartedWhileItWaitedForTheWriter() = withFreedSpace { driver ->
        val idle = ArrayDeque(listOf(true, false))

        assertFalse(driver.reclaim(isIdle = idle::removeFirst))

        assertEquals(0, driver.vacuums)
        assertTrue(driver.reclaim())
        assertEquals(1, driver.vacuums)
    }

    @Test fun reclaimsOncePerSchemaVersion() = withFreedSpace { driver ->
        assertTrue(driver.reclaim())
        assertEquals(0L, driver.queryLong("PRAGMA freelist_count"))
        assertEquals(1L, driver.queryLong("SELECT COUNT(*) FROM media_source"))

        driver.freeSpace()
        assertTrue(driver.reclaim())
        assertEquals(1, driver.vacuums)

        // What the previous version recorded does not count for this one.
        driver.execute(null, "UPDATE storage_conversion SET cursor = '${NaviampStorageSchema.version - 1}'", 0)
        assertTrue(driver.reclaim())
        assertEquals(2, driver.vacuums)
    }

    @Test fun fewFreePagesAreLeftForSqliteToReuse() = withTempDatabase { file ->
        openRaw(file).use { raw ->
            initializeNaviampStorageDatabase(raw)
            val driver = VacuumCounter(raw)

            assertTrue(driver.reclaim())
            driver.freeSpace()
            assertTrue(driver.reclaim())

            assertEquals(0, driver.vacuums)
        }
    }

    @Test fun freeSpaceBelowAQuarterOfTheFileIsLeftForSqliteToReuse() = withFreedSpace { driver ->
        driver.keepImage(megabytes = 40)

        assertTrue(driver.reclaim())
        driver.execute(null, "DELETE FROM cached_image", 0)
        assertTrue(driver.reclaim())

        assertEquals(0, driver.vacuums, "it was recorded as done")
    }

    @Test fun aQuarterOfTheFileIsReclaimed() = withFreedSpace { driver ->
        driver.keepImage(megabytes = 20)

        assertTrue(driver.reclaim())

        assertEquals(1, driver.vacuums)
    }

    @Test fun aDatabaseTooLargeToRewriteQuicklyIsLeftUntilItIsSmaller() = withFreedSpace { driver ->
        driver.freeSpace(megabytes = 32)
        driver.keepImage(megabytes = 64)

        assertTrue(driver.reclaim(), "asking again in this session does not help")
        assertEquals(0, driver.vacuums)

        driver.execute(null, "DELETE FROM cached_image", 0)
        driver.keepImage(megabytes = 60)
        assertTrue(driver.reclaim())
        assertEquals(1, driver.vacuums)
    }

    @Test fun aFailureLeavesTheDatabaseUsableAndIsTriedAgainLater() = withFreedSpace { driver ->
        driver.failure = IllegalStateException("database or disk is full")

        assertFailsWith<IllegalStateException> { driver.reclaim() }

        assertEquals(1L, driver.queryLong("SELECT COUNT(*) FROM media_source"))
        driver.freeSpace()
        driver.failure = null
        assertTrue(driver.reclaim())
        assertEquals(1, driver.vacuums)
    }

    @Test fun openingDoesNotReclaim() = withFreedSpace { driver ->
        val pages = driver.queryLong("PRAGMA page_count")

        initializeNaviampStorageDatabase(driver)
        prepareNaviampStorageDriver(driver)

        assertEquals(0, driver.vacuums)
        assertEquals(pages, driver.queryLong("PRAGMA page_count"))
    }

    private fun SqlDriver.reclaim(isIdle: () -> Boolean = { true }): Boolean =
        runBlocking { reclaimStorageSpace(this@reclaim, NaviampStorageExecutor(InlineDispatcher), isIdle) }

    /** An upgraded database with one server and enough free pages to be worth reclaiming. */
    private fun withFreedSpace(test: (VacuumCounter) -> Unit) = withTempDatabase { file ->
        openRaw(file).use { raw ->
            initializeNaviampStorageDatabase(raw)
            raw.execute(
                null,
                "INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, " +
                    "salt, created_at_epoch_millis) VALUES ('a', 'navidrome', 'a', 'A', 'https://a.invalid', 'u', '', '', 1)",
                0,
            )
            raw.freeSpace()
            test(VacuumCounter(raw))
        }
    }

    private fun SqlDriver.freeSpace(megabytes: Int = 8) {
        saveImage("deleted", megabytes)
        execute(null, "DELETE FROM cached_image WHERE url = 'deleted'", 0)
    }

    /** Saves an image beside the free pages, which stay as many as they were. */
    private fun SqlDriver.keepImage(megabytes: Int) {
        val free = queryLong("PRAGMA freelist_count") * queryLong("PRAGMA page_size") / 1_048_576
        saveImage("deleted", free.toInt())
        saveImage("kept", megabytes)
        execute(null, "DELETE FROM cached_image WHERE url = 'deleted'", 0)
    }

    private fun SqlDriver.saveImage(url: String, megabytes: Int) {
        val size = megabytes * 1_048_576
        execute(null, "INSERT INTO cached_image VALUES ('$url', zeroblob($size), $size, 1, 1)", 0)
    }
}

private class VacuumCounter(private val delegate: SqlDriver) : SqlDriver by delegate {
    var vacuums = 0
    var failure: Throwable? = null

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        if (sql == "VACUUM") {
            failure?.let { throw it }
            vacuums++
        }
        return delegate.execute(identifier, sql, parameters, binders)
    }
}
