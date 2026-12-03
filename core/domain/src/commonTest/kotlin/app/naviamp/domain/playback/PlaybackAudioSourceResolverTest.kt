package app.naviamp.domain.playback

import app.naviamp.domain.AudioCodec
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.settings.DownloadedTrackPlayback
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class PlaybackAudioSourceResolverTest {
    @Test fun discoveryPreviewsNeverConsultOwnedOrCachedAudio() = runTest {
        val plan = resolvePlaybackAudioSource("source", track("discovery-preview:42"), StreamQuality.Original, true,
            downloadedAudio = { _, _, _ -> error("Must not read downloads") },
            cachedAudio = { _, _, _ -> error("Must not read cache") },
            cachedAudioForTrack = { _, _ -> error("Must not read fallback cache") })
        assertNull(plan.localAudio)
        assertNull(plan.fallbackLocalAudio)
        assertEquals(PlaybackSource.ProviderStream, plan.source)
    }

    @Test
    fun unadvertisedStreamOffsetUsesEngineSeeking() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source", track = track("one"), quality = StreamQuality.Transcoded(AudioCodec.Mp3, 128),
            audioCachingEnabled = false, startPositionSeconds = 45.0,
            downloadedAudio = { _, _, _ -> null }, cachedAudio = { _, _, _ -> null },
        )
        val fallback = plan.withAudioStreamOffsetSupport(false)
        assertNull(fallback.target.providerStreamRequest.startPositionSeconds)
        assertEquals(45.0, fallback.target.engineStartPositionSeconds)
        assertEquals(plan, plan.withAudioStreamOffsetSupport(true))
    }

    @Test
    fun expectedOriginalFileKeepsTheRequestedFormatAndSeeksLocally() = runTest {
        val requested = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
        val plan = resolvePlaybackAudioSource(
            sourceId = "source", track = track("one"), quality = requested,
            audioCachingEnabled = false, startPositionSeconds = 45.0,
            downloadedAudio = { _, _, _ -> null }, cachedAudio = { _, _, _ -> null },
        )
        assertEquals(45.0, plan.target.providerStreamRequest.startPositionSeconds)

        val expected = plan.withExpectedOriginalFile(true).withAudioStreamOffsetSupport(true)

        // The wire request keeps its format and bit rate, so server-side player limits still apply.
        assertEquals(requested, expected.target.providerStreamRequest.quality)
        assertTrue(expected.target.providerStreamRequest.expectsOriginalFile)
        assertTrue(expected.target.providerStreamRequest.requestsOriginalFile)
        assertNull(expected.target.providerStreamRequest.startPositionSeconds)
        assertEquals(45.0, expected.target.engineStartPositionSeconds)
        assertEquals(plan, plan.withExpectedOriginalFile(false))
    }

    @Test
    fun aTranscodingResponseReturnsTheOffsetToTheServer() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source", track = track("one"), quality = StreamQuality.Transcoded(AudioCodec.Mp3, 320),
            audioCachingEnabled = false, startPositionSeconds = 45.0,
            downloadedAudio = { _, _, _ -> null }, cachedAudio = { _, _, _ -> null },
        )
        val expected = plan.withExpectedOriginalFile(true)

        assertEquals(plan, expected.withServerTranscoding(offsetSupported = true))
        val withoutOffset = expected.withServerTranscoding(offsetSupported = false)
        assertFalse(withoutOffset.target.providerStreamRequest.expectsOriginalFile)
        assertNull(withoutOffset.target.providerStreamRequest.startPositionSeconds)
        assertEquals(45.0, withoutOffset.target.engineStartPositionSeconds)
    }

    @Test
    fun aConfirmedOriginalFileShowsTheFilesOwnQuality() = runTest {
        val requested = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
        val plan = resolvePlaybackAudioSource(
            sourceId = "source", track = track("one"), quality = requested,
            audioCachingEnabled = false,
            downloadedAudio = { _, _, _ -> null }, cachedAudio = { _, _, _ -> null },
        )
        val expected = plan.withExpectedOriginalFile(true)

        assertEquals(StreamQuality.Original, expected.playingQuality(originalFileConfirmed = true))
        // Unconfirmed, or never predicted, the requested transcode is what the badge shows.
        assertEquals(requested, expected.playingQuality(originalFileConfirmed = false))
        assertEquals(requested, plan.playingQuality(originalFileConfirmed = true))
        assertEquals(requested, expected.withServerTranscoding(true).playingQuality(originalFileConfirmed = true))
    }

    @Test
    fun aLocalCopyShowsTheOriginalOnlyWhenTheServerConfirmedIt() = runTest {
        val requested = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
        for (confirmed in listOf(true, false)) {
            val plan = resolvePlaybackAudioSource(
                sourceId = "source", track = track("one"), quality = requested, audioCachingEnabled = true,
                downloadedAudio = { _, _, _ -> null },
                cachedAudio = { _, _, _ -> localAudio("cached").copy(quality = requested, isOriginalFile = confirmed) },
            )
            assertEquals(if (confirmed) StreamQuality.Original else requested, plan.playingQuality(originalFileConfirmed = false))
        }
    }

    @Test
    fun theOriginalSizeCanConfirmAnUnflaggedCopyOrAPredictedStream() = runTest {
        val requested = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
        suspend fun planWith(local: PlaybackLocalAudio?) = resolvePlaybackAudioSource(
            sourceId = "source", track = track("one"), quality = requested, audioCachingEnabled = true,
            downloadedAudio = { _, _, _ -> null }, cachedAudio = { _, _, _ -> local },
        )
        // A copy saved before the flag existed: its file size is compared with the original size.
        val unflagged = planWith(localAudio("cached").copy(sizeBytes = 1_000, quality = requested))
        assertEquals(1_000, unflagged.originalFileCandidateLength(streamLengthBytes = 5))
        assertEquals(StreamQuality.Original, unflagged.playingQuality(originalFileConfirmed = true))
        // An already confirmed copy, or one saved at original quality, needs no comparison.
        assertNull(planWith(localAudio("cached").copy(sizeBytes = 1_000, quality = requested, isOriginalFile = true))
            .originalFileCandidateLength(null))
        val originalCopy = planWith(localAudio("cached").copy(sizeBytes = 1_000, quality = StreamQuality.Original))
        assertNull(originalCopy.originalFileCandidateLength(null))
        // A stream counts only when the provider predicted the original file.
        val stream = planWith(null)
        assertNull(stream.originalFileCandidateLength(1_000))
        assertEquals(1_000, stream.withExpectedOriginalFile(true).originalFileCandidateLength(1_000))
    }

    @Test
    fun expectedOriginalFileLeavesLocalAudioAlone() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source", track = track("one"), quality = StreamQuality.Transcoded(AudioCodec.Mp3, 320),
            audioCachingEnabled = true,
            downloadedAudio = { _, _, _ -> localAudio("downloaded") }, cachedAudio = { _, _, _ -> null },
        )
        assertEquals(plan, plan.withExpectedOriginalFile(true))
    }

    @Test
    fun downloadedAudioWinsOverCachedAudio() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = true,
            downloadedAudio = { _, _, _ -> localAudio("downloaded") },
            cachedAudio = { _, _, _ -> localAudio("cached") },
        )

        assertEquals(localAudio("downloaded"), plan.localAudio)
        assertEquals(PlaybackSource.DownloadedFile, plan.source)
        assertEquals(true, plan.hasLocalAudio)
    }

    @Test
    fun repositoryOverloadUsesDownloadedAudioFirst() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = true,
            audioAssets = fakeAudioAssets(downloaded = "downloaded", cached = "cached"),
        )

        assertEquals(localAudio("downloaded"), plan.localAudio)
        assertEquals(PlaybackSource.DownloadedFile, plan.source)
    }

    @Test
    fun preferServerKeepsDownloadAsFallback() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = false,
            audioAssets = fakeAudioAssets(downloadedForTrack = "downloaded-opus"),
            downloadedTrackPlayback = DownloadedTrackPlayback.PreferServer,
        )

        assertNull(plan.localAudio)
        assertEquals(localAudio("downloaded-opus"), plan.fallbackLocalAudio)
        assertEquals(PlaybackSource.ProviderStreamCacheDisabled, plan.source)
        assertEquals("file:///tmp/downloaded-opus", plan.fallbackPlaybackUrl())
    }

    @Test
    fun preferServerUsesDownloadWhenProviderUrlCannotBeCreated() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = false,
            audioAssets = fakeAudioAssets(downloadedForTrack = "downloaded-opus"),
            downloadedTrackPlayback = DownloadedTrackPlayback.PreferServer,
        )

        val url = plan.playbackStreamUrl { error("Server unavailable") }

        assertEquals("file:///tmp/downloaded-opus", url)
    }

    @Test
    fun playbackFailureSwitchesToDownloadOnceAndKeepsPosition() {
        val request = PlaybackRequest(
            url = "https://server/stream",
            fallbackUrl = "file:///tmp/downloaded-opus",
            startPositionSeconds = 2.0,
        )

        val fallback = request.downloadFallbackRequest(positionSeconds = 18.5)

        assertEquals("file:///tmp/downloaded-opus", fallback?.url)
        assertEquals(18.5, fallback?.startPositionSeconds)
        assertNull(fallback?.fallbackUrl)
        assertNull(fallback?.downloadFallbackRequest())
    }

    @Test
    fun repositoryOverloadUsesTrackLevelDownloadedAudioBeforeQualitySpecificCache() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Transcoded(AudioCodec.Opus, 128),
            audioCachingEnabled = true,
            audioAssets = fakeAudioAssets(
                downloadedForTrack = "downloaded-original",
                downloaded = null,
                cached = "cached-transcode",
            ),
        )

        assertEquals(localAudio("downloaded-original"), plan.localAudio)
        assertEquals(PlaybackSource.DownloadedFile, plan.source)
    }

    @Test
    fun repositoryOverloadFallsBackToAnyCachedAudioForTrack() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = true,
            audioAssets = fakeAudioAssets(
                downloaded = null,
                cached = null,
                cachedForTrack = "cached-transcode",
            ),
        )

        assertEquals(localAudio("cached-transcode"), plan.localAudio)
        assertEquals(PlaybackSource.CachedFile, plan.source)
    }

    @Test
    fun requestedQualityOnlySkipsMismatchedCachedAudio() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = true,
            audioAssets = fakeAudioAssets(
                downloaded = null,
                cached = null,
                cachedForTrack = "cached-mobile-transcode",
                cachedQuality = StreamQuality.Transcoded(AudioCodec.Opus, 128),
            ),
            allowMismatchedCachedAudio = false,
        )

        assertNull(plan.localAudio)
        assertEquals(PlaybackSource.ProviderStream, plan.source)
        assertEquals(StreamQuality.Original, plan.target.providerStreamRequest.quality)
        assertEquals(PlaybackSource.CachedFile, plan.fallbackSource)
        assertEquals("file:///tmp/cached-mobile-transcode", plan.playbackStreamUrl { error("Offline") })
        val fallback = plan.resolvedForPlaybackUrl("file:///tmp/cached-mobile-transcode")
        assertEquals(PlaybackSource.CachedFile, fallback.source)
        assertEquals(StreamQuality.Transcoded(AudioCodec.Opus, 128), fallback.effectiveQuality)
    }

    @Test
    fun upgradesKeepHigherUnknownAndIncomparableQualityCaches() = runTest {
        val requested = StreamQuality.Transcoded(AudioCodec.Opus, 192)
        for ((stored, upgrade) in listOf(
            StreamQuality.Original to false,
            null to false,
            StreamQuality.Transcoded(AudioCodec.Opus, 320) to false,
            StreamQuality.Transcoded(AudioCodec.Opus, 192) to false,
            StreamQuality.Transcoded(AudioCodec.Mp3, 128) to false,
            StreamQuality.Transcoded(AudioCodec.Opus, 128) to true,
        )) {
            val plan = resolvePlaybackAudioSource(
                sourceId = "source", track = track("one"), quality = requested,
                audioCachingEnabled = true, allowMismatchedCachedAudio = false,
                audioAssets = fakeAudioAssets(cachedForTrack = "existing", cachedQuality = stored),
            )
            assertEquals(upgrade, plan.localAudio == null, "$stored")
            assertEquals(requested, plan.target.providerStreamRequest.quality)
            if (upgrade) assertEquals("file:///tmp/existing", plan.fallbackPlaybackUrl())
        }
    }

    @Test
    fun requestedQualityOnlyStillUsesExactCachedAudio() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Transcoded(AudioCodec.Opus, 320),
            audioCachingEnabled = true,
            audioAssets = fakeAudioAssets(
                downloaded = null,
                cached = "cached-wifi-transcode",
                cachedForTrack = "cached-mobile-transcode",
            ),
            allowMismatchedCachedAudio = false,
        )

        assertEquals(localAudio("cached-wifi-transcode"), plan.localAudio)
        assertEquals(PlaybackSource.CachedFile, plan.source)
    }

    @Test
    fun emptyRepositoryFallsBackToProviderStream() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = true,
            audioAssets = emptyPlaybackAudioAssetRepository(),
        )

        assertNull(plan.localAudio)
        assertEquals(PlaybackSource.ProviderStream, plan.source)
    }

    @Test
    fun cachedAudioIsUsedWhenDownloadIsMissingAndCachingIsEnabled() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = true,
            downloadedAudio = { _, _, _ -> null },
            cachedAudio = { _, _, _ -> localAudio("cached") },
        )

        assertEquals(localAudio("cached"), plan.localAudio)
        assertEquals(PlaybackSource.CachedFile, plan.source)
    }

    @Test
    fun cacheLookupIsSkippedWhenCachingIsDisabled() = runTest {
        var cacheLookups = 0
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = false,
            downloadedAudio = { _, _, _ -> null },
            cachedAudio = { _, _, _ ->
                cacheLookups += 1
                localAudio("cached")
            },
        )

        assertNull(plan.localAudio)
        assertEquals(PlaybackSource.ProviderStreamCacheDisabled, plan.source)
        assertEquals(0, cacheLookups)
    }

    @Test
    fun localTranscodedAudioKeepsStartPositionForEngine() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Transcoded(AudioCodec.Opus, 128),
            audioCachingEnabled = true,
            startPositionSeconds = 42.0,
            downloadedAudio = { _, _, _ -> localAudio("downloaded") },
            cachedAudio = { _, _, _ -> null },
        )

        assertEquals(42.0, plan.target.engineStartPositionSeconds)
        assertNull(plan.target.providerStreamRequest.startPositionSeconds)
    }

    @Test
    fun remoteTranscodedAudioUsesProviderStartPosition() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Transcoded(AudioCodec.Opus, 128),
            audioCachingEnabled = true,
            startPositionSeconds = 42.0,
            downloadedAudio = { _, _, _ -> null },
            cachedAudio = { _, _, _ -> null },
        )

        assertNull(plan.target.engineStartPositionSeconds)
        assertEquals(42.0, plan.target.providerStreamRequest.startPositionSeconds)
    }

    @Test
    fun playbackStreamUrlPrefersLocalAudioUrl() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = true,
            downloadedAudio = { _, _, _ -> PlaybackLocalAudio(path = "/tmp/one.flac", uri = "file:///tmp/one.flac", sizeBytes = 12) },
            cachedAudio = { _, _, _ -> null },
        )

        assertEquals(
            "file:///tmp/one.flac",
            plan.playbackStreamUrl(
                localAudioUrl = { it.uri },
                providerStreamUrl = { "provider://${it.providerStreamRequest.trackId.value}" },
            ),
        )
        assertEquals("/tmp/one.flac", plan.localAudio?.path)
        assertEquals(12, plan.localAudio?.sizeBytes)
    }

    @Test
    fun playbackStreamUrlFallsBackToProviderTarget() = runTest {
        val plan = resolvePlaybackAudioSource(
            sourceId = "source",
            track = track("one"),
            quality = StreamQuality.Original,
            audioCachingEnabled = true,
            downloadedAudio = { _, _, _ -> null },
            cachedAudio = { _, _, _ -> null },
        )

        assertEquals(
            "provider://one",
            plan.playbackStreamUrl(
                localAudioUrl = { it.uri },
                providerStreamUrl = { "provider://${it.providerStreamRequest.trackId.value}" },
            ),
        )
    }

    private fun track(id: String): Track =
        Track(
            id = TrackId(id),
            title = "Track $id",
            artistName = "Artist",
            albumTitle = "Album",
            durationSeconds = 180,
            coverArtId = null,
            audioInfo = null,
            replayGain = null,
            favoritedAtIso8601 = null,
        )

    private fun localAudio(id: String): PlaybackLocalAudio =
        PlaybackLocalAudio(
            path = "/tmp/$id",
            uri = "file:///tmp/$id",
        )

    private fun fakeAudioAssets(
        downloadedForTrack: String? = null,
        downloaded: String? = null,
        cached: String? = null,
        cachedForTrack: String? = null,
        cachedQuality: StreamQuality? = null,
    ): PlaybackAudioAssetRepository =
        object : PlaybackAudioAssetRepository {
            override suspend fun downloadedAudio(
                sourceId: String,
                trackId: TrackId,
            ): PlaybackLocalAudio? = (downloadedForTrack ?: downloaded)?.let(::localAudio)

            override suspend fun downloadedAudio(
                sourceId: String,
                trackId: TrackId,
                quality: StreamQuality,
            ): PlaybackLocalAudio? = downloaded?.let(::localAudio)

            override suspend fun cachedAudio(
                sourceId: String,
                trackId: TrackId,
                quality: StreamQuality,
            ): PlaybackLocalAudio? = cached?.let(::localAudio)

            override suspend fun cachedAudio(
                sourceId: String,
                trackId: TrackId,
            ): PlaybackLocalAudio? = cachedForTrack?.let { localAudio(it).copy(quality = cachedQuality) }
        }
}
