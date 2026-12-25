# Settings redesign (#878)

Verification record for the redesigned Settings: the adaptive shell, the ten category pages, local
search and the reworked Television sheet. Design:
[`2026-12-22-settings-redesign-design.md`](../superpowers/specs/2026-12-22-settings-redesign-design.md).
Old-to-new map: [`878-settings-inventory.md`](878-settings-inventory.md).

Recorded 2026-12-22 on macOS 27.0.1 (Apple silicon), OpenJDK 21.0.13.1, branch
`feature/878-settings-redesign` cut from `main` at `f19def770`. The source checked is `6deaed73a`.
The commit after it changes only this record. Every result below, including the acceptance table,
applies to that source, with one exception: the `:core:domain` and `:core:presentation` tests were
run at `319e1a53d`, and nothing in either module has changed since.

Everything here was checked with automated tests, compile tasks, source comparisons or offscreen
rendering. **The app was not launched on any device, simulator, emulator or desktop window.** See
[Remaining gaps](#remaining-gaps).

## Commands and results

With `ANDROID_HOME=$HOME/Library/Android/sdk`, at `319e1a53d`:

```
./gradlew --max-workers=2 verifyCoreFirstArchitecture \
  :core:domain:jvmTest --rerun :core:ui:jvmTest --rerun \
  :core:ui:testAndroidHostTest --rerun :core:presentation:jvmTest --rerun \
  :core:ui:compileKotlinIosSimulatorArm64

./gradlew --max-workers=2 :apps:android:testDebugUnitTest --rerun :apps:desktop:desktopTest --rerun
```

All ended `BUILD SUCCESSFUL`. At `6deaed73a`, `:core:ui:jvmTest` ran, then
`:core:ui:testAndroidHostTest` with `:core:ui:compileKotlinIosSimulatorArm64`, then
`verifyCoreFirstArchitecture` with the two app test tasks. Counts are from the JUnit XML results.

| Task | Tests | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| `:core:domain:jvmTest` | 1535 | 0 | 0 | 0 |
| `:core:ui:jvmTest` (includes the rendered tests) | 1488 | 0 | 0 | 0 |
| `:core:ui:testAndroidHostTest` | 399 | 0 | 0 | 0 |
| `:core:presentation:jvmTest` | 1277 | 0 | 0 | 0 |
| `:apps:android:testDebugUnitTest` | 9 | 0 | 0 | 0 |
| `:apps:desktop:desktopTest` | 8 | 0 | 0 | 0 |

`verifyCoreFirstArchitecture` passed and `:core:ui:compileKotlinIosSimulatorArm64` compiled.

### Strings

- `python3 scripts/validate-translations.py core/ui/src/commonMain/composeResources/values-*/strings.xml`
  validated all 16 translations, and each has every key of the English file.
- 31 keys that this branch stopped using were removed from all 17 files. Each was referenced by
  code at `f19def770` and by nothing in the tree afterwards.
- `python3 scripts/audit-string-resources.py` then lists three keys with no reference:
  `cast_picker_return_local`, `connect_pairing_code` and `tv_paired_device`. All three were already
  unused on `main` and were left. `connect_setup_code_consent` is only imported, never shown, on
  `main` and here, and was left. `permission_local_network_usage` is in use:
  `scripts/configure-macos-local-network.py` reads it when `apps/desktop/build.gradle.kts`
  packages the macOS app.
- Three messages that say where to pair now name "Connected devices" in all 17 files. The two shown
  with a code are read on a phone or computer only, because a TV has no way to enter a code. The one
  shown while entering a code can be about a TV, so it also gives the TV label, "Devices".
- `NaviampSharedUiLiteralCheckTest`, part of `:core:ui:jvmTest`, found no unlisted hardcoded
  `Text` or `contentDescription` string.

### What did not move

- `git diff --stat f19def770 -- apps platforms` lists no file.
- Under `core/domain` the branch adds two files and changes none:
  `PlaybackTransitionPolicy.kt` (the Strict sample rate matching and Crossfade rule) and its test.
  Settings classes, stored keys, defaults, normalization and sync mapping are unmodified.
- Under `core/presentation` three production files change: `NaviampCoreCommand.kt`,
  `NaviampCoreSettingsController.kt` and `NaviampCoreActionGraph.kt`. The category deep link now
  carries a category and an optional setting ID, and the storage budget link targets that row.
  Three tests change: `NaviampCoreAppSmokeTest` (additions),
  `NaviampCoreSettingsStoragePresentationTest` (drives the new page) and
  `NaviampTelevisionLanguageTest` (the language list now returns to its row).
- `NaviampCoreSettingsValueStoreTest` is unmodified and passes.

## Parity

The inventory has 131 rows with 131 setting IDs. The catalog declares the same 131 IDs, each in the
category the inventory gives it (compared by script from the inventory tables and the
`NaviampSettingsCatalog*.kt` sources; no ID on one side only).

| Category | IDs |
| --- | ---: |
| Playback | 13 |
| Audio quality | 7 |
| Downloads & cache | 13 |
| Appearance | 12 |
| Now Playing & lyrics | 28 |
| Library & radio | 20 |
| Servers & libraries | 4 |
| Connected devices | 6 |
| App & language | 10 |
| About & diagnostics | 18 |
| Total | 131 |

- **Non-TV:** `NaviampSettingsParityUiTest` composes every category over four device and account
  scenarios and compares the rows on screen, in order, with what the catalog shows there. Together
  the scenarios cover 126 IDs. The other 5 are offered on Television only, and the test asserts that
  list: `now_playing.keep_tv_controls_visible`, `servers.edit_current`, `servers.status`,
  `diagnostics.server_version`, `diagnostics.connection_status`.
- **TV:** `everyTelevisionSettingHasARowWithItsIdInTheInventoryOrder` in
  `NaviampTelevisionSettingsSheetUiTest` checks the 58 IDs of the inventory's TV table, per category
  and in order, and `aTelevisionWithNoOptionalCapabilitiesShowsOnlyWhatItCanDo` checks a set with
  nothing optional.
- A complex editor is one ID. Its inner fields are not tagged one by one.

### Controls the design did not place

| Setting ID | Where it is now |
| --- | --- |
| `about.fanart_tv_credit` | About & diagnostics > About; TV About |
| `about.install_source` | About & diagnostics > About; TV About |
| `about.update_offer` | About & diagnostics > About; TV About |
| `devices.recovery` | Connected devices > This device; TV Devices |
| `diagnostics.clear_debug_log` | About & diagnostics > Diagnostics, confirmed; not on TV |
| `diagnostics.refresh_library` | About & diagnostics > Local data; TV Diagnostics |
| `servers.edit_current` | TV Sources (elsewhere the edit button on a saved connection) |
| `servers.status` | TV Sources (elsewhere text on the connections list) |
| `diagnostics.server_version` | TV Diagnostics |
| `diagnostics.connection_status` | TV Diagnostics |

## Captures

Rendered offscreen from the shared composables with made-up data, at density 1, with a temporary
Compose desktop test that is not part of the branch. The non-TV captures put Settings inside
`NaviampReadableContent`, the padded wrapper the app shell puts around it. They show no other part
of the shell: no mini player, navigation bar, system bars or window. The renders use example values
and their own palette, so colors and values are not differences to fix; the structural differences
are listed.

In all non-TV captures the palette is near black rather than navy, category icons come from the
app's existing icon set, and there is no mini player.

| Capture | Render | Visible differences |
| --- | --- | --- |
| [320 list](878-settings-redesign/settings-320-list.png) | none; [phone](../design/settings/phone.png) for comparison | Subtitles wrap to two or three lines. No value is cut off sideways; the list continues below the frame. |
| [320 Playback](878-settings-redesign/settings-320-playback.png) | [phone](../design/settings/phone.png) | As at 390. Summaries wrap, and Album playback starts at the bottom edge of the frame. |
| [320 search](878-settings-redesign/settings-320-search.png) | [phone](../design/settings/phone.png) | As at 390. Result paths and one title wrap. |
| [390 list](878-settings-redesign/settings-390-list.png) | [phone](../design/settings/phone.png) | Same groups, order and cards. The Servers & libraries subtitle is the current server's name, not a description. |
| [390 Playback](878-settings-redesign/settings-390-playback.png) | [phone](../design/settings/phone.png) | Extra rows the render omits: Sleep timer fade-out, Preamp, Inspector. Equalizer is a row that opens the editor and shows On or Off, not a switch with a summary. "Albums" is titled "Album playback" and opens the existing dialog, not a menu. The Audio quality link is below the frame. |
| [390 search](878-settings-redesign/settings-390-search.png) | [phone](../design/settings/phone.png) | Same four results and layout. Crossfade length ranks above Transition. A clear button is shown. |
| [600 Audio quality](878-settings-redesign/settings-600-audio-quality.png) | [compact](../design/settings/compact.png) | Wi-Fi and Mobile data open the codec and bitrate editor instead of an inline menu, with no summaries. Extra rows: Upgrade cached audio on Wi-Fi, Stereo downmix. The device row keeps its current labels, "Audio Device" and "Default". The Advanced audio summary is inside its row. |
| [850 Playback](878-settings-redesign/settings-850-playback.png) | [tablet](../design/settings/tablet.png) | Same compact sidebar. No Ctrl K hint, because the capture has no window key handling. The slider takes the full row width. Extra rows as at 390, and Queue & controls starts at the bottom. |
| [1160 Playback](878-settings-redesign/settings-1160-playback.png) | [desktop](../design/settings/desktop.png) | Same wide sidebar, capped page width and slider beside its label. No Ctrl K hint, as above. Extra rows as at 850. |
| [TV root](878-settings-redesign/tv-root.png) | [tv-menu](../design/settings/tv-menu.png) | Same order, filled focus and OK / Back legend. No "Naviamp" caption. Rows are separate rounded blocks, not one card, and several show a subtitle or current value. No Now Playing content behind the sheet, because only the sheet was rendered. |
| [TV Playback](878-settings-redesign/tv-playback.png) | [tv-playback](../design/settings/tv-playback.png) | Shown as the page opens. No "Settings" caption. The Radio controls, kept at the top by design, fill most of the frame and have focus, so the rows of the render, from "ReplayGain" (the TV label for loudness leveling) down, start near the bottom. |

The TV root capture is unchanged from the first recording; nothing since alters that page. An
earlier TV Playback capture showed half a line, "Test similarity", under the title. It had been
taken after focus moved down the page: the line was the end of the Radio controls at the top edge
of the scrolled list. Focusing Test similarity scrolls it fully into view.

The search shortcut hint, hidden in these captures, is covered by
`theShortcutHintShowsWhereItFitsAndNeverOverThePlaceholder`.

## Acceptance

One line for each part of the issue's "Acceptance and evidence" list; the number is the item in
that list. "JVM" means common code tested on the development machine's JVM. It is not a check on
any host platform. "Partial" means that only what "How checked" names was checked.

| Issue item | Platform | How checked | Result |
| --- | --- | --- | --- |
| 1. Settings inventory and parity report attached | JVM | [Inventory](878-settings-inventory.md) and [Parity](#parity) | Passed |
| 1. Existing profiles, downloads, pairing, sync, diagnostics, About and provider-specific settings still work | JVM | The automated tests above; no real profile or server | Partial |
| 1. No missing controls or unintended changes after upgrade | JVM | Parity tests and the diff under [What did not move](#what-did-not-move); no existing profile was upgraded | Partial |
| 2. Phone, compact, intermediate, wide and both TV states captured against the references | Offscreen render | [Captures](#captures); no mini player, window or Now Playing content | Partial |
| 2. Widths 320, 390, 600, 850 and 1160 dp | Offscreen render, JVM | Captures and `thresholdsAreMeasuredOnTheSettingsArea` | Passed |
| 2. Both sides of each breakpoint | JVM | `thresholdsAreMeasuredOnTheSettingsArea` (759 and 760, 969 and 970) | Passed |
| 2. Rotation | None | Not tested | Not tested |
| 2. Live resize | JVM | `resizingKeepsTheSelectedCategory`, `resizingKeepsADraftAndItsFocus`; no real window | Partial |
| 2. Keyboard open | None | Not tested | Not tested |
| 2. Large text | JVM | `largeTextOnANarrowScreenStacksTheChoiceControlAndClipsNothing`, `everyRowShowsItsWholeSubtitleAboveTheNextRowAtLargerTextSizes`, shared rows at phone widths, not whole pages | Partial |
| 2. Long translations | None | Layout not checked | Not tested |
| 2. Right-to-left | JVM | `rightToLeftPutsTheChevronsAndControlsOnTheLeft`, shared rows only | Partial |
| 3. Android and iOS: find Crossfade from another category, change the duration, return to results | JVM only | `backFromAResultRestoresTheQueryScrollAndFocus` and the Playback page tests; no Android or iOS run | Partial |
| 3. Persistence after restart | None | Not tested | Not tested |
| 3. Repeat with an advanced setting and a canceled conflict | JVM only | `advancedAudioNamesWhatItHidesAndStaysOpenAcrossAResize`, `strictWithACrossfadeAsksFirstAndCancelWritesNothing`; no Android or iOS run | Partial |
| 3. TalkBack and VoiceOver roles, values, reading order and focus | None | Not tested | Not tested |
| 4. Windows, macOS and Linux keyboard-only and pointer navigation | None | Not tested | Not tested |
| 4. Shortcut handling | JVM only | `controlKAndCommandKFocusTheFieldWhileSettingsIsShowing`, `theShortcutLeavesAnotherTextFieldAlone`; no real keyboard | Partial |
| 4. Focus after closing a popup | None | Not tested on desktop layouts | Not tested |
| 4. Continuous resize while editing | JVM only | `resizingKeepsADraftAndItsFocus`, `crossingTheSidebarWidthWhileTypingKeepsTheQueryFocusAndResults`; no real window | Partial |
| 4. No clipped values or duplicate actions | JVM only | The large-text tests and `theOpenFormHasOneBackAndItCancels`; no real window | Partial |
| 5. Android TV and Apple TV: change a choice, cancel another and dismiss with the remote only | JVM only | `NaviampTelevisionSettingsSheetUiTest`; no TV or remote | Partial |
| 5. Each return target, and no unsupported action or search | JVM only | `aChoiceListOpensOnTheSavedValueAndConfirmingReturnsToTheRowThatOpenedIt`, `televisionHasNoSearchField`; no TV | Partial |
| 5. Capability differences | JVM | `aTelevisionWithNoOptionalCapabilitiesShowsOnlyWhatItCanDo`, `losingTheCapabilityBehindAnOpenChoiceListReturnsToTheNearestRow` | Passed |
| 6. Music and mini-player controls responsive while scrolling, searching and changing pages | None | Not tested | Not tested |
| 6. Idle redraws on a lower-end phone | None | Not tested | Not tested |
| 6. Search latency on a lower-end phone | None | Not tested | Not tested |
| 6. Real-window performance checks for continuous animation changes | Source | No continuous animation was added; see [Animation](#animation) | Passed |
| 6. Platform, build and remaining gaps recorded in the linked PR | This document | Recorded here; the pull request is not open | Partial |

## Animation

The branch adds one animation: the highlight on a row opened from search or a link. It holds for
900 ms, fades once over 700 ms and stops; with reduced motion it disappears without fading. No
looping or continuous animation was added, and the TV sheet gains no transition. The rule in
`AGENTS.md` for measuring continuous animation therefore does not apply, and no measurement was
taken.

## Behavior changes users will notice

For the pull request description.

- Settings is regrouped into ten categories in three groups. Downloads and audio cache share a
  page, settings sync moves to App & language, and Radio DJs move to Library & radio.
- Wide windows show a sidebar beside the page.
- Settings can be searched, with Ctrl+K or Cmd+K on desktop.
- Saved connections are shown directly on Servers & libraries.
- Gapless and crossfade are one Transition choice, with a crossfade length slider shown for
  Crossfade.
- Wi-Fi, mobile and download quality rows open the codec and bitrate editor as its own page.
- Several option sub-pages are now menus on their row.
- Sliders save when released, and a drag the system cancels saves nothing. Appearance sliders
  still preview while dragged.
- The background Hue, Saturation and Brightness sliders step from dark and gray colors by keyboard
  and screen reader.
- Choosing Crossfade again after Gapless or Off brings back the last length.
- The Back button on Settings sub-pages has a 48 dp target, and the equalizer's lists open at their
  top.
- The connection form has one Back, which cancels it.
- The messages that say where to pair name "Connected devices".
- "5s" now reads "5 s" (in Japanese "5秒"), including the album playback summary on TV.
- Strict sample rate matching versus Crossfade now asks in every place it can be set, including TV,
  which wrote both without asking.
- On TV, confirming a choice returns to the row that opened it, including the Language row, and a
  legend shows OK and Back.
- On desktop, Space no longer toggles playback while typing in ten text fields that did not report
  their focus before.

## Known limitations

- In the sidebar layouts, leaving Servers & libraries with the connection form open, by choosing
  another category or searching, keeps the form open, and returning to Servers & libraries shows
  it again. Canceling it on leaving would discard what was typed. The mini player is hidden only
  while the form's own page is on screen and is shown on other Settings pages. The full player
  beside Settings in wide windows stays open while the form is open; where the player is a sheet
  over Settings, it stays closed until the form is closed.
  In one pane the form's Back is the only Back, and the search field is hidden while the form is
  open.
- The last crossfade length is remembered while the Playback page is open. After leaving the page,
  choosing Crossfade over a stored Gapless or Off gives 5 s.
- The exact hue and saturation chosen for a dark or gray color are kept while the Appearance page
  is open. Afterwards, and in search results, they are read from the stored hex color.
- Search: Transition and Album playback are found by "Gapless" and "Crossfade" even where the
  device does not offer that mode; "server" and "dark" rank less relevant rows fairly high; Russian
  ё/е and Arabic hamza forms are not folded.
- The search shortcut does not consult the popup registry.
- Three text fields outside Settings (new playlist, discovery browser, TV content) still do not
  report focus, so Space can toggle playback while typing there. This predates the redesign.
- The fanart.tv credit is clickable only on its text, under 48 dp. This predates the redesign.
- Deleting a Radio DJ is not confirmed. This predates the redesign.
- On TV the focus outline on Radio method surrounds both options.
- A result page that falls back to the results because its setting disappeared is untested and does
  not refocus the result.
- Rows announce a choice's current value through the state description only; this needs a check
  with a screen reader.

## For the v2.15.0 release documentation audit

Two documents name Settings paths that no released version has yet, so this branch leaves them as
they are. Make these edits when the release documentation is audited.

- `README.md`, "Updating Naviamp": "**Settings → About**" becomes
  "**Settings → About & diagnostics**", and "**Settings → Experience → Update Notifications**"
  becomes "**Settings → App & language → Updates**".
- `docs/connect-manual-tailnet.md`, step 2: "**Settings → Devices → Let another device connect**"
  becomes "**Settings → Connected devices → Let another device connect** (on a TV,
  **Settings → Devices → Let another device connect**)".
- `docs/connect-manual-tailnet.md`, step 3: "**Settings → Devices → Connect a device**" becomes
  "**Settings → Connected devices → Connect a device**".

## Remaining gaps

None of the following was tested.

- Idle redraws and search latency on a lower-end phone.
- Mini-player and playback responsiveness while scrolling, searching and changing pages.
- Rotation, and a keyboard open over the page.
- Persistence of a changed setting after restart.
- Upgrading an existing profile.
- Layout with long translations.
- A real desktop window on macOS: live resize, pointer and keyboard-only navigation, focus after
  closing a popup, light colors, the search shortcut. A source run uses the owner's data folder, so
  the app was not launched.
- Windows and Linux.
- Android emulator or phone and iOS or tvOS simulator. The local Android phone emulator image
  already holds Naviamp installs with their own state, so the app was not run there. Android
  instrumented tests were not run.
- A physical iPhone or iPad.
- A TV or TV emulator with a remote. The TV sheet needs a connected server.
- The custom slider with a finger, including a system edge swipe that starts on it. Cancellation was
  reproduced in tests by consuming the lift, as the desktop test dispatcher cannot cancel a touch.
- TalkBack, VoiceOver, Narrator and Orca.
- The system reduced-motion setting.
- Pairing, sync, downloads and playback against a real server from the new pages.
