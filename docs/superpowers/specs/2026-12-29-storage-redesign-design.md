# Storage redesign (#946)

Status: approved by the owner, 2026-12-29. Target: v2.15.0.
Issue: [goosepod/naviamp#946](https://github.com/goosepod/naviamp/issues/946). Related:
[#944](https://github.com/goosepod/naviamp/issues/944) (Albums pause),
[#938](https://github.com/goosepod/naviamp/issues/938) (Albums crash),
[#818](https://github.com/goosepod/naviamp/issues/818) (ratings),
[#840](https://github.com/goosepod/naviamp/issues/840) (on-device content first).

## Why

Opening Albums crashed Android with a large library because the whole album list was one database
value. An audit of every database read and write found the same habits elsewhere: whole lists
rewritten for one change, whole tables loaded to show a few rows, database work on the screen
thread, missing indexes, and a desktop database that is reopened for almost every command.

The database must never be the reason Naviamp freezes, slows down or runs out of memory.

## Goals

1. Saving a change costs what the change costs, not what the list costs.
2. A page loads what it shows. Memory does not grow with library size just because a page opened.
3. No database work on the screen thread.
4. An update keeps everything the user cannot fetch again.
5. Favorites changed on the server show up in the app, with one clear rule for conflicts.
6. Deleting a server deletes its data, on every platform.

## Non-goals

- Syncing every track to the device, or a new offline search. This design leaves room for both.
- Holding a connection open for instant server updates.
- Loading the live play queue in pieces. Playback needs the full order in memory.
- New settings. Nothing here changes settings export, import or sync.

## Failures we must not cause

- A lost queue, download, unfinished download job, saved server, play history or unsent change.
- Hearts disappearing because a server answer was late, partial or limited to some music folders.
- An update that cannot be opened again after being interrupted.

## Approaches considered

| Approach | Trade-off |
|---|---|
| A. Rows only | Smallest change. Fixes saves, indexes and the desktop connection, but pages still load full lists, so large libraries still pause and use a lot of memory. |
| **B. Rows, and load only what is shown (chosen)** | More work: Albums, Artists, Downloads and the queue change how they load or save. Meets every goal. |
| C. Full local library | B plus every track synced to the device. Full offline browsing, but a long first sync. A separate feature that B allows later. |

The owner chose B, and chose this favorites rule: **the server wins, except over changes the app
has not sent yet**, with **at least one hour between checks**.

## 1. Database access

**Threads.** One common storage executor owns all database work: a single writer and a small number
of readers, never the screen thread. Repository functions that touch the database become `suspend`.
Reads needed for the first frame are awaited by the common startup flow; they are not made
synchronous again. In test builds, opening a query on the screen thread fails the test.

**Desktop connections.** The desktop driver opens a new connection for every statement outside a
transaction (measured: 4.4 ms against 0.03 ms on an open connection). Replace that with connections
that stay open for the executor's threads. Every connection gets `foreign_keys`, `busy_timeout` and
WAL when it is opened, not once afterwards.

**Android and Apple.** Allow reads while a write is running. Confirm each platform's connection
count and settings with a test instead of assuming them.

**Automatic cleanup on desktop.** `foreign_keys=ON` currently reaches only the first connection, so
deleting a server leaves its rows in up to 27 tables. Reproduced with the shipped driver and
settings. Once it is on everywhere, `INSERT OR REPLACE` on a parent row deletes its children. That
affects `library_track`, `keep_downloaded_collection`, `offline_playlist`,
`library_genre_inventory` and `genre_ontology_genre`. Change those saves to update-or-insert
**before** switching it on. `ON CONFLICT DO UPDATE` needs SQLite 3.24 and Android 8 ships 3.18, so
use update, then insert when no row changed.

**SQL limits.** Everything must run on SQLite 3.18: no `DROP COLUMN`, no `ON CONFLICT DO UPDATE`, no
window functions, no JSON functions.

## 2. Tables

### Library

`library_album` becomes the only album table and `album_catalog_snapshot` goes away. New columns:

| Column | Purpose |
|---|---|
| `in_catalog` | 1 when the album belongs to the Albums list. Albums saved from other places stay 0. 2 when it is new and the refresh that brought it has not finished; the list does not show it yet |
| `sort_letter`, `sort_title`, `sort_artist` | The order `orderAlbumCatalog` uses today, stored |
| `added_at_iso8601`, `added_sort` | Date added. `added_sort` is the negated time, or the largest number when unknown, so plain ascending order gives newest first and unknown last |
| `release_types_json`, `explicit_status`, `artist_credits_json`, `play_count`, `last_played_at_iso8601` | Fields only the saved list had |

Release types and credits stay as short text inside the row: they are always read with the album
and never searched.

`library_artist` gets the same `in_catalog` and sort columns.

`library_catalog_state(source_id, kind, catalog_key, refreshed_at_epoch_millis, scan_signature,
item_count)` records what the saved list covers. `catalog_key` is today's scope: provider,
namespace and selected music folders. One scope is kept per server. After a folder change the page
shows its loading state, not albums from the old folders, until the first page of the new scope
arrives.

### Favorites

Hearts are currently copied into albums, tracks, downloads, history, the queue and saved
responses, and each copy can go stale. They move to one place:

`favorite_item(source_id, kind, remote_id, favorited_at_iso8601, catalog_key,
last_verified_at_epoch_millis, PRIMARY KEY(source_id, kind, remote_id))`

- A row means "favorite"; no row means "not a favorite".
- The date is the server's when it sends one. Otherwise it is when Naviamp first saw the favorite, as
  the "Date favorited" artist sort already relies on for Jellyfin. A missing server date never
  erases a stored one.
- `kind` is artist, album or track.
- `catalog_key` is the folder scope a server check last saw the item in; empty until one has.
- `favorite_sync_state(source_id, catalog_key, last_check_at_epoch_millis,
  last_complete_at_epoch_millis)` records checks.

Every page reads hearts from here. Setting a heart writes one row. Old favorite columns in other
tables are no longer read or written; they stay because removing a column means rebuilding tables
that others reference. `favorite_artist_activity` keeps only what is its own: the last radio play.
#818 can add ratings here with the same rule.

### Downloads

- `download_job` keeps one row per job without the track list.
- New `download_job_item(source_id, job_id, position, remote_track_id, status, failure_message,
  payload)`. Finishing a track updates one row; counts come from SQL.

### Play queue

- `playback_queue_entry(source_id, order_key, remote_track_id)`, primary key `(source_id,
  order_key)`. Keys are spaced apart so an insertion needs no renumbering; when a gap runs out, that
  queue is renumbered in one transaction.
- `playback_queue_track(source_id, remote_track_id, payload)` holds each track once.
- A save compares the old and new order, skips the unchanged start and end, and writes the
  difference. Shuffle rewrites the small order rows, not the track details.
- Position saves keep today's timing and write only the state row.
- Queue groups stay one value, because each album or playlist in the queue adds only a few hundred
  bytes. They, and sessions saved by old versions, are read in parts so size cannot stop a restore.
- The second full copy of the queue in memory is removed.

### Caches

- Covers stay in the database. Add a stored, indexed artwork key so a miss no longer loads every
  key, and an index on `(last_accessed_epoch_millis, size_bytes)` so size and oldest-first checks do
  not read the images (measured: about 100 ms to 0.3 ms).
- Saved server responses get a 32 MB limit, oldest use first. Last use is recorded at most once a
  day per response. Connecting clears only that server's responses.
- Saved lyrics get a 16 MB limit. Offsets the user set are never evicted.
- `cached_sidecar_status` is removed if the plan confirms that nothing reads it.

### Indexes

Add an index only for a query that a page or a loop really runs:

- `library_album(source_id, in_catalog, sort_letter, sort_title, sort_artist, remote_album_id)` and
  the same shape starting with `added_sort`
- `library_artist(source_id, in_catalog, sort_letter, sort_name, remote_artist_id)`
- `library_track(source_id, remote_album_id, search_title)` (measured: about 290 ms to 0.03 ms)
- `library_track(source_id, remote_artist_id, search_title)` and `(source_id, search_album_title)`
- `cached_audio(last_accessed_epoch_millis)`, and `file_path` on both audio tables
- `cached_response(provider_id, resource_type)`
- `pending_provider_action(source_id, action_type, entity_id)`

Drop `download_retention_track` and `cached_sidecar_status_track`; their primary keys already cover
them.

## 3. Loading what is shown

**Lists** (Albums, Artists, Downloads) use one common paging owner. It knows the total, loads about
100 rows around the visible position, keeps a few neighbouring windows and drops the rest.
Neighbouring windows use the last row's sort values; a jump by letter or scrollbar uses the index.
Loading, empty, offline and failed states stay as they are today. Selection, back navigation and
scroll position survive a refresh.

**Refreshing a list.** Fetch server pages of 200. For each, read those rows by ID and write only the
ones that differ. IDs seen are kept in memory. Albums missing from the server leave the list only
after every page arrived. An interrupted refresh removes nothing. The refresh does not re-sort the
whole list after each page.

**When a list refreshes.** Today Albums refetches the whole library after 15 minutes. New rule: at
least an hour since the last refresh **and** the server reports a changed library scan. Without a
scan signature, or for play counts, refresh once a day. Manual refresh always runs.

**Elsewhere**

| Today | New |
|---|---|
| Connecting loads all artists, albums and tracks | Loads a page of artists |
| Smart playlist preview loads all tracks after every edit | Waits for a pause in editing, reads 1,000 rows at a time in the background, keeps only matches, cancels outdated runs |
| Sonic Home loads 5,000 artists, albums and tracks | Loads only tracks |
| Favoriting an artist reloads all of Home | Updates the affected section |
| Budget and "already downloaded" checks load all downloads | Count, sum and exists queries |
| Deleting all downloads reloads the list twice per track | One read of paths, files deleted in batches, one delete per batch |
| Checking for missing files loads and reloads the list | Pages in the background; if the download folder itself is missing, nothing is removed |
| Keep-downloaded rules are deleted and reinserted on every connect | Only differences are written |
| The active server's ID is read by decrypting its saved credentials | The ID is kept in memory; secrets are read only to connect or export |
| Playlist song lists for every server stay in memory | Only the active server's |

The remaining audit items (genre lists rewritten unchanged, similar-artist lookups one by one,
popular-track scans, preview cleanup one ID at a time, repeated size totals) follow the same three
rules: read by key, write differences, batch bulk work. The plan lists each with its test.

## 4. Favorites sync

### What servers send

| | Added | Removed |
|---|---|---|
| Navidrome | Date and time | The date disappears; nothing says when |
| Jellyfin | Yes/no, no date | Yes/no, no date |

Dates therefore cannot settle conflicts, and phone and server clocks can disagree.

### The rule

1. The server's answer is what the app shows.
2. A change the app has not sent yet is kept, and sent when the server is reachable.
3. Before sending a stored change, ask the server for that one item. If it already matches, drop the
   change without sending it, so the original favorite date survives.

If an item was favorited offline here, and favorited and then removed elsewhere, the unsent change
wins.

### When

A check runs on connect, on returning to the app, or while the app is in use, and only when **at
least one hour has passed since the last check that reached the server**. The time is stored, so
restarting the app does not reset it. A check that could not reach the server does not count and
waits for the connection to recover. Nothing runs while the app is closed or only playing in the
background. A manual refresh checks at once.

### How

1. Note the start time and request the favorites: one request per selected folder on Navidrome,
   all pages on Jellyfin.
2. If anything failed or a limit cut the answer short, apply additions and remove nothing.
3. Compare with `favorite_item` in the background and write only differences, in one transaction.
4. Skip any item with an unsent change, or changed in the app after the start time.
5. Remove a heart only when the item was last seen in the same folder scope and is now absent.
   Other hearts missing from the answer (last seen under other folders, or never seen by a check)
   are looked up one by one, longest unverified first, at most 20 per check. The lookup sets
   `last_verified_at_epoch_millis`, so every one gets its turn.
6. Tell the visible page which items changed. No page reloads.

Hearts that arrive with an album, artist or search result are also the server's answer and are
saved under the same rules 2 and 4. Until a server's first complete check, those hearts are shown as
received.

Unsent changes that fail wait longer between tries and never block newer ones. A connection problem
or an expired sign-in never uses them up. A change is given up only when the server says the item no
longer exists, or has refused it five times over at least a day. Then the server's state is shown,
and one notice tells the user what could not be saved. Unsent listens follow the same rule.

### Keep favorites downloaded

When this is on, for songs, and for artists kept as "favorite albums only":

- **Favorited in Naviamp:** the download starts right away, on any network, within the storage limit.
- **Found by a check:** downloads start after the check on Wi-Fi or another unmetered network. On
  mobile data, or when the network type is unknown, they wait until such a network is available or
  the app next connects.
- **Removed, here or on the server:** the existing keep-downloaded rules decide whether the file goes.

Today a song favorited in Naviamp is downloaded only at the next connect. Only the songs that changed
are planned, and connecting uses the saved favorites instead of fetching the whole list again. Offline, the
download waits for the connection.

## 5. Deleting a server

Deleting a server removes everything Naviamp holds for it: downloads and cached files, library,
favorites, history, queue and unsent changes. One server can be saved as several entries, one per
music folder selection, but the user sees one, so all of them go together.

The confirmation says so before anything happens. It names the server, shows how many downloads will
be deleted and how much space they use, mentions unsent changes if there are any, and offers Cancel
and Delete. Cancel changes nothing. The new text goes into `strings.xml` and every translation.

If a file cannot be deleted, for example because it is open or its drive is missing, the server still
goes. The path is stored and deletion is tried again on later starts.

## 6. Moving existing data

### What happens to each kind of data

| Data | On update |
|---|---|
| Servers, sign-ins, certificates, custom headers | Untouched |
| Queue, position, queue groups, radio station | Converted inside the upgrade transaction |
| Unfinished and finished download jobs | Converted before downloads start |
| Downloaded files and why they are kept | Untouched; indexes only |
| Play history, unsent changes, lyric offsets, playback profiles, DJ presets | Untouched |
| Favorites | Filled from every saved copy (see below); corrected by the first check |
| Saved album list | Converted to rows, so Albums opens without a full download |
| Covers | Kept; artwork key filled in the background |
| Saved responses, lyrics, waveforms | Kept, within the new limits |
| Data left behind by deleted servers (desktop) | Removed, including its cached and downloaded files |

### How

**Step 1, tables.** All table changes and the queue conversion run in one transaction with the
version number. If it fails or the app is killed, the old database is unchanged and the next start
tries again. Desktop upgrades are not in a transaction today, so this must be added. A table that
others reference is never dropped or rebuilt, because that would delete its children where cleanup
is on.

**Step 2, content.** Album lists and download jobs are JSON that SQLite 3.18 cannot read, so common
code converts them in the background after the database opens:

- A `storage_conversion(name, source_id, state, cursor)` row tracks each task, so it resumes.
- Each batch is one transaction: new rows written, progress recorded. The old value is deleted only
  in the transaction that finishes it.
- Values over 2 MB are read in parts, using the reader shipped in v2.14.3.
- Downloads wait for their own conversion. Albums shows its loading state until its first rows
  exist. Nothing else waits.
- An unreadable album list is deleted and fetched again. An unreadable download job is kept, logged
  and skipped, so it can still be recovered.

**Filling favorites.** For each item, the most recently written copy among the saved album list, saved
tracks, favorite artists and downloads decides. History, the queue and offline playlists only add a
heart when none of those knows the item. Unsent changes are applied last. A stale heart that the
first check corrects is better than losing a real one while offline.

**Leftovers from deleted servers.** Only rows whose `source_id` has no saved server are removed.
Files are deleted through the existing safe deleter, before their rows, and never if another row
uses the same file. Deleting a server uses the same path.

**After the update.** Reclaiming space no longer blocks startup; it runs later while idle.

An older Naviamp cannot open the new database. That is already true today and will be in the release
notes.

### Upgrade tests

Real database files from v2.8.0, v2.11.2, v2.12.2, v2.13.3 and v2.14.3, each with a queue, repeated
tracks in it, unfinished downloads, unsent favorites, history, two servers and, on desktop, leftovers
from a deleted server. For each: upgrade, compare every kept item, and start again. Also: stop the
upgrade at every statement and conversion batch and resume; an album list over 2 MB; a damaged album
list and download job; a full disk. Run on desktop, Android 8 and current Android, and iOS.

## 7. Proving it

Test library: 5,000 artists, 15,000 albums, 100,000 tracks, 20,000 downloads, a 10,000-track queue.

| Check | Target |
|---|---|
| Database work on the screen thread | None |
| Favoriting an album | One favorite row written |
| Finishing a track in a 1,000-track job | One item row written |
| Adding one track to a 10,000-track queue | One entry and at most one track row |
| Rows read to open Albums or Artists | About one window, whatever the library size |
| Extra memory after opening Albums, 1,500 against 15,000 albums | About the same |
| Albums visible from saved data, Pixel 6a | Under 200 ms |
| List refresh with nothing changed | No album rows written |

Row and statement counts are automated tests, because timings vary between machines. Timings and
memory are measured before and after in the real app on Desktop and a Pixel 6a. Every query a page
uses has a test that it uses its index and does not scan the table.

Deleting a server is tested with several folder selections, a locked file, a cancelled confirmation,
and a second server whose data must stay.

Favorites tests cover: downloads on Wi-Fi, mobile data and at the storage limit; each side adding or removing; offline changes; a late answer after a local
change; failed and cut-off answers; folder changes; both providers; the one-hour limit across
restarts.

## 8. Order of work

Each stage is its own issue, branch and pull request, and leaves `main` usable. A stage that reaches
`main` owns its migration file; the first follows `33.sqm`.

1. **Foundation.** Storage executor, desktop connections, safe parent saves, cleanup and leftovers,
   deleting a server, all-or-nothing upgrades, indexes, upgrade test files.
2. **Library.** Album and artist rows, paging, refresh rules, album conversion, and the favorites
   table with its conversion, so no heart is lost when the old album list is deleted.
3. **Favorites sync.** The conflict rule, hourly checks and giving up on refused changes. #818
   follows this.
4. **Downloads.** Job items and their conversion, paged Downloads, batch deletes, missing-file check,
   and downloads that follow favorite changes.
5. **Queue.** Queue entries, difference saves, single in-memory copy.
6. **Caches and the rest.** Covers, responses, lyrics, smart playlist preview, remaining audit items.

The v2.14.3 Albums fix must be on `main` first; the conversion uses its reader.

All policy, queries, conversion and paging are common code. Platform changes are limited to opening
and configuring the native database connection on Android, Desktop and Apple.

## Left to the builder

Window size and how many are kept, reader count, gap size between queue keys, batch sizes, retry
delays, class and file names, and the exact point at which idle space reclaiming runs.
