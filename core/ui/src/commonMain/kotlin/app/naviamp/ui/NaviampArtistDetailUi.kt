package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.ui.generated.resources.download_keep_collection
import app.naviamp.ui.generated.resources.download_stop_keeping_collection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import app.naviamp.domain.settings.ConnectionFormHeader
import app.naviamp.domain.settings.ConnectionFormMusicFolder
import app.naviamp.domain.settings.ConnectionFormSecondaryUrl
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.DefaultSingleColorHex
import app.naviamp.domain.settings.toggleSelectedMusicFolderId
import app.naviamp.domain.media.AlbumReleaseSection
import app.naviamp.ui.generated.resources.discovery_find_in_aurral
import app.naviamp.ui.generated.resources.Res
import org.jetbrains.compose.resources.pluralStringResource
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun albumReleaseSectionLabel(section: AlbumReleaseSection): String = when (section) {
    AlbumReleaseSection.Albums -> stringResource(Res.string.artist_releases_albums)
    AlbumReleaseSection.Eps -> stringResource(Res.string.artist_releases_eps)
    AlbumReleaseSection.Singles -> stringResource(Res.string.artist_releases_singles)
    AlbumReleaseSection.Mixtapes -> stringResource(Res.string.artist_releases_mixtapes)
    AlbumReleaseSection.Live -> stringResource(Res.string.artist_releases_live)
    AlbumReleaseSection.Compilations -> stringResource(Res.string.artist_releases_compilations)
    AlbumReleaseSection.Remixes -> stringResource(Res.string.artist_releases_remixes)
    AlbumReleaseSection.Soundtracks -> stringResource(Res.string.artist_releases_soundtracks)
    AlbumReleaseSection.Other -> stringResource(Res.string.artist_releases_other)
}

@Composable
fun NaviampArtistDetailContent(
    colors: NaviampColors,
    screen: NaviampArtistDetailScreenUi,
    keptDownloaded: Boolean = false,
    albumCollectionLayout: AlbumCollectionLayout,
    albumSortOrder: AlbumSortOrder,
    groupAlbumsByReleaseType: Boolean,
    actions: NaviampArtistDetailActions,
    playlistChoices: List<NaviampPlaylistChoiceUi> = emptyList(),
    playlistActionStatus: String? = null,
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
    appearanceState: NaviampArtistAppearanceState = rememberNaviampArtistAppearanceState(screen.detail?.artist?.id),
    artistPlaylistLayout: AlbumCollectionLayout = AlbumCollectionLayout.List,
    artistAppearanceAlbumLayout: AlbumCollectionLayout = AlbumCollectionLayout.List,
    artistPage: ArtistPageDisplaySettings = ArtistPageDisplaySettings(),
) {
    val detail = screen.detail
    if (detail == null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            IconButton(onClick = actions.onBack, modifier = Modifier.size(36.dp)) {
                Icon(NaviampIcons.Back, contentDescription = stringResource(Res.string.common_back), tint = colors.primaryText)
            }
            Text(
                screen.selectedArtist?.title ?: stringResource(Res.string.tv_artist),
                color = colors.primaryText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            screen.status?.let { Text(it.resolve(), color = colors.secondaryText) }
        }
        return
    }
    ArtistDetailContent(
        colors = colors,
        detail = detail,
        albumCollectionLayout = albumCollectionLayout,
        artistPlaylistLayout = artistPlaylistLayout,
        artistAppearanceAlbumLayout = artistAppearanceAlbumLayout,
        albumSortOrder = albumSortOrder,
        groupAlbumsByReleaseType = groupAlbumsByReleaseType,
        onBack = actions.onBack,
        onArtistRadio = {
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(detail.artist, NaviampArtistDetailCommand.StartRadio),
            )
        },
        onKeepDownloaded = { actions.onKeepDownloaded(detail.artist) },
        keptDownloaded = keptDownloaded,
        onArtistPlay = { albums ->
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(
                    detail.artist,
                    NaviampArtistDetailCommand.PlayCatalog(albums, shuffle = false),
                ),
            )
        },
        onArtistShuffle = { albums ->
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(
                    detail.artist,
                    NaviampArtistDetailCommand.PlayCatalog(albums, shuffle = true),
                ),
            )
        },
        onArtistAddToQueue = {
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(detail.artist, NaviampArtistDetailCommand.AddToQueue),
            )
        },
        onArtistAddToPlaylist = { playlist ->
            playlist?.let {
                actions.onArtistAction(
                    NaviampArtistDetailActionRequest(
                        detail.artist,
                        NaviampArtistDetailCommand.AddToPlaylist(it),
                    ),
                )
            }
        },
        onArtistCreatePlaylistAndAdd = { name ->
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(
                    detail.artist,
                    NaviampArtistDetailCommand.CreatePlaylistAndAdd(name),
                ),
            )
        },
        onArtistFavoriteToggled = {
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(detail.artist, NaviampArtistDetailCommand.ToggleFavorite),
            )
        },
        onPopularPlay = {
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(detail.artist, NaviampArtistDetailCommand.PlayPopular),
            )
        },
        onPopularRadio = {
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(detail.artist, NaviampArtistDetailCommand.StartPopularRadio),
            )
        },
        onPopularAddToQueue = {
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(detail.artist, NaviampArtistDetailCommand.AddPopularToQueue),
            )
        },
        onPopularTrackAction = actions.onPopularTrackAction,
        onFindInAurral = detail.aurralSourceId?.let { source -> { actions.onFindInAurral(source, detail.artist.id) } },
        onFindSimilarArtists = {
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(detail.artist, NaviampArtistDetailCommand.FindSimilar),
            )
        },
        onSimilarArtistSelected = { similarArtist ->
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(
                    detail.artist,
                    NaviampArtistDetailCommand.SelectSimilar(similarArtist),
                ),
            )
        },
        onSimilarArtistExternalSelected = { url ->
            actions.onArtistAction(
                NaviampArtistDetailActionRequest(
                    detail.artist,
                    NaviampArtistDetailCommand.OpenSimilarExternal(url),
                ),
            )
        },
        onAlbumSelected = { album ->
            actions.onAlbumAction(
                NaviampArtistAlbumActionRequest(album, NaviampArtistAlbumCommand.Select),
            )
        },
        onAlbumFavoriteToggled = { album ->
            actions.onAlbumAction(
                NaviampArtistAlbumActionRequest(album, NaviampArtistAlbumCommand.ToggleFavorite),
            )
        },
        onAlbumAction = actions.onAlbumAction,
        onPlaylistSelected = actions.onPlaylistSelected,
        onPlaylistsRefresh = { actions.onPlaylistsRefresh(detail.artist.id) },
        playlistChoices = playlistChoices,
        playlistActionStatus = playlistActionStatus,
        scrollState = scrollState,
        appearanceState = appearanceState,
        artistPage = artistPage,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistDetailContent(
    colors: NaviampColors,
    detail: SharedArtistDetailUi,
    albumCollectionLayout: AlbumCollectionLayout,
    artistPlaylistLayout: AlbumCollectionLayout,
    artistAppearanceAlbumLayout: AlbumCollectionLayout,
    albumSortOrder: AlbumSortOrder,
    groupAlbumsByReleaseType: Boolean,
    onBack: () -> Unit,
    onArtistRadio: () -> Unit,
    onKeepDownloaded: () -> Unit,
    keptDownloaded: Boolean,
    onArtistPlay: (List<SharedMediaItemUi>) -> Unit,
    onArtistShuffle: (List<SharedMediaItemUi>) -> Unit,
    onArtistAddToQueue: () -> Unit,
    onArtistAddToPlaylist: (NaviampPlaylistChoiceUi?) -> Unit,
    onArtistCreatePlaylistAndAdd: (String) -> Unit,
    onArtistFavoriteToggled: () -> Unit,
    onPopularPlay: () -> Unit,
    onPopularRadio: () -> Unit,
    onPopularAddToQueue: () -> Unit,
    onPopularTrackAction: (SharedTrackRowActionRequest) -> Unit,
    onFindInAurral: (() -> Unit)? = null,
    onFindSimilarArtists: () -> Unit,
    onSimilarArtistSelected: (SharedSimilarArtistUi) -> Unit,
    onSimilarArtistExternalSelected: (String) -> Unit,
    onAlbumSelected: (SharedMediaItemUi) -> Unit,
    onAlbumFavoriteToggled: (SharedMediaItemUi) -> Unit,
    onAlbumAction: (NaviampArtistAlbumActionRequest) -> Unit,
    onPlaylistSelected: (SharedMediaItemUi) -> Unit,
    onPlaylistsRefresh: () -> Unit,
    playlistChoices: List<NaviampPlaylistChoiceUi>,
    playlistActionStatus: String?,
    scrollState: androidx.compose.foundation.ScrollState,
    appearanceState: NaviampArtistAppearanceState,
    artistPage: ArtistPageDisplaySettings,
) {
    var addArtistToPlaylistOpen by remember(detail.artist.id) { mutableStateOf(false) }
    var albumForPlaylist by remember(detail.artist.id) { mutableStateOf<SharedMediaItemUi?>(null) }
    var artistImageOpen by remember(detail.artist.id) { mutableStateOf(false) }
    val similarArtistsVisible = detail.similarArtistsExpanded
    val visibleAlbumSections = detail.albumSectionsForDisplay(
        groupByReleaseType = groupAlbumsByReleaseType,
        sortOrder = albumSortOrder,
    )
    val displayedAlbums = visibleAlbumSections.flatMap { section -> section.albums }
    val labelText = rememberNaviampLabelText()
    val albumMenuItems: (SharedMediaItemUi) -> List<NaviampRowMenuItem> = { album ->
        albumRowActions(
            canStartRadio = true,
            canDownload = true,
            canAddToQueue = true,
            canAddToPlaylist = true,
            canFavorite = false,
            favoriteActive = album.favoriteActive,
        ).mapNotNull { action ->
            val command = action.action.albumMediaCommandOrNull()
            when {
                action.action == NaviampAction.AddToPlaylist -> NaviampRowMenuItem(
                    labelText(action.label),
                    action.icon,
                    { albumForPlaylist = album },
                    action.enabled,
                )
                command != null -> {
                NaviampRowMenuItem(
                    labelText(action.label),
                    action.icon,
                    { onAlbumAction(NaviampArtistAlbumActionRequest(album, command)) },
                    action.enabled,
                )
                }
                else -> null
            }
        }
    }

    val artistActions = listOfNotNull(
        NaviampDetailAction(stringResource(Res.string.misc2_play_artist_catalog), NaviampTransportIcons.Play, { onArtistPlay(displayedAlbums) }, displayedAlbums.isNotEmpty()),
        NaviampDetailAction(stringResource(Res.string.misc2_start_artist_radio), NaviampTransportIcons.Radio, onArtistRadio, detail.albums.isNotEmpty()),
        NaviampDetailAction(
            stringResource(if (keptDownloaded) Res.string.download_stop_keeping_collection else Res.string.download_keep_collection),
            NaviampIcons.Downloads, onKeepDownloaded, detail.albums.isNotEmpty() || keptDownloaded,
            selected = keptDownloaded,
        ),
        NaviampDetailAction(
            stringResource(if (detail.artist.favoriteActive) Res.string.action_remove_artist_favorite else Res.string.action_favorite_artist),
            if (detail.artist.favoriteActive) NaviampTransportIcons.HeartFilled else NaviampTransportIcons.Heart,
            onArtistFavoriteToggled,
            detail.artist.canFavorite,
            selected = detail.artist.favoriteActive,
        ),
        NaviampDetailAction(
            stringResource(if (similarArtistsVisible) Res.string.misc2_hide_similar_artists else Res.string.misc2_find_similar_artists),
            NaviampIcons.Artist,
            onFindSimilarArtists,
            selected = similarArtistsVisible,
        ),
        NaviampDetailAction(stringResource(Res.string.misc2_add_artist_to_queue), NaviampIcons.Queue, onArtistAddToQueue, detail.albums.isNotEmpty()),
        NaviampDetailAction(stringResource(Res.string.misc2_add_artist_to_playlist), NaviampIcons.Playlist, { addArtistToPlaylistOpen = true }, detail.albums.isNotEmpty()),
        NaviampDetailAction(stringResource(Res.string.misc2_shuffle_artist_catalog), NaviampTransportIcons.Shuffle, { onArtistShuffle(displayedAlbums) }, displayedAlbums.isNotEmpty()),
        onFindInAurral?.let { NaviampDetailAction(stringResource(Res.string.discovery_find_in_aurral), NaviampIcons.Search, it) },
    )
    val immersive = artistPage.style == ArtistPageStyle.Immersive
    var immersiveImageOpen by remember(detail.artist.id) { mutableStateOf(false) }
    // The backdrop candidate that actually decoded: it drives enlargement and the page tint, so a
    // failed primary never leaves a tappable placeholder or a tint from an image that isn't shown.
    var displayedBackdropUrl by remember(detail.artwork.backdropUrl, detail.artwork.backdropFallbackUrl) {
        mutableStateOf<String?>(null)
    }
    val immersiveTint = immersiveArtistTint(colors, displayedBackdropUrl.takeIf { immersive })

    Column(modifier = Modifier.fillMaxSize().then(if (immersive) Modifier.bleedTop(ArtistHeroBleed) else Modifier)) {
        if (!immersive) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            NaviampTooltip(stringResource(Res.string.common_back), colors) {
                IconButton(onClick = onBack, modifier = Modifier.size(32.dp)) {
                    Icon(
                        NaviampIcons.Back,
                        contentDescription = stringResource(Res.string.common_back),
                        tint = colors.primaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Text(
                naviampMediaText(detail.artist.title),
                color = colors.primaryText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            val imageAction = stringResource(Res.string.artwork_view_full_size)
            Box(
                modifier = Modifier.clickable(
                    enabled = detail.artist.coverArtUrl != null || detail.artist.fallbackCoverArtUrl != null,
                    role = androidx.compose.ui.semantics.Role.Button,
                    onClickLabel = imageAction,
                    onClick = { artistImageOpen = true },
                ).semantics { contentDescription = imageAction },
            ) {
                NaviampCoverArt(
                    detail.artist.coverArtUrl,
                    colors,
                    96.dp,
                    48.dp,
                    fallbackUrl = detail.artist.fallbackCoverArtUrl,
                    mediaKind = SharedMediaItemKind.Artist,
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    naviampMediaText(detail.artist.title),
                    color = colors.primaryText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    pluralStringResource(Res.plurals.tv_release_count, detail.albums.size, detail.albums.size),
                    color = colors.secondaryText,
                    fontSize = 13.sp,
                )
                NaviampResponsiveActionRow(
                    colors = colors,
                    actions = artistActions,
                )
            }
        }
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .weight(1f)
                .drawWithCache {
                    // Static: drawn in the viewport, so it does not move with scrolling. It bleeds
                    // past the column padding like the hero so it has no edges inside the screen.
                    val bleed = ArtistHeroBleed.toPx()
                    val height = minOf(size.height, ImmersiveTintHeight.toPx())
                    val brush = immersiveTint?.let { Brush.verticalGradient(listOf(it, Color.Transparent), endY = height) }
                    onDrawBehind {
                        brush?.let { drawRect(it, topLeft = Offset(-bleed, 0f), size = Size(size.width + 2 * bleed, height)) }
                    }
                }
                .verticalScroll(scrollState),
        ) {
            if (immersive) {
                NaviampArtistImmersiveHeader(
                    colors = colors,
                    title = detail.artist.title,
                    artwork = detail.artwork,
                    onBack = onBack,
                    onOpenImage = { immersiveImageOpen = true },
                    modifier = Modifier.bleedHorizontally(ArtistHeroBleed),
                    showLogo = artistPage.showArtistLogos,
                    displayedBackdropUrl = displayedBackdropUrl,
                    onBackdropLoaded = { displayedBackdropUrl = it },
                ) {
                    Text(
                        pluralStringResource(Res.plurals.tv_release_count, detail.albums.size, detail.albums.size),
                        color = colors.secondaryText,
                        fontSize = 13.sp,
                    )
                    NaviampResponsiveActionRow(colors = colors, actions = artistActions)
                    NaviampProviderDescription(detail.biography, detail.artist.id, colors)
                }
            } else {
                NaviampProviderDescription(detail.biography, detail.artist.id, colors)
            }
            if (similarArtistsVisible) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(Res.string.discovery_similar_artists).uppercase(),
                        color = colors.primaryText,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                    )
                    MiniPlayerIconButton(colors, true, NaviampIcons.Artist, stringResource(Res.string.misc2_hide_similar_artists), onFindSimilarArtists)
                }
                detail.similarArtistsStatus?.let {
                    Text(it.resolve(), color = colors.secondaryText, fontSize = 11.sp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    detail.similarArtists.forEach { artist ->
                        SimilarArtistRow(
                            artist = artist,
                            colors = colors,
                            onSimilarArtistSelected = onSimilarArtistSelected,
                            onSimilarArtistExternalSelected = onSimilarArtistExternalSelected,
                        )
                    }
                }
            }
            if (detail.popularTracksVisible && (detail.popularTracks.isNotEmpty() || detail.popularTracksStatus != null)) {
                Text(
                    stringResource(Res.string.artist_top_tracks).uppercase(),
                    color = colors.primaryText,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (detail.popularTracks.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            MiniPlayerIconButton(colors, true, NaviampTransportIcons.Play, stringResource(Res.string.misc2_play_popular_tracks), onPopularPlay)
                            MiniPlayerIconButton(colors, true, NaviampTransportIcons.Radio, stringResource(Res.string.misc2_start_popular_tracks_radio), onPopularRadio)
                            MiniPlayerIconButton(colors, true, NaviampIcons.Queue, stringResource(Res.string.misc2_add_popular_tracks_to_queue), onPopularAddToQueue)
                        }
                    }
                    detail.popularTracksStatus?.let { status ->
                        Text(status.resolve(), color = colors.secondaryText, fontSize = 11.sp)
                    }
                    detail.popularTracks.forEach { track ->
                        TrackRow(
                            track,
                            colors,
                            onTrackAction = onPopularTrackAction,
                            canSelect = true,
                            canStartRadio = false,
                            canAddToQueue = true,
                            canDownload = true,
                            canAddToPlaylist = true,
                        )
                    }
                }
            }
            Text(
                stringResource(Res.string.artist_discography).uppercase(),
                color = colors.primaryText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
            if (detail.albums.isEmpty()) {
                Text(stringResource(Res.string.artist_no_primary_releases), color = colors.secondaryText, fontSize = 13.sp)
            } else {
                visibleAlbumSections.forEach { section ->
                    Text(
                        albumReleaseSectionLabel(section.releaseSection).uppercase(),
                        color = colors.primaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (albumCollectionLayout == AlbumCollectionLayout.Grid) {
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val tileSize = artistAlbumGridTileSize(maxWidth)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(ArtistAlbumGridSpacing),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                section.albums.forEach { album ->
                                    SharedAlbumGridTile(
                                        item = album,
                                        colors = colors,
                                        onClick = { onAlbumSelected(album) },
                                        menuItems = albumMenuItems(album),
                                        onFavoriteToggled = { selected ->
                                            onAlbumAction(
                                                NaviampArtistAlbumActionRequest(
                                                    selected,
                                                    NaviampArtistAlbumCommand.ToggleFavorite,
                                                ),
                                            )
                                        },
                                        tileSize = tileSize,
                                    )
                                }
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            section.albums.forEach { album ->
                                SharedMediaRow(
                                    item = album,
                                    mediaKind = SharedMediaItemKind.Album,
                                    colors = colors,
                                    onClick = { onAlbumSelected(album) },
                                    menuItems = albumMenuItems(album),
                                    onFavoriteToggled = onAlbumFavoriteToggled,
                                )
                            }
                        }
                    }
                }
            }
            if (detail.playlistsVisible) {
                ArtistPlaylistsSection(detail.playlists, colors, onPlaylistSelected, onPlaylistsRefresh, artistPlaylistLayout)
            }
            if (detail.appearanceLoadFailed) {
                Text(stringResource(Res.string.artist_appearances_failed), color = colors.secondaryText)
            }
            if (detail.appearancesTruncated) {
                Text(stringResource(Res.string.artist_appearances_truncated), color = colors.secondaryText)
            }
            if (detail.appearanceAlbums.isNotEmpty() || detail.appearanceTracks.isNotEmpty()) {
                val visibleAppearances = appearanceState.visibleCount
                Text(
                    stringResource(Res.string.artist_appears_on).uppercase(),
                    color = colors.primaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (detail.appearanceAlbums.isNotEmpty()) {
                        Text(
                            stringResource(Res.string.artist_appearance_albums).uppercase(),
                            color = colors.secondaryText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("artist_appearance_albums_heading"),
                        )
                        ArtistSectionMediaCollection(
                            items = detail.appearanceAlbums.take(visibleAppearances),
                            layout = artistAppearanceAlbumLayout,
                            mediaKind = SharedMediaItemKind.Album,
                            colors = colors,
                            onSelected = onAlbumSelected,
                            menuItems = albumMenuItems,
                            onFavoriteToggled = onAlbumFavoriteToggled,
                            modifier = Modifier.testTag("artist_appearance_albums"),
                        )
                    }
                    if (detail.appearanceTracks.isNotEmpty()) {
                        Text(
                            stringResource(Res.string.artist_appearance_tracks).uppercase(),
                            color = colors.secondaryText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("artist_appearance_tracks_heading"),
                        )
                        detail.appearanceTracks.take(visibleAppearances).forEach { track ->
                            TrackRow(
                                track,
                                colors,
                                onTrackAction = onPopularTrackAction,
                                canSelect = true,
                                canStartRadio = true,
                                canAddToQueue = true,
                                canDownload = true,
                                canAddToPlaylist = true,
                                horizontalPadding = 8.dp,
                            )
                        }
                    }
                    if (detail.appearanceTracks.size > visibleAppearances || detail.appearanceAlbums.size > visibleAppearances) {
                        TextButton(onClick = appearanceState::showMore) {
                            Text(stringResource(Res.string.artist_appearances_load_more))
                        }
                    }
                }
            }
        }
    }

    if (addArtistToPlaylistOpen) {
        AddToPlaylistDialog(
            title = detail.artist.title,
            colors = colors,
            playlists = playlistChoices,
            status = playlistActionStatus,
            onDismissRequest = { addArtistToPlaylistOpen = false },
            onAddToExisting = { playlist ->
                addArtistToPlaylistOpen = false
                onArtistAddToPlaylist(playlist)
            },
            onCreateAndAdd = { name ->
                addArtistToPlaylistOpen = false
                onArtistCreatePlaylistAndAdd(name)
            },
        )
    }

    albumForPlaylist?.let { album ->
        AddToPlaylistDialog(
            title = album.title,
            colors = colors,
            playlists = playlistChoices,
            status = playlistActionStatus,
            onDismissRequest = { albumForPlaylist = null },
            onAddToExisting = { playlist ->
                albumForPlaylist = null
                onAlbumAction(
                    NaviampArtistAlbumActionRequest(
                        album,
                        NaviampArtistAlbumCommand.AddToPlaylist(playlist),
                    ),
                )
            },
            onCreateAndAdd = { name ->
                albumForPlaylist = null
                onAlbumAction(
                    NaviampArtistAlbumActionRequest(
                        album,
                        NaviampArtistAlbumCommand.CreatePlaylistAndAdd(name),
                    ),
                )
            },
        )
    }

    if (artistImageOpen) {
        ExpandedMediaImageDialog(
            imageUrl = detail.artist.coverArtUrl,
            fallbackImageUrl = detail.artist.fallbackCoverArtUrl,
            colors = colors,
            onDismissRequest = { artistImageOpen = false },
        )
    }
    if (immersiveImageOpen) {
        ExpandedMediaImageDialog(
            imageUrl = displayedBackdropUrl,
            fallbackImageUrl = null,
            colors = colors,
            onDismissRequest = { immersiveImageOpen = false },
            fillWindow = true,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArtistSectionMediaCollection(
    items: List<SharedMediaItemUi>,
    layout: AlbumCollectionLayout,
    mediaKind: SharedMediaItemKind,
    colors: NaviampColors,
    onSelected: (SharedMediaItemUi) -> Unit,
    menuItems: (SharedMediaItemUi) -> List<NaviampRowMenuItem> = { emptyList() },
    onFavoriteToggled: ((SharedMediaItemUi) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth()) {
        if (layout == AlbumCollectionLayout.Grid) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val tileSize = artistAlbumGridTileSize(maxWidth)
                FlowRow(
                    modifier = Modifier.fillMaxWidth().testTag("artist_section_grid"),
                    horizontalArrangement = Arrangement.spacedBy(ArtistAlbumGridSpacing),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items.forEach { item ->
                        SharedMediaGridTile(item = item, mediaKind = mediaKind, colors = colors,
                            onClick = { onSelected(item) }, menuItems = menuItems(item),
                            onFavoriteToggled = onFavoriteToggled, tileSize = tileSize,
                            modifier = Modifier.testTag("artist_section_item:${item.id}"))
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().testTag("artist_section_list"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items.forEach { item ->
                    SharedMediaRow(item = item, mediaKind = mediaKind, colors = colors,
                        onClick = { onSelected(item) }, menuItems = menuItems(item),
                        onFavoriteToggled = onFavoriteToggled,
                        modifier = Modifier.testTag("artist_section_item:${item.id}"))
                }
            }
        }
    }
}

private val ArtistAlbumGridSpacing = 6.dp
private val ArtistAlbumGridPreferredTileSize = 144.dp

internal fun artistAlbumGridTileSize(availableWidth: Dp): Dp =
    minOf(
        ArtistAlbumGridPreferredTileSize,
        ((availableWidth - ArtistAlbumGridSpacing) / 2f).coerceAtLeast(1.dp),
    )

@Composable
private fun SimilarArtistRow(
    artist: SharedSimilarArtistUi,
    colors: NaviampColors,
    onSimilarArtistSelected: (SharedSimilarArtistUi) -> Unit,
    onSimilarArtistExternalSelected: (String) -> Unit,
) {
    val opensLocalArtist = artist.localArtistId != null
    val externalUrl = artist.externalUrl
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(5.dp))
            .background(Color.Black.copy(alpha = 0.12f))
            .clickable(enabled = opensLocalArtist || externalUrl != null) {
                if (opensLocalArtist) {
                    onSimilarArtistSelected(artist)
                } else if (externalUrl != null) {
                    onSimilarArtistExternalSelected(externalUrl)
                }
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        NaviampCoverArt(artist.imageUrl, colors, 42.dp, 21.dp, mediaKind = SharedMediaItemKind.Artist)
        Column(
            verticalArrangement = Arrangement.spacedBy(1.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text(
                naviampMediaText(artist.title),
                color = colors.primaryText,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                naviampMediaText(artist.displaySubtitle()),
                color = colors.secondaryText,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!opensLocalArtist && externalUrl != null) {
            NaviampTooltip(stringResource(Res.string.misc2_view_in_browser), colors) {
                IconButton(
                    onClick = { onSimilarArtistExternalSelected(externalUrl) },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = NaviampIcons.ExternalLink,
                        contentDescription = stringResource(Res.string.misc2_view_in_browser),
                        tint = colors.secondaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else {
            Icon(
                imageVector = NaviampIcons.ChevronRight,
                contentDescription = null,
                tint = colors.secondaryText,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private val ArtistActionsExpandedMinWidth = 232.dp

private val ImmersiveTintHeight = 600.dp
private const val ImmersiveTintAlpha = 0.30f

/** The backdrop's tint for the top of the Immersive page, or null without a backdrop. */
@Composable
private fun immersiveArtistTint(colors: NaviampColors, backdropUrl: String?): Color? {
    val gradient = rememberNaviampCoverArtGradientColors(backdropUrl, colors)
    return gradient.firstOrNull()?.takeIf { backdropUrl != null }?.copy(alpha = ImmersiveTintAlpha)
}
