package app.naviamp.domain.radio

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.ProviderResponseCacheRepository
import app.naviamp.domain.cache.ProviderResponseService
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame

class RadioServiceTest {
    @Test fun unavailableSonicUsesInstantMixForTrackAndAlbumRadioWithoutCallingSonic() = runTest {
        val provider = FakeRadioProvider(radioTracks = listOf(track("regular")))
        val service = RadioService(provider, similarityMethod = RadioSimilarityMethod.SonicSimilarity)
        assertEquals(listOf("regular"), service.trackRadio(track("seed"), true).map { it.id.value })
        assertEquals(listOf("regular"), service.trackRadio(TrackId("seed")).map { it.id.value })
        assertTrue(service.albumRadio(AlbumId("album-one")).any { it.id.value == "regular" })
        assertEquals(0, provider.sonicCalls)
    }

    @Test
    fun albumSeedUsesProviderResponseServiceForAlbumTracks() = runTest {
        val cache = RecordingProviderResponseCacheRepository()
        val provider = FakeRadioProvider()
        val service = RadioService(provider, providerResponseService = ProviderResponseService(cache))

        val seed = service.albumSeed(album("album-one"))

        assertEquals(track("album-track"), seed)
        assertEquals(listOf("provider-one:album:album-one"), cache.keys)
        assertEquals(1, provider.albumCalls)
    }

    @Test
    fun albumRadioAlwaysStartsWithATrackFromTheSelectedAlbum() = runTest {
        val albumTracks = listOf(track("album-one-a"), track("album-one-b"))
        val provider = FakeRadioProvider(
            radioTracks = listOf(track("recommendation-one"), track("recommendation-two")),
            albumTracksById = mapOf(AlbumId("album-one") to albumTracks),
        )

        val tracks = RadioService(provider).albumRadio(AlbumId("album-one"))

        assertEquals(true, tracks.first() in albumTracks)
        assertEquals(
            setOf("recommendation-one", "recommendation-two"),
            tracks.drop(1).map { it.id.value }.toSet(),
        )
    }

    @Test
    fun artistSeedUsesProviderResponseServiceForArtistAndAlbumDetails() = runTest {
        val cache = RecordingProviderResponseCacheRepository()
        val provider = FakeRadioProvider()
        val service = RadioService(provider, providerResponseService = ProviderResponseService(cache))

        val seed = service.artistSeed(artist("artist-one"))

        assertEquals(track("album-track"), seed)
        assertEquals(
            listOf(
                "provider-one:artist:artist-one",
                "provider-one:album:album-one",
            ),
            cache.keys,
        )
        assertEquals(1, provider.artistCalls)
        assertEquals(1, provider.albumCalls)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun bothTrackRadioEntryPointsUseTheSharedRegularRequestDeadline() = runTest {
        val provider = object : MediaProvider by FakeRadioProvider() {
            override suspend fun instantMixTracks(trackId: TrackId, count: Int): List<Track> {
                delay(60_000)
                return listOf(track("late"))
            }
        }
        for (byId in listOf(true, false)) {
            val started = testScheduler.currentTime
            val service = RadioService(provider)
            val failure = assertFailsWith<SimilarityRequestException> {
                if (byId) service.trackRadio(TrackId("seed")) else service.trackRadio(track("seed"), false)
            }
            assertTrue(failure.timedOut)
            assertEquals(10_000L, testScheduler.currentTime - started)
        }
    }

    @Test
    fun trackRadioPrefersSonicTracksWhenEnabledAndSupported() = runTest {
        val provider = FakeRadioProvider(
            supportsSonicSimilarity = true,
            sonicTracks = listOf(track("seed"), track("sonic-one"), track("sonic-two")),
            radioTracks = listOf(track("provider-radio")),
        )
        val service = RadioService(provider)

        val tracks = service.trackRadio(track("seed"), preferSonicSimilarity = true)

        assertEquals(listOf("sonic-one", "sonic-two"), tracks.map { it.id.value })
        assertEquals(0, provider.trackRadioCalls)
    }

    @Test
    fun trackRadioReturnsEmptyWithoutSubstitution() = runTest {
        val provider = FakeRadioProvider(
            supportsSonicSimilarity = true,
            sonicTracks = emptyList(),
            radioTracks = listOf(track("provider-radio")),
        )
        val service = RadioService(provider)

        val tracks = service.trackRadio(track("seed"), preferSonicSimilarity = true)

        assertEquals(emptyList(), tracks)
        assertEquals(0, provider.trackRadioCalls)
    }

    @Test fun trackRadioReportsSonicFailureWithoutSubstitution() = runTest {
        val failure = IllegalStateException("backend unavailable")
        val provider = FakeRadioProvider(supportsSonicSimilarity = true, sonicFailure = failure)
        val diagnostics = mutableListOf<RadioBuildDiagnostics?>()
        assertSame(failure, assertFailsWith<IllegalStateException> {
            RadioService(provider, onSimilarityResult = { diagnostics += it.radioDiagnostics() }).trackRadio(track("seed"), true)
        })
        assertEquals(listOf<RadioBuildDiagnostics?>(RadioBuildDiagnostics(RadioBuildOutcome.Failed)), diagnostics)
        assertEquals(0, provider.trackRadioCalls)
    }

    @Test @OptIn(ExperimentalCoroutinesApi::class)
    fun trackRadioTimeoutDoesNotSubstitute() = runTest {
        val provider = FakeRadioProvider(supportsSonicSimilarity = true, sonicDelayMillis = 60_000)
        assertTrue(assertFailsWith<SimilarityRequestException> { RadioService(provider).trackRadio(track("seed"), true) }.timedOut)
        assertEquals(10_000L, testScheduler.currentTime)
        assertEquals(0, provider.trackRadioCalls)
    }

    @Test
    fun trackRadioDoesNotFallbackAfterCancellation() = runTest {
        val cancellation = CancellationException("Radio request cancelled")
        val provider = FakeRadioProvider(supportsSonicSimilarity = true, sonicFailure = cancellation)

        val thrown = assertFailsWith<CancellationException> {
            RadioService(provider).trackRadio(track("seed"), true)
        }
        assertEquals(cancellation.message, thrown.message)
        assertEquals(0, provider.trackRadioCalls)
    }

    @Test
    fun trackRadioDoesNotFallbackAfterCallerTimeout() = runTest {
        val provider = FakeRadioProvider(supportsSonicSimilarity = true, sonicDelayMillis = 60_000)

        assertFailsWith<CancellationException> {
            withTimeout(100) { RadioService(provider).trackRadio(track("seed"), true) }
        }
        assertEquals(0, provider.trackRadioCalls)
    }

    @Test fun seedOnlySonicDoesNotSubstitute() = runTest {
        val provider = FakeRadioProvider(supportsSonicSimilarity = true, sonicTracks = listOf(track("seed")))
        assertEquals(emptyList(), RadioService(provider).trackRadio(track("seed"), true))
        assertEquals(0, provider.trackRadioCalls)
    }

    @Test fun unadvertisedSonicReportsInstantMixAsTheActualSource() = runTest {
        val provider = FakeRadioProvider(radioTracks = listOf(track("regular")))
        var endpoint: SimilarityEndpoint? = null
        assertEquals(listOf(track("regular")), RadioService(provider,
            onSimilarityResult = { endpoint = it.source }).trackRadio(track("seed"), true))
        assertEquals(SimilarityEndpoint.Regular, endpoint)
        assertEquals(1, provider.trackRadioCalls)
        assertEquals(listOf(track("regular")), RadioService(provider).trackRadio(track("seed"), false))
        assertEquals(0, provider.sonicCalls)
    }

    @Test fun explicitInstantMixPropagatesItsFailureWithoutSonicCalls() = runTest {
        val failure = IllegalStateException("Regular unavailable")
        val provider = FakeRadioProvider(supportsSonicSimilarity = true, radioFailure = failure)
        assertSame(failure, assertFailsWith<IllegalStateException> { RadioService(provider).trackRadio(track("seed"), false) })
        assertEquals(0, provider.sonicCalls)
    }

    @Test
    fun similarityTestReportsActualResponsesWithoutCallingRadioFallback() = runTest {
        val provider = FakeRadioProvider(
            supportsSonicSimilarity = true,
            sonicTracks = listOf(track("seed"), track("match"), track("match")),
            radioTracks = emptyList(),
        )
        val report = testSimilarity(provider, track("seed"))
        assertEquals(SimilaritySupport.Advertised, report.support)
        assertEquals(SimilarityEndpointResult(SimilarityResultKind.Matches, 1,
            tracks = listOf(SimilarityTrackInfo(track("match").title, track("match").artistName))), report.sonic)
        assertEquals(SimilarityResultKind.Empty, report.regular.kind)
        assertEquals(0, provider.trackRadioCalls)
    }

    @Test
    fun similarityTestRetainsSafeCodesAndTestsRegularAfterSonicFailure() = runTest {
        val provider = FakeRadioProvider(
            supportsSonicSimilarity = true,
            sonicFailure = SimilarityRequestException(httpStatus = 503, serverCode = 0),
            radioTracks = listOf(track("match")),
        )
        val report = testSimilarity(provider, track("seed"))
        assertEquals(SimilarityEndpointResult(SimilarityResultKind.Failed, httpStatus = 503, serverCode = 0), report.sonic)
        assertEquals(SimilarityResultKind.Matches, report.regular.kind)
    }

    @Test
    fun similarityTestDistinguishesFailedCapabilityDiscoveryFromMissingSupport() = runTest {
        val failed = testSimilarity(FakeRadioProvider(supportFailure = IllegalStateException("private data")), track("seed"))
        assertEquals(null, failed.support)
        assertEquals(SimilarityResultKind.Failed, failed.supportFailure?.kind)
        val missing = testSimilarity(FakeRadioProvider(), track("seed"))
        assertEquals(SimilaritySupport.Missing, missing.support)
        assertEquals(null, missing.supportFailure)
    }

    @Test
    fun similarityTestHasIndependentEndpointTimeouts() = runTest {
        val report = testSimilarity(FakeRadioProvider(sonicDelayMillis = 60_000, radioTracks = listOf(track("match"))), track("seed"))
        assertEquals(SimilarityResultKind.TimedOut, report.sonic.kind)
        assertEquals(SimilarityResultKind.Matches, report.regular.kind)
    }

    @Test fun transportTimeoutRemainsVisibleWithoutSubstitution() = runTest {
        val provider = FakeRadioProvider(supportsSonicSimilarity = true, sonicFailure = SimilarityRequestException(timedOut = true))
        assertEquals(SimilarityResultKind.TimedOut, testSimilarity(provider, track("seed")).sonic.kind)
        assertTrue(assertFailsWith<SimilarityRequestException> { RadioService(provider).trackRadio(track("seed"), true) }.timedOut)
        assertEquals(0, provider.trackRadioCalls)
    }

    @Test
    fun adminFailuresAndPermissionsDoNotStopEitherSimilarityEndpoint() = runTest {
        val base = FakeRadioProvider(sonicTracks = listOf(track("sonic")), radioTracks = listOf(track("regular")))
        for (status in listOf(SimilarityAdminStatus.NotAdmin, SimilarityAdminStatus.NativeLoginRequired, SimilarityAdminStatus.Failed)) {
            val provider = object : MediaProvider by base {
                override suspend fun similarityAdminDiagnostics() = SimilarityAdminDiagnostics(status)
            }
            val report = testSimilarity(provider, track("seed"))
            assertEquals(status, report.admin.status)
            assertEquals(SimilarityResultKind.Matches, report.sonic.kind)
            assertEquals(SimilarityResultKind.Matches, report.regular.kind)
        }
        val provider = object : MediaProvider by base {
            override suspend fun similarityAdminDiagnostics(): SimilarityAdminDiagnostics = error("private admin error")
        }
        val report = testSimilarity(provider, track("seed"))
        assertEquals(SimilarityAdminStatus.Failed, report.admin.status)
        assertEquals(SimilarityResultKind.Matches, report.regular.kind)
        assertFalse(report.toString().contains("private admin error"))
    }

    @Test
    fun adminDeadlineAndCancellationAreIndependentOfEndpointFailures() = runTest {
        val base = FakeRadioProvider(radioTracks = listOf(track("match")))
        val slow = object : MediaProvider by base {
            override suspend fun similarityAdminDiagnostics(): SimilarityAdminDiagnostics {
                delay(60_000)
                return SimilarityAdminDiagnostics(SimilarityAdminStatus.Available)
            }
        }
        val report = testSimilarity(slow, track("seed"))
        assertEquals(SimilarityAdminStatus.TimedOut, report.admin.status)
        assertEquals(SimilarityResultKind.Matches, report.regular.kind)
        val cancelled = object : MediaProvider by base {
            override suspend fun similarityAdminDiagnostics(): SimilarityAdminDiagnostics = throw CancellationException()
        }
        assertFailsWith<CancellationException> { testSimilarity(cancelled, track("seed")) }
    }

    @Test
    fun similarityTestPreservesCancellation() = runTest {
        assertFailsWith<CancellationException> {
            testSimilarity(FakeRadioProvider(sonicFailure = CancellationException()), track("seed"))
        }
    }

    @Test
    fun libraryRadioRequestsAndReturnsTheMaximumRandomSongSet() = runTest {
        val randomTracks = (1..500).map { index -> track("random-$index") }
        val provider = FakeRadioProvider(randomTracks = randomTracks)
        val service = RadioService(provider)

        val tracks = service.libraryRadio()

        assertEquals(500, provider.lastRandomSongsLimit)
        assertEquals(500, tracks.size)
        assertEquals(randomTracks.map { it.id }, tracks.map { it.id })
    }

    @Test
    fun tunedRadioTracksCanPreferFavorites() {
        val tracks = listOf(
            track("plain", playCount = 20),
            track("favorite", favoritedAtIso8601 = "2026-06-16T12:00:00Z"),
            track("rated", userRating = 5),
        )

        val tuned = tunedRadioTracks(
            seedTrack = null,
            tracks = tracks,
            tuning = RadioTuningSettings(familiarity = RadioFamiliarity.Favorites),
        )

        assertEquals(listOf("favorite", "rated", "plain"), tuned.map { it.id.value })
    }

    @Test
    fun tunedRadioTracksCanPreferDeepCuts() {
        val tracks = listOf(
            track("favorite", favoritedAtIso8601 = "2026-06-16T12:00:00Z", playCount = 50),
            track("unplayed", playCount = 0),
            track("played", playCount = 12),
        )

        val tuned = tunedRadioTracks(
            seedTrack = null,
            tracks = tracks,
            tuning = RadioTuningSettings(familiarity = RadioFamiliarity.DeepCuts),
        )

        assertEquals(listOf("unplayed", "played", "favorite"), tuned.map { it.id.value })
    }

    @Test
    fun tunedRadioTracksCanStayInSeedDecadeWhenEnoughMetadataExists() {
        val seed = track("seed", albumReleaseYear = 1994)
        val tracks = listOf(
            track("new", albumReleaseYear = 2001),
            track("same-one", albumReleaseYear = 1990),
            track("same-two", albumReleaseYear = 1999),
        )

        val tuned = tunedRadioTracks(
            seedTrack = seed,
            tracks = tracks,
            tuning = RadioTuningSettings(sameDecadeOnly = true),
        )

        assertEquals(listOf("same-one", "same-two"), tuned.map { it.id.value })
    }

    @Test
    fun tunedRadioTracksUseOriginalReleaseYearInsteadOfReissueYear() {
        val seed = track("seed", albumReleaseYear = 2002, originalReleaseYear = 1979)
        val tracks = listOf(
            track("same-era-reissue", albumReleaseYear = 2015, originalReleaseYear = 1978),
            track("same-edition-year-wrong-era", albumReleaseYear = 2004, originalReleaseYear = 1965),
            track("same-era", albumReleaseYear = 1972),
        )

        val tuned = tunedRadioTracks(
            seedTrack = seed,
            tracks = tracks,
            tuning = RadioTuningSettings(sameDecadeOnly = true),
        )

        assertEquals(listOf("same-era-reissue", "same-era"), tuned.map { it.id.value })
    }

    @Test
    fun tunedRadioTracksUseEarlierYearWhenOriginalAndEditionAreReversed() {
        val seed = track("seed", albumReleaseYear = 1979, originalReleaseYear = 2002)
        val tracks = listOf(
            track("same-era", albumReleaseYear = 1978),
            track("later-era", albumReleaseYear = 2001),
        )

        val tuned = tunedRadioTracks(
            seedTrack = seed,
            tracks = tracks,
            tuning = RadioTuningSettings(sameDecadeOnly = true),
        )

        assertEquals(listOf("same-era"), tuned.map { it.id.value })
    }

    @Test
    fun tunedRadioTracksCanBroadenArtistSpread() {
        val tracks = listOf(
            track("artist-one-a", artistId = ArtistId("artist-one")),
            track("artist-one-b", artistId = ArtistId("artist-one")),
            track("artist-two-a", artistId = ArtistId("artist-two")),
            track("artist-two-b", artistId = ArtistId("artist-two")),
        )

        val tuned = tunedRadioTracks(
            seedTrack = null,
            tracks = tracks,
            tuning = RadioTuningSettings(artistSpread = RadioArtistSpread.Broad),
        )

        assertEquals(listOf("artist-one-a", "artist-two-a", "artist-one-b", "artist-two-b"), tuned.map { it.id.value })
    }

    @Test
    fun tunedRadioTracksCanStayWithSeedArtist() {
        val seed = track("seed", artistId = ArtistId("seed-artist"))
        val tracks = listOf(
            track("seed-artist-a", artistId = ArtistId("seed-artist")),
            track("other-artist", artistId = ArtistId("other-artist")),
            track("seed-artist-b", artistId = ArtistId("seed-artist")),
        )

        val tuned = tunedRadioTracks(
            seedTrack = seed,
            tracks = tracks,
            tuning = RadioTuningSettings(artistRunMode = RadioArtistRunMode.SingleArtist),
        )

        assertEquals(listOf("seed-artist-a", "seed-artist-b"), tuned.map { it.id.value })
    }

    @Test
    fun tunedRadioTracksCanUseArtistBlocks() {
        val seed = track("seed", artistId = ArtistId("seed-artist"))
        val tracks = listOf(
            track("seed-artist-a", artistId = ArtistId("seed-artist")),
            track("seed-artist-b", artistId = ArtistId("seed-artist")),
            track("seed-artist-c", artistId = ArtistId("seed-artist")),
            track("other-artist-a", artistId = ArtistId("other-artist-a")),
            track("other-artist-b", artistId = ArtistId("other-artist-b")),
            track("other-artist-c", artistId = ArtistId("other-artist-c")),
        )

        val tuned = tunedRadioTracks(
            seedTrack = seed,
            tracks = tracks,
            tuning = RadioTuningSettings(
                artistRunMode = RadioArtistRunMode.ArtistBlocks,
                sameArtistRunLength = 2,
                otherArtistRunLength = 1,
            ),
        )

        assertEquals(
            listOf(
                "seed-artist-a",
                "seed-artist-b",
                "other-artist-a",
                "seed-artist-c",
                "other-artist-b",
                "other-artist-c",
            ),
            tuned.map { it.id.value },
        )
    }

    @Test
    fun trackRadioSingleArtistBackfillsFromSeedArtistAlbums() = runTest {
        val seed = track("seed", artistId = ArtistId("seed-artist"))
        val provider = FakeRadioProvider(
            radioTracks = listOf(track("only-radio-match", artistId = ArtistId("seed-artist"))),
            artistAlbums = listOf(album("seed-album")),
            albumTracksById = mapOf(
                AlbumId("seed-album") to listOf(
                    seed,
                    track("seed-artist-a", artistId = ArtistId("seed-artist")),
                    track("seed-artist-b", artistId = ArtistId("seed-artist")),
                    track("other-artist", artistId = ArtistId("other-artist")),
                ),
            ),
        )
        val service = RadioService(
            provider = provider,
            count = 10,
            tuning = RadioTuningSettings(artistRunMode = RadioArtistRunMode.SingleArtist),
        )

        val tracks = service.trackRadio(seed, preferSonicSimilarity = false)

        assertEquals(
            listOf("seed-artist-a", "seed-artist-b", "only-radio-match"),
            tracks.map { it.id.value },
        )
    }

    @Test
    fun trackRadioArtistBlocksBackfillSameArtistRun() = runTest {
        val seed = track("seed", artistId = ArtistId("seed-artist"))
        val provider = FakeRadioProvider(
            radioTracks = listOf(
                track("other-a", artistId = ArtistId("other-a")),
                track("other-b", artistId = ArtistId("other-b")),
                track("other-c", artistId = ArtistId("other-c")),
            ),
            artistAlbums = listOf(album("seed-album")),
            albumTracksById = mapOf(
                AlbumId("seed-album") to listOf(
                    seed,
                    track("seed-artist-a", artistId = ArtistId("seed-artist")),
                    track("seed-artist-b", artistId = ArtistId("seed-artist")),
                ),
            ),
        )
        val service = RadioService(
            provider = provider,
            count = 5,
            tuning = RadioTuningSettings(
                artistRunMode = RadioArtistRunMode.ArtistBlocks,
                sameArtistRunLength = 2,
                otherArtistRunLength = 3,
            ),
        )

        val tracks = service.trackRadio(seed, preferSonicSimilarity = false)

        assertEquals(
            listOf("seed-artist-a", "seed-artist-b", "other-a", "other-b", "other-c"),
            tracks.map { it.id.value },
        )
    }

    private class RecordingProviderResponseCacheRepository : ProviderResponseCacheRepository {
        private val values = mutableMapOf<String, String>()
        val keys = mutableListOf<String>()

        override suspend fun <T> cachedProviderResponse(
            provider: MediaProvider,
            resourceType: String,
            resourceId: String,
            decode: (String) -> T,
            encode: (T) -> String,
            fetch: suspend () -> T,
            cacheable: (T) -> Boolean,
        ): T {
            val key = "${provider.cacheNamespace}:$resourceType:$resourceId"
            keys += key
            values[key]?.let { return decode(it) }
            val value = fetch()
            values[key] = encode(value)
            return value
        }

        override fun invalidateProviderResponses(
            provider: MediaProvider,
            resourceType: String,
        ) {
            values.keys
                .filter { it.startsWith("${provider.cacheNamespace}:$resourceType:") }
                .forEach(values::remove)
        }

        override fun invalidateProviderResponse(
            provider: MediaProvider,
            resourceType: String,
            resourceId: String,
        ) {
            values.remove("${provider.cacheNamespace}:$resourceType:$resourceId")
        }
    }

    @Test
    fun shortSonicRadioKeepsSeedSeparateWithoutTopUp() = runTest {
        for (size in listOf(10, 50, 100)) {
            val provider = FakeRadioProvider(supportsSonicSimilarity = true,
                sonicTracks = listOf(track("seed"), track("sonic"), track("sonic")),
                radioTracks = listOf(track("seed"), track("sonic")) + (1..120).map { track("regular-$it") })
            val service = RadioService(provider, count = size)
            val related = service.trackRadio(track("seed"), true)
            assertEquals(1, related.size)
            assertEquals("sonic", related.first().id.value)
            assertEquals(1, related.map { it.id }.distinct().size)
            val queue = service.queue(track("seed"), related)
            assertEquals(2, queue.size)
            assertEquals("seed", queue.first().id.value)
            assertEquals(0, provider.trackRadioCalls)
        }
    }

    @Test
    fun completeAndShortSonicRadioNeverRequestRegularTracks() = runTest {
        val complete = FakeRadioProvider(supportsSonicSimilarity = true,
            sonicTracks = (1..10).map { track("sonic-$it") })
        assertEquals(10, RadioService(complete, count = 10).trackRadio(track("seed"), true).size)
        assertEquals(0, complete.trackRadioCalls)
        val failed = FakeRadioProvider(supportsSonicSimilarity = true,
            sonicTracks = listOf(track("sonic")), radioFailure = IllegalStateException("regular unavailable"))
        assertEquals(listOf(track("sonic")), RadioService(failed, count = 10).trackRadio(track("seed"), true))
    }

    @Test fun selectedSonicAppliesToAlbumArtistAndTrackSeedsWithoutRegularRequests() = runTest {
        val base = FakeRadioProvider(supportsSonicSimilarity = true, sonicTracks = listOf(track("sonic")),
            albumTracksById = mapOf(AlbumId("album-one") to listOf(track("album-track", artistId = ArtistId("artist-one")))))
        val provider = object : MediaProvider by base {
            override suspend fun instantMixTracks(trackId: TrackId, count: Int): List<Track> = error("Must not call Instant Mix")
            override suspend fun albumRadio(albumId: AlbumId, count: Int): List<Track> = error("Must not call regular album Radio")
            override suspend fun artistRadio(artistId: ArtistId, count: Int): List<Track> = error("Must not call regular artist Radio")
        }
        val service = RadioService(provider, similarityMethod = RadioSimilarityMethod.SonicSimilarity)
        assertEquals(listOf(track("sonic")), service.albumRadio(AlbumId("album-one")))
        assertEquals(listOf(track("sonic")), service.artistRadio(ArtistId("artist-one")))
        assertEquals(listOf(track("sonic")), service.trackRadio(TrackId("seed")))
        assertEquals(3, base.sonicCalls)
        assertEquals(0, base.trackRadioCalls)
    }

    private class FakeRadioProvider(
        private val supportsSonicSimilarity: Boolean = false,
        private val sonicTracks: List<Track> = emptyList(),
        private val sonicFailure: Exception? = null,
        private val sonicDelayMillis: Long = 0,
        private val radioFailure: Exception? = null,
        private val supportFailure: Exception? = null,
        private val radioTracks: List<Track> = emptyList(),
        private val randomTracks: List<Track> = emptyList(),
        private val artistAlbums: List<Album> = listOf(album("album-one")),
        private val albumTracksById: Map<AlbumId, List<Track>> = mapOf(
            AlbumId("album-one") to listOf(track("album-track")),
        ),
    ) : MediaProvider {
        override val id: ProviderId = ProviderId("provider-one")
        override val displayName: String = "Provider One"
        override val capabilities: ProviderCapabilities = ProviderCapabilities(
            supportsStreamingTranscode = true,
            supportsDownloadTranscode = true,
            supportsArtistRadio = true,
            supportsAlbumRadio = true,
            supportsTrackRadio = true,
            supportsSonicSimilarity = supportsSonicSimilarity,
        )
        var albumCalls: Int = 0
        var artistCalls: Int = 0
        var lastRandomSongsLimit: Int? = null
        var trackRadioCalls: Int = 0
        var sonicCalls: Int = 0

        override suspend fun validateConnection(): ConnectionValidation =
            error("unused")
        override suspend fun similaritySupport(): SimilaritySupport {
            supportFailure?.let { throw it }
            return if (supportsSonicSimilarity) SimilaritySupport.Advertised else SimilaritySupport.Missing
        }
        override suspend fun similarityEndpointTracks(trackId: TrackId, endpoint: SimilarityEndpoint, count: Int): List<Track> =
            when (endpoint) {
                SimilarityEndpoint.Sonic -> sonicSimilarTracks(trackId, count)
                SimilarityEndpoint.Regular -> {
                    radioFailure?.let { throw it }
                    radioTracks
                }
            }

        override suspend fun recentlyAddedAlbums(limit: Int): List<Album> =
            error("unused")

        override suspend fun album(albumId: AlbumId): AlbumDetails {
            albumCalls += 1
            return AlbumDetails(album(albumId.value), albumTracksById[albumId].orEmpty())
        }

        override suspend fun artist(artistId: ArtistId): ArtistDetails {
            artistCalls += 1
            return ArtistDetails(artist(artistId.value), artistAlbums)
        }

        override suspend fun artists(limit: Int): List<Artist> =
            error("unused")

        override suspend fun tracks(limit: Int): List<Track> =
            error("unused")

        override suspend fun trackRadio(trackId: TrackId, count: Int): List<Track> {
            trackRadioCalls += 1
            radioFailure?.let { throw it }
            return radioTracks
        }

        override suspend fun albumRadio(albumId: AlbumId, count: Int): List<Track> =
            radioTracks

        override suspend fun sonicSimilarTracks(trackId: TrackId, count: Int): List<Track> {
            sonicCalls += 1
            delay(sonicDelayMillis)
            sonicFailure?.let { throw it }
            return sonicTracks
        }

        override suspend fun randomSongs(
            limit: Int,
            genre: String?,
            fromYear: Int?,
            toYear: Int?,
        ): List<Track> {
            lastRandomSongsLimit = limit
            return randomTracks
        }

        override suspend fun search(query: String, limit: Int): MediaSearchResults =
            error("unused")

        override suspend fun streamUrl(request: StreamRequest): String =
            error("unused")

        override fun coverArtUrl(coverArtId: String): String =
            error("unused")
    }
}

private fun album(id: String): Album =
    Album(
        id = AlbumId(id),
        title = id,
        artistName = "Artist",
        coverArtId = null,
        recentlyAddedAtIso8601 = null,
    )

private fun artist(id: String): Artist =
    Artist(
        id = ArtistId(id),
        name = "Artist",
    )

private fun track(
    id: String,
    artistId: ArtistId? = ArtistId("artist-one"),
    albumReleaseYear: Int? = null,
    originalReleaseYear: Int? = null,
    favoritedAtIso8601: String? = null,
    userRating: Int? = null,
    playCount: Int? = null,
): Track =
    Track(
        id = TrackId(id),
        title = id,
        artistId = artistId,
        artistName = "Artist",
        albumTitle = "Album",
        albumReleaseYear = albumReleaseYear,
        originalReleaseYear = originalReleaseYear,
        durationSeconds = 180,
        coverArtId = null,
        audioInfo = null,
        replayGain = null,
        favoritedAtIso8601 = favoritedAtIso8601,
        userRating = userRating,
        playCount = playCount,
    )
