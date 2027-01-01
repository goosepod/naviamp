# Storage foundation (#946)

Issue: https://github.com/goosepod/naviamp/issues/946

What the storage foundation changes with a large library, measured on desktop and Android on 30 December 2026.
"Before" is `main` at `65aef75cf`, where the branch starts. Its `core/storage` is the same as in v2.14.3.
"After" is the branch with this change.

A late fix on the branch, "the fix" below, records the files of a deleted server with one statement for each kind
instead of one for each file. The main desktop table, the desktop upgrade check and the main Android tables were
measured before it. Two sections compare a deletion before and after it, on desktop and on the Pixel 6a.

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
