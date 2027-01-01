package app.naviamp.storage

import kotlin.test.Test
import kotlin.test.assertEquals

class StorageUpgradeTest {
    @Test fun everyReleaseKeepsUserDataAndReopens() = ReleaseSchema.entries.forEach { release ->
        withTempDatabase { file ->
            createReleaseDatabase(file, release)
            val before = openRaw(file).use(::readKeptData)
            repeat(2) {
                openRaw(file).use { driver ->
                    initializeNaviampStorageDatabase(driver)
                    assertEquals(NaviampStorageSchema.version, driver.userVersion(), release.name)
                    assertEquals(emptyList(), missingKeptStorage(driver), release.name)
                    assertEquals(before, readKeptData(driver), release.name)
                }
            }
        }
    }

    /** A database from a restored backup or an upgrade that an old version left half done. */
    @Test fun aDatabaseWithoutAnIndexThatIsDroppedStillUpgrades() {
        fun upgradedWithout(vararg indexes: String): List<List<String?>> {
            lateinit var schema: List<List<String?>>
            withTempDatabase { file ->
                createReleaseDatabase(file, ReleaseSchema.V2_13_3)
                openRaw(file).use { driver ->
                    indexes.forEach { driver.execute(null, "DROP INDEX $it", 0) }
                    upgradeNaviampStorage(driver)
                    schema = readSchema(driver)
                }
            }
            return schema
        }
        val expected = upgradedWithout()
        listOf("download_retention_track", "cached_sidecar_status_track").forEach { assertEquals(expected, upgradedWithout(it), it) }
    }

    @Test fun audioFilesThatWaitForDeletionAreStillRecorded() = withTempDatabase { file ->
        createReleaseDatabase(file, ReleaseSchema.V2_13_3)
        openRaw(file).use { driver ->
            driver.execute(null, "INSERT INTO pending_audio_file VALUES ('/downloads/a.flac', 'download', 5)", 0)

            val pending = initializeNaviampStorageDatabase(driver).naviampStorageQueries.selectPendingFiles().executeAsOne()

            assertEquals(Pending_file("/downloads/a.flac", "download", 5), pending)
        }
    }
}
