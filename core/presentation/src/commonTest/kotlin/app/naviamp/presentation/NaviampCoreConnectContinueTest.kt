package app.naviamp.presentation

import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.ui.NaviampCastPickerProblemUi
import app.naviamp.ui.NaviampCastPickerTargetUi
import app.naviamp.ui.NaviampCastPickerUi
import app.naviamp.ui.NaviampConnectPeerPresenceUi
import app.naviamp.ui.NaviampConnectSettingsUi
import app.naviamp.ui.NaviampConnectTrustedDeviceUi
import app.naviamp.ui.NaviampConnectUiRole
import app.naviamp.ui.NaviampPlaybackOutputKind
import app.naviamp.ui.NaviampSavedConnectionUi
import kotlinx.coroutines.test.*
import kotlin.test.*

/** The shared "Play on" picker's Continue between two complete Core peers (#716). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NaviampCoreConnectContinueTest {
    private val tracks = (0..3).map { index ->
        Track(id = TrackId("song-$index"), title = "Song $index", artistName = "Artist", albumTitle = "Album",
            durationSeconds = 240, coverArtId = null, audioInfo = null, replayGain = null)
    }

    private class Peers(val phone: NaviampCore, val tv: NaviampCore, val phoneEffects: FakeCorePlaybackEffects)

    private fun TestScope.peers(tvSignedIn: Boolean = true): Peers {
        val network = ConnectTestNetwork()
        val phoneEffects = FakeCorePlaybackEffects()
        val tvEffects = object : NaviampCorePlaybackEffectPort by FakeCorePlaybackEffects() {
            override fun startOrRestore() = true
        }
        val phone = connectPeer("phone", "tv", network, ConnectTestSource(configured = true),
            playbackEffects = phoneEffects, provider = FakeCoreMediaProvider())
        val tv = if (tvSignedIn) {
            connectPeer("tv", "phone", network, ConnectTestSource(configured = true), playbackEffects = tvEffects,
                provider = FakeCoreMediaProvider(additionalLibraryTracks = tracks))
        } else {
            connectPeer("tv", "phone", network, ConnectTestSource(configured = false), playbackEffects = tvEffects)
        }
        connectToTheSameSource(phone)
        if (tvSignedIn) connectToTheSameSource(tv)
        return Peers(phone, tv, phoneEffects)
    }

    private fun NaviampCore.playIndexTwoAt61Seconds() = updateLivePlayback {
        it.copy(currentTrack = tracks[2], queue = PlaybackQueue(tracks, 2),
            progress = PlaybackProgress(61.0, 240.0), playbackState = PlaybackState.Playing)
    }

    private fun NaviampCore.tvRow() = outputPickerState.value.rows.single { it.kind == NaviampPlaybackOutputKind.Connect }

    @Test
    fun continueOnMovesTheQueueAndPositionToTheTv() = runTest {
        val peers = peers()
        val phone = peers.phone
        val tv = peers.tv
        try {
            runCurrent()
            phone.playIndexTwoAt61Seconds()
            runCurrent()
            phone.showCastPicker()
            runCurrent()
            phone.outputPicker.select(phone.tvRow())
            phone.outputPicker.confirmContinue()
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()

            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            val tvPlaying = assertNotNull(tv.state.value.shell.nowPlaying)
            assertEquals("Song 2", tvPlaying.title)
            assertEquals(2, tvPlaying.queueCurrentIndex ?: tvPlaying.queueSnapshot?.currentIndex)
            assertTrue((tv.playbackProgress.value.positionSeconds ?: 0.0) >= 61.0, "The TV resumes at the phone's position")
            assertTrue(phone.state.value.shell.connect.remotePlaying, "The TV keeps playing")
            assertEquals(1, peers.phoneEffects.pauseCount, "The phone stops its own audio once the TV has the queue")
            assertFalse(phone.outputPickerState.value.visible)
            assertTrue(phone.state.value.shell.connect.trustedDevices.single().lastUsed)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun continueOnARestoredQueueThatNeverPlayedMovesItPaused() = runTest {
        val peers = peers()
        val phone = peers.phone
        val tv = peers.tv
        try {
            runCurrent()
            // Right after launch: the saved queue is restored but has not been played.
            phone.updateLivePlayback {
                it.copy(currentTrack = tracks[2], queue = PlaybackQueue(tracks, 2),
                    progress = PlaybackProgress(61.0, 240.0), playbackState = PlaybackState.Idle)
            }
            runCurrent()
            phone.showCastPicker()
            runCurrent()
            phone.outputPicker.select(phone.tvRow())
            runCurrent()
            assertEquals("trusted-tv", phone.outputPickerState.value.continueTarget?.id, "A restored queue can continue")
            phone.outputPicker.confirmContinue()
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()

            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            assertEquals("Song 2", tv.state.value.shell.nowPlaying?.title, "The queue moves to the TV")
            assertTrue((tv.playbackProgress.value.positionSeconds ?: 0.0) >= 61.0, "The TV holds the phone's position")
            assertNotEquals(true, tv.state.value.shell.nowPlaying?.isPlaying, "Nothing starts playing")
            assertFalse(phone.state.value.shell.connect.remotePlaying)
        } finally { phone.close(); tv.close(); runCurrent() }
    }

    @Test
    fun tappingAnAvailableDeviceWhilePlayingAsksToContinue() = runTest {
        val peers = peers()
        val phone = peers.phone
        try {
            runCurrent()
            phone.playIndexTwoAt61Seconds()
            runCurrent()
            phone.showCastPicker()
            runCurrent()
            val picker = phone.outputPickerState.value
            assertTrue(picker.visible)
            assertEquals(listOf(NaviampPlaybackOutputKind.Local, NaviampPlaybackOutputKind.Connect),
                picker.rows.map { it.kind })

            phone.outputPicker.select(phone.tvRow())
            runCurrent()

            assertEquals("trusted-tv", phone.outputPickerState.value.continueTarget?.id)
            assertTrue(phone.outputPickerState.value.visible)
            assertNull(phone.state.value.shell.connect.connectedTargetName, "Nothing connects until Continue is confirmed")
            assertNull(phone.state.value.shell.connect.selectedPlaybackDeviceId)
            assertEquals(0, peers.phoneEffects.pauseCount)
            assertTrue(tracks.none { it.title == peers.tv.state.value.shell.nowPlaying?.title })

            phone.outputPicker.cancelContinue()
            runCurrent()
            assertNull(phone.outputPickerState.value.continueTarget)
            assertNull(phone.state.value.shell.connect.connectedTargetName)
        } finally { phone.close(); peers.tv.close(); runCurrent() }
    }

    @Test
    fun tappingADeviceWhileIdleJustSelectsIt() = runTest {
        val peers = peers()
        val phone = peers.phone
        try {
            runCurrent()
            phone.showCastPicker()
            runCurrent()
            phone.outputPicker.select(phone.tvRow())
            runCurrent()

            assertFalse(phone.outputPickerState.value.visible)
            assertNull(phone.outputPickerState.value.continueTarget)
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            assertEquals("trusted-tv", phone.state.value.shell.connect.selectedPlaybackDeviceId)
            assertTrue(phone.state.value.shell.connect.trustedDevices.single().lastUsed)
            assertNull(peers.tv.state.value.shell.nowPlaying?.queueSnapshot?.current, "Nothing is sent to the TV")
            assertEquals(0, peers.phoneEffects.pauseCount)
            assertTrue(tracks.none { it.title == peers.tv.state.value.shell.nowPlaying?.title })
        } finally { phone.close(); peers.tv.close(); runCurrent() }
    }

    @Test
    fun aConnectedIdleTvStillOffersContinueForTheLocalQueue() = runTest {
        val peers = peers()
        val phone = peers.phone
        try {
            runCurrent()
            // Connected to the TV while nothing was loaded; the phone then loads a queue of its own.
            phone.showCastPicker()
            runCurrent()
            phone.outputPicker.select(phone.tvRow())
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            phone.playIndexTwoAt61Seconds()
            runCurrent()

            phone.showCastPicker()
            runCurrent()
            phone.outputPicker.select(phone.tvRow())
            runCurrent()
            assertEquals("trusted-tv", phone.outputPickerState.value.continueTarget?.id,
                "The selected, connected TV still offers Continue")
            phone.outputPicker.confirmContinue()
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()
            assertEquals("Song 2", peers.tv.state.value.shell.nowPlaying?.title)
        } finally { phone.close(); peers.tv.close(); runCurrent() }
    }

    @Test
    fun aMissingAccountOffersSignInFirstInline() = runTest {
        val peers = peers(tvSignedIn = false)
        val phone = peers.phone
        try {
            runCurrent()
            phone.playIndexTwoAt61Seconds()
            runCurrent()
            phone.showCastPicker()
            runCurrent()
            phone.outputPicker.select(phone.tvRow())
            phone.outputPicker.confirmContinue()
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()

            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            assertEquals("trusted-tv", phone.outputPickerState.value.signInFirstTarget)
            assertTrue(phone.outputPickerState.value.visible, "The picker comes back with the sign-in offer")
            assertNull(phone.state.value.shell.connect.sourceMismatchRecovery, "No separate source-mismatch dialog")
            assertEquals(0, peers.phoneEffects.pauseCount, "Local playback is untouched")

            phone.outputPicker.dismiss()
            runCurrent()
            assertNull(phone.state.value.shell.connect.pickerSignInFirstDeviceId)
            assertNull(phone.outputPickerState.value.signInFirstTarget)
        } finally { phone.close(); peers.tv.close(); runCurrent() }
    }

    @Test
    fun aMismatchOutsideThePickerKeepsTheSourceMismatchDialog() = runTest {
        val peers = peers(tvSignedIn = false)
        val phone = peers.phone
        try {
            runCurrent()
            phone.playIndexTwoAt61Seconds()
            runCurrent()
            val actions = phone.actions.shell.connectActions!!
            actions.onTrustedDeviceSelected(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            actions.onRemoteHandoffQueue()
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()

            assertNotNull(phone.state.value.shell.connect.sourceMismatchRecovery)
            assertNull(phone.state.value.shell.connect.pickerSignInFirstDeviceId)
            assertFalse(phone.outputPickerState.value.visible)
        } finally { phone.close(); peers.tv.close(); runCurrent() }
    }

    private class AccountPeers(val phone: NaviampCore, val tv: NaviampCore, val phoneEffects: FakeCorePlaybackEffects,
        val tvAccounts: ConnectTestAccounts)

    /** A signed-in phone and a TV without any account, both able to copy accounts (#714). */
    private fun TestScope.accountPeers(): AccountPeers {
        val network = ConnectTestNetwork()
        val phoneEffects = FakeCorePlaybackEffects()
        val tvEffects = object : NaviampCorePlaybackEffectPort by FakeCorePlaybackEffects() {
            override fun startOrRestore() = true
        }
        val tvAccounts = ConnectTestAccounts()
        val phone = connectPeer("phone", "tv", network, playbackEffects = phoneEffects, provider = FakeCoreMediaProvider(),
            accounts = ConnectTestAccounts(listOf(testAccount("fixture", "https://fixture.example.invalid",
                name = "Fixture source", username = "fixture-user"))))
        val tv = connectPeer("tv", "phone", network, playbackEffects = tvEffects,
            provider = FakeCoreMediaProvider(additionalLibraryTracks = tracks), accounts = tvAccounts)
        return AccountPeers(phone, tv, phoneEffects, tvAccounts)
    }

    /** Continue on the TV, which refuses for a missing account, then open "Sign in tv first". */
    private fun TestScope.continueThenSignInFirst(phone: NaviampCore) {
        runCurrent()
        connectToTheSameSource(phone)
        phone.playIndexTwoAt61Seconds()
        runCurrent()
        phone.showCastPicker()
        runCurrent()
        phone.outputPicker.select(phone.tvRow())
        phone.outputPicker.confirmContinue()
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("trusted-tv", phone.outputPickerState.value.signInFirstTarget)
        phone.outputPicker.signInFirst()
        runCurrent()
        assertNotNull(phone.state.value.shell.connect.postConnect, "Sign in first opens the send-accounts sheet")
        assertFalse(phone.outputPickerState.value.visible)
    }

    @Test
    fun signingInTheTvFirstRetriesTheContinueOnce() = runTest {
        val peers = accountPeers()
        val phone = peers.phone
        try {
            continueThenSignInFirst(phone)
            phone.actions.shell.connectActions!!.onPostConnectDone()
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()

            assertTrue(peers.tvAccounts.sources.isNotEmpty(), "The TV is signed in")
            assertNull(phone.state.value.shell.connect.postConnect)
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            val tvPlaying = assertNotNull(peers.tv.state.value.shell.nowPlaying)
            assertEquals("Song 2", tvPlaying.title)
            assertEquals(2, tvPlaying.queueCurrentIndex ?: tvPlaying.queueSnapshot?.currentIndex)
            assertEquals(1, peers.phoneEffects.pauseCount, "The phone pauses once the TV has the queue")
            assertNull(phone.state.value.shell.connect.sourceMismatchRecovery)
            assertNull(phone.outputPickerState.value.signInFirstTarget)
        } finally { phone.close(); peers.tv.close(); runCurrent() }
    }

    @Test
    fun aSheetClosedWithoutSigningInDoesNotLeaveTheContinueArmed() = runTest {
        val peers = accountPeers()
        val phone = peers.phone
        try {
            continueThenSignInFirst(phone)
            val actions = phone.actions.shell.connectActions!!
            // Sign-in turned off: Play on sends the queue as an ordinary handoff, which the TV refuses.
            actions.onPostConnectSignInChanged(false)
            actions.onPostConnectPlayOnDevice()
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals("tv", phone.state.value.shell.connect.connectedTargetName)
            assertNotNull(phone.state.value.shell.connect.sourceMismatchRecovery)
            actions.onDismissSourceMismatchRecovery()
            // A later, unrelated "Send my accounts" from Settings must not move the queue.
            actions.onSendAccountsToDevice(phone.state.value.shell.connect.trustedDevices.single())
            runCurrent()
            assertNotNull(phone.state.value.shell.connect.postConnect)
            actions.onPostConnectDone()
            runCurrent()
            advanceTimeBy(20_000)
            runCurrent()

            assertTrue(peers.tvAccounts.sources.isNotEmpty(), "The Settings copy itself still works")
            assertTrue(tracks.none { it.title == peers.tv.state.value.shell.nowPlaying?.title }, "Nothing moved to the TV")
            assertEquals(0, peers.phoneEffects.pauseCount, "Local playback was never paused")
        } finally { phone.close(); peers.tv.close(); runCurrent() }
    }

    /** Confirms Continue while the TV cannot be found, so the phone keeps looking for it. */
    private fun TestScope.continueWhileTheTvIsAway(peers: Peers, network: ConnectTestNetwork) {
        runCurrent()
        network.hide("tv")
        runCurrent()
        peers.phone.playIndexTwoAt61Seconds()
        runCurrent()
        peers.phone.showCastPicker()
        runCurrent()
        peers.phone.outputPicker.select(peers.phone.tvRow())
        peers.phone.outputPicker.confirmContinue()
        runCurrent()
        assertNull(peers.phone.state.value.shell.connect.connectedTargetName)
    }

    private fun TestScope.peersOn(network: ConnectTestNetwork): Peers {
        val phoneEffects = FakeCorePlaybackEffects()
        val tvEffects = object : NaviampCorePlaybackEffectPort by FakeCorePlaybackEffects() {
            override fun startOrRestore() = true
        }
        val phone = connectPeer("phone", "tv", network, ConnectTestSource(configured = true),
            playbackEffects = phoneEffects, provider = FakeCoreMediaProvider())
        val tv = connectPeer("tv", "phone", network, ConnectTestSource(configured = true), playbackEffects = tvEffects,
            provider = FakeCoreMediaProvider(additionalLibraryTracks = tracks))
        connectToTheSameSource(phone)
        connectToTheSameSource(tv)
        return Peers(phone, tv, phoneEffects)
    }

    @Test
    fun aContinueWhoseDeviceAppearsTooLateOnlyConnects() = runTest {
        val network = ConnectTestNetwork()
        val peers = peersOn(network)
        try {
            continueWhileTheTvIsAway(peers, network)
            advanceTimeBy(NaviampConnectContinueRequestTimeoutMillis + 1_000)
            runCurrent()
            network.show("tv")
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()

            assertEquals("tv", peers.phone.state.value.shell.connect.connectedTargetName, "The device is still selected")
            assertTrue(tracks.none { it.title == peers.tv.state.value.shell.nowPlaying?.title }, "The late Continue moved nothing")
            assertEquals(0, peers.phoneEffects.pauseCount)
        } finally { peers.phone.close(); peers.tv.close(); runCurrent() }
    }

    @Test
    fun aContinueAfterTheTrackChangedOnlyConnects() = runTest {
        val network = ConnectTestNetwork()
        val peers = peersOn(network)
        try {
            continueWhileTheTvIsAway(peers, network)
            peers.phone.updateLivePlayback { it.copy(currentTrack = tracks[3], queue = PlaybackQueue(tracks, 3)) }
            runCurrent()
            network.show("tv")
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()

            assertEquals("tv", peers.phone.state.value.shell.connect.connectedTargetName)
            assertTrue(tracks.none { it.title == peers.tv.state.value.shell.nowPlaying?.title }, "A different track was never asked to move")
            assertEquals(0, peers.phoneEffects.pauseCount)
        } finally { peers.phone.close(); peers.tv.close(); runCurrent() }
    }

    @Test
    fun aContinuePausedHereWhileWaitingArrivesPaused() = runTest {
        val network = ConnectTestNetwork()
        val peers = peersOn(network)
        try {
            continueWhileTheTvIsAway(peers, network)
            // The user pauses the same track here before the TV is found.
            peers.phone.updateLivePlayback { it.copy(playbackState = PlaybackState.Paused) }
            runCurrent()
            advanceTimeBy(5_000)
            network.show("tv")
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()

            assertEquals("Song 2", peers.tv.state.value.shell.nowPlaying?.title, "The queue still moves")
            assertFalse(peers.phone.state.value.shell.connect.remotePlaying, "The TV takes the play state at handoff")
            assertNotEquals(true, peers.tv.state.value.shell.nowPlaying?.isPlaying)
        } finally { peers.phone.close(); peers.tv.close(); runCurrent() }
    }

    @Test
    fun aContinueThatArrivesWhileBufferingKeepsPlaying() = runTest {
        val network = ConnectTestNetwork()
        val peers = peersOn(network)
        try {
            continueWhileTheTvIsAway(peers, network)
            // The phone is buffering the same track when the TV is found.
            peers.phone.updateLivePlayback { it.copy(playbackState = PlaybackState.Loading) }
            runCurrent()
            network.show("tv")
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()

            assertEquals("Song 2", peers.tv.state.value.shell.nowPlaying?.title)
            assertTrue(peers.phone.state.value.shell.connect.remotePlaying, "Buffering counts as playing")
            assertEquals(1, peers.phoneEffects.pauseCount + peers.phoneEffects.stopCount,
                "The phone's own buffering stream stops, so it cannot start playing too")
        } finally { peers.phone.close(); peers.tv.close(); runCurrent() }
    }

    @Test
    fun aContinueWhoseDeviceAppearsInTimeStillMovesTheQueue() = runTest {
        val network = ConnectTestNetwork()
        val peers = peersOn(network)
        try {
            continueWhileTheTvIsAway(peers, network)
            advanceTimeBy(5_000)
            runCurrent()
            network.show("tv")
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()

            assertEquals("Song 2", peers.tv.state.value.shell.nowPlaying?.title)
            assertEquals(1, peers.phoneEffects.pauseCount)
        } finally { peers.phone.close(); peers.tv.close(); runCurrent() }
    }

    @Test
    fun rowsMergeThisDeviceConnectDevicesAndCast() {
        val connect = NaviampConnectSettingsUi(
            available = true,
            role = NaviampConnectUiRole.ControllerAndTarget,
            localDeviceName = "Phone",
            trustedDevices = listOf(
                NaviampConnectTrustedDeviceUi("den", "Den TV", reconnectAvailable = true, playbackTarget = true,
                    presence = NaviampConnectPeerPresenceUi.Playing, nowPlayingTitle = "Song", lastUsed = true),
                NaviampConnectTrustedDeviceUi("attic", "Attic", reconnectAvailable = true, playbackTarget = true,
                    presence = NaviampConnectPeerPresenceUi.Offline),
                NaviampConnectTrustedDeviceUi("remote", "Remote", reconnectAvailable = true, playbackTarget = false),
            ),
        )
        val android = naviampPlaybackOutputPickerUi(visible = true, continueTargetId = "den", connect = connect,
            cast = null, castChooser = true, castSelected = false)
        assertEquals(listOf(NaviampPlaybackOutputKind.Local, NaviampPlaybackOutputKind.Connect,
            NaviampPlaybackOutputKind.Connect, NaviampPlaybackOutputKind.CastChooser), android.rows.map { it.kind })
        assertTrue(android.rows.first().selected)
        val den = android.rows.single { it.id == "den" }
        assertTrue(den.lastUsed)
        assertTrue(den.enabled)
        assertEquals("Song", den.nowPlayingTitle)
        assertFalse(android.rows.single { it.id == "attic" }.enabled, "An offline device is shown but cannot be chosen")
        assertEquals(den, android.continueTarget)

        val desktop = naviampPlaybackOutputPickerUi(visible = true, continueTargetId = null, connect = connect,
            cast = NaviampCastPickerUi(visible = true, targets = listOf(NaviampCastPickerTargetUi("cast-1", "Kitchen")),
                connectingTargetId = "cast-1", problem = NaviampCastPickerProblemUi.Connection),
            castChooser = false, castSelected = false)
        val cast = desktop.rows.single { it.kind == NaviampPlaybackOutputKind.Cast }
        assertTrue(cast.connecting)
        assertEquals(NaviampCastPickerProblemUi.Connection, desktop.castProblem)
        assertTrue(desktop.rows.none { it.kind == NaviampPlaybackOutputKind.CastChooser })
        assertFalse(desktop.castOnly, "With Connect devices the picker is \"Play on\", like its button")
        val castOnlyDesktop = naviampPlaybackOutputPickerUi(visible = true, continueTargetId = null,
            connect = connect.copy(available = false), cast = NaviampCastPickerUi(visible = true),
            castChooser = false, castSelected = false)
        assertTrue(castOnlyDesktop.castOnly, "Cast only: titled like the \"Cast to a device\" button")

        val television = naviampPlaybackOutputPickerUi(visible = false, continueTargetId = null,
            connect = connect.copy(role = NaviampConnectUiRole.Target), cast = null, castChooser = false, castSelected = false)
        assertFalse(connect.copy(role = NaviampConnectUiRole.Target).connectOutputsAvailable)
        assertEquals(listOf(NaviampPlaybackOutputKind.Local), television.rows.map { it.kind })
    }

    private fun connectToTheSameSource(core: NaviampCore) {
        core.stateStore.updateShell { shell ->
            shell.copy(connectionSettings = shell.connectionSettings.copy(connection = shell.connectionSettings.connection.copy(
                connected = true,
                savedConnections = listOf(NaviampSavedConnectionUi(
                    id = "fixture", displayName = "Fixture source", serverUrl = "https://fixture.example.invalid",
                    username = "fixture-user", current = true)),
            )))
        }
    }
}
