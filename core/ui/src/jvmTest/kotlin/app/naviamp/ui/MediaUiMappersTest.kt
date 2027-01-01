package app.naviamp.ui

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ArtistInfo
import app.naviamp.domain.AlbumInfo
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Genre
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumExplicitStatus
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.DownloadJob
import app.naviamp.domain.cache.DownloadJobItem
import app.naviamp.domain.cache.DownloadJobItemStatus
import app.naviamp.domain.cache.DownloadJobStatus
import app.naviamp.domain.home.HomeContent
import app.naviamp.domain.home.HomeDate
import app.naviamp.domain.navibeat.NavibeatMixStatus
import app.naviamp.domain.navibeat.navibeatMixOrNull
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.now_playing_related_tab
import app.naviamp.ui.generated.resources.now_playing_sonic_tab
import app.naviamp.domain.media.RelatedTracksSource
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.RepeatMode
import app.naviamp.domain.settings.TrackSwipeAction
import app.naviamp.domain.settings.HomeSectionLayout
import app.naviamp.domain.settings.HomeSectionPageLayout
import app.naviamp.domain.settings.HomeSectionIds
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.AlbumArtworkPreference
import app.naviamp.domain.settings.NowPlayingAlbumYearPreference
import app.naviamp.domain.settings.NowPlayingDisplaySettings
import app.naviamp.domain.settings.HomeSectionPresentationSettings
import app.naviamp.domain.settings.ConnectionFormState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaUiMappersTest {
    @Test
    fun genreLabelsPreserveProviderCasingAndFormatLowercaseOntologyNames() {
        val item = Genre("dream-pop / r&b").toSharedGenreMixItemUi()

        assertEquals("dream-pop / r&b", item.id)
        assertEquals("dream-pop / r&b", item.title)
        assertEquals("DRUM'N'BASS", genreDisplayTitle("DRUM'N'BASS"))
        assertEquals("EDM", genreDisplayTitle("edm"))
        assertEquals("Dream-Pop", genreDisplayTitle("dream-pop"))
    }

    @Test
    fun recentRadioUpdateAddsVisibleSectionWithSavedPresentationAndOrder() {
        val settings = InterfaceSettings(
            homeSectionOrder = listOf(HomeSectionIds.RecentRadio, HomeSectionIds.MixesForYou),
            homeSectionPresentations = mapOf(
                HomeSectionIds.RecentRadio to HomeSectionPresentationSettings(
                    homeLayout = HomeSectionLayout.Grid,
                    pageLayout = HomeSectionPageLayout.List,
                    visible = false,
                ),
            ),
        )
        val initial = HomeContent(
            mixAlbums = listOf(Album(AlbumId("mix"), "Mix", "Artist", null, null)),
        ).toSharedHomeUi(
            coverArtUrl = { null },
            interfaceSettings = settings,
        )

        val updated = initial.withRecentRadioStreams(
            streams = listOf(SharedMediaItemUi("library", "Library Radio", "Radio")),
            interfaceSettings = settings,
        )

        assertEquals(
            listOf(HomeSectionIds.RecentRadio, HomeSectionIds.MixesForYou),
            updated.collectionSections.take(2).map { it.id },
        )
        val section = updated.collectionSections.first()
        assertEquals(HomeSectionLayout.Grid, section.homeLayout)
        assertEquals(10, section.homeItemLimit)
        assertEquals(HomeSectionPageLayout.List, section.defaultPageLayout)
        assertFalse(section.visible)
        assertEquals(SharedHomeCollectionItemAction.SelectRecentRadio, section.items.single().action)
        assertEquals("library", updated.recentRadioStreams.single().id)
    }

    @Test
    fun homeMapsRemainingSectionsAndAppliesSavedSectionOrder() {
        val navibeatPlaylist = Playlist(
            id = "mix",
            name = "Daily Mix",
            trackCount = 20,
            comment = "Made by NaviBeat\nnb1:dailymix:1:2026-08-08:fallback:20",
        )
        val radio = InternetRadioStation("radio", "Deep Space", "https://example.test/radio")
        val settings = InterfaceSettings(
            homeSectionOrder = listOf(HomeSectionIds.RecentInternetRadio, HomeSectionIds.NavibeatMixes),
        )

        val sections = HomeContent(
            recentInternetRadioStations = listOf(radio),
            navibeatMixes = listOf(navibeatPlaylist.navibeatMixOrNull()!!),
        ).toSharedHomeUi(
            coverArtUrl = { null },
            interfaceSettings = settings,
        ).collectionSections

        assertEquals(
            listOf(HomeSectionIds.RecentInternetRadio, HomeSectionIds.NavibeatMixes),
            sections.take(2).map { it.id },
        )
        assertEquals(HomeSectionLayout.List, sections.first().homeLayout)
        assertEquals(SharedHomeCollectionItemAction.SelectInternetRadio, sections.first().items.single().action)
    }

    @Test
    fun homeMapsNavibeatMixStatusAndDirectPlaybackItem() {
        val playlist = Playlist(
            id = "mix-evening",
            name = "🟠 Evening",
            trackCount = 30,
            comment = "Evening mix\nMade by NaviBeat  ·  navibeat.app\nnb1:timeofday:evening:2026-08-08:fallback:30",
        )

        val mix = HomeContent(
            date = HomeDate(2026, 220, 20),
            navibeatMixes = listOf(playlist.navibeatMixOrNull()!!),
        ).toSharedHomeUi(coverArtUrl = { null }).navibeatMixes.single()

        assertEquals("mix-evening", mix.playlist.id)
        assertEquals("🟠 Evening", mix.playlist.title)
        assertEquals("timeofday", mix.kind)
        assertEquals("Evening mix", mix.description)
        assertEquals(NavibeatMixStatus.StillLearning.label(), mix.statusLabel)
        val section = HomeContent(
            date = HomeDate(2026, 220, 20),
            navibeatMixes = listOf(playlist.navibeatMixOrNull()!!),
        ).toSharedHomeUi(coverArtUrl = { null }).collectionSections
            .single { it.id == SharedHomeCollectionSectionIds.NavibeatMixes }
        assertEquals(SharedHomeCollectionSectionIds.NavibeatMixes, section.id)
        assertEquals(SharedHomeCollectionItemAction.PlayPlaylist, section.items.single().action)
        assertEquals(SharedHomeCollectionArtwork.NavibeatGenerated, section.items.single().artwork)
        assertEquals(HomeSectionLayout.Carousel, section.homeLayout)
        assertEquals(
            setOf(
                HomeSectionLayout.List,
                HomeSectionLayout.Grid,
                HomeSectionLayout.Carousel,
            ),
            section.supportedHomeLayouts,
        )
        assertEquals(
            setOf(HomeSectionPageLayout.List, HomeSectionPageLayout.Grid),
            section.supportedPageLayouts,
        )
    }

    @Test
    fun recentlyPlayedRowsDoNotExposePlayHistoryMetadata() {
        val recent = track("recent").copy(
            playCount = 7,
            lastPlayedAtIso8601 = "2026-07-22T12:00:00Z",
        )

        val row = HomeContent(recentlyPlayedTracks = listOf(recent))
            .toSharedHomeUi(coverArtUrl = { null })
            .recentlyPlayedTracks.single()

        assertEquals("", row.meta)
        assertEquals("2:05", row.durationLabel)
    }

    @Test
    fun connectionSettingsActionsUpdateTheCurrentFormAsOneValue() {
        val original = ConnectionFormState(serverUrl = "https://old", username = "alice")
        var updated: ConnectionFormState? = null
        val actions = NaviampConnectionSettingsActions(
            onFormChanged = { updated = it },
            onConnect = {},
            onEditCurrentConnection = {},
            onNewConnection = {},
            onEditConnection = {},
            onRequestDeleteConnection = {},
            onCancelDeleteConnection = {},
            onDeleteConnection = {},
            onConnectSavedConnection = {},
            onCancelConnectionForm = {},
        )

        actions.updateForm(original) { it.copy(serverUrl = "https://new") }

        assertEquals("https://new", updated?.serverUrl)
        assertEquals("alice", updated?.username)
    }

    @Test
    fun connectionSettingsCarryConnectionAndTlsCapabilities() {
        val connection = NaviampShellConnectionUi(status = app.naviamp.domain.source.NaviampConnectionStatus.Connecting)
        val ui = connection.toConnectionSettingsUi(
            capabilities = NaviampShellCapabilitiesUi(
                connection = NaviampConnectionCapabilitiesUi(clientCertificates = true),
            ),
            currentSourceId = "source-1",
        )

        assertEquals(connection, ui.connection)
        assertTrue(ui.capabilities.clientCertificates)
        assertEquals("source-1", ui.currentSourceId)
    }

    @Test
    fun settingsSyncRequiresImportExportAndFileSelection() {
        val withoutPicker = settingsSyncUi(
            directoryPath = "sync",
            autoExportEnabled = true,
            status = NaviampSettingsSyncStatus.MissingLocation,
            capabilities = NaviampShellCapabilitiesUi(settingsImportExport = true),
        )
        val available = settingsSyncUi(
            directoryPath = "sync",
            autoExportEnabled = true,
            status = NaviampSettingsSyncStatus.MissingLocation,
            capabilities = NaviampShellCapabilitiesUi(
                settingsImportExport = true,
                fileSelection = true,
            ),
        )

        assertFalse(withoutPicker.available)
        assertTrue(available.available)
        assertEquals("sync", available.directoryPath)
        assertTrue(available.autoExportEnabled)
        assertEquals(NaviampSettingsSyncStatus.MissingLocation, available.status)
    }

    @Test
    fun generalSettingsGroupInterfaceAndAboutPresentation() {
        val interfaceSettings = app.naviamp.domain.settings.InterfaceSettings(
            language = app.naviamp.domain.settings.InterfaceLanguage.Spanish,
        )
        val about = NaviampAboutUi(version = "2.0", buildNumber = "42")

        val ui = interfaceSettings.toGeneralSettingsUi(about)

        assertEquals(interfaceSettings, ui.interfaceSettings)
        assertEquals(about, ui.about)
    }

    @Test
    fun playbackSettingsUseSharedCapabilitiesAndHostAudioDevices() {
        val settings = app.naviamp.domain.settings.PlaybackSettings(sonicSimilarityEnabled = true)
        val devices = listOf(app.naviamp.domain.playback.AudioOutputDevice("device-1", "Speakers"))

        val ui = settings.toPlaybackSettingsUi(
            capabilities = NaviampShellCapabilitiesUi(
                replayGain = true,
                gapless = false,
                crossfade = true,
                equalizer = true,
                sonicSimilarity = true,
                softwareVolumeControl = false,
                hoverTooltips = true,
                showMobileNetworkQuality = true,
            ),
            audioOutputDeviceSelectionAvailable = true,
            audioOutputDevices = devices,
            downloadBytes = 42L,
        )

        assertEquals(settings, ui.settings)
        assertTrue(ui.replayGainAvailable)
        assertFalse(ui.gaplessAvailable)
        assertTrue(ui.crossfadeAvailable)
        assertTrue(ui.equalizerAvailable)
        assertTrue(ui.audioOutputDeviceSelectionAvailable)
        assertEquals(devices, ui.audioOutputDevices)
        assertTrue(ui.sonicSimilarityAvailable)
        assertFalse(ui.softwareVolumeControlAvailable)
        assertTrue(ui.hoverTooltipsAvailable)
        assertTrue(ui.showMobileNetworkQuality)
        assertEquals(42L, ui.downloadBytes)
    }

    @Test
    fun cacheSettingsBuildSharedDiagnosticsAndFileSelectionState() {
        val settings = app.naviamp.domain.settings.CacheSettings(maxDownloadBytes = 5_000_000L)
        val stats = app.naviamp.domain.cache.StorageCacheStats(
            audioBytes = 1_000L,
            downloadBytes = 2_000L,
            imageBytes = 3_000L,
        )

        val ui = settings.toCacheSettingsUi(
            stats = stats,
            capabilities = NaviampShellCapabilitiesUi(fileSelection = true),
        )

        assertEquals(settings, ui.settings)
        assertEquals(
            listOf(
                "Audio cache" to stats.audioBytes.storageBytesLabel(),
                "Downloads" to stats.downloadBytes.storageBytesLabel(),
                "Images" to stats.imageBytes.storageBytesLabel(),
            ),
            ui.downloadsDiagnostics.sections.single().rows,
        )
        assertEquals(
            listOf("Audio cache" to stats.audioBytes.storageBytesLabel()),
            ui.audioCacheDiagnostics.sections.single().rows,
        )
        assertTrue(ui.fileSelectionAvailable)
    }

    @Test
    fun internetRadioModelsPreserveEditableFieldsAndNormalizeDrafts() {
        val station = InternetRadioStation(
            id = "station-1",
            name = "Deep Space One",
            streamUrl = "https://example.test/live",
            homePageUrl = "https://example.test",
        )

        val ui = station.toInternetRadioStationUi()
        val updated = NaviampInternetRadioStationEditUi(
            id = ui.item.id,
            name = " Updated Station ",
            streamUrl = " https://example.test/updated ",
            homePageUrl = "  ",
        ).toInternetRadioStation()

        assertEquals("station-1", ui.item.id)
        assertEquals("Deep Space One", ui.item.title)
        assertEquals(station.streamUrl, ui.streamUrl)
        assertEquals(station, ui.toInternetRadioStation())
        assertEquals("station-1", updated.id)
        assertEquals("Updated Station", updated.name)
        assertEquals("https://example.test/updated", updated.streamUrl)
        assertNull(updated.homePageUrl)
    }

    @Test
    fun downloadJobUiCarriesProgressActionsAndItemStatus() {
        val job = DownloadJob(
            id = "job-1",
            label = "Album",
            items = listOf(
                DownloadJobItem(track("one"), DownloadJobItemStatus.Completed),
                DownloadJobItem(track("two"), DownloadJobItemStatus.Downloading),
            ),
            status = DownloadJobStatus.Running,
        )

        val ui = job.toDownloadJobUi()

        assertEquals("job-1", ui.id)
        assertEquals(DownloadJobStatus.Running, ui.status)
        assertEquals(1 to 2, ui.completedCount to ui.totalCount)
        assertEquals(0.5f, ui.progress)
        assertTrue(ui.canCancel)
        assertFalse(ui.canRetry)
        assertEquals("two", ui.activeTrackTitle)
        assertNull(ui.failedTrackTitle)
    }

    @Test
    fun failedDownloadJobUiCarriesRetryAndFailureDetails() {
        val job = DownloadJob(
            id = "job-2",
            label = "Playlist",
            items = listOf(
                DownloadJobItem(track("one"), DownloadJobItemStatus.Completed),
                DownloadJobItem(
                    track("two"),
                    DownloadJobItemStatus.Failed,
                    failureMessage = "Network unavailable",
                ),
            ),
            status = DownloadJobStatus.Failed,
        )

        val ui = job.toDownloadJobUi()

        assertEquals(DownloadJobStatus.Failed, ui.status)
        assertEquals(1 to 2, ui.completedCount to ui.totalCount)
        assertFalse(ui.canCancel)
        assertTrue(ui.canRetry)
        assertEquals("two" to "Network unavailable", ui.failedTrackTitle to ui.failureMessage)
    }

    @Test
    fun playlistUiCarriesTrackCountAndKeepDownloadedState() {
        val playlist = Playlist("playlist", "Playlist", trackCount = 3, durationSeconds = 180,
            isSmart = true, canEdit = false, canManage = true)

        val item = playlist.toSharedMediaItemUi(
            coverArtUrl = { null },
            tracks = emptyList(),
            keepDownloadedActive = true,
        )

        assertEquals(3, item.trackCount)
        assertTrue(item.keepDownloadedActive)
        assertFalse(item.canEditPlaylist)
        assertTrue(item.canManagePlaylist)
        assertEquals("3 tracks", item.subtitle)
    }

    @Test
    fun downloadedTrackUiUsesSharedTrackRowMapping() {
        val track = Track(
            id = TrackId("track-1"),
            title = "Track One",
            artistName = "Artist",
            albumTitle = "Album",
            durationSeconds = 125,
            coverArtId = "cover-1",
            audioInfo = null,
            replayGain = null,
        )

        val ui = track.toDownloadedTrackUi(
            id = "/downloads/track-1.mp3",
            sizeBytes = 12_345L,
            qualityLabel = "MP3 · 320 kbps",
            coverArtUrl = { coverArtId -> coverArtId?.let { "cover://$it" } },
        )

        assertEquals("/downloads/track-1.mp3", ui.id)
        assertEquals("track-1", ui.track.id)
        assertEquals("Track One", ui.track.title)
        assertEquals("Artist - Album", ui.track.subtitle)
        assertEquals("", ui.track.meta)
        assertEquals("2:05", ui.track.durationLabel)
        assertEquals("cover://cover-1", ui.track.coverArtUrl)
        assertEquals(12_345L, ui.sizeBytes)
        assertEquals("MP3 · 320 kbps", ui.qualityLabel)
    }

    @Test
    fun sharedTrackRowsExposeFavoriteAndNavigationSwipeCapabilities() {
        val track = Track(
            id = TrackId("track-1"),
            title = "Track One",
            artistId = ArtistId("artist-1"),
            artistName = "Artist",
            albumId = AlbumId("album-1"),
            albumTitle = "Album",
            durationSeconds = 125,
            coverArtId = null,
            audioInfo = null,
            replayGain = null,
            favoritedAtIso8601 = "2026-07-13T00:00:00Z",
            artistCredits = listOf(
                ArtistCredit(ArtistId("artist-1"), "Artist"),
                ArtistCredit(ArtistId("artist-2"), "Featured Artist"),
            ),
        )

        val ui = track.toSharedTrackRowUi(coverArtUrl = { null })

        assertEquals("Artist - Album", ui.subtitle)
        assertTrue(ui.favoriteActive)
        assertTrue(ui.canToggleFavorite)
        assertTrue(ui.hasAlbum)
        assertTrue(ui.hasArtist)
        assertEquals(listOf("artist-1", "artist-2"), ui.artistCredits.mapNotNull { it.id })
        assertEquals(listOf("Artist", "Featured Artist"), ui.artistCredits.map { it.name })
        assertEquals("Album", ui.albumTitle)
        assertEquals("", ui.meta)
        assertEquals("2:05", ui.durationLabel)
    }

    @Test
    fun legacyCombinedArtistNamesBecomeSeparateResolvableCredits() {
        val track = Track(
            id = TrackId("track-1"),
            title = "Inhale - Carlita Remix",
            artistId = ArtistId("combined-artist"),
            artistName = "RÜFÜS DU SOL, Carlita",
            albumId = null,
            albumTitle = null,
            durationSeconds = null,
            coverArtId = null,
            audioInfo = null,
            replayGain = null,
        )

        val ui = track.toSharedTrackRowUi(coverArtUrl = { null })

        assertEquals(listOf("RÜFÜS DU SOL", "Carlita"), ui.artistCredits.map { it.name })
        assertTrue(ui.artistCredits.all { it.id == null })
    }

    @Test
    fun artistDetailUiPrefersArtistInfoImage() {
        val ui = ArtistDetails(
            artist = Artist(ArtistId("artist-1"), "Artist One"),
            albums = emptyList(),
            info = ArtistInfo(
                biography = "Artist biography",
                smallImageUrl = "https://images.test/small.jpg",
                mediumImageUrl = "https://images.test/medium.jpg",
                largeImageUrl = "https://images.test/large.jpg",
            ),
        ).toSharedArtistDetailUi(
            coverArtUrl = { coverArtId -> coverArtId?.let { "cover://$it" } },
        )

        assertEquals("https://images.test/large.jpg", ui.artist.coverArtUrl)
        assertEquals("cover://artist-1", ui.artist.fallbackCoverArtUrl)
        assertEquals("Artist biography", ui.biography)
    }

    private val artworkDetails = ArtistDetails(
        artist = Artist(ArtistId("artist-1"), "Artist One"),
        albums = emptyList(),
        info = ArtistInfo(
            biography = "Bio",
            smallImageUrl = null,
            mediumImageUrl = null,
            largeImageUrl = "https://images.test/large.jpg",
            logoUrl = "https://server.test/logo.png",
            backdropUrls = listOf("https://server.test/backdrop0.jpg"),
        ),
    )

    @Test
    fun artistDetailCarriesResolvedArtwork() {
        val ui = artworkDetails.toSharedArtistDetailUi(coverArtUrl = { "cover://$it" })

        assertEquals(
            SharedArtistArtworkUi(
                logoUrl = "https://server.test/logo.png",
                backdropUrl = "https://server.test/backdrop0.jpg",
                backdropFallbackUrl = "https://images.test/large.jpg",
            ),
            ui.artwork,
        )
    }

    @Test
    fun artistDetailArtworkHidesLogoWhenLogosOff() {
        val ui = artworkDetails.toSharedArtistDetailUi(coverArtUrl = { "cover://$it" }, showArtistLogos = false)

        assertEquals(null, ui.artwork.logoUrl)
        assertEquals("https://server.test/backdrop0.jpg", ui.artwork.backdropUrl)
    }

    @Test
    fun artistDetailArtworkIgnoresInformationImageWhenInformationOff() {
        val noBackdrop = artworkDetails.copy(info = artworkDetails.info?.copy(backdropUrls = emptyList()))

        val ui = noBackdrop.toSharedArtistDetailUi(coverArtUrl = { "cover://$it" }, showArtistInformation = false)

        assertEquals("cover://artist-1", ui.artwork.backdropUrl)
        assertEquals(null, ui.artwork.backdropFallbackUrl)
    }

    @Test
    fun serverCoverBackdropUsesHeroSizedArtwork() {
        val noBackdrop = artworkDetails.copy(info = artworkDetails.info?.copy(backdropUrls = emptyList()))

        val ui = noBackdrop.toSharedArtistDetailUi(
            coverArtUrl = { "cover://$it" },
            heroCoverArtUrl = { "hero://$it" },
            showArtistInformation = false,
        )

        assertEquals("hero://artist-1", ui.artwork.backdropUrl)
        assertEquals("cover://artist-1", ui.artist.coverArtUrl)
    }

    @Test
    fun standardArtistFieldsUnchangedByArtwork() {
        val jellyfinStyle = ArtistDetails(
            artist = Artist(ArtistId("artist-1"), "Artist One"),
            albums = emptyList(),
            info = ArtistInfo(null, null, null, null, logoUrl = "logo", backdropUrls = listOf("bd")),
        )

        val ui = jellyfinStyle.toSharedArtistDetailUi(coverArtUrl = { "cover://$it" })

        assertEquals("cover://artist-1", ui.artist.coverArtUrl)
        assertEquals(null, ui.artist.fallbackCoverArtUrl)
        assertEquals(null, ui.biography)
    }

    @Test
    fun albumAndArtistInformationVisibilityAreIndependent() {
        val albumDetails = AlbumDetails(
            album = Album(
                AlbumId("album-1"),
                "Album",
                "Artist",
                "cover-1",
                null,
                artistCredits = listOf(ArtistCredit(ArtistId("artist-1"), "Artist")),
            ),
            tracks = emptyList(),
            info = AlbumInfo(notes = "Album notes", largeImageUrl = "https://images.test/album.jpg"),
        )
        val artistDetails = ArtistDetails(
            artist = Artist(ArtistId("artist-1"), "Artist"),
            albums = emptyList(),
            info = ArtistInfo("Artist biography", null, null, "https://images.test/artist.jpg"),
        )

        listOf(false, true).forEach { showArtist ->
            listOf(false, true).forEach { showAlbum ->
                val albumUi = albumDetails.toSharedAlbumDetailUi(
                    coverArtUrl = { "cover://$it" },
                    heroCoverArtUrl = { "hero://$it" },
                    showAlbumInformation = showAlbum,
                )
                val artistUi = artistDetails.toSharedArtistDetailUi(
                    coverArtUrl = { "cover://$it" },
                    showArtistInformation = showArtist,
                )

                assertEquals(if (showAlbum) "Album notes" else null, albumUi.information)
                assertEquals("artist-1", albumUi.artist?.id)
                assertEquals("Artist", albumUi.artist?.title)
                assertEquals(
                    "hero://cover-1",
                    albumUi.album.coverArtUrl,
                )
                assertEquals(if (showAlbum) "https://images.test/album.jpg" else null, albumUi.album.fallbackCoverArtUrl)
                assertEquals(if (showArtist) "Artist biography" else null, artistUi.biography)
                assertEquals(
                    if (showArtist) "https://images.test/artist.jpg" else "cover://artist-1",
                    artistUi.artist.coverArtUrl,
                )
                assertEquals(if (showArtist) "cover://artist-1" else null, artistUi.artist.fallbackCoverArtUrl)
            }
        }
    }

    @Test
    fun artistDetailUiBuildsReleaseSectionsAndExplicitMetadata() {
        val ui = ArtistDetails(
            artist = Artist(ArtistId("artist-1"), "Artist One"),
            albums = listOf(
                Album(
                    id = AlbumId("album-1"),
                    title = "Studio Album",
                    artistName = "Artist One",
                    coverArtId = null,
                    recentlyAddedAtIso8601 = null,
                    releaseYear = 2026,
                    releaseTypes = listOf("Album"),
                    explicitStatus = AlbumExplicitStatus.Explicit,
                ),
                Album(
                    id = AlbumId("ep-1"),
                    title = "Short Release",
                    artistName = "Artist One",
                    coverArtId = null,
                    recentlyAddedAtIso8601 = null,
                    releaseTypes = listOf("EP"),
                ),
            ),
        ).toSharedArtistDetailUi(coverArtUrl = { null })

        assertEquals(
            listOf(
                app.naviamp.domain.media.AlbumReleaseSection.Albums,
                app.naviamp.domain.media.AlbumReleaseSection.Eps,
            ),
            ui.albumSections.map { it.releaseSection },
        )
        assertEquals("2026", ui.albumSections.first().albums.single().meta)
        assertEquals(2, ui.albums.size)
        assertEquals("", ui.sourceContextLabel)
    }

    @Test
    fun nowPlayingItemTargetResolvesQueueRelatedAndTrackIds() {
        val queueTrack = track("queue-track")
        val relatedTrack = track("related-track")
        val knownTrack = track("known-track")

        assertEquals(
            queueTrack,
            resolveNowPlayingItemTrack(
                item = item(nowPlayingQueueItemId(1)),
                queueTracks = listOf(track("before"), queueTrack),
            ),
        )
        assertEquals(
            relatedTrack,
            resolveNowPlayingItemTrack(
                item = item(nowPlayingRelatedItemId(0)),
                relatedTracks = listOf(relatedTrack),
            ),
        )
        assertEquals(
            knownTrack,
            resolveNowPlayingItemTrack(
                item = item("known-track"),
                knownTracks = listOf(knownTrack),
            ),
        )
        assertNull(
            resolveNowPlayingItemTrack(
                item = item(nowPlayingQueueItemId(4)),
                queueTracks = listOf(queueTrack),
            ),
        )
    }

    @Test
    fun nowPlayingItemActionRequestCarriesActionTargetAndPlaylistData() {
        val request = nowPlayingItemActionRequest(
            item = item(nowPlayingRelatedItemId(2)),
            action = NowPlayingItemAction.CreatePlaylistAndAdd,
            playlistName = "Road Mix",
        )

        assertEquals(NowPlayingItemAction.CreatePlaylistAndAdd, request.action)
        assertEquals(NowPlayingItemTarget.RelatedIndex(2), request.target)
        assertEquals("Road Mix", request.playlistName)
    }

    @Test
    fun nowPlayingItemActionResolvesSourceAndTrack() {
        val relatedTrack = track("related-track")
        val request = nowPlayingItemActionRequest(
            item = item(nowPlayingRelatedItemId(0)),
            action = NowPlayingItemAction.Download,
        )

        val action = request.resolveAction(relatedTracks = listOf(relatedTrack))

        assertEquals(NowPlayingItemSource.Related, action.source)
        assertEquals(NowPlayingItemAction.Download, action.action)
        assertEquals(relatedTrack, action.track)
        assertEquals(true, action.isRelated)
    }

    @Test
    fun nowPlayingItemActionUsesFallbackTrackWhenPlatformResolverAlreadyResolvedItem() {
        val fallbackTrack = track("fallback-track")
        val request = nowPlayingItemActionRequest(
            item = item(nowPlayingQueueItemId(3)),
            action = NowPlayingItemAction.AddToPlaylist,
        )

        val action = request.resolveAction(fallbackTrack = fallbackTrack)

        assertEquals(NowPlayingItemSource.Queue, action.source)
        assertEquals(fallbackTrack, action.track)
    }

    @Test
    fun sharedTrackRowActionResolvesKnownTrackAndPlaylistData() {
        val request = SharedTrackRowActionRequest(
            track = SharedTrackRowUi(id = "track-two", title = "Track Two", subtitle = "Artist"),
            action = SharedTrackRowAction.AddToPlaylist,
            playlistChoice = NaviampPlaylistChoiceUi(id = "playlist-1", name = "Road Mix"),
            artistId = "artist-2",
            artistName = "Featured Artist",
        )

        val action = request.resolveAction(knownTracks = listOf(track("track-one"), track("track-two")))

        assertEquals(SharedTrackRowAction.AddToPlaylist, action.action)
        assertEquals("track-two", action.track?.id?.value)
        assertEquals("Road Mix", action.playlistChoice?.name)
        assertEquals("artist-2", action.artistId)
        assertEquals("Featured Artist", action.artistName)
    }

    @Test
    fun sharedTrackRowActionUsesFallbackTrack() {
        val fallbackTrack = track("fallback-track")
        val request = SharedTrackRowActionRequest(
            track = SharedTrackRowUi(id = "missing-track", title = "Missing", subtitle = "Artist"),
            action = SharedTrackRowAction.CreatePlaylistAndAdd,
            playlistName = "New Mix",
        )

        val action = request.resolveAction(fallbackTrack = fallbackTrack)

        assertEquals(fallbackTrack, action.track)
        assertEquals("New Mix", action.playlistName)
    }

    @Test
    fun sharedTrackRowNavigationAndFavoriteActionsDispatch() {
        val track = SharedTrackRowUi(id = "track", title = "Track", subtitle = "Artist")
        val received = mutableListOf<SharedTrackRowAction>()
        val handlers = SharedTrackRowActionHandlers(
            onSelect = {},
            onPlayNext = {},
            onStartRadio = {},
            onPlayTrackRadioNext = {},
            onAddTrackRadioToQueue = {},
            onAddToQueue = {},
            onDownload = {},
            onAddToPlaylist = { _, _ -> },
            onCreatePlaylistAndAdd = { _, _ -> },
            onToggleFavorite = { received += SharedTrackRowAction.ToggleFavorite },
            onGoToAlbum = { received += SharedTrackRowAction.GoToAlbum },
            onGoToArtist = { received += SharedTrackRowAction.GoToArtist },
        )

        listOf(
            SharedTrackRowAction.ToggleFavorite,
            SharedTrackRowAction.GoToAlbum,
            SharedTrackRowAction.GoToArtist,
        ).forEach { action ->
            handleSharedTrackRowAction(SharedTrackRowActionRequest(track, action), handlers)
        }

        assertEquals(
            listOf(
                SharedTrackRowAction.ToggleFavorite,
                SharedTrackRowAction.GoToAlbum,
                SharedTrackRowAction.GoToArtist,
            ),
            received,
        )
    }

    @Test
    fun downloadedTrackActionDispatchesCreatePlaylistPayload() {
        var received: Pair<String, String>? = null
        val download = NaviampDownloadedTrackUi(
            id = "/downloads/track.mp3",
            track = SharedTrackRowUi(id = "track-1", title = "Track", subtitle = "Artist"),
            sizeBytes = 123L,
        )

        handleDownloadedTrackAction(
            DownloadedTrackActionRequest(
                download = download,
                action = DownloadedTrackAction.CreatePlaylistAndAdd,
                playlistName = "New Mix",
            ),
            DownloadedTrackActionHandlers(
                onSelect = {},
                onAddToPlaylist = { _, _ -> },
                onCreatePlaylistAndAdd = { item, name -> received = item.id to name },
                onRemove = {},
            ),
        )

        assertEquals("/downloads/track.mp3" to "New Mix", received)
    }

    @Test
    fun downloadedTrackTotalUsesOnlyVisibleItemsAndIgnoresInvalidSizes() {
        val track = SharedTrackRowUi(id = "track-1", title = "Track", subtitle = "Artist")
        val downloads = listOf(
            NaviampDownloadedTrackUi(id = "one", track = track, sizeBytes = 3_000_000L),
            NaviampDownloadedTrackUi(id = "two", track = track, sizeBytes = 2_000_000L),
            NaviampDownloadedTrackUi(id = "invalid", track = track, sizeBytes = -1L),
        )

        assertEquals(5_000_000L, downloads.totalDownloadBytes())
    }

    @Test
    fun downloadedTrackSwipeVisualDispatchesConfiguredAction() {
        val download = NaviampDownloadedTrackUi(
            id = "/downloads/track.opus",
            track = SharedTrackRowUi(id = "track-1", title = "Track", subtitle = "Artist"),
            sizeBytes = 123L,
            qualityLabel = "OPUS · 128 kbps",
        )
        var received: DownloadedTrackActionRequest? = null

        downloadedTrackSwipeActionVisual(TrackSwipeAction.Play, download) { received = it }?.onTriggered?.invoke()

        assertEquals(DownloadedTrackAction.Select, received?.action)
        assertEquals(download, received?.download)
    }

    @Test
    fun stationRowActionDispatchesDelete() {
        var deletedId: String? = null
        val station = SharedMediaItemUi(id = "station-1", title = "Station", subtitle = "Radio")

        handleStationRowAction(
            StationRowActionRequest(station, StationRowAction.Delete),
            StationRowActionHandlers(
                onSelect = {},
                onEdit = {},
                onDelete = { item -> deletedId = item.id },
            ),
        )

        assertEquals("station-1", deletedId)
    }

    @Test
    fun nowPlayingSectionsUseTrackIdsForTrackListSources() {
        val tracks = listOf(track("one"), track("two"), track("three"))
        val related = listOf(track("related"))

        val sections = nowPlayingSectionsUi(
            tracks = tracks,
            currentTrack = tracks[1],
            relatedTracks = related,
            coverArtUrl = { "cover://${it.id.value}" },
            sonicSimilarityEnabled = false,
            repeatMode = RepeatMode.Off,
            itemIds = NowPlayingSectionItemIds.TrackIds,
        )

        assertEquals(listOf("one"), sections.backTo.map { it.id })
        assertEquals(listOf("three"), sections.upNext.map { it.id })
        assertEquals(listOf("related"), sections.related.map { it.id })
        assertEquals(listOf("2:05"), sections.backTo.map { it.meta })
        assertEquals(listOf("2:05"), sections.upNext.map { it.meta })
        assertEquals(true, sections.hasPrevious)
        assertEquals(true, sections.hasNext)
        assertEquals(false, sections.shuffleEnabled)
        assertEquals(naviampLabel(Res.string.now_playing_related_tab), sections.relatedLabels.tabLabel)
    }

    @Test
    fun nowPlayingSectionsUseQueueAndRelatedIndexesForQueueSources() {
        val tracks = listOf(track("one"), track("two"), track("three"), track("four"))

        val sections = PlaybackQueue(tracks = tracks, currentIndex = 2).toNowPlayingSectionsUi(
            relatedTracks = listOf(track("related")),
            coverArtUrl = { "cover://${it.id.value}" },
            sonicSimilarityEnabled = true,
            relatedTracksSource = RelatedTracksSource.SonicSimilarity,
            relatedSimilarityByTrackId = mapOf(TrackId("related") to 0.92),
            repeatMode = RepeatMode.Queue,
        )

        assertEquals(listOf(nowPlayingQueueItemId(1), nowPlayingQueueItemId(0)), sections.backTo.map { it.id })
        assertEquals(listOf(nowPlayingQueueItemId(3)), sections.upNext.map { it.id })
        assertEquals(listOf(nowPlayingRelatedItemId(0)), sections.related.map { it.id })
        assertEquals(listOf("2:05", "2:05"), sections.backTo.map { it.meta })
        assertEquals(listOf("2:05"), sections.upNext.map { it.meta })
        assertEquals(true, sections.hasPrevious)
        assertEquals(true, sections.hasNext)
        assertEquals(false, sections.shuffleEnabled)
        assertEquals(naviampLabel(Res.string.now_playing_sonic_tab), sections.relatedLabels.tabLabel)
        assertEquals(92, sections.related.single().matchPercent)
    }

    @Test
    fun nowPlayingSectionsMarkOnlyThePriorityBlockAsPlayNext() {
        val tracks = listOf(
            track("current"),
            track("priority-1"),
            track("priority-2"),
            track("context"),
        )

        val sections = PlaybackQueue(
            tracks = tracks,
            currentIndex = 0,
            playNextCount = 2,
        ).toNowPlayingSectionsUi(
            relatedTracks = emptyList(),
            coverArtUrl = { null },
            sonicSimilarityEnabled = false,
            repeatMode = RepeatMode.Off,
        )

        assertEquals(listOf(true, true, false), sections.upNext.map { it.playNextPriority })
    }

    @Test
    fun nowPlayingSectionsLeaveUnknownQueueDurationsBlank() {
        val current = track("current")
        val unknownDuration = track("unknown").copy(durationSeconds = null)

        val sections = PlaybackQueue(
            tracks = listOf(current, unknownDuration),
            currentIndex = 0,
        ).toNowPlayingSectionsUi(
            relatedTracks = emptyList(),
            coverArtUrl = { null },
            sonicSimilarityEnabled = false,
            repeatMode = RepeatMode.Off,
        )

        assertEquals("", sections.upNext.single().meta)
    }

    @Test
    fun nowPlayingListKeysRemainUniqueForDuplicateTracks() {
        val duplicate = NaviampNowPlayingItemUi(
            id = "duplicate-track",
            title = "Duplicate",
            subtitle = "Artist",
        )

        assertEquals("0:duplicate-track", nowPlayingListItemKey(0, duplicate))
        assertEquals("1:duplicate-track", nowPlayingListItemKey(1, duplicate))
        assertNotEquals(
            nowPlayingListItemKey(0, duplicate),
            nowPlayingListItemKey(1, duplicate),
        )
    }

    @Test
    fun nowPlayingSectionsLabelFallbackRelatedTracksByActualSource() {
        val tracks = listOf(track("one"), track("two"))

        val sections = PlaybackQueue(tracks = tracks, currentIndex = 0).toNowPlayingSectionsUi(
            relatedTracks = listOf(track("related")),
            coverArtUrl = { "cover://${it.id.value}" },
            sonicSimilarityEnabled = true,
            relatedTracksSource = RelatedTracksSource.ProviderRadio,
            relatedSimilarityByTrackId = mapOf(TrackId("related") to 0.92),
            repeatMode = RepeatMode.Queue,
        )

        assertEquals(naviampLabel(Res.string.now_playing_related_tab), sections.relatedLabels.tabLabel)
        assertEquals("", sections.related.single().meta)
    }

    private fun item(id: String): NaviampNowPlayingItemUi =
        NaviampNowPlayingItemUi(id = id, title = id, subtitle = "")

    @Test
    fun nowPlayingDisplaySettingsChooseOriginalYearAndAlbumCoverByDefault() {
        val ui = NowPlayingUi(
            title = "Groove Is in the Heart",
            subtitle = "Deee-Lite",
            stateLabel = "Playing",
            albumTitle = "World Clique",
            albumReleaseYear = 2017,
            albumOriginalReleaseYear = 1990,
            trackCoverArtUrl = "cover://track",
            albumCoverArtUrl = "cover://album",
        ).withDisplaySettings(NowPlayingDisplaySettings())

        assertEquals(1990, ui.albumYear)
        assertEquals("World Clique (1990)", ui.albumLine)
        assertEquals("cover://album", ui.coverArtUrl)
    }

    @Test
    fun nowPlayingDisplaySettingsCanChooseEditionYearAndTrackCover() {
        val ui = NowPlayingUi(
            title = "Groove Is in the Heart",
            subtitle = "Deee-Lite",
            stateLabel = "Playing",
            albumTitle = "World Clique",
            albumReleaseYear = 2017,
            albumOriginalReleaseYear = 1990,
            trackCoverArtUrl = "cover://track",
            albumCoverArtUrl = "cover://album",
        ).withDisplaySettings(
            NowPlayingDisplaySettings(
                albumYearPreference = NowPlayingAlbumYearPreference.Release,
                showTrackCover = true,
            ),
        )

        assertEquals(2017, ui.albumYear)
        assertEquals("World Clique (2017)", ui.albumLine)
        assertEquals("cover://track", ui.coverArtUrl)
    }

    @Test
    fun perAlbumArtworkChoiceOverridesGlobalAndFallsBackWhenArtworkIsMissing() {
        val playing = NowPlayingUi(
            albumId = "edition-1",
            title = "Song",
            subtitle = "Artist",
            stateLabel = "Playing",
            trackCoverArtUrl = "cover://track",
            albumCoverArtUrl = "cover://album",
        )
        assertEquals("cover://track", playing.withDisplaySettings(
            NowPlayingDisplaySettings(showTrackCover = false), AlbumArtworkPreference.Track,
        ).coverArtUrl)
        assertEquals("cover://album", playing.withDisplaySettings(
            NowPlayingDisplaySettings(showTrackCover = true), AlbumArtworkPreference.Album,
        ).coverArtUrl)
        assertEquals("cover://track", playing.copy(albumCoverArtUrl = null).withDisplaySettings(
            NowPlayingDisplaySettings(), AlbumArtworkPreference.Album,
        ).coverArtUrl)
        assertEquals("cover://album", playing.copy(trackCoverArtUrl = null).withDisplaySettings(
            NowPlayingDisplaySettings(), AlbumArtworkPreference.Track,
        ).coverArtUrl)
    }

    @Test
    fun nowPlayingEditionYearPrefersTheQueuedTrackOverAlbumSidecarData() {
        val ui = Track(
            id = TrackId("groove"),
            title = "Groove Is in the Heart",
            artistName = "Deee-Lite",
            albumTitle = "World Clique",
            albumReleaseYear = 2017,
            durationSeconds = 231,
            coverArtId = "cover-track",
            audioInfo = null,
            replayGain = null,
        ).toNowPlayingUi(
            NowPlayingTrackUiConfig(
                playbackState = app.naviamp.domain.playback.PlaybackState.Paused,
                coverArtUrl = "cover://track",
                albumCoverArtUrl = "cover://album",
                albumReleaseYear = 1990,
                albumOriginalReleaseYear = 1990,
            ),
        ).withDisplaySettings(
            NowPlayingDisplaySettings(
                albumYearPreference = NowPlayingAlbumYearPreference.Release,
            ),
        )

        assertEquals(2017, ui.albumReleaseYear)
        assertEquals(2017, ui.albumYear)
        assertEquals("World Clique (2017)", ui.albumLine)
    }

    private fun track(id: String): Track =
        Track(
            id = TrackId(id),
            title = id,
            artistName = "Artist",
            albumTitle = "Album",
            durationSeconds = 125,
            coverArtId = "cover-1",
            audioInfo = null,
            replayGain = null,
        )
}
