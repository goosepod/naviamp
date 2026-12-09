# Immersive artist page (#740, phases 1 and 2) — December 2026

This record covers the optional immersive artist page with artist logos: automated results, the
whole-branch review, and the owner's real-app checks. It separates what was tested automatically,
what the owner saw, and what is still unverified.

## Scope

- Phase 1: Jellyfin artist logos and backdrops, the Standard / Immersive artist page style and the
  artist logo setting.
- Phase 2: the MusicBrainz artist ID from Navidrome / OpenSubsonic is kept in the domain model and
  response cache. It has no visible effect until phase 3.
- Not in scope: fanart.tv and TheAudioDB lookups (phase 3), any personal-key UI, and the TV artist
  page. Logos therefore appear only for Jellyfin servers today.

## Automated checks

- `:core:ui:jvmTest`: 1,025 tests pass, including the immersive page, logo, settings and desktop
  pixel tests.
- `:core:domain`, `:core:presentation`, Jellyfin and Navidrome provider JVM tests,
  `:core:domain` and `:core:ui` Android host tests, and `:apps:android:testDebugUnitTest` pass.
- `:core:ui:compileKotlinIosSimulatorArm64` compiles. iOS tests run in CI on the pull request.
- `verifyCoreFirstArchitecture` passes. It has to run without the configuration cache, a
  limitation of the existing build script.
- No Android, Desktop or iOS host production file changed; all behaviour is in common code.

Pixel tests capture a real desktop window and check that:
- the backdrop starts at the top edge of the page;
- the backdrop fades over at least 120 dp below the hero, with no hard edge at the hero bottom or
  where the fade ends;
- the release count and actions sit over the fade and keep at least 3:1 contrast in the light
  theme;
- the page tint reaches the screen edges and comes from the backdrop that actually loaded;
- a backdrop that fails to load cannot be tapped, and a fallback backdrop that loads can;
- the enlarged backdrop uses the window rather than the small portrait dialog;
- logo pixels are drawn unmodified, bounded, and at their own aspect ratio, with fallback to the
  name when a logo fails or logos are off;
- the artist name uses the interface font chosen in Settings.

## Review

A fresh whole-branch review found no critical issues and two important ones. Both were fixed with
tests that failed first:
- the enlarged backdrop opened in the small portrait dialog;
- the page tint stopped 12 dp short of the screen edges.

Pull request review comments, each fixed with a test that failed first:
- When the server cover is the only artist image, the backdrop now requests the hero-sized image;
  the round portrait keeps the thumbnail.
- The backdrop can be tapped only after the primary or fallback image decodes, and the enlarged
  view opens the image that loaded.
- The page tint comes from the backdrop that loaded, including the fallback.

Deferred minor findings:
- The previous artist's tint shows briefly until the new artist's palette loads.
- A cached logo still shows the name for one frame before the logo appears.
- Logos and backdrops re-decode as a desktop window is resized. Logos also sample a palette they
  never use.
- At about 200% font scale, a two-line name can reach the back button on the smallest hero.
- Jellyfin returns artist info when only a MusicBrainz ID exists, where the design says none.
- The hero tap has no spoken label, as with the Standard portrait.
- Only two backdrop candidates are tried.

## Owner checks

- Windows test build: reviewed.
- macOS, phone-width window, Navidrome server. The owner asked for four changes, all now made:
  - the backdrop starts at the top edge;
  - the backdrop fades down the page like filled Now Playing artwork, with the actions and
    biography over the fade;
  - the description under "Show artist logos" is removed;
  - the artist name follows the chosen interface font.

  No logos appeared, as expected: Navidrome has no artist logo field.
- In the light theme, text over the fade was hard to read. Below the name, the scrim now changes
  to a wash of the page colour. The owner accepted the fade and asked for this fix.

## Unverified

- The final build has not been rerun on the Mac after the light-theme fix.
- No Android device or iOS device checks have been made.
- No real Jellyfin server with logos has been tried. Logo rendering is covered by the
  pixel tests above.
- On light pages, a logo's soft shadow reaches slightly past the hero onto the wash.
