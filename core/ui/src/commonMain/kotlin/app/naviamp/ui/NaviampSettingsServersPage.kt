package app.naviamp.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.launch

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
    pendingDeletion: NaviampServerDeletionUi?,
    deletingSourceIds: Set<String>,
    onRequestDelete: (NaviampSavedConnectionUi) -> Unit,
    onCancelDelete: () -> Unit,
    onDeleteConnection: (NaviampSavedConnectionUi) -> Unit,
) {
    // The form has a title and a Back that cancels it; the page's own Back would leave it open.
    NaviampSettingsStandaloneSubpage(form != null)
    ReportConnectionFormOnScreen(form != null)
    // A confirmation, also one still being read, does not outlive the list it was asked from: the page
    // can be left or replaced without a change of route, and the form takes the list's place.
    val cancelDelete by rememberUpdatedState(onCancelDelete)
    DisposableEffect(form != null) { onDispose { cancelDelete() } }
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
                        deleting = connection.id in deletingSourceIds,
                        onEdit = { onEditConnection(connection) },
                        onDelete = { onRequestDelete(connection) },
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

    pendingDeletion?.let { pending ->
        val cancelFocus = remember { FocusRequester() }
        val textFocus = remember { FocusRequester() }
        val scroll = rememberScrollState()
        // Only Android moves the focus with the arrow keys by itself.
        val upToText = Modifier.onKeyEvent { event ->
            val moves = event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && scroll.scrolls
            if (moves) textFocus.requestFocus()
            moves
        }
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = onCancelDelete,
            text = { NaviampServerDeletionText(pending, scroll, textFocus, onLeaveDown = cancelFocus::requestFocus) },
            confirmButton = {
                TextButton(onClick = { onDeleteConnection(pending.connection) }, modifier = upToText) {
                    Text(stringResource(Res.string.common_delete))
                }
            },
            // The safe choice.
            dismissButton = {
                TextButton(onClick = onCancelDelete, modifier = upToText.naviampInitialDialogFocus(cancelFocus)) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }
}

internal const val NaviampServerDeletionTextTestTag = "server-deletion-text"

/**
 * What deleting the server removes here, and that the server keeps everything. The title scrolls with it: on a small
 * screen with large text it would otherwise leave no room.
 */
@Composable
private fun NaviampServerDeletionText(
    pending: NaviampServerDeletionUi,
    scroll: ScrollState,
    focus: FocusRequester,
    onLeaveDown: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .testTag(NaviampServerDeletionTextTestTag)
            .onFocusChanged { focused = it.isFocused }
            .border(1.dp, if (focused) LocalContentColor.current else Color.Transparent, RoundedCornerShape(4.dp))
            .onKeyEvent { event ->
                // Half of what is visible at a time, so that nothing is skipped however little that is.
                val step = scroll.viewportSize / 2f
                val distance = when {
                    event.key == Key.DirectionDown && scroll.canScrollForward -> step
                    event.key == Key.DirectionUp && scroll.canScrollBackward -> -step
                    // The end leads to the safe choice, wherever the buttons are.
                    event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown -> {
                        onLeaveDown()
                        return@onKeyEvent true
                    }
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(distance) }
                true
            }
            .focusRequester(focus)
            // On a small screen the text scrolls, so a keyboard or remote must be able to reach it.
            .focusable(enabled = scroll.scrolls)
            .verticalScroll(scroll),
    ) {
        Text(
            stringResource(Res.string.settings_source_delete_title),
            color = AlertDialogDefaults.titleContentColor,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
        )
        Text(stringResource(Res.string.settings_source_delete_message, pending.connection.displayName))
        if (pending.downloadCount > 0) {
            val count = pending.downloadCount.toInt()
            Text(pluralStringResource(Res.plurals.settings_source_delete_downloads, count, count, pending.downloadBytes.storageBytesLabel()))
        }
        if (pending.unsentChangeCount > 0) {
            val count = pending.unsentChangeCount.toInt()
            Text(pluralStringResource(Res.plurals.settings_source_delete_unsent, count, count))
        }
        Text(stringResource(Res.string.settings_source_delete_keeps_server))
    }
}

private val ScrollState.scrolls get() = canScrollForward || canScrollBackward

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
    deleting: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onConnect: () -> Unit,
) {
    val actionsEnabled = enabled && !deleting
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
            IconButton(enabled = actionsEnabled, onClick = onEdit, modifier = Modifier.size(NaviampMinimumTouchTarget)) {
                Icon(NaviampIcons.Edit, contentDescription = stringResource(Res.string.settings_source_edit_content_description), tint = if (actionsEnabled) colors.primaryText else colors.mutedText)
            }
            IconButton(enabled = actionsEnabled, onClick = onDelete, modifier = Modifier.size(NaviampMinimumTouchTarget)) {
                Icon(NaviampIcons.Trash, contentDescription = stringResource(Res.string.settings_source_delete_content_description), tint = if (actionsEnabled) colors.primaryText else colors.mutedText)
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
        if (deleting) {
            Text(
                stringResource(Res.string.status_deleting_name, connection.displayName),
                color = colors.primaryText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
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
        val libraries = connection.librarySummary()
        if (libraries.isNotBlank()) {
            Text(
                stringResource(Res.string.settings_source_libraries_prefix, libraries),
                color = colors.secondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        TextButton(
            enabled = actionsEnabled,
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
