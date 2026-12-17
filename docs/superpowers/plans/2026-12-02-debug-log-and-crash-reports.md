# Debug Log and Crash Reports Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Capture supported unexpected exits and a bounded, privacy-safe debug log in shared Core, and let users preview, copy, share/save and clear a report, prompted once after a crash.

**Architecture:** All policy (structured events, redaction, budgets, writer, crash capture, incidents, report snapshot, UI) lives in `core:domain`, `core:presentation` and `core:ui`. Hosts only provide a log file store, a fatal-exception hook, Android exit records, and a share/save effect. A process-global `NaviampLog` lets providers and the fatal hook reach the same log before Core starts.

**Tech Stack:** Kotlin 2.4.21 Multiplatform (Android, JVM Desktop, iOS), Compose Multiplatform, coroutines 1.11, kotlinx.serialization 1.13, `kotlin.time.Clock`, `kotlin.uuid.Uuid`, kotlin.test + kotlinx-coroutines-test.

**Spec:** `docs/superpowers/specs/2026-12-02-debug-log-and-crash-reports-design.md` (approved). Issue: goosepod/naviamp#763, milestone v2.12.2. Branch `fix/763-debug-log-crash-reports` from tag `v2.12.1` (`4be2a7662`).

## Global Constraints

- Target the code **as it is at v2.12.1**. Do not cherry-pick anything from `main`.
- AGENTS.md "Core Is the Product": policy in common code; platform files only touch a named native boundary. Common source sets must not import `android.`, non-compose `androidx.`, `java.`, `javax.`, `platform.`, `kotlinx.cinterop.` (enforced by `verifyCoreFirstArchitecture`).
- Never log: server URLs/hosts, usernames, passwords, tokens, API keys, auth headers, query strings, source IDs, provider cache namespaces, IP/MAC addresses, Wi-Fi names, emails, device identifiers, home-directory paths, `throwable.message` (any type), `ApplicationExitInfo.description`.
- Allowed: app version/build, OS + version, device manufacturer/model, ABI, route, provider type, server version, counts, durations, outcomes/status codes, exception class names, stack frames, cause chains, `MusicId`s, music metadata (`MusicText`, filtered).
- Exclusions win inside music metadata (redact the excluded span, keep the rest).
- Budgets: entry ≤ 4 KB; pending queue ≤ 256 KB incl. a reserved coalesced drop marker; ring ≤ 128 KB; each log file ≤ 512 KB, two files (`naviamp.log`, `naviamp.1.log`); crash file ≤ 256 KB; **report snapshot ≤ 256 KB** (header + incident + newest log tail) so copy/share stay under Android binder limits.
- Debug/info dropped unless Debug logging is on; warn/error always kept.
- Log directory is app-private and **not backed up** (Android `noBackupFilesDir/logs`; Desktop non-roaming data dir `…/logs`; iOS Application Support (already excluded from backup) `/logs`).
- Every new user-facing string in `core/ui/src/commonMain/composeResources/values/strings.xml` **and all 16 translations** (`ar de es fr hi id it ja ko nl pl pt-rBR ru tr uk zh-rCN`). Log content is not translated.
- No AI attribution in commits, PRs or docs (owner rule): no co-author trailers or tool mentions.
- Test commands: `./gradlew :core:domain:jvmTest`, `:core:presentation:jvmTest`, `:core:ui:jvmTest`, `:core:app:jvmTest`, `:providers:navidrome:jvmTest`, `:providers:jellyfin:jvmTest`, `:apps:android:testDebugUnitTest`, `verifyCoreFirstArchitecture`, and `python scripts/validate-translations.py`. iOS: `:platforms:ios:iosSimulatorArm64Test` on the Mac host.

## Review Focus

1. **A crash during Core startup** (before connections or providers exist): the report must still be written with a partial header and no known-value redaction available — and must contain no message text. Test in Task 3.
2. **Music metadata that is itself a URL or email** (e.g. an album titled `https://x.y/z` or a playlist named `me@mail.com`): excluded span redacted, rest kept. Test in Task 1.
3. **Deep or recursive cause chains / huge stack traces** (e.g. `StackOverflowError`, a cause cycle): rendering must terminate and stay ≤ 4 KB per entry and ≤ 256 KB per crash file. Tests in Tasks 1 and 3.
4. **Opening the preview, then clearing from another path (or a new crash arriving), then pressing Share**: the invalidated snapshot must not be shared. Test in Task 5.
5. **Android exit history containing many old records on first launch after upgrade**: none prompt; only exits after install/upgrade time are considered. Test in Task 4.

---

### Task 1: Structured events, redaction and rendering (`core:domain`)

**Files:**
- Create: `docs/superpowers/specs/2026-12-02-debug-log-and-crash-reports-design.md` (commit the approved spec), this plan.
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/diagnostics/NaviampDiagnosticEvent.kt`
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/diagnostics/NaviampLogRedactor.kt`
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/diagnostics/NaviampLogRendering.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/diagnostics/NaviampLogRedactorTest.kt`, `NaviampLogRenderingTest.kt`

**Interfaces:**
- Produces:
  - `enum class NaviampLogLevel { Debug, Info, Warn, Error }`
  - `enum class NaviampDiagnosticCode` (initial: `CoreCommandFailed`, `AlbumIndexRefreshFailed`, `LibraryScanStatusFailed`, `LibraryLoadFailed`, `ArtworkDecodeFailed`, `PlaybackError`, `ProviderCallFailed`, `PreviousExit`, `LogDropped`)
  - `sealed interface NaviampLogField` with `data class MusicText(val value: String)`, `MusicId(val value: String)`, `Count(val value: Long)`, `DurationMs(val value: Long)`, `Status(val value: Int)`, `Outcome(val success: Boolean)`, `Route(val name: String)`, `EnumName(val value: Enum<*>)`, `TypeName(val value: String)` (code identifiers such as a command class or endpoint name — rendered unquoted, still filtered), `Code(val value: NaviampDiagnosticCode)`, `ErrorType(val throwable: Throwable)`
  - `data class NaviampDiagnosticEvent(val name: String, val level: NaviampLogLevel, val fields: List<Pair<String, NaviampLogField>> = emptyList(), val throwable: Throwable? = null)` — `name` and field keys are compile-time constants at call sites.
  - `class NaviampLogRedactor { fun registerKnownValues(values: Collection<String>); fun clearKnownValues(); fun filter(text: String): String }`
  - `fun renderNaviampThrowable(throwable: Throwable, maxBytes: Int = 4096, maxCauses: Int = 8, maxFramesPerCause: Int = 24): String`
  - `fun renderNaviampLogLine(event: NaviampDiagnosticEvent, epochMillis: Long, redactor: NaviampLogRedactor, maxBytes: Int = 4096): String`

- [ ] **Step 1: Commit the spec and plan**

```bash
git add docs/superpowers
git commit -m "Add the debug log and crash report design and plan (#763)"
```

- [ ] **Step 2: Write failing redactor tests** — `NaviampLogRedactorTest`:
  - `filterRemovesUrlsHostsIpsMacsEmailsAndTokens`: input `"see https://nd.home.lan:4533/rest/x?u=a&t=b 10.0.0.5 fe80::1 aa:bb:cc:dd:ee:ff me@mail.com Bearer abc.def Token=\"xyz\" C:\\Users\\jb\\x /home/jb/x /Users/jb/x"` → contains none of `nd.home.lan`, `10.0.0.5`, `fe80::1`, `aa:bb:cc:dd:ee:ff`, `me@mail.com`, `abc.def`, `xyz`, `jb`; contains `<url>`, `<ip>`, `<mac>`, `<email>`, `<token>`, `<home>`.
  - `filterRemovesRegisteredKnownValuesCaseInsensitively`: register `["navidrome.goosepod.lan", "ursasmar"]`; `"NAVIDROME.goosepod.lan Ursasmar"` → `"<known> <known>"`.
  - `musicMetadataIsKeptExceptExcludedSpans`: `"Sigur Rós – ( )"` unchanged; `"Mix for me@mail.com"` → `"Mix for <email>"`; `"Ärzte: Ü https://a.b/c"` → `"Ärzte: Ü <url>"`.
  - `shortKnownValuesUnderThreeCharactersAreIgnored` (avoid redacting "a"): register `["ab"]`; `"abba"` unchanged.

- [ ] **Step 3: Run** `./gradlew :core:domain:jvmTest --tests '*NaviampLogRedactorTest*'` — Expected: FAIL (unresolved references).

- [ ] **Step 4: Implement `NaviampLogRedactor`** in `NaviampLogRedactor.kt`. Patterns applied in order: URLs (`[a-zA-Z][a-zA-Z0-9+.-]*://\S+`) → `<url>`; emails → `<email>`; MAC (`([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}`) → `<mac>`; IPv4 and IPv6 (incl. `::` forms) → `<ip>`; `Bearer\s+\S+`, `(Token|ApiKey|api_key|X-Emby-Token|X-Plex-Token)\s*[=:]\s*"?[^",\s]+"?` → `<token>`; home paths (`[A-Za-z]:\\Users\\[^\\\s]+`, `/(home|Users)/[^/\s]+`) → `<home>`; then known values (≥ 3 chars, case-insensitive, longest first) → `<known>`. Known values are held in an immutable snapshot swapped atomically (read without locks).

- [ ] **Step 5: Write failing rendering tests** — `NaviampLogRenderingTest`:
  - `throwableRendersTypesFramesAndCausesButNeverMessages`: `IllegalStateException("secret u=me", IOException("https://h/x"))` → contains `java.lang.IllegalStateException`/`IllegalStateException`, `Caused by:`, `IOException`, at least one `at ` frame; contains neither `secret` nor `https://h/x`.
  - `causeCycleTerminates`: two exceptions whose causes point at each other via `initCause` → returns, contains `[cause cycle]`.
  - `hugeTraceIsCappedAt4096Bytes`: throwable with 10,000 synthetic frames (`stackTrace = Array(10000) { … }` on JVM test, or recursion depth in common) → `encodeToByteArray().size <= 4096` and contains `more frames`.
  - `lineHasTimestampLevelNameAndRenderedFields`: event `("library.albums.loaded", Info, ["count" to Count(3572), "ms" to DurationMs(840), "album" to MusicText("Mix for me@mail.com"), "id" to MusicId("al-1"), "code" to Code(AlbumIndexRefreshFailed)])` at epoch `0` → equals `1970-01-01T00:00:00Z I library.albums.loaded count=3572 ms=840 album="Mix for <email>" id=al-1 code=AlbumIndexRefreshFailed`.
  - `lineWithThrowableAppendsRenderedThrowableAndCapsTotal`.

- [ ] **Step 6: Run** `./gradlew :core:domain:jvmTest --tests '*NaviampLogRenderingTest*'` — Expected: FAIL.

- [ ] **Step 7: Implement** `NaviampDiagnosticEvent.kt` and `NaviampLogRendering.kt` with the signatures above. Frames: `throwable.stackTraceToString()` is **not** usable (it includes messages); in common code use `Throwable::class.qualifiedName ?: simpleName` plus frames from a small `expect fun naviampStackFrames(t: Throwable): List<String>` with `actual`s in `core:domain` `jvmMain`/`androidMain` (`t.stackTrace.map { "${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})" }`) and `iosMain` (`t.getStackTrace()` symbol strings, each passed through the redactor's home-path rule). Level letters: `D I W E`. `MusicText` values quoted and filtered; `MusicId` filtered; truncate the whole line to `maxBytes` on a UTF-8 boundary with `…[truncated]`.
  - Note: `core:domain` currently has only `commonMain`; add the `expect`/`actual` source sets via the default hierarchy (`applyDefaultHierarchyTemplate()` is already applied when tvOS is enabled; enable it unconditionally if needed and confirm `verifyCoreFirstArchitecture` passes).

- [ ] **Step 8: Run** `./gradlew :core:domain:jvmTest --tests '*NaviampLog*'` — Expected: PASS. Also `./gradlew :core:domain:compileKotlinIosSimulatorArm64` (on the Mac host if this machine cannot compile iOS) — Expected: BUILD SUCCESSFUL.

- [ ] **Step 9: Commit** `git commit -m "Render privacy-safe structured diagnostic events (#763)"`

---

### Task 2: Budgeted buffer, file store contract and serialized writer (`core:domain`)

**Files:**
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/diagnostics/NaviampLogFileStore.kt`
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/diagnostics/NaviampLogBuffer.kt`
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/diagnostics/NaviampLogWriter.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/diagnostics/NaviampLogBufferTest.kt`, `NaviampLogWriterTest.kt`, plus `FakeNaviampLogFileStore` in commonTest.

**Interfaces:**
- Consumes: Task 1 `NaviampLogLevel`.
- Produces:
  - `interface NaviampLogFileStore { fun append(name: String, text: String); fun read(name: String, maxBytes: Int): String?; fun size(name: String): Long; fun rename(from: String, to: String); fun replaceAtomically(name: String, text: String); fun delete(name: String) }` — names are bare file names inside the store's directory. All methods may throw; callers catch.
  - `object NaviampLogFiles { const val Current = "naviamp.log"; const val Previous = "naviamp.1.log"; const val Crash = "last-crash.txt"; const val CrashTemp = "last-crash.tmp"; const val Incident = "incident.json" }`
  - `class NaviampLogBuffer(ringBytes: Int = 131_072, queueBytes: Int = 262_144, markerReserveBytes: Int = 160) { fun add(line: String, level: NaviampLogLevel); fun drainPending(): List<String>; fun ringText(): String; fun clear(); val generation: Long }` — thread-safe via an atomic immutable state (no blocking).
  - `class NaviampLogWriter(store: NaviampLogFileStore, buffer: NaviampLogBuffer, scope: CoroutineScope, fileBytes: Long = 524_288, batchDelayMs: Long = 500) { fun requestFlush(); suspend fun flushNow(); suspend fun clear(); fun readLogTail(maxBytes: Int): String }` with an internal `Mutex` owning appends, rotation and deletion.
  - Test seam: `internal var beforeAppendForTest: (suspend () -> Unit)?` on `NaviampLogWriter`, invoked after the generation check and before `append`.

- [ ] **Step 1: Write failing buffer tests** — `NaviampLogBufferTest`:
  - `queueEvictsDebugThenInfoThenWarnThenErrorAndCoalescesMarker`: queue 1 KB; add 300-byte lines D, I, W, E, E, E → drained text length ≤ 1024; the earliest D/I/W gone first; one marker line matching `dropped \d+ entries \(debug 1, info 1, warn 1, error \d+\)`.
  - `errorOnlyFloodStaysWithinBudgetWithoutBlocking`: queue 4 KB; add 10,000 × 200-byte Error lines in a loop (must return; wrap in `withTimeout(2_000)` in `runTest`) → drained bytes ≤ 4096; exactly one marker line; marker count = evicted count.
  - `ringKeepsNewestWithinBytes`: ring 1 KB; add 20 × 100-byte lines → `ringText()` ≤ 1024 bytes and ends with the 20th line.
  - `clearEmptiesRingAndQueueAndBumpsGeneration`.

- [ ] **Step 2: Run** `./gradlew :core:domain:jvmTest --tests '*NaviampLogBufferTest*'` — Expected: FAIL.

- [ ] **Step 3: Implement `NaviampLogBuffer`.** Eviction order: oldest Debug, then Info, then Warn, then Error. The marker is one mutable record (counts per level) occupying the reserved bytes; it is emitted as the first drained line and reset on drain.

- [ ] **Step 4: Write failing writer tests** — `NaviampLogWriterTest` (use `runTest` + `StandardTestDispatcher`):
  - `rotatesBeforeExceedingFileBudget`: `fileBytes = 1_000`; write lines totalling 2,500 bytes → `size(Current) <= 1000`, `size(Previous) <= 1000`, oldest data gone, no single file ever exceeded 1,000 (fake store records max size).
  - `clearWaitsForInFlightWriteAndRemovesIt`: set `beforeAppendForTest` to suspend on a `CompletableDeferred`; add a line and `requestFlush()`; advance until paused; launch `clear()`; assert `clear` has **not** completed; complete the deferred; advance → `clear` completes; `read(Current)` and `read(Previous)` are null/empty; `ringText()` empty.
  - `staleGenerationBatchIsDiscarded`: drain under generation N, `clear()` (N+1), then attempt to append the old batch → nothing written.
  - `storeFailuresAreSwallowed`: fake store throws on `append` → `flushNow()` does not throw.

- [ ] **Step 5: Run** `./gradlew :core:domain:jvmTest --tests '*NaviampLogWriterTest*'` — Expected: FAIL.

- [ ] **Step 6: Implement `NaviampLogWriter`.** Inside `mutex.withLock`: capture generation, drain, `beforeAppendForTest?.invoke()`, re-check generation (discard if changed), rotate (`delete(Previous)`, `rename(Current, Previous)`) **before** an append that would exceed `fileBytes`, then `append`. `clear()` takes the same mutex, bumps the buffer generation, clears the buffer, deletes `Current`, `Previous`, `Crash`, `CrashTemp`, `Incident`. All store calls wrapped in `runCatching`.

- [ ] **Step 7: Run** `./gradlew :core:domain:jvmTest --tests '*NaviampLog*'` — Expected: PASS.

- [ ] **Step 8: Commit** `git commit -m "Bound diagnostic log memory and files and serialize clearing (#763)"`

---

### Task 3: `NaviampLog` facade, crash context and fatal capture (`core:domain`)

**Files:**
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/diagnostics/NaviampLog.kt`
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/diagnostics/NaviampCrashCapture.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/diagnostics/NaviampLogTest.kt`, `NaviampCrashCaptureTest.kt`

**Interfaces:**
- Consumes: Tasks 1–2.
- Produces:
  - `data class NaviampReportContext(val appVersion: String, val appBuild: String, val os: String? = null, val device: String? = null, val abi: String? = null, val providerType: String? = null, val serverVersion: String? = null, val route: String? = null, val debugLoggingEnabled: Boolean = false, val artistCount: Long? = null, val albumCount: Long? = null, val trackCount: Long? = null)` and `fun NaviampReportContext.renderHeader(): String` (omits null fields).
  - `object NaviampLog`:
    - `fun install(store: NaviampLogFileStore, scope: CoroutineScope, platform: NaviampReportContext)` — idempotent; before install, events go to the buffer only.
    - `var debugEnabled: Boolean` (volatile)
    - `fun log(event: NaviampDiagnosticEvent)`; helpers `debug/info/warn/error(name: String, vararg fields: Pair<String, NaviampLogField>, throwable: Throwable? = null)`
    - `fun updateContext(transform: (NaviampReportContext) -> NaviampReportContext)` — re-renders and caches `crashHeader: String` immediately (pre-rendered snapshot).
    - `val redactor: NaviampLogRedactor`
    - `val writer: NaviampLogWriter?`
    - `fun captureFatal(throwable: Throwable, pid: Int, epochMillis: Long)` — never throws.
    - `fun resetForTest()`
  - `data class NaviampCapturedCrash(val id: String, val pid: Int, val epochMillis: Long, val errorType: String, val reportText: String)` and `fun buildNaviampCrashReport(header: String, throwable: Throwable, ringTail: String, id: String, epochMillis: Long, maxBytes: Int = 262_144): String`.
  - Crash file format: first line `NAVIAMP-CRASH id=<uuid> pid=<pid> at=<iso8601> type=<class>`; then header; then `--- crash ---` + rendered throwable; then `--- recent log ---` + ring tail (newest kept, truncated from the front to fit). `pid` lives only on the first line and is stripped when building the shared report (Task 5).

- [ ] **Step 1: Write failing tests** — `NaviampCrashCaptureTest`:
  - `captureWritesAtomicallyViaTempThenReplace`: fake store records calls → `replaceAtomically(Crash, …)` called once; content starts with `NAVIAMP-CRASH id=`; contains `pid=4242`; contains `--- crash ---`.
  - `captureBeforeInstallOrWithoutContextStillWritesPartialHeader` (Review Focus 1): only `platform` context (version/build) → report written; contains `Naviamp ` version line; contains no `Provider:` line.
  - `captureNeverThrowsWhenStoreFails`: store throws on every call → `captureFatal` returns normally.
  - `captureNeverThrowsOnOutOfMemoryDuringRender`: inject a throwable whose `stackTrace` getter throws `OutOfMemoryError` (JVM-only test in `jvmTest`) → returns normally.
  - `crashFileIsCappedAt256Kb` (Review Focus 3): ring filled with 128 KB + `StackOverflowError`-like 50,000-frame throwable → report bytes ≤ 262,144.
  - `NaviampLogTest.debugAndInfoDroppedUnlessEnabled_warnAndErrorAlwaysKept`.

- [ ] **Step 2: Run** `./gradlew :core:domain:jvmTest --tests '*NaviampCrashCaptureTest*' --tests '*NaviampLogTest*'` — Expected: FAIL.

- [ ] **Step 3: Implement.** `captureFatal` wraps everything in `try { … } catch (_: Throwable) {}`; it reads only the cached header string and `buffer.ringText()`, never touches the writer mutex, generates the id with `Uuid.random()`, writes via `store.replaceAtomically(NaviampLogFiles.Crash, text)`. Store implementations perform temp-then-rename themselves (Task 9).

- [ ] **Step 4: Run** the Step 2 command — Expected: PASS.

- [ ] **Step 5: Commit** `git commit -m "Capture fatal exceptions best-effort without blocking the crash (#763)"`

---

### Task 4: Incidents, Android exit records and prompt policy (`core:domain`)

**Files:**
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/diagnostics/NaviampIncidents.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/diagnostics/NaviampIncidentsTest.kt`

**Interfaces:**
- Consumes: Tasks 2–3 (`NaviampLogFileStore`, `NaviampLogFiles.Incident`, crash file first-line format).
- Produces:
  - `enum class NaviampExitReason { Crash, CrashNative, Anr, LowMemory, Other, UserRequested, ExitSelf, PackageUpdated, Unknown }`
  - `enum class NaviampExitImportance { Foreground, Visible, Background }`
  - `data class NaviampExitRecord(val reason: NaviampExitReason, val importance: NaviampExitImportance, val status: Int, val pid: Int, val epochMillis: Long)`
  - `enum class NaviampIncidentKind { UnexpectedClose, ForegroundMemoryKill }`
  - `@Serializable data class NaviampIncident(val id: String, val epochMillis: Long, val pid: Int, val kind: NaviampIncidentKind, val errorType: String?, val osReason: NaviampExitReason? = null, val hasStack: Boolean)`
  - `@Serializable data class NaviampIncidentState(val last: NaviampIncident? = null, val acknowledgedId: String? = null, val newestSeenExitMillis: Long = 0, val featureFirstSeenMillis: Long = 0)`
  - `class NaviampIncidentRepository(store: NaviampLogFileStore) { fun load(): NaviampIncidentState; fun save(state: NaviampIncidentState) }`
  - `fun reconcileNaviampIncidents(state: NaviampIncidentState, capturedCrashHeaderLine: String?, exits: List<NaviampExitRecord>, nowMillis: Long): NaviampIncidentReconciliation` where `data class NaviampIncidentReconciliation(val state: NaviampIncidentState, val prompt: NaviampIncident?, val loggedExits: List<NaviampExitRecord>)`
  - `fun NaviampExitRecord.prompts(): NaviampIncidentKind?` — `Crash/CrashNative/Anr` → `UnexpectedClose`; `LowMemory` with `Foreground|Visible` → `ForegroundMemoryKill`; everything else `null`.

- [ ] **Step 1: Write failing tests** — `NaviampIncidentsTest`:
  - `capturedCrashBecomesLastIncidentAndPromptsOnce`.
  - `acknowledgedIncidentDoesNotPromptAgainAcrossLoads` (round-trip through repository JSON).
  - `matchingExitRecordEnrichesCapturedIncidentWithoutReprompt`: captured `pid=4242 at=T`, acknowledged; exit `Crash, pid 4242, T+1500 ms` → same `id`, `osReason = Crash`, `hasStack = true`, `prompt == null`.
  - `incidentSequenceAlbumsCrashAckOsRecordThenBackgroundReclaim` (spec sequence): capture → ack → matching OS record → later `LowMemory/Background` exit → `last.id` unchanged, `hasStack` true, `prompt` null at every step, reclaim present only in `loggedExits`.
  - `olderOsRecordNeverReplacesNewerCapturedReport`.
  - `foregroundLowMemoryPromptsAsMemoryKill_backgroundDoesNot`.
  - `firstLaunchAfterUpgradeSuppressesOlderExits` (Review Focus 5): `featureFirstSeenMillis == 0`, 20 exits all older than `now` → `featureFirstSeenMillis = now`, `prompt == null`, `newestSeenExitMillis` = newest exit.
  - `exitsAreNotReportedTwice`: second reconcile with the same exits → `loggedExits` empty.

- [ ] **Step 2: Run** `./gradlew :core:domain:jvmTest --tests '*NaviampIncidentsTest*'` — Expected: FAIL.

- [ ] **Step 3: Implement.** Match rule: same `pid`, reason in `Crash/CrashNative/Anr`, `|exit.epochMillis − captured.epochMillis| ≤ 10_000`. A prompting exit replaces `last` only if newer than `last.epochMillis` and not matched. Prompt = `last` when `last.id != acknowledgedId` and it changed in this reconciliation. The captured crash header line is parsed from the first line of `last-crash.txt`.

- [ ] **Step 4: Run** — Expected: PASS.

- [ ] **Step 5: Commit** `git commit -m "Track crash incidents and Android exit reasons without re-prompting (#763)"`

---

### Task 5: Core wiring — context, command failures, report snapshot, commands (`core:presentation`)

**Files:**
- Create: `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCoreDiagnosticLog.kt` (controller)
- Create: `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCoreReportPorts.kt`
- Modify: `NaviampCoreCommand.kt` (Settings commands near line 84–87), `NaviampCoreStateStore.kt:22-27` (`NaviampCoreOverlayState`), `NaviampCoreSettingsController.kt:158-162`, `NaviampCoreCommandRouter.kt:50-69`, `NaviampCoreServices.kt` (add port to `NaviampCoreSettingsServices`, line 77), `NaviampCore.kt` (create controller; feed context), `NaviampCoreSystemBackPolicy.kt:8`, `NaviampCoreActionGraph.kt:137-144`, `NaviampSharedModels.kt:1499` (`NaviampSettingsMaintenanceActions`)
- Test: `core/presentation/src/commonTest/kotlin/app/naviamp/presentation/NaviampCoreDiagnosticLogTest.kt`

**Interfaces:**
- Consumes: Tasks 1–4.
- Produces:
  - `fun interface NaviampCoreReportSharePort { fun share(fileName: String, text: String) }` (Android/iOS: share sheet; Desktop: save dialog). Default no-op.
  - `data class NaviampDebugReportUi(val snapshotId: Long, val text: String, val canShare: Boolean)`; `data class NaviampCrashNoticeUi(val incidentId: String, val kind: NaviampIncidentKind)`; `data class NaviampDebugLogSummaryUi(val lastIncidentEpochMillis: Long?, val lastIncidentKind: NaviampIncidentKind?, val hasLog: Boolean)`
  - `NaviampCoreOverlayState` gains `debugReport: NaviampDebugReportUi? = null`, `crashNotice: NaviampCrashNoticeUi? = null`.
  - Commands under `NaviampCoreCommand.Settings`: `OpenDebugReport`, `CloseDebugReport`, `ShareDebugReport(snapshotId: Long)`, `ClearDebugLog`, `OpenCrashNotice`, `DismissCrashNotice`.
  - `NaviampSettingsMaintenanceActions` gains `onOpenDebugReport`, `onClearDebugLog`; new `NaviampDebugReportActions(onClose, onShare: (Long) -> Unit)` and `NaviampCrashNoticeActions(onOpen, onDismiss)`.
  - `class NaviampCoreDiagnosticLog(store: NaviampCoreStateStore, incidents: NaviampIncidentRepository, exits: () -> List<NaviampExitRecord>, share: NaviampCoreReportSharePort, now: () -> Long)` with `fun onStart()`, `fun openReport()`, `fun share(snapshotId: Long)`, `suspend fun clear()`, `fun acknowledgeNotice()`.

- [ ] **Step 1: Write failing tests** — `NaviampCoreDiagnosticLogTest` (fake store, fake share port):
  - `commandFailureLogsCommandTypeWithoutMessage`: dispatch a deferred command that throws `IllegalStateException("u=secret")` through `NaviampCoreCommandRouter` with a recording `onAsyncFailure` → log ring contains `core.command.failed command=` + the command's `::class.simpleName` and `code=CoreCommandFailed`; not `secret`. `onAsyncFailure` still invoked (Android behavior unchanged).
  - `knownValuesRegisteredFromConnections`: saved connection `https://nd.home.lan`, user `jb` → `NaviampLog.redactor.filter("nd.home.lan jb-x")` contains no `nd.home.lan`.
  - `debugLoggingSettingDrivesNaviampLogDebugEnabled`.
  - `startWithCapturedCrashShowsNoticeOnce_ackPersists`.
  - `reportSnapshotIsImmutableAndStripsPid`: open report; then log new lines; share → shared text equals the snapshot text; contains no `pid=`; ≤ 262,144 bytes.
  - `clearInvalidatesOpenSnapshot` (Review Focus 4): open report → `ClearDebugLog` → `ShareDebugReport(oldId)` → share port not called; `debugReport == null`.
  - `systemBackClosesDebugReport`.

- [ ] **Step 2: Run** `./gradlew :core:presentation:jvmTest --tests '*NaviampCoreDiagnosticLogTest*'` — Expected: FAIL.

- [ ] **Step 3: Implement.** In `NaviampCoreCommandRouter.dispatch`'s `onFailure`, before `onAsyncFailure`, call `NaviampLog.error("core.command.failed", "command" to TypeName(command::class.simpleName ?: "unknown"), "code" to Code(CoreCommandFailed), throwable = cause)`. Report text = `context header` + incident line (`Last unexpected close: <iso> <kind> <errorType> [os: <reason>]`) + crash file body minus its first line + `--- recent log ---` + `writer.readLogTail(…)`, truncated to fit 256 KB keeping the newest log. `snapshotId` increments on every open and on clear. Context: feed `providerType`, `serverVersion`, `route`, counts, `debugLoggingEnabled` from existing state flows (Stats for Nerds sources, `NaviampCoreDiagnostics.kt`).

- [ ] **Step 4: Run** `./gradlew :core:presentation:jvmTest` — Expected: PASS (whole module, to catch wiring regressions).

- [ ] **Step 5: Commit** `git commit -m "Wire the debug log, crash notice and report snapshot into Core (#763)"`

---

### Task 6: Shared UI and strings (`core:ui`)

**Files:**
- Create: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampDebugLogUi.kt` (Debugging section, report preview, crash notice)
- Modify: `NaviampSettingsUi.kt:485-508` (insert section after `NaviampDebugPlaybackSettingsSection`), `NaviampSharedUi.kt:1060-1158` (pass summary + actions), `core/presentation/.../NaviampCoreApp.kt:160-180` (render notice bottom-aligned like `radioNotice`, and report overlay like Stats for Nerds; include `debugReport != null` in `overlayVisible` at line 134)
- Modify: `strings.xml` + 16 translations
- Test: `core/ui/src/jvmTest/kotlin/app/naviamp/ui/NaviampDebugLogUiTest.kt` (follow existing `jvmTest` Compose test style in `core/ui`), `NaviampTranslationResourcesTest` must still pass.

**Interfaces:**
- Consumes: Task 5 UI models and actions.
- Produces composables: `NaviampDebugLogSettingsSection(colors, summary: NaviampDebugLogSummaryUi, onOpen: () -> Unit, onClear: () -> Unit)`, `NaviampDebugReportContent(colors, report: NaviampDebugReportUi, actions: NaviampDebugReportActions)`, `NaviampCrashNotice(colors, notice: NaviampCrashNoticeUi, actions: NaviampCrashNoticeActions, modifier)`.

New strings (English; translate all 16):

| key | English |
|-----|---------|
| `debug_log_title` | Debug log |
| `debug_log_summary_none` | No crashes recorded. |
| `debug_log_summary_last` | Last unexpected close: %1$s |
| `debug_log_preview` | Preview report |
| `debug_log_clear` | Clear log |
| `debug_log_clear_confirm` | Delete the debug log and the last crash report from this device? |
| `debug_report_title` | Debug report |
| `debug_report_copy` | Copy |
| `debug_report_share` | Share |
| `debug_report_save` | Save |
| `debug_report_copied` | Report copied |
| `debug_report_privacy_note` | Review before sending. Server addresses, usernames and passwords are never included; music titles are. |
| `crash_notice_unexpected` | Naviamp closed unexpectedly. |
| `crash_notice_memory` | Android closed Naviamp while it was in use, likely to free memory. |
| `crash_notice_view_report` | View report |
| `debug_log_enabled_hint` | Records more detail for troubleshooting. Crashes are always recorded. |

- [ ] **Step 1: Write failing UI tests**: section shows `debug_log_summary_none` with null incident; preview shows report text and Copy copies exactly `report.text` (use Compose clipboard via `LocalClipboardManager` with a fake); Share button calls `onShare(report.snapshotId)`; Desktop variant label "Save" when `canShare` maps to save (pass a `shareLabel` resolved by platform flag from presentation — **decision: `NaviampDebugReportUi` gets `val saveInsteadOfShare: Boolean`**, set from the share port's host); notice shows the right text per kind and both buttons dispatch.
- [ ] **Step 2: Run** `./gradlew :core:ui:jvmTest --tests '*NaviampDebugLogUiTest*'` — Expected: FAIL.
- [ ] **Step 3: Implement composables** mirroring `NaviampStatsForNerdsWindowContent` (`NaviampStatsForNerdsDialog.kt:58-117`) for the preview (monospace, `verticalScroll`, `SelectionContainer`), `NaviampRadioNotice` (`NaviampSimilarityTestContent.kt:168`) for the notice with two `TextButton`s, and `SharedLocalDataActions`' `NaviampAlertDialog` for the Clear confirmation. Add strings to all 17 files.
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest :core:presentation:jvmTest` and `python scripts/validate-translations.py --base v2.12.1 --head HEAD` — Expected: PASS.
- [ ] **Step 5: Commit** `git commit -m "Add the debug log section, report preview and crash notice (#763)"`

---

### Task 7: Instrumentation in Core (`core:presentation`, `core:ui`, `core:domain`)

**Files:**
- Modify: `NaviampCoreCatalogController.kt` (catch at 249-252 → `warn("library.albumIndex.failed", Code(AlbumIndexRefreshFailed), throwable)`; 357 → `LibraryScanStatusFailed`; 406 → `LibraryLoadFailed`; successful album index load → `info("library.albumIndex.loaded", count, ms)`; library view change at 665 → `info("library.view", EnumName(view))`)
- Modify: `NaviampCoreNavigationController.kt` route changes (91, 96, 136, 163, 180, 209) → `info("nav.route", Route(route.name))` via one private helper.
- Modify: `core/ui/.../NaviampCoverArt.kt:276-278` and the null-decode branch → `warn("artwork.decode.failed", "px" to Count(targetSidePx), Code(ArtworkDecodeFailed), throwable)` (no URL; the preceding Navidrome/Jellyfin `ProviderCall` event carries the cover's `MusicId`).
- Modify: `NaviampCorePlaybackEngineAdapter.kt:561+` on `PlaybackState.Error` → `error("playback.error", EnumName(reason), Code(PlaybackError))` (never `message`).
- Add a fault-injection seam: `core/domain/.../diagnostics/NaviampFaultInjection.kt` — `object NaviampFaultInjection { fun arm(fault: NaviampFault); internal fun consume(fault: NaviampFault): Boolean }`, `enum class NaviampFault { AlbumCatalogLoad }`. At the **start** of `refreshAlbumIndex` (before the `try` at 232): `if (NaviampFaultInjection.consume(AlbumCatalogLoad)) throw IllegalStateException("Injected Albums fault")`. `arm` is only reachable from the Android crash-test receiver (Task 9).
- Test: extend `NaviampCoreCatalogControllerTest` with `albumIndexFailureIsLoggedWithCodeAndNoMessage`, and `injectedAlbumsFaultPropagatesToCommandFailure` (armed fault → `onAsyncFailure` called; ring contains `core.command.failed` and `IllegalStateException`, not `Injected`).

- [ ] **Step 1: Write the two failing tests.** **Step 2: Run** `./gradlew :core:presentation:jvmTest --tests '*NaviampCoreCatalogControllerTest*'` — FAIL. **Step 3: Implement** the calls above. **Step 4: Run** `./gradlew :core:presentation:jvmTest :core:ui:jvmTest` — PASS. **Step 5: Commit** `git commit -m "Log library, navigation, artwork and playback failures (#763)"`

---

### Task 8: Provider call events (Navidrome, Jellyfin)

**Files:**
- Modify: `providers/navidrome/src/commonMain/kotlin/app/naviamp/provider/navidrome/KtorNavidromeHttpClient.kt:121-188, 205+` (where `recordApiCall` is called) and `NavidromeProvider.kt:2585-2629`
- Modify: `providers/jellyfin/src/commonMain/kotlin/app/naviamp/provider/jellyfin/KtorJellyfinHttpClient.kt:109-127` (+ `getBytes`, `download`, `stream`) and `JellyfinAuthentication.kt:167-290`
- Create: `providers/navidrome/src/commonMain/.../NavidromeCallEvents.kt`, `providers/jellyfin/src/commonMain/.../JellyfinCallEvents.kt`
- Test: `providers/navidrome/src/commonTest/.../NavidromeCallEventsTest.kt`, `providers/jellyfin/src/commonTest/.../JellyfinCallEventsTest.kt`

**Interfaces:**
- Produces: `fun navidromeCallEvent(url: String, method: String, status: Int?, durationMs: Long, failure: Throwable?): NaviampDiagnosticEvent` and `fun jellyfinCallEvent(path: String, method: String, status: Int?, durationMs: Long, failure: Throwable?): NaviampDiagnosticEvent`. Event name `provider.call`; fields `provider` (`TypeName("Navidrome"|"Jellyfin")`), `endpoint` (`TypeName`), `ids` (`MusicId`s), `status`, `ms`, `outcome`; level Debug on success, Warn on failure (with `Code(ProviderCallFailed)` and throwable).
- Navidrome endpoint allow-list: the `.view` endpoints listed in the code map (getAlbum … unstar, stream, download, playlist and radio-station CRUD, ping, scrobble, search3, setRating, star, getUser, getScanStatus, getMusicFolders, getOpenSubsonicExtensions, getLyrics, getLyricsBySongId, getCoverArt, getGenres, getStarred2, getTopSongs, getSongsByGenre, getRandomSongs, getSimilarSongs(2), getSonicSimilarTracks, getArtistInfo2, getAlbumInfo2, getArtists, getArtist, getAlbumList2, getInternetRadioStations, getPlaylist(s)); native API paths map to `native:<first segment>`; anything else `other`. Music IDs: only the `id`, `albumId`, `artistId`, `songId`, `playlistId` query values, parsed then dropped with the rest of the URL.
- Jellyfin endpoint: first path segment mapped through an allow-list (`Items`, `Audio`, `Artists`, `Genres`, `Playlists`, `Users`, `System`, `Sessions`, `Shows`, `MusicGenres`, `Search`, `Lyrics`) else `other`; Music IDs: path segments that follow `Items/`, `Audio/`, `Playlists/`, `Artists/` and are 32-hex or GUID shaped. **Never** read headers. `Users/{id}` segments are **not** treated as music IDs.

- [ ] **Step 1: Failing tests**: Navidrome `getAlbum.view?u=jb&t=tok&s=salt&id=al-9&c=Naviamp` on `https://nd.home.lan` → rendered line contains `endpoint=getAlbum ids=al-9`, contains none of `nd.home.lan`, `jb`, `tok`, `salt`, `Naviamp`(client). Jellyfin `Users/0f0f…/Items/5d5d…?ApiKey=k&deviceId=d` → `endpoint=Users ids=5d5d…`, no `0f0f`, `k`, `d`. Unknown endpoint → `other`. Failure → level `W`, `code=ProviderCallFailed`, no message.
- [ ] **Step 2: Run** `./gradlew :providers:navidrome:jvmTest :providers:jellyfin:jvmTest --tests '*CallEventsTest*'` — FAIL.
- [ ] **Step 3: Implement** and call `NaviampLog.log(...)` next to each existing `recordApiCall` (Navidrome) and in each Jellyfin client request path. Do not change `NavidromeApiCallHistory`'s Stats for Nerds display.
- [ ] **Step 4: Run** `./gradlew :providers:navidrome:jvmTest :providers:jellyfin:jvmTest` — PASS.
- [ ] **Step 5: Commit** `git commit -m "Log structured Navidrome and Jellyfin call events (#763)"`

---

### Task 9: Platform adapters (file store, fatal hook, exit records, share/save)

Each platform file's justification goes in the PR's platform-diff list.

**Files:**
- Create: `core/app/src/jvmAndAndroidMain/kotlin/app/naviamp/app/diagnostics/JvmNaviampLogFileStore.kt` — `class JvmNaviampLogFileStore(directory: java.io.File) : NaviampLogFileStore` (JVM file API; `replaceAtomically` writes `<name>.tmp` then `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`).
- Create: `core/app/src/jvmAndAndroidMain/kotlin/app/naviamp/app/diagnostics/JvmNaviampFatalHook.kt` — `fun installNaviampJvmFatalHook(pid: () -> Int)`: captures the previous `Thread.getDefaultUncaughtExceptionHandler()`, installs one that calls `NaviampLog.captureFatal(t, pid(), System.currentTimeMillis())` inside `try/catch (Throwable)` and **always** then delegates to the previous handler (or `exitProcess(10)` on Desktop if none).
- Create: `core/app/src/iosMain/kotlin/app/naviamp/app/diagnostics/IosNaviampDiagnostics.kt` — `class IosNaviampLogFileStore(directoryPath: String)` (NSFileManager / NSData `writeToFile(atomically = true)`, mirroring `AppleRecoveryFiles`) and `fun installNaviampIosFatalHook()` using `setUnhandledExceptionHook` chaining to the previous hook; after capture it calls the previous hook or `terminateWithUnhandledException(t)` so termination is unchanged.
- **Android** (`apps/android`):
  - Create `NaviampApplication.kt` (`class NaviampApplication : Application()`); manifest `android:name=".NaviampApplication"`. `onCreate`: `NaviampLog.install(JvmNaviampLogFileStore(File(noBackupFilesDir, "logs")), ProcessLifecycle-independent SupervisorJob scope, NaviampReportContext(version, build, os = "Android ${Build.VERSION.RELEASE} (API ${SDK_INT})", device = "${Build.MANUFACTURER} ${Build.MODEL}", abi = Build.SUPPORTED_ABIS.first()))` then `installNaviampJvmFatalHook { android.os.Process.myPid() }` — before any runtime creation.
  - Create `AndroidExitRecords.kt`: `fun readAndroidExitRecords(context): List<NaviampExitRecord>` (API ≥ 30 via `getHistoricalProcessExitReasons(packageName, 0, 16)`; map `REASON_*` and `IMPORTANCE_*`; never read `description`); passed into Core catalog as the `exits` supplier.
  - Create `AndroidReportSharePort.kt`: writes text to `cacheDir/reports/<fileName>`, shares via `FileProvider` (authority `${applicationId}.reports`, `res/xml/report_paths.xml` → `cache-path reports/`) with `ACTION_SEND` `text/plain`, `FLAG_GRANT_READ_URI_PERMISSION`, `createChooser`, `FLAG_ACTIVITY_NEW_TASK`. Add `androidx.core` FileProvider `<provider>` (not exported).
  - Crash-test receiver: `apps/android/src/crashTest/…/NaviampCrashTestReceiver.kt` + `src/crashTest/AndroidManifest.xml`, included **only** when Gradle property `naviamp.crashTestHook=true` (add the source set conditionally in `apps/android/build.gradle.kts`); action `app.naviamp.android.ARM_FAULT` calls `NaviampFaultInjection.arm(AlbumCatalogLoad)`. Add a unit test `releaseBuildHasNoCrashTestReceiver` that fails if the receiver class is on the default release classpath.
  - Wire `exits` and `share` into `AndroidNaviampCoreCatalog.kt` (near lines 194 and 265).
- **Desktop** (`apps/desktop` `Main.kt:31`): first statements of `main()`: `NaviampLog.install(JvmNaviampLogFileStore(defaultDesktopDeviceIdentityPath().parent.resolve("logs").toFile()), …)` (non-roaming dir) and `installNaviampJvmFatalHook { ProcessHandle.current().pid().toInt() }`. Replace `DesktopComposition.kt:325-328` stderr print with nothing extra (router now logs) but keep the stderr line for developers. Create `platforms/desktop/.../DesktopReportSavePort.kt` using `FileDialog(null as Frame?, title, FileDialog.SAVE)`.
- **iOS**: Swift `NaviampApp.swift` `init()` calls a Kotlin entry `NaviampIosDiagnostics.shared.install(applicationSupportDirectory: IosApplicationDirectories.supportDirectory())` **before** `NaviampApplicationDelegate.runtime` is touched (installs store + hook). `platforms/ios/.../IosReportSharePort.kt` presents `UIActivityViewController` with a temp-file URL using the presenter pattern from `IosCoreSettingsSyncPort.kt:41-43, 108-128`; wire through `NaviampIosApplication.kt:56-60`.

- [ ] **Step 1: Failing tests**: `core:app` `jvmTest` `JvmNaviampLogFileStoreTest` (append/rotate via rename/atomic replace leaves old or new, never partial — simulate by checking no `.tmp` remains and content equals either); `JvmNaviampFatalHookTest` (installs over a recording handler; throwing a fatal from a thread invokes capture and then the recording handler; with a store that throws, the recording handler is still invoked).
- [ ] **Step 2: Run** `./gradlew :core:app:jvmTest --tests '*Naviamp*Fatal*' --tests '*LogFileStore*'` — FAIL.
- [ ] **Step 3: Implement** all adapters above.
- [ ] **Step 4: Run** `./gradlew verifyCoreFirstArchitecture verifySharedAndroidSourceGraph :core:app:jvmTest :apps:android:testDebugUnitTest :apps:android:testReleaseUnitTest :apps:desktop:compileKotlinDesktop` — PASS. On the Mac host: `./gradlew :platforms:ios:iosSimulatorArm64Test` and build the iOS app — PASS.
- [ ] **Step 5: Re-read every changed platform file**; move anything that is not file I/O, hook installation, exit-record reading or share/save into common code.
- [ ] **Step 6: Commit** `git commit -m "Add platform log storage, fatal hooks, Android exit reasons and report sharing (#763)"`

---

### Task 10: Device-local Debug logging setting tests (`core:domain`, `core:presentation`)

**Files:**
- Test: `core/domain/src/commonTest/.../SettingsSyncMappingTest.kt`, `core/presentation/src/commonTest/.../NaviampCoreConnectProvisioningTest.kt`

- [ ] **Step 1: Add tests**: `importLeavesLocalDebugLoggingOffWhenSenderHasItOn` (local `false`, document `true` → result `false`); `importLeavesLocalDebugLoggingOnWhenSenderHasItOff`; `connectProvisioningKeepsTargetDebugLogging` (target `true`, offered `false` → `true`).
- [ ] **Step 2: Run** `./gradlew :core:domain:jvmTest --tests '*SettingsSyncMappingTest*' :core:presentation:jvmTest --tests '*ConnectProvisioningTest*'` — Expected: PASS (behavior already exists; these pin it).
- [ ] **Step 3: Commit** `git commit -m "Pin Debug logging as a device-local setting (#763)"`

---

### Task 11: Acceptance on real builds

- [ ] **Step 1: Full local gate**: `./gradlew -Pkotlin.native.enableKlibsCrossCompilation=false verifyCoreFirstArchitecture verifySharedAndroidSourceGraph jvmTest :apps:android:testDebugUnitTest :apps:android:testReleaseUnitTest` — Expected: BUILD SUCCESSFUL. Kover ≥ 60.
- [ ] **Step 2: Android release acceptance** (Sunshine PC emulators `naviamp_api34`, then `naviamp_api31`): build `./gradlew -Pnaviamp.crashTestHook=true :apps:android:assembleRelease` (minified; debug-signed if no release key locally), install, sign in (owner), Debug logging **off**. Run `adb shell am broadcast -a app.naviamp.android.ARM_FAULT -n app.naviamp.android/.NaviampCrashTestReceiver`, open Library → Albums → app closes. Expected: logcat shows the `FATAL EXCEPTION` (previous handler ran).
- [ ] **Step 3**: Relaunch → "Naviamp closed unexpectedly." notice → View report → contains `core.command.failed`, `IllegalStateException`, obfuscated frames; contains none of the server host, username, `Injected`, any IP. Share → report file received (e.g. save to Files).
- [ ] **Step 4**: Retrace the shared report with `retrace` and `build/outputs/mapping/release/mapping.txt` (the packaged `Naviamp-<version>-android-mapping.txt`) → recovers `NaviampCoreCatalogController.refreshAlbumIndex` as the throwing frame and `IllegalStateException` cause.
- [ ] **Step 5**: Relaunch again → no notice; Settings → Debugging still shows "Last unexpected close" and Preview works. Clear → summary shows "No crashes recorded."; reopen preview → no crash section.
- [ ] **Step 6: Desktop smoke**: run with a temporary `-Dnaviamp.crashTest=albums` JVM property handled in `Main.kt` that arms the same fault (remove before commit, or gate identically to Android), crash, relaunch → notice, Save writes the report.
- [ ] **Step 7: iOS smoke** on the Mac host (`ssh naviamp-mac`): simulator build with a debug-only armed fault → crash → relaunch → notice → Share sheet appears; process terminated normally.
- [ ] **Step 8: Verify the crash-test receiver is absent** from a normal `assembleRelease` (`apkanalyzer dex packages … | grep -c CrashTest` == 0).
- [ ] **Step 9: Commit** any test-only fixes; then open the PR to `release/2.12.2` (create the branch from `v2.12.1` if absent) listing each platform file and its native boundary. Carrying the change into `main` is a follow-up PR.
