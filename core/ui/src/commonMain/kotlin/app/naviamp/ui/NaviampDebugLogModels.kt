package app.naviamp.ui

import app.naviamp.domain.diagnostics.NaviampIncidentKind

/** What Settings → Debugging shows about the local debug log. */
data class NaviampDebugLogSummaryUi(
    val lastIncidentEpochMillis: Long? = null,
    val lastIncidentKind: NaviampIncidentKind? = null,
)

/** One immutable report snapshot; copy, share and save always send exactly [text]. */
data class NaviampDebugReportUi(
    val snapshotId: Long,
    val text: String,
    val saveInsteadOfShare: Boolean,
)

data class NaviampCrashNoticeUi(
    val incidentId: String,
    val kind: NaviampIncidentKind,
)

data class NaviampDebugReportActions(
    val onClose: () -> Unit,
    val onShare: (snapshotId: Long) -> Unit,
)

data class NaviampCrashNoticeActions(
    val onOpen: () -> Unit,
    val onDismiss: () -> Unit,
)
