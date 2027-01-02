# Storage foundation (#946)

Issue: https://github.com/goosepod/naviamp/issues/946

What the storage foundation changes with a large library, measured on desktop and Android on 30 December 2026.
"Before" is `main` at `65aef75cf`, where the branch starts. Its `core/storage` is the same as in v2.14.3.
"After" is the branch with this change.

A late fix on the branch, "the fix" below, records the files of a deleted server with one statement for each kind
instead of one for each file. The main desktop table, the desktop upgrade check and the main Android tables were
measured before it. Two sections compare a deletion before and after it, on desktop and on the Pixel 6a.

**The times for deleting a server's rows below are too good.** The generated IDs were in the order of the rows. With
random IDs, as a server gives them, deleting 100,000 tracks held the write lock for about 23 seconds. The second part
of this document, about #951, has the measurement and the fix.

## Method

`StorageScaleProbe` in the `core:storage` JVM tests builds one database file with the v2.14.3 tables, using plain
SQL, and runs each operation through the app's own stores and the desktop app's own database driver:

```
./gradlew :core:storage:jvmTest --tests "*StorageScaleProbe" -Pnaviamp.storage.probe=true
```

Without that property Gradle leaves the probe out. One run takes about three minutes.

| Data | Amount |
| --- | ---: |
| Servers | 2 |
| Albums | 15,000 (10,000 and 5,000) |
| Tracks, each with an artist credit | 100,000 (70,000 and 30,000) |
| Artists | 3,000 |
| Downloads | 20,000 (12,000 and 8,000) |
| Covers of 60 KB | 2,000 |
| Cached audio files | 2,000 |

- Audio files on disk are one byte long. The time to delete them is that of the file system, not of their size.
- For "before", the same probe ran in a checkout of `65aef75cf`. There the stores take a dispatcher instead of the
  new executor, deleting a server calls `deleteMediaSource`, and the parts that are new on the branch are left out.
- The runs alternated between the two versions, with nothing else heavy running. The tables show the last two runs of
  each. "Median" gives the median of each run; "range" is the fastest and slowest single sample of both.
- Earlier runs did not write the copied database to disk before measuring, so the first commit waited for the whole
  copy. That made opening and deleting look slower on both versions, by up to several seconds, so they are not used
  for those rows. The other rows agreed, apart from the disk noise described below and the certificate lock: its median
  was 8.9, 8.8 and 10.2 ms in runs 1 to 3, and 3.3 and 3.4 ms in the two runs after the method changed.

Machine: AMD Ryzen 7 5800H, 29 GB of memory available to Windows, Crucial P3 Plus 500 GB NVMe disk (NTFS, 17 GB
free), Windows 11 Home 10.0.26300, Corretto 21.0.13, sqlite-jdbc 3.53.4.0.

## Results on desktop

Times are in milliseconds.

| Operation | Before: median | Before: range | After: median | After: range |
| --- | ---: | ---: | ---: | ---: |
| Tracks of one album | 45.7 / 44.7 | 44.1–53.4 | 0.95 / 0.91 | 0.81–1.47 |
| Tracks of one artist | 52.9 / 52.5 | 51.2–55.0 | 1.92 / 1.77 | 1.38–2.67 |
| Save a cover, evicting one | 397 / 401 | 380–456 | 20.1 / 21.2 | 12.1–102 |
| Evict 100 cached audio files | 1,786 / 1,764 | 1,751–1,873 | 341 / 941 | 299–1,017 |
| 300 small writes | 5,098 / 4,993 | 4,949–12,730 | 746 / 2,884 | 741–2,998 |
| Open a database that is up to date | 15.5 / 15.3 | 15.0–18.3 | 10.0 / 10.0 | 9.4–10.7 |
| **Open a v2.14.3 database for the first time** | 44.0 / 26.6 | 25.7–326 | **997 / 855** | 787–1,284 |
| **Delete one of the two servers** | 19.4 / 47.7 | 19.2–102 | **8,170 / 8,209** | 8,071–9,693 |
| `foreign_key_check`, nothing left over | 168 / 164 | 164–170 | 176 / 169 | 167–178 |
| `foreign_key_check`, 52,000 leftover rows | 209 / 215 | 205–236 | 218 / 214 | 211–226 |

Database size: 164 MB before, 178 MB after the upgrade.

New on the branch, with nothing to compare with:

| Operation | Median | Range |
| --- | ---: | ---: |
| Write lock held while a server's rows are deleted | 1,201 / 1,224 | 1,195–1,709 |
| Remove what an earlier version left of one server | 11,081 / 12,577 | 9,036–18,219 |
| Write lock held while one certificate is settled | 3.3 / 3.4 | 2.9–4.5 |

The certificate lock does not depend on the method alone. In four later runs of the unchanged code its
median was 3.5, 9.0, 9.4 and 3.4 ms.

### Deleting a server after the fix

The same probe on the same machine, before and after the fix in turn. Each run deletes the server three times.

| Operation | Before the fix: median | Before the fix: range | After the fix: median | After the fix: range |
| --- | ---: | ---: | ---: | ---: |
| Delete one of the two servers | 8,465 / 8,241 | 8,108–11,190 | 7,956 / 8,050 | 7,795–11,189 |
| Write lock held while its rows are deleted | 1,440 / 1,274 | 1,199–1,860 | 1,062 / 1,185 | 1,031–1,529 |

Two more runs before the fix and three after it, not taken in turn, gave medians of 1,282 and 1,433 ms against 1,569,
1,043 and 1,088 ms for the lock, and 8,295 and 11,271 ms against 9,565, 7,875 and 8,011 ms for the whole deletion. The
fastest lock of any run was 1,192 ms before the fix and 1,012 ms after it. So the fix saves about 0.2 s of the lock on
this computer, less than the disk can add. The rest of the lock is deleting the rows.

### What got faster

- **Album and artist tracks** use the new indexes instead of reading the whole track table.
- **Small writes** no longer open a new database connection for every statement.
- **Evicting covers and audio** gains from both.
- **Opening** an up-to-date database makes fewer connections.

### What got slower

- **Deleting a server takes about 8 seconds instead of a fraction of a second.** Before, it removed one row. In this
  data that left 43,000 library and download rows and all 8,000 downloaded files behind for good. Now nothing is left.
  About 1.2 seconds go to the rows, in one write, and other writes wait for that long (about 1.1 seconds after the fix).
  The rest goes to the files, about 0.9 ms each, 20 per write, so that other writes get their turn between them.
- **The first start after updating takes about a second longer** at this size, once. It builds the indexes.
- **The database is 14 MB (9%) larger**, because of the indexes.

`foreign_key_check` is not faster or slower. The app runs it when it looks for leftovers of earlier
versions: once per database, and once more if it finds any.

### Disk noise

Results that commit many times vary between runs, because a commit can wait for the disk. For 300 small writes the
branch's medians in five runs were 746, 747, 1,218, 2,431 and 2,884 ms, and those of `main` 4,974 to 6,922 ms. The
direction is certain. The exact factor is not.

## Desktop upgrade check

A profile written by v2.14.3 code was opened with this branch in the real desktop composition and window, against two
local fake servers. Naviamp Connect, Cast and the update check were switched off, because their network ports cannot
be redirected.

- Both servers, the queues, the position, the downloads, the favorites and the unsent changes were still there.
- The delete dialog showed 7 downloads and 1 unsent change for the second server, as stored. Cancel changed nothing.
- Delete removed the server's rows, its 7 files and its 2 certificates. The first server still played, and the next
  start was clean.
- With 1,500 downloads, the process was killed during the deletion, with 1,086 of them still on disk. The next start
  removed the rest and the certificates, and the one after that had nothing left to do.

## Results on Android

Measured on 30 December 2026, **before the fix**, with the same amounts of data as on desktop,
through the app's own stores and Android driver. The builds were not debuggable and were compiled ahead of time. There
were two runs per version, in the order before, after, before, after. Each cell shows the medians of both runs in
milliseconds. "Before" is v2.14.3.

### Pixel 6a, Android 17

| Operation | Before | After |
| --- | ---: | ---: |
| Tracks of one album | 19.8 / 19.7 | 0.42 / 0.42 |
| Tracks of one artist | 21.6 / 21.5 | 0.81 / 0.82 |
| Save a cover, evicting one | 24.5 / 24.6 | 9.8 / 3.3 |
| 300 small writes | 61.4 / 60.6 | 27.8 / 28.8 |
| Open a database that is up to date | 13.1 / 16.5 | 8.5 / 8.0 |
| **Open a v2.14.3 database for the first time** | 58.1 / 64.6 | **771 / 804** |
| **Delete one of the two servers** | 782 / 753 | **3,514 / 3,483** |
| Write lock held while its rows are deleted | not measured | 1,303 / 1,231 |
| `foreign_key_check`, nothing left over | 103 / 103 | 103 / 104 |
| `foreign_key_check`, 52,000 leftover rows | 437 / 440 | 437 / 444 |
| Remove what an earlier version left of one server | does not exist | 4,587 / 4,694 |
| Write lock held while one certificate is settled | does not exist | 0.83 / 0.54 |

### Pixel 6a, deleting a server after the fix

The versions before and after the fix were measured in turn on the same phone, in three rounds of two test runs with
three deletions each. Medians in milliseconds, one for each test run.

| | Before the fix | After the fix |
| --- | ---: | ---: |
| Write lock held while the server's rows are deleted | 1,220 / 1,186 / 1,140 / 1,210 / 1,206 / 1,255 | 1,097 / 1,044 / 981 / 1,081 / 1,001 / 1,007 |
| Delete one of the two servers | 3,426 / 3,395 / 3,402 / 3,491 / 3,447 / 3,505 | 3,359 / 3,250 / 3,209 / 3,277 / 3,169 / 3,253 |
| Longest wait of the main thread, skipping a song meanwhile (3 runs) | 435 / 489 / 434 | 365 / 359 / 353 |

- The lock is about 0.2 s shorter. Recording 8,000 files now takes about 0.1 s of it, including reading their paths.
- Most of the rest is the deletion of the rows with their indexes, about 0.54 s. The fix does not change that.
- Skipping a song during the deletion still freezes the screen for a moment, because the queue is saved on the main
  thread. The wait depends on when the skip falls into the lock; these runs skipped about 0.23 s after Delete.
- After stopping the app in the middle of a deletion, the next start removed the remaining 4,209 files.

### Emulators

These say little about phones.

| Operation | API 31 before | API 31 after | API 34 before | API 34 after |
| --- | ---: | ---: | ---: | ---: |
| Tracks of one album | 23.8 / 23.5 | 1.01 / 1.01 | 38.5 / 36.7 | 1.11 / 1.06 |
| Tracks of one artist | 27.6 / 26.6 | 2.13 / 1.86 | 41.5 / 36.5 | 2.12 / 1.89 |
| Save a cover, evicting one | 28.4 / 28.7 | 8.8 / 8.7 | 38.9 / 37.3 | 7.2 / 5.0 |
| 300 small writes | 666 / 663 | 167 / 169 | 989 / 862 | 236 / 174 |
| Open a database that is up to date | 40.0 / 40.4 | 46.8 / 45.7 | 56.0 / 46.9 | 58.4 / 53.8 |
| Open a v2.14.3 database for the first time | 27.7 / 26.4 | 911 / 879 | 34.4 / 32.3 | 1,287 / 1,220 |
| Delete one of the two servers | 703 / 709 | 9,524 / 9,348 | 1,203 / 1,129 | 10,634 / 11,007 |
| Write lock held while its rows are deleted | not measured | 1,986 / 1,944 | not measured | 3,380 / 2,340 |
| `foreign_key_check`, nothing left over | 167 / 167 | 170 / 176 | 185 / 174 | 117 / 161 |
| `foreign_key_check`, 52,000 leftover rows | 702 / 694 | 697 / 712 | 780 / 735 | 500 / 717 |
| Remove what an earlier version left of one server | does not exist | 15,069 / 15,054 | does not exist | 15,739 / 19,997 |
| Write lock held while one certificate is settled | does not exist | 1.19 / 1.09 | does not exist | 0.85 / 1.59 |

### What the numbers mean

- v2.14.3 removed a server's rows on Android but left its 8,000 files on the device. This version removes both, which
  is most of the extra time of a deletion.
- The database grew from 165 MB to 179 MB because of the new indexes.
- Recording the 8,000 files one by one took 448 to 468 ms of a lock of 1,374 to 1,651 ms on the phone, and about half
  of the lock on the emulators, in a separate measurement that itself costs time. The same paths written with one
  statement took 101 and 132 ms on the phone and 23 and 24 ms on API 31.
- While a server was deleted on the phone, one queue save per deletion waited for the write lock, for 1.1 to 1.4 s in
  nine deletions. The median save took about 3 ms. Reading an album took 1 to 2 ms, at most 48 ms.
- In the app on the phone, with 8,007 downloads and 30,000 tracks on the deleted server, scrolling stayed smooth:
  1.0 to 1.4% of the frames were late, no more than without a deletion. Skipping to the next song during the deletion
  froze the screen for up to 0.56 s, because the queue is saved on the main thread. v2.14.3 froze for 0.41 s in its one
  run.
- After the app was stopped in the middle of a deletion, the next start removed the remaining files on the phone and
  on both emulators.

## Limits

- One computer with a fast disk, one phone and two emulators. macOS, Linux and iOS were not measured, nor was a slow
  disk or a slow phone.
- After the fix, only the deletion was measured again on Android, and only on the phone.
- The data is generated and even: every album has six or seven tracks and every artist five albums.
- Large downloads were not measured; the files are one byte long.
- On desktop each operation ran alone, and how the app feels while a server is being deleted was not measured.
- The probe stores credentials unprotected. In the app the first use of the credential key can take longer, and it can
  happen while the write lock is held.
- Reclaiming free space in the database file after a deletion was not measured.

# Albums and Artists as rows (#951)

What changes when Albums and Artists are stored as rows and only the shown part is loaded, measured on
31 December 2026. "Before" is `97070185e`, the storage foundation without this change. "After" is `f506a22cd`.
The loading text and the saving of a server away from the main thread came later, in `cf01cc444`, and were checked
separately.

## Desktop

### Method

The real desktop composition and window were started on a profile written by v2.14.3 code and updated by the version
under test. A local fake server stood in for Navidrome. Each run used a fresh copy of the profile and server. The two
versions ran in turn, with no build running. Naviamp Connect, Cast and the update check were off, and no audio device
was used.

| Library | Albums | Artists | Tracks |
| --- | ---: | ---: | ---: |
| Small | 1,500 | 300 | 10,000 |
| Large | 15,000 | 3,000 | 100,000 |

- Memory is the used heap after a garbage collection, with Albums open.
- Rows and characters are counted in the database driver. Characters are those of the text columns that were read.
- "Unchanged refresh" is Refresh on a list where the server has nothing new.
- Statements on the main thread hold up drawing until they are done.
- The app ran from its class path, not as an installed package. The window took 10 to 18 s to come up after the first
  start of an updated profile. An installed app differs there.

Machine: AMD Ryzen 7 5800H, Windows 11 Home 10.0.26300, Corretto 21, 2560 x 1440 at 60 Hz.

### Results

#### Database work

Two runs of each gave the same numbers.

| Step | Library | Before: rows read | Before: characters read | Before: statements, on main thread | After: rows read | After: characters read | After: statements, on main thread |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Open Albums | Small | 8 | 775,972 | 12, 4 | 605 | 114,988 | 11, 0 |
| Open Albums | Large | 27 | 5,434,878 | 32, 22 | 606 | 118,453 | 13, 0 |
| Set one heart | Small | 16 | 793,801 | 16, 16 | 12 | 17,848 | 15, 12 |
| Set one heart | Large | 34 | 5,452,663 | 32, 32 | 12 | 17,780 | 12, 9 |
| Unchanged refresh | Small | 4 | 776,071 | 5, 5 | 5,053 | 624,758 | 100, 0 |
| Unchanged refresh | Large | 22 | 5,434,932 | 23, 23 | 45,957 | 5,487,040 | 839, 0 |

Before, the whole list was a few rows of JSON, so the row count is small and the text is large.

- **Opening** reads the same small amount for 1,500 and 15,000 albums.
- **One heart** no longer reads or writes the album list.
- **An unchanged refresh** still compares every album with the server, about as much text as before, but none of it on
  the main thread. It writes no album. It writes 303 rows with the large library, of which 301 are hearts whose time
  of last check is renewed. Before, it wrote the whole list again.

#### Memory

Used heap in MB, five runs of each version in turn.

| Albums open | Before: median | Before: range | After: median | After: range |
| --- | ---: | ---: | ---: | ---: |
| Small, first time | 35.0 | 34.9–35.1 | 34.2 | 34.1–34.2 |
| Small, second time | 35.4 | 35.3–35.5 | 34.2 | 34.1–34.3 |
| Large, first time | 58.6 | 58.5–58.7 | 40.9 | 40.4–41.0 |
| Large, second time | 61.7 | 61.5–61.8 | 40.9 | 40.4–41.1 |

#### Opening and scrolling

**Not measured.** The display was off, and Windows then draws a window only a few times a second.

#### First start after the update

Time since the start of the process, in milliseconds. Medians and ranges of three runs. The hearts of all servers are
moved first, then the lists, beginning with the server used last.

| Profile | Hearts moved | Lists of the server used last moved | Lists of all servers moved | First rows on the page |
| --- | ---: | ---: | ---: | ---: |
| Small | 12,244 (11,763–12,848) | 15,238 (14,402–15,758) | the same | 16,136 (15,448–16,566) |
| Large | 15,985 (14,769–18,551) | 31,236 (25,978–32,625) | the same | 31,652 (26,638–33,029) |
| Both, Large used last | 21,145 (20,658–21,290) | 36,167 (30,452–39,004) | 36,720 (30,811–39,482) | 37,175 (31,475–39,950) |
| Both, Small used last | 19,140 (17,962–19,972) | 20,733 (19,197–21,555) | 30,990 (26,894–32,848) | 31,425 (27,334–33,547) |

- The list and its hearts appeared together. No list was seen without its hearts.
- Before `cf01cc444` the page was empty until then. Since then it says that albums are loading.
- The page waits until the lists of every server are moved.

### Upgrade check

Lists, artists, hearts with their dates, downloads, queue and history were compared with a record of the v2.14.3
profile of two servers, field by field. The process was also ended during the conversion at four points, twice before
the hearts and twice during the albums, and started again. Everything was the same each time, apart from two
expected things: unsent changes had been sent to the server, and one heart then had the date that the server gave it.

### Clearing the library and deleting a server

Clearing the index of the large library blocked the window for 11.4 to 11.9 s in v2.14.3 (three runs) and for 31.4 to
35.6 s with the storage foundation (three runs), because of its three new track indexes. Foreign keys make SQLite
delete row by row, and random IDs touch pages all over those indexes. The tables are now dropped and created again, with
the rows of the other servers copied, on the storage thread. Rows are still deleted one by one when the other servers
have more than twice as many tracks.

`StorageScaleProbe` with 100,000 tracks with random IDs, medians of three runs. The write lock is held for practically
the whole time.

| Operation | Before | After |
| --- | ---: | ---: |
| Clear the only server | 23.3 s | 0.3 s |
| Clear it beside a server with 50,000 tracks | 23.6 s | 4.1 to 6.5 s |
| Delete the only server | 23.3 s | 0.3 s |
| Delete it beside a server with 50,000 tracks | 24.9 s | 5.2 s |

- With 50,000 tracks to remove and 100,000 to keep, a test in plain SQL took 9.5 and 10.8 s, and 10.1 and 11.6 s the
  old way. That is about the 10 s after which a waiting write fails.
- What still runs on the main thread, such as saving the queue, waits for the lock.
- Unused folder selections are removed the same way after connecting.
- Not timed: the one-time conversion of a server's IDs, which now uses the same function.

## Android

Measured on 31 December 2026 on a Pixel 6a with Android 17, in the whole app, with builds that were not debuggable and
were compiled ahead of time. "Before" is `97070185e`, where the branch starts. "After" is `cf01cc444`. The app talked
to a fake server on the computer through USB. The large library has 15,000 albums, 3,000 artists and 100,000 tracks,
the small one 1,500 albums, 300 artists and 10,000 tracks.

### Everyday use

One run, or two where two numbers are given.

| | 15,000 albums: before | After | 1,500 albums: before | After |
| --- | ---: | ---: | ---: | ---: |
| Opening Albums until saved rows show | 645 ms | 75 / 79 ms | 152 / 173 ms | 112 / 114 ms |
| Longest block of the main thread during a normal start | 2,950 ms | 157 ms | 161 ms | 173 ms |
| Java memory added by opening Albums | 13.6 MB | 1.2 MB | 2.1 MB | 1.2 MB |
| Written when one album is favorited or unfavorited | the whole list | one row | the whole list | one row |
| Album rows written by a refresh that finds nothing new | the whole list | 0 | the whole list | 0 |
| Longest block when changing from both folders to one | 211 ms | 58 ms | not measured | not measured |
| Longest block when changing back to both folders | 477 ms | 35 ms | not measured | not measured |

- The first refresh after the update also confirms the converted favorites, one row each (300 here). The next one
  writes only the two rows that say when the list was read.
- Reading 100 rows takes 2 to 5 ms and 500 rows about 11 ms, at the start, in the middle and at the end of the list.
- **Scrolling was already smooth and still is.** In 370 seconds of flings from A to X, 92 of 22,056 frames were late
  (0.4%), the slowest took 33 ms, and rows were always there. Before, it was 18 of 5,066 (0.4%). While a slow refresh
  ran, 1 of 1,204 frames was late, before 4 of 1,209.
- Saving the same folders in another order keeps the list. Before, the whole list was loaded again.

### The first start after updating from v2.14.3

Milliseconds since the start of the process, two runs. Albums was opened as soon as the app allowed.

| Library | Favorites converted | Lists of the current server | Everything | First rows in Albums | Longest write lock | Longest block of the main thread |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 15,000 albums | 2,255 / 1,389 | 5,326 / 4,483 | the same | 5,367 / 4,533 | 71 / 79 | 1,071 / 910 |
| 15,000, and a second server with 1,500 | 2,078 / 2,081 | 5,351 / 5,243 | 5,485 / 5,377 | 5,552 / 5,416 | 105 / 86 | 1,138 / 1,130 |
| 1,500, and a second server with 15,000 | 2,276 / 1,580 | 2,666 / 1,909 | 5,709 / 5,170 | 5,763 / 5,223 | 70 / 89 | 1,124 / 1,015 |
| 1,500 albums | 387 / 378 | 738 / 771 | the same | 794 / 838 | 29 / 46 | 237 / 225 |

- With 15,000 albums, Albums says "Loading albums" for about 3.5 seconds, once. The text ends when the rows come.
- Albums waits until the lists of all servers are converted, also when those of the current server are ready.
- The longest block is the upgrade of the tables while the database opens.
- The app was stopped at six different moments of this first start, and once four times in a row. Afterwards all albums
  with their order, artists, favorites with their dates, downloads and the queue were as before.
- Changing the folders during the conversion ended with the right list, and all favorites were kept.

### Emulator with Android 12 (API 31)

The oldest Android version tested, with SQLite 3.32.2. The page queries, the letter jump, the tracks on which an artist
appears and the downloads all use an index there. A page of 100 albums from the middle of 15,000 took 2.9 ms. The first
start after updating took 37 seconds until Albums showed its rows, with the same lists and favorites afterwards. This
says little about phones.

### Pixel 6a, clearing the library and deleting a server (commit 5a210a6a8)

Random IDs, database upgraded from v2.14.3 (SQLite 3.50.6). 100,000 tracks and 15,000 albums; the second server has
50,000 tracks and 7,500 albums. One to three runs each. Memory is the resident memory of the app before and at its peak.

| Action | Tap until done | Writing | Longest main-thread block | Memory | Database files at the peak |
| --- | ---: | ---: | ---: | ---: | ---: |
| Clear, only server | 1.6 / 1.1 / 1.2 s | 1.6 / 1.1 / 1.1 s | 29 / 25 / 24 ms | 335 to 416 MB | 129 to 242 MB |
| Clear, second server kept | 3.9 / 3.8 s | 3.8 / 3.7 s | 21 / 31 ms | 307 to 451 MB | 185 to 368 MB |
| Delete, second server kept | 4.0 / 4.3 s | 3.6 / 3.9 s | 208 / 221 ms | 310 to 478 MB | 185 to 368 MB |
| Delete the cleared server | 0.4 s | 0.1 s | 197 ms | 323 to 393 MB | 72 MB |
| Refresh after clearing | 102 s | 0.18 s at most | 172 ms | 339 to 557 MB | 17 to 133 MB |

- Clearing used to block the main thread for 5.0 seconds.
- On a database created by this version, with 52,000 and 26,000 tracks, clearing took 2.0 seconds and deleting 2.1.
- The list of the other server scrolls without a late frame during a deletion. A heart set during it appears when the
  deletion is done, 4.2 seconds later; the server gets it at once.
- Starting playback during a clear or a deletion blocks the main thread until it is done: 4.3 and 3.8 seconds.
  Music that already plays goes on.

### onn 4K Pro, Android 14, 32-bit (commit 5a210a6a8)

- First start after updating from v2.14.3 with 15,000 albums: "Loading albums" after 6.0 and 6.4 seconds, rows after
  19.6 and 20.0 seconds. The longest main-thread block was 3.8 and 4.0 seconds, while the tables are upgraded. The data
  was the same afterwards.
- 60 fast presses of Down in Albums: median frame 75 and 74 ms, against 138 and 140 ms in v2.14.3. That is still slow:
  72 to 84% of these frames were late.
- With 100,000 and 50,000 tracks, clearing took 15.9 seconds and deleting 14.2 seconds, with main-thread blocks of 243
  and 230 ms. The TV app does not offer these actions; they were run in the phone layout of a test build.

### Limits

- One phone, one TV device and one emulator. The tables show one or two runs, not medians of many.
- The server answered at once. A real one makes refreshes and folder changes longer.

# Favorites checked every hour (#956)

Issue: https://github.com/goosepod/naviamp/issues/956

What the hourly check of all favorites costs, measured on 1 January 2027. "Before" is `main` at `df9469c96`. "After" is
`cd983d8d2`. The check asks the server for all favorites, compares them with the saved ones and changes the hearts on
open pages. Pages now show the saved hearts, and the playback session is saved away from the main thread.

## Method

The same programs, fake server and machine as for #951, with the large library of 15,000 albums, 3,000 artists and
100,000 tracks in two folders. 5,000 of its items are favorites: 116 artists, 883 albums and 4,001 tracks. Both versions
ran in turn. On the Pixel 6a the builds were compiled ahead of time. No audio device was used.

The desktop window was measured without waiting for the display. Its times are for comparing the two versions, not for
what a user sees.

## Requests and writes

"Writes" are rows of `favorite_item`, when nothing had changed on the server. Starts were counted on the Pixel 6a, the
return after an hour on desktop, and the other rows on both with the same result.

| | Before: favorites requests | Before: writes | After: favorites requests | After: writes |
| --- | ---: | ---: | ---: | ---: |
| Start, last check over an hour ago | 2 | 0 | 2 | 0 |
| Start within the hour | 2 | 0 | **0** | 0 |
| Return to the app within the hour | 0 | 0 | 0 | 0 |
| Return after over an hour | 0 | 0 | 2 | 0 |
| Refresh in Library | 0 | 883 | 2 | **0** |
| Music in the background for over an hour | not measured | not measured | 0 | 0 |

- Two requests are one check: one `getStarred2` for each selected folder. The two answers are 2.1 and 1.2 MB here.
- Before, a start fetched favorites only for Home, and Refresh took only the hearts of albums.
- A check writes one row, the time of the check. It reads about 10,000 short rows, none of them on the main thread.
- The background line is from the Android emulator, whose clock was moved forward by more than two hours. On the
  Pixel 6a a check that became due in the background also waited until the app was opened.

## Pauses of the main thread

Longest block in milliseconds, each run.

| | Desktop: before | Desktop: after | Pixel 6a: before | Pixel 6a: after |
| --- | ---: | ---: | ---: | ---: |
| Start within the hour | 7,243 / 7,505 / 7,706 | 7,371 / 7,521 / 7,626 | 340 / 334 | 166 / 180 / 191 |
| Start with a check | the same start | not measured | 214 / 329 | 234 / 181 / 170 |
| Return within the hour | 167 / 177 / 193 | 179 / 185 / 193 | 28 / 24 | 34 / 26 / 29 |
| Return with a check | no check | 133 / 135 / 139 | no check | not measured |
| Refresh in Library | 250 / 298 / 318 | 331 / 338 / 339 | 28 / 26 | 54 / 42 / 45 |
| Start playback while the library is cleared, second server with 1,500 albums kept | 1,196 / 1,096 | 92 / 100 | **2,807** | **45** |
| The same, clearing the small server | not measured | not measured | 457 | 58 |

- **Starting playback no longer waits for a long write.** It still did after #951. What waited was one row, written by
  the main thread.
- A return with a check blocks no longer than one without.
- The start on the Pixel 6a is up to 77 ms above the 157 ms noted for #951, but `main` is above it too.
- The start on desktop is mostly the loading of classes from the class path.

## Opening a page

**This got slower.** A page now waits until its hearts are saved and read, so that it never shows an old heart first.
In `95fec5666` an album needed six storage calls for that, and an artist nine. Now each needs one: all hearts of an answer are
saved in one transaction, which also reads those to show. That took back most of the added time for albums and artists,
and hardly any for a playlist of 5,000 tracks.

Milliseconds from the click to the first track, or to the play button of an artist. Medians of five runs on desktop,
with ranges.

| Desktop | Before | `95fec5666` | Now |
| --- | ---: | ---: | ---: |
| Album, first | 271 (257–286) | 293 (283–320) | 281 (261–285) |
| Album, third | 170 (163–190) | 212 (198–225) | 184 (182–208) |
| Artist, first | 540 (520–552) | 609 (572–634) | 555 (538–587) |
| Artist, third | 237 (229–258) | 272 (249–285) | 245 (232–248) |
| Playlist, 40 tracks, first | 304 (294–372) | 325 (323–333) | 316 (292–353) |
| Playlist, 5,000 tracks, first | 1,889 (1,809–2,006) | 2,160 (2,039–2,180) | 2,073 (2,014–2,101) |
| Playlist, 5,000 tracks, third | 831 (783–899) | 913 (898–928) | 931 (916–968) |
| Album during a refresh, first | 214 (194–234) | 321 (295–336) | 339 (215–377) |
| Album during a refresh, third | 183 (161–204) | 200 (194–252) | 189 (177–192) |
| Playlist, 5,000 tracks, during a refresh | 781 (762–802) | 946 (903–986) | 936 (833–950) |

- The three versions ran in turn, in a different order each round.
- The first album during a refresh, and the large playlist, are still clearly slower than before.

The Pixel 6a was measured only before this step, with `cd983d8d2`. All openings of two runs before and three after, in
one number:

| Pixel 6a | Before | `cd983d8d2` |
| --- | ---: | ---: |
| Album | 82 | 96 |
| Artist | 110 | 104 |
| Playlist, 40 tracks | 144 | 180 |
| Playlist, 5,000 tracks | 908 | 1,009 |

- Home after the start took 13,134 ms before and 12,884 with `cd983d8d2`, on desktop.
- The server answered at once. With a real one the same time is added to a longer wait.

On desktop, a page opened right after the start that follows an update from v2.14.3, while the database is still being
converted. Four runs each, with `cd983d8d2`.

| | Before | After |
| --- | ---: | ---: |
| First page, a playlist of 40 tracks | 1,049 (1,005–1,089) | **1,717 (1,330–1,922)** |
| Then a playlist of 5,000 tracks | 1,580 (1,489–1,632) | 1,644 (1,592–2,732) |
| Then an album | 640 (545–708) | 770 (676–918) |

This happens once. The page probably waits for the conversion, which uses the same storage thread.

## A queue of 5,000 tracks

- The queue is written once, 5,000 rows, when playback starts. After that only the position is written, every 5 seconds.
  That is as before, and in neither version did these writes run on the main thread.
- On desktop, closing the window while playing now keeps the exact position. Before, up to 5 seconds were lost: 5.1 s
  was saved and the track was at 8.5.
- Tapping a track right after the start plays it, and its queue replaces the saved one, on desktop, Pixel 6a and
  emulator.
- Leaving the app, stopping it and starting it again brought back the track, on the Pixel 6a and the emulator, and the
  position. On desktop all 5,000 entries were still saved after the next start.

## Upgrade check

Profiles of v2.14.3 and of `main`, both with hearts that had not been sent, were compared field by field before and
after. The process was also stopped at different moments of the first start: before and after the tables were
upgraded, and while favorites and lists were being converted.

| | From v2.14.3, 15,000 albums | From `main`, 1,500 albums |
| --- | --- | --- |
| Desktop | undisturbed, and stopped at 13 moments | undisturbed, and stopped at 6 |
| Pixel 6a | undisturbed, and stopped 2, 3 and 5 times in a row | not run |
| Emulator, Android 14 | undisturbed, and stopped 2, 3 and 5 times in a row | undisturbed, and stopped 2 and 3 times in a row |

Lists, hearts, downloads, queue and history were the same each time. Every unsent change reached the server, and those
hearts then had the date that the server gave them.

Stopping the app during the first check left the saved hearts as they were. The next start checked again.

## Limits

- No real server was used. Look-ups of single items were only tested against the fake server and recorded answers.
- One phone, one emulator and one computer. iOS was neither built nor measured.
- The Pixel 6a numbers come from few runs. Differences below about 20 ms there say little.
