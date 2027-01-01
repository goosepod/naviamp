# Changelog

Release changes are grouped into user-facing Features, Bug Fixes, and deployment or infrastructure-related System Settings. Internal task-tracking notes are intentionally not included.

## v2.14.3

Naviamp 2.14.3 fixes a crash when opening Library → Albums on Android with a large library.

### Bug fixes

- Opening Library → Albums no longer closes Naviamp on Android when the library is large. Android could not read the saved album list back once it grew past about 2 MB. Marking an album as a favorite read the same list and could fail the same way. (#938)
- Other saved data over about 2 MB, such as the track list of a very long playlist, a large download job or a large album cover, can now be read back on Android too. (#938)

### Upgrade notes

- On Windows, upgrading or uninstalling with the MSI or EXE installer deletes `device-identity.json` and the `logs` folder from `%LOCALAPPDATA%\Naviamp`. A Jellyfin server then sees this PC as a new device. To keep them, close Naviamp and copy both to another folder before you upgrade, then copy them back before you open Naviamp again. Settings, saved servers and sign-ins are not affected, and neither are the Microsoft Store and ZIP versions. (#898)
- No upgrade steps are needed on other platforms. You do not need to clear the app's data or reload your library.

### Known issues

- The Albums fix was checked with 15,000 albums on an Android 14 emulator, not on a phone. With a library that large, the app can still pause for about a second while Albums opens.
- Other known issues from 2.14.2 still apply.

## v2.14.2

Naviamp 2.14.2 fixes songs that skipped partway through on a slow server or connection, and protects saved sign-ins on Linux when the system keyring is locked or unavailable.

### Bug fixes

- Songs no longer skip partway through when the server or connection is slow. Naviamp stopped any stream or download that took longer than 30 seconds to arrive, and could treat a converted stream that was cut off as a finished song. (#913)
- When the connection drops while a converted stream is playing, Naviamp now stops on that song instead of skipping to the next one. Press Play to continue. (#913)
- On Linux, Naviamp now explains when the system keyring is locked or unavailable and lets you retry. Before, it could show an error window or open with saved servers signed out. (#194)
- On Linux, closing the keyring's unlock prompt no longer risks losing saved sign-ins. Naviamp could replace the key that protects them, which made every saved sign-in unreadable. It now creates a key only when the open keyring confirms that there is none, and leaves a damaged key in place. (#194)

### Upgrade notes

- On Linux, Naviamp now waits for the keyring before it opens your library, so downloaded music is also unavailable until the keyring is ready. If an earlier version already lost your saved sign-ins, sign in again.
- On Windows, upgrading or uninstalling with the MSI or EXE installer deletes `device-identity.json` and the `logs` folder from `%LOCALAPPDATA%\Naviamp`. A Jellyfin server then sees this PC as a new device. To keep them, close Naviamp and copy both to another folder before you upgrade, then copy them back before you open Naviamp again. Settings, saved servers and sign-ins are not affected, and neither are the Microsoft Store and ZIP versions. (#898)
- No upgrade steps are needed on other platforms.

### Known issues

- The skipping fix was checked with playback on an Android phone and with automated tests. Desktop, iPhone and iPad use the same code but were not checked by listening.
- On Linux, the keyring fix was checked with GNOME Keyring. KDE's KWallet and the Flatpak were not tested.
- Known issues from 2.14.1 still apply.

## v2.14.1

Naviamp 2.14.1 fixes Favorite artist doing nothing for some artists.

### Bug fixes

- Favorite artist now works for every artist. For some artists it did nothing, because an old saved copy made Naviamp remove the favorite instead of adding it. Removing a favorite could fail the same way, and albums are fixed too. (#904)
- Favorite artists keep their heart in the Library after Naviamp restarts. (#904)

### Upgrade notes

- On Windows, upgrading or uninstalling with the MSI or EXE installer deletes `device-identity.json` and the `logs` folder from `%LOCALAPPDATA%\Naviamp`. A Jellyfin server then sees this PC as a new device. To keep them, close Naviamp and copy both to another folder before you upgrade, then copy them back before you open Naviamp again. Settings, saved servers and sign-ins are not affected, and neither are the Microsoft Store and ZIP versions. (#898)
- No upgrade steps are needed on other platforms.

### Known issues

- Known issues from 2.14.0 still apply: Gemini does not pass music requests to other apps; Naviamp Connect is beta and not on iPhone, iPad or Apple TV; Apple CarPlay and Apple TV are beta, and Siri requests were not verified on a physical iPhone; on some devices, opening Library → Albums can close Naviamp.

## v2.14.0

Naviamp 2.14.0 adds an optional Immersive artist page with artist logos on phones, computers and Android TV. Android now pauses playback when an audio output disconnects. Add to playlists opens at once on slow connections, playback can use less data, and the update notice is quieter and sends you to where you installed Naviamp from.

### Features

- An optional Immersive artist page shows a large artist image across the top of the page, with the artist's logo in place of their name. Choose it with **Artist page style** under **Settings → Experience → Artist details**, or under **Settings → Display** on Android TV. Logos and backgrounds come from your server when it has them, such as Jellyfin, and otherwise from fanart.tv by MusicBrainz artist ID. An optional fanart.tv personal API key brings newly added artwork sooner. (#740, #868)
- On Android, playback pauses when Bluetooth headphones, a speaker or a car stereo disconnects, instead of carrying on through the phone speaker. Turn on **Resume when audio output reconnects** under **Settings → Experience → Player** to resume when any supported external audio device connects within 30 minutes. This also works when the receiver pauses Naviamp itself just before it disconnects. (#855)
- Ask Google Assistant or Siri to play an artist, album, playlist, song, saved station or genre in Naviamp by name. (#159, #160)

### Improvements

- Add to playlists opens at once from a saved copy of your playlists and refreshes only the ones that changed, so it works on a slow or mobile connection. The Playlists page opens from its saved list too. (#856)
- When possible, Naviamp reuses the playback stream to cache the track and draw its waveform, reducing repeat downloads. Prefetch on mobile data now defaults to 1 track; Wi-Fi stays at 2, and a value you chose is kept. (#830)
- The update notice appears at most 3 times for each release, at growing intervals of up to 3 days, and sends you to the store or package manager you installed Naviamp from. About shows where Naviamp was installed from. (#806, #807)
- Screen readers, keyboards and TV remotes can use the Library letter rail, ratings, swipe actions, equalizer bands and lyrics source order, and Reduce motion stops scrolling text and lyric animation. (#789)
- Settings descriptions that only repeated the setting's name were removed. (#857)
- The German translation is updated throughout, with consistent terms for tracks (Titel) and songs (Song). (#862)

### Bug fixes

- Add to playlists no longer keeps checking or fails to load on a mobile connection. (#861)
- Playlist track counts, album lengths and smart playlist templates appear in your language, and a playlist's card shows the right count after you open it.
- The Shuffle button in Now Playing is dimmed while shuffle is off, like Repeat, and playlist rows offer Shuffle only when the playlist has more than one track.
- On Windows, macOS, iPhone and iPad, the waveform no longer stays at the top of the window when Now Playing with full cover art scrolls down to the queue. (#825)
- Covers that could not load while Naviamp was offline, such as the mini player's, appear once you are back online, and connecting to a server yourself turns Offline Mode off.
- The pull-to-refresh arrow no longer stays on screen after scrolling back to the top with a mouse wheel or keyboard. (#826)
- On macOS, the window title bar follows Dark mode. (#887)
- In German and other long translations, the playlist editor's Undo and Save changes buttons no longer squeeze into a narrow column. (#824)

### Upgrade notes

- No special upgrade steps are required.

### Known issues

- Gemini does not pass music requests to other apps. On Android, use Google Assistant to ask Naviamp for music by name.
- Siri requests were not verified on a physical iPhone, and Apple CarPlay and Apple TV remain beta.
- Known issues from 2.13.0 still apply: Naviamp Connect is beta and not on iPhone, iPad or Apple TV; on some devices, opening Library → Albums can close Naviamp.

## v2.13.4

Naviamp 2.13.4 fixes a crash when opening very large playlists on Android and the KDE Plasma taskbar not bringing Naviamp to the front.

### Bug fixes

- Opening a very large playlist, such as one with several thousand songs, no longer closes Naviamp on Android. Naviamp now prepares only the songs near the screen, so large playlists also open faster. (#843)
- On Linux with KDE Plasma on Wayland, clicking Naviamp in the taskbar brings it to the front again when another window is covering it. (#836)

### Upgrade notes

- No special upgrade steps are required.

### Known issues

- Known issues from 2.13.0 still apply: Naviamp Connect is beta and not on iPhone, iPad or Apple TV; Apple CarPlay and Apple TV are beta; on some devices, opening Library → Albums can close Naviamp.

## v2.13.3

Naviamp 2.13.3 fixes dropouts when playing at Maximum quality on slow connections and a stuttering first song when shuffling a large playlist.

### Bug fixes

- Playing at Maximum quality no longer drops out on slow connections such as mobile data. Naviamp now reads ahead of what is playing instead of downloading each small piece of the song just before it is needed. (#832)
- Starting a large playlist on shuffle no longer makes the first song stutter. Naviamp waits until that song is playing before downloading the next ones, and on mobile data it no longer downloads the song a second time to draw its waveform, so that song shows no waveform. (#829)

### Upgrade notes

- No special upgrade steps are required.

### Known issues

- Known issues from 2.13.0 still apply: Naviamp Connect is beta and not on iPhone, iPad or Apple TV; Apple CarPlay and Apple TV are beta; on some devices, opening Library → Albums can close Naviamp.

## v2.13.2

Naviamp 2.13.2 fixes Smart Playlist editing on Navidrome, duplicate albums on artist pages with several Navidrome libraries, and player overlays drawing over other windows on Linux.

### Bug fixes

- Smart Playlists you own can be edited again on Navidrome when the server leaves out their smart playlist details. If Naviamp can't tell whether a playlist is smart, it asks you to reconnect to Navidrome instead of hiding Edit. (#814)
- Artist pages show each album once when the same music is in more than one Navidrome library, and only list albums from the libraries you selected. (#816)
- On Linux with Wayland, such as GNOME, the player waveform and other player overlays no longer appear on top of other windows. (#802)

### Upgrade notes

- No special upgrade steps are required.

### Known issues

- Known issues from 2.13.0 still apply: Naviamp Connect is beta and not on iPhone, iPad or Apple TV; Apple CarPlay and Apple TV are beta; on some devices, opening Library → Albums can close Naviamp.

## v2.13.1

Naviamp 2.13.1 brings back artist top tracks and similar artists, which 2.13.0 stopped showing, and tidies the Now Playing buttons on narrow screens.

### Bug fixes

- Artist pages show the artist's top tracks from Navidrome and Jellyfin again, and similar artists and artist mixes use your server's suggestions. Offline, top tracks you already loaded still appear, and the page says when they are unavailable instead of reporting that none matched your library. (#794)
- In a narrow Now Playing screen, such as a phone or a phone-width desktop window, the bottom buttons sit closer together and lower, and no longer crowd the collapse button. (#793)

### Upgrade notes

- No special upgrade steps are required.

### Known issues

- Known issues from 2.13.0 still apply: Naviamp Connect is beta and not on iPhone, iPad or Apple TV; Apple CarPlay and Apple TV are beta; on some devices, opening Library → Albums can close Naviamp.

## v2.13.0

Naviamp 2.13.0 rebuilds Naviamp Connect around one code or QR code that links your devices, signs them in with all your accounts, and shows which ones are ready to play. Downloaded playlists now work offline, Naviamp starts straight into offline listening and reconnects by itself, and the whole interface follows the language you choose. Queue Undo, Play something new, a sleep timer fade-out, font choices and smart playlist duplication round it out.

### Highlights

- Connect a phone, computer or TV with one code or QR code, sign it in with all your accounts and settings, and play or continue on any of your devices (beta).
- Browse and play downloaded playlists without a connection; Naviamp opens offline right away and reconnects when the network returns.
- Every menu, control, notification and message follows the language you select, including Android Auto.
- Undo queue changes, play a track you have never heard with Play something new, and fade out at the end of a sleep timer.

### Features

- Naviamp Connect (beta) is now one flow on Android, Android TV and desktop. Open **Settings → Devices → Let another device connect** and type its six-digit code, or scan its QR code on Android, from the other device; showing the code replaces approval prompts. Afterwards you can sign the other device in with all your saved accounts (passwords, API keys and Aurral companions) and, if you choose, your settings, in either direction. Trusted devices show Available, Playing, Paused or Offline, the new **Play on** picker lists your devices next to Cast, **Continue on** moves the queue and position, and Forget works from either side. (#713, #714, #715, #716)
- Browse and play downloaded playlists offline, including right after launch. They keep their order and show how many tracks are available, such as "18 of 20 tracks available offline", and Play and Shuffle use only the downloaded tracks. (#620)
- Undo removing a track, clearing or replacing the queue, or starting Radio. Undo restores the order, Play Next items and playback profiles. (#354)
- **Play something new** plays a random track you have never played and starts Radio from it, from Home → Stations or the Now Playing menu. Offline, it picks from your downloads. (#631)
- Fade out gradually over 1, 3, 5 or 10 minutes at the end of a sleep timer, without changing your volume setting. (#627)
- Choose Nunito Sans, Inter or the system font, or any installed font on desktop, and set general and Now Playing text sizes from 80% to 150% with a live preview. Requested by @TowedJam. (#625)
- Swipe Now Playing down to minimize it, and swipe the mini player up to open it, on Android and iPhone. Requested by @TowedJam. (#626)
- Duplicate a smart playlist with its rules, sort, limit and refresh settings. (#213)

### Improvements

- The whole interface follows the language you select: menus, navigation, player controls, Downloads, dialogs, editors, Settings, and status, download and sync messages, and screen readers announce them in that language. On Android, Android Auto, the media notification and the media session use it even while the app is closed. German labels for repeat modes, ReplayGain and Retry are corrected. (#706, #669, #521, #694)
- With no network, or with Offline Mode on, Naviamp opens offline immediately instead of waiting for the server, and reconnects by itself when the network returns. (#702)
- Before a download that won't fit your storage limit, Naviamp offers Download what fits, Free up space, Change limit or Cancel, and the Downloads totals update as soon as a download stops at the limit. (#703, #756)
- Downloads are checked before they are marked complete: error pages, empty files and cut-off transfers are rejected, and a failed re-download no longer replaces a good copy. (#501)
- When a Navidrome or other Subsonic server turns off downloads but allows streaming, you can still save tracks for offline listening. (#514)
- Set album playback defaults, such as gapless and album ReplayGain, between your global settings and individual album profiles. (#522)
- Set separate prefetch depths for Wi-Fi or Ethernet and for mobile data. Android and iPhone follow the system's metered or Low Data Mode state; your current depth carries over to both. (#628)
- Smart playlist rule and sort fields are searchable and grouped, and rule values use star ratings, choices, units and date presets instead of free text. (#209, #210)
- Library refresh returns to the top again, and a "new albums" pill jumps to newly added albums and artists. (#707)
- Embedded lyrics and ReplayGain are read from M4A (AAC and ALAC), WavPack and Monkey's Audio files, and tag reading no longer reads a fixed 2 MiB per file. (#699)
- Stable Android releases are published to an F-Droid repository. (#782)

### Bug fixes

- Sleep timers stop playback again when they end, for timed, end-of-track, end-of-album and end-of-queue timers. Reported by @mgonzalezm. (#709)
- Seeking or resuming no longer restarts from 0:00 when Navidrome sends the original file, and the quality badge shows what actually played. (#776)
- Navidrome no longer registers a new player every time Naviamp updates, and streams and library requests share one player. (#775)
- Downloaded music shows its cover art offline in the full player and album headers instead of a blank placeholder. (eab8ba9)
- Offline Mode takes effect as soon as you turn it on, plays only downloaded tracks, and skips tracks that aren't downloaded with a notice instead of stopping. (3fa8935, afc459f, d6e5327, 9cef6bc)
- While offline, radio, mixes, playlists, cover art, and track details no longer try to reach your server, playlist changes ask you to reconnect, and plays and favorites are sent once you reconnect. (fa41c4b, c52836c, 0224f6c)
- Home playlists no longer show stale artwork or "playlist not found" after a Navidrome upgrade. Fixed by @tamlok. (#676)
- A Navidrome library with no album artists yet, such as during a first scan, shows an empty artist list instead of an error. (#777)
- An album's Gapless or crossfade setting is kept when you start it with the album Play button. (#520)
- Changing crossfade or gapless during playback no longer leaves a gap before the next track. (#665)
- Playlists keep their playback profile when started through Naviamp Connect or by tapping a song, and Radio refills keep the current album or playlist profile. (#666, #667)
- Adding or editing an Aurral companion checks its sign-in and shows what is wrong, and saving the current connection keeps your queue and Library. (#722)
- A reconnect no longer closes an open connection editor or discards your edits. (#727)
- The smart playlist editor asks before discarding unsaved changes. (#693)
- On Android, notices sit above the system navigation bar so Close can be tapped. Reported by @theeasternfurry. (#651, #761)
- Settings rows no longer cut off their descriptions at larger text sizes. (#768)
- Settings switches are announced as on/off toggles by TalkBack and VoiceOver, and status messages such as "Library refreshed." are shown and announced. (#704, #705)
- On Linux, file and folder names with non-ASCII characters work under a non-UTF-8 locale. (#700)
- On iPhone and iPad, a moved or renamed Settings Sync folder keeps syncing; if it is gone, Naviamp asks you to choose it again. (#701)

### Upgrade notes

- Update all your devices to 2.13 to use the new Connect flow, QR codes and device status. Connect now listens on TCP port 42430 by default; allow it through firewalls if you connect by address or over Tailscale. (#716)
- Navidrome lists Naviamp as one more player, named "Naviamp", after this update. Reapply any transcoding or scrobbling settings to that player; older version-named Naviamp players can be removed. API-key sign-ins are unaffected. (#775)
- Playlists you downloaded once before 2.13 appear offline after you download them again; playlists set to keep downloaded get their offline copy on the next refresh. (#620)
- Font, text size, prefetch depths, sleep timer fade and album defaults are included in settings export, import and sync. Older exports keep this device's prefetch depths and use the defaults for the rest. Update all devices before syncing settings.
- The local database upgrades automatically. Existing downloads, connections and settings are kept.
- Store, beta channel, F-Droid and Flatpak updates may arrive separately from this GitHub release.

### Known issues

- Naviamp Connect is beta and is not included on iPhone, iPad or Apple TV. In-app QR scanning is Android only. A device reached only by address shows no live status, and Forget on it is local only.
- When the network is up but the server cannot be reached, startup still waits for the server timeout before going offline. Desktop cannot detect a missing network, so it always tries to connect first.
- Apple CarPlay and Apple TV are beta and were not verified on physical CarPlay or Apple TV hardware for this release.
- On some devices, opening Library → Albums can close Naviamp on versions 2.11 and later. If this happens to you, please share the crash report from **Settings → Debugging** in a [GitHub issue](https://github.com/goosepod/naviamp/issues/new/choose).
- On desktop windows of about 1280×800 or smaller, the full player can hide some of its controls.
- Direct GitHub Windows and macOS downloads are not publisher-signed; the iOS IPA requires signing for sideloading.

### Thanks

- @TowedJam requested font choices and swipe to minimize the player.
- @mgonzalezm reported the sleep timer not stopping playback.
- @tamlok fixed stale Home playlists after a Navidrome upgrade.
- @theeasternfurry reported notices hidden behind the Android navigation bar.

Welcome to all four, and thank you for your first contributions to Naviamp!

## v2.12.2

Naviamp 2.12.2 helps get crashes fixed: if Naviamp closes unexpectedly, it tells you the next time you open it and lets you review and share a crash report.

### Improvements

- If Naviamp closes unexpectedly, the next launch says so and offers to view the crash report. On Android 11 and later this also covers native crashes, freezes (ANRs), and Android closing Naviamp for memory while it was in use; closing it in the background does not prompt. (#763)
- Settings → Debugging → Debug log shows the last unexpected close, with Preview, Copy, Share (Save on desktop), and Clear. The preview is the exact text that is shared. (#763)
- Debug logging now records a bounded, rotating log on the device: library loading, navigation, artwork and playback problems, failed actions (by name), and Navidrome and Jellyfin requests (endpoint, status, and timing). Warnings and errors are kept even when Debug logging is off. Reports never include server addresses, usernames, passwords, tokens, query strings, IP addresses, or error message text; they include music titles and library IDs. (#763)

### Upgrade notes

- Crash reports stay on your device until you share them; nothing is sent automatically.
- Debug logging stays off unless you turn it on. Crashes are recorded either way.

### Known issues

- On some devices, opening Library → Albums can close Naviamp on versions 2.11 and later. If this happens to you, please share the crash report so the cause can be fixed.

## v2.12.1

Naviamp 2.12.1 keeps Jellyfin signed in on every device you use, and restores Jellyfin 12 playback when tracks are converted for streaming.

### Bug fixes

- Signing in to Jellyfin on a second device, such as a phone and an Android TV, no longer signs out the first. Every installation on a platform sent the same Jellyfin DeviceId (for example `naviamp-android`), and Jellyfin revokes a user's earlier tokens for that DeviceId on each sign-in. Each installation now creates its own device-local identifier, excluded from settings export, sync, and Android backup. Reported by @tobycell12-beep (#730).
- Play converted (transcoded) tracks from Jellyfin 12 servers again. Jellyfin 12 disables the legacy `api_key` streaming parameter by default, so the server rejected those streams with "Invalid token." Streaming links now use the `ApiKey` parameter, which earlier Jellyfin releases also accept. Reported by @tobycell12-beep (#730).

### Upgrade notes

- Jellyfin connections that are still signed in keep working after the update.
- If Jellyfin already signed out one of your devices, open Connections on that device, edit the Jellyfin connection, enter your password, and save. You do not need to add the connection again.

### Thanks

- @tobycell12-beep (first-time contributor) for reporting the Jellyfin sign-out and playback failures.

## v2.12.0

Naviamp 2.12.0 lets you add an Aurral account to your music server, brings Apple CarPlay as a beta, and puts playlists, recent listening, and radio first in Android Auto. Apple TV support is available as a beta for builds from source. Aurral connections now require Aurral 3.

### Highlights

- Use Aurral recommendations, catalog search, samples, and requests alongside the library on your primary music server.
- Browse, play, and manage Up Next from Apple CarPlay (beta).
- Reach playlists, Recently Played, and saved radio first in Android Auto, and start Radio from the current song.

### Features

- Add an Aurral account as a companion to your primary music server. Aurral recommendations, catalog search, samples, monitoring, and requests open alongside your library without switching servers or interrupting playback. Standalone Aurral connections remain available. ([Issue #587](https://github.com/goosepod/naviamp/issues/587), [PR #605](https://github.com/goosepod/naviamp/pull/605), [PR #636](https://github.com/goosepod/naviamp/pull/636))
- Apple CarPlay (beta): browse your library, playlists, downloads, and radio, search on supported iOS versions, switch saved sources, and control playback and Up Next. CarPlay shares the iPhone's playback session. ([Issue #43](https://github.com/goosepod/naviamp/issues/43), [PR #621](https://github.com/goosepod/naviamp/pull/621))
- Apple TV (beta): build Naviamp for Apple TV from source with the shared TV interface, connection setup including Aurral companions, remote and media keys, system Now Playing, and background playback. No Apple TV download is published with this release. ([Issue #590](https://github.com/goosepod/naviamp/issues/590), [PR #610](https://github.com/goosepod/naviamp/pull/610))

### Improvements

- Android Auto leads with Playlists, Recently Played, and Radio, offers the full saved Internet Radio catalog, and adds Start Radio for the current song. Live stations hide unsupported track controls, Repeat shows distinct Off, Queue, and Track states, and current-track artwork is sharper. ([Issue #350](https://github.com/goosepod/naviamp/issues/350), [PR #597](https://github.com/goosepod/naviamp/pull/597))
- Android TV and Google TV are no longer beta.
- Show recently played tracks on Home and in Android Auto as soon as you listen to them. ([Issue #350](https://github.com/goosepod/naviamp/issues/350), [PR #597](https://github.com/goosepod/naviamp/pull/597))
- Hide or reorder the Aurral section on Home like other Home sections. ([Issue #587](https://github.com/goosepod/naviamp/issues/587), [PR #605](https://github.com/goosepod/naviamp/pull/605))
- Setting up Android TV from your phone also transfers an attached Aurral account. ([Issue #587](https://github.com/goosepod/naviamp/issues/587), [PR #605](https://github.com/goosepod/naviamp/pull/605))
- Show a recovery screen with Retry on iPhone and iPad if Naviamp cannot start, instead of closing. ([Issue #590](https://github.com/goosepod/naviamp/issues/590), [PR #610](https://github.com/goosepod/naviamp/pull/610))

### Bug fixes

- Linux media controls show album artwork from a private local file instead of a server link that contained your sign-in details. ([Issue #655](https://github.com/goosepod/naviamp/issues/655), [PR #656](https://github.com/goosepod/naviamp/pull/656))
- Mixes for you start a radio station seeded from the mix instead of playing the seed album. ([Issue #642](https://github.com/goosepod/naviamp/issues/642), [PR #645](https://github.com/goosepod/naviamp/pull/645))
- Choosing a track in an album or playlist while controlling another device with Naviamp Connect queues the album or playlist from that track instead of sending only that track. ([Issue #643](https://github.com/goosepod/naviamp/issues/643), [PR #646](https://github.com/goosepod/naviamp/pull/646))
- Elapsed time keeps advancing while you control another device with Naviamp Connect instead of staying at 0:00. ([Issue #644](https://github.com/goosepod/naviamp/issues/644), [PR #647](https://github.com/goosepod/naviamp/pull/647))
- On Linux, the first launch opens its window without waiting for the system keyring. If secure storage is unavailable, Naviamp Connect settings show the problem with Retry instead of the app closing. ([Issue #657](https://github.com/goosepod/naviamp/issues/657), [PR #658](https://github.com/goosepod/naviamp/pull/658))
- Reconnect after importing settings restores the imported server instead of failing with a duplicate-connection error. ([Issue #639](https://github.com/goosepod/naviamp/issues/639), [PR #640](https://github.com/goosepod/naviamp/pull/640))
- Importing settings keeps this device's volume, output device, debug logging, and mobile-download settings. ([Issue #639](https://github.com/goosepod/naviamp/issues/639), [PR #640](https://github.com/goosepod/naviamp/pull/640))

### Upgrade notes

- Aurral connections now require Aurral 3.x. Aurral 2.x servers are no longer supported. ([Issue #587](https://github.com/goosepod/naviamp/issues/587), [PR #636](https://github.com/goosepod/naviamp/pull/636))
- The local database upgrades automatically to store Aurral companion accounts. Existing connections and settings are retained. ([PR #605](https://github.com/goosepod/naviamp/pull/605))

### Known issues

- Apple CarPlay and Apple TV are beta and were not verified on physical CarPlay or Apple TV hardware for this release.
- On desktop windows of about 1280×800 or smaller, the full player can hide some of its controls.
- Direct GitHub Windows and macOS downloads are not publisher-signed; the iOS IPA requires signing for sideloading.

## v2.11.3

Naviamp 2.11.3 fixes Java4Shell on Windows and Linux and corrects the Microsoft Store taskbar icon.

### Bug fixes

- Update the bundled Java runtime on Windows and Linux to fix Java4Shell (CVE-2026-114938).
- Remove the blue background behind the taskbar icon in the Microsoft Store build.

### Upgrade notes

- Install the updated Naviamp package to replace its bundled Java runtime.
- Store and Flatpak updates may arrive separately.

### Known issues

- No new known issues.

## v2.11.2

Naviamp 2.11.2 fixes white bands at the top and bottom of the Android app.

### Bug fixes

- Extend the selected app background and filled Now Playing artwork behind Android system bars while keeping controls safely inset and preserving keyboard handling.

### Upgrade notes

- No special upgrade steps are required.

### Known issues

- No new known issues. Existing playback, presentation, performance, and platform acceptance investigations continue.

## v2.11.1

Naviamp 2.11.1 adds live Stream Details and improves internet-radio artwork, station editing, and audio information. It also fixes repeated shuffle orders and duplicate generated stations in Recently Played Radio.

### Highlights

- Inspect the metadata and audio quality supplied by an internet-radio stream.
- See more station logos and stream-provided song artwork.
- Get fresh shuffle orders and cleaner Recently Played Radio history.

### Features

- Open Stream Details from the Now Playing menu for internet radio to inspect available station, broadcast, audio quality, artwork, and additional metadata. Details update while the stream plays and support copying text. ([Issue #586](https://github.com/goosepod/naviamp/issues/586), [PR #588](https://github.com/goosepod/naviamp/pull/588))

### Improvements

- Show per-song artwork when a radio stream supplies a supported image URL, and use official SomaFM catalog logos for more stations. ([Issue #583](https://github.com/goosepod/naviamp/issues/583), [PR #585](https://github.com/goosepod/naviamp/pull/585))
- Show internet-radio codec and bitrate in Now Playing when the existing audio-information setting is enabled. Stream Details remains available with that setting off. ([Issue #583](https://github.com/goosepod/naviamp/issues/583), [PR #585](https://github.com/goosepod/naviamp/pull/585))

### Bug fixes

- Keep station logos visible when the music server returns a blank artwork identifier. ([Issue #578](https://github.com/goosepod/naviamp/issues/578), [PR #579](https://github.com/goosepod/naviamp/pull/579))
- Save internet-radio homepage edits correctly, including clearing an existing homepage. ([Issue #583](https://github.com/goosepod/naviamp/issues/583), [PR #585](https://github.com/goosepod/naviamp/pull/585))
- Choose a fresh queue order when shuffle is enabled again, while restoring the original upcoming order when shuffle is turned off. ([Issue #580](https://github.com/goosepod/naviamp/issues/580), [PR #581](https://github.com/goosepod/naviamp/pull/581))
- Reuse equivalent generated Radio stations in Recently Played Radio, refresh recency on replay, and consolidate existing duplicate entries while preserving distinct stations. ([Issue #416](https://github.com/goosepod/naviamp/issues/416), [PR #582](https://github.com/goosepod/naviamp/pull/582))

### Upgrade notes

- No special upgrade steps are required.
- Existing generated Radio history is reconciled automatically. Historical tuning differences that were never saved cannot be reconstructed. ([Issue #416](https://github.com/goosepod/naviamp/issues/416), [PR #582](https://github.com/goosepod/naviamp/pull/582))
- The signed Flatpak currently contains v2.10.0; newer updates await signing. Use the direct Linux downloads for this release. Store and beta channel versions may differ from GitHub. ([Flatpak status](https://github.com/goosepod/naviamp/issues/569))

### Known issues

- No new known issues. Existing playback, presentation, performance, and platform acceptance investigations continue. ([Existing limitations](https://github.com/goosepod/naviamp/releases/tag/v2.11.0))
- Radio metadata, artwork, and reported audio quality depend on what the station supplies; some streams provide only a title or station information.
- Android TV and Naviamp Connect remain beta. Direct GitHub Windows and macOS downloads are not publisher-signed; the iOS IPA requires signing for sideloading.

### Downloads and details

- [Download Naviamp v2.11.1](https://github.com/goosepod/naviamp/releases/tag/v2.11.1)
- [See every change since v2.11.0](https://github.com/goosepod/naviamp/compare/v2.11.0...v2.11.1)
- [View the release milestone](https://github.com/goosepod/naviamp/milestone/11?closed=1)

## v2.11.0

Naviamp 2.11.0 expands Aurral discovery into a complete browsing and request hub, adds signed Flatpak installation and updates for Linux, and improves playback, internet radio and Android TV controls.

### Highlights

- Explore full Aurral recommendations, catalog search, artist and release pages, Trending charts and persistent request status from one discovery hub.
- Install and update the Linux app through the official signed Flatpak repository.
- Keep TV controls visible, choose new artwork layouts, and get more reliable playback and internet-radio metadata.

### Features

- Browse a dedicated Aurral hub with full Recommendations and Search pages, related artists, releases and editions, track previews, Trending charts and genre blocking. Track requests through waiting-for-release, acquisition and validated Library availability, including after reconnecting. ([Issue #383](https://github.com/goosepod/naviamp/issues/383), [PR #527](https://github.com/goosepod/naviamp/pull/527), [Issue #502](https://github.com/goosepod/naviamp/issues/502), [PR #508](https://github.com/goosepod/naviamp/pull/508))
- Install the Linux app as an official signed x86_64 Flatpak, with repository-managed updates and private application storage. ([Issue #292](https://github.com/goosepod/naviamp/issues/292), [PR #550](https://github.com/goosepod/naviamp/pull/550))
- Choose square album artwork corners and an artwork layout that fills the Now Playing artwork area. The shared settings follow export, import and sync. ([Issue #417](https://github.com/goosepod/naviamp/issues/417), [PR #480](https://github.com/goosepod/naviamp/pull/480), [Issue #418](https://github.com/goosepod/naviamp/issues/418), [PR #481](https://github.com/goosepod/naviamp/pull/481))
- Optionally keep Android TV Now Playing controls visible, preserving focus instead of hiding the controls after inactivity. Implemented and tested by @crsthn-slv. ([Issue #459](https://github.com/goosepod/naviamp/issues/459), [PR #463](https://github.com/goosepod/naviamp/pull/463))

### Improvements

- Show internet-radio station artwork supplied by the server in station lists and Now Playing. Implemented and tested by @crsthn-slv. ([Issue #458](https://github.com/goosepod/naviamp/issues/458), [PR #462](https://github.com/goosepod/naviamp/pull/462))
- Offer supported Radio methods and more varied Library mixes on Aurral, with artist-diversity limits and clearer capability handling. ([Issue #383](https://github.com/goosepod/naviamp/issues/383), [PR #527](https://github.com/goosepod/naviamp/pull/527))
- Distinguish Repeat Off, All and One with a clearly muted Off state and continuous-loop icons that remain legible at small sizes. ([Issue #557](https://github.com/goosepod/naviamp/issues/557), [PR #558](https://github.com/goosepod/naviamp/pull/558))
- Update Brazilian Portuguese and German translations, while removing obsolete strings from translation catalogs. Brazilian Portuguese translated by @crsthn-slv. ([Issue #484](https://github.com/goosepod/naviamp/issues/484), [PR #485](https://github.com/goosepod/naviamp/pull/485), [Issue #523](https://github.com/goosepod/naviamp/issues/523), [PR #524](https://github.com/goosepod/naviamp/pull/524), [Issue #568](https://github.com/goosepod/naviamp/issues/568), [PR #567](https://github.com/goosepod/naviamp/pull/567), [Issue #560](https://github.com/goosepod/naviamp/issues/560), [PR #562](https://github.com/goosepod/naviamp/pull/562))

### Bug fixes

- Stop the old stream immediately when manually skipping to a track that takes time to load. Reported, fixed and tested by @crsthn-slv. ([Issue #465](https://github.com/goosepod/naviamp/issues/465), [PR #467](https://github.com/goosepod/naviamp/pull/467))
- Retry lyrics that were unavailable on the first lookup when you reopen them, without restarting the app. Reported, fixed and tested by @crsthn-slv. ([Issue #466](https://github.com/goosepod/naviamp/issues/466), [PR #468](https://github.com/goosepod/naviamp/pull/468))
- Start on Android systems where the Google Cast sender module is unavailable, including affected LineageOS/MicroG installations. Reported by @sewnie. ([Issue #391](https://github.com/goosepod/naviamp/issues/391), [PR #479](https://github.com/goosepod/naviamp/pull/479))
- Preserve an album’s saved playback profile when starting playback by selecting one of its tracks. ([Issue #532](https://github.com/goosepod/naviamp/issues/532), [PR #529](https://github.com/goosepod/naviamp/pull/529))
- Save the final paused playback position so a later restart restores the current checkpoint. ([Issue #438](https://github.com/goosepod/naviamp/issues/438), [PR #530](https://github.com/goosepod/naviamp/pull/530))
- Recover native output that appears started but whose audible clock stalls during playback startup. ([Issue #497](https://github.com/goosepod/naviamp/issues/497), [PR #554](https://github.com/goosepod/naviamp/pull/554))
- Prevent concurrent native callbacks from overwriting newer playback state or leaving Now Playing stuck at Loading. ([Issue #497](https://github.com/goosepod/naviamp/issues/497), [PR #527](https://github.com/goosepod/naviamp/pull/527))
- Display the initial announced internet-radio song title without waiting for the next title change, and keep titles scoped to the current playback session. Reported, fixed and tested by @crsthn-slv. ([Issue #455](https://github.com/goosepod/naviamp/issues/455), [PR #456](https://github.com/goosepod/naviamp/pull/456))
- Match internet-radio song artwork to the announced song instead of choosing another song by the same artist. Reported, fixed and tested by @crsthn-slv. ([Issue #457](https://github.com/goosepod/naviamp/issues/457), [PR #461](https://github.com/goosepod/naviamp/pull/461))
- Show only applicable Android TV live-radio controls, so every visible action is useful for the stream. Reported, fixed and tested by @crsthn-slv. ([Issue #460](https://github.com/goosepod/naviamp/issues/460), [PR #464](https://github.com/goosepod/naviamp/pull/464))
- Restore Start Radio in album-track and current-track menus when supported by the server. ([Issue #519](https://github.com/goosepod/naviamp/issues/519), [PR #528](https://github.com/goosepod/naviamp/pull/528))
- Keep dropdown menus close to their anchors and position tooltips correctly before their first visible frame. ([Issue #547](https://github.com/goosepod/naviamp/issues/547), [PR #548](https://github.com/goosepod/naviamp/pull/548), [Issue #559](https://github.com/goosepod/naviamp/issues/559), [PR #561](https://github.com/goosepod/naviamp/pull/561))
- Keep connection fields clear of system bars when the on-screen keyboard opens. ([Issue #482](https://github.com/goosepod/naviamp/issues/482), [PR #483](https://github.com/goosepod/naviamp/pull/483))
- Attach Android native visualizers without waiting for an unrelated window redraw. ([Issue #544](https://github.com/goosepod/naviamp/issues/544), [PR #545](https://github.com/goosepod/naviamp/pull/545))

### Upgrade notes

- The local database upgrades automatically to store Aurral request history. Existing connections, settings and album playback profiles are retained. ([Issue #383](https://github.com/goosepod/naviamp/issues/383), [PR #527](https://github.com/goosepod/naviamp/pull/527))
- Aurral features follow server capabilities and account permissions; newer discovery and chart actions require a compatible Aurral API. Acquisition cancel/retry remains available through Aurral itself. ([Issue #502](https://github.com/goosepod/naviamp/issues/502), [PR #508](https://github.com/goosepod/naviamp/pull/508), [Issue #383](https://github.com/goosepod/naviamp/issues/383), [PR #527](https://github.com/goosepod/naviamp/pull/527))
- Update other devices to v2.11.0 before relying on synchronization of the new artwork and TV control settings. ([Issue #417](https://github.com/goosepod/naviamp/issues/417), [PR #480](https://github.com/goosepod/naviamp/pull/480), [Issue #418](https://github.com/goosepod/naviamp/issues/418), [PR #481](https://github.com/goosepod/naviamp/pull/481), [Issue #459](https://github.com/goosepod/naviamp/issues/459), [PR #463](https://github.com/goosepod/naviamp/pull/463))
- Flatpak updates are managed by Flatpak; close and reopen the app after an update. Existing non-Flatpak data is not imported automatically. ([Issue #292](https://github.com/goosepod/naviamp/issues/292), [PR #550](https://github.com/goosepod/naviamp/pull/550))
- The signed Flatpak currently packages v2.10.0. Its v2.11.0 update is pending access to the existing signing environment; use the direct Linux download for v2.11.0 until that update is published. ([Issue #569](https://github.com/goosepod/naviamp/issues/569))

### Known issues

- The reported album Play-button Gapless override and Android TV queue-end Autoplay stop remain under investigation; related fixes do not establish their original causes. ([Issue #520](https://github.com/goosepod/naviamp/issues/520))
- Android TV playback can restart after a stream failure or Wi-Fi interruption. Authenticated streams without finite byte ranges or provider time offsets retain buffered-seeking limitations.
- Google Cast requires online provider media and a reachable local network. Physical macOS Cast verification and broader offline, lyrics and audio-effect support remain follow-ups. ([Issue #221](https://github.com/goosepod/naviamp/issues/221), [Issue #223](https://github.com/goosepod/naviamp/issues/223))
- Intermittent Android 15 native-raster initial visibility and Windows initial-window presentation remain under investigation. Recent passing controls do not establish their original causes. ([Issue #330](https://github.com/goosepod/naviamp/issues/330), [Issue #493](https://github.com/goosepod/naviamp/issues/493))
- Further macOS and Linux presentation, performance and accessibility acceptance continues. Flatpak physical GNOME/KDE and hardware-GPU acceptance is still outstanding. ([Issue #342](https://github.com/goosepod/naviamp/issues/342), [Issue #552](https://github.com/goosepod/naviamp/issues/552), [Issue #203](https://github.com/goosepod/naviamp/issues/203), [Issue #220](https://github.com/goosepod/naviamp/issues/220))
- Android scrolling and progress animations can still use elevated CPU; the broader visualizer performance work remains separate. ([Issue #414](https://github.com/goosepod/naviamp/issues/414), [Issue #241](https://github.com/goosepod/naviamp/issues/241))
- Android TV and Naviamp Connect remain beta. Direct GitHub Windows and macOS downloads are not publisher-signed; the iOS IPA requires signing for sideloading. ([Issue #128](https://github.com/goosepod/naviamp/issues/128))

### Downloads and details

- [Download Naviamp v2.11.0](https://github.com/goosepod/naviamp/releases/tag/v2.11.0)
- [See every change since v2.10.0](https://github.com/goosepod/naviamp/compare/v2.10.0...v2.11.0)
- [View the release milestone](https://github.com/goosepod/naviamp/milestone/10?closed=1)

### Thanks

- Welcome first-time contributor @crsthn-slv for radio, TV, playback and lyrics improvements, testing, and the Brazilian Portuguese translation.
- Welcome first-time contributor @sewnie for reporting the Android startup failure when the Cast module is unavailable.

## v2.10.0

Naviamp 2.10.0 adds dedicated Aurral connections with native music discovery, sample playback and library requests, and completes certificate-protected server connections across Android, iOS, Windows, macOS and Linux. Artist pages, smart playlists, Library search and playback recovery receive improvements throughout the shared application.

### Highlights

- Discover recommended and trending artists on Aurral, listen to samples, and request tracks or albums with your account's permissions.
- Import client certificates and private server authorities, then browse and play uncached music through the authenticated connection on every platform.

### Features

- Connect to Aurral directly and discover recommended and trending artists, open artist details, filter release covers by type, play or pause samples, give discovery feedback, request tracks or albums, and manage artist monitoring when your account permits it. Samples preserve your main queue and position and do not count as library listens. ([Issue #359](https://github.com/goosepod/naviamp/issues/359), [PR #360](https://github.com/goosepod/naviamp/pull/360))
- Connect to certificate-protected servers on every platform: import password-protected PKCS12 client identities and private server authorities into app storage for browsing, artwork and uncached playback, including seeking on range-capable streams. ([Issue #294](https://github.com/goosepod/naviamp/issues/294), [PR #296](https://github.com/goosepod/naviamp/pull/296), [Issue #297](https://github.com/goosepod/naviamp/issues/297), [PR #298](https://github.com/goosepod/naviamp/pull/298))
- Find playlists you created that contain an artist directly on the artist page, with an optional section controlled in Experience settings. ([Issue #302](https://github.com/goosepod/naviamp/issues/302), [PR #303](https://github.com/goosepod/naviamp/pull/303))

### Improvements

- Browse primary Home sections as carousels by default; explicitly saved layout choices remain preserved. ([Issue #363](https://github.com/goosepod/naviamp/issues/363), [PR #364](https://github.com/goosepod/naviamp/pull/364))
- Move smart-playlist filters, groups and sort priorities up or down without rebuilding their values; movement stays within the current logical group and retains keyboard focus. ([Issue #212](https://github.com/goosepod/naviamp/issues/212), [PR #345](https://github.com/goosepod/naviamp/pull/345))
- Select regular and smart playlist references by name, with search, duplicate-name context, preserved IDs and self-reference protection. ([Issue #211](https://github.com/goosepod/naviamp/issues/211), [PR #281](https://github.com/goosepod/naviamp/pull/281))
- Read summaries of ALL/ANY rules, exclusions, named playlist references, values, sort priority and limits without JSON syntax. Understand owner-specific rules and local preview coverage, with library options and JSON tools available in simpler collapsible sections. ([Issue #214](https://github.com/goosepod/naviamp/issues/214), [PR #282](https://github.com/goosepod/naviamp/pull/282), [Issue #299](https://github.com/goosepod/naviamp/issues/299), [PR #300](https://github.com/goosepod/naviamp/pull/300))
- Preview example matches from the full synced library, sync directly from the builder, and choose calendar dates with format guidance. Samples are explicitly separate from the final server ordering. ([Issue #261](https://github.com/goosepod/naviamp/issues/261), [Issue #263](https://github.com/goosepod/naviamp/issues/263), [Issue #267](https://github.com/goosepod/naviamp/issues/267), [PR #270](https://github.com/goosepod/naviamp/pull/270))
- Choose Radio and Sonic similarity explicitly, configure their initial batch sizes independently, and keep regular Radio supplied with new tracks. Similarity diagnostics help explain server failures and empty results. ([Issue #253](https://github.com/goosepod/naviamp/issues/253), [PR #254](https://github.com/goosepod/naviamp/pull/254), [Issue #255](https://github.com/goosepod/naviamp/issues/255), [PR #256](https://github.com/goosepod/naviamp/pull/256), [Issue #273](https://github.com/goosepod/naviamp/issues/273), [PR #274](https://github.com/goosepod/naviamp/pull/274))
- Find playlist actions first in track menus, with controls that respect smart-playlist membership. ([Issue #244](https://github.com/goosepod/naviamp/issues/244), [PR #245](https://github.com/goosepod/naviamp/pull/245))
- Recognize connected services by their official icons and see clearer connection labels and updated German wording. ([Issue #271](https://github.com/goosepod/naviamp/issues/271), [PR #272](https://github.com/goosepod/naviamp/pull/272), [Issue #275](https://github.com/goosepod/naviamp/issues/275), [PR #276](https://github.com/goosepod/naviamp/pull/276), [Issue #277](https://github.com/goosepod/naviamp/issues/277), [PR #278](https://github.com/goosepod/naviamp/pull/278), [PR #252](https://github.com/goosepod/naviamp/pull/252))

- Show or hide Top Tracks on artist pages and choose a maximum of 5–50 tracks in steps of five. The default remains 10 tracks. Choose separate List/Grid layouts for playlists and Appears on albums; appearance tracks stay in a list. ([Issue #308](https://github.com/goosepod/naviamp/issues/308), [PR #309](https://github.com/goosepod/naviamp/pull/309), [Issue #312](https://github.com/goosepod/naviamp/issues/312), [PR #313](https://github.com/goosepod/naviamp/pull/313))

### Bug fixes

- Edit and reconnect imported saved connections immediately, without restarting the app. ([Issue #373](https://github.com/goosepod/naviamp/issues/373), [PR #374](https://github.com/goosepod/naviamp/pull/374))
- Keep Sonic and other server capabilities available immediately after refreshing a Navidrome native login. ([Issue #331](https://github.com/goosepod/naviamp/issues/331), [PR #334](https://github.com/goosepod/naviamp/pull/334))
- Ignore late callbacks from a completed playback request so they cannot cancel pending Autoplay or process completion twice. ([Issue #333](https://github.com/goosepod/naviamp/issues/333), [PR #335](https://github.com/goosepod/naviamp/pull/335))
- Keep playback paused when seeking, even if a late native state callback arrives. Seek beyond the downloaded buffer on original Navidrome and Jellyfin streams when the server supports finite byte ranges. ([Issue #346](https://github.com/goosepod/naviamp/issues/346), [PR #347](https://github.com/goosepod/naviamp/pull/347), [Issue #386](https://github.com/goosepod/naviamp/issues/386), [PR #387](https://github.com/goosepod/naviamp/pull/387))
- Keep the main Windows window visible when opening menus and remove black tooltip padding while preserving hardware rendering for the main surface. ([Issue #325](https://github.com/goosepod/naviamp/issues/325), [PR #326](https://github.com/goosepod/naviamp/pull/326))
- Preserve secure credentials on first launch of the Windows Store package and retain compatibility with existing saved connections. ([Issue #337](https://github.com/goosepod/naviamp/issues/337), [PR #338](https://github.com/goosepod/naviamp/pull/338))
- Navigate out of TV Radio sliders with Up/Down, adjust values with Left/Right, and read the complete shared release changelog in TV About. ([Issue #332](https://github.com/goosepod/naviamp/issues/332), [PR #336](https://github.com/goosepod/naviamp/pull/336))
- Prevent Android playback recovery from crashing when foreground-service startup races with a stopped track or is rejected in the background. Accepted starts are acknowledged promptly; rejected starts wait for the app to become visible again. ([Issue #243](https://github.com/goosepod/naviamp/issues/243), [PR #279](https://github.com/goosepod/naviamp/pull/279))
- Prevent incomplete smart-playlist rules from disappearing on save, preserve sort, unlimited/percentage limits and decimal semantics, and keep unsupported definitions inspectable without destructive editing. ([Issue #205](https://github.com/goosepod/naviamp/issues/205), [Issue #206](https://github.com/goosepod/naviamp/issues/206), [Issue #207](https://github.com/goosepod/naviamp/issues/207), [PR #270](https://github.com/goosepod/naviamp/pull/270))
- Keep Library search controls stationary and preserve server matches for accented names, aliases and metadata across Artists, Albums and Songs without refreshing the library. Clearing a search restores the previous browse list. ([Issue #304](https://github.com/goosepod/naviamp/issues/304), [PR #305](https://github.com/goosepod/naviamp/pull/305), [Issue #306](https://github.com/goosepod/naviamp/issues/306), [PR #307](https://github.com/goosepod/naviamp/pull/307))
- Keep owned desktop popups behind other apps when Naviamp loses activation, and make text-entry cursors easier to see. ([Issue #246](https://github.com/goosepod/naviamp/issues/246), [PR #247](https://github.com/goosepod/naviamp/pull/247), [Issue #269](https://github.com/goosepod/naviamp/issues/269), [PR #270](https://github.com/goosepod/naviamp/pull/270))

- Expose translated playback-position and volume slider labels to assistive technology, and let keyboard users focus and adjust the volume bar. ([Issue #431](https://github.com/goosepod/naviamp/issues/431), [PR #432](https://github.com/goosepod/naviamp/pull/432))
- Keep Audio Cache and Downloads storage totals current while Settings is open. ([Issue #357](https://github.com/goosepod/naviamp/issues/357), [PR #358](https://github.com/goosepod/naviamp/pull/358))
- Choose any of the 17 bundled interface languages in Settings, including regional Portuguese and Chinese. Text without a translation falls back to English. ([Issue #444](https://github.com/goosepod/naviamp/issues/444), [PR #445](https://github.com/goosepod/naviamp/pull/445))

### Upgrade notes

- No database schema migration is introduced in this release.
- Upgrade other devices to v2.10.0 or later before syncing settings that select one of the newly available interface languages.
- Existing generic Subsonic connections can be explicitly changed to Aurral while preserving their source identity, credentials, TLS preferences and selected folders. Native discovery requires a compatible Aurral API and password login; requests and monitoring follow server capabilities and account permissions. ([Issue #359](https://github.com/goosepod/naviamp/issues/359), [PR #360](https://github.com/goosepod/naviamp/pull/360))
- Certificate-protected connections require the appropriate server authority and/or client identity to be imported on each device; the client identity password is required when the PKCS12 file is protected. These private files are device-local. ([Issue #297](https://github.com/goosepod/naviamp/issues/297), [PR #298](https://github.com/goosepod/naviamp/pull/298))
- Radio method selection is explicit; choose another method if Sonic fails. Sonic similarity still requires support from your server and its configured services or plugins. ([Issue #273](https://github.com/goosepod/naviamp/issues/273), [PR #274](https://github.com/goosepod/naviamp/pull/274))

### Known issues

- Android TV playback can restart from the beginning after a stream failure or Wi-Fi interruption. A cold restart can also restore a paused position a few seconds earlier. These findings are deferred to a future release. ([Issue #434](https://github.com/goosepod/naviamp/issues/434), [Issue #438](https://github.com/goosepod/naviamp/issues/438))
- Android scrolling and progress animations can use elevated CPU. Further Android performance work and current-source visible macOS testing are deferred to a future release; automated checks and packaging do not establish those manual results. ([Issue #414](https://github.com/goosepod/naviamp/issues/414), [Issue #342](https://github.com/goosepod/naviamp/issues/342))
- The reported Android TV queue-end Autoplay stop remains under investigation; the completed-request callback fix does not establish that its original cause is resolved. ([Issue #333](https://github.com/goosepod/naviamp/issues/333))
- Authenticated streams from servers without finite byte-range support or provider time offsets retain buffered-seeking limitations. ([PR #296](https://github.com/goosepod/naviamp/pull/296), [Verification and limits](https://github.com/goosepod/naviamp/blob/main/docs/verification/mtls-all-platforms-2026-10-15.md))
- Existing Google Cast limitations remain: online provider media and a reachable local network are required; physical macOS Cast verification and broader offline, lyrics and audio-effect support remain follow-ups. ([Issue #221](https://github.com/goosepod/naviamp/issues/221), [Issue #223](https://github.com/goosepod/naviamp/issues/223))
- Further Linux popup performance and accessibility checks remain open, including the full-app CPU budget. ([Issue #220](https://github.com/goosepod/naviamp/issues/220), [Issue #203](https://github.com/goosepod/naviamp/issues/203))
- Android TV and Naviamp Connect remain beta. Direct GitHub Windows and macOS downloads are not publisher-signed; the iOS IPA requires signing for sideloading. ([Signing follow-up](https://github.com/goosepod/naviamp/issues/128), [iOS sideloading guide](https://github.com/goosepod/naviamp/blob/main/docs/ios-sideloading.md))

## v2.9.0

Naviamp 2.9.0 brings Google Cast to desktop, extends Keep downloaded to albums and artists,
and adds desktop fullscreen, Linux media controls and an Android TV account switcher.

### Features

- Cast online music from desktop to a Google Cast receiver, control playback and seeking,
  and return to local listening at the current position. Closing the Windows sender ends Cast.
- Keep albums and artists downloaded, preview storage needs, and reuse tracks already saved
  by another collection. New artist subscriptions default to favorite albums, with an explicit
  all-albums choice.
- Use fullscreen mode on desktop and restore the previous window size when leaving fullscreen.
  Wide views show a fullscreen button; compact players keep it in the actions menu.
- Control Linux playback through desktop media controls and MPRIS-compatible tools.
- Switch saved accounts on Android TV with a remote-friendly account chooser.
- Choose track or album artwork for individual albums while keeping the global default for
  everything else.

### Improvements

- Browse multi-disc albums in disc sections and see separate album and track groups under
  artist appearances.
- Create DJs from Now Playing and select newly saved DJs without reopening the picker.
- See favorite hearts beside album titles and more complete German interface translations.
- Keep track actions focused on the current track, with device choices in the Cast picker and
  Connect controls rather than extra menu rows during local playback.

### Bug fixes

- Return the Library to the top after an explicit refresh and keep artist appearance tracks aligned.
- Allow owners to delete Smart Playlists whose track editing is read-only.
- Restore transparent animation surfaces on Linux X11 and improve Windows menu and dialog
  stability during animated playback.
- Keep macOS animation layers aligned after resize and prevent Stats for Nerds from redrawing
  the main window; improve playback-control accessibility.

### Upgrade notes

- Existing downloads are retained during the automatic database upgrade. Returning to v2.8.0
  requires a pre-upgrade database backup; keep the downloaded audio files.

### Known issues

- Google Cast requires online provider media and a reachable local network. Physical macOS
  verification and broader offline, lyrics and audio-effect support remain follow-ups (#221, #223).
- Further Linux popup performance and accessibility checks remain open (#220), including the
  full-app CPU budget (#203).
- Android TV and Naviamp Connect remain beta. The iOS artifact is unsigned, and Windows and
  macOS packages are not publisher-signed.

See [release notes](.github/releases/v2.9.0.md) for issue links and compatibility details.

## v2.8.0

Naviamp 2.8.0 adds Android Google Cast playback, manual Naviamp Connect pairing across Tailnets,
and API-key connections for compatible OpenSubsonic servers.

### Features

- Cast online music and artwork from Android to a receiver on a reachable local network, control
  playback from the phone, and return to local listening at the current position.
- Pair Naviamp Connect devices across Tailnets by entering an address, with secure pairing and
  trusted reconnect at a changed address.
- Connect to compatible Navidrome servers with an OpenSubsonic API key while preserving existing
  password and token connections.
- Swipe across the visualizer to choose the next or previous visualization.

### Improvements

- Optionally upgrade lower-quality cached audio when the current Wi-Fi or wired quality setting
  calls for better audio; the option is off by default.
- Navigate the DJ editor more easily and see the active playlist in Now Playing.

### Bug fixes

- Fall back to password authentication when a Subsonic server rejects tokens with error 41.
- Make Space pause as well as start playback on macOS and Windows.
- Decode artist and album description entities without changing literal text.

### Known issues

- Google Cast currently needs an Android sender, online provider media, and a receiver that can
  reach the phone on a stable local network. Further Cast scenarios are tracked in issue #168.
- OpenSubsonic API-key login still awaits a live interoperability check with a compatible Navidrome
  server; existing password and token connections are unaffected.
- Android TV and Naviamp Connect remain beta. The iOS artifact is unsigned, and Windows and macOS
  packages are not publisher-signed.

See [full release notes](.github/releases/v2.8.0.md) for compatibility and download details.

## v2.7.1

- Fixed popup menus and dialogs jumping, flickering, and responding to clicks in the wrong location.

## v2.7.0

Naviamp 2.7.0 adds independent text-size controls for Now Playing and the rest of the interface. It
also makes player animations substantially lighter and smoother across Android, iOS, macOS,
Windows, and Linux, with improvements to library browsing, playback reporting, lyrics, and artwork.

### Features

- Choose Small, Standard, or Large text independently for Now Playing and the rest of the interface
  while retaining the operating system's accessibility scale.

### Improvements

- Move scrolling titles and smooth waveform progress through small cached platform surfaces instead
  of repeatedly redrawing whole windows, with platform-specific compositor support on Android,
  iOS, macOS, Windows, and Linux.
- Refresh Recently added albums correctly and sort the Library by date added.
- Move source-library selection out of connection settings and directly into the Library page.
- Enable Sonic similarity automatically when supported, require deliberate horizontal movement for
  row swipes, and reduce Android release download size.

### Bug fixes

- Make Navidrome listen reporting reliable and preserve the active track, position, pause state,
  and history when refreshing track radio.
- Include track-level artist credits under Appears On, display WebP artwork on desktop, and keep
  synchronized lyrics centered and scoped to the current track.

### Known issues

- Android TV and Naviamp Connect remain beta while broader device compatibility, network recovery,
  and performance testing continues.
- The iOS artifact remains an unsigned preview; Windows and macOS packages remain without publisher
  signing.

See [full release notes](.github/releases/v2.7.0.md) for compatibility and download details.

## v2.6.0

Android TV and Naviamp Connect launch as **beta** features.

### Features

- Browse, search, manage queues, and play music on Android TV and Google TV with a remote.
  The same Android app automatically adapts to phones, tablets, and TVs.
- Pair Android and desktop devices over the local network with Naviamp Connect to control
  playback, transfer queues, and set up another device from an existing connection.

### Improvements

- Choose whether Naviamp keeps the screen awake while open; the preference participates in
  settings export, import, and sync.

### Bug fixes

- Improve audio-interruption recovery and keep interrupted live radio streams retryable.

### Known issues

- Android TV and Connect remain beta. Broader device/network recovery and watched physical-device
  audio/render performance testing remain ongoing. Connect is currently for Android and desktop.
- The iOS preview remains unsigned; Windows and macOS packages remain without publisher signing.

See [full release notes](.github/releases/v2.6.0.md) for compatibility and download details.

## v2.4.1

This urgent patch stops the Windows app from consuming a full logical CPU core while its window is
visible and idle. It also restores the intended Windows equalizer behavior and completes missing
Spanish discovery labels.

### Bug Fixes

- Stop the Windows desktop renderer from consuming a full logical CPU core while the app is idle.
- Recover the Windows equalizer fix from the v2.4.0 stabilization branch: use bundled BASS FX
  for low-frequency bands and share equalizer frequency, gain, bandwidth, and sample-rate handling
  across hosts.
- Complete the missing Spanish genre and seed-track discovery labels.

## v2.4.0

This release expands library browsing and artist discovery, adds playlist membership tools and
Favorite Artists, and introduces a player workspace for wide windows.

### Features

- Switch Library between Artists, Albums, and Songs. Browse a persistent album index with local
  filtering and reliable alphabet jumps, including after restarting the app.
- Explore expanded artist discography sections, including appearances where provider metadata or
  indexed credits support them.
- Manage a track's playlist membership from song menus or Now Playing, create a playlist, and save
  membership changes with existing permissions and duplicate occurrences preserved.
- Browse Favorite Artists and customize Home section visibility, ordering, and layout.
- Keep Now Playing beside browsing content in wide windows, or switch to a full player layout.
- Customize Aurora backgrounds with two to five colors and a gradient angle, with preferences
  preserved through settings export/import and sync.
- Browse songs matching library genre tags through the shared genre browser.

### Bug Fixes

- Prevent delayed browsing, search, playlist, and detail results from a previous connection from
  appearing after switching services.
- Reconcile interrupted playlist saves against current server contents before retrying, preserving
  ordered track occurrences and avoiding duplicate additions.
- Enforce the configured download space limit before replacing saved audio. Reject empty responses,
  recognizable server error documents, and incomplete downloads with a usable Content-Length.
- Preserve existing downloads when a replacement fails, and keep download retries scoped to their
  original connection.
- Restore Bandcamp downloads through its supported streaming endpoint.
- Correct OpenSubsonic original-audio requests, playlist permissions and editing, album metadata,
  lyrics fallback, and capability-aware seeking.
- Fall back to standard listen reporting when playback timeline reporting is unavailable or fails.
- Improve waveform progress, artwork continuity, narrow-window controls, and Home drag scrolling.

### Release Notes and Known Limitations

- Existing v2.x installations can upgrade in place. Shared database migration 24 adds the new
  persistence structures without requiring an app-data reset; the album index stores metadata,
  not downloaded audio.
- Discography completeness depends on the provider and available library credits. Bandcamp downloads
  use the audio supplied by its stream endpoint; this does not promise lossless original masters.
- Interrupted playlist edits and download jobs may require a manual retry after the app is killed.
- The iOS artifact remains an unsigned preview, tested in the simulator; physical iOS acceptance is
  unavailable. Windows and macOS packages are not publisher-signed and may show operating-system
  warnings. Screen-reader usability remains unverified.

## v2.3.1

This patch prevents Android keyboards from rewriting technical values while a music-server
connection is being configured.

### Bug Fixes

- Disable automatic capitalization and correction for connection usernames, server and fallback
  URLs, certificate paths, HTTP header names and values, and passwords. Android now receives URI,
  technical ASCII, or password keyboard hints as appropriate while connection names remain normal
  human-readable text.

### Release Notes and Known Limitations

- Existing `v2.3.0` and earlier `v2.x` installations can upgrade in place without resetting app
  data. This release adds no database migration.
- The iOS artifact remains an unsigned preview. Windows and macOS packages are not publisher-signed
  and may show operating-system warnings.

## v2.3.0

This release makes Play Next aware of album and playlist playback groups, adds an optional stereo
downmix for multichannel audio, and prevents waveform work from stalling on long remote tracks.

### Features

- Keep an active album or playlist playback group together when using Play Next, inserting the requested music after the group boundary.
- Use Play Next Track when a requested track should interrupt the active group immediately, then resume the remaining grouped tracks afterward.
- Optionally downmix 3.0, quad, 5.0, 5.1, 6.1, 7.1, and unknown multichannel layouts to a peak-safe stereo output from Playback > Audio Output. The setting is off by default.
- Show the source layout, active output channels, stereo-downmix preference, and effective channel processing in Stats for Nerds.

### Bug Fixes

- Stream long remote audio incrementally during waveform analysis instead of allowing the HTTP client or native decoder to retain the complete file in memory.
- Resume restored-track waveform, lyrics, and tag loading in cancellable background work so long tracks do not delay playback restoration, including when native waveform analysis starts before playback after a cold launch.
- Apply the saved Stereo Downmix preference to the active playback engine instead of only displaying and persisting the selection.
- Keep the connection editor visible and usable when it is opened from Settings.

### System Settings

- Added a shared, persisted stereo-downmix preference and Core-owned peak-safe matrices used identically by Android, Desktop, and iOS BASSmix adapters.
- Added regression coverage for original-release years across provider responses, radio decade filtering, saved sessions, and the library index.
- Added regression coverage ensuring the About screen reads the shared application build number.

### Release Notes and Known Limitations

- Existing `v2.2.0` installations can upgrade in place. This release does not add a database migration, and stereo downmix defaults to off for existing and new installations.
- Changing Stereo Downmix discards any prepared-next stream so the new output policy applies when the next track starts. Restart the current track to apply it immediately.
- Stereo downmix is supported on Android, macOS, Windows, Linux, and iOS. Native surround output remains unverified and is not claimed by this release.
- The iOS artifact remains an unsigned preview. Windows and macOS packages are not publisher-signed and may show operating-system warnings.

## v2.2.0

This release adds playback profiles for albums and playlists, preserves those preferences through
explicit queue groups, and makes waveform seeking more accurate and dependable.

### Features

- Assign an album or saved playlist its own transition behavior—inherit, gapless, crossfade, or a deliberate pause—and ReplayGain mode—inherit, off, track, or album.
- Carry a saved album profile into the queue when playing the album or using Add to Queue, and carry a saved playlist profile when starting that playlist in order.
- Preserve profile-aware queue groups across track changes, direct selection within the group, session restoration, history pruning, and safe queue additions.
- Show whether a custom profile is active, its target and overrides, the resolved ReplayGain mode, and the next transition source in Stats for Nerds.

### Bug Fixes

- Refresh Now Playing and its queue immediately after adding music instead of requiring an extra navigation round trip.
- Keep a custom profile active when selecting another track inside the same album or playlist group, while correctly returning to global player settings at the group boundary.
- Make waveform seeking line up with the selected position across display densities and waveform-bar counts, both while playing and while paused.
- Report and seek against the audible BASS mixer position so prepared gapless and crossfade streams do not skew the scrub bar.
- Avoid preparing the next stream after a paused near-end seek until playback resumes.

### System Settings

- Added source-scoped shared persistence for album, playlist, and future work playback-profile records.
- Added persisted queue-group metadata to the shared playback session so restoration retains profile boundaries.
- Extended the shared BASS contract and native adapters with mixer-aware position reporting on Android, Desktop, and iOS.

### Release Notes and Known Limitations

- Existing `v2.1.0` installations can upgrade in place. Shared database migration 23 adds profile and queue-group state without resetting existing application data.
- Profiles are local to the selected music source and do not modify or synchronize metadata on the provider.
- An independently queued track uses the global player settings even if its album has a saved profile. The profile applies when the album or configured playlist is launched or enqueued as a group.
- Playlist profiles take precedence for a playlist-launched group; nested album profiles are not applied inside that group.
- Work-profile launches and group-aware Play next behavior remain follow-up work.
- The iOS artifact remains an unsigned preview. Windows and macOS packages are not publisher-signed and may show operating-system warnings.

## v2.1.0

This release makes genres substantially easier to explore and use, gives Navidrome smart playlists
immediate feedback, and adds finer control over the artwork and release year shown in Now Playing.

### Features

- Browse the genres that actually exist in your library through a bundled MusicBrainz hierarchy, expand parent genres, and select a whole subgenre branch for a Genre Mix.
- Search the complete genre ontology while building a Navidrome smart playlist, with suggestions mapped back to the genre names used by your server.
- Preview supported smart-playlist rules against the synced library before saving, including the matching-track count, post-limit count, and example tracks.
- Choose whether Now Playing shows an album's original release year or the year of the specific edition.
- Optionally use track-specific artwork in Now Playing while retaining album artwork as the default and fallback.

### Bug Fixes

- Keep unmatched server genre tags visible and selectable, and automatically use the complete flat genre list when a hierarchy would not organize the library reliably.
- Preserve the Settings page and its nested state when navigating elsewhere in the app and returning.
- Preserve original-release metadata through cached, downloaded, queued, and restored media so year-based mixes and Now Playing stay consistent.
- Make Desktop release staging repeatable when an earlier packaged image contains read-only files.

### System Settings

- Added a reproducible, audited MusicBrainz CC0 genre-ontology importer and bundled the same versioned snapshot on Android, Desktop, and iOS without runtime ontology requests.
- Added an automated Linux verification command that runs native Desktop tests, stages the application, and performs a bounded Xvfb launch smoke test.
- Removed developer-machine paths from build and Android helper scripts; SDK discovery now uses standard environment variables or the ignored local properties file.

### Release Notes and Known Limitations

- Existing `v2.0.1` installations can upgrade in place. The shared database migration installs the bundled ontology and preserves existing application data.
- Hierarchical genre browsing appears only when enough of the current library maps cleanly to useful MusicBrainz parent groups; otherwise Naviamp deliberately keeps the familiar flat list.
- MusicBrainz supplies the CC0 genre names, aliases, and relationships. Naviamp sends the original provider genre names when requesting music and makes no runtime MusicBrainz requests.
- Smart-playlist creation and editing remain Navidrome-specific. A local preview is unavailable for rules that use fields not present in the synced library index.
- The iOS artifact remains an unsigned preview. Windows and macOS packages are not publisher-signed and may show operating-system warnings.

## v2.0.1

This update makes radio easier to start and revisit, while giving album and playlist lists a clearer,
more consistent look.

### Features

- Choose whether Home shows your 5, 10, 20, or 50 most recently played radio stations.
- Start Radio is now available from album and track menus throughout Home.
- Album lists have a refreshed, consistent appearance with clearer artist and release-year information.
- Playlist names have more room to breathe while Play and Shuffle remain close at hand.

### Bug Fixes

- Recently Played Radio now appears on Home after you start a station, making it easy to return to stations you enjoyed.
- Starting radio from an album now begins with a song from that album.
- The Now Playing scrub bar now seeks to the position you select.
- Includes additional fixes and polish for radio playback and Home screen behavior.

## v2.0.0

Naviamp 2.0 is a complete cross-platform rebuild around one shared application, with thin Android,
Desktop, and iOS hosts. Android, macOS, Windows, and Linux are release targets. iOS is provided as
an unsigned preview for people who can sign and sideload it themselves.

### Features

- Added a shared Naviamp application and responsive interface across Android, macOS, Windows, Linux, and the iOS preview, including shared navigation, settings, queues, restoration, and provider behavior.
- Added generic Subsonic/OpenSubsonic, Jellyfin, and Bandcamp connections alongside Navidrome, with provider-specific capabilities, library selection, authentication, and restoration.
- Added shared BASS playback with gapless transitions, crossfade, ReplayGain, equalization, sample-rate matching, waveform seeking, visualizers, output-quality controls, and native media integration where supported.
- Added persistent downloads, cache limits, keep-downloaded collections, offline playback, authenticated artwork and sidecars, and settings synchronization without exporting credentials or device-local paths.
- Added Home customization, Navibeat and provider mixes, configurable List/Grid/Carousel layouts, generated stations, internet radio, smart playlists, Sonic Mix, Sonic Path, and Sonic Autoplay.
- Added plain, line-synchronized, and word-synchronized lyrics with independent download and display preferences plus an in-player timing selector.
- Added shared update notifications with Stable and Beta channels and correctly versioned upgrade packages for every supported release platform.
- Added Android Auto, Android background playback and system media controls, Apple Now Playing controls in the iOS preview, Desktop global shortcuts, and cross-platform Stats for Nerds diagnostics.

### Bug Fixes

- Fixed queue, repeat, automatic transition, seek, scrub, waveform, downloaded-source, and cold-start restoration behavior across providers and hosts.
- Fixed excessive Android background network, CPU, and battery use by bounding prefetch and publication work and isolating high-frequency progress updates.
- Fixed Jellyfin transcoding, libraries, favorites, playlists, recently played reporting, lyrics, authenticated downloads, offline fallback, and selected-library track lookup.
- Fixed Bandcamp collection discovery, queue-to-playlist saves, playlist saving state, and unsupported playlist-reordering behavior.
- Fixed secure credential storage and actionable connection errors on Android Keystore, macOS Keychain, Windows credential protection, Linux Secret Service, and iOS Keychain.
- Fixed provider-aware offline restoration, settings-sync coverage, selected music-library persistence, playlist operations, Android Back behavior, and responsive navigation state.
- Fixed aligned track-number columns, Home collection layout switching, carousel snapping, pinned page headers and Search field, refresh-menu consistency, and generated station/mix artwork.
- Fixed package identity, icons, semantic prerelease versions, installer upgrade ordering, and release filenames on Android, macOS, Windows, and Linux.

### System Settings

- Added mandatory shared, Android, Desktop, iOS, native BASS, Keychain/Keystore, SQLDelight migration, provider-contract, and responsive UI verification before release packaging.
- Added aggregate JVM coverage reporting with a 60% line-coverage floor and the `make test` complete local verification command.
- Updated compatible stable dependencies while deferring Compose Multiplatform 1.11 and Android Gradle Plugin 9.2 to a dedicated post-v2 migration.

### Release Notes and Known Limitations

- Existing v1 and v2 prerelease installations can be upgraded in place. Back up important playlists and settings before any major upgrade.
- Bandcamp's current Subsonic beta serves collection audio as MP3 256 kbps and does not reliably apply playlist track reordering; Naviamp blocks that unsupported mutation.
- The iOS artifact is an unsigned preview. Physical-iPhone, signed distribution, route-change, and TestFlight acceptance are explicitly deferred because no signing identity or physical iPhone is available.
- Windows and macOS packages are not yet distributed with trusted publisher signing, so their operating systems may display security warnings.
- Linux secure credential storage requires Secret Service and `secret-tool`; packaged DEB and RPM installers declare the required runtime integration.

## v2.0.0-beta.4

This fourth beta polishes shared navigation and Home interactions, adds selectable update channels, and completes portable settings synchronization for multi-library providers.

### Features

- Added a dedicated Update Notifications settings page with Stable and Beta release channels. Stable builds default to stable notifications, while prerelease builds default to beta notifications unless the user chooses otherwise.
- Changed NAVIBEAT Mix cards to play immediately, with a card menu for shuffling or opening the mix details.
- Kept page titles and detail back buttons visible while scrolling, and kept the Search field pinned with its title.

### Bug Fixes

- Right-aligned album and playlist track numbers in a fixed column so titles remain aligned after track 9.
- Fixed Home collection List/Grid switches reopening the most recently viewed album or artist detail.
- Fixed carousel arrows so partially visible cards snap fully into view, and refined NAVIBEAT and generated-station artwork sizing and alignment.
- Standardized page refresh actions behind overflow menus and renamed the Home title from Music to Home, including the Spanish Inicio translation.
- Fixed update discovery so beta releases are visible on the Beta channel and prerelease versions such as beta.2 and beta.3 compare correctly.
- Preserved selected Bandcamp collections and Jellyfin music libraries when exporting and importing settings-sync files.

### System Settings

- Expanded settings-sync regression coverage to round-trip the complete shared interface and playback settings models while continuing to exclude credentials and device-local values.
- Added shared navigation, carousel, media-row, update-version, server-library, and settings-sync regression coverage across Android, Desktop, and iOS compilation targets.

### Beta Notes and Known Limitations

- Feature development remains frozen for the 2.0 beta line. Only release blockers, regressions, acceptance coverage, diagnostics, packaging, documentation, and narrowly required compatibility fixes are accepted.
- Back up important playlists and settings before testing this beta.
- Android, macOS, Windows, and Linux are the supported beta targets. The iOS artifact remains an unsigned preview that testers must sign themselves; release signing, TestFlight, and physical-iPhone acceptance remain open before iOS can be treated as a supported RC target.
- Bandcamp's Subsonic beta currently serves collection audio as MP3 256 kbps and does not reliably apply playlist track reordering; Naviamp blocks unsupported reorder mutations.
- Windows and macOS packages are not yet distributed with trusted publisher signing, so their operating systems may display security warnings.

## v2.0.0-beta.3

This third beta restores the selected waveform detail, corrects Desktop process identity, and modernizes release automation.

### Bug Fixes

- Restored every configured waveform sample instead of silently limiting the visible waveform to 180 bars, including the 500-bar display option.
- Fixed the Windows Task Manager application name so packaged builds identify themselves as Naviamp instead of using the former long description.
- Fixed the macOS Activity Monitor process icon by packaging and explicitly selecting a compatible Naviamp application icon.

### System Settings

- Migrated Desktop window icons to Compose Multiplatform resources and updated GitHub release actions to current Node.js 24-compatible versions.
- Added package verification for the Windows executable description and packaged macOS JVM icon.

### Beta Notes and Known Limitations

- Feature development remains frozen for the 2.0 beta line. Only release blockers, regressions, acceptance coverage, diagnostics, packaging, documentation, and narrowly required compatibility fixes are accepted.
- Back up important playlists and settings before testing this beta.
- Android, macOS, Windows, and Linux are the supported beta targets. The iOS artifact remains an unsigned preview that testers must sign themselves; release signing, TestFlight, and physical-iPhone acceptance remain open before iOS can be treated as a supported RC target.
- Bandcamp's Subsonic beta currently serves collection audio as MP3 256 kbps and does not reliably apply playlist track reordering; Naviamp blocks unsupported reorder mutations.
- Windows and macOS packages are not yet distributed with trusted publisher signing, so their operating systems may display security warnings.

## v2.0.0-beta.2

This second beta focuses on playback efficiency, accurate shared Now Playing behavior, platform packaging, and issues found during Android, Desktop, iOS, Jellyfin, Bandcamp, and Subsonic acceptance testing.

### Features

- Added an in-player lyrics timing selector for plain, line-synchronized, and word-synchronized lyrics, kept in sync with the shared display preference.
- Improved downloaded-track quality labels so saved originals and transcodes show their actual format and bitrate when available.

### Bug Fixes

- Fixed queue completion so repeat-track, automatic next-track navigation, and Sonic Autoplay continuation follow the shared finished-track policy without duplicate navigation.
- Fixed playback-source reporting when a provider stream falls back to a downloaded file, including the quality shown by native media controls and Stats for Nerds.
- Reduced active-playback CPU and battery use by limiting speculative audio prefetch work and isolating the high-frequency playback clock from structural application state.
- Reduced Now Playing frame work by localizing progress observation, limiting waveform overdraw, and replacing the hidden recomposing slider with exact tap, drag, and accessibility seek handling.
- Removed Android's unused notification permission prompt while retaining the foreground media-playback service behavior required by the operating system.

### System Settings

- Added the complete semantic version to Android, ZIP, MSI, EXE, DMG, DEB, and RPM release filenames so prerelease upgrades can be identified and installed correctly.
- Gave Windows installers monotonically increasing package versions based on the shared build code and preserved prerelease ordering for Linux packages.
- Added explicit Linux secure-credential runtime dependencies for DEB and RPM packages.
- Staged every platform's release outputs in a consistent artifact directory before GitHub release publication.

### Beta Notes and Known Limitations

- Feature development remains frozen for the 2.0 beta line. Only release blockers, regressions, acceptance coverage, diagnostics, packaging, documentation, and narrowly required compatibility fixes are accepted.
- Back up important playlists and settings before testing this beta.
- Android, macOS, Windows, and Linux are the supported beta targets. The iOS artifact remains an unsigned preview that testers must sign themselves; release signing, TestFlight, and physical-iPhone acceptance remain open before iOS can be treated as a supported RC target.
- Bandcamp's Subsonic beta currently serves collection audio as MP3 256 kbps and does not reliably apply playlist track reordering; Naviamp blocks unsupported reorder mutations.
- Windows and macOS packages are not yet distributed with trusted publisher signing, so their operating systems may display security warnings.

## v2.0.0-beta.1

This first beta begins the Naviamp 2.0 feature freeze. It combines the shared cross-platform product with the final discovery, playback-continuity, Home customization, media-detail, and Desktop keyboard work completed after Alpha 4.

### Features

- Added Sonic Autoplay replenishment for ordinary queues, so playback can continue after manually queued tracks when the active provider supports sonic similarity.
- Added album information to the shared album-detail page, with independent artist/album information visibility settings and lightweight provider-text formatting.
- Added Navibeat Mixes as a dedicated Home section while keeping generated plugin playlists out of the normal Playlists view.
- Added configurable Home section order and independent List, Grid, or Carousel layouts, plus dedicated collection pages and Desktop carousel controls.
- Added customizable Desktop global shortcuts for playback, volume, and bringing Naviamp forward, with focused-window Space always controlling Play/Pause outside text entry.
- Replaced the removed direct Musixmatch client with the documented, keyless LRCMUse API for plain, line-synchronized, and word-synchronized online lyrics.

### Bug Fixes

- Fixed Sonic Autoplay stopping at the end of manually assembled queues even when sonic similarity was available.
- Fixed artist popular-track radio so the first popular track starts the queue and the remaining popular tracks are interspersed without duplication.
- Added shared busy feedback for longer-running radio and collection actions.
- Fixed album and artist artwork expansion letterboxing, narrow artist-album grids, album-detail metadata duplication, artist navigation, and formatted information rendering.
- Fixed Stats for Nerds so the last playback request receives the same credential redaction as recent API calls.
- Fixed Home section ordering persistence and preserved the correct scroll position when opening and returning from dedicated section pages.
- Fixed Settings contrast and focused-window Space handling after navigating or interacting with other controls.

### System Settings

- Kept queue continuation, Home composition, media details, online-lyrics selection, keyboard command routing, settings persistence, and user-facing status policy in shared Core code.
- Extended the versioning script to accept an explicit prerelease SemVer while continuing to advance the cross-platform build number.
- Updated tag release-note extraction so Alpha, Beta, and Release Candidate limitations are included consistently.

### Beta Notes and Known Limitations

- Feature development is frozen for the 2.0 beta line. Only release blockers, regressions, acceptance coverage, diagnostics, packaging, documentation, and narrowly required compatibility fixes are accepted.
- Back up important playlists and settings before testing this beta.
- Android, macOS, Windows, and Linux are the supported beta targets. The iOS artifact remains an unsigned preview that testers must sign themselves; release signing, TestFlight, and physical-iPhone acceptance remain open before iOS can be treated as a supported RC target.
- Windows, Linux, multi-provider edge cases, Android download/offline interactions, accessibility, migration, and the final performance matrix still require stabilization acceptance before RC1.
- Windows and macOS packages are not yet distributed with trusted publisher signing, so their operating systems may display security warnings.
- LRCMUse aggregates results from upstream lyric sources. Availability, attribution, and lyric rights remain source-dependent; Naviamp does not claim ownership of returned lyrics.

## v2.0.0-alpha.4

This alpha expands Naviamp beyond Navidrome with shared Subsonic, Jellyfin, and Bandcamp connections across desktop, Android, and iOS.

### Features

- Added an explicit provider selector for Navidrome, generic Subsonic/OpenSubsonic, Jellyfin, and Bandcamp, including editable saved-provider types and provider-specific connection guidance.
- Added native Jellyfin authentication, music-library selection, browsing, search, direct and transcoded playback, instant mixes, favorites, recently played reporting, lyrics, playlists, downloads, and offline playback.
- Added generic Subsonic/OpenSubsonic capability negotiation while preserving Navidrome-only behavior behind its provider profile.
- Added Bandcamp collection access through its Subsonic beta, including automatic server-address entry, collection-folder selection, search, playback, downloads, and supported playlist operations.
- Added shared multi-provider session routing and source-scoped restoration so saved connections, queues, artwork, downloads, and offline playback resolve against the correct provider.

### Bug Fixes

- Fixed Jellyfin transcoded playback, waveform generation, scrubbing, authenticated downloads, media-quality presentation, and downloaded-file fallback.
- Fixed queue-to-playlist saves so every queued track is included and playlist updates always leave the saving state.
- Prevented unsupported Bandcamp playlist reordering from sending unreliable mutations, and reduced the explanation to one visible message.
- Reset connection-page scrolling when opening a new provider and made provider connection failures remain prominent and actionable.
- Fixed Android system Back handling so playlist, Now Playing, and nested Settings navigation stays inside Naviamp instead of returning to another application.
- Fixed offline cold restoration when the saved provider is not the first configured source, including downloaded artwork and playback without a reachable server.
- Preserved playlist-dialog input state across responsive layout changes.

### System Settings

- Added a dedicated shared Jellyfin provider module and kept provider protocol behavior in common code for all three hosts.
- Changed the Subsonic request client name to `Naviamp` while retaining versioned user-agent diagnostics.
- Added shared provider, routing, authentication, playlist, download, artwork, playback, restoration, and system-Back regression coverage.

### Alpha Notes and Known Limitations

- Back up important playlists and settings before testing this alpha release.
- Bandcamp's current beta serves collection audio as MP3 256 kbps and does not reliably apply playlist track reordering; Naviamp blocks reorder mutations for that provider.
- Provider features are shown only where the current capability profile supports them. Jellyfin does not expose Navidrome smart playlists or sonic-analysis features, and its favorite state is separate from Naviamp's star/rating action.
- Generic Subsonic compatibility still needs broader testing against additional non-Navidrome server implementations and legacy authentication configurations.
- Windows, Linux, physical-iPhone, large-library, and long-running multi-provider acceptance remain limited; continuing provider compatibility work is tracked in [GitHub issue #37](https://github.com/goosepod/naviamp/issues/37).
- Windows and macOS builds are not yet distributed with trusted publisher signing, so their operating systems may display security warnings.
- The iOS IPA is unsigned and requires testers to sign it with their own Apple identity before sideloading.

## v2.0.0-alpha.3

This alpha adds word-by-word lyrics and gives users independent control over the lyric timing Naviamp downloads and displays.

### Features

- Added word-by-word karaoke lyrics with progressive active-word highlighting, synchronized line fallback, manual offsets, seeking, and cached offline reuse.
- Added separate download and display timing preferences for plain, line-synced, and word-synced lyrics.
- Added a Text, Lines, and Words selector directly on the lyrics screen, including selected, available, and unavailable states for the current track.
- Added timing-aware online lyric lookup and caching that preserves richer results while allowing a less detailed display mode.

### Bug Fixes

- Made connection failures automatically scroll into view and display in a prominent error card instead of appearing as easy-to-miss status text.
- Prevented display-timing choices from discarding richer cached lyric timing when switching between plain, line-synced, and word-synced views.
- Kept the Settings layout readable when long selected values are shown on narrow screens.

### System Settings

- Extended the shared lyric sidecar cache and settings schema with backward-compatible timing metadata and display preferences.
- Added shared tests for lyric timing selection, cache projection, persistence, seeking behavior, and connection-error state propagation.

### Alpha Notes and Known Limitations

- Back up important playlists and settings before testing this alpha release.
- Word-by-word availability depends on the selected provider and the timing data available for each track.
- Online lyric services may rely on unofficial endpoints that can change or become unavailable without notice; server, embedded, cached, and alternate online fallbacks remain available.
- Windows and macOS builds are not yet distributed with trusted publisher signing, so their operating systems may display security warnings.
- The iOS IPA is unsigned and requires testers to sign it with their own Apple identity before sideloading.
- Windows, Linux, and physical-iPhone release testing remains limited.

## v2.0.0-alpha.2

This alpha focuses on tightening Naviamp's native audio packaging and correcting mobile settings capability presentation.

### Features

- Added BASS, decoder, OpenSSL, and Naviamp licensing notices to the shared About screen and source distribution.

### Bug Fixes

- Hidden the software volume-bar setting on Android and iOS, where Naviamp intentionally uses system volume controls instead of an in-app volume bar.
- Removed unused BASS FX and BASSloud components while retaining Core BASS equalization and ReplayGain behavior.
- Removed the BASS_TTA decoder because its LGPL terms are incompatible with Naviamp's current static iOS packaging.
- Aligned Android, Desktop, and iOS BASS decoder inventories and diagnostics so packaged components match the plugins each host actually registers.

### System Settings

- Added a GPLv3 section 7 linking exception for BASS and expanded the repository's third-party licensing disclosures.
- Updated the vendored BASSWEBM, BASS_SSL, and BASSOPUS libraries from verified upstream packages.
- Added build-time package checks that reject missing or unexpected native BASS components across supported platforms.

### Alpha Notes and Known Limitations

- Back up important playlists and settings before testing this alpha release.
- Windows and macOS builds are not yet distributed with trusted publisher signing, so their operating systems may display security warnings.
- The iOS IPA is unsigned and requires testers to sign it with their own Apple identity before sideloading.
- Android Auto remains available for testing; report any first-track advancement or reconnection problems with the surrounding playback details.
- Windows, Linux, and physical-iPhone release testing remains limited.

## v2.0.0-alpha.1

Naviamp 2.0 is a major cross-platform rebuild. Android, macOS, Windows, Linux, and iOS now share the same application core, interface, playback behavior, provider integration, storage model, and settings wherever the operating systems allow it.

This is the first public alpha. It is intended for testing and may still contain platform-specific bugs or incomplete packaging.

### Features

- Added the first Naviamp application for iPhone and iPad, including streaming, downloaded and offline playback, background audio, Control Center integration, secure credential storage, settings synchronization, lyrics, waveforms, and visualizers.
- Unified Android, Desktop, and iOS around one shared application core and interface, keeping browsing, search, playlists, downloads, settings, provider behavior, and playback policy consistent across platforms.
- Added native BASS playback across Android, Desktop, and iOS with shared gapless, crossfade, ReplayGain, sample-rate conversion, and sample-rate matching behavior.
- Added the final Naviamp 2.0 icon across the applications, installers, notifications, About screen, repository, and website.
- Added downloadable unsigned iOS builds for advanced users who can sign and sideload applications with their own Apple identity.
- Added automatic detection and safe migration support for Navidrome's upcoming canonical identifier transition using the announced `topSongsByArtistId` OpenSubsonic extension.
- Added shared Metal visualizers on iOS and macOS with safe fallbacks when native rendering is unavailable.
- Added playback sample-rate and effective downloaded-quality information to diagnostics.
- Added support for embedded Opus metadata.
- Retained Android Auto browsing, search, queue, and playback integration through the new shared application architecture.

### Bug Fixes

- Significantly reduced Android background playback CPU, network, and battery usage by bounding rolling playback prefetch and sidecar work.
- Improved queue restoration and playback-session persistence across application restarts and host lifecycle changes.
- Applied transition, fade, and sample-rate setting changes to active queues more reliably.
- Prevented stale prepared tracks from surviving queue, transition, or playback-source changes.
- Isolated playback and persisted state when switching between configured servers.
- Fixed downloaded playback, storage-location selection, converted-download tracking, and server-versus-downloaded fallback behavior.
- Improved playlist, favorite, and Smart Playlist keep-downloaded reconciliation, watched download jobs, and playlist download selection.
- Preserved Android MediaSession and notification state across track transitions.
- Hardened cache and download cleanup so Naviamp deletes only files it owns and preserves unrelated files when clearing storage or changing locations.
- Fixed Navidrome snapshot identifier collisions while preserving existing downloaded audio and durable media ownership.
- Improved rotated native-token recovery and targeted Smart Playlist reauthentication.
- Improved visualizer resource disposal, shared waveform analysis, cover-art fallback behavior, artist biography scrolling, and similar-artist resolution.

### System Settings

- Release automation can produce an Android APK and Google Play AAB, a macOS application and DMG, Windows standalone packages and installers, Linux standalone packages plus DEB and RPM installers, and an unsigned iOS IPA.
- Android credentials remain protected by Android Keystore, iOS credentials use Apple Keychain, and Desktop credentials use macOS Keychain, Windows DPAPI, or Linux Secret Service.
- Navidrome identifier migration is versioned and atomic across saved queues, downloads, playback history, artwork ownership, and other stored media references. Existing downloaded files remain in place.
- Native cache and download deletion now requires a matching database ownership record, an approved Naviamp storage location, and a verified regular file before ownership is removed.

### Alpha Notes and Known Limitations

- Back up important playlists and settings before testing this alpha release.
- Windows and macOS builds are not yet distributed with trusted publisher signing, so their operating systems may display security warnings.
- The iOS IPA is unsigned and cannot be installed directly. Testers must sign it using their own Apple identity and sideloading workflow.
- TestFlight distribution is not available yet.
- iOS has primarily been tested in Apple's Simulator; physical-device behavior still needs broader testing.
- Android Auto is included for testing, but its final physical-vehicle acceptance pass is still pending.
- CarPlay is not included in this release.
- Windows and Linux still need final real-device packaging and playback smoke tests.
- Linux secure credential storage requires `secret-tool` and an available Secret Service implementation such as GNOME Keyring or KDE Wallet.
- Additional performance and long-running playback testing is still underway across all platforms.

## v1.5.0

### Features

- Added customizable app backgrounds with the default Aurora gradient in light or dark emphasis, an adjustable Album Blur treatment, and a user-selected Single Color.
- Added structured multi-artist credits with separate artist-page navigation from Now Playing and shared track rows on desktop and Android, including exact-name fallback for legacy combined Navidrome credits.
- Expanded Library Radio to queue Navidrome's full bounded 500-song random set while preserving Radio DJ tuning across the returned tracks.
- Changed artist-page header playback to Play and Shuffle the full catalog in its displayed album order while keeping Popular Tracks playback in its own section.

### Bug Fixes

- Refined compact Now Playing spacing, moved volume below the transport controls, and hid volume at the minimum desktop height so the remaining controls stay comfortably separated.
- Made single- and multi-artist lines use consistent spacing and the configured artist-name marquee behavior.
- Prevented Aurora backgrounds and cover art from flashing through empty fallback states between tracks by retaining the current visuals until preloaded replacements are ready.
- Prevented first-track waveforms from being lost when startup navigation cancels the original shared analysis request.

## v1.4.0

### Features

- Added Now Playing queue polish with track durations and a denser desktop side-panel layout.
- Added desktop hover tooltips for icon-only controls with a Settings > Experience toggle.
- Moved playback reporting to the OpenSubsonic `reportPlayback` flow and let the server own scrobble timing.
- Added playback state heartbeats and final stopped reports so Navidrome can update Now Playing and scrobble completed plays.
- Added Android parity for playback-report transitions across regular playback and service-owned playback.

### Bug Fixes

- Fixed desktop and Android playback transitions so a final stopped report is sent before moving to another track.
- Removed the legacy `scrobble.view` reporting path and obsolete client-side played/scrobble timing setting.

## v1.3.0

### Features

- Added release-aware artist discographies with album, EP, single, live, compilation, remix, and soundtrack sections plus explicit-content indicators.
- Added configurable album list or artwork-grid layouts, release-type grouping, and sorting by year or title across desktop and Android.
- Moved connected catalog browsing to shared paged Navidrome APIs while preserving fast artist search and A-Z navigation with a lightweight local index.
- Added visible download jobs with progress, cancellation, retry, completed-file quality details, and configurable download swipe actions.
- Added configurable download and audio-cache locations, including Android storage selection for devices with SD cards.
- Added keep-downloaded playlists, Smart Playlists, and favorites with automatic missing-track reconciliation.
- Added a playback preference to choose downloaded files first or prefer the server with downloaded-file fallback.

### Bug Fixes

- Fixed download transcoding so selected codec and bitrate settings are honored and accurately displayed.
- Fixed completed download activity, downloaded-file size totals, album artwork, refresh behavior, and externally removed-file detection.
- Fixed waveform generation that could remain unfinished for an entire track.
- Fixed Android storage-location crashes and missing keep-downloaded tables in databases created by development builds.
- Fixed the Sonic track overflow menu crash and restored transparent bottom navigation backgrounds.
- Standardized page headings, action alignment, search-field spacing, and compact search styling across desktop and Android.

### System Settings

- Replaced the mirrored album and track catalog with bounded cross-platform paging and retained only local data with durable offline value.
- Added a database migration that clears legacy catalog mirrors and oversized artwork blobs, then reclaims freed SQLite pages.
- Bounded persistent artwork caching to appropriately sized 512 px browsing images and 1024 px Now Playing images.
- Added cross-platform coverage for paging, release sections, download jobs, keep-downloaded policies, playback source selection, migrations, and settings persistence.

## v1.2.0

### Features

- Added dedicated standard playlist editing with drag reordering, track removal, undo, save and cancel controls, and configurable editing-only swipe actions.
- Added Smart Playlist editing with single- and multi-library targeting, preserved rule grouping, and refreshed results after updates.
- Made album, artist, and playlist action rows adapt to the available width while keeping additional actions in an overflow menu.

### Bug Fixes

- Fixed expired Navidrome authentication while creating or updating Smart Playlists by refreshing rotated native tokens and retrying after reauthentication.
- Prevented automatic track changes and restored playback sessions from opening Now Playing or interrupting in-progress Smart Playlist edits.
- Fixed playlist detail layouts, compact-screen scrolling, drag auto-scrolling, dragged-item layering, action contrast, and Smart Playlist-specific controls.
- Fixed incomplete waveform analysis and invalid cached waveforms that produced sparse or misleading progress displays.
- Fixed Android notification artwork updates occurring from a background thread.
- Fixed Library navigation behaving like artist-detail Back after browsing through Similar Artists.

### System Settings

- Upgraded Compose Material 3 to 1.9.0 through the shared version catalog and validated Android API 36 compatibility.
- Added automated coverage for playlist editing, Smart Playlist library scoping and authentication, waveform validation, responsive action rows, and settings persistence.

## v1.1.1

### Features

- Added Android Auto voice search for library tracks, albums, and artists.

### Bug Fixes

- Fixed Android Auto crossfades, gapless transitions, and tracks restarting after prepared playback transitions.
- Made Android Auto manual skips start promptly and prevented stale browse or search results from replacing newer selections.
- Fixed queue removals and reordering so an obsolete prepared track cannot play on Android or desktop.
- Protected saved Android credentials with Keystore-backed encryption and excluded credential-bearing data from backup and device transfer.
- Restricted exported Android playback commands to trusted Naviamp controls while preserving Android Auto and notification controls.

### System Settings

- Added automated coverage for prepared-next invalidation, Android Auto selection cancellation, playback-command authorization, credential protection, and backup rules.
- Replaced the unbounded Android playback wake lock with a renewable bounded lease and cleaned up obsolete Android SDK checks.

## v1.1.0

### Features

- Added configurable left and right swipe actions for Library, Queue, Related, and Sonic track lists across desktop and Android.
- Added a visible Play Next priority queue that preserves insertion order ahead of the regular queue and remains stable while shuffling.
- Added pull-to-refresh and an overflow Refresh action to Home.
- Improved album and artist detail actions for narrow and wide layouts.

### Bug Fixes

- Fixed duplicate queue occurrences causing Play Next loops and duplicate-row crashes on Android.
- Fixed restored Android queues and waveforms so they work before playback is resumed or skipped.
- Fixed incomplete or stale waveform data and improved waveform contrast across player backgrounds.
- Fixed seeking backward while a desktop crossfade is active.
- Improved Now Playing gradients so light and secondary album-art colors remain visible.
- Fixed Popular Tracks swipe behavior and track metadata navigation.

### System Settings

- Added automated coverage for swipe gestures, queue occurrences, player colors, waveform validation, and Android playback-session restoration.
- Updated release automation to publish only Features and Bug Fixes while retaining deployment and infrastructure changes in this changelog.

## v1.0.0

- First full public release of Naviamp.
- Presents Naviamp as a polished music player for Navidrome and OpenSubsonic-compatible servers across desktop and Android.
- Highlights Sonic Analysis, Smart Playlists, internet radio, lyrics, waveforms, visualizers, and customizable Now Playing behavior.
- Cleans up the public repository for open-source use with a focused README, contributing guide, code of conduct, security policy, issue templates, and GPLv3 licensing.
- Moves internal planning notes out of the tracked repository while keeping user-facing project information in top-level files.

## v0.19.0

- Added Now Playing display customization for album year, bitrate info, volume bar, and long title, artist, and album scrolling.
- Added opt-in Start Playing on Start behavior to resume playback automatically from the previous session.
- Added configurable audio output quality with Sample Rate Converter and Sample Rate Matching settings.
- Added strict sample-rate and crossfade safety prompts so incompatible playback settings are handled explicitly.
- Improved waveform rendering dynamics and added a scroll affordance to the Add to Playlist dialog.

## v0.18.0

- Added first-pass update checking on startup and every 24 hours, with a default-on Experience setting and a prompt linking to the newest GitHub release.
- Reworked Back To, Up Next, and Sonic queue menus to replace Track Details with Go to Artist and Go to Album, and made the Now Playing album name open album details.
- Added click/tap-to-enlarge artist images and album artwork on detail pages while preserving each source image's original aspect ratio.
- Refined compact Now Playing layouts with stable small typography, tighter spacing, and vertically balanced favorites, rating, bitrate, and volume controls.
- Fixed Settings scrolling in small windows and moved portable Windows SQLite data to writable local app storage with migration from the previous roaming path.

## v0.17.0

- Added audio output device selection for desktop playback.
- Improved artist and popular-track behavior across shared app surfaces.
- Continued Android and desktop parity work for shared playback, provider, and settings behavior.
