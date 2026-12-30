package app.naviamp.ui

import androidx.compose.runtime.Composable
import app.naviamp.domain.settings.SettingsSyncOperationKind
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The outcome of a settings sync step, worded by the UI in the selected language. [fileName] is the written file's own name. */
sealed class NaviampSettingsSyncStatus : NaviampLabel.Status {
    data class Reconciled(val kind: SettingsSyncOperationKind, val needsCredentials: Boolean = false) : NaviampSettingsSyncStatus() {
        override val label: NaviampLabel get() = when (kind) {
            SettingsSyncOperationKind.Imported -> naviampLabel(
                if (needsCredentials) Res.string.settings_sync_status_imported_password else Res.string.settings_sync_status_imported,
            )
            SettingsSyncOperationKind.Exported -> naviampLabel(Res.string.settings_sync_status_exported_local)
            SettingsSyncOperationKind.NoOp -> naviampLabel(Res.string.settings_sync_status_up_to_date)
            SettingsSyncOperationKind.UnsupportedSyncFile -> naviampLabel(Res.string.settings_sync_status_newer_version)
            SettingsSyncOperationKind.NeedsSetupChoice -> naviampLabel(Res.string.settings_sync_status_choose_setup)
        }
    }
    data class AutoExport(val enabled: Boolean) : NaviampSettingsSyncStatus() {
        override val label: NaviampLabel get() =
            naviampLabel(if (enabled) Res.string.settings_sync_status_auto_enabled else Res.string.settings_sync_status_auto_disabled)
    }
    data class Location(val configured: Boolean) : NaviampSettingsSyncStatus() {
        override val label: NaviampLabel get() =
            naviampLabel(if (configured) Res.string.settings_sync_status_folder_selected else Res.string.settings_sync_status_disabled)
    }
    data object MissingLocation : NaviampSettingsSyncStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.settings_sync_status_choose_folder)
    }
    data object Failed : NaviampSettingsSyncStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.settings_sync_status_failed)
    }
    data class Exported(val fileName: String, val automatic: Boolean) : NaviampSettingsSyncStatus() {
        override val label: NaviampLabel get() = naviampLabel(
            if (automatic) Res.string.settings_sync_status_auto_exported_to else Res.string.settings_sync_status_exported_to,
            fileName,
        )
    }
}

/** Titles of the folder and file pickers settings sync opens. */
enum class NaviampSettingsSyncPicker {
    ChooseFolder,
    Import,
    Export,
    ;

    val label: NaviampLabel get() = naviampLabel(
        when (this) {
            ChooseFolder -> Res.string.settings_sync_picker_choose_folder
            Import -> Res.string.settings_sync_picker_import
            Export -> Res.string.settings_sync_picker_export
        },
    )
}

/** The settings sync status line in the selected language; an unreachable saved location asks to choose it again. */
@Composable
fun NaviampSettingsSyncUi.statusText(): String? =
    if (locationNeedsReselection) stringResource(Res.string.settings_sync_choose_location_again) else status?.resolve()
