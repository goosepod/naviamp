package app.naviamp.domain.audio

import app.naviamp.audiotags.readAudioFileTags
import app.naviamp.audiotags.AudioFileTags
import app.naviamp.audiotags.AudioFileByteSourceOpener
import app.naviamp.domain.playback.PlaybackLocalAudio
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * Reads embedded tags from a downloaded or cached file through the host's positional file reads.
 * Only the header and tail ranges the shared reader asks for are read.
 */
class LocalAudioFileTagReader(
    private val opener: AudioFileByteSourceOpener,
    private val ioContext: CoroutineContext = Dispatchers.IO,
) : AudioTagReader {
    override suspend fun read(localAudio: PlaybackLocalAudio): List<AudioTag> =
        readFile(localAudio)?.tags.orEmpty()

    suspend fun readFile(localAudio: PlaybackLocalAudio): AudioFileTags? =
        withContext(ioContext) {
            try {
                opener.open(localAudio.path)?.use(::readAudioFileTags)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null // An unreadable file has no tags; playback continues.
            }
        }
}
