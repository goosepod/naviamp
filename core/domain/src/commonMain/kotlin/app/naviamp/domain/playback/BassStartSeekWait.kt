package app.naviamp.domain.playback

/**
 * Decides how long a start seek keeps retrying. A stream whose server ignores byte ranges can only
 * seek once the download reaches the target, which on a slow connection takes longer than any fixed
 * window. Keep waiting while the download advances, and give up after [stallLimitMillis] without
 * progress or once the whole file has arrived.
 */
data class BassStartSeekWait(
    val stallLimitMillis: Long = DefaultStartSeekStallLimitMillis,
    val lastDownloadedBytes: Long? = null,
    val stalledMillis: Long = 0,
) {
    val shouldKeepWaiting: Boolean get() = stalledMillis < stallLimitMillis

    /** Records one failed seek attempt after [elapsedMillis], with the native download position. */
    fun afterFailedAttempt(elapsedMillis: Long, downloadedBytes: Long?, fileSizeBytes: Long?): BassStartSeekWait {
        val downloadComplete = downloadedBytes != null && fileSizeBytes != null && fileSizeBytes > 0 &&
            downloadedBytes >= fileSizeBytes
        if (downloadComplete) return copy(lastDownloadedBytes = downloadedBytes, stalledMillis = stallLimitMillis)
        val advanced = downloadedBytes != null && downloadedBytes > (lastDownloadedBytes ?: -1L)
        return if (advanced) {
            copy(lastDownloadedBytes = downloadedBytes, stalledMillis = 0)
        } else {
            copy(stalledMillis = stalledMillis + elapsedMillis)
        }
    }
}

const val DefaultStartSeekStallLimitMillis = 8_000L
