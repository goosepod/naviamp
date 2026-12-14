package app.naviamp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

suspend fun offlinePlaylistActionUnavailableMessage(): String =
    getString(Res.string.offline_playlist_action_unavailable)

suspend fun offlinePlaylistNothingPlayableMessage(): String =
    getString(Res.string.offline_playlist_nothing_playable)

suspend fun offlinePlaylistTrackNotDownloadedMessage(): String =
    getString(Res.string.offline_playlist_track_not_downloaded)

suspend fun playlistDownloadFailedMessage(name: String): String = getString(Res.string.playlist_download_failed, name)

suspend fun playlistDownloadStorageLimitMessage(name: String): String =
    getString(Res.string.playlist_download_failed_storage_limit, name)

/** Some tracks were saved before the download storage limit stopped the rest. */
suspend fun downloadStorageLimitReachedMessage(name: String, saved: Int, total: Int): String =
    getString(Res.string.downloads_status_storage_limit_partial, name, saved, total)

suspend fun playlistDownloadMobileDataMessage(name: String): String =
    getString(Res.string.playlist_download_failed_mobile_data, name)

suspend fun playlistAlreadyDownloadedMessage(name: String): String =
    getString(Res.string.playlist_download_already_saved, name)

@Composable
internal fun offlineAvailabilityLabel(availability: NaviampOfflineAvailabilityUi): String =
    pluralStringResource(
        Res.plurals.offline_playlist_availability,
        availability.totalCount,
        availability.availableCount,
        availability.totalCount,
    )

@Composable
internal fun offlinePlaylistSavedCopyNote(): String = stringResource(Res.string.offline_playlist_saved_copy)

/** Every saved row stays in place; unavailable rows ask Core to explain instead of playing. */
@Composable
internal fun OfflinePlaylistTrackList(
    colors: NaviampColors,
    tracks: List<SharedTrackRowUi>,
    onTrackSelected: (SharedTrackRowUi) -> Unit,
    onTrackAction: (SharedTrackRowActionRequest) -> Unit,
    capabilities: PlaylistTrackCapabilities,
) {
    val trackNumberWidth = trackNumberColumnWidth(tracks.size)
    val unavailableLabel = stringResource(Res.string.offline_playlist_track_unavailable)
    // An unavailable row's status can wrap at large text sizes, so the shared row height follows it.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val statusStyle = LocalTextStyle.current.merge(TextStyle(fontSize = 11.sp))
        val statusMaxWidth = (maxWidth - OfflineRowHorizontalPadding * 2 - trackNumberWidth - OfflineRowSpacing)
            .coerceAtLeast(0.dp)
        val anyUnavailable = remember(tracks) { tracks.any { it.unavailableOffline } }
        val textMeasurer = rememberTextMeasurer()
        val statusHeight = if (!anyUnavailable) 0.dp else with(density) {
            textMeasurer.measure(
                text = unavailableLabel,
                style = statusStyle,
                constraints = Constraints(maxWidth = statusMaxWidth.roundToPx()),
            ).size.height.toDp()
        }
        val rowPitch = maxOf(
            playlistReadOnlyRowPitch(density.fontScale),
            statusHeight + PlaylistReadOnlyRowVerticalPadding * 2 + PlaylistReadOnlyRowSpacing,
        )
        NaviampWindowedRows(
            count = tracks.size,
            rowPitchPx = with(density) { rowPitch.roundToPx() },
            key = { index -> index },
        ) { index ->
            val track = tracks[index]
            val available = !track.unavailableOffline
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowPitch - PlaylistReadOnlyRowSpacing)
                    .clickable(onClickLabel = if (available) null else unavailableLabel) { onTrackSelected(track) }
                    .then(if (available) Modifier else Modifier.semantics { stateDescription = unavailableLabel })
                    .padding(horizontal = OfflineRowHorizontalPadding, vertical = PlaylistReadOnlyRowVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(OfflineRowSpacing),
            ) {
                Row(
                    modifier = Modifier.weight(1f).alpha(if (available) 1f else UnavailableRowAlpha),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OfflineRowSpacing),
                ) {
                    TrackNumberColumn(number = index + 1, width = trackNumberWidth, color = colors.mutedText)
                    PlaylistTrackIdentity(track = track, colors = colors, modifier = Modifier.weight(1f))
                    if (available) {
                        Text(track.meta, color = colors.mutedText, fontSize = 11.sp)
                    } else {
                        Text(
                            unavailableLabel,
                            color = colors.mutedText,
                            style = statusStyle,
                            modifier = Modifier.widthIn(max = statusMaxWidth),
                        )
                    }
                }
                if (available) PlaylistTrackOverflowMenu(colors, track, capabilities, onTrackAction)
            }
        }
    }
}

private val OfflineRowHorizontalPadding = 6.dp
private val OfflineRowSpacing = 8.dp
private const val UnavailableRowAlpha = 0.45f
