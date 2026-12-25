<p align="center">
  <img src="readme-assets/naviamp-icon.png" alt="Naviamp icon" width="144">
</p>

# Naviamp

Naviamp is a modern music player for the libraries you already own and the services you already
use. Connect Aurral, Navidrome, another Subsonic/OpenSubsonic server, Jellyfin, or your Bandcamp collection,
then browse, discover, queue, download, and play from one polished app on desktop, Android, and iOS.

Your music stays with the server you choose. Naviamp brings the player.

Naviamp is an independent third-party client and is not affiliated with or endorsed by the
Navidrome project.

## Get Naviamp

Download for macOS from the [Mac App Store](https://apps.apple.com/app/naviamp-music-player/id6821135881?platform=mac)
or for Windows from the [Microsoft Store](https://apps.microsoft.com/detail/9PCFJ644LXLL).

Find the latest standalone downloads and release notes on [GitHub Releases](https://github.com/goosepod/naviamp/releases/latest).

Beta builds are available through TestFlight for [macOS](https://testflight.apple.com/join/vZ48sYNh) and
[iOS](https://testflight.apple.com/join/efbB6TFd).

[Join us on Discord](https://discord.gg/7dd9954VGd) to chat with the Naviamp community, ask questions,
and share feedback.

### Linux Flatpak

Install the official Linux x86_64 Flatpak from Naviamp's signed GitHub Pages repository.
The signed package contains v2.14.0, including Java, and runs on X11 or XWayland.
Existing Flatpak installations can update through the same signed remote.
[Bundles, checksums and release information](https://github.com/goosepod/naviamp-flatpak/releases)
are hosted on GitHub Releases. A Flathub listing is not required; Flathub supplies the
Freedesktop runtime. Linux DEB, RPM, and portable ZIP downloads remain on
[GitHub Releases](https://github.com/goosepod/naviamp/releases/latest).

1. [Set up Flatpak for your Linux distribution](https://flatpak.org/setup/).
2. Open the [Naviamp installer](https://goosepod.com/naviamp-flatpak/Naviamp.flatpakref) in a
   Flatpak-capable software center, or run:

   ```sh
   flatpak install --user --from https://goosepod.com/naviamp-flatpak/Naviamp.flatpakref
   ```

3. Launch Naviamp from your application menu, or run:

   ```sh
   flatpak run io.github.goosepod.Naviamp
   ```

The installer configures the app's update remote. To update a per-user installation:

```sh
flatpak update --user io.github.goosepod.Naviamp
```

Close and reopen Naviamp after updating. Automatic update scheduling depends on your software
center's Flatpak support and settings. To uninstall the app:

```sh
flatpak uninstall --user io.github.goosepod.Naviamp
```

The Flatpak keeps its settings and database separately from DEB/RPM/ZIP installations. To migrate,
export and import shared settings deliberately, reconnect your servers, and choose accessible download
storage. Existing data is not silently moved or deleted. Native Wayland and other architectures
are not currently advertised. See the [distribution notes](https://github.com/goosepod/naviamp-flatpak/releases)
for tested environments and remaining compatibility checks.

### Android via F-Droid

Naviamp maintains its own F-Droid repository for stable Android releases. Add it once to find
Naviamp in F-Droid and receive updates to the same signed APK published on GitHub.

1. Install [F-Droid](https://f-droid.org/) on your Android device.
2. Open [Add Naviamp to F-Droid](https://fdroid.link/#https://goosepod.com/naviamp-fdroid/fdroid/repo?fingerprint=4E3F4070EEE242DCD772EB6B3EF7A8EB68B32AFE80579CBDF9C7C682F1C7D4C6) on that device and confirm **Add repository**. On a computer, open the [repository page](https://goosepod.com/naviamp-fdroid/fdroid/repo/) and scan its QR code with your phone.
3. Search for **Naviamp** in F-Droid and choose **Install**. If you already have an older stable
   GitHub APK installed, choose **Update** to keep your settings and downloads.

F-Droid picks up new stable releases when it refreshes the repository. To check sooner, open
the Naviamp repository in F-Droid and tap **Check for updates**.

### Android Auto with F-Droid or a direct APK

If Naviamp is missing from the car’s app launcher after an F-Droid or GitHub APK install,
follow these steps while parked. If you installed Naviamp from Google Play, skip to step 4.

1. On your phone, search **Settings** for **Android Auto** and open it.
2. Scroll down, tap **Version**, then tap **Version and permission info** 10 times. Tap **OK**.
3. Open **⋮ → Developer settings** and enable **Unknown sources**. This allows other compatible
   apps from outside Android Auto’s trusted stores too.
4. Back in Android Auto settings, open **Customize launcher** and check **Naviamp**.
5. Reconnect your phone and open the car’s Android Auto app launcher. You should see Naviamp
   even with playback stopped.

See [Android Auto setup and troubleshooting](docs/android-distribution.md#android-auto) for details.

### Android Alpha on Google Play

Naviamp is available through a closed Android Alpha on Google Play. To join:

1. Join the [Naviamp testers Google Group](https://groups.google.com/g/naviamp-testers).
2. Open the [Android Alpha opt-in page](https://play.google.com/apps/testing/app.naviamp.android)
   and select **Become a tester**.
3. Install [Naviamp from Google Play](https://play.google.com/store/apps/details?id=app.naviamp.android).

Use the **same Google account** for the Google Group, tester enrollment, and Play Store. If you
already belong to the group, start at step 2: group membership alone does not enroll you in the
Play test. If the opt-in page says **You are a tester**, continue to installation. If access is
unavailable, check that you joined the group with the account you are using for Google Play.

Please use the app, stay opted in for at least 14 consecutive days, and share feedback on
[Discord](https://discord.gg/7dd9954VGd). Include your device model, Android version, and steps to
reproduce any problem; keep server credentials private.

If you already have a newer sideloaded build, Google Play's older Alpha will not replace it.
Ask on Discord before uninstalling: uninstalling erases local app data.

<p align="center">
  <img src="readme-assets/screenshots/desktop-now-playing-queue.png" alt="Naviamp desktop Now Playing screen and queue" width="780">
</p>

## The big hitters

- **A real library experience.** Browse albums, artists, tracks, genres, favorites, recently added
  and recently played music, random picks, and every credited artist on a track.
- **Powerful discovery.** Build Artist, Album, and Genre mixes; use Sonic Mix and Sonic Path; start
  track radio; explore related music; and let sonic autoplay keep the queue moving when the server
  supports similarity data. Aurral, connected directly or as a companion to your music server, adds
  recommended and trending artists, samples, library requests, and artist monitoring when your
  account permits it.
- **Playlists that go further.** Create and edit regular playlists, add music from throughout the
  app, save generated queues, and build, duplicate, and refine reusable smart playlists on compatible
  servers.
- **A full Now Playing experience.** Manage Back To, Up Next, and related queues alongside waveform
  seeking, favorites, ratings, lyrics, repeat, shuffle, volume, a sleep timer with optional fade-out,
  Undo for queue changes, and detailed audio metadata.
- **Immersive artist pages.** Optionally open artists with a large full-bleed backdrop and the
  artist's logo in place of the name, on phones, desktop, and Android TV. Artwork comes from your
  server when available. Builds with a fanart.tv project key can also fetch missing artwork from fanart.tv.
- **Internet radio.** Browse, create, edit, and play internet radio stations next to the rest of your
  music, with Stream Details, plus live song information and artwork when supplied by the stream.
- **Downloads and offline listening.** Keep music on the device, choose storage and cache behavior,
  browse and play downloaded playlists without a connection, and start straight into offline
  listening when the device has no network or Offline Mode is on; Naviamp reconnects when the network
  returns.
- **Serious playback controls.** ReplayGain, gapless playback, crossfade, sample-rate matching,
  configurable resampling quality, album playback defaults, album and playlist playback profiles,
  separate prefetch depths for Wi-Fi and mobile data, and native BASS playback are built in.
  Android pauses playback when an audio output disconnects. You can opt to resume when any
  supported external audio device connects within 30 minutes.
- **Make it yours.** Album-art colors, a choice of fonts and text sizes, Aurora gradients, blur and solid-color treatments, compact
  layouts, configurable metadata, waveforms, and a large collection of reactive desktop
  visualizers are all available.
- **Certificate-protected connections.** Import client identities and private server authorities for
  authenticated browsing, artwork and playback on all supported platforms.
- **One app across devices.** Naviamp targets macOS, Windows, Linux, Android, and iOS with shared
  product behavior, secure credential storage, and settings sync. Android Auto, Android TV, and
  Apple CarPlay (beta) are supported, and Apple TV (beta) can be built from source. Naviamp Connect
  (beta) links Android, Android TV, and desktop devices with a code or QR code, signs a new device
  in with your accounts and settings, and lets you play or continue on any of your devices.

## Supported music services

| Service | What Naviamp brings |
| --- | --- |
| **Aurral** | Requires Aurral 3.x (Aurral 2.x servers are no longer supported). Connect directly, or enable an Aurral companion in another music server’s connection settings. Discovery, samples, requests and artist monitoring use Aurral; the primary server keeps its library and playback. Availability depends on server capabilities and account permissions. |
| **Navidrome** | The fullest experience, including native authentication, smart playlists, ratings, favorites, rich OpenSubsonic features, and sonic discovery when enabled on the server. |
| **Subsonic and OpenSubsonic** | Connect compatible self-hosted servers through the standard protocol. Naviamp detects advertised capabilities and shows only the features the server can provide. |
| **Jellyfin** | Connect directly to Jellyfin music libraries for browsing, search, playback, downloads, playlists, lyrics, and favorites. |
| **Bandcamp** | Play and download your collection through Bandcamp's Subsonic beta using credentials generated in Fan Settings. Playlist support follows the capabilities of the beta service. |

Provider capabilities differ. Naviamp gracefully hides or falls back from server-specific features
instead of leaving non-working controls on screen. Sonic features require a server that advertises
compatible similarity support, and smart-playlist editing remains provider-specific.

## Playback format support

Naviamp plays the common formats below directly with BASS or the operating system's native codecs.
`Compatibility` means Naviamp ships a decoder for that platform, but the format is not yet part of
the fully tested cross-platform release contract. A dash means Naviamp does not currently promise
that format on that platform; a Navidrome server may still make it playable by transcoding it to a
supported format.

| Audio format or stream | Android | macOS | Windows | Linux | iOS |
| --- | :---: | :---: | :---: | :---: | :---: |
| MP3, MP2, and MP1 | Yes | Yes | Yes | Yes | Yes |
| Ogg Vorbis | Yes | Yes | Yes | Yes | Yes |
| WAV | Yes | Yes | Yes | Yes | Yes |
| AIFF | Yes | Yes | Yes | Yes | Yes |
| FLAC and Ogg FLAC | Yes | Yes | Yes | Yes | Yes |
| Opus | Yes | Yes | Yes | Yes | Yes |
| AAC and AAC in M4A/MP4 | Yes | Yes (system codec) | Yes | Yes | Yes (system codec) |
| ALAC in M4A/MP4 | Yes | Yes (system codec) | Yes | Yes | Yes (system codec) |
| Monkey's Audio (`.ape`) | Compatibility | Compatibility | Compatibility | Compatibility | Compatibility |
| DSD (`.dsf`, `.dff`) | Compatibility | Compatibility | Compatibility | Compatibility | Compatibility |
| Musepack (`.mpc`) | Compatibility | Compatibility | Compatibility | Compatibility | Compatibility |
| WebM and Matroska audio | Compatibility | Compatibility | Compatibility | Compatibility | Compatibility |
| WavPack (`.wv`) | Compatibility | Compatibility | — | Compatibility | Compatibility |
| AC-3 (`.ac3`) | Compatibility | — | — | Compatibility | — |
| HLS streams and playlists | Compatibility | Compatibility | Compatibility | Compatibility | Compatibility |
| MIDI, Speex, and WMA | — | — | — | — | — |

Format support describes direct Naviamp playback, including downloaded originals. Transcoded
streams and downloads use the format produced by the server. MIDI is not advertised even where a
decoder is packaged because Naviamp does not ship the soundfont required for reliable playback.

Apple TV (beta) builds from source include only BASS, BASSFLAC, and BASSOPUS, so formats that need
other add-ons are not available there, and gapless playback, crossfade, and multichannel downmixing
are unavailable. See [Apple TV (tvOS)](docs/tvos.md).

## Naviamp and Navidrome feature support

Most app behavior is shared across every release platform. Server-backed features depend on the
connected account's permissions and on the capabilities the server advertises; Naviamp removes
controls that the active server cannot fulfill.

| Capability | Naviamp support | Navidrome or server requirement |
| --- | --- | --- |
| Aurral recommendations, catalog search, samples, requests, and artist monitoring | Aurral connection or companion | Aurral 3.x, server capabilities, and account permissions; requests are distinct from playable library media |
| Browse and search artists, albums, tracks, genres, favorites, recent music, and random picks | Yes | Standard Subsonic/OpenSubsonic library APIs |
| Browse every credited artist and follow artist links from a track | Yes | Rich artist-credit metadata when supplied by the server |
| Select and combine music libraries | Yes | Multiple music folders exposed by the server |
| Create, rename, reorder, edit, and delete regular playlists | Yes | Playlist write permission |
| Save the current queue or a generated mix as a playlist | Yes | Playlist write permission |
| Create and edit native smart playlists | Navidrome enhancement | Navidrome native API; includes nested rules, multiple sorts, limits, NSP JSON import, and preview against the synced library |
| Stream original-quality audio | Yes | A directly supported source format, or server transcoding |
| Stream at a selected transcoded quality | Yes | Server transcoding support |
| Download originals or transcoded copies for offline listening | Yes | Download or stream permission; servers that turn off downloads can still save authorized streams; transcoded downloads require server support |
| Favorite tracks, albums, and artists | Yes | Server favorite/star APIs |
| Rate tracks from one to five stars | Yes | Server rating support |
| Display plain, time-synced, and enhanced lyrics | Server-dependent | Legacy lyrics or the OpenSubsonic `songLyrics` extension; enhanced lyrics use version 2 |
| Build artist, album, genre, and track radio queues | Yes | Generated-radio endpoints |
| Sonic Mix, Sonic Path, related tracks, and sonic autoplay | Navidrome enhancement | Server advertises the OpenSubsonic `sonicSimilarity` extension and has similarity data |
| Report plays and update listening history | Yes | Scrobbling support; falls back to the standard Subsonic endpoint |
| Report precise playback position and completion | Navidrome enhancement | OpenSubsonic `playbackReport` extension |
| Resume a transcoded stream from a server-side offset | Navidrome enhancement | OpenSubsonic `transcodeOffset` extension |
| Browse, create, edit, delete, and play internet radio stations | Yes | Internet-radio station APIs for saved stations |
| Internet-radio Stream Details, live metadata and artwork | Yes | Metadata and supported image URLs supplied by the stream; known station logos and other artwork fallbacks apply |
| Authenticate with a renewable native session token | Navidrome enhancement | Navidrome native authentication; standard token-and-salt authentication remains available |
| Gapless playback, crossfade, ReplayGain, equalizer, sample-rate matching, and downmixing | Yes | Performed locally by Naviamp's BASS playback engine |
| Waveform seeking, audio metadata, lyrics timing, and visualizers | Yes | Performed locally; metadata and lyrics depend on the source |
| Android Auto | Android only | Compatible car or head unit. [Setup for F-Droid and direct APKs](#android-auto-with-f-droid-or-a-direct-apk) |
| Apple CarPlay | iPhone only (beta) | iPhone app and a CarPlay-capable vehicle or head unit; search requires a supported iOS version |
| Naviamp Connect: connect by code or QR code, sign in another device with your accounts and settings, see which devices are available, and Play on or Continue on a device | Android, Android TV, and desktop (beta); not iOS | Devices on the same network or reachable by address; each playback device must reach the music server. QR scanning needs a camera on Android. No relay or Naviamp account |
| Podcasts, server chat, public shares, and jukebox control | Not currently supported | — |

## Screenshots

<table>
  <tr>
    <td><img src="readme-assets/screenshots/compact-now-playing.png" alt="Compact Now Playing screen" width="250"></td>
    <td><img src="readme-assets/screenshots/mobile-queue.png" alt="Now Playing queue on a narrow layout" width="250"></td>
    <td><img src="readme-assets/screenshots/mix-builders.png" alt="Artist, album, genre, Sonic Path, and Sonic Mix builders" width="250"></td>
  </tr>
  <tr>
    <td><img src="readme-assets/screenshots/playlists.png" alt="Playlist library" width="250"></td>
    <td><img src="readme-assets/screenshots/library-artists.png" alt="Artist library with alphabetical navigation" width="250"></td>
    <td><img src="readme-assets/screenshots/search.png" alt="Library search results" width="250"></td>
  </tr>
  <tr>
    <td><img src="readme-assets/screenshots/internet-radio.png" alt="Internet radio stations" width="250"></td>
    <td><img src="readme-assets/screenshots/offline-downloads.png" alt="Downloads and offline dashboard" width="250"></td>
    <td><img src="readme-assets/screenshots/settings.png" alt="Naviamp settings" width="250"></td>
  </tr>
</table>

## Discovery and playlists

Naviamp can turn a large library into a listening session without making you manually assemble
every queue. Artist, Album, and Genre Mix work broadly; servers with sonic similarity support also
unlock Sonic Mix, Sonic Path, related tracks, track radio, and sonic autoplay. Generated results can
be edited in the queue or saved as a normal playlist.

Genre Mix can organize the genre tags found on your server into a library-specific MusicBrainz
hierarchy. Expand a broad genre to browse its subgenres, or select the parent to include every
matching descendant in one mix. Tags that do not map cleanly stay visible, and smaller or sparsely
matched libraries retain the complete flat browser.

Regular playlist workflows live wherever you are browsing: add tracks, albums, artists, search
results, downloads, and generated mixes; create a playlist without leaving the picker; reorder and
remove tracks; or start a playlist in order or shuffled. Compatible servers can also expose smart
playlists whose rules keep the contents fresh over time. Navidrome smart playlists include
genre-aware suggestions and can preview supported rules against the synced library before saving.

## Playback and presentation

Naviamp uses the BASS audio engine and combines its playback controls with a flexible shared UI:

- Back To, Up Next, and Related queue views with queue editing.
- Waveform seeking, synced and unsynced lyrics, favorite and rating actions, and clickable artist
  credits.
- ReplayGain, gapless playback, crossfade, sample-rate matching, and resampler quality controls.
- Album playback defaults, plus per-album and per-playlist profiles for transition and ReplayGain
  overrides.
- Configurable artwork, colors, gradients, blur, metadata, long-text behavior, and compact layouts.
- Desktop visualizers ranging from reactive bars and fluid gradients to particles, terrain, tunnels,
  vinyl grooves, and album art.
- Internet-radio playback, live artwork and metadata, and Stream Details with available station, broadcast, and audio information.
- Download, cache, and offline controls for listening away from the server.

## Platforms and downloads

Naviamp is available for macOS, Windows, Linux, and Android. Try the iPhone/iPad beta through
[TestFlight](https://testflight.apple.com/join/efbB6TFd). An unsigned arm64 IPA is also available for
users who can provide their own signing. Apple CarPlay (beta) is part of the iPhone app and shares
its playback session. Android TV and Google TV use the same Android package. Naviamp Connect (beta)
runs on Android, Android TV, and desktop; it is not included in the iPhone/iPad app.

Apple TV (beta) is available only by building from source; no Apple TV download is published. See
[Apple TV (tvOS)](docs/tvos.md). CarPlay and Apple TV have not been verified on physical CarPlay or
Apple TV hardware.

For stable Android releases and updates, see [Android via F-Droid](#android-via-f-droid).
If you use Android Auto, see [setup for F-Droid and direct APKs](#android-auto-with-f-droid-or-a-direct-apk).

Get Naviamp for macOS from the [Mac App Store](https://apps.apple.com/app/naviamp-music-player/id6821135881?platform=mac).

Get Naviamp for Windows from the [Microsoft Store](https://apps.microsoft.com/detail/9PCFJ644LXLL).

Store and beta channels can carry different versions and have separate review or tester eligibility
requirements. Store publication follows each store’s own release process.

### Updating Naviamp

Naviamp sends you back to where your copy was installed from. **Settings → About** shows the install
source and, when a newer release exists, a button that opens the right place:

| Installed from | Update button opens |
|---|---|
| Google Play | The Google Play listing |
| F-Droid or a compatible client | Naviamp's page in that client |
| Mac App Store | The Mac App Store page |
| TestFlight (iPhone, iPad, Mac) | TestFlight |
| Microsoft Store | The Microsoft Store listing |
| Flatpak | Your software center; About also shows the `flatpak update` command |
| A direct download (APK, IPA, DMG, MSI/EXE, portable ZIP, DEB, RPM) or an unrecognized source | The GitHub release |

Direct downloads get an **Update available** notice as soon as a release is published. A Mac App
Store copy gets the notice once the Mac App Store lists a newer version. The notice appears at most
three times for each release: when it's found, then a day later, then three days after that. Google Play, F-Droid,
TestFlight, Microsoft Store and Flatpak copies get no pop-up, because Naviamp cannot tell when those
stores have the release; About still shows it, and the store may need a little longer to offer it.
Choose stable or beta announcements, or turn them off, under **Settings → Experience → Update
Notifications**.

Direct downloads for all available platforms are on [GitHub Releases](https://github.com/goosepod/naviamp/releases/latest).
Windows and macOS desktop packages downloaded from GitHub are not publisher-signed and may show
an operating-system warning. The Windows installers on GitHub install only for the current user
and do not require administrator permission. See the
[latest Naviamp release notes](https://github.com/goosepod/naviamp/releases/latest)
for current upgrade details and
[Sideloading Naviamp on iPhone or iPad](docs/ios-sideloading.md) for the iOS preview.

If an older machine-wide Windows release is already installed, uninstall that copy once before
using the current-user installer. Removing the old copy may require administrator permission; new
installations and subsequent upgrades do not.

### Opening a standalone macOS download

Only bypass the macOS warning for a Naviamp package downloaded from the official GitHub Releases
page above. Move `Naviamp.app` into Applications, then try to open it once. Open **System Settings →
Privacy & Security**, scroll to **Security**, and click **Open Anyway** for Naviamp.

Experienced users can instead remove the quarantine marker for this app only and open it from
Terminal:

```shell
xattr -dr com.apple.quarantine "/Applications/Naviamp.app"
open "/Applications/Naviamp.app"
```

These commands intentionally bypass Gatekeeper for this copy of Naviamp. They do not disable
Gatekeeper system-wide and do not require `sudo`.

## Translations

Choose System default or any of the 17 bundled interface languages in Settings. German, Spanish, and
Brazilian Portuguese cover all current string keys; the other catalogs are partial and fall back to English where text
is missing. The selected language applies throughout the interface, including menus, notifications,
and Android Auto. Language preferences participate in settings export/import and sync. Upgrade receiving
devices to v2.10.0 or later before syncing one of the newly selectable language choices.


Naviamp uses Weblate to manage community translations. To improve an existing translation or help
add a new language, visit the [Naviamp project on Hosted Weblate](https://hosted.weblate.org/projects/naviamp/).

## Building from source

Naviamp uses Kotlin Multiplatform, Compose Multiplatform, Gradle, SQLDelight, and native BASS
integration. You will need JDK 17 or newer, Python 3 for release verification, and the Android SDK or platform packaging tools for the
targets you want to build.

```shell
git clone https://github.com/goosepod/naviamp.git
cd naviamp
./gradlew check
```

To enable fanart.tv artwork lookups, set the `NAVIAMP_FANARTTV_PROJECT_KEY` environment variable
or the `naviamp.fanartTv.projectKey` Gradle property before building. Without a project key,
Naviamp skips fanart.tv lookups even if you enter a personal API key in Settings.

Common development commands are exposed through `make`:

```shell
make help
make test
make desktop-test
make macos-test
make android-debug
```

- `make test` runs the complete local non-device gate, including architecture checks, migrations,
  shared/provider/platform tests, native playback verification, and aggregate coverage.
- `make coverage` verifies the aggregate coverage floor and writes a browsable report.
- `make macos-test` builds, stages, and opens a local macOS app.
- `make android-debug` builds one Android debug APK for phones, tablets, and Android TV.
- `./gradlew :apps:android:stageReleaseArtifacts` stages the unified Android APK and Google Play
  App Bundle; see [Android distribution](docs/android-distribution.md).
- Windows and Linux standalone/installer targets must run on their respective operating systems.

Release operators should use the [v2.14.0 release readiness record](docs/releases/v2.14.0-readiness.md)
for exact packages, signing and remaining store gates.

The complete test matrix is documented in [Testing Naviamp](docs/testing.md). The shared
architecture and platform boundaries are documented in
[ADR 0001: Shared Runtime and Thin Platform Hosts](docs/architecture/0001-shared-runtime-thin-hosts.md).

## Contributing

GitHub is Naviamp's source of truth. Open or choose a GitHub issue before starting a meaningful
change, use a short-lived issue branch, and submit the result through a linked pull request. See the
[development workflow](docs/development-workflow.md) for branch, verification, and release rules.

## Project layout

```text
apps/             Thin Android, Desktop, iOS, and Apple TV application hosts
core/domain/      Shared models, playback, discovery, settings, and provider contracts
core/storage/     Shared SQLDelight persistence and migrations
core/ui/          Shared Compose UI and platform UI seams
providers/        Navidrome/OpenSubsonic (with Aurral and Bandcamp) and Jellyfin providers
platforms/        Narrow operating-system and native playback adapters
native/           Native BASS playback and visualizer support
readme-assets/    Images used by this README
```

## License

Naviamp is licensed under the GNU General Public License v3.0, with additional permission to link
and distribute the application with BASS. See [LICENSE](LICENSE), the
[BASS linking exception](BASS-LINKING-EXCEPTION.md), and
[third-party notices](THIRD_PARTY_NOTICES.md).

BASS and its add-ons are separately licensed. Naviamp currently uses BASS under its free
non-commercial terms; commercial use requires the appropriate BASS license for every supported
platform.
