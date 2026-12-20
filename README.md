<div align="center">

<img src="web/assets/play/icon-512.png" alt="Streamy icon" width="84" />

# Streamy

**Live speech broadcasting console for Android.**<br/>
Stream reliably to **SHOUTcast v2 (DNAS2)**, **SHOUTcast v1 / sc_trans DJ**, or **Icecast / Liquidsoap** servers from your pocket — with studio-grade noise suppression and real-time broadcast metering.

[![Release](https://img.shields.io/badge/release-v1.15-4D7C0F?style=flat-square&logo=github)](https://github.com/renggap/streamy/releases/tag/v1.15)
[![CI](https://img.shields.io/github/actions/workflow/status/renggap/streamy/android.yml?branch=master&style=flat-square&label=CI)](https://github.com/renggap/streamy/actions/workflows/android.yml)
[![Android](https://img.shields.io/badge/Android-API%2024%E2%80%9336-3DDC84?style=flat-square&logo=android&logoColor=white)](app/build.gradle.kts)
[![16 KB Page Size](https://img.shields.io/badge/ELF%20align-16%20KB-0F172A?style=flat-square)](.github/workflows/android.yml)
[![Kotlin](https://img.shields.io/badge/Kotlin%202.0-Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](gradle/libs.versions.toml)

<p>
  <a href="https://streamy-app.pages.dev/">Website</a> ·
  <a href="https://github.com/renggap/streamy/releases/latest">Latest Release</a> ·
  <a href="https://streamy-app.pages.dev/privacy/">Privacy Policy</a> ·
  <a href="#protocol-notes">Protocol Docs</a> ·
  <a href="#build--verify">Build</a>
</p>

<br/>

<img src="web/assets/play/feature-graphic-1024x500.png" alt="Streamy feature graphic" width="100%" />

</div>

---

## Highlights (`v1.15`)

### Broadcast & Protocols
- **Three live-verified source protocols:**
  - **SOURCE mode** — SHOUTcast v2 (DNAS2) over **Ultravox 2.1** (verified against DNAS2 2.6.1).
  - **DJ mode (SHOUTcast)** — Sticky fallback chain: v1 login on `djPort + 1`, then Ultravox on `djPort`, then `djPort + 2`. Locks onto the first working protocol so reconnects never switch mid-show.
  - **DJ mode (Icecast-style)** — `SOURCE <mount> ICE/1.0` with HTTP Basic auth for Icecast, AzuraCast, and Liquidsoap `input.harbor`.
- **MP3 encoding via `libmp3lame` 4.0 (NDK/JNI)** — **16 / 24 / 32 / 48 / 64 / 96 / 128 kbps**, sample rates **16 / 22.05 / 44.1 / 48 kHz**, mono or stereo. MP3 at 16/24 kbps clamps cleanly to MPEG-2 rates (`≤ 24 kHz`). *(192 kbps was retired in 1.15; legacy profiles auto-migrate to 128 kbps.)*
- **Title updates without an admin password** — Ultravox in-stream `0x902` (SOURCE), `admin.cgi` over raw TCP (v1), or ICY inline metadata + `/admin/metadata` (Icecast). Replayed automatically after reconnect, with toast feedback reflecting the server's real reply.

### Studio-Grade Live Audio
- **Live DeepFilterNet3 noise suppression** — Powered by [`android-deepfilternet`](https://github.com/KaleyraVideo/AndroidDeepFilterNet) (`0.0.8`, Apache-2.0, bundled ~8 MB low-latency model) through Streamy's pure-C polyphase rate bridge so every capture rate (`16–48 kHz`) and mono/stereo work seamlessly. Toggle **ON/OFF** and switch suppression strength (**Mild 15 dB · Balanced 25 dB · Strong 40 dB · Maximum 100 dB**) **live mid-broadcast** with no restart required.
- **Always-on Speech DSP chain** — 80 Hz high-pass filter → 3:1 soft-knee compressor (`-20 dBFS` threshold, `+6 dB` makeup) → `-1.5 dBFS` safety limiter.
- **Flexible microphone routing & live gain** — Choose built-in, USB, wired, or Bluetooth inputs with a real-time volume slider (`0–200%`). Android's capture mode (`VOICE_RECOGNITION` default, `MIC`, `UNPROCESSED`, `VOICE_COMMUNICATION`) lives under **Advanced · Audio mode**.

### On-Air Console UX
- **Broadcast-ready Signal meter** — Zone-colored status pill (*No signal · Silent · Too quiet · Good for broadcast · Loud · Clipping*), **24-segment LED bar meter** with `700 ms` peak hold and scale ticks (`-48` to `0 dB`), **signed-peak decimation**, and a **perceptually boosted live waveform scope** with afterglow trail.
- **Live telemetry** — Real-time upload speed (`KB/s` / `MB/s`) and cumulative data streamed (`B` / `KB` / `MB` / `GB`) shown right inside the Broadcast card while live or reconnecting.
- **Sleek live indicator & typography** — Pulsing tally-red energy orb + oscillating bars above the Broadcast card when on air, custom **Righteous** brand wordmark, prominent **Active input** card in Settings, collapsible per-module legal notice spoilers, and high-contrast toggle switches.
- **Themes & display** — Light (default), Dark, and Follow system modes. **Keep screen on while live** defaults to **ON**.
- **Full bilingual UI** — English and Bahasa Indonesia (`values-in`) at exact parity (**215/215** strings, **5/5** plurals). *(Foreground notifications remain English-only.)*

### Reliability & Local Recording
- **Foreground streaming** — `microphone`-type foreground service holding `PARTIAL_WAKE_LOCK` + high-perf `WifiLock`, surviving screen-off and backgrounding with a notification Stop action.
- **Smart auto-reconnect** — Exponential backoff (`1 → 2 → 5 → 10 → 20 s` cap, ±20% jitter, 10 attempts). Initial auth/handshake NAKs fail fast; the counter resets after 10 s of stability. Stop works immediately during Connecting/Reconnecting.
- **Standalone & live-tap MP3 recording** — `RecordService` records mic → local MP3 via `MediaStore` without needing a server (even alongside a live broadcast). While live, you can also tap the outgoing stream directly (zero re-encode for MP3).
- **Bounded backpressure & clear errors** — Drop-newest queue (200 frames, ~5 s at 44.1 kHz) surfaces dropped frames on air. Plain-language errors pair human guidance with the raw server response underneath.
- **Self-updater (GitHub builds only)** — Checks `update.json` on GitHub Releases at startup. Compiled out in Google Play builds.

---

## Architecture

```mermaid
flowchart LR
    Mic["Microphone (AudioRecord)"] --> Gain["Software Gain"]
    Gain --> DF["DeepFilterNet3 + C Rate Bridge (live toggle)"]
    DF --> Chain["Speech Chain (HPF -> Comp -> Limiter)"]
    Chain --> Enc["Mp3Encoder (LAME 4.0) / AacEncoder"]
    Chain --> Tap["LevelTap -> LevelFeed -> VuMeter"]

    Enc --> Q["StreamTransport (200-frame queue + backoff + stats)"]
    Q --> Uvox["UvoxClient (Ultravox 2.1 + XTEA)"]
    Q --> V1["ShoutcastV1Client (port + 1)"]
    Q --> Ice["IcecastSourceClient (ICE/1.0)"]
    Uvox --> Server["Radio Server"]
    V1 --> Server
    Ice --> Server

    Enc --> Sink["Mp3DirectSink / Mp3TranscodeSink -> MediaStore MP3"]
```

- **`StreamService` & `RecordService`** (foreground, `START_NOT_STICKY`) each own a single idempotent teardown path and push state, levels, and 1 Hz `StreamStats` to the UI.
- **`StreamyViewModel`** mirrors state for Compose; `ui/` never imports sockets or source clients and sends all commands through `ServiceController`.
- **Room (`AppDatabase` v5)** persists server profiles with schemas exported to [`app/schemas/`](app/schemas/).

---

## Protocol Notes

All network behavior is reverse-engineered and live-verified against real servers. Read these before modifying `net/`:

- [`docs/ultravox-2.1.md`](docs/ultravox-2.1.md) — Ultravox 2.1 handshake, framing, and XTEA auth reference.
- [`docs/plans/2026-07-18-uvox-finding.md`](docs/plans/2026-07-18-uvox-finding.md) — Original DNAS2 findings.
- [`docs/dj-protocols-2026-10-31.md`](docs/dj-protocols-2026-10-31.md) — DJ port conventions, title channels, and `sc_trans` quirks.

> [!IMPORTANT]
> - **AAC is UI-disabled** (`allowAac = false` everywhere). DNAS2 requires ADTS-wrapped AAC and its v1 protocol mislabels AAC as MP3; do not re-enable without re-verifying against a live DNAS2.
> - **Release cleartext policy is strict on purpose.** `network_security_config.xml` blocks cleartext for the HTTP stack (`HttpURLConnection` is used only by HTTPS `UpdateChecker`). Streaming and title pushes (`net/PlainHttp.kt`) use raw TCP sockets and are unaffected. Only the `debug` manifest overlay enables cleartext for LAN dev servers.

> [!NOTE]
> On `sc_trans` stations configured with `encoder_1=aacp`, the DJ never takes over (AutoDJ keeps airing). That is a server-side limitation, not an app bug.

---

## Build & Verify

```bash
# Host DSP tests for the C rate bridge (plain + ASan/UBSan)
app/scripts/denoise_host/run.sh
CC='cc -fsanitize=address,undefined -fno-omit-frame-pointer' app/scripts/denoise_host/run.sh

# JVM unit tests (162 tests, 7 env-gated live skips; always pass --rerun-tasks)
./gradlew :app:testDebugUnitTest --rerun-tasks

# Android lint (requires JDK 17)
./gradlew :app:lintDebug

# Builds
./gradlew :app:assembleDebug       # debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease     # signed release APK (needs local.properties keystore)
./gradlew :app:bundlePlay          # signed Play AAB -> app/build/outputs/bundle/play/app-play.aab
```

**Toolchain:** NDK `27.0.12077973` · CMake `3.22.1` · JDK `17` · AGP `8.9.3` · Kotlin `2.0.21` · `compileSdk`/`targetSdk` `36` · `minSdk` `24` · ABIs `armeabi-v7a`, `arm64-v8a`, `x86_64` · 16 KB ELF page-aligned.

### Build Variants

| Variant | `applicationId` | In-app updater | `REQUEST_INSTALL_PACKAGES` |
| --- | --- | --- | --- |
| `debug` / `release` (GitHub) | `dev.pages.streamy` | Enabled | Present |
| `play` (Google Play) | `dev.pages.streamy` | Compiled out (`IN_APP_UPDATE=false`) | Stripped via `src/play/` |

Release builds currently ship unminified (`isMinifyEnabled = false`), with JNI keep rules ready in [`app/proguard-rules.pro`](app/proguard-rules.pro). Play release checklist: [`docs/play-release-2026-11-13.md`](docs/play-release-2026-11-13.md).

<details>
<summary><strong>Release signing & GitHub Actions CI</strong></summary>

Local signing reads gitignored `local.properties`:

```properties
streamy.keystore.file=streamy-release.jks
streamy.keystore.alias=streamy
streamy.keystore.password=…
streamy.keystore.keyPassword=…   # optional if different from store password
```

[`.github/workflows/android.yml`](.github/workflows/android.yml) runs unit tests, Room schema verification, JDK 17 `lintDebug`, debug APK build, and `zipalign -c -P 16` on every push/PR. Pushing a `v*` tag with signing secrets configured builds the signed release APK + Play AAB and publishes the GitHub Release + `update.json`:

| Secret | Value |
| --- | --- |
| `STREAMY_KEYSTORE_BASE64` | `base64 -w0 streamy-release.jks` |
| `STREAMY_KEYSTORE_PASSWORD` | Keystore password |
| `STREAMY_KEY_ALIAS` | Key alias (default `streamy`) |
| `STREAMY_KEY_PASSWORD` | Optional key password |

</details>

<details>
<summary><strong>Testing against a real server</strong></summary>

JVM `*LiveTest` suites skip automatically unless their environment variables are set:

| Test | Environment variables |
| --- | --- |
| `UvoxClientLiveTest`, `TitleUpdateLiveTest` | `STREAMY_LIVE_HOST`, `STREAMY_LIVE_PORT`, `STREAMY_LIVE_PASSWORD` (optional: `STREAMY_LIVE_SID`, `STREAMY_LIVE_MP3`, `STREAMY_LIVE_AAC`, `STREAMY_LIVE_STATS_PORT`) |
| `ShoutcastV1ClientLiveTest` | `STREAMY_DJ_HOST`, `STREAMY_DJ_PORT`, `STREAMY_DJ_PASSWORD`, `STREAMY_DJ_ADMIN_PORT`, `STREAMY_DJ_STATS_URL` |
| `IcecastSourceClientLiveTest` | `STREAMY_ICE_HOST`, `STREAMY_ICE_PORT`, `STREAMY_ICE_USER`, `STREAMY_ICE_PASSWORD` |
| `ListenProbeTest` | `STREAMY_DJ_HOST`, `STREAMY_DJ_PORT`, `STREAMY_DJ_PASSWORD` (optional: `STREAMY_LISTEN_HOST`, `STREAMY_LISTEN_PORT`, `STREAMY_LISTEN_MOUNT`) |

```bash
STREAMY_LIVE_HOST=… STREAMY_LIVE_PORT=… STREAMY_LIVE_STATS_PORT=… STREAMY_LIVE_PASSWORD='…' \
  ./gradlew :app:testDebugUnitTest --tests "com.streamy.app.net.UvoxClientLiveTest" --rerun-tasks
```

The instrumented `IntegrationTest` reads `streamy.test.host/.port/.sid/.password` from `local.properties` via `BuildConfig`:

```bash
./gradlew :app:connectedDebugAndroidTest --tests "com.streamy.app.IntegrationTest"
```

</details>

<details>
<summary><strong>Project structure</strong></summary>

```text
app/src/main/java/com/streamy/app/
  audio/    AudioCapture, AudioPipeline, DeepFilterDenoiser (JNI + AAR), DenoiseStrength,
            Dynamics (HighPass, Compressor, Limiter, VoiceChain, AudioCaptureSource),
            Encoder, EncoderFactory, Mp3Encoder (JNI), AacEncoder, StreamSink, LevelTap/LevelFeed
  net/      UvoxClient + UvoxXtea, ShoutcastV1Client, IcecastSourceClient, FallbackSourceClient,
            SourceClient, StreamTransport, PlainHttp, UpdateChecker, WireSafety, ProtocolException
  service/  StreamService, RecordService, ServiceController (+ MicSettings), StreamState (+ StreamStats)
  data/     Room db/ (AppDatabase v5, ProfileEntity/Dao, DatabaseHolder), Models, ProfileRepository
  storage/  RecordingStorage (MediaStore, zero storage permission)
  ui/       StreamyNavigation, HomeScreen, ServerProfilesScreen, EditProfileScreen, SettingsScreen,
            BitrateChooser, VuMeter, Theme, JokoUI, StreamyViewModel, UiText, ErrorText
app/src/main/cpp/        libmp3lame 4.0 (LGPL) + lame_jni.cpp; denoise/ (pure-C rate bridge + JNI)
app/src/main/res/        values/ + values-in/, font/righteous.ttf, raw/ notice files, xml/ configs
app/src/debug/           manifest overlay enabling cleartext HTTP for LAN dev servers
app/src/play/            manifest overlay stripping REQUEST_INSTALL_PACKAGES
app/src/test/            JVM unit tests + env-gated live tests (silence.mp3 fixture)
app/src/androidTest/     IntegrationTest, EncoderFactoryTest, StreamServiceLifecycleTest
app/schemas/             exported Room schema JSON (v5)
app/scripts/             xtea_ref.py, lame_readback.c, denoise_host/, gen_play_assets.py
docs/                    protocol references, findings, release checklists, and review history
web/                     Cloudflare Pages static site (Bahasa Indonesia)
```

</details>

---

## Licenses & Third-Party Notices

| Component | License | Packaging & Notice |
| --- | --- | --- |
| [`libmp3lame` 4.0](https://lame.sourceforge.io/) | **LGPL-2.0+** | Vendored under `app/src/main/cpp/lame/`, linked as `libstreamy_lame.so`. Notice & source offer: [`lame_notice.txt`](app/src/main/res/raw/lame_notice.txt). |
| [DeepFilterNet3](https://github.com/Rikorose/DeepFilterNet) / [AndroidDeepFilterNet](https://github.com/KaleyraVideo/AndroidDeepFilterNet) | **MIT / Apache-2.0** | Ships via `io.github.kaleyravideo:android-deepfilternet:0.0.8` (`libdf.so`) with Streamy's C rate bridge (`libstreamy_denoise.so`). Notice: [`deepfilternet_notice.txt`](app/src/main/res/raw/deepfilternet_notice.txt). |
| [Righteous](https://fonts.google.com/specimen/Righteous) font | **SIL OFL 1.1** | Bundled static TTF at [`app/src/main/res/font/righteous.ttf`](app/src/main/res/font/righteous.ttf). |

All third-party notices are viewable in-app under **Settings → Legal** as collapsible sections. The rest of the application is licensed by the repository author.
