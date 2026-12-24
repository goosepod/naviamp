# Settings redesign (#878)

Design for [goosepod/naviamp#878](https://github.com/goosepod/naviamp/issues/878): redesign Settings
for phones, tablets and desktop with search, and simplify the TV side panel. The issue is the
requirements source. This document records how it will be built and the calls made where the issue
leaves room. Where the two disagree, the issue wins unless this document says "decision".

## Intent

A user should be able to find a setting, see its current value and understand a conflict without
remembering the menu hierarchy. Today Experience mixes player appearance, radio, shortcuts and
updates, Radio DJs sit under Playback, and related controls are several trips apart. The redesign
regroups the same settings, adds local search on non-TV layouts, adapts to the available width and
makes the TV sheet predictable with a remote.

## Goals

- Ten categories in three groups, as in the issue's table, with every existing control reachable in
  exactly one primary place.
- One pane below 760 dp, a compact sidebar from 760 dp, a wide sidebar from 970 dp, measured inside
  the Settings area and reflowing live without losing state.
- Local search on every non-TV layout, opening the owning page at the matched row.
- TV keeps its right-side sheet and root order, with root → category → choice in place, a legend,
  and focus restored by stable ID.
- One shared owner for the Strict sample rate matching / Crossfade conflict, used by every layout.

## Non-goals

- No new settings, and no changed storage keys, defaults, validation, export, import or sync
  shape. This is a presentation change.
- No layout selector and none of the prototype's preview controls.
- No search, sidebar, second pane or separate mini player on TV.
- No new "playlist defaults" feature. The Playback page shows the defaults that exist today.
- No rewrite of the complex editors (equalizer, Radio DJ editor, Home section ordering, connection
  form, device pairing, font page, keyboard shortcut capture). They move as dedicated destinations.

## Anti-goals

- A control that existed before and cannot be reached after.
- A setting whose stored value changes because the user upgraded, searched or resized.
- Two Settings screens, or a toggle between old and new, at any point on `main`.
- Product behavior placed in an Android, Desktop or iOS source set.

## Constraints

- All new code is common Kotlin in `core`. No host change is expected. If one proves unavoidable it
  needs the one-sentence native-boundary justification from `AGENTS.md`.
- Every new user-facing string goes in `core/ui/src/commonMain/composeResources/values/strings.xml`
  and all 16 maintained translations (ar, de, es, fr, hi, id, it, ja, ko, nl, pl, pt-rBR, ru, tr,
  uk, zh-rCN). Reuse an existing key whenever its text is unchanged.
- One issue, one branch (`feature/878-settings-redesign`, cut from `main`), one pull request.
- The Settings area is not the window: with Now Playing open in the wide split layout it gets
  two thirds of the width. Breakpoints use the measured Settings width.
- Text scaling, long translations and RTL must not clip values. Touch targets stay at least 48 dp.
- Any continuous animation follows the measurement rules in `AGENTS.md`. The design below uses only
  short one-shot transitions (page change, result highlight).

## How Settings works today

- Non-TV: `NaviampSharedSettingsContent` in `NaviampSettingsUi.kt` takes about 80 flat parameters
  and renders a single pane at every width. Nine categories (`NaviampSettingsCategory`): Source,
  Language, Experience, Playback, Downloads, Audio Cache, Devices, Debugging, About.
- Navigation is composable-local enums and `remember` state per page. Several third-level pages
  (crossfade, sleep fade, ReplayGain, lyrics sub-pages, swipe actions, player, waveform detail,
  album experience) register no Back handler, so system Back skips a level.
- There is no list of settings. Rows are hand-written, so nothing can be indexed for search.
- A deep link can target only a top-level category (`NaviampCoreCommand.Settings.ShowCategory`).
  Its one caller opens Downloads for the storage budget.
- The Strict / Crossfade conflict lives in three non-TV dialogs. TV writes both values unchecked.
- TV: `TelevisionSettingsSheet` in `NaviampTelevisionSettings.kt`, a right-aligned popup at half
  width with Root / Category / Choice pages. Page state is lost on close, selecting a choice stays
  on the choice page, there is no legend, and four choice pages have no row that opens them.
- Tests are mostly rendered Compose tests that call section composables directly and find rows by
  English text.

## Approaches

1. **Generate pages from data.** Every setting is a descriptor and one renderer draws all pages on
   every layout. Search and parity come for free, but the complex editors, conditional groups and
   TV-only rows do not fit a generic renderer, and the renderer would grow special cases.
2. **Keep hand-written pages and add a separate search list.** Least code, but the list and the
   pages drift apart silently, and stable IDs for restore and highlight have no owner.
3. **Definitions as an index, hand-built pages tagged with IDs (chosen).** Each setting has a
   shared definition (identity, text, availability, value summary). Pages and TV rows are written
   by hand from shared row components and tag each row with its ID. A test fails when a definition
   has no row or a row has no definition. Search, restore, highlight and the parity report read the
   definitions; layout freedom stays with the pages.

The owner picked approach 3, with the new shell landing first so all ten categories are reachable
from the first slice.

## Design

### Shared definitions

In `core/ui` commonMain, next to the current category enum, with no Compose dependency beyond
string resources so `commonTest` covers it:

- **Group** (Listening, Personalization, System), **Category** (the ten in the issue's table) and
  **Section** (for example "Between songs"), each with a stable ID and title resource. Categories
  also have a subtitle, icon and tint.
- **Setting definition**: stable ID, owning category and section, title and summary resources,
  keyword and alias resources, control kind (toggle, choice, slider, action, destination),
  availability predicate over capabilities and connection state, a current-value formatter over
  the existing settings state, an optional "depends on" setting ID with an explanation resource,
  and whether it sits inside a collapsed advanced section.
- **Private flag**: definitions for secrets, server addresses and user-entered values (device
  names, Fanart key, custom headers) are never indexed by value.
- TV categories reference the same setting IDs. TV-only settings (keep controls visible) are
  definitions that are unavailable off TV.
- The category deep link keeps working and gains an optional setting ID. The existing Downloads
  storage-budget link targets that row.

### Navigation state

One common state holder replaces the per-page enums:

- Destination stack: root, category, then zero or more nested destinations (choice page or a
  dedicated editor), each a stable ID.
- Per-destination scroll anchor by row ID, expanded advanced sections, search query, search result
  anchor, and the row to highlight.
- Saveable across route changes, resize, rotation and split-screen.
- One Back rule: cancel a pending choice or draft, then pop one destination, then leave Settings.
  Every level registers through this rule, which closes the gaps listed above.
- Presentation is derived, not stored: `SinglePane`, `CompactSidebar`, `WideSidebar` or
  `Television`, from the measured Settings width and the application surface. Switching
  presentation never recreates an editor, duplicates a collector or writes a setting. In a
  two-pane presentation with no destination requested the selected category defaults to Playback;
  returning to one pane shows the selected page with Back leading to the category list.

### Layouts

Thresholds are starting points measured inside the Settings area.

| Width | Presentation | Notes |
| --- | --- | --- |
| under 480 dp | Single pane | Category list, then page in the same pane. Controls stack below labels when tight. |
| 480–759 dp | Single pane | Labels get more room, values align to the trailing edge. |
| 760–969 dp | Compact sidebar | Sidebar without subtitles, group labels kept. Shortcut hint hidden before it clips the search placeholder. |
| 970 dp and up | Wide sidebar | Search and categories in the sidebar. Detail pane scrolls on its own with a capped readable width. |

Fall back to a single pane whenever the detail pane would be narrower than its minimum at the
current text scale and language. The minimum is the builder's call, verified at 850 dp with large
text and a long translation.

The header keeps title, Back and search reachable. The mini player, system bars and keyboard keep
their reserved space through the existing shell insets; the last row and a focused editor must
scroll fully into view.

### Shared row components

New components in `core/ui` commonMain, built on existing theme tokens: group card (rounded
14–16 dp, restrained dividers), category row (tinted icon, title, subtitle, chevron, whole row a
target), toggle row, inline choice row, slider row (own line, visible value and unit), disclosure
row for advanced sections (summary names the hidden controls), action row and link row. Each takes
a setting ID and applies it as a test tag and as the scroll and highlight anchor. Each sets
explicit accessibility role, state and value.

Existing rows (`SettingsRow`, `SelectableSettingsRow`, `SettingsCheckboxRow` and so on) are retired
as their callers migrate. The six unused composables in `NaviampSettingsUi.kt` are deleted.

### Where each control goes

Decision: placements the issue's table does not state are marked *(call)*.

| Category | Sections and controls |
| --- | --- |
| Playback | **Between songs:** Transition (presentation over gapless and crossfade seconds: Off, Gapless, Crossfade), Crossfade length (slider snapping to today's 3, 5, 8, 12 s, shown only for Crossfade), Sleep timer fade. **Volume & sound:** Loudness leveling (ReplayGain mode), preamp, ReplayGain inspector, Equalizer (toggle plus dedicated editor). **Playback defaults:** Albums (existing album defaults dialog). **Queue & controls** *(call)*: Remove played tracks, Previous button behavior, Up Next selection, Resume on output reconnect, Start playing on launch. Link row to Audio quality. |
| Audio quality | **Streaming quality:** Wi-Fi & wired, Mobile data (Android only), Upgrade cached tracks on Wi-Fi *(call)*. **Audio output:** Output device, Stereo downmix. **Advanced audio** (collapsed): Sample rate matching, Resampling quality. |
| Downloads & cache | **Downloads:** saved file quality, playback preference, mobile data, offline mode *(call)*, storage budget, location, storage summary. **Temporary cache:** enable, prefetch on unmetered and metered, budget, location, storage summary. The two are visually distinct. |
| Appearance | App background and its style controls, Font page, Square album artwork (single home; today it is duplicated), Show hover tooltips (Desktop) *(call)*. |
| Now Playing & lyrics | Fill artwork, album year and format, track cover, audio info, playback source, volume bar, split background opacity, scrolling title/artist/album, Waveforms, all Lyrics settings, Swipe actions (the issue's "gestures") *(call)*. |
| Library & radio | Home screen sections, Albums (presentation, favorite artist sort, separate release types), Show album information *(call)*, Artist details, Radio (method, minimums, autoplay, similarity test), Radio DJs. |
| Servers & libraries | Connections, connection form, music folder selection. |
| Connected devices | Everything on today's Devices page. Hidden when Connect is unavailable, as today. |
| App & language | Language, Keyboard shortcuts (Desktop), Update notifications and channel, Settings sync and transfer (moved from Source), Keep screen awake *(call)*. |
| About & diagnostics | Version, changelog, thanks, licenses, debug logging, log, diagnostics, stats for nerds, and local data actions kept apart with their confirmations. |

The first build step produces the complete old-to-new inventory from the source, row by row with
conditions, as `docs/verification/878-settings-inventory.md`. If it turns up a control missing
from this table, it is placed by the same logic and listed for the owner in the pull request.

### Strict sample rate matching and Crossfade

A pure common function takes the current playback settings and a proposed change and returns
either the settings to apply or a required choice with its options (for Strict: set crossfade to
zero; for Crossfade: switch matching to Smart or Disabled). The three existing dialogs, the new
Transition control and the TV rows all call it. Cancel never writes. The album defaults dialog
keeps its current cancel behavior. TV shows the required choice as a choice page.

### Search (non-TV only)

- The index is built in common code from available definitions and their resolved strings:
  title, category path, summary and aliases. It is rebuilt when language, account or capabilities
  change. Text is normalized for case, spacing and punctuation.
- Ranking: exact title, then title prefix, then partial title, then alias and summary matches.
- Each result shows its path and current value. Selecting one pushes the owning page, expands a
  collapsed section, scrolls to the row and highlights it briefly. Back returns to the results
  with query, position and focus restored. Search never writes a setting.
- A setting whose parent is off appears with the explanation and leads to the enabling control.
- Empty state, clear button, and Ctrl+K / Cmd+K while the Settings route is showing, handled in
  the shared window key handling. It focuses the search field and does nothing on TV.
- Aliases are string resources so they translate. Starting set: crossfade, transition, gapless,
  normalize, ReplayGain, volume leveling, buffer, prefetch, DAC, output, bitrate, offline.
- Queries are never logged or sent anywhere.

### TV sheet

Adapt `TelevisionSettingsSheet`; do not route it through the width-based presentations.

- Root order stays Sources, Home, Display, Playback, Lyrics, Devices, Diagnostics, About, filtered
  by availability. TV-specific controls and the Home reorder flow are preserved.
- One large focus target per row with a filled highlight, short labels, right-aligned values,
  chevrons for navigation and a checkmark on the saved choice. A small OK / Back legend sits at
  the bottom of the sheet.
- OK opens a category, toggles a boolean, or opens a choice list focused on the current value.
  Confirming a simple choice returns to the originating row with the new value. Choices with
  dependent controls (background style) keep their current editor behavior.
- Back cancels a pending choice or Home move, then steps out one level, then dismisses and
  restores focus to the launcher.
- Focus is restored by setting ID after scrolling the row into view. If the row is gone, focus the
  nearest row or return to the parent.
- The four unreachable choice pages are removed.

### Migration order

1. Inventory and old-to-new map.
2. Definitions, navigation state and conflict rule, with common tests.
3. New shell, sidebar, header and row components. All ten categories are reachable at once:
   a category not yet migrated shows its existing section composables inside the new shell. The
   old root list is removed in this step.
4. Playback and Audio quality as the complete slice, including the conflict in both directions.
5. Remaining categories, one at a time, against the inventory.
6. Search.
7. TV sheet.
8. Strings and translations finalized, superseded code and tests removed, docs that name old
   setting paths as instructions (`docs/testing/sonic-radio.md`) updated. Historical verification
   records are left as written.

Compile and test the shared code for Android, JVM and iOS before any host wiring is considered.

### Testing

- Common tests: definition parity (every definition rendered, every tagged row defined, per
  presentation and TV), navigation and Back, presentation derivation at 320, 390, 479/480, 600,
  759/760, 850, 969/970 and 1160 dp, state kept across presentation changes, search normalization
  and ranking with the issue's queries, the conflict rule in both directions with cancel, and
  failed writes.
- Rendered tests are rewritten to find rows by setting ID tag instead of English text.
- Existing sync, export and value-store tests must pass unchanged; that is the evidence that no
  stored value moved.

### Evidence

`docs/verification/878-settings-redesign.md` holds the parity report, captures of the six states
against the renders, and the platform checks from the issue's acceptance list, with untested
environments named. The six reference renders are added under `docs/design/settings/` on the
feature branch.

## Calls made in review

These are the author's calls, not owner decisions. The owner can override any of them.

- **Choosing Crossfade in Transition** writes 5 s when the stored length is zero, since the mode
  is derived from the gapless flag and the crossfade seconds and no new setting is allowed. The
  last length used is remembered only in transient UI state. Off writes gapless off and 0 s.
- **Stored crossfade lengths off the detents** (an import can hold 7 s) are shown as stored. The
  slider snaps only when the user drags it, so nothing changes on upgrade.
- **TV Playback keeps its Radio controls** at the top, although the render omits them.
- **Album defaults stay a dialog** opened from the Albums row, although the render shows a dropdown.
- **Labels keep their current keys** unless the renders rename them (Transition, Crossfade length,
  Loudness leveling). Summaries are optional per definition; no new summary is written just to
  fill a row.
- **Each complex editor is one destination definition.** Its internals (equalizer bands, DJ fields,
  shortcut bindings, connection form fields) are not indexed or parity-tagged one by one.
- **Failed writes:** rows render from stored state, so a rejected change leaves the old value
  showing and no optimistic value sticks.
- **Translations** for all 16 locales are written on the branch. Open translation pull requests
  touch the same files, so expect routine rebases.

## Left to the builder

- Exact type names, file split and package layout within `core/ui`.
- Minimum detail-pane width for the one-pane fallback, and the readable-width cap.
- Icon choices and tints, within the existing theme.
- Highlight duration and page transition, kept short and one-shot.
- Whether the navigation holder is a plain class with a saver or a `rememberSaveable` state object.
