package app.naviamp.domain.playback

/**
 * Whether the stream behind a playback URL was cut off before its end. A stream whose length is
 * unknown, such as a live transcode, looks the same to the native player when it is cut off as when
 * it is complete, so the owner of the download has to say which it was.
 */
interface PlaybackStreamInterruption {
    val isInterrupted: Boolean
}
