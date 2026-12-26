package app.naviamp.ui

import app.naviamp.ui.generated.resources.*

internal fun connectedDevicesSettingDefinitions(): List<NaviampSettingDefinition> =
    listOf(
        setting(
            NaviampSettingIds.DevicesDeviceName, NaviampSettingsSections.ThisDevice,
            Res.string.connect_device_name, NaviampSettingControl.TextField,
            private = true,
            televisionCategory = TelevisionSettingsCategory.Devices,
            available = { it.connectAvailable },
        ),
        setting(
            NaviampSettingIds.DevicesRecovery, NaviampSettingsSections.ThisDevice,
            Res.string.connect_recovery_retry, NaviampSettingControl.Action,
            televisionCategory = TelevisionSettingsCategory.Devices,
            available = { it.connectAvailable && it.host.connectProblem },
        ),
        setting(
            NaviampSettingIds.DevicesShowCode, NaviampSettingsSections.ThisDevice,
            Res.string.connect_let_another_device_connect, NaviampSettingControl.Action,
            televisionCategory = TelevisionSettingsCategory.Devices,
            available = { it.connectAvailable && it.host.canAdvertise },
        ),
        setting(
            NaviampSettingIds.DevicesConnectDevice, NaviampSettingsSections.ThisDevice,
            Res.string.connect_a_device, NaviampSettingControl.Action,
            televisionCategory = TelevisionSettingsCategory.Devices,
            available = { it.connectAvailable && it.host.canDiscover },
        ),
        setting(
            NaviampSettingIds.DevicesStopControlling, NaviampSettingsSections.ThisDevice,
            Res.string.settings3_stop_controlling_title, NaviampSettingControl.Action,
            televisionCategory = TelevisionSettingsCategory.Devices,
            available = { it.connectAvailable && it.host.controllingDevice && (!it.television || it.host.canDiscover) },
        ),
        setting(
            NaviampSettingIds.DevicesTrustedDevices, NaviampSettingsSections.YourDevices,
            Res.string.connect_your_devices, NaviampSettingControl.Destination,
            private = true,
            televisionCategory = TelevisionSettingsCategory.Devices,
            available = { it.connectAvailable && it.host.trustedDevices },
        ),
    )
