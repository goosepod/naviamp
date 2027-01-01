package app.naviamp.android

import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListScope
import app.naviamp.domain.library.LibraryListState
import app.naviamp.domain.library.libraryCatalogKey
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.storage.NaviampStorageDatabase
import app.naviamp.storage.NaviampStorageExecutor
import app.naviamp.storage.NaviampStorageSchema
import app.naviamp.storage.StorageLibraryConversion
import app.naviamp.storage.StorageLibraryListStore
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
            val sources = StorageMediaSourceStore(queries, driver, NaviampStorageExecutor(Dispatchers.Default), { 1L })
            val source = sources.upsertProviderMediaSource(
                ProviderMediaSourceConnection("Server", "https://fixture.invalid", "user", "token", "salt"),
                "cache", "navidrome",
            )
            val executor = NaviampStorageExecutor(Dispatchers.IO)
            // As version 2.14 saved the album list, in one value.
            val scope = LibraryListScope(source.id, LibraryListKind.Albums, libraryCatalogKey("navidrome", "cache", emptyList()))
            val saved = (0 until 20_000).joinToString(",", "[", "]") {
                """{"id":"album-$it","title":"Título 🎵 ${it.toString().padStart(5, '0')}","artistName":"Artist ${it % 700}","coverArtId":"cover-$it","recentlyAddedAtIso8601":null}"""
            }
            driver.execute(null, "INSERT INTO album_catalog_snapshot VALUES (?, ?, ?, 2)", 3) {
                bindString(0, source.id)
                bindString(1, scope.catalogKey)
                bindString(2, saved)
            }
            listOf("favorites", "library-lists").forEach { queries.upsertStorageConversion(it, source.id, "pending", null, 1L) }
            val lists = StorageLibraryListStore(queries, executor, { 1L }, awaitConversion = {})
            StorageLibraryConversion(queries, executor, lists, { 1L }).run()
            assertEquals(LibraryListState(20_000, 2L, null), lists.state(scope))
            val page = lists.albums(scope, LibraryAlbumSortOrder.Title, offset = 19_999, limit = 10)
            assertEquals(listOf("Título 🎵 19999"), page.items.map { it.title })

            val responses = StorageProviderResponseStore(queries)
            val payload = "🎵".repeat(1_500_000)
            responses.upsertResponse("key", "cache", "tracks", "playlist", payload, 1L, 1L)
            assertTrue(payload == responses.cachedResponse("key")?.payload)
            assertTrue(payload == responses.responsePayloads("cache", "tracks")["key"])

            val images = StorageObjectByteStore(queries, { 1L }, Long.MAX_VALUE, executor)
            val image = ByteArray(5_000_000) { it.toByte() }
            images.writeObjectBytes("cover", image)
            assertTrue(image.contentEquals(images.objectBytes("cover")))
        } finally {
            driver.close()
            context.deleteDatabase(name)
        }
    }
}
