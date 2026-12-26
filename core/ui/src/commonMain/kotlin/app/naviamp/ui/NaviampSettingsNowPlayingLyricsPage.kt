package app.naviamp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.LyricsDisplayPreference
import app.naviamp.domain.settings.LyricsTimingPreference
import app.naviamp.domain.settings.NowPlayingAlbumYearPreference
import app.naviamp.domain.settings.NowPlayingDisplaySettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.PlaylistEditSwipeActions
import app.naviamp.domain.settings.TrackSwipeAction
import app.naviamp.domain.settings.TrackSwipeSettings
import app.naviamp.domain.settings.effectiveLyricsTimingPreference
import app.naviamp.domain.settings.normalizedLyricsSearchOrder
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private val SplitOpacitySteps = (0..100).toList()

@Composable
internal fun NaviampSettingsNowPlayingLyricsPage(
    context: NaviampSettingsContext,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onCacheSettingsChanged: (CacheSettings) -> Unit,
    onOpenNested: (NaviampSettingId) -> Unit,
) {
    val interfaceSettings = context.interfaceSettings.normalized()
    val nowPlaying = interfaceSettings.nowPlaying
    val playback = context.playback
    val cache = context.cache.normalized()
    fun write(change: NowPlayingDisplaySettings.() -> NowPlayingDisplaySettings) =
        onInterfaceSettingsChanged(interfaceSettings.copy(nowPlaying = nowPlaying.change()).normalized())
    fun writeCache(updated: CacheSettings) = onCacheSettingsChanged(updated.normalized())
    val preview = rememberSettingsSliderPreview()
    val (swipes, settings) = NaviampSettingsCatalog.shown(NaviampSettingsCategory.NowPlayingLyrics, context)
        .partition { it.section == NaviampSettingsSections.SwipeActions }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        NaviampSettingsSectionCards(settings) { setting ->
            val id = setting.id
            val title = stringResource(setting.title)
            val summary = setting.summaryText(context)
            val enabled = setting.enabled(context)

            @Composable
            fun toggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit) =
                NaviampSettingToggleRow(id, title, summary, checked, enabled, onCheckedChange)

            when (id) {
                NaviampSettingIds.NowPlayingFillArtwork ->
                    toggle(nowPlaying.fillArtworkArea) { write { copy(fillArtworkArea = it) } }
                NaviampSettingIds.NowPlayingShowAlbumYear ->
                    toggle(nowPlaying.showAlbumYear) { write { copy(showAlbumYear = it) } }
                NaviampSettingIds.NowPlayingAlbumYearFormat -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = NowPlayingAlbumYearPreference.entries,
                    selected = nowPlaying.albumYearPreference,
                    label = { it.settingLabel().resolve() },
                    enabled = enabled,
                    description = { stringResource(it.explanation) },
                ) { write { copy(albumYearPreference = it) } }
                NaviampSettingIds.NowPlayingShowTrackCover ->
                    toggle(nowPlaying.showTrackCover) { write { copy(showTrackCover = it) } }
                NaviampSettingIds.NowPlayingShowAudioInfo ->
                    toggle(nowPlaying.showAudioInfo) { write { copy(showAudioInfo = it) } }
                NaviampSettingIds.NowPlayingShowPlaybackSource ->
                    toggle(nowPlaying.showPlaybackSource) { write { copy(showPlaybackSource = it) } }
                NaviampSettingIds.NowPlayingShowVolumeBar ->
                    toggle(nowPlaying.showVolumeBar) { write { copy(showVolumeBar = it) } }
                NaviampSettingIds.NowPlayingSplitBackgroundOpacity -> NaviampSettingSliderRow(
                    id, title, summary,
                    value = nowPlaying.splitPaneBackgroundOpacityPercent,
                    steps = SplitOpacitySteps,
                    valueLabel = { stringResource(Res.string.settings_now_playing_split_background_opacity_value, it) },
                    onPreview = { dragged ->
                        preview(
                            dragged?.let { percent ->
                                { current: InterfaceSettings ->
                                    current.copy(
                                        nowPlaying = current.nowPlaying.copy(splitPaneBackgroundOpacityPercent = percent),
                                    )
                                }
                            },
                        )
                    },
                ) { write { copy(splitPaneBackgroundOpacityPercent = it) } }
                NaviampSettingIds.NowPlayingScrollTitle ->
                    toggle(nowPlaying.scrollTrackTitle) { write { copy(scrollTrackTitle = it) } }
                NaviampSettingIds.NowPlayingScrollArtist ->
                    toggle(nowPlaying.scrollArtistName) { write { copy(scrollArtistName = it) } }
                NaviampSettingIds.NowPlayingScrollAlbum ->
                    toggle(nowPlaying.scrollAlbumName) { write { copy(scrollAlbumName = it) } }
                NaviampSettingIds.NowPlayingKeepTvControlsVisible ->
                    toggle(nowPlaying.keepTelevisionControlsVisible) { write { copy(keepTelevisionControlsVisible = it) } }

                NaviampSettingIds.NowPlayingWaveforms ->
                    toggle(cache.waveformsEnabled) { writeCache(cache.copy(waveformsEnabled = it)) }
                NaviampSettingIds.NowPlayingWaveformDetail -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = WaveformBucketCountOptions,
                    selected = cache.waveformBucketCount,
                    label = { stringResource(Res.string.settings_steps_count, it) },
                    enabled = enabled,
                ) { writeCache(cache.copy(waveformBucketCount = it)) }

                NaviampSettingIds.LyricsOnline ->
                    toggle(playback.lrclibLyricsEnabled) {
                        onPlaybackSettingsChanged(playback.copy(lrclibLyricsEnabled = it))
                    }
                NaviampSettingIds.LyricsDownloadTiming -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = LyricsTimingPreference.entries,
                    selected = playback.effectiveLyricsTimingPreference(),
                    label = { it.settingLabel().resolve() },
                    description = { stringResource(it.explanation) },
                ) {
                    // The older pair of switches would otherwise still apply where no preference is stored.
                    onPlaybackSettingsChanged(
                        playback.copy(
                            lyricsTimingPreference = it,
                            preferSyncedLyrics = false,
                            preferWordSyncedLyrics = false,
                        ),
                    )
                }
                NaviampSettingIds.LyricsDisplayTiming -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = LyricsDisplayPreference.entries,
                    selected = playback.lyricsDisplayPreference,
                    label = { it.settingLabel().resolve() },
                    description = { stringResource(it.explanation) },
                ) { onPlaybackSettingsChanged(playback.copy(lyricsDisplayPreference = it)) }
                NaviampSettingIds.LyricsSearchOrder -> NaviampSettingActionRow(
                    id, title, summary,
                    playback.lyricsSearchOrder.normalizedLyricsSearchOrder().map { it.label() }.joinToString(", "),
                ) { onOpenNested(id) }
            }
        }
        swipes.firstOrNull()?.let { first ->
            NaviampSettingsGroupCard(title = null) {
                NaviampSettingActionRow(
                    NaviampSettingId(first.section.id),
                    stringResource(Res.string.settings2_swipe_actions_title),
                    summary = null,
                ) { onOpenNested(first.id) }
            }
        }
    }
}

/** The ten swipe slots, on a page below Now Playing & lyrics. */
@Composable
internal fun NaviampSettingsSwipeActionsPage(
    context: NaviampSettingsContext,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    val swipes = context.interfaceSettings.trackSwipes
    // The page is headed with the section's name, so its card goes without one.
    NaviampSettingsGroupCard(title = null) {
        NaviampSettingsCatalog.shown(NaviampSettingsCategory.NowPlayingLyrics, context)
            .filter { it.section == NaviampSettingsSections.SwipeActions }
            .forEach { setting -> key(setting.id) { SwipeSlotRow(context, setting, swipes, onInterfaceSettingsChanged) } }
    }
}

@Composable
private fun SwipeSlotRow(
    context: NaviampSettingsContext,
    setting: NaviampSettingDefinition,
    swipes: TrackSwipeSettings,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    val slot = swipeSlot(setting.id)
    NaviampSettingChoiceRow(
        setting.id,
        stringResource(setting.title),
        setting.summaryText(context),
        options = slot.choices,
        selected = slot.read(swipes),
        label = { it.settingLabel().resolve() },
        description = { action ->
            if (action == TrackSwipeAction.PlayNext) {
                stringResource(Res.string.settings2_swipe_play_next_subtitle)
            } else {
                null
            }
        },
    ) { action ->
        onInterfaceSettingsChanged(
            context.interfaceSettings.copy(trackSwipes = slot.write(swipes, action)).normalized(),
        )
    }
}

private class SwipeSlot(
    val choices: List<TrackSwipeAction>,
    val read: (TrackSwipeSettings) -> TrackSwipeAction,
    val write: (TrackSwipeSettings, TrackSwipeAction) -> TrackSwipeSettings,
)

private val TrackSwipeChoices = listOf(
    TrackSwipeAction.None,
    TrackSwipeAction.PlayNext,
    TrackSwipeAction.AddToQueue,
    TrackSwipeAction.AddToPlaylist,
    TrackSwipeAction.Download,
    TrackSwipeAction.StartRadio,
    TrackSwipeAction.ToggleFavorite,
    TrackSwipeAction.GoToAlbum,
    TrackSwipeAction.GoToArtist,
)

/** A queued track is already in the queue and can leave it. */
private val QueueSwipeChoices = TrackSwipeChoices - TrackSwipeAction.AddToQueue + TrackSwipeAction.Remove

private val DownloadSwipeChoices = listOf(
    TrackSwipeAction.None,
    TrackSwipeAction.Play,
    TrackSwipeAction.AddToPlaylist,
    TrackSwipeAction.Remove,
)

internal fun trackSwipeChoices(id: NaviampSettingId): List<TrackSwipeAction> = swipeSlot(id).choices

private fun swipeSlot(id: NaviampSettingId): SwipeSlot = when (id) {
    NaviampSettingIds.NowPlayingSwipeLibraryRight ->
        SwipeSlot(TrackSwipeChoices, { it.libraryRight }) { swipes, to -> swipes.copy(libraryRight = to) }
    NaviampSettingIds.NowPlayingSwipeLibraryLeft ->
        SwipeSlot(TrackSwipeChoices, { it.libraryLeft }) { swipes, to -> swipes.copy(libraryLeft = to) }
    NaviampSettingIds.NowPlayingSwipeQueueRight ->
        SwipeSlot(QueueSwipeChoices, { it.queueRight }) { swipes, to -> swipes.copy(queueRight = to) }
    NaviampSettingIds.NowPlayingSwipeQueueLeft ->
        SwipeSlot(QueueSwipeChoices, { it.queueLeft }) { swipes, to -> swipes.copy(queueLeft = to) }
    NaviampSettingIds.NowPlayingSwipeRelatedRight ->
        SwipeSlot(TrackSwipeChoices, { it.relatedRight }) { swipes, to -> swipes.copy(relatedRight = to) }
    NaviampSettingIds.NowPlayingSwipeRelatedLeft ->
        SwipeSlot(TrackSwipeChoices, { it.relatedLeft }) { swipes, to -> swipes.copy(relatedLeft = to) }
    NaviampSettingIds.NowPlayingSwipePlaylistEditRight ->
        SwipeSlot(PlaylistEditSwipeActions, { it.playlistEditRight }) { swipes, to -> swipes.copy(playlistEditRight = to) }
    NaviampSettingIds.NowPlayingSwipePlaylistEditLeft ->
        SwipeSlot(PlaylistEditSwipeActions, { it.playlistEditLeft }) { swipes, to -> swipes.copy(playlistEditLeft = to) }
    NaviampSettingIds.NowPlayingSwipeDownloadsRight ->
        SwipeSlot(DownloadSwipeChoices, { it.downloadsRight }) { swipes, to -> swipes.copy(downloadsRight = to) }
    NaviampSettingIds.NowPlayingSwipeDownloadsLeft ->
        SwipeSlot(DownloadSwipeChoices, { it.downloadsLeft }) { swipes, to -> swipes.copy(downloadsLeft = to) }
    else -> error("Not a swipe slot: ${id.value}")
}

private val NowPlayingAlbumYearPreference.explanation
    get() = when (this) {
        NowPlayingAlbumYearPreference.Original -> Res.string.settings_now_playing_year_original_subtitle
        NowPlayingAlbumYearPreference.Release -> Res.string.settings_now_playing_year_release_subtitle
    }

private val LyricsTimingPreference.explanation
    get() = when (this) {
        LyricsTimingPreference.FirstAvailable -> Res.string.settings_lyrics_timing_first_subtitle
        LyricsTimingPreference.Plain -> Res.string.settings_lyrics_timing_plain_subtitle
        LyricsTimingPreference.LineSynced -> Res.string.settings_lyrics_timing_synced_subtitle
        LyricsTimingPreference.WordSynced -> Res.string.settings_lyrics_timing_word_subtitle
    }

private val LyricsDisplayPreference.explanation
    get() = when (this) {
        LyricsDisplayPreference.MatchDownload -> Res.string.settings_lyrics_display_match_download_subtitle
        LyricsDisplayPreference.Plain -> Res.string.settings_lyrics_display_plain_subtitle
        LyricsDisplayPreference.LineSynced -> Res.string.settings_lyrics_display_synced_subtitle
        LyricsDisplayPreference.WordSynced -> Res.string.settings_lyrics_display_word_subtitle
    }
