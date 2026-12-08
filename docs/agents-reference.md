# Streamy: reference for agents and contributors

Depth that used to sit in `AGENTS.md`. Read on demand; `AGENTS.md` holds only the decisions.
Everything here is either derived from the tree (re-derive it, don't trust a stale copy) or is a
dated fact with a reason attached.

## What the app is

Android app (Kotlin/Compose) that streams mic audio to SHOUTcast v2 (DNAS2), SHOUTcast v1 /
`sc_trans` DJ, or Icecast-style servers over Ultravox 2.1 / v1 / ICE/1.0, plus a standalone MP3
recorder. `applicationId` `dev.pages.streamy`; Kotlin package and namespace `com.streamy.app`
(pinned by `RepoRulesTest`). Static site in `web/`. Repo `renggap/streamy`, branch `master`.

## Build and test

```bash
./gradlew :app:assembleDebug              # debug APK; builds the native MP3 lib (CMake + NDK)
./gradlew :app:assembleRelease            # signed only if the keystore is set in local.properties
./gradlew :app:bundlePlay                 # signed Play AAB -> app/build/outputs/bundle/play/
./gradlew :app:testDebugUnitTest --rerun-tasks   # JVM unit tests, no network
./gradlew :app:lintDebug
./gradlew :app:connectedDebugAndroidTest  # instrumented; device/emulator + real server creds
```

Always `--rerun-tasks` for `testDebugUnitTest`. Without it Gradle may report `UP-TO-DATE`, which
is a cached result, not evidence. Count from `app/build/test-results/testDebugUnitTest/*.xml`,
never from Gradle's console line.

Toolchain: NDK `27.0.12077973`, CMake `3.22.1`, JDK 17, AGP 8.9.3, Kotlin 2.0.21, compile/target
SDK 36, minSdk 24. `NDK_VERSION`/`CMAKE_VERSION` in `.github/workflows/android.yml` must match
`app/build.gradle.kts` (pinned by `RepoRulesTest`).

Lint must run on JDK 17. On JDK 21 `:app:lintDebug` crashes inside AndroidX's
`BaseWrongStartDestinationTypeDetector` (`NoClassDefFoundError`, a lint bug) on this tree, which
passes on CI. Use `./gradlew -Dorg.gradle.java.home=<jdk17> :app:lintDebug` when 17 is not the
default.

## Test gating: two different gates

- **JVM `*LiveTest` + `ListenProbeTest`** read environment variables (`System.getenv("STREAMY_…")`)
  and `assumeTrue`-skip when unset. They never read `local.properties` (pinned by `RepoRulesTest`).
  The authoritative list of names is the source, not a table:

  ```bash
  grep -ohE 'getenv\("STREAMY_[A-Z_]+"' app/src/test/java/com/streamy/app/net/*.kt | sort -u
  ```

- **Instrumented `IntegrationTest`** reads `BuildConfig.TEST_HOST/PORT/PASSWORD/SID`, which the
  `debug` build type in `app/build.gradle.kts` fills from `streamy.test.host/.port/.password/.sid`
  in gitignored `local.properties`. It never reads the env: a device has no shell to set it.

Everything secret stays in `local.properties` or the shell: test-server creds, and the release
keystore (`streamy.keystore.file/.alias/.password`, optional `.keyPassword`).
`streamy-release.jks` is gitignored. Never fake or commit creds.

## Layout

```
app/src/main/java/com/streamy/app/
  audio/   AudioCapture, AudioPipeline, Encoder, EncoderFactory, Mp3Encoder (JNI), AacEncoder,
           StreamSink (holds Mp3DirectSink / Mp3TranscodeSink), LevelTap/LevelFeed,
           RnnoiseDenoiser (JNI into cpp/denoise; off unless MicSettings.denoise)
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
app/src/main/cpp/    vendored libmp3lame 4.0 (encoder-only; config.h preconfigured, mpglib not
                     vendored) + lame_jni.cpp; vendored rnnoise 0.2 (BSD-3-Clause;
                     README.streamy.md has provenance; os_support.h is Streamy's because upstream
                     takes it from Opus); denoise/ (streamy_denoise.c rate bridge, pure C,
                     host-tested; denoise_jni.cpp)
app/src/main/res/    values/ (English default), values-in/ (Indonesian, full parity), xml/,
                     raw/ (lame_notice.txt, rnnoise_notice.txt: never stripped)
app/src/debug/       manifest overlay: usesCleartextTraffic="true" for LAN dev servers
app/src/play/        manifest overlay: strips REQUEST_INSTALL_PACKAGES
app/src/test/        JVM tests; silence.mp3 is a test fixture
app/src/androidTest/ IntegrationTest, EncoderFactoryTest, StreamServiceLifecycleTest
app/schemas/         exported Room schema JSON; CI fails if a regenerated one is not committed
app/scripts/         dev reference tools, not app code: xtea_ref.py (XTEA golden vectors),
                     lame_readback.c (host LAME probe), denoise_host/run.sh (host test for
                     cpp/denoise), gen_play_assets.py (Play store graphics)
docs/                protocol references, dated plans, findings, code reviews; history, keep it
web/                 static site on Cloudflare Pages, Bahasa Indonesia. Project `streamy-app` is
                     NOT git-connected: deploy with
                     `wrangler pages deploy web/ --project-name streamy-app`
```

## Native code: denoise and rnnoise

RNNoise takes int16-scale floats at 48 kHz mono only; `cpp/denoise/streamy_denoise.c` does the
bridging and must stay pure C so `app/scripts/denoise_host/run.sh` can test it on the host.

**Two different proofs.** `run.sh` (plain, then once under ASan, see its header) proves the DSP:
counts, flatness, latency, FIFO bounds. Only a full `:app:assembleDebug` proves the ARM build: the
host is x86 and takes `vec_avx.h`, so it never compiles the `vec_neon.h` include chain that needs
`os_support.h`. Run both after touching `cpp/denoise/` or `cpp/rnnoise/`.

Every failure mode so far has been silent: normalised input bypasses the network, a mis-normalised
phase attenuates 44 dB with perfect sample counts, a wrong tap pairing droops treble while every
coefficient set is flat on paper, an over-sized FIFO prime is tens of ms of dead silence.

## CI

GitHub Actions, `.github/workflows/android.yml`: tests + `lintDebug` + debug APK + 16 KB alignment
check on every push/PR; signed release APK + Play AAB only from repo secrets; GitHub Release +
`update.json` only on `v*` tags. "Room schema is committed" fails the build when Room regenerated
a schema JSON that is not in git; the file's presence on disk proves nothing, Room rewrites it on
every build.

## Release

- Not minified (`isMinifyEnabled = false`), so no `mapping.txt`. `proguard-rules.pro` has the JNI
  keep rules for when that flips; flipping it needs an on-device run through the full broadcast
  path. Both halves pinned by `RepoRulesTest`.
- Every `versionCode` upload to Play must be higher than the last: bump `versionCode`/`versionName`
  in `app/build.gradle.kts` per release.
- Release plan + Play Console checklist: `docs/play-release-2026-11-13.md`. Listing text:
  `docs/play-listing-copy.md`.

## Protocol references

`docs/ultravox-2.1.md`, `docs/plans/2026-07-18-uvox-finding.md`,
`docs/dj-protocols-2026-10-31.md`. Read before changing `net/`.

## Known gaps

- Foreground notifications are built from literals in `StreamService`/`RecordService` (titles,
  channel names, the `"Stop"` action, bodies like `"Connecting…"`, `"Live: <profile>"`), so they
  stay English on an Indonesian phone.
- `StreamyViewModel.labelFor()` resolves one label via `getString()` for device-type fallbacks.
  The "ViewModel emits `UiText`, never resolved strings" convention holds everywhere else; this
  is the one exception, not a rule to copy.
