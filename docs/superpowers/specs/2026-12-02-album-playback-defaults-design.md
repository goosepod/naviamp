# Album Playback Defaults

Issue: [goosepod/naviamp#522](https://github.com/goosepod/naviamp/issues/522)
Release-note category: Improvement

## Intent

A listener wants albums they choose deliberately to play straight through as released (for
example gapless), while their global crossfade still applies to everything else. Today that needs
a separate profile on every album. This adds one portable **album playback defaults** level between
the global playback settings and each individual album profile.

Precedence, resolved independently for each setting:

1. The individual album profile, when that setting is explicit.
2. Album playback defaults, when that setting is explicit.
3. Global playback settings.

## Goals

- One shared setting, edited in Settings → Playback, that applies to album playback across all
  devices through export/import and sync.
- Per-setting inheritance: an individual profile that sets only ReplayGain still picks up the
  album-default transition, and vice versa.
- An all-inherit default, so existing users and older exports behave exactly as before.
- It makes the "keep albums played in order gapless" rule from Easy Fade
  ([#349](https://github.com/goosepod/naviamp/issues/349)) possible without per-album profiles:
  set the album-default transition to Gapless.

## Non-goals

- Defaults for playlists. Playlists keep their own individual profiles only.
- Detecting "continuous mix" releases, or any audio analysis (that is Easy Fade).
- Changing how individual album or playlist profiles are stored.

## Anti-goals

- Treating any two adjacent queue entries that share an album ID as album playback. Album context
  comes only from an explicit album action, never from track metadata.
- Applying album transitions to Radio, single-song plays, playlists or mixed queues.
- Putting any resolution logic in a platform module.

## Current state

- `PlaybackProfile` (`core/domain/.../playback/PlaybackProfiles.kt`) has `transitionMode`
  (Inherit/Gapless/Crossfade/Pause), `crossfadeDurationSeconds` and `replayGainMode`
  (Inherit/Off/Track/Album). `resolveAgainst(global)` layers it on top of `PlaybackSettings`.
- Individual profiles are stored per source and target in SQLDelight (`StoragePlaybackProfileStore`)
  and are not part of settings sync.
- `NaviampCoreQueuePlaybackController.play/addToQueue/playNext` copy the saved profile into a
  `PlaybackQueueGroup` covering the album's tracks. When shuffling, the group is still created with
  its album target but gets an empty profile.
- `NaviampCorePlaybackEngineAdapter` resolves per-track settings with `groupAt(index)` (ReplayGain)
  and transitions with `groupForTransition`, which only returns a group when both tracks are inside
  it. The change from an album to whatever follows already uses global settings.
- `playbackProfileDiagnosticRows` in `NaviampCorePlaybackController` shows the resolved profile.
- Naviamp Connect sends the individual profile in its wire form (`NaviampConnectPlaybackProfile`)
  with album and playlist play commands.

## Approaches considered

1. **Live album defaults stored in `PlaybackSettings` (chosen).** Add
   `albumDefaults: PlaybackProfile` to `PlaybackSettings`. Queue groups keep storing only the
   individual profile. Resolution reads album defaults from current settings each time a track
   changes. Export, import and sync inherit the field automatically, old documents decode to the
   all-inherit default, and no database migration is needed. Changing the defaults also affects
   albums already queued, the same way a change to the global settings does.
2. **Snapshot the merged profile into each queue group.** Merge individual profile and defaults
   when the album is queued. Simpler resolution, but changing the defaults does not affect queued
   albums, and the individual profile can no longer be told apart from the default in diagnostics
   or in Connect.
3. **A synthetic "all albums" row in the profile table.** Reuses storage, but the table is per
   source and not synced, so it fails the portability requirement and needs a migration.

## Design

### Model (`core/domain`)

- `PlaybackSettings.albumDefaults: PlaybackProfile = PlaybackProfile()`. `PlaybackSettings.normalized()`
  normalizes it with the existing `PlaybackProfile.normalized()` (crossfade duration clamped to
  1–12 s and kept only when the mode is Crossfade).
- `PlaybackQueueGroup` gains `shuffled: Boolean = false` (serialized with a default, so persisted
  queues from older versions decode). Set when the group comes from a shuffled album action.
- Resolution becomes one shared function, for example
  `resolvePlaybackSettings(group: PlaybackQueueGroup?, global: PlaybackSettings, forTransition: Boolean)`,
  used by the engine adapter and diagnostics instead of calling `profile.resolveAgainst` directly:
  - The *album layer* applies only when `group.target.type == Album`.
  - **Transition** (only used for transitions within the group, as today): individual
    explicit mode → else album-default explicit mode (skipped when `shuffled`) → else global.
  - **Crossfade duration** when the winning mode is Crossfade: that layer's explicit duration →
    the album-default duration, if the album default is also Crossfade → the global duration if
    above 0 → `DefaultPlaybackProfileCrossfadeSeconds`.
  - **ReplayGain**: individual explicit mode → else album-default explicit mode (applied even when
    `shuffled`) → else global.
  - Playlist and work groups ignore album defaults and resolve exactly as today.

### Shuffle (decided with the owner)

A shuffled album no longer plays as released, so album transitions do not apply. ReplayGain is
still useful, so the album-default ReplayGain applies to a shuffled album. For consistency, a
shuffled album's queue group now keeps its individual profile, but its transition is ignored and
only its ReplayGain applies. (Today a shuffled album drops its individual profile entirely; this
is a small, intentional change in behavior.)

### Shuffle toggled in Now Playing (decided with the owner: fix on this branch)

Today `PlaybackQueue.shuffleUpcoming()` and `restoreUpcoming()` set `groups = emptyList()`, so
toggling shuffle drops album context (and individual album and playlist profiles) and turning it
off does not bring it back. This branch fixes it:

- Shuffling the upcoming tracks keeps their groups: mark each affected group `shuffled = true` and
  remap them with the existing `afterReordering` helper. Shuffled album groups split into
  one-track runs, so within-album transitions stop applying while per-track ReplayGain still
  resolves through the album layer. The current track's group and the Play next prefix keep their
  ranges.
- The shuffle snapshot stores the original upcoming groups along with the tracks. Turning shuffle
  off restores both, with `shuffled = false`, so in-order album playback (album defaults and the
  individual profile) resumes. The snapshot type carries both through `PlaybackQueue`,
  `PlaybackQueueMutationManager`, `PlaybackQueueManager`, `PlaybackQueueController` and
  `NaviampPlaybackQueueCoordinator`, and any persisted copy decodes older track-only snapshots
  (restoring without groups, as today).
- This also stops individual album and playlist profiles being lost on a shuffle toggle, which is
  an existing gap; it is fixed here because it is the same code.

### Where album playback is recognized

Recognized only through existing explicit album actions that create an album-target group:

- Play album and Shuffle album (album detail, Home, search, vehicle surfaces through
  `NaviampVehicleCollectionAccess`, Connect album play).
- Starting playback from a track inside the album's track list (`playAlbum(index = …)`).
- Add album to queue (album detail and Connect `queue_media` AddToQueue).
- Connect `queue_media` PlayNext for an album. Today it calls `media.playNext(tracks)` without a
  group (`NaviampCoreConnectCatalogController`), unlike AddToQueue; it will create an album group
  the same way, so individual profiles and album defaults both apply. *(Builder-check call.)* No new
  Play next control is added to album detail.

Not album playback: single songs, playlists (even if they contain a whole album), Radio, Sonic mix,
recent-radio replays, and any queue that only happens to contain adjacent tracks with the same
album ID.

Boundaries: the transition out of the album's last track into the next queue entry, and into an
album's first track, uses whatever applied before this change (global, or the neighbouring group's
rules through `groupForTransition`). Queue edits keep working as they do today: inserting inside an
album splits its group, and reordering splits it into runs; each run still counts as album playback.

### Naviamp Connect

The controller keeps sending only the individual profile. The target resolves album defaults from
its own settings (normally the same through sync).

Queue handoff sends groups as `NaviampConnectQueueGroup`, which has no shuffle flag. *(Builder-check
call.)* Add an optional `shuffled: Boolean = false` field to the wire group and carry it into the
rebuilt `PlaybackQueueGroup` (`NaviampCorePlaybackController`). For older targets, which ignore the
field, a shuffled group is sent with its individual transition cleared to Inherit (ReplayGain kept),
so an old target never applies an album transition to a shuffled album. Verify that older decoders
tolerate the unknown field and add a compatibility test.

### UI (`core/ui`)

- Settings → Playback (and the matching TV settings) gets an **Album playback** section with:
  Transition (Use global setting / Gapless / Crossfade / Pause), Crossfade length (shown only for
  Crossfade, same 1–12 s range), ReplayGain (Use global setting / Off / Track / Album), and a short
  explanation that these apply when you play an album, and that an album's own settings override
  them.
- In the individual album profile editor (`NaviampPlaybackProfileUi.kt`), the Inherit choice reads
  "Album default (…)" with the value it resolves to, and the "Use global settings" reset button
  becomes "Use album defaults" for albums. The playlist editor keeps "Global" wording.
  *(Builder-check call.)* No separate "follow global" mode is added: an album that needs to differ
  from the album default picks an explicit mode. This avoids new enum values in storage and the
  Connect wire form.
- Clearing an individual album choice back to Inherit returns that setting to the album default.
- All new copy goes in `core/ui/src/commonMain/composeResources/values/strings.xml` and every
  maintained translation.
- Strict sample-rate matching *(builder-check call)*: today only the settings dialogs handle the
  conflict, and individual profiles ignore Strict. Album defaults follow individual profiles: no
  playback-time or import enforcement, and turning Strict on does not change album defaults.
  Choosing Crossfade in the Album playback section while Strict is on shows the existing
  "turn off Strict?" dialog (`settings_sample_rate_matching_strict_crossfade_*`), with an
  album-specific message string if the current one names the global setting.

### Diagnostics

`playbackProfileDiagnosticRows` reports which layer each resolved value came from (album,
album default or global), so playback problems can be investigated.

### Export, import and sync

`albumDefaults` travels inside `PlaybackSettings`. Tests cover: round-trip preservation, an older
export without the field importing as all-inherit, and normalization of imported out-of-range or
inconsistent values (for example a duration with a non-Crossfade mode).

## Tests

- Common precedence tests: each setting across the three layers, partial individual profiles,
  crossfade-duration fallbacks, playlist groups ignoring album defaults, shuffled album groups
  (no transition, ReplayGain applies), and no group at all.
- Action tests: Play album, start from an inner track, Shuffle, Add to queue and Play next create
  the right group; single songs, playlists and Radio do not get album defaults.
- Boundary tests: transitions into and out of an album group use the global setting.
- Now Playing shuffle toggle: shuffling keeps groups as shuffled one-track runs (ReplayGain only),
  unshuffling restores the original groups and in-order album transitions, mixed album/playlist
  queues, Play next prefix, and decoding an older track-only snapshot.
- Connect handoff of a shuffled album group, to a new target and an old one.
- Changing album defaults during playback re-prepares the next transition (same path as #665).
- Settings export/import/sync round trip and old-export defaults.
- Rendered settings and profile-editor tests for the new controls and "Album default (…)" label.
- Compile shared code for Android, JVM/Desktop and iOS; verify actual gapless album playback with
  global crossfade on in a real app.

## Platform impact

None expected. All behavior is in `core/domain`, `core/presentation` and `core/ui`. Any host change
needs the AGENTS.md placement justification.

## Left to the builder

- Exact names of the resolver function and the layer-source enum for diagnostics.
- Exact layout of the settings section within the existing Playback screen, following its current
  patterns.
