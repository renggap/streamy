# AGENTS.md — Streamy

Android app (Kotlin/Compose) that streams mic audio to SHOUTcast/Icecast servers. Build commands,
layout, test gating, toolchain and release steps: `docs/agents-reference.md`. Protocol facts:
`docs/ultravox-2.1.md`, `docs/plans/2026-07-18-uvox-finding.md`, `docs/dj-protocols-2026-10-31.md`
(read before changing `net/`).

This file holds only what a test cannot decide: judgment calls and the reasons behind them.
Mechanical rules live in `app/src/test/java/com/streamy/app/RepoRulesTest.kt` (marked
`RepoRulesTest` below). That test and its siblings are not Gradle inputs of the test task: run
`./gradlew :app:testDebugUnitTest --rerun-tasks` after editing only them, and count from the XML
under `app/build/test-results/`, never from Gradle's console line.

## Hard rules

- **LAME is LGPL, DeepFilterNet is MIT / Apache-2.0.** LAME is vendored under `app/src/main/cpp/`;
  DeepFilterNet3 ships via `io.github.kaleyravideo:android-deepfilternet` (Apache-2.0). The notices
  in `res/raw/` must ship (`RepoRulesTest`). Keep the shared-.so build model.
- **Native denoise needs two proofs.** `app/scripts/denoise_host/run.sh` proves the C rate-bridge
  DSP (host); `:app:assembleDebug` proves the Android JNI/NDK build and links `libdf.so`. Run both
  after touching `cpp/denoise/`. Every failure so far has been silent: perfect counts, wrong sound.
- **Protocol behaviour is live-verified** against real servers; golden vectors in `UvoxXteaTest`.
  If a change is unavoidable, update the vectors deliberately, never to make a test pass.
- **DJ port chain is live-derived**: v1 on `djPort + 1`, then Ultravox on `djPort`, then
  `djPort + 2`. `FallbackSourceClient` is sticky after the first success. Don't reorder without a
  real `sc_trans` to test against.
- **Title updates go over a raw socket** (`net/PlainHttp`), never `HttpURLConnection` (release
  forbids cleartext for that stack, which silently killed title pushes once). Spaces encode as
  `%20`, never `+` (`+` aired literally as "Kajian+Pagi"). Both pinned.
- **Cleartext is off for the HTTP stack in release, on purpose.** Only the debug overlay enables
  it (`RepoRulesTest`). Streaming is raw TCP and unaffected. Don't "fix" this globally.
- **Play builds never self-update** (Play policy): `src/play/` strips `REQUEST_INSTALL_PACKAGES`
  and sets `IN_APP_UPDATE=false` (`RepoRulesTest`). Never re-enable it there.
- **AAC via MediaCodec is UI-disabled** (`allowAac = false` everywhere, `RepoRulesTest`). Don't
  re-enable without re-verifying against a real DNAS2.
- **Room schema is exported** to `app/schemas/`. CI fails if a regenerated JSON is not committed;
  the file on disk proves nothing.
- **Services return `START_NOT_STICKY`** (`RepoRulesTest`): a stream cannot resume after a
  process kill. Each service has one idempotent teardown path; preserve the pattern.
- **Never fake or commit creds.** Secrets live in `local.properties` or the shell.

## Conventions

- Kotlin, JDK 17, Compose + Room (KSP), coroutines. State flows services → ViewModel → UI; `ui/`
  never imports a socket or source client (`RepoRulesTest`).
- UI text in `res/values/strings.xml` with full parity in `values-in/` (both directions pinned:
  `RepoRulesTest` one way, lint `MissingTranslation` the other). No `Text("literal")` in `ui/`
  (`RepoRulesTest`). ViewModel emits `UiText`, not resolved strings (one known exception in
  `labelFor()`, see the reference doc).
- Comments on protocol/concurrency code explain *why*: server quirks, race windows. Keep that.
- `ponytail:` comments mark deliberate simplifications and name the upgrade path. Keep them honest.
- After changes: `:app:testDebugUnitTest` minimum; `:app:clean :app:assembleDebug` when native code
  moved; `:app:bundlePlay` when build types or manifests change.
- Every `versionCode` uploaded to Play must be higher than the last.
