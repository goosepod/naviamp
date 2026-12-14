# Immersive Artist Page — Phases 1 and 2 Design

Issue: [#740](https://github.com/goosepod/naviamp/issues/740) (milestone v2.14.0).
Research: [`docs/artist-logo-immersive-header-plan.md`](../../artist-logo-immersive-header-plan.md).

## Intent

The artist page is a fixed row with a small circular portrait. Offer an optional **Immersive**
artist page that leads with a full-bleed artist backdrop and the artist's logo (or the name as
large text), so the page has the same image-led identity as the filled Now Playing screen.
Standard stays the default and does not change.

## Scope decided with the owner

- **Phase 1:** Jellyfin logos and backdrops, plus the Standard / Immersive option and a
  **Show artist logos** toggle.
- **Phase 2:** keep the MusicBrainz artist ID from Navidrome / OpenSubsonic `getArtistInfo2` in
  the domain model and response cache. It has no visible effect until fanart.tv lands.
- **Header motion:** static. The immersive header scrolls away with the page like any other
  content; nothing collapses, fades, or parallaxes with scroll.
- **Android TV / 10-foot artist page:** unchanged in this work; tracked separately.
- **Recorded for phase 3 (not built here):** a personal fanart.tv key, when added, **syncs**
  through settings export / import and sync.

## Goals

- Standard and Immersive artist page styles; Standard is the default and renders exactly as today.
- In Immersive, a Jellyfin artist with a `Logo` image shows that logo over a readable scrim in both
  light and dark themes, including white logos in the light theme.
- An artist without a logo shows the name as large text; the page still looks complete.
- An artist without a backdrop falls back to the existing artist image, then the server cover.
- Logos come only from provider images (this phase) or, later, a MusicBrainz-ID lookup; never a
  name search.
- Logos are drawn exactly as served: no tint, recolor, clip, crop, or placeholder behind them.
- New settings round-trip through export, import and sync with defaults for older exports.
- All new strings are in `strings.xml` and every maintained translation.

## Non-goals

fanart.tv and TheAudioDB lookups, any personal-key UI, the TV artist page, a collapsing or animated
header, Jellyfin biographies (`Overview`), bulk prefetching, Plex, and name-based logo matching.

## Anti-goals

- Any visual or behavioral change to the Standard page.
- Any modification of logo pixels (tint, color filter, blend mode, mask, or shape clip).
- A circular clip on the backdrop, or a non-circular artist portrait anywhere.
- Product behavior in Android, Desktop or iOS source sets. Everything here is common code.
- An extra network request per artist page for Jellyfin; logo and backdrop availability come from
  the item already loaded.

## Approaches considered

- **A. Extend `ArtistInfo` (chosen).** Add `musicBrainzId`, `logoUrl` and `backdropUrls` to
  `ArtistInfo` and its cache DTO. Jellyfin fills them from `ImageTags` / `BackdropImageTags` on the
  item it already loads; Navidrome keeps `musicBrainzId`. A Core resolver applies the source order
  and produces the shared UI model. No extra requests; caching rides on the existing provider
  response cache; fanart.tv later becomes one more resolver step with its own cache.
- **B. Separate `artistArtwork(id)` provider capability**, fetched lazily only in Immersive, with its
  own cache. Cleaner split, but repeats the Jellyfin item request and needs new cache plumbing now
  for one source. Rejected; A can grow a lazy external step later with the same benefit.

## Design

### Domain (`core/domain`)

- `ArtistInfo` gains, all defaulted so existing constructors compile:
  - `musicBrainzId: String? = null`
  - `logoUrl: String? = null`
  - `backdropUrls: List<String> = emptyList()`
- `ArtistInfoDto` in `ProviderResponseService.kt` gains the same fields with defaults, so cached
  responses written before this change still decode.
- New provider-neutral resolver, `ArtistArtworkResolver.kt` in `app.naviamp.domain.artwork`:

  ```kotlin
  enum class ArtistArtworkSource { Provider, ArtistInformation, ServerCover }

  data class ResolvedArtistArtwork(
      val logoUrl: String?,                    // null → render the name as text
      val backdropUrl: String?,                // first choice
      val backdropFallbackUrl: String?,        // used if the first fails to load
      val logoSource: ArtistArtworkSource?,
      val backdropSource: ArtistArtworkSource?,
  )

  fun resolveArtistArtwork(
      info: ArtistInfo?,
      artistInformationImageUrl: String?,      // large/medium/small image, already gated by
                                               // the "Show artist information" setting
      serverCoverUrl: String?,
      showLogos: Boolean,
  ): ResolvedArtistArtwork
  ```

  Order: logo = provider `logoUrl` (only when `showLogos`), else null. Backdrop = first provider
  backdrop, then the artist-information image, then the server cover; the fallback is the next
  distinct candidate. Blank strings count as absent. The source enum is for diagnostics and the
  later TheAudioDB credit. This is the single place fanart.tv / TheAudioDB will be inserted.

### Providers

- **Jellyfin (`providers/jellyfin/.../JellyfinProvider.kt`)**: `artist()` and the primary artist in
  `artistDiscography()` return `ArtistDetails(info = …)` built from the item JSON:
  - Logo when `ImageTags.Logo` exists:
    `Items/{id}/Images/Logo?tag={tag}&format=Png&maxWidth=800&quality=90` (PNG keeps
    transparency).
  - Backdrops for each `BackdropImageTags[i]`:
    `Items/{id}/Images/Backdrop/{i}?tag={tag}&maxWidth=1920&quality=90`.
  - URLs are built with the same `connection.apiUrl(...)` used for `Images/Primary`, so they load
    through the existing authenticated byte loader.
  - `biography` / `small|medium|largeImageUrl` stay null (Jellyfin `Overview` is out of scope).
    `musicBrainzId` comes from `ProviderIds.MusicBrainzArtist` when present.
  - Item with neither tag → `info = null`, exactly as today.
- **Navidrome / OpenSubsonic (`NavidromeProvider.artistInfo()`)**: map
  `musicBrainzId = info.metadataStringValue("musicBrainzId")` (same helper as `albumInfo`).

### Settings (`core/domain/.../settings/AppSettings.kt`)

```kotlin
@Serializable enum class ArtistPageStyle { Standard, Immersive }

@Serializable
data class ArtistPageDisplaySettings(
    val style: ArtistPageStyle = ArtistPageStyle.Standard,
    val showArtistLogos: Boolean = true,
)
```

`InterfaceSettings.artistPage: ArtistPageDisplaySettings = ArtistPageDisplaySettings()`. Because it
is a defaulted `InterfaceSettings` field it flows through export, import and sync; tests prove the
round trip, defaults for exports that lack it, and that an unknown `style` value from a newer
export falls back to `Standard` rather than failing the whole import. `InterfaceSettingsSerializer`
has no enum leniency today (only font sizes) and `SettingsSyncDocument.decode` uses plain
`decodeFromString`, so `ArtistPageStyle` gets its own lenient serializer that maps unknown names to
`Standard` (builder's call). The legacy settings migration needs no entry (no legacy key exists).

### Shared UI model and mapping (`core/ui`)

- `SharedMediaItemKind` gains `ArtistBackdrop`. Shape policy: `mediaArtworkIsCircular` stays
  `kind == Artist`; `mediaArtworkCornerRadius` returns `0.dp` for `ArtistBackdrop`. Every exhaustive
  `when` over the enum gets the new case (treated like `Artist` for non-shape purposes such as
  labels, which never actually see a backdrop).
- `SharedArtistDetailUi` gains `artwork: SharedArtistArtworkUi = SharedArtistArtworkUi()` with
  `logoUrl`, `backdropUrl`, `backdropFallbackUrl`.
- `ArtistDetails.toSharedArtistDetailUi(...)` takes `showArtistLogos: Boolean = true` and fills
  `artwork` via `resolveArtistArtwork`, passing the already-gated information image and the
  artist's server cover URL. Standard ignores `artwork`.
- `NaviampArtistDetailContent` gains `artistPage: ArtistPageDisplaySettings =
  ArtistPageDisplaySettings()`; both callers (`NaviampProductRouteContent`, `NaviampSharedUi`)
  pass `interfaceSettings.artistPage`. The media-detail controller passes `showArtistLogos` into
  the mapper where it already passes `showArtistInformation`.

### Immersive layout (`NaviampArtistDetailUi.kt`, shared)

When `artistPage.style == Immersive`:

1. **Hero (scrolls with content).** The fixed header row is replaced: the hero is the first item
   inside the scrolling column. **Bleed (owner decision):** the hero extends to the edges of the
   shared reading column (`NaviampReadableContent`) by cancelling only its 12 dp padding with a local
   layout modifier, so it is edge-to-edge on phones and fills the reading column on tablet and
   desktop. It stays inside the 1120 dp cap and the dark surface; no shell or per-route changes.
   Height = hero width × 9/16, clamped to 220–420 dp. It contains:
   - The backdrop: `NaviampCoverArt(backdropUrl, fallbackUrl = backdropFallbackUrl, cornerRadius =
     0.dp, mediaKind = ArtistBackdrop)` cropped to fill, decoded at `max(width, height)` like
     `NaviampFilledNowPlayingArtwork`. Wide windows are capped by the height clamp, so a square
     fallback is center-cropped, not stretched.
   - A black vertical scrim in both themes, transparent at the top to ~0.75 alpha at the bottom,
     so white logos stay legible in the light theme. No blur, no animation.
   - The back button top-left on a small translucent dark circle so it reads over any image.
   - Bottom-start: `NaviampArtistLogo` when a logo URL exists, otherwise the name as large bold
     white text (about 34 sp, two lines max, ellipsized) with a soft text shadow.
2. **Below the hero, on the page background:** the release count line and the existing
   `NaviampResponsiveActionRow` with the same actions, then biography and every existing section,
   unchanged.
3. **Tint.** Behind the scrolling content, a static vertical gradient from the backdrop's tint
   (`rememberNaviampCoverArtGradientColors(backdropUrl)`, about 0.30 alpha) to transparent over the
   first ~600 dp. It is computed once per URL from cached palette samples; it does not change with
   scroll.
4. **Enlarged image.** Tapping the hero opens the existing enlarged-image dialog with the backdrop.

### `NaviampArtistLogo` (new, shared)

- Loads through the existing `NaviampCoverArtCache` (expose a small internal `naviampArtworkImage
  (url, targetSidePx)` helper rather than duplicating the cache). Decoding already keeps alpha and
  aspect ratio on all three platforms.
- Draws with `ContentScale.Fit` inside a box of at most 70% of the hero width and 96 dp (compact) /
  128 dp (wide) height, aligned bottom-start; no `clip`, no background, no `colorFilter`, no alpha
  other than 1.
- A soft dark radial shadow is drawn *behind* the image bounds (a separate draw, not applied to the
  logo) for extra contrast; the logo pixels are untouched.
- While loading or on failure it shows the large text name, so the page is never empty;
  `contentDescription` is the artist name (no new string).

### Settings UI (`NaviampSettingsUi.kt`, `ArtistExperienceSettings`)

- **Artist page style**: Standard / Immersive choice, using the existing choice-row component used
  for other two-value settings, with a subtitle.
- **Show artist logos** checkbox under it, enabled only when Immersive is selected.

### Strings

New keys in `core/ui/src/commonMain/composeResources/values/strings.xml` and all 16 translation
folders (`ar de es fr hi id it ja ko nl pl pt-rBR ru tr uk zh-rCN`): artist page style label and
subtitle, Standard, Immersive, Show artist logos label and subtitle.

### Caching and offline (builder's call, from review)

The artist page loads through `artistDiscography()`, which calls the provider directly; only
`artist()` goes through `ProviderResponseService`. Extending `ArtistInfoDto` covers the `artist()`
path (radio and fallbacks). The page's logo and backdrop therefore behave like today's artist
image: image bytes are cached by the existing cover-art pipeline, and no new discography caching is
added in this phase. On-disk JSON caching with negative entries is a phase 3 requirement for
external lookups (fanart.tv), where it lives beside the resolver.

## Testing

Common tests, run for Android, JVM and iOS targets:

- `ArtistArtworkResolverTest`: provider order, `showLogos = false`, blank values, fallback chain,
  distinct fallback, all-absent.
- `ProviderResponseServiceTest`: `ArtistInfo` cache round trip with the new fields; old cached JSON
  without them decodes.
- `JellyfinProviderTest`: logo and backdrop URLs (tag, `format=Png`, index) from `ImageTags` /
  `BackdropImageTags`; `info == null` when neither exists; MusicBrainz ID from `ProviderIds`.
- `NavidromeProviderTest`: `musicBrainzId` kept from `getArtistInfo2`.
- `SettingsSyncMappingTest` / `SettingsSyncDocumentTest`: round trip, defaults for older exports,
  unknown style.
- Shape policy test: `ArtistBackdrop` not circular and radius 0; `Artist` still circular.
- UI tests (`jvmTest` / `renderedTest`, existing harness): Standard unchanged (existing artist tests
  pass untouched); Immersive renders the logo test tag when a logo is present, the text name when
  absent or when logos are off; the action row and biography still render; logo node has no clip.

Manual verification on phone, tablet and wide desktop in light and dark themes, recorded with
screenshots in `docs/verification/`. The header is static, so the animation-cost measurement
campaign does not apply; the only motion is the existing cover-art crossfade on load.

## Left to the builder

- Exact choice-row component and copy for the new settings.
- Exact scrim stops, logo shadow radius and text size, within the bounds above.
- How exhaustive `when`s treat `ArtistBackdrop` outside the shape policy.
