package app.naviamp.provider.jellyfin

import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.AudioCodec
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.TrackId
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.network.SharedHttpResponse
import app.naviamp.domain.provider.AlphabeticalLibraryKind
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.PlaybackReportState
import app.naviamp.domain.provider.ProviderFailureKind
import app.naviamp.domain.provider.ProviderMediaByteResponse
import app.naviamp.domain.provider.providerFailureKind
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFails
import kotlin.test.assertFailsWith

@OptIn(ExperimentalCoroutinesApi::class)
class JellyfinProviderTest {
    @Test fun artworkResolutionDependsOnItsPresentation() {
        val provider = fixture().provider
        assertTrue(provider.coverArtUrl("cover").contains("maxWidth=512"))
        assertTrue(provider.coverArtUrl("cover", app.naviamp.domain.provider.CoverArtSize.Hero)
            .contains("maxWidth=2048"))
    }

    @Test fun creatorOwnershipUsesOwnerOnlyEndpointAndDoesNotTreatFailuresAsOwnership() = runTest {
        val playlist = app.naviamp.domain.Playlist("playlist", "Playlist", 0)
        val owner = fixture(responses = mapOf("/Playlists/playlist/Users" to "[]"))
        assertTrue(owner.provider.playlistOwnedByCurrentUser(playlist))
        val shared = fixture(responses = mapOf("/Playlists/playlist/Users" to "Forbidden"), responseStatus = 403)
        assertFalse(shared.provider.playlistOwnedByCurrentUser(playlist))
        for (status in listOf(401, 404, 500)) {
            val failed = fixture(responses = mapOf("/Playlists/playlist/Users" to "Unavailable"), responseStatus = status)
            assertFailsWith<JellyfinException> { failed.provider.playlistOwnedByCurrentUser(playlist) }
        }
    }

    @Test fun playlistLookupEnumeratesBeyondFirstPageWithoutMusicFolderRestrictions() = runTest {
        fun page(start: Int, count: Int) = """{"Items":[${(start until start + count).joinToString(",") { """{"Id":"p-$it","Name":"List $it"}""" }}],"TotalRecordCount":501}"""
        val fixture = fixture(responses = mapOf("startIndex=0" to page(0, 200),
            "startIndex=200" to page(200, 200), "startIndex=400" to page(400, 101)), selectedMusicFolderIds = listOf("folder"))
        assertEquals(501, fixture.provider.playlists(501).size)
        assertEquals(3, fixture.http.requestedUrls.size)
        assertTrue(fixture.http.requestedUrls.none { "parentId=" in it })
    }
    @Test
    fun favoriteTrackPagesUseServerFilterAndPreserveContinuationAndFolderScope() = runTest {
        val fixture = fixture(responses = mapOf(
            "includeItemTypes=Audio" to """{"Items":[{"Id":"track","Name":"Track"}],"TotalRecordCount":4}""",
        ), selectedMusicFolderIds = listOf("folder"))
        val page = fixture.provider.favoriteTracksPage(MediaPageRequest(offset = 2, limit = 1))
        assertEquals("track", page.items.single().id.value)
        assertEquals(3, page.nextRequest?.offset)
        val url = fixture.http.requestedUrls.single()
        assertTrue("isFavorite=true" in url)
        assertTrue("startIndex=2" in url && "limit=1" in url && "parentId=folder" in url)
    }

    @Test
    fun favoriteDownloadPagesRequestFilteredAlbumsAndArtists() = runTest {
        val fixture = fixture(responses = mapOf(
            "includeItemTypes=MusicAlbum" to """{"Items":[{"Id":"album","Name":"Album"}],"TotalRecordCount":1}""",
            "includeItemTypes=MusicArtist" to """{"Items":[{"Id":"artist","Name":"Artist"}],"TotalRecordCount":1}""",
        ))

        assertEquals("album", fixture.provider.favoriteAlbumsPage(MediaPageRequest(limit = 2)).items.single().id.value)
        assertEquals("artist", fixture.provider.favoriteArtistsPage(MediaPageRequest(limit = 2)).items.single().id.value)
        assertTrue(fixture.http.requestedUrls.all { "isFavorite=true" in it })
    }

    @Test
    fun downloadMemberPagesUseAlbumAndArtistFiltersWithoutDetailLimits() = runTest {
        val fixture = fixture(responses = mapOf(
            "includeItemTypes=Audio" to """{"Items":[{"Id":"track","Name":"Track"}],"TotalRecordCount":401}""",
            "includeItemTypes=MusicAlbum" to """{"Items":[{"Id":"album","Name":"Album"}],"TotalRecordCount":301}""",
        ))

        val tracks = fixture.provider.albumTracksPage(AlbumId("album"), MediaPageRequest(offset = 200, limit = 200))
        val albums = fixture.provider.artistAlbumsPage(ArtistId("artist"), MediaPageRequest(offset = 200, limit = 200))

        assertEquals("track", tracks.items.single().id.value)
        assertTrue(tracks.hasMore)
        assertEquals("album", albums.items.single().id.value)
        assertTrue(albums.hasMore)
        assertTrue(fixture.http.requestedUrls.any { "parentId=album" in it && "startIndex=200" in it })
        assertTrue(fixture.http.requestedUrls.any { "albumArtistIds=artist" in it && "startIndex=200" in it })
    }

    @Test
    fun appearanceQueryFailureKeepsPrimaryDiscographyAvailable() = runTest {
        val fixture = fixture(responses = mapOf(
            "/Items/artist?" to """{"Id":"artist","Name":"Artist"}""",
            "albumArtistIds=artist" to """{"Items":[{"Id":"primary","Name":"Primary"}],"TotalRecordCount":1}""",
        ))
        val result = fixture.provider.artistDiscography(ArtistId("artist"))
        assertEquals("primary", result.primary.albums.single().id.value)
        assertTrue(result.appearanceLoadFailed)
        assertTrue(result.appearanceTracks.isEmpty())
    }

    @Test
    fun membershipRemovalDeletesOnlyMatchingOccurrenceIdsWithoutReaddingAnything() = runTest {
        val fixture = fixture(responses = mapOf("/Playlists/list/Items" to """
            {"Items":[
              {"Id":"keep","PlaylistItemId":"entry-keep"},
              {"Id":"remove","PlaylistItemId":"entry-one"},
              {"Id":"remove","PlaylistItemId":"entry-two"}
            ],"TotalRecordCount":3}
        """.trimIndent()))
        fixture.provider.removeTrackFromPlaylist("list", TrackId("remove"))
        val mutation = fixture.http.mutations.single()
        assertEquals("DELETE", mutation.first)
        assertTrue("entry-one" in mutation.second && "entry-two" in mutation.second)
        assertFalse("entry-keep" in mutation.second)
        assertTrue(fixture.http.jsonPosts.isEmpty())
    }

    @Test
    fun missingOccurrenceIdRefusesRemovalBeforeAnyMutation() = runTest {
        val fixture = fixture(responses = mapOf("/Playlists/list/Items" to
            """{"Items":[{"Id":"remove"}],"TotalRecordCount":1}"""))
        assertFailsWith<IllegalArgumentException> {
            fixture.provider.removeTrackFromPlaylist("list", TrackId("remove"))
        }
        assertTrue(fixture.http.mutations.isEmpty())
    }

    @Test
    fun searchUsesSelectedLibraryPaginationAndUrlEncodingAcrossMediaTypes() = runTest {
        val fixture = fixture(
            responses = mapOf(
                "includeItemTypes=MusicArtist" to """{"Items":[{"Id":"artist-1","Name":"AC/DC"}],"TotalRecordCount":2}""",
                "includeItemTypes=MusicAlbum" to """{"Items":[{"Id":"album-1","Name":"Back in Black"}],"TotalRecordCount":2}""",
                "includeItemTypes=Audio" to """{"Items":[{"Id":"track-1","Name":"Hells Bells"}],"TotalRecordCount":2}""",
            ),
            selectedMusicFolderIds = listOf("library-1"),
        )

        val results = fixture.provider.search("  AC/DC & live  ", 1)

        assertEquals("AC/DC", results.artists.single().name)
        assertEquals("Back in Black", results.albums.single().title)
        assertEquals("Hells Bells", results.tracks.single().title)
        assertEquals(3, fixture.http.requestedUrls.size)
        fixture.http.requestedUrls.forEach { url ->
            assertTrue(url.contains("parentId=library-1"), url)
            assertTrue(url.contains("limit=1"), url)
            assertTrue(url.contains("searchTerm=AC%2FDC+%26+live"), url)
        }
    }

    @Test
    fun randomSongsSampleOnlyTheSelectedLibrariesAndKeepPlayCounts() = runTest {
        val fixture = fixture(
            responses = mapOf(
                "parentId=library-1" to """{"Items":[{"Id":"one","Name":"One","UserData":{"PlayCount":2}}]}""",
                "parentId=library-2" to """{"Items":[{"Id":"two","Name":"Two","UserData":{"PlayCount":0}}]}""",
            ),
            selectedMusicFolderIds = listOf("library-1", "library-2"),
        )

        val tracks = fixture.provider.randomSongs(limit = 50)

        assertEquals(mapOf("one" to 2, "two" to 0), tracks.associate { it.id.value to it.playCount })
        assertEquals(2, fixture.http.requestedUrls.size)
        fixture.http.requestedUrls.forEach { url ->
            assertTrue("sortBy=Random" in url && "parentId=library-" in url, url)
        }
    }

    @Test
    fun requestFailuresAndMalformedPayloadsAreActionable() = runTest {
        val rejected = fixture(
            responses = mapOf("includeItemTypes=MusicAlbum" to "{}"),
            responseStatus = 401,
        )
        val authorization = assertFailsWith<JellyfinException> { rejected.provider.albums(10, 0) }
        assertTrue(authorization.message.orEmpty().contains("session is no longer valid"))
        assertTrue(authorization.message.orEmpty().contains("reconnect"))

        val malformed = fixture(responses = mapOf("includeItemTypes=MusicAlbum" to "not-json"))
        val invalid = assertFailsWith<JellyfinException> { malformed.provider.albums(10, 0) }
        assertTrue(invalid.message.orEmpty().contains("invalid response"))
        assertFalse(invalid.message.orEmpty().contains("not-json"), "Raw server bodies must not leak into UI errors")
    }

    @Test
    fun mapsMusicLibrariesAndPagedAlbumsFromJellyfinItems() = runTest {
        val fixture = fixture(
            responses = mapOf(
                "/UserViews" to """
                    {"Items":[
                      {"Id":"music","Name":"Music","CollectionType":"music"},
                      {"Id":"movies","Name":"Movies","CollectionType":"movies"}
                    ],"TotalRecordCount":2}
                """.trimIndent(),
                "includeItemTypes=MusicAlbum" to """
                    {"Items":[{
                      "Id":"album-1","Name":"Kind of Blue","AlbumArtist":"Miles Davis",
                      "ProductionYear":1959,"DateCreated":"2026-01-02T03:04:05Z",
                      "ImageTags":{"Primary":"tag"},
                      "AlbumArtists":[{"Id":"artist-1","Name":"Miles Davis"}],
                      "UserData":{"IsFavorite":true}
                    }],"TotalRecordCount":3}
                """.trimIndent(),
            ),
        )

        assertEquals(listOf(JellyfinMusicLibrary("music", "Music")), fixture.provider.musicLibraries())
        val page = fixture.provider.albumsPage(MediaPageRequest(offset = 0, limit = 1))

        assertEquals(1, page.items.size)
        assertTrue(page.hasMore)
        assertEquals("Kind of Blue", page.items.single().title)
        assertEquals(1959, page.items.single().releaseYear)
        assertEquals("album-1", page.items.single().coverArtId)
        assertEquals("artist-1", page.items.single().artistCredits.single().id?.value)
        assertEquals("favorite", page.items.single().favoritedAtIso8601)
        assertTrue(fixture.http.requestedUrls.last().contains("userId=user-id"))
        assertTrue(fixture.http.requestedUrls.last().contains("includeItemTypes=MusicAlbum"))
    }

    @Test
    fun mapsTracksAndAlbumDetailsIncludingAudioMetadata() = runTest {
        val trackResponse = """
            {"Items":[{
              "Id":"track-1","Name":"So What","AlbumId":"album-1","Album":"Kind of Blue",
              "ProductionYear":1959,"RunTimeTicks":5450000000,"AlbumPrimaryImageTag":"tag",
              "ParentIndexNumber":2,"IndexNumber":7,
              "Artists":["Miles Davis"],"ArtistItems":[{"Id":"artist-1","Name":"Miles Davis"}],
              "Genres":["Jazz"],"ParentId":"disc-1",
              "MediaSources":[{"Container":"flac","Bitrate":1411000}],
              "MediaStreams":[{"Type":"Audio","Codec":"flac","BitRate":1411000,"BitDepth":24,"SampleRate":96000}],
              "UserData":{"PlayCount":7,"LastPlayedDate":"2026-01-01T00:00:00Z"}
            }],"TotalRecordCount":1}
        """.trimIndent()
        val fixture = fixture(
            responses = mapOf(
                "/Items/album-1?" to """
                    {"Id":"album-1","Name":"Kind of Blue","AlbumArtist":"Miles Davis","ImageTags":{"Primary":"tag"}}
                """.trimIndent(),
                "parentId=album-1" to trackResponse,
                "includeItemTypes=Audio" to trackResponse,
            ),
        )

        val details = fixture.provider.album(AlbumId("album-1"))
        val track = details.tracks.single()

        assertEquals("Kind of Blue", details.album.title)
        assertEquals("So What", track.title)
        assertEquals(2, track.discNumber)
        assertEquals(7, track.trackNumber)
        assertEquals(545, track.durationSeconds)
        assertEquals("artist-1", track.artistId?.value)
        assertEquals("flac", track.audioInfo?.codec)
        assertEquals(1_411, track.audioInfo?.bitrateKbps)
        assertEquals(24, track.audioInfo?.bitDepth)
        assertEquals(96_000, track.audioInfo?.samplingRateHz)
        assertEquals(listOf("Jazz"), track.genres)
        assertEquals(7, track.playCount)
    }

    private fun artistArtworkFixture(item: String) = fixture(
        responses = linkedMapOf(
            "/Items/artist-1?" to item,
            "albumArtistIds=artist-1" to """{"Items":[],"TotalRecordCount":0}""",
            "includeItemTypes=Audio" to """{"Items":[],"TotalRecordCount":0}""",
        ),
    )

    @Test
    fun jellyfinArtistMapsLogoAndBackdrops() = runTest {
        val fixture = artistArtworkFixture(
            """
            {"Id":"artist-1","Name":"Band","ImageTags":{"Primary":"p","Logo":"L"},
             "BackdropImageTags":["b0","b1"],"ProviderIds":{"MusicBrainzArtist":"mb-1"}}
            """.trimIndent(),
        )

        val info = fixture.provider.artist(ArtistId("artist-1")).info

        val logo = info?.logoUrl.orEmpty()
        assertTrue("Items/artist-1/Images/Logo" in logo, logo)
        assertTrue("tag=L" in logo && "format=Png" in logo && "maxWidth=800" in logo, logo)
        val backdrops = info?.backdropUrls.orEmpty()
        assertEquals(2, backdrops.size)
        assertTrue("Items/artist-1/Images/Backdrop/0" in backdrops[0] && "tag=b0" in backdrops[0], backdrops[0])
        assertTrue("Items/artist-1/Images/Backdrop/1" in backdrops[1] && "tag=b1" in backdrops[1], backdrops[1])
        assertTrue(backdrops.all { "maxWidth=1920" in it })
        assertEquals("mb-1", info?.musicBrainzId)
        assertEquals(null, info?.biography)
        assertEquals(null, info?.largeImageUrl)
    }

    @Test
    fun jellyfinArtistWithOnlyBackdropHasNoLogo() = runTest {
        val fixture = artistArtworkFixture("""{"Id":"artist-1","Name":"Band","BackdropImageTags":["b0"]}""")

        val info = fixture.provider.artist(ArtistId("artist-1")).info

        assertEquals(null, info?.logoUrl)
        assertEquals(1, info?.backdropUrls?.size)
    }

    @Test
    fun jellyfinArtistWithOnlyLogoHasNoBackdrops() = runTest {
        val fixture = artistArtworkFixture("""{"Id":"artist-1","Name":"Band","ImageTags":{"Logo":"L"},"BackdropImageTags":[]}""")

        val info = fixture.provider.artist(ArtistId("artist-1")).info

        assertTrue(info?.logoUrl.orEmpty().contains("Images/Logo"))
        assertEquals(emptyList(), info?.backdropUrls)
    }

    @Test
    fun jellyfinArtistWithoutArtworkHasNoInfo() = runTest {
        val fixture = artistArtworkFixture("""{"Id":"artist-1","Name":"Band","ImageTags":{"Primary":"p"}}""")

        assertEquals(null, fixture.provider.artist(ArtistId("artist-1")).info)
    }

    @Test
    fun jellyfinArtistDiscographyCarriesLogo() = runTest {
        val fixture = artistArtworkFixture("""{"Id":"artist-1","Name":"Band","ImageTags":{"Logo":"L"}}""")

        val info = fixture.provider.artistDiscography(ArtistId("artist-1")).primary.info

        assertTrue(info?.logoUrl.orEmpty().contains("Images/Logo"))
    }

    @Test
    fun artistDiscographySeparatesPrimaryReleasesFromStableIdAppearances() = runTest {
        val fixture = fixture(
            responses = linkedMapOf(
                "/Items/artist-1?" to """{"Id":"artist-1","Name":"Guest Artist"}""",
                "albumArtistIds=artist-1" to """
                    {"Items":[{"Id":"primary-album","Name":"Primary","AlbumArtist":"Guest Artist"}],"TotalRecordCount":1}
                """.trimIndent(),
                "includeItemTypes=Audio" to """
                    {"Items":[
                      {"Id":"primary-track","Name":"Own Song","AlbumId":"primary-album","Artists":["Guest Artist"],"ArtistItems":[{"Id":"artist-1","Name":"Guest Artist"}]},
                      {"Id":"guest-track","Name":"Guest Verse","AlbumId":"appearance-album","Album":"Compilation","Artists":["Stage Name"],"ArtistItems":[{"Id":"artist-1","Name":"Stage Name"}]},
                      {"Id":"unmapped-track","Name":"Unmapped Remix","AlbumId":"appearance-album","Album":"Compilation","Artists":["Guest Artist"],"ArtistItems":[{"Name":"Guest Artist"}]},
                      {"Id":"standalone-track","Name":"Standalone Feature","Artists":["Guest Artist"],"ArtistItems":[{"Id":"artist-1","Name":"Guest Artist"}]}
                    ],"TotalRecordCount":4}
                """.trimIndent(),
                "/Items/appearance-album?" to """
                    {"Id":"appearance-album","Name":"Compilation","AlbumArtist":"Various Artists"}
                """.trimIndent(),
            ),
        )

        val discography = fixture.provider.artistDiscography(ArtistId("artist-1"))

        assertEquals(listOf("primary-album"), discography.primary.albums.map { it.id.value })
        assertEquals(listOf("appearance-album"), discography.appearanceAlbums.map { it.id.value })
        assertEquals(
            listOf("guest-track", "unmapped-track", "standalone-track"),
            discography.appearanceTracks.map { it.id.value },
        )
        assertTrue(fixture.http.requestedUrls.any { it.contains("artistIds=artist-1") })
    }

    @Test
    fun alphabeticalOffsetsBinarySearchTheServerSortedAlbumAndSongCatalogs() = runTest {
        val fixture = fixture(
            responses = linkedMapOf(
                "includeItemTypes=MusicAlbum&startIndex=0" to
                    """{"Items":[{"Id":"album-a","Name":"A"}],"TotalRecordCount":4}""",
                "includeItemTypes=MusicAlbum&startIndex=2" to
                    """{"Items":[{"Id":"album-m","Name":"M"}],"TotalRecordCount":4}""",
                "includeItemTypes=MusicAlbum&startIndex=1" to
                    """{"Items":[{"Id":"album-f","Name":"F"}],"TotalRecordCount":4}""",
                "includeItemTypes=Audio&startIndex=0" to
                    """{"Items":[{"Id":"track-a","Name":"A"}],"TotalRecordCount":4}""",
                "includeItemTypes=Audio&startIndex=2" to
                    """{"Items":[{"Id":"track-m","Name":"M"}],"TotalRecordCount":4}""",
                "includeItemTypes=Audio&startIndex=1" to
                    """{"Items":[{"Id":"track-f","Name":"F"}],"TotalRecordCount":4}""",
            ),
        )

        assertEquals(2, fixture.provider.alphabeticalLibraryOffset(AlphabeticalLibraryKind.Albums, 'M'))
        assertEquals(2, fixture.provider.alphabeticalLibraryOffset(AlphabeticalLibraryKind.Tracks, 'M'))
        assertTrue(fixture.http.requestedUrls.all { "limit=1" in it })
    }

    @Test
    fun directStreamUsesTokenButArtworkUsesAuthenticatedByteLoading() = runTest {
        val fixture = fixture(binaryResponse = JellyfinBinaryResponse(200, byteArrayOf(1, 2, 3)))

        val streamUrl = fixture.provider.streamUrl(
            StreamRequest(TrackId("track-1"), StreamQuality.Original),
        )
        val artworkUrl = fixture.provider.coverArtUrl("album-1")

        assertTrue(streamUrl.contains("Audio/track-1/stream"))
        // Jellyfin 12 ignores the legacy api_key parameter unless legacy authorization is re-enabled (#730).
        assertTrue(streamUrl.contains("ApiKey=access-token"))
        assertFalse(streamUrl.contains("api_key="))
        assertFalse(artworkUrl.contains("access-token"))
        assertEquals(listOf<Byte>(1, 2, 3), fixture.provider.bytesForOwnedUrl(artworkUrl)?.toList())
        assertTrue(fixture.http.lastBinaryHeaders.getValue("Authorization").contains("Token=\"access-token\""))
        assertNull(fixture.provider.bytesForOwnedUrl("https://untrusted.example/image"))
    }

    @Test
    fun downloadsUseTheAuthenticatedJellyfinSessionInsteadOfTheGenericClient() = runTest {
        val fixture = fixture()
        val chunks = mutableListOf<Byte>()
        val url = fixture.provider.streamUrl(StreamRequest(TrackId("track-1"), StreamQuality.Original))

        val downloaded = fixture.provider.downloadStream(url, UnusedSharedHttpClient) { bytes, count ->
            chunks += bytes.take(count)
        }

        assertTrue(downloaded)
        assertEquals(listOf<Byte>(4, 5, 6), chunks)
        assertEquals(url, fixture.http.downloadedUrl)
        assertTrue(fixture.http.downloadHeaders.getValue("Authorization").contains("Token=\"access-token\""))
        assertFalse(
            fixture.provider.downloadStream("https://untrusted.example/audio", UnusedSharedHttpClient) { _, _ -> },
        )
    }

    @Test
    fun castStreamUsesAuthenticatedSessionAndForwardsByteRange() = runTest {
        val fixture = fixture()
        var response: ProviderMediaByteResponse? = null
        val bytes = mutableListOf<Byte>()

        assertTrue(fixture.provider.streamTrackBytes(
            StreamRequest(TrackId("track-1"), StreamQuality.Original),
            "bytes=20-23",
            headOnly = false,
            onResponse = { response = it },
            writeChunk = { chunk, count -> bytes += chunk.take(count) },
        ))

        assertTrue(fixture.http.streamedUrl?.contains("Audio/track-1/stream") == true)
        assertEquals("bytes=20-23", fixture.http.streamHeaders["Range"])
        assertTrue(fixture.http.streamHeaders.getValue("Authorization").contains("Token=\"access-token\""))
        assertEquals("bytes 20-23/100", response?.contentRange)
        assertEquals(listOf<Byte>(4, 5, 6), bytes)
    }

    @Test
    fun exposesAndBuildsJellyfinTranscodedStreams() = runTest {
        val fixture = fixture()

        assertTrue(fixture.provider.capabilities.supportsStreamingTranscode)
        assertTrue(fixture.provider.capabilities.supportsDownloadTranscode)

        listOf(
            AudioCodec.Mp3 to "mp3",
            AudioCodec.Aac to "aac",
            AudioCodec.Opus to "opus",
        ).forEach { (codec, jellyfinCodec) ->
            val url = fixture.provider.streamUrl(
                StreamRequest(
                    trackId = TrackId("track-1"),
                    quality = StreamQuality.Transcoded(codec, bitrateKbps = 128),
                    startPositionSeconds = 95.8,
                ),
            )

            assertTrue(url.contains("Audio/track-1/universal"))
            assertTrue(url.contains("container=$jellyfinCodec"))
            assertTrue(url.contains("transcodingContainer=$jellyfinCodec"))
            assertTrue(url.contains("transcodingProtocol=http"))
            assertTrue(url.contains("audioCodec=$jellyfinCodec"))
            assertTrue(url.contains("maxStreamingBitrate=128000"))
            assertTrue(url.contains("audioBitRate=128000"))
            assertTrue(url.contains("enableRedirection=false"))
            assertTrue(url.contains("userId=user-id"))
            assertTrue(url.contains("ApiKey=access-token"))
            assertFalse(url.contains("api_key="))
            assertTrue(url.contains("startTimeTicks=958000000"))
        }
    }

    @Test
    fun exposesAndUsesJellyfinFavoriteMutations() = runTest {
        val fixture = fixture()

        assertTrue(fixture.provider.capabilities.supportsTrackFavorites)
        assertTrue(fixture.provider.capabilities.supportsArtistFavorites)
        assertTrue(fixture.provider.capabilities.supportsAlbumFavorites)

        fixture.provider.setTrackFavorite(TrackId("track-1"), true)
        fixture.provider.setTrackFavorite(TrackId("track-1"), false)

        assertEquals("POST", fixture.http.mutations[0].first)
        assertTrue(fixture.http.mutations[0].second.contains("UserFavoriteItems/track-1?userId=user-id"))
        assertEquals("DELETE", fixture.http.mutations[1].first)
    }

    @Test
    fun mapsJellyfinInstantMixesAndArtistPopularTracks() = runTest {
        val tracks = """
            {"Items":[{
              "Id":"track-1","Name":"So What","AlbumId":"album-1","Album":"Kind of Blue",
              "Artists":["Miles Davis"],"ArtistItems":[{"Id":"artist-1","Name":"Miles Davis"}],
              "MediaStreams":[{"Type":"Audio","Codec":"flac","BitRate":1411000}]
            }],"TotalRecordCount":1}
        """.trimIndent()
        val fixture = fixture(
            responses = mapOf(
                "/Artists/artist-1/InstantMix" to tracks,
                "/MusicGenres/Alternative%20Rock/InstantMix" to tracks,
                "sortBy=PlayCount" to tracks,
            ),
        )

        assertTrue(fixture.provider.capabilities.supportsArtistRadio)
        assertEquals("track-1", fixture.provider.artistRadio(ArtistId("artist-1"), 25).single().id.value)
        assertTrue(fixture.http.requestedUrls.last().contains("limit=25"))

        val popular = fixture.provider.popularTracks(Artist(ArtistId("artist-1"), "Miles Davis"), 10)
        assertEquals("track-1", popular.candidates.single().sourceTrackId)
        assertEquals("track-1", popular.matchedTracksBySourceTrackId.getValue("track-1").id.value)
        assertTrue(fixture.http.requestedUrls.last().contains("artistIds=artist-1"))

        assertEquals("track-1", fixture.provider.genreRadio("Alternative Rock", 30).single().id.value)
        assertTrue(fixture.http.requestedUrls.last().contains("MusicGenres/Alternative%20Rock/InstantMix"))
    }

    @Test
    fun reportsPlaybackStartProgressPauseAndStop() = runTest {
        val fixture = fixture()

        assertTrue(fixture.provider.capabilities.supportsPlayReporting)
        fixture.provider.reportNowPlaying(TrackId("track-1"))
        fixture.provider.reportPlaybackState(TrackId("track-1"), PlaybackReportState.Playing, 12.5)
        fixture.provider.reportPlaybackState(TrackId("track-1"), PlaybackReportState.Paused, 14.0)
        fixture.provider.reportPlaybackState(TrackId("track-1"), PlaybackReportState.Stopped, 15.25)

        assertEquals(
            listOf(
                "/Sessions/Playing",
                "/Sessions/Playing/Progress",
                "/Sessions/Playing/Progress",
                "/Sessions/Playing/Stopped",
            ),
            fixture.http.jsonPosts.map { it.first.substringAfter("https://music.example.test") },
        )
        assertTrue(fixture.http.jsonPosts[1].second.contains("\"PositionTicks\":125000000"))
        assertTrue(fixture.http.jsonPosts[2].second.contains("\"IsPaused\":true"))
        assertTrue(fixture.http.jsonPosts[3].second.contains("\"PositionTicks\":152500000"))
    }

    @Test
    fun transcodedPlaybackLinksTheStreamToEveryReport() = runTest {
        val fixture = fixture(mapOf(transcodeAnswer("track-1")))
        val stream = playbackRequest("track-1", "play-1")

        val url = fixture.provider.streamUrl(stream)

        // The universal endpoint ignores a client's session id, so the stream endpoint is used.
        assertTrue(url.contains("/Audio/track-1/stream.mp3?"), url)
        assertTrue(url.contains("playSessionId=play-1"))
        assertTrue(url.contains("deviceId=device-id"))
        assertTrue(url.contains("ApiKey=access-token"))
        assertTrue(url.contains("audioCodec=mp3"))
        assertTrue(url.contains("audioBitRate=192000"))
        assertTrue(url.contains("transcodeReasons=ContainerBitrateExceedsLimit"))
        assertFalse(url.contains("static=true"))
        val profile = fixture.http.jsonPosts.single().second
        assertTrue(profile.contains("\"MaxStreamingBitrate\":192000"))
        assertTrue(profile.contains("\"UserId\":\"user-id\""))

        // Reopening the same playback's stream keeps its URL and does not ask the server again.
        assertEquals(url, fixture.provider.streamUrl(stream))
        assertEquals(1, fixture.http.jsonPosts.size)

        fixture.provider.reportPlaybackState(stream.trackId, PlaybackReportState.Playing, 1.0, stream)
        fixture.provider.reportPlaybackState(stream.trackId, PlaybackReportState.Stopped, 2.0, stream)
        assertEquals(
            listOf(
                "Playing" to ("Transcode" to "play-1"),
                "Playing/Progress" to ("Transcode" to "play-1"),
                "Playing/Stopped" to ("Transcode" to "play-1"),
            ),
            fixture.http.reports(),
        )
    }

    @Test
    fun originalAndServerApprovedOriginalStreamsReportDirectPlay() = runTest {
        val fixture = fixture(
            mapOf(
                "/Items/track-1/PlaybackInfo" to
                    """{"MediaSources":[{"SupportsDirectStream":true}],"PlaySessionId":"server-id"}""",
            ),
        )
        val original = playbackRequest("track-2", "play-2", StreamQuality.Original)
        val withinLimit = playbackRequest("track-1", "play-1")

        assertTrue(fixture.provider.streamUrl(original).contains("static=true"))
        assertTrue(fixture.http.jsonPosts.isEmpty())
        // The source already fits the requested quality, so it is not encoded a second time.
        val url = fixture.provider.streamUrl(withinLimit)
        assertTrue(url.contains("/Audio/track-1/stream?static=true"), url)

        fixture.provider.reportPlaybackState(original.trackId, PlaybackReportState.Starting, 0.0, original)
        fixture.provider.reportPlaybackState(withinLimit.trackId, PlaybackReportState.Starting, 0.0, withinLimit)
        assertEquals(
            listOf("play-2", "play-2", "play-1", "play-1").map { "DirectPlay" to it },
            fixture.http.reports().map { it.second },
        )
    }

    @Test
    fun preparingTheNextTrackLeavesTheCurrentReportsUnchanged() = runTest {
        val fixture = fixture(mapOf(transcodeAnswer("track-1"), transcodeAnswer("track-2")))
        val first = playbackRequest("track-1", "play-1")
        // The same track again, as when it repeats, and a next track at another quality.
        val repeated = playbackRequest("track-1", "play-2")
        val next = playbackRequest("track-2", "play-3", StreamQuality.Original)

        val firstUrl = fixture.provider.streamUrl(first)
        fixture.provider.reportPlaybackState(first.trackId, PlaybackReportState.Playing, 1.0, first)
        assertTrue(fixture.provider.streamUrl(repeated) != firstUrl)
        fixture.provider.streamUrl(next)
        fixture.provider.reportPlaybackState(first.trackId, PlaybackReportState.Stopped, 2.0, first)
        fixture.provider.reportPlaybackState(repeated.trackId, PlaybackReportState.Stopped, 2.0, repeated)
        fixture.provider.reportPlaybackState(next.trackId, PlaybackReportState.Stopped, 2.0, next)

        // Stopping the first play must never name, and so end, the prepared stream.
        assertEquals(
            List(3) { "Transcode" to "play-1" } +
                List(2) { "Transcode" to "play-2" } +
                List(2) { "DirectPlay" to "play-3" },
            fixture.http.reports().map { it.second },
        )
    }

    @Test
    fun aReplacedStreamUpdatesTheReportsWithoutStartingAnotherPlay() = runTest {
        val fixture = fixture(mapOf(transcodeAnswer("track-1")))
        val beforeSeek = playbackRequest("track-1", "play-1")
        val afterSeek = playbackRequest("track-1", "play-2").copy(startPositionSeconds = 95.8)

        fixture.provider.streamUrl(beforeSeek)
        fixture.provider.reportPlaybackState(beforeSeek.trackId, PlaybackReportState.Playing, 1.0, beforeSeek)
        val url = fixture.provider.streamUrl(afterSeek)
        assertTrue(url.contains("startTimeTicks=958000000"))
        assertTrue(url.contains("playSessionId=play-2"))
        assertEquals(1, fixture.http.jsonPosts.count { "/PlaybackInfo" in it.first }, "A seek must not ask again")
        fixture.provider.reportPlaybackState(afterSeek.trackId, PlaybackReportState.Playing, 96.0, afterSeek)
        // The stream is then replaced by a saved copy.
        fixture.provider.reportPlaybackState(afterSeek.trackId, PlaybackReportState.Playing, 97.0, null)

        val reports = fixture.http.reports()
        assertEquals(listOf("Playing", "Playing/Progress", "Playing/Progress", "Playing/Progress"), reports.map { it.first })
        assertEquals("Transcode" to "play-2", reports[2].second)
        assertEquals("DirectPlay", reports[3].second.first)
        assertTrue(reports[3].second.second !in setOf("play-1", "play-2"))
    }

    @Test
    fun seekingThenStoppingEndsEveryTranscodeThatWasReplaced() = runTest {
        val fixture = fixture(mapOf(transcodeAnswer("track-1"), transcodeAnswer("track-2")))
        val first = playbackRequest("track-1", "play-1")
        fixture.provider.streamUrl(first)
        fixture.provider.reportPlaybackState(first.trackId, PlaybackReportState.Playing, 1.0, first)
        // The next track is prepared, then two quick seeks replace both before anything is reported.
        fixture.provider.streamUrl(playbackRequest("track-2", "next-1"))
        fixture.provider.streamUrl(playbackRequest("track-1", "play-2").copy(startPositionSeconds = 30.0))
        val current = playbackRequest("track-1", "play-3").copy(startPositionSeconds = 60.0)
        fixture.provider.streamUrl(current)
        assertTrue(fixture.http.endedTranscodes().isEmpty())

        fixture.provider.reportPlaybackState(current.trackId, PlaybackReportState.Playing, 60.0, current)
        assertEquals(listOf("play-1", "next-1", "play-2"), fixture.http.endedTranscodes())
        assertTrue(fixture.http.mutations.all { "deviceId=device-id" in it.second })

        // The stop report names the last one, which Jellyfin then ends itself.
        fixture.provider.reportPlaybackState(current.trackId, PlaybackReportState.Stopped, 61.0, current)
        assertEquals("Playing/Stopped" to ("Transcode" to "play-3"), fixture.http.reports().last())
        assertEquals(3, fixture.http.endedTranscodes().size)
    }

    @Test
    fun switchingToASavedCopyEndsTheTranscodeButNotAPreparedOne() = runTest {
        val fixture = fixture(mapOf(transcodeAnswer("track-1"), transcodeAnswer("track-2")))
        val stream = playbackRequest("track-1", "play-1")
        val next = playbackRequest("track-2", "next-1")
        fixture.provider.streamUrl(stream)
        fixture.provider.reportPlaybackState(stream.trackId, PlaybackReportState.Playing, 1.0, stream)
        fixture.provider.streamUrl(next)

        fixture.provider.reportPlaybackState(stream.trackId, PlaybackReportState.Playing, 2.0, null)
        fixture.provider.reportPlaybackState(stream.trackId, PlaybackReportState.Stopped, 3.0, null)
        fixture.provider.reportPlaybackState(next.trackId, PlaybackReportState.Playing, 0.0, next)

        assertEquals(listOf("play-1"), fixture.http.endedTranscodes())
    }

    @Test
    fun aPreparedRepeatOfTheSameTrackIsNotEnded() = runTest {
        val fixture = fixture(mapOf(transcodeAnswer("track-1")))
        val first = playbackRequest("track-1", "play-1")
        val repeated = playbackRequest("track-1", "play-2")
        fixture.provider.streamUrl(first)
        fixture.provider.streamUrl(repeated)

        fixture.provider.reportPlaybackState(first.trackId, PlaybackReportState.Playing, 1.0, first)
        fixture.provider.reportPlaybackState(first.trackId, PlaybackReportState.Stopped, 2.0, first)
        fixture.provider.reportPlaybackState(repeated.trackId, PlaybackReportState.Playing, 0.0, repeated)

        assertTrue(fixture.http.endedTranscodes().isEmpty())
    }

    @Test
    fun failingToEndAReplacedTranscodeDoesNotFailTheReport() = runTest {
        val fixture = fixture(mapOf(transcodeAnswer("track-1")))
        val first = playbackRequest("track-1", "play-1")
        val second = playbackRequest("track-1", "play-2")
        fixture.http.deleteFailure = IllegalStateException("connection reset")
        fixture.provider.streamUrl(first)
        fixture.provider.reportPlaybackState(first.trackId, PlaybackReportState.Playing, 1.0, first)
        fixture.provider.streamUrl(second)

        fixture.provider.reportPlaybackState(second.trackId, PlaybackReportState.Playing, 2.0, second)

        assertEquals("Transcode" to "play-2", fixture.http.reports().last().second)
    }

    @Test
    fun stalledTranscodeCleanupDelaysTheNextReportOnlyBriefly() = runTest {
        val fixture = fixture(mapOf(transcodeAnswer("track-1")))
        val streams = (1..4).map { playbackRequest("track-1", "play-$it") }
        fixture.http.deleteDelayMillis = 60_000
        streams.forEach { fixture.provider.streamUrl(it) }
        val current = streams.last()

        // Core sends one report after another, so the next one waits for this one.
        fixture.provider.reportPlaybackState(current.trackId, PlaybackReportState.Playing, 1.0, current)
        assertEquals(1_000, currentTime, "The whole batch shares one limit")
        fixture.provider.reportPlaybackState(current.trackId, PlaybackReportState.Stopped, 2.0, current)

        assertEquals(1_000, currentTime, "Cleanup is not repeated")
        assertEquals(listOf("play-1", "play-2", "play-3"), fixture.http.endedTranscodes())
        assertTrue(fixture.http.jsonPosts.last().first.endsWith("/Sessions/Playing/Stopped"))
    }

    @Test
    fun stalledTranscodeCleanupDoesNotHoldBackAConcurrentReport() = runTest {
        val fixture = fixture(mapOf(transcodeAnswer("track-1")))
        val first = playbackRequest("track-1", "play-1")
        val second = playbackRequest("track-1", "play-2")
        fixture.http.deleteDelayMillis = 60_000
        fixture.provider.streamUrl(first)
        fixture.provider.streamUrl(second)
        val stalled = async {
            fixture.provider.reportPlaybackState(second.trackId, PlaybackReportState.Playing, 1.0, second)
        }
        delay(100)

        fixture.provider.reportPlaybackState(second.trackId, PlaybackReportState.Paused, 1.0, second)

        assertEquals(100, currentTime)
        stalled.await()
    }

    @Test
    fun localFilesReportDirectPlayEvenAfterTheirDownloadWasTranscoded() = runTest {
        val fixture = fixture()

        // Prefetch, downloads and analysis are not a playback, so nothing may link to them.
        val download = fixture.provider.streamUrl(playbackRequest("track-1", null))
        assertTrue(download.contains("/universal"))
        assertFalse(download.contains("playSessionId"))
        assertTrue(fixture.http.jsonPosts.isEmpty())
        fixture.provider.reportPlaybackState(TrackId("track-1"), PlaybackReportState.Playing, 1.0, null)

        assertTrue(fixture.http.reports().all { it.second.first == "DirectPlay" })
    }

    @Test
    fun aNewProviderAfterSessionRenewalKeepsDescribingTheRunningStream() = runTest {
        val answers = mapOf(transcodeAnswer("track-1"))
        val stream = playbackRequest("track-1", "play-1")
        fixture(answers).provider.streamUrl(stream)
        val renewed = fixture(answers)

        renewed.provider.reportPlaybackState(stream.trackId, PlaybackReportState.Playing, 30.0, stream)

        assertEquals(List(2) { "Transcode" to "play-1" }, renewed.http.reports().map { it.second })
    }

    @Test
    fun transcodedPlaybackFallsBackToTheUniversalStreamWithoutAPlaybackDecision() = runTest {
        val fixture = fixture()
        val stream = playbackRequest("track-1", "play-1")
        fixture.http.playbackInfoFailure = IllegalStateException("connection reset")

        assertTrue(fixture.provider.streamUrl(stream).contains("/Audio/track-1/universal"))
        fixture.provider.reportPlaybackState(stream.trackId, PlaybackReportState.Playing, 1.0, stream)

        assertTrue(fixture.http.reports().all { it.second == "Transcode" to "play-1" })
    }

    @Test
    fun aStalledPlaybackDecisionDelaysPlaybackOnlyBriefly() = runTest {
        val fixture = fixture(responses = mapOf(transcodeAnswer("track-1"), transcodeAnswer("track-2")))
        fixture.http.playbackInfoDelayMillis = 10_000
        val preloaded = async { fixture.provider.streamUrl(playbackRequest("track-2", "play-2")) }
        delay(900)
        val stream = playbackRequest("track-1", "play-1")

        val url = fixture.provider.streamUrl(stream)

        assertTrue(url.contains("/Audio/track-1/universal"))
        assertEquals(1_900, currentTime, "One track must not wait behind another track's decision")
        assertTrue(preloaded.await().contains("/Audio/track-2/universal"))
        assertEquals(url, fixture.provider.streamUrl(stream), "One playback keeps one stream")
        fixture.provider.streamUrl(playbackRequest("track-1", "play-3"))
        assertEquals(1_900, currentTime, "A seek must not wait again")
    }

    @Test
    fun aQualityChangeAsksForItsOwnDecision() = runTest {
        val fixture = fixture(mapOf(transcodeAnswer("track-1")))
        val before = playbackRequest("track-1", "play-1")
        val after = playbackRequest("track-1", "play-2", StreamQuality.Transcoded(AudioCodec.Mp3, bitrateKbps = 96))

        fixture.provider.streamUrl(before)
        val url = fixture.provider.streamUrl(after)

        assertTrue(url.contains("audioBitRate=96000") && url.contains("playSessionId=play-2"), url)
        assertEquals(
            listOf("192000", "96000"),
            fixture.http.jsonPosts.map { it.second.substringAfter("\"MaxStreamingBitrate\":").substringBefore(',') },
        )
    }

    private fun playbackRequest(
        trackId: String,
        playbackId: String?,
        quality: StreamQuality = StreamQuality.Transcoded(AudioCodec.Mp3, bitrateKbps = 192),
    ) = StreamRequest(TrackId(trackId), quality, playbackId = playbackId)

    private fun transcodeAnswer(trackId: String) = "/Items/$trackId/PlaybackInfo" to """
        {"MediaSources":[{"SupportsDirectPlay":false,"SupportsDirectStream":false,"SupportsTranscoding":true,
          "TranscodingUrl":"/audio/$trackId/stream.mp3?&AudioCodec=mp3&PlaySessionId=server-id&TranscodeReasons=ContainerBitrateExceedsLimit"
        }],"PlaySessionId":"server-id"}
    """.trimIndent()

    private fun FixtureJellyfinHttpClient.endedTranscodes(): List<String> =
        mutations.filter { (method, url) -> method == "DELETE" && "/Videos/ActiveEncodings?" in url }
            .map { it.second.substringAfter("playSessionId=").substringBefore("&") }

    /** Each playback report as its endpoint, play method and play session id. */
    private fun FixtureJellyfinHttpClient.reports(): List<Pair<String, Pair<String, String>>> =
        jsonPosts.filter { "/Sessions/Playing" in it.first }.map { (url, body) ->
            fun field(name: String) = body.substringAfter("\"$name\":\"").substringBefore('"')
            url.substringAfter("/Sessions/") to (field("PlayMethod") to field("PlaySessionId"))
        }

    @Test
    fun listsAndMutatesJellyfinPlaylists() = runTest {
        val playlistTracks = """
            {"Items":[{
              "Id":"track-1","PlaylistItemId":"entry-1","Name":"So What","Album":"Kind of Blue",
              "Artists":["Miles Davis"],"ArtistItems":[{"Id":"artist-1","Name":"Miles Davis"}]
            }],"TotalRecordCount":1}
        """.trimIndent()
        val fixture = fixture(
            responses = mapOf(
                "includeItemTypes=Playlist" to """
                    {"Items":[{"Id":"playlist-1","Name":"Late Night","ChildCount":1}],"TotalRecordCount":1}
                """.trimIndent(),
                "/Playlists/playlist-1/Items" to playlistTracks,
            ),
        )

        assertEquals("Late Night", fixture.provider.playlists(20).single().name)
        assertEquals("track-1", fixture.provider.playlistTracks("playlist-1").single().id.value)

        val created = fixture.provider.createPlaylist("New Mix", listOf(TrackId("track-1")))
        assertEquals("playlist-new", created.id)
        assertTrue(fixture.http.jsonPosts.last().second.contains("\"MediaType\":\"Audio\""))

        fixture.provider.addTracksToPlaylist("playlist-1", listOf(TrackId("track-2")))
        fixture.provider.replacePlaylistTracks(
            "playlist-1",
            listOf(TrackId("track-1")),
            listOf(TrackId("track-3")),
        )
        fixture.provider.renamePlaylist("playlist-1", "Renamed")
        fixture.provider.deletePlaylist("playlist-1")

        assertTrue(fixture.http.mutations.any { (method, url) -> method == "POST" && url.contains("ids=track-2") })
        assertTrue(fixture.http.mutations.any { (method, url) -> method == "DELETE" && url.contains("entryIds=entry-1") })
        assertTrue(fixture.http.jsonPosts.any { (url, body) -> url.endsWith("Playlists/playlist-1") && body.contains("Renamed") })
        assertTrue(fixture.http.mutations.any { (method, url) -> method == "DELETE" && url.endsWith("Items/playlist-1") })
    }

    @Test
    fun mapsPlainAndWordSyncedJellyfinLyrics() = runTest {
        val syncedFixture = fixture(
            responses = mapOf(
                "/Audio/track-synced/Lyrics" to """
                    {
                      "Metadata":{"Artist":"Spineshank","Title":"New Disease","Offset":5000000,"IsSynced":true},
                      "Lyrics":[{
                        "Text":"Hello world","Start":10000000,
                        "Cues":[
                          {"Position":0,"EndPosition":5,"Start":10000000,"End":15000000},
                          {"Position":6,"EndPosition":11,"Start":15000000,"End":20000000}
                        ]
                      }]
                    }
                """.trimIndent(),
            ),
        )

        val synced = assertNotNull(syncedFixture.provider.lyrics(TrackId("track-synced")))
        assertTrue(synced.synced)
        assertEquals(1_000L, synced.lines.single().startMillis)
        assertEquals(500, synced.offsetMillis)
        assertEquals(listOf("Hello", "world"), synced.cueLines.single().cues.map { it.text })
        assertEquals(6, synced.cueLines.single().cues.last().byteStart)

        val plainFixture = fixture(
            responses = mapOf(
                "/Audio/track-plain/Lyrics" to """
                    {"Metadata":{"IsSynced":false},"Lyrics":[{"Text":"First line"},{"Text":"Second line"}]}
                """.trimIndent(),
            ),
        )
        val plain = assertNotNull(plainFixture.provider.lyrics(TrackId("track-plain")))
        assertFalse(plain.synced)
        assertEquals(listOf("First line", "Second line"), plain.lines.map { it.text })
        assertTrue(plain.cueLines.isEmpty())
    }

    private val noItems = """{"Items":[],"TotalRecordCount":0}"""

    private fun favoritePage(ids: List<String>, total: Int?): String {
        val items = ids.joinToString(",") { """{"Id":"$it","Name":"$it","UserData":{"IsFavorite":true}}""" }
        return """{"Items":[$items]${total?.let { ""","TotalRecordCount":$it""" }.orEmpty()}}"""
    }

    /** Answers [answer] for tracks and "none" for artists and albums. */
    private fun trackFixture(answer: (startIndex: Int) -> JellyfinHttpResponse) = fixture().also { fixture ->
        fixture.http.answer = { url ->
            if ("includeItemTypes=Audio" in url) answer(url.startIndex()) else JellyfinHttpResponse(200, noItems)
        }
    }

    private fun String.startIndex() = substringAfter("startIndex=").substringBefore('&').toInt()

    @Test
    fun allPagesOfAllKindsAreRead() = runTest {
        val all = mapOf(
            "MusicArtist" to List(501) { "artist-$it" }, "MusicAlbum" to listOf("album"), "Audio" to List(201) { "track-$it" },
        )
        val fixture = fixture(selectedMusicFolderIds = listOf("folder"))
        fixture.http.answer = { url ->
            val ids = all.getValue(url.substringAfter("includeItemTypes=").substringBefore('&'))
            JellyfinHttpResponse(200, favoritePage(ids.drop(url.startIndex()).take(200), ids.size))
        }

        val favorites = assertNotNull(fixture.provider.favorites())

        assertTrue(favorites.isWhole)
        assertEquals(all.getValue("MusicArtist"), favorites.artists.map { it.id.value })
        assertEquals("artist-0", favorites.artists.first().name)
        assertEquals(listOf(ServerHeart("album", "favorite")), favorites.albums)
        assertEquals(all.getValue("Audio").map { ServerHeart(it, "favorite") }, favorites.tracks)
        assertEquals(6, fixture.http.requestedUrls.size)
        assertTrue(fixture.http.requestedUrls.all { "isFavorite=true" in it && "parentId=folder" in it && "MediaSources" !in it })
    }

    @Test
    fun itemsThatAreNoFavoritesAreLeftOut() = runTest {
        val fixture = fixture()
        fixture.http.answer = {
            JellyfinHttpResponse(200, """{"Items":[
                {"Id":"yes","Name":"Yes","UserData":{"IsFavorite":true}},
                {"Id":"no","Name":"No","UserData":{"IsFavorite":false}},
                {"Id":"unmarked","Name":"Unmarked"}
            ],"TotalRecordCount":3}""")
        }

        val favorites = assertNotNull(fixture.provider.favorites())

        assertTrue(favorites.isWhole)
        val expected = listOf(ServerHeart("yes", "favorite"), ServerHeart("unmarked", null))
        assertEquals(expected, favorites.artists.map { ServerHeart(it.id.value, it.favoritedAtIso8601) })
        assertEquals(expected, favorites.albums)
        assertEquals(expected, favorites.tracks)
    }

    @Test
    fun aListThatEndsBeforeItsTotalIsNotWhole() = runTest {
        suspend fun check(name: String, expected: List<String>, page: (startIndex: Int) -> String) {
            val favorites = assertNotNull(trackFixture { JellyfinHttpResponse(200, page(it)) }.provider.favorites(), name)
            assertFalse(favorites.isWhole, name)
            assertEquals(expected, favorites.tracks.map { it.id }, name)
        }
        check("ends early", listOf("a")) { favoritePage(listOf("a").drop(it), 2) }
        check("no total", listOf("a", "b")) { favoritePage(listOf("a", "b").drop(it), null) }
        check("empty without a total", emptyList()) { favoritePage(emptyList(), null) }
        check("repeats a page", listOf("a", "b")) { favoritePage(listOf("a", "b"), 4) }
        check("repeats an item", listOf("a", "b", "c")) { favoritePage(if (it == 0) listOf("a", "b") else listOf("b", "c"), 4) }
        // One favorite was removed after the first page, so "c" moved to a place that was read already.
        check("changes meanwhile", listOf("a", "b", "d")) { if (it == 0) favoritePage(listOf("a", "b"), 4) else favoritePage(listOf("d"), 3) }
        check("an item without an id", listOf("a")) { """{"Items":[{"Id":"a","UserData":{"IsFavorite":true}},{}],"TotalRecordCount":2}""" }
        check("no list", emptyList()) { """{"TotalRecordCount":0}""" }
    }

    @Test
    fun aFavoriteRemovedAndOneAddedBetweenTwoPagesIsNotWhole() = runTest {
        // The total stays the same, and "c" moves to a place that was read already.
        val favorites = assertNotNull(trackFixture {
            val list = if (it == 0) listOf("a", "b", "c", "d") else listOf("b", "c", "d", "e")
            JellyfinHttpResponse(200, favoritePage(list.drop(it).take(2), 4))
        }.provider.favorites())
        assertFalse(favorites.isWhole)
        assertTrue("c" in favorites.tracks.map { it.id })
    }

    @Test
    fun anUnchangedListHasEachItemOnce() = runTest {
        suspend fun check(size: Int, total: Int?, isWhole: Boolean, starts: List<Int>) {
            val ids = List(size) { "track-$it" }
            val fixture = trackFixture { JellyfinHttpResponse(200, favoritePage(ids.drop(it).take(200), total)) }
            val favorites = assertNotNull(fixture.provider.favorites())
            assertEquals(isWhole, favorites.isWhole, "$size of $total")
            assertEquals(ids, favorites.tracks.map { it.id }, "$size of $total")
            assertEquals(starts, fixture.http.requestedUrls.filter { "=Audio" in it }.map { it.startIndex() }, "$size of $total")
        }
        check(size = 450, total = 450, isWhole = true, starts = listOf(0, 199, 398))
        check(size = 200, total = 200, isWhole = true, starts = listOf(0))
        // The last page has only the item that was read already.
        check(size = 200, total = 201, isWhole = false, starts = listOf(0, 199))
        check(size = 200, total = null, isWhole = false, starts = listOf(0, 199))
    }

    @Test
    fun aPageThatFailsKeepsWhatCame() = runTest {
        val first = List(200) { "track-$it" }
        for (status in listOf(403, 500)) {
            val favorites = assertNotNull(
                trackFixture { if (it == 0) JellyfinHttpResponse(200, favoritePage(first, 201)) else JellyfinHttpResponse(status, "") }
                    .provider.favorites(),
            )
            assertFalse(favorites.isWhole)
            assertEquals(first, favorites.tracks.map { it.id })
        }

        fun artistsFail(status: Int) = fixture().also { fixture ->
            fixture.http.answer = { url ->
                if ("MusicArtist" in url) JellyfinHttpResponse(status, "") else JellyfinHttpResponse(200, favoritePage(listOf("x"), 1))
            }
        }
        val refused = assertNotNull(artistsFail(403).provider.favorites())
        assertFalse(refused.isWhole)
        assertEquals(listOf("x"), refused.albums.map { it.id })
        for (status in listOf(401, 503)) {
            val fixture = artistsFail(status)
            assertFailsWith<JellyfinException> { fixture.provider.favorites() }
            assertEquals(1, fixture.http.requestedUrls.size)
        }
    }

    @Test
    fun aLookUpAsksForTheItemInAList() = runTest {
        val fixture = fixture(selectedMusicFolderIds = listOf("folder"))
        var response = JellyfinHttpResponse(200, favoritePage(listOf("x"), 1))
        fixture.http.answer = { response }
        for (kind in FavoriteKind.entries) {
            assertEquals(ServerHeart("x", "favorite"), fixture.provider.lookUpFavorite(FavoriteKey(kind, "x")))
        }
        assertEquals(3, fixture.http.requestedUrls.size)
        fixture.http.requestedUrls.forEach { url ->
            assertTrue("/Items?" in url && "ids=x" in url && "userId=user-id" in url && "parentId" !in url, url)
        }

        val key = FavoriteKey(FavoriteKind.Track, "x")
        suspend fun kindOfFailure() = providerFailureKind(assertFails { fixture.provider.lookUpFavorite(key) })
        response = JellyfinHttpResponse(200, """{"Items":[{"Id":"x","UserData":{"IsFavorite":false}}],"TotalRecordCount":1}""")
        assertEquals(ServerHeart("x", null), fixture.provider.lookUpFavorite(key))
        response = JellyfinHttpResponse(200, noItems)
        assertNull(fixture.provider.lookUpFavorite(key))
        response = JellyfinHttpResponse(404, "")
        assertEquals(ProviderFailureKind.Refused, kindOfFailure())
        for (unclear in listOf("{}", favoritePage(listOf("another"), 1), """{"Items":[{"Id":"x"}],"TotalRecordCount":1}""")) {
            response = JellyfinHttpResponse(200, unclear)
            assertEquals(ProviderFailureKind.Connection, kindOfFailure(), unclear)
        }
    }

    @Test
    fun failuresAreSortedByMeaning() = runTest {
        val fixture = fixture()
        val requests = listOf<suspend () -> Unit>(
            { fixture.provider.albums(1) },
            { fixture.provider.setTrackFavorite(TrackId("x"), true) },
            { fixture.provider.setTrackFavorite(TrackId("x"), false) },
        )
        suspend fun kindOf(answer: () -> JellyfinHttpResponse): ProviderFailureKind {
            fixture.http.answer = { answer() }
            return requests.map { request -> providerFailureKind(assertFails { request() }) }.distinct().single()
        }
        for (status in listOf(400, 403, 404)) assertEquals(ProviderFailureKind.Refused, kindOf { JellyfinHttpResponse(status, "") }, "$status")
        for (status in listOf(401, 407)) assertEquals(ProviderFailureKind.SignIn, kindOf { JellyfinHttpResponse(status, "") }, "$status")
        for (status in listOf(302, 408, 425, 429, 500, 503)) {
            assertEquals(ProviderFailureKind.Connection, kindOf { JellyfinHttpResponse(status, "") }, "$status")
        }
        assertEquals(ProviderFailureKind.Connection, kindOf { JellyfinHttpResponse(200, "<html>Sign in to the hotspot</html>") })
        assertEquals(ProviderFailureKind.Connection, kindOf { throw HttpRequestTimeoutException("https://music.example.test", 1L) })
    }

    @Test
    fun aFavoriteIsSavedOnlyWhenJellyfinSaysSo() = runTest {
        val fixture = fixture()
        for (favorite in listOf(true, false)) {
            suspend fun set(body: String, status: Int = 200) {
                fixture.http.answer = { JellyfinHttpResponse(status, body) }
                fixture.provider.setArtistFavorite(ArtistId("x"), favorite)
            }
            set("""{"IsFavorite":$favorite,"ItemId":"x"}""")
            val foreign = listOf("<html>Sign in</html>", "", "[]", "true", "{}", """{"ItemId":"x"}""", """{"error":"Sign in"}""")
            for (notSaved in foreign + listOf("""{"IsFavorite":${!favorite}}""", """{"IsFavorite":null}""")) {
                val error = assertFailsWith<JellyfinException>(notSaved) { set(notSaved) }
                assertNull(error.statusCode)
                assertEquals(ProviderFailureKind.Connection, providerFailureKind(error), notSaved)
            }
            assertFailsWith<JellyfinException> { set("", status = 204) }
        }
    }

    private fun fixture(
        responses: Map<String, String> = emptyMap(),
        binaryResponse: JellyfinBinaryResponse = JellyfinBinaryResponse(404, byteArrayOf()),
        responseStatus: Int = 200,
        selectedMusicFolderIds: List<String> = emptyList(),
    ): Fixture {
        val http = FixtureJellyfinHttpClient(responses, binaryResponse, responseStatus)
        val service = JellyfinSessionService(
            httpClient = http,
            identity = JellyfinClientIdentity("device-id", "Test", clientVersion = "1.0"),
        )
        val factory = JellyfinSessionServiceFactory { service }
        return Fixture(
            provider = JellyfinProvider(
                connection = JellyfinConnection(
                    baseUrl = "https://music.example.test",
                    username = "alice",
                    accessToken = "access-token",
                    userId = "user-id",
                    deviceId = "device-id",
                    serverVersion = "10.11.11",
                    selectedMusicFolderIds = selectedMusicFolderIds,
                ),
                sessionServices = factory,
            ),
            http = http,
        )
    }
}

private data class Fixture(
    val provider: JellyfinProvider,
    val http: FixtureJellyfinHttpClient,
)

private class FixtureJellyfinHttpClient(
    private val responses: Map<String, String>,
    private val binaryResponse: JellyfinBinaryResponse,
    private val responseStatus: Int,
) : JellyfinHttpClient {
    /** Answers instead of [responses]. */
    var answer: ((url: String) -> JellyfinHttpResponse)? = null
    val requestedUrls = mutableListOf<String>()
    val mutations = mutableListOf<Pair<String, String>>()
    val jsonPosts = mutableListOf<Pair<String, String>>()
    var playbackInfoDelayMillis = 0L
    var playbackInfoFailure: Exception? = null
    var deleteFailure: Exception? = null
    var deleteDelayMillis = 0L
    var lastBinaryHeaders: Map<String, String> = emptyMap()
    var downloadedUrl: String? = null
    var downloadHeaders: Map<String, String> = emptyMap()
    var streamedUrl: String? = null
    var streamHeaders: Map<String, String> = emptyMap()

    override suspend fun get(url: String, headers: Map<String, String>): JellyfinHttpResponse {
        requestedUrls += url
        answer?.let { return it(url) }
        val body = responses.entries.firstOrNull { (key, _) -> url.contains(key) }?.value
        return if (body == null) JellyfinHttpResponse(404, "") else JellyfinHttpResponse(responseStatus, body)
    }

    override suspend fun postJson(
        url: String,
        body: String,
        headers: Map<String, String>,
    ): JellyfinHttpResponse {
        jsonPosts += url to body
        if (url.contains("/PlaybackInfo")) {
            delay(playbackInfoDelayMillis)
            playbackInfoFailure?.let { throw it }
        }
        val response = responses.entries.firstOrNull { (key, _) -> key.endsWith("/PlaybackInfo") && url.contains(key) }
        return if (response != null) {
            JellyfinHttpResponse(200, response.value)
        } else if (url.endsWith("/Playlists")) {
            JellyfinHttpResponse(200, """{"Id":"playlist-new"}""")
        } else {
            JellyfinHttpResponse(204, "")
        }
    }

    override suspend fun post(url: String, headers: Map<String, String>): JellyfinHttpResponse {
        mutations += "POST" to url
        answer?.let { return it(url) }
        return JellyfinHttpResponse(200, """{"IsFavorite":true}""")
    }

    override suspend fun delete(url: String, headers: Map<String, String>): JellyfinHttpResponse {
        mutations += "DELETE" to url
        answer?.let { return it(url) }
        delay(deleteDelayMillis)
        deleteFailure?.let { throw it }
        return JellyfinHttpResponse(200, """{"IsFavorite":false}""")
    }

    override suspend fun getBytes(url: String, headers: Map<String, String>): JellyfinBinaryResponse {
        lastBinaryHeaders = headers
        return binaryResponse
    }

    override suspend fun download(
        url: String,
        headers: Map<String, String>,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean {
        downloadedUrl = url
        downloadHeaders = headers
        val bytes = byteArrayOf(4, 5, 6)
        writeChunk(bytes, bytes.size)
        return true
    }

    override suspend fun stream(
        url: String,
        headers: Map<String, String>,
        headOnly: Boolean,
        onResponse: suspend (ProviderMediaByteResponse) -> Unit,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean {
        streamedUrl = url
        streamHeaders = headers
        onResponse(ProviderMediaByteResponse(206, "audio/mpeg", 3, "bytes 20-23/100"))
        writeChunk(byteArrayOf(4, 5, 6), 3)
        return true
    }
}

private object UnusedSharedHttpClient : SharedHttpClient {
    override suspend fun get(url: String, headers: Map<String, String>): String? = null
    override suspend fun getBytes(url: String, headers: Map<String, String>): ByteArray? = null
    override suspend fun getResponse(url: String, headers: Map<String, String>): SharedHttpResponse? = null
    override suspend fun download(
        url: String,
        headers: Map<String, String>,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean = error("The generic HTTP client must not download Jellyfin media.")
}
