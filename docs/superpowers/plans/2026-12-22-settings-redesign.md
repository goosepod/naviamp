# Settings Redesign (#878) Implementation Plan

**Goal:** Regroup Naviamp's existing settings into ten categories with an adaptive one-pane or
sidebar layout and local search on non-TV layouts, and make the TV sheet a predictable
root → category → choice flow.

**Architecture:** A shared catalog of setting definitions (stable IDs, text, availability, value
summary) is the index for search, restore, highlight and parity. Pages and TV rows stay hand-built
from new shared row components, each tagged with its setting ID. One navigation state holder and
one derived presentation (single pane, compact sidebar, wide sidebar, television) replace the
per-page enums.

**Tech Stack:** Kotlin Multiplatform, Compose Multiplatform, compose resources, `kotlin.test`,
Compose UI test (`core/ui/src/renderedTest`, `core/ui/src/jvmTest`).

**Spec:** `docs/superpowers/specs/2026-12-22-settings-redesign-design.md`. Requirements source:
[goosepod/naviamp#878](https://github.com/goosepod/naviamp/issues/878). Read both before any task.

## Global Constraints

- All production code is common Kotlin: `core/ui/src/commonMain` (package `app.naviamp.ui`) or
  `core/domain/src/commonMain`. No file under `apps/` or `platforms/` changes. If one must, stop
  and state the native boundary in one sentence first (`AGENTS.md`, Mandatory Placement Test).
- No change to `InterfaceSettings`, `PlaybackSettings`, `CacheSettings`, storage keys, defaults,
  normalization, `SettingsSyncDocument` or sync mapping. Existing tests in `core/domain` and
  `NaviampCoreSettingsValueStoreTest` must pass unmodified.
- Every new user-facing string goes in `core/ui/src/commonMain/composeResources/values/strings.xml`
  and all 16 translations: ar, de, es, fr, hi, id, it, ja, ko, nl, pl, pt-rBR, ru, tr, uk, zh-rCN.
  Reuse an existing key when the text is unchanged. New keys use the prefix `settings3_`.
- Width thresholds, measured inside the Settings area: under 760 dp single pane, 760–969 dp
  compact sidebar, 970 dp and up wide sidebar.
- Touch targets at least 48 dp (`NaviampMinimumTouchTarget`). Group cards rounded 14–16 dp.
- Crossfade lengths offered: 3, 5, 8, 12 s. Stored range stays 0–12.
- Branch `feature/878-settings-redesign` from `main`. One pull request. Commit subjects end with
  `(#878)`. Push only with
  `git push origin feature/878-settings-redesign`, and only when the owner asks.
- Test commands: `./gradlew :core:ui:jvmTest --tests "<pattern>"`,
  `./gradlew :core:domain:jvmTest --tests "<pattern>"`. Cross-target gate, run at the end of every
  task that adds common code:
  `./gradlew verifyCoreFirstArchitecture :core:domain:jvmTest :core:ui:jvmTest :core:ui:testAndroidHostTest :core:presentation:jvmTest :core:ui:compileKotlinIosSimulatorArm64`
  (confirm the iOS compile task name with `./gradlew :core:ui:tasks --all | grep -i compileKotlinIos`).

## Review Focus

Each line is pinned by a test in the task named.

1. A stored crossfade length off the offered steps (7 s from an import) is shown as 7 s and is
   not rewritten until the user drags the slider. Task 2 and Task 7.
2. A setting or category that becomes unavailable while it is open or about to be restored
   (Connect controller goes away, capability lost) falls back to the nearest parent instead of a
   blank page. Task 4.
3. A query that is empty, only spaces or punctuation, or hundreds of characters long returns no
   results without error and never writes a setting. Task 13.
4. Crossing a width threshold while a text draft is being edited (device name, background hex
   color) keeps the draft, the focus and the page. Task 6.
5. Changing language while search results are open rebuilds the index and keeps the same result
   IDs selected. Task 14.

## File Structure

New files, all in `core/ui/src/commonMain/kotlin/app/naviamp/ui/` unless noted:

| File | Responsibility |
| --- | --- |
| `core/domain/src/commonMain/kotlin/app/naviamp/domain/settings/PlaybackTransitionPolicy.kt` | Transition mode and the Strict / Crossfade conflict rule |
| `NaviampSettingsCatalog.kt` | Groups, categories, sections, setting IDs, definitions, availability context |
| `NaviampSettingsPresentation.kt` | Presentation derived from width and surface |
| `NaviampSettingsNavigation.kt` | Destination stack, anchors, expanded sections, query, Back rule, saver |
| `NaviampSettingsRows.kt` | Group card and the category, toggle, choice, slider, disclosure, action, link rows |
| `NaviampSettingsShell.kt` | Header, search field, sidebar, single-pane and two-pane frames |
| `NaviampSettingsSearch.kt` | Index entries, normalization, ranking |
| `NaviampSettingsSearchUi.kt` | Results list, empty state, shortcut |
| `NaviampSettings<Category>Page.kt` (ten files) | One hand-built page per category |

Modified: `NaviampSettingsUi.kt` (shrinks to shared entry and the dedicated editors),
`NaviampTelevisionSettings.kt`, `NaviampSharedModels.kt`, `NaviampWindowUi.kt`,
`NaviampPlaybackProfileUi.kt`, `NaviampLanguage.kt`,
`core/presentation/.../NaviampCoreCommand.kt`, `NaviampCoreSettingsController.kt`,
`NaviampCoreActionGraph.kt`, the string files, and the settings tests.

---

### Task 0: Branch and references

**Files:**
- Create: `docs/design/settings/{phone,compact,tablet,desktop,tv-menu,tv-playback}.png`
- Add: this plan and the spec

- [ ] **Step 1:** Confirm the working tree's karaoke changes are committed or stashed by the
  owner. Do not stash or discard them yourself. Then `git switch -c feature/878-settings-redesign main`.
- [ ] **Step 2:** Bring the six renders over:
  `git checkout ea6a92bfd7533704a3b634f524d079fa2326e5ec -- docs/design/settings`
- [ ] **Step 3:** Commit the renders, spec and plan by path:
  `git commit -m "Add Settings redesign references, design and plan (#878)" -- docs/design/settings docs/superpowers/specs/2026-12-22-settings-redesign-design.md docs/superpowers/plans/2026-12-22-settings-redesign.md`

### Task 1: Settings inventory

**Files:**
- Create: `docs/verification/878-settings-inventory.md`

**Interfaces:**
- Produces: the row-by-row source of truth every later task checks against. Each row gets the
  setting ID that Task 3 will declare.

- [ ] **Step 1:** Read every section composable in `NaviampSettingsUi.kt`,
  `NaviampFontSettingsUi.kt`, `NaviampHomeSectionSettings.kt`, `NaviampConnectionUi.kt`,
  `NaviampConnectDevicesPanels.kt`, `NaviampDebugLogUi.kt` and every row in
  `NaviampTelevisionSettings.kt`.
- [ ] **Step 2:** Write one table per current category with columns: control, string key, control
  kind, condition (capability, platform, parent setting), old path, new category, new section,
  setting ID, on TV (yes/no and TV category). Follow the spec's "Where each control goes" table.
  IDs are lowercase dotted: `<category>.<name>`, for example `playback.transition`,
  `playback.crossfade_length`, `audio_quality.sample_rate_matching`, `downloads.storage_budget`.
  A complex editor is one row and one ID (`playback.equalizer`, `library.radio_djs`,
  `library.home_sections`, `servers.connections`, `app.keyboard_shortcuts`, `appearance.font`).
- [ ] **Step 3:** List separately any control the spec's table does not place, with the placement
  chosen by the same logic. These go in the pull request description for the owner.
- [ ] **Step 4:** Commit: `git commit -m "Record the Settings inventory and destination map (#878)" -- docs/verification/878-settings-inventory.md`

### Task 2: Transition and conflict policy

**Files:**
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/settings/PlaybackTransitionPolicy.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/settings/PlaybackTransitionPolicyTest.kt`

**Interfaces:**
- Produces:

```kotlin
enum class PlaybackTransitionMode { Off, Gapless, Crossfade }
val PlaybackSettings.transitionMode: PlaybackTransitionMode
val PlaybackCrossfadeLengths: List<Int>            // 3, 5, 8, 12
const val DefaultCrossfadeSeconds: Int             // 5

enum class PlaybackTransitionResolution { TurnCrossfadeOff, MatchingSmart, MatchingDisabled }

sealed interface PlaybackTransitionChange {
    data class Apply(val settings: PlaybackSettings) : PlaybackTransitionChange
    data class NeedsChoice(
        val proposed: PlaybackSettings,
        val options: List<PlaybackTransitionResolution>,
    ) : PlaybackTransitionChange
}

fun PlaybackSettings.proposeSampleRateMatching(matching: SampleRateMatching): PlaybackTransitionChange
fun PlaybackSettings.proposeCrossfadeSeconds(seconds: Int): PlaybackTransitionChange
fun PlaybackSettings.proposeTransitionMode(
    mode: PlaybackTransitionMode,
    lastCrossfadeSeconds: Int = DefaultCrossfadeSeconds,
): PlaybackTransitionChange
fun PlaybackTransitionChange.NeedsChoice.resolve(resolution: PlaybackTransitionResolution): PlaybackSettings
```

- [ ] **Step 1: Write the failing tests**

```kotlin
class PlaybackTransitionPolicyTest {
    private val crossfading = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5)
    private val strict = PlaybackSettings(gaplessEnabled = true, sampleRateMatching = SampleRateMatching.Strict)

    @Test fun modeIsDerivedFromStoredFields() {
        assertEquals(PlaybackTransitionMode.Crossfade, crossfading.transitionMode)
        assertEquals(PlaybackTransitionMode.Gapless, PlaybackSettings(gaplessEnabled = true).transitionMode)
        assertEquals(PlaybackTransitionMode.Off, PlaybackSettings(gaplessEnabled = false).transitionMode)
    }

    @Test fun strictWhileCrossfadingNeedsAChoiceAndResolvesToNoCrossfade() {
        val change = crossfading.proposeSampleRateMatching(SampleRateMatching.Strict)
        change as PlaybackTransitionChange.NeedsChoice
        assertEquals(listOf(PlaybackTransitionResolution.TurnCrossfadeOff), change.options)
        val applied = change.resolve(PlaybackTransitionResolution.TurnCrossfadeOff)
        assertEquals(SampleRateMatching.Strict, applied.sampleRateMatching)
        assertEquals(0, applied.crossfadeDurationSeconds)
    }

    @Test fun crossfadeWhileStrictOffersSmartOrDisabled() {
        val change = strict.proposeCrossfadeSeconds(8)
        change as PlaybackTransitionChange.NeedsChoice
        assertEquals(
            listOf(PlaybackTransitionResolution.MatchingSmart, PlaybackTransitionResolution.MatchingDisabled),
            change.options,
        )
        val applied = change.resolve(PlaybackTransitionResolution.MatchingSmart)
        assertEquals(SampleRateMatching.Smart, applied.sampleRateMatching)
        assertEquals(8, applied.crossfadeDurationSeconds)
        assertFalse(applied.gaplessEnabled)
    }

    @Test fun choosingCrossfadeModeSeedsFiveSecondsWhenNoneStored() {
        val change = PlaybackSettings(gaplessEnabled = true).proposeTransitionMode(PlaybackTransitionMode.Crossfade)
        change as PlaybackTransitionChange.Apply
        assertEquals(5, change.settings.crossfadeDurationSeconds)
        assertFalse(change.settings.gaplessEnabled)
    }

    @Test fun offWritesGaplessOffAndZeroSeconds() {
        val change = crossfading.proposeTransitionMode(PlaybackTransitionMode.Off) as PlaybackTransitionChange.Apply
        assertFalse(change.settings.gaplessEnabled)
        assertEquals(0, change.settings.crossfadeDurationSeconds)
    }

    @Test fun anOffStepStoredLengthIsLeftAlone() {
        val imported = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 7)
        assertEquals(PlaybackTransitionMode.Crossfade, imported.transitionMode)
        val same = imported.proposeTransitionMode(PlaybackTransitionMode.Crossfade) as PlaybackTransitionChange.Apply
        assertEquals(7, same.settings.crossfadeDurationSeconds)
    }

    @Test fun nonConflictingChangesApplyDirectly() {
        assertIs<PlaybackTransitionChange.Apply>(crossfading.proposeSampleRateMatching(SampleRateMatching.Smart))
        assertIs<PlaybackTransitionChange.Apply>(strict.proposeCrossfadeSeconds(0))
    }
}
```

- [ ] **Step 2:** Run `./gradlew :core:domain:jvmTest --tests "*PlaybackTransitionPolicyTest*"`. Expected: fails to compile.
- [ ] **Step 3:** Implement the file to the signatures above. The existing dialog behavior at
  `NaviampSettingsUi.kt` 4056–4135 and 4502–4557 is the reference for what each resolution writes.
- [ ] **Step 4:** Run the test. Expected: PASS.
- [ ] **Step 5:** Commit: `Add a shared rule for transitions and the sample rate conflict (#878)`.

### Task 3: Category model and catalog

**Files:**
- Create: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampSettingsCatalog.kt`
- Modify: `NaviampSettingsUi.kt` (rename the existing `NaviampSettingsCategory` enum and its uses
  to `NaviampLegacySettingsCategory`, `internal`), `NaviampSharedModels.kt`, `NaviampLanguage.kt`,
  `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCoreCommand.kt`,
  `NaviampCoreSettingsController.kt`, `NaviampCoreActionGraph.kt` (compile against the rename only)
- Modify: `strings.xml` and 16 translations
- Test: `core/ui/src/commonTest/kotlin/app/naviamp/ui/NaviampSettingsCatalogTest.kt`

**Interfaces:**
- Produces:

```kotlin
enum class NaviampSettingsGroup(val title: StringResource) { Listening, Personalization, System }

enum class NaviampSettingsCategory(
    val id: String, val group: NaviampSettingsGroup,
    val title: StringResource, val subtitle: StringResource, val icon: ImageVector,
) {
    Playback, AudioQuality, DownloadsCache,              // Listening
    Appearance, NowPlayingLyrics, LibraryRadio,          // Personalization
    ServersLibraries, ConnectedDevices, AppLanguage, AboutDiagnostics, // System
}

data class NaviampSettingsSection(val id: String, val category: NaviampSettingsCategory, val title: StringResource?)

@JvmInline value class NaviampSettingId(val value: String)

enum class NaviampSettingControl { Toggle, Choice, Slider, Action, Destination }

data class NaviampSettingsContext(
    val capabilities: NaviampShellCapabilitiesUi,
    val television: Boolean,
    val connectAvailable: Boolean,
    val screenAwakeAvailable: Boolean,
    val interfaceSettings: InterfaceSettings,
    val playback: PlaybackSettings,
    val cache: CacheSettings,
)

data class NaviampSettingDefinition(
    val id: NaviampSettingId,
    val section: NaviampSettingsSection,
    val title: StringResource,
    val summary: StringResource? = null,
    val aliases: List<StringResource> = emptyList(),
    val control: NaviampSettingControl,
    val advanced: Boolean = false,
    val private: Boolean = false,
    val televisionCategory: TelevisionSettingsCategory? = null,
    val dependsOn: NaviampSettingId? = null,
    val dependencyExplanation: StringResource? = null,
    val available: (NaviampSettingsContext) -> Boolean = { true },
    val enabled: (NaviampSettingsContext) -> Boolean = { true },
    val value: (NaviampSettingsContext) -> NaviampLabel? = { null },
)

object NaviampSettingsCatalog {
    val definitions: List<NaviampSettingDefinition>
    fun definition(id: NaviampSettingId): NaviampSettingDefinition?
    fun categories(context: NaviampSettingsContext): List<NaviampSettingsCategory>
    fun available(context: NaviampSettingsContext): List<NaviampSettingDefinition>
    fun inCategory(category: NaviampSettingsCategory, context: NaviampSettingsContext): List<NaviampSettingDefinition>
}
```

  One `val` per ID is exposed on a `NaviampSettingIds` object (`NaviampSettingIds.PlaybackTransition`
  and so on) so pages and tests never retype a string.

- [ ] **Step 1: Write the failing tests**

```kotlin
class NaviampSettingsCatalogTest {
    private val phone = NaviampSettingsContext(/* defaults, television = false, connectAvailable = false */)

    @Test fun categoriesAreInGroupOrder() {
        assertEquals(
            listOf("playback", "audio_quality", "downloads_cache", "appearance", "now_playing_lyrics",
                "library_radio", "servers_libraries", "app_language", "about_diagnostics"),
            NaviampSettingsCatalog.categories(phone).map { it.id },
        )
    }
    @Test fun connectedDevicesAppearsOnlyWhenConnectIsAvailable() { /* connectAvailable = true adds "connected_devices" after servers_libraries */ }
    @Test fun idsAreUnique() { assertEquals(definitions.size, definitions.map { it.id }.toSet().size) }
    @Test fun everyInventoryIdIsDefined() { /* the ID column of docs/verification/878-settings-inventory.md, copied into a list in this test */ }
    @Test fun mobileQualityNeedsTheCapability() { /* audio_quality.mobile_data absent unless showMobileNetworkQuality */ }
    @Test fun keyboardShortcutsNeedADesktopPlatform() { /* desktopShortcutPlatform != null */ }
    @Test fun advancedAudioHoldsMatchingAndResampling() { /* advanced == true for exactly those two in AudioQuality */ }
    @Test fun secretsAreMarkedPrivate() { /* fanart key, device name, connection destination */ }
    @Test fun crossfadeLengthDependsOnTransition() {
        val d = NaviampSettingsCatalog.definition(NaviampSettingIds.PlaybackCrossfadeLength)!!
        assertEquals(NaviampSettingIds.PlaybackTransition, d.dependsOn)
    }
    @Test fun currentValuesComeFromStoredState() { /* transition value label is Crossfade for crossfadeDurationSeconds = 5 */ }
}
```

- [ ] **Step 2:** Run `./gradlew :core:ui:jvmTest --tests "*NaviampSettingsCatalogTest*"`. Expected: fails to compile.
- [ ] **Step 3:** Rename the old enum to `NaviampLegacySettingsCategory` everywhere it is used.
  Build `:core:ui` and `:core:presentation` to confirm the rename alone compiles.
- [ ] **Step 4:** Implement `NaviampSettingsCatalog.kt` with one definition per inventory row.
  Availability predicates copy the conditions in the inventory. Add strings: three group titles,
  ten category titles and subtitles (texts from `phone.png`: "Transitions, volume and equalizer",
  "Streaming and audio output", "Offline music and temporary files", "Background, font and
  artwork", "Player controls, lyrics and gestures", "Home, albums, artists and radio DJs", "Music
  sources and active library", "Naviamp Connect and trusted devices"; App & language: "Language,
  shortcuts, updates and sync"; About & diagnostics: "Version, logs and local data"), section
  titles ("Between songs", "Volume & sound", "Playback defaults", "Queue & controls", "Streaming
  quality", "Audio output", "Advanced audio", "Downloads", "Temporary cache"), and the three
  renamed labels ("Transition", "Crossfade length", "Loudness leveling") with their summaries from
  the renders.
- [ ] **Step 5:** Run the test and `python3 scripts/validate-translations.py`. Expected: PASS, no missing keys.
- [ ] **Step 6:** Commit: `Define the shared Settings catalog and categories (#878)`.

### Task 4: Presentation and navigation state

**Files:**
- Create: `NaviampSettingsPresentation.kt`, `NaviampSettingsNavigation.kt`
- Test: `core/ui/src/commonTest/kotlin/app/naviamp/ui/NaviampSettingsPresentationTest.kt`,
  `NaviampSettingsNavigationTest.kt`

**Interfaces:**
- Consumes: Task 3 catalog types.
- Produces:

```kotlin
enum class NaviampSettingsPresentation { SinglePane, CompactSidebar, WideSidebar, Television }

fun naviampSettingsPresentation(
    availableWidthDp: Float,
    television: Boolean,
    fontScale: Float = 1f,
): NaviampSettingsPresentation
// Compact from 760, wide from 970. Falls back to SinglePane when
// availableWidthDp - sidebarWidth < NaviampSettingsMinimumDetailWidthDp * fontScale.

sealed interface NaviampSettingsDestination {
    data object Root : NaviampSettingsDestination
    data class Category(val category: NaviampSettingsCategory) : NaviampSettingsDestination
    data class Nested(val category: NaviampSettingsCategory, val setting: NaviampSettingId) : NaviampSettingsDestination
    data object SearchResults : NaviampSettingsDestination
}

class NaviampSettingsNavigationState {
    val stack: List<NaviampSettingsDestination>
    val current: NaviampSettingsDestination
    val query: String
    val highlighted: NaviampSettingId?
    val expandedSections: Set<String>
    fun selectedCategory(presentation: NaviampSettingsPresentation): NaviampSettingsCategory?  // Playback default in two-pane
    fun openCategory(category: NaviampSettingsCategory)
    fun openNested(setting: NaviampSettingId)
    fun openSetting(setting: NaviampSettingId)        // category + expand section + highlight
    fun setQuery(text: String)                        // non-blank pushes SearchResults once; blank pops it
    fun toggleSection(sectionId: String)
    fun rememberAnchor(setting: NaviampSettingId)
    fun anchorFor(destination: NaviampSettingsDestination): NaviampSettingId?
    fun registerPendingCancel(cancel: (() -> Unit)?)  // a draft or pending choice
    fun back(presentation: NaviampSettingsPresentation): Boolean   // false = leave Settings
    fun reconcile(context: NaviampSettingsContext)    // drop destinations that are no longer available
    fun clearHighlight()
    companion object { val Saver: Saver<NaviampSettingsNavigationState, Any> }
}
```

- [ ] **Step 1: Write the failing presentation tests**

```kotlin
@Test fun thresholdsAreMeasuredOnTheSettingsArea() {
    fun at(w: Float) = naviampSettingsPresentation(w, television = false)
    assertEquals(SinglePane, at(320f)); assertEquals(SinglePane, at(390f))
    assertEquals(SinglePane, at(600f)); assertEquals(SinglePane, at(759f))
    assertEquals(CompactSidebar, at(760f)); assertEquals(CompactSidebar, at(850f)); assertEquals(CompactSidebar, at(969f))
    assertEquals(WideSidebar, at(970f)); assertEquals(WideSidebar, at(1160f))
}
@Test fun televisionIgnoresWidth() { assertEquals(Television, naviampSettingsPresentation(1920f, television = true)) }
@Test fun largeTextFallsBackToOnePaneNearTheThreshold() {
    assertEquals(SinglePane, naviampSettingsPresentation(780f, television = false, fontScale = 2f))
}
```

- [ ] **Step 2: Write the failing navigation tests**

```kotlin
@Test fun backPopsOneLevelAtATime() { /* Root > Category(Playback) > Nested(equalizer): back, back, then back() == false */ }
@Test fun backCancelsAPendingDraftBeforePopping() { /* registerPendingCancel; first back() calls it and keeps the stack */ }
@Test fun twoPaneDefaultsToPlaybackAndBackLeavesSettings() { /* stack = [Root]; selectedCategory(WideSidebar) == Playback; back(WideSidebar) == false */ }
@Test fun returningToOnePaneShowsThePageWithARouteBack() { /* openCategory(AudioQuality) in WideSidebar; in SinglePane current is Category and back() goes to Root */ }
@Test fun openSettingExpandsItsAdvancedSectionAndHighlights() { /* audio_quality.sample_rate_matching */ }
@Test fun backFromASearchResultRestoresQueryAndAnchor() { /* setQuery("crossfade"); rememberAnchor; openSetting; back -> SearchResults, query kept, anchorFor(SearchResults) kept */ }
@Test fun clearingTheQueryLeavesSearchResults() { }
@Test fun reconcileDropsAnUnavailableCategory() { /* open ConnectedDevices, reconcile(connectAvailable = false) -> Root */ }
@Test fun reconcileFallsBackToTheParentWhenANestedSettingDisappears() { }
@Test fun stateSurvivesSaveAndRestore() { /* Saver round trip keeps stack, query, expandedSections, anchors */ }
```

- [ ] **Step 3:** Run both test classes. Expected: fail to compile.
- [ ] **Step 4:** Implement both files. `NaviampSettingsMinimumDetailWidthDp` and the two sidebar
  widths are private constants; start at 420, 216 and 272 and adjust in Task 6 against the renders.
- [ ] **Step 5:** Run the tests. Expected: PASS.
- [ ] **Step 6:** Commit: `Add Settings navigation state and width-based presentation (#878)`.

### Task 5: Shared row components

**Files:**
- Create: `NaviampSettingsRows.kt`
- Test: `core/ui/src/renderedTest/kotlin/app/naviamp/ui/NaviampSettingsRowsUiTest.kt`

**Interfaces:**
- Produces (all `@Composable`, all `internal`):

```kotlin
fun NaviampSettingsGroupCard(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)
fun NaviampSettingsCategoryRow(category: NaviampSettingsCategory, subtitle: String?, selected: Boolean, compact: Boolean, onClick: () -> Unit)
fun NaviampSettingToggleRow(id: NaviampSettingId, title: String, summary: String?, checked: Boolean, enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit)
fun <T> NaviampSettingChoiceRow(id: NaviampSettingId, title: String, summary: String?, options: List<T>, selected: T, label: @Composable (T) -> String, enabled: Boolean = true, onSelected: (T) -> Unit)
fun NaviampSettingSliderRow(id: NaviampSettingId, title: String, summary: String?, value: Int, steps: List<Int>, valueLabel: String, enabled: Boolean = true, onValueChange: (Int) -> Unit)
fun NaviampSettingDisclosureRow(sectionId: String, title: String, hiddenSummary: String, expanded: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit)
fun NaviampSettingActionRow(id: NaviampSettingId, title: String, summary: String?, value: String? = null, destructive: Boolean = false, onClick: () -> Unit)
fun NaviampSettingLinkRow(target: NaviampSettingsCategory, value: String?, onClick: () -> Unit)
fun Modifier.naviampSettingAnchor(id: NaviampSettingId): Modifier   // testTag(id.value) + bring-into-view + highlight
val LocalNaviampSettingsHighlight: ProvidableCompositionLocal<NaviampSettingId?>
```

- [ ] **Step 1: Write the failing rendered tests** (Compose UI test, following
  `NaviampSettingsCategoryRowTest`): each row is found by `onNodeWithTag(id.value)`; toggle exposes
  `Role.Switch` and its state; slider exposes a value description containing the label ("5 s");
  choice row opens its options and reports the selected one; disclosure row hides its content when
  collapsed and shows `hiddenSummary`; every row is at least 48 dp tall; at 320 dp wide with font
  scale 2 the choice control sits below the label and nothing is clipped; in RTL the chevron is on
  the left.
- [ ] **Step 2:** Run `./gradlew :core:ui:jvmTest --tests "*NaviampSettingsRowsUiTest*"`. Expected: fails to compile.
- [ ] **Step 3:** Implement with existing theme tokens and `NaviampMinimumTouchTarget`. The slider
  takes `steps` and snaps only on drag; it draws a stored value outside `steps` at its true
  position.
- [ ] **Step 4:** Run the test. Expected: PASS.
- [ ] **Step 5:** Commit: `Add shared Settings row components (#878)`.

### Task 6: New shell with every category reachable

**Files:**
- Create: `NaviampSettingsShell.kt`
- Modify: `NaviampSettingsUi.kt` (`NaviampSharedSettingsContent` body), `NaviampSharedModels.kt`
  (`categoryRequest` type), `NaviampCoreCommand.kt`, `NaviampCoreSettingsController.kt`,
  `NaviampCoreActionGraph.kt`
- Test: `core/ui/src/renderedTest/kotlin/app/naviamp/ui/NaviampSettingsShellUiTest.kt`; update
  `NaviampSharedUiLayoutTest`, `NaviampSettingsCategoryRowTest`, `NaviampCoreAppSmokeTest`

**Interfaces:**
- Consumes: Tasks 3–5.
- Produces:

```kotlin
data class NaviampSettingsRequest(val category: NaviampSettingsCategory, val setting: NaviampSettingId? = null)
// NaviampGeneralSettingsUi.categoryRequest: NaviampSettingsRequest?
// NaviampCoreCommand.Settings.ShowCategory(val request: NaviampSettingsRequest)

@Composable internal fun NaviampSettingsShell(
    context: NaviampSettingsContext,
    navigation: NaviampSettingsNavigationState,
    categorySubtitle: @Composable (NaviampSettingsCategory) -> String?,
    page: @Composable (NaviampSettingsCategory) -> Unit,
    nested: @Composable (NaviampSettingsDestination.Nested) -> Unit,
    searchResults: @Composable () -> Unit,
)
```

  Until its page task lands, a category's `page` slot calls the existing section composables:
  ServersLibraries → Source sections without settings sync; AppLanguage → Language, settings sync,
  Updates, Keyboard Shortcuts; Appearance / NowPlayingLyrics / LibraryRadio → the matching
  Experience sub-pages; Playback and AudioQuality → the matching Playback sections;
  DownloadsCache → Downloads then Audio Cache; ConnectedDevices → Devices; AboutDiagnostics →
  About then Debugging.

- [ ] **Step 1: Write the failing rendered tests**
  - At 390 dp: root lists three group labels and the available categories; tapping Playback shows
    the Playback title with Back and the search field; system Back returns to the root.
  - At 850 dp: sidebar without subtitles and detail pane both visible; Playback selected by default.
  - At 1160 dp: sidebar with search; detail pane scrolls independently of the sidebar.
  - Resizing 1160 → 390 → 1160 while Audio quality is open keeps Audio quality selected.
  - Review Focus 4: with the Connected devices name field focused and holding a draft, resizing
    969 → 970 → 600 keeps the draft text and the focus.
  - `NaviampSettingsRequest(DownloadsCache, NaviampSettingIds.DownloadsStorageBudget)` opens that
    page with the row highlighted, and `onCategoryRequestShown` is called once.
  - An open connection form shows ServersLibraries.
- [ ] **Step 2:** Run. Expected: fails to compile.
- [ ] **Step 3:** Implement the shell. Measure width with `BoxWithConstraints` on the Settings
  area. Hold `NaviampSettingsNavigationState` in `rememberSaveable` with its `Saver`. Register one
  Back handler that calls `navigation.back(presentation)`. Use `movableContentOf` for the page so
  a presentation change does not recreate it. Call `navigation.reconcile(context)` when the
  context changes. Remove the old root list and `selectedCategory` state.
- [ ] **Step 4:** Switch the deep link: `onChangeDownloadLimit` sends
  `NaviampSettingsRequest(DownloadsCache, NaviampSettingIds.DownloadsStorageBudget)`.
- [ ] **Step 5:** Run the shell tests, the updated tests and the cross-target gate. Expected: PASS.
- [ ] **Step 6:** Run the desktop app and check 390, 600, 850 and 1160 dp against the renders,
  with the mini player visible and with Now Playing open in the split layout. Adjust the width
  constants from Task 4 if a render disagrees.
- [ ] **Step 7:** Commit: `Replace the Settings root with the adaptive shell (#878)`.

### Task 7: Playback page

**Files:**
- Create: `NaviampSettingsPlaybackPage.kt`
- Modify: `NaviampSettingsUi.kt` (remove the migrated Playback, Fades, Loudness and Player
  queue rows; keep the equalizer editor and album defaults dialog as destinations),
  `NaviampPlaybackProfileUi.kt` (use Task 2 policy)
- Test: `core/ui/src/renderedTest/kotlin/app/naviamp/ui/NaviampSettingsPlaybackPageUiTest.kt`;
  rewrite `NaviampSleepTimerFadeSettingsUiTest`, `NaviampResumeOnReconnectSettingsUiTest`,
  `NaviampAlbumPlaybackDefaultsUiTest` to find rows by ID tag

**Interfaces:**
- Consumes: `proposeTransitionMode`, `proposeCrossfadeSeconds`, `resolve` (Task 2); rows (Task 5).
- Produces: `@Composable internal fun NaviampSettingsPlaybackPage(...)` and
  `@Composable internal fun NaviampTransitionConflictDialog(change: PlaybackTransitionChange.NeedsChoice, onResolve: (PlaybackTransitionResolution) -> Unit, onCancel: () -> Unit)`,
  reused by Task 8 and the album defaults dialog.

- [ ] **Step 1: Write the failing rendered tests**
  - Sections appear in order: Between songs, Volume & sound, Playback defaults, Queue & controls,
    then the Audio quality link row showing the Wi-Fi quality value.
  - Transition shows Crossfade for 5 s stored; Crossfade length is visible only then.
  - Choosing Crossfade from Gapless writes `gaplessEnabled = false, crossfadeDurationSeconds = 5`.
  - Review Focus 1: with 7 s stored the slider value label reads 7 s and no write happens on
    first composition; dragging to the next step writes 8.
  - With Strict stored, choosing Crossfade shows the dialog; Cancel writes nothing; choosing Smart
    writes matching Smart and the crossfade.
  - With crossfade capability false, Transition offers no Crossfade option and the length row is
    absent; with gapless false too the row is disabled with its explanation.
  - Loudness leveling, preamp and inspector are disabled without ReplayGain capability.
  - Equalizer row opens the existing editor as a nested destination and Back returns to Playback.
  - Resume on reconnect is absent without its capability.
- [ ] **Step 2:** Run. Expected: fails to compile.
- [ ] **Step 3:** Implement the page from the inventory rows for Playback. Replace the dialog at
  `NaviampSettingsUi.kt` 4514–4557 and the check in `NaviampPlaybackProfileUi.kt` 252–307 with the
  policy and `NaviampTransitionConflictDialog`. The album defaults dialog keeps closing on Cancel.
- [ ] **Step 4:** Run the page tests and rewritten tests. Expected: PASS.
- [ ] **Step 5:** Commit: `Rebuild the Playback settings page (#878)`.

### Task 8: Audio quality page

**Files:**
- Create: `NaviampSettingsAudioQualityPage.kt`
- Modify: `NaviampSettingsUi.kt` (remove Audio Output and Quality sections)
- Test: `NaviampSettingsAudioQualityPageUiTest.kt`; rewrite `NaviampCacheUpgradeSettingsTest`,
  `NaviampMixerFreeSettingsUiTest`

- [ ] **Step 1: Write the failing rendered tests**
  - Streaming quality groups Wi-Fi & wired with Mobile data only when `showMobileNetworkQuality`.
  - Output device is absent without device selection; an unavailable pinned device still shows
    its existing notice.
  - Advanced audio is collapsed with the summary naming sample rate matching and resampling;
    expanding shows both rows; the expanded state survives a resize.
  - Choosing Strict while crossfade is 5 s shows the dialog; Cancel writes nothing and leaves the
    choice on its old value; confirming writes Strict and crossfade 0.
- [ ] **Step 2:** Run. Expected: fails to compile.
- [ ] **Step 3:** Implement from the inventory, replacing the dialog at 4108–4135 with
  `proposeSampleRateMatching` and `NaviampTransitionConflictDialog`.
- [ ] **Step 4:** Run. Expected: PASS. Run the cross-target gate.
- [ ] **Step 5:** Commit: `Rebuild the Audio quality settings page (#878)`.

### Tasks 9–12: Remaining categories

Each task follows the Task 8 shape: write rendered tests that find every inventory row for the
category by ID tag and assert each listed condition, see them fail, build the page from the
inventory, delete the migrated legacy section and its obsolete rows, rewrite the listed tests to
ID tags, run, commit as `Rebuild the <category> settings page(s) (#878)`. Dedicated editors move
unchanged as nested destinations and get a Back handler through the navigation state.

### Task 9: Downloads & cache, Servers & libraries, Connected devices

**Files:** Create `NaviampSettingsDownloadsCachePage.kt`, `NaviampSettingsServersPage.kt`,
`NaviampSettingsConnectedDevicesPage.kt`. Rewrite `NaviampConnectDevicesSettingsTest`.

Specific assertions: Downloads and Temporary cache are separate cards with separate storage
summaries; changing saved file quality with downloads present still shows keep / redownload /
cancel; prefetch rows are disabled when caching is off; the Connect presence watch still starts
only while Connected devices is visible; Servers no longer shows settings sync; the connection
form hides the mini player as today.

### Task 10: Appearance, Now Playing & lyrics

**Files:** Create `NaviampSettingsAppearancePage.kt`, `NaviampSettingsNowPlayingLyricsPage.kt`.
Rewrite `NaviampArtworkSettingsUiTest`, `NaviampFontChoiceUiTest`, `NaviampAccessibilityActionsTest`.

Specific assertions: Square album artwork appears once, on Appearance; hover tooltips only with
the capability; background style controls change with the chosen style; year format disabled
unless show year is on; volume bar only with software volume; waveform detail disabled when
generation is off; lyrics search order keeps drag and accessibility moves; swipe actions keep ten
slots.

### Task 11: Library & radio

**Files:** Create `NaviampSettingsLibraryRadioPage.kt`. Rewrite
`NaviampRadioMethodSettingsTest`, `NaviampRadioBatchSettingsTest`, `NaviampRadioDjEditorTest`,
`NaviampAurralHomeSettingsUiTest`, `NaviampFavoriteArtistSettingsUiTest`,
`NaviampArtistPageSettingsUiTest`, `NaviampArtistSectionLayoutsUiTest`,
`NaviampArtistTopTracksUiTest`, `NaviampArtistPlaylistsUiTest`, `NaviampFanartTvCreditUiTest`.

Specific assertions: Home section reorder still autoscrolls at the edges inside the new detail
pane; Sonic Similarity is disabled without support; the DJ editor hides the page header as today
and `NaviampRadioDjCreationDialog` from Now Playing is unaffected; artist logo and Fanart key rows
appear only for the immersive style.

### Task 12: App & language, About & diagnostics

**Files:** Create `NaviampSettingsAppLanguagePage.kt`, `NaviampSettingsAboutDiagnosticsPage.kt`.
Rewrite `NaviampDebugLogUiTest`, `NaviampAboutUiTest`, `NaviampUpdateRoutingUiTest`,
`NaviampLanguageCatalogTest` where they navigate.

Specific assertions: settings sync appears only when a sync action exists; keyboard shortcuts
only with a desktop platform; keep screen awake only when available; release channel only when
update notifications are on; the three local data actions sit in their own card, each with its
confirmation; the changelog still renders.

After this task `NaviampLegacySettingsCategory`, the legacy rows listed in the spec and the six
unused composables are deleted. Add to `NaviampSettingsCatalogTest`:

```kotlin
@Test fun everyAvailableDefinitionIsRenderedByItsPage() // rendered test: for each category, compose its page and assert onNodeWithTag(id) exists for each inCategory() definition not inside a collapsed section, then expand and assert the rest
```

and the reverse check: collect every `naviampSettingAnchor` tag composed on a page and assert it
is a catalog ID.

### Task 13: Search index and ranking

**Files:**
- Create: `NaviampSettingsSearch.kt`
- Modify: `strings.xml` and translations (alias strings)
- Test: `core/ui/src/commonTest/kotlin/app/naviamp/ui/NaviampSettingsSearchTest.kt`

**Interfaces:**
- Produces:

```kotlin
data class NaviampSettingsSearchEntry(
    val id: NaviampSettingId, val title: String, val path: String,
    val summary: String, val aliases: List<String>, val dependsOn: NaviampSettingId?,
)
fun normalizeSettingsSearchText(text: String): String   // lowercase, trim, collapse spaces, drop punctuation, strip diacritics
suspend fun buildSettingsSearchIndex(
    context: NaviampSettingsContext,
    resolve: suspend (StringResource) -> String,
): List<NaviampSettingsSearchEntry>                       // available definitions only; private values never included
fun searchSettings(index: List<NaviampSettingsSearchEntry>, query: String): List<NaviampSettingsSearchEntry>
// order: exact title, title prefix, title word prefix, title contains, alias, path/summary. Ties keep catalog order.
```

- [ ] **Step 1: Write the failing tests** using a fake `resolve` over a small English map:
  - `"crossfade"` returns, in order, Crossfade length, Transition, Albums (playback defaults),
    Sample rate matching.
  - `"normalize"` and `"ReplayGain"` both return Loudness leveling first.
  - `"buffer"` and `"prefetch"` return the two prefetch settings.
  - `"DAC"` and `"output"` return Output device first.
  - `"Wi-Fi"`, `"wifi"` and `"wi fi"` return the same results.
  - Review Focus 3: `""`, `"   "`, `"!!!"` and a 500-character string return an empty list.
  - An unavailable setting (mobile data without the capability) is not in the index.
  - A private definition's entry carries title and path only.
  - A fake resolver returning German titles makes `"überblenden"` and `"uberblenden"` both match.
- [ ] **Step 2:** Run. Expected: fails to compile.
- [ ] **Step 3:** Implement. Add alias strings for: transition, gapless, crossfade, normalize,
  ReplayGain, volume leveling, buffer, prefetch, DAC, output, bitrate, offline, theme, font,
  language, shortcut, update, log.
- [ ] **Step 4:** Run. Expected: PASS.
- [ ] **Step 5:** Commit: `Add the local Settings search index (#878)`.

### Task 14: Search UI and shortcut

**Files:**
- Create: `NaviampSettingsSearchUi.kt`
- Modify: `NaviampSettingsShell.kt`, `NaviampWindowUi.kt`
- Test: `core/ui/src/renderedTest/kotlin/app/naviamp/ui/NaviampSettingsSearchUiTest.kt`

**Interfaces:**
- Consumes: Task 13 functions; `navigation.setQuery`, `openSetting`, `rememberAnchor`.
- Produces: `val LocalNaviampSettingsSearchFocus: ProvidableCompositionLocal<FocusRequester?>`,
  set by the shell and read by the window key handler.

- [ ] **Step 1: Write the failing rendered tests**
  - Typing "crossfade" shows "4 matching settings", each with path and current value.
  - Selecting Crossfade length opens Playback with the row scrolled into view and highlighted;
    Back returns to the results with the query, scroll position and focused result restored.
  - Selecting Sample rate matching opens Audio quality with Advanced audio expanded.
  - With Transition set to Gapless, the Crossfade length result shows the dependency explanation
    and opens Playback at the Transition row.
  - No stored setting changes during any of the above (assert the value callbacks were not called).
  - Clear empties the query and returns to the previous page; no match shows the empty state.
  - Ctrl+K and Cmd+K focus the field while Settings is showing and do nothing on another route
    or when a text field elsewhere has focus through `LocalNaviampTextInputFocusRegistry`.
  - The shortcut hint hides in the compact sidebar before it overlaps the placeholder.
  - Review Focus 5: switching the resolver's language while results are open keeps the same
    result IDs in the list with their new titles.
  - Television presentation composes no search field.
- [ ] **Step 2:** Run. Expected: fails to compile.
- [ ] **Step 3:** Implement. Build the index in a `LaunchedEffect` keyed on language, capabilities
  and connection identity, off the main thread. Use `NaviampCompactSearchField`. Add the key
  handling beside the existing F11 handling in `NaviampWindowUi.kt`.
- [ ] **Step 4:** Run the tests and the cross-target gate. Expected: PASS.
- [ ] **Step 5:** Commit: `Add Settings search to phone, tablet and desktop layouts (#878)`.

### Task 15: TV sheet

**Files:**
- Modify: `NaviampTelevisionSettings.kt`, `strings.xml` and translations (legend labels)
- Test: `core/ui/src/commonTest/kotlin/app/naviamp/ui/NaviampTelevisionSettingsPolicyTest.kt`,
  `core/ui/src/renderedTest/kotlin/app/naviamp/ui/NaviampTelevisionAcceptanceSettingsTest.kt`

**Interfaces:**
- Consumes: Task 2 policy, Task 3 setting IDs.
- Produces:

```kotlin
internal data class TelevisionSettingsRowKey(val id: NaviampSettingId)
internal fun televisionSettingsFocusTarget(
    wanted: NaviampSettingId?, visible: List<NaviampSettingId>, previousIndex: Int,
): NaviampSettingId?        // wanted if visible, else nearest by previous index, else null (return to parent)
internal fun televisionPlaybackChange(settings: PlaybackSettings, choice: TelevisionSettingsChoicePage, value: Any): PlaybackTransitionChange
```

- [ ] **Step 1: Write the failing tests**
  - Policy: root order unchanged with and without controllers; `televisionSettingsFocusTarget`
    returns the wanted ID, then the nearest, then null on an empty list; choosing Strict with
    crossfade 5 returns `NeedsChoice`; choosing 8 s with Strict returns `NeedsChoice`.
  - Rendered: OK on Playback opens the category; OK on Crossfade opens the choice list focused on
    the saved value with a checkmark; confirming 8 s returns to the Crossfade row showing
    "8 seconds"; Back from the choice list returns to the Crossfade row unchanged; Back at root
    dismisses and focus returns to the gear; the conflict shows as a choice page and Back cancels
    it with nothing written; a toggle row flips on OK without leaving the page; the Home move flow
    still commits on Select and cancels on Back; the legend shows OK and Back; Playback's first
    focus is its first row; reopening the sheet starts at root; removing the Devices category
    while it is open returns to root with focus on the nearest row; no search field exists.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3:** Implement. Key every row by setting ID and restore focus through
  `televisionSettingsFocusTarget` after `bringIntoView`. Route the Strict and Crossfade writes at
  lines 1829 and 1834 through the policy. Remove `AlbumBlurAmount`, `SingleColor`, `AuroraTone`
  and `AuroraAngle` choice pages. Keep the Radio controls at the top of Playback and every
  TV-only row. Keep the sheet a right-aligned popup at half width.
- [ ] **Step 4:** Run the TV tests and the cross-target gate. Expected: PASS.
- [ ] **Step 5:** Commit: `Simplify the TV Settings sheet and restore focus by setting (#878)`.

### Task 16: Translations, documentation and evidence

**Files:**
- Modify: the 16 translation files, `docs/testing/sonic-radio.md`
- Create: `docs/verification/878-settings-redesign.md`

- [ ] **Step 1:** Run `python3 scripts/validate-translations.py` and
  `python3 scripts/audit-string-resources.py`. Fix every missing, unused or hardcoded string.
  Remove keys that no code references after the legacy removal, in all 17 files.
- [ ] **Step 2:** Update the Settings path in `docs/testing/sonic-radio.md` to Library & radio.
  Leave historical verification records as written.
- [ ] **Step 3:** Run the full gate from Global Constraints plus `:apps:android:testDebugUnitTest`
  and `:apps:desktop:desktopTest`. Expected: PASS, with `core/domain` sync and
  `NaviampCoreSettingsValueStoreTest` unmodified.
- [ ] **Step 4:** Confirm `git diff --stat main -- apps platforms` lists no production file. If it
  lists one, write its native-boundary justification in the verification document or move the code.
- [ ] **Step 5:** Write the verification document: the parity report (inventory rows against
  rendered IDs), captures at 320, 390, 600, 850 and 1160 dp and both TV states beside the renders,
  and the issue's acceptance checklist with platform, build and result per line. Run what can be
  run here (desktop on macOS, Android emulator phone and TV, iOS and tvOS simulators) and name
  every environment not tested (Windows, Linux, physical iPhone, TalkBack and VoiceOver on
  hardware) as a remaining gap. Record that the design uses no continuous animation, or the
  measurements `AGENTS.md` requires if that changed.
- [ ] **Step 6:** Commit: `Finish Settings translations and record verification (#878)`.
- [ ] **Step 7:** Squash work-in-progress commits into reviewable ones. Stop and ask the owner
  before pushing or opening the pull request.
