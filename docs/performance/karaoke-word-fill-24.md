# Gradual word fill for word-synced lyrics (#24)

## Result

On the native compositor path the word fill costs the same as an idle window: no parent Compose
frames and no measurable CPU above the static baseline while a word fills. Line changes cost what
they did before this work. Where no native compositor presents the layers, words light one at a
time, as they did before, so the fill never drives continuous window redraws.

## What changed

- The active word-synced line is two cached images per visual row, unsung and sung, presented
  through `NaviampAnimatedRaster` with one reveal timeline per row. The text is laid out and drawn
  once per size and style.
- The lyrics panel no longer runs a 100 ms position timer and no longer reads playback progress in
  composition. It wakes when the active line changes. That timer alone redrew the window ten times
  a second whenever timed lyrics were showing.
- A predictor keeps the submitted timeline while reported positions agree with it, so routine
  progress reports present nothing.

## Method

`:core:ui:playerAnimationProbe` on macOS (Apple Silicon), 1000 x 740 window, scale 1.0, 75 Hz,
synthetic content, no provider or audio engine. Five seconds of warm-up and ten seconds of
measurement per phase. CPU is JVM process CPU time over elapsed time; 100% is one core. Frames are
parent Compose surface frames in the ten seconds. Single runs; they are diagnostic, not thresholds.

Phases:

- `static`: no lyrics.
- `lyrics-word`: one word-synced line active for the whole measurement, including a word held for
  three seconds. Isolates the fill.
- `lyrics-lines`: line-synced lyrics with a line change every five seconds. Isolates the existing
  line transition.
- `lyrics`: word-synced lyrics with a line change every five seconds.
- `lyrics-paused`: word-synced lyrics, paused.
- `combined`: marquee and smooth waveform. `lyrics-combined`: those plus `lyrics`.

```bash
NAVIAMP_PROBE_INTEGRATED=true NAVIAMP_PROBE_PHASES=static,lyrics-word,lyrics-lines,lyrics,lyrics-paused,lyrics-combined \
  ./gradlew :core:ui:playerAnimationProbe
NAVIAMP_PROBE_PHASES=static,lyrics-word ./gradlew :core:ui:playerAnimationProbe
```

## Measurements

Native compositor path (`NAVIAMP_PROBE_INTEGRATED=true`, Core Animation layers):

| Phase | CPU | Parent frames / 10 s |
| --- | ---: | ---: |
| static | 0.48% | 0 |
| lyrics-word | 0.45% | 0 |
| lyrics-lines | 5.80% | 85 |
| lyrics | 5.52% | 85 |
| lyrics-paused | 0.39% | 0 |
| combined | 0.61% | 0 |
| lyrics-combined | 5.93% | 85 |

The 85 frames in the three line-changing phases are the two line transitions in the window (scroll
and crossfade, about 0.55 s each at 75 Hz). They are the same with and without word timing, so the
fill adds nothing to them. JIT compilation accounted for 1.5 to 2.6 points of CPU in those phases.

Before the timer was removed, the same build measured 18.2% and 250 frames in `lyrics` and 15.1% and
253 frames in `lyrics-combined`.

Shared fallback path (no native presenter):

| Build | Phase | CPU | Parent frames / 10 s |
| --- | --- | ---: | ---: |
| Continuous fill on the fallback (rejected) | lyrics-word | 23.1% | 556 |
| Words light one at a time on the fallback (shipped) | static | 0.97% | 0 |
| Words light one at a time on the fallback (shipped) | lyrics-word | 1.62% | 20 |

## Line changes stay in the window's own drawing

Only the Apple mobile presenter can fade a native layer. On desktop the first build handed the new
active line to the compositor at once, so it appeared at full strength over the outgoing text for
the length of the crossfade. The line is now drawn in the window while it fades in or the list
scrolls, which is when the window is redrawing anyway, and the compositor takes it once it is
still. Re-measured after that change: `lyrics` 6.7% and 90 frames per 10 s (two line changes),
`lyrics-word` 0 frames.

A 55 fps recording then showed the outgoing line's sung text missing for exactly one frame at each
line change: the native layer was removed a frame before the window's replacement drawing reached
the screen. Each hand-over now shows both for three frames, and an outgoing line keeps its own
drawing until it has faded out. A recording across two line changes (621 frames) has no such
frame. Re-measured: `lyrics` 7.2% and 100 frames per 10 s, `lyrics-word` 0.34% and 0 frames.

## Motion check

Three screenshots of the native-path probe 1.5 s apart showed the boundary inside "anything" on the
first row, then at the end of the phrase, then inside the second "anything" after wrapping to the
second row, matching the synthetic timing. The fill moves; the zero-frame result is not a frozen
surface.

## Television lyrics

The television lyric list fills the active line the same way. Checked on an Android TV emulator
(Television_1080p, 1920x1080) with a debug build and a real word-synced track, from 25 to 30 second
screen recordings analysed frame by frame:

- The fill moves through each word and across wrapped rows, starting with the line's first word.
  The line is laid out once at its full size and grows to it, and the active line changes on its
  own start time instead of on the next progress report.
- Television text colors are all the primary color, so words not yet sung are that color at half
  strength. With the stock secondary color the fill was invisible.
- A first build lost the active line's text for one or two frames at every line change. Two
  causes: the layer component drew nothing on its first frame, and the window drawing was dropped
  a fixed three frames after asking for the native layer, before Android had attached it. Layers
  are now rendered with the first composition, and the window drawing stays until the native layer
  reports that it is showing. A 494-frame recording across several line changes has no such frame.
- During one 30 second recording the application rendered 195 window frames while the recording
  holds 494 distinct frames: the fill itself moves in the compositor.

Not measured there: process CPU in a quiet state (the host was heavily loaded by other work),
screen protection dimming, and a physical television.

Desktop after these shared changes (native path, 10 s per phase): `static` 0.26% and 0 frames,
`lyrics` 7.1% and 98 frames, `lyrics-word` 0.20% and 0 frames. The desktop window could not be
re-recorded for this run, so the frame-by-frame check of line changes was not repeated there.

## Not measured

- Android phone, iOS and tvOS presenters. Each adapter samples timelines its own way and needs
  its own run. Linux and Windows are covered under "Linux and Windows overlays".
- Hidden, minimized, restored and resized states with lyrics showing. The probe's lifecycle phases
  do not include the lyrics fixture yet.
- GPU and WindowServer cost.
- The real application with a real word-synced track.

## Soft fill edge and instrumental-break dots

The fill edge is softened with three copies of each row in colors between sung and unsung. Each
is clipped a little behind the next, the band spanning about a third of the row's height, using
the same single-edge reveal as the fill itself; no presenter changed. The copies hold only pixels
the text covers completely, so stacking them under the sung text does not thicken the letters.
After a word that is followed by a pause the band closes in 140 ms, and it closes during the last
word of a row, so sung text never waits half lit.

An introduction of six seconds or more, and a silence that long after a line that says when it
ends, shows three dots above the line to come. They fill one after another through the same cached
layers and reveal, and the space for them opens and closes with the 420 ms line transition.

Desktop probe, native presenter, same window and conditions as above, 10 s per phase
(`NAVIAMP_PROBE_PHASES=static,lyrics-break,lyrics-word,lyrics`):

| Phase | Process CPU | Parent-surface frames |
| --- | --- | --- |
| static | 1.21% (0.30% in the run before) | 0 |
| lyrics-break (dots filling) | 0.39% | 0 |
| lyrics-word (soft edge, held line) | 0.30% (0.33% in the run before) | 0 |
| lyrics (line change every 5 s) | 8.5% (7.2% in the run before) | 96 |

Screenshots during the phases showed the dots part filled and the softened edge mid-word. The
machine was under other load during the second run, which is the likelier cause of its higher
`static` and `lyrics` figures; the frame counts match earlier runs.

Television emulator: the dots appeared above the first line during an introduction and filled
across it, and the softened edge was visible mid-word. CPU was not measured there, and no
frame-by-frame recording of the dots opening and closing was analysed on either platform.

## Held-word lift and glow

A word sung for 900 ms or more lifts by about 6% of its row's height and gains a soft glow behind
its sung part while it is sung, then settles over 500 ms. Its pixels are cut out of the row's
cached images into layers of their own; the glow is the word drawn faintly all around itself once,
when the line is built. Other words stay in the row's layers, so the layer count grows only with
the number of held words on a row.

This needed two additions to the shared layer contract: a vertical offset and an opacity, each
with an optional timeline on the same clock as the reveal. A presenter states what it carries out,
and the shared owner submits only that:

- `presentsVerticalMotion`: the lift.
- `presentsOpacity`: the fade of the glow.
- `blendsOverlappingLayers`: whether a layer's transparent pixels show the layers under it.

The macOS layer compositor, the desktop Skia overlay, the Apple presenter, the Android presenter
and the Windows DirectComposition overlay carry out all three. The Linux X11 overlay moves layers
but its layers are child windows, which cover what is under them and have no opacity of their
own: held words lift there without a glow, the softening layers are whole letters instead of the
fully covered pixels only, and each layer's window is cut down to its own pixels inside its clip.

Desktop probe, macOS native presenter, rebuilt compositor library, 10 s per phase:

| Phase | Process CPU | Parent-surface frames |
| --- | --- | --- |
| static | 0.33% and 0.48% | 0 |
| lyrics-word (two held words per phrase) | 0.38% and 0.41% | 0 |
| lyrics (line change every 5 s) | 8.6% | 94 |

Screenshots during `lyrics-word` showed a held word raised with its glow beside unraised
neighbours. The Apple presenter compiles but has not been run. The desktop Skia overlay path has
not been run either.

Android TV emulator (Television_1080p, debug build, a real word-synced track, after the change in
"Rows keep their own letters"): a 25 second recording read frame by frame shows three held words
rising with a glow that follows the fill and settling afterwards, their neighbours unmoved, and no
missing text at four line changes. Over 24 s of the same view the application rendered 38 window
frames. Process CPU read between 4.5% and 21% of one core in 4 s samples while a 96 kHz FLAC
played; the host was not quiet, so that is not a budget figure.

That recording showed the glow ending in a straight vertical line at the fill edge. The glow is
now three layers instead of one. The faint copies of the word that make it up are dealt between
the three, so together they are the same glow, and each layer ends half a glow radius behind the
one before: the glow thins out in thirds toward the unsung text. A held word has two more layers
than before. A shared test fails with a single layer and passes with three. Desktop probe after
the change, macOS native presenter, 10 s per phase: `static` 0.65% and 0 frames, `lyrics-word`
0.35% and 0 frames, `lyrics` 8.5% and 96 frames. A still from the television emulator, enlarged
three times, shows the three steps and no full-strength line; the last third still ends at the
fill edge. Not rechecked on Windows or on a real television.

## Rows keep their own letters

With the tight line heights lyrics use, letters reach a pixel or two into the next row. A row's
images used to be a slice of the whole paragraph, so the bottom of a `y` or `g` belonged to the
row below: it filled with that row, and stayed behind when a held word lifted. Each row of a
wrapped line now draws only its own characters, with a quarter of a row of room above and below.
A single-row line is drawn as before.

## Linux and Windows overlays

Linux: Ubuntu 26.04, GNOME on Wayland through a remote desktop session, the X11 overlay as a
managed transient through XWayland, 16 cores, scale 1, 60 Hz. The overlay library was built from
this branch. 10 s per phase, measured before the change in "Rows keep their own letters":

| Phase | Process CPU | Parent-surface frames |
| --- | --- | --- |
| static | 0.40% | 0 |
| lyrics-word | 0.50% | 0 |
| lyrics-break | 0.20% | 0 |
| lyrics (line change every 5 s) | 13.8% | 82 |

Captures of the probe window showed the fill moving, the softened edge and a held word raised by
a pixel. They also showed the stray letter bottoms that the row change removes. The session's
screen locked before the rebuilt probe could be captured, so the row change has been seen on
macOS only. Native X11 sessions and Plasma were not run.

Windows: Windows 11, DirectComposition overlay built from this branch with MSVC, scale 2, 60 Hz.
`lyrics-word` ran at 0.31% and 0.47% process CPU with 0 parent-surface frames, against 0.31% and
0.47% static, and the overlay reported no error. Its motion could not be confirmed: captures of
that desktop did not change for any overlay animation, the long-standing scrolling titles
included, so the stills taken there say nothing reliable about the lift, the glow or the fill.
The Windows overlay needs a look on a visible display before this is accepted there.

## Review fixes

Three faults found in review are fixed in shared code, each with a test that fails without the fix.

- **Mixed reading directions.** A row was filled by one edge moving in the paragraph's direction,
  so a right-to-left word inside a left-to-right line (or the reverse) barely filled during its
  own cue and was swept on the next one. A row that mixes directions is now shared out between
  its runs: each run has its own images, cut from the row's, and its own timeline in its own
  direction. A row that reads one way is unchanged: one region over its whole width. The shared
  rendering test sings `go אבגדהו now` and checks that half-way through the Hebrew cue the word is
  sung from its right edge to about its middle.
- **One fallback.** While a native presenter declined a line, the line was drawn twice in the
  window: by the hand-over copy and by each native row's own fallback. The native rows now draw
  nothing in the window; the hand-over copy stays until every row shows natively and returns if
  one stops. The test offers the line to a presenter that always declines and compares the
  pixels with the window drawing alone.
- **Break dots only with word timing.** Dots were derived from line times alone, so line-synced
  lyrics with a late first line showed dots during the introduction, and television lost its
  first-line emphasis there. Breaks now exist only when the displayed lines carry word timing.

## Known limitation: Android 8 to 9

The Android presenter uses `SurfaceControl` transactions, which exist from Android 10 (API 29).
On Android 8, 8.1 and 9 (API 26 to 28) no presenter is installed, so Words mode lights each word
at once when it starts, with no gradual fill, soft edge, lift or glow. Break dots light one at a
time. This is the same stepped presentation used under reduced motion. A continuous fill drawn by
the window on those versions would repaint the lyrics for the whole of every held word, which is
the cost this work set out to avoid, so it is left out on purpose.

macOS probe after these fixes, same window and settings as above: static 0.89% CPU with 0 window
frames, word fill 0.94% with 0, scrolling lyrics 11.0% with 102. All three read higher than the
earlier run, static included, so the host was busier; the word fill still matches the static
window and repaints nothing. Not rechecked after these fixes: the television emulator, Linux and
Windows. Mixed-direction rows were checked only in the shared rendering test, not on a device.
