package app.naviamp.ui

import app.naviamp.ui.generated.resources.*

/** What the Internet Radio page reports, worded by the UI in the selected language. Names are station names. */
sealed class NaviampInternetRadioStatus : NaviampLabel.Status {
    data object Loading : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.tv_loading_internet_radio)
    }
    data object Disconnected : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.radio_status_disconnected)
    }
    data object ManageDisconnected : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.radio_status_manage_disconnected)
    }
    data class LoadFailed(val providerMessage: String? = null) : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.radio_status_load_failed) }
    }
    data object NameRequired : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.radio_status_name_required)
    }
    data object StreamUrlRequired : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.radio_status_stream_url_required)
    }
    data class Saving(val name: String) : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_saving_name, name)
    }
    data class Saved(val name: String) : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_saved_name, name)
    }
    data class SaveFailed(val providerMessage: String? = null) : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.radio_status_save_failed) }
    }
    data class Deleting(val name: String) : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_deleting_name, name)
    }
    data class Deleted(val name: String) : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.status_deleted_name, name)
    }
    data class DeleteFailed(val providerMessage: String? = null) : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.radio_status_delete_failed) }
    }
    data class Starting(val name: String) : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.radio_status_starting, name)
    }
    data class PlayFailed(val providerMessage: String? = null) : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { naviampLabel(Res.string.radio_status_play_failed) }
    }
    data class StationUnavailable(val name: String) : NaviampInternetRadioStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.radio_status_station_unavailable, name)
    }
}
