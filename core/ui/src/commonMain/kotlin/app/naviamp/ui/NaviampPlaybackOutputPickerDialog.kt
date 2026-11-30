package app.naviamp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Where a "Play on" row sends playback. */
enum class NaviampPlaybackOutputKind {
    /** This device. */
    Local,
    /** A trusted Naviamp Connect device. */
    Connect,
    /** A Google Cast device found in the app. */
    Cast,
    /** Opens the system's own Cast chooser, where the app cannot list Cast devices itself. */
    CastChooser,
}

data class NaviampPlaybackOutputRowUi(
    val id: String,
    val kind: NaviampPlaybackOutputKind,
    val name: String,
    val presence: NaviampConnectPeerPresenceUi = NaviampConnectPeerPresenceUi.Unknown,
    val nowPlayingTitle: String? = null,
    val lastUsed: Boolean = false,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    /** A Cast device this device is connecting to. */
    val connecting: Boolean = false,
)

/** The shared "Play on" picker: This device, trusted Connect devices and Cast. */
data class NaviampPlaybackOutputPickerUi(
    val visible: Boolean = false,
    val rows: List<NaviampPlaybackOutputRowUi> = emptyList(),
    /** A device the user chose while something plays here: Continue waits for confirmation. */
    val continueTarget: NaviampPlaybackOutputRowUi? = null,
    /** The trusted device that refused Continue for a missing account. */
    val signInFirstTarget: String? = null,
    val castProblem: NaviampCastPickerProblemUi? = null,
    /** In-app Cast discovery runs and has found nothing yet. */
    val castSearching: Boolean = false,
    /** Connect outputs are unavailable here, so the picker is titled like the Cast button that opened it. */
    val castOnly: Boolean = false,
)

data class NaviampPlaybackOutputPickerActions(
    val onSelect: (NaviampPlaybackOutputRowUi) -> Unit,
    val onConfirmContinue: () -> Unit,
    val onCancelContinue: () -> Unit,
    val onSignInFirst: () -> Unit,
    val onRetryCast: () -> Unit,
    val onDismiss: () -> Unit,
)

internal const val NaviampPlaybackOutputPickerTestTag = "output-picker"
internal fun naviampPlaybackOutputRowTestTag(id: String) = "output-row-$id"
internal const val NaviampPlaybackOutputContinueTestTag = "output-continue"
internal const val NaviampPlaybackOutputSignInFirstTestTag = "output-sign-in-first"

@Composable
fun NaviampPlaybackOutputPickerDialog(
    state: NaviampPlaybackOutputPickerUi,
    actions: NaviampPlaybackOutputPickerActions,
    interfaceSettings: InterfaceSettings = InterfaceSettings(),
) {
    NaviampPopupPresence()
    val colors = NaviampColors.Dark
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = colors.background,
            surface = colors.controlSurface,
            primary = colors.accent,
            onPrimary = colors.onAccent,
            onBackground = colors.primaryText,
            onSurface = colors.primaryText,
        ),
        typography = rememberNaviampTypography(interfaceSettings),
    ) {
        AlertDialog(
            onDismissRequest = actions.onDismiss,
            title = {
                Text(stringResource(if (state.castOnly) Res.string.now_playing_cast_to_device else Res.string.output_picker_title))
            },
            text = {
                Column(Modifier.widthIn(min = 260.dp, max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (state.castProblem) {
                        NaviampCastPickerProblemUi.Discovery -> Text(stringResource(Res.string.cast_picker_discovery_failed))
                        NaviampCastPickerProblemUi.Connection -> Text(stringResource(Res.string.cast_picker_connection_failed))
                        NaviampCastPickerProblemUi.TargetLost -> Text(stringResource(Res.string.cast_picker_target_lost))
                        null -> if (state.castSearching) Text(stringResource(Res.string.cast_picker_searching),
                            color = colors.secondaryText, fontSize = 12.sp)
                    }
                    if (state.rows.any { it.connecting }) Text(stringResource(Res.string.common_connecting))
                    val signInFirst = state.signInFirstTarget?.let { id -> state.rows.firstOrNull { it.id == id } }
                    val continueTarget = state.continueTarget
                    when {
                        signInFirst != null -> TextButton(
                            onClick = actions.onSignInFirst,
                            modifier = Modifier.fillMaxWidth().testTag(NaviampPlaybackOutputSignInFirstTestTag),
                        ) { Text(stringResource(Res.string.output_sign_in_first, signInFirst.name)) }
                        continueTarget != null -> Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            TextButton(
                                onClick = actions.onConfirmContinue,
                                modifier = Modifier.weight(1f).testTag(NaviampPlaybackOutputContinueTestTag),
                            ) { Text(stringResource(Res.string.output_continue_on, continueTarget.name)) }
                            TextButton(onClick = actions.onCancelContinue) { Text(stringResource(Res.string.common_cancel)) }
                        }
                    }
                    LazyColumn(Modifier.heightIn(max = 360.dp).testTag(NaviampPlaybackOutputPickerTestTag)) {
                        items(state.rows, key = { "${it.kind}:${it.id}" }) { row ->
                            NaviampPlaybackOutputRow(row, colors, enabled = row.enabled && state.rows.none { it.connecting },
                                onClick = { actions.onSelect(row) })
                        }
                    }
                    if (state.castProblem != null) TextButton(onClick = actions.onRetryCast) {
                        Text(stringResource(Res.string.library_sources_retry))
                    }
                }
            },
            confirmButton = { TextButton(onClick = actions.onDismiss) { Text(stringResource(Res.string.common_close)) } },
            containerColor = colors.controlSurface,
        )
    }
}

@Composable
private fun NaviampPlaybackOutputRow(
    row: NaviampPlaybackOutputRowUi,
    colors: NaviampColors,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val title = when (row.kind) {
        NaviampPlaybackOutputKind.Local -> stringResource(Res.string.connect_this_device)
        NaviampPlaybackOutputKind.CastChooser -> stringResource(Res.string.now_playing_cast_to_device)
        NaviampPlaybackOutputKind.Connect, NaviampPlaybackOutputKind.Cast -> row.name
    }
    val detail = listOfNotNull(
        naviampConnectPresenceText(row.presence, row.nowPlayingTitle).takeIf { row.kind == NaviampPlaybackOutputKind.Connect },
        stringResource(Res.string.output_last_used).takeIf { row.lastUsed },
    ).joinToString(" · ")
    Column(
        Modifier
            .fillMaxWidth()
            .selectable(selected = row.selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(naviampPlaybackOutputRowTestTag(row.id)),
    ) {
        val textColor = when {
            !enabled -> colors.secondaryText
            row.selected -> colors.accent
            else -> colors.primaryText
        }
        Text(title, color = textColor, fontWeight = if (row.selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail.isNotEmpty()) {
            Text(detail, color = colors.secondaryText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
