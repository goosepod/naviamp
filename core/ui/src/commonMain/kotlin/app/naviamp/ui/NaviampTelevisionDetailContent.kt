package app.naviamp.ui

import app.naviamp.domain.media.AlbumReleaseSection
import org.jetbrains.compose.resources.pluralStringResource
import app.naviamp.ui.generated.resources.*

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.first

@Composable
internal fun TelevisionAlbumDetail(
    screen: NaviampAlbumDetailScreenUi,
    colors: NaviampColors,
    actions: NaviampAlbumDetailActions,
    topNavigationFocusRequester: FocusRequester,
) {
    val detail = screen.detail
    if (detail == null) {
        TelevisionDetailLoading(
            title = screen.selectedAlbum?.title ?: stringResource(Res.string.tv_album),
            status = screen.status?.resolve(),
            colors = colors,
        )
        return
    }
    val firstTrackFocusRequester = remember(detail.album.id) { FocusRequester() }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "album-hero:${detail.album.id}") {
            TelevisionDetailHero(
                title = detail.album.title,
                mediaKind = SharedMediaItemKind.Album,
                subtitle = detail.album.subtitle,
                metadata = listOfNotNull(
                    detail.album.releaseYear?.toString(),
                    televisionTrackCountLabel(detail.tracks.size),
                    detail.totalDurationLabel.takeIf { it.isNotBlank() },
                ).joinToString("  •  "),
                coverArtUrl = detail.album.coverArtUrl,
                fallbackCoverArtUrl = detail.album.fallbackCoverArtUrl,
                colors = colors,
                topNavigationFocusRequester = topNavigationFocusRequester,
                initialActionDownFocusRequester = firstTrackFocusRequester,
                actions = listOf(
                    TelevisionHeroAction(stringResource(Res.string.transport_play), NaviampTransportIcons.Play, detail.tracks.isNotEmpty()) {
                        actions.onAlbumAction(
                            NaviampAlbumDetailActionRequest(detail.album, NaviampAlbumDetailCommand.Play(false)),
                        )
                    },
                    TelevisionHeroAction(stringResource(Res.string.tv_start_radio), NaviampTransportIcons.Radio, detail.tracks.isNotEmpty()) {
                        actions.onAlbumAction(
                            NaviampAlbumDetailActionRequest(detail.album, NaviampAlbumDetailCommand.StartRadio),
                        )
                    },
                    TelevisionHeroAction(stringResource(Res.string.mix_add_to_queue), NaviampIcons.Queue, detail.tracks.isNotEmpty()) {
                        actions.onAlbumAction(
                            NaviampAlbumDetailActionRequest(detail.album, NaviampAlbumDetailCommand.AddToQueue),
                        )
                    },
                ),
            )
        }
        item(key = "album-tracks-heading") {
            TelevisionDetailSectionHeading(stringResource(Res.string.tv_tracks), colors)
        }
        itemsIndexed(detail.tracks, key = { _, track -> track.id }) { index, track ->
            TelevisionTrackRow(
                track = track,
                leadingText = (index + 1).toString(),
                showArtwork = false,
                colors = colors,
                onAction = { action ->
                    actions.onTrackAction(SharedTrackRowActionRequest(track, action))
                },
                modifier = if (index == 0) Modifier.focusRequester(firstTrackFocusRequester) else Modifier,
                artistContext = track.artistCredits.joinToString(", ") { it.name },
                albumContext = detail.album.title,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TelevisionArtistDetail(
    screen: NaviampArtistDetailScreenUi,
    colors: NaviampColors,
    actions: NaviampArtistDetailActions,
    showAlbumYear: Boolean = true,
    albumSortOrder: AlbumSortOrder = AlbumSortOrder.ReleaseYearAscending,
    groupAlbumsByReleaseType: Boolean = true,
    onAlbumOpening: () -> Unit = {},
    topNavigationFocusRequester: FocusRequester,
    artistPage: ArtistPageDisplaySettings = ArtistPageDisplaySettings(),
) {
    val detail = screen.detail
    if (detail == null) {
        TelevisionDetailLoading(
            title = screen.selectedArtist?.title ?: stringResource(Res.string.tv_artist),
            status = screen.status?.resolve(),
            colors = colors,
        )
        return
    }
    val listState = rememberLazyListState()
    val firstPopularTrackFocusRequester = remember(detail.artist.id) { FocusRequester() }
    val firstAlbumFocusRequester = remember(detail.artist.id) { FocusRequester() }
    val returningAlbumFocus = remember { FocusRequester() }
    var returningAlbumId by rememberSaveable { mutableStateOf<String?>(null) }
    // Capture the saved target at mount. Opening an album sets the target for the next mount.
    val restoreAlbumId = remember { returningAlbumId }?.takeIf { it == returningAlbumId }
    val popularTracksAvailable = detail.popularTracksVisible && detail.popularTracks.isNotEmpty()
    val albumSections = detail.albumSectionsForDisplay(
        groupByReleaseType = groupAlbumsByReleaseType,
        sortOrder = albumSortOrder,
    )
    val immersive = artistPage.style == ArtistPageStyle.Immersive
    var heroFocused by remember { mutableStateOf(false) }
    val pageBringIntoViewSpec = LocalBringIntoViewSpec.current
    val bringIntoViewSpec = remember(pageBringIntoViewSpec, listState, immersive) {
        if (immersive) TelevisionArtistHeroBringIntoViewSpec(pageBringIntoViewSpec, listState) { heroFocused } else pageBringIntoViewSpec
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides bringIntoViewSpec) {
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            // Immersive: a list clips its content 30 dp past its sides, so it spans the screen and
            // takes the page padding inside, letting the backdrop reach the screen edges.
            contentPadding = if (immersive) {
                PaddingValues(start = TelevisionContentHorizontalPadding, end = TelevisionContentHorizontalPadding, bottom = 24.dp)
            } else {
                PaddingValues(bottom = 24.dp)
            },
            // The immersive backdrop starts at the top of the content area, under the page padding.
            modifier = Modifier.fillMaxSize().then(
                if (immersive) {
                    Modifier.bleedHorizontally(TelevisionContentHorizontalPadding).bleedTop(TelevisionContentVerticalPadding)
                } else {
                    Modifier
                },
            ),
        ) {
            item(key = televisionArtistHeroKey(detail.artist.id)) {
                val heroActions = listOfNotNull(
                        TelevisionHeroAction(stringResource(Res.string.transport_play), NaviampTransportIcons.Play, detail.albums.isNotEmpty()) {
                            actions.onArtistAction(
                                NaviampArtistDetailActionRequest(
                                    detail.artist,
                                    NaviampArtistDetailCommand.PlayCatalog(detail.albums, shuffle = false),
                                ),
                            )
                        },
                        TelevisionHeroAction(stringResource(Res.string.tv_start_radio), NaviampTransportIcons.Radio, detail.albums.isNotEmpty()) {
                            actions.onArtistAction(
                                NaviampArtistDetailActionRequest(detail.artist, NaviampArtistDetailCommand.StartRadio),
                            )
                        },
                        TelevisionHeroAction(stringResource(Res.string.mix_add_to_queue), NaviampIcons.Queue, detail.albums.isNotEmpty()) {
                            actions.onArtistAction(
                                NaviampArtistDetailActionRequest(detail.artist, NaviampArtistDetailCommand.AddToQueue),
                            )
                        },
                        detail.aurralSourceId?.let { source -> TelevisionHeroAction(stringResource(Res.string.discovery_find_in_aurral), NaviampIcons.Search, true) {
                            actions.onFindInAurral(source, detail.artist.id)
                        } },
                    )
                val actionDownFocusRequester = if (popularTracksAvailable) firstPopularTrackFocusRequester else firstAlbumFocusRequester
                if (immersive) {
                    TelevisionArtistImmersiveHero(
                        modifier = Modifier.onFocusChanged { heroFocused = it.hasFocus },
                        detail = detail,
                        showLogo = artistPage.showArtistLogos,
                        colors = colors,
                        actions = heroActions,
                        topNavigationFocusRequester = topNavigationFocusRequester,
                        initialActionDownFocusRequester = actionDownFocusRequester,
                    )
                } else {
                    TelevisionDetailHero(
                        title = detail.artist.title,
                        subtitle = detail.artist.displaySubtitle(),
                        metadata = televisionReleaseCountLabel(detail.albums.size),
                        coverArtUrl = detail.artist.coverArtUrl,
                        fallbackCoverArtUrl = detail.artist.fallbackCoverArtUrl,
                        mediaKind = SharedMediaItemKind.Artist,
                        colors = colors,
                        topNavigationFocusRequester = topNavigationFocusRequester,
                        initialActionDownFocusRequester = actionDownFocusRequester,
                        actions = heroActions,
                    )
                }
            }
            if (popularTracksAvailable) {
                item(key = TelevisionArtistPopularHeadingKey) {
                    TelevisionDetailSectionHeading(stringResource(Res.string.tv_popular_tracks), colors)
                }
                itemsIndexed(detail.popularTracks, key = { _, track -> televisionArtistPopularTrackKey(track.id) }) { index, track ->
                    TelevisionTrackRow(
                        track = track,
                        leadingText = (index + 1).toString(),
                        showArtwork = true,
                        colors = colors,
                        onAction = { action ->
                            actions.onPopularTrackAction(SharedTrackRowActionRequest(track, action))
                        },
                        modifier = Modifier
                            .then(
                                if (index == 0) Modifier.focusRequester(firstPopularTrackFocusRequester) else Modifier,
                            )
                            .then(
                                if (index == detail.popularTracks.lastIndex && detail.albums.isNotEmpty()) {
                                    Modifier.onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                                            firstAlbumFocusRequester.requestFocus()
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                        artistContext = detail.artist.title,
                        albumContext = track.albumTitle,
                    )
                }
            }
            albumSections.forEachIndexed { sectionIndex, section ->
                item(key = televisionArtistAlbumsHeadingKey(section.releaseSection)) {
                    TelevisionDetailSectionHeading(albumReleaseSectionLabel(section.releaseSection), colors)
                }
                item(key = televisionArtistAlbumsRowKey(section.releaseSection)) {
                    val rowState = rememberLazyListState()
                    LaunchedEffect(restoreAlbumId, section.albums) {
                        val albumIndex = section.albums.indexOfFirst { it.id == restoreAlbumId }
                        if (albumIndex >= 0) {
                            val visible = snapshotFlow { rowState.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
                            if (visible.none { it.index == albumIndex }) rowState.scrollToItem(albumIndex)
                            repeat(5) {
                                withFrameNanos { }
                                if (returningAlbumFocus.requestFocus()) {
                                    returningAlbumId = null
                                    return@LaunchedEffect
                                }
                            }
                        }
                    }
                    LazyRow(
                        state = rowState,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(
                            start = TelevisionDetailFocusedItemOverflow,
                            top = TelevisionDetailFocusedItemOverflow,
                            end = TelevisionDetailFocusedItemOverflow,
                            bottom = TelevisionDetailFocusedItemOverflow + 8.dp,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        itemsIndexed(section.albums, key = { _, album -> album.id }) { index, album ->
                            TelevisionFocusableCard(
                                colors = colors,
                                width = TelevisionDetailAlbumCardWidth,
                                onClick = {
                                    returningAlbumId = album.id
                                    onAlbumOpening()
                                    actions.onAlbumAction(
                                        NaviampArtistAlbumActionRequest(album, NaviampArtistAlbumCommand.Select),
                                    )
                                },
                                modifier = when {
                                    album.id == restoreAlbumId -> Modifier.focusRequester(returningAlbumFocus)
                                        .then(if (sectionIndex == 0 && index == 0) Modifier.focusRequester(firstAlbumFocusRequester) else Modifier)
                                    sectionIndex == 0 && index == 0 -> Modifier.focusRequester(firstAlbumFocusRequester)
                                    else -> Modifier
                                },
                            ) { focused ->
                                NaviampCoverArt(
                                    album.coverArtUrl,
                                    colors,
                                    TelevisionDetailAlbumCardWidth,
                                    12.dp,
                                    Modifier.televisionMediaArtworkFocusEffect(
                                        focused,
                                        colors,
                                        RoundedCornerShape(resolvedMediaArtworkCornerRadius(SharedMediaItemKind.Album, TelevisionDetailAlbumCardWidth, 12.dp)),
                                    ),
                                    mediaKind = SharedMediaItemKind.Album,
                                )
                                TelevisionCardLabels(
                                    album.title,
                                    televisionAlbumSubtitle(album, showAlbumYear),
                                    colors,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(restoreAlbumId, albumSections) {
        if (restoreAlbumId == null) return@LaunchedEffect
        val section = albumSections.firstOrNull { section -> section.albums.any { it.id == restoreAlbumId } }
        if (section == null) {
            // The album left this artist's catalog; do not keep restoring a missing card.
            returningAlbumId = null
            return@LaunchedEffect
        }
        val rowIndex = televisionArtistDetailItemKeys(detail.artist.id, popularTracksAvailable, detail.popularTracks, albumSections)
            .indexOf(televisionArtistAlbumsRowKey(section.releaseSection))
        val visible = snapshotFlow { listState.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
        if (rowIndex >= 0 && visible.none { it.index == rowIndex }) {
            listState.scrollToItem(rowIndex)
        }
    }
}

private fun televisionArtistHeroKey(artistId: String) = "artist-hero:$artistId"

/**
 * Android TV scrolls a focused control toward a point well below the top of the list, which would
 * push the immersive logo off screen. While the hero's actions have focus, the list stays at its top;
 * everything else scrolls the way the page does.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class TelevisionArtistHeroBringIntoViewSpec(
    private val page: BringIntoViewSpec,
    private val listState: LazyListState,
    private val heroFocused: () -> Boolean,
) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        if (heroFocused() && listState.firstVisibleItemIndex == 0) {
            -listState.firstVisibleItemScrollOffset.toFloat()
        } else {
            page.calculateScrollDistance(offset, size, containerSize)
        }
}

/** Keeps the immersive hero short enough that its actions stay on a 16:9 TV screen. */
private val TelevisionArtistHeroMaxHeight = 260.dp
private const val TelevisionArtistPopularHeadingKey = "popular-tracks-heading"
private fun televisionArtistPopularTrackKey(trackId: String) = "popular:$trackId"
private fun televisionArtistAlbumsHeadingKey(section: AlbumReleaseSection) = "artist-albums-heading:$section"
private fun televisionArtistAlbumsRowKey(section: AlbumReleaseSection) = "artist-albums:$section"

/** The artist LazyColumn's item keys in order, so restoration finds rows by key rather than position. */
internal fun televisionArtistDetailItemKeys(
    artistId: String,
    popularTracksVisible: Boolean,
    popularTracks: List<SharedTrackRowUi>,
    albumSections: List<SharedAlbumSectionUi>,
): List<String> = buildList {
    add(televisionArtistHeroKey(artistId))
    if (popularTracksVisible) {
        add(TelevisionArtistPopularHeadingKey)
        popularTracks.forEach { add(televisionArtistPopularTrackKey(it.id)) }
    }
    albumSections.forEach {
        add(televisionArtistAlbumsHeadingKey(it.releaseSection))
        add(televisionArtistAlbumsRowKey(it.releaseSection))
    }
}

@Composable
internal fun TelevisionPlaylistDetail(
    screen: NaviampPlaylistDetailScreenUi,
    colors: NaviampColors,
    actions: NaviampPlaylistDetailActions,
    topNavigationFocusRequester: FocusRequester,
) {
    val detail = screen.detail
    if (detail == null) {
        TelevisionDetailLoading(
            title = screen.selectedPlaylist?.title ?: stringResource(Res.string.tv_playlist),
            status = screen.status?.resolve(),
            colors = colors,
        )
        return
    }
    val playlist = detail.playlist
    val offline = playlist.offlineAvailability
    val playableCount = offline?.availableCount ?: detail.tracks.size
    val unavailableLabel = stringResource(Res.string.offline_playlist_track_unavailable)
    val listState = rememberLazyListState()
    val firstTrackFocusRequester = remember(playlist.id) { FocusRequester() }
    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "playlist-hero:${playlist.id}") {
            TelevisionDetailHero(
                title = playlist.title,
                mediaKind = SharedMediaItemKind.Playlist,
                subtitle = "",
                metadata = offline?.let { offlineAvailabilityLabel(it) } ?: televisionTrackCountLabel(detail.tracks.size),
                coverArtUrl = playlist.coverArtUrl ?: playlist.coverArtUrls.firstOrNull(),
                colors = colors,
                topNavigationFocusRequester = topNavigationFocusRequester,
                initialActionDownFocusRequester = firstTrackFocusRequester,
                actions = listOf(
                    TelevisionHeroAction(stringResource(Res.string.transport_play), NaviampTransportIcons.Play, playableCount > 0) {
                        actions.onPlaylistAction(
                            NaviampPlaylistDetailActionRequest(
                                playlist,
                                NaviampPlaylistDetailCommand.Play(shuffle = false),
                            ),
                        )
                    },
                    TelevisionHeroAction(
                        stringResource(Res.string.transport_shuffle),
                        NaviampTransportIcons.Shuffle,
                        televisionPlaylistSupportsShuffle(playableCount),
                    ) {
                        actions.onPlaylistAction(
                            NaviampPlaylistDetailActionRequest(
                                playlist,
                                NaviampPlaylistDetailCommand.Play(shuffle = true),
                            ),
                        )
                    },
                    TelevisionHeroAction(stringResource(Res.string.mix_add_to_queue), NaviampIcons.Queue, playableCount > 0) {
                        actions.onPlaylistAction(
                            NaviampPlaylistDetailActionRequest(playlist, NaviampPlaylistDetailCommand.AddToQueue),
                        )
                    },
                ),
            )
        }
        item(key = "playlist-tracks-heading") {
            TelevisionDetailSectionHeading(stringResource(Res.string.tv_tracks), colors)
        }
        // Positions keep repeated playlist tracks distinct.
        itemsIndexed(detail.tracks, key = { index, track -> "$index:${track.id}" }) { index, track ->
            TelevisionTrackRow(
                track = track,
                leadingText = (index + 1).toString(),
                showArtwork = true,
                colors = colors,
                onAction = { action ->
                    if (!track.unavailableOffline || action == SharedTrackRowAction.Select) {
                        actions.onTrackAction(SharedTrackRowActionRequest(track, action))
                    }
                },
                modifier = if (index == 0) Modifier.focusRequester(firstTrackFocusRequester) else Modifier,
                artistContext = track.artistCredits.joinToString(", ") { it.name },
                albumContext = if (track.unavailableOffline) unavailableLabel else track.albumTitle,
            )
        }
        screen.status?.let { status ->
            item(key = "playlist-status") {
                Text(status.resolve(), color = colors.secondaryText, fontSize = 16.sp)
            }
        }
    }
    LaunchedEffect(playlist.id) {
        repeat(3) { withFrameNanos { } }
        listState.scrollToItem(0)
    }
}

internal fun televisionPlaylistSupportsShuffle(trackCount: Int): Boolean = trackCount > 1

internal fun televisionAlbumSubtitle(album: SharedMediaItemUi, showAlbumYear: Boolean): String =
    listOfNotNull(
        album.subtitle.takeIf(String::isNotBlank),
        album.releaseYear?.toString().takeIf { showAlbumYear },
    ).joinToString("  •  ")

private data class TelevisionHeroAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean,
    val action: () -> Unit,
)

@Composable
private fun TelevisionDetailHero(
    title: String,
    subtitle: String,
    metadata: String,
    coverArtUrl: String?,
    fallbackCoverArtUrl: String? = null,
    mediaKind: SharedMediaItemKind,
    colors: NaviampColors,
    actions: List<TelevisionHeroAction>,
    initialActionDownFocusRequester: FocusRequester? = null,
    topNavigationFocusRequester: FocusRequester? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            NaviampCoverArt(
                coverArtUrl,
                colors,
                TelevisionDetailHeroArtworkSize,
                resolvedMediaArtworkCornerRadius(mediaKind, TelevisionDetailHeroArtworkSize, 16.dp),
                fallbackUrl = fallbackCoverArtUrl,
                mediaKind = mediaKind,
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    title,
                    color = colors.primaryText,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        color = colors.secondaryText,
                        fontSize = 21.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (metadata.isNotBlank()) {
                    Text(metadata, color = colors.mutedText, fontSize = 16.sp)
                }
                TelevisionHeroActionRow(title, actions, colors, topNavigationFocusRequester, initialActionDownFocusRequester)
            }
        }
    }
}

/**
 * The Immersive artist page on TV: the shared full-bleed backdrop and logo or name, with the
 * release count and the TV action buttons under it. The remote's Back key replaces the on-screen one.
 */
@Composable
private fun TelevisionArtistImmersiveHero(
    modifier: Modifier = Modifier,
    detail: SharedArtistDetailUi,
    showLogo: Boolean,
    colors: NaviampColors,
    actions: List<TelevisionHeroAction>,
    topNavigationFocusRequester: FocusRequester,
    initialActionDownFocusRequester: FocusRequester,
) {
    NaviampArtistImmersiveHeader(
        colors = colors,
        title = detail.artist.title,
        artwork = detail.artwork,
        onBack = {},
        onOpenImage = {},
        modifier = modifier.bleedHorizontally(TelevisionContentHorizontalPadding),
        showLogo = showLogo,
        heroMaxHeight = TelevisionArtistHeroMaxHeight,
        nameInset = TelevisionContentHorizontalPadding,
        contentInset = TelevisionContentHorizontalPadding,
        showBackButton = false,
    ) {
        Text(televisionReleaseCountLabel(detail.albums.size), color = colors.secondaryText, fontSize = 16.sp)
        Spacer(Modifier.height(6.dp))
        TelevisionHeroActionRow(detail.artist.title, actions, colors, topNavigationFocusRequester, initialActionDownFocusRequester)
    }
}

@Composable
private fun TelevisionHeroActionRow(
    title: String,
    actions: List<TelevisionHeroAction>,
    colors: NaviampColors,
    topNavigationFocusRequester: FocusRequester?,
    initialActionDownFocusRequester: FocusRequester?,
) {
    val initialActionFocusRequester = remember(title) { FocusRequester() }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        actions.forEachIndexed { index, action ->
            TelevisionDetailActionButton(
                action,
                colors,
                modifier = if (index == 0) {
                    Modifier
                        .focusRequester(initialActionFocusRequester)
                        .onPreviewKeyEvent { event ->
                            if (
                                event.type == KeyEventType.KeyDown &&
                                event.key == Key.DirectionUp &&
                                topNavigationFocusRequester != null
                            ) {
                                topNavigationFocusRequester.requestFocus()
                                true
                            } else if (
                                event.type == KeyEventType.KeyDown &&
                                event.key == Key.DirectionDown &&
                                initialActionDownFocusRequester != null
                            ) {
                                initialActionDownFocusRequester.requestFocus()
                                true
                            } else {
                                false
                            }
                        }
                } else {
                    Modifier
                },
            )
        }
    }
    LaunchedEffect(title) {
        withFrameNanos { }
        initialActionFocusRequester.requestFocus()
    }
}

@Composable
private fun TelevisionDetailActionButton(
    action: TelevisionHeroAction,
    colors: NaviampColors,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Button(
        onClick = action.action,
        enabled = action.enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.controlSurface,
            contentColor = colors.primaryText,
        ),
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .televisionFocusEffect(focused, colors, shape),
    ) {
        Icon(action.icon, contentDescription = null, modifier = Modifier.size(23.dp))
        Spacer(Modifier.width(8.dp))
        Text(action.label, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun TelevisionTrackRow(
    track: SharedTrackRowUi,
    leadingText: String,
    showArtwork: Boolean,
    colors: NaviampColors,
    onAction: (SharedTrackRowAction) -> Unit,
    modifier: Modifier = Modifier,
    artistContext: String? = null,
    albumContext: String? = null,
) {
    val rowFocusRequester = remember(track.id) { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var actionsOpen by remember(track.id) { mutableStateOf(false) }
    var restoreRowFocus by remember(track.id) { mutableStateOf(false) }
    val closeActions = {
        actionsOpen = false
        restoreRowFocus = true
    }
    LaunchedEffect(restoreRowFocus) {
        if (restoreRowFocus) {
            withFrameNanos { }
            rowFocusRequester.requestFocus()
            restoreRowFocus = false
        }
    }
    val shape = RoundedCornerShape(10.dp)
    Button(
        onClick = { onAction(SharedTrackRowAction.Select) },
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (focused) colors.accent.copy(alpha = 0.18f) else colors.controlSurface.copy(alpha = 0.58f),
            contentColor = colors.primaryText,
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(rowFocusRequester)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                    actionsOpen = true
                    true
                } else {
                    false
                }
            }
            .onFocusChanged { focused = it.isFocused }
            .televisionFocusEffect(focused, colors, shape),
    ) {
        Text(
            leadingText,
            color = colors.mutedText,
            fontSize = 16.sp,
            modifier = Modifier.width(34.dp),
        )
        if (showArtwork) {
            NaviampCoverArt(track.coverArtUrl, colors, 52.dp, 7.dp, mediaKind = SharedMediaItemKind.Track)
            Spacer(Modifier.width(14.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.weight(1f)) {
            Text(
                naviampMediaText(track.title),
                color = colors.primaryText,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (track.subtitle.isNotBlank()) {
                Text(
                    naviampMediaText(track.subtitle),
                    color = colors.secondaryText,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (track.meta.isNotBlank()) {
            Text(naviampMediaText(track.meta), color = colors.mutedText, fontSize = 14.sp, modifier = Modifier.padding(start = 14.dp))
        }
        if (track.durationLabel.isNotBlank()) {
            Text(
                track.durationLabel,
                color = colors.secondaryText,
                fontSize = 15.sp,
                modifier = Modifier.padding(start = 18.dp),
            )
        }
        Text(
            stringResource(Res.string.tv_track_actions_hint),
            color = colors.mutedText,
            fontSize = 13.sp,
            modifier = Modifier.padding(start = 18.dp),
        )
    }
    if (actionsOpen) {
        TelevisionTrackActionsDialog(
            track = track,
            artistContext = artistContext,
            albumContext = albumContext,
            colors = colors,
            onDismiss = closeActions,
            onAction = { action ->
                onAction(action)
                closeActions()
            },
        )
    }
}

@Composable
private fun TelevisionTrackActionsDialog(
    track: SharedTrackRowUi,
    artistContext: String?,
    albumContext: String?,
    colors: NaviampColors,
    onDismiss: () -> Unit,
    onAction: (SharedTrackRowAction) -> Unit,
) {
    val firstActionFocusRequester = remember { FocusRequester() }
    NaviampPopupPresence()
    NaviampDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.68f))) {
            Column(
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .background(colors.controlSurface, RoundedCornerShape(18.dp))
                    .padding(28.dp),
            ) {
                Text(
                    stringResource(Res.string.tv_track_actions_title),
                    color = colors.primaryText,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                televisionTrackActionContextLines(track, artistContext, albumContext).forEach { (label, value) ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(label), color = colors.mutedText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(
                            value,
                            color = colors.primaryText,
                            fontSize = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(stringResource(Res.string.tv_choose_action), color = colors.secondaryText, fontSize = 17.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                    televisionTrackSecondaryActions().forEachIndexed { index, action ->
                        TelevisionTextButton(
                            label = stringResource(when (action) {
                                SharedTrackRowAction.PlayNext -> Res.string.action_play_after_current_group
                                SharedTrackRowAction.AddToQueue -> Res.string.mix_add_to_queue
                                else -> Res.string.tv_start_radio
                            }),
                            colors = colors,
                            onClick = { onAction(action) },
                            modifier = Modifier
                                .weight(1f)
                                .then(if (index == 0) Modifier.focusRequester(firstActionFocusRequester) else Modifier),
                        )
                    }
                }
                Text(stringResource(Res.string.tv_back_closes_panel), color = colors.mutedText, fontSize = 14.sp)
            }
        }
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        firstActionFocusRequester.requestFocus()
    }
}

internal fun televisionTrackActionContextLines(
    track: SharedTrackRowUi,
    artistContext: String? = null,
    albumContext: String? = null,
): List<Pair<org.jetbrains.compose.resources.StringResource, String>> = buildList {
    val artists = artistContext?.takeIf(String::isNotBlank)
        ?: track.artistCredits.joinToString(", ") { it.name }.takeIf(String::isNotBlank)
    val album = albumContext?.takeIf(String::isNotBlank) ?: track.albumTitle?.takeIf(String::isNotBlank)
    artists?.let { add(Res.string.tv_track_artist_label to it) }
    album?.let { add(Res.string.tv_track_album_label to it) }
    add(Res.string.tv_track_title_label to track.title)
}

internal fun televisionTrackSecondaryActions(): List<SharedTrackRowAction> = listOf(
    SharedTrackRowAction.PlayNext,
    SharedTrackRowAction.AddToQueue,
    SharedTrackRowAction.StartRadio,
)

@Composable
internal fun televisionTrackCountLabel(count: Int): String = pluralStringResource(Res.plurals.tv_track_count, count, count)

@Composable
internal fun televisionReleaseCountLabel(count: Int): String = pluralStringResource(Res.plurals.tv_release_count, count, count)

@Composable
private fun TelevisionDetailSectionHeading(title: String, colors: NaviampColors) {
    Text(title, color = colors.primaryText, fontSize = 24.sp, fontWeight = FontWeight.Black)
}

@Composable
private fun TelevisionDetailLoading(
    title: String,
    status: String?,
    colors: NaviampColors,
) {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.fillMaxSize()) {
        Text(title, color = colors.primaryText, fontSize = 34.sp, fontWeight = FontWeight.Black)
        Text(status ?: stringResource(Res.string.tv_loading), color = colors.secondaryText, fontSize = 19.sp)
    }
}

private val TelevisionDetailHeroArtworkSize = 176.dp
private val TelevisionDetailAlbumCardWidth = 150.dp
private val TelevisionDetailFocusedItemOverflow = 12.dp
