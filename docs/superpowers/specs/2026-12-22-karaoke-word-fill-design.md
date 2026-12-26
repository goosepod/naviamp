# Gradual word fill for word-synced lyrics (#24)

## Intent

Word-synced lyrics light a whole word the instant it starts. Each word should instead fill in
reading direction over the time it is sung, so a word held for three seconds takes three seconds to
fill. The reference for look and feel is Apple Music. The feature must not raise the player's CPU
baseline: the animation rules in `AGENTS.md` apply in full.

## Goals

- Continuous per-word fill in the existing Words display mode, in Now Playing on phone, tablet and
  desktop (compact and large lyric presentations).
- Correct after seek, pause, resume, lyrics-offset change and playback clock correction.
- Works across wrapped rows and right-to-left rows.
- Reduced motion keeps today's behaviour: a word lights at once when it starts.
- The lyrics panel stops polling the playback position; it wakes when the active line changes.
- No new setting, no new strings, no storage or settings-export change.

## Non-goals

- Line-synced and plain lyrics do not change.
- Glow, lift and other emphasis on long-held words are a later step.
- The television lyric list had no word highlight. It gets the same fill: the active line is laid
  out at full size, grows to it, and shows unsung words at half strength because television text
  colors are all the primary color.
- Lyric text shows a full-width apostrophe beside a Latin letter as a plain apostrophe.

## Anti-goals

- Rebuilding or re-laying out text per playback tick or per frame. The earlier attempt did this and
  overwhelmed native text cleanup on Desktop.
- Driving the fill by redrawing the Compose window every frame. The redraw investigation
  (`docs/performance/animation-redraw-investigation-2026-09-16.md`) measured roughly 15–25% of a
  core for any continuous in-window animation on desktop.

## Approaches

1. **Recolour spans per tick.** Rebuild the annotated string with a partial colour boundary. This is
   the earlier attempt; it relays out text continuously. Rejected.
2. **Draw the boundary in Compose at draw time.** Lay out once, draw dim text, then bright text
   through a moving clip or gradient. No relayout, but every frame redraws the parent window, which
   is the cost the raster pipeline was built to remove. Rejected as the primary path.
3. **Cached rasters with a compositor reveal (chosen).** Render each visual row of the active line
   twice, dim and bright, once. Present both through `NaviampAnimatedRaster` with one reveal
   timeline per row, the same mechanism as the waveform's played and unplayed halves. Native
   compositors move the boundary; Compose neither recomposes nor redraws. Platforms without a
   native presenter light each word at once, as before: measured, a continuous fill on the shared
   fallback cost 23% of a core (`docs/performance/karaoke-word-fill-24.md`).

Approach 3 uses only what the raster layer contract already offers, so no platform adapter changes.

### Consequence: the fill edge is hard, not soft

The layer contract reveals with a straight clip. A true gradient edge would need a mask capability
in every native adapter, and Android's and X11's presentation paths have no gradient mask. The first
version therefore has a crisp edge. A feathered edge can be approximated later inside the same
contract by stacking a few intermediate-colour copies whose reveal edges are a pixel or two apart;
that belongs with the flourish step and must be measured separately.

## Design

All code is in `core/ui` `commonMain`.

**Timeline (pure, unit tested).** For one visual row: the words that fall on it, each with start
time, end time, start x and end x. Words that wrap across rows are split by character count, with
time divided in proportion. The row timeline is a list of (lyric time, edge fraction of row width)
points: the edge is at a word's start x when the word starts and at its end x when it ends, and
moves linearly between points, so gaps between words sweep the space and punctuation between them.
The first word on a row starts from the row's leading edge and the last ends at its trailing edge,
so unmatched leading and trailing characters are covered. A row with no timed words flips when the
preceding word ends. Times are forced strictly increasing and the edge monotonic, so malformed or
overlapping cues cannot move the fill backwards. A word with no usable end time, and every word
under reduced motion, is a step at its start. Right-to-left rows run the edge from 1 to 0 and swap
which layer is clipped from the start.

Word character ranges come from the same cue-range resolution `karaokeHighlightSegments` uses
(byte offsets first, then text search), extracted so both share it.

**Presentation.** From a timeline, a lyric-time position and the playing flag: the current edge and
the remaining motion from now (`NaviampLayerMotion`), or no motion when paused or finished. One
submission normally covers the whole line.

**Clock.** A small predictor, like the waveform's, keeps the submitted timeline while reported
positions agree with its own prediction within a tolerance. Seek, pause, resume, offset change or
real drift start a new submission. Routine position updates therefore cause no native work.

**Composable.** `NaviampKaraokeLineText` measures the line once for its width and style, renders
one dim and one bright bitmap per row, and stacks one raster region per row at the row's measured
position, with the same total size as the `Text` it replaces so the list does not shift.
`CenteredLyricLine` uses it for the active line when the line has word cues; otherwise it is
unchanged. The line's crossfade drives the regions' opacity. Semantics stay on the line as plain
text. `karaokeHighlightRevision` and the per-word recolouring it served are removed.

## Verification

- Common tests for the timeline, presentation and clock, including wrap, gaps, overlap, missing end
  times, right-to-left, seek, pause and offset.
- A rendered test that the active word-synced line keeps the same height and centre as before and
  that pixels at a word's midpoint change part-way through the word.
- A lyrics phase in the desktop player animation probe: static, word fill, and word fill combined
  with marquee and waveform; process CPU and parent frames recorded under `docs/performance`.
- The fill checked by eye in the running app, including pause, seek, offset, resize, hide and
  restore.

## Left to the builder

File and function names, tolerance value, and how the probe drives a synthetic lyric clock.
