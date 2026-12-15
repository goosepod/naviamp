package app.naviamp.ui

import androidx.compose.runtime.Composable
import app.naviamp.domain.cache.DownloadJobStatus
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** One line describing a download job's progress in the selected language. */
@Composable
internal fun downloadJobStatusText(job: NaviampDownloadJobUi): String = when (job.status) {
    DownloadJobStatus.Queued -> stringResource(Res.string.downloads_job_queued)
    DownloadJobStatus.Running -> stringResource(Res.string.downloads_job_running, job.completedCount, job.totalCount)
    DownloadJobStatus.Completed -> stringResource(Res.string.downloads_job_completed,
        pluralStringResource(Res.plurals.tv_track_count, job.totalCount, job.totalCount))
    DownloadJobStatus.Failed -> if (job.failureMessage == app.naviamp.domain.cache.DownloadStorageLimitExceededMessage) {
        stringResource(Res.string.downloads_job_storage_limit, job.completedCount, job.totalCount)
    } else {
        stringResource(Res.string.downloads_job_failed, job.completedCount, job.totalCount)
    }
    DownloadJobStatus.Cancelled -> stringResource(Res.string.downloads_job_cancelled, job.completedCount, job.totalCount)
}
/** Why a track in a download job failed: Naviamp's own storage limit in the selected language, or the provider's message. */
@Composable
internal fun downloadFailureText(message: String?): String = when (message) {
    null -> stringResource(Res.string.downloads_job_download_failed)
    app.naviamp.domain.cache.DownloadStorageLimitExceededMessage -> stringResource(Res.string.downloads_status_storage_limit)
    else -> message
}

/** A job's title: the collection it keeps downloaded, worded in the selected language, or its own label. */
@Composable
internal fun downloadJobTitle(job: NaviampDownloadJobUi): String = when (job.keptCollectionKind) {
    null -> job.label
    app.naviamp.domain.cache.KeepDownloadedCollectionKind.Favorites ->
        stringResource(Res.string.downloads_job_keeping, stringResource(Res.string.downloads_collection_favorites))
    else -> stringResource(Res.string.downloads_job_keeping, job.label)
}
