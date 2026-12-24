package app.naviamp.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.diagnostics.NaviampIncidentKind
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.common_close
import app.naviamp.ui.generated.resources.crash_notice_memory
import app.naviamp.ui.generated.resources.crash_notice_unexpected
import app.naviamp.ui.generated.resources.crash_notice_view_report
import app.naviamp.ui.generated.resources.debug_report_copied
import app.naviamp.ui.generated.resources.debug_report_copy
import app.naviamp.ui.generated.resources.debug_report_privacy_note
import app.naviamp.ui.generated.resources.debug_report_save
import app.naviamp.ui.generated.resources.debug_report_share
import app.naviamp.ui.generated.resources.debug_report_title
import org.jetbrains.compose.resources.stringResource

/** The immutable report snapshot: copy, share (mobile) or save (Desktop) send exactly its text. */
@Suppress("DEPRECATION")
@Composable
fun NaviampDebugReportContent(
    colors: NaviampColors,
    report: NaviampDebugReportUi,
    actions: NaviampDebugReportActions,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(report.snapshotId) { mutableStateOf(false) }
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = actions.onClose,
        title = { Text(stringResource(Res.string.debug_report_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.debug_report_privacy_note), fontSize = 12.sp)
                if (copied) Text(stringResource(Res.string.debug_report_copied), fontSize = 12.sp, color = colors.accent)
                SelectionContainer(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp)
                        .background(colors.controlSurface)
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                ) {
                    Text(report.text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(report.text))
                    copied = true
                }) { Text(stringResource(Res.string.debug_report_copy)) }
                TextButton(onClick = { actions.onShare(report.snapshotId) }) {
                    Text(stringResource(if (report.saveInsteadOfShare) Res.string.debug_report_save else Res.string.debug_report_share))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onClose) { Text(stringResource(Res.string.common_close)) }
        },
    )
}

/** One-time notice after an unexpected exit. */
@Composable
fun NaviampCrashNotice(
    colors: NaviampColors,
    notice: NaviampCrashNoticeUi,
    actions: NaviampCrashNoticeActions,
    modifier: Modifier = Modifier,
) {
    val message = when (notice.kind) {
        NaviampIncidentKind.UnexpectedClose -> Res.string.crash_notice_unexpected
        NaviampIncidentKind.ForegroundMemoryKill -> Res.string.crash_notice_memory
    }
    Row(
        // NaviampBottomNoticeStack keeps the notice above the system navigation bar.
        modifier.background(colors.background).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(message), color = colors.primaryText,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
        TextButton(onClick = actions.onOpen) { Text(stringResource(Res.string.crash_notice_view_report)) }
        TextButton(onClick = actions.onDismiss) { Text(stringResource(Res.string.common_close)) }
    }
}
