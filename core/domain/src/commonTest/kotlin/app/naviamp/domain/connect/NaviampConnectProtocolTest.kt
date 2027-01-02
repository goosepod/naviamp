package app.naviamp.domain.connect

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NaviampConnectProtocolTest {
    @Test fun accountTransferIsAdvertisedAdditivelyAndOlderWelcomesDoNotOfferIt() {
        val welcome = NaviampConnectWelcome("session", 1, targetDevice(), emptySet(), snapshot(0),
            accountTransferSupported = true)
        val encoded = NaviampConnectWireCodec.encode(NaviampConnectEnvelope(1, "session", 1, message = welcome))
        assertTrue((NaviampConnectWireCodec.decode(encoded).message as NaviampConnectWelcome).accountTransferSupported)
        val legacy = encoded.replace(",\"accountTransferSupported\":true", "")
        assertFalse((NaviampConnectWireCodec.decode(legacy).message as NaviampConnectWelcome).accountTransferSupported)
    }

    @Test fun accountTransferRoundTripsEveryAccountAndRedactsSecrets() {
        val transfer = NaviampConnectAccountTransfer(
            document = app.naviamp.domain.settings.SettingsSyncDocument(
                updatedAtEpochMillis = 1L,
                lastWriterDeviceId = "phone",
                serverProfiles = listOf(
                    app.naviamp.domain.settings.SettingsSyncServerProfile(
                        id = "home", displayName = "Home", username = "ana", primaryUrl = "https://home.example"),
                    app.naviamp.domain.settings.SettingsSyncServerProfile(
                        id = "work", providerId = "jellyfin", displayName = "Work", username = "ana",
                        primaryUrl = "https://work.example"),
                ),
            ),
            credentials = listOf(
                NaviampConnectAccountCredential("home", NaviampConnectCredentialKind.ApiKey, "key-123",
                    headerSecrets = mapOf("X-Token" to "header-secret")),
                NaviampConnectAccountCredential("work", NaviampConnectCredentialKind.Password, "pw-456"),
            ),
            activeProfileId = "home",
            includeSettings = true,
            skipped = listOf(NaviampConnectSkippedAccount("Office", "navidrome",
                NaviampConnectAccountSkipReason.SetUpOnDevice)),
        )
        val offer = NaviampConnectEnvelope(1, "session", 2,
            message = NaviampConnectCommandRequest(NaviampConnectOfferAccountTransfer("t-1", transfer)))
        val decoded = NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(offer))
        assertEquals(offer, decoded)
        val request = NaviampConnectEnvelope(1, "session", 3,
            message = NaviampConnectCommandRequest(NaviampConnectRequestAccountTransfer("t-2", includeSettings = true)))
        assertEquals(request, NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(request)))
        for (message in listOf(
            NaviampConnectAccountTransferPayload("t-2", transfer),
            NaviampConnectAccountTransferResult("t-1", listOf(
                NaviampConnectAccountResult("Home", "navidrome", NaviampConnectAccountOutcome.Added)),
                settingsApplied = true, activated = true),
        )) {
            val envelope = NaviampConnectEnvelope(1, "session", 4, message = message)
            assertEquals(envelope, NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(envelope)))
        }
        val printed = "$transfer ${transfer.credentials} ${NaviampConnectAccountTransferPayload("t", transfer)}"
        listOf("key-123", "pw-456", "header-secret").forEach { secret ->
            assertFalse(secret in printed, "Logs must never contain a transferred secret")
        }
        assertEquals(NaviampConnectCapability.ConnectionProvisioning,
            NaviampConnectOfferAccountTransfer("t", transfer).requiredCapability())
        assertEquals(NaviampConnectCapability.ConnectionProvisioning,
            NaviampConnectRequestAccountTransfer("t").requiredCapability())
        assertFailsWith<IllegalArgumentException> {
            NaviampConnectAccountCredential("home", NaviampConnectCredentialKind.Password, " ")
        }
    }

    @Test fun companionNegotiationIsAdditiveAndOlderOffersHaveNoCompanion() {
        val welcome = NaviampConnectWelcome("session", 1, targetDevice(), emptySet(), snapshot(0),
            companionProvisioningSupported = true)
        val envelope = NaviampConnectEnvelope(1, "session", 1, message = welcome)
        val encoded = NaviampConnectWireCodec.encode(envelope)
        assertEquals(envelope, NaviampConnectWireCodec.decode(encoded))
        val legacy = encoded.replace(",\"companionProvisioningSupported\":true", "")
        assertFalse((NaviampConnectWireCodec.decode(legacy).message as NaviampConnectWelcome).companionProvisioningSupported)
        val oldOffer = NaviampConnectEnvelope(1, "session", 1, message = NaviampConnectCommandRequest(
            NaviampConnectOfferConnectionProvisioning(NaviampConnectProvisioningProfile(
                "navidrome", "Home", "https://primary.example", "primary", "secret"))))
        val decoded = NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(oldOffer))
        assertNull(((decoded.message as NaviampConnectCommandRequest).command as NaviampConnectOfferConnectionProvisioning).profile.aurralCompanion)
    }

    @Test
    fun startPlaybackProfileIsAdditiveAndOptional() {
        val start = NaviampConnectStartMedia(
            mediaType = NaviampConnectMediaType.Playlist,
            mediaId = "mix",
            sourceIdentity = sourceIdentity(),
            playbackProfile = NaviampConnectPlaybackProfile.from(app.naviamp.domain.playback.PlaybackProfile(
                app.naviamp.domain.playback.PlaybackTransitionMode.Crossfade, crossfadeDurationSeconds = 4)),
        )
        val envelope = NaviampConnectEnvelope(1, "session", 1, message = NaviampConnectCommandRequest(start))
        val encoded = NaviampConnectWireCodec.encode(envelope)
        assertEquals(envelope, NaviampConnectWireCodec.decode(encoded))

        // Commands from controllers that predate the field decode with no profile.
        val withoutProfile = NaviampConnectWireCodec.encode(
            NaviampConnectEnvelope(1, "session", 1, message = NaviampConnectCommandRequest(start.copy(playbackProfile = null))))
        assertFalse("playbackProfile" in withoutProfile)
        val legacy = (NaviampConnectWireCodec.decode(withoutProfile).message as NaviampConnectCommandRequest)
            .command as NaviampConnectStartMedia
        assertNull(legacy.playbackProfile)
    }

    @Test
    fun aProfileWithAModeFromANewerReleaseDecodesAndIsIgnoredInsteadOfRejectingTheFrame() {
        val current = NaviampConnectEnvelope(1, "session", 1, message = NaviampConnectCommandRequest(NaviampConnectStartMedia(
            mediaType = NaviampConnectMediaType.Album,
            mediaId = "album",
            sourceIdentity = sourceIdentity(),
            playbackProfile = NaviampConnectPlaybackProfile.from(app.naviamp.domain.playback.PlaybackProfile(
                app.naviamp.domain.playback.PlaybackTransitionMode.Gapless)),
        )))
        val encoded = NaviampConnectWireCodec.encode(current)
        assertTrue("\"transitionMode\":\"Gapless\"" in encoded)
        val future = encoded.replace("\"transitionMode\":\"Gapless\"", "\"transitionMode\":\"Smart\"")

        val start = (NaviampConnectWireCodec.decode(future).message as NaviampConnectCommandRequest)
            .command as NaviampConnectStartMedia
        assertEquals("album", start.mediaId, "The start itself still decodes")
        assertNull(start.playbackProfile?.toPlaybackProfile(), "An unknown mode means no profile, so the target uses its own")
        assertNull(NaviampConnectPlaybackProfile("Gapless", null, "Loudness").toPlaybackProfile())
    }

    @Test
    fun aSentProfileIsNormalizedLikeASavedOne() {
        val profile = NaviampConnectPlaybackProfile("Crossfade", 30, "Album").toPlaybackProfile()
        assertEquals(app.naviamp.domain.playback.MaxPlaybackProfileCrossfadeSeconds, profile?.crossfadeDurationSeconds)
        assertNull(NaviampConnectPlaybackProfile("Gapless", 8, "Inherit").toPlaybackProfile()?.crossfadeDurationSeconds,
            "A crossfade length only applies to Crossfade")
    }

    @Test
    fun trackSelectionContextIsAdditiveAndLegacyCommandsStaySingleTrack() {
        val selected = NaviampConnectStartMedia(
            mediaType = NaviampConnectMediaType.Track,
            mediaId = "track-3",
            sourceIdentity = sourceIdentity(),
            context = NaviampConnectPlaybackContext(NaviampConnectMediaType.Album, "album"),
        )
        val envelope = NaviampConnectEnvelope(1, "session", 1, message = NaviampConnectCommandRequest(selected))
        val encoded = NaviampConnectWireCodec.encode(envelope)
        assertEquals(envelope, NaviampConnectWireCodec.decode(encoded))

        val legacyEncoded = encoded.replace(",\"context\":{\"mediaType\":\"Album\",\"mediaId\":\"album\"}", "")
        assertFalse("context" in legacyEncoded)
        val legacy = (NaviampConnectWireCodec.decode(legacyEncoded).message as NaviampConnectCommandRequest)
            .command as NaviampConnectStartMedia
        assertNull(legacy.context)
        assertEquals(selected.copy(context = null), legacy)

        val withoutContext = NaviampConnectWireCodec.encode(
            NaviampConnectEnvelope(1, "session", 1, message = NaviampConnectCommandRequest(selected.copy(context = null))),
        )
        assertFalse("context" in withoutContext, "An absent context must stay off the wire for older peers")
    }

    @Test
    fun setupRejectionIsAdditiveAndLegacyFailureRemainsUnclassified() {
        val result = NaviampConnectConnectionProvisioningResult(false, "", "setup", rejected = true)
        val envelope = NaviampConnectEnvelope(1, "session", 1, message = result)
        val encoded = NaviampConnectWireCodec.encode(envelope)
        assertEquals(envelope, NaviampConnectWireCodec.decode(encoded))
        val legacy = encoded.replace(",\"rejected\":true", "")
        val decoded = NaviampConnectWireCodec.decode(legacy).message as NaviampConnectConnectionProvisioningResult
        assertFalse(decoded.rejected)
        assertFalse(decoded.succeeded)
        assertEquals("setup", decoded.setupId)
    }

    @Test
    fun initialSetupAuthorizationAndResultsAreAdditiveAndCorrelated() {
        val oldWelcome = NaviampConnectWelcome("session", 1, targetDevice(), emptySet(), snapshot(0))
        val offered = oldWelcome.copy(initialSetupAllowed = true)
        for (message in listOf(oldWelcome, offered, NaviampConnectConnectionProvisioningResult(true, "", "setup-1"))) {
            val envelope = NaviampConnectEnvelope(1, "session", 1, message = message)
            assertEquals(envelope, NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(envelope)))
        }
        val envelope = NaviampConnectEnvelope(1, "session", 1, message = offered)
        val legacy = NaviampConnectWireCodec.encode(envelope).replace(",\"initialSetupAllowed\":true", "")
        assertFalse((NaviampConnectWireCodec.decode(legacy).message as NaviampConnectWelcome).initialSetupAllowed)
    }

    @Test
    fun deviceCapabilitiesAreIndependentFromTheActiveSessionRole() {
        val capabilities = setOf(
            NaviampConnectDeviceCapability.ControlPlayback,
            NaviampConnectDeviceCapability.PlaybackTarget,
        )
        val controllingPhone = NaviampConnectDevice(
            deviceId = "phone",
            displayName = "Pixel",
            role = NaviampConnectDeviceRole.Controller,
            deviceCapabilities = capabilities,
        )
        val playingPhone = controllingPhone.copy(role = NaviampConnectDeviceRole.Target)

        assertTrue(controllingPhone.canActAs(NaviampConnectDeviceRole.Controller))
        assertTrue(controllingPhone.canActAs(NaviampConnectDeviceRole.Target))
        assertEquals(capabilities, playingPhone.deviceCapabilities)
        assertFailsWith<IllegalArgumentException> {
            NaviampConnectDevice(
                deviceId = "tv",
                displayName = "Television",
                role = NaviampConnectDeviceRole.Controller,
                deviceCapabilities = setOf(NaviampConnectDeviceCapability.PlaybackTarget),
            )
        }
    }

    @Test
    fun negotiationSelectsTheHighestMutuallySupportedVersion() {
        assertEquals(
            3,
            negotiateNaviampConnectProtocol(
                NaviampConnectProtocolRange(1, 3),
                NaviampConnectProtocolRange(2, 4),
            ),
        )
        assertNull(
            negotiateNaviampConnectProtocol(
                NaviampConnectProtocolRange(1, 2),
                NaviampConnectProtocolRange(3, 4),
            ),
        )
    }

    @Test
    fun sourceIdentityIgnoresCaseOrderAndPresentationNoise() {
        val controller = NaviampConnectSourceIdentity(
            providerId = " Navidrome ",
            canonicalServerOrigin = "HTTPS://MUSIC.EXAMPLE.TEST/",
            accountIdentity = "Listener",
            libraryIds = listOf("rock", "jazz", "rock"),
        )
        val target = NaviampConnectSourceIdentity(
            providerId = "navidrome",
            canonicalServerOrigin = "https://music.example.test",
            accountIdentity = "listener",
            libraryIds = listOf("jazz", "rock"),
        )

        assertTrue(controller.isCompatibleWith(target))
        assertFalse(controller.isCompatibleWith(target.copy(accountIdentity = "someone-else")))
    }

    @Test
    fun allLibrariesOfAnAccountAreCompatibleWithAnySelectionOfIt() {
        val all = NaviampConnectSourceIdentity("navidrome", "https://music.example.test", "listener")
        val rock = all.copy(libraryIds = listOf("rock"))

        assertTrue(all.isCompatibleWith(rock))
        assertTrue(rock.isCompatibleWith(all))
        assertFalse(rock.isCompatibleWith(all.copy(libraryIds = listOf("jazz"))))
        assertFalse(all.isCompatibleWith(rock.copy(accountIdentity = "someone-else")))
    }

    @Test
    fun versionedEnvelopeRoundTripsQueueOccurrencesAndGroups() {
        val original = NaviampConnectEnvelope(
            protocolVersion = 1,
            sessionId = "session",
            sequence = 7,
            requestId = "request",
            message = NaviampConnectSnapshotMessage(snapshot(revision = 9)),
        )

        val decoded = NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(original))

        assertEquals(original, decoded)
        val snapshot = assertIs<NaviampConnectSnapshotMessage>(decoded.message).snapshot
        assertEquals("occurrence-1", snapshot.queue.occurrences.single().occurrenceId)
        assertEquals("group-1", snapshot.queue.groups.single().groupId)
    }

    @Test
    fun clearUpNextCommandRoundTripsOnTheAuthenticatedWire() {
        val original = NaviampConnectEnvelope(
            protocolVersion = 1,
            sessionId = "session",
            sequence = 8,
            requestId = "clear",
            message = NaviampConnectCommandRequest(NaviampConnectClearUpNext, expectedRevision = 4),
        )

        assertEquals(original, NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(original)))
    }

    @Test
    fun pairingWireMessageContainsOnlyAnOpaqueHandshakePayload() {
        val encoded = NaviampConnectWireCodec.encode(
            NaviampConnectEnvelope(
                protocolVersion = 1,
                sequence = 0,
                message = NaviampConnectPairingHandshake(
                    pairingSessionId = "pairing",
                    step = 1,
                    payloadBase64 = "opaque-pake-output",
                ),
            ),
        )

        assertTrue(encoded.contains("opaque-pake-output"))
        assertFalse(encoded.contains("displayCode"))
        assertFalse(encoded.contains("password"))
    }

    @Test
    fun pairingOfferAndIdentityProofRoundTripPublicMaterialOnly() {
        val identity = NaviampConnectPublicIdentity(
            deviceId = "target",
            identityFingerprint = "fingerprint",
            publicKeyBase64 = "public-key",
        )
        val messages = listOf<NaviampConnectMessage>(
            NaviampConnectPairingOffer("pairing", targetDevice(), identity),
            NaviampConnectPairingIdentityProof(identity, "signature"),
            NaviampConnectPairingConfirmation("fingerprint"),
            NaviampConnectSessionReplaced,
            NaviampConnectConnectionProvisioningResult(true, "TV setup completed securely."),
        )

        messages.forEachIndexed { index, message ->
            val original = NaviampConnectEnvelope(1, "session", index.toLong(), message = message)
            assertEquals(original, NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(original)))
        }
    }

    @Test
    fun resumptionWireMessagesBindTheFreshControllerChallenge() {
        val controller = NaviampConnectDevice(
            deviceId = "controller",
            displayName = "Phone",
            role = NaviampConnectDeviceRole.Controller,
        )
        val target = targetDevice()
        val controllerIdentity = NaviampConnectPublicIdentity("controller", "controller-fingerprint", "controller-key")
        val targetIdentity = NaviampConnectPublicIdentity("target", "target-fingerprint", "target-key")
        val messages = listOf<NaviampConnectMessage>(
            NaviampConnectResumeHello(
                controller,
                controllerIdentity,
                NaviampConnectProtocolRange(),
                controllerNonce = "fresh-controller-challenge",
            ),
            NaviampConnectResumeOffer(
                sessionId = "resume-session",
                controllerNonce = "fresh-controller-challenge",
                protocolVersion = 1,
                target = target,
                identity = targetIdentity,
            ),
        )

        messages.forEachIndexed { index, message ->
            val original = NaviampConnectEnvelope(1, sequence = index.toLong(), message = message)
            assertEquals(original, NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(original)))
        }
        assertFailsWith<IllegalArgumentException> {
            NaviampConnectResumeHello(controller, controllerIdentity, NaviampConnectProtocolRange(), "")
        }
    }

    private fun controllerResumeHello(purpose: NaviampConnectResumePurpose?) = NaviampConnectResumeHello(
        NaviampConnectDevice("controller", "Phone", NaviampConnectDeviceRole.Controller),
        NaviampConnectPublicIdentity("controller", "controller-fingerprint", "controller-key"),
        NaviampConnectProtocolRange(),
        controllerNonce = "fresh-controller-challenge",
        purpose = purpose,
    )

    @Test
    fun aControlResumeHelloOmitsPurpose() {
        val encoded = NaviampConnectWireCodec.encode(
            NaviampConnectEnvelope(1, sequence = 0, message = controllerResumeHello(null)),
        )
        assertFalse(encoded.contains("\"purpose\""), encoded)
    }

    @Test
    fun presenceResumeHelloRoundTrips() {
        val encoded = NaviampConnectWireCodec.encode(
            NaviampConnectEnvelope(1, sequence = 0, message = controllerResumeHello(NaviampConnectResumePurpose.Presence)),
        )
        assertTrue(encoded.contains("\"purpose\":\"presence\""), encoded)
        val hello = NaviampConnectWireCodec.decode(encoded).message as NaviampConnectResumeHello
        assertEquals(NaviampConnectResumePurpose.Presence, hello.purpose)
        val forget = NaviampConnectWireCodec.decode(
            NaviampConnectWireCodec.encode(
                NaviampConnectEnvelope(1, sequence = 0, message = controllerResumeHello(NaviampConnectResumePurpose.Forget)),
            ),
        ).message as NaviampConnectResumeHello
        assertEquals(NaviampConnectResumePurpose.Forget, forget.purpose)
    }

    @Test
    fun presenceStatusRejectsOversizeTitle() {
        assertFailsWith<IllegalArgumentException> {
            NaviampConnectPresenceStatus(NaviampConnectPresencePlayback.Playing, title = "t".repeat(201))
        }
        assertFailsWith<IllegalArgumentException> {
            NaviampConnectPresenceStatus(NaviampConnectPresencePlayback.Playing, artist = "a".repeat(201))
        }
        val original = NaviampConnectEnvelope(
            1,
            sequence = 1,
            message = NaviampConnectPresenceStatus(NaviampConnectPresencePlayback.Paused, "t".repeat(200), "Artist"),
        )
        assertEquals(original, NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(original)))
        val idle = NaviampConnectEnvelope(1, sequence = 2, message = NaviampConnectPresenceStatus(NaviampConnectPresencePlayback.Idle))
        assertEquals(idle, NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(idle)))
    }

    @Test
    fun forgetCompleteRoundTrips() {
        val original = NaviampConnectEnvelope(1, sequence = 3, message = NaviampConnectForgetComplete)
        assertEquals(original, NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(original)))
        val error = NaviampConnectEnvelope(
            1,
            sequence = 4,
            message = NaviampConnectErrorMessage(NaviampConnectErrorCode.NotTrusted, "Not trusted."),
        )
        val encoded = NaviampConnectWireCodec.encode(error)
        assertTrue(encoded.contains("\"not_trusted\""), encoded)
        assertEquals(error, NaviampConnectWireCodec.decode(encoded))
    }

    @Test
    fun aResumeRefusalRoundTrips() {
        val refusal = NaviampConnectEnvelope(
            1,
            sequence = 0,
            message = NaviampConnectResumeRefusal(
                controllerNonce = "nonce",
                identity = NaviampConnectPublicIdentity("tv", "tv-fingerprint", "tv-key"),
                signatureBase64 = "c2lnbmF0dXJl",
            ),
        )
        val encoded = NaviampConnectWireCodec.encode(refusal)
        assertTrue(encoded.contains("\"resume_refused\""), encoded)
        assertEquals(refusal, NaviampConnectWireCodec.decode(encoded))
    }

    @Test
    fun anOlderDecoderIgnoresPurpose() {
        // An older build lacks `purpose`, so it reads a presence resume as a control resume. This is
        // why a controller must only send a purpose to a target that advertises the capability.
        @kotlinx.serialization.Serializable
        data class OlderResumeHello(val controllerNonce: String)
        val older = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val decoded = older.decodeFromString<OlderResumeHello>(
            """{"type":"resume_hello","controllerNonce":"n","purpose":"presence"}""",
        )
        assertEquals("n", decoded.controllerNonce)
    }

    @Test
    fun wireRoundTripPreservesADeviceThatCanControlAndPlay() {
        val device = NaviampConnectDevice(
            deviceId = "desktop",
            displayName = "Office Mac",
            role = NaviampConnectDeviceRole.Controller,
            deviceCapabilities = setOf(
                NaviampConnectDeviceCapability.ControlPlayback,
                NaviampConnectDeviceCapability.PlaybackTarget,
            ),
        )
        val identity = NaviampConnectPublicIdentity("desktop", "fingerprint", "public-key")
        val envelope = NaviampConnectEnvelope(
            protocolVersion = 1,
            sequence = 0,
            message = NaviampConnectHello(
                device = device,
                identity = identity,
                protocolRange = NaviampConnectProtocolRange(),
                capabilities = emptySet(),
            ),
        )

        val decoded = NaviampConnectWireCodec.decode(NaviampConnectWireCodec.encode(envelope))

        assertEquals(device, assertIs<NaviampConnectHello>(decoded.message).device)
    }

    @Test
    fun protocolV1DeviceWithoutCapabilitiesUsesItsSessionRoleAsTheFallback() {
        val decoded = NaviampConnectWireCodec.decode(
            """{
                "protocolVersion":1,
                "sequence":0,
                "message":{
                    "type":"hello",
                    "device":{"deviceId":"legacy","displayName":"Legacy Phone","role":"Controller"},
                    "identity":{
                        "deviceId":"legacy",
                        "identityFingerprint":"fingerprint",
                        "publicKeyBase64":"public-key"
                    },
                    "protocolRange":{"minimum":1,"maximum":1},
                    "capabilities":[]
                }
            }""".trimIndent(),
        )

        val device = assertIs<NaviampConnectHello>(decoded.message).device
        assertEquals(
            setOf(NaviampConnectDeviceCapability.ControlPlayback),
            device.deviceCapabilities,
        )
    }

    @Test
    fun everyRemoteCommandDeclaresItsRequiredCapability() {
        val commands = listOf<NaviampConnectCommand>(
            NaviampConnectPlay,
            NaviampConnectSeek(1_000),
            NaviampConnectSetFavorite("track", true),
            NaviampConnectSetRepeat(NaviampConnectRepeatMode.All),
            NaviampConnectSetShuffle(true),
            NaviampConnectSelectQueueOccurrence("occurrence"),
            NaviampConnectMoveQueueOccurrence("occurrence"),
            NaviampConnectRemoveQueueOccurrence("occurrence"),
            NaviampConnectClearUpNext,
            NaviampConnectRequestSnapshot,
            NaviampConnectShowSurface(NaviampConnectTargetSurface.Queue),
            NaviampConnectStartMedia(
                mediaType = NaviampConnectMediaType.Album,
                mediaId = "album",
                sourceIdentity = sourceIdentity(),
            ),
            NaviampConnectQueueMedia(
                mediaType = NaviampConnectMediaType.Track,
                mediaId = "track",
                placement = NaviampConnectQueuePlacement.PlayNext,
                sourceIdentity = sourceIdentity(),
            ),
            NaviampConnectOfferConnectionProvisioning(
                NaviampConnectProvisioningProfile(
                    providerId = "navidrome",
                    displayName = "Home",
                    serverUrl = "https://music.example.test",
                    username = "listener",
                    password = "secret",
                ),
            ),
            NaviampConnectHandoffQueue(
                sourceIdentity = sourceIdentity(),
                queue = NaviampConnectQueueSnapshot(),
                positionMillis = 0,
                repeatMode = NaviampConnectRepeatMode.Off,
                shuffled = false,
            ),
        )

        assertTrue(commands.all { it.requiredCapability() != null })
    }

    @Test
    fun queueSnapshotsRejectAmbiguousOccurrencesAndInvalidIndexes() {
        val occurrence = NaviampConnectQueueOccurrence(
            occurrenceId = "same-occurrence",
            mediaId = "track",
            title = "Track",
            artistName = "Artist",
        )

        assertFailsWith<IllegalArgumentException> {
            NaviampConnectQueueSnapshot(
                occurrences = listOf(occurrence, occurrence),
                currentIndex = 0,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            NaviampConnectQueueSnapshot(
                occurrences = listOf(occurrence),
                currentIndex = -1,
            )
        }
    }

    @Test
    fun olderDecoderIgnoresShuffledFlag() {
        val group = NaviampConnectQueueGroup(
            groupId = "group-1",
            startIndex = 0,
            endIndexExclusive = 2,
            targetType = app.naviamp.domain.playback.PlaybackProfileTargetType.Album,
            targetId = "album-1",
            shuffled = true,
        )
        val lenient = kotlinx.serialization.json.Json {
            encodeDefaults = true
            explicitNulls = false
            ignoreUnknownKeys = true
        }
        val encoded = lenient.encodeToString(NaviampConnectQueueGroup.serializer(), group)
        assertTrue("\"shuffled\":true" in encoded)

        val older = lenient.decodeFromString(OlderConnectQueueGroup.serializer(), encoded)
        assertEquals("group-1", older.groupId)
        assertEquals(false, lenient.decodeFromString(NaviampConnectQueueGroup.serializer(),
            encoded.replace(",\"shuffled\":true", "")).shuffled)
    }

    /** The wire shape of a queue group before the shuffled flag existed. */
    @kotlinx.serialization.Serializable
    private data class OlderConnectQueueGroup(
        val groupId: String,
        val label: String? = null,
        val startIndex: Int,
        val endIndexExclusive: Int,
        val targetType: app.naviamp.domain.playback.PlaybackProfileTargetType,
        val targetId: String,
        val playbackProfile: app.naviamp.domain.playback.PlaybackProfile = app.naviamp.domain.playback.PlaybackProfile(),
    )

    private fun snapshot(revision: Long) = NaviampConnectTargetSnapshot(
        revision = revision,
        target = targetDevice(),
        capabilities = setOf(NaviampConnectCapability.QueueRead),
        sourceIdentity = sourceIdentity(),
        queue = NaviampConnectQueueSnapshot(
            occurrences = listOf(
                NaviampConnectQueueOccurrence(
                    occurrenceId = "occurrence-1",
                    mediaId = "track-1",
                    title = "Track",
                    artistName = "Artist",
                ),
            ),
            currentIndex = 0,
            groups = listOf(
                NaviampConnectQueueGroup(
                    groupId = "group-1",
                    startIndex = 0,
                    endIndexExclusive = 1,
                    targetType = app.naviamp.domain.playback.PlaybackProfileTargetType.Album,
                    targetId = "album-1",
                ),
            ),
        ),
    )

    private fun sourceIdentity() = NaviampConnectSourceIdentity(
        providerId = "navidrome",
        canonicalServerOrigin = "https://music.example.test",
        accountIdentity = "listener",
    )

    private fun targetDevice() = NaviampConnectDevice(
        deviceId = "target",
        displayName = "Living Room",
        role = NaviampConnectDeviceRole.Target,
    )
}
