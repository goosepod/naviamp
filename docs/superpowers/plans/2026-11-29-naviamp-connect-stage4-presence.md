# Naviamp Connect Stage 4: Presence and Device Management Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** After the first connection, trusted devices appear as Available, Playing or Offline. Each is one tap to use from a shared "Play on" picker with **Continue on <device>**. Every host, including TV, can rename and forget devices, and nothing moves playback by itself. (#716)

**Architecture:** Presence reuses the existing resumption handshake with a new optional `purpose` on `resume_hello`. A `presence` resume proves both identities, returns one `presence_status`, and closes, without touching the target's control session. A `forget` resume tells the peer to drop its trust. Core owns all of the following: the presence monitor, the polling policy, the fixed-port fallback, the remembered output, the picker state and UI, and foreground gating. Hosts gain only a foreground signal and a discovery `refresh()` effect.

**Tech Stack:** Kotlin Multiplatform (Kotlin 2.4.21), Compose Multiplatform 1.12.2, kotlinx.serialization, kotlinx.coroutines test, Android NsdManager, JmDNS.

**Spec:** `docs/superpowers/specs/2026-11-25-naviamp-connect-simplification-design.md` (§6, §7, §8, §12 stage 4, Acceptance). Current-state map: this plan's "Starting point" section.

## Global Constraints

- AGENTS.md "Core Is the Product": every behavior starts in common code. Platform files may only translate the foreground signal and run the native NSD/JmDNS re-resolve.
- Every new user-facing string goes in `core/ui/src/commonMain/composeResources/values/strings.xml` and all 16 `values-*` catalogs: ar, de, es, fr, hi, id, it, ja, ko, nl, pl, pt-rBR, ru, tr, uk, zh-rCN.
- The protocol stays version 1. New behavior is gated on a new advertised capability token `presence`, so an older build never receives a `presence` or `forget` resume, which it would treat as a control resume.
- "Presence never moves or starts playback" (spec §6). A presence query must never call `replaceTargetSession`, change the playback destination, or report a status on the target.
- The remembered output is device-specific: store it in the Connect trust store, never in `SettingsSyncDocument`.
- The UI never says "pair", "provision", "controller" or "target" (spec §1).
- Fixed default port: `NaviampConnectDefaultListenPort = 42_430`. Fall back to an OS-assigned port when binding fails. The Android emulator debug override (42_425 behind the 42_424 bridge) is unchanged.

## Review Focus

1. **A peer running the previous build.** It advertises no `presence` token, so the picker shows it as Available from DNS-SD alone and never sends it a presence resume. Test: `aPeerWithoutPresenceIsAvailableAndNeverQueried` (Task 4).
2. **A presence query while another phone controls the TV.** The controlling phone's session survives, and the TV reports no status change. Test: `presenceQueryDoesNotDisplaceTheControllingPhone` (Task 3).
3. **The QR or "Can't connect?" port after the fallback.** Both show the actual bound port, not 42 430. Test: `aBusyDefaultPortFallsBackAndAdvertisesTheBoundPort` (Task 1).
4. **The app restarts with a remembered output.** Audio stays on This device, no session opens, and the picker marks the device "Last used". Test: `rememberedOutputIsSuggestedButNeverConnectsAtLaunch` (Task 6).
5. **The target forgot this device and automatic reconnect is armed.** Retries stop and the row says "Connect again" instead of retrying every 2 s forever. Test: `aTargetThatForgotThisDeviceStopsAutomaticRetries` (Task 5).

---

## Starting point (verified 2026-11-29)

**Listener port**
- The listener is always on an OS-assigned port (`pairingListenPort = 0`; only call site `ensurePresence`, CC:729).
- The QR uses `advertising.advertisement.port`; "Can't connect?" shows `listeningPort`.

**Advertising**
- Every device with any trust record advertises permanently (`ensureTrustedTargetListener`, CC:2017), including in the background.
- No foreground signal reaches Core.

**Discovery**
- Discovery runs only for the open Connect panel, reconnect and QR links.
- Android uses the legacy `resolveService` once per found service, so an in-place TXT change is missed (the #715 note).

**Reconnect and sessions**
- Automatic reconnect opens a full control session. On the target, `resumeTrustedController` (CC:913) always calls `replaceTargetSession`, so the newest controller wins.
- A target that no longer trusts a device closes the socket with no frame. The controller then retries every 2 s forever (CC:1298).

**Output picker**
- The Connect output list `playbackOutputs` is built (`NaviampSharedUi.kt:1008`) but never drawn.
- On Desktop the Cast button opens the shared `NaviampCastPickerDialog`; on Android it opens the native route picker (`showCastRoutePicker`).
- Owner decision (#231): device choice belongs in the Cast/control picker, not the track menu.

**Device management**
- TV Devices rows (`NaviampTelevisionSettings.kt:426-563`) have no Forget or rename.
- `forgetTrustedDevice` (CC:464) is local only.

Abbreviation: CC = `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCoreConnectController.kt`.

---

### Task 1: Fixed default port with fallback

**Files:**
- Modify `core/domain/src/commonMain/kotlin/app/naviamp/domain/connect/NaviampConnectProtocol.kt`: add `const val NaviampConnectDefaultListenPort = 42_430` beside `NaviampConnectServiceType`.
- Modify `core/presentation/.../NaviampCoreConnectController.kt`:
  - Make `pairingListenPort` default to `NaviampConnectDefaultListenPort` (CC:120).
  - Add the bind fallback in `ensurePresence` (CC:729).
- Modify `apps/android/.../AndroidNaviampCoreCatalog.kt:252`: pass the default instead of `0`. The emulator override stays.
- Test: `core/presentation/src/commonTest/kotlin/app/naviamp/presentation/NaviampCoreConnectControllerTest.kt`.

**Interfaces:**
- Produces `NaviampConnectDefaultListenPort: Int`.
- Produces `NaviampCoreConnectServices.pairingListenPort: Int = NaviampConnectDefaultListenPort`.

- [ ] **Step 1: Write the failing tests**
  - `aTrustedTargetListensOnTheDefaultPort`: a fake transport records `listen(port)` calls; assert the first call is `42_430`.
  - `aBusyDefaultPortFallsBackAndAdvertisesTheBoundPort`: the fake throws on `listen(42_430)` and returns port `51_000` for `listen(0)`. Assert:
    - the calls were `[42_430, 0]`;
    - `state.shell.connect.listeningPort == 51_000`;
    - the advertisement's port is `51_000`;
    - the `pairingLink` parses to `port == 51_000`.
- [ ] **Step 2:** Run `./gradlew :core:presentation:jvmTest --tests '*NaviampCoreConnectControllerTest*'`. Expected: both FAIL.
- [ ] **Step 3: Implement**
  - In `ensurePresence`: `runCatching { listen(services.pairingListenPort) }.getOrElse { if (services.pairingListenPort != 0) listen(0) else throw it }`.
  - Update the doc at `NaviampConnectTransport.kt:20`.
- [ ] **Step 4:** Rerun the tests. Expected: PASS, and `advertisingPermissionRecovery…` (which asserts 42424 from its fake) still passes.
- [ ] **Step 5:** Commit `Listen for Connect on a fixed default port with fallback (#716)`.

### Task 2: Presence and forget on the wire

**Files:**
- Modify `core/domain/.../connect/NaviampConnectProtocol.kt`.
- Modify `core/domain/.../connect/NaviampConnectDiscoveryMetadata.kt`: add the token `presence`.
- Modify `core/app/.../NaviampConnectResumptionRuntime.kt`: the controller `reconnect(…, purpose)` puts `purpose` in the hello, and the target accepts it.
- Test: `core/domain/src/commonTest/.../NaviampConnectProtocolTest.kt`, `NaviampConnectDiscoveryMetadataTest.kt`, and `core/app/src/commonTest/.../NaviampConnectResumptionRuntimeTest.kt` (create it if absent; otherwise extend the existing resumption tests).

**Interfaces:**
- Produces `@Serializable enum class NaviampConnectResumePurpose { @SerialName("presence") Presence, @SerialName("forget") Forget }`.
- Produces `NaviampConnectResumeHello.purpose: NaviampConnectResumePurpose? = null`. Null means control, so an older build reads it as a control resume and the field is omitted on the wire (`explicitNulls = false`).
- Produces `@Serializable @SerialName("presence_status") data class NaviampConnectPresenceStatus(val state: NaviampConnectPresencePlayback, val title: String? = null, val artist: String? = null) : NaviampConnectMessage`.
  - `NaviampConnectPresencePlayback { Idle, Playing, Paused }`.
  - `title` and `artist` are each ≤ 200 characters.
- Produces `@Serializable @SerialName("forget_complete") data object NaviampConnectForgetComplete : NaviampConnectMessage`.
- Produces `NaviampConnectErrorCode.NotTrusted` (`@SerialName("not_trusted")`).
- Produces `NaviampConnectCapability.Presence`, with discovery token `"presence"`.
- Produces `NaviampConnectControllerResumptionRuntime.reconnect(host, advertisement, trust, credential, controllerNonce, purpose: NaviampConnectResumePurpose? = null, onConnectionOpened)`.

- [ ] **Step 1: Write the failing tests**
  - `aControlResumeHelloOmitsPurpose`: the encoded JSON has no `"purpose"`.
  - `presenceResumeHelloRoundTrips`: decoding gives `purpose == Presence`.
  - `presenceStatusRejectsOversizeTitle`.
  - `forgetCompleteRoundTrips`.
  - `presenceCapabilityRoundTripsThroughTxt`.
  - `anOlderDecoderIgnoresPurpose`: decode `{"type":"resume_hello",…,"purpose":"presence"}` with a `Json { ignoreUnknownKeys = true }` model that lacks the field. This documents why the capability gate is required.
  - Resumption: `aPresencePurposeResumesWithTheSameAuthentication`, using real cipher fakes as in the existing resumption tests.
- [ ] **Step 2:** Run `./gradlew :core:domain:jvmTest :core:app:jvmTest`. Expected: FAIL (unresolved references).
- [ ] **Step 3:** Implement the types and the `purpose` parameter. The target runtime needs no change apart from passing `hello.purpose` back through a new `Connected.purpose` field.
- [ ] **Step 4:** Rerun. Expected: PASS.
- [ ] **Step 5:** Commit `Add presence and forget resume purposes to Connect (#716)`.

### Task 3: The target answers presence and forget without touching its session

**Files:**
- Modify CC: `resumeTrustedController` (CC:913-976), the accept loop (CC:773-886) and `forgetTrustedDevice` (CC:464).
- Create `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCoreConnectPresence.kt` holding the pure mapping `naviampCoreConnectPresenceStatus(snapshot: NaviampConnectTargetSnapshot?): NaviampConnectPresenceStatus`, built from the target's own current item and playing state.
- Test: `core/presentation/src/commonTest/.../NaviampCoreConnectPeerTest.kt`.

**Interfaces:**
- Consumes Task 2's types and `Connected.purpose`.
- Produces this target behavior:
  - **Presence:** send one `NaviampConnectPresenceStatus`, then close the connection.
  - **Forget:** remove the trust record and credential, send `NaviampConnectForgetComplete`, close, and close any active session with that peer.
  - **Unknown or forgotten controller:** reply with a plaintext `NaviampConnectErrorMessage(NotTrusted)` before closing, instead of a silent close.

- [ ] **Step 1: Write the failing tests** in `ConnectTestNetwork`, with two peers plus a third controller:
  - `presenceQueryDoesNotDisplaceTheControllingPhone`:
    - phoneA controls the TV;
    - phoneB sends a presence resume and receives `Playing`/`title`;
    - phoneA's `connectedTargetName` is still the TV;
    - the TV's `statusMessage` is unchanged.
  - `presenceReportsIdleWhenNothingPlays`.
  - `forgetRemovesTrustOnThePeer`: the phone's forget makes the TV's `trustedDevices` empty.
  - `anUnknownControllerIsToldItIsNotTrusted`: after the TV forgets the phone, the phone's resume reads `NotTrusted`.
- [ ] **Step 2:** Run `./gradlew :core:presentation:jvmTest --tests '*NaviampCoreConnectPeerTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement**
  - Branch on `purpose` immediately after `Connected`.
  - Presence and forget never call `replaceTargetSession`, `report`, or `playbackDestination`.
  - A forget from the currently connected controller ends that session with `ControllerDisconnected`.
- [ ] **Step 4:** Rerun the class and all `NaviampCoreConnect*` tests. Expected: PASS.
- [ ] **Step 5:** Commit `Answer Connect presence and forget without taking the control session (#716)`.

### Task 4: Presence monitor on the controlling device

**Files:**
- Modify `NaviampCoreConnectPresence.kt`: add `internal class NaviampCoreConnectPresenceMonitor`.
- Modify CC to own the monitor, feed it trust, discovery and credentials, and publish its results.
- Modify `core/app/.../NaviampConnectDiscoveryController.kt`: `NaviampConnectDiscoveryEffect.refresh() {}` default, and `NaviampConnectDiscoveryController.refresh()`.
- Modify `core/ui/.../NaviampConnectUi.kt`: add `presence` to the trusted device UI model.
- Test: `core/presentation/src/commonTest/.../NaviampCoreConnectPresenceTest.kt` (new).

**Interfaces:**
- Produces `enum class NaviampConnectPeerPresenceUi { Unknown, Available, Playing, Paused, Offline, ConnectAgain }`.
- Produces `NaviampConnectTrustedDeviceUi.presence: NaviampConnectPeerPresenceUi = Unknown` and `.nowPlayingTitle: String? = null`.
- Produces `fun watchPresence(owner: String, visible: Boolean)` on the controller. Owners are `"picker"`, `"devices"` and `"connect"`. While any owner is watching:
  - discovery runs;
  - `discovery.refresh()` is called every `PresenceRefreshMillis = 15_000`;
  - each trusted peer with the `PlaybackTarget` capability is queried on the same cadence.
- Produces this query policy:
  - Query only peers whose advertisement includes `Presence`.
  - A peer that is not discovered is tried once at `lastKnownEndpoint`.
  - Timeout `PresenceQueryTimeoutMillis = 3_000`.
  - The peer that currently holds this device's control session is not queried: its status comes from that session's snapshot.
- Produces this mapping:
  - Discovered without `Presence` → Available.
  - Status Playing or Paused → Playing or Paused, with the title.
  - Not discovered and the endpoint query fails → Offline.
  - `NotTrusted` → ConnectAgain.

- [ ] **Step 1: Write the failing tests**
  - `aTrustedTvShowsAvailableWithoutACode`: after both cores restart, the trusted TV is not showing a code and the Devices page is watched. Expect presence `Available`, `network.connectCount` shows only presence queries, and the phone's destination stays Local.
  - `aPlayingTvShowsItsTitle`.
  - `aPeerWithoutPresenceIsAvailableAndNeverQueried`: the TV's advertisement caps lack the token; assert zero connections.
  - `anUndiscoveredPeerIsQueriedAtItsLastAddressThenOffline`.
  - `presenceStopsWhenNothingWatches`: after `watchPresence("devices", false)`, `discoveryListeners == 0` and no further queries happen after `advanceTimeBy(60_000)`.
  - `twoPhonesAtHomeDoNotDisplaceEachOther`: two controllers both watch presence for 60 s; the TV's `authenticatedSession` count stays 0 and neither phone's destination changes.
- [ ] **Step 2:** Run the new test class. Expected: FAIL.
- [ ] **Step 3:** Implement the monitor as a coroutine loop on `controllerScope`. It must never write `selectedTarget`, `pendingTrustedDeviceId` or the playback destination.
- [ ] **Step 4:** Rerun the class and all `NaviampCoreConnect*` tests. Expected: PASS.
- [ ] **Step 5:** Commit `Show trusted Connect devices as available with live status (#716)`.

### Task 5: Forget on either side, "Connect again", and Devices on every host

**Files:**
- Modify CC: `forgetTrustedDevice` first sends a best-effort `Forget` resume (3 s timeout, only when the peer advertises `Presence` or the endpoint is known), then deletes locally as today.
  - A `NotTrusted` result from any resume sets `connectAgainDeviceIds`, which is in memory and cleared by a later successful resume or a new pairing.
  - It also stops `scheduleAutomaticTrustedReconnect` for that device.
- Modify `core/ui/.../NaviampSettingsUi.kt:607-670`: the row subtitle shows presence.
- Modify `core/ui/.../NaviampTelevisionSettings.kt:530-563`: TV rows get Rename and Forget, using the same actions as phone rows (`onTrustedDeviceAliasChanged`, `onForgetTrustedDevice`).
- Modify `NaviampWhileVisibleEffect` callers: the Devices section calls `watchPresence("devices", …)` (UI) on ON_START/ON_STOP.
- Strings: `connect_presence_available` "Available", `connect_presence_playing` "Playing %1$s", `connect_presence_paused` "Paused", `connect_presence_offline` "Offline", `connect_presence_connect_again` "Connect again", `connect_status_peer_forgot_this_device` "%1$s no longer has this device. Connect again with a new code."
- Test: `NaviampCoreConnectControllerTest` and `NaviampCoreConnectPeerTest`; UI tests in `core/ui/src/jvmTest/.../NaviampConnectDevicesSettingsTest.kt` and `NaviampTelevisionConnectSetupTest.kt`.

**Interfaces:**
- Consumes Task 3's target behavior and Task 4's `NaviampConnectPeerPresenceUi`.

- [ ] **Step 1: Write the failing tests**
  - `aTargetThatForgotThisDeviceStopsAutomaticRetries`:
    - the TV forgets the phone while the phone's output is the TV;
    - the phone reconnects automatically and receives `NotTrusted`;
    - after `advanceTimeBy(30_000)`, `network.connectCount` has grown by exactly 1;
    - the row presence is `ConnectAgain`.
  - `forgettingOnThePhoneRemovesItFromTheTv`.
  - UI: `televisionDeviceRowsOfferRenameAndForget` and `deviceRowsShowPresence`.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3:** Implement, and add the 6 strings to all 17 catalogs.
- [ ] **Step 4:** Run `:core:presentation:jvmTest` and `:core:ui:jvmTest`. Expected: PASS, apart from the known `NaviampFontChoiceUiTest`.
- [ ] **Step 5:** Commit `Forget a device on both sides and manage devices on TV (#716)`.

### Task 6: Remembered output

**Files:**
- Modify `core/app/.../NaviampConnectTrustRepository.kt`: add `lastOutputDeviceId: String?` to the stored JSON. It is optional, so an older store decodes as null. Add `loadLastOutput()` and `saveLastOutput(id: String?)`.
- Modify CC: `selectPlaybackDevice(id)` saves `id` (null for This device), and `forgetTrustedDevice` clears it when it matches.
- Test: `NaviampConnectTrustRepositoryTest` and `NaviampCoreConnectControllerTest`.

**Interfaces:**
- Produces `NaviampConnectTrustedDeviceUi.lastUsed: Boolean`.

- [ ] **Step 1: Write the failing tests**
  - `lastOutputRoundTripsAndOldStoresDecodeAsNone`.
  - `rememberedOutputIsSuggestedButNeverConnectsAtLaunch`: after a restart with a saved id, `lastUsed == true`, the destination is Local, and `network.connectCount == 0` before anything is watched.
  - `choosingThisDeviceClearsTheSuggestion`.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3:** Implement. The store is the Connect trust store, which is device-local and already excluded from settings export.
- [ ] **Step 4:** Run. Expected: PASS.
- [ ] **Step 5:** Commit `Remember the last chosen playback device on this device (#716)`.

### Task 7: Shared "Play on" picker with Continue on

**Files:**
- Create `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampPlaybackOutputPickerDialog.kt`. It replaces the use of `NaviampCastPickerDialog` from `NaviampCoreApp.kt:211-217`; keep the Cast picker type for its controller.
- Create `core/presentation/.../NaviampCorePlaybackOutputPicker.kt`, which merges:
  - This device;
  - trusted Connect playback devices with presence and `lastUsed`;
  - Desktop Cast targets from `NaviampCoreCastPickerController`, or on Android a "Cast to a device" row that calls `showCastRoutePicker`.
- Modify `NaviampCore.kt:252-256`: `showCastPicker` opens the shared picker when Connect has trusted playback devices or the Cast picker exists; otherwise it keeps today's route picker. Opening it calls `watchPresence("picker", true)`.
- Modify `NaviampNowPlayingUi.kt:1368`: the Cast button is shown when `castAvailable || connectOutputsAvailable`.
- Modify CC: `continueOn(deviceId)` selects and connects to the device, then runs `handoffLocalQueue(playing = wasPlaying)` once the session is adopted.
  - A `SourceMismatch` during Continue publishes `pickerSignInFirst = deviceId` instead of opening `NaviampConnectSourceMismatchDialog`.
  - "Sign in <device> first" runs the existing send-accounts flow for that device, then retries the handoff.
- Strings: `output_picker_title` "Play on", `output_last_used` "Last used", `output_continue_on` "Continue on %1$s", `output_sign_in_first` "Sign in %1$s first". Reuse `connect_this_device` and `now_playing_cast_to_device`.
- Test: `core/ui/src/jvmTest/.../NaviampPlaybackOutputPickerDialogTest.kt` (new) and `core/presentation/src/commonTest/.../NaviampCoreConnectContinueTest.kt` (new).

**Interfaces:**
- Produces `data class NaviampPlaybackOutputPickerUi(val visible: Boolean, val rows: List<NaviampPlaybackOutputRowUi>, val continueTarget: NaviampPlaybackOutputRowUi?, val signInFirstTarget: String?, val castProblem: NaviampCastPickerProblemUi?)`.
- Produces `NaviampPlaybackOutputRowUi(id, kind: Local|Connect|Cast|CastChooser, name, presence, nowPlayingTitle, lastUsed, selected)`.

- [ ] **Step 1: Write the failing tests**
  - `continueOnMovesTheQueueAndPositionToTheTv`: the phone plays index 2 at 61 s; Continue on TV; the TV's queue index is 2, its position is ≥ 61 000 ms and it is playing, and the phone is paused.
  - `tappingAnAvailableDeviceWhilePlayingAsksToContinue`: `continueTarget` is set, and nothing connects until confirmed.
  - `tappingADeviceWhileIdleJustSelectsIt`.
  - `aMissingAccountOffersSignInFirstInline`: `signInFirstTarget` is set and `sourceMismatch` stays null.
  - UI: `pickerListsThisDeviceTrustedDevicesAndCast`, `pickerShowsPresenceAndLastUsed`, `androidPickerOpensTheSystemCastChooser`.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3:** Implement, and add the 4 strings to all 17 catalogs.
- [ ] **Step 4:** Run `:core:presentation:jvmTest` and `:core:ui:jvmTest`. Expected: PASS, except the known font test.
- [ ] **Step 5:** Commit `Choose where to play from one picker and continue the queue on a device (#716)`.

### Task 8: Foreground advertising and the discovery refresh effect

**Files:**
- Modify CC: add `appForeground: Boolean = true`.
  - `ensureTrustedTargetListener` registers DNS-SD only while `appForeground || localPlaybackActive || authenticatedSession != null || codeVisible`.
  - The listener socket stays open in the background, so trusted reconnects at the last known address still work.
- Modify `NaviampCore.kt`: add `fun onAppForegroundChanged(foreground: Boolean)`.
- Modify `apps/android/.../MainActivity.kt`: `onStart`/`onStop` → `runtime.core.onAppForegroundChanged`. Native boundary: the Android Activity lifecycle.
- Modify `apps/android/.../AndroidNaviampConnectDiscoveryEffect.kt`: `refresh()` re-queues `resolveService` for every currently found service. Native boundary: NsdManager resolves once per found service.
- Modify `platforms/desktop/.../connect/DesktopNaviampConnectEffects.kt`: `refresh()` calls `requestServiceInfo` for the known services. Native boundary: JmDNS.
- Test: `NaviampCoreConnectControllerTest` (`backgroundStopsAdvertisingButKeepsTheListener`, `playingInTheBackgroundKeepsAdvertising`) and `NaviampConnectDiscoveryControllerTest` (`refreshIsForwardedToTheEffect`). Android: extend `AndroidNaviampConnectDiscoveryInstrumentedTest` with `refreshResolvesAServiceWhoseTxtChanged`.

- [ ] **Step 1:** Write the failing common tests. **Step 2:** Run them; expect FAIL. **Step 3:** Implement Core first, then the three host effects. **Step 4:** Run the common suites and `:apps:android:assembleDebug`. **Step 5:** Commit `Advertise while Naviamp is in use and refresh discovery for changed devices (#716)`.

### Task 9: Docs, full verification and device acceptance

**Files:**
- Modify `docs/naviamp-connect-protocol.md`: add a "#716 presence" section covering:
  - the resume purposes, `presence_status`, `forget_complete` and `NotTrusted`;
  - the capability gate;
  - the fixed port;
  - an accepted limitation: a LAN attacker can spoof a plaintext `NotTrusted`, which only marks the row "Connect again" and never deletes trust.
- Modify `docs/connect-manual-tailnet.md`: the port is now fixed at 42 430 unless it was busy.
- Create `docs/connect-presence-acceptance-2026-11-29.md`.

- [ ] **Step 1:** Run `./gradlew :core:domain:jvmTest :core:app:jvmTest :core:presentation:jvmTest :core:ui:jvmTest`, the architecture check, and `:apps:android:assembleDebug`. Expected: green, apart from the known `NaviampFontChoiceUiTest`.
- [ ] **Step 2:** On the Pixel 6a and onn TV (`v2test`):
  - restart both apps: the TV shows Available with no code and audio does not move;
  - Continue on TV;
  - Forget on the TV, then the phone shows "Connect again";
  - rename and Forget from the TV;
  - the picker opens the system Cast chooser.
  - Record the results.
- [ ] **Step 3:** Commit `Document Connect presence and record device acceptance (#716)`.

## Deviation for owner review

**"Send my accounts again" on TV (spec §8 "Same on TV").** A TV never opens a connection (spec §1: a TV is only ever controlled), so it cannot start a transfer. The TV gets Rename and Forget. The phone's existing "Get accounts from this device" covers the TV-to-phone direction.
