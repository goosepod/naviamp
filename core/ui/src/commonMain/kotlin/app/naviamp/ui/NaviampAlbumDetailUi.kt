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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import app.naviamp.domain.settings.ConnectionFormHeader
import app.naviamp.domain.settings.ConnectionFormMusicFolder
import app.naviamp.domain.settings.ConnectionFormSecondaryUrl
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.DefaultSingleColorHex
import app.naviamp.domain.settings.toggleSelectedMusicFolderId
import app.naviamp.domain.settings.AlbumArtworkPreference
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import app.naviamp.ui.generated.resources.album_settings
import app.naviamp.ui.generated.resources.album_settings_description
import app.naviamp.ui.generated.resources.album_disc_number
import app.naviamp.ui.generated.resources.album_disc_number_title
import app.naviamp.ui.generated.resources.download_keep_collection
import app.naviamp.ui.generated.resources.download_stop_keeping_collection
import org.jetbrains.compose.resources.stringResource

@Composable
fun NaviampAlbumDetailContent(
    colors: NaviampColors,
    screen: NaviampAlbumDetailScreenUi,
    keptDownloaded: Boolean = false,
    actions: NaviampAlbumDetailActions,
    playlistChoices: List<NaviampPlaylistChoiceUi> = emptyList(),
    playlistActionStatus: String? = null,
    albumArtworkPreference: AlbumArtworkPreference = AlbumArtworkPreference.Inherit,
    albumPlaybackDefaults: app.naviamp.domain.playback.PlaybackProfile = app.naviamp.domain.playback.PlaybackProfile(),
) {
    val detail = screen.detail
    if (detail == null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            IconButton(onClick = actions.onBack, modifier = Modifier.size(36.dp)) {
                Icon(NaviampIcons.Back, contentDescription = stringResource(Res.string.common_back), tint = colors.primaryText)
            }
            Text(
                screen.selectedAlbum?.title ?: stringResource(Res.string.tv_album),
                color = colors.primaryText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            screen.status?.let { Text(it.resolve(), color = colors.secondaryText) }
        }
        return
    }
    AlbumDetailContent(
        colors = colors,
        detail = detail,
        albumPlaybackDefaults = albumPlaybackDefaults,
        onBack = actions.onBack,
        onPlayAlbum = {
            actions.onAlbumAction(
                NaviampAlbumDetailActionRequest(detail.album, NaviampAlbumDetailCommand.Play(false)),
            )
        },
        onShuffleAlbum = {
            actions.onAlbumAction(
                NaviampAlbumDetailActionRequest(detail.album, NaviampAlbumDetailCommand.Play(true)),
            )
        },
        onAlbumRadio = {
            actions.onAlbumAction(
                NaviampAlbumDetailActionRequest(detail.album, NaviampAlbumDetailCommand.StartRadio),
            )
        },
        onAlbumDownload = {
            actions.onAlbumAction(
                NaviampAlbumDetailActionRequest(detail.album, NaviampAlbumDetailCommand.Download),
            )
        },
        onKeepDownloaded = { actions.onKeepDownloaded(detail.album) },
        keptDownloaded = keptDownloaded,
        onAlbumAddToQueue = {
            actions.onAlbumAction(
                NaviampAlbumDetailActionRequest(detail.album, NaviampAlbumDetailCommand.AddToQueue),
            )
        },
        onAlbumAddToPlaylist = { playlist ->
            playlist?.let {
                actions.onAlbumAction(
                    NaviampAlbumDetailActionRequest(detail.album, NaviampAlbumDetailCommand.AddToPlaylist(it)),
                )
            }
        },
        onAlbumCreatePlaylistAndAdd = { name ->
            actions.onAlbumAction(
                NaviampAlbumDetailActionRequest(
                    detail.album,
                    NaviampAlbumDetailCommand.CreatePlaylistAndAdd(name),
                ),
            )
        },
        onAlbumFavoriteToggled = {
            actions.onAlbumAction(
                NaviampAlbumDetailActionRequest(detail.album, NaviampAlbumDetailCommand.ToggleFavorite),
            )
        },
        playbackProfile = screen.playbackProfile,
        playbackProfileStatus = screen.playbackProfileStatus?.resolve(),
        onPlaybackProfileSaved = { profile ->
            actions.onAlbumAction(
                NaviampAlbumDetailActionRequest(
                    detail.album,
                    NaviampAlbumDetailCommand.SavePlaybackProfile(profile),
                ),
            )
        },
        albumArtworkPreference = albumArtworkPreference,
        onArtworkPreferenceSaved = { preference ->
            actions.onAlbumAction(
                NaviampAlbumDetailActionRequest(
                    detail.album,
                    NaviampAlbumDetailCommand.SaveArtworkPreference(preference),
                ),
            )
        },
        onArtistSelected = actions.onArtistSelected,
        onTrackAction = actions.onTrackAction,
        playlistChoices = playlistChoices,
        playlistActionStatus = playlistActionStatus,
        downloadStatus = screen.downloadStatus?.resolve(),
    )
}

@Composable
private fun AlbumDetailContent(
    colors: NaviampColors,
    detail: SharedAlbumDetailUi,
    onBack: () -> Unit,
    onPlayAlbum: () -> Unit,
    onShuffleAlbum: () -> Unit,
    onAlbumRadio: () -> Unit,
    onAlbumDownload: () -> Unit,
    onKeepDownloaded: () -> Unit,
    keptDownloaded: Boolean,
    onAlbumAddToQueue: () -> Unit,
    onAlbumAddToPlaylist: (NaviampPlaylistChoiceUi?) -> Unit,
    onAlbumCreatePlaylistAndAdd: (String) -> Unit,
    onAlbumFavoriteToggled: () -> Unit,
    playbackProfile: app.naviamp.domain.playback.PlaybackProfile,
    playbackProfileStatus: String?,
    onPlaybackProfileSaved: (app.naviamp.domain.playback.PlaybackProfile) -> Unit,
    albumArtworkPreference: AlbumArtworkPreference,
    onArtworkPreferenceSaved: (AlbumArtworkPreference) -> Unit,
    onArtistSelected: (SharedMediaItemUi) -> Unit,
    onTrackAction: (SharedTrackRowActionRequest) -> Unit,
    playlistChoices: List<NaviampPlaylistChoiceUi>,
    playlistActionStatus: String?,
    downloadStatus: String? = null,
    albumPlaybackDefaults: app.naviamp.domain.playback.PlaybackProfile = app.naviamp.domain.playback.PlaybackProfile(),
) {
    var addAlbumToPlaylistOpen by remember(detail.album.id) { mutableStateOf(false) }
    var albumImageOpen by remember(detail.album.id) { mutableStateOf(false) }
    var playbackProfileOpen by remember(detail.album.id) { mutableStateOf(false) }

    Column(
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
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
                naviampMediaText(detail.album.title),
                color = colors.primaryText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val imageAction = stringResource(Res.string.artwork_view_full_size)
            Box(
                modifier = Modifier.clickable(
                    enabled = detail.album.coverArtUrl != null || detail.album.fallbackCoverArtUrl != null,
                    role = androidx.compose.ui.semantics.Role.Button,
                    onClickLabel = imageAction,
                    onClick = { albumImageOpen = true },
                ).semantics { contentDescription = imageAction },
            ) {
                NaviampCoverArt(
                    detail.album.coverArtUrl,
                    colors,
                    96.dp,
                    4.dp,
                    fallbackUrl = detail.album.fallbackCoverArtUrl,
                    mediaKind = SharedMediaItemKind.Album,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(
                    naviampMediaText(detail.album.subtitle),
                    color = colors.primaryText,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(
                        enabled = detail.artist != null,
                        onClick = { detail.artist?.let(onArtistSelected) },
                    ),
                )
                detail.album.releaseYear?.let { year ->
                    Text(year.toString(), color = colors.secondaryText, fontSize = 12.sp)
                }
                NaviampResponsiveActionRow(
                    colors = colors,
                    actions = listOf(
                        NaviampDetailAction(stringResource(Res.string.misc2_play_album), NaviampTransportIcons.Play, onPlayAlbum, detail.tracks.isNotEmpty()),
                        NaviampDetailAction(stringResource(Res.string.misc2_shuffle_album), NaviampTransportIcons.Shuffle, onShuffleAlbum, detail.tracks.size > 1),
                        NaviampDetailAction(stringResource(Res.string.misc2_start_album_radio), NaviampTransportIcons.Radio, onAlbumRadio, detail.tracks.isNotEmpty()),
                        NaviampDetailAction(stringResource(Res.string.action_download_album), NaviampIcons.Downloads, onAlbumDownload, detail.tracks.isNotEmpty()),
                        NaviampDetailAction(
                            stringResource(if (keptDownloaded) Res.string.download_stop_keeping_collection else Res.string.download_keep_collection),
                            NaviampIcons.Downloads, onKeepDownloaded, detail.tracks.isNotEmpty() || keptDownloaded,
                            selected = keptDownloaded,
                        ),
                        NaviampDetailAction(stringResource(Res.string.misc2_add_album_to_queue), NaviampIcons.Queue, onAlbumAddToQueue, detail.tracks.isNotEmpty()),
                        NaviampDetailAction(stringResource(Res.string.misc2_add_album_to_playlist), NaviampIcons.Playlist, { addAlbumToPlaylistOpen = true }, detail.tracks.isNotEmpty()),
                        NaviampDetailAction(stringResource(Res.string.album_settings), NaviampIcons.Settings, { playbackProfileOpen = true }, detail.tracks.isNotEmpty()),
                        NaviampDetailAction(
                            stringResource(if (detail.album.favoriteActive) Res.string.action_remove_album_favorite else Res.string.action_favorite_album),
                            if (detail.album.favoriteActive) NaviampTransportIcons.HeartFilled else NaviampTransportIcons.Heart,
                            onAlbumFavoriteToggled,
                            detail.album.canFavorite,
                            selected = detail.album.favoriteActive,
                        ),
                    ),
                )
                playbackProfileStatus?.let { status ->
                    Text(status, color = colors.secondaryText, fontSize = 11.sp)
                }
                downloadStatus?.let { status ->
                    Text(status, color = colors.secondaryText, fontSize = 11.sp)
                }
            }
        }
        Text(
            listOfNotNull(
                pluralStringResource(Res.plurals.tv_track_count, detail.tracks.size, detail.tracks.size),
                detail.totalDurationLabel.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.misc2_total_duration, it) },
            ).joinToString(" - "),
            color = colors.secondaryText,
            modifier = Modifier.fillMaxWidth(),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            NaviampProviderDescription(detail.information, detail.album.id, colors)
            val reservePopularIndicatorSpace = detail.tracks.any { it.popular }
            val sections = detail.discSections.ifEmpty {
                listOf(SharedAlbumDiscSectionUi(1, null, detail.tracks))
            }
            val trackNumberWidth = trackNumberColumnWidth(
                maxOf(detail.tracks.size, detail.tracks.maxOfOrNull { it.trackNumber ?: 0 } ?: 0),
            )
            sections.forEach { section ->
                if (sections.size > 1) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 3.dp),
                    ) {
                        NaviampCoverArt(
                            url = section.coverArtUrl ?: detail.album.coverArtUrl,
                            colors = colors,
                            size = 40.dp,
                            cornerRadius = resolvedMediaArtworkCornerRadius(SharedMediaItemKind.Album, 40.dp, 3.dp),
                            fallbackUrl = section.fallbackCoverArtUrl ?: detail.album.fallbackCoverArtUrl,
                            mediaKind = SharedMediaItemKind.Album,
                        )
                        Text(
                            text = section.title?.let {
                                stringResource(Res.string.album_disc_number_title, section.number, it)
                            } ?: stringResource(Res.string.album_disc_number, section.number),
                            color = colors.primaryText,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                section.tracks.forEachIndexed { index, track ->
                    TrackRow(
                        track,
                        colors,
                        onTrackAction = onTrackAction,
                        canSelect = true,
                        canStartRadio = track.canStartRadio,
                        canAddToQueue = true,
                        canDownload = true,
                        canAddToPlaylist = true,
                        background = false,
                        verticalPadding = 0.dp,
                        showCoverArt = false,
                        showMenu = true,
                        reservePopularIndicatorSpace = reservePopularIndicatorSpace,
                        trackNumber = track.trackNumber ?: index + 1,
                        trackNumberWidth = trackNumberWidth,
                    )
                }
            }
        }
    }

    if (addAlbumToPlaylistOpen) {
        AddToPlaylistDialog(
            title = detail.album.title,
            colors = colors,
            playlists = playlistChoices,
            status = playlistActionStatus,
            onDismissRequest = { addAlbumToPlaylistOpen = false },
            onAddToExisting = { playlist ->
                addAlbumToPlaylistOpen = false
                onAlbumAddToPlaylist(playlist)
            },
            onCreateAndAdd = { name ->
                addAlbumToPlaylistOpen = false
                onAlbumCreatePlaylistAndAdd(name)
            },
        )
    }

    if (albumImageOpen) {
        ExpandedMediaImageDialog(
            imageUrl = detail.album.coverArtUrl,
            fallbackImageUrl = detail.album.fallbackCoverArtUrl,
            colors = colors,
            onDismissRequest = { albumImageOpen = false },
        )
    }
    if (playbackProfileOpen) {
        PlaybackProfileDialog(
            title = stringResource(Res.string.album_settings),
            description = stringResource(Res.string.album_settings_description),
            initialProfile = playbackProfile,
            initialArtworkPreference = albumArtworkPreference,
            colors = colors,
            onDismissRequest = { playbackProfileOpen = false },
            onSave = onPlaybackProfileSaved,
            onSaveArtworkPreference = onArtworkPreferenceSaved,
            inheritedFrom = PlaybackProfileInheritance.AlbumDefaults(albumPlaybackDefaults),
        )
    }
}
