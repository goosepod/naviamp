# Navidrome API v1 Foundation Implementation Plan (PRs 1–2)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or
> superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`)
> syntax for tracking.

**Goal:** Put the disposable test server on Navidrome's nightly build, commit a tracked copy of the
API v1 spec with a drift-report tool, and add a tested shared v1 client (discovery, grant login,
problem errors, paged library reads) that nothing in the app calls yet.

**Architecture:**
- All client code lives in `providers/navidrome` `commonMain`, in a new
  `app.naviamp.provider.navidrome.v1` package. It uses the existing `NavidromeHttpClient`, so TLS,
  custom headers and rate-limit backoff come for free.
- The drift tool is a JVM-only module under `tools/`, modelled on `tools/genre-ontology`.
- No storage, UI, toggle or routing changes. Those are PRs 3–4 and get their own plan.

**Tech Stack:** Kotlin Multiplatform (jvm, android, iosArm64, iosSimulatorArm64),
kotlinx.serialization 1.13, kotlinx-coroutines-test, Docker Compose on `entertain`.

**Spec:** `docs/superpowers/specs/2026-12-20-navidrome-api-v1-readiness-design.md`

## Global Constraints

- Branch `feature/175-navidrome-api-v1` from `main`. Every commit message references `#175`,
  ends with the attribution line from the session, and never mentions AI tooling in the body.
- No Android, Desktop or iOS production source changes in this plan.
- The listening server `navidrome` (port 4533) is never modified, restarted or pulled. Only the
  `navidrome-test` service is.
- The grant secret never appears in logs, `toString()`, exception messages, or test failure
  output.
- Enums from the server (`Problem.code`, scopes, capability keys) are open. An unknown value maps
  to an `Unknown`/raw form and never throws.
- JSON decoding uses `ignoreUnknownKeys = true`. Models cover only the fields listed here.
- Login sends `client = "Naviamp"`, `clientVersion` = the app version, `name` = the device
  display name, and `scopes = ["read"]`.
- Paging: `limit` is 1–2000 (server default 100).
- `GET /server` is unauthenticated. Every other call sends `Authorization: Bearer <secret>`.
- Base URL: `${connection.normalizedBaseUrl}/api/v1`. The auth endpoints are under the same
  prefix (`/api/v1/auth/login`).

## Review Focus

1. **Proxy or base-path servers:** a server behind a reverse-proxy subpath
   (`https://host/navidrome`) must call `https://host/navidrome/api/v1/...`, never
   `https://host/api/v1`. Test in Task 4.
2. **A 401 whose body isn't problem JSON:** proxies return HTML 401/502 pages. These must map to
   `Unauthorized`/`Unknown` without throwing a parse error or leaking the body into the message.
   Test in Task 3.
3. **A login rejected for a bad password must not loop:** `NavidromeApiV1Session` re-logs in
   at most once per failed call, and never after the login itself returns `unauthorized`.
   Test in Task 5.
4. **Nullable fields the spec marks nullable:** for example `release`, `displayArtist`, and
   `total` when `total=false`. These must decode to null, not fail. Test in Task 3.
5. **The secret in a failure path:** an exception thrown during login, or a 401 retry, must not
   carry the `ndg_…` secret or the password in its message. Test in Task 5.

---

### Task 1: Move `navidrome-test` to the nightly image and document it

**Files:**
- Modify (on `entertain`): `/opt/docker/stacks/media-serving/compose.yml`, the `navidrome-test`
  service only
- Create: `docs/testing/navidrome-api-v1.md`

**Interfaces:**
- Produces: a server at `http://entertain:4534` (use the same host name the existing tests use)
  serving `/api/v1/openapi.json`, plus env var names `NAVIAMP_API_V1_TEST_URL`,
  `NAVIAMP_API_V1_TEST_USER`, `NAVIAMP_API_V1_TEST_PASSWORD`, used by Tasks 2 and 6.

- [ ] **Step 1: Back up the test data directory**

  Run: `ssh entertain 'sudo cp -a /opt/appdata/navidrome-test/data /opt/appdata/navidrome-test/data.pre-develop-20261220'`

  Expected: exit 0. `ls /opt/appdata/navidrome-test/` shows both directories.

- [ ] **Step 2: Change only the image line of `navidrome-test`**

  Change `image: deluan/navidrome:pr-6227@sha256:0e96…` to `image: deluan/navidrome:develop`.
  Keep a `.bak-20261220` copy of `compose.yml` first.

  Verify: `diff compose.yml.bak-20261220 compose.yml` shows exactly one changed line.

- [ ] **Step 3: Pull and recreate only that service**

  Run: `ssh entertain 'cd /opt/docker/stacks/media-serving && docker compose pull navidrome-test && docker compose up -d --no-deps navidrome-test'`

  Then check: `docker ps --format '{{.Names}} {{.Image}} {{.Status}}' | grep navidrome`.

  Expected:
  - `navidrome-test deluan/navidrome:develop Up …`
  - `navidrome deluan/navidrome:0.65.0 Up 2 days` (the uptime is unchanged)

- [ ] **Step 4: Verify v1 is live and current**

  Run: `ssh entertain 'curl -s localhost:4534/api/v1/server; curl -s -o /dev/null -w "%{http_code}\n" localhost:4534/api/v1/openapi.json'`

  Expected:
  - `serverVersion` no longer contains `pr-6227`.
  - The second command prints `200`.
  - The spec's paths include `/releases`, `/artists` and `/genres`.
  - If the scan hasn't finished, wait for it: `docker logs navidrome-test | grep -i "scan"`.

- [ ] **Step 5: Write `docs/testing/navidrome-api-v1.md`**

  Contents:
  - host, port, compose path, data path and music mount
  - the one-line update command from Step 3
  - the backup and restore procedure
  - the three env vars
  - that the test account's credentials live only in the tester's environment
  - that `navidrome` (4533) is out of bounds

- [ ] **Step 6: Commit the doc**

  `git add docs/testing/navidrome-api-v1.md && git commit -m "Document the Navidrome API v1 test server (#175)"`

---

### Task 2: Spec snapshot and drift-report tool

**Files:**
- Create: `providers/navidrome/api-v1/openapi.json` (fetched from the test server)
- Create: `providers/navidrome/api-v1/SOURCE.md`
- Create: `tools/navidrome-api-v1-diff/build.gradle.kts` (copy the `tools/genre-ontology`
  pattern: kotlin-jvm, serialization, `application`, `jvmToolchain(21)`, no `:core` dependency)
- Create: `tools/navidrome-api-v1-diff/src/main/kotlin/app/naviamp/tools/apiv1diff/OpenApiDiff.kt`
- Create: `tools/navidrome-api-v1-diff/src/main/kotlin/app/naviamp/tools/apiv1diff/Main.kt`
- Create: `tools/navidrome-api-v1-diff/src/test/kotlin/app/naviamp/tools/apiv1diff/OpenApiDiffTest.kt`
- Modify: `settings.gradle.kts` (add `include(":tools:navidrome-api-v1-diff")`)

**Interfaces:**
- Produces: `data class SpecOperation(val method: String, val path: String, val operationId: String?, val stability: String?)`
- Produces: `data class SpecDiff(val addedOperations: List<SpecOperation>, val removedOperations: List<SpecOperation>, val stabilityChanges: List<Triple<SpecOperation, String?, String?>>, val addedFields: Map<String, List<String>>, val removedFields: Map<String, List<String>>, val requiredChanges: Map<String, Pair<List<String>, List<String>>>)`, where the field maps are keyed by schema name
- Produces: `fun diffSpecs(old: JsonObject, new: JsonObject): SpecDiff`
- Produces: `fun SpecDiff.render(): String`, where an empty diff renders `No changes.`
- Produces: `val SpecDiff.promotedOperations: List<SpecOperation>`, the stability changes whose new level is `beta` or `stable`

- [ ] **Step 1: Write the failing tests**

  Use inline JSON fixtures with two paths.

  `detectsAddedAndRemovedOperations`:
  - old has `GET /tracks`; new has `GET /tracks` and `GET /playlists`
  - `addedOperations.map { "${it.method} ${it.path}" } == listOf("GET /playlists")`
  - `removedOperations` is empty

  `detectsStabilityPromotion`:
  - `x-stability-level` goes from `alpha` to `beta` on `listTracks`
  - `promotedOperations.single().operationId == "listTracks"`
  - `render()` contains `PROMOTED`

  `detectsSchemaFieldAndRequiredChanges`:
  - `Track` gains property `rating` and newly requires `year`
  - `addedFields["Track"] == listOf("rating")`
  - `requiredChanges["Track"]!!.first == listOf("year")`, where the first list is added
    required fields and the second is removed ones

  `identicalSpecsRenderNoChanges`:
  - `diffSpecs(a, a).render() == "No changes."`

- [ ] **Step 2: Run them and confirm they fail**

  Run: `./gradlew :tools:navidrome-api-v1-diff:test`

  Expected: compilation failure (`diffSpecs` unresolved).

- [ ] **Step 3: Implement `OpenApiDiff.kt`**

  - Walk `paths.*.{get,post,put,patch,delete}`.
  - For schemas, compare `components.schemas.*.properties` keys and `required` arrays.
  - Sort every list for stable output.

- [ ] **Step 4: Run the tests and confirm they pass**

  Run: `./gradlew :tools:navidrome-api-v1-diff:test`

  Expected: PASS.

- [ ] **Step 5: Implement `Main.kt`**

  Usage: `run --args="<snapshot.json> <server-base-url>"`.
  - The tool fetches `<server-base-url>/api/v1/openapi.json` with `java.net.http.HttpClient` and
    prints `render()`.
  - It exits 2 if `promotedOperations` is non-empty, so a scheduled run can flag promotions.
  - It sets `workingDir = rootProject.projectDir`, as genre-ontology does.

- [ ] **Step 6: Capture the snapshot and write `SOURCE.md`**

  Run: `curl -sf "$NAVIAMP_API_V1_TEST_URL/api/v1/openapi.json" -o providers/navidrome/api-v1/openapi.json`

  `SOURCE.md` records:
  - the `serverVersion` from `/api/v1/server`
  - the capture date
  - the refresh procedure: run the tool, review the diff, re-capture, and commit the snapshot
    together with the client changes it requires

  Verify: `./gradlew :tools:navidrome-api-v1-diff:run --args="providers/navidrome/api-v1/openapi.json $NAVIAMP_API_V1_TEST_URL"` prints `No changes.`

- [ ] **Step 7: Commit**

  `git add settings.gradle.kts tools/navidrome-api-v1-diff providers/navidrome/api-v1 && git commit -m "Track the Navidrome API v1 spec and report upstream drift (#175)"`

  **PR 1 ends here.** Open the PR against `main` linked to #175. PR 2 continues on a fresh
  branch from `main` after PR 1 merges, or stacked on it if PR 1 is still under review.

---

### Task 3: v1 models and problem-error mapping

**Files:**
- Create: `providers/navidrome/src/commonMain/kotlin/app/naviamp/provider/navidrome/v1/NavidromeApiV1Models.kt`
- Create: `providers/navidrome/src/commonMain/kotlin/app/naviamp/provider/navidrome/v1/NavidromeApiV1Errors.kt`
- Test: `providers/navidrome/src/commonTest/kotlin/app/naviamp/provider/navidrome/v1/NavidromeApiV1ModelsTest.kt`

**Interfaces:**
- Produces: `internal val NavidromeApiV1Json: Json`, with `ignoreUnknownKeys = true`,
  `explicitNulls = false` and `coerceInputValues = true`
- Produces these `@Serializable` data classes. Fields are exactly as listed, and anything not
  marked required is nullable with a default of null:
  - `ApiV1ServerInfo(name, serverVersion, specVersion, setupRequired: Boolean, loginMethods: JsonObject)`, with `val supportsPasswordLogin: Boolean get() = "password" in loginMethods`
  - `ApiV1Capabilities(modules: Map<String, Int>)`. This is built by a custom decoder from the
    top-level object, using each `key -> value.version`. Unknown keys are kept.
  - `ApiV1EntityRef(id: String, name: String)`
  - `ApiV1Track(id, title, release: ApiV1EntityRef?, displayArtist: String?, artists: List<ApiV1EntityRef>, trackNumber: Int?, discNumber: Int?, year: Int?, duration: Double, addedAt: String, updatedAt: String)`
  - `ApiV1Release(id, name, displayArtist: String?, artists: List<ApiV1EntityRef>, year: Int?, trackCount: Int, duration: Double, compilation: Boolean, explicitStatus: String, addedAt, updatedAt)`
  - `ApiV1Artist(id, name, addedAt, updatedAt)`
  - `ApiV1Page<T>(items: List<T>, total: Int?, offset: Int, limit: Int, seed: String? = null)`
  - `ApiV1Item<T>(item: T)`
  - `ApiV1GrantCreated(secret: String, user: ApiV1AuthUser)` with `ApiV1AuthUser(id, userName, name, isAdmin: Boolean)`. `toString()` is overridden to print `secret=<redacted>`.
- Produces: `sealed class NavidromeApiV1Error(message: String) : NavidromeException(message)`, with
  subclasses:
  - `Unauthorized`
  - `Forbidden`
  - `InsufficientScope`
  - `NotFound`
  - `Validation(val fields: List<String>)`
  - `Unavailable`
  - `Unknown(val status: Int, val code: String?)`
- Produces: `internal fun NavidromeHttpException.toApiV1Error(): NavidromeApiV1Error`, which parses
  `responseBody` as a Problem when possible and otherwise maps by status. 401 →
  `Unauthorized`, 403 → `Forbidden` unless the code is `insufficient_scope`, 404 → `NotFound`,
  anything else → `Unknown`. The message uses only `title` (at most 120 characters) and never
  the raw body.

- [ ] **Step 1: Write the failing tests**

  `decodesSpecTrackExample`: use the `/tracks` 200 example from `providers/navidrome/api-v1/openapi.json`, pasted as a string constant.
  - `items.single().id == "8CVKH765t6qS0oxXsJvd2Y"`
  - `release!!.name == "Kind of Blue"`
  - `duration == 562.4`
  - `total == 1`

  `decodesNullableFields`:
  - a track with `"release": null` and `"displayArtist": null`, and a page with `"total": null`, decode without error

  `ignoresUnknownFieldsAndEnumValues`:
  - a release with `"explicitStatus": "spicy"` and an extra `"newField": 1` decodes, keeping `explicitStatus == "spicy"`

  `capabilitiesKeepUnknownModules`:
  - `{"core":{"version":1},"playlists":{"version":2}}` → `modules == mapOf("core" to 1, "playlists" to 2)`

  `problemBodyMapsByCode`:
  - an `NavidromeHttpException(403, """{"title":"Forbidden","status":403,"code":"insufficient_scope"}""")` maps to `InsufficientScope`

  `nonJsonUnauthorizedBodyMapsWithoutLeaking`:
  - `NavidromeHttpException(401, "<html>secret-proxy-page</html>")` maps to `Unauthorized`
  - its message doesn't contain `secret-proxy-page`

  `unknownProblemCodeIsUnknown`:
  - status 418 with code `teapot` maps to `Unknown(418, "teapot")`

  `grantToStringRedactsSecret`:
  - `ApiV1GrantCreated("ndg_abc", …).toString()` doesn't contain `ndg_abc`

- [ ] **Step 2: Run them and confirm they fail**

  Run: `./gradlew :providers:navidrome:jvmTest --tests "app.naviamp.provider.navidrome.v1.*"`

  Expected: compilation failure.

- [ ] **Step 3: Implement the models and error mapping as specified in Interfaces**

- [ ] **Step 4: Run the tests and confirm they pass**

  Run: `./gradlew :providers:navidrome:jvmTest --tests "app.naviamp.provider.navidrome.v1.*"`

  Expected: PASS.

- [ ] **Step 5: Commit**

  `git commit -m "Add Navidrome API v1 models and problem errors (#175)"`

---

### Task 4: `NavidromeApiV1Client`

**Files:**
- Create: `providers/navidrome/src/commonMain/kotlin/app/naviamp/provider/navidrome/v1/NavidromeApiV1Client.kt`
- Test: `providers/navidrome/src/commonTest/kotlin/app/naviamp/provider/navidrome/v1/NavidromeApiV1ClientTest.kt`

**Interfaces:**
- Consumes: Task 3's models and `toApiV1Error()`; `NavidromeHttpClient` (`getResponse`,
  `postJsonResponse`); `NavidromeConnection.normalizedBaseUrl`.
- Produces: `data class ApiV1PageRequest(val offset: Int = 0, val limit: Int = 100, val sort: String? = null, val total: Boolean = true)`. Its `init` requires `limit in 1..2000` and `offset >= 0`.
- Produces: `class NavidromeApiV1Client(baseUrl: String, httpClient: NavidromeHttpClient)`, where
  `baseUrl` is the connection's normalized URL without `/api/v1`. Methods:
  - `suspend fun server(): ApiV1ServerInfo`, with no auth header
  - `suspend fun capabilities(secret: String): ApiV1Capabilities`
  - `suspend fun login(username: String, password: String, client: String, clientVersion: String, grantName: String): ApiV1GrantCreated`
  - `suspend fun logout(secret: String)`
  - `suspend fun tracks(secret: String, page: ApiV1PageRequest): ApiV1Page<ApiV1Track>`
  - `suspend fun track(secret: String, id: String): ApiV1Track`
  - `suspend fun releases(secret: String, page: ApiV1PageRequest): ApiV1Page<ApiV1Release>`
  - `suspend fun release(secret: String, id: String): ApiV1Release`
  - `suspend fun artists(secret: String, page: ApiV1PageRequest): ApiV1Page<ApiV1Artist>`
  - `suspend fun artist(secret: String, id: String): ApiV1Artist`
  - `suspend fun genres(secret: String, page: ApiV1PageRequest): ApiV1Page<ApiV1EntityRef>`
- Every `NavidromeHttpException` is rethrown as `toApiV1Error()`. `NavidromeRateLimitException`
  and `CancellationException` propagate unchanged. IDs are URL-encoded with the provider's
  existing `urlEncode()`.

- [ ] **Step 1: Write the failing tests (using a fake `NavidromeHttpClient` that records URL and headers)**

  `serverCallIsUnauthenticatedAndUnderBasePath`:
  - `baseUrl = "https://host/navidrome"`
  - the recorded URL is `https://host/navidrome/api/v1/server`
  - the headers have no `Authorization`

  `loginPostsCredentialsRequest`:
  - the URL ends with `/api/v1/auth/login`
  - the body JSON has `username`, `password`, `client == "Naviamp"`, `clientVersion`, `name`, and `scopes == ["read"]`
  - it returns the decoded secret

  `pagedReadsSendBearerAndQuery`:
  - `tracks("ndg_x", ApiV1PageRequest(offset = 200, limit = 50, sort = "title", total = false))` hits `/api/v1/tracks?offset=200&limit=50&sort=title&total=false`
  - with `Authorization: Bearer ndg_x`

  `itemReadsUnwrapItemAndEncodeId`:
  - `release("s", "a/b")` hits `/api/v1/releases/a%2Fb` and returns `item`

  `httpErrorsBecomeApiV1Errors`:
  - the fake throws `NavidromeHttpException(401, problemJson)`, and the call throws `NavidromeApiV1Error.Unauthorized`

  `rateLimitAndCancellationPropagate`:
  - the fake throws `NavidromeRateLimitException`, and the call rethrows the same instance

  `pageRequestRejectsOutOfRangeLimit`:
  - `assertFailsWith<IllegalArgumentException> { ApiV1PageRequest(limit = 2001) }`

- [ ] **Step 2: Run them and confirm they fail**

  Run: `./gradlew :providers:navidrome:jvmTest --tests "*NavidromeApiV1ClientTest"`

  Expected: compilation failure.

- [ ] **Step 3: Implement `NavidromeApiV1Client` with the signatures above**

- [ ] **Step 4: Run the tests and confirm they pass**

  Run: `./gradlew :providers:navidrome:jvmTest --tests "*NavidromeApiV1ClientTest"`

  Expected: PASS.

- [ ] **Step 5: Commit**

  `git commit -m "Add the shared Navidrome API v1 client (#175)"`

---

### Task 5: `NavidromeApiV1Session` (grant ownership and re-login)

**Files:**
- Create: `providers/navidrome/src/commonMain/kotlin/app/naviamp/provider/navidrome/v1/NavidromeApiV1Session.kt`
- Test: `providers/navidrome/src/commonTest/kotlin/app/naviamp/provider/navidrome/v1/NavidromeApiV1SessionTest.kt`

**Interfaces:**
- Consumes: `NavidromeApiV1Client` (Task 4).
- Produces: `class NavidromeApiV1Session(client: NavidromeApiV1Client, username: String, passwordProvider: suspend () -> String?, clientVersion: String, grantName: String, initialSecret: String? = null)`, with:
  - `val secret: String?`, the current grant, for PR 3 to persist
  - `suspend fun <T> call(block: suspend NavidromeApiV1Client.(secret: String) -> T): T`
  - `suspend fun signOut()`, which calls `logout` best-effort and clears `secret`
  - `toString()` that never includes the secret
- Rules for `call`:
  1. If there is no secret, log in using `passwordProvider()`. If that returns null, throw
     `NavidromePasswordRequiredException`.
  2. Run `block`. On `NavidromeApiV1Error.Unauthorized`, clear the secret, log in once, and
     retry `block` once.
  3. If the login itself throws `Unauthorized`, or the retry throws `Unauthorized`, throw
     `NavidromePasswordRequiredException` and leave `secret` null. Don't retry again.
  4. Every other error, including rate limits, propagates without retry.
  5. Concurrent `call`s share one in-flight login through a `Mutex`.

- [ ] **Step 1: Write the failing tests (using a fake HTTP client that scripts responses per URL)**

  `logsInLazilyThenReusesSecret`:
  - two `call { tracks(it, …) }` produce exactly one login request
  - `secret == "ndg_1"`

  `reloginOnceOnUnauthorized`:
  - the first tracks call returns 401, and the login returns `ndg_2`; the second tracks call succeeds
  - one re-login, two tracks requests, and `secret == "ndg_2"`

  `badPasswordDoesNotLoop`:
  - the login returns 401, and the call throws `NavidromePasswordRequiredException`
  - exactly one login request

  `persistentUnauthorizedStopsAfterOneRetry`:
  - tracks always returns 401: exactly 2 tracks requests and 2 logins, then `NavidromePasswordRequiredException`

  `missingPasswordRequiresSignIn`:
  - `passwordProvider` returns null, and the call throws `NavidromePasswordRequiredException` with zero requests

  `rateLimitIsNotRetried`:
  - tracks throws `NavidromeRateLimitException`: one request, and the same exception is rethrown

  `concurrentCallsShareOneLogin`:
  - 5 parallel calls in `runTest` produce exactly one login request

  `failuresNeverCarrySecretOrPassword`:
  - for each failure test above, the thrown exception's `message` and `toString()` contain neither `ndg_` nor the password
  - `session.toString()` contains neither

- [ ] **Step 2: Run them and confirm they fail**

  Run: `./gradlew :providers:navidrome:jvmTest --tests "*NavidromeApiV1SessionTest"`

  Expected: compilation failure.

- [ ] **Step 3: Implement `NavidromeApiV1Session` per the rules above**

- [ ] **Step 4: Run the tests and confirm they pass**

  Run: `./gradlew :providers:navidrome:jvmTest --tests "*NavidromeApiV1SessionTest"`

  Expected: PASS.

- [ ] **Step 5: Commit**

  `git commit -m "Own the Navidrome API v1 grant with single re-login (#175)"`

---

### Task 6: Live test, ID compatibility probe, cross-platform compile

**Files:**
- Create: `providers/navidrome/src/jvmTest/kotlin/app/naviamp/provider/navidrome/v1/NavidromeApiV1LiveTest.kt`
- Modify: `docs/testing/navidrome-api-v1.md` (the run command and how to read the probe result)

**Interfaces:**
- Consumes: Tasks 4–5. The existing `NavidromeProvider` (for the Subsonic side of the probe) and
  `NavidromeConnection.fromPassword`.
- Follow the gating pattern in `providers/navidrome/src/jvmTest/.../aurral/AurralCompanionLiveTest.kt`:
  if `NAVIAMP_API_V1_TEST_URL` is unset, return without contacting a server.

- [ ] **Step 1: Write the live test**

  `discoveryLoginAndPagingAgainstTestServer`:
  - `server().supportsPasswordLogin`
  - `capabilities` contains `core`
  - through a session, the first page of tracks, releases, artists and genres each has
    `items.size <= limit` and non-blank ids
  - `signOut()` ends with a null secret

  `idCompatibilityProbe`:
  - take the first 20 v1 tracks
  - for each, call `NavidromeProvider.track(TrackId(id))`, which uses `getSong.view`. A
    non-null result with the same title counts as a match.
  - print `ID_PROBE matched=<n>/20 releasesMatched=<m>/20`, where releases are checked through
    `album(AlbumId(release.id))`
  - the test **asserts nothing about the counts**: it records the result. Lookup failures count
    as mismatches, not test failures.

- [ ] **Step 2: Run it without the env vars and confirm it skips**

  Run: `./gradlew :providers:navidrome:cleanJvmTest :providers:navidrome:jvmTest --tests "*NavidromeApiV1LiveTest"`

  Expected: PASS, and the test server log shows no requests.

- [ ] **Step 3: Run it against the test server with the env vars set**

  Same command. Expected: PASS and an `ID_PROBE` line in the test output.

  Post the probe result as a comment on #175. Whether the IDs match decides PR 4.

- [ ] **Step 4: Compile the common code for every target**

  Run: `./gradlew :providers:navidrome:compileKotlinIosSimulatorArm64 :providers:navidrome:compileKotlinIosArm64 :providers:navidrome:compileDebugKotlinAndroid :providers:navidrome:jvmTest`

  Expected: BUILD SUCCESSFUL. iOS compilation needs the macOS host (`naviamp-mac`) if Kotlin/Native
  cross-compilation is unavailable on Windows; record which host ran it.

- [ ] **Step 5: Confirm the platform diff is empty**

  Run: `git diff --stat main -- platforms apps`

  Expected: no output.

- [ ] **Step 6: Commit and open PR 2**

  `git commit -m "Add the Navidrome API v1 live test and ID probe (#175)"`

  The PR description lists:
  - the probe result
  - that no platform files changed
  - that nothing in the app calls the client yet

## Next plan

After PR 2 merges and the ID probe result is known, write
`docs/superpowers/plans/<date>-navidrome-api-v1-toggle-and-routing.md` for PR 3 (developer
options, per-server switch, `34.sqm`, sync and export rules) and PR 4 (library browse routing).
