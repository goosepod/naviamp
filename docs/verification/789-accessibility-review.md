# Accessibility review (#789)

This records the accessibility review planned in #789: each known finding from the v2.13.0 pass
(#787), each area the issue lists, what changed, and what still needs checking on a device. All
fixes are in shared `core/ui` code, so they apply to every platform.

Status key: **Fixed** (changed and covered by a shared test), **Decided** (left as it is, for the
reason given), **Device check** (code and tests are done; a person must confirm it with the named
screen reader or device).

## Known findings

| Finding | Status | Result |
|---|---|---|
| A–Z letter rail letters are about 39dp tall | Fixed | The rail keeps its look but is one 48dp-wide "Jump to letter" control. Screen readers set it with the adjust gesture; the keyboard and D-pad use arrows, Page Up/Down and Home/End; touch can tap a letter or drag along the rail. `NaviampLibraryLetterRailTest`, `NaviampLibraryLetterRailStateTest`. |
| Inline artist and album links are one text line tall | Decided | Compose answers a touch anywhere in the 48dp area around each line, and a touch between two lines goes to the nearer one, so no larger drawn size is needed. `NaviampTouchTargetsTest.theArtistAndAlbumLinesAnswerTouchesAcrossTheMinimumHeight`. |
| Track rows with several artist credits: a touch on the title could open an artist | Fixed | The title now keeps touches for the row, so tapping it plays the track; the credit links still answer touches on themselves. `NaviampTouchTargetsTest.theTitleAboveSeveralArtistCreditsSelectsTheTrack`. |
| Rows partly hidden by the mini player | Decided | The mini player is laid out below the content area, not over it, so the last row of every list is fully visible at the end of the list. What was seen is ordinary mid-scroll clipping. Device check on the Pixel 6a. |
| Rating stars are 24x48dp | Decided | Kept as the documented compact exception for dense rows. The star group is also one "Rating" control that screen readers set with the adjust gesture (0 clears it), which gives a full-size way to rate. |

## Areas

### Screen readers

Fixed in shared code:

- Each row swipe action is also a custom accessibility action on the row.
- Lyrics sources can be reordered with "Move up" and "Move down" actions as well as by dragging.
- Shuffle and repeat report whether they're on, the bottom navigation reports the selected page,
  and the Now Playing list tabs are tabs.
- The artwork tap that toggles the visualizer reports whether the visualizer is on.
- The album and artist images that open full-size artwork are named buttons.
- Each equalizer band is its own adjustable control ("1 kHz band", read as its gain in dB), so the
  curve no longer needs dragging. `NaviampEqualizerAccessibilityTest`.
- The status, radio, crash, queue-undo, Something New and connection notices are polite live
  regions, so screen readers announce them without moving focus. `NaviampNoticeAlignmentTest`.
- Favorite buttons change their label between "Favorite" and "Remove favorite", which tells a
  screen reader the state.

Device check: TalkBack (Android), VoiceOver (iOS and macOS), Narrator through the Java Access Bridge
(Windows, #431) and Orca (Linux). Listen for reading order, grouping, the announcements above, the
custom actions, and the adjust gesture on the letter rail, ratings and equalizer.

### Android TV and Android Auto

The letter rail and equalizer bands are single D-pad focus stops that move with the arrow keys, and
the equalizer band shows a focus outline. Android Auto uses the shared vehicle browse controller and
the system's own templates, which supply focus and spoken focus. Device check: D-pad focus order
and spoken focus on an Android TV device and in the Android Auto head-unit emulator.

### Large text and display size

`NaviampLibraryDisplaySizeUiTest` and the font-size acceptance in `docs/font-size-acceptance-2026-09-19.md`
cover the Library and the font-size settings. Device check: the largest system font and display
size on phone, tablet, desktop and TV.

### Contrast

Not changed in this review. Device check: text and icon contrast in every theme, including Aurora
backgrounds and artwork-tinted surfaces.

### Motion

The system reduce-motion setting (Android "Remove animations", Apple "Reduce Motion") now:

- stops scrolling text in the player and mini player, which shows the start of the text instead;
- makes synced lyrics jump to the current line instead of gliding;
- turns the TV full-screen player's zoom-and-slide into a crossfade;
- keeps the Now Playing sheet from sliding (already in place before this review).

Decided:

- **Visualizer:** it appears only when the user turns it on from the artwork, so that explicit
  choice is respected.
- **Menus:** the Material menu's short fade and scale has no translation. On Android, "Remove
  animations" already removes it.
- **Desktop:** Windows, macOS and Linux desktop builds don't read a reduce-motion setting (the JVM
  has no portable API), so motion is unchanged there.

### Keyboard

The letter rail, ratings and equalizer bands work with the keyboard. Device check: full keyboard
operation on desktop (focus order, visible focus, shortcuts).

### Right-to-left

- Back, forward chevrons and the list-style playlist and queue icons now mirror in right-to-left
  layouts. Playback controls (previous, next, seek) don't mirror, following platform convention.
- Now Playing title, artist and album text is direction-isolated, like the mini player.

Device check: mirroring and translation coverage in Arabic, the bundled right-to-left language.
