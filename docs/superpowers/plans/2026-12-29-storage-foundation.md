# Storage Foundation (#946, stage 1) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the shared database safe to change and fast to use: all-or-nothing upgrades, connections that stay open, working cleanup on desktop, the missing indexes, one owner for database threads, and a server delete that removes everything.

**Architecture:** Upgrades run in one transaction on their own connection before the app's driver opens. Common code owns the executor, cleanup and server deletion; each platform only opens and configures its native driver. Stores move onto the executor in the stage that rewrites them, and a test stops new synchronous storage functions from appearing.

**Tech Stack:** Kotlin Multiplatform, SQLDelight 2.4.1, sqlite-jdbc, AndroidSqliteDriver, NativeSqliteDriver, kotlinx.coroutines, Compose resources, `kotlin.test`.

**Spec:** `docs/superpowers/specs/2026-12-29-storage-redesign-design.md`. Read it before any task.

## Stages

This plan covers stage 1 only. Stages 2 to 6 (Library, Favorites sync, Downloads, Queue, Caches) each get their own plan once the stage before has merged, because each uses the names the previous one settles.

| Moves onto the executor | Stage |
|---|---|
| Audio store, cover store, waveforms, server deletion, leftovers | 1 (this plan) |
| Library index | 2 |
| Unsent changes, favorite artist activity | 3 |
| Keep-downloaded, download jobs, offline playlists | 4 |
| Playback session | 5 |
| Saved servers, responses, history, profiles, lyrics offsets, DJ presets, maintenance | 6 |

## Global Constraints

- Start from a `main` that contains the v2.14.3 parts reader (`StoredParts.kt`, pull request 939).
- Branch `feature/946-storage-foundation`. One pull request. Commit subjects end with `(#946)`. Push only when the owner asks.
- SQL must run on SQLite 3.18: no `DROP COLUMN`, `ON CONFLICT DO UPDATE`, window or JSON functions.
- One migration for this stage: `34.sqm`, taking schema version 34 to 35. Edit it in place; never add a second.
- Never drop or rebuild a table that another table references.
- Common code first (`AGENTS.md`, Mandatory Placement Test). Platform production changes are limited to `DesktopStorageSqlDriver.kt`, `DesktopStorageDatabaseDriverFactory.kt`, `AndroidStorageDatabaseDriverFactory.kt`, `NativeStorageDriverFactory.kt`, and passing new constructor arguments in the hosts.
- New text goes in `values/strings.xml` and all 16 translations: ar, de, es, fr, hi, id, it, ja, ko, nl, pl, pt-rBR, ru, tr, uk, zh-rCN.
- No change to settings export, import or sync.
- Leave no dead or duplicate code or tests behind.
- Paths below are shortened: `STORE` = `core/storage/src/commonMain/kotlin/app/naviamp/storage`, `STORETEST` = `core/storage/src/jvmTest/kotlin/app/naviamp/storage`, `SQ` = `core/storage/src/commonMain/sqldelight/app/naviamp/storage/NaviampStorage.sq`.
- Storage tests: `./gradlew :core:storage:jvmTest --tests "<pattern>"`. Desktop tests: `./gradlew :platforms:desktop:desktopTest --tests "<pattern>"` with `-Pkotlin.native.enableKlibsCrossCompilation=false -Pnaviamp.bass.platform=windows-x64`.
- Gate at the end of every task that changes common code: `./gradlew verifyCoreFirstArchitecture :core:storage:jvmTest :core:domain:jvmTest :core:presentation:jvmTest :core:storage:compileKotlinIosSimulatorArm64`.

## Review Focus

1. Deleting the server that is playing: playback and its downloads stop first, and a file still open is deleted on a later start, not forgotten. Task 8.
2. The download folder is on a drive that is not connected when leftovers are cleaned: paths are kept for later and no other server's files are touched. Task 7.
3. A leftover row points at a file that a live server's row also uses: the file stays. Task 7.
4. An upgrade fails because the disk is full: the app reports it and the old database still opens afterwards. Task 2.
5. Opening the delete confirmation twice quickly, or for a server that has just been removed: no crash and no stale numbers. Task 9.

---

### Task 1: Upgrade test databases

**Files:**
- Create: `core/storage/src/jvmTest/resources/upgrade/v2.8.0.sql`, `v2.11.2.sql`, `v2.12.2.sql`, `v2.13.3.sql`, `seed.sql`
- Create: `STORETEST/UpgradeFixtures.kt`, `STORETEST/StorageUpgradeTest.kt`
- Delete: `core/storage/src/jvmTest/resources/v2.8.0-download-upgrade.sql`, once its test in `StorageDatabaseInitializerTest.kt` uses the new file

**Interfaces:**
- Produces: `internal enum class ReleaseSchema(val resource: String, val version: Long) { V2_8_0("v2.8.0", 27), V2_11_2("v2.11.2", 30), V2_12_2("v2.12.2", 31), V2_13_3("v2.13.3", 34) }`
- Produces: `internal fun createReleaseDatabase(file: java.nio.file.Path, release: ReleaseSchema)`: writes the schema, the seed and `PRAGMA user_version`
- Produces: `internal data class KeptData(val rows: Map<String, List<List<String?>>>)` and `internal fun readKeptData(driver: SqlDriver): KeptData`: every row of the tables the spec marks kept, ordered by primary key, using the columns the seed fills

v2.13.3, v2.14.2, v2.14.3 and `main` have identical tables and indexes, so `V2_13_3` covers them all. The schema files are the `CREATE` statements copied from `git show <tag>:SQ`, with the tag named in a header comment.

The seed uses only columns that exist in v2.8.0, and holds: servers `a` and `b`; a five-track queue for `a` that contains track `t1` twice, with position 42.5; one finished and one running download job of three tracks; two downloaded files; a manual retention; one kept playlist with two tracks; an unsent favorite and an unsent listen; three history rows; a lyric offset; a playback profile; a DJ preset; three library tracks with credits.

- [ ] **Step 1: Write the failing test**

```kotlin
class StorageUpgradeTest {
    @Test fun everyReleaseKeepsUserDataAndReopens() = ReleaseSchema.entries.forEach { release ->
        withTempDatabase { file ->
            createReleaseDatabase(file, release)
            val before = openRaw(file).use(::readKeptData)
            repeat(2) {
                openRaw(file).use { driver ->
                    initializeNaviampStorageDatabase(driver)
                    assertEquals(NaviampStorageSchema.version, driver.userVersion(), release.name)
                    assertEquals(before, readKeptData(driver), release.name)
                }
            }
        }
    }
}
```

`openRaw(file)` returns a file-backed `JdbcSqliteDriver`; `withTempDatabase` deletes the folder afterwards. Both live in `UpgradeFixtures.kt`.

- [ ] **Step 2: Run it.** `--tests "*StorageUpgradeTest*"`. Expected: fails to compile, `createReleaseDatabase` missing.
- [ ] **Step 3: Add the schema files, seed and `UpgradeFixtures.kt`.**
- [ ] **Step 4: Run it.** Expected: PASS for all four. If one fails, that is an existing upgrade bug: stop and report it before changing the seed.
- [ ] **Step 5: Point the existing v2.8.0 test at the new file, delete the old one, run `*StorageDatabaseInitializerTest*`, commit** `Add upgrade databases from released versions (#946)`.

### Task 2: All-or-nothing upgrades

**Files:**
- Modify: `STORE/StorageDatabaseInitializer.kt`
- Test: `STORETEST/StorageUpgradeInterruptionTest.kt`

**Interfaces:**
- Produces: `fun upgradeNaviampStorage(driver: SqlDriver)`: creates or migrates and sets `user_version` in one transaction; does nothing when current. Throws the same two errors as today for unversioned and newer databases
- `initializeNaviampStorageDatabase(driver)` calls it, then `PRAGMA foreign_keys=ON` and `installBundledGenreOntology`
- Produces (test): `internal class FailingDriver(delegate: SqlDriver, var failAtStatement: Int) : SqlDriver`

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun anUpgradeStoppedAtAnyStatementLeavesTheOldDatabaseAndThenSucceeds() =
    ReleaseSchema.entries.forEach { release ->
        withTempDatabase { file ->
            createReleaseDatabase(file, release)
            val before = openRaw(file).use(::readKeptData)
            var stop = 1
            while (runCatching { openRaw(file).use { upgradeNaviampStorage(FailingDriver(it, stop)) } }.isFailure) {
                openRaw(file).use { driver ->
                    assertEquals(release.version, driver.userVersion(), "$release stopped at $stop")
                    assertEquals(before, readKeptData(driver), "$release stopped at $stop")
                }
                stop++
            }
            assertTrue(stop > 1)
            openRaw(file).use { assertEquals(NaviampStorageSchema.version, it.userVersion()) }
        }
    }

@Test fun aFullDiskReportsTheFailureAndKeepsTheOldDatabase()
```

The full-disk test sets `PRAGMA max_page_count` to the current page count, expects the upgrade to throw, then reopens without the limit and asserts the old version and kept data. `V2_13_3` has nothing to migrate until Task 6; until then the loop skips releases already at the current version.

- [ ] **Step 2: Run them.** Expected: FAIL. The version is old but some tables already exist after a stop.
- [ ] **Step 3: Implement** with a `TransacterImpl(driver)` transaction around create or migrate plus `PRAGMA user_version`.
- [ ] **Step 4: Run them, `*StorageDatabaseInitializerTest*` and `*StorageUpgradeTest*`.** Expected: PASS.
- [ ] **Step 5: Commit** `Run storage upgrades in one transaction (#946)`.

### Task 3: Saves that do not delete children

**Files:**
- Modify: `SQ` (`upsertLibraryTrack`, `upsertKeepDownloadedPolicy`, `upsertOfflinePlaylist`, `upsertLibraryGenreInventoryItem`, `upsertGenreOntologyGenre`)
- Modify: `STORE/StorageLibraryIndexStore.kt`, `STORE/StorageKeepDownloadedStore.kt`, `STORE/StorageGenreOntologyInstaller.kt`, and other callers the compiler reports
- Test: `STORETEST/StorageParentSaveTest.kt`

**Interfaces:**
- Produces, for each of the first four: `update<Name>` returning its changed row count and `insert<Name>` (plain `INSERT`). Callers run the update, then the insert when the count is 0, inside one transaction
- `upsertGenreOntologyGenre` becomes `insertGenreOntologyGenre`; its table is emptied just before

- [ ] **Step 1: Write failing tests** with foreign keys on: `savingATrackAgainKeepsItsCredits`, `savingAKeptCollectionAgainKeepsItsTracks`, `savingAnOfflinePlaylistAgainKeepsItsEntries`, `savingAGenreAgainKeepsItsCounts`. Each saves the parent through the query, adds two children, saves the parent again with a changed name and asserts the new name and both children.
- [ ] **Step 2: Run them.** Expected: FAIL with 0 children.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Add `noParentTableIsReplaced`:** read `SQ` as text, collect every table named after `REFERENCES`, and assert none appears in `INSERT OR REPLACE INTO`. Run all. Expected: PASS.
- [ ] **Step 5: Commit** `Save parent rows without replacing them (#946)`.

### Task 4: Connections that stay open

**Files:**
- Create: `platforms/desktop/src/desktopMain/kotlin/app/naviamp/desktop/cache/DesktopStorageSqlDriver.kt`
- Modify: `DesktopStorageDatabaseDriverFactory.kt`, `AndroidStorageDatabaseDriverFactory.kt`, `NativeStorageDriverFactory.kt`, `STORE/StorageDatabaseCompatibility.kt`
- Test: `platforms/desktop/src/desktopTest/kotlin/app/naviamp/desktop/cache/DesktopStorageSqlDriverTest.kt`, the existing `DesktopStorageDatabaseDriverFactoryTest.kt`, `core/storage/src/appleTest/.../AppleStorageDriverTest.kt`, `apps/android/src/androidTest/kotlin/app/naviamp/android/AndroidStorageConnectionTest.kt`

**Interfaces:**
- Consumes: `upgradeNaviampStorage(driver)` from Task 2
- Produces: `internal class DesktopStorageSqlDriver(url: String, properties: Properties, private val maxIdleConnections: Int = 4) : JdbcDriver()`. `getConnection` takes an idle connection or opens one; `closeConnection` returns it, closing it when four are idle; `close` closes all. It never waits for a connection, so a query run inside another cannot deadlock. Query listeners behave as in `JdbcSqliteDriver`

Order matters on desktop: `create` opens a plain driver with cleanup **off**, runs `upgradeNaviampStorage`, closes it, then opens `DesktopStorageSqlDriver` with `foreign_keys=true`, `busy_timeout=10000`, `journal_mode=WAL`. Older migrations drop tables and must not run with cleanup on.

- [ ] **Step 1: Write failing desktop tests**

```kotlin
@Test fun deletingAServerDeletesItsRowsFromEveryThread()   // delete on a second thread; child count is 0
@Test fun statementsReuseConnections()                     // 200 statements open at most 1 connection
@Test fun aQueryInsideAnotherQueryCompletes()              // 8 nested reads on one thread
@Test fun readsContinueWhileATransactionIsOpen()           // reader sees the old value, no wait
@Test fun closeReleasesTheDatabaseFile()                   // the file can be deleted on Windows afterwards
```

Count connections with an `internal val openedConnections: Int`.

- [ ] **Step 2: Run them.** Expected: FAIL. The first leaves child rows with today's driver.
- [ ] **Step 3: Implement the driver and factory.** The factory test then uses `initializeNaviampStorageDatabase` instead of creating the schema itself.
- [ ] **Step 4: Android.** Pass an `AndroidSqliteDriver.Callback` whose `onConfigure` enables write-ahead logging and whose `onOpen` calls `setForeignKeyConstraintsEnabled(true)`. That applies to every pooled connection; a `PRAGMA` reaches only one. Remove the WAL and foreign key pragmas from `prepareNaviampStorageDriver`, with its test asserting what remains. `AndroidStorageConnectionTest` asserts cleanup from a second thread and a read during an open transaction.
- [ ] **Step 5: Apple.** Set `maxReaderConnections = 3`. Extend `AppleStorageDriverTest` with the same two checks.
- [ ] **Step 6: Run** desktop and storage tests, then the Android test on the `naviamp_api31` emulator. Expected: PASS. Apple tests run on the pull request's Mac check.
- [ ] **Step 7: Commit** `Keep database connections open and configured (#946)`.

### Task 5: Storage executor

**Files:**
- Create: `STORE/NaviampStorageExecutor.kt`
- Modify: `STORE/StorageAudioStore.kt`, `STORE/StorageObjectByteStore.kt`, `STORE/StorageAudioWaveformStore.kt`, and the hosts that construct them (`AndroidStorage.kt`, `DesktopStorageRepositories.kt`, `NaviampStoredApplication.kt`)
- Test: `core/storage/src/commonTest/kotlin/app/naviamp/storage/NaviampStorageExecutorTest.kt`, `STORETEST/SynchronousStorageFunctionsTest.kt`

**Interfaces:**
- Produces:

```kotlin
class NaviampStorageExecutor(dispatcher: CoroutineDispatcher, readers: Int = 3) {
    suspend fun <T> read(block: () -> T): T
    suspend fun <T> write(block: () -> T): T   // one at a time
}
```

- `executor: NaviampStorageExecutor` replaces the three stores' `workContext` parameter. Android and desktop pass `Dispatchers.IO`; Apple passes `Dispatchers.Default`, as today. One executor per database, created by the host beside its driver.

- [ ] **Step 1: Write failing tests:** `writesNeverOverlap` (50 concurrent writes, highest number running is 1), `readsRunBesideAWrite`, `cancellationPropagates`.
- [ ] **Step 2: Implement** with `limitedParallelism`. Run them. Expected: PASS.
- [ ] **Step 3: Move the three stores onto it.** Network transfers stay outside `read` and `write`. Run `*StorageAudioStoreTest*`, `*StorageAudioDownloadSafetyTest*`, `*StorageCriticalStoresTest*`. Expected: PASS.
- [ ] **Step 4: Add `SynchronousStorageFunctionsTest`.** By Java reflection, list the public functions of the repository interfaces in `CacheRepositories.kt` that have no `Continuation` parameter, and assert the list equals a checked-in one grouped by the stage that removes it. A new synchronous function fails the test; stage 6 empties the list.
- [ ] **Step 5: Run the gate, commit** `Give database work one owner (#946)`.

### Task 6: Migration 34, indexes and delayed space reclaiming

**Files:**
- Create: `core/storage/src/commonMain/sqldelight/app/naviamp/storage/34.sqm`
- Modify: `SQ`, `STORE/StorageDatabaseCompatibility.kt`
- Test: `STORETEST/StorageQueryPlanTest.kt`, `STORETEST/StorageSpaceReclaimTest.kt`

**Interfaces:**
- Consumes: `NaviampStorageExecutor` from Task 5
- Produces table `storage_conversion(name TEXT NOT NULL, source_id TEXT NOT NULL DEFAULT '', state TEXT NOT NULL, cursor TEXT, updated_at_epoch_millis INTEGER NOT NULL, PRIMARY KEY(name, source_id))`; `state` is `running` or `done`
- Produces indexes: `library_track_source_album(source_id, remote_album_id, search_title)`, `library_track_source_artist_id(source_id, remote_artist_id, search_album_title, search_title)`, `library_track_source_album_title(source_id, search_album_title, search_title)`, `cached_audio_access(last_accessed_epoch_millis)`, `cached_audio_path(file_path)`, `downloaded_audio_path(file_path)`, `cached_response_type(provider_id, resource_type)`, `pending_provider_action_entity(source_id, action_type, entity_id)`, `cached_image_access(last_accessed_epoch_millis, size_bytes)`
- Drops indexes: `download_retention_track`, `cached_sidecar_status_track`
- Produces: `suspend fun reclaimStorageSpace(driver: SqlDriver, executor: NaviampStorageExecutor, isIdle: () -> Boolean): Boolean`: returns false without running when not idle. `prepareNaviampStorageDriver` no longer runs `VACUUM`

Two indexes carry one more column than the spec lists, so the queries' `ORDER BY` needs no sort. Album and artist list indexes belong to stage 2, with their columns.

- [ ] **Step 1: Write the failing query-plan test.** A helper reads a named query's text from `SQ`, replaces each `?` or `:name` with `1`, and runs `EXPLAIN QUERY PLAN` on a migrated database holding 2,000 seeded tracks.

```kotlin
private val expected = mapOf(
    "selectLibraryTracksForAlbum" to "library_track_source_album",
    "selectLibraryTracksForAlbumTitle" to "library_track_source_album_title",
    "selectLibraryTracksForArtist" to "library_track_source_artist_id",
    "selectResponsesByProviderAndType" to "cached_response_type",
    "oldestCachedAudio" to "cached_audio_access",
    "oldestImages" to "cached_image_access",
    "deletePendingProviderActionsForEntity" to "pending_provider_action_entity",
    "audioFileReferenceCount" to "downloaded_audio_path",
)
@Test fun loopedAndPageQueriesUseTheirIndex() = expected.forEach { (query, index) ->
    val plan = explain(query)
    assertTrue(index in plan, "$query: $plan")
    assertFalse("USE TEMP B-TREE" in plan, "$query: $plan")
}
```

- [ ] **Step 2: Run it.** Expected: FAIL with a scan or a temporary sort.
- [ ] **Step 3: Write `34.sqm` and the matching `SQ` definitions.** Remove the skip added in Task 2.
- [ ] **Step 4: Run** the query-plan, upgrade and interruption tests and `:core:storage:verifySqlDelightMigration`. Expected: PASS, version 35.
- [ ] **Step 5: Move reclaiming.** Tests: `doesNotReclaimWhileBusy`, `reclaimsOncePerSchemaVersion`, `openingDoesNotReclaim`. The shared application runtime calls it after startup, on the executor, while nothing is playing or downloading.
- [ ] **Step 6: Commit** `Add storage indexes and reclaim space when idle (#946)`.

### Task 7: Clean up after deleted servers

**Files:**
- Create: `STORE/StorageLeftoverCleanup.kt`, `STORE/StorageAudioFileJournal.kt`
- Modify: `STORE/StorageAudioStore.kt`, `STORE/StorageCoreRepositoryCatalog.kt`
- Test: `STORETEST/StorageLeftoverCleanupTest.kt`, `STORETEST/StorageAudioDownloadSafetyTest.kt`

**Interfaces:**
- Consumes: `NaviampStorageExecutor`, `storage_conversion`
- Produces:

```kotlin
/** Owns pending_audio_file; moved out of StorageAudioStore, which now uses it too. */
class StorageAudioFileJournal(
    queries: NaviampStorageQueries,
    cachedAudioFileExists: (String) -> Boolean, downloadedAudioFileExists: (String) -> Boolean,
    deleteKnownAudioCacheFile: (String) -> Boolean, deleteKnownDownloadFile: (String) -> Boolean,
    storeAvailable: (storeKind: String) -> Boolean,
    nowEpochMillis: () -> Long,
) {
    fun record(path: String, storeKind: String)
    fun settle(path: String)      // deletes the file unless a row still uses it
    fun settleAll()               // today's reconcileInterruptedAudioWrites, once per start
}

class StorageLeftoverCleanup(
    queries: NaviampStorageQueries, driver: SqlDriver,
    executor: NaviampStorageExecutor, journal: StorageAudioFileJournal,
    nowEpochMillis: () -> Long,
) { suspend fun run() }           // once per database, resumable
```

- The order is always: record the paths and delete the rows in one transaction, then `settle` each path. The existing journal already keeps a file another row uses, and retries one that could not be deleted. `storeAvailable` is new: when the cache or download folder itself is missing, for example on an unplugged drive, the path stays recorded instead of counting as deleted.

- [ ] **Step 1: Move the journal.** No behavior change; `*StorageAudioDownloadSafetyTest*` and `*StorageAudioStoreTest*` pass unmodified.
- [ ] **Step 2: Write failing tests.** Build the database with cleanup off, then delete server `a`:
  - `removesEveryRowOfADeletedServer`: `PRAGMA foreign_key_check` returns nothing; server `b`'s rows are equal before and after
  - `removesChildrenWhoseParentIsGone`: track credits and playlist entries without a parent
  - `keepsAFileAnotherRowUses`
  - `retriesAFileItCouldNotDeleteOnTheNextStart`
  - `keepsPathsWhileTheDownloadFolderIsMissing`
  - `resumesAfterBeingStopped` and `doesNothingTheSecondTime`
- [ ] **Step 3: Run them.** Expected: FAIL, cleanup missing.
- [ ] **Step 4: Implement.** Find rows with `PRAGMA foreign_key_check`, delete them by `rowid` 500 at a time, and repeat until it returns nothing. Record progress as `storage_conversion` name `leftovers`.
- [ ] **Step 5: Run it at startup** from the shared application runtime, after the first connection restore. A failure is logged and never blocks startup.
- [ ] **Step 6: Run the gate, commit** `Clean up after deleted servers (#946)`.

### Task 8: Delete a server completely

**Files:**
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/cache/CacheRepositories.kt`, `NavidromeCoreProviderSessionPort.kt`, `JellyfinCoreProviderSessionPort.kt`, `NaviampCoreConnectionController.kt`, `STORE/StorageCoreRepositoryCatalog.kt`, `STORE/StorageMediaSourceStore.kt`, and the three places that build the session ports
- Create: `STORE/StorageServerDataStore.kt`
- Test: `STORETEST/StorageServerDataStoreTest.kt`, both session port tests, `NaviampCoreConnectionControllerTest.kt`

**Interfaces:**
- Consumes: `StorageAudioFileJournal`, `NaviampStorageExecutor`
- Produces, in `app.naviamp.domain.cache`:

```kotlin
data class ServerDataSummary(val downloadCount: Long, val downloadBytes: Long, val unsentChangeCount: Long)

interface ServerDataRepository {
    /** Null when the server is no longer saved. */
    suspend fun serverDataSummary(sourceId: String): ServerDataSummary?
    /** Deletes the server under every music folder selection. Returns the deleted source ids. */
    suspend fun deleteServer(sourceId: String): Set<String>
}
```

- Both session ports take `serverData: ServerDataRepository`, call `deleteServer`, and clear their current session when the current source is in the returned set.

- [ ] **Step 1: Write failing store tests:** `deletesEveryFolderSelectionOfTheServer`, `leavesOtherServersUntouched`, `summaryAddsUpAllFolderSelections`, `aLockedFileIsRetriedLaterAndTheServerIsStillGone`, `aSharedFileStays`, `summaryIsNullForAMissingServer`. Group sources with `effectiveServerConnectionKey()`.
- [ ] **Step 2: Implement.** In one transaction through the store's recovery-aware `mutate`, record every cached and downloaded path in the journal and delete the `media_source` rows; the database removes the rest. Then settle each path. `pruneUnusedSourceScopes` uses the same helper instead of its own loop.
- [ ] **Step 3: Session port tests:** deleting a server while connected under another of its folder selections ends the session.
- [ ] **Step 4: Controller tests:** `deletingThePlayingServerStopsPlaybackAndItsDownloadsFirst` (assert the recorded order: stop playback, cancel jobs, delete), `aFailedDeleteReportsAndResumesRecovery` (exists; keep passing). Add the ports the controller needs for stopping playback and cancelling a server's jobs as function parameters.
- [ ] **Step 5: Run the gate plus `:providers:navidrome:jvmTest :providers:jellyfin:jvmTest`, commit** `Delete everything saved for a server (#946)`.

### Task 9: Confirmation that says what will go

**Files:**
- Modify: `NaviampSettingsServersPage.kt`, `NaviampSettingsUi.kt`, `NaviampSharedModels.kt`, `NaviampSharedUi.kt`, `NaviampCoreActionGraph.kt`, `NaviampCoreConnectionController.kt`, the 17 `strings.xml` files
- Test: `core/ui/src/renderedTest/kotlin/app/naviamp/ui/NaviampSettingsServersPageUiTest.kt`, `NaviampCoreConnectionControllerTest.kt`

**Interfaces:**
- Consumes: `ServerDataRepository.serverDataSummary`
- Produces: `data class NaviampServerDeletionUi(val connection: NaviampSavedConnectionUi, val downloadCount: Long, val downloadBytes: Long, val unsentChangeCount: Long)`, published as `connectionSettings.pendingDeletion: NaviampServerDeletionUi?`
- Produces commands `Connection.RequestDelete(connection)` and `Connection.CancelDelete`; `Connection.Delete` stays and clears `pendingDeletion`

Text, in this order, each shown only when it applies:

| Key | English |
|---|---|
| `settings_source_delete_message` (changed) | `Delete %1$s? This removes the server and everything Naviamp saved for it, including its library, favorites, history and play queue.` |
| `settings_source_delete_downloads` (plural) | `%1$d downloaded song will be deleted (%2$s).` / `%1$d downloaded songs will be deleted (%2$s).` |
| `settings_source_delete_unsent` (plural) | `%1$d change has not reached the server yet and will be lost.` / `%1$d changes have not reached the server yet and will be lost.` |
| `settings_source_delete_keeps_server` | `Nothing on the server itself is changed.` |

- [ ] **Step 1: Controller tests:** `requestingDeleteShowsCountsAndDeletesNothing`, `cancelKeepsTheServer`, `requestingTwiceShowsTheLatestServer`, `requestingARemovedServerShowsNothing`, `onlyConfirmingDeletes`.
- [ ] **Step 2: Implement the command and state.** The summary is read before the dialog opens, so it never shows placeholder numbers.
- [ ] **Step 3: Page tests:** with 12 downloads and 2 unsent changes all four lines, Cancel and Delete are shown; with none, only the first and last; Cancel and back both send `CancelDelete`.
- [ ] **Step 4: Implement the dialog and all translations.** Use the plural forms each language needs, and the size formatter the Downloads page uses. Run `*NaviampLanguageCatalogTest*`.
- [ ] **Step 5: Run the gate plus `:core:ui:jvmTest`, commit** `Say what deleting a server removes (#946)`.

### Task 10: Measure and check on real devices

**Files:**
- Create: `STORETEST/StorageScaleProbe.kt` (run only with `-Pnaviamp.storage.probe=true`), `docs/performance/2026-storage-redesign.md`

- [ ] **Step 1: Probe.** Build 15,000 albums, 100,000 tracks, 20,000 downloads and 2,000 covers. Time an album's tracks, an artist's tracks, cover eviction, audio eviction, 300 small writes and deleting one of two servers, on `main` and on this branch. Record both.
- [ ] **Step 2: Desktop.** Upgrade a copy of a v2.14.3 profile, never the real one. Check that the queue, downloads and servers are there, delete a second server, and confirm its files are gone and the first server still plays.
- [ ] **Step 3: Android.** The same on the `naviamp_api31` and `naviamp_api34` emulators, then on the Pixel 6a with a fake server. Android 8 has no emulator image here; ask the owner before downloading one. Until it has run, the pull request says Android 8 is unchecked.
- [ ] **Step 4: Full checks.** `./gradlew koverVerify` and the gate. List every changed platform production file with its one-sentence native reason for the pull request.
- [ ] **Step 5: Commit** `Record storage foundation measurements (#946)`.
