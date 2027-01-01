package app.naviamp.app

import app.naviamp.domain.cache.CacheMaintenanceRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class NaviampCacheMaintenanceControllerTest {
    @Test
    fun clearsRepositoryPlatformFilesAndDerivedStateBeforePublishingStatus() = runTest {
        val events = mutableListOf<String>()
        val controller = NaviampCacheMaintenanceController(
            repository = RecordingCacheMaintenanceRepository(events),
            clearPlatformCaches = { events += "platform" },
            clearDerivedState = { events += "derived" },
            setStatus = { status -> events += status },
        )

        controller.clearCache()

        assertEquals(
            listOf("repository", "platform", "derived", "Cache cleared."),
            events,
        )
    }
}

private class RecordingCacheMaintenanceRepository(
    private val events: MutableList<String>,
) : CacheMaintenanceRepository<Unit> {
    override suspend fun clearProviderData() = Unit
    override suspend fun clearCacheData() { events += "repository" }
    override suspend fun clearDownloadData() = Unit
    override suspend fun clearAll() = Unit
    override fun stats() = Unit
}
