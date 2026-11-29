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
    DownloadJobStatus.Failed -> stringResource(Res.string.downloads_job_failed, job.completedCount, job.totalCount)
    DownloadJobStatus.Cancelled -> stringResource(Res.string.downloads_job_cancelled, job.completedCount, job.totalCount)
}