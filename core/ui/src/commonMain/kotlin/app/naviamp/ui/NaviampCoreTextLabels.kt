package app.naviamp.ui

import androidx.compose.runtime.Composable
import app.naviamp.domain.navibeat.NavibeatMixStatus
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.playback.ReplayGainSource
import app.naviamp.domain.playback.SleepTimerDisplay
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Words the typed values Core publishes in the selected language. */

fun NavibeatMixStatus.label(): NaviampLabel = when (this) {
    NavibeatMixStatus.StillLearning -> naviampLabel(Res.string.home_navibeat_still_learning)
    NavibeatMixStatus.UpdatedToday -> naviampLabel(Res.string.home_navibeat_updated_today)
    NavibeatMixStatus.UpdatedYesterday -> naviampLabel(Res.string.home_navibeat_updated_yesterday)
    is NavibeatMixStatus.UpdatedOn -> naviampLabel(Res.string.home_navibeat_updated_on, iso8601)
}

fun SleepTimerDisplay.label(): NaviampLabel = when (this) {
    SleepTimerDisplay.Set -> naviampLabel(Res.string.action_sleep_timer)
    is SleepTimerDisplay.Remaining -> naviampLabel(
        Res.string.sleep_timer_sleep_in,
        if (minutes > 0L) {
            naviampLabel(Res.string.sleep_timer_minutes_seconds, minutes.toInt(), seconds.toString().padStart(2, '0'))
        } else {
            naviampLabel(Res.string.sleep_timer_seconds, seconds.toInt())
        },
    )
    SleepTimerDisplay.AfterTrack -> naviampLabel(Res.string.sleep_timer_after_track)
    SleepTimerDisplay.AfterAlbum -> naviampLabel(Res.string.sleep_timer_after_album)
    SleepTimerDisplay.AfterQueue -> naviampLabel(Res.string.sleep_timer_after_queue)
}

fun ReplayGainMode.label(): NaviampLabel = when (this) {
    ReplayGainMode.Off -> naviampLabel(Res.string.common_off)
    ReplayGainMode.Track -> naviampLabel(Res.string.tv_track)
    ReplayGainMode.Album -> naviampLabel(Res.string.tv_album)
}

fun ReplayGainSource.label(): NaviampLabel = when (this) {
    ReplayGainSource.Provider -> naviampLabel(Res.string.replay_gain_source_provider)
    ReplayGainSource.LocalTags -> naviampLabel(Res.string.replay_gain_source_local_tags)
}

/** The track title, or the empty-queue placeholder in the selected language. */
@Composable
fun NowPlayingUi.displayTitle(): String = if (queueEmpty) stringResource(Res.string.misc2_queue_is_empty) else title

/** The artist line, or the nothing-playing placeholder in the selected language. */
@Composable
fun NowPlayingUi.displaySubtitle(): String =
    if (queueEmpty) stringResource(Res.string.misc2_nothing_playing) else subtitleLabel?.resolve() ?: subtitle

/** A related track's meta line: its sonic match in the selected language, or its own meta text. */
@Composable
fun NaviampNowPlayingItemUi.displayMeta(): String =
    matchPercent?.let { stringResource(Res.string.now_playing_match_percent, it) } ?: meta

@Composable
fun NaviampNowPlayingItemUi.displaySubtitle(): String = subtitleLabel?.resolve() ?: subtitle

/** A genre's album and track counts in the selected language. */
@Composable
fun SharedGenreMixItemUi.displaySubtitle(): String = listOfNotNull(
    albumCount?.let { pluralStringResource(Res.plurals.media_album_count, it, it) },
    trackCount?.let { pluralStringResource(Res.plurals.tv_track_count, it, it) },
).joinToString(" - ")

@Composable
fun NaviampPlaylistChoiceUi.displaySubtitle(): String =
    trackCount?.let { pluralStringResource(Res.plurals.tv_track_count, it, it) }.orEmpty()

/** Whether a similar artist is in the library, or opens in Aurral or the browser, in the selected language. */
@Composable
fun SharedSimilarArtistUi.displaySubtitle(opensInAurral: Boolean = false): String = stringResource(when {
    localArtistId != null -> Res.string.media_in_library
    opensInAurral -> Res.string.discovery_find_in_aurral
    else -> Res.string.misc2_view_in_browser
})

/** A recent radio stream's subtitle: its session's track count, or Radio when it has none. */
fun app.naviamp.domain.settings.RecentRadioStream.sessionSubtitleLabel(): NaviampLabel =
    sessionTracks.size.takeIf { it > 0 }?.let { count -> naviampPluralLabel(Res.plurals.tv_track_count, count) }
        ?: naviampLabel(Res.string.settings_experience_related_tracks_title)

/** A genre group's library genre count, or its provider genre names, and its track and album counts. */
@Composable
fun SharedGenreMixTreeRowUi.displaySubtitle(): String = listOfNotNull(
    when {
        selectableGenreCount > 1 -> pluralStringResource(Res.plurals.mix_library_genre_count, selectableGenreCount, selectableGenreCount)
        providerGenreNames.size > 1 -> providerGenreNames.joinToString(" · ")
        else -> null
    },
    trackCount?.let { pluralStringResource(Res.plurals.tv_track_count, it, it) },
    albumCount?.let { pluralStringResource(Res.plurals.media_album_count, it, it) },
).joinToString(" · ")
