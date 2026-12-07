package app.naviamp.domain.cache

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class ObjectByteStoreServiceTest {
    @Test
    fun returnsCachedBytesWithoutFetchingAgain() = runTest {
        val store = InMemoryObjectByteStore()
        val service = ObjectByteStoreService(store)
        var fetchCount = 0

        val first = service.bytes("cover-1") {
            fetchCount++
            byteArrayOf(1, 2, 3)
        }
        val second = service.bytes("cover-1") {
            fetchCount++
            byteArrayOf(4, 5, 6)
        }

        assertContentEquals(byteArrayOf(1, 2, 3), first)
        assertContentEquals(byteArrayOf(1, 2, 3), second)
        assertEquals(1, fetchCount)
    }

    @Test
    fun deleteRemovesCachedBytes() = runTest {
        val store = InMemoryObjectByteStore()
        val service = ObjectByteStoreService(store)
        service.bytes("cover-1") { byteArrayOf(1) }

        store.deleteObjectBytes("cover-1")
        val bytes = service.bytes("cover-1") { byteArrayOf(2) }

        assertContentEquals(byteArrayOf(2), bytes)
    }

    @Test
    fun cachedBytesReturnsOnlyStoredBytes() = runTest {
        val store = InMemoryObjectByteStore()
        val service = ObjectByteStoreService(store)

        assertEquals(null, service.cachedBytes("cover-1"))

        service.bytes("cover-1") { byteArrayOf(7, 8, 9) }

        assertContentEquals(byteArrayOf(7, 8, 9), service.cachedBytes("cover-1"))
    }

    @Test
    fun promotesEquivalentLegacyKeyWithoutFetching() = runTest {
        val store = InMemoryObjectByteStore()
        val service = ObjectByteStoreService(store)
        store.writeObjectBytes("cover-1?token=old", byteArrayOf(4, 5, 6))
        var fetched = false

        val bytes = service.bytes(
            key = "cover-1",
            equivalentKey = { candidate -> candidate.substringBefore('?') == "cover-1" },
            fetch = {
                fetched = true
                byteArrayOf(9)
            },
        )

        assertContentEquals(byteArrayOf(4, 5, 6), bytes)
        assertEquals(false, fetched)
        assertContentEquals(byteArrayOf(4, 5, 6), store.objectBytes("cover-1"))
    }

    @Test
    fun aFailedFetchFallsBackToTheSameArtworkAtAnotherSize() = runTest {
        // Downloads keep a thumbnail; offline, the player's larger cover must still find it.
        val store = InMemoryObjectByteStore()
        val service = ObjectByteStoreService(store)
        store.writeObjectBytes("cover-1?size=512", byteArrayOf(5, 1, 2))
        store.writeObjectBytes("cover-2?size=512", byteArrayOf(9))

        val bytes = service.bytes(
            key = "cover-1?size=2048",
            equivalentKey = { false },
            sameArtwork = { candidate -> candidate.substringBefore('?') == "cover-1" },
            fetch = { throw IllegalStateException("offline") },
        )

        assertContentEquals(byteArrayOf(5, 1, 2), bytes)
        // The smaller copy is not stored as the larger size, so the full cover is fetched once online.
        assertEquals(null, store.objectBytes("cover-1?size=2048"))
    }

    @Test
    fun aFailedFetchWithoutAnotherSizeStillFails() = runTest {
        val store = InMemoryObjectByteStore()
        val service = ObjectByteStoreService(store)
        store.writeObjectBytes("cover-2?size=512", byteArrayOf(9))

        val failure = kotlin.runCatching {
            service.bytes(
                key = "cover-1?size=2048",
                equivalentKey = { false },
                sameArtwork = { candidate -> candidate.substringBefore('?') == "cover-1" },
                fetch = { throw IllegalStateException("offline") },
            )
        }.exceptionOrNull()

        assertEquals("offline", failure?.message)
    }

    @Test
    fun aSuccessfulFetchIsPreferredOverAnotherSize() = runTest {
        val store = InMemoryObjectByteStore()
        val service = ObjectByteStoreService(store)
        store.writeObjectBytes("cover-1?size=512", byteArrayOf(5))

        val bytes = service.bytes(
            key = "cover-1?size=2048",
            equivalentKey = { false },
            sameArtwork = { candidate -> candidate.substringBefore('?') == "cover-1" },
            fetch = { byteArrayOf(20, 48) },
        )

        assertContentEquals(byteArrayOf(20, 48), bytes)
        assertContentEquals(byteArrayOf(20, 48), store.objectBytes("cover-1?size=2048"))
    }

    @Test
    fun offlineArtworkComesFromTheCacheWithoutAskingTheServer() = runTest {
        val store = InMemoryObjectByteStore()
        var offline = true
        val service = ObjectByteStoreService(store, fetchAllowed = { !offline })
        var fetches = 0
        store.writeObjectBytes("cover-1?size=512", byteArrayOf(5, 1, 2))

        val otherSize = service.bytes(
            key = "cover-1?size=2048",
            equivalentKey = { false },
            sameArtwork = { candidate -> candidate.substringBefore('?') == "cover-1" },
            fetch = { fetches++; byteArrayOf(20, 48) },
        )
        val missing = kotlin.runCatching {
            service.bytes("cover-2?size=512") { fetches++; byteArrayOf(9) }
        }.exceptionOrNull()

        assertContentEquals(byteArrayOf(5, 1, 2), otherSize)
        assertEquals(true, missing is ArtworkFetchOfflineException)
        assertEquals(0, fetches, "Offline, artwork never reaches the server")

        offline = false
        assertContentEquals(byteArrayOf(9), service.bytes("cover-2?size=512") { fetches++; byteArrayOf(9) })
        assertEquals(1, fetches)
    }
}
