# Immersive Artist Page (Phases 1 and 2) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An optional Immersive artist page (full-bleed backdrop, artist logo or large name) with
Jellyfin logos/backdrops, and the MusicBrainz artist ID kept from Navidrome / OpenSubsonic.

**Architecture:** Logo/backdrop URLs and the MusicBrainz ID ride on `ArtistInfo`. A provider-neutral
resolver in `core/domain` picks logo and backdrop; the shared mapper puts the result on
`SharedArtistDetailUi`; the shared artist page renders Immersive when the synced
`InterfaceSettings.artistPage.style` says so. Everything is common code; no platform source set
changes.

**Tech Stack:** Kotlin Multiplatform, Compose Multiplatform, kotlinx.serialization, Compose UI test
(`runComposeUiTest`) on JVM.

**Spec:** [`docs/superpowers/specs/2026-12-07-immersive-artist-page-design.md`](../specs/2026-12-07-immersive-artist-page-design.md)

## Global Constraints

- All production changes are in `core/*` or provider `commonMain`. No Android/Desktop/iOS source set edits.
- Standard is the default and must render exactly as today; existing artist UI tests stay untouched and green.
- Logos: no `clip`, `colorFilter`, tint, blend, mask, or alpha < 1. Shadow is a separate draw behind the bounds.
- Artist portraits stay circular; `ArtistBackdrop` has corner radius `0.dp`.
- Logos never come from a name search.
- New strings go in `values/strings.xml` and all 16 locale folders: `ar de es fr hi id it ja ko nl pl pt-rBR ru tr uk zh-rCN`.
- Commit messages: plain, reference `(#740)`, no AI/assistant attribution or co-author trailers.
- Hero: static (no scroll-linked motion), bleeds to the reading column edges by cancelling its 12 dp padding, height = width × 9/16 clamped to 220–420 dp.
- Owner checkpoints: stop after Tasks 6, 7 and 8 and show the owner what it looks like before continuing.

## Review Focus

1. **Logo PNG that fails to decode or 404s** → the large text name shows, never an empty hero. (Task 7 test `logoLoadFailureFallsBackToName`.)
2. **Very long artist name with no logo** on a phone width → two lines, ellipsized, actions still visible below the hero. (Task 6 test `longNameWrapsToTwoLinesInHero`.)
3. **Settings export from a newer build with an unknown style** → import succeeds with Standard. (Task 3 test `unknownArtistPageStyleImportsAsStandard`.)
4. **Square low-resolution fallback image on a wide window** → cropped by the 420 dp cap, not stretched. (Task 6 test `wideHeroIsCappedAt420dp`.)
5. **Jellyfin item with only a backdrop or only a logo** → partial info populated; the other falls back. (Task 2 tests `jellyfinArtistWithOnlyBackdrop…` / `…OnlyLogo…`.)

---

### Task 1: Domain fields and artwork resolver

**Files:**
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/Models.kt` (`ArtistInfo`)
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/cache/ProviderResponseService.kt` (`ArtistInfoDto` and its `from`/`toArtistInfo`)
- Create: `core/domain/src/commonMain/kotlin/app/naviamp/domain/artwork/ArtistArtworkResolver.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/artwork/ArtistArtworkResolverTest.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/cache/ProviderResponseServiceTest.kt`

**Interfaces:**
- Produces: `ArtistInfo(..., musicBrainzId: String? = null, logoUrl: String? = null, backdropUrls: List<String> = emptyList())`
- Produces: `enum class ArtistArtworkSource { Provider, ArtistInformation, ServerCover }`
- Produces: `data class ResolvedArtistArtwork(logoUrl: String?, backdropUrl: String?, backdropFallbackUrl: String?, logoSource: ArtistArtworkSource?, backdropSource: ArtistArtworkSource?)`
- Produces: `fun resolveArtistArtwork(info: ArtistInfo?, artistInformationImageUrl: String?, serverCoverUrl: String?, showLogos: Boolean): ResolvedArtistArtwork`

- [ ] **Step 1: Write failing resolver tests**

```kotlin
@Test fun providerLogoAndBackdropWin() {
    val r = resolveArtistArtwork(ArtistInfo(null, null, null, null, logoUrl = "logo", backdropUrls = listOf("bd0", "bd1")), "info", "cover", showLogos = true)
    assertEquals("logo", r.logoUrl); assertEquals(ArtistArtworkSource.Provider, r.logoSource)
    assertEquals("bd0", r.backdropUrl); assertEquals("info", r.backdropFallbackUrl)
    assertEquals(ArtistArtworkSource.Provider, r.backdropSource)
}
@Test fun logosOffHidesLogo() { /* showLogos=false → logoUrl null, logoSource null, backdrop unchanged */ }
@Test fun backdropFallsBackToInformationThenCover() {
    // info=null, "info", "cover" → backdrop "info" (ArtistInformation), fallback "cover"
    // info=null, null, "cover" → backdrop "cover" (ServerCover), fallback null
}
@Test fun blankValuesCountAsAbsent() { /* logoUrl=" ", backdropUrls=listOf(""), info="", cover="cover" → logo null, backdrop "cover" */ }
@Test fun fallbackIsDistinct() { /* backdropUrls=listOf("x"), info="x", cover="y" → backdrop "x", fallback "y" */ }
@Test fun nothingAvailable() { /* all null → every field null */ }
```

- [ ] **Step 2: Run, expect compile failure** — `./gradlew :core:domain:jvmTest --tests "*ArtistArtworkResolverTest*"`
- [ ] **Step 3: Add the `ArtistInfo` fields and implement the resolver.** Candidates = provider backdrops + info image + cover, trimmed of blanks, `distinct()`; backdrop = first, fallback = second.
- [ ] **Step 4: Add cache tests** in `ProviderResponseServiceTest`: `artistInfoCacheKeepsArtworkAndMusicBrainzId` (round trip with all three new fields) and `artistInfoCacheDecodesEntriesWrittenBeforeArtworkFields` (JSON without the fields → defaults). Add the fields with defaults to `ArtistInfoDto` and its mapping.
- [ ] **Step 5: Run** `./gradlew :core:domain:jvmTest :core:domain:testAndroidHostTest` → PASS.
- [ ] **Step 6: Commit** `Add artist logo, backdrop and MusicBrainz fields with a shared resolver (#740)`

### Task 2: Providers

**Files:**
- Modify: `providers/jellyfin/src/commonMain/kotlin/app/naviamp/provider/jellyfin/JellyfinProvider.kt` (`artist()`, `artistDiscography()` primary)
- Modify: `providers/navidrome/src/commonMain/kotlin/app/naviamp/provider/navidrome/NavidromeProvider.kt` (`artistInfo()`)
- Test: `providers/jellyfin/src/commonTest/.../JellyfinProviderTest.kt`, `providers/navidrome/src/commonTest/.../NavidromeProviderTest.kt`

**Interfaces:**
- Consumes: `ArtistInfo` fields from Task 1.
- Produces: `private fun JsonObject.artistArtworkInfo(id: String): ArtistInfo?` in `JellyfinProvider`.

- [ ] **Step 1: Failing Jellyfin tests** using the existing `fixture(responses = …)` pattern with an artist item JSON:
  - `jellyfinArtistMapsLogoAndBackdrops`: `"ImageTags":{"Primary":"p","Logo":"L"}, "BackdropImageTags":["b0","b1"], "ProviderIds":{"MusicBrainzArtist":"mb-1"}` → `info.logoUrl` contains `Items/artist-1/Images/Logo`, `tag=L`, `format=Png`, `maxWidth=800`; `backdropUrls` = two URLs containing `Images/Backdrop/0` + `tag=b0` and `Images/Backdrop/1` + `tag=b1`, each `maxWidth=1920`; `musicBrainzId == "mb-1"`; `biography == null`.
  - `jellyfinArtistWithOnlyBackdropHasNoLogo`, `jellyfinArtistWithOnlyLogoHasNoBackdrops`.
  - `jellyfinArtistWithoutArtworkHasNoInfo`: only `Primary` → `info == null`.
  - Same logo assertion through `artistDiscography(...).primary.info`.
- [ ] **Step 2: Failing Navidrome test** `artistInfoKeepsMusicBrainzId`: extend the `artistMapsAlbumsAndInfo` fixture's `artistInfo2` with `"musicBrainzId":"mb-artist"` → `details.info?.musicBrainzId == "mb-artist"`; blank value → null.
- [ ] **Step 3: Run, expect FAIL** — `./gradlew :providers:jellyfin:jvmTest :providers:navidrome:jvmTest`
- [ ] **Step 4: Implement.** Jellyfin builds URLs with `connection.apiUrl(path, parameters)` exactly like `coverArtUrl`; returns null if no logo, no backdrops and no MusicBrainz ID. Navidrome uses `info.metadataStringValue("musicBrainzId")`.
- [ ] **Step 5: Run** the two `jvmTest` tasks plus `testAndroidHostTest` for both → PASS.
- [ ] **Step 6: Commit** `Read Jellyfin artist logos and backdrops and keep artist MusicBrainz IDs (#740)`

### Task 3: Artist page settings

**Files:**
- Modify: `core/domain/src/commonMain/kotlin/app/naviamp/domain/settings/AppSettings.kt`
- Test: `core/domain/src/commonTest/kotlin/app/naviamp/domain/settings/SettingsSyncMappingTest.kt`

**Interfaces:**
- Produces: `@Serializable(with = ArtistPageStyleSerializer::class) enum class ArtistPageStyle { Standard, Immersive }`
- Produces: `@Serializable data class ArtistPageDisplaySettings(val style: ArtistPageStyle = ArtistPageStyle.Standard, val showArtistLogos: Boolean = true)`
- Produces: `InterfaceSettings.artistPage: ArtistPageDisplaySettings = ArtistPageDisplaySettings()` (placed after `nowPlaying`)

- [ ] **Step 1: Failing tests**
  - `artistPageSettingsRoundTripThroughExportImportAndSync`: for each style × showArtistLogos, build/encode/decode/apply as in `squareAlbumArtworkAppliesThroughPortableExportImportAndDefaultsForOlderExports`; `assertEquals(settings, applied.interfaceSettings)`.
  - `olderExportsDefaultToStandardWithLogos`: `SettingsSyncJson.decode("{}").preferences.interfaceSettings.artistPage == ArtistPageDisplaySettings()`.
  - `unknownArtistPageStyleImportsAsStandard`: encode a document with Immersive, replace `"Immersive"` with `"Cinematic"` in the JSON, decode → `style == Standard` and no exception.
- [ ] **Step 2: Run, expect FAIL** — `./gradlew :core:domain:jvmTest --tests "*SettingsSyncMappingTest*"`
- [ ] **Step 3: Implement** the types and an `ArtistPageStyleSerializer` (string primitive; `entries.firstOrNull { it.name == value } ?: Standard`). If `InterfaceSettingsSerializer` lists fields explicitly, add `artistPage` there.
- [ ] **Step 4: Run** `./gradlew :core:domain:jvmTest :core:domain:testAndroidHostTest :core:presentation:jvmTest` → PASS.
- [ ] **Step 5: Commit** `Add the synced artist page style and logo settings (#740)`

### Task 4: Shape policy, shared model, mapping and wiring

**Files:**
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampSharedModels.kt` (`SharedMediaItemKind.ArtistBackdrop`, `SharedArtistArtworkUi`, `SharedArtistDetailUi.artwork`)
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampMediaArtworkShape.kt`
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/MediaUiMappers.kt` (`toSharedArtistDetailUi`)
- Modify: `core/presentation/src/commonMain/kotlin/app/naviamp/presentation/NaviampCoreMediaDetailController.kt` (both `showArtistInformation =` call sites)
- Modify: every exhaustive `when (SharedMediaItemKind)` the compiler flags
- Test: `core/ui/src/commonTest/kotlin/app/naviamp/ui/NaviampMediaArtworkShapeTest.kt` (create if absent), `core/ui/src/jvmTest/kotlin/app/naviamp/ui/MediaUiMappersTest.kt`

**Interfaces:**
- Consumes: `resolveArtistArtwork` (Task 1), `ArtistPageDisplaySettings` (Task 3).
- Produces: `data class SharedArtistArtworkUi(val logoUrl: String? = null, val backdropUrl: String? = null, val backdropFallbackUrl: String? = null)`
- Produces: `toSharedArtistDetailUi(..., showArtistInformation: Boolean = true, showArtistLogos: Boolean = true)`

- [ ] **Step 1: Failing tests**
  - Shape: `backdropIsSquareEdgedAndArtistStaysCircular`: `mediaArtworkIsCircular(ArtistBackdrop) == false`; `mediaArtworkCornerRadius(ArtistBackdrop, 300.dp, 8.dp) == 0.dp`; `mediaArtworkCornerRadius(Artist, 96.dp, 8.dp) == 48.dp`.
  - Mapper: `artistDetailCarriesResolvedArtwork` (info with logo/backdrop → `artwork.logoUrl`/`backdropUrl` set, `backdropFallbackUrl` = information image); `artistDetailArtworkHidesLogoWhenLogosOff`; `artistDetailArtworkIgnoresInformationImageWhenInformationOff` (backdrop falls to the server cover); `standardArtistFieldsUnchangedByArtwork` (`artist.coverArtUrl`/`fallbackCoverArtUrl`/`biography` equal to today's values for a Jellyfin-style info with null images).
- [ ] **Step 2: Run, expect FAIL** — `./gradlew :core:ui:jvmTest --tests "*MediaArtworkShape*" --tests "*MediaUiMappersTest*"`
- [ ] **Step 3: Implement**; the controller passes `interfaceSettings.artistPage.showArtistLogos` next to `showArtistInformation`.
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest :core:presentation:jvmTest` → PASS (whole suites, to catch exhaustive-`when` fallout).
- [ ] **Step 5: Commit** `Resolve artist artwork into the shared artist page model (#740)`

### Task 5: Settings UI and strings

**Files:**
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampSettingsUi.kt` (`ArtistExperienceSettings`)
- Modify: `core/ui/src/commonMain/composeResources/values*/strings.xml` (17 files)
- Test: `core/ui/src/jvmTest/kotlin/app/naviamp/ui/NaviampArtistPageSettingsUiTest.kt`

**Interfaces:**
- Produces string keys: `settings_artist_page_style`, `settings_artist_page_style_subtitle`, `settings_artist_page_style_standard`, `settings_artist_page_style_immersive`, `settings_show_artist_logos`, `settings_show_artist_logos_subtitle`.

English copy:
- `settings_artist_page_style` = "Artist page style"
- `settings_artist_page_style_subtitle` = "Immersive shows a large artist image and logo at the top of artist pages."
- `settings_artist_page_style_standard` = "Standard"
- `settings_artist_page_style_immersive` = "Immersive"
- `settings_show_artist_logos` = "Show artist logos"
- `settings_show_artist_logos_subtitle` = "Use the artist's logo in place of the name when your server has one."

- [ ] **Step 1: Failing UI test** `artistPageStyleChoiceUpdatesSettingsAndGatesLogoToggle`: render `ArtistExperienceSettings` (or the smallest public settings entry that contains it), assert the logo checkbox is disabled under Standard, select Immersive → callback receives `artistPage.style == Immersive`, logo checkbox enabled; unchecking it → `showArtistLogos == false`.
- [ ] **Step 2: Run, expect FAIL** — `./gradlew :core:ui:jvmTest --tests "*ArtistPageSettingsUiTest*"`
- [ ] **Step 3: Implement** with the same two-option choice-row component the settings screen already uses for two-value enums (find it next to the Now Playing wide-layout setting) and `SettingsCheckboxRow`; add strings to all 17 files with real translations.
- [ ] **Step 4: Run** the test plus `python scripts/audit-string-resources.py` (or its documented invocation) → PASS / no missing keys.
- [ ] **Step 5: Commit** `Offer the artist page style and logo settings (#740)`

### Task 6: Immersive hero with the text name — CHECKPOINT 1

**Files:**
- Create: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampArtistImmersiveHeader.kt`
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampArtistDetailUi.kt` (`NaviampArtistDetailContent` param, `ArtistDetailContent` branch)
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampProductRouteContent.kt`, `NaviampSharedUi.kt` (pass `interfaceSettings.artistPage`)
- Test: `core/ui/src/jvmTest/kotlin/app/naviamp/ui/NaviampArtistImmersiveUiTest.kt`
- Create: `core/ui/src/jvmTest/kotlin/app/naviamp/ui/NaviampArtistImmersivePreviewCapture.kt` (owner preview, skipped unless `-Pnaviamp.preview=true` / system property `naviamp.preview`)

**Interfaces:**
- Consumes: `SharedArtistDetailUi.artwork`, `ArtistPageDisplaySettings`, `SharedMediaItemKind.ArtistBackdrop`.
- Produces: `@Composable internal fun NaviampArtistImmersiveHeader(colors: NaviampColors, title: String, artwork: SharedArtistArtworkUi, showLogo: Boolean, onBack: () -> Unit, onOpenImage: () -> Unit, modifier: Modifier = Modifier)`; test tags `artist-immersive-hero`, `artist-immersive-name`, `artist-immersive-logo`.
- Produces: `NaviampArtistDetailContent(..., artistPage: ArtistPageDisplaySettings = ArtistPageDisplaySettings())`.

- [ ] **Step 1: Failing UI tests**
  - `standardStyleHasNoHero`: default params → `artist-immersive-hero` does not exist.
  - `immersiveShowsHeroNameActionsAndBiography`: Immersive, no logo → hero, `artist-immersive-name` with the artist title, the Play action and the biography text exist.
  - `heroBleedsToColumnEdges`: inside a 12 dp-padded 400 dp box, hero width == 400 dp and its left == 0.
  - `wideHeroIsCappedAt420dp`: at 1100 dp width, hero height == 420 dp; at 360 dp width, height == 220 dp; at 600 dp, height == 337.5 dp ± 1.
  - `longNameWrapsToTwoLinesInHero`: 120-char title at 360 dp → name node height ≤ two lines; action row still displayed.
- [ ] **Step 2: Run, expect FAIL** — `./gradlew :core:ui:jvmTest --tests "*ArtistImmersiveUiTest*"`
- [ ] **Step 3: Implement** per spec §Immersive layout items 1–2: hero as the first child of the scrolling column; bleed via a `layout {}` modifier that measures at `width + 24.dp` and places at `-12.dp`; `NaviampCoverArt(..., cornerRadius = 0.dp, mediaKind = ArtistBackdrop)` with `ContentScale.Crop` and decode size `max(width, height)`; black scrim `0f to 0.0, 0.45f to 0.15, 1f to 0.75` alpha; back button on a 36 dp `Color.Black.copy(alpha = 0.35f)` circle; name in white, ~34 sp bold, `maxLines = 2`, shadow `Shadow(Color.Black.copy(alpha = 0.6f), blurRadius = 8f)`; below the hero the release-count line and the existing action row; the Standard branch is the current code, untouched.
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest` → PASS, including the unchanged existing artist tests.
- [ ] **Step 5: Write the preview capture.** A test that, only when `System.getProperty("naviamp.preview") == "true"`, renders `NaviampArtistDetailContent` in Immersive with a synthesized 1920×1080 gradient backdrop (via `setJvmPlatformCoverArtByteLoader`) at 390×844 (phone), 820×1180 (tablet), 1440×900 (desktop) in `NaviampColors.Dark` and the light palette, and writes PNGs with `captureToImage().toAwtImage()` + `ImageIO.write` to `build/artist-immersive-preview/`. Wire `naviamp.preview` through `core/ui/build.gradle.kts` `tasks.withType<Test>` `systemProperty` if not already forwarded.
- [ ] **Step 6: Commit** `Show the immersive artist hero with the artist name (#740)`
- [ ] **Step 7: CHECKPOINT 1 — stop.** Run the capture (`./gradlew :core:ui:jvmTest --tests "*ArtistImmersivePreviewCapture*" -Dnaviamp.preview=true`), send the six PNGs to the owner, and wait for adjustments before Task 7.

### Task 7: Artist logo and tint — CHECKPOINT 2

**Files:**
- Create: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampArtistLogo.kt`
- Modify: `core/ui/src/commonMain/kotlin/app/naviamp/ui/NaviampCoverArt.kt` (add `internal suspend fun naviampArtworkImage(url: String, targetSidePx: Int): ImageBitmap? = NaviampCoverArtCache.image(url, targetSidePx)`)
- Modify: `NaviampArtistImmersiveHeader.kt`, `NaviampArtistDetailUi.kt` (tint, enlarged image)
- Test: `NaviampArtistImmersiveUiTest.kt`; extend the preview capture with logo cases

**Interfaces:**
- Produces: `@Composable internal fun NaviampArtistLogo(url: String, artistName: String, maxWidth: Dp, maxHeight: Dp, modifier: Modifier = Modifier, fallback: @Composable () -> Unit)`

- [ ] **Step 1: Failing tests** (logo bytes = a synthesized 800×310 transparent PNG with a white wordmark rectangle)
  - `logoReplacesNameWhenPresent`: `artist-immersive-logo` displayed, `contentDescription` == artist name, `artist-immersive-name` absent.
  - `logoPixelsAreDrawnUnmodified`: a pixel inside the wordmark is pure white and a pixel in the transparent area equals the scrim/backdrop beneath (sampled with the logo absent) within ±2 per channel.
  - `logoIsBoundedAndKeepsAspectRatio`: at 400 dp hero width, logo width ≤ 280 dp, height ≤ 96 dp, width/height ≈ 800/310 ± 2%; at 1100 dp, height ≤ 128 dp.
  - `logoLoadFailureFallsBackToName`: loader returns null for the logo URL → `artist-immersive-name` displayed.
  - `logosOffShowsName`: `showArtistLogos = false` → name, no logo node.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** the logo (`Image(bitmap, contentScale = Fit)` inside `sizeIn(maxWidth, maxHeight)`, aligned bottom-start; a separate `drawBehind` radial black gradient, alpha ≤ 0.45, under the bounds), the page tint (static `Brush.verticalGradient(tint.copy(alpha = 0.30f), Transparent)` over the first 600 dp, from `rememberNaviampCoverArtGradientColors(backdropUrl)`), and hero tap → existing enlarged-image dialog with the backdrop URL.
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest` → PASS.
- [ ] **Step 5: Commit** `Draw artist logos and tint the immersive artist page (#740)`
- [ ] **Step 6: CHECKPOINT 2 — stop.** Re-run the capture with logo and no-logo variants (white logo in light and dark), send the PNGs, wait for adjustments.

### Task 8: Cross-target verification and real-app check — CHECKPOINT 3

**Files:**
- Create: `docs/verification/immersive-artist-page-2026-12.md`

- [ ] **Step 1: Run** `./gradlew verifyCoreFirstArchitecture :core:domain:jvmTest :core:domain:testAndroidHostTest :core:ui:jvmTest :core:ui:testAndroidHostTest :core:presentation:jvmTest :providers:jellyfin:jvmTest :providers:navidrome:jvmTest :apps:android:testDebugUnitTest` → BUILD SUCCESSFUL. iOS targets compile only on macOS; they are covered by the `verify.yml` `iosSimulatorArm64Test` job on the PR.
- [ ] **Step 2:** `git diff main --stat -- '*androidMain*' '*jvmMain*' '*appleMain*' '*iosMain*' platforms apps` → empty (no platform production changes).
- [ ] **Step 3: Real app.** Launch the desktop app (`make windows-test` or the `run` skill), switch to Immersive, open a Jellyfin artist with a logo, one without, and a Navidrome artist; capture desktop-wide, narrow window (phone-width), and Android phone (ask before using any shared device) in light and dark.
- [ ] **Step 4: CHECKPOINT 3 — stop.** Send screenshots, wait for the owner's sign-off.
- [ ] **Step 5:** Record results in `docs/verification/immersive-artist-page-2026-12.md`; commit `Record immersive artist page verification (#740)`.
- [ ] **Step 6:** Push the branch and open the PR against `main` linked to #740 (body lists acceptance criteria met for phases 1–2, phases 3–4 remaining, no platform files changed; no AI/assistant attribution).
