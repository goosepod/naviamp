package app.naviamp.desktop

import app.naviamp.domain.playback.PlaybackLocalAudio
import java.nio.file.Files
import java.nio.file.Path

/** Native effect: a JVM file path as a playable file URI and size. Lookup stays in core storage. */
fun Path.toPlaybackLocalAudio(): PlaybackLocalAudio =
    PlaybackLocalAudio(
        path = toAbsolutePath().toString(),
        uri = toUri().toString(),
        sizeBytes = if (Files.isRegularFile(this)) runCatching { Files.size(this) }.getOrNull() else null,
    )
