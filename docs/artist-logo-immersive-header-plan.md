# Artist Logos and Immersive Artist Header Plan

Design research for [#740](https://github.com/goosepod/naviamp/issues/740). Status: phases 1
to 3 are implemented. A TheAudioDB fallback is not planned for this issue; it is kept as possible future
work in [#810](https://github.com/goosepod/naviamp/issues/810).

## Goal

Offer an optional **immersive artist page**: a full-bleed artist image behind the header, the
artist's logo (a transparent wordmark) in place of the plain name when one is available, then the
usual actions, biography, and content. It is a user choice, the same way the Now Playing screen
offers a filled artwork layout. The current header stays the default.

When an artist has no logo, which is the common case, the page shows the name as large text. The
layout must look complete without a logo.

## Summary

- **Jellyfin already serves logos and backdrops.** `MusicArtist` items carry `Logo` and `Backdrop`
  image types, filled by Jellyfin's fanart.tv and TheAudioDB metadata providers. Naviamp currently
  requests only `Images/Primary`. This is the cheapest first step: no new services or keys.
- **Subsonic, OpenSubsonic and Navidrome expose no logo or backdrop.** Their artist responses only
  carry `coverArt`, `artistImageUrl`, and `small/medium/largeImageUrl`. Navidrome connections need
  an external source.
- **fanart.tv is the external source to build on.** Its terms put no conditions on using images
  through the API, and the API is free with a project key.
- **TheAudioDB's free key cannot be used by Naviamp.** Its terms forbid publishing store apps on the
  free API, and Naviamp ships through app stores. It is usable only with a paid subscription, with
  "TheAudioDB" credited as the source. It is an optional later fallback, not part of the first
  release.
- **Logos are trademarks and are never modified.** TheAudioDB's terms require trademarked logos to
  be used as is. Naviamp draws every logo, from any source, without recoloring, tinting, or
  reshaping it; legibility comes only from what is drawn behind it.
- **We need the MusicBrainz artist ID, and we drop it today.** `getArtistInfo2` returns
  `musicBrainzId`, but `NavidromeProvider.artistInfoObject` does not map it, and `ArtistInfo` has
  no field for it.
- **Never match logos by artist name.** Name lookup gives wrong logos for ambiguous or short names.
  If the MusicBrainz ID is missing or no logo exists, show the text name.

## Data sources

### Jellyfin (server-provided)

| Image | Request | Notes |
| --- | --- | --- |
| Logo | `/Items/{id}/Images/Logo` | Transparent PNG when present. |
| Backdrop | `/Items/{id}/Images/Backdrop/{index}` | Usually 1920x1080. |
| Banner, Art | `/Items/{id}/Images/Banner`, `/Images/Art` | Not needed for this design. |

Use `ImageTags` / `BackdropImageTags` on the item to know whether an image exists before
requesting it.

### fanart.tv

- Endpoint: `https://webservice.fanart.tv/v3.2/music/{mbid}?api_key={projectKey}[&client_key={personalKey}]`.
- Response keys used here:

  | Key | Size | Use |
  | --- | --- | --- |
  | `hdmusiclogo` | 800x310 PNG, transparent | Preferred logo |
  | `musiclogo` | 400x155 PNG, transparent | Fallback logo |
  | `artistbackground` | 1920x1080 JPG | Preferred backdrop |
  | `artistthumb` | small JPG | Not needed |
  | `musicbanner` | 1000x185 | Not needed |

- Keys: a **project key** is required and only sees images approved more than 7 days ago. An
  optional **personal key** (free fanart.tv account) cuts that delay to about 48 hours. Shipping a
  project key in open-source client code is common practice; Jellyfin's plugin does so and offers a
  personal-key setting.
- Most `hdmusiclogo` images are white on transparent. This is an observed pattern, not a documented
  rule.
- In November 2025 the API briefly returned bare filenames instead of full
  `https://assets.fanart.tv/...` URLs, and redirect loops. Parse defensively and accept both forms.
- **Terms** ([terms and conditions](https://fanart.tv/terms-and-conditions/), reviewed 2026-11-29):
  - Uploaded content "may be used in any way by us, or anyone", with no attribution or royalty owed
    to the uploader.
  - Copyright stays with the original owners; fanart.tv handles removal requests through DMCA
    takedowns (copyright@fanart.tv).
  - There are no API-specific conditions in the terms: no attribution requirement, no commercial or
    app-store restriction, and no published rate limit.
- Naviamp's obligations: request a project key ([create a key](https://fanart.tv/get-an-api-key/)),
  cache responses so lookups stay light, and display images as served. Crediting fanart.tv on the
  About page is not required but is a courtesy to a fan-run service.

### TheAudioDB

- Lookup: `https://www.theaudiodb.com/api/v1/json/{key}/artist-mb.php?i={mbid}`.
- Fields: `strArtistLogo`, `strArtistClearart`, `strArtistCutout` (PNG), `strArtistWideThumb`,
  `strArtistFanart` through `strArtistFanart4` (JPG). Append `/medium` or `/small` to an image URL
  for smaller renditions.
- Limits: the free test key `123` gives limited results at 30 requests/min. Premium ($8/month) gives
  100/min. Exceeding the limit returns HTTP 429.
- **Terms** ([terms of use](https://www.theaudiodb.com/docs_terms_of_use.php), last updated
  01/07/2025, reviewed 2026-11-29):
  - **Free API:** for development projects only; "You cannot publish apps to an appstore unless you
    are a paid subscriber." Naviamp is distributed through Google Play, the Microsoft Store and
    Apple's stores, so the free key is not an option.
  - **Paid API:** apps are allowed within the rate limit, but must mention TheAudioDB as the source
    of the data.
  - **Copyright:** artwork must not be passed off as Naviamp's own and should link back to
    TheAudioDB where appropriate. Trademarked logos must be used as is and not modified. The
    `strCreativeCommons` field marks artwork that is Creative Commons licensed.
  - Only the official API endpoints may be used; no website scraping.
  - Whoever holds the key is responsible for third parties using it, so a shared Naviamp key would be
    Naviamp's responsibility.
- Not planned for #740 (owner decision, December 2026): fanart.tv coverage is good enough. Possible
  future work is tracked in [#810](https://github.com/goosepod/naviamp/issues/810).
- Options if TheAudioDB is wanted later:
  1. Naviamp pays for a subscription, ships that key, and credits TheAudioDB as a source.
  2. Users enter their own paid key in settings, and TheAudioDB is disabled without one. The
     source credit is still shown.

### Not available

- OpenSubsonic: no artist logo or backdrop extension exists or is proposed.
- Navidrome: artist images come from local files, uploads, and Spotify, Deezer or Last.fm agents.
  No logo support or request exists.
- Plex: has a `clearLogo` image type, but Naviamp has no Plex provider.

## Current code

| Concern | Location | Notes |
| --- | --- | --- |
| Artist page UI | `core/ui/.../NaviampArtistDetailUi.kt` (`NaviampArtistDetailContent`, private `ArtistDetailContent`) | A fixed top row with a 96dp circular portrait, name, counts and `NaviampResponsiveActionRow`; the biography (`NaviampProviderDescription`) scrolls below. |
| Artist page model | `SharedArtistDetailUi` (`NaviampSharedModels.kt`), mapped by `ArtistDetails.toSharedArtistDetailUi` (`MediaUiMappers.kt`) | `coverArtUrl` is the `largeImageUrl` when artist information is enabled, with the server cover as `fallbackCoverArtUrl`. |
| Domain | `ArtistInfo` (`core/domain/.../Models.kt`), cache DTO `ArtistInfoDto` (`ProviderResponseService.kt`) | No `musicBrainzId`, logo or backdrop fields. |
| Navidrome mapping | `NavidromeProvider.artistInfo()` / `artistInfoObject` | Drops `musicBrainzId` from `getArtistInfo2`. |
| Jellyfin mapping | `JellyfinProvider` | Only `Images/Primary`; returns no `ArtistInfo`. |
| Now Playing precedent | `NowPlayingDisplaySettings` (`AppSettings.kt`), `NaviampFilledNowPlayingArtwork` | Full-bleed cropped artwork under a vertical gradient, deliberately without blur. |
| Colors | `rememberNaviampCoverArtGradientColors`, `naviampAlbumPalette` | Reusable for tinting the page from the backdrop. |
| Image loading | `NaviampCoverArt`, `NaviampCoverArtCache` (`NaviampCoverArt.kt`) | Custom loader with an LRU cache. `NaviampCoverArt` always clips, crops, and paints a placeholder, so it cannot draw a transparent logo. |
| Shape policy | `NaviampMediaArtworkShape.kt` (`mediaArtworkIsCircular`) | Artists are circular. |
| Settings sync | `SettingsSyncDocument.kt`, `SettingsSyncMapping.kt`, `SettingsSyncMappingTest.kt` | A new `InterfaceSettings` field with a default is exported, imported and synced automatically. |

## Proposed design

### Common model

- Add `musicBrainzId` to `ArtistInfo` and its cache DTO, and map it in the Navidrome provider.
- Add a provider-neutral `ArtistArtwork` (or fields on `ArtistInfo`): `logoUrl`, `backdropUrls`,
  and the source of each, for diagnostics.
- Add a common `ArtistArtworkResolver` in Core with this order:
  1. Provider-supplied images (Jellyfin `Logo` / `Backdrop`).
  2. fanart.tv by MusicBrainz ID.
  3. TheAudioDB by MusicBrainz ID, only when a paid key is configured (see its terms above).
  4. No logo: the text name. No backdrop: the existing `largeImageUrl` or server cover.
- Lookup, caching, negative caching, rate limiting and fallback order all live in common code. The
  only platform piece is the existing HTTP byte loader.

### Caching and rate limits

- Cache the fanart.tv and TheAudioDB JSON per MusicBrainz ID for days to weeks, including "no
  result" responses.
- Cache image bytes on disk through the existing cover-art pipeline.
- If TheAudioDB is added, use a client-side limiter that stays under the paid key's rate limit
  (100 requests/min for premium).
- Fetch logos only when the immersive layout is enabled and the artist page is opened. No bulk
  prefetch.

### Immersive header UI

- New setting: artist page style **Standard** (default) or **Immersive**, in `InterfaceSettings`
  next to `NowPlayingDisplaySettings`. An optional **Show artist logos** toggle under it.
- Layout, in the shared `NaviampArtistDetailContent`:
  - A full-bleed, cropped backdrop with a gradient into the page background, following
    `NaviampFilledNowPlayingArtwork`.
  - The logo near the bottom of the image, over a darkened region. If there is no logo, the name as
    large text in the same place.
  - The existing action row, then the biography and the rest of the page.
  - Tint the page from the backdrop with `rememberNaviampCoverArtGradientColors`.
- A new `NaviampArtistLogo` composable draws the PNG without clipping, cropping, or a placeholder.
  It fits the image inside a bounded box (for example, at most 70% of the width and a fixed maximum
  height) and keeps a text fallback for accessibility (`contentDescription` = artist name).
- Legibility: place the logo only over the scrimmed part of the image, with a soft shadow drawn
  behind it. If a logo's dominant luminance is dark, use a light scrim instead. Never recolor, tint,
  crop or reshape the logo itself; logos are trademarks and are drawn as served.
- Attribution: when an image shown on the page came from TheAudioDB, credit it as the source (for
  example, a small source line under the biography, plus the About page).
- Image quality: prefer 1920x1080 backdrops (Jellyfin `Backdrop`, fanart.tv `artistbackground`,
  TheAudioDB `strArtistWideThumb` / `strArtistFanart`). `largeImageUrl` is often a 300–640px square,
  which is acceptable on phones but soft on wide desktop windows. Review the
  `CoverArtSize.Hero` decode cap for backdrops.
- Wide layouts: limit the hero height and keep the logo and actions readable. Do not stretch a
  square image across a desktop-width window without a cap.

### Settings

- The artist page style and logo toggle are cross-platform settings: include them in export,
  import, and sync, with defaults for older exports, and extend `SettingsSyncMappingTest`.
- The optional personal fanart.tv key is a credential. The owner decided it syncs: it is part of
  settings export, import and sync, trimmed on import, blank meaning none, and redacted from logs.
  A user TheAudioDB key, if offered later, needs the same decision.
- All new labels go in `strings.xml` and every maintained translation.

## Project policy

- **Circular artist images.** AGENTS.md ("Artwork Shapes") now allows a full-bleed artist backdrop
  without a circular clip. Backdrops get their own media kind in the shared shape policy, and the
  artist portrait stays circular everywhere it appears. The same section requires logos to be drawn
  unclipped and unmodified.
- **Animation cost.** If the header collapses, fades, or moves with scrolling, it falls under the
  "Small Animations Must Stay Cheap" rule: use transforms on cached content and record the required
  measurements. A static header has no such cost.

## Suggested phases

1. **Jellyfin logos and backdrops, plus the immersive layout option.** No external services.
2. **Keep the MusicBrainz artist ID** from Navidrome and OpenSubsonic responses.
3. **fanart.tv** (implemented). The project key is read at build time from the
   `naviamp.fanartTv.projectKey` Gradle property or the `NAVIAMP_FANARTTV_PROJECT_KEY` environment
   variable (the release workflow passes the `NAVIAMP_FANARTTV_PROJECT_KEY` repository secret). Builds
   without a key skip fanart.tv lookups silently. Lookups run only on the Immersive page, only when the
   provider left a logo or backdrop missing, and only by MusicBrainz ID. Hits are cached for 14 days and
   misses for 3 days; failures are not cached. Requests are limited to 5 per 10 seconds.
Not planned: a TheAudioDB fallback, only with a paid key and visible source credit, is possible
future work in [#810](https://github.com/goosepod/naviamp/issues/810).

## Acceptance criteria

- The artist page offers Standard and Immersive styles; Standard is the default and unchanged.
- In Immersive, an artist with a logo shows it over a readable scrim; an artist without one shows the
  name as large text, and the page still looks complete.
- Logos are found by MusicBrainz ID or provider image only, never by name.
- Logos are drawn exactly as served, with no recoloring or reshaping.
- fanart.tv is credited in the app, as its API terms require.
- Logo and backdrop lookups are cached, including misses, and stay within source rate limits.
- The new settings round-trip through export, import and sync, with defaults for older exports.
- All new strings are translatable.
- Verified on phone, tablet, and wide desktop layouts in light and dark themes.
