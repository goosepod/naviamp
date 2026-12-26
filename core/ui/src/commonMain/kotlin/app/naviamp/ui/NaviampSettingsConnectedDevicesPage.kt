package app.naviamp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private const val ShowCodePanel = "show-code"
private const val EnterCodePanel = "enter-code"

/** This device, pairing, and the trusted devices. Their presence is watched while the page is on screen. */
@Composable
internal fun NaviampSettingsConnectedDevicesPage(
    context: NaviampSettingsContext,
    connect: NaviampConnectSettingsUi,
    actions: NaviampConnectSettingsActions,
) {
    val colors = LocalNaviampSettingsColors.current
    NaviampConnectDevicesPresenceWatch(actions)
    // Only one panel is open at a time; each panel's composition owns its offer or discovery.
    var openPanel by rememberSaveable { mutableStateOf<String?>(null) }
    fun toggle(panel: String) {
        openPanel = if (openPanel == panel) null else panel
    }
    val inset = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding)

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        NaviampSettingsSectionCards(NaviampSettingsCategory.ConnectedDevices, context) { setting ->
            val id = setting.id
            val title = stringResource(setting.title)
            when (id) {
                NaviampSettingIds.DevicesDeviceName -> {
                    var localDeviceName by remember(connect.localDeviceName) { mutableStateOf(connect.localDeviceName) }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.naviampSettingAnchor(id).then(inset).padding(vertical = 10.dp),
                    ) {
                        OutlinedTextField(
                            colors = naviampOutlinedTextFieldColors(colors),
                            value = localDeviceName,
                            onValueChange = { if (it.length <= 64) localDeviceName = it },
                            singleLine = true,
                            label = { Text(title) },
                            modifier = Modifier.fillMaxWidth().naviampTextInputFocus(),
                        )
                        PrimaryButton(
                            stringResource(Res.string.connect_save_device_name),
                            colors,
                            enabled = localDeviceName.trim().isNotEmpty() && localDeviceName.trim() != connect.localDeviceName,
                            onClick = { actions.onLocalDeviceNameChanged(localDeviceName) },
                        )
                        // A connection problem has a row of its own below.
                        if (openPanel == null && connect.recovery == null) {
                            connect.displayStatus()?.let { Text(it, color = colors.secondaryText, fontSize = 12.sp) }
                        }
                    }
                }

                // An open panel shows the problem itself.
                NaviampSettingIds.DevicesRecovery -> if (openPanel == null) {
                    connect.recovery?.let { recovery ->
                        Column(Modifier.naviampSettingAnchor(id).then(inset).padding(vertical = 10.dp)) {
                            NaviampConnectRecoveryPanel(recovery, colors, actions.onRetryConnection,
                                actions.onOpenPermissionSettings, television = false)
                        }
                    }
                }

                NaviampSettingIds.DevicesShowCode -> Column {
                    NaviampSettingActionRow(id, title, summary = null) { toggle(ShowCodePanel) }
                    if (openPanel == ShowCodePanel) Column(inset) { NaviampConnectShowCodePanel(connect, colors, actions) }
                }

                NaviampSettingIds.DevicesConnectDevice -> Column {
                    NaviampSettingActionRow(id, title, summary = null) { toggle(EnterCodePanel) }
                    if (openPanel == EnterCodePanel) Column(inset) { NaviampConnectEnterCodePanel(connect, colors, actions) }
                }

                NaviampSettingIds.DevicesStopControlling -> connect.connectedTargetName?.let { targetName ->
                    NaviampSettingActionRow(
                        id, stringResource(Res.string.tv_stop_controlling_named, targetName), summary = null,
                        onClick = actions.onStopControlling,
                    )
                }

                NaviampSettingIds.DevicesTrustedDevices -> Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.naviampSettingAnchor(id).then(inset).padding(vertical = 6.dp),
                ) {
                    connect.trustedDevices.forEach { device -> NaviampConnectTrustedDeviceRow(device, colors, actions) }
                }
            }
        }
    }
}

@Composable
private fun NaviampConnectTrustedDeviceRow(
    device: NaviampConnectTrustedDeviceUi,
    colors: NaviampColors,
    actions: NaviampConnectSettingsActions,
) {
    var expanded by rememberSaveable(device.deviceId) { mutableStateOf(false) }
    var alias by remember(device.deviceId, device.localAlias) { mutableStateOf(device.localAlias.orEmpty()) }
    var address by rememberSaveable(device.deviceId) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Text(device.displayName, color = colors.primaryText, fontWeight = FontWeight.Bold)
                Text(stringResource(if (device.playbackTarget) Res.string.connect_device_plays_music
                    else Res.string.connect_device_remote), color = colors.secondaryText, fontSize = 12.sp)
                device.presenceText()?.let { presence ->
                    Text(presence, color = colors.secondaryText, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("connect-presence-${device.deviceId}"))
                }
            }
        }
        if (!expanded) return@Column
        if (device.reconnectAvailable && device.playbackTarget) {
            PrimaryButton(stringResource(Res.string.common_connect), colors,
                onClick = { actions.onTrustedDeviceSelected(device) },
                modifier = Modifier.fillMaxWidth().testTag("connect-trusted-${device.deviceId}"))
            // A one-time copy of accounts and settings, in either direction (#714).
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                PrimaryButton(stringResource(Res.string.connect_send_my_accounts), colors,
                    onClick = { actions.onSendAccountsToDevice(device) },
                    modifier = Modifier.weight(1f).testTag("connect-send-accounts-${device.deviceId}"))
                PrimaryButton(stringResource(Res.string.connect_get_accounts), colors,
                    onClick = { actions.onGetAccountsFromDevice(device) },
                    modifier = Modifier.weight(1f).testTag("connect-get-accounts-${device.deviceId}"))
            }
        }
        OutlinedTextField(
            colors = naviampOutlinedTextFieldColors(colors),
            value = alias,
            onValueChange = { if (it.length <= 64) alias = it },
            singleLine = true,
            label = { Text(stringResource(Res.string.connect_device_rename_label)) },
            modifier = Modifier.fillMaxWidth().naviampTextInputFocus(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            PrimaryButton(stringResource(Res.string.common_save), colors,
                enabled = alias.trim() != device.localAlias.orEmpty(),
                onClick = { actions.onTrustedDeviceAliasChanged(device.deviceId, alias) },
                modifier = Modifier.weight(1f))
            PrimaryButton(stringResource(Res.string.connect_forget), colors,
                onClick = { actions.onForgetTrustedDevice(device.deviceId) },
                modifier = Modifier.weight(1f))
        }
        if (device.reconnectAvailable) {
            OutlinedTextField(
                colors = naviampOutlinedTextFieldColors(colors),
                value = address,
                onValueChange = { address = it },
                singleLine = true,
                label = { Text(stringResource(Res.string.connect_address_label)) },
                modifier = Modifier.fillMaxWidth().naviampTextInputFocus(),
            )
            PrimaryButton(stringResource(Res.string.connect_connect_at_address), colors,
                enabled = address.isNotBlank(),
                onClick = { actions.onManualTrustedEndpointSelected(device, address) })
        }
    }
}
