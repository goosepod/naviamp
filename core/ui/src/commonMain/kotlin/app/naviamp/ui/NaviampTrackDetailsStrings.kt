package app.naviamp.ui

import androidx.compose.runtime.Composable
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Track details are built outside composition with fixed English labels that serve as stable keys
 * (see [toNowPlayingDetailSections]). This words them in the selected language when they are shown.
 * Embedded tag names and values come from the file and are shown as they are.
 */
@Composable
internal fun List<NaviampDetailSectionUi>.localizedTrackDetailSections(): List<NaviampDetailSectionUi> = map { section ->
    val embeddedTags = section.title == TrackDetailSectionEmbeddedTags
    NaviampDetailSectionUi(
        title = TrackDetailText[section.title]?.let { stringResource(it) } ?: section.title,
        rows = section.rows.map { (label, value) ->
            if (embeddedTags && label != TrackDetailStatus) label to value
            else (TrackDetailText[label]?.let { stringResource(it) } ?: label) to
                (replayGainValueLabel(label, value)?.resolve()
                    ?: TrackDetailValueText[value]?.let { stringResource(it) } ?: value)
        },
    )
}

/** The ReplayGain inspector's mode and source rows carry the domain names, which are worded only on those rows. */
private fun replayGainValueLabel(label: String, value: String): NaviampLabel? = when (label) {
    "Selected mode" -> app.naviamp.domain.playback.ReplayGainMode.entries.firstOrNull { it.displayName == value }?.label()
    "Source" -> app.naviamp.domain.playback.ReplayGainSource.entries.firstOrNull { it.displayName == value }?.label()
    else -> null
}

internal const val TrackDetailSectionEmbeddedTags = "Embedded tags"
internal const val TrackDetailStatus = "Status"
internal const val TrackDetailSectionLibrary = "Library"
internal const val TrackDetailFavorite = "Favorite"

private val TrackDetailText: Map<String, StringResource> = mapOf(
    "Song" to Res.string.track_details_section_song,
    "Stream" to Res.string.track_details_section_stream,
    TrackDetailSectionEmbeddedTags to Res.string.track_details_section_embedded_tags,
    "File" to Res.string.track_details_section_file,
    TrackDetailSectionLibrary to Res.string.library_title,
    "ReplayGain inspector" to Res.string.track_details_section_replay_gain_inspector,
    "Replay gain" to Res.string.settings_replay_gain_title,
    "Title" to Res.string.tv_album_sort_title,
    "Artist" to Res.string.tv_artist,
    "Album" to Res.string.tv_album,
    "Year" to Res.string.track_details_year,
    "Duration" to Res.string.track_details_duration,
    "Transcoded" to Res.string.track_details_transcoded,
    "Quality" to Res.string.settings_playback_quality_title,
    TrackDetailStatus to Res.string.tv_status,
    "Codec" to Res.string.settings_quality_codec_title,
    "Bitrate" to Res.string.settings_quality_bitrate_title,
    "Sample rate" to Res.string.stream_details_sample_rate,
    "Bit depth" to Res.string.track_details_bit_depth,
    "Content type" to Res.string.stream_details_content_type,
    "Track ID" to Res.string.track_details_track_id,
    "Artist ID" to Res.string.track_details_artist_id,
    "Album ID" to Res.string.track_details_album_id,
    TrackDetailFavorite to Res.string.tv_favorite,
    "Rating" to Res.string.track_details_rating,
    "BPM" to Res.string.smart_playlist_unit_bpm,
    "Mood" to Res.string.track_details_mood,
    "Play count" to Res.string.track_details_play_count,
    "Last played" to Res.string.track_details_last_played,
    "Selected mode" to Res.string.track_details_selected_mode,
    "Source" to Res.string.settings_category_source_title,
    "Active gain" to Res.string.track_details_active_gain,
    "Active peak" to Res.string.track_details_active_peak,
    "Volume factor" to Res.string.track_details_volume_factor,
    "Clipping prevention" to Res.string.track_details_clipping_prevention,
    "Track gain" to Res.string.track_details_track_gain,
    "Album gain" to Res.string.track_details_album_gain,
    "Track peak" to Res.string.track_details_track_peak,
    "Album peak" to Res.string.track_details_album_peak,
)

private val TrackDetailValueText: Map<String, StringResource> = mapOf(
    "Yes" to Res.string.smart_playlist_summary_yes,
    "No" to Res.string.smart_playlist_summary_no,
    "Unknown" to Res.string.common_unknown,
    "Loading from cached audio" to Res.string.track_details_loading_cached,
    "No readable ID3/Vorbis tags found" to Res.string.track_details_no_tags,
    "No ReplayGain metadata" to Res.string.track_details_no_replay_gain,
    "Not applied" to Res.string.track_details_not_applied,
    "Reduced gain" to Res.string.track_details_reduced_gain,
)
