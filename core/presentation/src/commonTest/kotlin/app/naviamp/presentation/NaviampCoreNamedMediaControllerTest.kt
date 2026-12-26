package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Genre
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Playlist
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.connect.NaviampConnectQueuePlacement
import app.naviamp.domain.media.ArtistDiscography
import app.naviamp.domain.playback.NamedMediaHints
import app.naviamp.domain.playback.NamedMediaKind
import app.naviamp.domain.playback.NamedMediaRequest
import app.naviamp.domain.playback.VoicePlayOptions
import app.naviamp.domain.playback.VoicePlayRequest
import app.naviamp.domain.playback.VoiceQueuePlacement
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.ui.NaviampMediaItemCommand
import app.naviamp.ui.NaviampVoiceFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampCoreNamedMediaControllerTest {
    private class Harness(
        var provider: MediaProvider?,
        start: NaviampNamedMediaStart = NaviampNamedMediaStart.Started,
        resumes: Boolean = true,
    ) {
        val played = mutableListOf<NaviampNamedMediaSelection>()
        val failures = mutableListOf<NaviampVoiceFailure>()
        var resumed = 0
        var current = true
        /** A source the listener has since left; anything found in it is no longer current. */
        var replaced: MediaProvider? = null
        var awaitSource: CompletableDeferred<MediaProvider?>? = null
        var playGate: CompletableDeferred<Unit>? = null
        val wanted = mutableListOf<() -> Boolean>()
        /** Bumped by any playback selection, including one made by hand in the app. */
        var selection = 0L
        val playedOptions = mutableListOf<VoicePlayOptions>()
        var queueLoaded = false
        val resumedShuffled = mutableListOf<Boolean>()
        val controller = NaviampCoreNamedMediaController(
            awaitProvider = { provider ?: awaitSource?.await() },
            isCurrent = { current && it !== replaced },
            playback = NaviampNamedMediaPlayback { selection, options, stillWanted ->
                played += selection
                playedOptions += options
                wanted += stillWanted
                playGate?.await()
                start
            },
            resume = { shuffle -> resumed++; resumedShuffled += shuffle; resumes },
            publishFailure = { failures += it },
            selectionGeneration = { selection },
            hasQueue = { queueLoaded },
        )

        suspend fun say(query: String) = controller.play(VoicePlayRequest(query))
    }

    @Test fun playbackLearnsWhenANewerRequestOvertakesIt() = runTest {
        val harness = Harness(VoiceCatalog(supportsArtistRadio = true))
        val firstGate = CompletableDeferred<Unit>()
        harness.playGate = firstGate
        val first = async { harness.say("play CamelPhat radio") }
        runCurrent()
        // Starting radio looks up its seed: the request must still be the newest when it plays.
        assertTrue(harness.wanted.single()())
        harness.playGate = null
        assertEquals(NaviampNamedMediaStatus.Started, harness.say("play the song Cola").status)
        assertFalse(harness.wanted.first()())
        assertTrue(harness.wanted.last()())
        harness.current = false
        assertFalse(harness.wanted.last()(), "A source change also ends the request")
        harness.current = true
        firstGate.complete(Unit)
        assertEquals(NaviampNamedMediaStatus.Superseded, first.await().status)
    }

    @Test fun aSpokenSongTypeStillHonoursTheAssistantsArtist() = runTest {
        val harness = Harness(VoiceCatalog())
        fun song(artist: String) = VoicePlayRequest("song Home", NamedMediaHints(NamedMediaKind.Track, title = "Home", artist = artist))
        assertEquals(NaviampNamedMediaStatus.Started, harness.controller.play(song("Justice")).status)
        assertEquals(TrackId("home-justice"), (harness.played.single() as NaviampNamedMediaSelection.SingleTrack).track.id)
        // Only other artists have a song called Home: nothing plays.
        assertEquals(NaviampNamedMediaStatus.NoMatch, harness.controller.play(song("Queens of the Stone Age")).status)
        assertEquals(1, harness.played.size)
    }

    @Test fun aRequestForSomethingOtherThanMusicChangesNothingAndSaysSo() = runTest {
        val harness = Harness(VoiceCatalog())
        val result = harness.controller.play(VoicePlayRequest("Home", NamedMediaHints(title = "Home"), notMusic = true))
        assertEquals(NaviampNamedMediaStatus.NotMusic, result.status)
        assertEquals(NaviampVoiceFailure.NotMusic, result.status.voiceFailure())
        assertTrue(harness.played.isEmpty())
        assertEquals(0, harness.resumed)
    }

    @Test fun aSongByAnArtistWithNoTitleNeverResumesUnrelatedMusic() = runTest {
        val harness = Harness(VoiceCatalog())
        val justice = harness.controller.play(VoicePlayRequest("", NamedMediaHints(NamedMediaKind.Track, artist = "Justice")))
        assertEquals(NaviampNamedMediaStatus.Started, justice.status)
        assertIs<NaviampNamedMediaSelection.ArtistCatalog>(harness.played.single())
        val unknown = harness.controller.play(VoicePlayRequest("", NamedMediaHints(NamedMediaKind.Track, artist = "Nobody Here")))
        assertEquals(NaviampNamedMediaStatus.NoMatch, unknown.status)
        assertEquals(1, harness.played.size)
        assertEquals(0, harness.resumed)
    }

    @Test fun everyNamedKindStartsItsOwnSharedAction() = runTest {
        val harness = Harness(VoiceCatalog(supportsArtistRadio = true))
        val expectations = listOf(
            "play the station KEXP" to NaviampNamedMediaSelection.Station::class,
            "play CamelPhat radio" to NaviampNamedMediaSelection.ArtistRadio::class,
            "play the artist CamelPhat" to NaviampNamedMediaSelection.ArtistCatalog::class,
            "play the album Dark Matter" to NaviampNamedMediaSelection.AlbumCatalog::class,
            "start the playlist Road Trip" to NaviampNamedMediaSelection.PlaylistCatalog::class,
            "play the playlist Recently Rated" to NaviampNamedMediaSelection.PlaylistCatalog::class,
            "play the song Cola" to NaviampNamedMediaSelection.SingleTrack::class,
            "play genre House" to NaviampNamedMediaSelection.GenreRadio::class,
            "play Road Trip" to NaviampNamedMediaSelection.PlaylistCatalog::class,
        )
        for ((query, kind) in expectations) {
            assertEquals(NaviampNamedMediaStatus.Started, harness.say(query).status, query)
            assertTrue(kind.isInstance(harness.played.last()), "$query played ${harness.played.last()}")
        }
        assertEquals("CamelPhat", (harness.played[1] as NaviampNamedMediaSelection.ArtistRadio).artist.name)
        assertEquals(3, (harness.played[2] as NaviampNamedMediaSelection.ArtistCatalog).tracks.size)
        assertTrue(harness.failures.isEmpty())
    }

    @Test fun artistPlaybackAndArtistRadioRemainDistinct() = runTest {
        val harness = Harness(VoiceCatalog(supportsArtistRadio = true))
        harness.controller.play(VoicePlayRequest("CamelPhat", structuredKind = NamedMediaKind.Artist))
        harness.controller.play(VoicePlayRequest("CamelPhat", structuredKind = NamedMediaKind.ArtistRadio))
        assertIs<NaviampNamedMediaSelection.ArtistCatalog>(harness.played[0])
        assertIs<NaviampNamedMediaSelection.ArtistRadio>(harness.played[1])
    }

    @Test fun unqualifiedRequestsFollowTheDocumentedPriority() = runTest {
        val harness = Harness(VoiceCatalog())
        // "Cola" is both an exact album and an exact track by the same artist: albums outrank tracks.
        harness.say("play Cola")
        assertIs<NaviampNamedMediaSelection.AlbumCatalog>(harness.played.last())
        // An exact artist outranks everything else of equal quality.
        harness.say("play CamelPhat")
        assertIs<NaviampNamedMediaSelection.ArtistCatalog>(harness.played.last())
        // An exact album beats an artist whose name merely starts with the request.
        harness.say("play Dark Matter")
        assertIs<NaviampNamedMediaSelection.AlbumCatalog>(harness.played.last())
        // Genres and stations are claimed only by their whole name.
        harness.say("play house")
        assertIs<NaviampNamedMediaSelection.GenreRadio>(harness.played.last())
        assertEquals(NaviampNamedMediaStatus.NoMatch, harness.say("play hous").status)
        harness.say("play KEXP")
        assertIs<NaviampNamedMediaSelection.Station>(harness.played.last())
        assertEquals(listOf(NamedMediaKind.Artist, NamedMediaKind.Album, NamedMediaKind.Track, NamedMediaKind.Playlist,
            NamedMediaKind.Station, NamedMediaKind.Genre), NaviampCoreNamedMediaController.UnqualifiedPriority)
    }

    @Test fun radioRequestsFallBackToGenresAndSavedStations() = runTest {
        val harness = Harness(VoiceCatalog(supportsArtistRadio = true))
        harness.say("play house radio")
        assertIs<NaviampNamedMediaSelection.GenreRadio>(harness.played.last())
        harness.say("play KEXP radio")
        assertEquals("KEXP", (harness.played.last() as NaviampNamedMediaSelection.Station).station.name)
        harness.say("play Jazz Radio")
        assertEquals("Jazz Radio Paris", (harness.played.last() as NaviampNamedMediaSelection.Station).station.name)
    }

    @Test fun typeWordsInsideNamesStillFindTheNamedItem() = runTest {
        val harness = Harness(VoiceCatalog())
        harness.say("play The Album Leaf")
        assertEquals("The Album Leaf", (harness.played.last() as NaviampNamedMediaSelection.ArtistCatalog).artist.name)
    }

    @Test fun titleAndArtistNarrowSongsAndAlbums() = runTest {
        val harness = Harness(VoiceCatalog())
        // Two different songs called "Home" by different artists are ambiguous until the artist is named.
        assertEquals(NaviampNamedMediaStatus.Ambiguous, harness.say("play the song Home").status)
        harness.say("play the song Home by Justice")
        assertEquals("Justice", (harness.played.last() as NaviampNamedMediaSelection.SingleTrack).track.artistName)
        assertEquals(listOf(NaviampVoiceFailure.Ambiguous), harness.failures)
    }

    @Test fun differentTitlesByOneArtistStayAmbiguous() = runTest {
        val harness = Harness(VoiceCatalog())
        // "Blue Sky" and "Blue Moon" match "Blue" equally well; sharing an artist does not make them one song.
        assertEquals(NaviampNamedMediaStatus.Ambiguous, harness.say("play the song Blue").status)
        assertEquals(NaviampNamedMediaStatus.Ambiguous, harness.say("play the album Era").status)
        assertTrue(harness.played.isEmpty())
        harness.say("play the song Blue Moon")
        assertEquals("Blue Moon", (harness.played.last() as NaviampNamedMediaSelection.SingleTrack).track.title)
    }

    @Test fun anArtistQualifierRulesOutSimilarlyNamedArtists() = runTest {
        val harness = Harness(VoiceCatalog())
        // The only "Halo" is by Queens of the Stone Age, which is not Queen.
        assertEquals(NaviampNamedMediaStatus.NoMatch, harness.say("play the song Halo by Queen").status)
        assertTrue(harness.played.isEmpty())
        harness.say("play the song Halo by Queens of the Stone Age")
        assertEquals("Halo", (harness.played.last() as NaviampNamedMediaSelection.SingleTrack).track.title)
    }

    @Test fun anArtistWhoOnlyAppearsOnOtherReleasesPlaysTheSongsTheyAreCreditedOn() = runTest {
        val harness = Harness(VoiceCatalog())
        assertEquals(NaviampNamedMediaStatus.Started, harness.say("play Michael Buffer").status)
        val played = assertIs<NaviampNamedMediaSelection.ArtistCatalog>(harness.played.single())
        assertEquals(listOf(TrackId("rumble")), played.tracks.map { it.id })
        assertTrue(harness.failures.isEmpty())
    }

    @Test fun unresolvedRequestsReportWithoutStartingAnything() = runTest {
        val harness = Harness(VoiceCatalog(supportsArtistRadio = false))
        assertEquals(NaviampNamedMediaStatus.NoMatch, harness.say("play the album Nothing Like This").status)
        assertEquals(NaviampNamedMediaStatus.NoMatch, harness.say("play Zzzzz").status)
        assertEquals(NaviampNamedMediaStatus.Unsupported, harness.say("play CamelPhat radio").status)
        assertEquals(NaviampNamedMediaStatus.Empty, harness.say("play the album Silence").status)
        assertEquals(NaviampNamedMediaStatus.NoMatch,
            harness.controller.play(VoicePlayRequest("", structuredKind = NamedMediaKind.Playlist)).status)
        assertTrue(harness.played.isEmpty())
        assertEquals(
            listOf(NaviampVoiceFailure.NoMatch, NaviampVoiceFailure.NoMatch, NaviampVoiceFailure.Unsupported,
                NaviampVoiceFailure.Empty, NaviampVoiceFailure.NoMatch),
            harness.failures,
        )
    }

    @Test fun missingSourceOfflineCatalogAndSourceChangesFailSafely() = runTest {
        val signedOut = Harness(provider = null)
        assertEquals(NaviampNamedMediaStatus.NoSource, signedOut.say("play CamelPhat").status)
        val offline = Harness(VoiceCatalog(failing = true))
        assertEquals(NaviampNamedMediaStatus.CatalogUnavailable, offline.say("play the album Dark Matter").status)
        assertEquals(listOf(NaviampVoiceFailure.CatalogUnavailable), offline.failures)
        val changed = Harness(VoiceCatalog()).apply { current = false }
        assertEquals(NaviampNamedMediaStatus.SourceChanged, changed.say("play the album Dark Matter").status)
        assertTrue(signedOut.played.isEmpty() && offline.played.isEmpty() && changed.played.isEmpty())
    }

    @Test fun coldStartWaitsForTheSavedSourceBeforeResolving() = runTest {
        val harness = Harness(provider = null)
        val source = CompletableDeferred<MediaProvider?>()
        harness.awaitSource = source
        val result = async { harness.say("play the album Dark Matter") }
        runCurrent()
        assertTrue(harness.played.isEmpty())
        source.complete(VoiceCatalog())
        assertEquals(NaviampNamedMediaStatus.Started, result.await().status)
        assertIs<NaviampNamedMediaSelection.AlbumCatalog>(harness.played.single())
    }

    @Test fun playbackOutcomesAreReportedTruthfully() = runTest {
        for ((start, status) in listOf(
            NaviampNamedMediaStart.Failed to NaviampNamedMediaStatus.Failed,
            NaviampNamedMediaStart.RemoteUnavailable to NaviampNamedMediaStatus.RemoteUnavailable,
            NaviampNamedMediaStart.Superseded to NaviampNamedMediaStatus.Superseded,
        )) {
            val harness = Harness(VoiceCatalog(), start = start)
            assertEquals(status, harness.say("play the album Dark Matter").status)
            assertEquals(listOfNotNull(status.voiceFailure()), harness.failures)
        }
        val throwing = NaviampCoreNamedMediaController(
            awaitProvider = { VoiceCatalog() },
            isCurrent = { true },
            playback = NaviampNamedMediaPlayback { _, _, _ -> error("engine") },
        )
        assertEquals(NaviampNamedMediaStatus.Failed,
            throwing.play(NamedMediaRequest(NamedMediaKind.Album, "Dark Matter")).status)
    }

    @Test fun unnamedRequestsResumeTheCurrentQueue() = runTest {
        val harness = Harness(VoiceCatalog())
        assertEquals(NaviampNamedMediaStatus.Resumed, harness.say("play music on Naviamp").status)
        assertEquals(NaviampNamedMediaStatus.Resumed, harness.say("").status)
        assertEquals(2, harness.resumed)
        val nothingToResume = Harness(VoiceCatalog(), resumes = false)
        assertEquals(NaviampNamedMediaStatus.NoMatch, nothingToResume.say("play").status)
        assertTrue(harness.played.isEmpty())
    }

    @Test fun aLaunchPlayResumesTheRestoredSessionNotTheEmptyOne() = runTest {
        val harness = Harness(provider = null)
        val source = CompletableDeferred<MediaProvider?>()
        harness.awaitSource = source
        val result = async { harness.say("play music on Naviamp") }
        runCurrent()
        // The saved source and its session are still coming back: resuming now would find nothing.
        assertEquals(0, harness.resumed)
        source.complete(VoiceCatalog())
        assertEquals(NaviampNamedMediaStatus.Resumed, result.await().status)
        assertEquals(1, harness.resumed)
    }

    @Test fun aTitleThatIsAlsoAGenericWordResumesWhenNothingHasThatName() = runTest {
        val harness = Harness(VoiceCatalog())
        for (query in listOf("Something", "Listen to the Music")) {
            assertEquals(NaviampNamedMediaStatus.Resumed, harness.say(query).status, query)
        }
        assertEquals(2, harness.resumed)
        assertTrue(harness.played.isEmpty())
        assertTrue(harness.failures.isEmpty())
    }

    @Test fun aSelectionMadeByHandOvertakesASlowVoiceRequest() = runTest {
        val gate = CompletableDeferred<Unit>()
        val harness = Harness(VoiceCatalog(searchGate = gate))
        val request = async { harness.say("play the album Dark Matter") }
        runCurrent()
        // The listener taps an album while the catalog is still answering.
        harness.selection++
        gate.complete(Unit)
        assertEquals(NaviampNamedMediaStatus.Superseded, request.await().status)
        assertTrue(harness.played.isEmpty())
        assertTrue(harness.failures.isEmpty())

        // A transaction that is still looking up its seed learns of the tap through stillWanted.
        val radio = Harness(VoiceCatalog())
        radio.playGate = CompletableDeferred()
        val started = async { radio.say("play Dark Matter") }
        runCurrent()
        assertTrue(radio.wanted.single()())
        radio.selection++
        assertFalse(radio.wanted.single()())
        radio.playGate?.complete(Unit)
        started.await()
    }

    @Test fun anOvertakenRequestNeitherPlaysNorSpeaks() = runTest {
        val gate = CompletableDeferred<Unit>()
        val catalog = VoiceCatalog(searchGate = gate)
        val harness = Harness(catalog)
        val first = async { harness.say("play the album Dark Matter") }
        runCurrent()
        catalog.searchGate = null
        assertEquals(NaviampNamedMediaStatus.Started, harness.say("play the playlist Road Trip").status)
        gate.complete(Unit)
        assertEquals(NaviampNamedMediaStatus.Superseded, first.await().status)
        assertIs<NaviampNamedMediaSelection.PlaylistCatalog>(harness.played.single())
        assertTrue(harness.failures.isEmpty())
    }

    @Test fun startIsConfirmedOnlyByTheEngine() = runTest {
        val state = MutableStateFlow(NaviampCoreState(playbackSelectionGeneration = 4L))
        // The transaction accepted the request without a new engine selection.
        assertEquals(NaviampNamedMediaStart.Started, state.awaitNamedMediaStart(before = 4L))
        state.value = NaviampCoreState(playbackSelectionGeneration = 5L)
        val ready = async { state.awaitNamedMediaStart(before = 4L) }
        runCurrent()
        state.value = state.value.copy(readyPlaybackSelectionGeneration = 5L)
        assertEquals(NaviampNamedMediaStart.Started, ready.await())

        state.value = NaviampCoreState(playbackSelectionGeneration = 6L)
        val failed = async { state.awaitNamedMediaStart(before = 5L) }
        runCurrent()
        state.value = state.value.copy(failedPlaybackSelectionGeneration = 6L)
        assertEquals(NaviampNamedMediaStart.Failed, failed.await())

        state.value = NaviampCoreState(playbackSelectionGeneration = 7L)
        val replaced = async { state.awaitNamedMediaStart(before = 6L) }
        runCurrent()
        state.value = NaviampCoreState(playbackSelectionGeneration = 8L)
        assertEquals(NaviampNamedMediaStart.Superseded, replaced.await())

        val silent = async { state.awaitNamedMediaStart(before = 7L, timeoutMillis = 1_000L) }
        assertEquals(NaviampNamedMediaStart.Failed, silent.await())
    }

    @Test fun aLaunchRequestWaitsForTheSavedSourceAndItsRestoredSession() = runTest {
        fun state(sourceId: String?, restoring: Boolean = false, connecting: Boolean = restoring) = NaviampCoreState(
            shell = app.naviamp.ui.NaviampAppShellUiState(
                connectionSettings = app.naviamp.ui.NaviampConnectionSettingsUi(
                    connection = app.naviamp.ui.NaviampShellConnectionUi(
                        restoringConnection = restoring,
                        isConnecting = connecting,
                    ),
                    currentSourceId = sourceId,
                ),
            ),
        )
        val catalog = VoiceCatalog()
        var provider: MediaProvider? = null
        var restore: kotlinx.coroutines.Job? = null

        // No source is selected: report at once instead of waiting.
        val none = MutableStateFlow(state(sourceId = null))
        assertNull(awaitNamedMediaSource(none, { provider }, { restore }))

        // The saved source is reconnecting with the process; the saved session restores as it connects.
        val startup = MutableStateFlow(state(sourceId = "saved", restoring = true))
        val waiting = async { awaitNamedMediaSource(startup, { provider }, { restore }) }
        runCurrent()
        assertFalse(waiting.isCompleted)
        // The provider can exist before the restoring connection has finished.
        provider = catalog
        runCurrent()
        assertFalse(waiting.isCompleted)
        val restoring = CompletableDeferred<Unit>()
        restore = launch { restoring.await() }
        startup.value = state(sourceId = "saved")
        runCurrent()
        // Connected, but the restored session has not landed: it would replace the requested media.
        assertFalse(waiting.isCompleted)
        restoring.complete(Unit)
        assertEquals(catalog, waiting.await())

        // Already connected with nothing restoring: no wait.
        assertEquals(catalog, awaitNamedMediaSource(MutableStateFlow(state(sourceId = "saved")), { provider }, { restore }))

        // A saved source that never comes back ends as no source instead of waiting forever.
        provider = null
        val offline = MutableStateFlow(state(sourceId = "saved"))
        assertNull(awaitNamedMediaSource(offline, { provider }, { null }, timeoutMillis = 1_000L))
    }

    /**
     * Like the main dispatcher Core runs on: a wait resumed from the main thread runs at once, inside
     * the step that changed the state, while a yield waits for the next turn.
     */
    private class ImmediateDispatcher(scheduler: kotlinx.coroutines.test.TestCoroutineScheduler) :
        kotlinx.coroutines.CoroutineDispatcher() {
        private val next = kotlinx.coroutines.test.StandardTestDispatcher(scheduler)
        override fun isDispatchNeeded(context: kotlin.coroutines.CoroutineContext) = false
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: kotlinx.coroutines.Runnable) = next.dispatch(context, block)
    }

    @Test fun theRestoreStartedJustAfterTheConnectionSettlesIsStillAwaited() = runTest {
        fun state(restoring: Boolean) = NaviampCoreState(
            shell = app.naviamp.ui.NaviampAppShellUiState(
                connectionSettings = app.naviamp.ui.NaviampConnectionSettingsUi(
                    connection = app.naviamp.ui.NaviampShellConnectionUi(restoringConnection = restoring, isConnecting = restoring),
                    currentSourceId = "saved",
                ),
            ),
        )
        val catalog = VoiceCatalog()
        var restore: kotlinx.coroutines.Job? = null
        val startup = MutableStateFlow(state(restoring = true))
        val waiting = async(ImmediateDispatcher(testScheduler)) { awaitNamedMediaSource(startup, { catalog }, { restore }) }
        // The connection publishes that it has settled, then starts the restore in the same step.
        val restoring = CompletableDeferred<Unit>()
        startup.value = state(restoring = false)
        restore = launch { restoring.await() }
        runCurrent()
        assertFalse(waiting.isCompleted)
        restoring.complete(Unit)
        assertEquals(catalog, waiting.await())
    }

    @Test fun aSpokenShuffleShufflesWhatItNames() = runTest {
        val harness = Harness(VoiceCatalog())
        assertEquals(NaviampNamedMediaStatus.Started, harness.say("shuffle the album Dark Matter").status)
        assertEquals("Dark Matter", assertIs<NaviampNamedMediaSelection.AlbumCatalog>(harness.played.single()).album.title)
        assertEquals(VoicePlayOptions(shuffle = true), harness.playedOptions.single())
    }

    @Test fun shuffleMyMusicResumesWithShuffleOn() = runTest {
        val harness = Harness(VoiceCatalog())
        assertEquals(NaviampNamedMediaStatus.Resumed, harness.say("shuffle my music").status)
        assertEquals(listOf(true), harness.resumedShuffled)
        assertEquals(NaviampNamedMediaStatus.Resumed, harness.say("play").status)
        assertEquals(listOf(true, false), harness.resumedShuffled)
    }

    @Test fun aSongCalledShufflePlaysInsteadOfResuming() = runTest {
        val harness = Harness(VoiceCatalog())
        assertEquals(NaviampNamedMediaStatus.Started, harness.say("play Shuffle").status)
        assertEquals("Shuffle", (harness.played.single() as NaviampNamedMediaSelection.SingleTrack).track.title)
        assertEquals(emptyList(), harness.resumedShuffled)
    }

    @Test fun playNextJoinsALoadedQueueAndReportsQueued() = runTest {
        val harness = Harness(VoiceCatalog(), start = NaviampNamedMediaStart.Queued)
        harness.queueLoaded = true
        val result = harness.controller.play(VoicePlayRequest("Dark Matter", placement = VoiceQueuePlacement.Next, shuffle = true))
        assertEquals(NaviampNamedMediaStatus.Queued, result.status)
        assertEquals(null, result.status.voiceFailure())
        assertEquals(VoicePlayOptions(shuffle = true, placement = VoiceQueuePlacement.Next), harness.playedOptions.single())
    }

    @Test fun playNextWithNothingLoadedPlaysNow() = runTest {
        val harness = Harness(VoiceCatalog())
        harness.controller.play(VoicePlayRequest("Dark Matter", placement = VoiceQueuePlacement.Later))
        assertEquals(VoiceQueuePlacement.Now, harness.playedOptions.single().placement)
    }

    @Test fun radioAndStationsAlwaysStartNowAndUnshuffled() = runTest {
        val harness = Harness(VoiceCatalog(supportsArtistRadio = true))
        harness.queueLoaded = true
        harness.controller.play(VoicePlayRequest("play CamelPhat radio", placement = VoiceQueuePlacement.Next, shuffle = true))
        harness.controller.play(VoicePlayRequest("KEXP station", placement = VoiceQueuePlacement.Later))
        assertEquals(listOf(VoicePlayOptions(), VoicePlayOptions()), harness.playedOptions)
        // A single song can be queued but not shuffled.
        harness.controller.play(VoicePlayRequest("the song Cola", placement = VoiceQueuePlacement.Next, shuffle = true))
        assertEquals(VoicePlayOptions(placement = VoiceQueuePlacement.Next), harness.playedOptions.last())
    }

    @Test fun resolvingFindsWithoutPlayingAndPlaysWhatItFound() = runTest {
        val harness = Harness(VoiceCatalog())
        val found = assertIs<NaviampVoiceResolution.Found>(harness.controller.resolve(VoicePlayRequest("Dark Matter")))
        assertEquals(NamedMediaKind.Album, found.item.kind)
        assertEquals("Dark Matter", found.item.title)
        assertEquals("CamelPhat", found.item.artist)
        assertTrue(harness.played.isEmpty())
        val played = harness.controller.playResolved(NaviampVoiceItemReference(found.item.id, "Dark Matter"), VoicePlayOptions(shuffle = true))
        assertEquals(NaviampNamedMediaStatus.Started, played?.status)
        val album = assertIs<NaviampNamedMediaSelection.AlbumCatalog>(harness.played.single())
        assertEquals(2, album.tracks.size)
        assertEquals(VoicePlayOptions(shuffle = true), harness.playedOptions.single())
        assertNull(harness.controller.playResolved(NaviampVoiceItemReference("naviamp-voice:999")))
    }

    @Test fun aKeptItemIsTrustedOnlyByThisLaunchAndUnderItsOwnTitle() = runTest {
        val first = Harness(VoiceCatalog())
        val second = Harness(VoiceCatalog())
        val old = assertIs<NaviampVoiceResolution.Found>(first.controller.resolve(VoicePlayRequest("Dark Matter"))).item
        val fresh = assertIs<NaviampVoiceResolution.Found>(second.controller.resolve(VoicePlayRequest("Cola"))).item
        // A relaunch numbers its items afresh; an item kept from before never answers to a new one.
        assertTrue(old.id != fresh.id)
        assertNull(second.controller.playResolved(NaviampVoiceItemReference(old.id, old.title)))
        // The same id under another title is not the item it was offered as.
        assertNull(second.controller.playResolved(NaviampVoiceItemReference(fresh.id, "Dark Matter")))
        // A choice the listener made is confirmed without searching again.
        assertEquals(NaviampVoiceResolution.Found(fresh),
            second.controller.resolve(VoicePlayRequest("something else"), NaviampVoiceItemReference(fresh.id, "cola")))
        // An unknown kept item is searched for by what the request says.
        val searched = second.controller.resolve(VoicePlayRequest("Dark Matter"), NaviampVoiceItemReference(old.id, old.title))
        assertEquals("Dark Matter", assertIs<NaviampVoiceResolution.Found>(searched).item.title)
    }

    @Test fun aConfirmedItemPlaysWithTheOptionsItsRequestGivesIt() = runTest {
        val harness = Harness(VoiceCatalog())
        val request = VoicePlayRequest("shuffle Dark Matter")
        val found = assertIs<NaviampVoiceResolution.Found>(harness.controller.resolve(request)).item
        harness.controller.playResolved(NaviampVoiceItemReference(found.id, found.title), request)
        assertEquals(VoicePlayOptions(shuffle = true), harness.playedOptions.single())
    }

    @Test fun aConfirmedItemFromASourceSinceReplacedIsSearchedAgain() = runTest {
        val harness = Harness(VoiceCatalog())
        val found = assertIs<NaviampVoiceResolution.Found>(harness.controller.resolve(VoicePlayRequest("Dark Matter"))).item
        harness.current = false
        assertNull(harness.controller.playResolved(NaviampVoiceItemReference(found.id, found.title)))
        assertTrue(harness.played.isEmpty())
    }

    @Test fun shuffleIsTurnedOnOnceResumedMusicHasLoaded() = runTest {
        val loaded = MutableStateFlow(false)
        var shuffled = 0
        shuffleOnceLoaded(loaded, { loaded.value }) { shuffled++ }
        runCurrent()
        assertEquals(0, shuffled)
        loaded.value = true
        runCurrent()
        assertEquals(1, shuffled)
        // Music already loaded is shuffled at once.
        shuffleOnceLoaded(loaded, { loaded.value }) { shuffled++ }
        assertEquals(2, shuffled)
        // Music that never loads is left alone.
        val never = MutableStateFlow(false)
        shuffleOnceLoaded(never, { never.value }) { shuffled++ }
        advanceTimeBy(NamedMediaStartTimeoutMillis + 1)
        never.value = true
        runCurrent()
        assertEquals(2, shuffled)
    }

    @Test fun aConfirmedItemFromALeftSourcePlaysTheRequestFromTheNewOne() = runTest {
        val old = VoiceCatalog()
        val harness = Harness(old)
        val request = VoicePlayRequest("Dark Matter")
        val found = assertIs<NaviampVoiceResolution.Found>(harness.controller.resolve(request)).item
        harness.provider = VoiceCatalog()
        harness.replaced = old
        val played = harness.controller.play(request, NaviampVoiceItemReference(found.id, found.title))
        assertEquals(NaviampNamedMediaStatus.Started, played.status)
        assertIs<NaviampNamedMediaSelection.AlbumCatalog>(harness.played.single())
    }

    @Test fun anAmbiguousRequestOffersItsChoices() = runTest {
        val harness = Harness(VoiceCatalog())
        val choices = assertIs<NaviampVoiceResolution.Choices>(harness.controller.resolve(VoicePlayRequest("the album Era")))
        assertEquals(listOf("Era Vulgaris", "Era Extraordinary"), choices.items.map { it.title })
        harness.controller.playResolved(NaviampVoiceItemReference(choices.items[1].id))
        assertEquals("Era Extraordinary", assertIs<NaviampNamedMediaSelection.AlbumCatalog>(harness.played.single()).album.title)
        // Playing it straight away still reports the ambiguity, as before.
        assertEquals(NaviampNamedMediaStatus.Ambiguous, harness.say("play the album Era").status)
    }

    @Test fun resolveReportsWhatCannotPlay() = runTest {
        val harness = Harness(VoiceCatalog())
        assertEquals(NaviampVoiceResolution.Unnamed, harness.controller.resolve(VoicePlayRequest("play")))
        assertEquals(NaviampVoiceResolution.Failed(NaviampNamedMediaStatus.NotMusic),
            harness.controller.resolve(VoicePlayRequest("Home", notMusic = true)))
        assertEquals(NaviampVoiceResolution.Failed(NaviampNamedMediaStatus.NoMatch),
            harness.controller.resolve(VoicePlayRequest("the album Nothing Like It")))
        assertEquals(listOf(NaviampVoiceFailure.NotMusic, NaviampVoiceFailure.NoMatch), harness.failures)
        assertEquals(NaviampVoiceResolution.Failed(NaviampNamedMediaStatus.NoSource),
            Harness(null).controller.resolve(VoicePlayRequest("Dark Matter")))
        assertTrue(harness.played.isEmpty())
    }

    @Test fun hostsReceiveASentenceOnlyWhenNothingPlayed() = runTest {
        var status = NaviampNamedMediaStatus.NoMatch
        val bridge = NaviampCoreExternalPlaybackBridge(
            MutableStateFlow(NaviampCoreState()),
            dispatch = {},
            playVoice = { NaviampNamedMediaResult(status, NamedMediaKind.Any, it.query) },
            voiceMessage = { "message for $it" },
        )
        assertEquals("message for NoMatch", bridge.playVoiceRequest(VoicePlayRequest("x")).errorMessage)
        status = NaviampNamedMediaStatus.CatalogUnavailable
        assertEquals("message for CatalogUnavailable", bridge.playVoiceRequest(VoicePlayRequest("x")).errorMessage)
        for (silent in listOf(NaviampNamedMediaStatus.Started, NaviampNamedMediaStatus.Resumed, NaviampNamedMediaStatus.Superseded)) {
            status = silent
            assertNull(bridge.playVoiceRequest(VoicePlayRequest("x")).errorMessage)
        }
    }

    @Test fun remoteDestinationsReceiveTheSameCommandAsATap() {
        val catalog = VoiceCatalog()
        val album = catalog.albums.first { it.title == "Dark Matter" }
        val command = NaviampNamedMediaSelection.AlbumCatalog(album, emptyList()).destinationCommand()
        val selection = assertIs<NaviampCoreCommand.Media.ItemAction>(command)
        assertEquals(NaviampMediaItemCommand.PlayAlbum, selection.request.command)
        assertEquals(album.id.value, command.connectMediaSelectionOrNull()?.id)
        val station = NaviampNamedMediaSelection.Station(catalog.stations.first()).destinationCommand()
        assertEquals(catalog.stations.first().id, station?.connectMediaSelectionOrNull()?.id)
        val radio = NaviampNamedMediaSelection.ArtistRadio(catalog.artists.first()).destinationCommand()
        assertEquals(true, radio?.connectMediaSelectionOrNull()?.startRadio)
        val track = NaviampNamedMediaSelection.SingleTrack(catalog.tracks.first()).destinationCommand()
        assertEquals(catalog.tracks.first().id.value, track?.connectMediaSelectionOrNull()?.id)
        val playlist = NaviampNamedMediaSelection.PlaylistCatalog(catalog.playlists.first(), emptyList()).destinationCommand()
        assertEquals(catalog.playlists.first().id, playlist?.connectMediaSelectionOrNull()?.id)
        val artist = NaviampNamedMediaSelection.ArtistCatalog(catalog.artists.first(), emptyList()).destinationCommand()
        assertEquals(catalog.artists.first().id.value, artist?.connectMediaSelectionOrNull()?.id)
        assertNull(NaviampNamedMediaSelection.GenreRadio(Genre("House")).destinationCommand())
    }

    @Test fun remoteDestinationsReceiveShuffleAndQueuePlacement() {
        val catalog = VoiceCatalog()
        val next = VoicePlayOptions(placement = VoiceQueuePlacement.Next)
        val later = VoicePlayOptions(placement = VoiceQueuePlacement.Later)
        val shuffled = VoicePlayOptions(shuffle = true)
        val track = NaviampNamedMediaSelection.SingleTrack(catalog.tracks.first())
        assertEquals(NaviampConnectQueuePlacement.PlayNextTrack, track.destinationCommand(next)?.connectQueueSelectionOrNull()?.placement)
        assertEquals(NaviampConnectQueuePlacement.AddToQueue, track.destinationCommand(later)?.connectQueueSelectionOrNull()?.placement)
        // A remote device has no "play next" for a whole collection: it joins the end of the queue.
        val album = NaviampNamedMediaSelection.AlbumCatalog(catalog.albums.first(), emptyList())
        assertEquals(NaviampConnectQueuePlacement.AddToQueue, album.destinationCommand(next)?.connectQueueSelectionOrNull()?.placement)
        assertEquals(true, album.destinationCommand(shuffled)?.connectMediaSelectionOrNull()?.shuffle)
        val playlist = NaviampNamedMediaSelection.PlaylistCatalog(catalog.playlists.first(), emptyList())
        assertEquals(true, playlist.destinationCommand(shuffled)?.connectMediaSelectionOrNull()?.shuffle)
        assertEquals(NaviampConnectQueuePlacement.AddToQueue, playlist.destinationCommand(later)?.connectQueueSelectionOrNull()?.placement)
        val artist = NaviampNamedMediaSelection.ArtistCatalog(catalog.artists.first(), emptyList())
        assertEquals(true, artist.destinationCommand(shuffled)?.connectMediaSelectionOrNull()?.shuffle)
        assertEquals(NaviampConnectQueuePlacement.AddToQueue, artist.destinationCommand(next)?.connectQueueSelectionOrNull()?.placement)
    }
}

/** A small catalog whose search behaves like a server's: case-insensitive substring matching. */
private class VoiceCatalog(
    supportsArtistRadio: Boolean = false,
    private val failing: Boolean = false,
    var searchGate: CompletableDeferred<Unit>? = null,
) : MediaProvider {
    private fun artist(id: String, name: String) = Artist(ArtistId(id), name)
    private fun album(id: String, title: String, artist: Artist) =
        Album(AlbumId(id), title, artist.name, coverArtId = null, recentlyAddedAtIso8601 = null)
    private fun track(id: String, title: String, album: Album) = Track(
        id = TrackId(id), title = title, artistId = ArtistId(album.artistName), artistName = album.artistName,
        albumId = album.id, albumTitle = album.title, durationSeconds = 200, coverArtId = null,
        audioInfo = null, replayGain = null,
    )

    private val camelPhat = artist("camelphat", "CamelPhat")
    private val darkMatterBand = artist("dark-matter-band", "Dark Matter Collective")
    private val albumLeaf = artist("album-leaf", "The Album Leaf")
    private val justice = artist("justice", "Justice")
    private val cola = album("cola", "Cola", camelPhat)
    private val darkMatter = album("dark-matter", "Dark Matter", camelPhat)
    private val silence = album("silence", "Silence", justice)
    private val woven = album("woven", "Woven", justice)
    private val leafAlbum = album("in-a-safe-place", "In a Safe Place", albumLeaf)
    private val stoneAge = artist("qotsa", "Queens of the Stone Age")
    private val eraVulgaris = album("era-vulgaris", "Era Vulgaris", stoneAge)
    private val eraExtraordinary = album("era-extraordinary", "Era Extraordinary", stoneAge)
    // Credited only on a compilation: the artist has no release of their own.
    private val michaelBuffer = artist("michael-buffer", "Michael Buffer")
    private val jockJams = album("jock-jams", "Jock Jams", artist("various", "Various Artists"))
    private val rumble = Track(
        id = TrackId("rumble"), title = "Let's Get Ready to Rumble", artistId = michaelBuffer.id,
        artistName = michaelBuffer.name, albumId = jockJams.id, albumTitle = jockJams.title, durationSeconds = 26,
        coverArtId = null, audioInfo = null, replayGain = null,
    )
    val artists = listOf(camelPhat, darkMatterBand, albumLeaf, justice, stoneAge, michaelBuffer)
    val albums = listOf(cola, darkMatter, silence, woven, leafAlbum, eraVulgaris, eraExtraordinary, jockJams)
    private val albumTracks = mapOf(
        cola.id to listOf(track("cola-track", "Cola", cola)),
        darkMatter.id to listOf(track("dark-matter-1", "Hypnotized", darkMatter), track("home-camelphat", "Home", darkMatter)),
        silence.id to emptyList(),
        woven.id to listOf(track("home-justice", "Home", woven), track("shuffle-justice", "Shuffle", woven)),
        leafAlbum.id to listOf(track("twentytwofourteen", "Twentytwofourteen", leafAlbum)),
        eraVulgaris.id to listOf(track("halo", "Halo", eraVulgaris), track("blue-sky", "Blue Sky", eraVulgaris)),
        eraExtraordinary.id to listOf(track("blue-moon", "Blue Moon", eraExtraordinary)),
        jockJams.id to listOf(rumble),
    )
    val tracks = albumTracks.values.flatten()
    val playlists = listOf(
        Playlist("road-trip", "Road Trip", 2),
        Playlist("recently-rated", "Recently Rated", 1, isSmart = true),
    )
    val stations = listOf(
        InternetRadioStation("kexp", "KEXP", "https://example.test/kexp"),
        InternetRadioStation("jazz-paris", "Jazz Radio Paris", "https://example.test/jazz"),
    )
    private val genreList = listOf(Genre("House"), Genre("Techno"))

    override val id = ProviderId("voice-catalog")
    override val displayName = "Voice catalog"
    override val capabilities = ProviderCapabilities(
        supportsStreamingTranscode = false,
        supportsDownloadTranscode = false,
        supportsArtistRadio = supportsArtistRadio,
        supportsAlbumRadio = false,
        supportsTrackRadio = false,
    )

    private fun checkOnline() { if (failing) error("offline") }
    private fun String.has(query: String) = contains(query, ignoreCase = true)

    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = albums
    override suspend fun album(albumId: AlbumId): AlbumDetails {
        checkOnline()
        return AlbumDetails(albums.first { it.id == albumId }, albumTracks.getValue(albumId))
    }
    override suspend fun artist(artistId: ArtistId): ArtistDetails {
        checkOnline()
        val artist = artists.first { it.id == artistId }
        return ArtistDetails(artist, albums.filter { it.artistName == artist.name })
    }
    override suspend fun artistDiscography(artistId: ArtistId): ArtistDiscography {
        val primary = artist(artistId)
        val primaryAlbums = primary.albums.map { it.id }.toSet()
        return ArtistDiscography(primary, appearanceTracks = tracks.filter { it.artistId == artistId && it.albumId !in primaryAlbums })
    }
    override suspend fun artists(limit: Int) = artists
    override suspend fun tracks(limit: Int) = tracks
    override suspend fun search(query: String, limit: Int): MediaSearchResults {
        searchGate?.await()
        checkOnline()
        return MediaSearchResults(
            artists = artists.filter { it.name.has(query) },
            albums = albums.filter { it.title.has(query) },
            tracks = tracks.filter { it.title.has(query) },
        )
    }
    override suspend fun playlists(limit: Int): List<Playlist> { checkOnline(); return playlists }
    override suspend fun playlistTracks(playlistId: String): List<Track> { checkOnline(); return tracks.take(2) }
    override suspend fun internetRadioStations(): List<InternetRadioStation> { checkOnline(); return stations }
    override suspend fun genres(limit: Int): List<Genre> { checkOnline(); return genreList }
    override suspend fun streamUrl(request: StreamRequest) = "https://example.test/${request.trackId.value}"
    override fun coverArtUrl(coverArtId: String) = "https://example.test/art/$coverArtId"
}
