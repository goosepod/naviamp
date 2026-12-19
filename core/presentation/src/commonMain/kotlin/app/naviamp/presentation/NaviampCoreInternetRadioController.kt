package app.naviamp.presentation

import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.radio.recentSavedInternetRadioStationsWith
import app.naviamp.domain.settings.SavedInternetRadioStation
import app.naviamp.ui.NaviampInternetRadioStationEditUi
import app.naviamp.ui.NaviampInternetRadioStatus
import app.naviamp.ui.StationRowAction
import app.naviamp.ui.toInternetRadioStation
import app.naviamp.ui.toInternetRadioStationUi
import app.naviamp.ui.toSharedMediaItemUi

fun interface NaviampCoreInternetRadioPlaybackPort {
    suspend fun play(station: InternetRadioStation)
}

interface NaviampCoreInternetRadioRecentsPort {
    fun current(): List<InternetRadioStation>
    suspend fun record(station: InternetRadioStation): List<InternetRadioStation>
    fun clear() = Unit
}

/** Core-owned recency policy with injected portable persistence effects. */
fun naviampCoreInternetRadioRecentsPort(
    load: () -> List<SavedInternetRadioStation>,
    persist: (List<SavedInternetRadioStation>) -> Unit,
    sourceId: () -> String? = { null },
    onChanged: () -> Unit = {},
): NaviampCoreInternetRadioRecentsPort = object : NaviampCoreInternetRadioRecentsPort {
    private var recentStations = load().map(SavedInternetRadioStation::toStation)

    override fun current(): List<InternetRadioStation> =
        load().map(SavedInternetRadioStation::toStation).also { recentStations = it }

    override suspend fun record(station: InternetRadioStation): List<InternetRadioStation> =
        recentSavedInternetRadioStationsWith(
            load(),
            station,
            sourceId = sourceId(),
        ).also(persist).also { onChanged() }.map(SavedInternetRadioStation::toStation).also { updated ->
            recentStations = updated
        }

    override fun clear() {
        recentStations = emptyList()
        persist(emptyList())
        onChanged()
    }
}

/** Owns Internet Radio browsing, mutations, selection, recents, and shared result state. */
class NaviampCoreInternetRadioController(
    private val stateStore: NaviampCoreStateStore,
    private val providerSource: NaviampCoreMediaProviderSource,
    private val playback: NaviampCoreInternetRadioPlaybackPort,
    private val recents: NaviampCoreInternetRadioRecentsPort,
    private val onPlaybackStarted: (InternetRadioStation) -> Unit = {},
    private val onRecentsChanged: () -> Unit = {},
) : NaviampCoreCommandController {
    private var generation = 0L
    private var stations = emptyList<InternetRadioStation>()
    private var stationsById = emptyMap<String, InternetRadioStation>()

    /** The provider-ordered station catalog shared by Radio and Now Playing. */
    fun stations(): List<InternetRadioStation> = stations

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult = when (command) {
        NaviampCoreCommand.Radio.Refresh,
        is NaviampCoreCommand.Radio.StationAction,
        is NaviampCoreCommand.Radio.SaveStation,
        is NaviampCoreCommand.Home.SelectInternetRadio,
        -> NaviampCoreImmediateCommandResult.Deferred
        else -> NaviampCoreImmediateCommandResult.Unhandled
    }

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        when (command) {
            NaviampCoreCommand.Radio.Refresh -> refresh()
            is NaviampCoreCommand.Radio.SaveStation -> save(command.station)
            is NaviampCoreCommand.Radio.StationAction -> when (command.request.action) {
                StationRowAction.Select -> playResolved {
                    resolve(command.request.station.id, command.request.station.title)
                }
                StationRowAction.Delete -> deleteResolved {
                    resolve(command.request.station.id, command.request.station.title)
                }
                StationRowAction.Edit -> return null
            }
            is NaviampCoreCommand.Home.SelectInternetRadio ->
                playResolved { resolve(command.item.id, command.item.title) }
            else -> return null
        }
        return NaviampCoreCommandResult.Completed
    }

    private suspend fun refresh(finalStatus: NaviampInternetRadioStatus? = null) {
        val requestGeneration = ++generation
        stateStore.updateShell { shell ->
            shell.copy(radio = shell.radio.copy(refreshing = true, status = NaviampInternetRadioStatus.Loading))
        }
        val provider = providerSource.current()
        if (provider == null) {
            publishFailure(NaviampInternetRadioStatus.Disconnected)
            return
        }
        runCatching { provider.internetRadioStations() }
            .onSuccess { stations ->
                if (requestGeneration != generation) return@onSuccess
                this.stations = stations
                stationsById = stations.associateBy(InternetRadioStation::id)
                stateStore.updateShell { shell ->
                    shell.copy(
                        radio = shell.radio.copy(
                            stations = stations.map(InternetRadioStation::toInternetRadioStationUi),
                            refreshing = false,
                            status = finalStatus,
                        ),
                    )
                }
            }
            .onFailure { cause ->
                if (requestGeneration == generation) {
                    publishFailure(NaviampInternetRadioStatus.LoadFailed(cause.message))
                }
            }
    }

    suspend fun refreshAfterConnection() = refresh()

    /** Starts a station another shared owner already resolved from this provider's catalog. */
    internal suspend fun startStation(station: InternetRadioStation): Boolean = play(station)

    /** Resolves and starts a provider station requested by a trusted Connect controller. */
    internal suspend fun startConnectStation(stationId: String): Boolean {
        val provider = providerSource.current() ?: return false
        val station = stationsById[stationId]
            ?: runCatching { provider.internetRadioStations().firstOrNull { it.id == stationId } }.getOrNull()
            ?: return false
        return play(station)
    }

    fun resetForSourceChange() {
        generation += 1
        stations = emptyList()
        stationsById = emptyMap()
        recents.clear()
        stateStore.updateShell { shell ->
            shell.copy(
                radio = shell.radio.copy(stations = emptyList(), refreshing = false, status = null),
                home = shell.home.copy(
                    content = shell.home.content.copy(
                        recentRadioStreams = emptyList(),
                        radioStations = emptyList(),
                    ),
                ),
            )
        }
    }

    private suspend fun save(edit: NaviampInternetRadioStationEditUi) {
        val provider = providerOrPublish() ?: return
        val station = runCatching { validated(edit.toInternetRadioStation()) }.getOrElse { cause ->
            publishStatus((cause as? InvalidStationException)?.status ?: NaviampInternetRadioStatus.SaveFailed(cause.message))
            return
        }
        publishStatus(NaviampInternetRadioStatus.Saving(station.name))
        runCatching {
            if (edit.id == null) {
                provider.createInternetRadioStation(station.name, station.streamUrl, station.homePageUrl)
            } else {
                provider.updateInternetRadioStation(station)
            }
        }.onSuccess {
            refresh(NaviampInternetRadioStatus.Saved(station.name))
        }.onFailure { cause ->
            publishStatus(NaviampInternetRadioStatus.SaveFailed(cause.message))
        }
    }

    private suspend fun delete(station: InternetRadioStation) {
        val provider = providerOrPublish() ?: return
        publishStatus(NaviampInternetRadioStatus.Deleting(station.name))
        runCatching { provider.deleteInternetRadioStation(station.id) }
            .onSuccess { refresh(NaviampInternetRadioStatus.Deleted(station.name)) }
            .onFailure { cause -> publishStatus(NaviampInternetRadioStatus.DeleteFailed(cause.message)) }
    }

    private suspend fun deleteResolved(resolve: () -> InternetRadioStation) {
        val station = runCatching(resolve).getOrElse { cause ->
            publishStatus(cause.radioStatus())
            return
        }
        delete(station)
    }

    private suspend fun play(station: InternetRadioStation): Boolean {
        publishStatus(NaviampInternetRadioStatus.Starting(station.name))
        return runCatching {
            onPlaybackStarted(station)
            playback.play(station)
            recents.record(station)
        }.onSuccess { updatedRecents ->
            onRecentsChanged()
            stateStore.updateShell { shell ->
                shell.copy(
                    radio = shell.radio.copy(status = null),
                    home = shell.home.copy(
                        content = shell.home.content.copy(
                            recentRadioStreams = updatedRecents.map(InternetRadioStation::toSharedMediaItemUi),
                        ),
                    ),
                )
            }
        }.onFailure { cause -> publishStatus(NaviampInternetRadioStatus.PlayFailed(cause.message)) }
            .isSuccess
    }

    private suspend fun playResolved(resolve: () -> InternetRadioStation) {
        val station = runCatching(resolve).getOrElse { cause ->
            publishStatus(cause.radioStatus())
            return
        }
        play(station)
    }

    private fun resolve(id: String, title: String): InternetRadioStation =
        stationsById[id] ?: throw StationUnavailableException(title)

    private fun validated(station: InternetRadioStation): InternetRadioStation {
        if (station.name.isBlank()) throw InvalidStationException(NaviampInternetRadioStatus.NameRequired)
        if (station.streamUrl.isBlank()) throw InvalidStationException(NaviampInternetRadioStatus.StreamUrlRequired)
        return station
    }

    private fun providerOrPublish() = providerSource.current().also { provider ->
        if (provider == null) publishStatus(NaviampInternetRadioStatus.ManageDisconnected)
    }

    private fun publishFailure(status: NaviampInternetRadioStatus) {
        stateStore.updateShell { shell ->
            shell.copy(radio = shell.radio.copy(refreshing = false, status = status))
        }
    }

    private fun publishStatus(status: NaviampInternetRadioStatus?) {
        stateStore.updateShell { shell -> shell.copy(radio = shell.radio.copy(status = status)) }
    }
}

private class StationUnavailableException(val title: String) : IllegalStateException("Station is no longer available.")

private fun Throwable.radioStatus(): NaviampInternetRadioStatus =
    (this as? StationUnavailableException)?.let { NaviampInternetRadioStatus.StationUnavailable(it.title) }
        ?: NaviampInternetRadioStatus.PlayFailed(message)

private class InvalidStationException(val status: NaviampInternetRadioStatus) : IllegalArgumentException("Station details are invalid.")
