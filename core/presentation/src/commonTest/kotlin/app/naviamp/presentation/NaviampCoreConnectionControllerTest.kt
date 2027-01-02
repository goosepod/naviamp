package app.naviamp.presentation

import kotlinx.coroutines.test.runCurrent

import app.naviamp.app.NaviampConnectionAttemptPlan
import app.naviamp.app.NaviampConnectionController
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.settings.ConnectionFormMusicFolder
import app.naviamp.ui.NaviampSavedConnectionUi
import app.naviamp.ui.NaviampLibrarySourcePickerError
import app.naviamp.ui.NaviampAccountSwitcherError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

class NaviampCoreConnectionControllerTest {
    @Test fun leavingTheEditorsRouteAfterAFormErrorRestoresTheConnectedStatus() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        val connected = fixture.store.state.value.shell.connectionSettings.connection
        fixture.store.updateShell { it.copy(shellChrome = it.shellChrome.copy(selectedRoute = app.naviamp.ui.SharedRoute.Settings)) }
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(
            aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "", "", ""))))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.statusIsError)

        fixture.controller.routeSelected(app.naviamp.ui.SharedRoute.Home)

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertFalse(connection.editingConnection)
        assertFalse(connection.statusIsError, "Leaving the editor discards its form error like Cancel")
        assertEquals(connected.status, connection.status)
    }

    @Test fun anEditorOpenedInSettingsClosesWhenAnotherRouteIsChosen() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.store.updateShell { it.copy(shellChrome = it.shellChrome.copy(selectedRoute = app.naviamp.ui.SharedRoute.Settings)) }
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(displayName = "Unsaved")))

        fixture.controller.routeSelected(app.naviamp.ui.SharedRoute.Settings)
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.editingConnection, "Reselecting its own route keeps it")

        fixture.controller.routeSelected(app.naviamp.ui.SharedRoute.Home)
        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertFalse(connection.editingConnection, "The editor must not take over Home")
        assertTrue(connection.connected)
        assertTrue(fixture.port.connectRequests.size == 1, "Leaving the editor saves nothing")

        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        assertEquals("https://edited.example", fixture.store.state.value.shell.connectionSettings.connection.form.serverUrl)
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.form.displayName != "Unsaved",
            "Unsaved edits are discarded like Cancel")
    }

    @Test fun addingAnAccountOverAnotherRouteClosesWhenTheRouteChanges() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.store.updateShell { it.copy(shellChrome = it.shellChrome.copy(selectedRoute = app.naviamp.ui.SharedRoute.Library)) }
        fixture.controller.dispatch(NaviampCoreCommand.Connection.AddAccount)
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.editingConnection)

        fixture.controller.routeSelected(app.naviamp.ui.SharedRoute.Home)

        val settings = fixture.store.state.value.shell.connectionSettings
        assertFalse(settings.connection.editingConnection)
        assertFalse(settings.accountSwitcher.addingAccount)
        assertFalse(settings.accountSwitcher.visible)
    }

    @Test fun aSaveInProgressIsNotAbandonedByChangingRoute() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.store.updateShell { it.copy(shellChrome = it.shellChrome.copy(selectedRoute = app.naviamp.ui.SharedRoute.Settings)) }
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(serverUrl = "https://other.example")))
        val gate = CompletableDeferred<Unit>().also { fixture.port.connectGate = it }
        val save = launch { fixture.controller.execute(NaviampCoreCommand.Connection.Connect) }
        runCurrent()

        fixture.controller.routeSelected(app.naviamp.ui.SharedRoute.Home)
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.editingConnection)

        gate.complete(Unit)
        save.join()
        assertEquals(2, fixture.port.connectRequests.size)
        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.editingConnection)
    }

    @Test fun aReconnectOfTheCurrentSourceKeepsAnOpenEditorItsEditsAndThePage() = kotlinx.coroutines.test.runTest {
        var homeRequests = 0
        val fixture = fixture(onUserConnected = { homeRequests++ })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        homeRequests = 0
        fixture.store.updateShell { it.copy(shellChrome = it.shellChrome.copy(selectedRoute = app.naviamp.ui.SharedRoute.Settings)) }
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(displayName = "Unsaved")))

        // #727: something reconnected the current source while its editor was open. Whatever starts
        // it, a reconnect the editor did not ask for keeps the session, the editor and the page.
        val gate = CompletableDeferred<Unit>().also { fixture.port.connectGate = it }
        val reconnect = launch { fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi())) }
        runCurrent()
        val during = fixture.store.state.value.shell.connectionSettings.connection
        assertFalse(during.restoringConnection, "No full-window Restoring connection screen")
        assertTrue(during.connected)
        assertTrue(during.editingConnection)
        gate.complete(Unit)
        reconnect.join()

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(connection.connected)
        assertTrue(connection.editingConnection)
        assertEquals("Unsaved", connection.form.displayName)
        assertEquals(0, homeRequests, "The page the user is on stays")
        val plan = fixture.port.connectRequests.last().second
        assertFalse(plan.clearExistingPlayback)
        assertFalse(plan.clearProviderData)
    }

    @Test fun leavingTheEditorDuringAReconnectItDidNotStartClosesIt() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.store.updateShell { it.copy(shellChrome = it.shellChrome.copy(selectedRoute = app.naviamp.ui.SharedRoute.Settings)) }
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val gate = CompletableDeferred<Unit>().also { fixture.port.connectGate = it }
        val reconnect = launch { fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi())) }
        runCurrent()

        fixture.controller.routeSelected(app.naviamp.ui.SharedRoute.Home)
        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.editingConnection)
        gate.complete(Unit)
        reconnect.join()

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(connection.connected)
        assertFalse(connection.editingConnection, "The editor must not reappear over Home")
    }

    @Test fun validatingASetupPasswordKeepsAnOpenEditorAndThePage() = kotlinx.coroutines.test.runTest {
        var homeRequests = 0
        var playbackRestores = 0
        var backgroundRefreshes = 0
        val fixture = fixture(onUserConnected = { homeRequests++ }, onConnected = { playbackRestores++ },
            onReconnected = { backgroundRefreshes++ })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        homeRequests = 0
        playbackRestores = 0
        fixture.store.updateShell { it.copy(shellChrome = it.shellChrome.copy(selectedRoute = app.naviamp.ui.SharedRoute.Settings)) }
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(displayName = "Unsaved")))

        assertTrue(fixture.controller.updateProvisioningCredential("source-1", "replacement"))

        assertEquals(0, playbackRestores, "Validation must not restore the saved playback session over the live queue")
        assertEquals(1, backgroundRefreshes)

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(connection.connected)
        assertTrue(connection.editingConnection)
        assertEquals("Unsaved", connection.form.displayName)
        assertEquals(0, homeRequests)
    }

    @Test fun savingTheEditorStillClosesItAndGoesHome() = kotlinx.coroutines.test.runTest {
        var homeRequests = 0
        val fixture = fixture(onUserConnected = { homeRequests++ })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        homeRequests = 0
        fixture.store.updateShell { it.copy(shellChrome = it.shellChrome.copy(selectedRoute = app.naviamp.ui.SharedRoute.Settings)) }
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(serverUrl = "https://other.example")))

        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)

        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.editingConnection)
        assertEquals(1, homeRequests)
    }

    @Test fun choosingARouteWithNoEditorOpenChangesNothing() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        val before = fixture.store.state.value.shell.connectionSettings
        fixture.controller.routeSelected(app.naviamp.ui.SharedRoute.Library)
        assertEquals(before, fixture.store.state.value.shell.connectionSettings)
    }

    @Test
    fun runtimeRenewalIsSharedAndSurvivesSceneWaiterCancellation() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        val lifecycle = NaviampCoreProviderSessionLifecycle(fixture.port, refreshIntervalMillis = 100L)
        val runtime = lifecycle.start(backgroundScope)
        kotlin.test.assertSame(runtime, lifecycle.start(backgroundScope))
        val scene = launch { runtime.join() }
        runCurrent()
        scene.cancelAndJoin()
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(1, fixture.port.refreshCalls)
        assertTrue(runtime.isActive)
        lifecycle.close()
        runtime.join()
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(1, fixture.port.refreshCalls)
        assertFalse(runtime.isActive)
    }

    @Test fun provisioningAnAlreadyConnectedPrimaryStillSavesItsCompanionWithoutReconnecting() = kotlinx.coroutines.test.runTest {
        var changes = 0
        val f = fixture(onCompanionChanged = { changes++ })
        f.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        f.port.connectRequests.clear()
        val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret")
        val form = ConnectionFormState(serverUrl = "https://music.example", username = "demo", password = "primary-secret",
            aurralCompanion = companion)
        assertTrue(f.controller.provisionConnect(form))
        assertEquals("source-1" to companion, f.port.savedCompanions.single())
        assertEquals(1, changes)
        assertTrue(f.port.connectRequests.isEmpty())
        assertTrue(f.controller.provisionConnect(form.copy(aurralCompanion = null)))
        assertEquals(1, f.port.savedCompanions.size, "Older offers must retain the target's attachment")
        f.port.companionSaveFailure = IllegalStateException("Storage unavailable")
        assertFalse(f.controller.provisionConnect(form))
        assertEquals(1, changes)
        assertFalse(f.controller.provisionConnect(form.copy(aurralCompanion = companion.copy(baseUrl = "invalid"))))
        assertTrue(f.port.connectRequests.isEmpty())
    }

    @Test fun savingAnUnchangedPrimaryWithAnExistingCompanionCanStillReconnectThePrimary() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.port.editableCompanion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret")
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.saveWithoutReconnect)
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        assertEquals(1, fixture.port.connectRequests.size)
        assertTrue(fixture.port.savedCompanions.isEmpty())
    }

    @Test fun failedCompanionSaveKeepsThePrimaryConnectedAndTheEditorOpen() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.port.companionSaveFailure = IllegalStateException("credential protector unavailable")
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(
            aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret"))))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(connection.connected)
        assertTrue(connection.editingConnection)
        assertTrue(connection.statusIsError)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Key("connection_aurral_companion_save_failed"), connection.status)
    }

    @Test fun companionOnlyEditPreservesTheConnectedPrimaryAndDoesNotRestoreItsQueue() = kotlinx.coroutines.test.runTest {
        var connectedCallbacks = 0
        var sourceChanges = 0
        var companionChanges = 0
        val fixture = fixture(onConnected = { connectedCallbacks++ }, onSourceChanging = { _, _ -> sourceChanges++ },
            onCompanionChanged = { companionChanges++ })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        val before = fixture.store.state.value.shell.connectionSettings.currentSourceId
        fixture.port.connectRequests.clear()
        connectedCallbacks = 0; sourceChanges = 0
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret")
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(aurralCompanion = companion)))
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.saveWithoutReconnect)
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        assertEquals("source-1" to companion, fixture.port.savedCompanions.single())
        assertEquals(before, fixture.store.state.value.shell.connectionSettings.currentSourceId)
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.connected)
        assertTrue(fixture.port.connectRequests.isEmpty())
        assertEquals(0, connectedCallbacks)
        assertEquals(0, sourceChanges)
        assertEquals(1, companionChanges)
    }

    @Test fun companionOnlyEditWithRejectedCredentialsIsReportedAndNotSaved() = kotlinx.coroutines.test.runTest {
        var companionChanges = 0
        val fixture = fixture(onCompanionChanged = { companionChanges++ })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "wrong")
        fixture.port.companionVerification = app.naviamp.domain.provider.ProviderDiscoveryStatus.SignInRequired
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(aurralCompanion = companion)))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertEquals(listOf(companion), fixture.port.verifiedCompanions)
        assertTrue(fixture.port.savedCompanions.isEmpty())
        assertEquals(0, companionChanges)
        assertTrue(connection.connected)
        assertTrue(connection.editingConnection)
        assertTrue(connection.statusIsError)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Key("connection_aurral_companion_sign_in_failed"), connection.status)
    }

    @Test fun companionVerificationFailuresMapToSpecificFormErrors() = kotlinx.coroutines.test.runTest {
        val expected = mapOf(
            app.naviamp.domain.provider.ProviderDiscoveryStatus.PasswordRequired to "connection_aurral_companion_sign_in_failed",
            app.naviamp.domain.provider.ProviderDiscoveryStatus.Forbidden to "connection_aurral_companion_forbidden",
            app.naviamp.domain.provider.ProviderDiscoveryStatus.Unsupported to "connection_aurral_companion_unsupported",
            app.naviamp.domain.provider.ProviderDiscoveryStatus.Unavailable to "connection_aurral_companion_unreachable",
        )
        expected.forEach { (status, key) ->
            val fixture = fixture()
            fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
            fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
            val form = fixture.store.state.value.shell.connectionSettings.connection.form
            fixture.port.companionVerification = status
            fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(
                aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret"))))
            fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
            assertEquals(key?.let(app.naviamp.domain.source.NaviampConnectionStatus::Key), fixture.store.state.value.shell.connectionSettings.connection.status, "$status")
            assertTrue(fixture.port.savedCompanions.isEmpty())
        }
    }

    @Test fun connectingWithAChangedCompanionVerifiesItBeforeTouchingThePrimary() = kotlinx.coroutines.test.runTest {
        var sourceChanges = 0
        val fixture = fixture(onSourceChanging = { _, _ -> sourceChanges++ })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        sourceChanges = 0
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.port.companionVerification = app.naviamp.domain.provider.ProviderDiscoveryStatus.SignInRequired
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(displayName = "Renamed",
            aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "wrong"))))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        assertTrue(fixture.port.connectRequests.isEmpty())
        assertEquals(0, sourceChanges)
        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(connection.connected)
        assertTrue(connection.editingConnection)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Key("connection_aurral_companion_sign_in_failed"), connection.status)
    }

    @Test fun disabledOrUnchangedCompanionIsNotReverified() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.port.editableCompanion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret")
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(displayName = "Renamed")))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        assertTrue(fixture.port.verifiedCompanions.isEmpty())
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val edited = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(edited.copy(
            aurralCompanion = edited.aurralCompanion!!.copy(enabled = false, password = "other"))))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        assertTrue(fixture.port.verifiedCompanions.isEmpty())
    }

    @Test fun savingAnEditOfTheCurrentConnectionKeepsItsPlaybackAndLibrary() = kotlinx.coroutines.test.runTest {
        var connectedCallbacks = 0
        var sourceChanges = 0
        val selections = mutableListOf<Pair<String, Boolean>>()
        val fixture = fixture(onConnected = { connectedCallbacks++ }, onSourceChanging = { _, _ -> sourceChanges++ },
            onSavedSourceSelected = { id, changed -> selections += id to changed })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        connectedCallbacks = 0; sourceChanges = 0
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(displayName = "Renamed", password = "new-secret")))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        val (request, plan) = fixture.port.connectRequests.single()
        assertEquals("source-1", (request as NaviampCoreConnectionRequest.Form).savedConnectionId)
        assertFalse(plan.clearExistingPlayback, "Editing the same account must not reset the queue")
        assertFalse(plan.clearProviderData, "Editing the same account must not discard its Library cache")
        assertFalse(plan.runFullLibraryRefresh)
        assertEquals(0, sourceChanges)
        assertEquals(0, connectedCallbacks, "The current queue is kept, not restored from storage")
        assertEquals(listOf("source-1" to false), selections)
        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(connection.connected)
        assertFalse(connection.editingConnection)
    }

    @Test fun failedEditOfTheCurrentConnectionKeepsTheSessionAndReportsTheError() = kotlinx.coroutines.test.runTest {
        var sourceChanges = 0
        val fixture = fixture(onSourceChanging = { _, _ -> sourceChanges++ })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        sourceChanges = 0
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.port.connectFailure = IllegalStateException("Wrong username or password.")
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(password = "wrong")))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals(0, sourceChanges)
        assertEquals("source-1", settings.currentSourceId)
        assertTrue(settings.connection.connected)
        assertTrue(settings.connection.editingConnection)
        assertTrue(settings.connection.statusIsError)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Failed(app.naviamp.domain.source.ConnectionFailure.ProviderMessage("Wrong username or password.")), settings.connection.status)
    }

    @Test fun editingTheCurrentConnectionToAnotherServerStillStartsFresh() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(serverUrl = "https://other.example")))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        assertTrue(fixture.port.connectRequests.single().second.clearExistingPlayback)
    }

    @Test fun cancellingWhileTheCompanionIsCheckedSavesAndReconnectsNothing() = kotlinx.coroutines.test.runTest {
        var sourceChanges = 0
        var companionChanges = 0
        val fixture = fixture(onSourceChanging = { _, _ -> sourceChanges++ }, onCompanionChanged = { companionChanges++ })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        sourceChanges = 0
        for (renamed in listOf(false, true)) {
            fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
            val form = fixture.store.state.value.shell.connectionSettings.connection.form
            val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret-$renamed")
            fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(
                form.copy(displayName = if (renamed) "Renamed" else form.displayName, aurralCompanion = companion)))
            val gate = CompletableDeferred<Unit>().also { fixture.port.verificationGate = it }
            val save = launch { fixture.controller.execute(NaviampCoreCommand.Connection.Connect) }
            runCurrent()
            fixture.controller.dispatch(NaviampCoreCommand.Connection.CancelForm)
            gate.complete(Unit)
            save.join()
            assertTrue(fixture.port.savedCompanions.isEmpty(), "renamed=$renamed")
            assertTrue(fixture.port.connectRequests.isEmpty(), "renamed=$renamed")
            assertEquals(0, sourceChanges)
            assertEquals(0, companionChanges)
            assertFalse(fixture.store.state.value.shell.connectionSettings.connection.editingConnection)
            assertTrue(fixture.store.state.value.shell.connectionSettings.connection.connected)
        }
    }

    @Test fun editingTheFormWhileTheCompanionIsCheckedDiscardsTheStaleSave() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret")
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(aurralCompanion = companion)))
        val gate = CompletableDeferred<Unit>().also { fixture.port.verificationGate = it }
        val save = launch { fixture.controller.execute(NaviampCoreCommand.Connection.Connect) }
        runCurrent()
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(aurralCompanion = companion.copy(password = "newer"))))
        gate.complete(Unit)
        save.join()
        assertTrue(fixture.port.savedCompanions.isEmpty())
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.editingConnection)
    }

    @Test fun freshDeviceProvisioningChecksTheCompanionBeforeThePrimary() = kotlinx.coroutines.test.runTest {
        val form = ConnectionFormState(serverUrl = "https://other.example", username = "demo", password = "primary-secret",
            aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "wrong"))
        for (connectedFirst in listOf(false, true)) {
            val fixture = fixture()
            if (connectedFirst) fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
            fixture.port.connectRequests.clear()
            fixture.port.companionVerification = app.naviamp.domain.provider.ProviderDiscoveryStatus.SignInRequired
            assertFalse(fixture.controller.provisionConnect(form), "connectedFirst=$connectedFirst")
            assertTrue(fixture.port.connectRequests.isEmpty(), "connectedFirst=$connectedFirst")
            assertEquals(form.aurralCompanion, fixture.port.verifiedCompanions.single())
            fixture.port.companionVerification = app.naviamp.domain.provider.ProviderDiscoveryStatus.Ready
            assertTrue(fixture.controller.provisionConnect(form))
            assertEquals(1, fixture.port.connectRequests.size)
        }
    }

    @Test fun localValidationErrorsInAnEditKeepTheSessionConnected() = kotlinx.coroutines.test.runTest {
        for (renamed in listOf(false, true)) {
            var sourceChanges = 0
            val fixture = fixture(onSourceChanging = { _, _ -> sourceChanges++ })
            fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
            fixture.port.connectRequests.clear()
            sourceChanges = 0
            fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
            val form = fixture.store.state.value.shell.connectionSettings.connection.form
            fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(
                displayName = if (renamed) "Renamed" else form.displayName,
                aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "not a url", "secondary", "secret"))))
            fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
            val connection = fixture.store.state.value.shell.connectionSettings.connection
            assertTrue(connection.connected, "renamed=$renamed")
            assertTrue(connection.editingConnection)
            assertTrue(connection.statusIsError)
            assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Key("connection_aurral_companion_invalid"), connection.status)
            assertTrue(fixture.port.connectRequests.isEmpty())
            assertTrue(fixture.port.verifiedCompanions.isEmpty())
            assertEquals(0, sourceChanges)
        }
    }

    @Test fun cancellingAfterAFormErrorRestoresTheConnectedStatus() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        val connected = fixture.store.state.value.shell.connectionSettings.connection
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(
            aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "", "", ""))))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.statusIsError)

        fixture.controller.dispatch(NaviampCoreCommand.Connection.CancelForm)

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertFalse(connection.editingConnection)
        assertTrue(connection.connected)
        assertFalse(connection.statusIsError, "A discarded form's error must not outlive the editor")
        assertEquals(connected.status, connection.status)
    }

    @Test fun serverUrlPathCaseDistinguishesServersButHostCaseDoesNot() = kotlinx.coroutines.test.runTest {
        assertTrue(sameServerUrl("https://Music.Example/library/", "HTTPS://music.example/library"))
        assertFalse(sameServerUrl("https://music.example/Music", "https://music.example/music"))
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(serverUrl = form.serverUrl + "/Music")))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        assertTrue(fixture.port.connectRequests.single().second.clearExistingPlayback, "A different path is a different server")
    }

    @Test fun aFailedSaveWithoutADetailedReasonShowsTheLocalizedFallback() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.port.connectFailure = IllegalStateException()
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(password = "other")))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Key(ConnectionSaveFailedStatus), fixture.store.state.value.shell.connectionSettings.connection.status)
    }

    @Test fun everyFailedSubmissionCountsAsANewErrorOccurrence() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.port.companionVerification = app.naviamp.domain.provider.ProviderDiscoveryStatus.SignInRequired
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(
            aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "wrong"))))
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        val first = fixture.store.state.value.shell.connectionSettings.connection
        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
        val second = fixture.store.state.value.shell.connectionSettings.connection
        assertEquals(first.status, second.status)
        assertTrue(second.errorOccurrence > first.errorOccurrence, "The same message failing again must still be observable")
    }

    @Test fun aPendingSaveIsDroppedWhenAnAccountSwitchReplacesTheSession() = kotlinx.coroutines.test.runTest {
        var sourceChanges = 0
        val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord(id = "source-2", displayName = "Other")),
            onSourceChanging = { _, _ -> sourceChanges++ })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(displayName = "Renamed",
            aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret"))))
        val gate = CompletableDeferred<Unit>().also { fixture.port.verificationGate = it }
        val save = launch { fixture.controller.execute(NaviampCoreCommand.Connection.Connect) }
        runCurrent()

        fixture.controller.execute(NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = "source-2", displayName = "Other")))
        assertEquals("source-2", fixture.store.state.value.shell.connectionSettings.currentSourceId)
        val afterSwitch = fixture.port.connectRequests.size
        sourceChanges = 0

        gate.complete(Unit)
        save.join()
        assertEquals(afterSwitch, fixture.port.connectRequests.size, "The stale save must not reconnect the replaced account")
        assertEquals(0, sourceChanges)
        assertTrue(fixture.port.savedCompanions.isEmpty())
        assertEquals("source-2", fixture.store.state.value.shell.connectionSettings.currentSourceId)
    }

    @Test fun aPendingSaveIsDroppedWhenTheDatabaseIsReset() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(currentSourceId = null, hasSavedConnection = false)
        fixture.controller.dispatch(NaviampCoreCommand.Connection.New)
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(ConnectionFormState(
            serverUrl = "https://music.example", username = "demo", password = "secret",
            aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret"))))
        val gate = CompletableDeferred<Unit>().also { fixture.port.verificationGate = it }
        val save = launch { fixture.controller.execute(NaviampCoreCommand.Connection.Connect) }
        runCurrent()

        fixture.controller.resetAfterDatabaseClear()
        gate.complete(Unit)
        save.join()

        assertTrue(fixture.port.connectRequests.isEmpty(), "The discarded account setup must not run after the reset")
        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.editingConnection)
    }

    @Test fun aBackgroundRetryThatKeepsTheEditorDoesNotDropAPendingSave() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret")
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(aurralCompanion = companion)))
        val gate = CompletableDeferred<Unit>().also { fixture.port.verificationGate = it }
        val save = launch { fixture.controller.execute(NaviampCoreCommand.Connection.Connect) }
        runCurrent()

        // Re-selecting the current source keeps the editor open, like a background retry.
        assertTrue((fixture.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-1", reconnect = true))
            as NaviampCoreCommandResult.SavedSourceSelected).selected)
        gate.complete(Unit)
        save.join()

        assertEquals("source-1" to companion, fixture.port.savedCompanions.single())
        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.editingConnection)
    }

    @Test fun aPendingSaveIsDroppedWhileASwitchIsStillJoiningOfflineRecovery() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(
            savedRecords = listOf(savedRecord(), savedRecord(id = "source-2", displayName = "Other")),
            network = { app.naviamp.domain.network.NetworkMetering.Disconnected },
            recoveryScope = backgroundScope,
        )
        // Source A is offline and its background recovery is running.
        fixture.controller.restoreInitialConnection()
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.offline)
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form.copy(
            aurralCompanion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret"))))
        val gate = CompletableDeferred<Unit>().also { fixture.port.verificationGate = it }
        val save = launch { fixture.controller.execute(NaviampCoreCommand.Connection.Connect) }
        runCurrent()

        // The switch suspends while it cancels and joins A's recovery; the check completes meanwhile.
        val switch = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            fixture.controller.execute(NaviampCoreCommand.Connection.SwitchAccount(
                savedConnectionUi().copy(id = "source-2", displayName = "Other")))
        }
        gate.complete(Unit)
        save.join()
        switch.join()

        assertTrue(fixture.port.savedCompanions.isEmpty(), "The superseded save must not write A's companion")
        assertEquals("source-2", fixture.store.state.value.shell.connectionSettings.currentSourceId)
    }

    @Test fun companionCertificateSelectionUpdatesOnlyItsOwnTlsIdentity() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(certificateFiles = NaviampCoreCertificateFilePort { "/companion.p12" })
        val original = ConnectionFormState(serverUrl = "https://primary.example", clientCertificatePath = "/primary.p12",
            aurralCompanion = app.naviamp.domain.source.AurralCompanion(enabled = true))
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(original))
        fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity, companion = true))
        val updated = fixture.store.state.value.shell.connectionSettings.connection.form
        assertEquals(original.clientCertificatePath, updated.clientCertificatePath)
        assertEquals("/companion.p12", updated.aurralCompanion!!.tlsSettings.clientCertificateKeyStorePath)
    }

    @Test fun importedConnectionsCanBeEditedAndConnectedThroughNestedRoutersWithoutRestart() = kotlinx.coroutines.test.runTest {
        val empty = NaviampCoreConnectionInventory()
        val leaf = FakeProviderSessionPort(empty, null, false, emptyList(), emptyList())
        val inner = NaviampCoreProviderSessionRouter(listOf(NaviampCoreProviderSessionRoute(setOf("subsonic"), leaf)))
        val outer = NaviampCoreProviderSessionRouter(listOf(NaviampCoreProviderSessionRoute(setOf("subsonic"), inner)))
        val store = NaviampCoreStateStore()
        val controller = NaviampCoreConnectionController(NaviampConnectionController(), store, outer)
        val imported = savedRecord(id = "imported").copy(providerId = "subsonic")
        // Settings import has already committed to the repository behind the leaf effect.
        leaf.inventory = NaviampCoreConnectionInventory(connections = listOf(imported))
        controller.replaceSavedConnections(listOf(imported))
        val displayed = store.state.value.shell.connectionSettings.connection.savedConnections.single()
        controller.execute(NaviampCoreCommand.Connection.Edit(displayed))
        assertEquals("https://edited.example", store.state.value.shell.connectionSettings.connection.form.serverUrl)
        controller.execute(NaviampCoreCommand.Connection.ConnectSaved(displayed))
        assertEquals(NaviampCoreConnectionRequest.Saved("imported"), leaf.connectRequests.single().first)
        assertEquals("imported", store.state.value.shell.connectionSettings.currentSourceId)
        assertTrue(store.state.value.shell.connectionSettings.connection.connected)
    }

    @Test fun openingAnotherIdenticalFormRevokesAPendingCertificateSelection() = kotlinx.coroutines.test.runTest {
        val selected = CompletableDeferred<String?>()
        val fixture = fixture(certificateFiles = NaviampCoreCertificateFilePort { selected.await() })
        fixture.controller.dispatch(NaviampCoreCommand.Connection.New)
        val choosing = launch { fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity)) }
        runCurrent()
        fixture.controller.dispatch(NaviampCoreCommand.Connection.New)
        val before = fixture.store.state.value.shell.connectionSettings.connection.form
        selected.complete("/private/old-form.p12")
        choosing.join()
        assertEquals(before, fixture.store.state.value.shell.connectionSettings.connection.form)
    }

    @Test fun latestCertificateSelectionWinsEvenWhenTheOlderReadFinishesFirst() = kotlinx.coroutines.test.runTest {
        val first = CompletableDeferred<String?>()
        val latest = CompletableDeferred<String?>()
        var calls = 0
        val fixture = fixture(certificateFiles = NaviampCoreCertificateFilePort { if (calls++ == 0) first.await() else latest.await() })
        val old = launch { fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity)) }
        runCurrent()
        val next = launch { fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity)) }
        runCurrent()
        val before = fixture.store.state.value.shell.connectionSettings.connection.form
        first.complete("/old.p12")
        old.join()
        assertEquals(before, fixture.store.state.value.shell.connectionSettings.connection.form)
        latest.complete("/latest.p12")
        next.join()
        assertEquals("/latest.p12", fixture.store.state.value.shell.connectionSettings.connection.form.clientCertificatePath)
    }
    @Test fun certificateImportUpdatesOnlyItsSelectedFieldAndPreservesOtherCredentials() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(certificateFiles = NaviampCoreCertificateFilePort { kind -> "/private/$kind" })
        val original = ConnectionFormState(serverUrl = "https://music.example", password = "unchanged", clientCertificatePassword = "certificate-password")
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(original))
        fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ServerAuthority))
        val server = fixture.store.state.value.shell.connectionSettings.connection.form
        assertEquals(original.copy(customCertificatePath = "/private/ServerAuthority"), server)
        fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity))
        assertEquals(server.copy(clientCertificatePath = "/private/ClientIdentity"), fixture.store.state.value.shell.connectionSettings.connection.form)
    }

    @Test fun cancelledCertificateSelectionLeavesTheFormUnchanged() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(certificateFiles = NaviampCoreCertificateFilePort { null })
        val before = fixture.store.state.value.shell.connectionSettings.connection.form
        fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity))
        assertEquals(before, fixture.store.state.value.shell.connectionSettings.connection.form)
    }

    @Test fun lateCertificateSelectionDoesNotOverwriteAnotherForm() = kotlinx.coroutines.test.runTest {
        val selected = CompletableDeferred<String?>()
        val fixture = fixture(certificateFiles = NaviampCoreCertificateFilePort { selected.await() })
        val choosing = launch { fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity)) }
        runCurrent()
        val next = ConnectionFormState(serverUrl = "https://another.example", password = "other")
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(next))
        selected.complete("/private/late.p12")
        choosing.join()
        assertEquals(next, fixture.store.state.value.shell.connectionSettings.connection.form)
    }

    /** The page also sends CancelDelete when it is laid out again, which may happen under a native picker. */
    @Test fun closingTheDeleteConfirmationLeavesACertificateChoiceAlone() = kotlinx.coroutines.test.runTest {
        val selected = CompletableDeferred<String?>()
        val fixture = fixture(certificateFiles = NaviampCoreCertificateFilePort { selected.await() })
        val choosing = launch { fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity)) }
        runCurrent()
        fixture.controller.dispatch(NaviampCoreCommand.Connection.CancelDelete)
        selected.complete("/private/identity.p12")
        choosing.join()
        assertEquals("/private/identity.p12",
            fixture.store.state.value.shell.connectionSettings.connection.form.clientCertificatePath)
    }

    @Test fun certificateImportFailureIsRecoverableAndKeepsTheOldCertificate() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(certificateFiles = NaviampCoreCertificateFilePort { error("Native picker read failed") })
        val before = ConnectionFormState(clientCertificatePath = "/old.p12")
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(before))
        fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity))
        val after = fixture.store.state.value.shell.connectionSettings.connection
        assertEquals(before, after.form)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Key("connection_certificate_import_failed"), after.status)
        assertTrue(after.statusIsError)
    }
    @Test fun accountHandoffKeepsBothSavedAccountsAndUsesStoredCredentials() = kotlinx.coroutines.test.runTest {
        val changes = mutableListOf<Pair<String?, String>>()
        val homeRequests = mutableListOf<String>()
        val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord(id = "source-2")),
            onUserConnected = { homeRequests += it },
            onSourceChanging = { previous, next -> changes += previous to next })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        changes.clear()
        homeRequests.clear()
        fixture.controller.dispatch(NaviampCoreCommand.Connection.OpenAccounts)

        fixture.controller.execute(NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = "source-2")))

        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals("source-2", settings.currentSourceId)
        assertEquals(listOf(false, true), settings.connection.savedConnections.map { it.current })
        assertEquals(listOf<Pair<String?, String>>("source-1" to "source-2"), changes)
        assertEquals(NaviampCoreConnectionRequest.Saved("source-2"), fixture.port.connectRequests.single().first)
        assertFalse(fixture.port.connectRequests.single().second.clearProviderData)
        assertFalse(settings.accountSwitcher.visible)
        assertFalse(settings.accountSwitcher.connecting)
        assertEquals(listOf("source-2"), homeRequests)
        assertEquals(1L, settings.accountSelectionGeneration)
    }

    @Test fun rejectedOrUnavailableAccountsLeaveTheCurrentSessionUsable() = kotlinx.coroutines.test.runTest {
        for (failure in listOf(IllegalStateException("expired credential"), IllegalStateException("connection refused"))) {
            var resets = 0
            var offlineRestores = 0
            var homeRequests = 0
            val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord(id = "source-2")),
                onUserConnected = { homeRequests++ },
                onSourceChanging = { _, _ -> resets++ }, onOfflineRestored = { offlineRestores++ })
            fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
            homeRequests = 0
            val before = fixture.store.state.value.shell.connectionSettings
            fixture.port.connectFailure = failure
            fixture.controller.dispatch(NaviampCoreCommand.Connection.OpenAccounts)

            fixture.controller.execute(NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = "source-2")))

            val after = fixture.store.state.value.shell.connectionSettings
            assertTrue(after.connection.connected)
            assertFalse(after.connection.isConnecting)
            assertEquals(before.connection, after.connection)
            assertEquals("source-1", after.currentSourceId)
            assertEquals("source-1", fixture.port.inventory.currentSourceId)
            assertEquals(NaviampAccountSwitcherError.ConnectionFailed, after.accountSwitcher.error)
            assertTrue(after.accountSwitcher.visible)
            assertEquals(0, resets)
            assertEquals(0, offlineRestores)
            assertEquals(0, homeRequests)
            assertEquals(0L, after.accountSelectionGeneration)
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun backCancelsAnUnfinishedSwitchAndRetainsThePreviousAccount() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord(id = "source-2")))
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectGate = CompletableDeferred()
        fixture.controller.dispatch(NaviampCoreCommand.Connection.OpenAccounts)
        val job = launch {
            fixture.controller.execute(NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = "source-2")))
        }
        runCurrent()
        val pending = fixture.store.state.value.shell.connectionSettings
        assertTrue(pending.connection.connected)
        assertTrue(pending.connection.isConnecting)
        assertFalse(pending.connection.restoringConnection)
        assertTrue(pending.accountSwitcher.connecting)
        assertEquals("source-1", pending.currentSourceId)

        fixture.controller.dispatch(NaviampCoreCommand.Connection.CloseAccounts)
        job.join()

        val after = fixture.store.state.value.shell.connectionSettings
        assertTrue(job.isCancelled)
        assertTrue(after.connection.connected)
        assertFalse(after.connection.isConnecting)
        assertFalse(after.accountSwitcher.visible)
        assertFalse(after.accountSwitcher.connecting)
        assertEquals("source-1", fixture.port.inventory.currentSourceId)
        assertEquals(0L, after.accountSelectionGeneration)
    }

    @Test fun choosingTheCurrentAccountIsIdempotentAndMissingAccountsAreRejected() = kotlinx.coroutines.test.runTest {
        val homeRequests = mutableListOf<String>()
        val fixture = fixture(onUserConnected = { homeRequests += it })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        homeRequests.clear()
        fixture.controller.dispatch(NaviampCoreCommand.Connection.OpenAccounts)
        fixture.controller.execute(NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi()))
        assertTrue(fixture.port.connectRequests.isEmpty())
        assertFalse(fixture.store.state.value.shell.connectionSettings.accountSwitcher.visible)
        assertEquals(listOf("source-1"), homeRequests)
        assertEquals(1L, fixture.store.state.value.shell.connectionSettings.accountSelectionGeneration)
        fixture.controller.execute(NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = "missing")))
        assertTrue(fixture.port.connectRequests.isEmpty())
        assertEquals("source-1", fixture.store.state.value.shell.connectionSettings.currentSourceId)
        assertEquals(NaviampAccountSwitcherError.ConnectionFailed,
            fixture.store.state.value.shell.connectionSettings.accountSwitcher.error)
        assertEquals(listOf("source-1"), homeRequests)
    }

    @Test fun failedAccountAdditionKeepsTheExistingSessionAndEditableForm() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.dispatch(NaviampCoreCommand.Connection.AddAccount)
        val form = ConnectionFormState(serverUrl = "https://another.example", username = "other", password = "invalid")
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form))
        fixture.port.connectFailure = IllegalStateException("expired credential")

        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)

        val after = fixture.store.state.value.shell.connectionSettings
        assertTrue(after.connection.connected)
        assertTrue(after.connection.editingConnection)
        assertEquals("source-1", after.currentSourceId)
        assertEquals(form, after.connection.form)
        assertEquals(NaviampAccountSwitcherError.ConnectionFailed, after.accountSwitcher.error)
        assertTrue(after.accountSwitcher.addingAccount)
        assertFalse(after.accountSwitcher.visible)
    }

    @Test fun addingAndCancellingAnAccountReusesTheFormWithoutSigningOut() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.dispatch(NaviampCoreCommand.Connection.OpenAccounts)
        fixture.controller.dispatch(NaviampCoreCommand.Connection.AddAccount)
        val adding = fixture.store.state.value.shell.connectionSettings
        assertTrue(adding.accountSwitcher.addingAccount)
        assertTrue(adding.connection.editingConnection)
        assertTrue(adding.connection.connected)
        assertEquals(ConnectionFormState(), adding.connection.form)

        fixture.controller.dispatch(NaviampCoreCommand.Connection.CancelForm)

        val after = fixture.store.state.value.shell.connectionSettings
        assertTrue(after.accountSwitcher.visible)
        assertFalse(after.accountSwitcher.addingAccount)
        assertFalse(after.connection.editingConnection)
        assertTrue(after.connection.connected)
    }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun providerSessionLifecycleRefreshesNowAndOnTheSharedSchedule() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        val lifecycle = NaviampCoreProviderSessionLifecycle(
            sessionPort = fixture.port,
            refreshIntervalMillis = 100L,
        )

        lifecycle.refreshNow()
        val scheduled = launch { lifecycle.maintainWhileMounted() }
        runCurrent()
        assertEquals(1, fixture.port.refreshCalls)

        advanceTimeBy(100L)
        runCurrent()
        assertEquals(2, fixture.port.refreshCalls)
        scheduled.cancelAndJoin()
    }

    @Test
    fun formAndEditingStateAreOwnedImmediatelyByCore() {
        val fixture = fixture()
        val form = ConnectionFormState(serverUrl = "https://music.example", username = "demo", password = "secret")

        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form))
        fixture.controller.dispatch(NaviampCoreCommand.Connection.New)

        val state = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(state.editingConnection)
        assertFalse(state.editingSavedConnection)
        assertEquals(ConnectionFormState(), state.form)
    }

    @Test
    fun cancellingSavedConnectionEditsPreservesSessionAndReloadsSavedValues() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        val original = fixture.store.state.value.shell.connectionSettings.connection.form
        val inventory = fixture.port.inventory
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(original.copy(username = "unsaved")))

        fixture.controller.dispatch(NaviampCoreCommand.Connection.CancelForm)

        val state = fixture.store.state.value.shell.connectionSettings.connection
        assertFalse(state.editingConnection)
        assertFalse(state.editingSavedConnection)
        assertTrue(state.connected)
        assertTrue(fixture.port.connectRequests.isEmpty())
        assertEquals(inventory, fixture.port.inventory)
        fixture.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        assertEquals(original, fixture.store.state.value.shell.connectionSettings.connection.form)
    }

    @Test
    fun successfulConnectionUsesSharedAttemptPolicyAndPublishesOneSnapshot() = kotlinx.coroutines.test.runTest {
        var connectedNotifications = 0
        var userConnectedNotifications = 0
        val fixture = fixture(
            onConnected = { connectedNotifications += 1 },
            onUserConnected = { userConnectedNotifications += 1 },
        )
        val form = ConnectionFormState(serverUrl = "https://music.example", username = "demo", password = "secret")
        fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(form))

        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)

        val (request, plan) = fixture.port.connectRequests.single()
        assertEquals(NaviampCoreConnectionRequest.Form(form), request)
        assertFalse(plan.restoreSavedSession)
        assertTrue(plan.clearExistingPlayback)
        val state = fixture.store.state.value.shell.connectionSettings
        assertTrue(state.connection.connected)
        assertFalse(state.connection.isConnecting)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Connected("Home Music"), state.connection.status)
        assertEquals("source-1", state.currentSourceId)
        assertTrue(state.connection.savedConnections.single().current)
        assertEquals(1, connectedNotifications)
        assertEquals(1, userConnectedNotifications)
    }

    @Test
    fun restoringInitialConnectionDoesNotReplaceTheRestoredRoute() = kotlinx.coroutines.test.runTest {
        var userConnectedNotifications = 0
        val fixture = fixture(onUserConnected = { userConnectedNotifications += 1 })

        fixture.controller.restoreInitialConnection()

        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.connected)
        assertEquals(0, userConnectedNotifications)
    }

    @Test
    fun failedConnectProvisioningLeavesTheExistingSourceUntouched() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(connectFailure = IllegalStateException("invalid credential"))

        val connected = fixture.controller.provisionConnect(
            ConnectionFormState(
                serverUrl = "https://other.example",
                username = "listener",
                password = "wrong",
            ),
        )

        assertFalse(connected)
        assertEquals("source-1", fixture.store.state.value.shell.connectionSettings.currentSourceId)
        assertEquals(listOf("source-1"), fixture.port.inventory.connections.map { it.id })
    }

    @Test
    fun provisioningTheAlreadyConnectedSourceIsIdempotent() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.controller.execute(
            NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()),
        )
        fixture.port.connectRequests.clear()

        val connected = fixture.controller.provisionConnect(
            ConnectionFormState(
                serverUrl = "https://MUSIC.example/",
                username = "demo",
                password = "newly-transferred-secret",
            ),
        )

        assertTrue(connected)
        assertTrue(fixture.port.connectRequests.isEmpty())
        assertEquals("source-1", fixture.store.state.value.shell.connectionSettings.currentSourceId)
    }

    @Test
    fun provisioningASavedInactiveSourceUpdatesAndActivatesIt() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(
            savedRecords = listOf(
                savedRecord(),
                savedRecord(id = "source-2", displayName = "Shared", serverUrl = "https://shared.example"),
            ),
        )
        val form = ConnectionFormState(
            serverUrl = "https://SHARED.example/",
            username = "demo",
            password = "transferred-secret",
        )

        assertTrue(fixture.controller.provisionConnect(form))

        assertEquals(
            NaviampCoreConnectionRequest.Form(form, savedConnectionId = "source-2"),
            fixture.port.connectRequests.single().first,
        )
        assertEquals("source-2", fixture.store.state.value.shell.connectionSettings.currentSourceId)
        assertEquals(listOf("source-1", "source-2"), fixture.port.inventory.connections.map { it.id })
    }

    @Test
    fun provisioningAnotherLibrarySelectionOfASavedSourceAddsAnAccount() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(
            savedRecords = listOf(
                savedRecord(),
                savedRecord(id = "source-2", serverUrl = "https://shared.example")
                    .copy(selectedMusicFolderIds = listOf("folder-a")),
            ),
        )
        val form = ConnectionFormState(
            serverUrl = "https://shared.example",
            username = "demo",
            password = "transferred-secret",
            selectedMusicFolderIds = listOf("folder-b"),
        )

        fixture.controller.provisionConnect(form)

        assertEquals(NaviampCoreConnectionRequest.Form(form), fixture.port.connectRequests.single().first)
    }

    @Test
    fun savedConnectionUsesRestorationPolicy() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()

        fixture.controller.execute(
            NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()),
        )

        val (request, plan) = fixture.port.connectRequests.single()
        assertEquals(NaviampCoreConnectionRequest.Saved("source-1"), request)
        assertTrue(plan.restoreSavedSession)
        assertFalse(plan.clearExistingPlayback)
    }

    @Test
    fun successfulServerSwitchPublishesSourceTransitionBeforeTheNewSource() = kotlinx.coroutines.test.runTest {
        val transitions = mutableListOf<String>()
        lateinit var fixture: ConnectionFixture
        fixture = fixture(
            currentSourceId = "source-old",
            onSourceChanging = { previous, next ->
                val published = fixture.store.state.value.shell.connectionSettings.currentSourceId
                transitions += "$previous->$next:$published"
            },
        )

        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))

        assertEquals(listOf("source-old->source-1:source-old"), transitions)
        assertEquals("source-1", fixture.store.state.value.shell.connectionSettings.currentSourceId)
    }

    @Test
    fun switchingAmongMultipleSavedSourcesPublishesExactlyOneCurrentSource() = kotlinx.coroutines.test.runTest {
        val records = listOf(
            savedRecord(),
            savedRecord(
                id = "source-2",
                displayName = "Studio Music",
                serverUrl = "https://studio.example",
            ),
        )
        val transitions = mutableListOf<Pair<String?, String>>()
        val fixture = fixture(
            savedRecords = records,
            onSourceChanging = { previous, next -> transitions += previous to next },
        )

        fixture.controller.execute(
            NaviampCoreCommand.Connection.ConnectSaved(
                NaviampSavedConnectionUi(
                    id = "source-2",
                    displayName = "Studio Music",
                    serverUrl = "https://studio.example",
                    username = "demo",
                ),
            ),
        )

        assertEquals(NaviampCoreConnectionRequest.Saved("source-2"), fixture.port.connectRequests.single().first)
        assertEquals(listOf<Pair<String?, String>>("source-1" to "source-2"), transitions)
        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals("source-2", settings.currentSourceId)
        assertEquals(listOf(false, true), settings.connection.savedConnections.map { it.current })
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Connected("Studio Music"), settings.connection.status)
    }

    @Test
    fun startupRestoresThePreferredSavedConnectionInCore() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(currentSourceId = null)

        fixture.controller.restoreInitialConnection()

        val (request, plan) = fixture.port.connectRequests.single()
        assertEquals(NaviampCoreConnectionRequest.Saved("source-1"), request)
        assertTrue(plan.restoreSavedSession)
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.connected)
    }

    @Test
    fun startupDoesNothingWithoutASavedConnection() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(hasSavedConnection = false)

        fixture.controller.restoreInitialConnection()

        assertTrue(fixture.port.connectRequests.isEmpty())
        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.connected)
    }

    @Test
    fun unreachableSavedConnectionRestoresTheLocalShellAndOfflineContent() = kotlinx.coroutines.test.runTest {
        var offlineSourceId: String? = null
        val fixture = fixture(
            connectFailure = IllegalStateException("Failed to connect to server"),
            onOfflineRestored = { offlineSourceId = it },
        )

        fixture.controller.restoreInitialConnection()

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(connection.connected)
        assertFalse(connection.statusIsError)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Offline, connection.status)
        assertEquals("source-1", fixture.store.state.value.shell.connectionSettings.currentSourceId)
        assertEquals("source-1", offlineSourceId)
    }

    @Test
    fun anAirplaneModeColdStartShowsOfflineContentWithoutWaitingForATimeout() = kotlinx.coroutines.test.runTest {
        var offlineSourceId: String? = null
        val fixture = fixture(
            network = { app.naviamp.domain.network.NetworkMetering.Disconnected },
            onOfflineRestored = { offlineSourceId = it },
            recoveryScope = backgroundScope,
        )

        fixture.controller.restoreInitialConnection()

        assertTrue(fixture.port.connectRequests.isEmpty(), "No attempt is made while the OS reports no network")
        assertEquals(0L, testScheduler.currentTime)
        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(connection.offline)
        assertEquals("source-1", offlineSourceId)
    }

    @Test
    fun whenTheNetworkReturnsTheOfflineSessionReconnectsWithinThePollBoundAndKeepsPlaying() =
        kotlinx.coroutines.test.runTest {
            var network = app.naviamp.domain.network.NetworkMetering.Disconnected
            val reconnected = mutableListOf<String>()
            var playbackRestores = 0
            var sourceResets = 0
            val fixture = fixture(
                network = { network },
                onConnected = { playbackRestores++ },
                onSourceChanging = { _, _ -> sourceResets++ },
                onReconnected = { reconnected += it },
                recoveryScope = backgroundScope,
            )
            fixture.controller.restoreInitialConnection()
            advanceTimeBy(60_000); runCurrent()
            assertTrue(fixture.port.connectRequests.isEmpty(), "Still no attempt while the network is missing")

            network = app.naviamp.domain.network.NetworkMetering.Unmetered
            advanceTimeBy(NaviampCoreReconnectSchedule().networkPollMillis + 1); runCurrent()

            val (request, plan) = fixture.port.connectRequests.single()
            assertEquals(NaviampCoreConnectionRequest.Saved("source-1"), request)
            assertTrue(plan.restoreSavedSession)
            assertFalse(plan.clearExistingPlayback, "Reconnecting never clears what is playing")
            val connection = fixture.store.state.value.shell.connectionSettings.connection
            assertTrue(connection.connected)
            assertFalse(connection.offline)
            assertEquals(listOf("source-1"), reconnected)
            assertEquals(0, playbackRestores, "A background reconnect does not restore the saved session over playback")
            assertEquals(0, sourceResets)
        }

    @Test
    fun withTheNetworkUpButTheServerDownItRetriesOnBackoffAndStaysOfflineMeanwhile() =
        kotlinx.coroutines.test.runTest {
            val fixture = fixture(
                network = { app.naviamp.domain.network.NetworkMetering.Unmetered },
                connectFailure = IllegalStateException("Failed to connect to server"),
                recoveryScope = backgroundScope,
            )
            fixture.controller.restoreInitialConnection()
            assertEquals(1, fixture.port.connectRequests.size)
            assertTrue(fixture.store.state.value.shell.connectionSettings.connection.offline)

            val schedule = NaviampCoreReconnectSchedule()
            advanceTimeBy(schedule.backoffMillis[0] - 1); runCurrent()
            assertEquals(1, fixture.port.connectRequests.size)
            advanceTimeBy(2); runCurrent()
            assertEquals(2, fixture.port.connectRequests.size, "First retry after the first backoff step")
            assertTrue(fixture.store.state.value.shell.connectionSettings.connection.offline)

            // The server comes back; the next retry, after the second step, connects.
            fixture.port.connectFailure = null
            val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            fixture.port.connectGate = gate
            advanceTimeBy(schedule.backoffMillis[1] + 1); runCurrent()
            assertEquals(3, fixture.port.connectRequests.size)
            assertTrue(fixture.store.state.value.shell.connectionSettings.connection.offline,
                "Offline browsing continues while the retry is in flight")
            gate.complete(Unit); runCurrent()
            assertFalse(fixture.store.state.value.shell.connectionSettings.connection.offline)
            assertTrue(fixture.store.state.value.shell.connectionSettings.connection.connected)

            advanceTimeBy(30 * 60_000L); runCurrent()
            assertEquals(3, fixture.port.connectRequests.size, "The loop ends once connected")
        }

    @Test
    fun recoveryWaitsForRuntimeServicesAndStartsAtOnceIfAlreadyOffline() = kotlinx.coroutines.test.runTest {
        var network = app.naviamp.domain.network.NetworkMetering.Disconnected
        val fixture = fixture(network = { network })
        fixture.controller.restoreInitialConnection()
        network = app.naviamp.domain.network.NetworkMetering.Unmetered
        advanceTimeBy(30 * 60_000L); runCurrent()
        assertTrue(fixture.port.connectRequests.isEmpty(), "No runtime loop before the host starts runtime services")

        fixture.controller.startRecovery(backgroundScope)
        advanceTimeBy(NaviampCoreReconnectSchedule().backoffMillis.first() + 1); runCurrent()
        assertEquals(1, fixture.port.connectRequests.size)
        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.offline)
    }

    @Test
    fun aDatabaseResetDuringARetryCannotReviveTheDeletedSource() = kotlinx.coroutines.test.runTest {
        val fixture = offlineWithRetryInFlight()

        fixture.controller.resetAfterDatabaseClear()
        runCurrent()

        val settings = fixture.store.state.value.shell.connectionSettings
        assertTrue(settings.connection.savedConnections.isEmpty())
        assertFalse(settings.connection.offline, "The cancelled retry must not restore its pre-attempt offline state")
        assertEquals(null, settings.currentSourceId)
    }

    @Test
    fun turningOfflineModeOnDuringARetryCancelsItAndALateSuccessNeverCommits() = kotlinx.coroutines.test.runTest {
        val reconnected = mutableListOf<String>()
        // Read from the store like Core does; the loop reads it before the helper returns.
        var holder: ConnectionFixture? = null
        val fixture = offlineWithRetryInFlight(
            offlineModeEnabled = { holder?.store?.state?.value?.shell?.cache?.settings?.offlineModeEnabled == true },
            onReconnected = { reconnected += it },
        ).also { holder = it }

        fixture.store.updateShell { shell -> shell.copy(cache = shell.cache.copy(
            settings = shell.cache.settings.copy(offlineModeEnabled = true))) }
        runCurrent()
        fixture.port.connectGate?.complete(Unit)
        runCurrent()

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(connection.offline, "Offline Mode keeps the session offline")
        assertTrue(reconnected.isEmpty(), "No library or download refresh against the user's choice")
        advanceTimeBy(30 * 60_000L); runCurrent()
        assertEquals(2, fixture.port.connectRequests.size, "No further attempts while Offline Mode is on")
    }

    @Test
    fun aRejectedAccountIsNotRetriedAndItsErrorIsShownWhileDownloadsStayAvailable() =
        kotlinx.coroutines.test.runTest {
            val fixture = fixture(
                network = { app.naviamp.domain.network.NetworkMetering.Unmetered },
                connectFailure = IllegalStateException("Failed to connect to server"),
                recoveryScope = backgroundScope,
            )
            fixture.controller.restoreInitialConnection()
            fixture.port.connectFailure = IllegalStateException("HTTP 401")

            advanceTimeBy(NaviampCoreReconnectSchedule().backoffMillis.first() + 1); runCurrent()
            assertEquals(2, fixture.port.connectRequests.size)
            advanceTimeBy(30 * 60_000L); runCurrent()
            assertEquals(2, fixture.port.connectRequests.size, "Rejected credentials are not retried")

            val connection = fixture.store.state.value.shell.connectionSettings.connection
            assertTrue(connection.offline, "Downloads stay available")
            assertTrue(connection.statusIsError, "The user is told why, so they can fix the account")
            assertFalse(connection.status == app.naviamp.domain.source.NaviampConnectionStatus.Offline)
        }

    @Test
    fun aBackgroundRetryLeavesVehicleSurfacesUsable() = kotlinx.coroutines.test.runTest {
        val fixture = offlineWithRetryInFlight()
        val connection = fixture.store.state.value.shell.connectionSettings.connection
        // NaviampVehicleDownloadsAccess and NaviampVehicleBrowseController treat these as "busy".
        assertTrue(connection.offline)
        assertFalse(connection.isConnecting)
        assertFalse(connection.restoringConnection)
    }

    @Test
    fun deletingTheSourceDuringARetryCannotReviveIt() = kotlinx.coroutines.test.runTest {
        val fixture = offlineWithRetryInFlight()

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))
        runCurrent()
        fixture.port.connectGate?.complete(Unit)
        advanceTimeBy(30 * 60_000L); runCurrent()

        val settings = fixture.store.state.value.shell.connectionSettings
        assertTrue(settings.connection.savedConnections.isEmpty())
        assertEquals(null, settings.currentSourceId, "The cancelled retry must not restore the deleted source")
        assertFalse(settings.connection.offline)
        assertEquals(2, fixture.port.connectRequests.size, "The deleted source is not retried")
    }

    @Test
    fun aFailedDeleteReportsAndResumesRecovery() = kotlinx.coroutines.test.runTest {
        val fixture = offlineWithRetryInFlight()
        fixture.port.deleteFailure = IllegalStateException("disk full")

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))
        runCurrent()

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.DeleteFailed("Home Music"), connection.status)
        assertEquals(1, connection.savedConnections.size)
        assertTrue(connection.offline, "Downloads stay available")
        fixture.port.connectGate?.complete(Unit)
        advanceTimeBy(30 * 60_000L); runCurrent()
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.connected)
    }

    @Test
    fun aRetryOfTheServerUnderAnotherFolderSelectionEndsWithItsDeletion() = kotlinx.coroutines.test.runTest {
        val fixture = offlineWithRetryInFlight()
        fixture.port.otherFolderSelections = setOf("source-1")

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = "folder")))
        runCurrent()
        fixture.port.connectGate?.complete(Unit)
        advanceTimeBy(30 * 60_000L); runCurrent()

        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals(null, settings.currentSourceId)
        assertFalse(settings.connection.offline)
    }

    /** A failed switch goes offline on the chosen server while the session port still holds the earlier one. */
    @Test
    fun theOfflineServerIsTheCurrentOneWhateverTheSessionPortStillHolds() = kotlinx.coroutines.test.runTest {
        for (deletedId in listOf("source-1", "source-3")) {
            val fixture = offlineWithRetryInFlight(savedRecords = listOf("source-1", "source-2", "source-3").map { savedRecord(id = it) })
            fixture.port.inventory = fixture.port.inventory.copy(currentSourceId = "source-2")

            fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = deletedId)))
            runCurrent()

            val settings = fixture.store.state.value.shell.connectionSettings
            val deletedCurrent = deletedId == "source-1"
            assertEquals("source-1".takeUnless { deletedCurrent }, settings.currentSourceId, deletedId)
            assertEquals(!deletedCurrent, settings.connection.offline, deletedId)
            assertEquals(deletedCurrent, fixture.port.activeSessionCleared, deletedId)
        }
    }

    @Test
    fun aSwitchThatCompletesDuringADeletionOfAnotherServerStays() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(savedRecords = listOf("source-1", "source-2", "source-3").map { savedRecord(id = it) })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.onDelete = {
            fixture.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-3"))
        }

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = "source-2")))

        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals("source-3", settings.currentSourceId)
        assertEquals(listOf("source-1", "source-3"), settings.connection.savedConnections.map { it.id })
        assertTrue(settings.connection.connected)
    }

    @Test
    fun aFailedSwitchDoesNotBringBackTheServerDeletedMeanwhile() = kotlinx.coroutines.test.runTest {
        for (command in listOf(
            NaviampCoreCommand.Connection.SelectSavedSource("source-2"),
            NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = "source-2")),
        )) {
            val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2")))
            fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
            fixture.port.connectGate = CompletableDeferred()
            val switch = launch { fixture.controller.execute(command) }
            runCurrent()

            fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))
            fixture.port.connectFailure = IllegalStateException("Failed to connect to server")
            fixture.port.connectGate?.complete(Unit)
            switch.join()

            val settings = fixture.store.state.value.shell.connectionSettings
            assertEquals(null, settings.currentSourceId, "$command")
            assertFalse(settings.connection.connected, "$command")
            assertFalse(settings.connection.isConnecting, "$command")
            assertFalse(settings.accountSwitcher.connecting, "$command")
            assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Deleted("Home Music"), settings.connection.status, "$command")
        }
    }

    @Test
    fun deletingTheServerBeingSwitchedToKeepsTheCurrentOne() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2")))
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectGate = CompletableDeferred()
        val switch = launch {
            fixture.controller.execute(NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = "source-2")))
        }
        runCurrent()

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = "source-2")))
        fixture.port.connectGate?.complete(Unit)
        switch.join()

        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals("source-1", settings.currentSourceId)
        assertTrue(settings.connection.connected)
        assertEquals(listOf("source-1"), settings.connection.savedConnections.map { it.id })
    }

    /** The page shows the form while it is edited, and also while no server is connected. */
    @Test
    fun certificatesCountAsInUseOnlyWhileTheirFormIsOpen() = kotlinx.coroutines.test.runTest {
        var picked = 0
        val fixture = fixture(certificateFiles = NaviampCoreCertificateFilePort { "/certificates/${picked++}" })
        val controller = fixture.controller
        fun form() = fixture.store.state.value.shell.connectionSettings.connection.form
        assertEquals(emptySet(), controller.certificatesInOpenForm())

        controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(ConnectionFormState(
            serverUrl = "https://music.example", username = "demo", password = "secret",
            aurralCompanion = app.naviamp.domain.source.AurralCompanion())))
        for (companion in listOf(false, true)) for (kind in NaviampConnectionCertificateKind.entries) {
            controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(kind, companion))
        }
        assertEquals((0..3).map { "/certificates/$it" }.toSet(), controller.certificatesInOpenForm())

        controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.connected)
        assertEquals("/certificates/0", form().customCertificatePath)
        assertEquals(emptySet(), controller.certificatesInOpenForm())

        // The files may be deleted with the server, so the form that then shows again must not name them.
        fixture.port.certificatePaths = (0..3).map { "/certificates/$it" }.toSet()
        controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))
        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.connected)
        assertEquals(emptySet(), controller.certificatesInOpenForm())
        assertEquals("https://music.example", form().serverUrl)
    }

    @Test
    fun aFormThatIsOpenWhileAServerIsDeletedKeepsItsCertificate() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(certificateFiles = NaviampCoreCertificateFilePort { "/certificates/new" })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.dispatch(NaviampCoreCommand.Connection.New)
        fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity))
        val form = fixture.store.state.value.shell.connectionSettings.connection.form

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))

        assertEquals(form, fixture.store.state.value.shell.connectionSettings.connection.form)
        assertEquals(setOf("/certificates/new"), fixture.controller.certificatesInOpenForm())
    }

    @Test
    fun theClosedFormOfAnotherServerKeepsItsCertificates() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2")),
            certificateFiles = NaviampCoreCertificateFilePort { "/certificates/kept" })
        fixture.port.certificatePaths = setOf("/certificates/deleted")
        fixture.controller.execute(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ServerAuthority))
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        val form = fixture.store.state.value.shell.connectionSettings.connection.form
        assertEquals("/certificates/kept", form.customCertificatePath)

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = "source-2")))

        assertEquals(form, fixture.store.state.value.shell.connectionSettings.connection.form)
    }

    @Test
    fun savingAnEditorOfADeletedServerKeepsTheSession() = kotlinx.coroutines.test.runTest {
        val changing = mutableListOf<String>()
        val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2")),
            onSourceChanging = { _, id -> changing += id })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.execute(NaviampCoreCommand.Connection.Edit(savedConnectionUi().copy(id = "source-2")))
        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = "source-2")))
        changing.clear()

        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)

        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals(1, fixture.port.connectRequests.size)
        assertEquals("source-1", settings.currentSourceId)
        assertTrue(settings.connection.connected)
        assertEquals(emptyList(), changing)
        assertTrue(settings.connection.statusIsError)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Key(ConnectionSaveFailedStatus), settings.connection.status)
        assertEquals(NaviampConnectionAttemptOutcome.Refused, fixture.controller.attemptLog.records().first().outcome)
    }

    /** The switch still waits for the background retry to end when the user goes back. */
    @Test
    fun aSwitchCancelledBeforeItStartsIsLoggedAndRecoveryGoesOn() = kotlinx.coroutines.test.runTest {
        val fixture = offlineWithRetryInFlight(savedRecords = listOf(savedRecord(), savedRecord("source-2")))
        val retryEnds = CompletableDeferred<Unit>()
        fixture.port.cancelledConnectEnds = retryEnds
        val switch = launch { fixture.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-2")) }
        runCurrent()
        switch.cancel()
        runCurrent()
        fixture.port.connectGate = null
        retryEnds.complete(Unit)
        switch.join()

        val switchRecord = fixture.controller.attemptLog.records().last { it.request.contains("source-2") }
        assertEquals(NaviampConnectionAttemptOutcome.Cancelled, switchRecord.outcome)
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.offline)
        advanceTimeBy(30 * 60_000L); runCurrent()
        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals("source-1", settings.currentSourceId)
        assertFalse(settings.connection.offline, "Recovery goes on")
        assertTrue(settings.connection.connected)
    }

    @Test
    fun aServerDeletedWhileItConnectsDoesNotComeBack() = kotlinx.coroutines.test.runTest {
        val sameServer = NaviampCoreCommand.Connection.Connect
        for (target in listOf("source-1", "source-2")) for (command in listOf(
            NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi().copy(id = target)),
            NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = target)),
            NaviampCoreCommand.Connection.SelectSavedSource(target),
            sameServer,
        )) for (reportsCancellation in listOf(true, false)) {
            val case = "$target $command $reportsCancellation"
            val offline = mutableListOf<String>()
            val fixture = fixture(
                savedRecords = listOf(savedRecord(), savedRecord("source-2", serverUrl = "https://other.example")),
                connectFailure = IllegalStateException("Failed to connect to server"),
                onOfflineRestored = { offline += it },
                recoveryScope = backgroundScope,
            )
            fixture.port.connectGate = CompletableDeferred()
            fixture.port.reportsCancellation = reportsCancellation
            if (command == sameServer) fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(ConnectionFormState(
                serverUrl = if (target == "source-1") "https://music.example/" else "https://other.example",
                username = "demo", password = "secret", selectedMusicFolderIds = listOf("other-folder"),
            )))
            val attempt = launch { fixture.controller.execute(command) }
            runCurrent()
            assertEquals(1, fixture.port.connectRequests.size, case)

            fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = target)))
            fixture.port.connectGate?.complete(Unit)
            attempt.join()
            advanceTimeBy(30 * 60_000L); runCurrent()

            val settings = fixture.store.state.value.shell.connectionSettings
            assertEquals("source-1".takeUnless { target == "source-1" }, settings.currentSourceId, case)
            assertFalse(settings.connection.offline, case)
            assertFalse(settings.connection.isConnecting, case)
            assertEquals(app.naviamp.ui.NaviampAccountSwitcherUi(), settings.accountSwitcher, case)
            assertEquals(emptyList(), offline, case)
            assertEquals(1, fixture.port.connectRequests.size, case)
            assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Deleted("Home Music"), settings.connection.status, case)
        }
    }

    @Test
    fun switchingToAServerBeingDeletedDoesNothing() = kotlinx.coroutines.test.runTest {
        for (target in listOf("source-1", "source-2")) for (command in listOf(
            NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = target)),
            NaviampCoreCommand.Connection.SelectSavedSource(target),
            NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi().copy(id = target)),
        )) {
            var userConnections = 0
            val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2")),
                onUserConnected = { userConnections++ })
            fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
            fixture.port.deleteFailure = IllegalStateException("disk full")
            var result: NaviampCoreCommandResult? = null
            fixture.port.onDelete = { result = fixture.controller.execute(command) }

            fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = target)))

            val settings = fixture.store.state.value.shell.connectionSettings
            assertEquals(1, fixture.port.connectRequests.size, "$command")
            assertEquals(1, userConnections, "$command")
            assertEquals("source-1", settings.currentSourceId, "$command")
            assertTrue(settings.connection.connected, "$command")
            assertEquals(app.naviamp.ui.NaviampAccountSwitcherUi(), settings.accountSwitcher, "$command")
            if (command is NaviampCoreCommand.Connection.SelectSavedSource)
                assertEquals(NaviampCoreCommandResult.SavedSourceSelected(false), result)
        }
    }

    @Test
    fun addingAServerAgainWhileItIsBeingDeletedSaysWhyItDoesNotConnect() = kotlinx.coroutines.test.runTest {
        for (open in listOf(NaviampCoreCommand.Connection.New, NaviampCoreCommand.Connection.AddAccount)) {
            val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2", serverUrl = "https://other.example")))
            fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi().copy(id = "source-2")))
            val gate = CompletableDeferred<Unit>()
            fixture.port.onDelete = { gate.await() }
            val deletion = launch { fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi())) }
            runCurrent()
            fixture.controller.dispatch(open)
            fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(
                ConnectionFormState(serverUrl = "https://music.example/", username = "demo", password = "secret")))

            fixture.controller.execute(NaviampCoreCommand.Connection.Connect)

            val refused = fixture.store.state.value.shell.connectionSettings
            assertEquals(1, fixture.port.connectRequests.size, "$open")
            assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Deleting("Home Music"), refused.connection.status, "$open")
            assertTrue(refused.connection.statusIsError, "$open")
            assertTrue(refused.connection.editingConnection, "$open")
            assertFalse(refused.accountSwitcher.connecting, "$open")

            gate.complete(Unit)
            deletion.join()
            fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
            assertEquals(2, fixture.port.connectRequests.size, "$open")
        }
    }

    @Test
    fun aServerThatIsNoLongerSavedIsNotConnected() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2")))
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = "source-2")))
        fixture.port.connectFailure = IllegalStateException("Failed to connect to server")

        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi().copy(id = "source-2")))

        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals("source-1", settings.currentSourceId)
        assertTrue(settings.connection.connected)
        assertFalse(settings.connection.offline)
    }

    @Test
    fun aSwitchAwayFromTheDeletedServerGoesOn() = kotlinx.coroutines.test.runTest {
        for (command in listOf(
            NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = "source-2")),
            NaviampCoreCommand.Connection.SelectSavedSource("source-2"),
            NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi().copy(id = "source-2")),
        )) {
            val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2", serverUrl = "https://other.example")))
            fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
            fixture.port.connectGate = CompletableDeferred()
            val switch = launch { fixture.controller.execute(command) }
            runCurrent()

            fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))
            fixture.port.connectGate?.complete(Unit)
            switch.join()

            val settings = fixture.store.state.value.shell.connectionSettings
            assertEquals("source-2", settings.currentSourceId, "$command")
            assertTrue(settings.connection.connected, "$command")
            assertFalse(settings.connection.isConnecting, "$command")
            assertEquals(listOf("source-2"), settings.connection.savedConnections.map { it.id }, "$command")
        }
    }

    @Test
    fun anOldAttemptDoesNotChangeTheStateOfANewerOne() = kotlinx.coroutines.test.runTest {
        for (oldFails in listOf(true, false)) {
            val fixture = fixture(savedRecords = listOf("source-1", "source-2", "source-3").map {
                savedRecord(it, serverUrl = "https://$it.example")
            })
            fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
            val oldGate = CompletableDeferred<Unit>()
            fixture.port.connectGate = oldGate
            val old = launch { fixture.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-2")) }
            runCurrent()
            fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))
            val newGate = CompletableDeferred<Unit>()
            fixture.port.connectGate = newGate
            val newer = launch {
                fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi().copy(id = "source-3")))
            }
            runCurrent()

            if (oldFails) fixture.port.connectFailure = IllegalStateException("Failed to connect to server")
            oldGate.complete(Unit)
            old.join()
            fixture.port.connectFailure = null
            val meanwhile = fixture.store.state.value.shell.connectionSettings
            assertTrue(meanwhile.connection.isConnecting, "$oldFails")
            assertEquals(null, meanwhile.currentSourceId, "$oldFails")
            newGate.complete(Unit)
            newer.join()

            val settings = fixture.store.state.value.shell.connectionSettings
            assertEquals("source-3", settings.currentSourceId, "$oldFails")
            assertTrue(settings.connection.connected, "$oldFails")
        }
    }

    @Test
    fun aFailedSwitchDoesNotResumeRecoveryOfAServerBeingDeleted() = kotlinx.coroutines.test.runTest {
        for (deletionFails in listOf(true, false)) {
            val fixture = offlineWithRetryInFlight(savedRecords = listOf(savedRecord(), savedRecord("source-2")))
            fixture.port.connectGate = null
            fixture.port.connectFailure = IllegalStateException("Failed to connect to server")
            if (deletionFails) fixture.port.deleteFailure = IllegalStateException("disk full")
            var retries = 0
            fixture.port.onDelete = {
                fixture.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-2"))
                val before = fixture.port.connectRequests.size
                kotlinx.coroutines.delay(10 * 60_000L)
                retries = fixture.port.connectRequests.size - before
            }

            fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))
            assertEquals(0, retries)
            val before = fixture.port.connectRequests.size
            advanceTimeBy(10 * 60_000L); runCurrent()

            assertEquals(deletionFails, fixture.port.connectRequests.size > before, "Retried after the deletion ended")
            assertEquals(deletionFails, fixture.store.state.value.shell.connectionSettings.connection.offline)
        }
    }

    @Test
    fun aSecondDeleteOfTheSameServerIsIgnored() = kotlinx.coroutines.test.runTest {
        val finished = mutableListOf<Boolean>()
        var deletions = 0
        val gate = CompletableDeferred<Unit>()
        val fixture = fixture(onServerDeletionFinished = { _, deleted -> finished += deleted })
        fixture.port.otherFolderSelections = setOf("folder")
        fixture.port.onDelete = { deletions++; gate.await() }
        val first = launch { fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi())) }
        runCurrent()

        val again = launch {
            fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = "folder")))
        }
        runCurrent()
        assertEquals(1, deletions)
        assertEquals(emptyList(), finished, "The first deletion is still running")
        gate.complete(Unit)
        first.join()
        again.join()
        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))

        assertEquals(1, deletions)
        assertEquals(listOf(true), finished)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Deleted("Home Music"),
            fixture.store.state.value.shell.connectionSettings.connection.status)
    }

    @Test
    fun deletingThePlayingServerStopsPlaybackAndItsDownloadsFirst() = kotlinx.coroutines.test.runTest {
        val order = mutableListOf<String>()
        val fixture = fixture(
            stopServerPlayback = { order += "stop playback ${it.sorted()}" },
            stopServerDownloads = { order += "cancel jobs ${it.sorted()}" },
            onServerDeletionFinished = { ids, deleted -> order += "deleted=$deleted ${ids.sorted()}" },
        )
        fixture.port.otherFolderSelections = setOf("folder")
        fixture.port.onDelete = { order += "delete" }

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))

        assertEquals(
            listOf("stop playback [folder, source-1]", "cancel jobs [folder, source-1]", "delete",
                "deleted=true [folder, source-1]"),
            order,
        )
    }

    @Test
    fun nothingIsDeletedWhenPlaybackOrDownloadsCannotBeStopped() = kotlinx.coroutines.test.runTest {
        for (failing in listOf("playback", "downloads")) {
            var deletions = 0
            val finished = mutableListOf<Boolean>()
            val fixture = fixture(
                stopServerPlayback = { if (failing == "playback") error("cannot stop") },
                stopServerDownloads = { if (failing == "downloads") error("cannot stop") },
                onServerDeletionFinished = { _, deleted -> finished += deleted },
            )
            fixture.port.onDelete = { deletions++ }

            fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))

            assertEquals(0, deletions)
            assertEquals(listOf(false), finished)
            val connection = fixture.store.state.value.shell.connectionSettings.connection
            assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.DeleteFailed("Home Music"), connection.status)
            assertEquals(1, connection.savedConnections.size)
        }
    }

    @Test
    fun requestingDeleteShowsCountsAndDeletesNothing() = kotlinx.coroutines.test.runTest {
        val order = mutableListOf<String>()
        val fixture = fixture(stopServerPlayback = { order += "stop playback" })
        fixture.port.onDelete = { order += "delete" }

        fixture.controller.execute(NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi()))

        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals(app.naviamp.ui.NaviampServerDeletionUi(savedConnectionUi(), 12, 5_000, 2), settings.pendingDeletion)
        assertEquals(1, settings.connection.savedConnections.size)
        assertEquals(emptyList(), order)
    }

    @Test
    fun cancelKeepsTheServer() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        var deletions = 0
        fixture.port.onDelete = { deletions++ }
        fixture.controller.execute(NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi()))
        assertTrue(fixture.store.state.value.shell.connectionSettings.pendingDeletion != null)

        fixture.controller.dispatch(NaviampCoreCommand.Connection.CancelDelete)

        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals(null, settings.pendingDeletion)
        assertEquals(1, settings.connection.savedConnections.size)
        assertEquals(0, deletions)
    }

    @Test
    fun requestingTwiceShowsTheLatestServer() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2")))
        val slow = CompletableDeferred<Unit>()
        fixture.port.summaryRead = { if (it == "source-1") slow.await() }
        val first = launch {
            fixture.controller.execute(NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi()))
        }
        runCurrent()

        fixture.controller.execute(
            NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi().copy(id = "source-2")),
        )
        slow.complete(Unit)
        first.join()

        assertEquals("source-2",
            fixture.store.state.value.shell.connectionSettings.pendingDeletion?.connection?.id)
    }

    @Test
    fun requestingARemovedServerShowsNothing() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()

        fixture.controller.execute(
            NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi().copy(id = "gone")),
        )
        assertEquals(null, fixture.store.state.value.shell.connectionSettings.pendingDeletion)

        // Removed while its summary was being read.
        fixture.port.summaryRead = { fixture.controller.replaceSavedConnections(emptyList()) }
        fixture.controller.execute(NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi()))
        assertEquals(null, fixture.store.state.value.shell.connectionSettings.pendingDeletion)
    }

    @Test
    fun onlyConfirmingDeletes() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        var deletions = 0
        fixture.port.onDelete = { deletions++ }
        fixture.controller.execute(NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi()))
        assertTrue(fixture.store.state.value.shell.connectionSettings.pendingDeletion != null)
        assertEquals(0, deletions)

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))

        assertEquals(1, deletions)
        assertEquals(null, fixture.store.state.value.shell.connectionSettings.pendingDeletion)
    }

    @Test
    fun aDialogCancelledOrOvertakenWhileItsSummaryIsReadDoesNotOpen() = kotlinx.coroutines.test.runTest {
        for (overtaking in listOf(
            NaviampCoreCommand.Connection.CancelDelete,
            NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = "source-2")),
        )) {
            val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2")))
            val read = CompletableDeferred<Unit>()
            fixture.port.summaryRead = { read.await() }
            val request = launch {
                fixture.controller.execute(NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi()))
            }
            runCurrent()

            if (overtaking is NaviampCoreCommand.Connection.Delete) fixture.controller.execute(overtaking)
            else fixture.controller.dispatch(overtaking)
            read.complete(Unit)
            request.join()

            assertEquals(null, fixture.store.state.value.shell.connectionSettings.pendingDeletion, "$overtaking")
        }
    }

    @Test
    fun aSummaryThatCannotBeReadIsReportedWithoutItsCause() = kotlinx.coroutines.test.runTest {
        app.naviamp.domain.diagnostics.NaviampLog.resetForTest()
        val fixture = fixture()
        fixture.port.summaryRead = { throw IllegalStateException("database disk image is malformed") }

        fixture.controller.execute(NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi()))

        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals(null, settings.pendingDeletion)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.DeleteFailed("Home Music"),
            settings.connection.status)
        val log = app.naviamp.domain.diagnostics.NaviampLog.ringText()
        // The log redacts messages; the event and the cause's type are what a report shows.
        assertTrue("connection.delete_failed" in log && "IllegalStateException" in log, log)
        app.naviamp.domain.diagnostics.NaviampLog.resetForTest()
    }

    @Test
    fun aCancelledSummaryReadIsNotReportedAsAFailure() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        fixture.port.summaryRead = { throw kotlinx.coroutines.CancellationException("closing") }

        kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> {
            fixture.controller.execute(NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi()))
        }

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertFalse(connection.status is app.naviamp.domain.source.NaviampConnectionStatus.DeleteFailed)
    }

    @Test
    fun theDialogClosesWhenItsServerDisappears() = kotlinx.coroutines.test.runTest {
        for (removal in listOf("replaced", "cleared")) {
            val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2")))
            fixture.controller.execute(NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi()))

            fixture.controller.replaceSavedConnections(listOf(savedRecord(), savedRecord("source-3")))
            assertEquals("source-1",
                fixture.store.state.value.shell.connectionSettings.pendingDeletion?.connection?.id, removal)

            if (removal == "replaced") fixture.controller.replaceSavedConnections(listOf(savedRecord("source-2")))
            else fixture.controller.resetAfterDatabaseClear()

            assertEquals(null, fixture.store.state.value.shell.connectionSettings.pendingDeletion, removal)
        }
    }

    @Test
    fun theServerShowsAsBeingDeletedUntilTheDeletionEnds() = kotlinx.coroutines.test.runTest {
        for (failing in listOf(false, true)) {
            val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("folder")))
            fixture.port.otherFolderSelections = setOf("source-1", "folder")
            if (failing) fixture.port.deleteFailure = IllegalStateException("disk full")
            val gate = CompletableDeferred<Unit>()
            fixture.port.onDelete = { gate.await() }
            fun deleting() = fixture.store.state.value.shell.connectionSettings.deletingSourceIds
            val deletion = launch {
                fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))
            }
            runCurrent()

            assertEquals(setOf("source-1", "folder"), deleting())
            // Its numbers are about to be wrong, so it is not asked about again.
            fixture.controller.execute(
                NaviampCoreCommand.Connection.RequestDelete(savedConnectionUi().copy(id = "folder")),
            )
            assertEquals(null, fixture.store.state.value.shell.connectionSettings.pendingDeletion)
            gate.complete(Unit)
            deletion.join()

            assertEquals(emptySet(), deleting(), "failing=$failing")
        }
    }

    @Test
    fun aDeletedServerStaysMarkedWhileItIsShownAlsoWhenAnotherDeletionEnds() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(savedRecords = listOf(savedRecord(), savedRecord("source-2")))
        fixture.controller.restoreInitialConnection()
        val sessionCleared = CompletableDeferred<Unit>()
        fixture.port.onClearActiveSession = { sessionCleared.await() }
        fun settings() = fixture.store.state.value.shell.connectionSettings
        val first = launch { fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi())) }
        runCurrent()

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi().copy(id = "source-2")))
        assertEquals("source-1", settings().currentSourceId)
        assertEquals(setOf("source-1"), settings().deletingSourceIds)
        sessionCleared.complete(Unit)
        first.join()

        assertEquals(null, settings().currentSourceId)
        assertEquals(emptySet(), settings().deletingSourceIds)
    }

    @Test
    fun aTemporaryServerOutageKeepsRecoveringEvenWhenTheProviderCallsItAnAuthenticationFailure() =
        kotlinx.coroutines.test.runTest {
            val fixture = fixture(
                network = { app.naviamp.domain.network.NetworkMetering.Unmetered },
                connectFailure = IllegalStateException("Failed to connect to server"),
                recoveryScope = backgroundScope,
            )
            fixture.controller.restoreInitialConnection()
            fixture.port.connectFailure = IllegalStateException("Jellyfin authentication failed (HTTP 503)")
            val schedule = NaviampCoreReconnectSchedule()

            advanceTimeBy(schedule.backoffMillis[0] + 1); runCurrent()
            advanceTimeBy(schedule.backoffMillis[1] + 1); runCurrent()
            assertEquals(3, fixture.port.connectRequests.size, "A 503 is retried on the backoff, not treated as a rejection")
            val connection = fixture.store.state.value.shell.connectionSettings.connection
            assertTrue(connection.offline)
            assertFalse(connection.statusIsError)

            fixture.port.connectFailure = null
            advanceTimeBy(schedule.backoffMillis[2] + 1); runCurrent()
            assertEquals(4, fixture.port.connectRequests.size)
            assertFalse(fixture.store.state.value.shell.connectionSettings.connection.offline, "The server came back")
        }

    @Test
    fun aUserRequestedSwitchDuringARetryReplacesItAndIsShownAsConnecting() = kotlinx.coroutines.test.runTest {
        for (command in listOf(
            NaviampCoreCommand.Connection.SelectSavedSource("source-2"),
            NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = "source-2")),
        )) switchDuringRetry(command)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.switchDuringRetry(command: NaviampCoreCommand) {
        val fixture = offlineWithRetryInFlight(savedRecords = listOf(
            savedRecord(), savedRecord("source-2", "Studio Music", "https://studio.example")))

        val switch = async { fixture.controller.execute(command) }
        runCurrent()

        assertEquals(NaviampCoreConnectionRequest.Saved("source-2"), fixture.port.connectRequests.last().first,
            "The switch is not dropped behind the background retry")
        val during = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(during.isConnecting, "A switch the user asked for is a foreground attempt")
        assertFalse(during.offline)

        fixture.port.connectGate?.complete(Unit)
        runCurrent()
        switch.await()
        val settings = fixture.store.state.value.shell.connectionSettings
        assertEquals("source-2", settings.currentSourceId)
        assertFalse(settings.connection.offline)
        advanceTimeBy(30 * 60_000L); runCurrent()
        assertEquals(3, fixture.port.connectRequests.size, "The superseded retry does not run again")
    }

    @Test
    fun cancellingAnAccountSwitchFromOfflineResumesRecoveryOfTheOriginalSource() = kotlinx.coroutines.test.runTest {
        val fixture = offlineWithRetryInFlight(savedRecords = listOf(
            savedRecord(), savedRecord("source-2", "Studio Music", "https://studio.example")))
        fixture.controller.dispatch(NaviampCoreCommand.Connection.OpenAccounts)
        val switch = launch {
            fixture.controller.execute(NaviampCoreCommand.Connection.SwitchAccount(savedConnectionUi().copy(id = "source-2")))
        }
        runCurrent()
        assertEquals(NaviampCoreConnectionRequest.Saved("source-2"), fixture.port.connectRequests.last().first)

        // Back cancels the switch; the original source is restored to offline.
        fixture.controller.dispatch(NaviampCoreCommand.Connection.CloseAccounts)
        switch.join()
        assertTrue(switch.isCancelled)
        val restored = fixture.store.state.value.shell.connectionSettings
        assertTrue(restored.connection.offline)
        assertEquals("source-1", restored.currentSourceId)

        // The original server comes back; recovery must still be running to notice.
        fixture.port.connectGate = null
        val requestsBefore = fixture.port.connectRequests.size
        advanceTimeBy(NaviampCoreReconnectSchedule().backoffMillis.first() + 1); runCurrent()
        assertEquals(NaviampCoreConnectionRequest.Saved("source-1"), fixture.port.connectRequests.drop(requestsBefore).single().first)
        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.offline)
    }

    /** An offline-restored session whose first background retry is suspended inside the provider. */
    private suspend fun kotlinx.coroutines.test.TestScope.offlineWithRetryInFlight(
        offlineModeEnabled: () -> Boolean = { false },
        onReconnected: (String) -> Unit = {},
        savedRecords: List<NaviampCoreSavedConnectionRecord> = listOf(savedRecord()),
    ): ConnectionFixture {
        val fixture = fixture(
            network = { app.naviamp.domain.network.NetworkMetering.Unmetered },
            connectFailure = IllegalStateException("Failed to connect to server"),
            offlineModeEnabled = offlineModeEnabled,
            onReconnected = onReconnected,
            recoveryScope = backgroundScope,
            savedRecords = savedRecords,
        )
        fixture.controller.restoreInitialConnection()
        fixture.port.connectFailure = null
        fixture.port.connectGate = CompletableDeferred()
        advanceTimeBy(NaviampCoreReconnectSchedule().backoffMillis.first() + 1); runCurrent()
        assertEquals(2, fixture.port.connectRequests.size, "The retry is in flight")
        return fixture
    }

    @Test
    fun theBackoffIsCappedSoAnUnreachableServerIsStillRetried() {
        val schedule = NaviampCoreReconnectSchedule()
        assertEquals(schedule.backoffMillis.last(), schedule.delayAfter(50))
        assertTrue(schedule.backoffMillis.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test
    fun offlineModeStartsOfflineAndNeverReconnectsUntilTurnedOff() = kotlinx.coroutines.test.runTest {
        var offlineMode = true
        val fixture = fixture(
            network = { app.naviamp.domain.network.NetworkMetering.Unmetered },
            offlineModeEnabled = { offlineMode },
            recoveryScope = backgroundScope,
        )
        fixture.controller.restoreInitialConnection()
        advanceTimeBy(30 * 60_000L); runCurrent()
        assertTrue(fixture.port.connectRequests.isEmpty())
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.offline)

        offlineMode = false
        // Noticed within one poll, then the first backoff step.
        val schedule = NaviampCoreReconnectSchedule()
        advanceTimeBy(schedule.networkPollMillis + schedule.backoffMillis.first() + 1); runCurrent()
        assertEquals(1, fixture.port.connectRequests.size, "Turning Offline Mode off resumes reconnecting")
    }

    @Test
    fun offlineModeTurnedOnInAConnectedSessionGoesOfflineAtOnceAndBackOnlineWhenTurnedOff() =
        kotlinx.coroutines.test.runTest {
            var holder: ConnectionFixture? = null
            var offlineRestores = 0
            val entered = mutableListOf<String>()
            val reconnected = mutableListOf<String>()
            val fixture = fixture(
                network = { app.naviamp.domain.network.NetworkMetering.Unmetered },
                offlineModeEnabled = { holder?.store?.state?.value?.shell?.cache?.settings?.offlineModeEnabled == true },
                onOfflineRestored = { offlineRestores++ },
                onOfflineModeEntered = { entered += it },
                onReconnected = { reconnected += it },
            ).also { holder = it }
            fun setOfflineMode(enabled: Boolean) = fixture.store.updateShell { shell -> shell.copy(cache = shell.cache.copy(
                settings = shell.cache.settings.copy(offlineModeEnabled = enabled))) }
            fixture.controller.restoreInitialConnection()
            fixture.controller.startRecovery(backgroundScope)
            runCurrent()
            assertTrue(fixture.store.state.value.shell.connectionSettings.connection.connected)
            assertFalse(fixture.store.state.value.shell.connectionSettings.connection.offline)

            setOfflineMode(true)
            runCurrent()
            val offline = fixture.store.state.value.shell.connectionSettings.connection
            assertTrue(offline.offline, "Offline Mode takes effect without a relaunch")
            assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Offline, offline.status)
            assertEquals(listOf("source-1"), entered)
            assertEquals(0, offlineRestores, "What is playing is kept, not replaced by the saved session")
            advanceTimeBy(30 * 60_000L); runCurrent()
            assertEquals(1, fixture.port.connectRequests.size, "No attempts while Offline Mode is on")

            setOfflineMode(false)
            val schedule = NaviampCoreReconnectSchedule()
            advanceTimeBy(schedule.networkPollMillis + schedule.backoffMillis.first() + 1); runCurrent()
            assertEquals(2, fixture.port.connectRequests.size, "Turning Offline Mode off reconnects")
            assertFalse(fixture.store.state.value.shell.connectionSettings.connection.offline)
            assertEquals(listOf("source-1"), reconnected)
            assertEquals(listOf("source-1"), entered, "Turning it off does not re-enter offline")
        }

    @Test
    fun offlineModeTurnedOnWhileAlreadyOfflineChangesNothing() = kotlinx.coroutines.test.runTest {
        var holder: ConnectionFixture? = null
        val entered = mutableListOf<String>()
        val fixture = fixture(
            network = { app.naviamp.domain.network.NetworkMetering.Unmetered },
            connectFailure = IllegalStateException("Failed to connect to server"),
            offlineModeEnabled = { holder?.store?.state?.value?.shell?.cache?.settings?.offlineModeEnabled == true },
            onOfflineModeEntered = { entered += it },
        ).also { holder = it }
        fixture.controller.restoreInitialConnection()
        fixture.controller.startRecovery(backgroundScope)
        runCurrent()
        fixture.store.updateShell { shell -> shell.copy(cache = shell.cache.copy(
            settings = shell.cache.settings.copy(offlineModeEnabled = true))) }
        runCurrent()
        assertTrue(entered.isEmpty())
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.offline)
    }

    /** A session restored with Offline Mode on, with the setting held in the store as Core holds it. */
    private suspend fun kotlinx.coroutines.test.TestScope.offlineModeSession(
        connectFailure: Throwable? = null,
        entered: MutableList<String> = mutableListOf(),
    ): ConnectionFixture {
        var holder: ConnectionFixture? = null
        val fixture = fixture(
            network = { app.naviamp.domain.network.NetworkMetering.Unmetered },
            connectFailure = connectFailure,
            offlineModeEnabled = { holder?.store?.state?.value?.shell?.cache?.settings?.offlineModeEnabled == true },
            onOfflineModeEntered = { entered += it },
            turnOffOfflineMode = { holder?.setOfflineMode(false) },
        ).also { holder = it }
        fixture.setOfflineMode(true)
        fixture.controller.restoreInitialConnection()
        fixture.controller.startRecovery(backgroundScope)
        runCurrent()
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.offline)
        assertTrue(fixture.port.connectRequests.isEmpty())
        return fixture
    }

    private fun ConnectionFixture.setOfflineMode(enabled: Boolean) = store.updateShell { shell ->
        shell.copy(cache = shell.cache.copy(settings = shell.cache.settings.copy(offlineModeEnabled = enabled)))
    }

    private val ConnectionFixture.offlineModeOn get() = store.state.value.shell.cache.settings.offlineModeEnabled

    @Test
    fun reconnectingWhileOfflineModeIsOnTurnsItOffSoTheSessionIsFullyOnline() = kotlinx.coroutines.test.runTest {
        val fixture = offlineModeSession()

        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        runCurrent()

        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.offline)
        assertFalse(fixture.offlineModeOn, "Connected with Offline Mode on, artwork and streaming stay blocked")
    }

    @Test
    fun aReconnectThatFailsKeepsOfflineModeOn() = kotlinx.coroutines.test.runTest {
        val fixture = offlineModeSession(connectFailure = IllegalStateException("Failed to connect to server"))

        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        runCurrent()

        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.offline)
        assertTrue(fixture.offlineModeOn)
    }

    @Test
    fun offlineModeTurnedOnDuringAConnectionTakesEffectWhenItFinishes() = kotlinx.coroutines.test.runTest {
        val entered = mutableListOf<String>()
        val fixture = offlineModeSession(entered = entered)
        fixture.setOfflineMode(false)
        val gate = CompletableDeferred<Unit>()
        fixture.port.connectGate = gate
        val connecting = launch {
            fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        }
        runCurrent()

        fixture.setOfflineMode(true)
        runCurrent()
        gate.complete(Unit)
        connecting.join()
        runCurrent()

        assertTrue(fixture.offlineModeOn, "The newer choice wins over the connection it interrupted")
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.offline)
        assertEquals(listOf("source-1"), entered)
    }

    @Test
    fun providerSessionRenewalPausesWhileOffline() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        var offline = true
        val lifecycle = NaviampCoreProviderSessionLifecycle(
            sessionPort = fixture.port,
            refreshIntervalMillis = 100L,
            paused = { offline },
        )
        val scheduled = launch { lifecycle.maintainWhileMounted() }
        advanceTimeBy(350L); runCurrent()
        assertEquals(0, fixture.port.refreshCalls, "Offline reaches no server, renewal included")
        offline = false
        advanceTimeBy(100L); runCurrent()
        assertEquals(1, fixture.port.refreshCalls)
        scheduled.cancelAndJoin()
    }

    @Test
    fun aReachableServerStillStartsStraightOnlineWithNoBackgroundRetries() = kotlinx.coroutines.test.runTest {
        var connected = 0
        val fixture = fixture(
            network = { app.naviamp.domain.network.NetworkMetering.Unmetered },
            onConnected = { connected++ },
            recoveryScope = backgroundScope,
        )
        fixture.controller.restoreInitialConnection()
        advanceTimeBy(30 * 60_000L); runCurrent()
        assertEquals(1, fixture.port.connectRequests.size)
        assertEquals(1, connected, "A normal start still restores the saved session")
        assertFalse(fixture.store.state.value.shell.connectionSettings.connection.offline)
    }

    @Test
    fun unreachableSavedSourceSwitchMakesTheSelectedOfflineSourceAuthoritative() =
        kotlinx.coroutines.test.runTest {
            val records = listOf(
                savedRecord(),
                savedRecord("source-2", "Studio Music", "https://studio.example"),
            )
            val transitions = mutableListOf<Pair<String?, String>>()
            var offlineSourceId: String? = null
            val fixture = fixture(
                connectFailure = IllegalStateException("Failed to connect to server"),
                savedRecords = records,
                onSourceChanging = { previous, next -> transitions += previous to next },
                onOfflineRestored = { offlineSourceId = it },
            )

            fixture.controller.execute(
                NaviampCoreCommand.Connection.ConnectSaved(
                    NaviampSavedConnectionUi(
                        id = "source-2",
                        displayName = "Studio Music",
                        serverUrl = "https://studio.example",
                        username = "demo",
                    ),
                ),
            )

            val settings = fixture.store.state.value.shell.connectionSettings
            assertEquals("source-2", settings.currentSourceId)
            assertEquals(listOf(false, true), settings.connection.savedConnections.map { it.current })
            assertEquals(listOf<Pair<String?, String>>("source-1" to "source-2"), transitions)
            assertEquals("source-2", offlineSourceId)
            assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Offline, settings.connection.status)
        }

    @Test
    fun authenticationFailureDoesNotEnterOfflineMode() = kotlinx.coroutines.test.runTest {
        var offlineRestorations = 0
        val fixture = fixture(
            connectFailure = IllegalStateException("HTTP 401"),
            onOfflineRestored = { offlineRestorations += 1 },
        )

        fixture.controller.restoreInitialConnection()

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertFalse(connection.connected)
        assertTrue(connection.statusIsError)
        assertEquals(0, offlineRestorations)
    }

    @Test
    fun failuresBecomeCommonConnectionStateInsteadOfHostMessages() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(connectFailure = IllegalStateException("Server unavailable"))
        fixture.controller.dispatch(
            NaviampCoreCommand.Connection.ChangeForm(
                ConnectionFormState(serverUrl = "https://music.example", username = "demo", password = "secret"),
            ),
        )

        fixture.controller.execute(NaviampCoreCommand.Connection.Connect)

        val state = fixture.store.state.value.shell.connectionSettings.connection
        assertFalse(state.connected)
        assertFalse(state.isConnecting)
        assertTrue(state.statusIsError)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Failed(app.naviamp.domain.source.ConnectionFailure.ProviderMessage("Server unavailable")), state.status)
    }

    @Test
    fun validatesNewConnectionsBeforeInvokingAHostAndRetainsEditIdentityForCredentialReuse() =
        kotlinx.coroutines.test.runTest {
            val fixture = fixture()

            fixture.controller.execute(NaviampCoreCommand.Connection.Connect)

            assertTrue(fixture.port.connectRequests.isEmpty())
            assertEquals(
                app.naviamp.domain.source.NaviampConnectionStatus.Key("connection_server_url_username_required"),
                fixture.store.state.value.shell.connectionSettings.connection.status,
            )
            assertTrue(fixture.store.state.value.shell.connectionSettings.connection.statusIsError)

            val saved = savedConnectionUi()
            fixture.controller.execute(NaviampCoreCommand.Connection.Edit(saved))
            fixture.controller.execute(NaviampCoreCommand.Connection.Connect)

            assertEquals(
                NaviampCoreConnectionRequest.Form(
                    ConnectionFormState(serverUrl = "https://edited.example", username = "demo"),
                    savedConnectionId = "source-1",
                ),
                fixture.port.connectRequests.single().first,
            )
        }

    @Test
    fun importedConnectionsReconnectTheImportedProfileInsteadOfAddingADuplicate() =
        kotlinx.coroutines.test.runTest {
            val fixture = fixture()
            val imported = ConnectionFormState(serverUrl = "https://imported.example", username = "demo")

            fixture.controller.editImportedConnection("source-1", imported)
            val editing = fixture.store.state.value.shell.connectionSettings.connection
            assertTrue(editing.editingConnection)
            assertTrue(editing.editingSavedConnection, "Import must offer Reconnect for the imported profile")
            assertFalse(editing.saveWithoutReconnect)
            assertEquals(imported, editing.form)

            fixture.controller.execute(NaviampCoreCommand.Connection.Connect)
            assertEquals(
                NaviampCoreConnectionRequest.Form(imported, savedConnectionId = "source-1"),
                fixture.port.connectRequests.single().first,
            )
        }

    @Test
    fun editAndDeleteFlowsAreCoreTransactions() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        val saved = savedConnectionUi()

        fixture.controller.execute(NaviampCoreCommand.Connection.Edit(saved))
        val editing = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(editing.editingConnection)
        assertTrue(editing.editingSavedConnection)
        assertEquals("https://edited.example", editing.form.serverUrl)

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(saved))
        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertEquals(emptyList<NaviampSavedConnectionUi>(), connection.savedConnections)
        assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.Deleted("Home Music"), connection.status)
    }

    @Test
    fun databaseResetDropsTheLiveSessionAndPublishesAnEmptyDisconnectedInventory() =
        kotlinx.coroutines.test.runTest {
            val fixture = fixture()

            fixture.controller.resetAfterDatabaseClear()

            val settings = fixture.store.state.value.shell.connectionSettings
            assertTrue(fixture.port.activeSessionCleared)
            assertEquals(null, settings.currentSourceId)
            assertTrue(settings.connection.savedConnections.isEmpty())
            assertFalse(settings.connection.connected)
            assertEquals(app.naviamp.domain.source.NaviampConnectionStatus.DatabaseReset, settings.connection.status)
        }

    @Test
    fun musicFolderFailuresRemainVisibleWhileCoreKeepsTheConnectionEditable() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(musicFoldersLoadFailed = true)

        fixture.controller.execute(NaviampCoreCommand.Connection.Edit(savedConnectionUi()))

        val connection = fixture.store.state.value.shell.connectionSettings.connection
        assertTrue(connection.editingConnection)
        assertEquals(emptyList(), connection.availableMusicFolders)
        assertEquals(
            true,
            connection.musicFoldersLoadFailed,
        )
    }

    @Test
    fun provisioningPasswordValidationKeepsPlaybackAndUsesTheExistingSource() = kotlinx.coroutines.test.runTest {
        val changed = mutableListOf<String>()
        val fixture = fixture(onSourceChanging = { _, id -> changed += id })
        assertTrue(fixture.controller.updateProvisioningCredential("source-1", "replacement"))
        val (request, plan) = fixture.port.connectRequests.single()
        val form = request as NaviampCoreConnectionRequest.Form
        assertEquals("source-1", form.savedConnectionId)
        assertEquals("replacement", form.form.password)
        assertFalse(plan.clearExistingPlayback)
        assertFalse(plan.clearProviderData)
        assertTrue(changed.isEmpty())
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.connected)
        assertEquals("", fixture.store.state.value.shell.connectionSettings.connection.form.password)
    }

    @Test
    fun provisioningPasswordValidationDoesNotRestoreTheSavedPlaybackSession() = kotlinx.coroutines.test.runTest {
        var playbackRestores = 0
        var backgroundRefreshes = 0
        var homeRequests = 0
        val fixture = fixture(onConnected = { playbackRestores++ }, onReconnected = { backgroundRefreshes++ },
            onUserConnected = { homeRequests++ })
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        playbackRestores = 0
        homeRequests = 0

        assertTrue(fixture.controller.updateProvisioningCredential("source-1", "replacement"))

        assertEquals(0, playbackRestores, "Validation keeps the live queue and playback")
        assertEquals(1, backgroundRefreshes)
        assertEquals(0, homeRequests, "Validation leaves the user on their page")
    }

    @Test
    fun invalidOrCancelledProvisioningPasswordRestoresConnectionState() = kotlinx.coroutines.test.runTest {
        for (failure in listOf(IllegalArgumentException("invalid password"), kotlinx.coroutines.CancellationException())) {
            val fixture = fixture(connectFailure = failure)
            val before = fixture.store.state.value.shell.connectionSettings
            try {
                assertFalse(fixture.controller.updateProvisioningCredential("source-1", "replacement"))
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                assertTrue(failure is kotlinx.coroutines.CancellationException)
            }
            assertEquals(before, fixture.store.state.value.shell.connectionSettings)
        }
    }

    @Test
    fun offlineModeLeavesTheSavedCredentialUncheckedWithoutContactingTheServer() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(offlineModeEnabled = { true })
        assertEquals(NaviampCoreCredentialCheck.Unknown,
            fixture.controller.checkSavedProvisioningCredential("source-1", "saved"))
        assertTrue(fixture.port.connectRequests.isEmpty())
    }

    @Test
    fun provisioningPasswordCannotChangeAnotherSourceOrSubmitBlankCredentials() = kotlinx.coroutines.test.runTest {
        val fixture = fixture()
        assertFalse(fixture.controller.updateProvisioningCredential("other-source", "replacement"))
        assertFalse(fixture.controller.updateProvisioningCredential("source-1", "  "))
        assertTrue(fixture.port.connectRequests.isEmpty())
    }

    @Test
    fun librarySourcePickerPublishesNamedChoicesAndDropsStaleIds() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(
            selectedMusicFolderIds = listOf("2", "stale-id"),
            availableMusicFolders = listOf(
                ConnectionFormMusicFolder("1", "Music"),
                ConnectionFormMusicFolder("2", "Classical"),
            ),
        )

        fixture.controller.execute(NaviampCoreCommand.Library.OpenSources)

        val picker = fixture.store.state.value.shell.library.sourcePicker
        assertTrue(picker.visible)
        assertEquals(listOf("Music", "Classical"), picker.libraries.map { it.name })
        assertEquals(listOf("2"), picker.selectedIds)
        assertFalse(picker.loading)
    }

    @Test
    fun savingLibrarySourcesReconnectsSilentlyAndRefreshesTheCurrentSource() = kotlinx.coroutines.test.runTest {
        val transitions = mutableListOf<Pair<String?, String>>()
        var connectedNotifications = 0
        val fixture = fixture(
            selectedMusicFolderIds = listOf("1"),
            availableMusicFolders = listOf(
                ConnectionFormMusicFolder("1", "Music"),
                ConnectionFormMusicFolder("2", "Classical"),
            ),
            onSourceChanging = { previous, next -> transitions += previous to next },
            onConnected = { connectedNotifications += 1 },
        )
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        transitions.clear()
        connectedNotifications = 0
        fixture.controller.execute(NaviampCoreCommand.Library.OpenSources)
        fixture.controller.dispatch(NaviampCoreCommand.Library.ToggleSource("2"))

        fixture.controller.execute(NaviampCoreCommand.Library.SaveSources)

        val (request, plan) = fixture.port.connectRequests.single()
        assertEquals(emptyList(), (request as NaviampCoreConnectionRequest.Form).form.selectedMusicFolderIds)
        assertEquals("source-1", request.savedConnectionId)
        assertTrue(plan.restoreSavedSession)
        assertEquals(listOf<Pair<String?, String>>("source-1" to "source-1"), transitions)
        assertEquals(1, connectedNotifications)
        assertFalse(fixture.store.state.value.shell.library.sourcePicker.visible)
    }

    @Test
    fun aConnectionWithoutALibraryChoiceTicksAllAndCanBeNarrowedAndWidened() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(
            availableMusicFolders = listOf(ConnectionFormMusicFolder("1", "Downloads"), ConnectionFormMusicFolder("2", "Music")),
        )
        suspend fun savedAfter(vararg toggled: String): List<String> {
            fixture.port.connectRequests.clear()
            fixture.controller.execute(NaviampCoreCommand.Library.OpenSources)
            assertEquals(listOf("1", "2"), fixture.store.state.value.shell.library.sourcePicker.selectedIds)
            toggled.forEach { fixture.controller.dispatch(NaviampCoreCommand.Library.ToggleSource(it)) }
            fixture.controller.execute(NaviampCoreCommand.Library.SaveSources)
            return (fixture.port.connectRequests.single().first as NaviampCoreConnectionRequest.Form).form.selectedMusicFolderIds
        }

        assertEquals(emptyList(), savedAfter())
        assertEquals(listOf("2"), savedAfter("1"))
        assertEquals(emptyList(), savedAfter("1", "1"))
    }

    @Test
    fun aProviderThatRequiresALibraryChoiceSavesEveryTickedLibrary() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(
            selectedMusicFolderIds = listOf("1"),
            availableMusicFolders = listOf(ConnectionFormMusicFolder("1", "Collection"), ConnectionFormMusicFolder("2", "Other")),
        )
        fixture.port.requiresMusicFolderSelection = true
        fixture.controller.execute(NaviampCoreCommand.Library.OpenSources)
        fixture.controller.dispatch(NaviampCoreCommand.Library.ToggleSource("2"))

        fixture.controller.execute(NaviampCoreCommand.Library.SaveSources)

        val request = fixture.port.connectRequests.single().first as NaviampCoreConnectionRequest.Form
        assertEquals(listOf("1", "2"), request.form.selectedMusicFolderIds)
    }

    /** With the same libraries, storage refuses it as a duplicate instead of hiding the saved account behind a new one. */
    @Test
    fun addingASavedAccountAgainAsksForItsSavedLibraries() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(savedRecords = listOf(savedRecord().copy(selectedMusicFolderIds = listOf("1"))))
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        for ((server, expected) in listOf("https://music.example" to listOf("1"), "https://new.example" to emptyList())) {
            fixture.port.connectRequests.clear()
            fixture.controller.dispatch(NaviampCoreCommand.Connection.AddAccount)
            fixture.controller.dispatch(NaviampCoreCommand.Connection.ChangeForm(
                ConnectionFormState(serverUrl = server, username = "demo", password = "secret")))

            fixture.controller.execute(NaviampCoreCommand.Connection.Connect)

            val request = fixture.port.connectRequests.single().first as NaviampCoreConnectionRequest.Form
            assertEquals(null, request.savedConnectionId)
            assertEquals(expected, request.form.selectedMusicFolderIds, server)
        }
    }

    @Test
    fun savedConnectionsSayWhetherTheyUseAllLibraries() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(savedRecords = listOf(savedRecord(),
            savedRecord(id = "source-2", serverUrl = "https://other.example").copy(selectedMusicFolderIds = listOf("1"))))
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))

        assertEquals(mapOf("source-1" to true, "source-2" to false),
            fixture.store.state.value.shell.connectionSettings.connection.savedConnections.associate { it.id to it.allLibrariesSelected })
    }

    @Test
    fun savingLibrarySourcesOfAServerBeingDeletedDoesNotKeepSaving() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(selectedMusicFolderIds = listOf("music"),
            availableMusicFolders = listOf(ConnectionFormMusicFolder("music", "Music")))
        fixture.controller.execute(NaviampCoreCommand.Library.OpenSources)
        fixture.port.deleteFailure = IllegalStateException("disk full")
        fixture.port.onDelete = { fixture.controller.execute(NaviampCoreCommand.Library.SaveSources) }

        fixture.controller.execute(NaviampCoreCommand.Connection.Delete(savedConnectionUi()))

        assertEquals(0, fixture.port.connectRequests.size)
        assertFalse(fixture.store.state.value.shell.library.sourcePicker.saving)
    }

    @Test
    fun cancellingLibrarySourcesDoesNotReconnect() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(availableMusicFolders = listOf(ConnectionFormMusicFolder("1", "Music")))
        fixture.controller.execute(NaviampCoreCommand.Library.OpenSources)

        fixture.controller.dispatch(NaviampCoreCommand.Library.CancelSources)

        assertFalse(fixture.store.state.value.shell.library.sourcePicker.visible)
        assertTrue(fixture.port.connectRequests.isEmpty())
    }

    @Test
    fun librarySourcePickerExplainsUnavailableAndEmptyStates() = kotlinx.coroutines.test.runTest {
        val disconnected = fixture(hasSavedConnection = false, currentSourceId = null)
        disconnected.controller.execute(NaviampCoreCommand.Library.OpenSources)
        assertEquals(
            NaviampLibrarySourcePickerError.ConnectionRequired,
            disconnected.store.state.value.shell.library.sourcePicker.errorKind,
        )

        val unsupported = fixture(availableMusicFolders = emptyList())
        unsupported.controller.execute(NaviampCoreCommand.Library.OpenSources)
        val picker = unsupported.store.state.value.shell.library.sourcePicker
        assertTrue(picker.visible)
        assertTrue(picker.libraries.isEmpty())
        assertEquals(null, picker.errorKind)
    }

    @Test
    fun librarySourcePickerKeepsTheOnlyAvailableLibrarySelected() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(availableMusicFolders = listOf(ConnectionFormMusicFolder("1", "Music")))
        fixture.controller.execute(NaviampCoreCommand.Library.OpenSources)

        fixture.controller.dispatch(NaviampCoreCommand.Library.ToggleSource("1"))
        fixture.controller.dispatch(NaviampCoreCommand.Library.ToggleSource("unknown"))

        assertEquals(listOf("1"), fixture.store.state.value.shell.library.sourcePicker.selectedIds)
    }

    @Test
    fun failedLibrarySourceSaveKeepsTheConnectedSessionAndPickerOpen() = kotlinx.coroutines.test.runTest {
        val fixture = fixture(availableMusicFolders = listOf(ConnectionFormMusicFolder("1", "Music")))
        fixture.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        fixture.port.connectRequests.clear()
        fixture.controller.execute(NaviampCoreCommand.Library.OpenSources)
        fixture.port.connectFailure = IllegalStateException("provider rejected selection")

        fixture.controller.execute(NaviampCoreCommand.Library.SaveSources)

        val picker = fixture.store.state.value.shell.library.sourcePicker
        assertTrue(picker.visible)
        assertFalse(picker.saving)
        assertEquals(NaviampLibrarySourcePickerError.SaveFailed, picker.errorKind)
        assertTrue(fixture.store.state.value.shell.connectionSettings.connection.connected)
        assertEquals("source-1", fixture.store.state.value.shell.connectionSettings.currentSourceId)
    }

    @Test fun inPlaceSelectionUsesStoredCredentialsAndPreservesPhoneEditorAndAccountState() = kotlinx.coroutines.test.runTest {
        val callbacks = mutableListOf<Pair<String, Boolean>>()
        var home = 0
        val f = fixture(savedRecords = listOf(savedRecord(), savedRecord(id = "source-2")),
            onUserConnected = { home++ }, onSavedSourceSelected = { id, changed -> callbacks += id to changed })
        f.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        f.controller.execute(NaviampCoreCommand.Connection.EditCurrent)
        f.controller.dispatch(NaviampCoreCommand.Connection.OpenAccounts)
        val before = f.store.state.value.shell.connectionSettings
        home = 0; f.port.connectRequests.clear()
        assertEquals(NaviampCoreCommandResult.SavedSourceSelected(true), f.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-2")))
        val after = f.store.state.value.shell.connectionSettings
        assertEquals("source-2", after.currentSourceId)
        assertEquals(before.connection.form, after.connection.form)
        assertEquals(before.connection.editingConnection, after.connection.editingConnection)
        assertEquals(before.accountSwitcher, after.accountSwitcher)
        assertEquals(0, home); assertEquals(listOf("source-2" to true), callbacks)
        assertEquals(NaviampCoreConnectionRequest.Saved("source-2"), f.port.connectRequests.single().first)
        assertFalse(f.port.connectRequests.single().second.clearProviderData)
    }
    @Test fun failedInPlaceSelectionKeepsCurrentSessionAndDoesNotOpenPhoneFailureUi() = kotlinx.coroutines.test.runTest {
        var changes = 0
        val f = fixture(savedRecords = listOf(savedRecord(), savedRecord(id = "source-2")), onSourceChanging = { _, _ -> changes++ })
        f.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        val before = f.store.state.value.shell.connectionSettings
        changes = 0; f.port.connectFailure = IllegalStateException("expired credential")
        assertEquals(NaviampCoreCommandResult.SavedSourceSelected(false), f.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-2")))
        assertEquals(before, f.store.state.value.shell.connectionSettings)
        assertEquals("source-1", f.port.inventory.currentSourceId); assertEquals(0, changes)
    }
    @Test fun inPlaceSelectionRejectsMissingBusyAndStaleRecoveryAndKeepsCurrentSelectionIdempotent() = kotlinx.coroutines.test.runTest {
        val f = fixture(savedRecords = listOf(savedRecord(), savedRecord(id = "source-2")))
        f.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi())); f.port.connectRequests.clear()
        assertEquals(NaviampCoreCommandResult.SavedSourceSelected(true), f.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-1")))
        for (request in listOf(NaviampCoreCommand.Connection.SelectSavedSource("missing"), NaviampCoreCommand.Connection.SelectSavedSource("source-2", reconnect = true)))
            assertEquals(NaviampCoreCommandResult.SavedSourceSelected(false), f.controller.execute(request))
        assertTrue(f.port.connectRequests.isEmpty())
        f.store.updateShell { it.copy(connect = it.connect.copy(remotePlaybackAuthorityActive = true)) }
        assertEquals(NaviampCoreCommandResult.SavedSourceSelected(false), f.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-2")))
        assertTrue(f.port.connectRequests.isEmpty())
    }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun cancelledInPlaceSelectionRestoresConnectionAndDoesNotSelectTarget() = kotlinx.coroutines.test.runTest {
        val f = fixture(savedRecords = listOf(savedRecord(), savedRecord(id = "source-2")))
        f.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        val before = f.store.state.value.shell.connectionSettings
        f.port.connectGate = CompletableDeferred()
        val job = launch { f.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-2")) }
        runCurrent()
        assertEquals(NaviampCoreCommandResult.SavedSourceSelected(false), f.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-1", reconnect = true)))
        job.cancel(); job.join()
        assertEquals(before, f.store.state.value.shell.connectionSettings)
        assertEquals("source-1", f.port.inventory.currentSourceId)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun inPlaceSelectionTimeoutRestoresThePreviousSession() = kotlinx.coroutines.test.runTest {
        val f = fixture(savedRecords = listOf(savedRecord(), savedRecord(id = "source-2")))
        f.controller.execute(NaviampCoreCommand.Connection.ConnectSaved(savedConnectionUi()))
        val before = f.store.state.value.shell.connectionSettings
        f.port.connectGate = CompletableDeferred()
        var result: NaviampCoreCommandResult? = null
        val job = launch { result = f.controller.execute(NaviampCoreCommand.Connection.SelectSavedSource("source-2")) }
        runCurrent(); testScheduler.advanceTimeBy(30_001); runCurrent(); job.join()
        assertEquals(NaviampCoreCommandResult.SavedSourceSelected(false), result)
        assertEquals(before, f.store.state.value.shell.connectionSettings)
        assertEquals("source-1", f.port.inventory.currentSourceId)
    }

    private fun fixture(
        connectFailure: Throwable? = null,
        musicFoldersLoadFailed: Boolean = false,
        onConnected: (String) -> Unit = {},
        onSavedSourceSelected: (String, Boolean) -> Unit = { id, _ -> onConnected(id) },
        onCompanionChanged: (String) -> Unit = {},
        onUserConnected: (String) -> Unit = {},
        onOfflineRestored: (String) -> Unit = {},
        onSourceChanging: (String?, String) -> Unit = { _, _ -> },
        currentSourceId: String? = "source-1",
        hasSavedConnection: Boolean = true,
        savedRecords: List<NaviampCoreSavedConnectionRecord> = listOf(savedRecord()),
        selectedMusicFolderIds: List<String> = emptyList(),
        availableMusicFolders: List<ConnectionFormMusicFolder> = emptyList(),
        certificateFiles: NaviampCoreCertificateFilePort? = null,
        network: () -> app.naviamp.domain.network.NetworkMetering? = { null },
        offlineModeEnabled: () -> Boolean = { false },
        onReconnected: (String) -> Unit = {},
        recoveryScope: kotlinx.coroutines.CoroutineScope? = null,
        onOfflineModeEntered: (String) -> Unit = {},
        turnOffOfflineMode: () -> Unit = {},
        stopServerPlayback: (Set<String>) -> Unit = {},
        stopServerDownloads: suspend (Set<String>) -> Unit = {},
        onServerDeletionFinished: (Set<String>, Boolean) -> Unit = { _, _ -> },
    ): ConnectionFixture {
        val inventory = NaviampCoreConnectionInventory(
            connections = savedRecords.takeIf { hasSavedConnection }.orEmpty(),
            currentSourceId = currentSourceId?.takeIf { hasSavedConnection },
        )
        val port = FakeProviderSessionPort(
            inventory,
            connectFailure,
            musicFoldersLoadFailed,
            selectedMusicFolderIds,
            availableMusicFolders,
        )
        val store = NaviampCoreStateStore()
        return ConnectionFixture(
            store = store,
            port = port,
            controller = NaviampCoreConnectionController(
                connection = NaviampConnectionController(),
                stateStore = store,
                sessionPort = port,
                initialInventory = inventory,
                onSourceChanging = onSourceChanging,
                onConnected = onConnected,
                onSavedSourceSelected = onSavedSourceSelected,
                onCompanionChanged = onCompanionChanged,
                onUserConnected = onUserConnected,
                onOfflineRestored = onOfflineRestored,
                certificateFiles = certificateFiles,
                networkMetering = app.naviamp.domain.network.NetworkMeteringSource {
                    network() ?: app.naviamp.domain.network.NetworkMetering.Unknown
                }.takeIf { network() != null },
                offlineModeEnabled = offlineModeEnabled,
                onReconnected = onReconnected,
                onOfflineModeEntered = onOfflineModeEntered,
                turnOffOfflineMode = turnOffOfflineMode,
                recoveryScope = recoveryScope,
                stopServerPlayback = stopServerPlayback,
                stopServerDownloads = stopServerDownloads,
                onServerDeletionFinished = onServerDeletionFinished,
            ),
        )
    }

    private fun savedRecord(
        id: String = "source-1",
        displayName: String = "Home Music",
        serverUrl: String = "https://music.example",
    ) = NaviampCoreSavedConnectionRecord(
        id = id,
        displayName = displayName,
        serverUrl = serverUrl,
        username = "demo",
    )

    private fun savedConnectionUi() = NaviampSavedConnectionUi(
        id = "source-1",
        displayName = "Home Music",
        serverUrl = "https://music.example",
        username = "demo",
    )
}

private data class ConnectionFixture(
    val store: NaviampCoreStateStore,
    val port: FakeProviderSessionPort,
    val controller: NaviampCoreConnectionController,
)

private class FakeProviderSessionPort(
    initialInventory: NaviampCoreConnectionInventory,
    var connectFailure: Throwable?,
    private val musicFoldersLoadFailed: Boolean,
    private val selectedMusicFolderIds: List<String>,
    private val availableMusicFolders: List<ConnectionFormMusicFolder>,
) : NaviampCoreProviderSessionPort {
    override fun initialInventory() = inventory
    var inventory = initialInventory
    var editableCompanion: app.naviamp.domain.source.AurralCompanion? = null
    var companionSaveFailure: Throwable? = null
    val savedCompanions = mutableListOf<Pair<String, app.naviamp.domain.source.AurralCompanion>>()
    override suspend fun saveAurralCompanion(sourceId: String, companion: app.naviamp.domain.source.AurralCompanion) {
        companionSaveFailure?.let { throw it }
        savedCompanions += sourceId to companion
    }
    var companionVerification = app.naviamp.domain.provider.ProviderDiscoveryStatus.Ready
    var verificationGate: CompletableDeferred<Unit>? = null
    val verifiedCompanions = mutableListOf<app.naviamp.domain.source.AurralCompanion>()
    override suspend fun verifyAurralCompanion(companion: app.naviamp.domain.source.AurralCompanion): app.naviamp.domain.provider.ProviderDiscoveryStatus {
        verifiedCompanions += companion
        verificationGate?.await()
        return companionVerification
    }
    var refreshCalls = 0
    var activeSessionCleared = false
    var connectGate: CompletableDeferred<Unit>? = null
    /** False for a provider that turns a cancelled request into an ordinary failure. */
    var reportsCancellation = true
    /** Keeps a cancelled request busy until it completes. */
    var cancelledConnectEnds: CompletableDeferred<Unit>? = null
    val connectRequests = mutableListOf<Pair<NaviampCoreConnectionRequest, NaviampConnectionAttemptPlan>>()

    override suspend fun connect(
        request: NaviampCoreConnectionRequest,
        plan: NaviampConnectionAttemptPlan,
    ): NaviampCoreConnectedSession {
        connectRequests += request to plan
        try {
            connectGate?.await()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            cancelledConnectEnds?.let { ends -> kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { ends.await() } }
            if (reportsCancellation) throw cancelled
        }
        connectFailure?.let { throw it }
        val sourceId = (request as? NaviampCoreConnectionRequest.Saved)?.id
            ?: (request as? NaviampCoreConnectionRequest.Form)?.savedConnectionId
            ?: "source-1"
        val saved = inventory.connections.firstOrNull { it.id == sourceId }
        val requestedSelection = (request as? NaviampCoreConnectionRequest.Form)?.form?.selectedMusicFolderIds
        inventory = inventory.copy(
            currentSourceId = sourceId,
            connections = inventory.connections.map { saved ->
                if (saved.id == sourceId && requestedSelection != null) {
                    saved.copy(selectedMusicFolderIds = requestedSelection)
                } else saved
            },
        )
        return NaviampCoreConnectedSession(
            sourceId = sourceId,
            displayName = saved?.displayName ?: "Home Music",
            serverVersion = "1.2.3",
            inventory = inventory,
        )
    }

    override suspend fun editableConnection(id: String) = NaviampCoreEditableConnection(
        form = ConnectionFormState(
            aurralCompanion = editableCompanion,
            serverUrl = "https://edited.example",
            username = "demo",
            selectedMusicFolderIds = selectedMusicFolderIds,
        ),
        availableMusicFolders = availableMusicFolders,
        musicFoldersLoadFailed = musicFoldersLoadFailed,
        requiresMusicFolderSelection = requiresMusicFolderSelection,
    )

    var requiresMusicFolderSelection = false

    /** The server under its other music folder selections; the list of saved connections shows one of them. */
    var otherFolderSelections = emptySet<String>()
    var deleteFailure: Throwable? = null
    var onDelete: suspend () -> Unit = {}
    /** Runs while a summary is being read. */
    var summaryRead: suspend (String) -> Unit = {}
    override suspend fun serverDataSummary(id: String): app.naviamp.domain.cache.ServerDataSummary? {
        val summary = app.naviamp.domain.cache.ServerDataSummary(12, 5_000, 2)
            .takeIf { inventory.connections.any { it.id == id } }
        summaryRead(id)
        return summary
    }
    var certificatePaths = emptySet<String>()
    override fun certificatePathsOnlyOfServer(id: String): Set<String> = certificatePaths
    override fun sourceIdsOfServer(id: String): Set<String> =
        (otherFolderSelections + id).takeIf { ids -> inventory.connections.any { it.id in ids } }.orEmpty()

    override suspend fun deleteConnection(id: String): NaviampCoreConnectionInventory {
        val deleted = sourceIdsOfServer(id)
        check(deleted.isNotEmpty()) { "Saved connection is no longer available." }
        onDelete()
        deleteFailure?.let { throw it }
        inventory = NaviampCoreConnectionInventory(
            connections = inventory.connections.filterNot { it.id in deleted },
            currentSourceId = inventory.currentSourceId?.takeUnless { it in deleted },
        )
        return inventory
    }

    override suspend fun refreshActiveSession(): Boolean {
        refreshCalls += 1
        return true
    }
    override suspend fun smartPlaylistProvider(password: String?) = null
    override suspend fun persistActiveSession() = Unit
    var onClearActiveSession: suspend () -> Unit = {}
    override suspend fun clearActiveSession() {
        activeSessionCleared = true
        onClearActiveSession()
    }
}
