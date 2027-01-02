package app.naviamp.presentation

import app.naviamp.domain.cache.StorageCacheStats
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.settings.streamQualityForNetwork
import app.naviamp.ui.NaviampAppShellUiState
import app.naviamp.ui.NaviampDiagnosticsSectionUi
import app.naviamp.ui.NaviampDiagnosticValue
import app.naviamp.ui.NaviampDiagnosticsSectionBuilder
import app.naviamp.ui.NaviampDiagnosticsUi
import app.naviamp.ui.naviampDiagnosticsSection
import app.naviamp.ui.bytesLabel
import app.naviamp.ui.label
import kotlin.math.roundToInt

data class NaviampCoreDiagnosticsSnapshot(
    val platformRows: List<Pair<String, String>> = emptyList(),
    val storage: StorageCacheStats? = null,
)

fun interface NaviampCoreDiagnosticsPort {
    fun snapshot(): NaviampCoreDiagnosticsSnapshot
}

fun emptyNaviampCoreDiagnosticsPort() = NaviampCoreDiagnosticsPort { NaviampCoreDiagnosticsSnapshot() }

/** Shared refresh and failure policy around narrow host diagnostic facts. */
class NaviampCoreCachedDiagnosticsPort(
    private val platformRows: () -> List<Pair<String, String>>,
    private val storageStats: () -> StorageCacheStats,
    private val nowEpochMillis: () -> Long,
    private val refreshIntervalMillis: Long = 2_000L,
) : NaviampCoreDiagnosticsPort {
    private var cachedAt = Long.MIN_VALUE
    private var cachedStorage: StorageCacheStats? = null
    private var attempted = false

    override fun snapshot(): NaviampCoreDiagnosticsSnapshot {
        val now = nowEpochMillis()
        if (!attempted || now - cachedAt >= refreshIntervalMillis) {
            cachedStorage = runCatching(storageStats).getOrNull()
            cachedAt = now
            attempted = true
        }
        return NaviampCoreDiagnosticsSnapshot(platformRows = platformRows(), storage = cachedStorage)
    }
}

internal fun naviampCoreDiagnostics(
    shell: NaviampAppShellUiState,
    provider: MediaProvider?,
    sidecars: NaviampCoreNowPlayingSidecars,
    playbackEngineRows: List<Pair<String, String>>,
    playbackProfile: NaviampDiagnosticsSectionUi? = null,
    external: NaviampCoreDiagnosticsSnapshot,
    connectionAttemptRows: List<Pair<String, String>> = emptyList(),
): NaviampDiagnosticsUi {
    val connection = shell.connectionSettings.connection
    val currentConnection = connection.savedConnections.firstOrNull { it.current }
    val nowPlaying = shell.nowPlaying
    val settings = shell.playback.settings
    val streamMetadata = sidecars.streamMetadata
    val storage = external.storage
    val sections = mutableListOf<NaviampDiagnosticsSectionUi>()

    sections += naviampDiagnosticsSection("Application") {
        row("Version", shell.general.about.version)
        row("Build", shell.general.about.buildNumber)
        row("Route", shell.shellChrome.selectedRoute.name)
        row("Now Playing open", shell.shellChrome.nowPlayingOpen)
        rows(external.platformRows)
    }
    sections += naviampDiagnosticsSection("Connection") {
        rowOr("Server", currentConnection?.serverUrl ?: connection.form.serverUrl, NaviampDiagnosticValue.NotSet)
        rowOr("Username", currentConnection?.username ?: connection.form.username, NaviampDiagnosticValue.NotSet)
        rowOr("Provider", provider?.displayName, NaviampDiagnosticValue.NotConnected)
        rowOr("Provider cache namespace", provider?.cacheNamespace, NaviampDiagnosticValue.NotConnected)
        rowOr("Source ID", shell.connectionSettings.currentSourceId, NaviampDiagnosticValue.None)
        row("Connected", connection.connected)
        connection.status?.let { status -> row("Status", status.label(), status.toString()) }
            ?: row("Status", NaviampDiagnosticValue.None)
        rowOr("Server version", connection.serverVersion, NaviampDiagnosticValue.Unknown)
        row("Saved connections", connection.savedConnections.size.toString())
        when (val summary = currentConnection?.selectedLibrarySummary) {
            null -> row("Selected libraries", NaviampDiagnosticValue.Unknown)
            else -> rowOr("Selected libraries", summary, NaviampDiagnosticValue.All)
        }
    }
    if (connectionAttemptRows.isNotEmpty()) {
        sections += naviampDiagnosticsSection("Connection attempts") { rows(connectionAttemptRows) }
    }
    sections += naviampDiagnosticsSection("Library") {
        row("View", shell.library.selectedView.name)
        row("Syncing", shell.library.selectedCatalog.syncStatus.isSyncing)
        shell.library.selectedCatalog.syncStatus.message?.let { status -> row("Status", status, status.toString()) }
            ?: row("Status", NaviampDiagnosticValue.Idle)
        rowOr("Search query", shell.library.selectedCatalog.query, NaviampDiagnosticValue.None)
        row("Loaded artists", shell.library.artists.itemsTotal.toString())
        row("Loaded albums", shell.library.albums.itemsTotal.toString())
        row("Loaded songs", shell.library.songs.tracks.size.toString())
        rowOr("Indexed artists", storage?.libraryArtistCount?.toString(), NaviampDiagnosticValue.Unknown)
        rowOr("Indexed albums", storage?.libraryAlbumCount?.toString(), NaviampDiagnosticValue.Unknown)
        rowOr("Indexed tracks", storage?.libraryTrackCount?.toString(), NaviampDiagnosticValue.Unknown)
    }
    sections += naviampDiagnosticsSection("Playback") {
        val state = nowPlaying?.playbackState
        val remoteState = nowPlaying?.stateLabel
        when {
            state != null -> row("State", state.label(), state.toString())
            !remoteState.isNullOrBlank() -> row("State", remoteState)
            else -> row("State", NaviampDiagnosticValue.Idle)
        }
        rowOr("Track ID", nowPlaying?.id, NaviampDiagnosticValue.None)
        rowOr("Title", nowPlaying?.title, NaviampDiagnosticValue.None)
        rowOr("Artist", nowPlaying?.subtitle, NaviampDiagnosticValue.None)
        if (nowPlaying == null) row("Album", NaviampDiagnosticValue.None)
        else rowOr("Album", nowPlaying.albumLine, NaviampDiagnosticValue.Unknown)
        if (nowPlaying == null) row("Audio", NaviampDiagnosticValue.None)
        else rowOr("Audio", nowPlaying.audioInfo, NaviampDiagnosticValue.Unknown)
        rowOr("Position", nowPlaying?.positionSeconds.secondsLabel(), NaviampDiagnosticValue.Unknown)
        rowOr("Duration", nowPlaying?.durationSeconds.secondsLabel(), NaviampDiagnosticValue.Unknown)
        row("Queue", "${(nowPlaying?.backTo?.size ?: 0) + (nowPlaying?.upNext?.size ?: 0) + if (nowPlaying != null) 1 else 0}")
        row("Shuffle", nowPlaying?.shuffleActive == true)
        rowOr("Repeat", nowPlaying?.repeatMode?.name, NaviampDiagnosticValue.Off)
        row("Volume", "${settings.volumePercent}%")
        row("Stream quality", settings.streamQualityForNetwork(isMobileData = false).label())
        row("ReplayGain", settings.replayGainMode.displayName)
        row("Gapless", settings.gaplessEnabled)
        if (settings.crossfadeDurationSeconds > 0) row("Crossfade", "${settings.crossfadeDurationSeconds}s")
        else row("Crossfade", NaviampDiagnosticValue.Off)
    }
    sections += naviampDiagnosticsSection("Track sidecars") {
        rowOr("Waveform", sidecars.waveform?.amplitudes?.size?.toString(), NaviampDiagnosticValue.Unavailable)
        rowOr("Embedded tags", sidecars.audioTags?.size?.toString(), NaviampDiagnosticValue.NotLoaded)
        val lyrics = sidecars.lyrics
        val lyricsStatus = sidecars.lyricsStatus
        when {
            lyrics != null -> row("Lyrics", "${lyrics.source.name} · ${lyrics.lines.size}")
            // A lookup in progress, or a provider message on failure, reads as the Now Playing lyrics view shows it.
            lyricsStatus != null -> row("Lyrics", lyricsStatus, lyricsStatus.toString())
            else -> row("Lyrics", NaviampDiagnosticValue.NotLoaded)
        }
        lyrics?.synced?.let { row("Lyrics synced", it) } ?: row("Lyrics synced", NaviampDiagnosticValue.Unknown)
        rowOr("Lyrics karaoke cues", lyrics?.cueLines?.sumOf { it.cues.size }?.toString(), NaviampDiagnosticValue.Unknown)
        rowOr("Lyrics offset", lyrics?.offsetMillis?.let { "${it}ms" }, NaviampDiagnosticValue.None)
        rowOr("Visualizer", sidecars.visualizerFrame?.bands?.size?.toString(), NaviampDiagnosticValue.Waiting)
        row("Selected visualizer", shell.shellChrome.selectedVisualizer.name)
        row("Related tracks", "${sidecars.relatedTracks.size} (${sidecars.relatedTracksSource.name}, ${sidecars.relatedTracksStatus.name})")
        rowOr("Stream metadata title", streamMetadata.title, NaviampDiagnosticValue.None)
        rowOr(
            "Stream metadata",
            streamMetadata.properties.entries.sortedBy { it.key.lowercase() }.joinToString(", ") { (key, value) -> "$key=$value" },
            NaviampDiagnosticValue.None,
        )
    }
    if (playbackEngineRows.isNotEmpty()) {
        sections += naviampDiagnosticsSection("Playback engine") {
            playbackEngineRows.forEach { (label, value) ->
                // Only the session load source is a fixed Core value; every other engine fact is shown as written.
                val source = SessionLoadSources.firstOrNull { it.raw == value }?.takeIf { label == "Session load source" }
                if (source != null) row(label, source) else row(label, value)
            }
        }
    }
    playbackProfile?.takeIf { it.rows.isNotEmpty() }?.let { sections += it }
    provider?.capabilities?.let { capabilities ->
        sections += naviampDiagnosticsSection("Provider features") { capabilityRows(capabilities) }
    }
    if (storage != null) {
        sections += naviampDiagnosticsSection("Database") {
            row("Database", storage.databaseLabel)
            row("File size", storage.databaseBytes.bytesLabel())
            row("Saved sources", storage.mediaSourceCount.toString())
            row("Playback sessions", storage.playbackSessionCount.toString())
            row("Pending provider actions", storage.pendingProviderActionCount.toString())
            row("Pending listens", storage.pendingListenCount.toString())
            row("Refused provider actions", storage.refusedPendingProviderActionCount.toString())
        }
        sections += naviampDiagnosticsSection("Storage") {
            row("Images", "${storage.imageCount} (${storage.imageBytes.bytesLabel()})")
            row("Provider responses", storage.responseCount.toString())
            row("Audio cache", "${storage.audioCount} (${storage.audioBytes.bytesLabel()})")
            row("Downloads", "${storage.downloadCount} (${storage.downloadBytes.bytesLabel()})")
            row("Waveforms", "${storage.audioWaveformCount} (${storage.audioWaveformBytes.bytesLabel()})")
            row("Lyrics", "${storage.lyricsCount} (${storage.lyricsBytes.bytesLabel()})")
            row("Hot images", "${storage.hotImageCount} (${storage.hotImageBytes.bytesLabel()})")
            row("Image budget", storage.maxImageBytes.bytesLabel())
            row("Audio budget", storage.maxAudioBytes.bytesLabel())
            row("Waveform budget", storage.maxAudioWaveformBytes.bytesLabel())
            row("Hot image budget", storage.maxHotImageBytes.bytesLabel())
            rowOr("Audio cache directory", storage.audioCacheDirectory, NaviampDiagnosticValue.Unknown)
            rowOr("Download directory", storage.downloadDirectory, NaviampDiagnosticValue.Unknown)
        }
    }
    sections += shell.cache.diagnostics.sections
    val apiCalls = provider?.recentApiCalls(50).orEmpty()
    if (apiCalls.isNotEmpty()) {
        sections += naviampDiagnosticsSection("Recent API calls") {
            apiCalls.take(50).forEachIndexed { index, call ->
                row("${index + 1}. ${call.source}", "${if (call.success) "OK" else "ERROR"} · ${call.durationMillis}ms · ${call.endpoint}")
                row("URL", call.sanitizedUrl)
                call.errorMessage?.let { row("Error", it) }
            }
        }
    }
    return NaviampDiagnosticsUi(sections.distinctBy { it.title })
}

private val SessionLoadSources = listOf(NaviampDiagnosticValue.Memory, NaviampDiagnosticValue.Database)

/** A value shown as written, or the worded [fallback] when there is none. */
private fun NaviampDiagnosticsSectionBuilder.rowOr(label: String, value: String?, fallback: NaviampDiagnosticValue) {
    if (value.isNullOrBlank()) row(label, fallback) else row(label, value)
}

private fun Double?.secondsLabel(): String? = this?.let { seconds -> "${(seconds * 10.0).roundToInt() / 10.0}s" }

private fun NaviampDiagnosticsSectionBuilder.capabilityRows(capabilities: ProviderCapabilities) = with(capabilities) {
    row("Streaming transcode", supportsStreamingTranscode)
    row("Download transcode", supportsDownloadTranscode)
    row("Artist radio", supportsArtistRadio)
    row("Album radio", supportsAlbumRadio)
    row("Track radio", supportsTrackRadio)
    row("Track favorites", supportsTrackFavorites)
    row("Artist favorites", supportsArtistFavorites)
    row("Album favorites", supportsAlbumFavorites)
    row("Track ratings", supportsTrackRatings)
    row("Play reporting", supportsPlayReporting)
    row("Smart playlists", supportsSmartPlaylists)
    row("Sonic similarity", supportsSonicSimilarity)
}
