package app.ftbtv.desktop.components

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.ui.theme.FtColors

/** "Downloading · 42%", "Searching for a release…" (same copy as the TV app). */
fun jobStatusText(status: JobStatus, progress: Float?, message: String?): String = when (status) {
    JobStatus.Queued -> "Queued"
    JobStatus.Searching -> "Searching for a release…"
    JobStatus.Downloading -> "Downloading" + (progress?.let { " · ${(it * 100).toInt()}%" } ?: "…")
    JobStatus.Ready -> "Ready to play"
    JobStatus.Failed -> message ?: "Failed"
    JobStatus.Unknown -> message ?: "Working on it…"
}

@Immutable
data class JobPresentation(val kind: String, val status: String, val color: Color)

fun presentJob(job: Job): JobPresentation {
    val kind = when (job.kind) {
        JobKind.Request -> "Request"
        JobKind.Play -> "Playback"
        JobKind.Follow -> "New episode (followed)"
        JobKind.Unknown -> "Job"
    }
    val color = when (job.status) {
        JobStatus.Ready -> FtColors.Success
        JobStatus.Failed -> FtColors.Error
        JobStatus.Downloading, JobStatus.Searching -> FtColors.Accent
        else -> FtColors.TextSecondary
    }
    return JobPresentation(kind, jobStatusText(job.status, job.progress, job.message), color)
}
