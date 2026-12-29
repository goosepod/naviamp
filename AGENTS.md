# Naviamp Agent Development Rules

## Small Animations Must Stay Cheap

Scrolling text and smooth progress indicators must not cause sustained material CPU usage or
continuous repainting of unrelated window content. Preserve smooth motion; disabling animation,
reducing playback update frequency, or accepting a high CPU baseline is not a performance fix.

Before accepting changes to continuous animation, measure static, individual-animation, and combined
states in a visible real window. Record process CPU, parent-surface frames, and relevant GPU or
compositor cost, with the same window size, scale, refresh rate, and power conditions. Confirm that
the animation actually moves; a blank or frozen surface is not a passing result. Include idle,
paused, hidden/minimized, restored, resize, input, clipping, and accessibility checks as applicable.

Reuse cached content and compositor transforms or clipping for unchanged visual content. A Compose
graphics layer or a separate surface is not proof of low cost: demonstrate it with measurements.
Keep animation policy and behavior in common code; native adapters only execute the native
presentation operations. Add reproducible probes and shared behavior tests, and keep a performance
fix open until the real application meets its documented budget.

## Artwork Shapes

Artist portraits must be circular in every shared UI presentation, including list rows, grids,
Home sections, search results, and placeholders. Album artwork keeps a square silhouette (existing
small corner rounding is allowed). Pass the media kind to shared artwork/row components; do not
infer image shape from a URL, label, or the page containing it. Use the shared artwork shape policy
when adding a media presentation.

Exception: a full-bleed artist backdrop, such as the header image of the optional immersive artist
page, is not a portrait and may fill its area edge to edge without a circular clip. Give backdrops
their own media kind in the shared shape policy rather than special-casing a page; the artist's
portrait stays circular everywhere it appears. Artist logos are drawn unclipped at their own aspect
ratio and must not be recolored or otherwise modified.

## Translatable User-Facing Strings

Every new user-facing string must be defined in the project's string resource files, including
`strings.xml` and each maintained translation. Do not hardcode new UI copy in Kotlin or
platform-specific source files.

Release changelog content is the exception: it is published in English in the shared About UI and
must never be added to `strings.xml` or any translation file. Keep the About page's general
navigation and control labels translatable.

## Settings Export and Import

Every new or changed setting that is usable across platforms must be included in shared settings
export/import and sync. Verify round-trip preservation, defaults for older exports, and normalization
of imported values. Keep only genuinely device-specific settings local.

## Release Announcements

GitHub release names must be exactly `Naviamp vX.Y.Z` (for example, `Naviamp v2.9.0`).
Never append a subtitle, feature description, codename, colon, or other suffix. Put feature
highlights in the release body and announcement text. Verify the exact release name before
publishing and after publication. This is an explicit owner requirement.

Whenever a new Naviamp release is pushed, create a GitHub Discussion in the **Announcements**
category that explains what is new, what changed, important fixes, and any upgrade or compatibility
notes. Feature branches and other unreleased work do not receive release announcements.

Release notes must compare the release with the previous public release, not narrate development on
the release branch. A platform or feature shipping for the first time is one complete new
capability; prerelease implementation fixes are not separate public changes.

Order announcement content by product significance. Major launches lead the summary and
highlights; GitHub release names retain the exact format above. Improvements and fixes to
previously released behavior follow.

## Release Documentation Audit

Every release must include an audit of README.md and the public Naviamp website, including
related feature, compatibility, download, and installation pages. Verify claims against the
accepted release source and actual distribution status. Correct stale versions, links, feature
coverage, platform requirements, and known limitations; do not advertise unreleased behavior or
store availability based only on submission. Record the audit, corrections, and verification in
the release readiness document before publication.

## Release Contributor Acknowledgments

Credit only community contributors who authored a change that ships in the release: a merged pull
request or commit, including code, translation, and documentation changes. Do not credit bug
reports, feature requests, testing, or reports made outside GitHub (for example, on Discord).

For each GitHub release-note change authored by a community contributor, credit the contributor by
GitHub handle and state their role accurately (for example, fixed by or translated by). Link the
GitHub release-note entry directly to the originating issue and implementation PR; use a commit
link when there is no issue or PR. Use absolute links in GitHub release notes.

Track contributors across releases and explicitly welcome first-time contributors. Verify first-time
status against earlier releases' acknowledgments and the repository's pull request and commit
history; do not rely only on GitHub's generated first-PR list. A first-time contributor is someone
receiving their first release acknowledgment for a change to Naviamp. Do not announce credits for
work that has not shipped.

Include a deduplicated **Thanks** section in the GitHub release notes, shared About-page release
changelog, Discord announcement, and release Announcements Discussion whenever a release has
community contributions. Thank everyone who authored a change in that release, and identify
first-time contributors. Use public handles or the contributor's preferred
public attribution; honor requests to remain anonymous. Keep attribution consistent across channels.
The About-page changelog, Discord posts, and similar announcements retain their existing plain
bulleted change lists, without issue, PR, or commit references or per-change contributor credits.
Only add the Thanks section to those formats; detailed links and per-change credits belong in the
GitHub release notes. When forwarding release notes to Discord, prepare this plain-list version.

## In-App Release Changelog

Before tagging every Naviamp release, update the shared changelog shown on the About page. Its
entries must describe that release's public changes compared with the previous public release and
must use the same product-significance ordering as the release notes.

Update the changelog regression test to assert the new release's important entries, and verify the
changelog renders in the About UI. GitHub release notes and the Announcements discussion do not
replace this requirement. An outdated or unverified in-app changelog blocks the release tag.

## Repository and Issue Workflow

Follow [`docs/development-workflow.md`](docs/development-workflow.md). GitHub is Naviamp's canonical
home for source, issues, pull requests, checks, tags, and releases. Forgejo is a manually maintained
secondary mirror and must not be used to merge changes or publish releases.

Use one GitHub issue, short-lived branch, and linked pull request for each independently scoped
change. Fix problems within a feature's scope on its existing branch and include them in the same
pull request. Track unrelated bugs separately. Keep iteration and testing local, and squash local
work-in-progress commits before pushing ready work to GitHub. Merge completed work into `main`, use
milestones to select release scope, and cut a short-lived release branch from an accepted `main`
commit for final stabilization.

## GitHub CLI Authentication on Windows

This Windows workspace stores GitHub CLI credentials in Windows Credential Manager. The workspace
sandbox cannot read that keyring, so a sandboxed `gh auth status` or authenticated `gh` command may
falsely report that the token is invalid.

Run every authenticated `gh` command in the Windows credential context outside the workspace
sandbox. Before initiating any login flow, verify the existing credential there with an
authenticated API request such as `gh api user`. Never replace or refresh the credential solely
because a sandboxed authentication check failed.

## Core Is the Product

These are hard architecture requirements, not preferences. Naviamp is one shared application with
thin Android, Desktop, and iOS hosts. A feature is not complete if its behavior must be implemented
again for another platform.

All agents must begin every implementation in common code. Do not prototype, repair, or temporarily
wire product behavior in a platform module with the intention of extracting it later. If a common
owner does not exist yet, create that owner first.

Common ownership includes:

- Product behavior, state, UI, actions, menus, navigation, validation, orchestration, scheduling,
  retry policy, lifecycle policy, feature capability decisions, and user-facing status policy.
- Provider protocol behavior, authentication/session renewal, response interpretation, provider
  model mapping, and provider-specific persistence mapping. Put these in the provider's
  `commonMain` code when they are not provider-neutral; do not put them in a host.
- Persistence schemas, repository behavior, serialization, migrations, cache policy, and storage
  coordination that can use shared SQLDelight or opaque storage contracts.
- Complete shared interfaces and default behavior needed for a new thin host to connect, browse,
  navigate, and render the application without reconstructing features.

## Mandatory Placement Test

Before creating **or modifying** production code in any Android, Desktop, or iOS source set, answer
this question:

> Which concrete operating-system API, native library ABI, or host lifecycle rule makes this code
> impossible to compile and behave correctly in common Kotlin?

If there is no specific answer, the code MUST live in `core`, shared storage, or provider
`commonMain`. “The current caller is Desktop,” “Android already has a controller,” “this is faster
to test here,” and “the shared interface does not exist yet” are not valid answers.

When uncertain, stop and place the behavior in common code. Ask the user only when two genuinely
different product behaviors are required; never assume a platform difference.

## What May Remain Platform-Specific

Platform production code is limited to narrow effects that directly touch a platform boundary, such
as:

- Android Activity/Service/MediaSession/notification/permission/URI APIs and Android Auto.
- Apple application/audio-session/CarPlay APIs and native framework integration.
- Desktop windowing, taskbar/Dock, native dialogs, JVM filesystem/process APIs, and packaging.
- BASS/native-library loading, JNI/cinterop/ABI calls, audio-device integration, and OS callbacks.
- Database-driver creation, OS secure-secret storage, platform HTTP/TLS engine initialization, and
  platform file or directory selection.

Even in these cases, the platform may only translate types, invoke the native effect, publish the
result through a shared contract, and manage the unavoidable native resource lifetime. Selection of
when to call it, scheduling, retries, state transitions, provider logic, persistence decisions, and
user-visible behavior stay common.

An `expect`/`actual` implementation must contain only the irreducible platform operation. Do not use
`actual` files as a place to hide product logic.

## Required Implementation Order

For every feature, bug fix, or migration:

1. Locate the existing common owner and all platform duplicates before editing.
2. Define or extend the complete common model, contract, controller, and UI behavior.
3. Add common tests for the behavior and failure cases.
4. Compile or test the common implementation for Android, JVM/Desktop, and iOS before adding host
   wiring.
5. Add only the smallest required platform effect or delegation.
6. Re-read every changed platform production file and move anything that does not directly touch
   the named platform boundary back into common code before committing.

Do not touch platform product files merely to keep a legacy graph compiling when that graph is
scheduled for deletion. Prefer deleting or isolating the obsolete graph, or document the compile
exception in the active migration plan.

## Leave No Dead or Duplicate Code

Every change must leave the code it touches without leftovers. This applies to features, fixes,
refactors, migrations, and tests. The change that makes code obsolete also removes it; do not leave
the removal for a later cleanup.

Before adding code or tests, search for an existing implementation, helper, or test and extend it.
When replacing behavior, move every caller and delete the old path in the same pull request.

Before committing, check the complete diff:

- Search for remaining callers of everything the change replaced, stopped calling, or added. Include
  Kotlin, Swift, native code, manifests, and build files. A caller in a test does not make production
  code used. Removing code can leave its helpers, types, constants, strings, resources, and
  dependencies unused too, so repeat the search until nothing is left.
- Do not keep code for a possible future use or add production code that only tests call. Put test
  helpers in test sources.
- Delete tests that only exercise removed code. First move any check of behavior the app still has to
  a test of the code that now provides it.
- Do not add a test that repeats another test's behavior, inputs, and assertions. Keep tests for
  different branches, failure cases, past bugs, and separate layers.
- Remove a test as a duplicate only after naming the test that still covers each of its assertions.
  Never delete or weaken a test to make a change pass.

Unused code can also be a feature that was disconnected by mistake. Check its history and whether
anything live does the same job before deleting it. If users lost something, open an issue instead.

Keep the pull request focused: record leftovers unrelated to the change in an issue instead of
removing them there. If something unused must stay, state why in the pull request. List removed tests
and what still covers their behavior there as well.

## Platform-Diff Accountability

Before every commit that changes platform production code, inspect the platform diff separately.
The final handoff must list each changed Android/Desktop/iOS production file and the exact native
boundary that justifies the change. If that justification cannot be stated in one concrete sentence,
the change must be moved to common code.

Platform adapters should normally shrink or remain nearly mechanical. New platform controllers,
repositories, schedulers, state holders, feature-specific action factories, provider mappings, or
policy classes are presumed architecture violations unless the code directly wraps one of the
allowed native boundaries above.

If an architecture violation is discovered during review or by the user, stop the feature work and
extract it immediately. Do not continue on the basis that it can be cleaned up later.

## File Placement and Naming

Before creating or moving any source file under an Android, Desktop, or iOS module, verify that the file depends on a concrete platform-only API, operating-system lifecycle, native library, or host integration.

- If the code can compile and behave correctly in shared Kotlin, place it in the appropriate `core` module.
- Product behavior, UI, actions, navigation, validation, orchestration, persistence policy, and provider-neutral logic belong in Core by default.
- A platform directory is not justified merely because only one platform currently calls the code.
- SQLDelight repositories that consume shared queries and models belong in `core:storage`; a host-selected driver, native path, filesystem, credential store, or OS database API remains platform-specific.
- Platform files should be narrow adapters for concrete OS or native capabilities. Document the exact constraint that prevents each new platform file from being shared.
- If only part of a proposed file is platform-specific, split the portable owner into Core and inject the narrow native effect through a shared contract.
- Use neutral or `Naviamp` names in Core and matching `Android`, `Desktop`, or `Ios` prefixes only for genuine platform implementations.

Treat an unexplained Android/Desktop/iOS implementation difference as architecture debt, not as an accepted capability difference.

Generated sources, build scripts, packaging metadata, native resource manifests, and tests that
exercise a real platform adapter are exempt from common placement, but they must not contain product
behavior as a workaround.

## Migration Discipline on Unreleased Branches

Before adding a persistence migration, identify the latest migration that exists on `main` or the
applicable release baseline. When a branch has not been merged into `main` and none of its schema
changes have shipped in a release, keep the branch's final schema change consolidated into the next
single migration after that baseline. As the feature evolves, edit that unreleased migration and the
canonical schema together; do not preserve intermediate branch-development states as additional
production migrations.

Create a subsequent migration only after the preceding schema version has been merged into the
release line, shipped, or the user explicitly requires a staged migration sequence. Before making
that decision, inspect the target branch and release history rather than inferring it from the local
database's `user_version`.

Local development and test databases may drift through experimental branch schemas. Repair those
databases directly when needed: first inspect the exact database and affected objects, then make the
smallest targeted change to branch-owned tables or the schema version marker. Derived branch data
may be dropped and regenerated when safe. Never add compatibility migrations solely to preserve a
local test database's branch history, and never alter unrelated user data to avoid a clean reset.
