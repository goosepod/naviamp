package app.naviamp.android

import app.naviamp.domain.playback.PlaybackLocalAudio
import java.io.File

/** Native effect: an Android file path as a playable file URI and size. Lookup stays in core storage. */
fun File.toPlaybackLocalAudio(): PlaybackLocalAudio =
    PlaybackLocalAudio(
        path = absolutePath,
        uri = toURI().toString(),
        sizeBytes = if (isFile) length() else null,
    )
