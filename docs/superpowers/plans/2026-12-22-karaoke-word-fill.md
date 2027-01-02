# Gradual Word Fill for Word-Synced Lyrics Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Each word of the active word-synced lyric line fills in reading direction over the time it is sung, without redrawing the Compose window per frame.

**Architecture:** Pure timeline maths turns word cues plus measured word positions into one reveal timeline per visual row. A composable renders each row once as a dim and a bright bitmap and presents them through the existing `NaviampAnimatedRaster` reveal layers, so native compositors move the boundary. A predictor keeps one submission alive across routine position updates.

**Tech Stack:** Kotlin Multiplatform, Compose Multiplatform, existing `NaviampRasterLayer` / `NaviampLayerMotion` contract in `core/ui`.

**Spec:** `docs/superpowers/specs/2026-12-22-karaoke-word-fill-design.md`

## Global Constraints

- All production code in `core/ui/src/commonMain`. No Android, Desktop or iOS production file changes.
- No relayout or annotated-string rebuild per tick or per frame.
- No new user-facing strings, settings, or storage.
- Reduced motion: words light at once at their start, as today.
- Line-synced and plain lyrics unchanged.
- No AI or tool names in commits, branch or docs.

## Review Focus

- A cue with no end time and no later cue: the word lights at its start and never animates backwards.
- Overlapping or out-of-order cue times: the edge never moves backwards and motion times stay strictly increasing (`NaviampLayerMotion` requires it).
- A line whose text is narrower than a pixel or measured at zero width: no bitmap or motion is created and nothing crashes.
- Seeking backwards inside the active line: the fill returns to the earlier word immediately.
- The active line changing while a popup is open (shared fallback in use): the line still shows the right fill.

---

### Task 1: Row timeline maths

**Files:**
- Create: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampKaraokeTimeline.kt`
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampLyricsUi.kt` (extract cue range resolution)
- Test: `core/ui/src/commonTest/kotlin/app/naviamp/ui/NaviampKaraokeTimelineTest.kt`

**Interfaces — produces:**

```kotlin
/** A timed word resolved to a character range of the line text. Times are lyric time (no offset). */
internal data class NaviampKaraokeWord(val start: Int, val endExclusive: Int, val startMillis: Long, val endMillis: Long)
internal fun NaviampLyricLineUi.karaokeWords(): List<NaviampKaraokeWord>

/** One word's part on one visual row, in row pixels along the reading direction's x axis. */
internal data class NaviampKaraokeRowSpan(val startMillis: Long, val endMillis: Long, val startX: Float, val endX: Float)

/** Edge position as a fraction of row width over lyric time. Bright text is before the edge (after it when rightToLeft). */
internal data class NaviampKaraokeRowTimeline(val timesMillis: List<Long>, val edges: List<Float>, val rightToLeft: Boolean) {
    fun edgeAt(positionMillis: Long): Float
    /** Current edge and the motion still to play, or null motion when paused or finished. */
    fun presentation(positionMillis: Long, playing: Boolean): Pair<Float, NaviampLayerMotion?>
}

internal fun naviampKaraokeRowTimeline(
    spans: List<NaviampKaraokeRowSpan>, width: Float, rightToLeft: Boolean,
    emptyRowAtMillis: Long, stepped: Boolean,
): NaviampKaraokeRowTimeline
```

Rules: `karaokeWords` end time is `cue.endMillis ?: next cue start ?: line.endMillis ?: start`; cues without a start or a resolvable range are dropped. In `naviampKaraokeRowTimeline` the first span starts at the leading edge (0, or 1 when RTL) and the last ends at the trailing edge; times are forced strictly increasing by dropping points that do not advance time while keeping the furthest edge; edges are clamped monotonic; a span with `endMillis <= startMillis`, or any span when `stepped`, is a jump over 1 ms at its start; no spans gives a jump at `emptyRowAtMillis`. Edges are `x / width` coerced to 0..1.

- [ ] Tests (names and what they assert): `wordFillsLinearlyAcrossItsDuration` (span 1000–4000 ms, x 0–90 of 100: edge 0 at 1000, 0.5 of the way at 2500, trailing edge 1 at 4000); `gapBetweenWordsSweepsTheSpace`; `overlappingCuesNeverMoveBackwards` (times strictly increasing, edges non-decreasing); `missingEndTimeSteps`; `steppedLightsWholeWordAtStart`; `rightToLeftRunsFromOneToZero`; `emptyRowFlipsAtGivenTime`; `presentationWhilePausedHasNoMotion`; `presentationMidWordStartsAtCurrentEdge` (motion first value equals edge, first time 0); `presentationAfterEndIsComplete`; `karaokeWordsResolveRepeatedWordsInOrder`; `karaokeWordsDropUnresolvableCues`.
- [ ] Run `./gradlew :core:ui:jvmTest --tests "app.naviamp.ui.NaviampKaraokeTimelineTest"` and see them fail.
- [ ] Implement. Move `resolveCueRange` and its helpers so `karaokeWords` and `karaokeHighlightSegments` share them.
- [ ] Run the new test and `NaviampLyricsUiTest`; both pass.
- [ ] Commit.

### Task 2: Clock predictor

**Files:**
- Modify: `NaviampKaraokeTimeline.kt`
- Test: `NaviampKaraokeTimelineTest.kt`

**Interfaces — produces:**

```kotlin
/** Keeps a submitted timeline while reported positions match its own prediction. */
internal class NaviampKaraokeClock(private val toleranceMillis: Long = 80L) {
    var revision = 0L; private set
    /** Returns the lyric-time position the current submission is anchored to at [elapsedMillis]. */
    fun update(positionMillis: Long, playing: Boolean, elapsedMillis: Long): Long
}
```

- [ ] Tests: `steadyPlaybackKeepsRevision` (reports matching prediction within 80 ms leave `revision` unchanged); `seekStartsNewRevision` (forward and backward); `pauseAndResumeStartNewRevisions`; `pausedPositionDoesNotAdvance`.
- [ ] Fail, implement, pass, commit.

### Task 3: Karaoke line composable

**Files:**
- Create: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampKaraokeLineText.kt`
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampNowPlayingUi.kt` (`CenteredLyricLine`, `CenteredLyricsList`, `LyricsPanel`; delete `karaokeAnnotatedString`)
- Modify: `NaviampLyricsUi.kt` and `NaviampLyricsUiTest.kt` (remove `karaokeHighlightRevision` and its tests)
- Test: `core/ui/src/jvmTest/kotlin/app/naviamp/ui/NaviampCenteredLyricsUiTest.kt`

**Interfaces — produces:**

```kotlin
@Composable
internal fun NaviampKaraokeLineText(
    line: NaviampLyricLineUi, style: TextStyle, pendingColor: Color, completedColor: Color,
    positionMillis: () -> Long?,   // playback position; offset applied inside
    offsetMillis: Int, playing: Boolean, opacity: () -> Float, modifier: Modifier = Modifier,
)
```

Behaviour: `BoxWithConstraints` gives the width; measure once per (text, style, width, density, direction); per visual row build spans from `karaokeWords()` intersected with the row's character range (time split by character count), using `getHorizontalPosition`; render one dim and one bright `ImageBitmap` per row; one `NaviampAnimatedRaster` per row with two layers (`clipFromStart` on the dim layer, swapped when the row is RTL) built from `presentation(...)`, cached per clock revision; `revealStarted` set at build time. Total size equals the measured layout size. `LocalNaviampRasterOpacity` is provided as parent opacity × `opacity()`, and the same value is applied with `graphicsLayer` for the shared fallback. `stepped = naviampReducedMotion()`. `CenteredLyricsList` gains `playing: Boolean = false`. Semantics text stays `line.text`.

- [ ] Test `activeWordSyncedLineKeepsItsBoundsAndFillsGradually`: a list whose active line has two cues (0–2000 ms, 2000–4000 ms) is laid out; its bounds equal those of the same line without cues (±0.5 px); captured at position 1000 ms the bright colour is present left of the first word's midpoint and absent right of it; at 3000 ms the first word is fully bright.
- [ ] Fail, implement, pass; run all `core:ui` lyric tests.
- [ ] Compile `core:ui` for Android and iOS (`./gradlew :core:ui:compileDebugKotlinAndroid :core:ui:compileKotlinIosSimulatorArm64`, or the project's equivalent task names).
- [ ] Commit.

### Task 4: Probe, measurement and app check

**Files:**
- Modify: `core/ui/src/jvmTest/kotlin/app/naviamp/ui/NaviampPlayerAnimationProbe.kt` (phases `lyrics`, `lyrics-combined`)
- Create: `docs/performance/karaoke-word-fill-24.md`

- [ ] Add a synthetic word-synced lyric list driven by a monotonic clock to the probe, shown in the new phases only.
- [ ] Run `./gradlew :core:ui:playerAnimationProbe` with `NAVIAMP_PROBE_PHASES=static,lyrics,combined,lyrics-combined` in the native-presenter mode and in the shared fallback; record CPU and parent frames, window size, scale and refresh rate. Budget: the `lyrics` phase within noise of `static` with zero parent frames on the native presenter.
- [ ] Run the desktop app with a word-synced track; check fill, pause, seek, offset, resize, hide and restore by eye.
- [ ] Write the results document and commit.

### Task 5: Television lyric list (only after Task 4 meets its budget)

**Files:**
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampTelevisionContent.kt` (`TelevisionLyrics`)

- [ ] Use `NaviampKaraokeLineText` for the active line once its size emphasis has settled, when the line has cues; verify with the television workflow tests and commit.
