package app.naviamp.ui

import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import app.naviamp.domain.settings.AuroraTone
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.DesktopShortcutPlatform
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.domain.settings.StreamQualityMode
import app.naviamp.domain.settings.StreamQualityPreference
import app.naviamp.domain.settings.StreamingCodec
import app.naviamp.ui.generated.resources.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampSettingsCatalogTest {
    private val definitions = NaviampSettingsCatalog.definitions

    private val phone = NaviampSettingsContext(
        capabilities = NaviampShellCapabilitiesUi(),
        television = false,
        connectAvailable = false,
        screenAwakeAvailable = true,
        interfaceSettings = InterfaceSettings(),
        playback = PlaybackSettings(),
        cache = CacheSettings(),
    )
    private val television = phone.copy(television = true)

    private fun definition(id: NaviampSettingId): NaviampSettingDefinition =
        assertNotNull(NaviampSettingsCatalog.definition(id), "No definition for ${id.value}")

    private fun available(id: NaviampSettingId, context: NaviampSettingsContext): Boolean =
        definition(id) in NaviampSettingsCatalog.available(context)

    private fun shown(id: NaviampSettingId, context: NaviampSettingsContext): Boolean =
        definition(id).let { it in NaviampSettingsCatalog.shown(it.section.category, context) }

    private fun enabled(id: NaviampSettingId, context: NaviampSettingsContext): Boolean =
        definition(id).enabled(context)

    private fun value(id: NaviampSettingId, context: NaviampSettingsContext): NaviampLabel? =
        definition(id).value(context)

    @Test fun categoriesAreInGroupOrder() {
        assertEquals(
            listOf(
                "playback", "audio_quality", "downloads_cache", "appearance", "now_playing_lyrics",
                "library_radio", "servers_libraries", "app_language", "about_diagnostics",
            ),
            NaviampSettingsCatalog.categories(phone).map { it.id },
        )
        assertEquals(
            NaviampSettingsCategory.entries.sortedBy { it.group.ordinal },
            NaviampSettingsCategory.entries.toList(),
        )
    }

    @Test fun connectedDevicesAppearsOnlyWhenConnectIsAvailable() {
        val connected = phone.copy(connectAvailable = true)
        val ids = NaviampSettingsCatalog.categories(connected).map { it.id }
        assertEquals(ids.indexOf("servers_libraries") + 1, ids.indexOf("connected_devices"))
        assertEquals(10, ids.size)
        assertTrue(NaviampSettingsCatalog.inCategory(NaviampSettingsCategory.ConnectedDevices, phone).isEmpty())
    }

    @Test fun idsAreUnique() {
        assertEquals(definitions.size, definitions.map { it.id }.toSet().size)
    }

    @Test fun everyInventoryIdIsDefined() {
        assertEquals(131, inventoryIds.toSet().size)
        assertEquals(emptySet(), inventoryIds.toSet() - definitions.map { it.id.value }.toSet(), "Missing definitions")
        assertEquals(emptySet(), definitions.map { it.id.value }.toSet() - inventoryIds.toSet(), "Not in the inventory")
    }

    @Test fun categorySizesMatchTheInventory() {
        assertEquals(
            mapOf(
                NaviampSettingsCategory.Playback to 13,
                NaviampSettingsCategory.AudioQuality to 7,
                NaviampSettingsCategory.DownloadsCache to 13,
                NaviampSettingsCategory.Appearance to 12,
                NaviampSettingsCategory.NowPlayingLyrics to 28,
                NaviampSettingsCategory.LibraryRadio to 20,
                NaviampSettingsCategory.ServersLibraries to 4,
                NaviampSettingsCategory.ConnectedDevices to 6,
                NaviampSettingsCategory.AppLanguage to 10,
                NaviampSettingsCategory.AboutDiagnostics to 18,
            ),
            definitions.groupingBy { it.section.category }.eachCount(),
        )
    }

    @Test fun sectionsAreContiguousAndHaveUniqueIds() {
        val runs = definitions.map { it.section }.fold(emptyList<NaviampSettingsSection>()) { runs, section ->
            if (runs.lastOrNull() == section) runs else runs + section
        }
        assertEquals(runs.size, runs.map { it.id }.toSet().size)
        assertEquals(NaviampSettingsCategory.entries.toList(), definitions.map { it.section.category }.distinct())
    }

    @Test fun mobileQualityNeedsTheCapability() {
        val mobile = phone.copy(capabilities = phone.capabilities.copy(showMobileNetworkQuality = true))
        listOf(NaviampSettingIds.AudioQualityMobileData, NaviampSettingIds.DownloadsMobileData).forEach { id ->
            assertFalse(available(id, phone), id.value)
            assertTrue(available(id, mobile), id.value)
        }
    }

    @Test fun keyboardShortcutsNeedADesktopPlatform() {
        val desktop = phone.copy(
            capabilities = phone.capabilities.copy(desktopShortcutPlatform = DesktopShortcutPlatform.Linux),
        )
        assertFalse(available(NaviampSettingIds.AppKeyboardShortcuts, phone))
        assertTrue(available(NaviampSettingIds.AppKeyboardShortcuts, desktop))
    }

    @Test fun capabilitiesHideTheirSettings() {
        val none = phone.copy(
            capabilities = NaviampShellCapabilitiesUi(stereoDownmix = false, softwareVolumeControl = false),
            screenAwakeAvailable = false,
        )
        val all = phone.copy(
            capabilities = NaviampShellCapabilitiesUi(
                resumeOnOutputReconnect = true, hoverTooltips = true, settingsImportExport = true, fileSelection = true,
            ),
        )
        listOf(
            NaviampSettingIds.AudioQualityStereoDownmix, NaviampSettingIds.NowPlayingShowVolumeBar,
            NaviampSettingIds.PlaybackResumeOnOutputReconnect, NaviampSettingIds.AppearanceHoverTooltips,
            NaviampSettingIds.AppKeepScreenAwake, NaviampSettingIds.AppSyncAuto, NaviampSettingIds.AppSyncChooseFolder,
            NaviampSettingIds.AppSyncNow, NaviampSettingIds.AppSyncExportLocal, NaviampSettingIds.AppSyncImport,
        ).forEach { id ->
            assertFalse(available(id, none), id.value)
            assertTrue(available(id, all), id.value)
        }
        assertFalse(
            available(NaviampSettingIds.AppSyncNow, all.copy(capabilities = all.capabilities.copy(fileSelection = false))),
        )
    }

    @Test fun hostStateHidesItsSettings() {
        val present = phone.copy(
            connectAvailable = true,
            host = NaviampSettingsHostState(
                outputDeviceSelection = true, downloadLocations = true, cacheLocations = true,
                connectProblem = true, canAdvertise = true, canDiscover = true, controllingDevice = true,
                trustedDevices = true, debugReport = true, statsForNerds = true, updateOffer = true,
            ),
        )
        listOf(
            NaviampSettingIds.AudioQualityOutputDevice, NaviampSettingIds.DownloadsLocation, NaviampSettingIds.CacheLocation,
            NaviampSettingIds.DevicesRecovery, NaviampSettingIds.DevicesShowCode, NaviampSettingIds.DevicesConnectDevice,
            NaviampSettingIds.DevicesStopControlling, NaviampSettingIds.DevicesTrustedDevices,
            NaviampSettingIds.DiagnosticsDebugLog, NaviampSettingIds.DiagnosticsClearDebugLog,
            NaviampSettingIds.DiagnosticsStatsForNerds, NaviampSettingIds.AboutUpdateOffer,
        ).forEach { id ->
            assertFalse(available(id, phone.copy(connectAvailable = true)), id.value)
            assertTrue(available(id, present), id.value)
        }
        val cannotDiscover = present.copy(host = present.host.copy(canDiscover = false))
        assertTrue(available(NaviampSettingIds.DevicesStopControlling, cannotDiscover))
        assertFalse(available(NaviampSettingIds.DevicesStopControlling, cannotDiscover.copy(television = true)))
    }

    @Test fun backgroundControlsFollowTheChosenStyle() {
        val byStyle = mapOf(
            AppBackgroundStyle.AlbumBlur to setOf(NaviampSettingIds.AppearanceAlbumBlur),
            AppBackgroundStyle.Aurora to setOf(
                NaviampSettingIds.AppearanceAuroraColorSteps, NaviampSettingIds.AppearanceAuroraAngle,
                NaviampSettingIds.AppearanceAuroraTone,
            ),
            AppBackgroundStyle.SingleColor to setOf(
                NaviampSettingIds.AppearanceColorHex, NaviampSettingIds.AppearanceColorHue,
                NaviampSettingIds.AppearanceColorSaturation, NaviampSettingIds.AppearanceColorBrightness,
            ),
        )
        byStyle.forEach { (style, expected) ->
            val context = phone.copy(interfaceSettings = InterfaceSettings(appBackgroundStyle = style))
            val controls = byStyle.values.flatten()
            assertEquals(expected, controls.filter { shown(it, context) }.toSet(), style.name)
            assertTrue(controls.all { available(it, context) }, style.name)
        }
        byStyle.values.flatten().forEach { id ->
            assertEquals(NaviampSettingIds.AppearanceBackground, definition(id).dependsOn, id.value)
        }
    }

    @Test fun crossfadeLengthIsShownOnlyForCrossfadeExceptOnTelevision() {
        val capable = NaviampShellCapabilitiesUi(crossfade = true)
        val gapless = phone.copy(capabilities = capable)
        val crossfade = gapless.copy(playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5))
        val id = NaviampSettingIds.PlaybackCrossfadeLength
        assertTrue(available(id, gapless))
        assertFalse(definition(id).visible(gapless))
        assertFalse(shown(id, gapless))
        assertTrue(available(id, crossfade))
        assertTrue(definition(id).visible(crossfade))
        assertTrue(shown(id, crossfade))
        assertTrue(shown(id, gapless.copy(television = true)))
        assertFalse(available(id, crossfade.copy(capabilities = phone.capabilities)))
        assertFalse(available(id, crossfade.copy(capabilities = phone.capabilities, television = true)))
        assertFalse(shown(id, crossfade.copy(capabilities = phone.capabilities, television = true)))
    }

    @Test fun missingPlaybackCapabilitiesDisableSettingsAndHideThemOnTelevision() {
        val none = phone.copy(
            capabilities = NaviampShellCapabilitiesUi(replayGain = false, gapless = false, crossfade = false),
            playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5),
        )
        val all = none.copy(capabilities = NaviampShellCapabilitiesUi(replayGain = true, gapless = true, crossfade = true))
        listOf(
            NaviampSettingIds.PlaybackLoudnessLeveling, NaviampSettingIds.PlaybackTransition,
        ).forEach { id ->
            assertTrue(available(id, none), id.value)
            assertFalse(enabled(id, none), id.value)
            assertFalse(available(id, none.copy(television = true)), id.value)
            assertTrue(available(id, all.copy(television = true)), id.value)
            assertTrue(enabled(id, all), id.value)
        }
        listOf(
            NaviampSettingIds.PlaybackReplayGainPreamp, NaviampSettingIds.PlaybackReplayGainInspector,
            NaviampSettingIds.PlaybackEqualizer,
        ).forEach { id -> assertTrue(available(id, none), id.value) }
        assertFalse(enabled(NaviampSettingIds.PlaybackEqualizer, none))
        assertFalse(enabled(NaviampSettingIds.PlaybackReplayGainPreamp, none))
        assertFalse(enabled(NaviampSettingIds.PlaybackReplayGainInspector, none))
        assertTrue(enabled(NaviampSettingIds.PlaybackReplayGainInspector, all))
    }

    @Test fun transitionIsDisabledOnlyWithoutGaplessAndCrossfade() {
        listOf(false, true).forEach { gapless ->
            listOf(false, true).forEach { crossfade ->
                val context = phone.copy(capabilities = NaviampShellCapabilitiesUi(gapless = gapless, crossfade = crossfade))
                assertTrue(available(NaviampSettingIds.PlaybackTransition, context))
                assertEquals(
                    gapless || crossfade,
                    enabled(NaviampSettingIds.PlaybackTransition, context),
                    "gapless=$gapless crossfade=$crossfade",
                )
            }
        }
    }

    @Test fun onlyRowsHiddenByAnotherSettingAreEverInvisible() {
        val contexts = AppBackgroundStyle.entries.flatMap { style ->
            listOf(true, false).flatMap { on ->
                listOf(0, 5).map { seconds ->
                    phone.copy(
                        interfaceSettings = InterfaceSettings(appBackgroundStyle = style, checkForUpdates = on),
                        playback = PlaybackSettings(gaplessEnabled = seconds == 0, crossfadeDurationSeconds = seconds),
                    )
                }
            }
        }
        val hideable = definitions.filter { d -> contexts.any { !d.visible(it) } }
        assertEquals(
            setOf(
                NaviampSettingIds.PlaybackCrossfadeLength, NaviampSettingIds.AppUpdateChannel,
                NaviampSettingIds.AppearanceAlbumBlur, NaviampSettingIds.AppearanceAuroraTone,
                NaviampSettingIds.AppearanceAuroraColorSteps, NaviampSettingIds.AppearanceAuroraAngle,
                NaviampSettingIds.AppearanceColorHex, NaviampSettingIds.AppearanceColorHue,
                NaviampSettingIds.AppearanceColorSaturation, NaviampSettingIds.AppearanceColorBrightness,
            ),
            hideable.map { it.id }.toSet(),
        )
        hideable.forEach { d ->
            assertNotNull(d.dependsOn, d.id.value)
            assertNotNull(d.dependencyExplanation, d.id.value)
        }
        // What exists on a device never changes with a setting's value.
        assertEquals(1, contexts.map { NaviampSettingsCatalog.available(it) }.distinct().size)
    }

    @Test fun settingsUnderAnOffParentAreDisabledNotHidden() {
        val off = phone.copy(
            interfaceSettings = InterfaceSettings(
                showArtistTopTracks = false,
                showArtistPlaylists = false,
                nowPlaying = InterfaceSettings().nowPlaying.copy(showAlbumYear = false),
            ),
            playback = PlaybackSettings(sonicAutoplayEnabled = false),
            cache = CacheSettings(audioCachingEnabled = false, waveformsEnabled = false),
        )
        val on = phone.copy(
            interfaceSettings = InterfaceSettings(
                artistPage = ArtistPageDisplaySettings(style = ArtistPageStyle.Immersive),
            ),
            playback = PlaybackSettings(sonicAutoplayEnabled = true),
        )
        mapOf(
            NaviampSettingIds.LibraryArtistTopTracksLimit to NaviampSettingIds.LibraryArtistTopTracks,
            NaviampSettingIds.LibraryArtistPlaylistLayout to NaviampSettingIds.LibraryArtistPlaylists,
            NaviampSettingIds.LibraryArtistLogos to NaviampSettingIds.LibraryArtistPageStyle,
            NaviampSettingIds.LibraryFanartTvKey to NaviampSettingIds.LibraryArtistPageStyle,
            NaviampSettingIds.NowPlayingAlbumYearFormat to NaviampSettingIds.NowPlayingShowAlbumYear,
            NaviampSettingIds.NowPlayingWaveformDetail to NaviampSettingIds.NowPlayingWaveforms,
            NaviampSettingIds.RadioAutoplayMinimumTracks to NaviampSettingIds.RadioAutoplay,
            NaviampSettingIds.CachePrefetchUnmetered to NaviampSettingIds.CacheEnabled,
            NaviampSettingIds.CachePrefetchMetered to NaviampSettingIds.CacheEnabled,
        ).forEach { (id, parent) ->
            assertEquals(parent, definition(id).dependsOn, id.value)
            assertTrue(shown(id, off), id.value)
            assertFalse(enabled(id, off), id.value)
            assertTrue(enabled(id, on), id.value)
        }
        assertTrue(enabled(NaviampSettingIds.NowPlayingWaveformDetail, off.copy(television = true)))
        assertTrue(enabled(NaviampSettingIds.CacheStorageBudget, off))
        assertTrue(enabled(NaviampSettingIds.LyricsDownloadTiming, off))
    }

    @Test fun updateChannelIsHiddenWhenNotificationsAreOff() {
        val off = phone.copy(interfaceSettings = InterfaceSettings(checkForUpdates = false))
        assertTrue(shown(NaviampSettingIds.AppUpdateChannel, phone))
        assertTrue(available(NaviampSettingIds.AppUpdateChannel, off))
        assertFalse(shown(NaviampSettingIds.AppUpdateChannel, off))
        assertEquals(NaviampSettingIds.AppUpdateNotifications, definition(NaviampSettingIds.AppUpdateChannel).dependsOn)
    }

    @Test fun connectingDisablesConnectionAndSyncActions() {
        val connecting = phone.copy(host = NaviampSettingsHostState(connecting = true))
        listOf(
            NaviampSettingIds.ServersConnections, NaviampSettingIds.ServersNewConnection, NaviampSettingIds.AppSyncAuto,
            NaviampSettingIds.AppSyncChooseFolder, NaviampSettingIds.AppSyncNow, NaviampSettingIds.AppSyncExportLocal,
            NaviampSettingIds.AppSyncImport,
        ).forEach { id ->
            assertTrue(enabled(id, phone), id.value)
            assertFalse(enabled(id, connecting), id.value)
        }
    }

    @Test fun similarityTestNeedsAProviderAndAnIdleTest() {
        val id = NaviampSettingIds.RadioSimilarityTest
        val ready = NaviampSettingsHostState(similarityTestSupported = true)
        assertTrue(available(id, phone))
        assertFalse(enabled(id, phone))
        assertTrue(enabled(id, phone.copy(host = ready)))
        assertFalse(enabled(id, phone.copy(host = ready.copy(similarityTestRunning = true))))
    }

    @Test fun televisionOnlySettingsAreUnavailableElsewhere() {
        val host = NaviampSettingsHostState(sourceStatus = true, serverVersion = true)
        listOf(
            NaviampSettingIds.NowPlayingKeepTvControlsVisible, NaviampSettingIds.ServersEditCurrent,
            NaviampSettingIds.ServersStatus, NaviampSettingIds.DiagnosticsServerVersion,
            NaviampSettingIds.DiagnosticsConnectionStatus,
        ).forEach { id ->
            assertFalse(available(id, phone.copy(host = host)), id.value)
            assertTrue(available(id, television.copy(host = host)), id.value)
        }
        listOf(
            NaviampSettingIds.ServersStatus, NaviampSettingIds.DiagnosticsServerVersion,
            NaviampSettingIds.DiagnosticsConnectionStatus,
        ).forEach { id -> assertFalse(available(id, television), id.value) }
        assertFalse(enabled(NaviampSettingIds.ServersEditCurrent, television))
        assertTrue(enabled(NaviampSettingIds.ServersEditCurrent, television.copy(host = NaviampSettingsHostState(connected = true))))
    }

    @Test fun televisionCategoriesMatchTheInventory() {
        assertEquals(
            televisionIds,
            definitions.filter { it.televisionCategory != null }
                .groupBy({ it.televisionCategory!! }, { it.id.value }).mapValues { it.value.toSet() },
        )
        assertTrue(NaviampSettingsCatalog.available(television).all { it.televisionCategory != null })
    }

    @Test fun advancedAudioHoldsMatchingAndResampling() {
        assertEquals(
            setOf(NaviampSettingIds.AudioQualitySampleRateMatching, NaviampSettingIds.AudioQualityResamplingQuality),
            definitions.filter { it.advanced }.map { it.id }.toSet(),
        )
        assertEquals(
            definitions.filter { it.advanced },
            definitions.filter { it.section == NaviampSettingsSections.AdvancedAudio },
        )
    }

    @Test fun secretsAreMarkedPrivate() {
        val private = definitions.filter { it.private }
        assertEquals(
            setOf(
                NaviampSettingIds.LibraryFanartTvKey, NaviampSettingIds.DevicesDeviceName,
                NaviampSettingIds.DevicesTrustedDevices, NaviampSettingIds.ServersConnections,
            ),
            private.map { it.id }.toSet(),
        )
        val withKey = phone.copy(
            interfaceSettings = InterfaceSettings(
                artistPage = ArtistPageDisplaySettings(ArtistPageStyle.Immersive, fanartTvPersonalKey = "secret-key"),
            ),
        )
        private.forEach { assertNull(it.value(withKey), it.id.value) }
        assertTrue(definitions.none { "secret-key" in it.value(withKey).toString() })
    }

    @Test fun crossfadeLengthDependsOnTransition() {
        val d = NaviampSettingsCatalog.definition(NaviampSettingIds.PlaybackCrossfadeLength)!!
        assertEquals(NaviampSettingIds.PlaybackTransition, d.dependsOn)
        assertEquals(Res.string.settings3_requires_crossfade, d.dependencyExplanation)
    }

    @Test fun everyDependencyIsDefinedAndExplained() {
        definitions.forEach { d ->
            assertEquals(d.dependsOn == null, d.dependencyExplanation == null, d.id.value)
            d.dependsOn?.let { definition(it) }
        }
    }

    @Test fun currentValuesComeFromStoredState() {
        val stored = phone.copy(
            interfaceSettings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.AlbumBlur, squareAlbumArtwork = true),
            playback = PlaybackSettings(
                gaplessEnabled = false,
                crossfadeDurationSeconds = 5,
                replayGainMode = ReplayGainMode.Track,
                sampleRateMatching = SampleRateMatching.Smart,
                wifiStreamingQuality = StreamQualityPreference(StreamQualityMode.Transcode, StreamingCodec.Opus, 192),
            ),
        )
        assertEquals(naviampLabel(Res.string.settings_crossfade_title), value(NaviampSettingIds.PlaybackTransition, stored))
        assertEquals(naviampLabel(Res.string.settings_seconds_short, 5), value(NaviampSettingIds.PlaybackCrossfadeLength, stored))
        assertEquals(naviampLabel(Res.string.tv_track), value(NaviampSettingIds.PlaybackLoudnessLeveling, stored))
        assertEquals(naviampLabel(Res.string.tv_smart), value(NaviampSettingIds.AudioQualitySampleRateMatching, stored))
        assertEquals(naviampLabel(Res.string.tv_album_blur), value(NaviampSettingIds.AppearanceBackground, stored))
        assertEquals(naviampLabel(Res.string.tv_on), value(NaviampSettingIds.AppearanceSquareAlbumArtwork, stored))
        assertEquals(naviampLabel(Res.string.common_off), value(NaviampSettingIds.AppearanceSquareAlbumArtwork, phone))
        assertEquals(naviampLabel(Res.string.settings_gapless_title), value(NaviampSettingIds.PlaybackTransition, phone))
        assertEquals(naviampLabel(Res.string.settings_quality_maximum), value(NaviampSettingIds.AudioQualityWifi, phone))
        assertEquals(
            naviampLabel(
                Res.string.smart_playlist_summary_predicate,
                NaviampLabel.Resolved("Opus"),
                naviampLabel(Res.string.settings_quality_kbps, 192),
            ),
            value(NaviampSettingIds.AudioQualityWifi, stored),
        )
        val off = phone.copy(playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 0))
        assertEquals(naviampLabel(Res.string.common_off), value(NaviampSettingIds.PlaybackTransition, off))
    }

    @Test fun auroraToneUsesTheWordingOfItsPage() {
        val balanced = phone.copy(interfaceSettings = InterfaceSettings(auroraTone = AuroraTone.Dark))
        assertEquals(naviampLabel(Res.string.aurora_tone_balanced), value(NaviampSettingIds.AppearanceAuroraTone, balanced))
    }

    @Test fun anUnofferedCrossfadeLengthIsShownAsStored() {
        val imported = phone.copy(playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 7))
        assertEquals(naviampLabel(Res.string.settings_seconds_short, 7), value(NaviampSettingIds.PlaybackCrossfadeLength, imported))
    }

    @Test fun everyToggleAndChoiceShowsItsValue() {
        // Storage locations and the sync switch live in host state the catalog context does not carry.
        val hostValued = setOf(NaviampSettingIds.DownloadsLocation, NaviampSettingIds.CacheLocation, NaviampSettingIds.AppSyncAuto)
        definitions.filter {
            it.control in setOf(NaviampSettingControl.Toggle, NaviampSettingControl.Choice, NaviampSettingControl.Slider)
        }.forEach { d -> assertEquals(d.id in hostValued, d.value(phone) == null, d.id.value) }
    }

    /** The setting IDs in docs/verification/878-settings-inventory.md, in its order. */
    private val inventoryIds: List<String>
        get() = listOf(
            "servers.connections",
            "servers.new_connection",
            "app.sync_auto",
            "app.sync_choose_folder",
            "app.sync_now",
            "app.sync_export_local",
            "app.sync_import",
            "app.language",
            "playback.remove_played_tracks",
            "playback.resume_on_output_reconnect",
            "playback.previous_button",
            "playback.up_next_selection",
            "appearance.square_album_artwork",
            "now_playing.fill_artwork",
            "now_playing.show_album_year",
            "now_playing.album_year_format",
            "now_playing.show_track_cover",
            "now_playing.show_audio_info",
            "now_playing.show_playback_source",
            "now_playing.show_volume_bar",
            "now_playing.split_background_opacity",
            "now_playing.scroll_title",
            "now_playing.scroll_artist",
            "now_playing.scroll_album",
            "now_playing.waveforms",
            "now_playing.waveform_detail",
            "lyrics.online",
            "lyrics.download_timing",
            "lyrics.display_timing",
            "lyrics.search_order",
            "radio.method",
            "radio.minimum_tracks",
            "radio.autoplay",
            "radio.autoplay_minimum_tracks",
            "radio.similarity_test",
            "appearance.background",
            "appearance.album_blur",
            "appearance.aurora_color_steps",
            "appearance.aurora_angle",
            "appearance.aurora_tone",
            "appearance.color_hex",
            "appearance.color_hue",
            "appearance.color_saturation",
            "appearance.color_brightness",
            "appearance.font",
            "library.album_presentation",
            "library.album_sort_order",
            "library.separate_release_types",
            "library.home_sections",
            "library.artist_information",
            "library.artist_top_tracks",
            "library.artist_top_tracks_limit",
            "library.artist_playlists",
            "library.artist_playlist_layout",
            "library.artist_appearance_layout",
            "library.artist_page_style",
            "library.artist_logos",
            "library.fanart_tv_key",
            "about.fanart_tv_credit",
            "app.keyboard_shortcuts",
            "library.album_information",
            "now_playing.swipe_library_right",
            "now_playing.swipe_library_left",
            "now_playing.swipe_queue_right",
            "now_playing.swipe_queue_left",
            "now_playing.swipe_related_right",
            "now_playing.swipe_related_left",
            "now_playing.swipe_playlist_edit_right",
            "now_playing.swipe_playlist_edit_left",
            "now_playing.swipe_downloads_right",
            "now_playing.swipe_downloads_left",
            "playback.start_on_launch",
            "app.keep_screen_awake",
            "appearance.hover_tooltips",
            "app.update_notifications",
            "app.update_channel",
            "audio_quality.output_device",
            "audio_quality.sample_rate_matching",
            "audio_quality.resampling_quality",
            "audio_quality.stereo_downmix",
            "audio_quality.wifi",
            "audio_quality.mobile_data",
            "audio_quality.upgrade_cached",
            "playback.loudness_leveling",
            "playback.replay_gain_preamp",
            "playback.replay_gain_inspector",
            "playback.transition",
            "playback.crossfade_length",
            "playback.album_defaults",
            "playback.sleep_timer_fade",
            "playback.equalizer",
            "library.radio_djs",
            "downloads.quality",
            "downloads.playback_preference",
            "downloads.mobile_data",
            "downloads.offline_mode",
            "downloads.storage_budget",
            "downloads.location",
            "downloads.storage_summary",
            "cache.enabled",
            "cache.prefetch_unmetered",
            "cache.prefetch_metered",
            "cache.storage_budget",
            "cache.location",
            "cache.storage_summary",
            "devices.device_name",
            "devices.recovery",
            "devices.show_code",
            "devices.connect_device",
            "devices.stop_controlling",
            "devices.trusted_devices",
            "diagnostics.debug_logging",
            "diagnostics.debug_log",
            "diagnostics.clear_debug_log",
            "diagnostics.report",
            "diagnostics.stats_for_nerds",
            "diagnostics.refresh_library",
            "diagnostics.clear_cache",
            "diagnostics.clear_library",
            "diagnostics.reset_database",
            "about.version",
            "about.install_source",
            "about.update_offer",
            "about.thanks",
            "about.licenses",
            "about.changelog",
            "now_playing.keep_tv_controls_visible",
            "servers.edit_current",
            "servers.status",
            "diagnostics.server_version",
            "diagnostics.connection_status",
        )

    /** The TV sheet rows in docs/verification/878-settings-inventory.md. */
    private val televisionIds: Map<TelevisionSettingsCategory, Set<String>>
        get() = mapOf(
            TelevisionSettingsCategory.Sources to setOf(
                "servers.connections",
                "servers.edit_current",
                "servers.new_connection",
                "servers.status",
            ),
            TelevisionSettingsCategory.Home to setOf(
                "library.home_sections",
            ),
            TelevisionSettingsCategory.Display to setOf(
                "app.language",
                "appearance.font",
                "app.keep_screen_awake",
                "appearance.background",
                "library.album_sort_order",
                "appearance.square_album_artwork",
                "library.separate_release_types",
                "library.artist_page_style",
                "library.artist_logos",
                "now_playing.waveform_detail",
                "now_playing.show_album_year",
                "now_playing.show_audio_info",
                "now_playing.show_playback_source",
                "now_playing.show_track_cover",
                "now_playing.keep_tv_controls_visible",
                "appearance.aurora_tone",
                "appearance.aurora_color_steps",
                "appearance.aurora_angle",
                "appearance.album_blur",
                "appearance.color_hue",
                "appearance.color_saturation",
                "appearance.color_brightness",
            ),
            TelevisionSettingsCategory.Playback to setOf(
                "radio.method",
                "radio.minimum_tracks",
                "radio.autoplay",
                "radio.autoplay_minimum_tracks",
                "radio.similarity_test",
                "playback.loudness_leveling",
                "playback.transition",
                "playback.crossfade_length",
                "playback.album_defaults",
                "playback.sleep_timer_fade",
                "audio_quality.sample_rate_matching",
                "audio_quality.stereo_downmix",
                "playback.remove_played_tracks",
            ),
            TelevisionSettingsCategory.Lyrics to setOf(
                "lyrics.online",
                "lyrics.download_timing",
                "lyrics.display_timing",
            ),
            TelevisionSettingsCategory.Devices to setOf(
                "devices.device_name",
                "devices.recovery",
                "devices.show_code",
                "devices.stop_controlling",
                "devices.connect_device",
                "devices.trusted_devices",
            ),
            TelevisionSettingsCategory.Diagnostics to setOf(
                "diagnostics.stats_for_nerds",
                "diagnostics.refresh_library",
                "diagnostics.server_version",
                "diagnostics.connection_status",
                "diagnostics.report",
            ),
            TelevisionSettingsCategory.About to setOf(
                "about.version",
                "about.install_source",
                "about.update_offer",
                "about.thanks",
                "about.changelog",
                "about.fanart_tv_credit",
            ),
        )
}
