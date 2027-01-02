package app.naviamp.provider.navidrome

import app.naviamp.domain.*
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.provider.ProviderFailureKind
import app.naviamp.domain.provider.ProviderIdBandcamp
import app.naviamp.domain.provider.ProviderIdNavidrome
import app.naviamp.domain.provider.ProviderIdSubsonic
import app.naviamp.domain.provider.providerFailureKind
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class OpenSubsonicAuditTest {
    @Test fun genrePagesUseTheExactLibraryTagAndFolderContinuation() = runTest {
        val http = Http().apply { payload = "\"songsByGenre\":{\"song\":[${song("a")},${song("b") }]}" }
        val provider = provider(http, listOf("one", "two"))
        val page = assertNotNull(provider.genreTracksPage("R&B / Soul", app.naviamp.domain.provider.MediaPageRequest(limit = 2)))
        assertEquals(listOf("a", "b"), page.items.map { it.id.value })
        assertEquals("getSongsByGenre.view", http.calls.single().first)
        assertEquals("R&B / Soul", io.ktor.http.parseQueryString(http.calls.single().second)["genre"])
        assertTrue(http.calls.single().second.contains("musicFolderId=one"))
        http.payload = "\"songsByGenre\":{\"song\":[]}"
        provider.genreTracksPage("R&B / Soul", assertNotNull(page.nextRequest))
        assertTrue(http.calls[1].second.contains("offset=2"))
        assertTrue(http.calls.last().second.contains("musicFolderId=two"))
    }

    private class Http(val extensions: List<String> = emptyList()) : NavidromeHttpClient {
        val calls = mutableListOf<Pair<String, String>>()
        var payload: String = ""
        val responses = mutableMapOf<String, String>()
        var serverType: String? = null
        /** Answers with a whole body, or throws. Null leaves it to [responses]. */
        var answer: suspend (endpoint: String, query: String) -> String? = { _, _ -> null }
        override suspend fun get(url: String): String {
            calls += url.substringBefore('?').substringAfterLast('/') to url.substringAfter('?', "")
            val (endpoint, query) = calls.last()
            return answer(endpoint, query) ?: response(endpoint)
        }
        override suspend fun postForm(url: String, body: String, headers: Map<String, String>): String {
            calls += "POST:${url.substringAfterLast('/')}" to body
            return response(url.substringAfterLast('/'))
        }
        private fun response(endpoint: String): String = when (endpoint) {
            "ping.view" -> envelope(serverType?.let { "\"type\":\"$it\"" }.orEmpty())
            "getOpenSubsonicExtensions.view" -> envelope("\"openSubsonicExtensions\":[${extensions.joinToString { "{\"name\":\"$it\",\"versions\":[1,2]}" }}]")
            else -> envelope(responses[endpoint] ?: payload)
        }
    }
    private fun provider(
        http: Http, folders: List<String> = emptyList(), providerId: String = ProviderIdSubsonic,
    ) = NavidromeProvider(
        NavidromeConnection(providerId = providerId, baseUrl = "https://test.invalid",
            username = "me", token = "token", salt = "salt", selectedMusicFolderIds = folders), http,
    )

    @Test fun playlistOccurrencesAreIndependentOfFolderSelection() = runTest {
        val http = Http().apply { payload = "\"playlist\":{\"entry\":[${song("a")},${song("b")},${song("a") }]}" }
        val tracks = provider(http, listOf("one", "two")).playlistTracks("p")
        assertEquals(listOf("a", "b", "a"), tracks.map { it.id.value })
        assertEquals(1, http.calls.size)
        assertFalse(http.calls.single().second.contains("musicFolderId"))
    }

    @Test fun fullReplacementUsesOnlyDesiredOccurrencesInFormBody() = runTest {
        val http = Http(listOf("formPost"))
        val provider = provider(http)
        provider.validateConnection()
        http.calls.clear()
        val ids = List(2000) { TrackId("track-${it % 3}") }
        provider.replacePlaylistTracks("p", listOf(TrackId("stale")), ids)
        val call = http.calls.single()
        assertEquals("POST:createPlaylist.view", call.first)
        assertEquals(2000, Regex("songId=").findAll(call.second).count())
        assertFalse(call.second.contains("songIndexToRemove"))
        assertFalse(call.second.contains("stale"))
        provider.replacePlaylistTracks("p", ids, emptyList())
        assertFalse(http.calls.last().second.contains("songId="))
        assertEquals("POST:updatePlaylist.view", http.calls.last().first)
        assertEquals(2000, Regex("songIndexToRemove=").findAll(http.calls.last().second).count())
        assertTrue(http.calls.last().second.contains("songIndexToRemove=1999"))
    }

    @Test fun originalPlaybackAndDownloadHaveExplicitSemantics() = runTest {
        val p = provider(Http())
        val request = StreamRequest(TrackId("s"), StreamQuality.Original)
        assertTrue(p.streamUrl(request).contains("format=raw"))
        assertTrue(p.downloadUrl(request).contains("/download.view?"))
        assertTrue(p.downloadUrl(request.copy(quality = StreamQuality.Transcoded(AudioCodec.Opus, 128))).contains("/stream.view?"))
    }

    @Test fun audioOffsetsRequireAdvertisedCapability() = runTest {
        for (supported in listOf(false, true)) {
            val p = provider(Http(if (supported) listOf("transcodeOffset") else emptyList()))
            p.validateConnection()
            val url = p.streamUrl(StreamRequest(TrackId("s"), StreamQuality.Transcoded(AudioCodec.Opus, 128), 95.0))
            assertEquals(supported, url.contains("timeOffset=95"))
        }
    }

    @Test fun originalStreamsNeverCarryAServerTimeOffset() = runTest {
        val p = provider(Http(listOf("transcodeOffset")))
        p.validateConnection()
        val url = p.streamUrl(StreamRequest(TrackId("s"), StreamQuality.Original, 95.0))
        assertTrue(url.contains("format=raw"))
        assertFalse(url.contains("timeOffset"))
    }

    private fun auditTrack(suffix: String?, bitrate: Int?) = Track(
        id = TrackId("s"), title = "Song", artistName = "Artist", albumTitle = null,
        durationSeconds = 300, coverArtId = null, replayGain = null,
        audioInfo = AudioInfo(codec = suffix, bitrateKbps = bitrate, contentType = null),
    )

    @Test fun navidromePredictsTheOriginalFileForAMatchingRequest() = runTest {
        val p = NavidromeProvider(NavidromeConnection(providerId = ProviderIdNavidrome, baseUrl = "https://test.invalid",
            username = "me", token = "token", salt = "salt"), Http(listOf("transcodeOffset")))
        val mp3At320 = StreamQuality.Transcoded(AudioCodec.Mp3, 320)

        // Navidrome serves the original file when the source already matches the request.
        assertTrue(p.sendsOriginalFile(auditTrack("MP3", 256), mp3At320))
        assertTrue(p.sendsOriginalFile(auditTrack("mp3", 320), mp3At320))
        assertTrue(p.sendsOriginalFile(auditTrack("MP3", null), mp3At320))
        assertTrue(p.sendsOriginalFile(auditTrack("FLAC", 900), StreamQuality.Original))
        // A different container, a source above the cap, or unknown metadata is transcoded.
        assertFalse(p.sendsOriginalFile(auditTrack("MP3", 320), StreamQuality.Transcoded(AudioCodec.Mp3, 128)))
        assertFalse(p.sendsOriginalFile(auditTrack("FLAC", 900), mp3At320))
        assertFalse(p.sendsOriginalFile(auditTrack("M4A", 256), StreamQuality.Transcoded(AudioCodec.Aac, 320)))
        assertFalse(p.sendsOriginalFile(auditTrack(null, null), mp3At320))
        // The stream still asks for the requested format and bit rate, so player limits apply.
        val url = p.streamUrl(StreamRequest(TrackId("s"), mp3At320, expectsOriginalFile = true))
        assertTrue(url.contains("format=mp3") && url.contains("maxBitRate=320"))
        assertFalse(url.contains("format=raw"))
    }

    @Test fun otherOpenSubsonicServersKeepTheRequestedTranscode() = runTest {
        // Another server may transcode a matching-format request and honor its advertised offset.
        val p = provider(Http(listOf("transcodeOffset")))
        p.validateConnection()
        assertFalse(p.sendsOriginalFile(auditTrack("MP3", 256), StreamQuality.Transcoded(AudioCodec.Mp3, 320)))
        assertTrue(p.capabilities.supportsAudioStreamOffset)
    }

    @Test fun navidromeIdentifiedByItsResponseTypeGetsItsStreamingRule() = runTest {
        val p = provider(Http(listOf("transcodeOffset")).apply { serverType = "navidrome" })
        p.validateConnection()
        assertTrue(p.sendsOriginalFile(auditTrack("MP3", 256), StreamQuality.Transcoded(AudioCodec.Mp3, 320)))
    }

    @Test fun genericServerUsesAdvertisedArtistIdentity() = runTest {
        val http = Http(listOf("topSongsByArtistId"))
        val p = provider(http)
        p.validateConnection()
        p.popularTracks(Artist(ArtistId("identity"), "Same name"), 10)
        assertTrue(http.calls.last().second.contains("id=identity"))
    }

    @Test fun favoritesShareSnapshotAndInvalidateOnMutation() = runTest {
        val http = Http().apply { payload = "\"starred2\":{\"song\":[${song("s")}],\"artist\":[{\"id\":\"a\",\"name\":\"Artist\"}]}" }
        val p = provider(http)
        assertEquals(1, p.favoriteTracks(10).size)
        assertEquals(1, p.favoriteArtistsPage(app.naviamp.domain.provider.MediaPageRequest(limit = 10)).items.size)
        assertEquals(1, http.calls.size)
        p.setTrackFavorite(TrackId("s"), false)
        http.payload = "\"starred2\":{}"
        assertTrue(p.favoriteTracks(10).isEmpty())
        assertEquals(2, http.calls.count { it.first == "getStarred2.view" })
    }

    /** On a slow server the heart would show only after the whole answer. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aHeartDoesNotWaitForFavoritesThatAreBeingRead() = runTest {
        val reads = mapOf<String, suspend NavidromeProvider.() -> Unit>("check" to { favorites() }, "list" to { favoriteTracks() })
        val changes = mapOf<String, suspend NavidromeProvider.() -> Unit>(
            "track" to { setTrackFavorite(TrackId("new"), true) },
            "album" to { setAlbumFavorite(AlbumId("new"), true) },
            "artist" to { setArtistFavorite(ArtistId("new"), true) },
        )
        for ((reading, read) in reads) for ((kind, change) in changes) {
            val answered = CompletableDeferred<String>()
            val http = Http().apply { answer = { endpoint, _ -> if (endpoint == "getStarred2.view") answered.await() else null } }
            val provider = provider(http)
            val running = launch { provider.read() }
            runCurrent()
            val changing = launch { provider.change() }
            runCurrent()
            assertTrue(changing.isCompleted, "$kind during a $reading")

            // What was asked for before the change does not have it, so it is not remembered.
            answered.complete(starred(""""song":[${song("old")}]"""))
            running.join()
            http.answer = { _, _ -> starred(""""song":[${song("new")}]""") }
            assertEquals(listOf("new"), provider.favoriteTracks().map { it.id.value }, "$kind during a $reading")
            assertEquals(listOf("new"), provider.favoriteTracks().map { it.id.value })
            assertEquals(2, http.calls.count { it.first == "getStarred2.view" })
        }
    }

    @Test fun favoriteTrackPagesUseSharedFolderFilteredSnapshotAndAdvancePastFirstPage() = runTest {
        val http = Http().apply { payload = "\"starred2\":{\"song\":[${song("one")},${song("two")},${song("three")}]}" }
        val p = provider(http)
        val first = p.favoriteTracksPage(app.naviamp.domain.provider.MediaPageRequest(limit = 2))
        assertEquals(listOf("one", "two"), first.items.map { it.id.value })
        val second = p.favoriteTracksPage(assertNotNull(first.nextRequest))
        assertEquals(listOf("three"), second.items.map { it.id.value })
        assertTrue(!second.hasMore)
        assertEquals(1, http.calls.count { it.first == "getStarred2.view" })
    }

    @Test fun favoriteDownloadPagesIncludeStarredAlbumsAndArtists() = runTest {
        val http = Http().apply {
            payload = "\"starred2\":{\"album\":[{\"id\":\"album\",\"name\":\"Album\"}],\"artist\":[{\"id\":\"artist\",\"name\":\"Artist\"}]}"
        }
        val p = provider(http)

        assertEquals("album", p.favoriteAlbumsPage(app.naviamp.domain.provider.MediaPageRequest(limit = 1)).items.single().id.value)
        assertEquals("artist", p.favoriteArtistsPage(app.naviamp.domain.provider.MediaPageRequest(limit = 1)).items.single().id.value)
        assertEquals(1, http.calls.count { it.first == "getStarred2.view" })
    }

    @Test fun favoritesComeFromEverySelectedFolder() = runTest {
        val http = Http().apply {
            answer = { _, query ->
                if ("musicFolderId=one" in query) starred(
                    """"artist":[{"id":"ar","name":"Artist","starred":"2026-01-01T00:00:00Z"}],
                        "song":[{"id":"both","title":"Both","starred":"2026-01-02T00:00:00Z"}]""",
                ) else starred(
                    """"artist":[{"id":"ar","name":"Artist","starred":"2026-01-01T00:00:00Z"}],
                        "album":[{"id":"al","name":"Album","starred":"2026-01-03T00:00:00Z"}],
                        "song":[{"id":"both","title":"Both","starred":"2026-01-02T00:00:00Z"},{"id":"undated","title":"Undated"}]""",
                )
            }
        }

        val favorites = assertNotNull(provider(http, listOf("one", "two")).favorites())

        assertTrue(favorites.isWhole)
        assertEquals(listOf(Artist(ArtistId("ar"), "Artist", "2026-01-01T00:00:00Z")), favorites.artists)
        assertEquals(listOf(ServerHeart("al", "2026-01-03T00:00:00Z")), favorites.albums)
        assertEquals(listOf(ServerHeart("both", "2026-01-02T00:00:00Z"), ServerHeart("undated", null)), favorites.tracks)
        assertEquals(listOf("one", "two"), http.calls.map { io.ktor.http.parseQueryString(it.second)["musicFolderId"] })
        assertTrue(http.calls.all { it.first == "getStarred2.view" })
    }

    @Test fun aFolderThatFailsLeavesTheOthersHearts() = runTest {
        fun failing(vararg failures: Pair<String, () -> String>) = Http().apply {
            answer = { _, query ->
                val folder = io.ktor.http.parseQueryString(query)["musicFolderId"]
                failures.toMap()[folder]?.invoke() ?: starred(""""song":[${song("of-$folder")}]""")
            }
        }
        val folders = listOf("one", "two", "three")

        val lost = assertNotNull(provider(failing("two" to { throw NavidromeHttpException(500) }), folders).favorites())
        assertFalse(lost.isWhole)
        assertEquals(listOf("of-one", "of-three"), lost.tracks.map { it.id })

        val refused = assertNotNull(provider(failing("one" to { failed(50) }), folders).favorites())
        assertFalse(refused.isWhole)
        assertEquals(listOf("of-two", "of-three"), refused.tracks.map { it.id })

        for (first in listOf<() -> String>({ throw NavidromeHttpException(503) }, { failed(40) }, { "<html>Welcome</html>" })) {
            val http = failing("one" to first)
            assertFails { provider(http, folders).favorites() }
            assertEquals(1, http.calls.size)
        }
    }

    @Test fun anAnswerWithoutStarred2IsNotWhole() = runTest {
        assertTrue(assertNotNull(provider(Http().apply { payload = "\"starred2\":{}" }).favorites()).isWhole)
        assertTrue(assertNotNull(provider(Http().apply { payload = "\"starred2\":{\"song\":null}" }).favorites()).isWhole)
        for (incomplete in listOf(
            "", "\"starred2\":\"\"", "\"starred2\":{\"song\":{\"id\":\"a\"}}", "\"starred2\":{\"song\":[{\"title\":\"No id\"}]}",
        )) {
            val http = Http().apply { payload = incomplete }
            val provider = provider(http)
            assertFalse(assertNotNull(provider.favorites()).isWhole, incomplete)
            provider.favoriteAlbumsPage(app.naviamp.domain.provider.MediaPageRequest())
            assertEquals(2, http.calls.size, "Not remembered: $incomplete")
        }
    }

    @Test fun aCheckNeverUsesTheRememberedAnswer() = runTest {
        val http = Http().apply { payload = "\"starred2\":{\"song\":[${song("old")}]}" }
        val provider = provider(http)
        provider.favorites()
        http.payload = "\"starred2\":{\"song\":[${song("new")}]}"
        assertEquals(listOf("new"), provider.favorites()?.tracks?.map { it.id })
        assertEquals(2, http.calls.size)
        assertEquals(listOf("new"), provider.favoriteTracks().map { it.id.value })
        assertEquals(2, http.calls.size)
    }

    @Test fun aServerWithoutFavoritesIsNotAsked() = runTest {
        val http = Http()
        assertNull(provider(http, providerId = ProviderIdBandcamp).favorites())
        assertTrue(http.calls.isEmpty())
    }

    @Test fun aLookUpMakesOneRequest() = runTest {
        for ((kind, endpoint, field) in listOf(
            Triple(FavoriteKind.Track, "getSong.view", "song"),
            Triple(FavoriteKind.Album, "getAlbum.view", "album"),
            Triple(FavoriteKind.Artist, "getArtist.view", "artist"),
        )) {
            val http = Http().apply { payload = "\"$field\":{\"id\":\"x\",\"starred\":\"2026-01-01T00:00:00Z\"}" }
            val provider = provider(http)
            val key = FavoriteKey(kind, "x")
            assertEquals(ServerHeart("x", "2026-01-01T00:00:00Z"), provider.lookUpFavorite(key))
            assertEquals(listOf(endpoint), http.calls.map { it.first })
            assertEquals("x", io.ktor.http.parseQueryString(http.calls.single().second)["id"])

            http.payload = "\"$field\":{\"id\":\"x\"}"
            assertEquals(ServerHeart("x", null), provider.lookUpFavorite(key))
            for (without in listOf("", "\"$field\":{}", "\"$field\":{\"id\":\"another\"}")) {
                http.payload = without
                assertEquals(ProviderFailureKind.Connection, providerFailureKind(assertFails { provider.lookUpFavorite(key) }))
            }
            http.answer = { _, _ -> failed(70) }
            assertNull(provider.lookUpFavorite(key))
            http.answer = { _, _ -> failed(50) }
            assertEquals(ProviderFailureKind.Refused, providerFailureKind(assertFails { provider.lookUpFavorite(key) }))
        }
    }

    @Test fun failuresAreSortedByMeaning() = runTest {
        val cases: List<Pair<ProviderFailureKind, () -> String>> = buildList {
            for (code in listOf(0, 10, 30, 50, 60)) add(ProviderFailureKind.Refused to { failed(code) })
            for (code in 40..44) add(ProviderFailureKind.SignIn to { failed(code) })
            add(ProviderFailureKind.Gone to { failed(70) })
            for (status in listOf(401, 407)) add(ProviderFailureKind.SignIn to { throw NavidromeHttpException(status) })
            for (status in listOf(403, 404, 429, 500, 503)) {
                add(ProviderFailureKind.Connection to { throw NavidromeHttpException(status) })
            }
            add(ProviderFailureKind.Connection to { "<!DOCTYPE html><html>Sign in to the hotspot</html>" })
            add(ProviderFailureKind.Connection to { "{\"hotspot\":true}" })
            add(ProviderFailureKind.Connection to { throw NavidromeRateLimitException(1L, "Rate limit") })
            add(ProviderFailureKind.Connection to { throw HttpRequestTimeoutException("https://test.invalid", 1L) })
        }
        cases.forEachIndexed { index, (kind, respond) ->
            val provider = provider(Http().apply { answer = { _, _ -> respond() } })
            val error = assertFails { provider.setTrackFavorite(TrackId("s"), true) }
            assertEquals(kind, providerFailureKind(error), "Case $index: $error")
        }
    }

    @Test fun downloadMemberPagesUseCompleteSubsonicAlbumAndArtistResponses() = runTest {
        val http = Http().apply {
            payload = """ "album":{"id":"album","name":"Album","song":[
                {"id":"track","title":"Track","artist":"Artist","duration":180}
            ]},"artist":{"id":"artist","name":"Artist","album":[
                {"id":"album","name":"Album"}
            ]} """
        }
        val p = provider(http)

        assertEquals("track", p.albumTracksPage(AlbumId("album"), app.naviamp.domain.provider.MediaPageRequest(limit = 1)).items.single().id.value)
        assertEquals("album", p.artistAlbumsPage(ArtistId("artist"), app.naviamp.domain.provider.MediaPageRequest(limit = 1)).items.single().id.value)
    }

    @Test fun albumInformationUsesOnlyId3Identity() = runTest {
        val http = Http().apply { payload = "\"albumInfo\":{\"notes\":\"notes\"}" }
        assertEquals("notes", provider(http).albumInfo(AlbumId("a"))?.notes)
        assertEquals("getAlbumInfo2.view", http.calls.single().first)
    }

    @Test fun enhancedTranslationCannotReplaceMainLyrics() = runTest {
        val http = Http(listOf("songLyrics"))
        val p = provider(http)
        p.validateConnection()
        http.payload = """"lyricsList":{"structuredLyrics":[
            {"kind":"translation","synced":true,"line":[{"start":0,"value":"translation"},{"start":1,"value":"more"}]},
            {"kind":"main","synced":true,"line":[{"start":0,"value":"main"}]}]}"""
        assertEquals("main", p.lyrics(TrackId("s"))?.lines?.single()?.text)
    }

    @Test fun playlistOwnershipIsPreserved() = runTest {
        val http = Http().apply { payload = "\"playlists\":{\"playlist\":[{\"id\":\"p\",\"name\":\"Shared\",\"owner\":\"someone\",\"public\":true}]}" }
        val playlist = provider(http).playlists(20).single()
        assertEquals("someone", playlist.owner)
        assertEquals(true, playlist.public)
        assertFalse(playlist.canEdit)
    }

    @Test fun legacyCreationRoleDoesNotHideOwnedPlaylists() = runTest {
        val http = Http().apply {
            responses["getUser.view"] = """"user":{"username":"me","playlistRole":false}"""
            payload = """"playlists":{"playlist":[{"id":"p","name":"Mine","owner":"me"}]}"""
        }
        val p = provider(http)
        p.validateConnection()
        assertTrue(p.playlists(20).single().canEdit)
    }

    @Test fun explicitPlaylistPermissionOverridesOwnershipAndLegacyRole() = runTest {
        val http = Http().apply {
            responses["getUser.view"] = """"user":{"username":"me","playlistRole":false}"""
            payload = """"playlists":{"playlist":[
                {"id":"shared","name":"Shared editable","owner":"someone","readonly":false},
                {"id":"locked","name":"Mine locked","owner":"me","readonly":true}
            ]}"""
        }
        val p = provider(http)
        p.validateConnection()
        val playlists = p.playlists(20)
        assertTrue(playlists[0].canEdit)
        assertFalse(playlists[1].canEdit)
        assertFalse(playlists[1].canManage)
        assertEquals(false, p.playlistOwnedByCurrentUser(playlists[0]))
        assertEquals(true, p.playlistOwnedByCurrentUser(playlists[1]))
        assertNull(p.playlistOwnedByCurrentUser(Playlist("unknown", "Unknown owner", 0)))
    }

    @Test fun ownershipFallbackUsesServerAuthenticatedUsername() = runTest {
        val http = Http().apply {
            responses["getUser.view"] = """"user":{"username":"Me"}"""
            payload = """"playlists":{"playlist":[{"id":"p","name":"Mine","owner":"Me"}]}"""
        }
        val p = provider(http)
        p.validateConnection()
        assertTrue(p.playlists(20).single().canEdit)
        assertEquals(true, p.playlistOwnedByCurrentUser(p.playlists(20).single()))
    }

    @Test fun errorDocumentsCannotBecomeAudio() {
        for (type in listOf("text/xml", "application/octet-stream", null)) {
            val error = assertFailsWith<NavidromeException> {
                validateSubsonicMediaResponse(type, "<subsonic-response status=\"failed\"><error code=\"40\" message=\"Denied\"/></subsonic-response>".encodeToByteArray())
            }
            assertEquals(40, error.subsonicErrorCode)
        }
        assertFailsWith<NavidromeException> {
            validateSubsonicMediaResponse("application/json", "{\"subsonic-response\":{\"status\":\"failed\"}}".encodeToByteArray())
        }
        validateSubsonicMediaResponse("application/octet-stream", "fLaCbinary".encodeToByteArray())
        validateSubsonicMediaResponse(null, byteArrayOf(0, -1, 10))
    }

    @Test fun libraryFoldersAreMergedByRankingInsteadOfSelectionOrder() {
        fun album(id: String, created: String, plays: Int) = Album(AlbumId(id), id, "Artist", null, created,
            playCount = plays, lastPlayedAtIso8601 = created)
        val old = album("old", "2020-01-01T00:00:00Z", 1)
        val newer = album("new", "2025-01-01T00:00:00Z", 20)
        val newest = album("newest", "2026-01-01T00:00:00Z", 3)
        val folders = listOf(listOf(old), listOf(newest, newer))
        assertEquals(listOf(newest, newer), mergeSubsonicAlbumLists(folders, "newest", 2))
        assertEquals(listOf(newer, newest), mergeSubsonicAlbumLists(folders, "frequent", 2))
        assertEquals(listOf(newest, newer), mergeSubsonicAlbumLists(folders, "recent", 2))
    }

    @Test fun legacyLyricsUseKnownTrackMetadataWithoutAnotherSongRead() = runTest {
        val http = Http().apply {
            responses["getPlaylist.view"] = "\"playlist\":{\"entry\":[${song("s")}]}"
            responses["getLyrics.view"] = "\"lyrics\":{\"value\":\"First line\\nSecond line\"}"
        }
        val p = provider(http)
        p.validateConnection()
        p.playlistTracks("p")
        assertEquals(listOf("First line", "Second line"), p.lyrics(TrackId("s"))?.lines?.map { it.text })
        assertEquals(0, http.calls.count { it.first == "getSong.view" || it.first == "getLyricsBySongId.view" })
    }

    @Test fun accountDownloadRoleGovernsOnlyTheDownloadEndpoint() = runTest {
        val http = Http().apply { responses["getUser.view"] = "\"user\":{\"downloadRole\":false}" }
        val p = provider(http)
        p.validateConnection()
        assertTrue(p.capabilities.supportsDownloads)
        assertFalse(p.capabilities.supportsDownloadEndpoint)
        val saveUrl = p.downloadUrl(StreamRequest(TrackId("s"), StreamQuality.Original))
        assertTrue(saveUrl.contains("/stream.view?") && saveUrl.contains("format=raw"))
    }

    companion object {
        private fun envelope(body: String) = "{\"subsonic-response\":{\"status\":\"ok\"${if (body.isEmpty()) "" else ",$body"}}}"
        private fun starred(lists: String) = envelope("\"starred2\":{$lists}")
        private fun failed(code: Int) =
            "{\"subsonic-response\":{\"status\":\"failed\",\"error\":{\"code\":$code,\"message\":\"No\"}}}"
        private fun song(id: String) = "{\"id\":\"$id\",\"title\":\"Song\",\"artist\":\"Artist\"}"
    }
}
