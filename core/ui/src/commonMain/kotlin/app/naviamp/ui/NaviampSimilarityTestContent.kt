package app.naviamp.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.naviamp.domain.radio.*
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun NaviampSimilarityTestContent(
    colors: NaviampColors,
    test: NaviampSimilarityTestUi,
    onTest: (() -> Unit)?,
    radio: RadioBuildDiagnostics? = null,
    keepEnabledWhileRunning: Boolean = false,
) {
    val running = test.state == SimilarityTestState.Running
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
        Text(stringResource(Res.string.similarity_test_help), color = colors.secondaryText)
        TextButton(
            onClick = { open = true; if (!running) onTest?.invoke() },
            enabled = onTest != null && (keepEnabledWhileRunning || !running),
        ) {
            Text(stringResource(if (running) Res.string.tv_loading else Res.string.similarity_test))
        }
    }
    if (open) {
        NaviampSimilarityTestDialog(colors, test, radio) { open = false }
    }
}

/** What the last similarity test found, and the reason Radio last failed. */
@Composable
internal fun NaviampSimilarityTestDialog(
    colors: NaviampColors,
    test: NaviampSimilarityTestUi,
    radio: RadioBuildDiagnostics?,
    onDismiss: () -> Unit,
) {
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.similarity_test)) },
        containerColor = colors.controlSurface,
        titleContentColor = colors.primaryText,
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SimilarityReportContent(colors, test, radio)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.common_close)) }
        },
    )
}

@Composable
private fun SimilarityReportContent(colors: NaviampColors, test: NaviampSimilarityTestUi, radio: RadioBuildDiagnostics?) {
    when (test.state) {
        SimilarityTestState.Running -> Text(stringResource(Res.string.tv_loading), color = colors.secondaryText)
        SimilarityTestState.NoSeed -> Text(stringResource(Res.string.similarity_no_seed), color = colors.secondaryText)
        SimilarityTestState.Failed -> Text(stringResource(Res.string.similarity_failed), color = colors.secondaryText)
        else -> Unit
    }
    test.report?.let { report ->
        Text(stringResource(Res.string.similarity_seed, report.seed.title), color = colors.primaryText)
        report.seed.artistName.takeIf { it.isNotBlank() }?.let { Text(it, color = colors.secondaryText) }
        Text(stringResource(when (report.support) {
            SimilaritySupport.Advertised -> Res.string.similarity_support_ready
            SimilaritySupport.Missing -> Res.string.similarity_support_missing
            null -> Res.string.similarity_support_unknown
        }), color = colors.secondaryText)
        report.supportFailure?.let { SimilarityResultText(colors, it) }
        SimilarityAdminContent(colors, report.admin)
        Text(stringResource(Res.string.settings_related_sonic_similarity), color = colors.primaryText)
        SimilarityResultText(colors, report.sonic)
        Text(stringResource(Res.string.similarity_regular), color = colors.primaryText)
        SimilarityResultText(colors, report.regular)
        if (report.support != SimilaritySupport.Advertised || report.sonic.kind != SimilarityResultKind.Matches) {
            Text(stringResource(if (report.sonic.kind == SimilarityResultKind.Empty)
                Res.string.similarity_empty_help else Res.string.similarity_setup), color = colors.secondaryText)
        }
    }
    radio?.let {
        Text(radioNoticeText(it), color = colors.secondaryText)
    }
}

@Composable
private fun SimilarityAdminContent(colors: NaviampColors, admin: SimilarityAdminDiagnostics) {
    Text(stringResource(Res.string.similarity_admin_title), color = colors.primaryText)
    if (admin.status != SimilarityAdminStatus.Available) {
        Text(stringResource(when (admin.status) {
            SimilarityAdminStatus.NotAdmin -> Res.string.similarity_admin_required
            SimilarityAdminStatus.NativeLoginRequired -> Res.string.similarity_admin_login
            SimilarityAdminStatus.Unavailable -> Res.string.similarity_admin_unavailable
            SimilarityAdminStatus.TimedOut -> Res.string.similarity_timeout
            else -> Res.string.similarity_admin_failed
        }), color = colors.secondaryText)
    }
    admin.httpStatus?.let {
        Text(stringResource(Res.string.similarity_protocol_codes, it.toString(), "—"), color = colors.secondaryText)
    }
    admin.pluginsEnabled?.let {
        Text(stringResource(if (it) Res.string.similarity_admin_plugins_enabled else Res.string.similarity_admin_plugins_disabled),
            color = colors.secondaryText)
    }
    admin.externalServicesEnabled?.let {
        Text(stringResource(if (it) Res.string.similarity_admin_external_enabled else Res.string.similarity_admin_external_disabled),
            color = colors.secondaryText)
    }
    admin.agents?.takeIf { it.isNotEmpty() }?.let {
        Text(stringResource(Res.string.similarity_admin_agents, it.joinToString(", ")), color = colors.secondaryText)
    }
    admin.plugins?.let { plugins ->
        if (plugins.isEmpty()) Text(stringResource(Res.string.similarity_admin_empty), color = colors.secondaryText)
        plugins.forEach { plugin ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(plugin.name, color = colors.primaryText)
                Text(listOfNotNull(plugin.id, plugin.version).joinToString(" · "), color = colors.secondaryText)
                plugin.enabled?.let {
                    Text(stringResource(if (it) Res.string.similarity_admin_plugin_enabled else Res.string.similarity_admin_plugin_disabled),
                        color = colors.secondaryText)
                }
                if (plugin.hasError) Text(stringResource(Res.string.similarity_admin_plugin_error), color = colors.secondaryText)
            }
        }
    }
}

@Composable
private fun SimilarityResultText(colors: NaviampColors, result: SimilarityEndpointResult) {
    val text = when (result.kind) {
        SimilarityResultKind.Matches -> stringResource(Res.string.similarity_matches, result.count)
        SimilarityResultKind.Empty -> stringResource(Res.string.similarity_empty)
        SimilarityResultKind.Unsupported -> stringResource(Res.string.settings_related_requires_support)
        SimilarityResultKind.TimedOut -> stringResource(Res.string.similarity_timeout)
        SimilarityResultKind.Failed -> stringResource(Res.string.similarity_failed)
    }
    Text(text, color = colors.secondaryText)
    result.tracks.forEach { track ->
        Column(Modifier.padding(vertical = 4.dp)) {
            Text(track.title, color = colors.primaryText)
            track.artist?.takeIf { it.isNotBlank() }?.let { Text(it, color = colors.secondaryText) }
        }
    }
    if (result.httpStatus != null || result.serverCode != null) {
        Text(stringResource(Res.string.similarity_protocol_codes,
            result.httpStatus?.toString() ?: "—", result.serverCode?.toString() ?: "—"), color = colors.secondaryText)
    }
}

@Composable
private fun radioNoticeText(result: RadioBuildDiagnostics): String {
    val detail = stringResource(when (result.outcome) {
        RadioBuildOutcome.TimedOut -> Res.string.similarity_timeout
        RadioBuildOutcome.Unsupported -> Res.string.settings_related_requires_support
        RadioBuildOutcome.Empty -> Res.string.similarity_radio_empty
        RadioBuildOutcome.Failed -> Res.string.similarity_failed
        RadioBuildOutcome.Offline -> Res.string.radio_offline
    })
    val label = stringResource(if (result.autoplay) Res.string.settings_related_sonic_autoplay
        else Res.string.settings_experience_related_tracks_title)
    return stringResource(Res.string.radio_status, label, detail)
}

@Composable
fun NaviampRadioNotice(
    colors: NaviampColors,
    result: RadioBuildDiagnostics,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    systemInsets: WindowInsets = WindowInsets.safeDrawing,
    onLifetime: (NaviampTimedNoticeAction, Long?) -> Unit = { _, _ -> },
) {
    // Shown above the inset-aware shell at the bottom edge, so only the bottom and side bars can overlap it.
    Row(
        modifier.timedNotice(result, onLifetime).background(colors.background)
            .naviampContentInsets(systemInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(radioNoticeText(result), color = colors.primaryText,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
        TextButton(onClick = onDismiss) { Text(stringResource(Res.string.common_close)) }
    }
}
