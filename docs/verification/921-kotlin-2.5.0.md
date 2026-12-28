# Kotlin 2.5.0 upgrade (#921)

Issue: https://github.com/goosepod/naviamp/issues/921

## Why

Kotlin 2.4.21 can no longer link the optimized iOS Release framework within the 6 GiB archive heap
on the hosted 7 GiB runner. The failure is in the compiler's static-initializer optimization, which
Kotlin 2.5.0 reworked ([KT-87570](https://youtrack.jetbrains.com/issue/KT-87570)).

## Hosted iOS Release archives

[Run 52075668557](https://github.com/goosepod/naviamp/actions/runs/52075668557), mode
`cold-compiler-benchmark`. Baseline `67670fca5b5a093eef69d760a7b98574a4ef6ad7`, candidate
`16778d018e505b0c49564f8e69d8221acfaa51c0`; only the catalog's Kotlin version differs. Both used
image `macos27` 20261216.0451.1, three CPUs, 7 GiB memory, a 6 GiB heap and no compiler caches.

| Measurement | Kotlin 2.4.21 | Kotlin 2.5.0 |
| --- | --- | --- |
| Result | `OutOfMemoryError: Java heap space` | Validated archive and IPA |
| Optimized framework link | Failed after 2,490 s | 2,366 s |
| Archive command | Failed after 2,936 s | 2,901 s |
| Whole job | Failed after 49 min 54 s | 49 min 21 s |
| `RemoveRedundantCallsToStaticInitializersPhase` | Did not finish | 92 s |

The 2.4.21 stack trace is inside `StaticInitializersOptimization`. This is one run per compiler.
No percentage improvement is claimed, because the 2.4.21 link never completed.

## What stays the same

- PMCS garbage collector, 6 GiB archive heap and Release optimization.
- AGP 9.5.1 and its bundled R8 9.5.29, Gradle 9.9.1, Compose 1.12.2 and the other libraries.
- `build-logic/compose-tvos` stays on 2.4.21. It is a reviewed producer snapshot with its own build.

Kotlin documents full support for Gradle 8.14 through 9.8.1; Gradle 9.9.1 is newer than that range.
Android's R8 table had no Kotlin 2.5 row on 2026-12-27, so shrinking and lint were checked directly.

## Benchmark repair

- The cold compiler jobs are limited to 150 minutes, matching the release job, instead of 90.
- `compare-toolchain` required an R8 pin in `build.gradle.kts`, which #610 removed when AGP's
  bundled R8 became sufficient. It now requires AGP 9.5.1 or later in the version catalog, the
  version whose bundled R8 was verified here. The Kotlin plugin's lower AGP minimum is not enough:
  AGP 8.8.2 bundles R8 8.8.34. Any catalog difference other than Kotlin is still rejected.

## Local verification (Windows 11, JDK 21)

- Shared iOS device sources compile with 2.5.0.
- 5,371 shared JVM and Android unit tests: no failures, one skipped.
- 17 benchmark script tests: 16 pass. The other fails the same way on `main`, on a Windows path format.
- The architecture and shared Android source guards pass.
- Android Release shrinking, native packaging and the debug bundle pass. The mapping reports R8 9.5.29.
- Release lint 9.5.1: zero errors, 17 warnings, no Kotlin metadata errors.
- 100 desktop tests, including the native BASS and OpenGL builds: no failures, nine skipped.

## Remaining before a release ships with it

- Hosted Verify and the tvOS native workflow on the pull request.
- Run the Release app on iOS and Android devices.
- The tvOS scene workflow is manual until its Compose artifact is promoted, so the Compose tvOS app
  has not been built with 2.5.0.
