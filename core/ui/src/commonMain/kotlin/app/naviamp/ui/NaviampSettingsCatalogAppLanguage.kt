package app.naviamp.ui

import app.naviamp.domain.settings.ApplicationUpdateChannel
import app.naviamp.domain.settings.InterfaceLanguage
import app.naviamp.ui.generated.resources.*

internal fun appLanguageSettingDefinitions(): List<NaviampSettingDefinition> =
    listOf(
        setting(
            NaviampSettingIds.AppLanguage, NaviampSettingsSections.Language,
            Res.string.settings_language_title, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_language),
            televisionCategory = TelevisionSettingsCategory.Display,
            value = { naviampLabel(naviampLanguagePack(it.interfaceSettings.language).languageTitleResource(it.interfaceSettings.language)) },
            options = { InterfaceLanguage.entries.map { naviampLabel(naviampLanguagePack(it).languageTitleResource(it)) } },
        ),
        setting(
            NaviampSettingIds.AppKeyboardShortcuts, NaviampSettingsSections.KeyboardShortcuts,
            Res.string.settings2_keyboard_shortcuts_title, NaviampSettingControl.Destination,
            aliases = listOf(Res.string.settings3_search_alias_shortcut),
            available = { it.capabilities.desktopShortcutPlatform != null },
            value = { onOffLabel(it.interfaceSettings.globalKeyboardShortcuts.enabled) },
        ),
        setting(
            NaviampSettingIds.AppUpdateNotifications, NaviampSettingsSections.Updates,
            Res.string.settings2_notify_updates, NaviampSettingControl.Toggle,
            aliases = listOf(Res.string.settings3_search_alias_update),
            summary = Res.string.settings2_notify_updates_subtitle,
            value = { onOffLabel(it.interfaceSettings.checkForUpdates) },
        ),
        setting(
            NaviampSettingIds.AppUpdateChannel, NaviampSettingsSections.Updates,
            Res.string.settings2_release_channel, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_update),
            dependsOn = NaviampSettingIds.AppUpdateNotifications,
            dependencyExplanation = Res.string.settings3_requires_on,
            visible = { it.interfaceSettings.checkForUpdates },
            value = { it.interfaceSettings.updateChannelLabel() },
            options = { ApplicationUpdateChannel.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.AppSyncAuto, NaviampSettingsSections.SettingsTransfer,
            Res.string.settings_sync_auto_sync, NaviampSettingControl.Toggle,
            available = { it.settingsSyncAvailable },
            enabled = { !it.host.connecting },
        ),
        setting(
            NaviampSettingIds.AppSyncChooseFolder, NaviampSettingsSections.SettingsTransfer,
            Res.string.settings_sync_choose_folder, NaviampSettingControl.Action,
            available = { it.settingsSyncAvailable },
            enabled = { !it.host.connecting },
        ),
        setting(
            NaviampSettingIds.AppSyncNow, NaviampSettingsSections.SettingsTransfer,
            Res.string.settings_sync_now, NaviampSettingControl.Action,
            available = { it.settingsSyncAvailable },
            enabled = { !it.host.connecting },
        ),
        setting(
            NaviampSettingIds.AppSyncExportLocal, NaviampSettingsSections.SettingsTransfer,
            Res.string.settings_sync_export_local, NaviampSettingControl.Action,
            available = { it.settingsSyncAvailable },
            enabled = { !it.host.connecting },
        ),
        setting(
            NaviampSettingIds.AppSyncImport, NaviampSettingsSections.SettingsTransfer,
            Res.string.settings_sync_import_provider, NaviampSettingControl.Action,
            available = { it.settingsSyncAvailable },
            enabled = { !it.host.connecting },
        ),
        setting(
            NaviampSettingIds.AppKeepScreenAwake, NaviampSettingsSections.Display,
            Res.string.settings_keep_screen_awake, NaviampSettingControl.Toggle,
            summary = Res.string.settings_keep_screen_awake_description,
            televisionCategory = TelevisionSettingsCategory.Display,
            available = { it.screenAwakeAvailable },
            value = { onOffLabel(it.interfaceSettings.keepScreenAwake) },
        ),
    )
