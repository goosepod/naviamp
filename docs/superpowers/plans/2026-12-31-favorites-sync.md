# Favorites Sync Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Favorites changed on the server or on another device appear in Naviamp, at most hourly and without reloading a page, and no change made in Naviamp is lost silently.

**Architecture:** A provider returns all favorites in one answer that says whether it is whole. A common `FavoriteChecker` decides when a check is due, has storage save only the differences and looks up what the answer cannot explain. A common `UnsentChangeSender` asks for each item before it sends a stored change, and decides about waiting and giving up. One presentation controller runs both while the app is in use and hands the changed hearts to the loaded pages.

**Tech Stack:** Kotlin Multiplatform, SQLDelight 2.4.1 (SQLite 3.18 dialect limits), Compose Multiplatform.

**Spec:** `docs/superpowers/specs/2026-12-29-storage-redesign-design.md` (sections 2 "Favorites", 3, 4, 7; stage 3 of section 8). Issue: #956, milestone v2.15.0. Builds on #949 and #951.

## Global Constraints

- SQLite 3.18: no `DROP COLUMN`, no `ON CONFLICT DO UPDATE`, no window functions, no JSON functions. Update, then insert when no row changed.
- One migration, `36.sqm` (database version 37), because `35.sqm` is on `main`. Later tasks edit it; none adds another. A table others reference is never dropped or rebuilt.
- Read-then-write transactions call `queries.takeWriteLock()` first. All database work goes through `NaviampStorageExecutor`; every new or changed repository function is `suspend`.
- Everything is common code. No platform production file should change; a change needs a one-sentence native reason.
- The server wins, except over a change that was not sent. At least one hour lies between automatic checks. A manual refresh checks at once.
- An answer that failed or was cut short removes nothing.
- A lost connection or an expired sign-in never counts as a refusal.
- New UI text goes to `strings.xml` and all 16 translations. Settings export, import and sync do not change, because there is no new setting.
- No dead or duplicate code: each task deletes what it replaces, with its tests.
- Left out: downloads that follow favorites (stage 4) and the hearts of the play queue's own copies (stage 5).
- Never use real Naviamp data. Device checks only on desktop, an Android emulator and the Pixel 6a.

**How to build.** Every Gradle call goes through the queue script, one at a time, without a pipe, with a 600000 ms timeout or in the background:

```
pwsh -NoProfile -File "<queue script>" "<this worktree>" "<log file>" <tasks> -Pkotlin.native.enableKlibsCrossCompilation=false
```

The stage 2 working notes (`.superpowers/sdd/2026-12-30-library-rows/notes.md`) name the queue script and the log folder; use a `stage3` folder beside `stage2`. Desktop tests also need `-Pnaviamp.bass.platform=windows-x64 -Pnaviamp.bass.test.outputDevice=0` and the Visual Studio BuildTools cmake folder on PATH. iOS compiles in CI.

**The gate**, once before each commit: `verifyCoreFirstArchitecture :core:storage:jvmTest :core:storage:verifySqlDelightMigration :core:domain:jvmTest :core:app:jvmTest :core:presentation:jvmTest :core:ui:jvmTest :providers:navidrome:jvmTest :providers:jellyfin:jvmTest`. Expected: BUILD SUCCESSFUL, 0 failed.

## What the code does today

Paths are shortened: `domain/` is `core/domain/src/commonMain/kotlin/app/naviamp/domain/`, and likewise `storage/`, `app/` and `presentation/` in their modules.

| Fact | Where |
|---|---|
| Stored changes are sent oldest first, 50 at a time, without asking first, and every failure counts alike. 50 stuck ones block the rest. | `domain/provider/PendingProviderActions.kt:49-76` |
| They are sent only on connect, reconnect and after a listen. | `presentation/NaviampCore.kt:823-829`, `app/NaviampProviderActionController.kt:103-119` |
| A heart changed online does not delete an older stored change of the same item, which can later undo it. | `app/NaviampProviderActionController.kt:156-187` |
| Deleting a stored change notes "changed now", so an answer asked for earlier is ignored. Right for a sent change, wrong for a dropped one. | `storage/StoragePendingProviderActionStore.kt:42-53` |
| That store works on the caller's thread. | same file |
| An identical answer writes nothing, so `last_verified_at_epoch_millis` stays. | `storage/StorageFavoriteStore.kt:204-208` |
| Any answer, also for one page of tracks, gives an existing row the current folder scope. | `storage/StorageFavoriteStore.kt:206-207` |
| Hearts that come with a download are kept out only by times held in memory, which a restart forgets. | `storage/StorageFavoriteStore.kt:81-100`, `StorageFavoriteAnswerTimes.kt:49` |
| Home asks for the favorite artists on every load. | `domain/home/HomeService.kt:201-227` |
| The list refresh asks nothing for favorites; hearts come with its pages. | `domain/library/LibraryListRefresher.kt:84,110` |
| Navidrome's favorites are remembered for 15 s, and an answer without `starred2` looks like "no favorites". | `NavidromeProvider.kt:219-225` |
| Jellyfin's `track()` turns every failure into "not found"; its exception has no status code. | `JellyfinProvider.kt:232-233`, `JellyfinAuthentication.kt:348-370` |
| With two or more Jellyfin libraries selected, the answer covers all libraries. | `JellyfinProvider.kt:951` |
| A common lifecycle observer already knows when the app is on screen. | `presentation/NaviampDiscoveryAcquisitionRefresh.kt:10-25` |
| The playback session is saved on the caller's thread. | `app/NaviampPlaybackSessionController.kt:126-131`, `presentation/NaviampCorePlaybackController.kt:575-600` |

## Decisions

Each with its reason and what it costs if wrong.

**When a check runs**

1. **One loop, alive only while the app is on screen** and connected to a server that supports favorites. It starts again on connect, on a change of server or folders and on return, and looks at the clock at least every five minutes. Playing in the background or in a car never checks. It uses the common lifecycle, so no platform file changes. *Cost:* a desktop window that is open but covered still checks hourly.
2. **The last check is stored per server and folder scope** in `favorite_sync_state`, with the device's clock. A new scope is due at once. A whole check gives its rows the new scope, so it also removes the times of the server's other scopes: whoever goes back to the folders from before gets a check at once, and no row claims meanwhile that there are no favorites. A time in the future counts as due, as in `LibraryListRefresher.kt:38`. Waiting in steps of five minutes makes sleep and clock changes harmless. *Cost:* a clock set forward causes one early check.
3. **A check counts when the server answered anything, also a refusal or a partial answer.** If the server was not reached or wanted a new sign-in, nothing is stored and the next try comes after five minutes, on reconnect or on return. *Cost:* after a partial answer, removals wait an hour or for a manual refresh.
4. **Nothing is asked twice.** Home stops asking for favorite artists and shows the saved ones; the check brings them. List pages keep their hearts, which cost no request. A check on connect, on return and by hand share one run. Navidrome's check fills the 15-second memory, so Home's sonic rows, which need whole tracks, normally use the same answer. *Cost:* if Home asks first, Navidrome gets one extra request.
5. **Keep downloaded still asks for favorites itself on connect** (`NaviampCoreDownloadsController.kt:816`) until stage 4.

**What an answer means**

6. **Navidrome uses `getStarred2` only.** It has all three kinds and no pages. Its own API would need three paged lists and a second sign-in. The answer is whole when every selected folder returned a `starred2` object. The check never uses the 15-second memory. *Cost:* a server that leaves out an empty `starred2` never has removals applied from a check.
7. **Jellyfin is whole when, for each kind, all pages came and the items received reach `TotalRecordCount`.** Without that number, or when a page brings nothing new before the end, it is not whole.
8. **Only a check gives a row its folder scope,** whole or not, and only the items that its answer lists: the server saw them in these folders. Otherwise a selected folder that is gone on the server would hide favorites for good, because no answer is whole any more. A check that moved rows removes the times of the other scopes. Hearts from pages, lists and look-ups leave the scope alone, and a new row gets the empty scope. Otherwise a track from another folder, seen in a playlist, would be removed by the next check. This changes `saveServerHearts` from stage 2. *Cost:* after a folder change, favorite artists appear when the check is done, not with the list.
9. **Look-ups take rows that do not have the current scope after a whole answer was saved,** without an unsent change, never verified first, then longest ago, at most 20. Each look-up writes its time itself, also when nothing changed and when the server refused that item, so no item keeps its turn. "Gone" removes the heart. A lost connection ends the run. *Cost:* 1,000 favorites outside the folders need 50 checks to go round.
10. **A heart that came with a download is added only until a server's first whole check.** That is stored, so a restart does not forget it.

**Unsent changes**

11. **Ask, then send.** If the server already agrees, the change is settled: its row goes and the server's heart and date are saved, without noting a change of the user. Otherwise it is sent, and today's "sent" path is used.
12. **One order per item.** A direct change and the sending of a stored one of the same item wait for each other. A direct success deletes stored changes of that item. While offline a change is only stored and never waits.
13. **Four kinds of failure.** *Connection:* no answer, time-out, 408, 425, 429, 5xx, a rate limit, or an answer that is not the server's, such as a hotspot page. *Sign-in:* Subsonic 40 to 44, HTTP 401 and 407. *Gone:* Subsonic 70, or an empty Jellyfin look-up. *Refused:* every other Subsonic code, and on Jellyfin HTTP 400, 403, 404 and other 4xx. Any HTTP error from Navidrome itself counts as connection, because Navidrome reports refusals inside a normal answer. *Cost:* a proxy that always blocks one address leaves that change waiting for ever. That is better than losing it.
14. **Waits after refusals:** 15 minutes, 1 hour, 6 hours, 18 hours, then a day each. So the fifth refusal comes after 25 hours and 15 minutes. Both conditions, five refusals and 24 hours since the first, are checked. A manual refresh tries all at once. *Cost:* a server permission that was fixed is noticed up to 18 hours later, or on refresh.
15. **Nothing blocks.** All due changes are tried, those not tried for longest first, and hearts before listens only among equals. Otherwise three hearts that always look like a lost connection would end every run before the first listen. A sign-in failure ends the run. Three connection failures in a row end it too; one alone may be a single bad item.
16. **Giving up happens only while the app is on screen.** In the background, an item that is gone or refused often enough waits another day and is tried again when the app is open. What a run gives up is settled together at its end, in one step with its result, so a run that is stopped halfway leaves the rows in place. So the notice is always seen, and no "not yet told" state has to be stored. *Cost:* some more requests in the background.
17. **When given up,** the heart from the look-up is shown. If even the look-up was refused, the row goes and the check that follows decides.
18. **A listen cannot be looked up.** It follows the same waits. As today, a listen whose answer was lost can count twice.

**What users see**

19. **One notice for each run that gives up something:** it says what was lost, as the design asks. For one favorite whose name is saved on the device: "The favorite change for “Name” could not be saved on your server." (it can be a removal) Otherwise: "Some favorites or plays could not be saved on your server." It appears in the bottom notices, like "Could not update the favorite." An unfavorite of an item that is gone is no loss and is not mentioned. *Cost:* of several lost items, users do not learn which.
20. **After the server's first whole check, in any folder scope, every page shows the saved heart,** also where the page comes from a saved response, an offline playlist or the history. Before that, hearts are shown as received, except where a row or an unsent change says otherwise. Left for stage 5: the queue and Now Playing.
21. **Home's line "Showing saved favorites. Refresh to try again."** appears only when offline or when the last check failed.

**Deferred items from stage 2**

| Item | Decision |
|---|---|
| A look-up must write its own time | Task 1 |
| Dropping an unsent change | Task 2 |
| After a failed conversion, a server "no" or a sent change was not noted | Corrected by the first whole check and the look-ups; test in Task 1 |
| A restarted old download brings back a removed heart | Task 1 |
| A never-checked artist heart stays | Look-ups, Tasks 1 and 4 |
| The album list of other folders outvotes a heart | Corrected by the check, Task 1 |
| Old copies in history, offline playlists and saved responses | Task 8 |
| Now Playing's heart is gone after a restart | Stage 5: it is the queue's own copy |
| The session save waits on the main thread | Task 9 |
| Favorite artist activity runs on the caller's thread | Task 9; `SynchronousStorageFunctionsTest` assigns it here |
| Clear library, Delete and full refresh on the main thread; identity migration | Stage 6, with the other synchronous stores |
| Tracks of old folders stay saved | Stage 4, with downloads |
| Jellyfin with two or more libraries is not filtered; an album list with missing files | Own issues, older than this work. A check is then a superset, which removes nothing wrongly |

**Where stage 4 connects:** `NaviampCoreFavoriteSyncController.onHeartsChanged` (Task 7) gets every change a check found, and `FavoriteCheckResult.Answered.isWhole` says whether removals count. `setTrackFavorite` stays the place for a favorite made in Naviamp.

## For the owner

Nothing. Every open point has a sensible default above.

## Review Focus

1. A favorite outside the selected folders disappears after a look-up or after its playlist was opened (Task 1, `aHeartSeenOnAPageOfAnotherFolderSurvivesTheNextCheck`).
2. An old or broken Navidrome answer removes all hearts: the 15-second memory, or a missing `starred2` (Task 3, `anAnswerWithoutStarred2IsNotWhole`, `aCheckNeverUsesTheRememberedAnswer`).
3. The user changes a heart again while its stored change is being asked for or sent (Task 5, `aChangeMadeWhileTheOldOneIsSentWins`).
4. Restarts, sleep or a wrong clock cause checks in a loop, or none (Task 4, `theHourSurvivesARestartAndAWrongClock`).
5. A hotspot page or 50 stuck changes use up tries or block newer changes (Task 5, `aHotspotPageIsNoRefusal`, `fiftyStuckChangesDoNotBlockANewOne`).

---

### Task 1: Save checks and look-ups

**Files:**
- Create: `core/storage/src/commonMain/sqldelight/app/naviamp/storage/36.sqm`
- Modify: `NaviampStorage.sq` beside it
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/library/Favorites.kt`, `domain/home/HomeService.kt`
- Modify: `core/storage/src/commonMain/kotlin/app/naviamp/storage/StorageFavoriteStore.kt`, `StorageProviderIdentityMigrationStore.kt`
- Test: `StorageFavoriteStoreTest.kt`, `StorageHeartPlacesTest.kt`, `StorageProviderIdentityMigrationStoreTest.kt`, `StorageQueryPlanTest.kt`, `StorageUpgradeTest.kt`, `StorageUpgradeInterruptionTest.kt`, `UpgradeFixtures.kt`, `StorageLibraryConversionTest.kt`; the fakes `FakeFavorites.kt`, `FakeSavedLibrary.kt`, `LibraryListRefresherTest.kt`

**Interfaces produced:**

```kotlin
/** All favorites of a server in the selected folders, as far as they came. */
class FavoritesAnswer(
    /** With names, because Home shows artists that no saved list may have. */
    val artists: List<Artist>,
    val albums: List<ServerHeart>,
    val tracks: List<ServerHeart>,
    /** Why it is not whole; null when it has every favorite. */
    val failure: Exception?,
) { val isWhole: Boolean }

/** Hearts that changed, by ID, each with its new date; null is not a favorite any more. */
class FavoriteChanges(val byKind: Map<FavoriteKind, Map<String, String?>>) {
    val isEmpty: Boolean
    operator fun plus(other: FavoriteChanges): FavoriteChanges
    companion object { val None: FavoriteChanges }
}

data class FavoriteCheckTimes(val lastCheckAtEpochMillis: Long, val lastWholeAtEpochMillis: Long?)
data class FavoriteKey(val kind: FavoriteKind, val id: String)

// FavoriteRepository gains:
suspend fun checkTimes(sourceId: String, catalogKey: String): FavoriteCheckTimes?
/** Saves the differences of all kinds and the time of the check in one transaction. */
suspend fun saveCheck(sourceId: String, catalogKey: String, answer: FavoritesAnswer, requestedAtEpochMillis: Long): FavoriteChanges
/** Favorites that the whole answer just saved for [catalogKey] did not have. Never looked up first, then longest ago. */
suspend fun favoritesToLookUp(sourceId: String, catalogKey: String, limit: Int): List<FavoriteKey>
/** What the server said about one item. Null for [heart]: it refused, and only the time is saved. */
suspend fun saveLookUp(sourceId: String, key: FavoriteKey, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges
```

`saveServerHearts` loses `hasAllFavorites`. Home's caller loses the argument here and the whole request in Task 7.

`36.sqm`, exactly (the last three columns are for Task 2):

```sql
CREATE TABLE favorite_sync_state (
  source_id TEXT NOT NULL REFERENCES media_source(id) ON DELETE CASCADE,
  catalog_key TEXT NOT NULL,
  last_check_at_epoch_millis INTEGER NOT NULL,
  last_complete_at_epoch_millis INTEGER,
  PRIMARY KEY(source_id, catalog_key)
);
-- Old "now playing" reports are never sent.
DELETE FROM pending_provider_action WHERE action_type = 'report_now_playing';
ALTER TABLE pending_provider_action ADD COLUMN refusal_count INTEGER NOT NULL DEFAULT 0;
ALTER TABLE pending_provider_action ADD COLUMN first_refused_at_epoch_millis INTEGER;
ALTER TABLE pending_provider_action ADD COLUMN next_try_at_epoch_millis INTEGER;
```

`attempt_count` cannot decide about giving up, because in existing databases it also counts lost connections.

- [ ] **Step 1: Failing upgrade tests.** Every `ReleaseSchema` upgrades to 37, keeps its unsent changes except "now playing", and gives them 0 refusals. Add the columns to `KeptTable("pending_provider_action")` and an `undoMigration36` that `undoMigration35` calls first. Run `:core:storage:jvmTest --tests '*Upgrade*'`. Expected: FAIL, version 36.
- [ ] **Step 2: Write `36.sqm` and the same schema in `NaviampStorage.sq`,** new columns last. Run the same tests and `:core:storage:verifySqlDelightMigration`. Expected: PASS, including a stop at every statement.
- [ ] **Step 3: Failing store tests** in `StorageFavoriteStoreTest`:
  - `aCheckAppliesWhatTheServerAddedAndRemoved`: all three kinds; the returned changes have exactly the changed IDs and dates.
  - `aCheckWithNothingChangedWritesNoFavorites`: the second time no statement writes `favorite_item`; one writes `favorite_sync_state`.
  - `aCheckIsSavedWholeOrNotAtAll`: a driver failure in the third kind leaves hearts and time as before.
  - `anAnswerThatIsNotWholeOnlyAdds`: nothing removed, `last_complete_at` unchanged, `last_check_at` set.
  - `anUnsentChangeAndANewerChangeWinOverACheck`, in both directions, also when the heart is missing from the answer.
  - `aLateListPageDoesNotUndoACheck`: page asked for at 100, check at 200, page saved last.
  - `aCheckOfOtherFoldersRemovesNothing`: rows of scope A stay after a whole answer for B, and are returned by `favoritesToLookUp`.
  - `aHeartSeenOnAPageOfAnotherFolderSurvivesTheNextCheck`: `saveServerHearts` for an unknown item, then a whole check without it: the heart stays and is to be looked up.
  - `lookUpsTakeTurns`: 45 rows, limit 20, every look-up answers the same as stored: three rounds cover all 45, and the first 20 come again only then.
  - `aRefusedLookUpLosesItsTurn` and `aLookUpKeepsTheFolderScope`.
  - `anOldDownloadDoesNotBringBackARemovedHeart`: whole check, new repository objects as after a restart, `addHearts`: nothing added. Before the first whole check it adds.
  - `aCheckCorrectsAFailedConversion`: conversion fails, server says "no": the heart is gone after the check or its look-up.
  - `aCheckOfADeletedServerSavesNothing`.
  - In the identity migration test: the state rows are gone, so the next check is due at once.
- [ ] **Step 4: Implement.** `missingFavorites` moves into `saveCheck`. `saveServerHearts`, `addHearts`, `saveCheck` and `saveLookUp` share one comparison. `saveCheck` also saves artist names. Keep `StorageFavoriteAnswerTimes` for overlapping requests. Add the look-up query to `StorageQueryPlanTest`: it searches by `source_id`, without a full scan.
- [ ] **Step 5: Remove** the `hasAllFavorites` parameter and `theFolderScopeIsRecordedWithoutBeingAChange`, `anAnswerWithAllFavoritesRemovesOnlyWhatWasSeenInItsScope`, `anAnswerWithAllFavoritesSaysNothingAboutAnotherScope` and `homeAndTheArtistListKeepTheNewerAnswer` where the tests above cover them. Adapt the scope part of `StorageHeartPlacesTest` to decision 8.
- [ ] **Step 6: Run the gate and commit** `Save what a favorites check finds (#956)`.

### Task 2: Store unsent changes off the main thread

**Files:**
- Modify: `domain/provider/PendingProviderActions.kt`, `storage/StoragePendingProviderActionStore.kt`, `storage/StorageCoreRepositoryCatalog.kt`, `NaviampStorage.sq`, `storage/StorageMaintenanceStore.kt`, `app/NaviampProviderActionController.kt`, `presentation/NaviampCoreSomethingNewController.kt`
- Test: `StorageCriticalStoresTest.kt`, `StorageFavoriteStoreTest.kt`, `StorageServerDataStoreTest.kt`, `StorageLibraryConversionTest.kt`, `PendingProviderActionsTest.kt`, `NaviampProviderActionControllerTest.kt`, `NaviampListenReportingTest.kt`, and the three empty fakes (`EmptyPendingProviderActions.kt`, `NaviampCoreTestServices.kt`, `NaviampCoreTest.kt`)

**Interfaces produced:**

```kotlin
data class PendingProviderAction(
    val id: Long, val sourceId: String, val actionType: String, val entityId: String,
    val boolValue: Boolean? = null, val longValue: Long? = null, val createdAtEpochMillis: Long,
    val lastAttemptAtEpochMillis: Long? = null,
    val refusalCount: Int = 0, val firstRefusedAtEpochMillis: Long? = null, val nextTryAtEpochMillis: Long? = null,
)

interface PendingProviderActionRepository {
    /** Nothing when the server is not saved any more. */
    suspend fun enqueuePendingProviderAction(
        sourceId: String, actionType: String, entityId: String, boolValue: Boolean? = null,
        longValue: Long? = null, replaceMatchingEntityAction: Boolean = false,
    )
    /** All of a server's: not tried for longest first, then hearts before listens, then oldest. */
    suspend fun pendingProviderActions(sourceId: String): List<PendingProviderAction>
    /** It was sent. */
    suspend fun deletePendingProviderAction(id: Long)
    /** The user's newest change of this item reached the server directly. */
    suspend fun deletePendingProviderActions(sourceId: String, actionType: String, entityId: String)
    /** It was not sent: the server agreed already, or it was given up. [heart] is what the server has, if known. */
    suspend fun settlePendingProviderAction(id: Long, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges
    /** The server could not be asked. This is no refusal. */
    suspend fun postponePendingProviderAction(id: Long, errorMessage: String?)
    suspend fun refusePendingProviderAction(id: Long, errorMessage: String?, nextTryAtEpochMillis: Long)
}
```

- [ ] **Step 1: Failing tests** in `StorageCriticalStoresTest`, and in `StorageFavoriteStoreTest` where hearts are compared:
  - `aSettledChangeTakesTheServersHeartAndDate`.
  - `aSettledChangeIsNotAChangeOfTheUser`: an answer asked for before the settling is still saved.
  - `aSentChangeStillWinsOverAnOlderAnswer` (kept from today).
  - `settlingLeavesANewerChangeAlone`: the row was replaced meanwhile; the old ID changes nothing, neither row nor heart.
  - `onlyRefusalsAreCounted`: postpone sets the last try and the error but not `refusal_count`; refuse raises it and keeps the first time.
  - `aStuckChangeMovesBehindTheOthers`.
  - `aChangeOfADeletedServerIsNotStored`: no exception.
  - `noPendingChangeIsReadOnTheCallersThread`, in the style of the executor tests.
- [ ] **Step 2: Implement** with the executor and `takeWriteLock`. `settle` uses the comparison of Task 1. The count "failed" in diagnostics uses `refusal_count > 0`.
- [ ] **Step 3: Adapt the callers.** `pendingListenTrackIds` and the `pendingListens` parameter become `suspend`.
- [ ] **Step 4: Remove** `PendingActionReportNowPlaying`, `enqueueNowPlaying` and `enqueueTrackFavorite` (only tests call them, with `explicitOfflineActionsUseTheSameGraphOwnedQueuePolicy`), `markPendingProviderActionFailed`, `attemptCount`, `lastError`, the `limit` parameter and the unused queries `pendingProviderActionCount` and `failedPendingProviderActionCount`. `AndroidStorage.kt:80` only delegates and needs no edit.
- [ ] **Step 5: Run the gate and commit** `Store unsent changes off the main thread (#956)`.

### Task 3: What servers answer

**Files:**
- Create: `domain/provider/ProviderFailure.kt`
- Modify: `domain/provider/MediaProvider.kt`, `app/NaviampProviderActionController.kt` (forward the two functions)
- Modify: `providers/navidrome/src/commonMain/kotlin/app/naviamp/provider/navidrome/NavidromeProvider.kt`
- Modify: `providers/jellyfin/src/commonMain/kotlin/app/naviamp/provider/jellyfin/JellyfinProvider.kt`, `JellyfinAuthentication.kt`
- Test: `NavidromeProviderTest.kt`, `OpenSubsonicAuditTest.kt`, `JellyfinProviderTest.kt`, `NaviampProviderActionControllerTest.kt`, new `ProviderFailureTest.kt`

**Interfaces produced:**

```kotlin
enum class ProviderFailureKind { Connection, SignIn, Gone, Refused }
/** A provider failure that knows what it means for the request. */
interface ProviderFailure { val failureKind: ProviderFailureKind }
/** Looks through the causes. [ProviderFailureKind.Connection] for everything unknown, so that nothing is given up by mistake. */
fun providerFailureKind(error: Throwable): ProviderFailureKind

// MediaProvider gains:
/**
 * All favorites of the selected folders, asked for now. Throws when the server gave nothing at all.
 * Null when it has no favorites.
 */
suspend fun favorites(): FavoritesAnswer? = null
/** One item's heart, by the lightest request. Null when the server does not have the item. */
suspend fun lookUpFavorite(key: FavoriteKey): ServerHeart? = error("No favorites")
```

- [ ] **Step 1: Failing Navidrome tests:**
  - `favoritesComeFromEverySelectedFolder`: one request per folder, each item once.
  - `aFolderThatFailsLeavesTheOthersHearts`: `isWhole` is false. If the first request fails for its connection or sign-in, `favorites()` throws.
  - `anAnswerWithoutStarred2IsNotWhole`; an empty `starred2` is whole.
  - `aCheckNeverUsesTheRememberedAnswer`: two calls make two requests, and `favoriteTracks()` right after makes none.
  - `aLookUpMakesOneRequest`: `getSong`, `getAlbum` or `getArtist`, without artist information; code 70 gives null; an answer without the item throws.
  - `failuresAreSortedByMeaning`: a table with codes 0, 10, 30, 40 to 44, 50, 60, 70, HTTP 401, 403, 404, 429, 500, 503, an HTML page, a rate limit and a time-out, as in decision 13.
- [ ] **Step 2: Implement for Navidrome.** The 15-second memory is filled from `favorites()` only when whole.
- [ ] **Step 3: Failing Jellyfin tests:**
  - `allPagesOfAllKindsAreRead`: 501 artists, and more than one page of tracks.
  - `itemsThatAreNoFavoritesAreLeftOut`: a server that ignores the filter and lists everything; items marked as no favorite are not in the answer. An item without any mark is listed with an unknown date.
  - `aListThatEndsBeforeItsTotalIsNotWhole`, also without a total, and when a page repeats items.
  - `aPageThatFailsKeepsWhatCame`.
  - `aLookUpAsksForTheItemInAList`: `Items?ids=...&userId=...` without `parentId`; an empty list gives null; 404 is a refusal and not "gone", because a wrong address answers so too; an answer without `Items` throws.
  - `failuresAreSortedByMeaning`: 400, 401, 403, 404, 408, 429, 500, 503, an HTML page, a time-out.
- [ ] **Step 4: Implement for Jellyfin.** `JellyfinException` gets `statusCode: Int?`; messages stay.
- [ ] **Step 5: Run the gate and commit** `Ask servers for all favorites and for one (#956)`.

### Task 4: Decide when to check, and check

**Files:**
- Create: `domain/library/FavoriteChecker.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/library/FavoriteCheckerTest.kt`, `FakeFavorites.kt`; `core/storage/src/jvmTest/kotlin/app/naviamp/storage/FavoriteCheckStorageTest.kt`

**Interfaces produced:**

```kotlin
sealed interface FavoriteCheckResult {
    /** The server was not reached or wants a new sign-in. Nothing was saved. */
    data class NotReached(val kind: ProviderFailureKind) : FavoriteCheckResult
    data class Answered(val isWhole: Boolean) : FavoriteCheckResult
    /** The server was changed or deleted meanwhile, or has no favorites. */
    data object Ended : FavoriteCheckResult
}

class FavoriteChecker(private val favorites: FavoriteRepository, private val nowEpochMillis: () -> Long) {
    /** 0 when a check is due now. */
    suspend fun millisUntilDue(sourceId: String, provider: MediaProvider): Long
    /**
     * [onSaved] gets every change as soon as it is saved, also when the check is cancelled or ends right after.
     * It runs together with the save and cannot be cancelled apart from it, so it must be short.
     */
    suspend fun check(
        sourceId: String, provider: MediaProvider, isCurrent: () -> Boolean, onSaved: suspend (FavoriteChanges) -> Unit,
    ): FavoriteCheckResult
}
internal const val TimeBetweenFavoriteChecks: Long // one hour
internal const val LookUpsPerCheck: Int // 20
```

- [ ] **Step 1: Failing tests** in `FavoriteCheckerTest`:
  - `theHourSurvivesARestartAndAWrongClock`: a new checker on the same storage waits for the rest of the hour; a stored time in the future is due; exactly one hour is due.
  - `anotherFolderScopeIsDueAtOnce`.
  - `aCheckThatDidNotReachTheServerDoesNotCount`, for connection and sign-in; a refusal and a partial answer count.
  - `theStartTimeIsTakenBeforeTheRequest`: a heart changed while the answer is on its way stays.
  - `atMostTwentyItemsAreLookedUp` and `onlyAWholeAnswerLeadsToLookUps`.
  - `aRefusedLookUpDoesNotStopTheOthers`; `aLostConnectionEndsTheLookUps` and what came before is saved.
  - `aGoneItemLosesItsHeart`.
  - `aServerSwitchEndsTheCheck`: nothing is saved after `isCurrent` turns false.
  - `everySavedChangeIsHandedOut`: cancelled in a look-up, cancelled while the check is being written, ended by a switch in a look-up, and a storage error in a look-up: what was saved before was handed out, once.
- [ ] **Step 2: Failing tests** in `FavoriteCheckStorageTest`, with the real store and a scripted provider for each server kind: additions and removals on each side; offline favorite and unfavorite; folders A, then B, then A again; an answer without dates keeps the saved dates.
- [ ] **Step 3: Implement,** run the gate, commit `Check favorites at most hourly (#956)`.

### Task 5: Send stored changes safely

**Files:**
- Create: `domain/provider/UnsentChangeSender.kt`
- Modify: `app/NaviampProviderActionController.kt`, `app/NaviampApplicationControllers.kt`, `app/NaviampApplicationStatusController.kt`, `domain/provider/PendingProviderActions.kt`, `presentation/NaviampCore.kt` (the `replay` call)
- Test: new `UnsentChangeSenderTest.kt`; `NaviampProviderActionControllerTest.kt`, `NaviampListenReportingTest.kt`, `PendingProviderActionsTest.kt`

**Interfaces produced:**

```kotlin
data class UnsentChangeResult(
    val changes: FavoriteChanges,
    /** Favorites and listens the user has to be told about. */
    val lost: List<PendingProviderAction>,
)

class UnsentChangeSender(private val repository: PendingProviderActionRepository, private val nowEpochMillis: () -> Long) {
    suspend fun send(
        sourceId: String, provider: MediaProvider,
        /** The user asked, so what still waits after a refusal is tried too. */
        includesWaiting: Boolean = false,
        /** Whether a notice would be seen now. Otherwise nothing is given up. */
        mayGiveUp: Boolean = false,
    ): UnsentChangeResult
    /** Runs [change] of one item after any other of the same item. */
    suspend fun <T> inOrder(sourceId: String, actionType: String, entityId: String, change: suspend () -> T): T
}

// NaviampProviderActionController: replay(...) becomes
suspend fun send(sourceId: String, provider: MediaProvider, includesWaiting: Boolean = false, mayGiveUp: Boolean = false): UnsentChangeResult
```

- [ ] **Step 1: Failing tests** in `UnsentChangeSenderTest`:
  - `aChangeTheServerHasAlreadyIsNotSent`: no star request; the server's date is saved.
  - `aChangeTheServerLacksIsSent`, in both directions.
  - `aLostConnectionOrSignInNeverCounts`: 20 runs leave 0 refusals.
  - `aHotspotPageIsNoRefusal`.
  - `refusalsWaitLongerEachTime`: 15 minutes, 1, 6 and 18 hours; not tried before; a next try further away than a day is due, because the clock was wrong.
  - `fiveRefusalsInAnHourDoNotGiveUp` and `fiveRefusalsOverADayDo`: the look-up's heart is saved and `lost` has that change.
  - `aGoneItemIsGivenUpAtOnce`: `lost` has a favorite, and not an unfavorite.
  - `nothingIsGivenUpInTheBackground`: gone and refused five times; the row stays, and the next run on screen gives it up.
  - `fiftyStuckChangesDoNotBlockANewOne`: 60 refused ones and one new one; the new one is sent in the same run.
  - `threeLostConnectionsInARowEndTheRun`, and one between successes does not.
  - `aListenIsSentWithoutALookUpAndWaitsLikeAHeart`, with its original time.
  - `anUnknownChangeIsRefusedAndNotRepeatedForEver`.
- [ ] **Step 2: Failing tests** in `NaviampProviderActionControllerTest`:
  - `aChangeMadeWhileTheOldOneIsSentWins`: the old one hangs in its look-up; a direct change of the same item waits, then is the last request the server gets; another item does not wait.
  - `aDirectChangeRemovesTheStoredOne`: stored offline, changed online, next run sends nothing.
  - `anOfflineChangeNeverWaits`.
  - `aDirectChangeOfAGoneItemFails`: nothing is stored and the page says "Could not update the favorite."
  - `aCancelledSendKeepsTheChange`.
  - `aListenIsStoredWhileALongRunIsSending`: a run hangs; a listen that qualifies is in storage before the run ends, also when its caller is cancelled right after, and it is sent once.
  - `theNextListenIsStoredWhileARunIsSending`: with the real `NaviampListenReporting`; `submitListen` returns once the listen is stored, and the run goes on in the app's scope, with at most one more run waiting per server.
  - `heartsThatNeverGetThroughDoNotBlockListens`: three hearts that always fail as a lost connection, one listen; it is sent by the second run.
  - `aRunStoppedHalfwayKeepsWhatItWouldGiveUp`: the rows are still there after a restart, and the next run tells the user.
  - `aStorageErrorOnAnotherChangeDoesNotSendAListenTwice`: postponing an older listen fails after the new one was sent.
- [ ] **Step 3: Implement.** Two runs at once share `replayMutex`; `inOrder` is separate, so a heart never waits for a long list of listens. `submitListen` looks for a duplicate and stores the listen before it waits for a run, and a cancelled caller does not stop these two steps.
- [ ] **Step 4: Remove** `replayPendingProviderActions`, `PendingProviderActionSyncResult`, `applyTo`, `providerActionSyncStatus` with its English texts, `applicationStatus` and `NaviampApplicationStatusArea.ProviderActions` (production passes no status: `NaviampCoreServiceDefaults.kt:94`), and the tests of these. Keep in `PendingProviderActionsTest` only what still has a subject, or delete the file.
- [ ] **Step 5: Run the gate and commit** `Ask the server before sending a stored favorite (#956)`.

### Task 6: Show changed hearts on the loaded pages

**Files:**
- Modify: `presentation/NaviampCoreMediaRegistry.kt`, `NaviampCoreMediaTransactions.kt`, `NaviampCoreDownloadsController.kt`
- Create: `core/presentation/src/commonTest/kotlin/app/naviamp/presentation/NaviampCoreChangedHeartsTest.kt`

**Interfaces produced:**

```kotlin
// NaviampCoreMediaRegistry; replaces updateTrack(track), updateAlbum(album) and updateArtist(artist)
fun updateHearts(changes: FavoriteChanges)
// NaviampCoreDownloadsController; replaces trackFavoriteChanged(track)
fun trackHeartsChanged(hearts: Map<String, String?>)
// NaviampCoreMediaTransactions; the user's own changes use it too
/** Gives every loaded page the hearts in [changes]. Does nothing when [sourceId] is not shown any more. */
fun showHearts(sourceId: String, changes: FavoriteChanges)
```

- [ ] **Step 1: Failing tests:**
  - `aChangedHeartShowsEverywhere`: one album, artist and track in Home, search, library, album, artist and playlist pages and downloads; no provider call; scroll position and refresh generation unchanged.
  - `manyChangesAreOneUpdate`: 5,000 changes publish the shell state once per kind at most.
  - `aPageThatLoadsMeanwhileGetsTheNewHeart`: Home and the album list begin loading before the change and finish after it.
  - `aHeartThatStorageCouldNotSaveIsReplacedByTheServersAnswer` (`dropUnsavedFavorite`).
  - `theQueueKeepsItsOwnCopyUntilStage5`: a check does not touch the queue; a tap still does.
- [ ] **Step 2: Implement.** The three private `update…FavoriteUi` functions take a map instead of one ID. The registry's `updateTrack` has one caller, `setTrackFavorite` (`NaviampCoreMediaTransactions.kt:586`); ratings do not use it.
- [ ] **Step 3: Run the gate and commit** `Show hearts that changed without loading again (#956)`.

### Task 7: Run it while the app is in use

**Files:**
- Create: `presentation/NaviampCoreFavoriteSyncController.kt`, `NaviampFavoriteSyncEffect.kt`, `NaviampAppStarted.kt`
- Modify: `presentation/NaviampDiscoveryAcquisitionRefresh.kt`, `NaviampCoreApp.kt`, `NaviampCore.kt`, `NaviampCoreHomeController.kt`, `NaviampCoreCatalogController.kt`, `domain/home/HomeService.kt`, `core/ui/.../NaviampStatusNotice.kt`, `strings.xml` in `values` and the 16 translations (`ar de es fr hi id it ja ko nl pl pt-rBR ru tr uk zh-rCN`)
- Test: new `NaviampCoreFavoriteSyncControllerTest.kt`; `HomeServiceTest.kt`, `NaviampCoreHomeControllerTest.kt`, `NaviampCoreCatalogControllerTest.kt`, `NaviampCoreNowPlayingMediaControllerTest.kt`, `NaviampCoreTest.kt`, and the existing test that compares string files

**Interfaces produced:**

```kotlin
class NaviampCoreFavoriteSyncController(
    private val stateStore: NaviampCoreStateStore,
    /** Without the offline wrapper, as for sending today. */
    private val providerSource: NaviampCoreMediaProviderSource,
    private val actions: NaviampProviderActionController,
    /** Null when nothing is saved; then only stored changes are sent. */
    private val checker: FavoriteChecker?,
    /** Stage 4 also listens here. */
    private val onHeartsChanged: suspend (sourceId: String, FavoriteChanges) -> Unit,
    private val onChecked: suspend (FavoriteCheckResult) -> Unit,
) {
    /** Sends and checks for as long as it runs. Call it only while the app is on screen. */
    suspend fun keepInSync()
    /** The user asked. Joins a check that is running. */
    suspend fun syncNow()
    /** After connecting, also without a page: sends, never checks or gives up. */
    suspend fun sendOnly(sourceId: String)
}

// Whether the app is on screen comes from the lifecycle's own state flow, collected in the effect. A value read while
// composing is not enough: on iOS no frame comes once the app leaves the screen, so nothing would stop the loop.
// NaviampStatusMessage gains
data object ChangesNotSaved : NaviampStatusMessage(Res.string.status_changes_not_saved)
data class FavoriteNotSaved(val name: String) : NaviampStatusMessage(Res.string.status_favorite_not_saved) // with the name as its argument, like the other messages that have one
```

English text, `status_changes_not_saved`: "Some favorites or plays could not be saved on your server." `status_favorite_not_saved`: "The favorite change for “%1$s” could not be saved on your server."

The name comes from the saved artist, album or track row by its ID, read only when exactly one favorite was lost. If no row has it, the general text is used.

Built in two parts, each with its own gate, commit and review. Part A: steps 1, 3 and 4 without the Home changes, and the saved differences below. Part B: steps 2 and 5, and the rest of step 3.

**Every saved difference reaches the pages, whoever saved it.** A list refresh or an opened page that stores a server heart leaves nothing for the next check to find, so the other pages would keep the old heart. `FavoriteRepository.saveServerHearts` therefore returns `FavoriteChanges` instead of IDs, `LibraryListRefreshResult.changedHearts` becomes `FavoriteChanges`, and every caller hands them to the one place that calls `showHearts` and, in stage 4, `onHeartsChanged`.

- [ ] **Step 1: Failing controller tests** with virtual time:
  - `aHeartFoundByAListRefreshShowsOnHome`, and the same for one saved by an opened album; the check after it finds nothing and changes nothing.
  - `changesAreShownOnTheThreadOfTheCommands`.
  - `aCheckRunsOnConnectAndThenHourly`: one check in the first 59 minutes, two after 61.
  - `returningWithinTheHourChecksNothing`, and after the hour checks once.
  - `aNewControllerKeepsTheHour`: the same storage after a restart.
  - `nothingRunsInTheBackground`: after `keepInSync` is cancelled, two hours pass with no request; `sendOnly` makes no favorites request.
  - `aCheckStoppedHalfwayHasShownWhatItSaved`: the app leaves the screen, or the folders change, during a look-up; the pages have the hearts that were saved.
  - `aStorageErrorDoesNotEndTheLoop`, and `aProviderWithoutFavoritesIsNeverAsked`.
  - `aManualRefreshChecksAtOnceAndOnlyOnce`: twice quickly and with a check running gives one run.
  - `anUnreachableServerIsTriedAgainAfterFiveMinutes`, and at once after a reconnect.
  - `offlineAsksNothing`.
  - `storedChangesGoFirst`: the check's answer already has them.
  - `oneNoticeForAllThatWasLost`: three lost changes, one notice; the next run shows none.
  - `oneLostFavoriteIsNamed`, for an artist, an album and a track; without a saved name, and for a listen, the general text.
  - `switchingServersEndsTheOldCheck`: no hearts of the old server on the new pages.
- [ ] **Step 2: Failing Home tests:** `homeShowsSavedArtistsWithoutAsking` (no favorites request), `homeShowsNewFavoriteArtistsAfterACheck`, `aFailedCheckSaysThatSavedFavoritesAreShown`, `offlineSaysThatSavedFavoritesAreShown`, and `withoutStorageHomeStillAsks`.
- [ ] **Step 3: Implement.** `rememberAppStarted` comes out of `NaviampDiscoveryAcquisitionRefresh`, which then uses it. The effect is keyed by app on screen, server, folder scope and offline. `Home.Refresh`, `Library.Refresh` and Settings > Refresh Library call `syncNow`. `refreshConnectedSource` calls `sendOnly`.
- [ ] **Step 4: Strings.** Add both texts and 16 translations. Render each notice once in `:core:ui:jvmTest`.
- [ ] **Step 5: Remove** the request and `save` in `HomeService`, `FavoriteArtistRequestLimit`, `onArtistHeartsChanged` and `onSavedArtistHeartsChanged`, with their tests. Keep the request only for hosts without storage.
- [ ] **Step 6: Run the gate,** confirm that `git diff --name-only main` has no platform production file, and commit `Keep favorites in sync while the app is in use (#956)` (part A) and `Show saved favorite artists on Home without asking (#956)` (part B).

### Task 8: Saved hearts on every page

**Files:**
- Create: `domain/library/PageHearts.kt`
- Modify: `domain/library/Favorites.kt`, `storage/StorageFavoriteStore.kt`, `domain/home/HomeService.kt`, `presentation/NaviampCoreCatalogController.kt` (search :195, pages :428, :448, :484), `NaviampCoreMediaDetailController.kt` (:503, :546-553, :703), `NaviampCorePlaylistBrowseController.kt` (:372, :579-590), `NaviampCoreMediaTransactions.kt` (:603-606)
- Test: new `PageHeartsTest.kt`; `StorageFavoriteStoreTest.kt`, `HomeServiceTest.kt`, `NaviampCoreHomeControllerTest.kt`, `NaviampCoreCatalogControllerTest.kt`, `ProviderResponseServiceTest.kt`, `SynchronousStorageFunctionsTest.kt`

**Interfaces produced:**

```kotlin
// FavoriteRepository gains
/**
 * The hearts to show for [received], by ID: after the server's first whole check, in any scope, the saved ones; before it, what was
 * received, unless a saved heart or an unsent change says otherwise.
 */
suspend fun heartsToShow(sourceId: String, kind: FavoriteKind, received: List<ServerHeart>): Map<String, String?>

/** Gives items the hearts to show. If storage fails, they stay as received. */
class PageHearts(private val favorites: FavoriteRepository?, private val sourceId: () -> String?) {
    /** [requestedAtEpochMillis]: a time before the request, and the hearts are saved first. Null for a saved copy. */
    suspend fun artists(provider: MediaProvider, items: List<Artist>, requestedAtEpochMillis: Long?): List<Artist>
    suspend fun albums(provider: MediaProvider, items: List<Album>, requestedAtEpochMillis: Long?): List<Album>
    suspend fun tracks(provider: MediaProvider, items: List<Track>, requestedAtEpochMillis: Long?): List<Track>
}
```

Lists from `ProviderResponseService` count as copies, because their age is not known to the page.

- [ ] **Step 0, a commit of its own:** decision 8 for answers that are not whole. Tests: `aPartialCheckGivesListedFavoritesItsFolders` (folder 2 always refuses; the artists of folder 1 stay on Home after both are selected, and nothing is removed), and going back afterwards is due at once. Commit `Keep favorites on Home when one folder cannot be read (#956)`.
- [ ] **Step 1: Failing tests:**
  - `beforeTheFirstWholeCheckHeartsAreShownAsReceived`; a saved row and an unsent removal still win.
  - `afterItASavedResponseShowsTheSavedHeart`, in both directions.
  - `anAnswerIsSavedAndThenShown`: a track favorited elsewhere appears with its heart when its album is opened, and is in storage.
  - `aLateAnswerDoesNotShowAnOldHeart`: the user changed it meanwhile.
  - `anOfflinePlaylistAndTheHistoryShowSavedHearts`.
  - `aServerWithoutFavoritesIsLeftAlone`.
  - `theNextPlayedSongKeepsTheCheckedHeartInRecentlyPlayed` (`recordPlayedTrack` in `NaviampCoreHomeController.kt`).
  - `anOpenPlaylistReadAgainShowsTheNewerAnswer`: its noted revision (`NaviampCorePlaylistBrowseController.kt:80`, `:522`) lives for one load only.
  - `aPlaylistOf5000TracksIsReadInParts`: at most 10 reads, off the caller's thread.
- [ ] **Step 2: Implement.** Each page gets its hearts before it is published, never in a second step that would flicker.
- [ ] **Step 3: Remove** `ProviderResponseService.updateAlbumFavorite`, `updateProviderPayloads` in its repository, service and tests and in `SynchronousStorageFunctionsTest`, the `providerResponses` parameter of `NaviampCoreMediaTransactions`, and `HomeService.withSavedFavorites`.
- [ ] **Step 4: Run the gate and commit** `Show the saved heart on every page (#956)`.

### Task 9: Save the playback session off the main thread

**Files:**
- Modify: `domain/cache/CacheRepositories.kt`, `storage/StoragePlaybackSessionStore.kt`, `StorageCoreRepositoryCatalog.kt`, `StorageLibraryIndexStore.kt`, `app/NaviampPlaybackSessionController.kt`, `presentation/NaviampCorePlaybackController.kt`, `NaviampCore.kt`, `NaviampCoreHomeController.kt`, `domain/home/HomeService.kt`
- Test: `StoragePlaybackSessionStoreTest.kt`, `StorageCoreRepositoryCatalogTest.kt`, `NaviampPlaybackSessionControllerTest.kt`, `NaviampCorePlaybackControllerTest.kt`, `SynchronousStorageFunctionsTest.kt`, and the session fakes

**Interfaces produced:**

```kotlin
interface PlaybackSessionRepository {
    suspend fun loadPlaybackSession(sourceId: String? = null): PlaybackSessionSettings?
    /** Nothing when the server is not saved any more. */
    suspend fun savePlaybackSession(session: PlaybackSessionSettings?, sourceId: String? = null)
    fun performanceSnapshot(): PlaybackSessionRepositoryPerformance // in memory
}

class NaviampPlaybackSessionController(
    private val repository: PlaybackSessionRepository,
    /** Outlives the pages, so that a save that waits still runs after they close. */
    private val writes: CoroutineScope,
) {
    suspend fun load(sourceId: String? = null): PlaybackSessionSettings?
    suspend fun restorePlan(sourceId: String? = null): PlaybackSessionRestorePlan
    // The save functions keep their signatures. They change the session in memory now and write it in order later;
    // of several waiting for one server, only the newest is written.
    /** Returns when everything saved so far is written. */
    suspend fun awaitSaved()
}

// FavoriteArtistActivityRepository and HomeLibraryRepository
suspend fun favoriteArtistRadioLastPlayed(sourceId: String): Map<ArtistId, String>
suspend fun recordArtistRadioPlayed(sourceId: String, artist: Artist, playedAtIso8601: String)
```

- [ ] **Step 1: Failing tests:**
  - `savingReturnsWhileTheDatabaseIsBusy`: the writer is blocked; `planAndSaveThrottled` returns and playback goes on.
  - `onlyTheNewestWaitingSessionIsWritten`, with another server's session kept.
  - `clearingWinsOverAnEarlierSave`.
  - `aFailedSaveIsTriedWithTheNextProgress`.
  - `aSaveBeforeTheFirstLoadKeepsWhetherNowPlayingWasOpen`.
  - `shutdownWaitsForTheLastSave`: `NaviampCore.shutdown` calls `awaitSaved` before `close`.
  - `aSessionOfADeletedServerIsNotWritten`.
  - `aRestoreThatWasOvertakenChangesNothing`: the server changes during `load`.
- [ ] **Step 2: Implement.** `protectedCachedAudioTrackIds` already runs inside storage work; give it an internal, non-suspending read instead of the repository function. Check its callers' threads first.
- [ ] **Step 3: Remove** the session and favorite activity entries, except `performanceSnapshot`, from `SynchronousStorageFunctionsTest`, and the `withContext(Dispatchers.Default)` at `NaviampCoreHomeController.kt:371`.
- [ ] **Step 4: Run the gate and commit** `Save the playback session off the main thread (#956)`.

### Task 10: Prove it in the real app

**Files:** Modify `docs/performance/2026-storage-redesign.md`.

Use the local fake server of stage 2 (`.superpowers/sdd/2026-12-30-library-rows/task-9-desktop-report.md`) with its log of requests, test profiles and separate app IDs. If a test copy of a real Navidrome or Jellyfin is available, repeat the look-ups there. Otherwise write in the pull request that they were only tested against recorded answers.

- [ ] **Step 1: Count requests and writes** on desktop and the Pixel 6a: a start with a due check, a start within the hour, a return, a manual refresh, 15,000 albums with 5,000 favorites. Expected: one favorites answer per check, 0 `favorite_item` writes when nothing changed, and no main-thread pause above the numbers stage 2 recorded.
- [ ] **Step 2: Try by hand** on desktop, an Android emulator and the Pixel 6a:
  - Add and remove a heart on the server with Home, an album and the album list open, then refresh: only the heart changes.
  - Change hearts and play songs offline, restart the app, go online.
  - Favorite offline an item the server already has as a favorite: its date stays.
  - Refuse one item in the fake server and set the device clock forward on the emulator: one notice, and the heart goes back.
  - Change folders and change back. Stop the app during the first check.
  - Play in the background for over an hour: no favorites request.
  - Start playback while Clear library runs: no pause.
  - Notice with a screen reader, at the largest font, and in a long translation.
- [ ] **Step 3: Upgrade a v2.14.3 profile and one from `main`** made for the test, once undisturbed and once stopped during the migration, and compare hearts and unsent changes.
- [ ] **Step 4: Full checks.** `koverVerify`, the Android tests (`testAndroidHostTest` of the changed modules, `:apps:android:testDebugUnitTest`) and the gate. List any changed platform production file with its reason; expected: none.
- [ ] **Step 5: Record the numbers and commit** `Record what the favorites check costs (#956)`. In the pull request name what stage 4 (downloads follow favorites) and stage 5 (queue and Now Playing hearts) still do.
