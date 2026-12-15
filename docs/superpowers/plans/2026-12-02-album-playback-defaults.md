# Album Playback Defaults Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add portable album playback defaults that sit between global playback settings and individual album profiles, resolved per setting, and keep album context through shuffle toggles and Connect handoff.

**Architecture:** `PlaybackSettings.albumDefaults` (a `PlaybackProfile`) is read live by one shared resolver that layers the queue group's individual profile → album defaults (album groups only) → global. Queue groups gain a `shuffled` flag that suppresses transitions but keeps ReplayGain. All behavior is in `core/domain`, `core/app`, `core/presentation` and `core/ui`; no platform module changes.

**Tech Stack:** Kotlin Multiplatform, kotlinx.serialization, Compose Multiplatform, Gradle.

**Spec:** `docs/superpowers/specs/2026-12-02-album-playback-defaults-design.md`

## Global Constraints

- No Android, Desktop or iOS production file changes. If one becomes unavoidable, stop and apply the AGENTS.md placement test.
- No SQLDelight migration: `albumDefaults` lives inside the serialized `PlaybackSettings`.
- Every new user-facing string goes in `core/ui/src/commonMain/composeResources/values/strings.xml` and all 17 `values-*` translations (ar, de, es, fr, hi, id, it, ja, ko, nl, pl, pt-rBR, ru, tr, uk, zh-rCN).
- Crossfade duration range for profiles stays 1–12 s (`MinPlaybackProfileCrossfadeSeconds`..`MaxPlaybackProfileCrossfadeSeconds`), default 5 (`DefaultPlaybackProfileCrossfadeSeconds`).
- All-inherit `albumDefaults` must reproduce current behavior exactly.
- Album defaults apply only to groups whose `target.type == PlaybackProfileTargetType.Album`.
- Commits are local checkpoints on `feature/522-album-playback-defaults`; squash before the first push. Commit messages reference `(#522)` and carry no tool attribution.

## Review Focus

1. **Older settings/exports with no `albumDefaults` key** → decode as all-inherit, playback unchanged. Test in Task 1 (`decodesOlderPlaybackSettingsWithoutAlbumDefaults`).
2. **Changing album defaults mid-album** → the already-prepared next track is re-prepared with the new transition (no stale gap/crossfade). Test in Task 2 (`albumDefaultsChangeInvalidatesPreparedTransition`).
3. **Shuffle on → advance several tracks → shuffle off** → the restored upcoming tracks regain their original album groups re-based after the new current track; Play next prefix untouched. Test in Task 4 (`restoreAfterAdvancingRebasesOriginalGroups`).
4. **Old Connect target receives a shuffled album group** → no transition is applied there (profile's transition sent as Inherit); unknown `shuffled` key does not fail decode. Test in Task 5 (`olderDecoderIgnoresShuffledFlag`, `shuffledGroupSendsTransitionCleared`).
5. **Playlist containing a whole album / Radio / single track whose neighbours share an album ID** → never receives album defaults. Test in Task 3 (`playlistAndRadioNeverUseAlbumDefaults`).

---

### Task 1: Domain model and resolver

**Files:**
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/settings/AppSettings.kt` (`PlaybackSettings`, `PlaybackSettings.normalized()`)
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/queue/PlaybackQueueGroups.kt`
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/playback/PlaybackProfiles.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/playback/AlbumPlaybackDefaultsTest.kt` (new)
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/settings/SettingsSyncMappingTest.kt`, `SettingsSyncDocumentTest.kt`

**Interfaces:**
- Produces:
  - `PlaybackSettings.albumDefaults: PlaybackProfile = PlaybackProfile()`; `normalized()` applies `albumDefaults.normalized()`.
  - `PlaybackQueueGroup.shuffled: Boolean = false` (serialized; `normalized()` preserves it).
  - `enum class PlaybackProfileLayer { Group, AlbumDefaults, Global }`
  - `data class ResolvedPlaybackProfile(val settings: PlaybackSettings, val transitionSource: PlaybackProfileLayer, val replayGainSource: PlaybackProfileLayer)`
  - `fun resolvePlaybackProfile(group: PlaybackQueueGroup?, global: PlaybackSettings): ResolvedPlaybackProfile` in `PlaybackProfiles.kt`. Existing `PlaybackProfile.resolveAgainst` stays (used by storage tests) and is reimplemented through the same layering or left as the group-only case.

Resolution rules (from spec):
- Transition: if `group?.shuffled == true` → global, source `Global`. Else group explicit mode → `Group`; else, for album groups, `albumDefaults` explicit mode → `AlbumDefaults`; else `Global`.
- Crossfade duration when winning mode is Crossfade: winning layer's explicit duration → `albumDefaults.crossfadeDurationSeconds` if `albumDefaults.transitionMode == Crossfade` → `global.crossfadeDurationSeconds` if > 0 → `DefaultPlaybackProfileCrossfadeSeconds`.
- ReplayGain (applies even when shuffled): group explicit → album-groups `albumDefaults` explicit → global.
- Playlist/Work groups: as today (group → global).

- [ ] **Step 1: Write failing tests** in `AlbumPlaybackDefaultsTest`:
  - `allInheritDefaultsMatchCurrentBehavior` — album group with empty profile, `PlaybackSettings(crossfadeDurationSeconds = 6, gaplessEnabled = false)` → resolved settings equal global; both sources `Global`.
  - `albumDefaultGaplessOverridesGlobalCrossfade` — defaults `Gapless`, global crossfade 6 → `gaplessEnabled == true`, `crossfadeDurationSeconds == 0`, transitionSource `AlbumDefaults`.
  - `individualTransitionWinsOverDefault` — group `Pause`, defaults `Gapless` → crossfade 0, gapless false, source `Group`.
  - `partialIndividualProfileKeepsDefaultTransition` — group `replayGainMode = Album` only, defaults `Gapless` → gapless (source `AlbumDefaults`), `ReplayGainMode.Album` (source `Group`).
  - `crossfadeDurationFallbacks` — group Crossfade null duration + defaults Crossfade 8 → 8; group Crossfade null + defaults Gapless + global 4 → 4; all empty, global 0 → 5.
  - `shuffledAlbumIgnoresTransitionsButKeepsReplayGain` — `shuffled = true`, group `Gapless`+`Track`, defaults `Gapless`+`Album`, global crossfade 6 → crossfade 6 (source `Global`), replayGain `Track` (source `Group`); same with empty group profile → `ReplayGainMode.Album` (source `AlbumDefaults`).
  - `playlistGroupIgnoresAlbumDefaults` — playlist target, defaults `Gapless`, global crossfade 6 → crossfade 6.
  - `noGroupUsesGlobal`.
- [ ] **Step 2: Write failing settings tests**:
  - `SettingsSyncMappingTest.albumDefaultsRoundTrip` — export then import a snapshot with `albumDefaults = PlaybackProfile(Crossfade, 8, Album)` → equal after import.
  - `SettingsSyncDocumentTest.decodesOlderPlaybackSettingsWithoutAlbumDefaults` — JSON without the key → `albumDefaults == PlaybackProfile()`.
  - `SettingsSyncDocumentTest.normalizesImportedAlbumDefaults` — `{transitionMode: Gapless, crossfadeDurationSeconds: 30}` → duration null; `{Crossfade, 30}` → 12.
- [ ] **Step 3: Run and confirm failures**

Run: `./gradlew :core:domain:jvmTest --tests 'app.naviamp.domain.playback.AlbumPlaybackDefaultsTest' --tests 'app.naviamp.domain.settings.SettingsSync*'`
Expected: compilation failure (unresolved `albumDefaults`, `resolvePlaybackProfile`).

- [ ] **Step 4: Implement** the fields, normalization and `resolvePlaybackProfile`. Check that the import path actually calls `PlaybackSettings.normalized()`; if it does not, normalize there.
- [ ] **Step 5: Run the command from Step 3** — expected PASS; then `./gradlew :core:domain:jvmTest` — PASS.
- [ ] **Step 6: Commit** `git commit -m "Add album playback defaults model and resolver (#522)"`

### Task 2: Engine adapter, settings re-prepare and diagnostics

**Files:**
- Modify: `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCorePlaybackEngineAdapter.kt` (`effectivePlaybackSettingsForTrack`, `effectivePlaybackSettingsForTransition`, `NaviampCorePlaybackEngineSettings.apply`, `NaviampCoreActivePlaybackProfile.resolve`)
- Modify: `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCorePlaybackController.kt` (`playbackProfileDiagnosticRows`)
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampDiagnosticLocalization.kt` (`NaviampDiagnosticValue`)
- Test: existing adapter/settings tests in `core/presentation/src/commonTest` (find the #665 test via `git show 77efeb114 --stat`); `NaviampCorePlaybackControllerTest`

**Interfaces:**
- Consumes: `resolvePlaybackProfile(group, global)`, `PlaybackProfileLayer`.
- Produces: `NaviampDiagnosticValue.AlbumPlaybackDefault` ("Album playback default") with string `diagnostics_album_playback_default`.

- [ ] **Step 1: Write failing tests**:
  - `albumDefaultGaplessAppliesInsideAlbumGroup` — adapter with global crossfade 6, defaults Gapless, album-group queue → engine receives crossfade 0 for the in-album transition; at the group's last track → 6.
  - `albumDefaultsChangeInvalidatesPreparedTransition` — modelled on the #665 test: change only `albumDefaults.transitionMode` while inside an album group → prepared next is invalidated and re-prepared.
  - `diagnosticsReportAlbumDefaultSource` — `playbackProfileDiagnosticRows` shows "Next transition source" = `AlbumPlaybackDefault` when the default wins.
- [ ] **Step 2: Run** `./gradlew :core:presentation:jvmTest --tests '*PlaybackEngine*' --tests '*PlaybackControllerTest*'` — expected FAIL.
- [ ] **Step 3: Implement**: replace `group?.profile?.resolveAgainst(global)` call sites with `resolvePlaybackProfile(group, global).settings`. In `apply`, `transitionChanged` must also be true when `current.albumDefaults != normalized.albumDefaults`. Map `transitionSource` to diagnostic values: `Group` → `CustomGroupProfile`, `AlbumDefaults` → `AlbumPlaybackDefault`, `Global` inside a group → `GroupInheritsGlobal`. Add the string in all locales.
- [ ] **Step 4: Run Step 2's command** — PASS; then `./gradlew :core:presentation:jvmTest` — PASS.
- [ ] **Step 5: Commit** `"Resolve album playback defaults during playback (#522)"`

### Task 3: Queue actions (shuffle start, Connect play next)

**Files:**
- Modify: `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCoreMediaTransactions.kt` (`NaviampCoreQueuePlaybackController.play`, `.playNext`, `NaviampCoreMediaTransactions`)
- Modify: `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCoreConnectCatalogController.kt` (`queue`)
- Test: `core/presentation/src/commonTest/kotlin/app/naviamp/presentation/NaviampCoreAlbumPlaybackProfileTest.kt`

**Interfaces:**
- Produces:
  - `NaviampCoreQueuePlaybackController.playNext(tracks, groupTarget, groupLabel, groupProfile: PlaybackProfile? = null)`.
  - `NaviampCoreMediaTransactions.playAlbumNext(album: Album, tracks: List<Track>, profile: PlaybackProfile? = null)`.
  - Shuffled `play` now builds the group with the saved/override profile and `shuffled = true` (was empty profile).

- [ ] **Step 1: Write failing tests**:
  - `shuffledAlbumStartKeepsProfileMarkedShuffled` — `playAlbum(shuffle = true)` with saved profile `Gapless`+`Track` → group `shuffled == true`, profile preserved.
  - `startingInsideAlbumCreatesAlbumGroup` — `playAlbum(index = 3)` → one album group covering all tracks, current index 3.
  - `connectPlayNextAlbumCreatesAlbumGroup` — `NaviampConnectQueueMedia(Album, PlayNext)` → inserted range has an album group carrying the Connect profile.
  - `playlistAndRadioNeverUseAlbumDefaults` — with defaults Gapless and global crossfade 6: playlist of one whole album, `play(tracks)` of adjacent same-album tracks, and track radio → resolved transition crossfade 6 for every adjacent pair.
- [ ] **Step 2: Run** `./gradlew :core:presentation:jvmTest --tests '*AlbumPlaybackProfileTest*'` — FAIL.
- [ ] **Step 3: Implement**; in `NaviampCoreConnectCatalogController.queue`, handle `PlayNext` + `Album` like `AddToQueue` + `Album` but via `media.playAlbumNext`.
- [ ] **Step 4: Run Step 2's command** — PASS.
- [ ] **Step 5: Commit** `"Apply album context to shuffled starts and Connect play next (#522)"`

### Task 4: Keep groups through the Now Playing shuffle toggle

**Files:**
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/queue/PlaybackQueue.kt` (`shuffleUpcoming`, `restoreUpcoming`, `toggleUpcomingShuffle`, `UpcomingShuffleToggle`)
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/queue/UpcomingShufflePolicy.kt`
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/playback/PlaybackQueueMutationManager.kt`, `PlaybackQueueManager.kt`, `PlaybackQueueController.kt` (`PlaybackShuffleToggle`), `PlaybackQueueUpdates.kt` (`PlaybackShuffleUpdate`)
- Modify: `core/app/src/commonMain/kotlin/app/naviamp/app/NaviampLivePlaybackController.kt`, `NaviampPlaybackQueueCoordinator.kt`
- Modify (type only): `core/presentation/.../NaviampCoreNowPlayingPresenter.kt`, `NaviampCoreQueueUndoController.kt`, `NaviampCorePlaybackController.kt`, `NaviampCoreConnectTargetSnapshot.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/queue/PlaybackQueueTest.kt`, `UpcomingShufflePolicyTest.kt`; `core/app/src/commonTest/.../NaviampPlaybackQueueCoordinatorTest.kt`

**Interfaces:**
- Produces:
  - `data class UpcomingShuffleSnapshot(val tracks: List<Track>, val groups: List<PlaybackQueueGroup> = emptyList())` in `PlaybackQueue.kt`; `groups` are indexed relative to `tracks` (0-based). Replaces `List<Track>?` everywhere the shuffled snapshot is passed or stored (`shuffledSnapshot`, `shuffledUpNextSnapshot`), still nullable.
  - `UpcomingShufflePolicy.selectIndexOrder(tracks: List<Track>): List<Int>` — a permutation of `tracks.indices` with the same acceptability rules as `selectOrder` (differs from identity and from the previous order); `selectOrder` delegates to it.
  - `shuffleUpcoming` keeps groups: remap with `afterReordering` and set `shuffled = true` on every group whose range intersects the shuffled tail; capture the original tail groups (re-based to 0) in the snapshot.
  - `restoreUpcoming(snapshot: UpcomingShuffleSnapshot)` puts back `snapshot.tracks` after the current track and Play next prefix, keeps groups covering `0..currentIndex + playNextCount`, and appends `snapshot.groups` offset by the tail start with `shuffled = false`.
  - Connect handoff (`NaviampCorePlaybackController` ~line 326) builds `UpcomingShuffleSnapshot(handedOffQueue.upNext())` with no groups.

- [ ] **Step 1: Write failing tests** in `PlaybackQueueTest`:
  - `shuffleKeepsAlbumGroupsAsShuffledRuns` — 6-track album group, current 0, shuffle → every upcoming index is in a group with `shuffled == true`; the current track's group still covers index 0; no two adjacent upcoming tracks share a run unless they were adjacent originally.
  - `unshuffleRestoresOriginalGroups` — shuffle then toggle back → groups equal the original (ids, ranges, profiles, `shuffled == false`).
  - `restoreAfterAdvancingRebasesOriginalGroups` — shuffle, advance current index by 2, toggle back → snapshot groups start after the new current track and Play next prefix.
  - `mixedAlbumAndPlaylistGroupsRoundTrip` — album group then playlist group; round trip keeps both targets.
  - `UpcomingShufflePolicyTest.selectIndexOrderIsPermutationAndAvoidsIdentity`.
- [ ] **Step 2: Run** `./gradlew :core:domain:jvmTest --tests '*PlaybackQueueTest*' --tests '*UpcomingShufflePolicyTest*'` — FAIL.
- [ ] **Step 3: Implement** the domain changes, then update the type through the manager/controller/coordinator chain and presentation call sites (null checks stay `!= null`).
- [ ] **Step 4: Run** `./gradlew :core:domain:jvmTest :core:app:jvmTest :core:presentation:jvmTest` — PASS (update existing shuffle tests only for the new snapshot type, not their expectations, except assertions that groups are emptied).
- [ ] **Step 5: Commit** `"Keep queue groups when toggling shuffle in Now Playing (#522)"`

### Task 5: Connect shuffled-group wire field

**Files:**
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/connect/NaviampConnectProtocol.kt` (`NaviampConnectQueueGroup`)
- Modify: `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCoreConnectTargetSnapshot.kt` (group mapping ~line 183)
- Modify: `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCorePlaybackController.kt` (handoff rebuild ~line 285)
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/connect/NaviampConnectProtocolTest.kt`, `core/presentation/src/commonTest/.../NaviampCoreConnectTargetSnapshotFactoryTest.kt`

**Interfaces:**
- Produces: `NaviampConnectQueueGroup.shuffled: Boolean = false`.

- [ ] **Step 1: Write failing tests**:
  - `shuffledGroupSendsTransitionCleared` — snapshot of a shuffled album group with profile `Gapless`+`Album` → wire `shuffled = true`, `playbackProfile.transitionMode == Inherit`, `replayGainMode == Album`.
  - `olderDecoderIgnoresShuffledFlag` — encode a group with `shuffled = true`, decode with a copy of the protocol `Json` into a local `@Serializable` class without the field → succeeds.
  - `handoffRebuildKeepsShuffledFlag` — handoff command with a shuffled group → rebuilt `PlaybackQueueGroup.shuffled == true`.
- [ ] **Step 2: Run** `./gradlew :core:domain:jvmTest --tests '*ConnectProtocolTest*' && ./gradlew :core:presentation:jvmTest --tests '*ConnectTargetSnapshot*' --tests '*PlaybackControllerTest*'` — FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run Step 2's command** — PASS.
- [ ] **Step 5: Commit** `"Carry shuffled queue groups through Connect handoff (#522)"`

### Task 6: Settings and profile editor UI

**Files:**
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampPlaybackProfileUi.kt` (`PlaybackProfileDialog`)
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampAlbumDetailUi.kt` (~line 397) and the album detail state that feeds it
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampSettingsUi.kt` (`GaplessCrossfadeSettings`)
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampTelevisionSettings.kt` (after the crossfade item ~line 913)
- Modify: all 18 `strings.xml`
- Test: `core/ui/src/jvmTest/kotlin/app/naviamp/ui/NaviampAlbumPlaybackDefaultsUiTest.kt` (new; follow `NaviampSleepTimerFadeSettingsUiTest`)

**Interfaces:**
- Consumes: `PlaybackSettings.albumDefaults`.
- Produces: `PlaybackProfileDialog(..., inheritedFrom: PlaybackProfileInheritance = PlaybackProfileInheritance.Global)` where `sealed interface PlaybackProfileInheritance { data object Global; data class AlbumDefaults(val defaults: PlaybackProfile) }`. With `AlbumDefaults`, Inherit choices read `Album default (%1$s)` (value = the default's mode label, or "global setting" when the default is also Inherit) and the reset button reads "Use album defaults". The album-defaults editor in Settings uses `Global` with Inherit labelled "Use global setting".

New strings (English; translate for every locale):
- `settings_album_playback_title` — "Album playback"
- `settings_album_playback_subtitle` — "Applies when you play an album. An album's own settings override these."
- `settings_album_playback_use_global` — "Use global setting"
- `ui2_album_default_value` — "Album default (%1$s)"
- `ui2_album_default_global` — "global setting"
- `ui2_use_album_defaults` — "Use album defaults"
- Reuse `settings_crossfade_strict_rate_matching_*` for the Strict dialog unless its message names the global crossfade; then add `settings_album_playback_strict_crossfade_message`.

- [ ] **Step 1: Write failing UI tests**:
  - `albumPlaybackRowOpensDefaultsEditor` — Gapless/crossfade settings show "Album playback"; choosing Gapless calls `onPlaybackSettingsChanged` with `albumDefaults.transitionMode == Gapless`.
  - `albumDefaultsCrossfadeUnderStrictShowsDialog` — Strict on, choose Crossfade in album defaults → strict dialog shown, settings unchanged until confirmed.
  - `albumProfileEditorShowsAlbumDefaultLabel` — dialog with `AlbumDefaults(PlaybackProfile(Gapless))` shows "Album default (Gapless)" and "Use album defaults"; playlist dialog still shows "Use global settings".
- [ ] **Step 2: Run** `./gradlew :core:ui:jvmTest --tests '*AlbumPlaybackDefaultsUiTest*'` — FAIL.
- [ ] **Step 3: Implement**, including the TV settings row, and pass `albumDefaults` from shell playback settings to album detail.
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest` — PASS (includes the untranslated-literal and translation-coverage checks).
- [ ] **Step 5: Commit** `"Add album playback settings and album default labels (#522)"`

### Task 7: Cross-platform verification

- [ ] **Step 1:** `./gradlew :core:domain:jvmTest :core:app:jvmTest :core:presentation:jvmTest :core:storage:jvmTest :core:ui:jvmTest` — all PASS.
- [ ] **Step 2:** `./gradlew :core:ui:compileKotlinIosArm64 :core:ui:compileKotlinIosSimulatorArm64 :core:app:compileKotlinIosArm64 :core:app:testDebugUnitTest verifyCoreFirstArchitecture` — PASS.
- [ ] **Step 3:** `git diff origin/main --stat -- apps/` — expected empty (no platform production changes).
- [ ] **Step 4:** Real playback on Desktop: global crossfade 6 s, album defaults Gapless. Play an album → in-album transitions gapless; transition into the next queue item crossfades; toggle shuffle → crossfades between album tracks; toggle off → gapless again; set an individual album to Crossfade → that album crossfades. Record results in the PR.
- [ ] **Step 5:** Update issue #522 checkboxes and squash local commits into one before the first push.
