package app.naviamp.ui

import app.naviamp.domain.network.NaviampAppBuildNumber
import app.naviamp.domain.network.NaviampAppVersion
import app.naviamp.ui.generated.resources.*

internal fun aboutDiagnosticsSettingDefinitions(): List<NaviampSettingDefinition> =
    listOf(
        setting(
            NaviampSettingIds.AboutVersion, NaviampSettingsSections.About,
            Res.string.diagnostics_version, NaviampSettingControl.Info,
            televisionCategory = TelevisionSettingsCategory.About,
            value = { naviampLabel(Res.string.settings_about_version_build, NaviampAppVersion, NaviampAppBuildNumber) },
        ),
        setting(
            NaviampSettingIds.AboutInstallSource, NaviampSettingsSections.About,
            Res.string.settings_about_install_source, NaviampSettingControl.Info,
            televisionCategory = TelevisionSettingsCategory.About,
        ),
        setting(
            NaviampSettingIds.AboutUpdateOffer, NaviampSettingsSections.About,
            Res.string.misc2_update_available_title, NaviampSettingControl.Action,
            televisionCategory = TelevisionSettingsCategory.About,
            available = { it.host.updateOffer },
        ),
        setting(
            NaviampSettingIds.AboutThanks, NaviampSettingsSections.About,
            Res.string.settings_about_thanks_title, NaviampSettingControl.Destination,
            televisionCategory = TelevisionSettingsCategory.About,
        ),
        setting(
            NaviampSettingIds.AboutLicenses, NaviampSettingsSections.About,
            Res.string.settings_about_licenses_title, NaviampSettingControl.Destination,
        ),
        setting(
            NaviampSettingIds.AboutChangelog, NaviampSettingsSections.About,
            Res.string.settings_about_changelog_title, NaviampSettingControl.Destination,
            televisionCategory = TelevisionSettingsCategory.About,
        ),
        setting(
            NaviampSettingIds.AboutFanartTvCredit, NaviampSettingsSections.About,
            Res.string.settings_about_fanart_tv_credit, NaviampSettingControl.Info,
            televisionCategory = TelevisionSettingsCategory.About,
        ),
        setting(
            NaviampSettingIds.DiagnosticsDebugLogging, NaviampSettingsSections.Diagnostics,
            Res.string.settings_debug_logging, NaviampSettingControl.Toggle,
            aliases = listOf(Res.string.settings3_search_alias_log),
            summary = Res.string.debug_log_enabled_hint,
            value = { onOffLabel(it.playback.debugLoggingEnabled) },
        ),
        setting(
            NaviampSettingIds.DiagnosticsDebugLog, NaviampSettingsSections.Diagnostics,
            Res.string.debug_log_preview, NaviampSettingControl.Action,
            aliases = listOf(Res.string.settings3_search_alias_log),
            available = { it.host.debugReport },
        ),
        setting(
            NaviampSettingIds.DiagnosticsClearDebugLog, NaviampSettingsSections.Diagnostics,
            Res.string.debug_log_clear, NaviampSettingControl.Action,
            aliases = listOf(Res.string.settings3_search_alias_log),
            available = { it.host.debugReport },
        ),
        setting(
            NaviampSettingIds.DiagnosticsReport, NaviampSettingsSections.Diagnostics,
            Res.string.settings_debugging_title, NaviampSettingControl.Info,
            televisionCategory = TelevisionSettingsCategory.Diagnostics,
        ),
        setting(
            NaviampSettingIds.DiagnosticsStatsForNerds, NaviampSettingsSections.Diagnostics,
            Res.string.settings2_open_stats_for_nerds, NaviampSettingControl.Action,
            televisionCategory = TelevisionSettingsCategory.Diagnostics,
            available = { it.host.statsForNerds },
        ),
        setting(
            NaviampSettingIds.DiagnosticsServerVersion, NaviampSettingsSections.Diagnostics,
            Res.string.tv_server_version, NaviampSettingControl.Info,
            televisionCategory = TelevisionSettingsCategory.Diagnostics,
            available = { it.television && it.host.serverVersion },
        ),
        setting(
            NaviampSettingIds.DiagnosticsConnectionStatus, NaviampSettingsSections.Diagnostics,
            Res.string.tv_connection, NaviampSettingControl.Info,
            televisionCategory = TelevisionSettingsCategory.Diagnostics,
            available = { it.television && it.host.sourceStatus },
        ),
        setting(
            NaviampSettingIds.DiagnosticsRefreshLibrary, NaviampSettingsSections.LocalData,
            Res.string.settings2_refresh_library_index, NaviampSettingControl.Action,
            televisionCategory = TelevisionSettingsCategory.Diagnostics,
        ),
        setting(
            NaviampSettingIds.DiagnosticsClearCache, NaviampSettingsSections.LocalData,
            Res.string.settings_local_clear_cache, NaviampSettingControl.Action,
        ),
        setting(
            NaviampSettingIds.DiagnosticsClearLibrary, NaviampSettingsSections.LocalData,
            Res.string.settings_local_clear_library, NaviampSettingControl.Action,
        ),
        setting(
            NaviampSettingIds.DiagnosticsResetDatabase, NaviampSettingsSections.LocalData,
            Res.string.settings_local_reset_database, NaviampSettingControl.Action,
        ),
    )
