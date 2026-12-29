package app.naviamp.domain.playback

/**
 * Live sources cannot finish normally. Finite sources require evidence of truncation: byte counts,
 * or [interrupted] from the owner of a download whose length is unknown.
 */
fun bassStreamEndState(
    fileSizeBytes: Long?,
    audioEndBytes: Long?,
    downloadedBytes: Long?,
    connected: Long?,
    isLive: Boolean = false,
    interrupted: Boolean = false,
): PlaybackState = if (isLive || interrupted || (
    fileSizeBytes != null && fileSizeBytes > 0 &&
    audioEndBytes != null && audioEndBytes > 0 && audioEndBytes <= fileSizeBytes &&
    downloadedBytes != null && downloadedBytes >= 0 && downloadedBytes < audioEndBytes && connected == 0L
)) PlaybackState.Error("BASS playback failed.") else PlaybackState.Finished
