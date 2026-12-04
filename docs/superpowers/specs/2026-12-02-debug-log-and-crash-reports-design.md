# Debug Log and Crash Reports — Design

Status: revised after second owner review, awaiting approval
Date: 2026-12-02

## Intent

A German user reported that opening Library → Albums closes Naviamp on v2.11+ while v2.10 works.
The crash could not be reproduced on Android 12, 14 (2 GB RAM) or 17, in English or German, with a
~3,600-album Navidrome library. Without the user's stack trace the cause is a guess, and today the
app gives users no way to capture one.

Settings → Debugging → **Debug logging** (`PlaybackSettings.debugLoggingEnabled`) is a device-local
setting: settings sync and Connect provisioning keep the receiving device's own value, and the
portable document carries only the default. Nothing in the app reads it; it has been inert since at
least v2.7.1. Core has no logging layer: Android writes two `Log.w` lines, Desktop prints failed Core
commands to stderr, and many failures are swallowed with `catch (_: Exception)`.

This work makes the switch useful: Naviamp always keeps a record of the last unexpected exit, records
what led up to problems, and lets the user inspect and send a report themselves. The first concrete
success is answering the Albums reporter's question with a real stack trace.

## Goals

1. **Attempt to capture supported unexpected exits regardless of the Debug logging setting**:
   exception type, stack frames and cause chain, time, and the safe context below.
2. **Debug logging on** = a detailed, byte-bounded, rotating log of what the app did.
3. **Debug logging off** = warnings and errors are still kept in the same bounded log, so a crash
   report has some lead-up context for users who never turned it on.
4. **User-controlled sharing**: from Settings → Debugging the user can preview, copy, share (mobile)
   or save (Desktop), and clear the report. Nothing is ever uploaded automatically.
5. **Next-launch prompt** *(owner: keep)*: after an unexpected exit, the next launch shows a
   one-time notice with an action that opens the report preview.
6. **Android exit reasons**: on Android 11+ (API 30+), use `ApplicationExitInfo` to record a previous
   native crash, ANR or low-memory kill — the "app just closes" cases the JVM handler cannot see.

## Non-goals

- Remote crash reporting, telemetry, or any network upload.
- Capturing native (BASS/JNI) stack traces directly; Android's exit reason is the only native signal.
- Fixing the Library → Albums crash itself. That needs the report this work enables.
- Fixing the Android Debugging page's "Diagnostics will appear after the app initializes." text
  while Stats for Nerds has data (separate issue).
- Plex HTTP call logging *(owner)*.

## Anti-goals (failure even if it "works")

- The report exposes account or network identity (see Privacy).
- Crash capture itself prevents the previous handler from running, so the OS, Play Console vitals or
  iOS termination no longer see the crash.
- Memory or disk use grows without a byte bound, or idle logging costs noticeable CPU or battery.
- The same incident re-prompts on every launch, or an older OS record hides a newer stack trace.
- What the user previewed differs from what is shared.
- Logging logic is duplicated per platform.

## Privacy

### Rules (owner decisions)

**Allowed:** app version and build, OS name and version, device manufacturer and model, CPU ABI,
current route, provider *type* and server *version*, counts, timings and outcomes, exception
*types*, stack frames and cause chains, explicitly allowed music IDs, and **music metadata** —
track, artist, album, playlist, genre and radio-station names. The owner wants metadata kept because
the Albums crash may be data-dependent.

**Never written:** server URLs or hosts, usernames, passwords, tokens, API keys, auth headers,
query strings, source IDs, provider cache namespaces, IP or MAC addresses, Wi-Fi names, emails,
device identifiers, and file paths containing the OS user name.

**Precedence:** the exclusions win. If music metadata itself contains an email address, URL, IP
address or other excluded value, that value is redacted inside the metadata string while the rest
of the metadata is kept.

### Safe-by-construction logging

Privacy comes primarily from **what may be logged**, not from scrubbing free text afterwards:

- **Structured events, not free text.** A log entry is a typed event: an event name, a level, and
  named fields whose types say how they are rendered. Field kinds are: `MusicText` (metadata, passes
  the exclusion filter), `MusicId` (an explicitly allowed library ID), `Count`, `Duration`,
  `Outcome`/`Status`, `Route`, `EnumName`, and `ErrorType`. There is no "arbitrary string" field
  kind for provider or network data.
- **Provider calls are structured events.** Navidrome and Jellyfin each emit
  `ProviderCall(provider, endpoint, musicIds, status, durationMs, errorType?)` where `endpoint` is a
  name from a per-provider allow-list (for example Navidrome `getAlbumList2`, Jellyfin `Items`), and
  `musicIds` holds only IDs the provider code explicitly marks as album/artist/track/playlist IDs.
  **No URL, path, query or header is ever logged.** This also replaces Navidrome's existing
  `NavidromeApiCallHistory` retention of unrecognized query values for logging purposes; that
  history's own display in Stats for Nerds is left as is unless it feeds the report, in which case it
  goes through the same structured event.
- **Exceptions keep shape, never text.** For every throwable in the chain, record the exception
  class name and stack frames (class, method, file, line). `throwable.message` is **omitted for
  every exception type**, with no allow-list: any type can carry a caller-supplied string. Where a
  Naviamp call site needs to explain a failure, it logs a fixed **diagnostic code** (an enum field,
  for example `AlbumIndexRefreshFailed`) alongside the exception shape.
- **Android exit descriptions are never logged.** `ApplicationExitInfo.description` is free-form
  and is dropped; only the structured reason, importance, status, pid and timestamp are used.
- **Exclusion filter (defense in depth).** Every rendered `MusicText` field passes one common filter
  for URLs, hosts, IPs, MACs, emails, credential-shaped tokens and home-directory paths, plus known
  values (active and saved connections' hosts and usernames) once connections have loaded. No other
  free text reaches the log, so the filter is never the only protection, including before
  connections load.

The user always sees the exact report text before sharing.

## Approaches considered

| Approach | Trade-off |
|----------|-----------|
| **A. Own small logger in Core writing plain rotating text files** *(chosen)* | ~300 lines to own. Plain files survive a crash, attach cleanly to a GitHub issue, and per-platform code is limited to file I/O, the fatal hook, exit-reason reading, and share/save. |
| B. Kermit plus our own privacy, crash capture and UI | Adds a dependency yet leaves the hard parts to us. |
| C. Log rows in the SQLDelight database | Easy queries, but unreliable while the process is dying, and needs a migration. |

The owner chose **A**.

## Design

### Common ownership (core)

All policy lives in common code, per AGENTS.md:

- **`NaviampLog`** (in `core:domain`, package `app.naviamp.domain.diagnostics`, so providers and
  every Core module can use it) accepts structured events. Debug/info events are dropped at the call
  site unless Debug logging is on; warn/error are always kept.
- **Rendering** turns an event into one redacted text line: ISO-8601 UTC time, level, event name,
  fields. Rendering happens **once, when the event is accepted**; only rendered, redacted text is
  stored in memory or on disk.
- **Byte budgets** (explicit truncation, never unbounded):
  - Single entry: ≤ 4 KB rendered. Stack traces keep the top frames of each cause and a
    `… N more frames` marker; the cause chain is capped (for example 8 causes).
  - Pending write queue: ≤ 256 KB, of which a small fixed reserve holds one coalesced
    `dropped N entries (debug a, info b, warn c, error d)` marker. On overflow, evict the oldest
    pending debug/info entries first, then the oldest warn, and **as a last resort the oldest error**,
    so an error-only flood (for example a repeating playback or provider failure) still neither
    exceeds the budget nor blocks the caller. The marker's counts are updated in place, never
    appended per drop.
  - In-memory ring: ≤ 128 KB of rendered text (oldest evicted).
  - Log files: rotate **before** a write would exceed 512 KB per file; two files, ≤ 1 MB total.
  - Crash report file: ≤ 256 KB (header + crash + tail of the ring, truncated to fit).
- **Writer**: a single background writer batches the queue to the rotating files. It never blocks
  the caller.

### Crash capture (best effort, must never break the crash)

- **Installed first.** Each host installs the fatal hook as early as possible, **before Core
  initialization**, so crashes during startup are covered. Header fields not yet known (provider,
  server version, route, library counts) are simply omitted.
- **Pre-rendered snapshot.** Core keeps an always-current, already-redacted *crash context
  snapshot* (header text + a reference to the ring's rendered text) that the hook reads without
  allocating much or taking locks. The hook never waits on the ordinary writer or its queue.
- **Write atomically.** The hook renders the throwable with the same shape-not-text rules, builds the
  report from the snapshot, writes it to `last-crash.tmp`, then atomically replaces
  `last-crash.txt`. A partial write can never leave a corrupt report.
- **Always hand off.** The entire capture is wrapped so that any failure — including
  `OutOfMemoryError`, a crash inside the logger, or a failed file write — is caught and abandoned,
  and the previous handler is **always** invoked (Android/Desktop: the previously installed
  `Thread.UncaughtExceptionHandler`; iOS: the previous hook and normal termination).
- **iOS boundaries.** The Kotlin/Native `setUnhandledExceptionHook` covers unhandled Kotlin
  exceptions that escape to the Kotlin/Native runtime (Kotlin code on any Kotlin thread, and Kotlin
  exceptions propagating out of Kotlin entry points called from Swift). It does **not** cover
  Objective-C/Swift exceptions or native signals. The hook chains to any previously installed hook
  and must not change termination behavior: after recording, the process still terminates as it
  would have.

### Incidents and the next-launch prompt

- **Incident identity.** Each recorded exit gets a stable ID: for a captured exception, a UUID plus
  timestamp **and the crashing process's pid**, all persisted locally with the report (the pid is
  device-local metadata used only for matching and is not shown in the shared report); for an
  Android exit record, its `ApplicationExitInfo` timestamp + pid + reason.
- **Acknowledgement is persisted.** A device-local store keeps the newest *acknowledged* incident ID
  and timestamp, and the newest *seen* Android exit timestamp. The prompt shows only for an incident
  newer than the acknowledged one; dismissing or opening the prompt acknowledges it. The report
  stays available in Settings → Debugging until cleared.
- **Precedence.** One "last unexpected incident" at a time. When an Android exit record matches a
  captured exception (same pid, a crash reason, within a few seconds), the OS details are **added to
  the existing incident**: its UUID, stack trace and acknowledgement state are kept unchanged, so a
  matching record arriving after the user acknowledged the crash never re-prompts. An **older** OS
  record can never replace a **newer** captured report. Only another *prompting* exit (see below)
  that is newer can become the last unexpected incident.
- **Background reclaims never replace the incident.** Non-prompting exits (background low-memory
  or other reclaims, user-requested stops, self-exits, package updates) are written to the ordinary
  log only and cannot replace or modify the last unexpected incident.
- **First launch after upgrade.** On the first launch of the build that introduces this feature,
  Android exit records older than install/upgrade time are marked seen without prompting, so users
  are not prompted for exits from before the feature existed.
- **Which exits prompt.** Prompt for: captured uncaught exceptions; Android `REASON_CRASH`,
  `REASON_CRASH_NATIVE`, `REASON_ANR`; and `REASON_LOW_MEMORY` only when the process was in the
  foreground (importance foreground/visible) at exit. Background reclaims (`REASON_LOW_MEMORY` or
  `REASON_OTHER` while cached/background, `REASON_USER_REQUESTED`, `REASON_EXIT_SELF`, package updates)
  are logged but never prompt.
- **Wording.** The prompt distinguishes the cases: "Naviamp closed unexpectedly" (crash/native/ANR)
  versus "Android closed Naviamp while it was in use, likely to free memory" (foreground low-memory
  kill). Strings live in `strings.xml` and every maintained translation.

### Report, preview, share, clear

- **Immutable snapshot.** Opening the preview builds one immutable report snapshot (header + last
  incident + current log text at that moment). Copy, share and save all send exactly that snapshot,
  even if new events arrive while the preview is open.
- **Header**: app version/build, OS + version, device manufacturer/model, ABI, provider type and
  server version, current route, Debug logging state, library counts.
- **Clear** removes the log files, the in-memory ring, the pending queue, `last-crash.txt` and the
  stored incident, and marks the current incident acknowledged. Clear bumps a **generation number**
  and is **serialized with file writes** (one lock or single-threaded writer owns both appends and
  deletion): the writer checks the generation and appends under the same serialization, so a write
  that passed its check before Clear either finishes before deletion starts (and is then deleted) or
  is discarded. Clear reports completion only after any older in-flight write has finished and its
  data is gone. Clear also **invalidates any open preview snapshot**, so it cannot be copied, shared
  or saved afterward.
- **Debugging UI** (`NaviampSettingsUi.kt`, Debugging category): a "Debug log" section showing the
  last incident's time and type (if any), with Preview, Copy, Share (Android/iOS) or Save (Desktop),
  and Clear. Preview is a scrollable monospace screen of the snapshot.

### Settings

`debugLoggingEnabled` stays device-local exactly as today. Add tests that importing a settings
export, and Connect provisioning, leave the local logging choice unchanged, and that the portable
document still carries only the default.

### Platform effects (thin adapters only)

Each platform implements small shared contracts and nothing else:

- **File I/O**: append, read, rotate, atomic replace, delete in an app-private, non-backed-up
  directory. Android and Desktop may share a `jvmAndAndroid` `java.io.File` implementation; iOS uses
  Application Support via Foundation.
- **Fatal hook**: Android/Desktop `Thread.setDefaultUncaughtExceptionHandler` (chaining); iOS
  `setUnhandledExceptionHook` (chaining). Installed before Core starts.
- **Android exit records**: read `ActivityManager.getHistoricalProcessExitReasons` (API 30+) once per
  launch and pass reason, importance, status, pid and timestamp to Core (never the free-form
  description). Core decides everything else.
- **Share/save**: Android share sheet (`ACTION_SEND`), iOS `UIActivityViewController`, Desktop native
  save dialog. Copy uses Compose's common clipboard API.

### Initial instrumentation

Kept patch-sized; this is what gets trimmed first if needed:

- Core command dispatch failures (**always**) — replaces Desktop's stderr print.
- Route and library-view changes.
- Library catalog and album-index loads: counts, timings, failures (**always** on failure),
  including the `catch (_: Exception)` in `NaviampCoreCatalogController.refreshAlbumIndex`.
- Navidrome and Jellyfin `ProviderCall` events.
- Artwork decode failures (**always**) with the item title (`MusicText`) and decode size.
- Playback engine errors.

## Release

*(Owner: ship in a v2.12.x patch.)* Follow the repository's hotfix path
(`docs/development-workflow.md` → Hotfixes): branch from the **`v2.12.1` tag**, not `main` (`main`
is 63 commits ahead with unrelated changes such as the Connect device picker and download work).
Use one GitHub issue, milestone and PR for the patch, release v2.12.2 from that branch, then carry
the same change into `main` in a follow-up PR, adapting to `main`'s APIs there (for example the
bottom-notice consolidation for #761 if it has landed). The implementation therefore targets the
notice, settings and diagnostics APIs **as they exist at v2.12.1**.

The release itself — About-page changelog and its regression test, GitHub release notes and
Announcement, README/website audit — follows AGENTS.md as a separate step after the patch PR is
accepted. Redaction, crash capture and the prompt are never trimmed to meet the timeline.

## Testing

### Common tests

- Event rendering per field kind; exclusion filter (URLs, hosts, IPs, MACs, emails, tokens,
  home paths, known values) including inside music metadata; music metadata otherwise preserved.
- Exception rendering: types, frames and cause chain; `message` omitted for every type; diagnostic
  codes rendered; Android exit description never rendered.
- Byte budgets: entry truncation, queue overflow order and coalesced marker, **an error-only flood**
  that stays within budget without blocking, ring eviction, rotation before exceeding the file
  budget, crash-file cap.
- Crash path: capture failure (simulated write failure and simulated OOM) still invokes the previous
  handler; atomic replace leaves either the old or the new report, never a partial one.
- Incidents: stable IDs (UUID, timestamp, pid), acknowledgement persisted across relaunch,
  first-launch-after-upgrade suppression, prompt criteria and wording per Android reason.
- **Incident sequence:** capture an Albums crash → acknowledge it → receive the matching Android
  exit record → observe a later background reclaim. The original stack, UUID and acknowledgement
  remain, no second prompt appears, and the reclaim appears only in the ordinary log.
- Snapshot immutability.
- **Clear race:** pause a writer after its generation check, invoke Clear, resume the writer; Clear
  completes only after the write is resolved, and reopening the preview shows none of the cleared
  content. An open preview is invalidated by Clear.
- Settings: import and Connect provisioning keep the local logging choice.
- Compile and test common code for Android, JVM/Desktop and iOS before host wiring.

### Release-build acceptance test (answers the reporter's question)

On a **minified Android release build**, with **Debug logging off**:

1. Force a known exception on the Library → Albums path (via a test-only trigger that is not present
   in the shipped build, or a debug-signed release-variant build with a test hook).
2. Relaunch: the "Naviamp closed unexpectedly" prompt appears.
3. Open the preview, share the report, and confirm it contains no excluded data.
4. Use the matching packaged `Naviamp-<version>-android-mapping.txt` to retrace the report and
   recover the expected source frame and cause.
5. Relaunch again: the prompt stays dismissed, and the report is still available in Settings →
   Debugging.
6. Confirm the crash still appears in logcat (previous handler ran).

### Other platforms

- **Desktop**: one crash-and-relaunch smoke test (forced exception, report written, prompt on
  relaunch, Save works).
- **iOS**: one crash-and-relaunch smoke test for an unhandled Kotlin exception (report written,
  process still terminates, prompt on relaunch, Share works).

## Left to the builder

- Exact class and file names, and module placement within the rules above.
- Exact budget numbers within the stated bounds, batching interval, and stack-frame truncation counts.
- The initial set of diagnostic codes.
- Per-provider endpoint allow-list contents for Navidrome and Jellyfin.
- Preview layout details, and whether Share sends a file or plain text per platform.
- How the test-only crash trigger is gated so it cannot ship.
