package app.naviamp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The card that keeps the actions which delete local data apart from ordinary rows. */
internal const val NaviampSettingsDestructiveDataTag = "settings.destructive_data"

private val DestructiveDataSettings = setOf(
    NaviampSettingIds.DiagnosticsClearCache,
    NaviampSettingIds.DiagnosticsClearLibrary,
    NaviampSettingIds.DiagnosticsResetDatabase,
)

/** What a row asks before it deletes something. */
private class Confirmation(
    val title: StringResource?,
    val message: StringResource,
    val confirm: StringResource,
    val run: () -> Unit,
)

@Composable
internal fun NaviampSettingsAboutDiagnosticsPage(
    context: NaviampSettingsContext,
    about: NaviampAboutUi,
    diagnostics: NaviampDiagnosticsUi,
    debugLog: NaviampDebugLogSummaryUi,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onOpenDebugReport: (() -> Unit)?,
    onClearDebugLog: (() -> Unit)?,
    onOpenStatsForNerds: (() -> Unit)?,
    onClearCache: (() -> Unit)?,
    onClearLibrary: (() -> Unit)?,
    onRefreshLibrary: (() -> Unit)?,
    onResetDatabase: (() -> Unit)?,
    runningMaintenance: NaviampSettingId?,
    onOpenNested: (NaviampSettingId) -> Unit,
) {
    var confirmation by remember { mutableStateOf<Confirmation?>(null) }

    @Composable
    fun row(setting: NaviampSettingDefinition) {
        val id = setting.id
        val title = stringResource(setting.title)
        val summary = if (id == runningMaintenance) stringResource(Res.string.discovery_action_busy) else setting.summaryText(context)
        val isFree = runningMaintenance == null || setting.section != NaviampSettingsSections.LocalData

        @Composable
        fun action(run: (() -> Unit)?, rowSummary: String? = summary) =
            NaviampSettingActionRow(id, title, rowSummary, enabled = run != null && isFree) { run?.invoke() }

        @Composable
        fun destructive(run: (() -> Unit)?, confirmTitle: StringResource?, message: StringResource, confirm: StringResource) =
            NaviampSettingActionRow(id, title, summary, destructive = true, enabled = run != null && isFree) {
                run?.let { confirmation = Confirmation(confirmTitle, message, confirm, it) }
            }

        when (id) {
            NaviampSettingIds.AboutVersion -> NaviampSettingInfoRow(
                id, title,
                stringResource(Res.string.settings_about_version_build, about.version, about.buildNumber),
            )
            NaviampSettingIds.AboutInstallSource ->
                NaviampSettingInfoRow(id, title, LocalNaviampInstallEnvironment.current.installation.source.label())
            NaviampSettingIds.AboutUpdateOffer -> UpdateOffer(id, title, about.version)
            NaviampSettingIds.AboutThanks,
            NaviampSettingIds.AboutLicenses,
            NaviampSettingIds.AboutChangelog,
            -> NaviampSettingActionRow(id, title, summary) { onOpenNested(id) }
            NaviampSettingIds.AboutFanartTvCredit -> Box(
                Modifier.fillMaxWidth().naviampSettingAnchor(id)
                    .heightIn(min = NaviampMinimumTouchTarget)
                    .padding(horizontal = SettingsRowHorizontalPadding, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) { FanartTvCredit(LocalNaviampSettingsColors.current) }

            NaviampSettingIds.DiagnosticsDebugLogging -> NaviampSettingToggleRow(
                id, title, summary, context.playback.debugLoggingEnabled,
            ) { onPlaybackSettingsChanged(context.playback.copy(debugLoggingEnabled = it)) }
            NaviampSettingIds.DiagnosticsDebugLog -> action(onOpenDebugReport, debugLog.lastIncidentText())
            NaviampSettingIds.DiagnosticsClearDebugLog -> destructive(
                onClearDebugLog, null, Res.string.debug_log_clear_confirm, Res.string.common_delete,
            )
            NaviampSettingIds.DiagnosticsReport -> DiagnosticsReport(id, title, diagnostics)
            NaviampSettingIds.DiagnosticsStatsForNerds -> action(onOpenStatsForNerds)

            NaviampSettingIds.DiagnosticsRefreshLibrary -> action(onRefreshLibrary)
            NaviampSettingIds.DiagnosticsClearCache -> destructive(
                onClearCache, Res.string.settings_clear_cache_title,
                Res.string.settings_clear_cache_message, Res.string.settings_clear_cache_confirm,
            )
            NaviampSettingIds.DiagnosticsClearLibrary -> destructive(
                onClearLibrary, Res.string.settings_clear_library_title,
                Res.string.settings_clear_library_message, Res.string.settings_clear_library_confirm,
            )
            NaviampSettingIds.DiagnosticsResetDatabase -> destructive(
                onResetDatabase, Res.string.settings_reset_database_title,
                Res.string.settings_reset_database_message, Res.string.settings_reset_database_confirm,
            )
        }
    }

    val (localData, settings) = NaviampSettingsCatalog.shown(NaviampSettingsCategory.AboutDiagnostics, context)
        .partition { it.section == NaviampSettingsSections.LocalData }
    val (destructive, ordinary) = localData.partition { it.id in DestructiveDataSettings }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        AboutIdentity()
        NaviampSettingsSectionCards(settings) { row(it) }
        NaviampSettingsGroupCard(stringResource(Res.string.settings_local_data_title)) {
            Text(
                stringResource(Res.string.settings_local_data_description),
                color = LocalNaviampSettingsColors.current.secondaryText,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = SettingsRowHorizontalPadding, vertical = 10.dp),
            )
            ordinary.forEach { setting -> key(setting.id) { row(setting) } }
        }
        NaviampSettingsGroupCard(title = null, modifier = Modifier.testTag(NaviampSettingsDestructiveDataTag)) {
            destructive.forEach { setting -> key(setting.id) { row(setting) } }
        }
    }

    confirmation?.let { pending ->
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { confirmation = null },
            title = pending.title?.let { title -> { Text(stringResource(title)) } },
            text = { Text(stringResource(pending.message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmation = null
                    pending.run()
                }) { Text(stringResource(pending.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmation = null }) { Text(stringResource(Res.string.common_cancel)) }
            },
        )
    }
}

/** The app's mark and name above the About rows. */
@Composable
private fun AboutIdentity() {
    val colors = LocalNaviampSettingsColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
    ) {
        Image(painterResource(Res.drawable.naviamp), contentDescription = null, modifier = Modifier.size(78.dp))
        Text("Naviamp", color = colors.primaryText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(Res.string.settings_about_production), color = colors.secondaryText, fontSize = 14.sp)
    }
}

@Composable
private fun NaviampDebugLogSummaryUi.lastIncidentText(): String = lastIncidentEpochMillis?.let {
    stringResource(Res.string.debug_log_summary_last, formatNaviampDateTime(it, includeTime = true, timeZoneId = null))
} ?: stringResource(Res.string.debug_log_summary_none)

/** The newer release found by the update check, with the action that suits this installation. */
@Composable
private fun UpdateOffer(id: NaviampSettingId, title: String, currentVersion: String) {
    val offer = LocalNaviampUpdateOffer.current.value ?: return
    val install = LocalNaviampInstallEnvironment.current
    val uriHandler = LocalUriHandler.current
    val colors = LocalNaviampSettingsColors.current
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().naviampSettingAnchor(id)
            .padding(horizontal = SettingsRowHorizontalPadding, vertical = 12.dp),
    ) {
        SettingsSectionTitle(title, colors)
        Text(
            stringResource(Res.string.misc2_update_available_message, offer.available.name, currentVersion),
            color = colors.secondaryText,
            fontSize = 12.sp,
        )
        if (offer.storePending) {
            Text(stringResource(Res.string.settings_about_update_store_pending), color = colors.secondaryText, fontSize = 12.sp)
        }
        PrimaryButton(offer.route.actionLabel.text(), colors, onClick = { install.open(offer.route, uriHandler::openUri) })
        offer.route.terminalCommand?.let { command ->
            SelectionContainer {
                Text(
                    stringResource(Res.string.settings_about_update_terminal_command, command),
                    color = colors.secondaryText,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsReport(id: NaviampSettingId, title: String, diagnostics: NaviampDiagnosticsUi) {
    val colors = LocalNaviampSettingsColors.current
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        // One item for a screen reader, like the other rows that are only read.
        modifier = Modifier.fillMaxWidth().naviampSettingAnchor(id)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = SettingsRowHorizontalPadding, vertical = 12.dp),
    ) {
        SettingsSectionTitle(title, colors)
        if (diagnostics.sections.isEmpty()) {
            Text(stringResource(Res.string.settings_debugging_empty), color = colors.secondaryText, fontSize = 12.sp)
        }
        diagnostics.sections.forEach { section ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    localizedDiagnosticLabel(section.title),
                    color = colors.secondaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                section.rows.forEachIndexed { index, (label, _) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(localizedDiagnosticLabel(label), color = colors.mutedText, fontSize = 11.sp, modifier = Modifier.weight(0.42f))
                        Text(section.localizedValue(index), color = colors.primaryText, fontSize = 11.sp, modifier = Modifier.weight(0.58f))
                    }
                }
            }
        }
    }
}

/** Thanks, licenses or the changelog, each on a page of its own below About. */
@Composable
internal fun NaviampSettingsAboutDetailPage(setting: NaviampSettingId, about: NaviampAboutUi) {
    val colors = LocalNaviampSettingsColors.current

    @Composable
    fun body(text: String, modifier: Modifier = Modifier) =
        Text(text, color = colors.secondaryText, fontSize = 12.sp, lineHeight = 17.sp, modifier = modifier)

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
    ) {
        when (setting) {
            NaviampSettingIds.AboutThanks -> {
                SettingsSectionTitle(stringResource(Res.string.settings_about_libraries_title), colors)
                about.libraries.forEach { body(it) }
                SettingsSectionTitle(stringResource(Res.string.settings_about_fonts_title), colors)
                Text("Nunito Sans", color = colors.secondaryText, fontSize = 12.sp)
                Text("Inter", color = colors.secondaryText, fontSize = 12.sp)
                SettingsSectionTitle(stringResource(Res.string.settings_about_audio_title), colors)
                Text("BASS audio library", color = colors.secondaryText, fontSize = 12.sp)
                SettingsSectionTitle(stringResource(Res.string.settings_about_artwork_title), colors)
                FanartTvCredit(colors)
            }
            NaviampSettingIds.AboutLicenses -> NaviampLegalNotices.forEach { notice ->
                SettingsSectionTitle(notice.localizedTitle(), colors)
                body(notice.body)
            }
            NaviampSettingIds.AboutChangelog -> {
                SettingsSectionTitle(stringResource(Res.string.settings_about_latest_changes_title), colors)
                if (about.changelog.isEmpty()) body(stringResource(Res.string.settings_about_empty_changelog))
                about.changelog.forEach { section ->
                    Text(section.title, color = colors.primaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    section.entries.forEach { entry ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            Text("•", color = colors.primaryText, fontSize = 12.sp)
                            body(entry, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
