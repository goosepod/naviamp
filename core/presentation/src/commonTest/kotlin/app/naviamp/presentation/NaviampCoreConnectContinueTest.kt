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
