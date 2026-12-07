# Streamy App

Android app that broadcasts **live speech** from the microphone to a **SHOUTcast v2 (DNAS2)**, **SHOUTcast v1 / sc_trans DJ**, or **Icecast / Liquidsoap** server, running reliably in the **background**, with a broadcast-console UI.

[![status](https://img.shields.io/badge/status-v1.15-FF3B30)]() [![platform](https://img.shields.io/badge/platform-Android-3DDC84)]() [![minSdk](https://img.shields.io/badge/minSdk-24-00B0FF)]() [![targetSdk](https://img.shields.io/badge/targetSdk-36-34A853)]()

Website: <https://streamy-app.pages.dev/> (Indonesian) · Privacy policy: <https://streamy-app.pages.dev/privacy/>

## Features (v1.15)

- **Live speech to a real radio server.** Three source protocols, live-verified against real servers:
  - **SOURCE mode** — SHOUTcast v2 (DNAS2) over **Ultravox 2.1** (verified against DNAS2 2.6.1).
  - **DJ mode, SHOUTcast** — try the v1 login on port + 1 (what Centova/sc_trans2 panels advertise), then Ultravox on the entered port and on port + 2. Sticky after the first success, so reconnects never switch protocol mid-show.
  - **DJ mode, Icecast-style** — `SOURCE <mount> ICE/1.0` + Basic auth, for Icecast / AzuraCast / Liquidsoap `input.harbor`.
- **MP3 encoding** via `libmp3lame` 4.0 (NDK/JNI) — bitrates **16 / 24 / 32 / 48 / 64 / 96 / 128 kbps** (192 was dropped in 1.15 as a product decision; a profile saved at 192 moves to 128), sample rates 16 / 22.05 / 44.1 / 48 kHz, mono/stereo. MP3 at 16/24 kbps is MPEG-2 and needs ≤ 24 kHz; impossible combos are clamped, never rejected.
- **Background streaming** — foreground service (`microphone` type) holding a `PARTIAL_WAKE_LOCK` + high-perf `WifiLock`; survives screen-off and backgrounding. Notifications carry a Stop action.
- **Standalone MP3 recorder** — `RecordService` records mic → local MP3 without broadcasting, and can run at the same time as a live stream. While live you can also record the stream you are sending (direct MP3 pass-through, zero re-encode).
- **Auto-reconnect** with exponential backoff (1 → 2 → 5 → 10 → 20 s cap, ±20 % jitter, 10 attempts). Auth/handshake rejections on the first connect fail fast instead of retrying; the counter resets once a session has been stable for 10 s. A Stop button is available during Connecting/Reconnecting to abort immediately.
- **Now-playing titles, no admin password.** Ultravox in-stream `0x902` metadata (SOURCE), `admin.cgi` on the DJ port (v1), or ICY inline metadata + `/admin/metadata` (Icecast). Titles are replayed after every reconnect, and the toast reports the server's real answer.
- **Real oscilloscope + VU meter** — the actual mic PCM waveform (pre-encoder, RMS in dBFS, decimated at ~30 fps).
- **Mic input and gain** — pick a built-in / USB / wired / Bluetooth input, with a live mic volume slider. Capture source is selectable: clean speech (`VOICE_RECOGNITION`, the default), standard microphone, unprocessed (where the device has it), or voice call (`VOICE_COMMUNICATION`). The input Android actually routed to is shown on air.
- **Speech processing** — Settings → Microphone input → Processing: *Speech* (recommended) runs an 80 Hz high-pass, a 3:1 compressor (−20 dBFS threshold) and a peak limiter at −1.5 dBFS before the encoder; *Off* leaves the limiter only. The VU meter lights **CLIP** when the capture clips.
- **Noise suppression** (optional, off by default) — Settings → Microphone input → Noise suppression: [RNNoise](https://github.com/xiph/rnnoise) removes background noise before the speech chain. Works at every capture rate and channel count. Costs about 1 ms per frame on a phone, adds 30–34 ms of latency, and grows the app by about 5.6 MB (the neural-net model).
- **Multiple server profiles** (Room) — host, port, stream id / mount, passwords, DJ user and port, per-profile audio settings.
- **Light / dark theme** — Settings → Display → Theme: Light (default), Dark, or Follow system. Optional keep-screen-on while on air.
- **Bahasa Indonesia + English UI** — Indonesian (`values-in`) is fully translated, 198/198 translatable strings. The foreground notifications are still English-only.
- **In-app updates from GitHub Releases** — GitHub builds check `update.json` on startup. **Not** in the Google Play build (see below).
- **Plain-language errors** — auth, stream-in-use, mount-not-found, refused, timeout… each with the raw server text underneath for the station admin.
- **Robust pipeline** — bounded drop-newest queue (200 frames, about 5 s of audio), single idempotent teardown path per service, setup/shutdown race guards, leak-free sockets/locks. Dropped frames are shown on air.

## Architecture

```
mic ──AudioRecord──> PCM ──> Encoder (Mp3Encoder via LAME | AacEncoder via MediaCodec)
      │                          │
      │                          ├──> StreamSink ──> StreamTransport (bounded queue + backoff)
      │                          │                        │
      │                          │           ┌────────────┼─────────────────┐
      │                          │      UvoxClient  ShoutcastV1Client  IcecastSourceClient
      │                          │      (Ultravox    (v1 DJ login,      (SOURCE <mount>
      │                          │       2.1, XTEA)    port+1)           ICE/1.0 + Basic)
      │                          │           └── FallbackSourceClient (DJ) ──> server
      │                          └──> Mp3DirectSink / Mp3TranscodeSink ──> local MP3
      └──> LevelTap ──> LevelFeed ──> VU meter

RecordService: mic ──> Encoder ──> local MP3 (independent of streaming)
```

- `StreamService` (foreground) owns the live pipeline; `RecordService` (foreground) owns standalone recording. Each has one idempotent teardown path.
- `StreamTransport` owns connect → live → reconnect; `StreamService` maps its states to `StreamState` for the UI.
- `StreamyViewModel` mirrors state + levels for Compose. UI never touches sockets; it sends intents through `ServiceController`.
- Profiles live in Room (`AppDatabase`, schema version 5, exported to `app/schemas/`).

## Protocol notes (important)

Reverse-engineered and live-verified. Read these before touching `net/`:

- [`docs/ultravox-2.1.md`](docs/ultravox-2.1.md) — Ultravox 2.1 reference (cipher → XTEA auth → mime → config → standby → data frames).
- [`docs/plans/2026-07-18-uvox-finding.md`](docs/plans/2026-07-18-uvox-finding.md) — original DNAS2 findings.
- [`docs/dj-protocols-2026-10-31.md`](docs/dj-protocols-2026-10-31.md) — DJ port conventions, title-update channels, sc_trans quirks.

Summary:

- Ultravox handshake and XTEA auth are pinned by golden vectors (`UvoxXteaTest`).
- **AAC must be ADTS-wrapped** for DNAS — it drops raw AAC after ~2 s and shows `BITRATE=0`.
- DNAS2's **v1 source protocol is MP3-only**; it mislabels AAC and resets the source.
- **AAC exists but is UI-disabled** (`BitrateChooser(allowAac = false)`). Don't re-enable without re-verifying against a real DNAS2.
- **Cleartext policy:** release builds forbid cleartext for the HTTP stack (`network_security_config.xml`). That is deliberate and does not affect streaming — the source protocols and the DJ title updates (`net/PlainHttp.kt`) run over raw TCP sockets. Only the HTTPS update check goes through `HttpURLConnection`. Debug builds set `usesCleartextTraffic="true"` for LAN dev servers.
- Server-side gotcha worth knowing: on a `sc_trans` station with `encoder_1=aacp` the DJ never takes over (the playlist keeps airing). That is a server limitation, not an app bug.

## Build

```bash
./gradlew :app:assembleDebug        # debug APK (native MP3 lib built via CMake)
./gradlew :app:assembleRelease      # signed release APK (keystore via local.properties, see below)
./gradlew :app:bundlePlay           # signed Play AAB → app/build/outputs/bundle/play/app-play.aab
./gradlew :app:testDebugUnitTest    # JVM unit tests, no network (106 tests, 7 env-gated skips)
./gradlew :app:lintDebug
```

Toolchain: Android SDK, NDK **27.0.12077973**, CMake **3.22.1**, JDK 17 (AGP 8.9.3, Kotlin 2.0.21). `compileSdk`/`targetSdk` 36, `minSdk` 24. ABIs: `armeabi-v7a`, `arm64-v8a`, `x86_64`.

If `NDK_VERSION` / `CMAKE_VERSION` change here, change them in `.github/workflows/android.yml` too.

Release builds are **not minified** (`isMinifyEnabled = false`), so there is no `mapping.txt` and Play stack traces read as-is. `app/proguard-rules.pro` holds the JNI keep rules for when that changes.

### Package name vs. Play

| Build | `applicationId` | In-app updater | `REQUEST_INSTALL_PACKAGES` |
|---|---|---|---|
| debug / release (GitHub) | `dev.pages.streamy` | on | yes |
| `play` (Google Play) | `dev.pages.streamy` | compiled out (`BuildConfig.IN_APP_UPDATE=false`) | stripped |

Kotlin package and namespace stay `com.streamy.app`. Play policy forbids self-updating outside Play; never re-enable the updater in the `play` build type. Release checklist: [`docs/play-release-2026-11-13.md`](docs/play-release-2026-11-13.md).

### Release signing

Read from gitignored `local.properties`:

```
streamy.keystore.file=streamy-release.jks
streamy.keystore.alias=streamy
streamy.keystore.password=…
streamy.keystore.keyPassword=…        # only if different from the store password
```

Without it, `assembleRelease` produces an unsigned APK that cannot be installed. `streamy-release.jks` is the **Play upload key** — back it up with its password.

### CI (GitHub Actions)

`.github/workflows/android.yml` runs on every push/PR: unit tests → `lintDebug` → debug APK → 16 KB page-alignment check, uploading the APK and reports as artifacts.

On `master` pushes and `v*` tags a second job builds the signed release APK + Play AAB, and on tags publishes a GitHub Release with `update.json` for the in-app updater. It **skips when secrets are missing** (so fork PRs never get a signed build):

| Secret | Value |
|---|---|
| `STREAMY_KEYSTORE_BASE64` | `base64 -w0 streamy-release.jks` |
| `STREAMY_KEYSTORE_PASSWORD` | store password |
| `STREAMY_KEY_ALIAS` | key alias (default `streamy`) |
| `STREAMY_KEY_PASSWORD` | key password, only if different from the store password |

To publish a GitHub release: bump `versionCode`/`versionName` in `app/build.gradle.kts`, push, then `git tag vX.Y && git push origin vX.Y`.

## Test against a real server

Live tests never run by accident: each one calls `assumeTrue(...)` and is skipped unless its environment variables are set.

| Test | Required env vars |
|---|---|
| `UvoxClientLiveTest`, `TitleUpdateLiveTest` | `STREAMY_LIVE_HOST`, `STREAMY_LIVE_PORT`, `STREAMY_LIVE_PASSWORD` (optional `STREAMY_LIVE_SID`, `STREAMY_LIVE_MP3`, `STREAMY_LIVE_AAC`, `STREAMY_LIVE_STATS_PORT`) |
| `ShoutcastV1ClientLiveTest` | `STREAMY_DJ_HOST`, `STREAMY_DJ_PORT`, `STREAMY_DJ_PASSWORD`, `STREAMY_DJ_ADMIN_PORT`, `STREAMY_DJ_STATS_URL` |
| `IcecastSourceClientLiveTest` | `STREAMY_ICE_HOST`, `STREAMY_ICE_PORT`, `STREAMY_ICE_USER`, `STREAMY_ICE_PASSWORD` |
| `ListenProbeTest` | `STREAMY_DJ_HOST/PORT/PASSWORD` (optional `STREAMY_LISTEN_HOST`, `STREAMY_LISTEN_PORT`, `STREAMY_LISTEN_MOUNT`) |

```bash
STREAMY_LIVE_HOST=… STREAMY_LIVE_PORT=… STREAMY_LIVE_PASSWORD=… \
  ./gradlew :app:testDebugUnitTest --tests "com.streamy.app.net.UvoxClientLiveTest" --rerun-tasks
```

The instrumented `IntegrationTest` (full pipeline on a device) is gated differently — on `BuildConfig.TEST_HOST/PORT/PASSWORD`, which the debug build type fills from `local.properties`:

```
streamy.test.host=…
streamy.test.port=…
streamy.test.sid=1
streamy.test.password=…
```

```bash
./gradlew :app:connectedDebugAndroidTest --tests "com.streamy.app.IntegrationTest"
```

Credentials go in your shell environment or `local.properties`, never in source control.

## Project structure

```
app/src/main/java/com/streamy/app/
  audio/    AudioCapture, AudioPipeline, Encoder, EncoderFactory, Mp3Encoder (JNI), AacEncoder,
            StreamSink (+ Mp3DirectSink / Mp3TranscodeSink), LevelTap/LevelFeed,
            Dynamics (Limiter, HighPass, Compressor, VoiceChain, AudioCaptureSource),
            RnnoiseDenoiser (JNI)
  net/      UvoxClient + UvoxXtea (Ultravox 2.1), ShoutcastV1Client (v1 DJ login),
            IcecastSourceClient (ICE/1.0), FallbackSourceClient (DJ port chain),
            SourceClient, StreamTransport, PlainHttp (raw-socket title GETs),
            UpdateChecker (GitHub Releases updater), WireSafety, ProtocolException
  service/  StreamService, RecordService, ServiceController (+ MicSettings), StreamState/RecordState
  data/     Room db/ (AppDatabase, ProfileEntity/Dao, DatabaseHolder), Models
            (AudioConfig, AudioConfigRules, BroadcastMode, DjProtocol, ThemeMode), ProfileRepository
  storage/  RecordingStorage (MediaStore: Recordings/Streamy on API 31+, Music/Streamy on 29–30,
            app-private on 24–28 — no storage permission needed)
  ui/       StreamyNavigation, HomeScreen, ServerProfilesScreen, EditProfileScreen, SettingsScreen,
            BitrateChooser, VuMeter, Theme, JokoUI, StreamyViewModel, UiText, ErrorText
app/src/main/cpp/        libmp3lame 4.0 (vendored, encoder-only, LGPL) + lame_jni.cpp + CMakeLists.txt
                         rnnoise 0.2 (vendored, BSD-3-Clause) + denoise/ (rate bridge, JNI)
app/src/main/res/        values/ (English default) + values-in/ (Indonesian), xml/ configs,
                         lame_notice.txt, rnnoise_notice.txt
app/src/debug/           manifest overlay: usesCleartextTraffic for LAN dev servers
app/src/play/            manifest overlay: strips REQUEST_INSTALL_PACKAGES
app/src/test/            JVM tests (incl. env-gated *LiveTest); silence.mp3 is a fixture
app/src/androidTest/     IntegrationTest, EncoderFactoryTest, StreamServiceLifecycleTest
app/schemas/             exported Room schema JSON (v5)
app/scripts/             dev reference tools, not app code: xtea_ref.py (XTEA golden vectors),
                         lame_readback.c (host LAME probe), denoise_host/ (host RNNoise bridge
                         test: count conservation, resampler flatness, noise reduction, latency),
                         gen_play_assets.py (Play store graphics)
docs/                    protocol references, dated plans, findings, code reviews — history, do not delete
web/                     static site on Cloudflare Pages (Bahasa Indonesia): landing, /android/,
                         /desktop/, /panel/ (+ operational guide), /privacy/
```

## License

`libmp3lame` (LAME) is **LGPL-2.0+**, vendored under `app/src/main/cpp/lame/` and built as a shared `.so` (`libstreamy_lame.so`). The notice and source offer are in `app/src/main/res/raw/lame_notice.txt`, shown in-app under Settings.

`rnnoise` is **BSD-3-Clause**, vendored under `app/src/main/cpp/rnnoise/` (upstream sources unmodified; one header, `os_support.h`, is Streamy's because upstream takes it from Opus — provenance in its `README.streamy.md`) and built into `libstreamy_denoise.so` together with Streamy's rate bridge. The notice is in `app/src/main/res/raw/rnnoise_notice.txt`, shown in-app under Settings.

The rest of the app is the author's to license.
