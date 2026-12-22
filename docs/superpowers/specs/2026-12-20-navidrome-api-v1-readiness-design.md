# Navidrome API v1 readiness

Tracking issue: goosepod/naviamp#175.

## Intent

Navidrome is building a new native API, **Navidrome API v1** (`/api/v1`), separate from
OpenSubsonic. It ships in the nightly `deluan/navidrome:develop` image behind
`ND_DEVAPIV1=true`. Every operation is currently `x-stability-level: alpha` and no release
version has been announced.

The goal is for Naviamp to be ready to switch to v1 as soon as Navidrome releases it.
Naviamp should support v1 on day one instead of starting work after the release. To get
there, Naviamp builds v1 support incrementally against a live nightly server, keeps up with
upstream spec changes as they happen, and keeps the work invisible to users until v1 is ready.

## Goals

- A disposable nightly Navidrome on the entertainment server, with API v1 turned on and fed by
  the real music library.
- A v1 client in the Navidrome provider's shared code. It discovers what the server supports
  and serves each area through v1 when the server offers it, otherwise through Subsonic.
- A hidden developer toggle that turns v1 on for one server. With the toggle off, behavior is
  byte-for-byte today's behavior.
- Upstream drift shows up quickly: a committed spec snapshot, contract tests, and a script that
  reports what changed upstream.
- An early answer on whether v1 track/release/artist IDs match Subsonic IDs, since that
  decides whether switching over needs an identity migration.

## Non-goals

- Shipping v1 to users before Navidrome marks the relevant operations beta or stable and
  announces readiness.
- Dropping Subsonic. Older Navidrome servers and other OpenSubsonic servers still use it.
- Replacing the current internal Navidrome API (`/api/*` with the legacy native token) for
  smart playlists and similarity admin, until v1 offers equivalents.
- Building UI that only v1 makes possible. That comes after release.

## Anti-goals

- A long-running branch that drifts from `main`. This was decided: the work lands on `main` in
  small PRs.
- Any user-visible change, extra request, or regression while the toggle is off.
- Breaking or migrating the real listening server or its database.
- v1 logic in platform modules. All of it lives in `providers/navidrome` `commonMain` and
  `core`.
- Exporting the grant secret, or logging it.

## Constraints

- **Alpha churn.** Navidrome's CI does not guard alpha operations against breaking changes.
  Expect several upstream PRs a week. Clients must accept unknown enum values.
- **Current upstream coverage** (2026-12-20):
  - Present: `/server`, `/capabilities`, auth (login, logout, setup, password, grants),
    `/tracks`, `/releases`, `/artists`, `/genres`, `/tags/{name}`, `/fields`.
  - In open PRs: groups, indexes and facets.
  - Absent: streaming and downloads, artwork, playlists, search, playback reporting and
    scrobbling, favorites and ratings, play queue, and media tokens for external devices. Until
    these land, v1 can serve browsing only.
- **Auth.** `POST /auth/login` (username, password, `client`, `clientVersion`, grant name,
  scopes) returns an opaque `ndg_…` secret, sent as `Authorization: Bearer`.
  - Grants expire after 90 idle days, and a revoked grant stops working within about one minute.
  - Expired and revoked grants both return `unauthorized`.
  - A v1 password change can end the user's Subsonic and native sessions on the same server.
  - Errors are RFC 9457 `application/problem+json`. A 429 includes `Retry-After`.
- **Repository rules** (AGENTS.md):
  - Core is the product.
  - Platform files stay untouched unless a concrete native boundary requires a change.
  - New UI strings go in every translation.
  - Migrations: `33.sqm` is the latest on `main`. Any schema change becomes a single unreleased
    `34.sqm`, edited in place until it ships.

## Approaches considered

1. **Long-running branch** rebased onto `main`. This keeps `main` clean, but it means constant
   conflicts against a provider of about 3,000 lines that changes every release. It also
   breaks the short-lived-branch workflow. Rejected.
2. **On `main` behind a hidden developer toggle, using per-area capability fallback.**
   **Chosen** by the owner. Each PR is small and reviewable. The code compiles and is tested
   with everything else, so it cannot rot. Switching over is a matter of defaults once
   Navidrome releases.
3. **A separate `NavidromeV1Provider`** registered next to the existing provider. This gives a
   clean separation, but it duplicates connection, caching and identity handling, and it
   forces an all-or-nothing switch while v1 lacks streaming. Rejected.

## Design

### 1. Test server (entertainment server)

- Reuse the existing disposable `navidrome-test` service in
  `/opt/docker/stacks/media-serving/compose.yml` on `entertain`.
  - It already runs `ND_DEVAPIV1=true` on port 4534.
  - It has its own data directory, `/opt/appdata/navidrome-test/data`.
  - It mounts `music/Various Artists` read-only.
  - Move its image from the pinned `deluan/navidrome:pr-6227` (the September foundation build)
    to `deluan/navidrome:develop`.
- The listening server (`navidrome`, port 4533) is never touched. Nightly builds run one-way
  database migrations, so only the test instance's data may be changed.
- Update it by pulling `:develop` and recreating the container. This is manual, or run by a
  small script on the server; not Watchtower on other containers.
- Record the host, port, compose file location and update command in
  `docs/testing/navidrome-api-v1.md`. Credentials go only in environment variables, as
  `docs/testing/sonic-radio.md` does.

### 2. Spec tracking

- Commit `providers/navidrome/api-v1/openapi.json`, as served by the test server's
  `/api/v1/openapi.json`, plus a `SOURCE` note giving the server version, which includes the
  upstream commit, and the date. JSON avoids a YAML dependency.
- Add a small JVM tool, `tools/navidrome-api-v1-diff`. It compares the snapshot with a running
  server's `/api/v1/openapi.json` and prints:
  - added, removed and changed operations
  - schema field changes
  - `x-stability-level` changes, flagging any move to beta or stable
- Updating the snapshot is a deliberate commit. That commit carries the matching client changes.
- The client models are hand-written, `kotlinx.serialization` with `ignoreUnknownKeys`, and
  cover only the fields Naviamp uses. Code generation is not used, because every regeneration
  of an alpha spec would churn through the whole client.

### 3. Shared v1 client (`providers/navidrome` `commonMain`)

- `NavidromeApiV1Client`, over the existing `NavidromeHttpClient`/Ktor stack:
  - Discovery: `GET /server` and `GET /capabilities`.
  - Grant login and logout.
  - Paged reads of tracks, releases, artists and genres.
  - Problem+json errors mapped to typed failures (unauthorized, insufficient scope,
    rate-limited with `Retry-After`, unknown).
- `NavidromeApiV1Session` owns the grant:
  - Login uses `client = "Naviamp"` and a stable `clientVersion`.
  - Scope is `read` until write operations exist.
  - On `unauthorized`, re-login once using the saved password, then surface a sign-in-required
    status.
  - On 429, honor `Retry-After` through the provider's existing rate-limit backoff, without
    blind retries.
- `NavidromeApiV1Capabilities` records which modules and areas the server advertises. Naviamp
  checks modules, never version numbers.
- **Per-area routing inside `NavidromeProvider`:** each area (tracks, albums, artists, genres,
  and later search, playlists, artwork, streaming, reporting, state) asks whether v1 is
  enabled for this server and the server advertises the area. If so, it uses the v1 client;
  otherwise it uses Subsonic, unchanged.
  - The v1 results map into the same domain models.
  - Routing code may be moved out of `NavidromeProvider.kt` into a focused file where that
    keeps the change readable.
- **ID compatibility probe:** a test helper and a diagnostics check compare a sample of v1 IDs
  with Subsonic IDs on the same server.
  - If they match, v1 shares Naviamp's existing identities.
  - If not, routing for an area stays off until a mapping or migration is designed, and the
    finding goes on #175.

### 4. Hidden developer toggle

- **Developer options flag.** Add a shared, device-local flag. It is revealed by tapping the
  version line on the About page seven times and hidden again from the same place. This is
  shared UI with no platform code.
- **Per-server switch.** When developer options are on, the Navidrome server's settings show
  **Use Navidrome API v1 (experimental)**. Turning it on:
  1. Logs in to v1.
  2. Stores the grant.
  3. Enables routing for the areas the server advertises.
  4. Shows which areas are using v1.
- **Storage.**
  - The grant secret goes in a new protected column on the media source, through the existing
    `credentialProtector` used for `native_token`.
  - The switch state goes in a new column on the same row.
  - Both are added in one unreleased `34.sqm`.
  - Both stay out of settings export/import and sync: the grant is a secret, and the switch is
    a device-local developer setting.
- New strings go in `strings.xml` and every maintained translation.
- With developer options off, nothing changes, and Naviamp sends no v1 requests at all.

### 5. Testing

- Common tests in `providers/navidrome/commonTest`:
  - Fixture JSON for each v1 operation, taken from the snapshot spec's examples or from live
    captures.
  - Error mapping, re-login, and handling of rate limits and unknown enums.
  - Per-area fallback.
  - A test that the toggle-off path never issues a v1 request.
- An opt-in live test against `navidrome-test`, driven by environment variables and skipped when
  they're absent. It runs discovery, login, paging every implemented area, and the ID
  compatibility probe.
- Compile and test the common code on Android, JVM/Desktop and iOS, as AGENTS.md requires.

### 6. Switching over when Navidrome releases

When Navidrome announces v1 readiness and the needed operations reach beta or stable:

1. Switch from toggle-gated routing to capability-gated routing by default. Naviamp then uses
   v1 wherever the server advertises it.
2. Promote the developer switch to a normal per-server setting, or remove it.
3. Then follow the normal release process.

The work on #175 keeps a running checklist of areas: missing upstream, implemented in
Naviamp, and verified live.

### 7. Decisions settled after review (builder's calls, owner may override)

- **What an "area" covers.** In PR 4, routing covers only the paged library browse: library
  tracks, albums, artists and genres pages and their alphabetical offsets. Album detail,
  discography, album lists, random songs, favorites, radio and mixes stay on Subsonic until v1
  can serve them without losing data.
  - If the ID probe shows v1 and Subsonic IDs match, artwork for v1 rows uses the existing
    Subsonic cover-art URL for the same ID.
  - Starred state, rating and play count on v1 rows are reported as unknown, not as false or
    zero, until v1 exposes them. Naviamp makes no extra Subsonic calls to fill them in.
  - If the IDs do not match, no area is routed (see the ID compatibility probe).
- **Login without a saved password.** If the source has a saved password, turning on the switch
  uses it. If it doesn't (for example an API-key source), the switch asks for the password
  once. The password is used only for that login and stored only where the source already
  stores one.
  - If the grant later expires or is revoked, the server shows the existing sign-in-required
    status, and turning the switch back on asks again.
- **Hiding developer options again.** This suspends all v1 routing and requests, but keeps each
  server's grant and switch state. Turning a server's switch off logs out its grant and clears
  it. The toggle-off test covers both "developer options hidden" and "switch off".
- **Which servers get the switch.** Only sources with the Navidrome provider profile, and only
  when `GET /api/v1/server` answers. Generic Subsonic and Bandcamp profiles never show it.
- **Settings sync rewrites.** When a sync import rewrites a source with the same server URL and
  username, it keeps the grant and switch columns. If either changes, it clears them. This
  follows the existing `nativeToken` rule in `SettingsSyncMapping`.

### 8. Contract for wiring the session (PR 3)

These requirements come from reviewing the PR 2 client and session:

- **Persist a changed secret.** `NavidromeApiV1Session` re-logs in on its own and changes
  `secret`. PR 3 must persist the new value through `credentialProtector` after any call that
  changed it. The session offers no change callback yet; add one, or compare before and after
  each call.
- **Sign-out isn't permanent.** `signOut()` stops in-flight calls from logging in again, but a
  new `call` logs in again if `passwordProvider` still returns a password. A signed-out source
  must return null from `passwordProvider`, or its session must be discarded.
- **A cancelled login can leave a grant on the server.** This happens when a call is
  cancelled after the server has issued the grant but before the session stores it. A later
  pass may revoke orphaned grants through `/auth/grants`.
- **Status UI follows the error type.** For non-401 errors, the exception message carries the
  server's problem `title`, truncated to 120 characters. User-facing status must follow the
  error type, not the message.
- **`client`, `models` and `session` are `internal`.** Routing in PR 4 lives in the same
  module, so visibility only needs widening if another module must reach them.

## Order of work (each step is one PR to `main`)

1. Set up and document the server; commit the spec snapshot and the diff script.
2. Add the v1 client: discovery, auth and errors, with tests.
3. Add the developer options flag, the per-server switch, and storage in `34.sqm`.
4. Route tracks, releases, artists and genres, and run the ID compatibility probe.
5. Add each further area as upstream merges it: search, playlists, artwork, streaming,
   reporting, user state.

## Left to the builder

- Exact file split inside the provider, model names, and how much of the routing to extract.
- The format of the diff script's output.
- The exact wording of the new strings.
