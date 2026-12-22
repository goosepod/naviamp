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

## Not measured

- Windows, Linux, Android, iOS and tvOS presenters. The change uses only the existing layer
  contract, but each adapter samples reveal timelines its own way and needs its own run.
- Hidden, minimized, restored and resized states with lyrics showing. The probe's lifecycle phases
  do not include the lyrics fixture yet.
- GPU and WindowServer cost.
- The real application with a real word-synced track.
