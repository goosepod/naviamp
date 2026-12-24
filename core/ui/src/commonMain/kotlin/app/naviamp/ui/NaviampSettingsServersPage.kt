package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The saved connections and the way to add one. The connection form takes the whole page while it is open. */
@Composable
internal fun NaviampSettingsServersPage(
    context: NaviampSettingsContext,
    savedConnections: List<NaviampSavedConnectionUi>,
    connectionStatus: String?,
    form: (@Composable () -> Unit)?,
    onNewConnection: () -> Unit,
    onEditConnection: (NaviampSavedConnectionUi) -> Unit,
    onConnectConnection: (NaviampSavedConnectionUi) -> Unit,
    onDeleteConnection: (NaviampSavedConnectionUi) -> Unit,
) {
    var pendingDelete by remember { mutableStateOf<NaviampSavedConnectionUi?>(null) }
    // The form has a title and a Back that cancels it; the page's own Back would leave it open.
    NaviampSettingsStandaloneSubpage(form != null)
    ReportConnectionFormOnScreen(form != null)
    if (form != null) {
        form()
        return
    }

    val colors = LocalNaviampSettingsColors.current
    NaviampSettingsSectionCards(NaviampSettingsCategory.ServersLibraries, context) { setting ->
        val id = setting.id
        val enabled = setting.enabled(context)
        when (id) {
            NaviampSettingIds.ServersConnections -> Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .naviampSettingAnchor(id)
                    .padding(horizontal = SettingsRowHorizontalPadding, vertical = 10.dp),
            ) {
                if (savedConnections.isEmpty()) {
                    Text(stringResource(Res.string.settings_source_no_connections), color = colors.secondaryText, fontSize = 12.sp)
                }
                savedConnections.forEach { connection ->
                    NaviampSavedConnectionRow(
                        colors = colors,
                        connection = connection,
                        enabled = enabled,
                        onEdit = { onEditConnection(connection) },
                        onDelete = { pendingDelete = connection },
                        onConnect = { onConnectConnection(connection) },
                    )
                }
                connectionStatus?.let { NaviampConnectionStatusText(it, colors) }
            }

            NaviampSettingIds.ServersNewConnection -> NaviampSettingActionRow(
                id, stringResource(setting.title), summary = null, enabled = enabled, onClick = onNewConnection,
            )
        }
    }

    pendingDelete?.let { connection ->
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(Res.string.settings_source_delete_title)) },
            text = { Text(stringResource(Res.string.settings_source_delete_message, connection.displayName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDeleteConnection(connection)
                    },
                ) {
                    Text(stringResource(Res.string.common_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(stringResource(Res.string.common_cancel)) }
            },
        )
    }
}

/** The form with a title and Back of its own, under the page title. */
@Composable
internal fun NaviampSettingsConnectionFormPage(
    title: String,
    colors: NaviampColors,
    onBack: () -> Unit,
    form: @Composable () -> Unit,
) {
    NaviampSystemBackHandler(enabled = true, onBack = onBack)
    SettingsSubsectionHeader(title = title, colors = colors, onBack = onBack)
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding)) { form() }
}

/** Opens at the top, so that a sub-page's Back is on screen, and returns to the same place afterwards. */
@Composable
internal fun ScrollToTopWhileOpen(open: Boolean) {
    val scrollState = LocalNaviampSettingsPageFrame.current?.scrollState ?: return
    var listPosition by rememberSaveable { mutableStateOf(-1) }
    LaunchedEffect(open) {
        if (open && listPosition < 0) {
            listPosition = scrollState.value
            scrollState.scrollTo(0)
        } else if (!open && listPosition >= 0) {
            val position = listPosition
            listPosition = -1
            // The list is back in the composition, but has no height before the next frame.
            withFrameNanos {}
            scrollState.scrollTo(position)
        }
    }
}

@Composable
private fun NaviampSavedConnectionRow(
    colors: NaviampColors,
    connection: NaviampSavedConnectionUi,
    enabled: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onConnect: () -> Unit,
) {
    val cardShape = RoundedCornerShape(6.dp)
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.controlSurface.copy(alpha = 0.20f), cardShape)
            .border(
                1.dp,
                if (connection.current) colors.primaryText.copy(alpha = 0.52f) else colors.border,
                cardShape,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    connection.displayName,
                    color = colors.primaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (connection.current) {
                Text(
                    stringResource(Res.string.common_current),
                    color = colors.primaryText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .background(colors.controlSurface.copy(alpha = 0.52f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            IconButton(enabled = enabled, onClick = onEdit, modifier = Modifier.size(NaviampMinimumTouchTarget)) {
                Icon(NaviampIcons.Edit, contentDescription = stringResource(Res.string.settings_source_edit_content_description), tint = if (enabled) colors.primaryText else colors.mutedText)
            }
            IconButton(enabled = enabled, onClick = onDelete, modifier = Modifier.size(NaviampMinimumTouchTarget)) {
                Icon(NaviampIcons.Trash, contentDescription = stringResource(Res.string.settings_source_delete_content_description), tint = if (enabled) colors.primaryText else colors.mutedText)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NaviampServiceIcon(connection.providerId, colors.secondaryText)
            Text(
                "${localizedProviderName(connection.providerId)} · ${connection.username}",
                color = colors.secondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            connection.serverUrl,
            color = colors.secondaryText,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        if (connection.selectedLibrarySummary.isNotBlank()) {
            Text(
                stringResource(Res.string.settings_source_libraries_prefix, connection.selectedLibrarySummary),
                color = colors.secondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        TextButton(
            enabled = enabled,
            onClick = onConnect,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColors(
                contentColor = colors.primaryText,
                containerColor = colors.controlSurface.copy(alpha = 0.42f),
                disabledContentColor = colors.secondaryText.copy(alpha = 0.78f),
                disabledContainerColor = colors.controlSurface.copy(alpha = 0.18f),
            ),
        ) {
            Text(
                if (connection.current) stringResource(Res.string.common_reconnect) else stringResource(Res.string.common_connect),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
