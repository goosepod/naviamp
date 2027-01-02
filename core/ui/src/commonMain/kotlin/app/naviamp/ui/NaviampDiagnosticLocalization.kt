package app.naviamp.ui

import androidx.compose.runtime.Composable
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** A diagnostics section title or row label in the selected language; unknown labels, such as a host's own, stay as written. */
@Composable
internal fun localizedDiagnosticLabel(text: String): String = when (text) {
    "Listen reporting mode" -> stringResource(Res.string.diagnostics_listen_reporting_mode)
    "Last listen reporting failure" -> stringResource(Res.string.diagnostics_last_listen_reporting_failure)
    "External scrobbling" -> stringResource(Res.string.diagnostics_external_scrobbling)
    "Pending listens" -> stringResource(Res.string.diagnostics_pending_listens)
    else -> CoreDiagnosticLabels[text]?.let { stringResource(it) } ?: text
}

/**
 * A row value the section has no typed wording for. Values are library metadata, names and provider text, so
 * they are shown verbatim; only the listen-reporting rows' own vocabulary is translated, and only in those rows.
 */
@Composable
internal fun localizedDiagnosticValue(label: String, text: String): String = when (label) {
    "Listen reporting mode" -> when (text) {
        "Idle" -> stringResource(Res.string.diagnostics_mode_idle)
        "Timeline presence" -> stringResource(Res.string.diagnostics_mode_timeline_presence)
        "Legacy presence" -> stringResource(Res.string.diagnostics_mode_legacy_presence)
        "Legacy fallback" -> stringResource(Res.string.diagnostics_mode_legacy_fallback)
        else -> text
    }
    "External scrobbling" -> when (text) {
        "Server-managed; API acceptance does not confirm external delivery" ->
            stringResource(Res.string.diagnostics_external_scrobbling_server_managed)
        else -> text
    }
    "Last listen reporting failure" -> when {
        text.startsWith("Legacy presence: ") ->
            stringResource(Res.string.diagnostics_failure_legacy_presence) + text.removePrefix("Legacy presence")
        text.startsWith("Listen submission: ") ->
            stringResource(Res.string.diagnostics_failure_listen_submission) + text.removePrefix("Listen submission")
        text.startsWith("Timeline ") && ": " in text ->
            stringResource(Res.string.diagnostics_failure_timeline) + text.removePrefix("Timeline")
        else -> text
    }
    else -> text
}

/** A diagnostics row value in the selected language: the section's typed wording, or [localizedDiagnosticValue]. */
@Composable
internal fun NaviampDiagnosticsSectionUi.localizedValue(index: Int): String =
    valueLabels[index]?.resolve() ?: rows[index].let { (label, value) -> localizedDiagnosticValue(label, value) }

/** Fixed diagnostics values Core words in the selected language; [raw] is the stable value kept in the row. */
enum class NaviampDiagnosticValue(val raw: String) {
    NotSet("Not set"),
    NotConnected("Not connected"),
    None("None"),
    Unknown("Unknown"),
    All("All"),
    Idle("Idle"),
    NotLoaded("Not loaded"),
    Unavailable("Unavailable"),
    Waiting("Waiting"),
    Off("Off"),
    Yes("true"),
    No("false"),
    Memory("Memory"),
    Database("Database"),
    NoNextTrack("No next track"),
    CustomGroupProfile("Custom group profile"),
    GroupInheritsGlobal("Group inherits global"),
    AlbumPlaybackDefault("Album playback default"),
    GlobalAtGroupBoundary("Global at group boundary"),
    GlobalPlayerSettings("Global player settings"),
    TrackBreak("Track break"),
    ;

    val label: NaviampLabel get() = naviampLabel(
        when (this) {
            NotSet -> Res.string.diagnostics_not_set
            NotConnected -> Res.string.diagnostics_not_connected
            None -> Res.string.diagnostics_none
            Unknown -> Res.string.diagnostics_unknown
            All -> Res.string.diagnostics_all
            Idle -> Res.string.diagnostics_mode_idle
            NotLoaded -> Res.string.diagnostics_not_loaded
            Unavailable -> Res.string.diagnostics_unavailable
            Waiting -> Res.string.diagnostics_waiting
            Off -> Res.string.diagnostics_off
            Yes -> Res.string.diagnostics_true
            No -> Res.string.diagnostics_false
            Memory -> Res.string.diagnostics_memory
            Database -> Res.string.diagnostics_database
            NoNextTrack -> Res.string.diagnostics_no_next_track
            CustomGroupProfile -> Res.string.diagnostics_custom_group_profile
            GroupInheritsGlobal -> Res.string.diagnostics_group_inherits_global
            AlbumPlaybackDefault -> Res.string.diagnostics_album_playback_default
            GlobalAtGroupBoundary -> Res.string.diagnostics_global_at_group_boundary
            GlobalPlayerSettings -> Res.string.diagnostics_global_player_settings
            TrackBreak -> Res.string.diagnostics_track_break
        },
    )

    companion object {
        fun of(value: Boolean): NaviampDiagnosticValue = if (value) Yes else No
    }
}

/** Builds a diagnostics section, recording which values Core words in the selected language. */
class NaviampDiagnosticsSectionBuilder(private val title: String) {
    private val rows = mutableListOf<Pair<String, String>>()
    private val valueLabels = mutableMapOf<Int, NaviampLabel>()

    /** A value shown verbatim: a name, a number, library metadata or a provider's own text. */
    fun row(label: String, value: String) {
        rows += label to value
    }

    /** A value worded in the selected language; [raw] is the stable value kept in the row. */
    fun row(label: String, value: NaviampLabel, raw: String) {
        valueLabels[rows.size] = value
        rows += label to raw
    }

    fun row(label: String, value: NaviampDiagnosticValue) = row(label, value.label, value.raw)

    fun row(label: String, value: Boolean) = row(label, NaviampDiagnosticValue.of(value))

    /** Rows whose values are shown verbatim, such as a host's own facts. */
    fun rows(more: List<Pair<String, String>>) {
        rows += more
    }

    fun build(): NaviampDiagnosticsSectionUi = NaviampDiagnosticsSectionUi(title, rows.toList(), valueLabels.toMap())
}

/** A crossfade transition and its length, such as "Crossfade: 3s", in the selected language. */
fun naviampDiagnosticCrossfade(seconds: Int): NaviampLabel =
    naviampLabel(Res.string.radio_status, naviampLabel(Res.string.diagnostics_crossfade), "${seconds}s")

/** A gapless transition, in the selected language. */
fun naviampDiagnosticGapless(): NaviampLabel = naviampLabel(Res.string.diagnostics_gapless)

fun naviampDiagnosticsSection(title: String, build: NaviampDiagnosticsSectionBuilder.() -> Unit): NaviampDiagnosticsSectionUi =
    NaviampDiagnosticsSectionBuilder(title).apply(build).build()

/** Section titles and row labels Core writes into its diagnostics; they are stable English identifiers. */
private val CoreDiagnosticLabels: Map<String, StringResource> by lazy {
    mapOf(
        "Application" to Res.string.diagnostics_application,
        "Version" to Res.string.diagnostics_version,
        "Build" to Res.string.diagnostics_build,
        "Route" to Res.string.diagnostics_route,
        "Now Playing open" to Res.string.diagnostics_now_playing_open,
        "Connection" to Res.string.diagnostics_connection,
        "Server" to Res.string.diagnostics_server,
        "Username" to Res.string.diagnostics_username,
        "Provider" to Res.string.diagnostics_provider,
        "Provider cache namespace" to Res.string.diagnostics_provider_cache_namespace,
        "Source ID" to Res.string.diagnostics_source_id,
        "Connected" to Res.string.diagnostics_connected,
        "Status" to Res.string.diagnostics_status,
        "Server version" to Res.string.diagnostics_server_version,
        "Saved connections" to Res.string.diagnostics_saved_connections,
        "Selected libraries" to Res.string.diagnostics_selected_libraries,
        "Connection attempts" to Res.string.diagnostics_connection_attempts,
        "Library" to Res.string.diagnostics_library,
        "View" to Res.string.diagnostics_view,
        "Syncing" to Res.string.diagnostics_syncing,
        "Search query" to Res.string.diagnostics_search_query,
        "Loaded artists" to Res.string.diagnostics_loaded_artists,
        "Loaded albums" to Res.string.diagnostics_loaded_albums,
        "Loaded songs" to Res.string.diagnostics_loaded_songs,
        "Indexed artists" to Res.string.diagnostics_indexed_artists,
        "Indexed albums" to Res.string.diagnostics_indexed_albums,
        "Indexed tracks" to Res.string.diagnostics_indexed_tracks,
        "Playback" to Res.string.diagnostics_playback,
        "State" to Res.string.diagnostics_state,
        "Track ID" to Res.string.diagnostics_track_id,
        "Title" to Res.string.diagnostics_title,
        "Artist" to Res.string.diagnostics_artist,
        "Album" to Res.string.diagnostics_album,
        "Audio" to Res.string.diagnostics_audio,
        "Position" to Res.string.diagnostics_position,
        "Duration" to Res.string.diagnostics_duration,
        "Queue" to Res.string.diagnostics_queue,
        "Shuffle" to Res.string.diagnostics_shuffle,
        "Repeat" to Res.string.diagnostics_repeat,
        "Volume" to Res.string.diagnostics_volume,
        "Stream quality" to Res.string.diagnostics_stream_quality,
        "Gapless" to Res.string.diagnostics_gapless,
        "Crossfade" to Res.string.diagnostics_crossfade,
        "Track sidecars" to Res.string.diagnostics_track_sidecars,
        "Waveform" to Res.string.diagnostics_waveform,
        "Embedded tags" to Res.string.diagnostics_embedded_tags,
        "Lyrics" to Res.string.diagnostics_lyrics,
        "Lyrics synced" to Res.string.diagnostics_lyrics_synced,
        "Lyrics karaoke cues" to Res.string.diagnostics_lyrics_karaoke_cues,
        "Lyrics offset" to Res.string.diagnostics_lyrics_offset,
        "Visualizer" to Res.string.diagnostics_visualizer,
        "Selected visualizer" to Res.string.diagnostics_selected_visualizer,
        "Related tracks" to Res.string.diagnostics_related_tracks,
        "Stream metadata title" to Res.string.diagnostics_stream_metadata_title,
        "Stream metadata" to Res.string.diagnostics_stream_metadata,
        "Playback engine" to Res.string.diagnostics_playback_engine,
        "Playback profile" to Res.string.diagnostics_playback_profile,
        "Provider features" to Res.string.diagnostics_provider_features,
        "Database" to Res.string.diagnostics_database,
        "File size" to Res.string.diagnostics_file_size,
        "Saved sources" to Res.string.diagnostics_saved_sources,
        "Playback sessions" to Res.string.diagnostics_playback_sessions,
        "Pending provider actions" to Res.string.diagnostics_pending_provider_actions,
        "Refused provider actions" to Res.string.diagnostics_refused_provider_actions,
        "Storage" to Res.string.diagnostics_storage,
        "Images" to Res.string.diagnostics_images,
        "Provider responses" to Res.string.diagnostics_provider_responses,
        "Audio cache" to Res.string.diagnostics_audio_cache,
        "Downloads" to Res.string.diagnostics_downloads,
        "Waveforms" to Res.string.diagnostics_waveforms,
        "Hot images" to Res.string.diagnostics_hot_images,
        "Image budget" to Res.string.diagnostics_image_budget,
        "Audio budget" to Res.string.diagnostics_audio_budget,
        "Waveform budget" to Res.string.diagnostics_waveform_budget,
        "Hot image budget" to Res.string.diagnostics_hot_image_budget,
        "Audio cache directory" to Res.string.diagnostics_audio_cache_directory,
        "Download directory" to Res.string.diagnostics_download_directory,
        "Recent API calls" to Res.string.diagnostics_recent_api_calls,
        "Error" to Res.string.diagnostics_error,
        "Streaming transcode" to Res.string.diagnostics_streaming_transcode,
        "Download transcode" to Res.string.diagnostics_download_transcode,
        "Artist radio" to Res.string.diagnostics_artist_radio,
        "Album radio" to Res.string.diagnostics_album_radio,
        "Track radio" to Res.string.diagnostics_track_radio,
        "Track favorites" to Res.string.diagnostics_track_favorites,
        "Artist favorites" to Res.string.diagnostics_artist_favorites,
        "Album favorites" to Res.string.diagnostics_album_favorites,
        "Track ratings" to Res.string.diagnostics_track_ratings,
        "Play reporting" to Res.string.diagnostics_play_reporting,
        "Smart playlists" to Res.string.diagnostics_smart_playlists,
        "Sonic similarity" to Res.string.diagnostics_sonic_similarity,
        "Custom profile active" to Res.string.diagnostics_custom_profile_active,
        "Queue group" to Res.string.diagnostics_queue_group,
        "Profile target" to Res.string.diagnostics_profile_target,
        "Transition override" to Res.string.diagnostics_transition_override,
        "ReplayGain override" to Res.string.diagnostics_replay_gain_override,
        "Resolved ReplayGain" to Res.string.diagnostics_resolved_replay_gain,
        "ReplayGain source" to Res.string.diagnostics_replay_gain_source,
        "Shuffled group" to Res.string.diagnostics_shuffled_group,
        "Next transition source" to Res.string.diagnostics_next_transition_source,
        "Next transition" to Res.string.diagnostics_next_transition,
        "Session load total" to Res.string.diagnostics_session_load_total,
        "Session load source" to Res.string.diagnostics_session_load_source,
        "Session plan total" to Res.string.diagnostics_session_plan_total,
        "Session save total" to Res.string.diagnostics_session_save_total,
        "Session database read" to Res.string.diagnostics_session_database_read,
        "Session JSON decode" to Res.string.diagnostics_session_json_decode,
        "Session JSON encode" to Res.string.diagnostics_session_json_encode,
        "Session database write" to Res.string.diagnostics_session_database_write,
        "Session payload characters" to Res.string.diagnostics_session_payload_characters,
        "Session queue rewritten" to Res.string.diagnostics_session_queue_rewritten,
    )
}
