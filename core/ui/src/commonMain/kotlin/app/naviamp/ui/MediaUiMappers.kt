package app.naviamp.ui

import app.naviamp.domain.artwork.resolveArtistArtwork
import app.naviamp.domain.media.albumDiscSections

import app.naviamp.domain.home.FavoriteArtistsStatus
import app.naviamp.domain.home.sortedFavoriteArtists
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.Genre
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Lyrics
import app.naviamp.domain.Playlist
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.resolvedArtistCredits
import app.naviamp.domain.media.nameOnlyArtistCredit
import app.naviamp.domain.isInternetRadioTrack
import app.naviamp.domain.audio.AudioTag
import app.naviamp.domain.cache.DownloadJob
import app.naviamp.domain.cache.DownloadJobItemStatus
import app.naviamp.domain.cache.DownloadJobStatus
import app.naviamp.domain.audio.replayGainFromAudioTags
import app.naviamp.domain.home.HomeContent
import app.naviamp.domain.home.homeStations
import app.naviamp.domain.media.RelatedTracksSource
import app.naviamp.domain.media.AlbumReleaseSection
import app.naviamp.domain.navibeat.status
import app.naviamp.domain.media.groupedByReleaseSection
import app.naviamp.domain.lyrics.LyricsTiming
import app.naviamp.domain.lyrics.timing
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.resolvePreferTrack
import app.naviamp.domain.radio.sessionSubtitle
import app.naviamp.domain.radio.internetRadioAudioInfo
import app.naviamp.domain.settings.HomeSectionIds
import app.naviamp.domain.settings.homeSectionPresentation
import app.naviamp.domain.settings.resolvedHomeSectionOrder
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackReplayGain
import app.naviamp.domain.playback.PlaybackRequest
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.playback.ReplayGainSource
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.playback.PlaybackStreamMetadata
import app.naviamp.domain.playback.PlaybackVisualizerFrame
import app.naviamp.domain.playback.SleepTimerRequest
import app.naviamp.domain.playback.playbackReplayGainAdjustment
import app.naviamp.domain.playback.SleepTimerState
import app.naviamp.domain.playback.sleepTimerDisplay
import app.naviamp.domain.provider.isDiscoveryPreview
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.popular.SimilarArtistMatch
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.RepeatMode
import app.naviamp.domain.sonichome.SonicHomeDiscoveryRows
import app.naviamp.domain.waveform.AudioWaveform
import kotlin.math.absoluteValue
import app.naviamp.ui.generated.resources.*

fun Artist.toSharedMediaItemUi(
    coverArtUrl: ((String?) -> String?)? = null,
    canFavorite: Boolean = false,
): SharedMediaItemUi =
    SharedMediaItemUi(
        id = id.value,
        title = name,
        subtitle = "",
        subtitleLabel = naviampLabel(Res.string.tv_artist),
        coverArtUrl = coverArtUrl?.invoke(id.value),
        favoriteActive = favoritedAtIso8601 != null,
        canFavorite = canFavorite,
    )

fun Album.toSharedMediaItemUi(
    coverArtUrl: (String?) -> String?,
    canFavorite: Boolean = false,
): SharedMediaItemUi =
    SharedMediaItemUi(
        id = id.value,
        title = title,
        subtitle = artistName,
        meta = releaseYear?.toString().orEmpty(),
        releaseYear = releaseYear,
        coverArtUrl = coverArtUrl(coverArtId ?: id.value),
        favoriteActive = favoritedAtIso8601 != null,
        canFavorite = canFavorite,
    )

fun List<SharedMediaItemUi>.sortedForAlbumDisplay(order: AlbumSortOrder): List<SharedMediaItemUi> =
    when (order) {
        AlbumSortOrder.ReleaseYearAscending -> sortedWith(
            compareBy<SharedMediaItemUi> { it.releaseYear ?: Int.MAX_VALUE }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title },
        )
        AlbumSortOrder.ReleaseYearDescending -> sortedWith(
            compareByDescending<SharedMediaItemUi> { it.releaseYear ?: Int.MIN_VALUE }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title },
        )
        AlbumSortOrder.Title -> sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER, SharedMediaItemUi::title)
                .thenBy { it.releaseYear ?: Int.MAX_VALUE },
        )
    }

internal fun SharedArtistDetailUi.albumSectionsForDisplay(
    groupByReleaseType: Boolean,
    sortOrder: AlbumSortOrder,
): List<SharedAlbumSectionUi> =
    (if (groupByReleaseType) {
        albumSections
    } else {
        listOf(SharedAlbumSectionUi(AlbumReleaseSection.Albums, albums))
    }).mapNotNull { section ->
        section.albums
            .sortedForAlbumDisplay(sortOrder)
            .takeIf(List<SharedMediaItemUi>::isNotEmpty)
            ?.let { section.copy(albums = it) }
    }

fun Playlist.toSharedMediaItemUi(
    coverArtUrl: (String?) -> String?,
    tracks: List<Track> = emptyList(),
    keepDownloadedActive: Boolean = false,
): SharedMediaItemUi =
    SharedMediaItemUi(
        id = id,
        title = name,
        subtitle = "$trackCount tracks",
        subtitleLabel = naviampPluralLabel(Res.plurals.tv_track_count, trackCount),
        meta = durationSeconds?.durationLabel().orEmpty(),
        trackCount = trackCount,
        coverArtUrl = coverArtUrl(coverArtId),
        coverArtUrls = tracks.mapNotNull { coverArtUrl(it.coverArtId) }.distinct().take(4),
        isSmartPlaylist = isSmart,
        canEditPlaylist = canEdit,
        canManagePlaylist = canManage,
        playlistKindUnresolved = kindUnresolved,
        keepDownloadedActive = keepDownloadedActive,
    )

fun InternetRadioStation.toSharedMediaItemUi(): SharedMediaItemUi =
    SharedMediaItemUi(
        id = id,
        title = name,
        subtitle = homePageUrl ?: "Internet radio",
        subtitleLabel = naviampLabel(Res.string.media_internet_radio).takeIf { homePageUrl == null },
        coverArtUrl = radioStationArtworkUrl(this),
    )

fun InternetRadioStation.toInternetRadioStationUi(): NaviampInternetRadioStationUi =
    NaviampInternetRadioStationUi(
        item = toSharedMediaItemUi(),
        streamUrl = streamUrl,
        homePageUrl = homePageUrl,
    )

fun NaviampInternetRadioStationUi.toInternetRadioStation(): InternetRadioStation =
    InternetRadioStation(
        id = item.id,
        name = item.title,
        streamUrl = streamUrl,
        homePageUrl = homePageUrl,
    )

fun NaviampInternetRadioStationEditUi.toInternetRadioStation(): InternetRadioStation =
    InternetRadioStation(
        id = id ?: streamUrl.trim(),
        name = name.trim(),
        streamUrl = streamUrl.trim(),
        homePageUrl = homePageUrl?.trim()?.takeIf { it.isNotBlank() },
    )

fun Genre.toSharedGenreMixItemUi(): SharedGenreMixItemUi =
    SharedGenreMixItemUi(
        id = name,
        title = name.trim(),
        albumCount = albumCount,
        trackCount = trackCount,
    )

fun genreDisplayTitle(name: String): String {
    val trimmed = name.trim()
    if (trimmed.any(Char::isUpperCase)) return trimmed
    return buildString {
        val token = StringBuilder()
        fun appendToken() {
            if (token.isEmpty()) return
            val value = token.toString()
            append(
                if (value in GenreDisplayAcronyms) value.uppercase()
                else value.replaceFirstChar(Char::titlecase),
            )
            token.clear()
        }
        trimmed.forEach { character ->
            if (character.isLetterOrDigit() || character == '\'') {
                token.append(character)
            } else {
                appendToken()
                append(character)
            }
        }
        appendToken()
    }
}

private val GenreDisplayAcronyms = setOf("aor", "dnb", "ebm", "edm", "idm", "r&b", "uk", "us")

fun InternetRadioStation.defaultRadioArtworkUrl(): String =
    radioStationArtworkUrl(this)

fun HomeContent.toSharedHomeUi(
    coverArtUrl: (String?) -> String?,
    playlistTracksById: Map<String, List<Track>> = emptyMap(),
    keepDownloadedPlaylistIds: Set<String> = emptySet(),
    sonicDiscoveryRows: SonicHomeDiscoveryRows = SonicHomeDiscoveryRows(),
    canFavoriteAlbums: Boolean = false,
    showSonicPathBuilder: Boolean = false,
    showSonicMixBuilder: Boolean = false,
    interfaceSettings: InterfaceSettings = InterfaceSettings(),
): SharedHomeUi {
    val builders = sharedMixBuilders(showSonicPathBuilder, showSonicMixBuilder)
    val recentRadioItems = recentRadioStreams.map {
        val coverArtUrls = it.coverArtIds.mapNotNull(coverArtUrl).distinct().take(4)
        SharedMediaItemUi(
            id = it.id,
            title = it.label,
            subtitle = it.sessionSubtitle(),
            subtitleLabel = it.sessionSubtitleLabel(),
            coverArtUrl = coverArtUrls.firstOrNull(),
            coverArtUrls = coverArtUrls,
        )
    }
    val recentTrackRows = recentlyPlayedTracks.map { it.toSharedTrackRowUi(coverArtUrl) }
    val stationsUi = homeStations(this).map {
        it.toSharedHomeStationUi()
    }
    val sections = buildList {
        fun addSection(id: String, title: String, items: List<SharedHomeCollectionItemUi>, titleArgument: String? = null) {
            if (items.isEmpty()) return
            val presentation = interfaceSettings.homeSectionPresentation(id)
            add(
                SharedHomeCollectionSectionUi(
                    id = id,
                    title = title,
                    titleArgument = titleArgument,
                    items = items,
                    visible = presentation.visible,
                    homeLayout = presentation.homeLayout,
                    homeItemLimit = presentation.homeItemLimit,
                    defaultPageLayout = presentation.pageLayout,
                ),
            )
        }

        // An empty one says that there are none, which is not known before the first check.
        if (favoriteArtists.isNotEmpty() || favoriteArtistsStatus != FavoriteArtistsStatus.Unsupported &&
            favoriteArtistsStatus != FavoriteArtistsStatus.NotChecked) {
            val presentation = interfaceSettings.homeSectionPresentation(HomeSectionIds.FavoriteArtists)
            add(
                SharedHomeCollectionSectionUi(
                    id = HomeSectionIds.FavoriteArtists,
                    title = "",
                    titleResource = SharedHomeCollectionTitleResource.FavoriteArtists,
                    favoriteArtistSort = interfaceSettings.favoriteArtistSort,
                    favoriteArtistsStatus = favoriteArtistsStatus,
                    items = favoriteArtists
                        .sortedFavoriteArtists(interfaceSettings.favoriteArtistSort, favoriteArtistLastPlayed)
                        .map { artist ->
                            SharedHomeCollectionItemUi(
                                mediaItem = artist.toSharedMediaItemUi(coverArtUrl, canFavorite = true),
                                mediaKind = SharedMediaItemKind.Artist,
                                action = SharedHomeCollectionItemAction.OpenArtist,
                            )
                        },
                    visible = presentation.visible,
                    homeLayout = presentation.homeLayout,
                    defaultPageLayout = presentation.pageLayout,
                ),
            )
        }

        addSection(HomeSectionIds.MixesForYou, "MIXES FOR YOU", mixAlbums.map { album ->
            val mediaItem = album.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums)
            SharedHomeCollectionItemUi(
                mediaItem = mediaItem,
                mediaKind = SharedMediaItemKind.Album,
                title = "${mediaItem.subtitle} Mix",
                titleLabel = naviampLabel(Res.string.ui2_named_mix, mediaItem.subtitle),
                subtitle = mediaItem.title,
                subtitleLabel = null,
                action = SharedHomeCollectionItemAction.PlayAlbumMix,
            )
        })
        addSection(HomeSectionIds.NavibeatMixes, "NAVIBEAT MIXES", navibeatMixes.map { mix ->
            SharedHomeCollectionItemUi(
                mediaItem = mix.playlist.toSharedMediaItemUi(
                    coverArtUrl = coverArtUrl,
                    tracks = playlistTracksById[mix.playlist.id].orEmpty(),
                    keepDownloadedActive = mix.playlist.id in keepDownloadedPlaylistIds,
                ),
                mediaKind = SharedMediaItemKind.Playlist,
                title = mix.playlist.name,
                subtitle = "",
                subtitleLabel = mix.status(date).label(),
                artwork = SharedHomeCollectionArtwork.NavibeatGenerated,
                artworkKey = mix.metadata.kind,
                action = SharedHomeCollectionItemAction.PlayPlaylist,
            )
        })
        addSection(HomeSectionIds.RecentRadio, "RECENTLY PLAYED RADIO", recentRadioItems.map { item ->
            SharedHomeCollectionItemUi(item, SharedMediaItemKind.RadioStation, action = SharedHomeCollectionItemAction.SelectRecentRadio)
        })
        addSection(HomeSectionIds.RecentlyPlayed, "RECENTLY PLAYED", recentTrackRows.map { track ->
            SharedHomeCollectionItemUi(
                mediaItem = track.toHomeCollectionMediaItem(),
                mediaKind = SharedMediaItemKind.Track,
                action = SharedHomeCollectionItemAction.SelectRecentTrack,
                track = track,
            )
        })
        addSection(HomeSectionIds.MixBuilders, "MIX BUILDERS", builders.map { builder ->
            SharedHomeCollectionItemUi(
                mediaItem = SharedMediaItemUi(builder.id, builder.title, builder.subtitle),
                mediaKind = SharedMediaItemKind.MixBuilder,
                action = SharedHomeCollectionItemAction.SelectMixBuilder,
                mixBuilder = builder,
                artwork = SharedHomeCollectionArtwork.MixBuilderGenerated,
                artworkKey = builder.id,
            )
        })
        sonicDiscoveryRows.rows.forEach { row ->
            addSection(row.id.value, row.title.uppercase(), row.tracks.map { track ->
                val trackUi = track.toSharedTrackRowUi(coverArtUrl)
                SharedHomeCollectionItemUi(
                    mediaItem = trackUi.toHomeCollectionMediaItem(),
                    mediaKind = SharedMediaItemKind.Track,
                    action = SharedHomeCollectionItemAction.SelectSonicTrack,
                    track = trackUi,
                    discoveryRowId = row.id.value,
                )
            })
        }
        fun addAlbums(id: String, title: String, albums: List<Album>, titleArgument: String? = null) = addSection(id, title, albums.map { album ->
            SharedHomeCollectionItemUi(
                mediaItem = album.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums),
                mediaKind = SharedMediaItemKind.Album,
                action = SharedHomeCollectionItemAction.OpenAlbum,
            )
        }, titleArgument = titleArgument)
        addAlbums(HomeSectionIds.RecentlyAdded, "RECENTLY ADDED MUSIC", recentlyAddedAlbums)
        addSection(HomeSectionIds.RecentPlaylists, "RECENT PLAYLISTS", playlists.map { playlist ->
            SharedHomeCollectionItemUi(
                mediaItem = playlist.toSharedMediaItemUi(
                    coverArtUrl = coverArtUrl,
                    tracks = playlistTracksById[playlist.id].orEmpty(),
                    keepDownloadedActive = playlist.id in keepDownloadedPlaylistIds,
                ),
                mediaKind = SharedMediaItemKind.Playlist,
                action = SharedHomeCollectionItemAction.OpenPlaylist,
            )
        })
        addSection(HomeSectionIds.RecentInternetRadio, "RECENT INTERNET RADIO", recentInternetRadioStations.map { station ->
            SharedHomeCollectionItemUi(
                mediaItem = station.toSharedMediaItemUi(),
                mediaKind = SharedMediaItemKind.RadioStation,
                action = SharedHomeCollectionItemAction.SelectInternetRadio,
            )
        })
        addSection(HomeSectionIds.Stations, "STATIONS", stationsUi.map { station ->
            SharedHomeCollectionItemUi(
                mediaItem = SharedMediaItemUi(station.id, station.title, station.subtitle),
                titleLabel = station.titleLabel,
                subtitleLabel = station.subtitleLabel,
                mediaKind = SharedMediaItemKind.RadioStation,
                artwork = SharedHomeCollectionArtwork.StationGenerated,
                artworkKey = station.id,
                action = SharedHomeCollectionItemAction.SelectStation,
                station = station,
            )
        })
        addAlbums(HomeSectionIds.RecentAlbums, "RECENT ALBUMS", recentAlbums)
        addAlbums(HomeSectionIds.FrequentlyPlayedAlbums, "FREQUENTLY PLAYED ALBUMS", frequentAlbums)
        addAlbums(HomeSectionIds.RandomAlbums, "RANDOM ALBUMS", randomAlbums)
        addAlbums(HomeSectionIds.GenreSpotlight, "MORE IN ${genreSpotlight?.name.orEmpty()}", genreSpotlightAlbums, titleArgument = genreSpotlight?.name.orEmpty())
        addAlbums(HomeSectionIds.Decade, "FROM THE ${decadeLabel.uppercase()}", decadeAlbums, titleArgument = decadeLabel)
    }
    val order = interfaceSettings.resolvedHomeSectionOrder(sections.map { it.id })
    val orderIndex = order.withIndex().associate { it.value to it.index }
    val orderedSections = sections.sortedBy { orderIndex[it.id] ?: Int.MAX_VALUE }
    return SharedHomeUi(
        mixBuilders = builders,
        collectionSections = orderedSections,
        homeSectionOrder = interfaceSettings.resolvedHomeSectionOrder(),
        aurralHomeVisible = interfaceSettings.homeSectionPresentation(HomeSectionIds.Aurral).visible,
        navibeatMixes = navibeatMixes.map { mix ->
            SharedNavibeatMixUi(
                playlist = mix.playlist.toSharedMediaItemUi(
                    coverArtUrl = coverArtUrl,
                    tracks = playlistTracksById[mix.playlist.id].orEmpty(),
                    keepDownloadedActive = mix.playlist.id in keepDownloadedPlaylistIds,
                ),
                kind = mix.metadata.kind,
                description = mix.metadata.description,
                statusLabel = mix.status(date).label(),
            )
        },
        sonicDiscoveryRows = sonicDiscoveryRows.rows.map { row ->
            SharedHomeDiscoveryTrackRowUi(
                id = row.id.value,
                title = row.title,
                tracks = row.tracks.map { track -> track.toSharedTrackRowUi(coverArtUrl) },
            )
        },
        recentlyAddedAlbums = recentlyAddedAlbums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
        mixAlbums = mixAlbums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
        recentAlbums = recentAlbums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
        frequentAlbums = frequentAlbums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
        randomAlbums = randomAlbums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
        playlists = playlists.map { playlist ->
            playlist.toSharedMediaItemUi(
                coverArtUrl = coverArtUrl,
                tracks = playlistTracksById[playlist.id].orEmpty(),
                keepDownloadedActive = playlist.id in keepDownloadedPlaylistIds,
            )
        },
        recentRadioStreams = recentRadioItems,
        recentlyPlayedTracks = recentTrackRows,
        radioStations = recentInternetRadioStations.map { it.toSharedMediaItemUi() },
        stations = stationsUi,
        genreSpotlightTitle = genreSpotlight?.name,
        genreSpotlightAlbums = genreSpotlightAlbums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
        decadeLabel = decadeLabel,
        decadeAlbums = decadeAlbums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
    )
}

/** Refresh recent listening without rebuilding unrelated Home sections or their transient state. */
fun SharedHomeUi.withRecentlyPlayedTracks(
    tracks: List<Track>,
    coverArtUrl: (String?) -> String?,
    interfaceSettings: InterfaceSettings,
): SharedHomeUi {
    val recent = HomeContent(recentlyPlayedTracks = tracks).toSharedHomeUi(
        coverArtUrl = coverArtUrl, interfaceSettings = interfaceSettings)
    return withSection(HomeSectionIds.RecentlyPlayed, recent, interfaceSettings)
        .copy(recentlyPlayedTracks = recent.recentlyPlayedTracks)
}

/** The favorite artists of [home], without rebuilding unrelated Home sections or their transient state. */
fun SharedHomeUi.withFavoriteArtists(
    home: HomeContent,
    coverArtUrl: (String?) -> String?,
    interfaceSettings: InterfaceSettings,
): SharedHomeUi {
    val artists = HomeContent(
        favoriteArtists = home.favoriteArtists,
        favoriteArtistsStatus = home.favoriteArtistsStatus,
        favoriteArtistLastPlayed = home.favoriteArtistLastPlayed,
    ).toSharedHomeUi(coverArtUrl = coverArtUrl, interfaceSettings = interfaceSettings)
    return withSection(HomeSectionIds.FavoriteArtists, artists, interfaceSettings)
}

private fun SharedHomeUi.withSection(id: String, source: SharedHomeUi, interfaceSettings: InterfaceSettings): SharedHomeUi {
    val sections = collectionSections.filterNot { it.id == id } + source.collectionSections.filter { it.id == id }
    val order = interfaceSettings.resolvedHomeSectionOrder(sections.map { it.id })
        .withIndex().associate { it.value to it.index }
    return copy(collectionSections = sections.sortedBy { order[it.id] ?: Int.MAX_VALUE })
}

fun SharedHomeUi.withRecentRadioStreams(
    streams: List<SharedMediaItemUi>,
    interfaceSettings: InterfaceSettings,
): SharedHomeUi {
    val remainingSections = collectionSections.filterNot { it.id == HomeSectionIds.RecentRadio }
    val updatedSections = if (streams.isEmpty()) {
        remainingSections
    } else {
        val presentation = interfaceSettings.homeSectionPresentation(HomeSectionIds.RecentRadio)
        remainingSections + SharedHomeCollectionSectionUi(
            id = HomeSectionIds.RecentRadio,
            title = "RECENTLY PLAYED RADIO",
            items = streams.map { item ->
                SharedHomeCollectionItemUi(
                    mediaItem = item,
                    mediaKind = SharedMediaItemKind.RadioStation,
                    action = SharedHomeCollectionItemAction.SelectRecentRadio,
                )
            },
            visible = presentation.visible,
            homeLayout = presentation.homeLayout,
            homeItemLimit = presentation.homeItemLimit,
            defaultPageLayout = presentation.pageLayout,
        )
    }
    val orderIndex = interfaceSettings.resolvedHomeSectionOrder(updatedSections.map { it.id })
        .withIndex()
        .associate { it.value to it.index }
    return copy(
        recentRadioStreams = streams,
        collectionSections = updatedSections.sortedBy { orderIndex[it.id] ?: Int.MAX_VALUE },
    )
}

fun sharedMixBuilders(
    showSonicPathBuilder: Boolean = false,
    showSonicMixBuilder: Boolean = false,
): List<SharedMixBuilderUi> =
    listOfNotNull(
        SharedMixBuilderUi("artist", "Artist Mix", "Build a station from selected artists", Res.string.nav_artist_mix, Res.string.mix_builder_artist_subtitle),
        SharedMixBuilderUi("album", "Album Mix", "Build a station from selected albums", Res.string.nav_album_mix, Res.string.mix_builder_album_subtitle),
        SharedMixBuilderUi("genre", "Genre Mix", "Start a station from a genre", Res.string.nav_genre_mix, Res.string.mix_builder_genre_subtitle),
        SharedMixBuilderUi("sonic-path", "Sonic Path", "Find a path between two tracks", Res.string.sonic_path_title, Res.string.mix_builder_sonic_path_subtitle).takeIf {
            showSonicPathBuilder
        },
        SharedMixBuilderUi("sonic-mix", "Sonic Mix", "Blend multiple seed tracks", Res.string.nav_sonic_mix, Res.string.mix_builder_sonic_mix_subtitle).takeIf {
            showSonicMixBuilder
        },
    )

fun Track.toSharedTrackRowUi(
    coverArtUrl: (String?) -> String?,
    fallbackCoverArtId: String? = null,
    popular: Boolean = false,
): SharedTrackRowUi =
    SharedTrackRowUi(
        id = id.value,
        title = title,
        subtitle = sharedTrackSubtitle(),
        coverArtUrl = coverArtUrl(coverArtId ?: fallbackCoverArtId),
        durationLabel = durationSeconds?.durationLabel().orEmpty(),
        ratingLabel = compactFavoriteRatingLabel(),
        popular = popular,
        favoriteActive = favoritedAtIso8601 != null,
        hasAlbum = albumId != null,
        hasArtist = resolvedArtistCredits().any { it.id != null },
        artistCredits = toSharedArtistCreditUis(),
        albumTitle = albumTitle,
        detailSections = toNowPlayingDetailSections(),
        trackNumber = trackNumber?.takeIf { it > 0 },
    )

/** This row after its heart changed, also in its details. */
fun SharedTrackRowUi.withFavorite(active: Boolean): SharedTrackRowUi = copy(
    favoriteActive = active,
    detailSections = detailSections.map { section ->
        if (section.title != TrackDetailSectionLibrary) section
        else section.copy(rows = section.rows.map { if (it.first == TrackDetailFavorite) favoriteDetail(active) else it })
    },
)

private fun favoriteDetail(active: Boolean) = TrackDetailFavorite to if (active) "Yes" else "No"

fun Track.toDownloadedTrackUi(
    id: String,
    sizeBytes: Long,
    qualityLabel: String = "",
    coverArtUrl: (String?) -> String?,
): NaviampDownloadedTrackUi =
    NaviampDownloadedTrackUi(
        id = id,
        track = toSharedTrackRowUi(coverArtUrl).copy(
            canToggleFavorite = false,
            hasAlbum = false,
            hasArtist = false,
        ),
        sizeBytes = sizeBytes,
        qualityLabel = qualityLabel,
    )

fun Track.toNowPlayingItemUi(coverArtUrl: (String?) -> String?): NaviampNowPlayingItemUi =
    NaviampNowPlayingItemUi(
        id = id.value,
        title = title,
        subtitle = sharedTrackSubtitle(),
        meta = durationSeconds?.durationLabel().orEmpty(),
        coverArtUrl = coverArtUrl(coverArtId),
        favoriteActive = favoritedAtIso8601 != null,
        hasAlbum = albumId != null,
        hasArtist = resolvedArtistCredits().any { it.id != null },
        artistCredits = toSharedArtistCreditUis(),
    )

private fun Track.sharedTrackSubtitle(): String =
    listOf(artistName, albumTitle.orEmpty())
        .map(String::trim)
        .filter(String::isNotEmpty)
        .joinToString(" - ")

fun Track.toNowPlayingItemUi(
    id: String,
    coverArtUrl: String?,
    meta: String = durationSeconds?.durationLabel().orEmpty(),
): NaviampNowPlayingItemUi =
    NaviampNowPlayingItemUi(
        id = id,
        title = title,
        subtitle = artistName,
        meta = meta,
        coverArtUrl = coverArtUrl,
        favoriteActive = favoritedAtIso8601 != null,
        hasAlbum = albumId != null,
        hasArtist = resolvedArtistCredits().any { it.id != null },
        artistCredits = toSharedArtistCreditUis(),
    )

fun List<Track>.toNowPlayingItemUis(
    coverArtUrl: (Track) -> String?,
    id: (index: Int, track: Track) -> String = { _, track -> track.id.value },
    meta: (Track) -> String = { track -> track.durationSeconds?.durationLabel().orEmpty() },
): List<NaviampNowPlayingItemUi> =
    mapIndexed { index, track ->
        track.toNowPlayingItemUi(
            id = id(index, track),
            coverArtUrl = coverArtUrl(track),
            meta = meta(track),
        )
    }

fun Track.toSharedArtistCreditUis(): List<SharedArtistCreditUi> =
    resolvedArtistCredits().map { credit ->
        SharedArtistCreditUi(id = credit.id?.value, name = credit.name)
    }

enum class NowPlayingSectionItemIds {
    TrackIds,
    QueueAndRelatedIndexes,
}

data class NowPlayingSectionsUi(
    val backTo: List<NaviampNowPlayingItemUi>,
    val upNext: List<NaviampNowPlayingItemUi>,
    val related: List<NaviampNowPlayingItemUi>,
    val relatedLabels: NowPlayingRelatedUiLabels,
    val hasPrevious: Boolean,
    val hasNext: Boolean,
    val shuffleEnabled: Boolean,
)

fun nowPlayingSectionsUi(
    tracks: List<Track>,
    currentTrack: Track?,
    playNextCount: Int = 0,
    relatedTracks: List<Track>,
    coverArtUrl: (Track) -> String?,
    sonicSimilarityEnabled: Boolean,
    relatedTracksSource: RelatedTracksSource = relatedTracksSourceForPreference(sonicSimilarityEnabled),
    relatedSimilarityByTrackId: Map<TrackId, Double> = emptyMap(),
    repeatMode: RepeatMode,
    itemIds: NowPlayingSectionItemIds = NowPlayingSectionItemIds.TrackIds,
): NowPlayingSectionsUi {
    val currentIndex = currentTrack?.let { track -> tracks.indexOfFirst { it.id == track.id } } ?: -1
    return nowPlayingSectionsUi(
        tracks = tracks,
        currentIndex = currentIndex,
        playNextCount = playNextCount,
        relatedTracks = relatedTracks,
        coverArtUrl = coverArtUrl,
        sonicSimilarityEnabled = sonicSimilarityEnabled,
        relatedTracksSource = relatedTracksSource,
        relatedSimilarityByTrackId = relatedSimilarityByTrackId,
        repeatMode = repeatMode,
        itemIds = itemIds,
    )
}

fun PlaybackQueue.toNowPlayingSectionsUi(
    relatedTracks: List<Track>,
    coverArtUrl: (Track) -> String?,
    sonicSimilarityEnabled: Boolean,
    relatedTracksSource: RelatedTracksSource = relatedTracksSourceForPreference(sonicSimilarityEnabled),
    relatedSimilarityByTrackId: Map<TrackId, Double> = emptyMap(),
    repeatMode: RepeatMode,
    itemIds: NowPlayingSectionItemIds = NowPlayingSectionItemIds.QueueAndRelatedIndexes,
): NowPlayingSectionsUi =
    nowPlayingSectionsUi(
        tracks = tracks,
        currentIndex = currentIndex,
        playNextCount = playNextCount,
        relatedTracks = relatedTracks,
        coverArtUrl = coverArtUrl,
        sonicSimilarityEnabled = sonicSimilarityEnabled,
        relatedTracksSource = relatedTracksSource,
        relatedSimilarityByTrackId = relatedSimilarityByTrackId,
        repeatMode = repeatMode,
        itemIds = itemIds,
    )

private fun nowPlayingSectionsUi(
    tracks: List<Track>,
    currentIndex: Int,
    playNextCount: Int,
    relatedTracks: List<Track>,
    coverArtUrl: (Track) -> String?,
    sonicSimilarityEnabled: Boolean,
    relatedTracksSource: RelatedTracksSource = relatedTracksSourceForPreference(sonicSimilarityEnabled),
    relatedSimilarityByTrackId: Map<TrackId, Double> = emptyMap(),
    repeatMode: RepeatMode,
    itemIds: NowPlayingSectionItemIds,
): NowPlayingSectionsUi {
    val hasCurrent = currentIndex in tracks.indices
    val firstBackToQueueIndex = currentIndex - 1
    val firstUpNextQueueIndex = currentIndex + 1
    val backTo = if (hasCurrent) tracks.take(currentIndex).asReversed() else emptyList()
    val upNext = if (hasCurrent) tracks.drop(currentIndex + 1) else emptyList()
    val queueItemId: (Int, Int, Track) -> String = { index, queueIndex, track ->
        when (itemIds) {
            NowPlayingSectionItemIds.TrackIds -> track.id.value
            NowPlayingSectionItemIds.QueueAndRelatedIndexes -> nowPlayingQueueItemId(queueIndex)
        }
    }
    val relatedItemId: (Int, Track) -> String = { index, track ->
        when (itemIds) {
            NowPlayingSectionItemIds.TrackIds -> track.id.value
            NowPlayingSectionItemIds.QueueAndRelatedIndexes -> nowPlayingRelatedItemId(index)
        }
    }

    return NowPlayingSectionsUi(
        backTo = backTo.toNowPlayingItemUis(
            coverArtUrl = coverArtUrl,
            id = { index, track -> queueItemId(index, firstBackToQueueIndex - index, track) },
            meta = { track -> track.durationSeconds?.durationLabel().orEmpty() },
        ),
        upNext = upNext.toNowPlayingItemUis(
            coverArtUrl = coverArtUrl,
            id = { index, track -> queueItemId(index, firstUpNextQueueIndex + index, track) },
            meta = { track -> track.durationSeconds?.durationLabel().orEmpty() },
        ).mapIndexed { index, item ->
            item.copy(playNextPriority = index < playNextCount.coerceIn(0, upNext.size))
        },
        related = relatedTracks.toNowPlayingItemUis(
            coverArtUrl = coverArtUrl,
            id = relatedItemId,
            meta = { "" },
        ).zip(relatedTracks) { item, track ->
            item.copy(matchPercent = relatedTrackMatchPercent(track, relatedTracksSource, relatedSimilarityByTrackId))
        },
        relatedLabels = nowPlayingRelatedUiLabels(relatedTracksSource),
        hasPrevious = currentIndex > 0 || (repeatMode == RepeatMode.Queue && tracks.size > 1),
        hasNext = (hasCurrent && currentIndex < tracks.lastIndex) ||
            (repeatMode == RepeatMode.Queue && tracks.size > 1),
        shuffleEnabled = upNext.size > 1,
    )
}

sealed interface NowPlayingItemTarget {
    data class QueueIndex(val index: Int) : NowPlayingItemTarget
    data class QueueOccurrence(
        val occurrenceId: String,
        val renderedIndex: Int,
        val renderedRevision: Long,
    ) : NowPlayingItemTarget
    data class RelatedIndex(val index: Int) : NowPlayingItemTarget
    data class TrackId(val id: String) : NowPlayingItemTarget
}

enum class NowPlayingItemAction {
    StartRadio,
    PlayTrackRadioNext,
    AddTrackRadioToQueue,
    PlayNext,
    PlayNextTrack,
    AddToQueue,
    AddToPlaylist,
    CreatePlaylistAndAdd,
    Download,
    GoToAlbum,
    GoToArtist,
    ToggleFavorite,
    RemoveFromQueue,
}

enum class NowPlayingItemSource {
    Queue,
    Related,
    TrackId,
}

enum class NowPlayingCurrentTrackAction {
    StartRadio,
    AddToPlaylist,
    CreatePlaylistAndAdd,
    Download,
    GoToAlbum,
    GoToArtist,
    ToggleFavorite,
    SetRating,
}

data class NowPlayingCurrentTrackActionRequest(
    val track: Track,
    val action: NowPlayingCurrentTrackAction,
    val playlistChoice: NaviampPlaylistChoiceUi? = null,
    val playlistName: String? = null,
    val rating: Int? = null,
    val artistId: String? = null,
    val artistName: String? = null,
)

/** Optional acceptance-time binding for delayed external controls. */
data class NowPlayingCurrentTrackTarget(
    val trackId: String,
    val sourceId: String?,
    val queue: PlaybackQueue?,
)

data class NowPlayingCurrentTrackUiActionRequest(
    val action: NowPlayingCurrentTrackAction,
    val playlistChoice: NaviampPlaylistChoiceUi? = null,
    val playlistName: String? = null,
    val rating: Int? = null,
    val artistId: String? = null,
    val artistName: String? = null,
    val target: NowPlayingCurrentTrackTarget? = null,
)

enum class NowPlayingPlaybackAction {
    Stop,
    Pause,
    Resume,
    PlayCurrent,
    TogglePlayPause,
    Seek,
    Previous,
    Next,
    ToggleShuffle,
    CycleRepeatMode,
    ChangeVolume,
}

data class NowPlayingPlaybackActionRequest(
    val action: NowPlayingPlaybackAction,
    val seekSeconds: Double? = null,
    val volumePercent: Int? = null,
)

enum class NowPlayingDisplayAction {
    ToggleLyrics,
    ChangeLyricsOffset,
    SelectLyricsDisplayTiming,
    ToggleVisualizer,
    SelectVisualizer,
    CycleVisualizer,
    SelectRadioDj,
    Collapse,
}

data class NowPlayingDisplayActionRequest(
    val action: NowPlayingDisplayAction,
    val lyricsOffsetMillis: Int? = null,
    val lyricsDisplayPreference: app.naviamp.domain.settings.LyricsDisplayPreference? = null,
    val visualizer: NaviampVisualizer? = null,
    val visualizerDirection: VisualizerCycleDirection? = null,
    val radioDjId: String? = null,
)

enum class NowPlayingQueueAction {
    SaveQueueAsPlaylist,
    MoveToNext,
    MoveQueueItem,
    RemoveFromQueue,
    EmptyQueue,
}

data class NowPlayingQueueActionRequest(
    val action: NowPlayingQueueAction,
    val playlistName: String? = null,
    val queueIndex: Int? = null,
    val destinationQueueIndex: Int? = null,
    val sourceTarget: NowPlayingItemTarget? = null,
    val expectedQueue: PlaybackQueue? = null,
)

enum class NowPlayingSleepTimerAction {
    Select,
    Cancel,
}

data class NowPlayingSleepTimerActionRequest(
    val action: NowPlayingSleepTimerAction,
    val request: SleepTimerRequest? = null,
)

enum class NowPlayingSelectionAction {
    SelectQueueItem,
    SelectRelatedItem,
    SelectRadioStation,
}

data class NowPlayingSelectionActionRequest(
    val item: NaviampNowPlayingItemUi,
    val action: NowPlayingSelectionAction,
)

data class NowPlayingItemActionRequest(
    val item: NaviampNowPlayingItemUi,
    val target: NowPlayingItemTarget,
    val action: NowPlayingItemAction,
    val playlistChoice: NaviampPlaylistChoiceUi? = null,
    val playlistName: String? = null,
)

data class ResolvedNowPlayingItemAction(
    val request: NowPlayingItemActionRequest,
    val source: NowPlayingItemSource,
    val track: Track?,
) {
    val item: NaviampNowPlayingItemUi
        get() = request.item

    val action: NowPlayingItemAction
        get() = request.action

    val playlistChoice: NaviampPlaylistChoiceUi?
        get() = request.playlistChoice

    val playlistName: String?
        get() = request.playlistName

    val isRelated: Boolean
        get() = source == NowPlayingItemSource.Related
}

fun nowPlayingQueueItemId(index: Int): String = "queue:$index"

fun nowPlayingRelatedItemId(index: Int): String = "related:$index"

fun nowPlayingListItemKey(index: Int, item: NaviampNowPlayingItemUi): String =
    "$index:${item.id}"

fun nowPlayingItemTarget(item: NaviampNowPlayingItemUi): NowPlayingItemTarget =
    item.actionTarget ?: item.id.removePrefix("queue:")
        .takeIf { it != item.id }
        ?.toIntOrNull()
        ?.let(NowPlayingItemTarget::QueueIndex)
        ?: item.id.removePrefix("related:")
            .takeIf { it != item.id }
            ?.toIntOrNull()
            ?.let(NowPlayingItemTarget::RelatedIndex)
        ?: NowPlayingItemTarget.TrackId(item.id)

fun nowPlayingQueueIndex(item: NaviampNowPlayingItemUi): Int? =
    when (val target = nowPlayingItemTarget(item)) {
        is NowPlayingItemTarget.QueueIndex -> target.index
        is NowPlayingItemTarget.QueueOccurrence -> target.renderedIndex
        else -> null
    }

fun nowPlayingRelatedIndex(item: NaviampNowPlayingItemUi): Int? =
    (nowPlayingItemTarget(item) as? NowPlayingItemTarget.RelatedIndex)?.index

fun nowPlayingItemActionRequest(
    item: NaviampNowPlayingItemUi,
    action: NowPlayingItemAction,
    playlistChoice: NaviampPlaylistChoiceUi? = null,
    playlistName: String? = null,
): NowPlayingItemActionRequest =
    NowPlayingItemActionRequest(
        item = item,
        target = nowPlayingItemTarget(item),
        action = action,
        playlistChoice = playlistChoice,
        playlistName = playlistName,
    )

fun resolveNowPlayingItemTrack(
    item: NaviampNowPlayingItemUi,
    queueTracks: List<Track> = emptyList(),
    relatedTracks: List<Track> = emptyList(),
    knownTracks: List<Track> = emptyList(),
): Track? =
    resolveNowPlayingTargetTrack(nowPlayingItemTarget(item), queueTracks, relatedTracks, knownTracks)

fun NowPlayingItemActionRequest.resolveTrack(
    queueTracks: List<Track> = emptyList(),
    relatedTracks: List<Track> = emptyList(),
    knownTracks: List<Track> = emptyList(),
): Track? =
    resolveNowPlayingTargetTrack(target, queueTracks, relatedTracks, knownTracks)

fun NowPlayingItemActionRequest.resolveAction(
    queueTracks: List<Track> = emptyList(),
    relatedTracks: List<Track> = emptyList(),
    knownTracks: List<Track> = emptyList(),
    fallbackTrack: Track? = null,
): ResolvedNowPlayingItemAction =
    ResolvedNowPlayingItemAction(
        request = this,
        source = target.source,
        track = resolveTrack(queueTracks, relatedTracks, knownTracks) ?: fallbackTrack,
    )

private val NowPlayingItemTarget.source: NowPlayingItemSource
    get() = when (this) {
        is NowPlayingItemTarget.QueueIndex -> NowPlayingItemSource.Queue
        is NowPlayingItemTarget.QueueOccurrence -> NowPlayingItemSource.Queue
        is NowPlayingItemTarget.RelatedIndex -> NowPlayingItemSource.Related
        is NowPlayingItemTarget.TrackId -> NowPlayingItemSource.TrackId
    }

data class ResolvedSharedTrackRowAction(
    val request: SharedTrackRowActionRequest,
    val track: Track?,
) {
    val action: SharedTrackRowAction
        get() = request.action

    val row: SharedTrackRowUi
        get() = request.track

    val playlistChoice: NaviampPlaylistChoiceUi?
        get() = request.playlistChoice

    val playlistName: String?
        get() = request.playlistName

    val artistId: String?
        get() = request.artistId

    val artistName: String?
        get() = request.artistName
}

fun SharedTrackRowActionRequest.resolveAction(
    knownTracks: List<Track> = emptyList(),
    fallbackTrack: Track? = null,
): ResolvedSharedTrackRowAction =
    ResolvedSharedTrackRowAction(
        request = this,
        track = knownTracks.firstOrNull { track -> track.id.value == this.track.id } ?: fallbackTrack,
    )

private fun resolveNowPlayingTargetTrack(
    target: NowPlayingItemTarget,
    queueTracks: List<Track>,
    relatedTracks: List<Track>,
    knownTracks: List<Track>,
): Track? =
    when (target) {
        is NowPlayingItemTarget.QueueIndex -> queueTracks.getOrNull(target.index)
        is NowPlayingItemTarget.QueueOccurrence -> queueTracks.getOrNull(target.renderedIndex)
        is NowPlayingItemTarget.RelatedIndex -> relatedTracks.getOrNull(target.index)
        is NowPlayingItemTarget.TrackId ->
            (knownTracks + queueTracks + relatedTracks).firstOrNull { track -> track.id.value == target.id }
    }

data class NowPlayingRelatedUiLabels(
    val tabLabel: NaviampLabel,
    val emptyLabel: NaviampLabel,
)

fun nowPlayingRelatedUiLabels(sonicSimilarityEnabled: Boolean): NowPlayingRelatedUiLabels =
    nowPlayingRelatedUiLabels(relatedTracksSourceForPreference(sonicSimilarityEnabled))

fun nowPlayingRelatedUiLabels(source: RelatedTracksSource): NowPlayingRelatedUiLabels =
    when (source) {
        RelatedTracksSource.SonicSimilarity -> NowPlayingRelatedUiLabels(
            tabLabel = naviampLabel(Res.string.now_playing_sonic_tab),
            emptyLabel = naviampLabel(Res.string.now_playing_sonic_empty),
        )
        RelatedTracksSource.None,
        RelatedTracksSource.LocalLibrary,
        RelatedTracksSource.ProviderRadio,
        -> NowPlayingRelatedUiLabels(
            tabLabel = naviampLabel(Res.string.now_playing_related_tab),
            emptyLabel = naviampLabel(Res.string.now_playing_related_empty),
        )
    }

private fun relatedTracksSourceForPreference(sonicSimilarityEnabled: Boolean): RelatedTracksSource =
    if (sonicSimilarityEnabled) RelatedTracksSource.SonicSimilarity else RelatedTracksSource.LocalLibrary

private fun relatedTrackMatchPercent(
    track: Track,
    source: RelatedTracksSource,
    similarityByTrackId: Map<TrackId, Double>,
): Int? =
    if (source == RelatedTracksSource.SonicSimilarity) {
        similarityByTrackId[track.id]?.let { similarity -> (similarity.coerceIn(0.0, 1.0) * 100).toInt() }
    } else {
        null
    }

data class NowPlayingTrackCapabilities(
    val canPlayPause: Boolean,
    val canSeek: Boolean,
    val canChangeVolume: Boolean,
    val canRepeat: Boolean,
    val canStartRadio: Boolean,
    val canAddToPlaylist: Boolean,
    val canSaveQueueAsPlaylist: Boolean,
    val canFavorite: Boolean,
    val canRate: Boolean,
    val lyricsAvailable: Boolean,
)

fun nowPlayingTrackCapabilities(
    isLiveStream: Boolean,
    playbackState: PlaybackState,
    hasPlaybackTarget: Boolean = true,
    supportsPause: Boolean = true,
    supportsSeek: Boolean = true,
    supportsSoftwareVolume: Boolean = false,
    supportsTrackRadio: Boolean = false,
    supportsTrackFavorites: Boolean = false,
    supportsTrackRatings: Boolean = false,
    canRepeatQueue: Boolean = false,
    canSaveQueueAsPlaylist: Boolean = false,
    canAddToPlaylist: Boolean = true,
    isPreview: Boolean = false,
): NowPlayingTrackCapabilities =
    NowPlayingTrackCapabilities(
        canPlayPause = hasPlaybackTarget &&
            playbackState != PlaybackState.Loading &&
            (supportsPause || playbackState != PlaybackState.Playing),
        canSeek = supportsSeek && !isLiveStream,
        canChangeVolume = supportsSoftwareVolume,
        canRepeat = canRepeatQueue && !isLiveStream,
        canStartRadio = supportsTrackRadio && !isLiveStream && !isPreview,
        canAddToPlaylist = canAddToPlaylist && !isLiveStream && !isPreview,
        canSaveQueueAsPlaylist = canSaveQueueAsPlaylist && !isLiveStream && !isPreview,
        canFavorite = supportsTrackFavorites && !isLiveStream && !isPreview,
        canRate = supportsTrackRatings && !isLiveStream && !isPreview,
        lyricsAvailable = !isLiveStream && !isPreview,
    )

fun nowPlayingEmbeddedTagRows(tags: List<Pair<String, String>>?): List<Pair<String, String>> =
    tags ?: listOf("Status" to "Loading from cached audio")

fun Track.compactFavoriteRatingLabel(): String? {
    val parts = listOfNotNull(
        favoritedAtIso8601?.let { "♥" },
        userRating?.takeIf { it in 1..5 }?.let { "$it★" },
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
}

fun Track.nowPlayingAlbumLine(year: Int? = albumReleaseYear): String =
    albumTitle?.let { title ->
        year?.let { "$title ($it)" } ?: title
    }.orEmpty()

fun Track.nowPlayingAudioInfoLabel(
    playbackEngineName: String? = null,
    streamQuality: StreamQuality? = null,
): String = when (streamQuality) {
    is StreamQuality.Transcoded -> listOf(
        streamQuality.codec.name.uppercase(),
        "${streamQuality.bitrateKbps} kbps",
    ).joinToString("  ")
    else -> audioInfo?.nowPlayingLabel().orEmpty()
}

fun Track.toNowPlayingDetailSections(
    embeddedTags: List<Pair<String, String>>? = null,
    streamQuality: StreamQuality? = null,
    replayGainInspectorEnabled: Boolean = false,
    replayGainMode: ReplayGainMode = ReplayGainMode.Off,
): List<NaviampDetailSectionUi> =
    buildList {
        add(
            NaviampDetailSectionUi(
                title = "Song",
                rows = listOfNotNull(
                    "Title" to title,
                    "Artist" to artistName,
                    "Album" to albumTitle.orUnknown(),
                    albumReleaseYear?.let { "Year" to it.toString() },
                    durationSeconds?.let { "Duration" to it.durationLabel() },
                ),
            ),
        )
        streamQuality?.let { quality ->
            add(
                NaviampDetailSectionUi(
                    title = "Stream",
                    rows = listOf(
                        "Transcoded" to if (quality is StreamQuality.Transcoded) "Yes" else "No",
                        "Quality" to quality.label(),
                    ),
                ),
            )
        }
        if (embeddedTags != null) {
            add(
                NaviampDetailSectionUi(
                    title = "Embedded tags",
                    rows = when {
                        embeddedTags.isEmpty() -> listOf("Status" to "No readable ID3/Vorbis tags found")
                        else -> embeddedTags
                    },
                ),
            )
        }
        add(
            NaviampDetailSectionUi(
                title = "File",
                rows = listOfNotNull(
                    "Codec" to audioInfo?.codec.orUnknown(),
                    audioInfo?.bitrateKbps?.let { "Bitrate" to "$it kbps" },
                    audioInfo?.samplingRateHz?.let { "Sample rate" to "$it Hz" },
                    audioInfo?.bitDepth?.let { "Bit depth" to "$it bit" },
                    "Content type" to audioInfo?.contentType.orUnknown(),
                ),
            ),
        )
        add(
            NaviampDetailSectionUi(
                title = TrackDetailSectionLibrary,
                rows = listOfNotNull(
                    "Track ID" to id.value,
                    artistId?.let { "Artist ID" to it.value },
                    albumId?.let { "Album ID" to it.value },
                    favoriteDetail(favoritedAtIso8601 != null),
                    userRating?.let { "Rating" to it.ratingLabel() },
                    bpm?.let { "BPM" to it.toString() },
                    moods.takeIf { it.isNotEmpty() }?.let { "Mood" to it.joinToString(", ") },
                    playCount?.let { "Play count" to it.toString() },
                    lastPlayedAtIso8601?.let { "Last played" to it },
                ),
            ),
        )
        if (replayGainInspectorEnabled && replayGainMode != ReplayGainMode.Off) {
            add(
                NaviampDetailSectionUi(
                    title = "ReplayGain inspector",
                    rows = replayGainInspectorRows(replayGainMode, embeddedTags),
                ),
            )
        }
        if (!replayGainInspectorEnabled) replayGain?.let { replayGain ->
            add(
                NaviampDetailSectionUi(
                    title = "Replay gain",
                    rows = listOfNotNull(
                        replayGain.trackGainDb?.let { "Track gain" to "${it.twoDecimalLabel()} dB" },
                        replayGain.albumGainDb?.let { "Album gain" to "${it.twoDecimalLabel()} dB" },
                        replayGain.trackPeak?.let { "Track peak" to it.sixDecimalLabel() },
                        replayGain.albumPeak?.let { "Album peak" to it.sixDecimalLabel() },
                    ),
                ),
            )
        }
    }.filter { it.rows.isNotEmpty() }

private fun Track.replayGainInspectorRows(
    replayGainMode: ReplayGainMode,
    embeddedTags: List<Pair<String, String>>?,
): List<Pair<String, String>> {
    val source = replayGain
        ?.let { PlaybackReplayGain(it, ReplayGainSource.Provider) }
        ?: embeddedTags?.replayGainFromTagRows()
            ?.let { PlaybackReplayGain(it, ReplayGainSource.LocalTags) }
    val adjustment = playbackReplayGainAdjustment(
        PlaybackRequest(
            url = "",
            mediaId = id.value,
            replayGainMode = replayGainMode,
            replayGain = source,
        ),
    )
    return buildList {
        add("Selected mode" to replayGainMode.displayName)
        add("Source" to (source?.source?.displayName ?: "No ReplayGain metadata"))
        add("Active gain" to (adjustment.gainDb?.let { "${it.twoDecimalLabel()} dB" } ?: "Not applied"))
        adjustment.peak?.let { add("Active peak" to it.sixDecimalLabel()) }
        add("Volume factor" to adjustment.volumeFactor.toDouble().sixDecimalLabel())
        if (adjustment.clippingPrevented) add("Clipping prevention" to "Reduced gain")
        source?.replayGain?.trackGainDb?.let { add("Track gain" to "${it.twoDecimalLabel()} dB") }
        source?.replayGain?.albumGainDb?.let { add("Album gain" to "${it.twoDecimalLabel()} dB") }
        source?.replayGain?.trackPeak?.let { add("Track peak" to it.sixDecimalLabel()) }
        source?.replayGain?.albumPeak?.let { add("Album peak" to it.sixDecimalLabel()) }
    }
}

private fun List<Pair<String, String>>.replayGainFromTagRows() =
    replayGainFromAudioTags(map { (key, value) -> AudioTag(key, value) })

data class NowPlayingTrackUiConfig(
    val playbackState: PlaybackState? = null,
    val coverArtUrl: String?,
    val albumCoverArtUrl: String? = null,
    val albumReleaseYear: Int? = null,
    val albumOriginalReleaseYear: Int? = null,
    val playbackEngineName: String? = null,
    val waveform: AudioWaveform? = null,
    val visualizerFrame: PlaybackVisualizerFrame? = null,
    val visualizerAvailable: Boolean = false,
    val visualizerVisible: Boolean = false,
    val positionSeconds: Double? = null,
    val durationSeconds: Double? = null,
    val volumePercent: Int = 100,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val canPlayPause: Boolean = true,
    val canSeek: Boolean = true,
    val canChangeVolume: Boolean = true,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val shuffleActive: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.Off,
    val canRepeat: Boolean = false,
    val canStartRadio: Boolean = false,
    val canAddToPlaylist: Boolean = false,
    val canSaveQueueAsPlaylist: Boolean = false,
    val sleepTimer: NaviampSleepTimerUi = NaviampSleepTimerUi(),
    val canFavorite: Boolean = false,
    val canRate: Boolean = false,
    val lyricsAvailable: Boolean = false,
    val lyricsVisible: Boolean = false,
    val lyricsStatus: NaviampLabel? = null,
    val lyrics: Lyrics? = null,
    val lyricsAvailableTiming: LyricsTiming? = null,
    val menuEnabled: Boolean = false,
    val embeddedTags: List<Pair<String, String>>? = null,
    val streamQuality: StreamQuality? = null,
    val replayGainInspectorEnabled: Boolean = false,
    val replayGainMode: ReplayGainMode = ReplayGainMode.Off,
    val playlistChoices: List<NaviampPlaylistChoiceUi> = emptyList(),
    val useInlinePlaylistPicker: Boolean = true,
    val playlistActionStatus: NaviampLabel? = null,
    val backTo: List<NaviampNowPlayingItemUi> = emptyList(),
    val upNext: List<NaviampNowPlayingItemUi> = emptyList(),
    val related: List<NaviampNowPlayingItemUi> = emptyList(),
    val relatedTabLabel: NaviampLabel = naviampLabel(Res.string.now_playing_related_tab),
    val relatedEmptyLabel: NaviampLabel = naviampLabel(Res.string.now_playing_related_empty),
)

data class NowPlayingRadioUiConfig(
    val streamTitle: String? = null,
    val coverArtUrl: String?,
    val playbackState: PlaybackState? = null,
    val volumePercent: Int = 100,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val canPlayPause: Boolean = true,
    val canChangeVolume: Boolean = false,
    val radioStations: List<NaviampNowPlayingItemUi> = emptyList(),
    val audioInfo: String = "",
    val streamMetadata: PlaybackStreamMetadata = PlaybackStreamMetadata(),
)

data class MiniNowPlayingUiConfig(
    val playbackState: PlaybackState? = null,
    val coverArtUrl: String?,
    val albumCoverArtUrl: String? = null,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val canPlayPause: Boolean = true,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
)

fun Track.toNowPlayingUi(config: NowPlayingTrackUiConfig): NowPlayingUi {
    // The queued track identifies the specific edition being played. Album sidecar data can
    // describe the original release instead (or lag behind the queue), so it is only a fallback.
    val resolvedAlbumReleaseYear = albumReleaseYear ?: config.albumReleaseYear
    val resolvedAlbumOriginalReleaseYear = originalReleaseYear ?: config.albumOriginalReleaseYear
    val defaultAlbumYear = resolvedAlbumOriginalReleaseYear ?: resolvedAlbumReleaseYear
    return NowPlayingUi(
        id = id.value,
        albumId = albumId?.value,
        title = title,
        subtitle = artistName,
        artistCredits = toSharedArtistCreditUis(),
        playbackState = config.playbackState,
        coverArtUrl = config.albumCoverArtUrl ?: config.coverArtUrl,
        trackCoverArtUrl = config.coverArtUrl,
        albumCoverArtUrl = config.albumCoverArtUrl,
        albumLine = nowPlayingAlbumLine(defaultAlbumYear),
        albumTitle = albumTitle.orEmpty(),
        albumYear = defaultAlbumYear,
        albumReleaseYear = resolvedAlbumReleaseYear,
        albumOriginalReleaseYear = resolvedAlbumOriginalReleaseYear,
        audioInfo = nowPlayingAudioInfoLabel(config.playbackEngineName, config.streamQuality),
        waveform = config.waveform,
        visualizerFrame = config.visualizerFrame,
        bpm = bpm,
        visualizerAvailable = config.visualizerAvailable,
        visualizerVisible = config.visualizerVisible,
        positionSeconds = config.positionSeconds,
        durationSeconds = durationSeconds?.toDouble() ?: config.durationSeconds,
        volumePercent = config.volumePercent,
        isPlaying = config.isPlaying,
        isPaused = config.isPaused,
        canPlayPause = config.canPlayPause,
        canSeek = config.canSeek,
        canChangeVolume = config.canChangeVolume,
        hasPrevious = config.hasPrevious,
        hasNext = config.hasNext,
        shuffleEnabled = config.shuffleEnabled,
        shuffleActive = config.shuffleActive,
        repeatMode = config.repeatMode.toNaviampRepeatMode(),
        canRepeat = config.canRepeat,
        canStartRadio = config.canStartRadio,
        canAddToPlaylist = config.canAddToPlaylist,
        canSaveQueueAsPlaylist = config.canSaveQueueAsPlaylist,
        sleepTimer = config.sleepTimer,
        favoriteActive = favoritedAtIso8601 != null,
        canFavorite = config.canFavorite,
        userRating = userRating,
        canRate = config.canRate,
        lyricsAvailable = config.lyricsAvailable,
        lyricsVisible = config.lyricsVisible,
        lyricsStatus = config.lyrics?.takeIf { it.lines.isNotEmpty() }?.let { null } ?: config.lyricsStatus,
        lyricsOffsetMillis = config.lyrics?.offsetMillis ?: 0,
        lyricsLines = config.lyrics?.toNaviampLyricLinesUi().orEmpty(),
        lyricsAvailableTiming = config.lyricsAvailableTiming,
        lyricsDisplayTiming = config.lyrics?.timing,
        menuEnabled = config.menuEnabled,
        detailSections = toNowPlayingDetailSections(
            embeddedTags = config.embeddedTags,
            streamQuality = config.streamQuality,
            replayGainInspectorEnabled = config.replayGainInspectorEnabled,
            replayGainMode = config.replayGainMode,
        ),
        playlistChoices = config.playlistChoices,
        useInlinePlaylistPicker = config.useInlinePlaylistPicker,
        playlistActionStatus = config.playlistActionStatus,
        backTo = config.backTo,
        upNext = config.upNext,
        related = config.related,
        relatedTabLabel = config.relatedTabLabel,
        relatedEmptyLabel = config.relatedEmptyLabel,
    )
}

fun NowPlayingUi.withDisplaySettings(
    settings: app.naviamp.domain.settings.NowPlayingDisplaySettings,
    albumArtworkPreference: app.naviamp.domain.settings.AlbumArtworkPreference =
        app.naviamp.domain.settings.AlbumArtworkPreference.Inherit,
): NowPlayingUi {
    if (isLive) return this
    val year = when (settings.albumYearPreference) {
        app.naviamp.domain.settings.NowPlayingAlbumYearPreference.Original ->
            albumOriginalReleaseYear ?: albumReleaseYear
        app.naviamp.domain.settings.NowPlayingAlbumYearPreference.Release ->
            albumReleaseYear ?: albumOriginalReleaseYear
    }
    val preferTrack = albumArtworkPreference.resolvePreferTrack(settings.showTrackCover)
    val art = if (preferTrack) {
        trackCoverArtUrl ?: albumCoverArtUrl
    } else {
        albumCoverArtUrl ?: trackCoverArtUrl
    }
    return copy(
        queueContext = queueContext.takeIf { settings.showPlaybackSource },
        coverArtUrl = art,
        albumYear = year,
        albumLine = albumTitle.takeIf(String::isNotBlank)?.let { title ->
            if (settings.showAlbumYear) year?.let { "$title ($it)" } ?: title else title
        }.orEmpty(),
    )
}

fun Track.toTrackNowPlayingUi(
    coverArtUrl: String?,
    albumCoverArtUrl: String? = null,
    albumReleaseYear: Int? = null,
    albumOriginalReleaseYear: Int? = null,
    playbackProgress: PlaybackProgress,
    playbackState: PlaybackState,
    capabilities: NowPlayingTrackCapabilities,
    hasPrevious: Boolean,
    hasNext: Boolean,
    shuffleEnabled: Boolean,
    shuffleActive: Boolean,
    repeatMode: RepeatMode,
    sleepTimer: NaviampSleepTimerUi,
    relatedLabels: NowPlayingRelatedUiLabels,
    playbackEngineName: String? = null,
    waveform: AudioWaveform? = null,
    visualizerAvailable: Boolean = false,
    visualizerVisible: Boolean = false,
    durationSeconds: Double? = playbackProgress.durationSeconds,
    lyricsVisible: Boolean = false,
    lyricsStatus: NaviampLabel? = null,
    lyrics: Lyrics? = null,
    lyricsAvailableTiming: LyricsTiming? = null,
    streamQuality: StreamQuality? = null,
    embeddedTags: List<Pair<String, String>>? = null,
    replayGainInspectorEnabled: Boolean = false,
    replayGainMode: ReplayGainMode = ReplayGainMode.Off,
    playlistChoices: List<NaviampPlaylistChoiceUi> = emptyList(),
    useInlinePlaylistPicker: Boolean = true,
    playlistActionStatus: NaviampLabel? = null,
    backTo: List<NaviampNowPlayingItemUi> = emptyList(),
    upNext: List<NaviampNowPlayingItemUi> = emptyList(),
    related: List<NaviampNowPlayingItemUi> = emptyList(),
    volumePercent: Int = 100,
): NowPlayingUi =
    toNowPlayingUi(
        NowPlayingTrackUiConfig(
            playbackState = playbackState,
            coverArtUrl = coverArtUrl,
            albumCoverArtUrl = albumCoverArtUrl,
            albumReleaseYear = albumReleaseYear,
            albumOriginalReleaseYear = albumOriginalReleaseYear,
            playbackEngineName = playbackEngineName,
            waveform = waveform,
            visualizerAvailable = visualizerAvailable,
            visualizerVisible = visualizerVisible,
            positionSeconds = playbackProgress.positionSeconds,
            durationSeconds = durationSeconds,
            volumePercent = volumePercent,
            isPlaying = playbackState == PlaybackState.Playing,
            isPaused = playbackState == PlaybackState.Paused,
            canPlayPause = capabilities.canPlayPause,
            canSeek = capabilities.canSeek,
            canChangeVolume = capabilities.canChangeVolume,
            hasPrevious = hasPrevious,
            hasNext = hasNext,
            shuffleEnabled = shuffleEnabled,
            shuffleActive = shuffleActive,
            repeatMode = repeatMode,
            canRepeat = capabilities.canRepeat,
            canStartRadio = capabilities.canStartRadio,
            canAddToPlaylist = capabilities.canAddToPlaylist,
            canSaveQueueAsPlaylist = capabilities.canSaveQueueAsPlaylist,
            sleepTimer = sleepTimer,
            canFavorite = capabilities.canFavorite,
            canRate = capabilities.canRate,
            lyricsAvailable = capabilities.lyricsAvailable,
            lyricsVisible = lyricsVisible,
            lyricsStatus = lyricsStatus,
            lyrics = lyrics,
            lyricsAvailableTiming = lyricsAvailableTiming,
            menuEnabled = true,
            streamQuality = streamQuality,
            embeddedTags = nowPlayingEmbeddedTagRows(embeddedTags),
            replayGainInspectorEnabled = replayGainInspectorEnabled,
            replayGainMode = replayGainMode,
            playlistChoices = playlistChoices,
            useInlinePlaylistPicker = useInlinePlaylistPicker,
            playlistActionStatus = playlistActionStatus,
            backTo = backTo,
            upNext = upNext,
            related = related,
            relatedTabLabel = relatedLabels.tabLabel,
            relatedEmptyLabel = relatedLabels.emptyLabel,
        ),
    )

fun InternetRadioStation.toNowPlayingUi(config: NowPlayingRadioUiConfig): NowPlayingUi {
    val streamTitle = config.streamTitle?.takeIf { it.isNotBlank() }
    return NowPlayingUi(
        id = id,
        title = streamTitle ?: name,
        subtitle = if (streamTitle == null) "Internet radio" else name,
        subtitleLabel = naviampLabel(Res.string.media_internet_radio).takeIf { streamTitle == null },
        playbackState = config.playbackState,
        coverArtUrl = config.coverArtUrl,
        isLive = true,
        audioInfo = config.audioInfo,
        volumePercent = config.volumePercent,
        isPlaying = config.isPlaying,
        isPaused = config.isPaused,
        canPlayPause = config.canPlayPause,
        canSeek = false,
        canChangeVolume = config.canChangeVolume,
        hasPrevious = false,
        hasNext = false,
        canRepeat = false,
        canStartRadio = false,
        canAddToPlaylist = false,
        menuEnabled = true,
        streamDetailSections = streamDetails(config.streamMetadata),
        radioStations = config.radioStations,
    )
}

fun InternetRadioStation.toRadioNowPlayingUi(
    streamMetadata: PlaybackStreamMetadata,
    playbackState: PlaybackState,
    volumePercent: Int,
    radioStations: List<InternetRadioStation>,
    radioTrackArtworkByKey: Map<String, String?>,
    canPlayPause: Boolean = true,
    canChangeVolume: Boolean = false,
): NowPlayingUi {
    val trackArtworkUrl = radioTrackArtworkKey(this, streamMetadata.title)
        ?.let(radioTrackArtworkByKey::get)
    return toNowPlayingUi(
        NowPlayingRadioUiConfig(
            streamTitle = streamMetadata.title,
            audioInfo = streamMetadata.internetRadioAudioInfo().nowPlayingLabel(),
            streamMetadata = streamMetadata,
            coverArtUrl = radioArtworkUrl(this, streamMetadata.properties, trackArtworkUrl),
            playbackState = playbackState,
            volumePercent = volumePercent,
            isPlaying = playbackState == PlaybackState.Playing,
            isPaused = playbackState == PlaybackState.Paused,
            canPlayPause = canPlayPause,
            canChangeVolume = canChangeVolume,
            radioStations = radioStations
                .sortedBy { station -> station.name.lowercase() }
                .map { station -> station.toNowPlayingStationUi() },
        ),
    )
}

fun SleepTimerState?.toNaviampSleepTimerUi(nowEpochMillis: Long): NaviampSleepTimerUi =
    this?.let { timer ->
        NaviampSleepTimerUi(active = true, label = sleepTimerDisplay(timer, nowEpochMillis).label())
    } ?: NaviampSleepTimerUi()

fun Track?.toMiniNowPlayingUi(config: MiniNowPlayingUiConfig): NowPlayingUi =
    NowPlayingUi(
        id = this?.id?.value.orEmpty(),
        title = this?.title ?: "Queue is empty",
        subtitle = this?.artistName ?: "Nothing Playing",
        queueEmpty = this == null,
        playbackState = config.playbackState,
        coverArtUrl = config.albumCoverArtUrl ?: config.coverArtUrl,
        trackCoverArtUrl = config.coverArtUrl,
        albumCoverArtUrl = config.albumCoverArtUrl,
        isPlaying = config.isPlaying,
        isPaused = config.isPaused,
        canPlayPause = config.canPlayPause,
        hasPrevious = config.hasPrevious,
        hasNext = config.hasNext,
    )

fun Playlist.toPlaylistChoiceUi(): NaviampPlaylistChoiceUi =
    NaviampPlaylistChoiceUi(
        id = id,
        name = name,
        trackCount = trackCount,
    )

fun Playlist.toSharedPlaylistDetailUi(
    tracks: List<Track>,
    coverArtUrl: (String?) -> String?,
    keepDownloadedActive: Boolean = false,
): SharedPlaylistDetailUi =
    SharedPlaylistDetailUi(
        playlist = toSharedMediaItemUi(coverArtUrl, tracks, keepDownloadedActive),
        tracks = tracks.map { it.toSharedTrackRowUi(coverArtUrl) },
    )

fun DownloadJob.toDownloadJobUi(): NaviampDownloadJobUi {
    val activeItem = items.firstOrNull { it.status == DownloadJobItemStatus.Downloading }
    val failedItem = items.firstOrNull { it.status == DownloadJobItemStatus.Failed }
    return NaviampDownloadJobUi(
        id = id,
        label = label,
        keptCollectionKind = keptCollectionKind,
        status = status,
        completedCount = completedCount,
        totalCount = totalCount,
        progress = progress,
        canCancel = canCancel,
        canRetry = canRetry,
        activeTrackTitle = activeItem?.track?.title,
        failedTrackTitle = failedItem?.track?.title,
        failureMessage = failedItem?.failureMessage,
    )
}

fun AlbumDetails.toSharedAlbumDetailUi(
    coverArtUrl: (String?) -> String?,
    popularTrackIds: Set<String> = emptySet(),
    canFavoriteAlbum: Boolean = false,
    showAlbumInformation: Boolean = true,
    supportsTrackRadio: Boolean = false,
    heroCoverArtUrl: (String?) -> String? = coverArtUrl,
): SharedAlbumDetailUi {
    val sections = tracks.albumDiscSections().map { section ->
        SharedAlbumDiscSectionUi(
            number = section.number,
            title = section.title,
            coverArtUrl = coverArtUrl(section.coverArtId ?: album.coverArtId ?: album.id.value),
            fallbackCoverArtUrl = section.coverArtId?.let { coverArtUrl(album.coverArtId ?: album.id.value) },
            tracks = section.tracks.map { track ->
                track.toSharedTrackRowUi(
                    coverArtUrl,
                    fallbackCoverArtId = album.coverArtId ?: album.id.value,
                    popular = track.id.value in popularTrackIds,
                ).copy(
                    hasAlbum = false,
                    canStartRadio = supportsTrackRadio && !track.isInternetRadioTrack() && !track.id.isDiscoveryPreview(),
                )
            },
        )
    }
    val primaryArtist = album.resolvedArtistCredits().firstOrNull()?.let { credit ->
        credit.id?.let { artistId ->
            SharedMediaItemUi(
                id = artistId.value,
                title = credit.name,
                subtitle = "",
                subtitleLabel = naviampLabel(Res.string.tv_artist),
            )
        } ?: nameOnlyArtistCredit(credit.name).toSharedMediaItemUi()
    }
    return SharedAlbumDetailUi(
        album = album.toSharedMediaItemUi(heroCoverArtUrl, canFavoriteAlbum).let { item ->
            val informationImageUrl = info?.largeImageUrl
                    ?: info?.mediumImageUrl
                    ?: info?.smallImageUrl
            if (!showAlbumInformation || informationImageUrl == null) item else item.copy(
                coverArtUrl = item.coverArtUrl ?: informationImageUrl,
                fallbackCoverArtUrl = informationImageUrl.takeIf { it != item.coverArtUrl },
            )
        },
        tracks = sections.flatMap { it.tracks },
        discSections = sections,
        totalDurationLabel = tracks.totalDurationLabel(),
        information = info?.notes.takeIf { showAlbumInformation },
        artist = primaryArtist,
    )
}

private fun SharedTrackRowUi.toHomeCollectionMediaItem(): SharedMediaItemUi = SharedMediaItemUi(
    id = id,
    title = title,
    subtitle = subtitle,
    meta = durationLabel,
    coverArtUrl = coverArtUrl,
    favoriteActive = favoriteActive,
    canFavorite = canToggleFavorite,
)

private fun ArtistDetails.artistInformationImageUrl(showArtistInformation: Boolean): String? =
    if (showArtistInformation) info?.largeImageUrl ?: info?.mediumImageUrl ?: info?.smallImageUrl else null

/**
 * The immersive header artwork for this artist, on its own so a late fanart.tv result can refresh just
 * the artwork without rebuilding the rest of the loaded page.
 */
fun ArtistDetails.toSharedArtistArtworkUi(
    heroCoverArtUrl: (String?) -> String?,
    showArtistInformation: Boolean = true,
    showArtistLogos: Boolean = true,
    fanartTv: app.naviamp.domain.artwork.ExternalArtistArtwork? = null,
): SharedArtistArtworkUi {
    // The backdrop spans the reading column, so the server cover is requested at hero size there;
    // the round portrait keeps the thumbnail.
    val artwork = resolveArtistArtwork(
        info, artistInformationImageUrl(showArtistInformation), heroCoverArtUrl(artist.id.value), showArtistLogos, fanartTv,
    )
    return SharedArtistArtworkUi(
        logoUrl = artwork.logoUrl,
        backdropUrl = artwork.backdropUrl,
        backdropFallbackUrl = artwork.backdropFallbackUrl,
    )
}

fun ArtistDetails.toSharedArtistDetailUi(
    coverArtUrl: (String?) -> String?,
    heroCoverArtUrl: (String?) -> String? = coverArtUrl,
    appearanceAlbums: List<Album> = emptyList(),
    appearanceTracks: List<Track> = emptyList(),
    appearanceLoadFailed: Boolean = false,
    appearancesTruncated: Boolean = false,
    popularTracks: List<Track> = emptyList(),
    showArtistTopTracks: Boolean = true,
    artistTopTracksLimit: Int = app.naviamp.domain.settings.DefaultArtistTopTracksLimit,
    popularTracksStatus: NaviampLabel? = null,
    similarArtists: List<SimilarArtistMatch> = emptyList(),
    similarArtistsStatus: NaviampLabel? = null,
    similarArtistsExpanded: Boolean = false,
    canFavoriteArtist: Boolean = false,
    canFavoriteAlbums: Boolean = false,
    showArtistInformation: Boolean = true,
    showArtistLogos: Boolean = true,
    fanartTv: app.naviamp.domain.artwork.ExternalArtistArtwork? = null,
): SharedArtistDetailUi {
    val serverItem = artist.toSharedMediaItemUi(coverArtUrl, canFavoriteArtist)
    val informationImageUrl = artistInformationImageUrl(showArtistInformation)
    return SharedArtistDetailUi(
        artist = if (informationImageUrl == null) serverItem else serverItem.copy(
            coverArtUrl = informationImageUrl,
            fallbackCoverArtUrl = serverItem.coverArtUrl.takeIf { it != informationImageUrl },
        ),
        artwork = toSharedArtistArtworkUi(heroCoverArtUrl, showArtistInformation, showArtistLogos, fanartTv),
        albums = albums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
        albumSections = albums.groupedByReleaseSection().map { group ->
            SharedAlbumSectionUi(
                releaseSection = group.section,
                albums = group.albums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
            )
        },
        appearanceAlbums = appearanceAlbums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
        appearanceTracks = appearanceTracks.map { it.toSharedTrackRowUi(coverArtUrl) },
        appearanceLoadFailed = appearanceLoadFailed,
        appearancesTruncated = appearancesTruncated,

        biography = info?.biography.takeIf { showArtistInformation },
        popularTracks = if (showArtistTopTracks) popularTracks.take(app.naviamp.domain.settings.normalizedArtistTopTracksLimit(artistTopTracksLimit))
            .map { it.toSharedTrackRowUi(coverArtUrl).copy(hasArtist = false) } else emptyList(),
        popularTracksVisible = showArtistTopTracks,
        popularTracksStatus = popularTracksStatus.takeIf { showArtistTopTracks },
        similarArtists = similarArtists.map { it.toSharedSimilarArtistUi() },
        similarArtistsStatus = similarArtistsStatus,
        similarArtistsExpanded = similarArtistsExpanded,
    )
}



fun SimilarArtistMatch.toSharedSimilarArtistUi(): SharedSimilarArtistUi =
    SharedSimilarArtistUi(
        id = candidate.sourceArtistId,
        title = candidate.name,

        imageUrl = candidate.imageUrl,
        localArtistId = matchedArtist?.id?.value,
        externalUrl = candidate.externalUrl,
    )

fun MediaSearchResults.toSharedSearchResultsUi(
    coverArtUrl: (String?) -> String?,
    canFavoriteArtists: Boolean = false,
    canFavoriteAlbums: Boolean = false,
): SharedSearchResultsUi =
    SharedSearchResultsUi(
        artists = artists.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteArtists) },
        albums = albums.map { it.toSharedMediaItemUi(coverArtUrl, canFavoriteAlbums) },
        tracks = tracks.map { it.toSharedTrackRowUi(coverArtUrl) },
    )

fun InternetRadioStation.toNowPlayingStationUi(): NaviampNowPlayingItemUi =
    NaviampNowPlayingItemUi(
        id = id,
        title = name,
        subtitle = homePageUrl.orEmpty(),
        subtitleLabel = naviampLabel(Res.string.media_internet_radio).takeIf { homePageUrl == null },
        coverArtUrl = radioStationArtworkUrl(this),
        mediaKind = SharedMediaItemKind.RadioStation,
    )

fun radioArtworkUrl(
    station: InternetRadioStation,
    streamMetadataProperties: Map<String, String> = emptyMap(),
    trackArtworkUrl: String? = null,
): String =
    streamMetadataArtworkUrl(streamMetadataProperties)
        ?: trackArtworkUrl
        ?: radioStationArtworkUrl(station)

fun effectiveNowPlayingCoverArtUrl(
    currentCoverArtUrl: String?,
    nowPlayingTrack: Track?,
    nowPlayingStation: InternetRadioStation?,
    streamMetadata: PlaybackStreamMetadata,
    radioTrackArtworkByKey: Map<String, String?>,
): String? {
    val station = nowPlayingStation ?: return currentCoverArtUrl
    if (nowPlayingTrack?.isInternetRadioTrack() != true && nowPlayingTrack != null) {
        return currentCoverArtUrl
    }
    val trackArtworkUrl = radioTrackArtworkKey(station, streamMetadata.title)
        ?.let(radioTrackArtworkByKey::get)
    return radioArtworkUrl(
        station = station,
        streamMetadataProperties = streamMetadata.properties,
        trackArtworkUrl = trackArtworkUrl,
    )
}

fun radioArtworkNeedsTrackLookup(
    station: InternetRadioStation,
    streamTitle: String?,
    streamMetadataProperties: Map<String, String> = emptyMap(),
): Boolean =
    streamMetadataArtworkUrl(streamMetadataProperties) == null &&
        knownRadioStationArtworkUrl(station) == null &&
        station.homePageUrl == null &&
        radioTrackArtworkQuery(streamTitle) != null

fun radioTrackArtworkKey(
    station: InternetRadioStation,
    streamTitle: String?,
): String? =
    radioTrackArtworkQuery(streamTitle)?.let { query -> "${station.id}:$query" }

fun radioTrackArtworkQuery(streamTitle: String?): String? =
    streamTitle
        ?.trim()
        ?.takeIf { it.length >= 3 }

/** The search result that is the song a station announces, as "Artist - Title" or as the title alone. */
fun radioTrackArtworkMatch(tracks: List<Track>, streamTitle: String?): Track? {
    val announced = radioTrackArtworkQuery(streamTitle) ?: return null
    return tracks.firstOrNull { track ->
        track.coverArtId != null && (
            announced.equals("${track.artistName} - ${track.title}", ignoreCase = true) ||
                announced.equals(track.title, ignoreCase = true)
            )
    }
}

internal fun streamMetadataArtworkUrl(properties: Map<String, String>): String? {
    val artworkKeys = setOf(
        "artwork",
        "artworkurl",
        "cover",
        "coverart",
        "coverarturl",
        "image",
        "imageurl",
        "logo",
        "logourl",
        "picture",
        "pictureurl",
    )
    val explicitArtwork = properties.entries.firstNotNullOfOrNull { (key, value) ->
        value.trim()
            .takeIf { key.lowercase().filter(Char::isLetterOrDigit) in artworkKeys }
            ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }
    return explicitArtwork ?: properties.entries.firstNotNullOfOrNull { (key, value) ->
        value.trim().takeIf {
            key.equals("StreamUrl", ignoreCase = true) && isRadioStreamImageUrl(it)
        }
    }
}

// StreamUrl normally links to a station webpage. Only image-shaped HTTP(S) URLs
// are artwork; keep normal pages out of the image loader and preserve logo fallback.
private fun isRadioStreamImageUrl(value: String): Boolean {
    val path = value.substringBefore('?').substringBefore('#')
    if (!value.startsWith("http://", ignoreCase = true) &&
        !value.startsWith("https://", ignoreCase = true)) return false
    val authority = path.substringAfter("://").substringBefore('/')
    if (authority.isBlank() || '@' in authority || value.any(Char::isWhitespace)) return false
    return path.substringAfterLast('/', "").substringAfterLast('.', "").lowercase() in
        setOf("jpg", "jpeg", "png", "webp", "gif", "avif")
}

private fun radioStationArtworkUrl(station: InternetRadioStation): String =
    station.coverArtUrl
        ?: knownRadioStationArtworkUrl(station)
        ?: station.homePageUrl?.let(::faviconUrl)
        ?: generatedRadioTileUrl(station.name)

private fun knownRadioStationArtworkUrl(station: InternetRadioStation): String? =
    somaFmStationArtworkUrl(station)

private fun faviconUrl(url: String): String? {
    val host = url.removePrefix("https://")
        .removePrefix("http://")
        .substringBefore("/")
        .substringBefore(":")
        .takeIf { it.isNotBlank() }
        ?: return null
    return "https://www.google.com/s2/favicons?domain=$host&sz=256"
}

private fun generatedRadioTileUrl(name: String): String {
    val initials = name
        .split(Regex("\\s+"))
        .mapNotNull { word -> word.firstOrNull(Char::isLetterOrDigit)?.uppercaseChar()?.toString() }
        .take(3)
        .joinToString("")
        .ifBlank { "RAD" }
    val palette = RadioTilePalettes[name.hashCode().absoluteValue % RadioTilePalettes.size]
    return "naviamp-radio-tile://tile?label=${initials.urlEncode()}&from=${palette.first}&to=${palette.second}"
}

private val RadioTilePalettes = listOf(
    "6f2a37" to "241013",
    "465d7a" to "161f2c",
    "85653d" to "24180e",
    "4d6f62" to "12211d",
    "6b4d84" to "211629",
)

private fun String.urlEncode(): String =
    buildString {
        for (char in this@urlEncode) {
            when {
                char.isLetterOrDigit() -> append(char)
                char == '-' || char == '_' || char == '.' -> append(char)
                else -> append("%${char.code.toString(16).uppercase().padStart(2, '0')}")
            }
        }
    }

fun RepeatMode.toNaviampRepeatMode(): NaviampRepeatMode =
    when (this) {
        RepeatMode.Off -> NaviampRepeatMode.Off
        RepeatMode.Queue -> NaviampRepeatMode.Queue
        RepeatMode.Track -> NaviampRepeatMode.Track
    }

private fun app.naviamp.domain.AudioInfo.nowPlayingLabel(): String =
    buildList {
        val normalizedCodec = codec?.takeIf { it.isNotBlank() }?.uppercase()
        val sampleRate = samplingRateHz
        val depth = bitDepth
        val bitrate = bitrateKbps
        normalizedCodec?.let(::add)
        when {
            normalizedCodec in LosslessCodecs && sampleRate != null && depth != null ->
                add("${sampleRate.sampleRateKhzLabel()} / $depth")
            normalizedCodec in LosslessCodecs && bitrate != null -> add("$bitrate kbps")
            bitrate != null -> add("$bitrate kbps")
        }
    }.joinToString("  ")

private val LosslessCodecs = setOf("FLAC", "ALAC", "WAV", "AIFF", "AIF", "APE", "DSF", "DFF")

private fun Int.sampleRateKhzLabel(): String {
    val khz = this / 1000.0
    return if (this % 1000 == 0) {
        khz.toInt().toString()
    } else {
        khz.toString()
    }
}

private fun String?.orUnknown(): String =
    this?.takeIf { it.isNotBlank() } ?: "Unknown"

/** A Home station's title in the selected language. */
fun app.naviamp.domain.home.HomeStationKind.titleLabel(): NaviampLabel = when (this) {
    app.naviamp.domain.home.HomeStationKind.SomethingNew -> naviampLabel(Res.string.something_new_title)
    app.naviamp.domain.home.HomeStationKind.Library -> naviampLabel(Res.string.home_station_library)
    app.naviamp.domain.home.HomeStationKind.RandomAlbum -> naviampLabel(Res.string.home_station_random_album)
    is app.naviamp.domain.home.HomeStationKind.Genre -> naviampLabel(Res.string.home_station_genre, name)
    is app.naviamp.domain.home.HomeStationKind.Decade -> naviampLabel(Res.string.home_station_decade, label)
}

/** A Home station's subtitle in the selected language. */
fun app.naviamp.domain.home.HomeStationKind.subtitleLabel(): NaviampLabel = when (this) {
    app.naviamp.domain.home.HomeStationKind.SomethingNew -> naviampLabel(Res.string.something_new_subtitle)
    app.naviamp.domain.home.HomeStationKind.Library -> naviampLabel(Res.string.home_station_library_subtitle)
    app.naviamp.domain.home.HomeStationKind.RandomAlbum -> naviampLabel(Res.string.home_station_random_album_subtitle)
    is app.naviamp.domain.home.HomeStationKind.Genre -> naviampLabel(Res.string.home_station_genre_subtitle, name)
    is app.naviamp.domain.home.HomeStationKind.Decade -> naviampLabel(Res.string.home_station_decade_subtitle, label)
}

private fun app.naviamp.domain.home.HomeStation.toSharedHomeStationUi(): SharedHomeStationUi {
    // Vehicle browse lists stations outside composition and still reads this untranslated fallback (follow-up).
    val (fallbackTitle, fallbackSubtitle) = when (val station = kind) {
        app.naviamp.domain.home.HomeStationKind.SomethingNew -> "Play something new" to "A track you have never played"
        app.naviamp.domain.home.HomeStationKind.Library -> "Library Radio" to "Random tracks from your full library"
        app.naviamp.domain.home.HomeStationKind.RandomAlbum -> "Random Album Radio" to "Start from a random album"
        is app.naviamp.domain.home.HomeStationKind.Genre -> "${station.name} Radio" to "A random ${station.name} station"
        is app.naviamp.domain.home.HomeStationKind.Decade -> "${station.label} Radio" to "Random songs from ${station.label}"
    }
    return SharedHomeStationUi(id, fallbackTitle, fallbackSubtitle, titleLabel = kind.titleLabel(), subtitleLabel = kind.subtitleLabel())
}
