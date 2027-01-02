package app.naviamp.presentation

import app.naviamp.app.NaviampConnectionPhase
import app.naviamp.app.NaviampConnectionRuntimeState
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.media.ArtistDiscography
import app.naviamp.domain.popular.SimilarArtistCandidate
import app.naviamp.domain.popular.SimilarArtistMatch
import app.naviamp.domain.popular.SimilarArtistsClient
import app.naviamp.domain.popular.SimilarArtistsService
import app.naviamp.domain.provider.DiscoveryBrowsePage
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderCatalogPage
import app.naviamp.domain.provider.ProviderCatalogScope
import app.naviamp.domain.provider.ProviderDiscovery
import app.naviamp.domain.provider.ProviderDiscoveryArtist
import app.naviamp.domain.provider.ProviderDiscoveryArtistDetails
import app.naviamp.domain.provider.ProviderDiscoveryArtistResult
import app.naviamp.domain.provider.ProviderDiscoveryFeed
import app.naviamp.domain.provider.ProviderDiscoveryStatus
import app.naviamp.ui.NaviampArtistDetailActionRequest
import app.naviamp.ui.NaviampArtistDetailCommand
import app.naviamp.ui.NaviampArtistMediaCommand
import app.naviamp.ui.NaviampBackTarget
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.SharedRoute
import app.naviamp.ui.artistActionRequest
import app.naviamp.ui.discoveryCoversDetail
import app.naviamp.ui.naviampBackTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreSimilarArtistSelectionTest {
    @Test fun withoutAurralEveryRowOpensItsOwnExternalPage() = similarTest(native = null) {
        rows.forEachIndexed { index, _ -> select(index) }
        assertEquals(rows.map { it.candidate.externalUrl }, opened)
    }

    @Test fun aRowMatchedToTheLibraryOpensThatLibraryArtist() = similarTest(
        native = null,
        rows = listOf(outside("one", "First"), outside("two", "Second").copy(matchedArtist = Library)),
    ) {
        select(1)
        assertEquals(Library.id.value, shell.artistDetail.selectedArtist?.id)
        assertTrue(opened.isEmpty())
    }

    @Test fun aLibraryMatchStillOpensTheLibraryWhenAurralIsConnected() = similarTest(
        native = Catalog(listOf(catalogArtist(1, "Second"))),
        rows = listOf(outside("one", "First"), outside("two", "Second").copy(matchedArtist = Library)),
    ) {
        select(1)
        assertEquals(Library.id.value, shell.artistDetail.selectedArtist?.id)
        assertTrue(native!!.searches.isEmpty())
    }

    @Test fun oneCatalogMatchOpensThatAurralArtistAndBackReturnsToTheOriginatingArtist() = similarTest(
        native = Catalog(listOf(catalogArtist(1, "Second Act"), catalogArtist(2, "SECOND"), catalogArtist(3, "The Second"))),
    ) {
        select(1)

        assertEquals(listOf("Second"), native!!.searches)
        assertEquals(mbid(2), discovery.artistDetail?.artist?.id)
        assertTrue(discovery.artistPage)
        assertEquals(NaviampBackTarget.DiscoveryArtist, naviampBackTarget(shell))
        assertTrue(opened.isEmpty())

        back()
        assertOnOriginatingArtist()
        back()
        assertNull(shell.artistDetail.selectedArtist)
        assertEquals(SharedRoute.Library, shell.shellChrome.selectedRoute)
    }

    @Test fun severalCatalogMatchesOpenTheCatalogSearch() = similarTest(
        native = Catalog(listOf(catalogArtist(1, "Second"), catalogArtist(2, "second"))),
    ) { assertOpensSearchThenReturns() }

    @Test fun exactMatchesOnSeparatePagesOpenTheCatalogSearch() = similarTest(
        native = Catalog(emptyList(), pages = listOf(listOf(catalogArtist(1, "Second")), listOf(catalogArtist(2, "second")))),
    ) { assertOpensSearchThenReturns(lookupPages = 2) }

    @Test fun oneMatchAcrossAllPagesOpensThatAurralArtist() = similarTest(
        native = Catalog(emptyList(), pages = listOf(
            listOf(catalogArtist(1, "Seconds")), listOf(catalogArtist(2, "Second")), listOf(catalogArtist(3, "Second Act")))),
    ) {
        select(1)
        assertEquals(listOf(0, 1, 2), native!!.offsets)
        assertEquals(mbid(2), discovery.artistDetail?.artist?.id)
        assertTrue(opened.isEmpty())
    }

    @Test fun aMatchThatCannotBeConfirmedAsTheOnlyOneOpensTheCatalogSearch() {
        val match = ProviderCatalogPage(ProviderDiscoveryStatus.Ready, artists = listOf(catalogArtist(1, "Second")), nextOffset = 1)
        for (later in listOf<suspend () -> ProviderCatalogPage>(
            { ProviderCatalogPage(ProviderDiscoveryStatus.Unavailable) },
            { error("offline") },
            { awaitCancellation() },
            { match },
        )) similarTest(native = Catalog(emptyList(), answer = { _, offset -> if (offset == 0) match else later() })) {
            assertOpensSearchThenReturns(lookupPages = 2)
        }
        // More results than a lookup reads.
        similarTest(native = Catalog(emptyList(), answer = { _, offset -> match.copy(nextOffset = offset + 1) })) {
            assertOpensSearchThenReturns(lookupPages = 5)
        }
    }

    @Test fun noCatalogMatchOpensTheCatalogSearch() = similarTest(
        native = Catalog(listOf(catalogArtist(1, "Seconds"))),
    ) { assertOpensSearchThenReturns() }

    @Test fun aMatchWithoutAMusicBrainzIdOpensTheCatalogSearch() = similarTest(
        native = Catalog(listOf(ProviderDiscoveryArtist("unresolved:items:0", "Second"))),
    ) { assertOpensSearchThenReturns() }

    @Test fun aFailedLookupOpensTheExternalPage() {
        for (failure in listOf<suspend () -> ProviderCatalogPage>(
            { ProviderCatalogPage(ProviderDiscoveryStatus.Unavailable) },
            { ProviderCatalogPage(ProviderDiscoveryStatus.SignInRequired) },
            { error("offline") },
            { awaitCancellation() },
        )) similarTest(native = Catalog(emptyList(), answer = { _, _ -> failure() })) {
            select(1)
            assertEquals(listOf(rows[1].candidate.externalUrl), opened)
            assertOnOriginatingArtist()
            assertNull(shell.artistDetail.detail?.similarArtistsStatus)
        }
    }

    @Test fun rowsWhoseProviderIdsRepeatOrAreMissingStillOpenTheirOwnPages() = similarTest(
        native = null,
        rows = serviceMatches(listOf(outside("-1", "First"), outside("-1", "Second"), outside("", "Third"), outside("", "Fourth"))),
    ) {
        for (index in rows.indices) select(index)
        assertEquals(rows.map { it.candidate.externalUrl }, opened)
        assertEquals(4, opened.distinct().size)
        assertOnOriginatingArtist()
    }

    @Test fun aProvidedMusicBrainzIdSkipsTheNameLookup() = similarTest(
        native = Catalog(listOf(catalogArtist(1, "Second"))),
        rows = listOf(outside("one", "First"), outside("two", "Second").let { row ->
            row.copy(candidate = row.candidate.copy(musicBrainzId = mbid(2)))
        }),
    ) {
        select(1)
        assertTrue(native!!.searches.isEmpty())
        assertEquals(mbid(2), discovery.artistDetail?.artist?.id)
        assertEquals(1, native.detailReads)
    }

    @Test fun aProvidedMusicBrainzIdStillOpensTheExternalPageWhenAurralIsUnavailable() = similarTest(
        native = Catalog(emptyList(), detailStatus = ProviderDiscoveryStatus.Unavailable),
        rows = listOf(outside("one", "First").let { row ->
            row.copy(candidate = row.candidate.copy(musicBrainzId = mbid(1)))
        }),
    ) {
        select(0)
        assertEquals(listOf(rows[0].candidate.externalUrl), opened)
        assertOnOriginatingArtist()
    }

    @Test fun findInAurralShowsItsSearchAndReturnsToTheArtist() = similarTest(native = Catalog(emptyList())) {
        core.execute(NaviampCoreCommand.Home.FindInAurral("source", artistId = Origin.id.value))
        scope.runCurrent()
        assertEquals(listOf(Origin.name), native!!.searches)
        assertTrue(shell.discoveryCoversDetail())
        assertEquals(NaviampBackTarget.DiscoveryBrowser, naviampBackTarget(shell))
        back()
        assertOnOriginatingArtist()
    }

    @Test fun theExternalButtonOpensTheWebPageWhileAurralIsConnected() = similarTest(
        native = Catalog(listOf(catalogArtist(2, "Second"))),
    ) {
        send(NaviampArtistDetailCommand.OpenSimilarExternal(rows[1].candidate.externalUrl!!))
        assertEquals(listOf(rows[1].candidate.externalUrl), opened)
        assertTrue(native!!.searches.isEmpty())
    }

    @Test fun aLookupFinishingAfterTheUserLeftDoesNothing() {
        val leaving = listOf<Fixture.() -> Unit>(
            { core.dispatch(NaviampCoreCommand.Navigation.SelectRoute(SharedRoute.Search)) },
            { core.dispatch(NaviampCoreCommand.Navigation.BackFromArtist) },
            { core.dispatch(NaviampCoreCommand.Navigation.OpenNowPlaying) },
            // Even when the user has come back to the page by the time the answer arrives.
            {
                core.dispatch(NaviampCoreCommand.Navigation.OpenNowPlaying)
                scope.runCurrent()
                core.dispatch(NaviampCoreCommand.Navigation.CloseNowPlaying)
            },
        )
        for (leave in leaving) for (answer in listOf(
            ProviderCatalogPage(ProviderDiscoveryStatus.Ready, artists = listOf(catalogArtist(2, "Second"))),
            ProviderCatalogPage(ProviderDiscoveryStatus.Ready),
            ProviderCatalogPage(ProviderDiscoveryStatus.Unavailable),
        )) {
            val gate = CompletableDeferred<ProviderCatalogPage>()
            similarTest(native = Catalog(emptyList(), answer = { _, _ -> gate.await() })) {
                core.dispatch(command(NaviampArtistDetailCommand.SelectSimilar(row(1))))
                scope.runCurrent()
                assertNotNull(shell.artistDetail.detail?.similarArtistsStatus, "The pending lookup is visible")
                leave()
                scope.runCurrent()
                val left = shell
                gate.complete(answer)
                scope.runCurrent()
                assertEquals(left, shell)
                assertTrue(opened.isEmpty())
            }
        }
    }

    @Test fun homeLoadingBehindThePageDoesNotAbandonTheLookup() {
        val gate = CompletableDeferred<ProviderCatalogPage>()
        similarTest(native = Catalog(emptyList(), answer = { _, _ -> gate.await() })) {
            assertNull(shell.home.providerDiscovery)
            core.dispatch(command(NaviampArtistDetailCommand.SelectSimilar(row(1))))
            scope.runCurrent()
            core.dispatch(NaviampCoreCommand.Home.Refresh)
            scope.runCurrent()
            assertNotNull(shell.home.providerDiscovery)
            gate.complete(ProviderCatalogPage(ProviderDiscoveryStatus.Ready, artists = listOf(catalogArtist(2, "Second"))))
            scope.runCurrent()
            assertEquals(mbid(2), discovery.artistDetail?.artist?.id)
        }
    }

    @Test fun backFromAnArtistPickedInTheSearchReturnsToTheSearchThenTheOriginatingArtist() {
        val candidate = catalogArtist(1, "Second")
        similarTest(native = Catalog(listOf(candidate, catalogArtist(2, "second")))) {
            select(1)
            core.execute(NaviampCoreCommand.Home.BrowseDiscoveryArtist("source", candidate))
            scope.runCurrent()
            assertEquals(NaviampBackTarget.DiscoveryArtist, naviampBackTarget(shell))
            back()
            assertEquals(NaviampBackTarget.DiscoveryBrowser, naviampBackTarget(shell))
            assertTrue(shell.discoveryCoversDetail())
            assertEquals("Second", discovery.browser?.query)
            back()
            assertOnOriginatingArtist()
        }
    }

    @Test fun theLastSelectedRowWins() {
        val first = CompletableDeferred<ProviderCatalogPage>()
        similarTest(native = Catalog(emptyList(), answer = { query, _ ->
            if (query == "First") first.await()
            else ProviderCatalogPage(ProviderDiscoveryStatus.Ready, artists = listOf(catalogArtist(2, "Second")))
        })) {
            core.dispatch(command(NaviampArtistDetailCommand.SelectSimilar(row(0))))
            scope.runCurrent()
            core.dispatch(command(NaviampArtistDetailCommand.SelectSimilar(row(1))))
            scope.runCurrent()
            first.complete(ProviderCatalogPage(ProviderDiscoveryStatus.Ready, artists = listOf(catalogArtist(1, "First"))))
            scope.runCurrent()
            assertEquals(mbid(2), discovery.artistDetail?.artist?.id)
            assertTrue(discovery.artistBackStack.isEmpty())
        }
    }

    @Test fun backReopensTheOriginatingArtistAfterAnotherLibraryArtistReplacedIt() = similarTest(
        native = Catalog(listOf(catalogArtist(2, "Second")), libraryArtist = Library),
    ) {
        select(1)
        core.execute(NaviampCoreCommand.Home.OpenDiscoveryLibraryArtist(mbid(2)))
        scope.runCurrent()
        assertEquals(Library.id.value, shell.artistDetail.selectedArtist?.id)
        assertFalse(shell.discoveryCoversDetail())
        assertEquals(NaviampBackTarget.Artist, naviampBackTarget(shell))
        back()
        assertEquals(NaviampBackTarget.DiscoveryArtist, naviampBackTarget(shell))
        back()
        assertOnOriginatingArtist()
        back()
        assertNull(shell.artistDetail.selectedArtist)
        assertEquals(SharedRoute.Library, shell.shellChrome.selectedRoute)
    }

    private suspend fun Fixture.assertOpensSearchThenReturns(lookupPages: Int = 1) {
        select(1)
        // The search page then reads its own first page.
        assertEquals(lookupPages + 1, native!!.offsets.size)
        assertFalse(discovery.artistPage)
        assertEquals(DiscoveryBrowsePage.Search, discovery.browser?.page)
        assertEquals("Second", discovery.browser?.query)
        assertEquals(ProviderCatalogScope.Artist, discovery.browser?.scope)
        assertEquals("Second", discovery.browser?.submittedQuery)
        assertTrue(shell.discoveryCoversDetail())
        assertTrue(opened.isEmpty())
        back()
        assertOnOriginatingArtist()
    }

    private fun Fixture.assertOnOriginatingArtist() {
        assertEquals(Origin.id.value, shell.artistDetail.detail?.artist?.id)
        assertEquals(SharedRoute.Library, shell.shellChrome.selectedRoute)
        assertFalse(shell.discoveryCoversDetail())
        assertEquals(NaviampBackTarget.Artist, naviampBackTarget(shell))
    }

    private class Fixture(
        val core: NaviampCore,
        val scope: TestScope,
        val rows: List<SimilarArtistMatch>,
        val native: Catalog?,
        val opened: List<String>,
    ) {
        val shell get() = core.state.value.shell
        val discovery get() = shell.home.providerDiscovery!!
        fun row(index: Int) = shell.artistDetail.detail!!.similarArtists[index]
        fun command(command: NaviampArtistDetailCommand) = NaviampCoreCommand.Detail.Artist(
            NaviampArtistDetailActionRequest(shell.artistDetail.detail!!.artist, command))
        suspend fun send(command: NaviampArtistDetailCommand) {
            core.execute(command(command))
            scope.runCurrent()
        }
        suspend fun select(index: Int) = send(NaviampArtistDetailCommand.SelectSimilar(row(index)))
        suspend fun back() {
            core.execute(core.state.value.systemBackCommand()!!)
            scope.runCurrent()
        }
    }

    /** The rows as the shared service publishes them for a provider's raw response. */
    private fun serviceMatches(raw: List<SimilarArtistMatch>): suspend () -> List<SimilarArtistMatch> = {
        SimilarArtistsService(
            libraryArtistsSearch = { _, _ -> emptyList() },
            client = object : SimilarArtistsClient {
                override suspend fun similarArtists(artist: Artist, limit: Int) = raw.map { it.candidate }
            },
        ).similarArtists(Origin)
    }

    private fun similarTest(
        native: Catalog?,
        rows: List<SimilarArtistMatch>,
        body: suspend Fixture.() -> Unit,
    ) = similarTest(native, { rows }, body)

    private fun similarTest(
        native: Catalog?,
        rows: suspend () -> List<SimilarArtistMatch> = { listOf(outside("one", "First"), outside("two", "Second"), outside("three", "Third")) },
        body: suspend Fixture.() -> Unit,
    ) = runTest {
        val matches = rows()
        val provider = object : MediaProvider by FakeCoreMediaProvider() {
            override val discovery = native
            override suspend fun artist(artistId: ArtistId) =
                ArtistDetails(listOf(Origin, Library).first { it.id == artistId }, emptyList())
            // The delegate's default would read the delegate's own artist.
            override suspend fun artistDiscography(artistId: ArtistId) =
                ArtistDiscography(artist(artistId))
        }
        val opened = mutableListOf<String>()
        val defaults = fakeCoreServices(provider)
        val initial = NaviampCoreInitialState().let { state ->
            state.copy(connection = NaviampConnectionRuntimeState(phase = NaviampConnectionPhase.Connected, sourceId = "source"),
                product = state.product.copy(shell = state.product.shell.copy(
                connectionSettings = state.product.shell.connectionSettings.copy(currentSourceId = "source"),
            )))
        }
        val core = NaviampCore.create(this, defaults.copy(content = defaults.content.copy(
            homeSupplement = NaviampCoreHomeSupplementSource { NaviampCoreHomeSupplement(sourceId = "source") },
            artistDiscovery = NaviampCoreArtistDiscoveryFactory { _, _ ->
                NaviampCoreArtistDiscoveryServices(similarArtists = { _, _ -> matches })
            },
            externalUri = NaviampCoreExternalUriPort { opened += it },
        )), initial)
        try {
            core.dispatch(NaviampCoreCommand.Navigation.SelectRoute(SharedRoute.Library))
            core.execute(NaviampCoreCommand.Media.ItemAction(
                SharedMediaItemUi(Origin.id.value, Origin.name, "").artistActionRequest(NaviampArtistMediaCommand.Select)))
            runCurrent()
            Fixture(core, this, matches, native, opened).run {
                send(NaviampArtistDetailCommand.FindSimilar)
                body()
            }
        } finally {
            core.close()
        }
    }
}

private val Origin = Artist(ArtistId("origin"), "Origin")
private val Library = Artist(ArtistId("library-second"), "Second")

private fun mbid(number: Int) = "00000000-0000-0000-0000-00000000000$number"
private fun catalogArtist(number: Int, name: String) = ProviderDiscoveryArtist(mbid(number), name, detailsAvailable = true)
private fun outside(id: String, name: String) =
    SimilarArtistMatch(SimilarArtistCandidate("test", id, name, externalUrl = "https://example.test/$name"))

private class Catalog(
    private val artists: List<ProviderDiscoveryArtist>,
    private val libraryArtist: Artist? = null,
    private val detailStatus: ProviderDiscoveryStatus = ProviderDiscoveryStatus.Ready,
    private val pages: List<List<ProviderDiscoveryArtist>> = listOf(artists),
    private val answer: (suspend (String, Int) -> ProviderCatalogPage)? = null,
) : ProviderDiscovery {
    val searches = mutableListOf<String>()
    val offsets = mutableListOf<Int>()
    var detailReads = 0
    override suspend fun load() = ProviderDiscoveryFeed()
    override suspend fun searchCatalog(query: String, scope: ProviderCatalogScope, offset: Int, limit: Int): ProviderCatalogPage {
        searches += query
        offsets += offset
        return answer?.invoke(query, offset) ?: ProviderCatalogPage(ProviderDiscoveryStatus.Ready, artists = pages[offset],
            nextOffset = (offset + 1).takeIf { it < pages.size })
    }
    override suspend fun artistDetails(artist: ProviderDiscoveryArtist): ProviderDiscoveryArtistResult {
        detailReads++
        return ProviderDiscoveryArtistResult(detailStatus, ProviderDiscoveryArtistDetails(artist, libraryArtist = libraryArtist)
            .takeIf { detailStatus == ProviderDiscoveryStatus.Ready })
    }
}
