package app.naviamp.presentation

import app.naviamp.app.NaviampConnectionController
import app.naviamp.app.NaviampConnectionAttemptPlan
import app.naviamp.app.NaviampConnectionPhase
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.settings.connectionFormError
import app.naviamp.domain.settings.defaultSelectedMusicFolderIds
import app.naviamp.domain.settings.musicFolderSelectionToSave
import app.naviamp.domain.settings.selectedMusicFolderSummary
import app.naviamp.domain.settings.toggleSelectedMusicFolderId
import app.naviamp.domain.source.ConnectionFailure
import app.naviamp.domain.source.NaviampConnectionStatus
import app.naviamp.domain.source.connectionFailure
import app.naviamp.domain.source.connectionFailureAllowsOfflineRestoration
import app.naviamp.domain.source.connectionFailureRejectsCredential
import app.naviamp.ui.NaviampSavedConnectionUi
import app.naviamp.ui.NaviampLibrarySourcePickerUi
import app.naviamp.ui.NaviampLibrarySourcePickerError
import app.naviamp.ui.NaviampAccountSwitcherUi
import app.naviamp.ui.NaviampAccountSwitcherError
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** What the source answered when a sign-in was checked. */
internal enum class NaviampCoreCredentialCheck { Accepted, Rejected, Unknown }

/** Core owns provider-session renewal timing; hosts only execute and persist one renewal attempt. */
class NaviampCoreProviderSessionLifecycle(
    private val sessionPort: NaviampCoreProviderSessionPort,
    private val refreshIntervalMillis: Long = ProviderSessionRefreshIntervalMillis,
    private val waitForNextRefresh: suspend (Long) -> Unit = { delay(it) },
    /** Offline (Offline Mode or an unreachable server) renews nothing; reconnecting refreshes the session. */
    private val paused: () -> Boolean = { false },
) {
    private var maintenanceJob: Job? = null

    /** Runtime ownership keeps renewal alive when a phone or external scene disconnects. */
    fun start(scope: CoroutineScope): Job = maintenanceJob?.takeIf { it.isActive }
        ?: scope.launch { maintainWhileMounted() }.also { maintenanceJob = it }

    fun close() {
        maintenanceJob?.cancel()
        maintenanceJob = null
    }

    suspend fun refreshNow() {
        runCatching { sessionPort.refreshActiveSession() }
    }

    suspend fun maintainWhileMounted() {
        while (currentCoroutineContext().isActive) {
            waitForNextRefresh(refreshIntervalMillis)
            if (!paused()) refreshNow()
        }
    }
}

const val ProviderSessionRefreshIntervalMillis: Long = 30L * 60L * 1_000L

/**
 * When an offline-restored session retries its server. [networkPollMillis] bounds how soon a
 * returning network is noticed; [backoffMillis] spaces attempts while the server stays unreachable,
 * and its last entry is the cap.
 */
data class NaviampCoreReconnectSchedule(
    val networkPollMillis: Long = 3_000L,
    val backoffMillis: List<Long> = listOf(5_000L, 15_000L, 30_000L, 60_000L, 120_000L, 300_000L),
) {
    fun delayAfter(failures: Int): Long = backoffMillis[failures.coerceIn(0, backoffMillis.lastIndex)]
}

class NaviampCoreConnectionController(
    private val connection: NaviampConnectionController,
    private val stateStore: NaviampCoreStateStore,
    private val sessionPort: NaviampCoreProviderSessionPort,
    initialInventory: NaviampCoreConnectionInventory = NaviampCoreConnectionInventory(),
    private val onSourceChanging: (previousSourceId: String?, newSourceId: String) -> Unit = { _, _ -> },
    private val onConnected: (String) -> Unit = {},
    private val onUserConnected: (String) -> Unit = {},
    private val onOfflineRestored: (String) -> Unit = {},
    private val certificateFiles: NaviampCoreCertificateFilePort? = null,
    private val onCompanionChanged: (String) -> Unit = {},
    private val onSavedSourceSelected: (String, Boolean) -> Unit = { id, _ -> onConnected(id) },
    /** The host's network fact; null when the host cannot observe one, so Core never assumes "no network". */
    private val networkMetering: app.naviamp.domain.network.NetworkMeteringSource? = null,
    /** The user's explicit Offline Mode: no automatic connection attempts while it is on. */
    private val offlineModeEnabled: () -> Boolean = { false },
    /** A background reconnect from offline refreshes content but must not restart or replace playback. */
    private val onReconnected: (String) -> Unit = {},
    /** Offline Mode turned on in a connected session: show offline content, but keep what is playing. */
    private val onOfflineModeEntered: (String) -> Unit = {},
    /** The user connected while Offline Mode was on, which turns the setting off. */
    private val turnOffOfflineMode: () -> Unit = {},
    private val recoveryScope: CoroutineScope? = null,
    private val reconnectSchedule: NaviampCoreReconnectSchedule = NaviampCoreReconnectSchedule(),
    /** Stops what plays from the server with these sources, before it is deleted. */
    private val stopServerPlayback: (Set<String>) -> Unit = {},
    /** Stops the downloads of the server with these sources, and returns once none is running. */
    private val stopServerDownloads: suspend (Set<String>) -> Unit = {},
    /** The server with these sources is deleted, or still there because the deletion failed. */
    private val onServerDeletionFinished: (sourceIds: Set<String>, deleted: Boolean) -> Unit = { _, _ -> },
    /** Recent connection attempts and what started them, for diagnostics. */
    val attemptLog: NaviampConnectionAttemptLog = NaviampConnectionAttemptLog(),
) : NaviampCoreCommandController {
    private var inventory = initialInventory
    private var editingConnectionId: String? = null
    private var originalEditingForm: ConnectionFormState? = null
    private var librarySourceConnection: NaviampCoreEditableConnection? = null
    private var accountAttempt: Job? = null
    /** Every attempt that has not ended, whatever started it, with what it connects to. */
    private val runningAttempts = mutableMapOf<Job, NaviampCoreConnectionRequest>()
    private val sourcesBeingDeleted = mutableSetOf<String>()
    /** Changes with every request, cancel or confirmation, so an overtaken request opens no dialog. */
    private var deletionRequest = 0L
    private var recovery: Job? = null
    private var runtimeRecoveryScope: CoroutineScope? = null
    private var recoveringSourceId: String? = null
    private var certificateSelectionGeneration = 0L
    /** Changes whenever the editor opens, closes or changes, so a slow save can tell it is stale. */
    private var editorGeneration = 0L
    /** Reconnects of the current source running under an open editor that did not start them (#727). */
    private var editorGuardedReconnects = 0
    /** The route the open editor belongs to; null while no editor is open. */
    private var editorRoute: app.naviamp.ui.SharedRoute? = null

    init {
        publishConnection()
    }

    /** Publishes repository changes made by a shared settings import without reconnecting. */
    fun replaceSavedConnections(connections: List<NaviampCoreSavedConnectionRecord>) {
        sessionPort.replaceSavedConnections(connections)
        inventory = inventory.copy(connections = connections)
        publishConnection()
    }

    /**
     * Opens an imported profile for its local password. Connecting reconnects that saved profile
     * rather than adding a new connection that would duplicate it.
     */
    fun editImportedConnection(id: String, form: ConnectionFormState) {
        editorGeneration++
        // The import moves to Settings to show this editor.
        editorRoute = app.naviamp.ui.SharedRoute.Settings
        editingConnectionId = id
        originalEditingForm = form
        stateStore.updateShell { shell ->
            shell.copy(
                connectionSettings = shell.connectionSettings.copy(
                    connection = shell.connectionSettings.connection.copy(
                        editingConnection = true,
                        editingSavedConnection = true,
                        saveWithoutReconnect = false,
                        form = form,
                    ),
                ),
            )
        }
    }

    /**
     * Reconnects a saved connection that an import matched and that already holds credentials,
     * so importing settings never asks again for a password this device already has.
     */
    suspend fun reconnectImportedConnection(id: String): Boolean =
        connect(NaviampCoreConnectionRequest.Saved(id), NaviampConnectionAttemptTrigger.SettingsImport)

    suspend fun resetAfterDatabaseClear() {
        certificateSelectionGeneration++
        // Before anything suspends: a save waiting on its companion check must not commit afterwards.
        editorGeneration++
        accountAttempt?.cancel()
        accountAttempt?.join()
        accountAttempt = null
        cancelAttempts { true }
        // Join, and only after the account attempt: a cancelled switch resumes recovery as it
        // unwinds, and a cancelled retry restores its pre-attempt state; neither may land after the
        // reset and revive the deleted source.
        stopRecovery()
        updateAccounts { NaviampAccountSwitcherUi() }
        sessionPort.clearActiveSession()
        inventory = NaviampCoreConnectionInventory()
        editingConnectionId = null
        originalEditingForm = null
        connection.disconnected(NaviampConnectionStatus.DatabaseReset)
        stateStore.updateShell { shell ->
            shell.copy(
                connectionSettings = shell.connectionSettings.copy(
                    connection = shell.connectionSettings.connection.copy(
                        editingConnection = false,
                        editingSavedConnection = false,
                        saveWithoutReconnect = false,
                        form = ConnectionFormState(),
                        availableMusicFolders = emptyList(),
                        musicFoldersLoadFailed = false,
                    ),
                ),
            )
        }
        publishConnection()
    }

    /** Restores the most recently used saved source without requiring host startup policy. */
    suspend fun restoreInitialConnection() {
        if (connection.state.value.connected || connection.state.value.isConnecting) return
        val saved = inventory.currentSourceId
            ?.let { currentId -> inventory.connections.firstOrNull { it.id == currentId } }
            ?: inventory.connections.firstOrNull()
            ?: return
        // An attempt that cannot succeed only delays offline content behind the provider timeouts (#702).
        if (offlineModeEnabled() || networkDisconnected()) {
            enterOffline(saved.id, previousSourceId = stateStore.state.value.shell.connectionSettings.currentSourceId,
                clearExistingPlayback = false)
            return
        }
        connect(NaviampCoreConnectionRequest.Saved(saved.id), NaviampConnectionAttemptTrigger.StartupRestore, userInitiated = false)
    }

    private fun networkDisconnected(): Boolean =
        networkMetering?.current() == app.naviamp.domain.network.NetworkMetering.Disconnected

    /**
     * While an offline-restored session lasts, retries the saved source: at once when the network
     * returns, otherwise on a capped backoff. Offline Mode and a known-missing network skip attempts.
     * Any user connection, switch or disconnect leaves offline and ends the loop.
     */
    private fun startRecovery(sourceId: String) {
        if (sourceId in sourcesBeingDeleted) return
        val scope = runtimeRecoveryScope ?: recoveryScope ?: return
        recovery?.cancel()
        recoveringSourceId = sourceId
        recovery = scope.launch { recover(sourceId) }
    }

    /**
     * Cancels recovery and waits for it to unwind. A cancelled retry restores its pre-attempt state
     * as it unwinds, so anything that changes the session afterwards must not run before it lands.
     */
    private suspend fun stopRecovery() {
        recovery?.cancelAndJoin()
        recovery = null
        recoveringSourceId = null
    }

    /**
     * Whether a user-visible attempt is running. A background recovery attempt never blocks what the
     * user asks for: their request supersedes it (see [connect]).
     */
    private fun foregroundConnecting(): Boolean =
        connection.state.value.let { it.isConnecting && !it.backgroundRecovery }

    private fun resumeRecoveryIfOffline() {
        val runtime = connection.state.value
        val sourceId = runtime.sourceId
        if (runtime.offline && !runtime.isConnecting && sourceId != null && recovery?.isActive != true) startRecovery(sourceId)
    }

    /**
     * Runtime-owned like provider-session renewal: the loop only runs once a host starts runtime
     * services. Starting it while already offline begins recovering at once.
     */
    fun startRecovery(scope: CoroutineScope) {
        if (runtimeRecoveryScope != null) return
        runtimeRecoveryScope = scope
        val runtime = connection.state.value
        val sourceId = runtime.sourceId
        if (runtime.offline && sourceId != null && recovery?.isActive != true) startRecovery(sourceId)
        // Turning Offline Mode off needs no watch: the recovery loop retries once it is off.
        scope.launch {
            stateStore.state.map { offlineModeEnabled() }.distinctUntilChanged().collect { enabled ->
                if (enabled) enterOfflineMode()
            }
        }
    }

    /**
     * Offline Mode takes effect at once, not at the next launch: a connected session goes offline
     * as a launch with it on would, keeping playback, and recovers when the user turns it off.
     */
    private fun enterOfflineMode() {
        val runtime = connection.state.value
        val sourceId = runtime.sourceId ?: return
        if (runtime.phase != NaviampConnectionPhase.Connected) return
        connection.offline(sourceId = sourceId, status = NaviampConnectionStatus.Offline)
        publishConnection()
        onOfflineModeEntered(sourceId)
        startRecovery(sourceId)
    }

    private suspend fun recover(sourceId: String) {
        var failures = 0
        var waitedMillis = 0L
        var networkWasMissing = networkDisconnected()
        while (currentCoroutineContext().isActive) {
            val runtime = connection.state.value
            if (!runtime.offline || runtime.sourceId != sourceId) return
            val missing = networkDisconnected()
            if (offlineModeEnabled() || missing || runtime.isConnecting) {
                networkWasMissing = networkWasMissing || missing
                delay(reconnectSchedule.networkPollMillis)
                continue
            }
            val due = reconnectSchedule.delayAfter(failures)
            if (!networkWasMissing && waitedMillis < due) {
                val step = minOf(reconnectSchedule.networkPollMillis, due - waitedMillis)
                delay(step)
                waitedMillis += step
                continue
            }
            networkWasMissing = false
            waitedMillis = 0L
            when (retry(sourceId)) {
                RecoveryOutcome.Connected, RecoveryOutcome.Rejected -> return
                RecoveryOutcome.Unreachable -> failures += 1
                // Offline Mode cancelled the attempt; the loop now idles until it is turned off.
                RecoveryOutcome.Interrupted -> Unit
            }
        }
    }

    private enum class RecoveryOutcome { Connected, Unreachable, Rejected, Interrupted }

    /**
     * One background attempt. Offline Mode turned on mid-attempt cancels it, and a late success is
     * still refused at commit, so the session never goes online against the user's choice. A server
     * that rejects the saved account or certificate is not retried: the session stays offline with
     * downloads available and shows why.
     */
    private suspend fun retry(sourceId: String): RecoveryOutcome = kotlinx.coroutines.coroutineScope {
        var cause: Throwable? = null
        val attempt = async {
            connect(
                NaviampCoreConnectionRequest.Saved(sourceId),
                NaviampConnectionAttemptTrigger.OfflineRecovery,
                preserveExistingSession = true,
                userInitiated = false,
                onPreservedFailure = { cause = it },
                commitIf = { !offlineModeEnabled() },
                automatic = true,
                // A background success must not close a connection editor the user has open.
                preserveEditor = true,
                onSessionConnected = onReconnected,
            )
        }
        val offlineModeWatch = launch {
            stateStore.state.first { offlineModeEnabled() }
            attempt.cancel()
        }
        val connected = try {
            attempt.await()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            currentCoroutineContext().ensureActive()
            return@coroutineScope RecoveryOutcome.Interrupted
        } finally {
            offlineModeWatch.cancel()
        }
        val failure = cause
        when {
            connected -> RecoveryOutcome.Connected
            failure != null && !connectionFailureAllowsOfflineRestoration(failure) -> {
                connection.offline(
                    sourceId = sourceId,
                    status = NaviampConnectionStatus.Failed(connectionFailure(failure)),
                    statusIsError = true,
                )
                publishConnection()
                RecoveryOutcome.Rejected
            }
            else -> RecoveryOutcome.Unreachable
        }
    }

    /** Validates a one-time setup password through the existing source, without clearing playback/cache. */
    internal suspend fun updateProvisioningCredential(sourceId: String, password: String): Boolean =
        checkProvisioningCredential(sourceId, password) == NaviampCoreCredentialCheck.Accepted

    /**
     * Whether the source still accepts the saved [password]. Unlike a typed one, nobody asked for this
     * check, so Offline Mode leaves the answer unknown instead of contacting the server.
     */
    internal suspend fun checkSavedProvisioningCredential(sourceId: String, password: String): NaviampCoreCredentialCheck =
        if (offlineModeEnabled()) NaviampCoreCredentialCheck.Unknown else checkProvisioningCredential(sourceId, password)

    /** As [updateProvisioningCredential], telling a refused credential from a server that could not be asked. */
    private suspend fun checkProvisioningCredential(sourceId: String, password: String): NaviampCoreCredentialCheck {
        if (password.isBlank() || sessionPort.currentSourceId() != sourceId) return NaviampCoreCredentialCheck.Unknown
        val editable = sessionPort.currentProvisioningConnection() ?: return NaviampCoreCredentialCheck.Unknown
        if (sessionPort.currentSourceId() != sourceId) return NaviampCoreCredentialCheck.Unknown
        var failure: Throwable? = null
        val accepted = connect(
            NaviampCoreConnectionRequest.Form(editable.form.copy(password = password), sourceId),
            NaviampConnectionAttemptTrigger.ProvisioningCredential,
            preserveExistingSession = true,
            // TV setup continues after validation: refresh in the background, keep the live queue
            // and playback, and leave the user on the setup page.
            userInitiated = false,
            onPreservedFailure = { failure = it },
            onSessionConnected = onReconnected,
        )
        return when {
            accepted -> NaviampCoreCredentialCheck.Accepted
            failure?.let(::connectionFailureRejectsCredential) == true -> NaviampCoreCredentialCheck.Rejected
            else -> NaviampCoreCredentialCheck.Unknown
        }
    }

    /**
     * Saves a transferred account without changing the active account (#714). Returns its id, or
     * null when the form is invalid or the server rejects it.
     */
    internal suspend fun saveTransferredConnection(form: ConnectionFormState, existingSourceId: String?): String? {
        if (connectionFormError(form, hasSavedConnectionForLogin = existingSourceId != null) != null) return null
        val id = try {
            sessionPort.saveValidatedConnection(form, existingSourceId)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        replaceSavedConnections(sessionPort.initialInventory().connections)
        return id
    }

    /** Makes a transferred account the active one, as choosing it in the account switcher would. */
    internal suspend fun activateTransferredConnection(id: String): Boolean =
        id == inventory.currentSourceId && connection.state.value.connected ||
            connect(NaviampCoreConnectionRequest.Saved(id), NaviampConnectionAttemptTrigger.AccountTransfer)

    /** Validates and commits an encrypted Connect offer through the normal provider-session owner. */
    internal suspend fun provisionConnect(form: ConnectionFormState): Boolean {
        val active = inventory.currentSourceId
            ?.let { currentId -> inventory.connections.firstOrNull { it.id == currentId } }
        if (
            connection.state.value.connected &&
            active != null &&
            active.isSameLogin(form)
        ) {
            val companion = form.aurralCompanion ?: return true
            if (connectionFormError(form, hasSavedConnectionForLogin = true) != null) return false
            return try {
                if (companion.enabled && companionVerificationError(companion) != null) return false
                sessionPort.saveAurralCompanion(active.id, companion)
                onCompanionChanged(active.id)
                true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
        val companion = form.aurralCompanion
        if (companion != null && companion.enabled && form.providerId != app.naviamp.domain.provider.ProviderIdAurral &&
            companionVerificationError(companion) != null) return false
        // The same account may already be saved here without being active. Update and activate it,
        // because adding it again is refused as a duplicate.
        val saved = inventory.connections.firstOrNull { it.isSameAccount(form) }
        return connect(
            NaviampCoreConnectionRequest.Form(form, savedConnectionId = saved?.id),
            NaviampConnectionAttemptTrigger.ConnectProvisioning,
        )
    }

    /** Provider, server, username, and library selection identify one saved account. */
    private fun NaviampCoreSavedConnectionRecord.isSameAccount(form: ConnectionFormState): Boolean =
        isSameLogin(form) &&
            app.naviamp.domain.source.normalizedMusicFolderIds(selectedMusicFolderIds).toSet() ==
            app.naviamp.domain.source.normalizedMusicFolderIds(form.selectedMusicFolderIds).toSet()

    /** The same user on the same server, whichever libraries are selected. */
    private fun NaviampCoreSavedConnectionRecord.isSameLogin(form: ConnectionFormState): Boolean =
        providerId == form.providerId &&
            sameServerUrl(serverUrl, form.serverUrl) &&
            username == form.username.trim()

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult {
        // The Servers page also sends CancelDelete when it is laid out again, maybe under a native picker.
        if (command is NaviampCoreCommand.Connection && command !is NaviampCoreCommand.Connection.ChooseCertificate &&
            command != NaviampCoreCommand.Connection.CancelDelete
        ) {
            certificateSelectionGeneration++
        }
        when (command) {
            is NaviampCoreCommand.Connection.ChangeForm -> updateForm(command.form)
            NaviampCoreCommand.Connection.New -> openNewForm()
            NaviampCoreCommand.Connection.CancelForm -> {
                val adding = accountSwitcher().addingAccount
                accountAttempt?.cancel()
                setEditing(false)
                discardFormStatus()
                if (adding) updateAccounts { NaviampAccountSwitcherUi(visible = true) }
            }
            NaviampCoreCommand.Connection.OpenAccounts -> updateAccounts {
                it.copy(visible = true, addingAccount = false, error = null)
            }
            NaviampCoreCommand.Connection.CloseAccounts -> {
                accountAttempt?.cancel()
                updateAccounts { it.copy(visible = false, error = null) }
            }
            NaviampCoreCommand.Connection.AddAccount -> {
                if (!foregroundConnecting()) {
                    updateAccounts { NaviampAccountSwitcherUi(addingAccount = true) }
                    openNewForm()
                }
            }
            NaviampCoreCommand.Connection.CancelDelete -> cancelDelete()
            NaviampCoreCommand.Connection.Connect,
            is NaviampCoreCommand.Connection.RequestDelete,
            is NaviampCoreCommand.Connection.ChooseCertificate,
            NaviampCoreCommand.Connection.EditCurrent,
            is NaviampCoreCommand.Connection.Edit,
            is NaviampCoreCommand.Connection.Delete,
            is NaviampCoreCommand.Connection.ConnectSaved,
            is NaviampCoreCommand.Connection.SwitchAccount,
            is NaviampCoreCommand.Connection.SelectSavedSource,
            -> return NaviampCoreImmediateCommandResult.Deferred
            is NaviampCoreCommand.Library.ToggleSource -> toggleLibrarySource(command.id)
            NaviampCoreCommand.Library.CancelSources -> closeLibrarySources()
            NaviampCoreCommand.Library.OpenSources,
            NaviampCoreCommand.Library.RetrySources,
            NaviampCoreCommand.Library.SaveSources,
            -> return NaviampCoreImmediateCommandResult.Deferred
            else -> return NaviampCoreImmediateCommandResult.Unhandled
        }
        return NaviampCoreImmediateCommandResult.Handled()
    }

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        if (command is NaviampCoreCommand.Connection && command !is NaviampCoreCommand.Connection.ChooseCertificate) {
            certificateSelectionGeneration++
        }
        when (command) {
            is NaviampCoreCommand.Connection.ChooseCertificate -> chooseCertificate(command.kind, command.companion)
            NaviampCoreCommand.Connection.Connect -> save()
            is NaviampCoreCommand.Connection.SelectSavedSource -> {
                val runtime = connection.state.value
                if (command.id.isBlank() || command.id in sourcesBeingDeleted || foregroundConnecting() || stateStore.state.value.shell.connect.remotePlaybackAuthorityActive ||
                    inventory.connections.none { it.id == command.id } ||
                    (command.reconnect && command.id != inventory.currentSourceId))
                    return NaviampCoreCommandResult.SavedSourceSelected(false)
                if (!command.reconnect && command.id == inventory.currentSourceId && runtime.connected)
                    return NaviampCoreCommandResult.SavedSourceSelected(true)
                val previousId = inventory.currentSourceId
                val selected = kotlinx.coroutines.withTimeoutOrNull(30_000L) {
                    connect(NaviampCoreConnectionRequest.Saved(command.id), NaviampConnectionAttemptTrigger.SavedSourceSelection, preserveExistingSession = true,
                        userInitiated = false, preserveEditor = true,
                        onSessionConnected = { id -> onSavedSourceSelected(id, id != previousId) })
                } == true
                if (selected && previousId != command.id) stateStore.updateShell { shell -> shell.copy(
                    connectionSettings = shell.connectionSettings.copy(
                        accountSelectionGeneration = shell.connectionSettings.accountSelectionGeneration + 1L)) }
                return NaviampCoreCommandResult.SavedSourceSelected(selected)
            }
            is NaviampCoreCommand.Connection.SwitchAccount -> {
                val id = command.connection.id
                when {
                    foregroundConnecting() || id in sourcesBeingDeleted -> Unit
                    inventory.connections.none { it.id == id } -> updateAccounts {
                        it.copy(visible = true, error = NaviampAccountSwitcherError.ConnectionFailed)
                    }
                    id == inventory.currentSourceId && connection.state.value.connected -> {
                        onUserConnected(id)
                        completeAccountSelection()
                    }
                    else -> connectAccount(NaviampCoreConnectionRequest.Saved(id))
                }
            }
            is NaviampCoreCommand.Connection.ConnectSaved ->
                connect(NaviampCoreConnectionRequest.Saved(command.connection.id), NaviampConnectionAttemptTrigger.SavedConnectionButton)
            NaviampCoreCommand.Connection.EditCurrent -> {
                val id = inventory.currentSourceId
                if (id == null) publishStatus(NaviampConnectionStatus.NoActiveConnection) else edit(id)
            }
            is NaviampCoreCommand.Connection.Edit -> edit(command.connection.id)
            is NaviampCoreCommand.Connection.RequestDelete -> requestDelete(command.connection)
            is NaviampCoreCommand.Connection.Delete -> delete(command.connection)
            NaviampCoreCommand.Library.OpenSources,
            NaviampCoreCommand.Library.RetrySources,
            -> openLibrarySources()
            NaviampCoreCommand.Library.SaveSources -> saveLibrarySources()
            else -> return null
        }
        return NaviampCoreCommandResult.Completed
    }

    private suspend fun chooseCertificate(kind: NaviampConnectionCertificateKind, companion: Boolean = false) {
        val port = certificateFiles ?: return
        val before = stateStore.state.value.shell.connectionSettings.connection
        if (before.isConnecting) return
        val generation = ++certificateSelectionGeneration
        val editing = editingConnectionId
        val path = try { port.chooseAndCopy(kind) } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (generation != certificateSelectionGeneration) return
            stateStore.updateShell { shell -> shell.copy(connectionSettings = shell.connectionSettings.copy(
                connection = shell.connectionSettings.connection.copy(status = NaviampConnectionStatus.Key("connection_certificate_import_failed"), statusIsError = true),
            )) }
            return
        }?.takeIf { it.isNotBlank() } ?: return
        // Do not apply a late picker result to another form or overwrite edits made while it was open.
        val current = stateStore.state.value.shell.connectionSettings.connection
        if (generation != certificateSelectionGeneration || editing != editingConnectionId || current.form != before.form || current.isConnecting) return
        if (companion) {
            val attachment = before.form.aurralCompanion ?: return
            val tls = when (kind) {
                NaviampConnectionCertificateKind.ServerAuthority -> attachment.tlsSettings.copy(customCertificatePath = path)
                NaviampConnectionCertificateKind.ClientIdentity -> attachment.tlsSettings.copy(clientCertificateKeyStorePath = path)
            }
            updateForm(before.form.copy(aurralCompanion = attachment.copy(tlsSettings = tls)))
            return
        }
        updateForm(when (kind) {
            NaviampConnectionCertificateKind.ServerAuthority -> before.form.copy(customCertificatePath = path)
            NaviampConnectionCertificateKind.ClientIdentity -> before.form.copy(clientCertificatePath = path)
        })
    }

    private suspend fun connect(
        request: NaviampCoreConnectionRequest,
        trigger: NaviampConnectionAttemptTrigger,
        preserveExistingSession: Boolean = false,
        userInitiated: Boolean = true,
        forceSourceRefresh: Boolean = false,
        onPreservedFailure: (Throwable?) -> Unit = {},
        /** Checked just before a success commits; false discards it and restores the previous state. */
        commitIf: () -> Boolean = { true },
        preserveEditor: Boolean = false,
        onSessionConnected: (String) -> Unit = onConnected,
        /** True only for Core's own offline recovery; anything else supersedes that recovery. */
        automatic: Boolean = false,
    ): Boolean {
        if (reconnectsCurrentSourceUnderEditor(request, trigger)) {
            // #727: a reconnect of the current source that the open editor did not ask for keeps the
            // session, the editor with its unsaved edits, and the page the user is on. Leaving the
            // page still closes the editor while it runs (see [routeSelected]).
            editorGuardedReconnects++
            return try {
                runConnect(request, trigger, preserveExistingSession = true, userInitiated = false,
                    forceSourceRefresh, onPreservedFailure, commitIf, preserveEditor = true,
                    // Refresh like a background reconnect; never restore the saved playback session over the live queue.
                    onSessionConnected = onReconnected, automatic)
            } finally {
                editorGuardedReconnects--
            }
        }
        return runConnect(request, trigger, preserveExistingSession, userInitiated, forceSourceRefresh,
            onPreservedFailure, commitIf, preserveEditor, onSessionConnected, automatic)
    }

    /** Only the editor's own save, or an import started from its form, may close it or leave its page. */
    private fun reconnectsCurrentSourceUnderEditor(
        request: NaviampCoreConnectionRequest,
        trigger: NaviampConnectionAttemptTrigger,
    ): Boolean {
        if (trigger == NaviampConnectionAttemptTrigger.EditorSave || trigger == NaviampConnectionAttemptTrigger.SettingsImport) return false
        if (!stateStore.state.value.shell.connectionSettings.connection.editingConnection) return false
        val id = when (request) {
            is NaviampCoreConnectionRequest.Saved -> request.id
            is NaviampCoreConnectionRequest.Form -> request.savedConnectionId
        } ?: return false
        return id == inventory.currentSourceId && connection.state.value.connected
    }

    /** Whether [request] connects to the server with these saved sources, also with a form for the same login. */
    private fun connectsTo(request: NaviampCoreConnectionRequest, sourceIds: Set<String>): Boolean = when (request) {
        is NaviampCoreConnectionRequest.Saved -> request.id in sourceIds
        is NaviampCoreConnectionRequest.Form -> request.savedConnectionId in sourceIds || connectionsOf(request, sourceIds).isNotEmpty()
    }

    private fun connectionsOf(request: NaviampCoreConnectionRequest.Form, sourceIds: Set<String>) =
        inventory.connections.filter { it.id in sourceIds && (it.id == request.savedConnectionId || it.isSameLogin(request.form)) }

    private fun isDeleted(id: String): Boolean = try {
        sessionPort.sourceIdsOfServer(id).isEmpty()
    } catch (_: Exception) {
        // The attempt meets the same failure, and reports it.
        false
    }

    /** Ends the chosen attempts, and returns once none of them can change the session or save anything. */
    private suspend fun cancelAttempts(chosen: (NaviampCoreConnectionRequest) -> Boolean) {
        val own = currentCoroutineContext().job
        runningAttempts.filter { (job, request) -> job != own && chosen(request) }.keys.forEach { it.cancelAndJoin() }
    }

    /**
     * The one way to run an attempt: none starts for a server that is deleted or being deleted, and one that runs can
     * be ended by [cancelAttempts] without cancelling its caller, which then gets false.
     */
    private suspend fun runConnect(
        request: NaviampCoreConnectionRequest,
        trigger: NaviampConnectionAttemptTrigger,
        preserveExistingSession: Boolean,
        userInitiated: Boolean,
        forceSourceRefresh: Boolean,
        onPreservedFailure: (Throwable?) -> Unit,
        commitIf: () -> Boolean,
        preserveEditor: Boolean,
        onSessionConnected: (String) -> Unit,
        automatic: Boolean,
    ): Boolean {
        val attempt = attemptLog.started(trigger, request, route = currentRoute().name,
            editorOpen = stateStore.state.value.shell.connectionSettings.connection.editingConnection)
        val savedId = when (request) {
            is NaviampCoreConnectionRequest.Saved -> request.id
            is NaviampCoreConnectionRequest.Form -> request.savedConnectionId
        }
        if (connectsTo(request, sourcesBeingDeleted) || savedId != null && isDeleted(savedId)) {
            attemptLog.finished(attempt, NaviampConnectionAttemptOutcome.Refused)
            if (request is NaviampCoreConnectionRequest.Form && trigger in FormTriggers) {
                showFormError(connectionsOf(request, sourcesBeingDeleted).firstOrNull()?.let { NaviampConnectionStatus.Deleting(it.displayName) }
                    ?: NaviampConnectionStatus.Key(ConnectionSaveFailedStatus))
            }
            return false
        }
        return coroutineScope {
            val running = async(start = CoroutineStart.UNDISPATCHED) {
                val job = currentCoroutineContext().job
                runningAttempts[job] = request
                try {
                    runAttempt(attempt, request, trigger, preserveExistingSession, userInitiated, forceSourceRefresh,
                        onPreservedFailure, commitIf, preserveEditor, onSessionConnected, automatic)
                } finally {
                    runningAttempts -= job
                }
            }
            try {
                running.await()
            } catch (_: kotlinx.coroutines.CancellationException) {
                currentCoroutineContext().ensureActive()
                false
            }
        }
    }

    private suspend fun runAttempt(
        attempt: Long,
        request: NaviampCoreConnectionRequest,
        trigger: NaviampConnectionAttemptTrigger,
        preserveExistingSession: Boolean,
        userInitiated: Boolean,
        forceSourceRefresh: Boolean,
        onPreservedFailure: (Throwable?) -> Unit,
        commitIf: () -> Boolean,
        preserveEditor: Boolean,
        onSessionConnected: (String) -> Unit,
        automatic: Boolean,
    ): Boolean {
        // An attempt that may close the editor, or that switches to another source, supersedes any
        // save still waiting on its companion check, before anything here suspends (stopRecovery joins a running retry). Background retries of the
        // current source that keep the editor open leave it alone.
        val switchesSource = (request as? NaviampCoreConnectionRequest.Saved)?.id?.let { it != inventory.currentSourceId } == true
        if (!preserveEditor || switchesSource) editorGeneration++
        // A switch or reconnect the user asked for replaces a background retry; otherwise begin()
        // would refuse it while the retry is connecting and the request would be lost.
        if (!automatic) try {
            stopRecovery()
            // An attempt that no longer shows as connecting, because the server it left was deleted, gives way to this one.
            if (!connection.state.value.isConnecting) cancelAttempts { true }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            attemptLog.finished(attempt, NaviampConnectionAttemptOutcome.Cancelled)
            // The retry it stopped may still be ending, and shows as connecting until then.
            withContext(NonCancellable) { stopRecovery() }
            resumeRecoveryIfOffline()
            throw cancelled
        }
        if (request is NaviampCoreConnectionRequest.Form) {
            connectionFormError(
                form = request.form,
                hasSavedConnectionForLogin = request.savedConnectionId != null,
            )?.let { error ->
                attemptLog.finished(attempt, NaviampConnectionAttemptOutcome.Invalid, error)
                if (!preserveExistingSession) {
                    connection.failed(NaviampConnectionStatus.Key(error))
                    publishConnection()
                    countErrorOccurrence()
                } else {
                    onPreservedFailure(null)
                }
                return false
            }
        }
        val previousStatus = stateStore.state.value.shell.connectionSettings.connection.status
        val previousConnection = connection.state.value
        val previousCurrentId = inventory.currentSourceId
        fun restorePrevious() {
            if (inventory.currentSourceId != previousCurrentId) {
                // Its server was deleted meanwhile, and the deletion has said so.
                if (connection.state.value.isConnecting) connection.disconnected()
                publishConnection()
                return
            }
            connection.restore(previousConnection)
            publishConnection()
            stateStore.updateShell { shell -> shell.copy(connectionSettings = shell.connectionSettings.copy(
                connection = shell.connectionSettings.connection.copy(status = previousStatus))) }
        }
        val plan = connection.begin(
            restoreSavedSession = preserveExistingSession || request is NaviampCoreConnectionRequest.Saved,
            preserveExistingConnection = preserveExistingSession,
            automaticRecovery = automatic,
        )
        if (plan == null) {
            attemptLog.finished(attempt, NaviampConnectionAttemptOutcome.Refused)
            return false
        }
        attemptLog.planned(attempt, restoring = plan.restoreSavedSession, clearsPlayback = plan.clearExistingPlayback)
        val previousSourceId = stateStore.state.value.shell.connectionSettings.currentSourceId
        val leavesOfflineMode = offlineModeEnabled() && trigger.connectsOnRequest
        publishConnection()
        var connected = false
        runCatching {
            // A provider may report a cancelled request as an ordinary failure, or finish it anyway.
            try { sessionPort.connect(request, plan) } finally { currentCoroutineContext().ensureActive() }
        }.onSuccess { session ->
                if (!commitIf()) {
                    attemptLog.finished(attempt, NaviampConnectionAttemptOutcome.Discarded)
                    restorePrevious()
                    return@onSuccess
                }
                if (previousSourceId != session.sourceId || plan.clearExistingPlayback || forceSourceRefresh) {
                    onSourceChanging(previousSourceId, session.sourceId)
                }
                inventory = session.inventory
                if (!preserveEditor) {
                    editingConnectionId = null
                    originalEditingForm = null
                }
                // Asking to connect is the newer choice; staying in Offline Mode would leave a connected
                // session with its artwork and streaming still blocked.
                if (leavesOfflineMode) turnOffOfflineMode()
                connection.connected(
                    sourceId = session.sourceId,
                    serverVersion = session.serverVersion,
                    status = NaviampConnectionStatus.Connected(session.displayName),
                )
                if (!preserveEditor) stateStore.updateShell { shell ->
                    shell.copy(
                        connectionSettings = shell.connectionSettings.copy(
                            connection = shell.connectionSettings.connection.copy(
                                editingConnection = false,
                                editingSavedConnection = false,
                                saveWithoutReconnect = false,
                            ),
                        ),
                    )
                }
                publishConnection()
                onSessionConnected(session.sourceId)
                if (userInitiated) onUserConnected(session.sourceId)
                attemptLog.finished(attempt, NaviampConnectionAttemptOutcome.Connected)
                connected = true
                // Offline Mode turned on while this attempt ran, or left on by one that only refreshes settings.
                if (offlineModeEnabled()) enterOfflineMode()
            }
            .onFailure { cause ->
                if (cause is kotlinx.coroutines.CancellationException || preserveExistingSession) {
                    attemptLog.finished(attempt,
                        if (cause is kotlinx.coroutines.CancellationException) NaviampConnectionAttemptOutcome.Cancelled
                        else NaviampConnectionAttemptOutcome.KeptPrevious,
                        (cause as? kotlinx.coroutines.CancellationException)?.let { null }
                            ?: connectionFailure(cause).diagnosticDetail())
                    restorePrevious()
                    // A user attempt that ends back on the offline session it replaced, whether it
                    // failed or was cancelled (Back during an account switch), resumes recovery.
                    // Recovery runs on the runtime scope, so this caller's cancellation cannot stop it.
                    if (!automatic) resumeRecoveryIfOffline()
                    if (cause is kotlinx.coroutines.CancellationException) throw cause
                    onPreservedFailure(cause)
                    return@onFailure
                }
                val savedSourceId = (request as? NaviampCoreConnectionRequest.Saved)?.id
                if (savedSourceId != null && connectionFailureAllowsOfflineRestoration(cause)) {
                    attemptLog.finished(attempt, NaviampConnectionAttemptOutcome.Offline,
                        connectionFailure(cause).diagnosticDetail())
                    enterOffline(savedSourceId, previousSourceId, plan.clearExistingPlayback)
                } else {
                    val failure = connectionFailure(cause)
                    attemptLog.finished(attempt, NaviampConnectionAttemptOutcome.Failed, failure.diagnosticDetail())
                    connection.failed(NaviampConnectionStatus.Failed(failure))
                    publishConnection()
                    countErrorOccurrence()
                }
            }
        return connected
    }

    private fun enterOffline(sourceId: String, previousSourceId: String?, clearExistingPlayback: Boolean) {
        if (previousSourceId != sourceId || clearExistingPlayback) onSourceChanging(previousSourceId, sourceId)
        inventory = inventory.copy(currentSourceId = sourceId)
        connection.offline(
            sourceId = sourceId,
            status = NaviampConnectionStatus.Offline,
        )
        publishConnection()
        onOfflineRestored(sourceId)
        startRecovery(sourceId)
    }

    private fun accountSwitcher() = stateStore.state.value.shell.connectionSettings.accountSwitcher

    private fun updateAccounts(transform: (NaviampAccountSwitcherUi) -> NaviampAccountSwitcherUi) {
        stateStore.updateShell { shell -> shell.copy(connectionSettings = shell.connectionSettings.copy(
            accountSwitcher = transform(shell.connectionSettings.accountSwitcher))) }
    }

    private fun completeAccountSelection() {
        stateStore.updateShell { shell -> shell.copy(connectionSettings = shell.connectionSettings.copy(
            accountSwitcher = NaviampAccountSwitcherUi(),
            accountSelectionGeneration = shell.connectionSettings.accountSelectionGeneration + 1L)) }
    }

    /** A saved-account handoff is validated before clearing any of the current account's state. */
    private suspend fun connectAccount(request: NaviampCoreConnectionRequest) {
        if (foregroundConnecting()) return
        val job = currentCoroutineContext()[Job]
        accountAttempt = job
        val adding = accountSwitcher().addingAccount
        updateAccounts { it.copy(connecting = true,
            switchingConnectionId = (request as? NaviampCoreConnectionRequest.Saved)?.id, error = null) }
        var failed = false
        try {
            val succeeded = connect(request, NaviampConnectionAttemptTrigger.AccountSwitch, preserveExistingSession = true,
                onPreservedFailure = { failed = true })
            if (succeeded) completeAccountSelection() else if (failed) updateAccounts { it.copy(
                visible = !adding, connecting = false, switchingConnectionId = null,
                error = NaviampAccountSwitcherError.ConnectionFailed) }
        } finally {
            if (accountAttempt === job) {
                accountAttempt = null
                updateAccounts { it.copy(connecting = false, switchingConnectionId = null) }
            }
        }
    }

    private suspend fun openLibrarySources() {
        val sourceId = inventory.currentSourceId ?: connection.state.value.sourceId
        if (sourceId == null) {
            updateLibrarySourcePicker {
                NaviampLibrarySourcePickerUi(
                    visible = true,
                    errorKind = NaviampLibrarySourcePickerError.ConnectionRequired,
                )
            }
            return
        }
        updateLibrarySourcePicker {
            it.copy(visible = true, loading = true, saving = false, errorKind = null)
        }
        runCatching { sessionPort.editableConnection(sourceId) }
            .onSuccess { editable ->
                librarySourceConnection = editable
                val knownIds = editable.availableMusicFolders.map { it.id }.toSet()
                val retainedSelection = editable.form.selectedMusicFolderIds.filter { it in knownIds }
                val selectedIds = defaultSelectedMusicFolderIds(
                    retainedSelection, editable.availableMusicFolders, editable.requiresMusicFolderSelection)
                updateLibrarySourcePicker {
                    NaviampLibrarySourcePickerUi(
                        visible = true,
                        libraries = editable.availableMusicFolders,
                        selectedIds = selectedIds,
                        errorKind = if (editable.musicFoldersLoadFailed) {
                            NaviampLibrarySourcePickerError.LoadFailed
                        } else {
                            null
                        },
                    )
                }
            }
            .onFailure {
                librarySourceConnection = null
                updateLibrarySourcePicker {
                    NaviampLibrarySourcePickerUi(
                        visible = true,
                        errorKind = NaviampLibrarySourcePickerError.LoadFailed,
                    )
                }
            }
    }

    private fun toggleLibrarySource(id: String) {
        updateLibrarySourcePicker { picker ->
            if (picker.loading || picker.saving || picker.libraries.none { it.id == id }) picker else picker.copy(
                selectedIds = picker.selectedIds.toggleSelectedMusicFolderId(id, requireOne = true),
                errorKind = null,
            )
        }
    }

    private suspend fun saveLibrarySources() {
        val editable = librarySourceConnection ?: return
        val picker = stateStore.state.value.shell.library.sourcePicker
        if (picker.loading || picker.saving || picker.libraries.isEmpty() || picker.selectedIds.isEmpty()) return
        val sourceId = inventory.currentSourceId ?: connection.state.value.sourceId ?: return
        updateLibrarySourcePicker { it.copy(saving = true, errorKind = null) }
        val connected = connect(
            request = NaviampCoreConnectionRequest.Form(
                form = editable.form.copy(selectedMusicFolderIds = musicFolderSelectionToSave(
                    picker.selectedIds, picker.libraries, editable.requiresMusicFolderSelection)),
                savedConnectionId = sourceId,
            ),
            trigger = NaviampConnectionAttemptTrigger.LibrarySources,
            preserveExistingSession = true,
            userInitiated = false,
            forceSourceRefresh = true,
            onPreservedFailure = {
                updateLibrarySourcePicker {
                    it.copy(errorKind = NaviampLibrarySourcePickerError.SaveFailed)
                }
            },
        )
        if (connected) closeLibrarySources() else updateLibrarySourcePicker { it.copy(saving = false) }
    }

    private fun closeLibrarySources() {
        librarySourceConnection = null
        updateLibrarySourcePicker { NaviampLibrarySourcePickerUi() }
    }

    private fun updateLibrarySourcePicker(
        transform: (NaviampLibrarySourcePickerUi) -> NaviampLibrarySourcePickerUi,
    ) {
        stateStore.updateShell { shell ->
            shell.copy(library = shell.library.copy(sourcePicker = transform(shell.library.sourcePicker)))
        }
    }

    private suspend fun edit(id: String) {
        runCatching { sessionPort.editableConnection(id) }
            .onSuccess { editable ->
                editorGeneration++
                editorRoute = currentRoute()
                editingConnectionId = id
                originalEditingForm = editable.form
                stateStore.updateShell { shell ->
                    shell.copy(
                        connectionSettings = shell.connectionSettings.copy(
                            connection = shell.connectionSettings.connection.copy(
                                editingConnection = true,
                                editingSavedConnection = true,
                                form = editable.form,
                                saveWithoutReconnect = isCompanionOnlyEdit(editable.form),
                                availableMusicFolders = editable.availableMusicFolders,
                                musicFoldersLoadFailed = editable.musicFoldersLoadFailed,
                            ),
                        ),
                    )
                }
            }
            .onFailure { cause -> publishStatus(NaviampConnectionStatus.NotFound(cause.message)) }
    }

    /** Whether the current server is being deleted, so that nothing more may start to play from it. */
    fun deletingCurrentServer(): Boolean = inventory.currentSourceId in sourcesBeingDeleted

    /** Opens the confirmation once what would be deleted is known, so it never shows placeholder numbers. */
    private suspend fun requestDelete(saved: NaviampSavedConnectionUi) {
        cancelDelete()
        val request = deletionRequest
        if (saved.id in sourcesBeingDeleted) return
        val summary = try {
            sessionPort.serverDataSummary(saved.id)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (cause: Exception) {
            if (request == deletionRequest) deleteFailed(saved, cause)
            return
        }
        if (request != deletionRequest || summary == null || inventory.connections.none { it.id == saved.id }) return
        publishPendingDeletion(app.naviamp.ui.NaviampServerDeletionUi(
            saved, summary.downloadCount, summary.downloadBytes, summary.unsentChangeCount,
        ))
    }

    private fun cancelDelete() {
        deletionRequest++
        publishPendingDeletion(null)
    }

    private fun publishPendingDeletion(pending: app.naviamp.ui.NaviampServerDeletionUi?) {
        stateStore.updateShell { shell ->
            shell.copy(connectionSettings = shell.connectionSettings.copy(pendingDeletion = pending))
        }
    }

    private fun publishDeletingSources() {
        stateStore.updateShell { shell ->
            shell.copy(connectionSettings = shell.connectionSettings.copy(deletingSourceIds = sourcesBeingDeleted.toSet()))
        }
    }

    private fun endDeletion(sourceIds: Set<String>) {
        sourcesBeingDeleted -= sourceIds
        publishDeletingSources()
    }

    /** Deletes the server, not only the shown folder selection. */
    private suspend fun delete(saved: NaviampSavedConnectionUi) {
        cancelDelete()
        val sourceIds = try {
            sessionPort.sourceIdsOfServer(saved.id)
        } catch (cause: Exception) {
            return deleteFailed(saved, cause)
        }
        // A second Delete, while the first one runs or after it, has nothing left to do.
        if (sourceIds.isEmpty() || sourceIds.any { it in sourcesBeingDeleted }) return
        sourcesBeingDeleted += sourceIds
        publishDeletingSources()
        try {
            deleteSources(saved, sourceIds)
        } finally {
            // Only now, so that a deleted server never looks usable again before it leaves the list.
            endDeletion(sourceIds)
        }
    }

    /** What uses the server stops first; nothing is deleted if that fails. */
    private suspend fun deleteSources(saved: NaviampSavedConnectionUi, sourceIds: Set<String>) {
        var deleted = false
        var certificatePaths = emptySet<String>()
        try {
            // An attempt to connect to this server would bring it back as it ends. One that leaves it goes on.
            cancelAttempts { connectsTo(it, sourceIds) }
            if (recoveringSourceId in sourceIds) stopRecovery()
            stopServerPlayback(sourceIds)
            stopServerDownloads(sourceIds)
            certificatePaths = sessionPort.certificatePathsOnlyOfServer(saved.id)
            val updated = sessionPort.deleteConnection(saved.id)
            // After a failed switch the port may still hold an earlier server than the offline one shown here. Read only
            // now: the user may have switched meanwhile.
            inventory = updated.copy(currentSourceId = inventory.currentSourceId?.takeUnless { it in sourceIds })
            deleted = true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (cause: Exception) {
            deleteFailed(saved, cause)
        } finally {
            if (!deleted) endDeletion(sourceIds)
            onServerDeletionFinished(sourceIds, deleted)
            if (!deleted) resumeRecoveryIfOffline()
        }
        if (!deleted) return
        forgetInClosedForm(certificatePaths)
        if (connection.state.value.sourceId in sourceIds) {
            sessionPort.clearActiveSession()
            connection.disconnected(NaviampConnectionStatus.Deleted(saved.displayName))
        } else {
            publishStatus(NaviampConnectionStatus.Deleted(saved.displayName))
        }
        publishConnection()
    }

    /** Asked by storage from its own thread. */
    fun certificatesInOpenForm(): Set<String> =
        if (isFormOpen()) stateStore.state.value.shell.connectionSettings.connection.form.certificatePaths() else emptySet()

    /** The page also shows the form while no server is connected. */
    private fun isFormOpen(): Boolean =
        stateStore.state.value.shell.connectionSettings.connection.let { it.editingConnection || !it.connected }

    /** The form of an earlier connection shows again once no server is connected, but these files may be deleted. */
    private fun forgetInClosedForm(certificatePaths: Set<String>) {
        if (certificatePaths.isEmpty() || isFormOpen()) return
        stateStore.updateShell { shell ->
            val shown = shell.connectionSettings.connection
            shell.copy(connectionSettings = shell.connectionSettings.copy(connection = shown.copy(form = shown.form.withoutCertificates(certificatePaths))))
        }
    }

    private fun deleteFailed(saved: NaviampSavedConnectionUi, cause: Exception) {
        NaviampLog.warn("connection.delete_failed", throwable = cause)
        publishStatus(NaviampConnectionStatus.DeleteFailed(saved.displayName))
    }

    /**
     * Saves the editor. Everything the decision depends on is captured before the companion check
     * suspends; a check that completes after Cancel, a form change or a newer save is discarded.
     */
    private suspend fun save() {
        val editId = editingConnectionId
        val form = stateStore.state.value.shell.connectionSettings.connection.form
            .let { if (editId == null) it.withLibrariesOfSavedAccount() else it }
        val original = originalEditingForm
        val generation = ++editorGeneration
        val request = NaviampCoreConnectionRequest.Form(form, editId)
        val companion = form.aurralCompanion
        val formError = connectionFormError(form, hasSavedConnectionForLogin = editId != null)
        // Local validation never touches a session that is in use; the editor reports it.
        if (formError != null && (connection.state.value.connected || editId != null)) {
            showFormError(NaviampConnectionStatus.Key(formError))
            return
        }
        if (formError == null && companion != null && companionNeedsVerification(form, editId, original)) {
            val error = companionVerificationError(companion)
            if (generation != editorGeneration) return
            if (error != null) { showFormError(NaviampConnectionStatus.Key(error)); return }
        }
        when {
            editId != null && companion != null && isCompanionOnlyEdit(form, editId, original) -> try {
                sessionPort.saveAurralCompanion(editId, companion)
                if (generation == editorGeneration) setEditing(false)
                onCompanionChanged(editId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { showFormError(NaviampConnectionStatus.Key("connection_aurral_companion_save_failed")) }
            accountSwitcher().addingAccount -> connectAccount(request)
            isSameAccountEditOfCurrentSource(form, editId, original) -> connect(
                request,
                NaviampConnectionAttemptTrigger.EditorSave,
                // The edited account is the one already in use: keep its queue, playback and
                // Library cache, and report a failed save on the form without dropping the session.
                preserveExistingSession = true,
                onPreservedFailure = { cause ->
                    showFormError(cause?.let(::connectionFailure)?.takeUnless { it == ConnectionFailure.Unknown }?.let(NaviampConnectionStatus::Failed)
                        ?: NaviampConnectionStatus.Key(ConnectionSaveFailedStatus))
                },
                onSessionConnected = { id -> onSavedSourceSelected(id, false) },
            )
            else -> connect(request, NaviampConnectionAttemptTrigger.EditorSave)
        }
    }

    /** A new or changed enabled companion must prove it can sign in before anything is saved. */
    private fun companionNeedsVerification(form: ConnectionFormState, editId: String?, original: ConnectionFormState?): Boolean {
        val companion = form.aurralCompanion ?: return false
        return companion.enabled && form.providerId != app.naviamp.domain.provider.ProviderIdAurral &&
            (editId == null || companion != original?.aurralCompanion)
    }

    private suspend fun companionVerificationError(companion: app.naviamp.domain.source.AurralCompanion): String? {
        val status = try {
            sessionPort.verifyAurralCompanion(companion)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            app.naviamp.domain.provider.ProviderDiscoveryStatus.Unavailable
        }
        return aurralCompanionVerificationError(status)
    }

    /** An account that is already saved keeps its libraries, so storage refuses a second copy of it. */
    private fun ConnectionFormState.withLibrariesOfSavedAccount(): ConnectionFormState {
        if (selectedMusicFolderIds.isNotEmpty()) return this
        val saved = inventory.connections.firstOrNull { it.isSameLogin(this) } ?: return this
        return copy(selectedMusicFolderIds = saved.selectedMusicFolderIds)
    }

    /** Same saved account, server and Library scope as the session in use; only details such as the name or password differ. */
    private fun isSameAccountEditOfCurrentSource(form: ConnectionFormState, editId: String?, original: ConnectionFormState?): Boolean {
        if (editId == null || original == null || editId != inventory.currentSourceId) return false
        return form.providerId == original.providerId &&
            sameServerUrl(form.serverUrl, original.serverUrl) &&
            form.username.trim() == original.username.trim() &&
            form.selectedMusicFolderIds.toSet() == original.selectedMusicFolderIds.toSet()
    }

    private fun countErrorOccurrence() {
        stateStore.updateShell { shell -> shell.copy(connectionSettings = shell.connectionSettings.copy(
            connection = shell.connectionSettings.connection.copy(
                errorOccurrence = shell.connectionSettings.connection.errorOccurrence + 1L))) }
    }

    /** A discarded form's error belongs to the form; show the runtime connection's own status again. */
    private fun discardFormStatus() {
        val runtime = connection.state.value
        stateStore.updateShell { shell -> shell.copy(connectionSettings = shell.connectionSettings.copy(
            connection = shell.connectionSettings.connection.copy(status = runtime.status,
                statusIsError = runtime.phase == NaviampConnectionPhase.Failed || runtime.statusIsError))) }
    }

    private fun showFormError(status: NaviampConnectionStatus) {
        stateStore.updateShell { shell -> shell.copy(connectionSettings = shell.connectionSettings.copy(
            connection = shell.connectionSettings.connection.copy(status = status, statusIsError = true,
                errorOccurrence = shell.connectionSettings.connection.errorOccurrence + 1L))) }
    }

    private fun isCompanionOnlyEdit(form: ConnectionFormState): Boolean =
        isCompanionOnlyEdit(form, editingConnectionId, originalEditingForm)

    private fun isCompanionOnlyEdit(form: ConnectionFormState, editId: String?, original: ConnectionFormState?): Boolean =
        editId != null && form.aurralCompanion != null &&
            form.aurralCompanion != original?.aurralCompanion &&
            original?.copy(aurralCompanion = form.aurralCompanion) == form

    private fun updateForm(form: ConnectionFormState) {
        editorGeneration++
        stateStore.updateShell { shell ->
            shell.copy(
                connectionSettings = shell.connectionSettings.copy(
                    connection = shell.connectionSettings.connection.copy(form = form, saveWithoutReconnect = isCompanionOnlyEdit(form)),
                ),
            )
        }
    }

    private fun openNewForm() {
        editorGeneration++
        editorRoute = currentRoute()
        originalEditingForm = null
        editingConnectionId = null
        stateStore.updateShell { shell ->
            shell.copy(
                connectionSettings = shell.connectionSettings.copy(
                    connection = shell.connectionSettings.connection.copy(
                        editingConnection = true,
                        editingSavedConnection = false,
                        saveWithoutReconnect = false,
                        form = ConnectionFormState(),
                        availableMusicFolders = emptyList(),
                        musicFoldersLoadFailed = false,
                    ),
                ),
            )
        }
    }

    private fun setEditing(editing: Boolean) {
        editorGeneration++
        if (!editing) { editingConnectionId = null; originalEditingForm = null; editorRoute = null }
        stateStore.updateShell { shell ->
            shell.copy(
                connectionSettings = shell.connectionSettings.copy(
                    connection = shell.connectionSettings.connection.copy(
                        editingConnection = editing,
                        saveWithoutReconnect = editing && shell.connectionSettings.connection.saveWithoutReconnect,
                        editingSavedConnection = if (editing) {
                            shell.connectionSettings.connection.editingSavedConnection
                        } else {
                            false
                        },
                    ),
                ),
            )
        }
    }

    private fun currentRoute(): app.naviamp.ui.SharedRoute = stateStore.state.value.shell.shellChrome.selectedRoute

    /**
     * The editor belongs to the route it was opened on. Choosing another route closes it like
     * Cancel, so it never takes over that route; a save already in progress finishes first.
     */
    fun routeSelected(route: app.naviamp.ui.SharedRoute) {
        val owner = editorRoute ?: return
        // A save or switch the user started finishes first; a reconnect the editor did not start does not hold it open.
        if (route == owner || (foregroundConnecting() && editorGuardedReconnects == 0) ||
            !stateStore.state.value.shell.connectionSettings.connection.editingConnection) return
        certificateSelectionGeneration++
        val adding = accountSwitcher().addingAccount
        accountAttempt?.cancel()
        setEditing(false)
        discardFormStatus()
        if (adding) updateAccounts { NaviampAccountSwitcherUi() }
    }

    private fun publishStatus(status: NaviampConnectionStatus) {
        stateStore.updateShell { shell ->
            shell.copy(
                connectionSettings = shell.connectionSettings.copy(
                    connection = shell.connectionSettings.connection.copy(status = status),
                ),
            )
        }
    }

    private fun publishConnection() {
        val runtime = connection.state.value
        val currentId = inventory.currentSourceId ?: runtime.sourceId
        val availableFolders = stateStore.state.value.shell.connectionSettings.connection.availableMusicFolders
        val savedConnections = inventory.connections.map { saved ->
            NaviampSavedConnectionUi(
                id = saved.id,
                providerId = saved.providerId,
                displayName = saved.displayName,
                serverUrl = saved.serverUrl,
                username = saved.username,
                selectedLibrarySummary = selectedMusicFolderSummary(
                    selectedIds = saved.selectedMusicFolderIds,
                    availableFolders = availableFolders,
                ),
                allLibrariesSelected = saved.selectedMusicFolderIds.isEmpty(),
                current = saved.id == currentId,
            )
        }
        stateStore.updateShell { shell ->
            shell.copy(
                connectionSettings = shell.connectionSettings.copy(
                    currentSourceId = currentId,
                    pendingDeletion = shell.connectionSettings.pendingDeletion?.takeIf { pending ->
                        savedConnections.any { it.id == pending.connection.id }
                    },
                    connection = shell.connectionSettings.connection.copy(
                        status = runtime.status ?: shell.connectionSettings.connection.status,
                        statusIsError = runtime.phase == NaviampConnectionPhase.Failed || runtime.statusIsError,
                        serverVersion = runtime.serverVersion,
                        connected = runtime.connected,
                        offline = runtime.offline,
                        restoringConnection = runtime.restoringConnection,
                        // Background recovery leaves offline browsing, Android Auto and CarPlay fully usable.
                        isConnecting = runtime.isConnecting && !runtime.backgroundRecovery,
                        savedConnections = savedConnections,
                        hasSavedConnection = savedConnections.isNotEmpty(),
                    ),
                ),
            )
        }
    }
}

private fun ConnectionFormState.certificatePaths(): Set<String> = listOfNotNull(
    customCertificatePath,
    clientCertificatePath,
    aurralCompanion?.tlsSettings?.customCertificatePath,
    aurralCompanion?.tlsSettings?.clientCertificateKeyStorePath,
).filterTo(mutableSetOf()) { it.isNotBlank() }

private fun ConnectionFormState.withoutCertificates(paths: Set<String>): ConnectionFormState = copy(
    customCertificatePath = customCertificatePath.takeUnless { it in paths }.orEmpty(),
    clientCertificatePath = clientCertificatePath.takeUnless { it in paths }.orEmpty(),
    clientCertificatePassword = clientCertificatePassword.takeUnless { clientCertificatePath in paths }.orEmpty(),
    aurralCompanion = aurralCompanion?.let { companion ->
        val tls = companion.tlsSettings
        companion.copy(tlsSettings = tls.copy(
            customCertificatePath = tls.customCertificatePath?.takeUnless { it in paths },
            clientCertificateKeyStorePath = tls.clientCertificateKeyStorePath?.takeUnless { it in paths },
            clientCertificateKeyStorePassword =
                tls.clientCertificateKeyStorePassword.takeUnless { tls.clientCertificateKeyStorePath in paths },
        ))
    },
)

/** Form status key for a companion sign-in check, or null when the companion accepted it. */
internal fun aurralCompanionVerificationError(status: app.naviamp.domain.provider.ProviderDiscoveryStatus): String? = when (status) {
    app.naviamp.domain.provider.ProviderDiscoveryStatus.Ready,
    app.naviamp.domain.provider.ProviderDiscoveryStatus.Building,
    -> null
    app.naviamp.domain.provider.ProviderDiscoveryStatus.PasswordRequired,
    app.naviamp.domain.provider.ProviderDiscoveryStatus.SignInRequired,
    -> "connection_aurral_companion_sign_in_failed"
    app.naviamp.domain.provider.ProviderDiscoveryStatus.Forbidden -> "connection_aurral_companion_forbidden"
    app.naviamp.domain.provider.ProviderDiscoveryStatus.Unsupported -> "connection_aurral_companion_unsupported"
    app.naviamp.domain.provider.ProviderDiscoveryStatus.Unavailable -> "connection_aurral_companion_unreachable"
}

/** Resource key shown when saving an edit fails without a more specific reason. */
internal const val ConnectionSaveFailedStatus = "connection_save_failed"

/** Attempts the user started from an open form, which shows why one was refused. */
private val FormTriggers = setOf(NaviampConnectionAttemptTrigger.EditorSave, NaviampConnectionAttemptTrigger.AccountSwitch)

/**
 * True when two server URLs name the same server. Scheme and host are case-insensitive; the path
 * keeps its case, since a reverse proxy can serve different libraries at /Music and /music.
 */
internal fun sameServerUrl(first: String, second: String): Boolean {
    fun split(url: String): Pair<String, String> {
        val value = url.trim().trimEnd('/')
        val schemeEnd = value.indexOf("://").takeIf { it >= 0 }?.plus(3) ?: 0
        val pathStart = value.indexOf('/', schemeEnd).takeIf { it >= 0 } ?: value.length
        return value.substring(0, pathStart).lowercase() to value.substring(pathStart)
    }
    return split(first) == split(second)
}

/** The attempt log's detail for a failure: the provider's own message, or the failure kind. */
private fun ConnectionFailure.diagnosticDetail(): String =
    (this as? ConnectionFailure.ProviderMessage)?.text ?: toString()
