# fanart.tv artist logos and backdrops (#740, phase 3) — December 2026

This record covers phase 3 of the immersive artist page: artist logos and backdrops from fanart.tv
for connections whose server supplies none (Navidrome, OpenSubsonic and Subsonic). It separates what
was tested automatically from what is still unverified.

## Scope

- A common fanart.tv client for `webservice.fanart.tv/v3.2/music/{mbid}`, looked up by MusicBrainz
  artist ID only. The logo is the most-liked `hdmusiclogo`, falling back to `musiclogo`; backdrops are
  `artistbackground` images, most liked first. Bare file names are expanded to
  `assets.fanart.tv` URLs, and anything that is not an https image URL is dropped.
- `resolveArtistArtwork` order: provider images (Jellyfin) first, then fanart.tv, then the
  artist-information image and the server cover. fanart.tv only fills what the provider left
  missing.
- Lookups run only on the Immersive page, once per opened artist, and only when the artist has a
  MusicBrainz ID and is missing a logo (with logos on) or a backdrop.
- Disk caching through the shared response cache, shared by every connection: hits for 14 days,
  misses for 3 days, failures not cached. A client-side limiter allows 5 requests per 10 seconds.
- Project key: read at build time from the `naviamp.fanartTv.projectKey` Gradle property or the
  `NAVIAMP_FANARTTV_PROJECT_KEY` environment variable. The tag release workflow passes the
  `NAVIAMP_FANARTTV_PROJECT_KEY` repository secret. Without a key, lookups are skipped silently and no
  HTTP client is created. The key is never committed.
- Personal key: a new **fanart.tv personal API key** field under the artist page settings, sent as
  `client_key`. By owner decision it syncs: it is part of settings export, import and sync, trimmed on
  import, blank meaning none, and redacted from `toString`.
- Attribution, as fanart.tv's API terms require for public apps: About → Thanks has an
  **Artwork** section that credits fanart.tv and opens fanart.tv when tapped, the same credit link
  sits under the personal-key field, and the TV About screen lists the credit after the changelog.
  Both strings are in `strings.xml` and every translation.
- Logo placement: logos are sized and placed by their visible pixels, so the transparent margin of
  a fanart.tv HD logo (a fixed 800 × 310 frame) no longer pushes the visible logo away from the
  bottom-start corner. The whole image is still drawn unmodified and unclipped.
- The immersive backdrop stays clickable to enlarge but no longer draws a hover or press overlay;
  the standard artist page keeps its effect.
- Not in scope: TheAudioDB (phase 4).

## Automated checks

- `:core:*` JVM tests pass with no failures: `:core:domain` 1,443, `:core:presentation` 1,171,
  `:core:ui` 1,025, `:core:app` 325, `:core:storage` 118, `:core:audio-tags` 30, `:core:testkit` 18,
  `:core:bootstrap` 15, `:core:tls-testkit` 9.
- `:core:domain`, `:core:ui`, `:core:presentation` and `:core:bootstrap` compile for
  `iosSimulatorArm64`. iOS tests run in CI on the pull request.
- `verifyCoreFirstArchitecture --no-configuration-cache` passes.

New tests:
- `FanartTvArtistArtworkTest` (`:core:domain`): response mapping (most-liked HD logo, standard-logo
  fallback, bare file names, http upgrade, malformed and empty responses), request URL with and
  without the personal key, MusicBrainz ID validation, hit / miss / failure classification, the
  14-day hit and 3-day miss lifetimes, failures not cached, the disk cache shared across service
  instances, the no-key path (no request and no HTTP client), no lookup by name, rate-limiter spacing
  and concurrent callers, resolver priority, and when a lookup is needed.
- `SettingsSyncMappingTest` (`:core:domain`): the personal key round-trips through export, import and
  sync; imported keys are trimmed and blank means none; older exports default to no key; the key is
  redacted from logs.
- `NaviampCoreMediaDetailControllerTest` (`:core:presentation`): the Immersive page fills the missing
  logo and backdrop from one lookup that carries the personal key and is not repeated on settings
  changes; the Standard page and artists without a MusicBrainz ID never query fanart.tv.
- `NaviampFanartTvCreditUiTest` (`:core:ui`): About → Thanks shows the Artwork section and the
  fanart.tv credit, and tapping the credit opens `https://fanart.tv`. The existing About and TV
  settings UI tests still pass.
- `LogoVisibleBoundsTest` (`:core:ui`): visible-pixel bounds, single pixels, fully transparent images
  and the near-transparent threshold.
- `NaviampArtistLogoUiTest` (`:core:ui`): the visible logo sits at the hero's bottom-start inset and
  reaches its start edge, is sized by its visible pixels within the limits, a transparent gap shows
  exactly what is beneath, and a fully transparent logo keeps its whole frame.
- `NaviampArtistImmersiveDesktopTest` (`:core:ui`): hovering the backdrop leaves its pixels unchanged.

## Platform diff

No Android, Desktop or iOS host production file changed. The lookup is created in the common
`naviampCoreStoredServiceCatalog`, which every host already calls, and the cache reuses the shared
`ProviderResponseCacheRepository` that every host already passes.

## Manual checks

- A live request with the project key to `webservice.fanart.tv/v3.2/music/{mbid}` for a well-known
  artist returned HTTP 200 with HD logos and artist backgrounds.
- The owner reviewed a local desktop build with the project key on Navidrome: fanart.tv logos and
  backdrops appear on the Immersive page. The hover fix and logo placement were then installed on
  desktop and an Android phone (Pixel 6a) for the owner's review.

## Unverified

- The owner adds the `NAVIAMP_FANARTTV_PROJECT_KEY` secret before release builds include the key.
- The personal-key field has not been checked on a device.
