package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.diagnostics.NaviampFault
import app.naviamp.domain.diagnostics.NaviampFaultInjection
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.provider.MediaPage
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.ui.NaviampLibraryView
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampCoreCatalogDiagnosticsTest {
    @BeforeTest
    fun reset() {
        NaviampLog.resetForTest()
        NaviampFaultInjection.resetForTest()
    }

    @AfterTest
    fun cleanUp() = reset()

    @Test
    fun albumIndexFailureIsLoggedWithCodeAndNoMessage() = runTest {
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> =
                throw IllegalStateException("https://nd.home.lan/rest?u=me")
        }
        val store = NaviampCoreStateStore().apply { useSource("source") }
        val controller = NaviampCoreCatalogController(store, { provider }, libraryLists = FakeSavedLibrary().refresher)
        controller.dispatch(NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums))
        controller.execute(NaviampCoreCommand.Library.Refresh)
        assertTrue(store.state.value.shell.library.albums.syncStatus.albumIndexFailed)
        val ring = NaviampLog.ringText()
        assertTrue(ring.contains("library.albumIndex.failed"), ring)
        assertTrue(ring.contains("code=AlbumIndexRefreshFailed"), ring)
        assertTrue(ring.contains("IllegalStateException"), ring)
        assertFalse(ring.contains("nd.home.lan"), ring)
    }

    @Test
    fun aFailedScanStatusIsLoggedWithCodeAndNoMessage() = runTest {
        val provider = object : MediaProvider by CatalogTestProvider() {
            override suspend fun libraryScanStatus() = throw IllegalStateException("https://nd.home.lan/rest?u=me")
        }
        val store = NaviampCoreStateStore().apply { useSource("source") }
        val controller = NaviampCoreCatalogController(store, { provider }, libraryLists = FakeSavedLibrary().refresher)
        controller.dispatch(NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums))
        controller.execute(NaviampCoreCommand.Library.Refresh)
        val ring = NaviampLog.ringText()
        assertTrue(ring.contains("library.scanStatus.failed code=LibraryScanStatusFailed"), ring)
        assertFalse(ring.contains("nd.home.lan"), ring)
    }

    @Test
    fun injectedAlbumsFaultPropagatesToCommandFailure() = runTest {
        val store = NaviampCoreStateStore().apply { useSource("source") }
        val controller = NaviampCoreCatalogController(
            store, { CatalogTestProvider() }, libraryLists = FakeSavedLibrary().refresher,
        )
        val failures = mutableListOf<Throwable>()
        val router = NaviampCoreCommandRouter(backgroundScope, listOf(controller)) { _, cause -> failures += cause }
        NaviampFaultInjection.arm(NaviampFault.AlbumCatalogLoad)
        router.dispatch(NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums))
        runCurrent()
        assertEquals(1, failures.size)
        val ring = NaviampLog.ringText()
        assertTrue(ring.contains("core.command.failed command=ChangeView"), ring)
        assertTrue(ring.contains("IllegalStateException"), ring)
        assertFalse(ring.contains("Injected"), ring)
    }
}
