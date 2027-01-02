package app.naviamp.presentation

import app.naviamp.app.NaviampLivePlaybackController
import app.naviamp.app.NaviampLivePlaybackState
import app.naviamp.app.NaviampPlaybackQueueCoordinator
import app.naviamp.app.NaviampPlaybackSessionController
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Playlist
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.PlaybackSessionRepository
import app.naviamp.domain.connect.NaviampConnectRepeatMode
import app.naviamp.domain.connect.NaviampConnectHandoffQueue
import app.naviamp.domain.connect.NaviampConnectPlay
import app.naviamp.domain.connect.NaviampConnectQueueOccurrence
import app.naviamp.domain.connect.NaviampConnectQueueGroup
import app.naviamp.domain.connect.NaviampConnectQueueSnapshot
import app.naviamp.domain.connect.NaviampConnectSourceIdentity
import app.naviamp.domain.connect.NaviampConnectSeek
import app.naviamp.domain.connect.NaviampConnectSetRepeat
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.playback.PlaybackQueueNavigationCommand
import app.naviamp.domain.playback.PlaybackSource
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.playback.PlaybackStreamMetadata
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.provider.PlaybackReportState
import app.naviamp.domain.provider.SonicSimilarTrack
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.RepeatMode
import app.naviamp.domain.radio.RadioDjPreset
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.PlaybackSessionSettings
import app.naviamp.ui.NowPlayingPlaybackAction
import app.naviamp.ui.NowPlayingPlaybackActionRequest
import app.naviamp.ui.NowPlayingQueueAction
import app.naviamp.ui.NowPlayingQueueActionRequest
import app.naviamp.ui.NowPlayingSleepTimerAction
import app.naviamp.ui.NowPlayingSleepTimerActionRequest
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import app.naviamp.domain.queue.groupAt
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NaviampCorePlaybackControllerTest {
    @Test fun recentHistoryRecordsActualPlayingOnceAndFollowsTrackAndSourceChanges() = runTest {
        val recorded = mutableListOf<String>()
        val fixture = playbackFixture(this, onTrackPlayed = { source, track, _ -> recorded += "$source:${track.id.value}" })
        fixture.controller.attachNativePlayback()
        fixture.effects.observer!!.onStateChanged(PlaybackState.Loading)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Paused)
        assertTrue(recorded.isEmpty())
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        fixture.effects.observer!!.onProgressChanged(PlaybackProgress(30.0, 180.0))
        fixture.effects.observer!!.onStateChanged(PlaybackState.Paused)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        assertEquals(listOf("source:two"), recorded)
        fixture.live.updateCurrentTrack(playbackTrack("three"))
        fixture.effects.observer!!.onStateChanged(PlaybackState.Loading)
        assertEquals(1, recorded.size)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        fixture.store.updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = "other")) }
        fixture.effects.observer!!.onProgressChanged(PlaybackProgress(31.0, 180.0))
        assertEquals(listOf("source:two", "source:three", "other:three"), recorded)
        fixture.live.updateCurrentTrack(playbackTrack("discovery-preview:42"))
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        fixture.live.updateCurrentTrack(app.naviamp.domain.radio.internetRadioTrack(
            app.naviamp.domain.InternetRadioStation("station", "Station", "https://radio.example")))
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        assertEquals(3, recorded.size)

    }

    @Test
    fun finalPausedProgressSurvivesImmediateAndDelayedRestoreInsideTheSaveThrottle() = runTest {
        for (terminationDelayMillis in listOf(0L, 2_000L)) {
            var now = 10_000L
            val fixture = playbackFixture(this, nowEpochMillis = { now })
            val longQueue = fixture.live.state.value.queue.let { queue ->
                queue.copy(tracks = queue.tracks.map { it.copy(durationSeconds = 600) })
            }
            fixture.live.replace(fixture.live.state.value.copy(
                queue = longQueue, currentTrack = longQueue.current,
                progress = PlaybackProgress(20.0, 600.0),
            ))
            fixture.controller.attachNativePlayback()
            fixture.effects.observer!!.onProgressChanged(PlaybackProgress(280.297, 600.0))
            fixture.effects.observer!!.onStateChanged(PlaybackState.Paused)
            now += 100L
            fixture.effects.observer!!.onProgressChanged(PlaybackProgress(282.7, 600.0))
            assertEquals(282.7, fixture.sessionRepository.sessions["source"]!!.positionSeconds)

            now += terminationDelayMillis
            val restarted = playbackFixture(this, nowEpochMillis = { now })
            restarted.sessionRepository.sessions["source"] = fixture.sessionRepository.sessions["source"]
            restarted.controller.restoreSession("source")
            assertEquals(282.7, restarted.effects.restoredStartPositionSeconds)
            assertEquals(listOf("one", "two", "three", "four", "five"),
                restarted.live.state.value.queue.tracks.map { it.id.value })
            assertEquals("two", restarted.live.state.value.currentTrack?.id?.value)
            assertEquals(0, restarted.effects.starts)
        }
    }

    @Test
    fun playingProgressRemainsThrottledAndUnchangedPausedProgressDoesNotWriteAgain() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.effects.observer!!.onProgressChanged(PlaybackProgress(30.0, 180.0))
        fixture.effects.observer!!.onProgressChanged(PlaybackProgress(31.0, 180.0))
        assertEquals(30.0, fixture.sessionRepository.sessions["source"]!!.positionSeconds)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Paused)
        fixture.effects.observer!!.onProgressChanged(PlaybackProgress(31.5, 180.0))
        val writes = fixture.sessionRepository.saveCount
        repeat(5) {
            fixture.effects.observer!!.onProgressChanged(PlaybackProgress(31.5, 180.0))
        }
        assertEquals(31.5, fixture.sessionRepository.sessions["source"]!!.positionSeconds)
        assertEquals(writes, fixture.sessionRepository.saveCount)
        fixture.effects.observer!!.onProgressChanged(PlaybackProgress.Unknown)
        assertEquals(writes, fixture.sessionRepository.saveCount)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        fixture.effects.observer!!.onProgressChanged(PlaybackProgress(32.0, 180.0))
        assertEquals(31.5, fixture.sessionRepository.sessions["source"]!!.positionSeconds)
    }

    @Test
    fun finalProgressBeforePauseAlsoPreservesTheCheckpoint() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.effects.observer!!.onProgressChanged(PlaybackProgress(30.0, 180.0))
        fixture.effects.observer!!.onProgressChanged(PlaybackProgress(31.5, 180.0))
        fixture.effects.observer!!.onStateChanged(PlaybackState.Paused)
        assertEquals(31.5, fixture.sessionRepository.sessions["source"]!!.positionSeconds)
    }

    @Test fun explicitSeekPersistsInsideThePauseSaveThrottle() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.effects.observer!!.onStateChanged(PlaybackState.Paused)
        assertEquals(20.0, fixture.sessionRepository.sessions["source"]!!.positionSeconds)
        fixture.controller.execute(NaviampCoreCommand.NowPlaying.Playback(
            NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.Seek, seekSeconds = 60.0)))
        assertEquals(60.0, fixture.sessionRepository.sessions["source"]!!.positionSeconds)
        fixture.controller.restoreSession("source")
        assertEquals(60.0, fixture.live.state.value.progress.positionSeconds)
        assertEquals(PlaybackState.Idle, fixture.live.state.value.playbackState)
    }

    @Test
    fun elevenTrackQueueContinuesThroughTheRealSharedAdapterDespiteLateCompletionCallbacks() = runTest {
        for (sonic in listOf(true, false)) for (eligible in listOf(true, false)) {
            val provider = PlaybackTestProvider()
            val providers = NaviampCoreMediaProviderSource { provider }
            val settings = PlaybackSettings(sonicAutoplayEnabled = true, sonicAutoplayMinimumTracks = 10,
                sonicSimilarityEnabled = sonic, sonicSimilarityPreferenceConfigured = true)
            val store = NaviampCoreStateStore().also { it.updateShell { shell -> shell.copy(
                connectionSettings = shell.connectionSettings.copy(currentSourceId = "source"),
                playback = shell.playback.copy(settings = settings)) } }
            val tracks = (0..10).map { playbackTrack("seed-$it") }
            val initialQueue = PlaybackQueue(tracks, 10)
            val live = NaviampLivePlaybackController(NaviampLivePlaybackState(
                queue = initialQueue, currentTrack = tracks.last(), playbackState = PlaybackState.Idle))
            val coordinator = NaviampPlaybackQueueCoordinator(live)
            var callback: ((PlaybackState) -> Unit)? = null
            val starts = mutableListOf<String?>()
            val engine = object : app.naviamp.domain.playback.PlaybackEngine by UnavailableNaviampPlaybackEngine {
                override fun play(scope: kotlinx.coroutines.CoroutineScope, request: app.naviamp.domain.playback.PlaybackRequest,
                    onStateChanged: (PlaybackState) -> Unit, onProgressChanged: (PlaybackProgress) -> Unit,
                    onMetadataChanged: (app.naviamp.domain.playback.PlaybackStreamMetadata) -> Unit) {
                    starts += request.mediaId
                    callback = onStateChanged
                    onStateChanged(PlaybackState.Playing)
                }
            }
            val adapter = NaviampCorePlaybackEngineAdapter(this, engine, providers, settings = { settings })
            val sidecars = PlaybackTestSidecars()
            val presenter = NaviampCoreNowPlayingPresenter(store, providers, live, coordinator, adapter, sidecars)
            val controller = NaviampCorePlaybackController(this, store, providers, live, coordinator, adapter,
                NaviampCorePlaybackSettingsPort { value, _ -> value }, sidecars,
                NaviampPlaybackSessionController(RecordingPlaybackSessionRepository(), sessionWrites), presenter, nowEpochMillis = { 10_000L })
            val gate = CompletableDeferred<Unit>()
            val candidates = if (eligible) tracks.take(5) + List(15) { playbackTrack("new-${it % 10}") } else tracks
            tracks.takeLast(3).forEach { seed ->
                provider.sonicMatchesBySeed[seed.id.value] = candidates.map { SonicSimilarTrack(it, 0.9) }
                provider.radioTracksBySeed[seed.id.value] = candidates
            }
            if (sonic) provider.beforeSonicRequest = { gate.await() }
            else provider.beforeRadioRequest = { gate.await() }
            controller.attachNativePlayback()
            adapter.playQueueSelection(initialQueue, 10)
            runCurrent()
            val completedCallback = checkNotNull(callback)
            completedCallback(PlaybackState.Finished)
            runCurrent()
            completedCallback(PlaybackState.Playing)
            completedCallback(PlaybackState.Loading)
            completedCallback(PlaybackState.Finished)
            assertEquals(PlaybackState.Finished, live.state.value.playbackState)
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(if (eligible) 21 else 11, live.state.value.queue.tracks.size)
            assertEquals(live.state.value.queue.tracks.size, live.state.value.queue.tracks.map { it.id }.distinct().size)
            assertEquals(if (eligible) "new-0" else "seed-10", live.state.value.currentTrack?.id?.value)
            assertEquals(if (eligible) PlaybackState.Playing else PlaybackState.Finished, live.state.value.playbackState)
            assertEquals(if (eligible) 2 else 1, starts.size)
            if (!eligible) assertEquals(app.naviamp.domain.radio.RadioBuildDiagnostics(
                app.naviamp.domain.radio.RadioBuildOutcome.Empty, autoplay = true), store.state.value.overlays.radioNotice)
            adapter.stop()
        }
    }

    @Test fun mixedQueueMustNotSendPreviewIdentitiesToPlaylistCreation() = runTest {
        val fixture = playbackFixture(this)
        val preview = playbackTrack("discovery-preview:42")
        val owned = playbackTrack("owned")
        fixture.live.replace(fixture.live.state.value.copy(currentTrack = owned,
            queue = PlaybackQueue(listOf(preview, owned), currentIndex = 1)))
        fixture.controller.execute(NaviampCoreCommand.NowPlaying.Queue(
            NowPlayingQueueActionRequest(NowPlayingQueueAction.SaveQueueAsPlaylist, playlistName = "Mixed")))
        assertTrue(fixture.provider.created.none { it.contains("discovery-preview:") },
            "Playlist writes must exclude preview identities even after a Library track becomes current: ${fixture.provider.created}")
    }

    @Test
    fun savedDjAppearsInNowPlayingWithoutAnotherPlaybackEvent() = runTest {
        val fixture = playbackFixture(this)
        val previous = fixture.store.state.value.shell.playback.settings
        val current = previous.copy(radioDjs = listOf(RadioDjPreset("evening", "Evening")))
        fixture.store.updateShell { shell ->
            shell.copy(playback = shell.playback.copy(settings = current))
        }

        fixture.controller.playbackSettingsChanged(previous, current)

        assertEquals(listOf("Evening"), fixture.store.state.value.shell.nowPlaying?.radioDjs?.map { it.name })
        assertEquals(PlaybackState.Playing, fixture.live.state.value.playbackState)
    }

    @Test
    fun connectCommandsUseCanonicalSeekAndRepeatOwners() = runTest {
        val fixture = playbackFixture(this)

        assertTrue(fixture.controller.executeConnectPlayback(NaviampConnectSeek(42_500)))
        assertTrue(
            fixture.controller.executeConnectPlayback(
                NaviampConnectSetRepeat(NaviampConnectRepeatMode.One),
            ),
        )

        assertEquals(listOf(42.5), fixture.effects.seeks)
        assertEquals(42.5, fixture.live.state.value.progress.positionSeconds)
        assertEquals(RepeatMode.Track, fixture.live.state.value.repeatMode)
    }

    @Test
    fun aQueueMoveCannotApplyPositionsFromBeforeAnotherControllerChangedTheQueue() = runTest {
        val fixture = playbackFixture(this)
        val original = fixture.live.state.value.queue
        val changed = original.copy(tracks = original.tracks.filterIndexed { index, _ -> index != 2 })
        fixture.live.updateQueue(changed)
        fixture.controller.execute(NaviampCoreCommand.NowPlaying.Queue(NowPlayingQueueActionRequest(
            NowPlayingQueueAction.MoveQueueItem, queueIndex = 3, destinationQueueIndex = 2, expectedQueue = original,
        )))
        assertEquals(changed, fixture.live.state.value.queue)
        fixture.controller.execute(NaviampCoreCommand.NowPlaying.Queue(NowPlayingQueueActionRequest(
            NowPlayingQueueAction.MoveQueueItem, queueIndex = 3, destinationQueueIndex = 2, expectedQueue = changed,
        )))
        assertEquals(listOf("one", "two", "five", "four"), fixture.live.state.value.queue.tracks.map { it.id.value })
    }

    @Test
    fun connectQueueMovementChangesTheSharedQueueBeforeMirroringTheEffect() = runTest {
        val fixture = playbackFixture(this)

        assertTrue(fixture.controller.moveConnectQueueIndex(fromIndex = 4, beforeIndex = 2))

        assertEquals(
            listOf("one", "two", "five", "three", "four"),
            fixture.live.state.value.queue.tracks.map { it.id.value },
        )
        assertEquals(fixture.live.state.value.queue, fixture.effects.queues.single())
    }

    @Test
    fun connectQueueHandoffReplacesStateAndNativeQueueAsOnePlan() = runTest {
        val fixture = playbackFixture(this)
        val accepted = fixture.controller.handoffConnectQueue(
            NaviampConnectHandoffQueue(
                sourceIdentity = NaviampConnectSourceIdentity("navidrome", "https://music.test", "listener"),
                queue = NaviampConnectQueueSnapshot(
                    occurrences = listOf(
                        NaviampConnectQueueOccurrence("0:new-one", "new-one", "New One", "Artist"),
                        NaviampConnectQueueOccurrence(
                            occurrenceId = "1:new-two",
                            mediaId = "new-two",
                            title = "New Two",
                            artistName = "Artist",
                            artistId = "new-artist",
                            albumId = "new-album",
                            artworkId = "new-cover",
                        ),
                    ),
                    currentIndex = 1,
                    groups = listOf(
                        NaviampConnectQueueGroup(
                            groupId = "Album:new-album",
                            label = "New Album",
                            startIndex = 0,
                            endIndexExclusive = 2,
                            targetType = PlaybackProfileTargetType.Album,
                            targetId = "new-album",
                        ),
                    ),
                ),
                positionMillis = 31_500,
                repeatMode = NaviampConnectRepeatMode.One,
                shuffled = false,
                playing = false,
            ),
        )

        assertTrue(accepted)
        assertEquals(listOf("new-one", "new-two"), fixture.live.state.value.queue.tracks.map { it.id.value })
        assertEquals("new-two", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals("new-artist", fixture.live.state.value.currentTrack?.artistId?.value)
        assertEquals("new-album", fixture.live.state.value.currentTrack?.albumId?.value)
        assertEquals("new-cover", fixture.live.state.value.currentTrack?.coverArtId)
        assertEquals(31.5, fixture.live.state.value.progress.positionSeconds)
        assertEquals(RepeatMode.Track, fixture.live.state.value.repeatMode)
        assertEquals(PlaybackState.Paused, fixture.live.state.value.playbackState)
        assertEquals("new-album", fixture.live.state.value.queue.groups.single().target.id)
        assertEquals(31.5, fixture.effects.restoredStartPositionSeconds)
        assertEquals(1, fixture.effects.stops)
        assertEquals(0, fixture.effects.pauses)

        assertTrue(fixture.controller.executeConnectPlayback(NaviampConnectPlay))
        assertEquals(1, fixture.effects.starts)
        assertEquals(0, fixture.effects.resumes)
    }

    @Test
    fun handoffRebuildKeepsShuffledFlag() = runTest {
        val fixture = playbackFixture(this)
        assertTrue(fixture.controller.handoffConnectQueue(
            NaviampConnectHandoffQueue(
                sourceIdentity = NaviampConnectSourceIdentity("navidrome", "https://music.test", "listener"),
                queue = NaviampConnectQueueSnapshot(
                    occurrences = listOf(
                        NaviampConnectQueueOccurrence("0:one", "one", "One", "Artist"),
                        NaviampConnectQueueOccurrence("1:two", "two", "Two", "Artist"),
                    ),
                    currentIndex = 0,
                    groups = listOf(
                        NaviampConnectQueueGroup(
                            groupId = "Album:album",
                            startIndex = 0,
                            endIndexExclusive = 2,
                            targetType = PlaybackProfileTargetType.Album,
                            targetId = "album",
                            shuffled = true,
                        ),
                    ),
                ),
                positionMillis = 0,
                repeatMode = NaviampConnectRepeatMode.Off,
                shuffled = true,
                playing = false,
            ),
        ))

        assertTrue(fixture.live.state.value.queue.groups.single().shuffled)
    }

    @Test
    fun unshufflingAfterHandoffKeepsPlayNextOnceAndAlbumGroup() = runTest {
        val fixture = playbackFixture(this)
        assertTrue(fixture.controller.handoffConnectQueue(
            NaviampConnectHandoffQueue(
                sourceIdentity = NaviampConnectSourceIdentity("navidrome", "https://music.test", "listener"),
                queue = NaviampConnectQueueSnapshot(
                    occurrences = listOf(
                        NaviampConnectQueueOccurrence("0:now", "now", "Now", "Artist"),
                        NaviampConnectQueueOccurrence("1:priority", "priority", "Priority", "Artist"),
                        NaviampConnectQueueOccurrence("2:three", "three", "Three", "Artist"),
                        NaviampConnectQueueOccurrence("3:one", "one", "One", "Artist"),
                        NaviampConnectQueueOccurrence("4:two", "two", "Two", "Artist"),
                    ),
                    currentIndex = 0,
                    playNextCount = 1,
                    groups = listOf(
                        NaviampConnectQueueGroup(
                            groupId = "Album:album",
                            startIndex = 2,
                            endIndexExclusive = 5,
                            targetType = PlaybackProfileTargetType.Album,
                            targetId = "album",
                            shuffled = true,
                        ),
                    ),
                ),
                positionMillis = 0,
                repeatMode = NaviampConnectRepeatMode.Off,
                shuffled = true,
                playing = false,
            ),
        ))

        assertTrue(fixture.controller.executeConnectPlayback(
            app.naviamp.domain.connect.NaviampConnectSetShuffle(false),
        ))

        val queue = fixture.live.state.value.queue
        assertEquals(listOf("now", "priority", "three", "one", "two"), queue.tracks.map { it.id.value })
        assertEquals(1, queue.playNextCount)
        val album = assertNotNull(queue.groupAt(2))
        assertEquals(PlaybackProfileTargetType.Album, album.target.type)
        assertEquals(2, album.startIndex)
        assertEquals(5, album.endIndexExclusive)
        assertEquals(null, queue.groupAt(1), "the Play next track keeps its own context")
    }

    @Test
    fun playingConnectQueueHandoffStartsTheRestoredStreamImmediately() = runTest {
        val fixture = playbackFixture(this)

        val accepted = fixture.controller.handoffConnectQueue(
            NaviampConnectHandoffQueue(
                sourceIdentity = NaviampConnectSourceIdentity("navidrome", "https://music.test", "listener"),
                queue = NaviampConnectQueueSnapshot(
                    occurrences = listOf(
                        NaviampConnectQueueOccurrence("0:new-one", "new-one", "New One", "Artist"),
                    ),
                    currentIndex = 0,
                ),
                positionMillis = 12_500,
                repeatMode = NaviampConnectRepeatMode.Off,
                shuffled = false,
                playing = true,
            ),
        )

        assertTrue(accepted)
        assertEquals(12.5, fixture.effects.restoredStartPositionSeconds)
        assertEquals(1, fixture.effects.stops)
        assertEquals(1, fixture.effects.starts)
        assertEquals(0, fixture.effects.pauses)
    }

    @Test
    fun rejectedPlayingHandoffRestoresTheTargetsPreviousQueueAndPlayback() = runTest {
        val fixture = playbackFixture(this)
        val previous = fixture.live.state.value
        fixture.effects.startSucceeds = false

        val accepted = fixture.controller.handoffConnectQueue(
            NaviampConnectHandoffQueue(
                sourceIdentity = NaviampConnectSourceIdentity("navidrome", "https://music.test", "listener"),
                queue = NaviampConnectQueueSnapshot(
                    occurrences = listOf(
                        NaviampConnectQueueOccurrence("0:new", "new", "New", "Artist"),
                    ),
                    currentIndex = 0,
                ),
                positionMillis = 5_000,
                repeatMode = NaviampConnectRepeatMode.Off,
                shuffled = false,
                playing = true,
            ),
        )

        assertFalse(accepted)
        assertEquals(previous, fixture.live.state.value)
        assertEquals(previous.queue, fixture.effects.queues.last())
        assertEquals(2, fixture.effects.stops)
    }

    @Test
    fun clearConnectUpNextRetainsCurrentTrackAndUpdatesNativeQueue() = runTest {
        val fixture = playbackFixture(this)

        assertTrue(fixture.controller.clearConnectUpNext())

        assertEquals(listOf("two"), fixture.live.state.value.queue.tracks.map { it.id.value })
        assertEquals(fixture.live.state.value.queue, fixture.effects.queues.single())
    }

    @Test
    fun connectQueueHandoffReusesTracksAlreadyKnownByTheTarget() = runTest {
        val fixture = playbackFixture(this)
        fixture.provider.unavailableTrackIds += listOf("one", "two")

        val accepted = fixture.controller.handoffConnectQueue(
            NaviampConnectHandoffQueue(
                sourceIdentity = NaviampConnectSourceIdentity("navidrome", "https://music.test", "listener"),
                queue = NaviampConnectQueueSnapshot(
                    occurrences = listOf(
                        NaviampConnectQueueOccurrence("0:one", "one", "One", "Artist"),
                        NaviampConnectQueueOccurrence("1:two", "two", "Two", "Artist"),
                    ),
                    currentIndex = 0,
                ),
                positionMillis = 0,
                repeatMode = NaviampConnectRepeatMode.Off,
                shuffled = false,
                playing = false,
            ),
        )

        assertTrue(accepted)
        assertEquals(listOf("one", "two"), fixture.live.state.value.queue.tracks.map { it.id.value })
    }

    @Test
    fun connectQueueHandoffEnrichesAnExistingTargetTrackWithTransferredArtwork() = runTest {
        val fixture = playbackFixture(this)
        val existing = fixture.live.state.value.queue.tracks.first().copy(coverArtId = null)
        fixture.live.replace(
            fixture.live.state.value.copy(
                currentTrack = existing,
                queue = PlaybackQueue(listOf(existing), currentIndex = 0),
            ),
        )

        val accepted = fixture.controller.handoffConnectQueue(
            NaviampConnectHandoffQueue(
                sourceIdentity = NaviampConnectSourceIdentity("navidrome", "https://music.test", "listener"),
                queue = NaviampConnectQueueSnapshot(
                    occurrences = listOf(
                        NaviampConnectQueueOccurrence(
                            occurrenceId = "0:one",
                            mediaId = "one",
                            title = "One",
                            artistName = "Artist",
                            artworkId = "transferred-cover",
                        ),
                    ),
                    currentIndex = 0,
                ),
                positionMillis = 0,
                repeatMode = NaviampConnectRepeatMode.Off,
                shuffled = false,
                playing = false,
            ),
        )

        assertTrue(accepted)
        assertEquals("transferred-cover", fixture.live.state.value.currentTrack?.coverArtId)
        assertEquals("transferred-cover", fixture.effects.queues.single().current?.coverArtId)
    }

    @Test
    fun connectQueueHandoffUsesTransferredMetadataForTracksNotCachedByTarget() = runTest {
        val fixture = playbackFixture(this)
        fixture.provider.unavailableTrackIds += "missing"

        val accepted = fixture.controller.handoffConnectQueue(
            NaviampConnectHandoffQueue(
                sourceIdentity = NaviampConnectSourceIdentity("navidrome", "https://music.test", "listener"),
                queue = NaviampConnectQueueSnapshot(
                    occurrences = listOf(
                        NaviampConnectQueueOccurrence("0:available", "available", "Available", "Artist"),
                        NaviampConnectQueueOccurrence("1:missing", "missing", "Missing", "Artist"),
                    ),
                    currentIndex = 0,
                ),
                positionMillis = 0,
                repeatMode = NaviampConnectRepeatMode.Off,
                shuffled = false,
            ),
        )

        assertTrue(accepted)
        assertEquals(listOf("available", "missing"), fixture.live.state.value.queue.tracks.map { it.id.value })
        assertEquals("Missing", fixture.live.state.value.queue.tracks.last().title)
        assertEquals(listOf("available", "missing"), fixture.effects.queues.single().tracks.map { it.id.value })
    }

    @Test
    fun nativeProgressPersistsTheCanonicalCoreQueueAndPosition() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()

        fixture.effects.observer?.onProgressChanged(PlaybackProgress(31.0, 180.0))

        val saved = fixture.sessionRepository.sessions.getValue("source")!!
        assertEquals(listOf("one", "two", "three", "four", "five"), saved.toTracks().map { it.id.value })
        assertEquals(1, saved.currentIndex)
        assertEquals(31.0, saved.positionSeconds)
    }

    @Test
    fun nativeProgressDoesNotRepublishStructuralNowPlayingState() = runTest {
        val fixture = playbackFixture(this)
        val before = requireNotNull(fixture.store.state.value.shell.nowPlaying)
        fixture.controller.attachNativePlayback()

        val progress = PlaybackProgress(31.0, 180.0)
        fixture.effects.observer?.onProgressChanged(progress)

        val after = requireNotNull(fixture.store.state.value.shell.nowPlaying)
        assertSame(before, after)
        assertEquals(progress, fixture.live.progress.value)
    }

    @Test
    fun restoredSessionRehydratesCoreQueueCurrentTrackAndResumePosition() = runTest {
        val fixture = playbackFixture(this)
        val restoredTracks = listOf(playbackTrack("remembered-one"), playbackTrack("remembered-two"))
        fixture.sessionRepository.sessions["source"] = PlaybackSessionSettings.fromTracks(
            restoredTracks,
            currentIndex = 1,
            positionSeconds = 42.0,
        )

        fixture.controller.restoreSession("source")
        runCurrent()

        assertEquals("remembered-two", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(restoredTracks, fixture.live.state.value.queue.tracks)
        assertEquals(42.0, fixture.live.state.value.progress.positionSeconds)
        assertEquals(42.0, fixture.effects.restoredStartPositionSeconds)
        assertEquals("remembered-two", fixture.sidecars.loadedTracks.single())
        assertEquals(0, fixture.effects.starts)
    }

    @Test
    fun streamTitlePublishedBeforeTheSidecarLoadSurvivesIt() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        val metadata = PlaybackStreamMetadata(title = "Artist - Live title")

        // A live stream reports Playing and then its first ICY title on the next poll, before the
        // sidecar load launched by Playing runs and resets the track's sidecars.
        fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
        fixture.effects.observer?.onMetadataChanged(metadata)
        runCurrent()

        assertEquals(listOf("two"), fixture.sidecars.loadedTracks)
        assertEquals(metadata, fixture.sidecars.snapshot().streamMetadata)
    }

    @Test
    fun streamTitleOfThePreviousTrackIsNotRestoredForTheNextTrack() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.effects.observer?.onMetadataChanged(PlaybackStreamMetadata(title = "Previous title"))
        val next = fixture.live.state.value.queue.copy(currentIndex = 2)
        fixture.live.replace(fixture.live.state.value.copy(currentTrack = next.current, queue = next))

        fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
        runCurrent()

        assertEquals(listOf("three"), fixture.sidecars.loadedTracks)
        assertEquals(PlaybackStreamMetadata(), fixture.sidecars.snapshot().streamMetadata)
    }

    @Test
    fun returningToAnEarlierStationDoesNotRestoreItsPreviousTitle() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()

        // Station A ("two") publishes its first title; its sidecar load consumes the cached restore.
        fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
        fixture.effects.observer?.onMetadataChanged(PlaybackStreamMetadata(title = "A - first title"))
        runCurrent()

        // Switch to station B ("three") before it publishes any metadata, then back to A: A must start
        // from empty sidecars instead of the title cached from its previous playback session.
        fun switchTo(index: Int) {
            val queue = fixture.live.state.value.queue.copy(currentIndex = index)
            fixture.live.replace(fixture.live.state.value.copy(currentTrack = queue.current, queue = queue))
            fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
            runCurrent()
        }
        switchTo(2)
        switchTo(1)

        assertEquals(listOf("two", "three", "two"), fixture.sidecars.loadedTracks)
        assertEquals(PlaybackStreamMetadata(), fixture.sidecars.snapshot().streamMetadata)
    }

    @Test
    fun rapidReturnDoesNotRestoreATitlePublishedAfterTheInitialSidecarLoad() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        runCurrent()
        fixture.effects.observer!!.onMetadataChanged(PlaybackStreamMetadata(title = "A - later title"))
        for (index in listOf(2, 1)) {
            val queue = fixture.live.state.value.queue.copy(currentIndex = index)
            fixture.live.replace(fixture.live.state.value.copy(currentTrack = queue.current, queue = queue))
            fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        }
        runCurrent()
        assertEquals(listOf("two", "two"), fixture.sidecars.loadedTracks)
        assertEquals(PlaybackStreamMetadata(), fixture.sidecars.snapshot().streamMetadata)
    }

    @Test
    fun leavingAStationBeforeTheNextOnePlaysInvalidatesItsTitle() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        runCurrent()
        fixture.effects.observer!!.onMetadataChanged(PlaybackStreamMetadata(title = "A - old title"))
        for (index in listOf(2, 1)) {
            val queue = fixture.live.state.value.queue.copy(currentIndex = index)
            fixture.live.replace(fixture.live.state.value.copy(currentTrack = queue.current, queue = queue))
        }
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        runCurrent()
        assertEquals(PlaybackStreamMetadata(), fixture.sidecars.snapshot().streamMetadata)
    }

    @Test
    fun cancelledOldSidecarLoadCannotOverwriteAFreshTitleAfterReturningToTheStation() = runTest {
        val releaseOldLoad = CompletableDeferred<Unit>()
        var first = true
        val sidecars = PlaybackTestSidecars(beforeLoad = { track ->
            if (track.id.value == "two" && first) {
                first = false
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { releaseOldLoad.await() }
            }
        })
        val fixture = playbackFixture(this, sidecars)
        fixture.controller.attachNativePlayback()
        fixture.effects.observer!!.onMetadataChanged(PlaybackStreamMetadata(title = "A - old title"))
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        runCurrent()
        val fresh = PlaybackStreamMetadata(title = "A - fresh title")
        for (index in listOf(2, 1)) {
            val queue = fixture.live.state.value.queue.copy(currentIndex = index)
            fixture.live.replace(fixture.live.state.value.copy(currentTrack = queue.current, queue = queue))
            fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
            if (index == 1) fixture.effects.observer!!.onMetadataChanged(fresh)
            runCurrent()
        }
        releaseOldLoad.complete(Unit)
        runCurrent()
        assertEquals(fresh, fixture.sidecars.snapshot().streamMetadata)
    }

    @Test
    fun restoredTrackIsPublishedBeforeItsSidecarsFinishLoading() = runTest {
        val sidecars = PlaybackTestSidecars(blockingTrackId = "long-track")
        val fixture = playbackFixture(this, sidecars)
        fixture.sessionRepository.sessions["source"] = PlaybackSessionSettings.fromTracks(
            listOf(playbackTrack("long-track")),
            currentIndex = 0,
            positionSeconds = 151.0,
        )?.copy(nowPlayingOpen = true)

        val wasNowPlayingOpen = fixture.controller.restoreSession("source")
        runCurrent()

        assertTrue(wasNowPlayingOpen)
        assertEquals("long-track", fixture.store.state.value.shell.nowPlaying?.title)
        assertEquals(151.0, fixture.store.state.value.shell.nowPlaying?.positionSeconds)
        assertEquals(true, fixture.store.state.value.shell.nowPlaying?.canPlayPause)
        assertEquals(listOf("long-track"), sidecars.loadedTracks)

        fixture.controller.resetForSourceChange("source", "other-source")
        runCurrent()
        assertEquals(listOf("long-track"), sidecars.cancelledTracks)
    }

    @Test
    fun aTrackThatIsNotDownloadedSkipsToTheNextTrackWithOneNotice() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        val notDownloaded = PlaybackState.Error(app.naviamp.domain.playback.PlaybackTrackNotDownloaded)

        fixture.effects.observer!!.onStateChanged(notDownloaded)
        assertEquals("three", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(
            app.naviamp.ui.NaviampStatusMessage.SkippedTracksNotDownloaded,
            fixture.store.state.value.overlays.status?.message,
        )
        fixture.store.update { it.copy(overlays = it.overlays.copy(status = null)) }

        fixture.effects.observer!!.onStateChanged(notDownloaded)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)

        assertEquals("four", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(
            listOf<PlaybackQueueNavigationCommand>(PlaybackQueueNavigationCommand.Next, PlaybackQueueNavigationCommand.Next),
            fixture.effects.navigation,
        )
        assertEquals(null, fixture.store.state.value.overlays.status, "One notice per run of skipped tracks")
    }

    @Test
    fun aTrackThatIsNotDownloadedAtTheEndOfTheQueueStopsAndSaysNoDownloadsAreLeft() = runTest {
        val fixture = playbackFixture(this)
        fixture.moveToQueueEnd()
        fixture.controller.attachNativePlayback()

        fixture.effects.observer!!.onStateChanged(
            PlaybackState.Error(app.naviamp.domain.playback.PlaybackTrackNotDownloaded),
        )

        assertEquals("five", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(emptyList<PlaybackQueueNavigationCommand>(), fixture.effects.navigation)
        assertEquals(
            app.naviamp.ui.NaviampStatusMessage.NoDownloadedTracksLeft,
            fixture.store.state.value.overlays.status?.message,
        )
    }

    @Test
    fun aTrackThatIsNotDownloadedAfterPreviousSkipsBackThenForwardOnceSomethingPlays() = runTest {
        val fixture = playbackFixture(this)
        fixture.moveToQueueEnd()
        fixture.controller.attachNativePlayback()
        val notDownloaded = PlaybackState.Error(app.naviamp.domain.playback.PlaybackTrackNotDownloaded)

        fixture.live.updateProgress(PlaybackProgress(0.0, 180.0))
        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.Previous))
        assertEquals("four", fixture.live.state.value.currentTrack?.id?.value)
        fixture.effects.observer!!.onStateChanged(notDownloaded)
        assertEquals("three", fixture.live.state.value.currentTrack?.id?.value, "Previous keeps going back")

        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        fixture.effects.observer!!.onStateChanged(notDownloaded)
        assertEquals("four", fixture.live.state.value.currentTrack?.id?.value, "Once a track plays, skips go forward again")
        assertEquals(
            listOf<PlaybackQueueNavigationCommand>(
                PlaybackQueueNavigationCommand.Previous,
                PlaybackQueueNavigationCommand.Previous,
                PlaybackQueueNavigationCommand.Next,
            ),
            fixture.effects.navigation,
        )
    }

    @Test
    fun aTrackThatIsNotDownloadedAtTheStartAfterPreviousTurnsAroundWithOneNotice() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        val notDownloaded = PlaybackState.Error(app.naviamp.domain.playback.PlaybackTrackNotDownloaded)

        fixture.live.updateProgress(PlaybackProgress(0.0, 180.0))
        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.Previous))
        assertEquals("one", fixture.live.state.value.currentTrack?.id?.value)
        fixture.effects.observer!!.onStateChanged(notDownloaded)
        assertEquals("two", fixture.live.state.value.currentTrack?.id?.value, "Nothing earlier, so it looks forward")
        assertEquals(
            app.naviamp.ui.NaviampStatusMessage.SkippedTracksNotDownloaded,
            fixture.store.state.value.overlays.status?.message,
        )
        fixture.store.update { it.copy(overlays = it.overlays.copy(status = null)) }

        fixture.effects.observer!!.onStateChanged(notDownloaded)
        assertEquals("three", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(null, fixture.store.state.value.overlays.status, "One notice per run of skipped tracks")
    }

    @Test
    fun aRepeatingQueueWithNothingDownloadedTriesEachTrackOnceThenStops() = runTest {
        val fixture = playbackFixture(this)
        fixture.live.updateRepeatMode(RepeatMode.Queue)
        fixture.controller.attachNativePlayback()

        repeat(10) {
            fixture.effects.observer!!.onStateChanged(
                PlaybackState.Error(app.naviamp.domain.playback.PlaybackTrackNotDownloaded),
            )
            if (fixture.store.state.value.overlays.status?.message ==
                app.naviamp.ui.NaviampStatusMessage.NoDownloadedTracksLeft
            ) return@runTest assertEquals(4, fixture.effects.navigation.size, "Every other track was tried once")
        }
        error("A queue with nothing downloaded kept skipping")
    }

    @Test
    fun anOrdinaryPlaybackErrorDoesNotSkip() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()

        fixture.effects.observer!!.onStateChanged(PlaybackState.Error("Server error"))

        assertEquals("two", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(emptyList<PlaybackQueueNavigationCommand>(), fixture.effects.navigation)
    }

    @Test
    fun duplicateNativeFinishedCallbacksAdvanceTheSharedQueueOnlyOnce() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()

        fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
        fixture.effects.observer?.onStateChanged(PlaybackState.Finished)

        assertEquals("three", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(
            listOf<PlaybackQueueNavigationCommand>(PlaybackQueueNavigationCommand.Next),
            fixture.effects.navigation,
        )
    }

    @Test
    fun nativeFinishedReplaysCurrentTrackWhenRepeatTrackIsEnabled() = runTest {
        val fixture = playbackFixture(this)
        fixture.live.updateRepeatMode(RepeatMode.Track)
        fixture.controller.attachNativePlayback()

        fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
        fixture.effects.observer?.onStateChanged(PlaybackState.Finished)

        assertEquals("two", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(listOf(0.0), fixture.effects.replays)
        assertEquals(emptyList(), fixture.effects.navigation)
    }

    @Test
    fun nativeQueueEndReportsSonicProblemsWithoutSubstitution() = runTest {
        for ((mode, outcome) in listOf("empty" to app.naviamp.domain.radio.RadioBuildOutcome.Empty,
            "failed" to app.naviamp.domain.radio.RadioBuildOutcome.Failed,
            "timeout" to app.naviamp.domain.radio.RadioBuildOutcome.TimedOut)) {
            val fixture = playbackFixture(this, supportsSonicSimilarity = true)
            fixture.enableSonicAutoplay()
            fixture.moveToQueueEnd()
            val expectedQueue = fixture.live.state.value.queue
            fixture.provider.beforeSonicRequest = {
                when (mode) {
                    "failed" -> error("Unavailable Sonic backend")
                    "timeout" -> kotlinx.coroutines.delay(60_000)
                }
            }
            fixture.provider.radioTracksBySeed["five"] = listOf(playbackTrack("regular"))
            fixture.controller.attachNativePlayback()
            fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
            advanceUntilIdle()
            assertEquals(emptyList(), fixture.provider.radioRequests)
            assertEquals(expectedQueue, fixture.live.state.value.queue)
            assertEquals(emptyList(), fixture.effects.navigation)
            assertEquals(app.naviamp.domain.radio.RadioBuildDiagnostics(outcome, autoplay = true),
                fixture.store.state.value.overlays.radioNotice)
        }
    }

    @Test
    fun nativeQueueEndUsesInstantMixWithoutSonicSupportEvenWithASavedSonicPreference() = runTest {
        for (savedSonic in listOf(false, true)) {
            val fixture = playbackFixture(this, supportsSonicSimilarity = false)
            fixture.store.updateShell { it.copy(playback = it.playback.copy(settings =
                it.playback.settings.copy(sonicAutoplayEnabled = true, sonicSimilarityEnabled = savedSonic))) }
            fixture.moveToQueueEnd()
            fixture.provider.radioTracksBySeed["five"] = listOf(playbackTrack("regular"))
            fixture.controller.attachNativePlayback()
            fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
            advanceUntilIdle()
            assertEquals("regular", fixture.live.state.value.currentTrack?.id?.value)
            assertEquals(emptyList(), fixture.provider.sonicRequests)
            assertEquals(null, fixture.store.state.value.overlays.radioNotice)
        }
    }

    @Test
    fun staleOrDisabledInstantMixAutoplayCannotAppendOrRestartPlayback() = runTest {
        for (change in listOf("queue", "source", "setting", "count", "method")) {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val fixture = playbackFixture(this)
            fixture.enableSonicAutoplay()
            fixture.store.updateShell { it.copy(playback = it.playback.copy(settings = it.playback.settings.copy(sonicSimilarityEnabled = false))) }
            fixture.moveToQueueEnd()
            fixture.provider.beforeRadioRequest = { started.complete(Unit); release.await() }
            fixture.provider.radioTracksBySeed["five"] = listOf(playbackTrack("stale"))
            fixture.controller.attachNativePlayback()
            fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
            started.await()
            when (change) {
                "queue" -> fixture.live.replace(fixture.live.state.value.copy(
                    queue = PlaybackQueue(listOf(playbackTrack("replacement")), 0),
                    currentTrack = playbackTrack("replacement"), playbackState = PlaybackState.Playing))
                "source" -> fixture.store.updateShell { shell -> shell.copy(
                    connectionSettings = shell.connectionSettings.copy(currentSourceId = "other")) }
                "setting" -> fixture.store.updateShell { shell -> shell.copy(
                    playback = shell.playback.copy(settings = shell.playback.settings.copy(sonicAutoplayEnabled = false))) }
                "method" -> fixture.store.updateShell { it.copy(playback = it.playback.copy(settings = it.playback.settings.copy(sonicSimilarityEnabled = true))) }
                "count" -> fixture.store.updateShell { shell -> shell.copy(
                    playback = shell.playback.copy(settings = shell.playback.settings.copy(sonicAutoplayMinimumTracks = 20))) }
            }
            val expectedQueue = fixture.live.state.value.queue
            release.complete(Unit)
            advanceUntilIdle()
            assertEquals(expectedQueue, fixture.live.state.value.queue)
            assertEquals(emptyList(), fixture.effects.navigation)
            assertEquals(emptyList(), fixture.effects.queues)
        }
    }

    @Test
    fun nativeQueueEndAppendsSonicAutoplayTracksAndStartsTheFirstContinuation() = runTest {
        val fixture = playbackFixture(this, recreateProviderWrapper = true)
        fixture.enableSonicAutoplay()
        fixture.moveToQueueEnd()
        fixture.provider.sonicMatchesBySeed["five"] = listOf(
            SonicSimilarTrack(playbackTrack("sonic-one"), similarity = 0.9),
        )
        fixture.controller.attachNativePlayback()

        fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
        fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
        advanceUntilIdle()

        assertEquals(listOf("five", "four", "three"), fixture.provider.sonicRequests)
        assertEquals(emptyList(), fixture.provider.radioRequests)
        assertEquals(
            listOf("one", "two", "three", "four", "five", "sonic-one"),
            fixture.live.state.value.queue.tracks.map { it.id.value },
        )
        assertEquals("sonic-one", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(
            listOf<PlaybackQueueNavigationCommand>(PlaybackQueueNavigationCommand.Next),
            fixture.effects.navigation,
        )
        assertEquals(
            listOf("one", "two", "three", "four", "five", "sonic-one"),
            fixture.effects.queues.single().tracks.map { it.id.value },
        )
    }

    @Test
    fun nativeQueueEndRetainsShortSonicResultsWithoutTopUp() = runTest {
        val fixture = playbackFixture(this)
        fixture.enableSonicAutoplay()
        fixture.store.updateShell { shell -> shell.copy(playback = shell.playback.copy(settings =
            shell.playback.settings.copy(radioMinimumTracks = 10, sonicAutoplayMinimumTracks = 30))) }
        fixture.moveToQueueEnd()
        fixture.provider.sonicMatchesBySeed["five"] = listOf(SonicSimilarTrack(playbackTrack("sonic"), 0.01))
        fixture.provider.radioTracksBySeed["five"] = listOf(playbackTrack("five"), playbackTrack("sonic")) +
            (1..50).map { playbackTrack("regular-$it") }
        fixture.controller.attachNativePlayback()
        fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
        advanceUntilIdle()
        assertEquals(6, fixture.live.state.value.queue.tracks.size)
        assertEquals("sonic", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals("sonic", fixture.live.state.value.queue.tracks.last().id.value)
        assertEquals(emptyList(), fixture.provider.radioRequests)
        assertEquals(6, fixture.live.state.value.queue.tracks.map { it.id }.distinct().size)
    }

    @Test
    fun nativeQueueEndDoesNotRequestSonicTracksWhenAutoplayIsDisabled() = runTest {
        val fixture = playbackFixture(this)
        fixture.moveToQueueEnd()
        fixture.provider.sonicMatchesBySeed["five"] = listOf(
            SonicSimilarTrack(playbackTrack("sonic-one"), similarity = 0.9),
        )
        fixture.controller.attachNativePlayback()

        fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
        advanceUntilIdle()

        assertEquals(emptyList(), fixture.provider.sonicRequests)
        assertEquals(emptyList(), fixture.provider.radioRequests)
        assertEquals("five", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(emptyList(), fixture.effects.navigation)
        assertEquals(emptyList(), fixture.effects.queues)
    }

    @Test
    fun staleSonicAutoplayResultCannotReplaceAChangedQueue() = runTest {
        val requestStarted = CompletableDeferred<Unit>()
        val releaseRequest = CompletableDeferred<Unit>()
        val fixture = playbackFixture(this)
        fixture.enableSonicAutoplay()
        fixture.moveToQueueEnd()
        fixture.provider.beforeSonicRequest = {
            requestStarted.complete(Unit)
            releaseRequest.await()
        }
        fixture.provider.sonicMatchesBySeed["five"] = listOf(
            SonicSimilarTrack(playbackTrack("stale-sonic"), similarity = 0.9),
        )
        fixture.controller.attachNativePlayback()

        fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
        requestStarted.await()
        val replacementTrack = playbackTrack("replacement")
        val replacementQueue = PlaybackQueue(listOf(replacementTrack), currentIndex = 0)
        fixture.live.replace(
            fixture.live.state.value.copy(
                currentTrack = replacementTrack,
                queue = replacementQueue,
                playbackState = PlaybackState.Playing,
            ),
        )
        releaseRequest.complete(Unit)
        advanceUntilIdle()

        assertEquals(replacementQueue, fixture.live.state.value.queue)
        assertEquals("replacement", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(emptyList(), fixture.effects.navigation)
        assertEquals(emptyList(), fixture.effects.queues)
    }

    @Test
    fun nativePlaybackObservationsReportNowPlayingAndProgressThroughCore() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()

        fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
        fixture.effects.observer?.onProgressChanged(PlaybackProgress(30.0, 180.0))
        advanceUntilIdle()

        assertEquals(emptyList(), fixture.provider.nowPlayingReports)
        assertEquals(listOf("two"), fixture.sidecars.loadedTracks)
        assertEquals(
            listOf("two:starting:20.0", "two:playing:20.0"),
            fixture.provider.stateReports,
        )
    }

    @Test
    fun playbackReportsCarryTheStreamOnlyWhileItBelongsToTheCurrentTrack() = runTest {
        val fixture = playbackFixture(this)
        val previous = StreamRequest(app.naviamp.domain.TrackId("one"), app.naviamp.domain.StreamQuality.Original, playbackId = "play-1")
        val current = StreamRequest(app.naviamp.domain.TrackId("two"), app.naviamp.domain.StreamQuality.Original, playbackId = "play-2")
        fixture.controller.attachNativePlayback()

        fixture.effects.playbackStream = previous
        fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
        fixture.effects.playbackStream = current
        fixture.effects.observer?.onStateChanged(PlaybackState.Paused)
        advanceUntilIdle()

        assertEquals(listOf(null, null, current), fixture.provider.reportedStreams)
    }

    @Test
    fun localListenAccountingReceivesProgressBetweenThrottledPresenceReports() = runTest {
        var now = 0L
        val fixture = playbackFixture(this, nowEpochMillis = { now })
        val shortTrack = fixture.live.state.value.currentTrack!!.copy(durationSeconds = 30)
        fixture.live.replace(
            fixture.live.state.value.copy(
                currentTrack = shortTrack,
                progress = PlaybackProgress(0.0, 30.0),
            ),
        )
        fixture.controller.attachNativePlayback()

        fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
        now = 10_000L
        fixture.effects.observer?.onProgressChanged(PlaybackProgress(10.0, 30.0))
        now = 11_000L
        fixture.effects.observer?.onProgressChanged(PlaybackProgress(0.0, 30.0))
        now = 20_000L
        fixture.effects.observer?.onProgressChanged(PlaybackProgress(9.0, 30.0))
        advanceUntilIdle()

        assertEquals(listOf(0L), fixture.provider.listenTimestamps)
        assertEquals(3, fixture.provider.stateReports.size)
    }

    @Test
    fun rapidSkipCancelsPreviousSidecarsBeforeTheNextStreamStarts() = runTest {
        val sidecars = PlaybackTestSidecars(blockingTrackId = "two")
        val fixture = playbackFixture(this, sidecars)
        fixture.controller.attachNativePlayback()
        fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
        runCurrent()

        // Slow (Octo) stream: the engine never reports Playing for "three" before the next skip.
        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.Next))
        runCurrent()

        assertEquals(listOf("two"), sidecars.cancelledTracks)
    }

    @Test
    fun changingTracksCancelsThePreviousSidecarWork() = runTest {
        val sidecars = PlaybackTestSidecars(blockingTrackId = "two")
        val fixture = playbackFixture(this, sidecars)
        fixture.controller.attachNativePlayback()

        fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
        runCurrent()
        assertEquals(listOf("two"), sidecars.loadedTracks)

        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.Next))
        fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
        runCurrent()

        assertEquals(listOf("two", "three"), sidecars.loadedTracks)
        assertEquals(listOf("two"), sidecars.cancelledTracks)
    }

    @Test
    fun gaplessAdvanceLoadsTheNewTrackWaveformWithoutAnotherPlayingCallback() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.effects.observer?.onStateChanged(PlaybackState.Playing)
        runCurrent()

        fixture.effects.observer?.onStateChanged(PlaybackState.Finished)
        runCurrent()

        assertEquals("three", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(listOf("two", "three"), fixture.sidecars.loadedTracks)
    }

    @Test
    fun explicitUiAndNativeTransportRequestsKeepTheirRequestedMeaning() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        repeat(2) { fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.PlayCurrent)) }
        assertEquals(0, fixture.effects.pauses)
        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.Pause))
        fixture.effects.observer?.onStateChanged(PlaybackState.Paused)
        runCurrent()
        repeat(2) { fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.Pause)) }
        assertEquals(3, fixture.effects.pauses)
        assertEquals(0, fixture.effects.resumes)
        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.Resume))
        assertEquals(1, fixture.effects.resumes)
    }

    @Test
    fun connectShuffleSettingIsIdempotentAndReenablingChoosesAFreshOrder() = runTest {
        val fixture = playbackFixture(this)
        val original = fixture.live.state.value.queue
        fun shuffle(enabled: Boolean) = fixture.controller.executeConnectPlayback(
            app.naviamp.domain.connect.NaviampConnectSetShuffle(enabled),
        )

        assertTrue(shuffle(true))
        val first = fixture.live.state.value.queue
        assertTrue(first.contextUpNext() != original.contextUpNext())
        assertTrue(shuffle(true))
        assertEquals(first, fixture.live.state.value.queue)
        assertTrue(shuffle(false))
        assertEquals(original, fixture.live.state.value.queue)
        assertTrue(shuffle(false))
        assertEquals(original, fixture.live.state.value.queue)
        assertTrue(shuffle(true))
        val second = fixture.live.state.value.queue
        assertTrue(second.contextUpNext() != first.contextUpNext())
        assertEquals(original.current, second.current)
        assertEquals(original.backTo(), second.backTo())
        assertEquals(original.contextUpNext().toSet(), second.contextUpNext().toSet())
    }

    @Test
    fun transportQueueVolumeRepeatAndShuffleAreResolvedByCore() = runTest {
        val fixture = playbackFixture(this)

        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.Pause))
        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.Previous))
        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.Next))
        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.ToggleShuffle))
        fixture.controller.execute(playbackCommand(NowPlayingPlaybackAction.CycleRepeatMode))
        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Playback(
                NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.ChangeVolume, volumePercent = 42),
            ),
        )

        assertEquals(1, fixture.effects.pauses)
        assertEquals(
            listOf(PlaybackQueueNavigationCommand.RestartCurrent, PlaybackQueueNavigationCommand.Next),
            fixture.effects.navigation,
        )
        assertEquals(fixture.live.state.value.queue.current, fixture.live.state.value.currentTrack)
        assertTrue(fixture.live.state.value.shuffledUpNextSnapshot != null)
        assertEquals(RepeatMode.Queue, fixture.live.state.value.repeatMode)
        assertEquals(listOf(42), fixture.effects.volumes)
        assertEquals(42, fixture.savedSettings.single().volumePercent)
        assertEquals(42, fixture.store.state.value.shell.nowPlaying?.volumePercent)
    }

    @Test
    fun platformCapabilityCanSuppressSoftwareVolumeEvenWhenTheEngineSupportsIt() = runTest {
        val fixture = playbackFixture(this)
        fixture.store.updateShell { shell ->
            shell.copy(
                capabilities = shell.capabilities.copy(softwareVolumeControl = false),
            )
        }

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Playback(
                NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.ChangeVolume, volumePercent = 42),
            ),
        )

        assertTrue(fixture.effects.volumes.isEmpty())
        assertEquals(100, fixture.savedSettings.single().volumePercent)
        assertEquals(100, fixture.store.state.value.shell.nowPlaying?.volumePercent)
    }

    @Test
    fun seekQueueMutationsAndSaveAreCoreTransactions() = runTest {
        val fixture = playbackFixture(this)

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Playback(
                NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.Seek, seekSeconds = 33.0),
            ),
        )
        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Queue(
                NowPlayingQueueActionRequest(NowPlayingQueueAction.RemoveFromQueue, queueIndex = 4),
            ),
        )
        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Queue(
                NowPlayingQueueActionRequest(NowPlayingQueueAction.SaveQueueAsPlaylist, playlistName = "Queue Save"),
            ),
        )

        assertEquals(listOf(33.0), fixture.effects.seeks)
        assertEquals(listOf("one", "two", "three", "four"), fixture.live.state.value.queue.tracks.map { it.id.value })
        assertEquals(listOf("Queue Save:one,two,three,four"), fixture.provider.created)
        assertEquals(app.naviamp.ui.NaviampStatusMessage.QueueSaved("Queue Save"), fixture.store.state.value.shell.nowPlaying?.playlistActionStatus)

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Queue(
                NowPlayingQueueActionRequest(NowPlayingQueueAction.EmptyQueue),
            ),
        )
        assertEquals(
            listOf(fixture.live.state.value.currentTrack?.id?.value),
            fixture.live.state.value.queue.tracks.map { it.id.value },
        )
        assertEquals("two", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(PlaybackState.Playing, fixture.live.state.value.playbackState)
        assertEquals(0, fixture.effects.stops)
        assertEquals(listOf("two"), fixture.effects.queues.last().tracks.map { it.id.value })
    }

    @Test
    fun arbitraryUpcomingMoveIsAppliedAsOneCoreQueueTransaction() = runTest {
        val fixture = playbackFixture(this)

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Queue(
                NowPlayingQueueActionRequest(
                    action = NowPlayingQueueAction.MoveQueueItem,
                    queueIndex = 4,
                    destinationQueueIndex = 2,
                ),
            ),
        )

        assertEquals(
            listOf("one", "two", "five", "three", "four"),
            fixture.live.state.value.queue.tracks.map { it.id.value },
        )
        assertEquals("two", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(listOf("one", "two", "five", "three", "four"), fixture.effects.queues.single().tracks.map { it.id.value })
    }

    @Test
    fun sleepTimerStateAndPresentationAreOwnedByCore() = runTest {
        val fixture = playbackFixture(this)

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.SleepTimer(
                NowPlayingSleepTimerActionRequest(
                    NowPlayingSleepTimerAction.Select,
                    app.naviamp.domain.playback.SleepTimerRequest.DurationMinutes(10),
                ),
            ),
        )
        assertTrue(fixture.store.state.value.shell.nowPlaying?.sleepTimer?.active == true)

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.SleepTimer(
                NowPlayingSleepTimerActionRequest(NowPlayingSleepTimerAction.Cancel),
            ),
        )
        assertFalse(fixture.store.state.value.shell.nowPlaying?.sleepTimer?.active == true)

        fixture.controller.expireSleepTimer()
        assertEquals(1, fixture.effects.stops)
        assertEquals(PlaybackState.Stopped, fixture.live.state.value.playbackState)
        assertEquals(app.naviamp.ui.NaviampStatusMessage.SleepTimerStoppedPlayback, fixture.store.state.value.overlays.status?.message)
    }


    @Test
    fun durationSleepTimerFadesOverItsFinalMinutesAndPausesInSilence() = runTest {
        val fixture = playbackFixture(this, nowEpochMillis = { testScheduler.currentTime })
        fixture.controller.attachNativePlayback()
        fixture.useSleepTimerFade(3)

        fixture.selectSleepTimer(20)
        advanceTimeBy(17 * Minute)
        runCurrent()
        assertTrue(fixture.effects.fades.isEmpty())

        advanceTimeBy(90_000L)
        runCurrent()
        val halfway = fixture.effects.fades.last()
        assertTrue(halfway > 0f && halfway < 1f, "halfway level $halfway")
        assertEquals(fixture.effects.fades.sortedDescending(), fixture.effects.fades)
        // The ramp drives the engine only: Now Playing state is not republished for each step.
        val published = fixture.store.state.value
        advanceTimeBy(10_000L)
        runCurrent()
        assertSame(published, fixture.store.state.value)
        assertTrue(fixture.effects.fades.size <= 100 * 4 + 1, "steps ${fixture.effects.fades.size}")

        advanceTimeBy(80_000L)
        runCurrent()
        assertEquals(0f, fixture.effects.fades.last())
        assertEquals(1, fixture.effects.pauses)
        assertEquals(0, fixture.effects.stops)
        assertFalse(fixture.store.state.value.shell.nowPlaying?.sleepTimer?.active == true)
        assertTrue(fixture.effects.volumes.isEmpty())
        assertTrue(fixture.savedSettings.isEmpty())

        fixture.effects.observer!!.onStateChanged(PlaybackState.Paused)
        assertEquals(0f, fixture.effects.fades.last())
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        assertEquals(1f, fixture.effects.fades.last())
    }

    @Test
    fun pausingDuringTheFadeFreezesTheLevelAndTheDeadline() = runTest {
        val fixture = playbackFixture(this, nowEpochMillis = { testScheduler.currentTime })
        fixture.controller.attachNativePlayback()
        fixture.useSleepTimerFade(3)
        fixture.selectSleepTimer(20)
        advanceTimeBy(18 * Minute + 30_000L)
        runCurrent()

        fixture.effects.observer!!.onStateChanged(PlaybackState.Paused)
        val frozen = fixture.effects.fades.last()
        val steps = fixture.effects.fades.size
        advanceTimeBy(30 * Minute)
        runCurrent()
        assertEquals(steps, fixture.effects.fades.size)
        assertEquals(0, fixture.effects.pauses)

        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        runCurrent()
        assertEquals(frozen, fixture.effects.fades.last(), 0.01f)
        advanceTimeBy(89_000L)
        runCurrent()
        assertEquals(0, fixture.effects.pauses)
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, fixture.effects.pauses)
        assertEquals(0f, fixture.effects.fades.last())
    }

    @Test
    fun cancellingOrExtendingDuringTheFadeRestoresTheVolumeImmediately() = runTest {
        val fixture = playbackFixture(this, nowEpochMillis = { testScheduler.currentTime })
        fixture.controller.attachNativePlayback()
        fixture.useSleepTimerFade(3)
        fixture.selectSleepTimer(20)
        advanceTimeBy(19 * Minute)
        runCurrent()
        assertTrue(fixture.effects.fades.last() < 1f)

        fixture.selectSleepTimer(20)
        assertEquals(1f, fixture.effects.fades.last())
        advanceTimeBy(17 * Minute + 30_000L)
        runCurrent()
        assertTrue(fixture.effects.fades.last() < 1f)
        assertEquals(0, fixture.effects.pauses)

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.SleepTimer(NowPlayingSleepTimerActionRequest(NowPlayingSleepTimerAction.Cancel)),
        )
        assertEquals(1f, fixture.effects.fades.last())
        advanceTimeBy(10 * Minute)
        runCurrent()
        assertEquals(1f, fixture.effects.fades.last())
        assertEquals(0, fixture.effects.pauses)
    }

    @Test
    fun changingTheVolumeDuringTheFadeKeepsTheTimerAtFullVolume() = runTest {
        val fixture = playbackFixture(this, nowEpochMillis = { testScheduler.currentTime })
        fixture.controller.attachNativePlayback()
        fixture.useSleepTimerFade(5)
        fixture.selectSleepTimer(10)
        advanceTimeBy(6 * Minute)
        runCurrent()
        assertTrue(fixture.effects.fades.last() < 1f)

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Playback(
                NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.ChangeVolume, volumePercent = 70),
            ),
        )
        assertEquals(1f, fixture.effects.fades.last())
        advanceTimeBy(4 * Minute - 1_000L)
        runCurrent()
        assertEquals(1f, fixture.effects.fades.last())
        assertEquals(0, fixture.effects.pauses)
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, fixture.effects.pauses)
    }

    @Test
    fun changingTheVolumeAfterAFadedEndingRestoresTheLevelWhilePaused() = runTest {
        val fixture = playbackFixture(this, nowEpochMillis = { testScheduler.currentTime })
        fixture.controller.attachNativePlayback()
        fixture.useSleepTimerFade(1)
        fixture.selectSleepTimer(1)
        advanceTimeBy(Minute + 1L)
        runCurrent()
        fixture.effects.observer!!.onStateChanged(PlaybackState.Paused)
        assertEquals(0f, fixture.effects.fades.last())

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Playback(
                NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.ChangeVolume, volumePercent = 40),
            ),
        )

        assertEquals(1f, fixture.effects.fades.last())
        assertEquals(40, fixture.savedSettings.last().volumePercent)
    }

    @Test
    fun sleepTimerWithoutFadeStopsAtTheDeadlineAtFullVolume() = runTest {
        val fixture = playbackFixture(this, nowEpochMillis = { testScheduler.currentTime })
        fixture.controller.attachNativePlayback()
        fixture.selectSleepTimer(20)

        advanceTimeBy(20 * Minute - 1L)
        runCurrent()
        assertEquals(0, fixture.effects.stops)
        advanceTimeBy(2L)
        runCurrent()
        assertEquals(1, fixture.effects.stops)
        assertEquals(0, fixture.effects.pauses)
        assertTrue(fixture.effects.fades.isEmpty())
        assertEquals(PlaybackState.Stopped, fixture.live.state.value.playbackState)
        assertEquals(app.naviamp.ui.NaviampStatusMessage.SleepTimerStoppedPlayback, fixture.store.state.value.overlays.status?.message)
    }


    @Test
    fun albumEndTimerOnANonGaplessAlbumAdvancesWithinTheAlbumAndEndsAfterItsLastTrack() = runTest {
        val fixture = albumFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.selectEndTimer(app.naviamp.domain.playback.SleepTimerRequest.AlbumEnd)
        assertEquals(false, fixture.effects.stopAfterCurrent.lastOrNull() ?: false)

        fixture.effects.observer!!.onStateChanged(PlaybackState.Finished)
        assertEquals(listOf<PlaybackQueueNavigationCommand>(PlaybackQueueNavigationCommand.Next), fixture.effects.navigation)
        assertEquals("a2", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(true, fixture.effects.stopAfterCurrent.last())
        fixture.effects.observer!!.onStateChanged(PlaybackState.Loading)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)

        fixture.effects.observer!!.onStateChanged(PlaybackState.Finished)
        assertEquals(1, fixture.effects.navigation.size)
        assertEquals("a2", fixture.live.state.value.currentTrack?.id?.value)
        assertFalse(fixture.store.state.value.shell.nowPlaying?.sleepTimer?.active == true)
        assertEquals(false, fixture.effects.stopAfterCurrent.last())
        assertEquals(app.naviamp.ui.NaviampStatusMessage.SleepTimerStoppedPlayback, fixture.store.state.value.overlays.status?.message)
        assertTrue(fixture.effects.fades.isEmpty())
    }

    @Test
    fun gaplessAndCrossfadeEnginesAreToldNotToStartTheNextAlbumBeforeTheTimerEnds() = runTest {
        val fixture = albumFixture(this, currentIndex = 1)
        fixture.controller.attachNativePlayback()

        fixture.selectEndTimer(app.naviamp.domain.playback.SleepTimerRequest.AlbumEnd)

        // The engine never prepares b1, so neither a gapless join nor a crossfade can begin.
        assertEquals(listOf(true), fixture.effects.stopAfterCurrent)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Finished)
        assertTrue(fixture.effects.navigation.isEmpty())
        assertEquals(listOf(true, false), fixture.effects.stopAfterCurrent)
    }

    @Test
    fun trackEndTimerFollowsSkipsAndEndsWhenTheCurrentTrackFinishes() = runTest {
        val fixture = albumFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.selectEndTimer(app.naviamp.domain.playback.SleepTimerRequest.TrackEnd)
        assertEquals(listOf(true), fixture.effects.stopAfterCurrent)

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.Playback(NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.Next)),
        )
        assertEquals("a2", fixture.live.state.value.currentTrack?.id?.value)
        assertTrue(fixture.store.state.value.shell.nowPlaying?.sleepTimer?.active == true)
        assertEquals(0, fixture.effects.stops)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)

        fixture.effects.observer!!.onStateChanged(PlaybackState.Finished)
        assertEquals(listOf<PlaybackQueueNavigationCommand>(PlaybackQueueNavigationCommand.Next), fixture.effects.navigation)
        assertEquals("a2", fixture.live.state.value.currentTrack?.id?.value)
        assertFalse(fixture.store.state.value.shell.nowPlaying?.sleepTimer?.active == true)
    }

    @Test
    fun queueEndTimerEndsAfterTheLastTrackWithoutRepeatingOrAutoplay() = runTest {
        val fixture = albumFixture(this)
        fixture.enableSonicAutoplay()
        fixture.live.updateRepeatMode(RepeatMode.Queue)
        fixture.controller.attachNativePlayback()
        fixture.selectEndTimer(app.naviamp.domain.playback.SleepTimerRequest.QueueEnd)

        fixture.effects.observer!!.onStateChanged(PlaybackState.Finished)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Finished)
        assertEquals("b1", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(true, fixture.effects.stopAfterCurrent.last())
        fixture.effects.observer!!.onStateChanged(PlaybackState.Playing)

        fixture.effects.observer!!.onStateChanged(PlaybackState.Finished)
        advanceUntilIdle()
        assertEquals(2, fixture.effects.navigation.size)
        assertEquals("b1", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(3, fixture.live.state.value.queue.tracks.size)
        assertFalse(fixture.store.state.value.shell.nowPlaying?.sleepTimer?.active == true)
    }

    @Test
    fun cancellingAnEndOfTrackTimerLetsPlaybackContinue() = runTest {
        val fixture = albumFixture(this, currentIndex = 1)
        fixture.controller.attachNativePlayback()
        fixture.selectEndTimer(app.naviamp.domain.playback.SleepTimerRequest.AlbumEnd)

        fixture.controller.execute(
            NaviampCoreCommand.NowPlaying.SleepTimer(NowPlayingSleepTimerActionRequest(NowPlayingSleepTimerAction.Cancel)),
        )
        assertEquals(listOf(true, false), fixture.effects.stopAfterCurrent)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Finished)

        assertEquals(listOf<PlaybackQueueNavigationCommand>(PlaybackQueueNavigationCommand.Next), fixture.effects.navigation)
        assertEquals("b1", fixture.live.state.value.currentTrack?.id?.value)
    }

    @Test
    fun databaseResetStopsPlaybackAndRemovesTheQueueAndPersistedSession() = runTest {
        val fixture = playbackFixture(this)
        fixture.sessionRepository.sessions["source"] = PlaybackSessionSettings.fromTracks(
            fixture.live.state.value.queue.tracks,
            currentIndex = 1,
        )

        fixture.controller.resetAfterDatabaseClear()

        assertEquals(1, fixture.effects.stops)
        assertEquals(PlaybackState.Stopped, fixture.live.state.value.playbackState)
        assertEquals(null, fixture.live.state.value.currentTrack)
        assertTrue(fixture.live.state.value.queue.tracks.isEmpty())
        assertEquals(null, fixture.sessionRepository.sessions["source"])
        assertTrue(fixture.store.state.value.shell.nowPlaying?.upNext.orEmpty().isEmpty())
    }

    @Test
    fun sourceSwitchDiscardsOldPlaybackAndRestoresOnlyTheNewSourcesSession() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.sessionRepository.sessions["source"] = PlaybackSessionSettings.fromTracks(
            fixture.live.state.value.queue.tracks,
            currentIndex = 1,
        )

        fixture.controller.resetForSourceChange("source", "source-two")

        assertEquals(PlaybackState.Stopped, fixture.live.state.value.playbackState)
        assertEquals(null, fixture.live.state.value.currentTrack)
        assertTrue(fixture.live.state.value.queue.tracks.isEmpty())
        assertEquals(null, fixture.sessionRepository.sessions["source"])
        assertEquals(null, fixture.sessionRepository.sessions["source-two"])

        val restoredTracks = listOf(playbackTrack("new-one"), playbackTrack("new-two"))
        fixture.sessionRepository.sessions["source-two"] = PlaybackSessionSettings.fromTracks(
            restoredTracks,
            currentIndex = 0,
        )
        fixture.selectSource("source-two")
        fixture.controller.restoreSession("source-two")

        assertEquals("new-one", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(restoredTracks, fixture.live.state.value.queue.tracks)
    }

    @Test
    fun playbackGoesOnWhileItsSessionCannotBeWritten() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        val busy = CompletableDeferred<Unit>().also { fixture.sessionRepository.writeIsBusy = it }

        fixture.effects.observer!!.onProgressChanged(PlaybackProgress(30.0, 180.0))
        fixture.effects.observer!!.onStateChanged(PlaybackState.Finished)

        assertEquals("three", fixture.live.state.value.currentTrack?.id?.value)
        assertEquals(listOf<PlaybackQueueNavigationCommand>(PlaybackQueueNavigationCommand.Next), fixture.effects.navigation)
        fixture.effects.observer!!.onStateChanged(PlaybackState.Paused)
        assertEquals(0, fixture.sessionRepository.saveCount)
        busy.complete(Unit)
        assertEquals("three", fixture.sessionRepository.sessions["source"]?.currentTrack()?.id?.value)
    }

    @Test
    fun aRestoreThatWasOvertakenChangesNothing() = runTest {
        val playing = listOf(playbackTrack("playing"))
        val overtakings = listOf<suspend (PlaybackFixture) -> Unit>(
            { it.selectSource("source-three") },
            { it.live.replace(it.live.state.value.copy(currentTrack = playing[0], queue = PlaybackQueue(playing, 0))) },
        )
        for (overtake in overtakings) {
            val fixture = playbackFixture(this)
            fixture.controller.attachNativePlayback()
            fixture.controller.resetForSourceChange("source", "source-two")
            fixture.selectSource("source-two")
            fixture.sessionRepository.sessions["source-two"] =
                PlaybackSessionSettings.fromTracks(listOf(playbackTrack("saved")), currentIndex = 0)?.copy(nowPlayingOpen = true)
            val read = CompletableDeferred<Unit>().also { fixture.sessionRepository.readIsBusy = it }
            val opensNowPlaying = async { fixture.controller.restoreSession("source-two") }
            runCurrent()

            overtake(fixture)
            val before = fixture.live.state.value
            val queues = fixture.effects.queues.size
            read.complete(Unit)

            assertFalse(opensNowPlaying.await())
            assertEquals(before, fixture.live.state.value)
            assertEquals(queues, fixture.effects.queues.size)
            assertEquals(0, fixture.effects.starts)
        }
    }

    /** Otherwise nothing of what plays next would be saved until the app starts again. */
    @Test
    fun whatPlaysAfterACancelledRestoreIsSaved() = runTest {
        val fixture = playbackFixture(this)
        fixture.controller.attachNativePlayback()
        fixture.controller.resetForSourceChange("source", "source-two")
        fixture.selectSource("source-two")
        val read = CompletableDeferred<Unit>().also { fixture.sessionRepository.readIsBusy = it }
        val restore = launch { fixture.controller.restoreSession("source-two") }
        runCurrent()
        restore.cancel()
        runCurrent()
        read.complete(Unit)

        val tracks = listOf(playbackTrack("next"))
        fixture.live.replace(fixture.live.state.value.copy(currentTrack = tracks[0], queue = PlaybackQueue(tracks, 0)))

        assertEquals("next", fixture.sessionRepository.sessions["source-two"]?.currentTrack()?.id?.value)
    }
}

private data class PlaybackFixture(
    val store: NaviampCoreStateStore,
    val provider: PlaybackTestProvider,
    val live: NaviampLivePlaybackController,
    val effects: PlaybackTestEffects,
    val sidecars: PlaybackTestSidecars,
    val sessionRepository: RecordingPlaybackSessionRepository,
    val controller: NaviampCorePlaybackController,
    val savedSettings: List<PlaybackSettings>,
)

private fun playbackFixture(
    scope: kotlinx.coroutines.CoroutineScope,
    sidecars: PlaybackTestSidecars = PlaybackTestSidecars(),
    supportsSonicSimilarity: Boolean = true,
    recreateProviderWrapper: Boolean = false,
    nowEpochMillis: () -> Long = { 10_000L },
    onTrackPlayed: (String, Track, Long) -> Unit = { _, _, _ -> },
): PlaybackFixture {
    val tracks = listOf(
        playbackTrack("one"),
        playbackTrack("two"),
        playbackTrack("three"),
        playbackTrack("four"),
        playbackTrack("five"),
    )
    val provider = PlaybackTestProvider(supportsSonicSimilarity)
    val providerSource = NaviampCoreMediaProviderSource {
        if (recreateProviderWrapper) {
            object : MediaProvider by provider {}
        } else {
            provider
        }
    }
    val store = NaviampCoreStateStore().also { stateStore ->
        stateStore.updateShell { shell ->
            shell.copy(connectionSettings = shell.connectionSettings.copy(currentSourceId = "source"))
        }
    }
    val live = NaviampLivePlaybackController(
        NaviampLivePlaybackState(
            currentTrack = tracks[1],
            queue = PlaybackQueue(tracks, currentIndex = 1),
            progress = PlaybackProgress(20.0, 180.0),
            playbackState = PlaybackState.Playing,
        ),
    )
    val queue = NaviampPlaybackQueueCoordinator(live)
    val effects = PlaybackTestEffects()
    val presenter = NaviampCoreNowPlayingPresenter(store, providerSource, live, queue, effects, sidecars)
    val saved = mutableListOf<PlaybackSettings>()
    val sessionRepository = RecordingPlaybackSessionRepository()
    val controller = NaviampCorePlaybackController(
        scope = scope,
        stateStore = store,
        providerSource = providerSource,
        playback = live,
        queue = queue,
        effects = effects,
        settings = NaviampCorePlaybackSettingsPort { settings, _ ->
            saved += settings
            settings
        },
        sidecars = sidecars,
        sessions = NaviampPlaybackSessionController(sessionRepository, sessionWrites),
        presenter = presenter,
        nowEpochMillis = nowEpochMillis,
        onTrackPlayed = onTrackPlayed,
    )
    presenter.publish()
    return PlaybackFixture(store, provider, live, effects, sidecars, sessionRepository, controller, saved)
}

/** Writes at once, unless the repository makes them wait. */
private val sessionWrites = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)

private const val Minute = 60_000L

private fun albumFixture(scope: kotlinx.coroutines.CoroutineScope, currentIndex: Int = 0): PlaybackFixture {
    val fixture = playbackFixture(scope)
    val tracks = listOf(
        playbackTrack("a1").copy(albumId = AlbumId("a")),
        playbackTrack("a2").copy(albumId = AlbumId("a")),
        playbackTrack("b1").copy(albumId = AlbumId("b")),
    )
    val queue = PlaybackQueue(tracks, currentIndex)
    fixture.live.replace(fixture.live.state.value.copy(currentTrack = queue.current, queue = queue))
    return fixture
}

private fun PlaybackFixture.selectSource(sourceId: String) = store.updateShell { shell ->
    shell.copy(connectionSettings = shell.connectionSettings.copy(currentSourceId = sourceId))
}

private suspend fun PlaybackFixture.selectEndTimer(request: app.naviamp.domain.playback.SleepTimerRequest) {
    controller.execute(
        NaviampCoreCommand.NowPlaying.SleepTimer(
            NowPlayingSleepTimerActionRequest(NowPlayingSleepTimerAction.Select, request),
        ),
    )
}

private suspend fun PlaybackFixture.selectSleepTimer(minutes: Int) {
    controller.execute(
        NaviampCoreCommand.NowPlaying.SleepTimer(
            NowPlayingSleepTimerActionRequest(
                NowPlayingSleepTimerAction.Select,
                app.naviamp.domain.playback.SleepTimerRequest.DurationMinutes(minutes),
            ),
        ),
    )
}

private fun PlaybackFixture.useSleepTimerFade(minutes: Int) {
    store.updateShell { shell ->
        shell.copy(playback = shell.playback.copy(settings = shell.playback.settings.copy(sleepTimerFadeMinutes = minutes)))
    }
}

private fun PlaybackFixture.enableSonicAutoplay() {
    store.updateShell { shell ->
        shell.copy(
            playback = shell.playback.copy(
                settings = shell.playback.settings.copy(sonicAutoplayEnabled = true, sonicSimilarityEnabled = true, sonicSimilarityPreferenceConfigured = true),
            ),
        )
    }
}

private fun PlaybackFixture.moveToQueueEnd() {
    val currentQueue = live.state.value.queue
    val endingQueue = currentQueue.copy(
        currentIndex = currentQueue.tracks.lastIndex,
        playNextCount = 0,
    )
    live.replace(
        live.state.value.copy(
            currentTrack = endingQueue.current,
            queue = endingQueue,
            playbackState = PlaybackState.Playing,
        ),
    )
}

private class PlaybackTestEffects : NaviampCorePlaybackEffectPort {
    override val capabilities = NaviampCorePlaybackCapabilities(supportsVisualizer = true)
    override val playbackSource = PlaybackSource.ProviderStream
    override var playbackStream: StreamRequest? = null
    var pauses = 0
    var resumes = 0
    var starts = 0
    var startSucceeds = true
    var stops = 0
    val seeks = mutableListOf<Double>()
    val replays = mutableListOf<Double>()
    val volumes = mutableListOf<Int>()
    val fades = mutableListOf<Float>()
    val stopAfterCurrent = mutableListOf<Boolean>()
    val navigation = mutableListOf<PlaybackQueueNavigationCommand>()
    val queues = mutableListOf<PlaybackQueue>()
    var restoredStartPositionSeconds: Double? = null
    var observer: NaviampCorePlaybackObserver? = null

    override fun attach(observer: NaviampCorePlaybackObserver) {
        this.observer = observer
    }

    override fun pause() { pauses += 1 }
    override fun resume() { resumes += 1 }
    override fun startOrRestore(): Boolean { starts += 1; return startSucceeds }
    override fun seek(positionSeconds: Double) { seeks += positionSeconds }
    override fun replayCurrent(positionSeconds: Double) { replays += positionSeconds }
    override fun setVolume(percent: Int) { volumes += percent }
    override fun setOutputFadeFactor(factor: Float) { fades += factor }
    override fun setStopAfterCurrent(enabled: Boolean) { stopAfterCurrent += enabled }
    override fun stop() { stops += 1 }
    override fun applyQueue(queue: PlaybackQueue, clearPreparedNext: Boolean) { queues += queue }
    override fun restoreQueue(queue: PlaybackQueue, startPositionSeconds: Double?) {
        queues += queue
        restoredStartPositionSeconds = startPositionSeconds
    }
    override fun applyNavigation(command: PlaybackQueueNavigationCommand) { navigation += command }
    override fun applyRepeatMode(mode: RepeatMode) = Unit
    override fun playQueueSelection(queue: PlaybackQueue, index: Int) = Unit
}

private class RecordingPlaybackSessionRepository : PlaybackSessionRepository {
    val sessions = mutableMapOf<String?, PlaybackSessionSettings?>()
    var saveCount = 0

    /** Reads and writes wait until they are completed. */
    var readIsBusy: CompletableDeferred<Unit>? = null
    var writeIsBusy: CompletableDeferred<Unit>? = null

    override suspend fun loadPlaybackSession(sourceId: String?): PlaybackSessionSettings? {
        readIsBusy?.await()
        return sessions[sourceId]
    }

    override suspend fun savePlaybackSession(session: PlaybackSessionSettings?, sourceId: String?) {
        writeIsBusy?.await()
        saveCount += 1
        sessions[sourceId] = session
    }
}

private class PlaybackTestSidecars(
    private val blockingTrackId: String? = null,
    private val beforeLoad: suspend (Track) -> Unit = {},
) : NaviampCoreNowPlayingSidecarPort {
    val loadedTracks = mutableListOf<String>()
    val cancelledTracks = mutableListOf<String>()
    private var streamMetadata = PlaybackStreamMetadata()
    override fun snapshot() = NaviampCoreNowPlayingSidecars(streamMetadata = streamMetadata)
    override fun updateStreamMetadata(metadata: PlaybackStreamMetadata) {
        streamMetadata = metadata
    }
    override suspend fun loadForTrack(track: Track) {
        // Like the production sidecars, a track load starts from empty sidecars.
        streamMetadata = PlaybackStreamMetadata()
        loadedTracks += track.id.value
        beforeLoad(track)
        if (track.id.value == blockingTrackId) {
            try {
                awaitCancellation()
            } finally {
                cancelledTracks += track.id.value
            }
        }
    }
    override suspend fun loadLyrics(track: Track) = Unit
    override suspend fun changeLyricsOffset(track: Track, offsetMillis: Int) = Unit
}

private class PlaybackTestProvider(
    supportsSonicSimilarity: Boolean = true,
) : MediaProvider {
    override val id = ProviderId("playback")
    override val displayName = "Playback"
    override val capabilities = ProviderCapabilities(
        supportsStreamingTranscode = false,
        supportsDownloadTranscode = false,
        supportsArtistRadio = true,
        supportsAlbumRadio = true,
        supportsTrackRadio = true,
        supportsPlayReporting = true,
        supportsPlaybackTimeline = true,
        supportsListenSubmission = true,
        supportsSonicSimilarity = supportsSonicSimilarity,
    )
    val created = mutableListOf<String>()
    val nowPlayingReports = mutableListOf<String>()
    val stateReports = mutableListOf<String>()
    val reportedStreams = mutableListOf<StreamRequest?>()
    val listenTimestamps = mutableListOf<Long>()
    val sonicRequests = mutableListOf<String>()
    val sonicMatchesBySeed = mutableMapOf<String, List<SonicSimilarTrack>>()
    val radioRequests = mutableListOf<String>()
    val radioTracksBySeed = mutableMapOf<String, List<Track>>()
    val unavailableTrackIds = mutableSetOf<String>()
    var beforeSonicRequest: suspend () -> Unit = {}
    var beforeRadioRequest: suspend () -> Unit = {}
    override suspend fun validateConnection() = ConnectionValidation(null, null)
    override suspend fun recentlyAddedAlbums(limit: Int) = emptyList<Album>()
    override suspend fun album(albumId: AlbumId): AlbumDetails = error("Not used")
    override suspend fun artist(artistId: ArtistId): ArtistDetails = error("Not used")
    override suspend fun artists(limit: Int) = emptyList<Artist>()
    override suspend fun tracks(limit: Int) = emptyList<Track>()
    override suspend fun track(trackId: TrackId) =
        playbackTrack(trackId.value).takeUnless { trackId.value in unavailableTrackIds }
    override suspend fun search(query: String, limit: Int) = MediaSearchResults()
    override suspend fun sonicSimilarTrackMatches(trackId: TrackId, count: Int): List<SonicSimilarTrack> {
        sonicRequests += trackId.value
        beforeSonicRequest()
        return sonicMatchesBySeed[trackId.value].orEmpty().take(count)
    }
    override suspend fun trackRadio(trackId: TrackId, count: Int): List<Track> {
        radioRequests += trackId.value
        beforeRadioRequest()
        return radioTracksBySeed[trackId.value].orEmpty().take(count)
    }
    override suspend fun createPlaylist(name: String, trackIds: List<TrackId>): Playlist {
        created += "$name:${trackIds.joinToString(",") { it.value }}"
        return Playlist("created", name, trackIds.size)
    }
    override suspend fun reportNowPlaying(trackId: TrackId) {
        nowPlayingReports += trackId.value
    }
    override suspend fun reportPlaybackState(
        trackId: TrackId,
        state: PlaybackReportState,
        positionSeconds: Double?,
        stream: StreamRequest?,
    ) {
        reportedStreams += stream
        stateReports += "${trackId.value}:${state.providerValue}:$positionSeconds"
    }
    override suspend fun submitListen(trackId: TrackId, startedAtEpochMillis: Long) {
        listenTimestamps += startedAtEpochMillis
    }
    override suspend fun streamUrl(request: StreamRequest) = "https://stream.example"
    override fun coverArtUrl(coverArtId: String) = "https://art.example/$coverArtId"
}

private fun playbackCommand(action: NowPlayingPlaybackAction) =
    NaviampCoreCommand.NowPlaying.Playback(NowPlayingPlaybackActionRequest(action))

private fun playbackTrack(id: String) = Track(
    id = TrackId(id),
    title = id,
    artistName = "Artist",
    albumTitle = "Album",
    durationSeconds = 180,
    coverArtId = id,
    audioInfo = null,
    replayGain = null,
)
