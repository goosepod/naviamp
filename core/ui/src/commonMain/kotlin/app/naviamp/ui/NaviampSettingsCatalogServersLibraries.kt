package app.naviamp.ui

import app.naviamp.ui.generated.resources.*

internal fun serversLibrariesSettingDefinitions(): List<NaviampSettingDefinition> =
    listOf(
        setting(
            NaviampSettingIds.ServersConnections, NaviampSettingsSections.Connections,
            Res.string.settings_source_connections_title, NaviampSettingControl.Destination,
            private = true,
            televisionCategory = TelevisionSettingsCategory.Sources,
            enabled = { !it.host.connecting },
        ),
        setting(
            NaviampSettingIds.ServersNewConnection, NaviampSettingsSections.Connections,
            Res.string.settings_source_new_connection_button, NaviampSettingControl.Action,
            televisionCategory = TelevisionSettingsCategory.Sources,
            enabled = { !it.host.connecting },
        ),
        setting(
            NaviampSettingIds.ServersEditCurrent, NaviampSettingsSections.Connections,
            Res.string.tv_edit_current_source, NaviampSettingControl.Action,
            televisionCategory = TelevisionSettingsCategory.Sources,
            available = { it.television },
            enabled = { it.host.connected },
        ),
        setting(
            NaviampSettingIds.ServersStatus, NaviampSettingsSections.Connections,
            Res.string.tv_status, NaviampSettingControl.Info,
            televisionCategory = TelevisionSettingsCategory.Sources,
            available = { it.television && it.host.sourceStatus },
        ),
    )
