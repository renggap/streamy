# AGENTS.md — Streamy

Android app (Kotlin/Compose) that streams mic audio to SHOUTcast v2 (DNAS2), SHOUTcast v1 / `sc_trans` DJ, or Icecast-style servers over Ultravox 2.1 / v1 / ICE/1.0, plus a standalone MP3 recorder. Static site in `web/`.

- Repo: `renggap/streamy` (public), branch `master`.
- `applicationId` `dev.pages.streamy`; Kotlin package and namespace `com.streamy.app`.
- Current: `versionName` 1.15, `versionCode` 16, Room schema v5.

## Commands

```bash
./gradlew :app:assembleDebug              # debug APK (native NDK MP3 lib builds via CMake)
./gradlew :app:assembleRelease            # signed only if keystore set in local.properties
./gradlew :app:bundlePlay                 # signed Play AAB (app/build/outputs/bundle/play/)
./gradlew :app:testDebugUnitTest          # JVM unit tests, no network (baseline: 106 tests, 7 env-gated skips)
./gradlew :app:testDebugUnitTest --rerun-tasks   # force a real run; without it Gradle may report UP-TO-DATE
./gradlew :app:lintDebug
./gradlew :app:connectedDebugAndroidTest  # instrumented; needs device/emulator + real server creds
```

`testDebugUnitTest` being `UP-TO-DATE` is a cached result, not evidence. Re-run with `--rerun-tasks` before quoting a test count. Count real results from `app/build/test-results/testDebugUnitTest/*.xml`.

Toolchain: NDK `27.0.12077973`, CMake `3.22.1`, JDK 17, AGP 8.9.3, Kotlin 2.0.21, compile/target SDK 36, minSdk 24. `NDK_VERSION`/`CMAKE_VERSION` in `.github/workflows/android.yml` must match `app/build.gradle.kts`. Lint must run on JDK 17 too: on JDK 21 `:app:lintDebug` crashes inside AndroidX's `BaseWrongStartDestinationTypeDetector` (`NoClassDefFoundError`, "a bug in lint") on this tree that passes on CI. Use `./gradlew -Dorg.gradle.java.home=<jdk17> :app:lintDebug` when 17 is not the default.

## Secrets and test gating

**Live tests and instrumented tests use two different gates. Don't confuse them.**

- **JVM `*LiveTest` + `ListenProbeTest`** read **environment variables** (not `local.properties`), and `assumeTrue`-skip when unset:

  | Test | Env vars |
  |---|---|
  | `UvoxClientLiveTest`, `TitleUpdateLiveTest` | `STREAMY_LIVE_HOST`, `STREAMY_LIVE_PORT`, `STREAMY_LIVE_PASSWORD` |
  | `ShoutcastV1ClientLiveTest` | `STREAMY_DJ_HOST`, `STREAMY_DJ_PORT`, `STREAMY_DJ_PASSWORD`, `STREAMY_DJ_ADMIN_PORT`, `STREAMY_DJ_STATS_URL` |
  | `IcecastSourceClientLiveTest` | `STREAMY_ICE_HOST`, `STREAMY_ICE_PORT`, `STREAMY_ICE_USER`, `STREAMY_ICE_PASSWORD` |
  | `ListenProbeTest` | `STREAMY_DJ_HOST`, `STREAMY_DJ_PORT`, `STREAMY_DJ_PASSWORD` |

- **Instrumented `IntegrationTest`** reads `BuildConfig.TEST_HOST/PORT/PASSWORD/SID`, which the `debug` build type in `app/build.gradle.kts` fills from `streamy.test.host/.port/.password/.sid` in gitignored `local.properties`.

Everything secret stays in `local.properties` or the shell: test-server creds, and the release keystore (`streamy.keystore.file/.alias/.password`, optional `.keyPassword`). `streamy-release.jks` is gitignored. Never fake or commit creds.

## Layout

```
app/src/main/java/com/streamy/app/
  audio/   AudioCapture, AudioPipeline, Encoder, EncoderFactory, Mp3Encoder (JNI), AacEncoder,
           StreamSink (holds Mp3DirectSink / Mp3TranscodeSink), LevelTap/LevelFeed
  net/     UvoxClient (Ultravox 2.1 + XTEA), ShoutcastV1Client (v1 DJ login, dials port + 1),
           IcecastSourceClient (ICE/1.0), FallbackSourceClient (DJ port chain, sticky),
           PlainHttp (raw-socket title GETs), UpdateChecker (GitHub Releases updater),
           StreamTransport (queue + backoff), WireSafety, SourceClient, ProtocolException
  service/ StreamService (live stream + record-while-live), RecordService (standalone recorder),
           ServiceController, StreamState/RecordState
  data/    db/ (AppDatabase, ProfileEntity/Dao, DatabaseHolder), Models (AudioConfig,
           AudioConfigRules, BroadcastMode, DjProtocol, ThemeMode), ProfileRepository
  storage/ RecordingStorage (MediaStore, no storage permission)
  ui/      StreamyNavigation, HomeScreen, ServerProfilesScreen, EditProfileScreen, SettingsScreen,
           BitrateChooser, VuMeter, Theme, JokoUI, StreamyViewModel, UiText, ErrorText
app/src/main/cpp/    vendored libmp3lame 4.1beta1 (encoder-only; config.h from its configure with the x86/glibc
                     macros switched off, mpglib and vector/ not vendored) + lame_jni.cpp
app/src/main/res/    values/ (English default), values-in/ (Indonesian, full parity), xml/, raw/lame_notice.txt
app/src/debug/       manifest overlay: usesCleartextTraffic="true" for LAN dev servers
app/src/play/        manifest overlay: strips REQUEST_INSTALL_PACKAGES
app/src/test/        JVM tests; silence.mp3 is a test fixture
app/src/androidTest/ IntegrationTest, EncoderFactoryTest, StreamServiceLifecycleTest
app/schemas/         exported Room schema JSON (commit when AppDatabase.version bumps)
app/scripts/         dev reference tools, not app code: xtea_ref.py (XTEA golden vectors),
                     lame_readback.c (host LAME probe), gen_play_assets.py (Play store graphics)
docs/                protocol references, dated plans, findings, code reviews — history, do not delete
web/                 static site on Cloudflare Pages, Bahasa Indonesia (landing, /android/,
                     /desktop/, /panel/, /privacy/). Project `streamy-app` is NOT git-connected:
                     deploy with `wrangler pages deploy web/ --project-name streamy-app`
```

## Hard rules

- **LAME is LGPL.** Vendored under `app/src/main/cpp/lame/`. Don't strip `app/src/main/res/raw/lame_notice.txt`; keep the shared-.so build model. When touching `cpp/`, verify with a full `:app:assembleDebug` (CMake glob only picks `libmp3lame/*.c`).
- **LAME 4.1beta1 loses quality above ~2 bits per sample** (A-weighted SNR vs 4.0: equal at 16-32 kbps, 3-11 dB worse from 48 kbps at 16/22.05 kHz and from 96 kbps at 44.1/48 kHz, on speech-like material; audibility untested). Shipped anyway because the app is normally used at low bitrates. Don't raise the default bitrate or add a higher one without re-running `app/scripts/lame_ab` (`quality.py encA encB`); numbers and method in `docs/lame-4.1beta1-findings-2026-11-27.md`. `config.h` is 4.1's own configure output with the x86 SIMD and glibc macros switched off: regenerate it that way, never copy a host `config.h` verbatim.
- **Protocol behavior is live-verified.** Ultravox handshake, XTEA auth, ADTS-wrapped AAC, in-stream `0x902` metadata are pinned by golden vectors (`UvoxXteaTest`) and live tests. Read `docs/ultravox-2.1.md`, `docs/plans/2026-07-18-uvox-finding.md`, and `docs/dj-protocols-2026-10-31.md` before changing `net/`. If a protocol change is unavoidable, keep golden vectors in sync deliberately.
- **DJ port chain is live-derived.** SHOUTcast DJ (`DjProtocol.ULTRAVOX`): v1 on `djPort + 1`, then Ultravox on `djPort`, then `djPort + 2` (Centova convention). `FallbackSourceClient` is sticky after the first success so a reconnect never switches protocol mid-show. Don't reorder without a real `sc_trans` to test against.
- **Title updates must not use `HttpURLConnection`.** Release builds forbid cleartext HTTP for the HTTP stack (`network_security_config.xml`); that silently killed DJ title pushes once. They go through `net/PlainHttp` over a raw socket. Spaces encode as `%20`, never `+` (`WireSafety.urlEncode`) — `+` aired literally as "Kajian+Pagi".
- **Teardown/idempotency discipline.** Each service has a single idempotent teardown path and race guards; `TeardownStateTest`, `WireSafetyTest`, `SourceClientCloseTest` pin this. Preserve those patterns in `StreamService`/`RecordService`/`AudioPipeline`. Services return `START_NOT_STICKY` on purpose: a stream can't resume after a process kill.
- **Cleartext is off for the HTTP stack in release, on purpose.** Streaming is unaffected (raw TCP sockets). Only the debug overlay sets `usesCleartextTraffic`. Don't "fix" this by allowing cleartext globally.
- **Play vs GitHub builds.** The `play` build type (`src/play/AndroidManifest.xml`) strips `REQUEST_INSTALL_PACKAGES` and sets `BuildConfig.IN_APP_UPDATE=false` — Play policy forbids self-updating outside Play. Never re-enable the updater in Play builds. GitHub/release builds keep it. Release plan + Play Console checklist: `docs/play-release-2026-11-13.md`; listing text: `docs/play-listing-copy.md`.
- **AAC via MediaCodec exists but is UI-disabled** (`BitrateChooser(allowAac = false)` at every call site; DNAS quirks, see protocol notes in README). Don't re-enable without re-verifying against a real DNAS2. Icecast mounts here are MP3-only.
- **CI is GitHub Actions** (`.github/workflows/android.yml`): tests + `lintDebug` + debug APK + 16 KB alignment check on every push/PR; signed release APK + Play AAB only from repo secrets; GitHub Release + `update.json` only on `v*` tags. Keep `NDK_VERSION`/`CMAKE_VERSION` there in sync with `app/build.gradle.kts`.
- **Room schema is exported** to `app/schemas/` — commit the new JSON whenever `AppDatabase.version` bumps.
- **Release builds are not minified** (`isMinifyEnabled = false`), so there is no `mapping.txt`. `proguard-rules.pro` has the JNI keep rules for when that flips; flipping it needs an on-device run through the full broadcast path.
- **Keep source files greppable.** No raw NUL or other control bytes in `.kt` files (they make `grep`/ripgrep treat the file as binary and silently skip it). Use escapes such as `'\u0000'`.

## Conventions

- Kotlin, JDK 17 target, Compose + Room (KSP), coroutines. State flows from services → ViewModel → UI; UI never touches sockets directly, it goes through `ServiceController`.
- UI text lives in `res/values/strings.xml` (English default) with full parity in `res/values-in/strings.xml` (Indonesian). Compose screens have no hard-coded user-facing strings (only format-like placeholders such as `/stream`, `djlogin`). The ViewModel emits `UiText` (resource ids), never resolved strings. Known gap: the foreground notifications are built from literals in `StreamService`/`RecordService` (titles, channel names, the `"Stop"` action, and bodies like `"Connecting…"`, `"Live: <profile>"`), so they stay English on an Indonesian phone. Route any new user-facing text, notification text included, through string resources.
- Comments on protocol/concurrency code explain *why* (server quirks, race windows) — keep that style.
- `ponytail:` comments mark deliberate simplifications and name the upgrade path; keep them honest.
- After changes, run `:app:testDebugUnitTest` minimum; full `:app:clean :app:assembleDebug` when native code moved. Full `:app:bundlePlay` when build types or manifests change.
- Every `versionCode` upload to Play must be higher than the last: bump `versionCode`/`versionName` in `app/build.gradle.kts` per release.
