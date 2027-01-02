package app.naviamp.domain.settings
import app.naviamp.domain.radio.withRadioSimilarityMethod

import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.cache.ProviderMediaSourceRepository
import app.naviamp.domain.provider.ProviderIdNavidrome
import app.naviamp.domain.provider.ProviderIdSubsonic
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.radio.RadioDjPreset
import app.naviamp.domain.radio.RadioDjPresetRepository
import app.naviamp.domain.source.MediaSourceIdentity
import app.naviamp.domain.source.ConnectionHeaderDefinition
import app.naviamp.domain.source.ConnectionSecondaryUrl
import app.naviamp.domain.source.ConnectionTlsSettings
import app.naviamp.domain.source.SavedMediaSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsSyncMappingTest {
    @Test fun artistPageSettingsRoundTripThroughExportImportAndSync() {
        for (style in ArtistPageStyle.entries) for (logos in listOf(false, true)) {
            val settings = InterfaceSettings(artistPage = ArtistPageDisplaySettings(style = style, showArtistLogos = logos))
            val document = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(interfaceSettings = settings), 1L, "test")
            val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
            assertEquals(settings, applied.interfaceSettings)
        }
    }

    @Test fun fanartTvPersonalKeyRoundTripsThroughExportImportAndSync() {
        for (key in listOf("", "0123abcd")) {
            val settings = InterfaceSettings(artistPage = ArtistPageDisplaySettings(fanartTvPersonalKey = key))
            val document = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(interfaceSettings = settings), 1L, "test")
            val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
            assertEquals(key, applied.interfaceSettings.artistPage.fanartTvPersonalKey)
        }
    }

    @Test fun importedFanartTvPersonalKeyIsTrimmedAndBlankMeansNone() {
        val settings = InterfaceSettings(artistPage = ArtistPageDisplaySettings(fanartTvPersonalKey = "  0123abcd 	"))
        val encoded = SettingsSyncJson.encode(
            buildSettingsSyncDocument(SettingsSyncLocalSnapshot(interfaceSettings = settings), 1L, "test"))
        val applied = applySettingsSyncDocument(SettingsSyncJson.decode(encoded),
            RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
        assertEquals("0123abcd", applied.interfaceSettings.artistPage.fanartTvPersonalKey)
        assertEquals("", ArtistPageDisplaySettings(fanartTvPersonalKey = "   ").normalized().fanartTvPersonalKey)
        assertEquals("", InterfaceSettings(artistPage = ArtistPageDisplaySettings(fanartTvPersonalKey = " ")).normalized()
            .artistPage.fanartTvPersonalKey)
    }

    @Test fun olderExportsHaveNoFanartTvPersonalKey() {
        val decoded = SettingsSyncJson.decode("""{"preferences":{"interfaceSettings":{"artistPage":{"style":"Immersive"}}}}""")
        assertEquals("", decoded.preferences.interfaceSettings.artistPage.fanartTvPersonalKey)
        assertEquals(ArtistPageStyle.Immersive, decoded.preferences.interfaceSettings.artistPage.style)
    }

    @Test fun fanartTvPersonalKeyIsRedactedFromLogs() {
        val text = ArtistPageDisplaySettings(fanartTvPersonalKey = "0123abcd").toString()
        assertFalse("0123abcd" in text, text)
        assertTrue("<redacted>" in text, text)
    }

    @Test fun olderExportsDefaultToStandardWithLogos() {
        assertEquals(ArtistPageDisplaySettings(), SettingsSyncJson.decode("{}").preferences.interfaceSettings.artistPage)
        assertEquals(ArtistPageStyle.Standard, ArtistPageDisplaySettings().style)
        assertTrue(ArtistPageDisplaySettings().showArtistLogos)
    }

    @Test fun unknownArtistPageStyleImportsAsStandard() {
        val settings = InterfaceSettings(squareAlbumArtwork = true,
            artistPage = ArtistPageDisplaySettings(style = ArtistPageStyle.Immersive, showArtistLogos = false))
        val encoded = SettingsSyncJson.encode(
            buildSettingsSyncDocument(SettingsSyncLocalSnapshot(interfaceSettings = settings), 1L, "newer"))
        assertTrue("\"Immersive\"" in encoded, encoded)

        val decoded = SettingsSyncJson.decode(encoded.replace("\"Immersive\"", "\"Cinematic\"")).preferences.interfaceSettings

        assertEquals(ArtistPageStyle.Standard, decoded.artistPage.style)
        assertFalse(decoded.artistPage.showArtistLogos)
        assertTrue(decoded.squareAlbumArtwork)
    }

    @Test fun portableMixerPreferencesSurviveImportReexportAndNormalization() {
        for (gapless in listOf(false, true)) {
            val requested = PlaybackSettings(gaplessEnabled = gapless, crossfadeDurationSeconds = 99,
                stereoDownmixEnabled = true, replayGainPreampDb = 999f)
            val document = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(playback = requested), 1L, "sender")
            val imported = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
            val reexported = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(playback = imported.playbackSettings), 2L, "receiver")
            val restored = SettingsSyncJson.decode(SettingsSyncJson.encode(reexported)).preferences.playback
            assertEquals(gapless, restored.gaplessEnabled)
            assertEquals(12, restored.crossfadeDurationSeconds)
            assertTrue(restored.stereoDownmixEnabled)
            assertEquals(MaxReplayGainPreampDb, restored.replayGainPreampDb)
        }
    }

    @Test fun importKeepsTheReceivingDevicesLocalPlaybackSettings() {
        val sender = PlaybackSettings(volumePercent = 20, debugLoggingEnabled = true, allowMobileDownloads = true,
            outputDevice = AudioOutputDevicePreference(AudioOutputDeviceMode.Pinned, "sender-device", "Sender speakers"), gaplessEnabled = false)
        val document = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(playback = sender), 1L, "sender")
        val local = PlaybackSettings(volumePercent = 34, debugLoggingEnabled = true, allowMobileDownloads = true,
            outputDevice = AudioOutputDevicePreference(AudioOutputDeviceMode.Pinned, "local-device", "Local speakers"))
        val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
            RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository(), localPlayback = local).playbackSettings
        assertEquals(34, applied.volumePercent)
        assertEquals(local.outputDevice, applied.outputDevice)
        assertTrue(applied.debugLoggingEnabled)
        assertTrue(applied.allowMobileDownloads)
        assertFalse(applied.gaplessEnabled, "Portable playback preferences still come from the document")
        val older = applySettingsSyncDocument(SettingsSyncJson.decode("""{"preferences":{"playback":{"volumePercent":100}}}"""),
            RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository(), localPlayback = local).playbackSettings
        assertEquals(34, older.volumePercent, "Older exports never override this device's volume")
    }

    @Test fun importLeavesLocalDebugLoggingOffWhenTheSenderHasItOn() {
        val document = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(playback = PlaybackSettings(debugLoggingEnabled = true)), 1L, "sender")
        val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
            RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository(),
            localPlayback = PlaybackSettings(debugLoggingEnabled = false)).playbackSettings
        assertFalse(applied.debugLoggingEnabled)
    }

    @Test fun importLeavesLocalDebugLoggingOnWhenTheSenderHasItOff() {
        val document = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(playback = PlaybackSettings(debugLoggingEnabled = false)), 1L, "sender")
        val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
            RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository(),
            localPlayback = PlaybackSettings(debugLoggingEnabled = true)).playbackSettings
        assertTrue(applied.debugLoggingEnabled)
    }

    @Test fun artworkFillAndCornersAreIndependentPortablePreferences() {
        for (square in listOf(false, true)) for (fill in listOf(false, true)) {
            val settings = InterfaceSettings(squareAlbumArtwork = square,
                nowPlaying = NowPlayingDisplaySettings(fillArtworkArea = fill, splitPaneBackgroundOpacityPercent = 999))
            val document = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(interfaceSettings = settings), 1L, "test")
            val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
            assertEquals(square, applied.interfaceSettings.squareAlbumArtwork)
            assertEquals(fill, applied.interfaceSettings.nowPlaying.fillArtworkArea)
            assertEquals(100, applied.interfaceSettings.nowPlaying.splitPaneBackgroundOpacityPercent)
        }
        assertFalse(SettingsSyncJson.decode("{}").preferences.interfaceSettings.nowPlaying.fillArtworkArea)
    }
    @Test fun squareAlbumArtworkAppliesThroughPortableExportImportAndDefaultsForOlderExports() {
        for (square in listOf(false, true)) {
            val settings = InterfaceSettings(squareAlbumArtwork = square)
            val document = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(interfaceSettings = settings), 1L, "test")
            val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
            assertEquals(settings, applied.interfaceSettings)
        }
        assertFalse(SettingsSyncJson.decode("{}").preferences.interfaceSettings.squareAlbumArtwork)
    }
    @Test fun aurralConnectionIdentityAndTlsPreferenceRoundTripWithoutSecrets() {
        val source = savedSource().copy(providerId = app.naviamp.domain.provider.ProviderIdAurral,
            password = "account-secret", nativeToken = "session-secret",
            tlsSettings = app.naviamp.domain.source.ConnectionTlsSettings(insecureSkipTlsVerification = true))
        val encoded = SettingsSyncJson.encode(buildSettingsSyncDocument(
            SettingsSyncLocalSnapshot(serverProfiles = listOf(source)), 1L, "test"))
        assertFalse(encoded.contains("account-secret"))
        assertFalse(encoded.contains("session-secret"))
        val restored = SettingsSyncJson.decode(encoded).serverProfiles.single().toConnectionFormState()
        assertEquals(app.naviamp.domain.provider.ProviderIdAurral, restored.providerId)
        assertTrue(restored.skipTlsVerification)
        assertEquals(listOf("folder-one", "folder-two"), restored.selectedMusicFolderIds)
    }
    @Test fun independentArtistSectionLayoutsApplyThroughSettingsSync() {
        for (playlists in AlbumCollectionLayout.entries) for (appearances in AlbumCollectionLayout.entries) {
            val settings = InterfaceSettings(artistPlaylistLayout = playlists, artistAppearanceAlbumLayout = appearances)
            val document = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(interfaceSettings = settings), 1L, "test")
            val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
            assertEquals(settings, applied.interfaceSettings)
        }
    }
    @Test fun artistPlaylistVisibilityIsAppliedFromPortableExportsAndOlderDefaults() {
        for (enabled in listOf(false, true)) {
            val exported = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(
                interfaceSettings = InterfaceSettings(showArtistPlaylists = enabled)), 1L, "test")
            val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(exported)),
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
            assertEquals(enabled, applied.interfaceSettings.showArtistPlaylists)
        }
        val older = applySettingsSyncDocument(SettingsSyncJson.decode("{}"),
            RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
        assertTrue(older.interfaceSettings.showArtistPlaylists)
    }

    @Test fun artistTopTracksApplyThroughExportImportAndSync() {
        for (visible in listOf(true, false)) for (limit in ArtistTopTracksLimits) {
            val settings = InterfaceSettings(showArtistTopTracks = visible, artistTopTracksLimit = limit)
            val document = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(interfaceSettings = settings), 1L, "test")
            val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
            assertEquals(settings, applied.interfaceSettings)
        }
    }
    @Test fun explicitRadioMethodsAndAutoplaySurvivePortableExportImportAndSync() {
        for (method in app.naviamp.domain.radio.RadioSimilarityMethod.entries) {
            val settings = PlaybackSettings().withRadioSimilarityMethod(method)
                .copy(sonicAutoplayEnabled = true, radioMinimumTracks = 40, sonicAutoplayMinimumTracks = 70)
            val exported = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(playback = settings), 1L, "test")
            val restored = SettingsSyncJson.decode(SettingsSyncJson.encode(exported))
            val applied = applySettingsSyncDocument(restored,
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository()).playbackSettings
            assertEquals(settings.sonicSimilarityEnabled, applied.sonicSimilarityEnabled)
            assertTrue(applied.sonicSimilarityPreferenceConfigured)
            assertTrue(applied.sonicAutoplayEnabled)
            assertEquals(40, applied.radioMinimumTracks)
            assertEquals(70, applied.sonicAutoplayMinimumTracks)
        }
        assertFalse(SettingsSyncJson.decode("{}").preferences.playback.effectiveSonicSimilarityEnabled())
        assertTrue(SettingsSyncJson.decode("""{"preferences":{"playback":{"sonicSimilarityEnabled":true}}}""")
            .preferences.playback.effectiveSonicSimilarityEnabled())
    }

    @Test
    fun albumDefaultsRoundTrip() {
        val defaults = app.naviamp.domain.playback.PlaybackProfile(
            transitionMode = app.naviamp.domain.playback.PlaybackTransitionMode.Crossfade,
            crossfadeDurationSeconds = 8,
            replayGainMode = app.naviamp.domain.playback.PlaybackReplayGainMode.Album,
        )
        val document = buildSettingsSyncDocument(
            SettingsSyncLocalSnapshot(playback = PlaybackSettings(albumDefaults = defaults)), 1L, "test")
        val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
            RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository()).playbackSettings
        assertEquals(defaults, applied.albumDefaults)
    }

    @Test
    fun resumeOnOutputReconnectRoundTripsAndDefaultsOffForOlderExports() {
        for (enabled in listOf(true, false)) {
            val document = buildSettingsSyncDocument(
                SettingsSyncLocalSnapshot(playback = PlaybackSettings(resumeOnOutputReconnect = enabled)), 1L, "test")
            val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository()).playbackSettings
            assertEquals(enabled, applied.resumeOnOutputReconnect)
        }
        assertFalse(SettingsSyncJson.decode("""{"preferences":{"playback":{"gaplessEnabled":true}}}""")
            .preferences.playback.resumeOnOutputReconnect)
    }

    @Test
    fun sleepTimerFadeRoundTripsWithOlderDefaultsAndImportedNormalization() {
        for (minutes in listOf(0, 1, 3, 5, 10)) {
            val document = buildSettingsSyncDocument(
                SettingsSyncLocalSnapshot(playback = PlaybackSettings(sleepTimerFadeMinutes = minutes)), 1L, "test")
            val applied = applySettingsSyncDocument(SettingsSyncJson.decode(SettingsSyncJson.encode(document)),
                RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository()).playbackSettings
            assertEquals(minutes, applied.sleepTimerFadeMinutes)
        }
        assertEquals(0, SettingsSyncJson.decode("""{"preferences":{"playback":{"gaplessEnabled":true}}}""")
            .preferences.playback.sleepTimerFadeMinutes)
        for ((raw, expected) in listOf(Int.MIN_VALUE to 0, -1 to 0, 2 to 1, 4 to 3, 9 to 5, 11 to 10, Int.MAX_VALUE to 10)) {
            val imported = SettingsSyncJson.decode("""{"preferences":{"playback":{"sleepTimerFadeMinutes":$raw}}}""")
            assertEquals(expected, imported.preferences.playback.sleepTimerFadeMinutes)
        }
    }

    @Test
    fun independentRadioBatchSizesArePortableAndAppliedNormalized() {
        val exported = buildSettingsSyncDocument(SettingsSyncLocalSnapshot(
            playback = PlaybackSettings(radioMinimumTracks = 30, sonicAutoplayMinimumTracks = 80)), 1L, "test")
        val restored = SettingsSyncJson.decode(SettingsSyncJson.encode(exported))
        val applied = applySettingsSyncDocument(restored,
            RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository())
        assertEquals(30, applied.playbackSettings.radioMinimumTracks)
        assertEquals(80, applied.playbackSettings.sonicAutoplayMinimumTracks)
        val raw = restored.copy(preferences = restored.preferences.copy(playback =
            PlaybackSettings(radioMinimumTracks = -1, sonicAutoplayMinimumTracks = 999)))
        val normalized = applySettingsSyncDocument(raw,
            RecordingProviderMediaSourceRepository(), RecordingRadioDjPresetRepository()).playbackSettings
        assertEquals(10, normalized.radioMinimumTracks)
        assertEquals(100, normalized.sonicAutoplayMinimumTracks)
    }

    @Test
    fun apiKeyProfileRoundTripsModeWithoutExportingTheKey() {
        val source = savedSource().copy(
            authenticationMode = app.naviamp.domain.source.SubsonicAuthApiKey,
            token = "nds_secret", password = null,
        )
        val encoded = SettingsSyncJson.encode(
            buildSettingsSyncDocument(SettingsSyncLocalSnapshot(serverProfiles = listOf(source)), 1L, "test"),
        )
        assertFalse(encoded.contains("nds_secret"))
        val restored = SettingsSyncJson.decode(encoded).serverProfiles.single()
        assertEquals(app.naviamp.domain.source.SubsonicAuthApiKey, restored.authenticationMode)
        assertEquals(app.naviamp.domain.source.SubsonicAuthApiKey, restored.toConnectionFormState().authenticationMode)
        assertEquals("", restored.toConnectionFormState().apiKey)
        assertEquals(app.naviamp.domain.source.SubsonicAuthToken,
            SettingsSyncJson.decode("""{"serverProfiles":[{"id":"old","displayName":"Old","username":"a","primaryUrl":"https://example.test"}]}""")
                .serverProfiles.single().authenticationMode)
    }

    @Test
    fun legacySyncedProfileWithoutProviderIdDefaultsToNavidrome() {
        val document = SettingsSyncJson.decode(
            """
            {
              "serverProfiles": [
                {
                  "id": "legacy",
                  "displayName": "Legacy server",
                  "username": "demo",
                  "primaryUrl": "https://legacy.example"
                }
              ]
            }
            """.trimIndent(),
        )

        assertEquals(ProviderIdNavidrome, document.serverProfiles.single().providerId)
        assertTrue(document.serverProfiles.single().selectedMusicFolderIds.isEmpty())
        assertEquals(
            ProviderIdNavidrome,
            document.serverProfiles.single().toConnectionFormState().providerId,
        )
    }

    @Test
    fun buildsPortableDocumentFromLocalSnapshotWithoutSecretsOrDeviceLocalPlaybackSettings() {
        val document = buildSettingsSyncDocument(
            snapshot = SettingsSyncLocalSnapshot(
                serverProfiles = listOf(savedSource()),
                playback = PlaybackSettings(
                    replayGainMode = ReplayGainMode.Track,
                    outputDevice = AudioOutputDevicePreference(
                        mode = AudioOutputDeviceMode.Pinned,
                        deviceId = "built-in-output",
                        deviceName = "Built-in Output",
                    ),
                    crossfadeDurationSeconds = 5,
                    volumePercent = 42,
                    debugLoggingEnabled = true,
                    allowMobileDownloads = true,
                ),
                visualizer = VisualizerSettings(selectedVisualizer = "AudioBars"),
            ),
            nowEpochMillis = 123L,
            deviceId = " desktop ",
        )

        val profile = document.serverProfiles.single()

        assertEquals(123L, document.updatedAtEpochMillis)
        assertEquals("desktop", document.lastWriterDeviceId)
        assertEquals("source_1", profile.id)
        assertEquals(ProviderIdNavidrome, profile.providerId)
        assertEquals("Goosepod", profile.displayName)
        assertEquals("ursasmar", profile.username)
        assertEquals("https://navidrome.lan", profile.primaryUrl)
        assertEquals("https://navidrome.tailnet", profile.secondaryUrls.single().url)
        assertEquals("Tailscale", profile.secondaryUrls.single().label)
        assertEquals(listOf("folder-one", "folder-two"), profile.selectedMusicFolderIds)
        val nonSecretHeader = profile.customHeaders.first { it.name == "X-Proxy-User" }
        assertEquals("ursasmar", nonSecretHeader.value)
        assertEquals(null, profile.customHeaders.first { it.name == "X-Secret" }.value)
        assertTrue(profile.tls.insecureSkipTlsVerification)
        assertEquals("/certs/navidrome.pem", profile.tls.customCertificatePath)
        assertEquals("/certs/client.p12", profile.tls.clientCertificateKeyStorePath)
        assertEquals(ReplayGainMode.Track, document.preferences.playback.replayGainMode)
        assertEquals(AudioOutputDevicePreference(), document.preferences.playback.outputDevice)
        assertEquals(5, document.preferences.playback.crossfadeDurationSeconds)
        assertEquals(100, document.preferences.playback.volumePercent)
        assertFalse(document.preferences.playback.debugLoggingEnabled)
        assertFalse(document.preferences.playback.allowMobileDownloads)
        assertEquals("AudioBars", document.preferences.visualizer.selectedVisualizer)
        assertFalse(SettingsSyncJson.encode(document).contains("native-token"))
        assertFalse(SettingsSyncJson.encode(document).contains("secret-password"))
        assertFalse(SettingsSyncJson.encode(document).contains("do-not-sync"))
    }

    @Test
    fun importedProfileBuildsConnectionFormThatStillRequiresLocalPassword() {
        val form = savedSource()
            .toSettingsSyncServerProfile()
            .toConnectionFormState(password = "new-password")

        assertEquals("Goosepod", form.displayName)
        assertEquals(ProviderIdNavidrome, form.providerId)
        assertEquals("https://navidrome.lan", form.serverUrl)
        assertEquals("ursasmar", form.username)
        assertEquals("new-password", form.password)
        assertTrue(form.skipTlsVerification)
        assertEquals("/certs/navidrome.pem", form.customCertificatePath)
        assertEquals("/certs/client.p12", form.clientCertificatePath)
        assertEquals("", form.clientCertificatePassword)
        assertEquals("https://navidrome.tailnet", form.secondaryUrls.single().url)
        assertEquals("X-Proxy-User", form.customHeaders.first().name)
        assertEquals(listOf("folder-one", "folder-two"), form.selectedMusicFolderIds)
    }

    @Test
    fun importedProfileCarriesItsProviderIdentityIntoTheConnectionForm() {
        val form = savedSource()
            .toSettingsSyncServerProfile()
            .copy(providerId = ProviderIdSubsonic)
            .toConnectionFormState()

        assertEquals(ProviderIdSubsonic, form.providerId)
    }

    @Test
    fun importsAllSyncedServerProfilesWithoutSecrets() {
        val repository = RecordingProviderMediaSourceRepository()

        val result = importSettingsSyncServerProfiles(
            serverProfiles = listOf(
                savedSource().toSettingsSyncServerProfile(),
                savedSource(
                    id = "source_2",
                    displayName = "Away Music",
                    baseUrl = "https://away.example",
                    username = "demo2",
                ).toSettingsSyncServerProfile(),
            ),
            repository = repository,
        )

        assertEquals(2, result.importedCount)
        assertEquals("Goosepod", result.firstConnectionForm?.displayName)
        assertEquals(
            listOf(
                "navidrome:https://navidrome.lan:ursasmar:folders=folder-one,folder-two",
                "navidrome:https://away.example:demo2:folders=folder-one,folder-two",
            ),
            repository.cacheNamespaces,
        )
        assertTrue(repository.connections.all { it.token.isEmpty() })
        assertTrue(repository.connections.all { it.salt.isEmpty() })
        assertTrue(repository.connections.all { it.nativeToken == null })
        assertTrue(repository.connections.all { it.selectedMusicFolderIds == listOf("folder-one", "folder-two") })
        assertTrue(repository.connections.all { it.tlsSettings.clientCertificateKeyStorePassword == null })
    }

    @Test
    fun appliesPortablePreferencesAndRepositoryMutationsAsOnePlan() {
        val mediaSources = RecordingProviderMediaSourceRepository()
        val radioDjs = RecordingRadioDjPresetRepository()
        val document = SettingsSyncDocument(
            serverProfiles = listOf(savedSource().toSettingsSyncServerProfile()),
            preferences = SettingsSyncPreferences(
                playback = PlaybackSettings(
                    crossfadeDurationSeconds = 7,
                    radioDjs = listOf(RadioDjPreset(id = "wide", name = "Wide")),
                ),
                visualizer = VisualizerSettings(selectedVisualizer = "AudioBars"),
            ),
        )

        val applied = applySettingsSyncDocument(
            document = document,
            mediaSourceRepository = mediaSources,
            radioDjPresetRepository = radioDjs,
        )

        assertEquals(7, applied.playbackSettings.crossfadeDurationSeconds)
        assertEquals("wide", applied.playbackSettings.radioDjs.single().id)
        assertEquals("AudioBars", applied.visualizer.selectedVisualizer)
        assertEquals(1, applied.importedServerProfiles.importedCount)
        assertEquals("wide", radioDjs.radioDjPresets().single().id)
        assertEquals(1, mediaSources.connections.size)
    }

    @Test
    fun importNeedsAPasswordOnlyWhenNoMatchingSavedConnectionHoldsCredentials() {
        val local = savedSource()
        val document = SettingsSyncDocument(serverProfiles = listOf(local.toSettingsSyncServerProfile()))
        val withoutCredentials = local.copy(token = "", salt = "", nativeToken = null, password = null)
        val otherAccount = savedSource(id = "source_2", displayName = "Other", baseUrl = "https://navidrome.lan/", username = "guest")

        // The device already holds this exact account: reconnect it, no password prompt.
        assertEquals(local, settingsSyncImportedConnection(document, listOf(otherAccount, local)))
        assertFalse(settingsSyncImportNeedsCredentials(document, listOf(otherAccount, local)))
        // A matching connection without credentials (a fresh device) still asks for the password.
        assertTrue(settingsSyncImportNeedsCredentials(document, listOf(withoutCredentials)))
        // Credentials for a different account on the same server are never reused.
        assertNull(settingsSyncImportedConnection(document, listOf(otherAccount)))
        assertTrue(settingsSyncImportNeedsCredentials(document, listOf(otherAccount)))
        // A document without server profiles never asks for a password.
        assertFalse(settingsSyncImportNeedsCredentials(SettingsSyncDocument(), listOf(local)))
    }

    private fun savedSource(): SavedMediaSource =
        savedSource(
            id = "source_1",
            displayName = "Goosepod",
            baseUrl = "https://navidrome.lan/",
            username = "ursasmar",
        )

    private fun savedSource(
        id: String,
        displayName: String,
        baseUrl: String,
        username: String,
    ): SavedMediaSource =
        SavedMediaSource(
            id = id,
            providerId = ProviderIdNavidrome,
            cacheNamespace = "navidrome:${baseUrl.trimEnd('/')}:$username",
            displayName = displayName,
            baseUrl = baseUrl,
            username = username,
            token = "token",
            salt = "salt",
            nativeToken = "native-token",
            secondaryUrls = listOf(
                ConnectionSecondaryUrl(
                    url = "https://navidrome.tailnet",
                    label = "Tailscale",
                ),
            ),
            customHeaders = listOf(
                ConnectionHeaderDefinition(
                    name = "X-Proxy-User",
                    value = "ursasmar",
                ),
                ConnectionHeaderDefinition(
                    name = "X-Secret",
                    value = "do-not-sync",
                    valueIsSecret = true,
                ),
            ),
            selectedMusicFolderIds = listOf(" folder-one ", "folder-two", "folder-one"),
            tlsSettings = ConnectionTlsSettings(
                insecureSkipTlsVerification = true,
                customCertificatePath = "/certs/navidrome.pem",
                clientCertificateKeyStorePath = "/certs/client.p12",
                clientCertificateKeyStorePassword = "secret-password",
            ),
            createdAtEpochMillis = 1L,
            lastConnectedAtEpochMillis = 2L,
            lastSyncStartedAtEpochMillis = 3L,
            lastSyncCompletedAtEpochMillis = 4L,
        )

    private class RecordingProviderMediaSourceRepository : ProviderMediaSourceRepository {
        val connections = mutableListOf<ProviderMediaSourceConnection>()
        val cacheNamespaces = mutableListOf<String>()

        override suspend fun saveProviderMediaSource(connection: ProviderMediaSourceConnection, cacheNamespace: String,
            providerId: String, preferredSourceId: String?): MediaSourceIdentity = error("Unused")
        override fun upsertProviderMediaSource(
            connection: ProviderMediaSourceConnection,
            cacheNamespace: String,
            providerId: String,
            preferredSourceId: String?,
        ): MediaSourceIdentity {
            connections += connection
            cacheNamespaces += cacheNamespace
            return MediaSourceIdentity(
                id = "source_${connections.size}",
                cacheNamespace = cacheNamespace,
                displayName = connection.displayName,
            )
        }
    }

    private class RecordingRadioDjPresetRepository : RadioDjPresetRepository {
        private val presets = mutableListOf<RadioDjPreset>()

        override fun radioDjPresets(): List<RadioDjPreset> = presets.toList()

        override fun replaceRadioDjPresets(presets: List<RadioDjPreset>) {
            this.presets.clear()
            this.presets += presets
        }

        override fun upsertRadioDjPreset(preset: RadioDjPreset) {
            deleteRadioDjPreset(preset.id)
            presets += preset
        }

        override fun deleteRadioDjPreset(id: String) {
            presets.removeAll { it.id == id }
        }
    }

}
