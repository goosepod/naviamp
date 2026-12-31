# Library Rows Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Albums and Artists are stored as rows and load only what is shown; hearts saved on the device live in one table.

**Architecture:** Storage gets list columns on `library_album`/`library_artist`, a state row per list and `favorite_item`. A common `LibraryListRefresher` writes only differences from server pages. A common `LibraryListPager` keeps a bounded slice around the visible rows; the UI draws a list of `total` rows and shows placeholders where nothing is loaded yet. Saved lists and hearts are converted in resumable background batches.

**Tech Stack:** Kotlin Multiplatform, SQLDelight 2.4.1 (SQLite 3.18 dialect limits), Compose Multiplatform.

**Spec:** `docs/superpowers/specs/2026-12-29-storage-redesign-design.md` (sections 2, 3, 6, 7; stage 2 of section 8). Issue: #951. Builds on #949.

## Global Constraints

- SQLite 3.18: no `DROP COLUMN`, no `ON CONFLICT DO UPDATE`, no window functions, no JSON functions. Update, then insert when no row changed.
- One migration, `35.sqm`, after stage 1's `34.sqm`. A table others reference is never dropped or rebuilt.
- Read-then-write transactions call `queries.takeWriteLock()` first. All database work goes through `NaviampStorageExecutor`; every new repository function is `suspend`.
- Everything is common code. No platform production file should change; a change needs a one-sentence native reason.
- A refresh that is interrupted, fails or is cut short removes nothing.
- One list scope per server. After a folder change, albums from the old folders are never shown.
- New UI text goes to `strings.xml` and all 16 translations. Settings export, import and sync do not change.
- No dead or duplicate code: each task deletes what it replaces, with its tests.
- Never use the user's real Naviamp data. Builds go one at a time through the queue script.

## Decisions on what the spec left open

- **Windows by position.** The spec names keyset paging for neighbours and positions for jumps. This plan uses positions for both: the page query finds the wanted keys in the covering index alone (`LIMIT ? OFFSET ?`) and then reads only those rows. One query per order replaces three. Task 2 measures the last page of 15,000 albums and of 100,000 artists; if either takes over 10 ms on the Pixel 6a, use keyset paging for neighbours as the spec says. **Decided after measuring:** positions stay. Only the last page of 100,000 artists was over the limit, by 0.2 to 0.5 ms, off the main thread.
- **Page 100 rows, at most 5 pages kept** around the visible rows.
- **"Connecting loads all artists, albums and tracks"** in the spec is out of date: it loads all artists only. Settings > Refresh Library still loads everything; that stays.
- **Hearts in this stage:** saved albums, artists, library tracks and downloads read their heart from `favorite_item`. Pages built straight from a server answer keep showing that answer, as today. Old copies in history, the queue, offline playlists and saved responses stay as they are until stage 3.
- Artists are ordered by letter group, then lower-case name, then ID. Today a saved list is already ordered by name, but a fresh Jellyfin list follows the server's sort name. The saved order wins, so the list no longer changes order after a restart.

## Review Focus

1. Rows appear or vanish above the reader during a refresh: the same item stays on screen (Task 6).
2. The app is stopped during the first load or the conversion: the next start shows what is saved and finishes, with nothing doubled or lost (Tasks 3, 4).
3. An album is favorited while the refresh that carries its old heart is running: the new heart stays (Task 1).
4. The user flings to the end or drags fast through 15,000 rows: only the last wanted page is loaded and no row stays a placeholder (Tasks 5, 6).
5. A menu action on a row whose page is dropped while the menu is open still acts on that row (Task 6).

---

### Task 1: Tables and the favorites store

**Files:**
- Create: `core/storage/src/commonMain/sqldelight/app/naviamp/storage/35.sqm`
- Modify: `core/storage/src/commonMain/sqldelight/app/naviamp/storage/NaviampStorage.sq`
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/library/Favorites.kt`
- Create: `core/storage/src/commonMain/kotlin/app/naviamp/storage/StorageFavoriteStore.kt`
- Test: `core/storage/src/jvmTest/kotlin/app/naviamp/storage/StorageFavoriteStoreTest.kt`, `StorageUpgradeTest.kt`, `StorageUpgradeInterruptionTest.kt`, `UpgradeFixtures.kt`

**Interfaces produced:**

```kotlin
enum class FavoriteKind(val stored: String) { Artist("artist"), Album("album"), Track("track") }
data class ServerHeart(val id: String, val favoritedAtIso8601: String?) // null: not a favorite

interface FavoriteRepository {
    /** The user changed one heart. */
    suspend fun setFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?)
    /** The server's answer for exactly [hearts]. [requestedAtEpochMillis] is a time before it was asked. Returns the IDs that changed. */
    suspend fun saveServerHearts(sourceId: String, kind: FavoriteKind, catalogKey: String, hearts: List<ServerHeart>, requestedAtEpochMillis: Long): Set<String>
    suspend fun favorites(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Map<String, String>
    suspend fun allFavorites(sourceId: String, kind: FavoriteKind): Map<String, String>
}
```

Tables, exactly:

```sql
CREATE TABLE favorite_item (
  source_id TEXT NOT NULL REFERENCES media_source(id) ON DELETE CASCADE,
  kind TEXT NOT NULL,
  remote_id TEXT NOT NULL,
  favorited_at_iso8601 TEXT NOT NULL,
  catalog_key TEXT NOT NULL DEFAULT '',
  last_verified_at_epoch_millis INTEGER,
  PRIMARY KEY(source_id, kind, remote_id)
);
CREATE TABLE library_catalog_state (
  source_id TEXT NOT NULL REFERENCES media_source(id) ON DELETE CASCADE,
  kind TEXT NOT NULL,
  catalog_key TEXT NOT NULL,
  refreshed_at_epoch_millis INTEGER,
  scan_signature TEXT,
  item_count INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY(source_id, kind)
);
```

`library_album` gains `in_catalog INTEGER NOT NULL DEFAULT 0`, `sort_letter TEXT NOT NULL DEFAULT ''`, `sort_title TEXT NOT NULL DEFAULT ''`, `sort_artist TEXT NOT NULL DEFAULT ''`, `added_at_iso8601 TEXT`, `added_sort INTEGER NOT NULL DEFAULT 9223372036854775807`, `release_types_json TEXT`, `explicit_status TEXT`, `artist_credits_json TEXT`, `play_count INTEGER`, `last_played_at_iso8601 TEXT`. `library_artist` gains `in_catalog`, `sort_letter`, `sort_name`. The three list indexes are the spec's, named `library_album_list_title`, `library_album_list_added`, `library_artist_list`. `favorite_sync_state` belongs to stage 3 and is not created.

- [ ] **Step 1: Failing upgrade tests.** Extend `ReleaseSchema` and `KeptTable` so every release database upgrades to 36 and keeps `album_catalog_snapshot` byte for byte (Task 3 converts it). Run `:core:storage:jvmTest --tests '*Upgrade*'`; expected: FAIL, version 35.
- [ ] **Step 2: Write `35.sqm` and the same tables in `NaviampStorage.sq`.** Run the same tests and `:core:storage:verifySqlDelightMigration`; expected: PASS, including a stop at every statement.
- [ ] **Step 3: Failing store tests** in `StorageFavoriteStoreTest`:
  - `aHeartIsOneRow`: `setFavorite` writes one row of `favorite_item` and nothing else (count statements as `StorageParentSaveTest` does); `null` removes it.
  - `theServersDateReplacesTheAppsDateAndAMissingOneKeepsIt`: stored `2026-01-01T00:00:00Z`, server sends `"favorite"` or blank, date stays; server sends a real date, it replaces.
  - `aHeartWithoutADateGetsTheTimeItWasFirstSeen`.
  - `anUnsentChangeWinsOverTheServer`: with a `pending_provider_action` for the item, `saveServerHearts` changes nothing, in both directions.
  - `aChangeMadeAfterTheRequestWins`: `setFavorite` at 200, answer requested at 100; also after an unfavorite, when no row is left.
  - `anAnswerSaysNothingAboutOtherItems`: hearts not in the list stay.
  - `anUnchangedAnswerWritesNoHeart`: a second identical answer returns an empty set and changes no `favorite_item` row.
  - `twoServersKeepTheirOwnHearts` and `deletingAServerRemovesItsHearts`.
- [ ] **Step 4: Implement `StorageFavoriteStore(queries, executor, nowEpochMillis): FavoriteRepository`.** Times of the app's own changes since start are kept in memory per item. IDs are read in chunks of 500. Register it in `StorageCoreRepositoryCatalog` as `favorites`. Run; expected: PASS.
- [ ] **Step 5: Commit** `Add the favorites table and the list columns (#951)`.

### Task 2: List rows

**Files:**
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/library/LibraryList.kt`
- Create: `core/storage/src/commonMain/kotlin/app/naviamp/storage/StorageLibraryListStore.kt`
- Modify: `NaviampStorage.sq`, `StorageLibraryIndexStore.kt`
- Test: `StorageLibraryListStoreTest.kt`, `StorageQueryPlanTest.kt`, `core/domain/src/commonTest/kotlin/app/naviamp/domain/library/LibraryListTest.kt`

**Interfaces produced:**

```kotlin
enum class LibraryListKind(val stored: String) { Artists("artist"), Albums("album") }
data class LibraryListScope(val sourceId: String, val kind: LibraryListKind, val catalogKey: String)
/** Same text as today's AlbumLibraryIndex.scope: each part length-prefixed. */
fun libraryCatalogKey(providerId: String, cacheNamespace: String, musicFolderIds: List<String>): String
data class LibraryListState(val itemCount: Int, val refreshedAtEpochMillis: Long?, val scanSignature: String?)
data class LibraryListPage<T>(val total: Int, val offset: Int, val items: List<T>)
data class LibrarySortKey(val letter: Char, val title: String, val artist: String)
fun albumSortKey(album: Album): LibrarySortKey
fun addedSort(recentlyAddedAtIso8601: String?): Long // negated epoch millis, Long.MAX_VALUE when unknown

interface LibraryListRepository {
    suspend fun state(scope: LibraryListScope): LibraryListState? // null when another scope or none is saved
    suspend fun albums(scope: LibraryListScope, order: LibraryAlbumSortOrder, offset: Int, limit: Int): LibraryListPage<Album>
    suspend fun artists(scope: LibraryListScope, offset: Int, limit: Int): LibraryListPage<Artist>
    /** First position whose letter is [letter] or later; '#' is 0; -1 when none follows. */
    suspend fun positionOfLetter(scope: LibraryListScope, letter: Char): Int
    suspend fun positionOf(scope: LibraryListScope, order: LibraryAlbumSortOrder, id: String): Int?
    /** [ids] that are in the list, in list order. */
    suspend fun inListOrder(scope: LibraryListScope, order: LibraryAlbumSortOrder, ids: Set<String>): List<String>
    /** Empties the list when [scope] is not the saved one. */
    suspend fun beginRefresh(scope: LibraryListScope)
    /** Returns the IDs that were not in the list before. */
    suspend fun saveAlbums(scope: LibraryListScope, albums: List<Album>): Set<String>
    suspend fun saveArtists(scope: LibraryListScope, artists: List<Artist>): Set<String>
    /**
     * Everything arrived: takes items not in [seen] out of the list, records the refresh and returns true. False, with
     * nothing changed, when another scope or none is saved by now, or when an item of [seen] is not in the list.
     */
    suspend fun finishRefresh(scope: LibraryListScope, seen: Set<String>, state: LibraryListState): Boolean
}
```

- [ ] **Step 1: Failing domain tests.** `albumSortKeyMatchesTodaysOrder`: sorting by the stored keys (compared as SQLite does, by UTF-8 bytes) equals `orderAlbumCatalog` for both orders over symbols, digits, leading spaces, "The", accents, Cyrillic, CJK, equal titles, and missing, invalid and equal dates.
- [ ] **Step 2: Implement `LibraryList.kt`**; keep `libraryTitleLetter`. Expected: PASS.
- [ ] **Step 3: Failing store tests**, with 1,205 generated albums and 300 artists:
  - pages at 0, 100, 1,200 and past the end return the rows `orderAlbumCatalog` puts there, every `Album` field equal to what was saved, hearts from `favorite_item`;
  - `positionOf` and `positionOfLetter` agree with the pages, for every letter, also with letters missing;
  - `savingTheSameAlbumsWritesNoRow`, `oneChangedAlbumWritesOneRow` (row change count);
  - an album saved by an album page or a library sync, before or after, keeps its list columns and stays in the list, and one saved only there is not in the list;
  - `finishRefresh` removes only unseen items; without it nothing leaves;
  - a new scope shows nothing old, and `state` of the old scope is null.
- [ ] **Step 4: Implement `StorageLibraryListStore(queries, executor, favorites)`.** Compare in Kotlin with the rows read by ID in chunks of 200, inside the write transaction. Change `upsertLibraryAlbum`/`upsertLibraryArtist` from `INSERT OR REPLACE` to update-then-insert that leaves list columns alone.
- [ ] **Step 5: Query plan tests:** every new list query uses its index and scans no table; the page query reads only `limit` table rows. Add a timing probe beside the stage 1 probes for the last page of 15,000 albums and 100,000 artists. Expected: PASS.
- [ ] **Step 6: Commit** `Save and read the album and artist lists as rows (#951)`.

### Task 3: Convert what is saved

**Files:**
- Create: `core/storage/src/commonMain/kotlin/app/naviamp/storage/StorageLibraryConversion.kt`
- Modify: `StorageCoreRepositoryCatalog.kt`, `UpgradeFixtures.kt`, the upgrade `seed*.sql` files
- Test: `StorageLibraryConversionTest.kt`

**Interfaces:**
- Consumes: Tasks 1 and 2, `readStoredParts`, `storage_conversion`.
- Produces: `class StorageLibraryConversion { suspend fun run(); suspend fun awaitLists() }`. `StorageLibraryListStore` reads and refreshes call `awaitLists()` first; nothing else waits.

- [ ] **Step 1: Failing tests** over every release database:
  - each server's newest saved album list becomes rows in the same order with every field, `refreshed_at_epoch_millis` kept and `scan_signature` null; the old value is deleted in the transaction that finishes it;
  - saved artists become the artist list; the key comes from `libraryCatalogKey` with the server's saved provider, namespace and folders;
  - hearts: for each item the newest copy among album list, `library_track` and `favorite_artist_activity` decides, also when it says "not a favorite"; `downloaded_audio` can only add a heart, by its time against `library_track`, because `downloaded_at_epoch_millis` is when the file was complete and not when its heart was known; history, queue and offline playlists add a heart only when none of those four knows the item; unsent changes come last. One test per rule;
  - dates of `"favorite"`, blank and `1970-01-01T00:00:00Z` become the copy's own time;
  - `itFinishesAfterAStopAtAnyBatch`: stop at every transaction, start again, same result as an undisturbed run;
  - a list over 2 MB; a damaged list is deleted and leaves no state, so the next refresh fetches it; a second run does nothing;
  - a heart or list the user changed while the conversion runs is not overwritten.
- [ ] **Step 2: Implement** in batches of 200 with progress in `storage_conversion` (`library-lists`, `favorites`, one row per server). Start it where stage 1 starts its leftover clean-up, but before the first restore needs the list. Expected: PASS.
- [ ] **Step 3: Move `album_catalog_snapshot` from "kept" to "converted"** in the fixtures. Run all storage tests; expected: PASS.
- [ ] **Step 4: Commit** `Convert saved album lists, artists and hearts to rows (#951)`.

### Task 4: Refresh rules

**Files:**
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/library/LibraryListRefresher.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/library/LibraryListRefresherTest.kt`

**Interfaces:**
- Consumes: `LibraryListRepository`, `FavoriteRepository`, `MediaProvider.albumsPage/artistsPage/libraryScanStatus`.
- Produces:

```kotlin
class LibraryListRefresher(lists: LibraryListRepository, favorites: FavoriteRepository, nowEpochMillis: () -> Long) {
    fun scope(sourceId: String, kind: LibraryListKind, provider: MediaProvider): LibraryListScope
    suspend fun isDue(scope: LibraryListScope, provider: MediaProvider): Boolean
    /** Null when [isCurrent] turned false. */
    suspend fun refresh(scope: LibraryListScope, provider: MediaProvider, isCurrent: () -> Boolean, onPageSaved: suspend (seen: Int) -> Unit): LibraryListRefreshResult?
}
data class LibraryListRefreshResult(val itemCount: Int, val addedIds: Set<String>, val changedHearts: Set<String>)
```

- [ ] **Step 1: Failing tests.** `isDue`: never finished → true; under 1 hour → false without asking the server; 1 hour with the same signature → false; 1 hour with another signature → true; 1 hour, saved signature null and server sends one → true; no signature from the server → true only after 24 hours; same signature after 24 hours → true (play counts); a scan still running → false; a time in the future → true. `refresh`: pages of 200; stops with nothing removed on failure, cancellation, a repeated page, a page without new items (unless it is a last page that is not full), an empty page before the reported total and `isCurrent()` false; removes unseen items only at the end; saves the hearts of every page with one time, taken before the first page, because a provider may answer later pages from what it read for the first; `addedIds` is empty for a list that was never complete; an unchanged list writes no rows.
- [ ] **Step 2: Implement.** The scan signature recorded is the one read before the first page, so a scan during the refresh leads to another one. Expected: PASS.
- [ ] **Step 3: Commit** `Refresh saved lists by their differences (#951)`.

### Task 5: The pager

**Files:**
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/library/LibraryListPager.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/library/LibraryListPagerTest.kt`

**Interfaces produced:**

```kotlin
/** Loaded rows are contiguous: [items] stands at [start] in a list of [total]. */
data class LibraryListSlice<T>(val total: Int, val start: Int, val items: List<T>)

class LibraryListPager<T>(
    private val pageSize: Int = 100,
    private val keptPages: Int = 5,
    private val load: suspend (offset: Int, limit: Int) -> LibraryListPage<T>,
) {
    /** The new slice, or null when what is loaded already covers the range with a page to spare. */
    suspend fun show(first: Int, last: Int): LibraryListSlice<T>?
    /** Reads the current slice again, moved to [around] when given. */
    suspend fun reload(around: Int? = null): LibraryListSlice<T>
    fun clear()
}
```

- [ ] **Step 1: Failing tests:** opening loads one page whatever `total` is; scrolling keeps at most 500 rows; a jump past the loaded rows loads around the target and drops the rest; a list that became shorter ends in range; an empty list; a newer `show` makes an older, slower one return null; a failed load leaves the last slice in place.
- [ ] **Step 2: Implement.** Expected: PASS.
- [ ] **Step 3: Commit** `Add a pager that keeps a few pages of a list (#951)`.

### Task 6: Albums and Artists on the pager

**Files:**
- Modify: `NaviampCoreCatalogController.kt`, `NaviampCoreCommand` (Library), `NaviampCoreMediaRegistry.kt`, `NaviampCoreMediaTransactions.kt`, `NaviampCoreHomeController.kt`, `NaviampCoreDiagnostics.kt`, `NaviampCoreDiagnosticLog.kt`, `NaviampCoreServiceDefaults.kt`, `NaviampCore.kt` in `core/presentation`; `NaviampSharedModels.kt`, `NaviampRouteContent.kt`, `NaviampTelevisionLibrary.kt`, `NaviampLibraryLoadingStatus.kt`, `NaviampLibraryViewportState.kt` in `core/ui`
- Delete: `AlbumLibraryIndex.kt` (its sort rules moved in Task 2), `ArtistLibraryIndex.kt`, `loadCompleteArtistLibrary` if unused, `album_catalog_snapshot` queries only the old code used, and their tests
- Test: the existing catalog controller, library UI, TV library and viewport tests, adapted

**Interfaces:**
- Consumes: Tasks 2, 4, 5.
- Produces: `NaviampLibraryCatalogUi.itemsStart: Int = 0`, `itemsTotal: Int = items.size` (query results and Songs keep the defaults), `fun itemAt(index: Int): SharedMediaItemUi?`; `NaviampCoreCommand.Library.ShowRange(view, first, last)`; `NaviampLibraryJumpUi.index: Int`, resolved in Core; `addedItems: NaviampLibraryAddedItems?` (count, first index, first ID), computed in Core with `inListOrder`; `NaviampLibraryViewportState` remembers the focused row's index with its ID.

- [ ] **Step 1: Controller tests, failing first:** opening Albums with 15,000 saved albums reads one page and puts at most 500 items in state and registry; offline and without a provider the saved list shows; a failed refresh keeps it; the first load shows rows as pages arrive; a refresh that adds rows above keeps the same first visible item (the slice is reloaded around its new position); changing the order reads the first page in that order; `#`, every letter and a letter with no items land where they did; a letter tapped during a first load waits for it; the added-items notice counts and points as before; opening Albums again within the hour asks the server nothing; a source or folder change shows no old row, not even for a moment.
- [ ] **Step 2: Implement the controller.** Both lists use the same code path with `LibraryListKind`. The registry keeps items a menu or detail page has opened, so an action survives its page being dropped.
- [ ] **Step 3: UI tests, failing first**, phone and TV: a list of 15,000 with 100 loaded scrolls to any position, shows a placeholder of the same height, then the row; the placeholder has no text, action or focus stop and is hidden from screen readers; returning from an album restores the row and its focus, also when it is no longer loaded or has moved; keyboard and remote pass a page border without losing focus; the letter rail shows the letter of the first loaded visible row.
- [ ] **Step 4: Implement the UI.** `items(count = catalog.itemsTotal, key = { catalog.itemAt(it)?.id ?: "slot:$it" })`; `snapshotFlow` over the visible range reports `ShowRange`, collected with `collectLatest` so a fast drag asks only for where it is.
- [ ] **Step 5: Run** `:core:presentation:jvmTest` and `:core:ui:jvmTest`, then the Android host tests of both. Expected: PASS.
- [ ] **Step 6: Commit** `Show Albums and Artists from the rows on screen (#951)`.

### Task 7: Hearts from one place

**Files:**
- Modify: `StorageLibraryIndexStore.kt`, `StorageAudioStore.kt`, `CacheRepositories.kt`, `HomeService.kt`, `NaviampCoreHomeController.kt`, `NaviampCoreMediaTransactions.kt`, `NaviampCoreNowPlayingMediaController.kt`, `NaviampCore.kt`, `LibrarySync.kt`, `NaviampStorage.sq`
- Test: `StorageCriticalStoresTest`, `HomeServiceTest`, `NaviampCoreHomeControllerTest`, `NaviampCoreNowPlayingMediaControllerTest`, `NaviampCoreCatalogControllerTest`

**Interfaces:**
- Consumes: `FavoriteRepository`.
- Produces: `FavoriteArtistActivityRepository` without its favorite columns: it keeps `favoriteArtistRadioLastPlayed`, `recordArtistRadioPlayed` and `recordTrackArtistRadioPlayedIfFavorite`; favorite artists come from `FavoriteRepository`.

- [ ] **Step 1: Failing tests:** favoriting an artist, an album and a track, from a page, from Now Playing and through Connect, writes one `favorite_item` row, and the next read of the saved list, library tracks and downloads shows it; nothing reads or writes `favorited_at_iso8601` of `library_track`, `downloaded_audio` and `favorite_artist_activity` (scan the generated query texts); a library sync and a complete favorite artist answer save hearts by the rules of Task 1, and an answer cut at 500 removes none; Date favorited, Name and Last radio played order Home's favorite artists as before for Navidrome and Jellyfin; favoriting an artist updates that section without another request to the server.
- [ ] **Step 2: Implement**, with `LEFT JOIN favorite_item` in the saved-track and download queries. Expected: PASS.
- [ ] **Step 3: Commit** `Read and save hearts in one place (#951)`.

### Task 8: Remaining whole-list loads

**Files:**
- Modify: `StorageLibraryIndexStore.kt`, `CacheRepositories.kt`, `NaviampCoreHomeController.kt`, `NaviampStorage.sq`, their tests

- [ ] **Step 1: Failing test:** Sonic Home reads library tracks and runs no album or artist query.
- [ ] **Step 2: Replace `librarySnapshot`** with `libraryTracks(sourceId, limit)`. Remove `libraryArtistOffsetForLetter`, `libraryAlbumOffsetForLetter`, `selectLibraryArtists`, `selectLibraryAlbums`, unused indexes and everything else this stage left without a caller. Check each with a search of all modules, tests and Swift.
- [ ] **Step 3: Run** all shared, provider, Android host and desktop tests in parts, `verifyCoreFirstArchitecture`, `verifySqlDelightMigration`, `koverVerify` and the iOS simulator compile. Expected: PASS.
- [ ] **Step 4: Commit** `Remove the whole-list loads (#951)`.

### Task 9: Prove it in the real app

**Files:**
- Modify: `docs/performance/2026-storage-redesign.md`, `docs/development-workflow.md` only if a probe command changes

- [ ] **Step 1: Measure before (stage 1) and after** on desktop and the Pixel 6a with the fake server and the spec's test library: time until Albums shows saved rows (target under 200 ms on the Pixel), memory after opening Albums with 1,500 and 15,000 albums (about the same), rows read to open, rows written by an unchanged refresh (0) and by one favorite (1), a fling through the whole list. Compare with #944 and say whether it is fixed.
- [ ] **Step 2: Upgrade a v2.14.3 profile** made for the test on desktop, the Android emulators and the Pixel 6a, once undisturbed and once stopped during the conversion. Compare the lists and hearts with the ones before.
- [ ] **Step 3: Try by hand** on desktop, phone and the TV layout in an emulator: letter jump, both orders, search and clear, refresh with new albums, offline start, folder change, back from an album, keyboard and remote.
- [ ] **Step 4: Record the numbers and commit** `Record what the library rows cost (#951)`.
