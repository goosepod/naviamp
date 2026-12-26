package app.naviamp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.settings.ApplicationUpdateChannel
import app.naviamp.domain.settings.InterfaceLanguage
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.normalized
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.settings2_update_channel_beta_subtitle
import app.naviamp.ui.generated.resources.settings_keep_screen_awake_failed
import app.naviamp.ui.generated.resources.settings_sync_description
import org.jetbrains.compose.resources.stringResource

/** The settings sync actions this host offers; a null one cannot be run here. */
internal class NaviampSettingsTransferActions(
    val autoSyncEnabled: Boolean,
    val onAutoSyncChanged: ((Boolean) -> Unit)?,
    val onChooseFolder: (() -> Unit)?,
    val onSyncNow: (() -> Unit)?,
    val onExport: (() -> Unit)?,
    val onImport: (() -> Unit)?,
)

@Composable
internal fun NaviampSettingsAppLanguagePage(
    context: NaviampSettingsContext,
    installedVersion: String,
    transfer: NaviampSettingsTransferActions,
    transferStatus: String?,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
    onOpenNested: (NaviampSettingId) -> Unit,
) {
    val settings = context.interfaceSettings
    val languagePack = naviampLanguagePack(settings.language)
    val screenAwakeFailed = LocalNaviampScreenAwakeUi.current.failed

    @Composable
    fun row(setting: NaviampSettingDefinition) {
        val id = setting.id
        val title = stringResource(setting.title)
        val summary = setting.summaryText(context)
        val enabled = setting.enabled(context)

        @Composable
        fun toggle(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?) = NaviampSettingToggleRow(
            id, title, summary, checked, enabled && onCheckedChange != null,
        ) { onCheckedChange?.invoke(it) }

        @Composable
        fun action(run: (() -> Unit)?) =
            NaviampSettingActionRow(id, title, summary, enabled = enabled && run != null) { run?.invoke() }

        when (id) {
            NaviampSettingIds.AppLanguage -> NaviampSettingChoiceRow(
                id, title, summary,
                options = InterfaceLanguage.entries,
                selected = settings.language,
                label = { languagePack.languageTitle(it) },
                description = { languagePack.languageSubtitle(it) },
            ) { onInterfaceSettingsChanged(settings.copy(language = it).normalized()) }

            NaviampSettingIds.AppKeyboardShortcuts -> NaviampSettingActionRow(
                id, title, summary,
                value = onOffLabel(settings.globalKeyboardShortcuts.enabled).resolve(),
            ) { onOpenNested(id) }

            NaviampSettingIds.AppUpdateNotifications ->
                toggle(settings.checkForUpdates) { onInterfaceSettingsChanged(settings.copy(checkForUpdates = it)) }
            NaviampSettingIds.AppUpdateChannel -> {
                // Nothing is stored until the user chooses; the installed version decides until then.
                val selected = settings.applicationUpdateChannel ?: defaultApplicationUpdateChannel(installedVersion)
                NaviampSettingChoiceRow(
                    id, title, summary,
                    options = ApplicationUpdateChannel.entries,
                    selected = selected,
                    label = { it.settingLabel().resolve() },
                    description = {
                        if (it == ApplicationUpdateChannel.Beta) {
                            stringResource(Res.string.settings2_update_channel_beta_subtitle)
                        } else {
                            null
                        }
                    },
                ) { onInterfaceSettingsChanged(settings.copy(applicationUpdateChannel = it)) }
            }

            NaviampSettingIds.AppSyncAuto -> toggle(transfer.autoSyncEnabled, transfer.onAutoSyncChanged)
            NaviampSettingIds.AppSyncChooseFolder -> action(transfer.onChooseFolder)
            NaviampSettingIds.AppSyncNow -> action(transfer.onSyncNow)
            NaviampSettingIds.AppSyncExportLocal -> action(transfer.onExport)
            NaviampSettingIds.AppSyncImport -> action(transfer.onImport)

            NaviampSettingIds.AppKeepScreenAwake -> NaviampSettingToggleRow(
                id, title,
                if (screenAwakeFailed) stringResource(Res.string.settings_keep_screen_awake_failed) else summary,
                settings.keepScreenAwake,
                enabled,
            ) { onInterfaceSettingsChanged(settings.copy(keepScreenAwake = it)) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        NaviampSettingsCatalog.shown(NaviampSettingsCategory.AppLanguage, context)
            .groupBy { it.section }
            .forEach { (section, members) ->
                key(section.id) {
                    val transferSection = section == NaviampSettingsSections.SettingsTransfer
                    NaviampSettingsGroupCard(section.title?.let { stringResource(it) }) {
                        if (transferSection) TransferNote(stringResource(Res.string.settings_sync_description))
                        members.forEach { setting -> key(setting.id) { row(setting) } }
                        if (transferSection) transferStatus?.let { TransferNote(it) }
                    }
                }
            }
    }
}

/** Text inside the sync card that is not a setting: what syncing does, or how it went. */
@Composable
private fun TransferNote(text: String) {
    Text(
        text,
        color = LocalNaviampSettingsColors.current.secondaryText,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding, vertical = 10.dp),
    )
}
