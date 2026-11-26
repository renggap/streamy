I read the audio code in your repo (commit `d83b9cf`). The most likely cause is that **Streamy records your voice as if it were a phone call.** `AudioCapture.kt` uses `VOICE_COMMUNICATION`, Android's source for calls. It can apply echo cancellation, noise suppression and automatic gain, which may make speech thin, muffled or pumping. How strongly depends on the phone. I haven't heard your stream or run the app, so test this first.

Your default of 128 kbps, 44.1 kHz mono is enough for speech, if your profile still uses it.

## 1. Test the mic source
In `AudioCapture.kt`, change `VOICE_COMMUNICATION` to each source below. Record the same sentences with the standalone recorder, at the same mic distance, and compare on headphones.

| Source | What to expect |
|---|---|
| `VOICE_RECOGNITION` | My suggested first choice. Android [requires noise reduction and auto gain to be off by default](https://android.googlesource.com/platform/compatibility/cdd/+/refs/tags/android-mainline-12.0.0_r98/5_multimedia/5_4_audio-recording.md) (Android 12 rules). |
| `MIC` | General mic input; processing varies by phone. |
| `UNPROCESSED` | Raw input where supported (check `PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED`). It may be quiet. |

The new source may be quieter, and you lose the call-style echo cancelling. Use headphones for monitoring. Don't just turn up the gain: above 100%, your code hard-clips loud peaks, which distorts.

## 2. Add broadcast voice processing
Laptop setups often have this in the broadcast software or a mixer. Streamy only has gain. Add this chain before the encoder, with these starting points to tune by ear:

1. **High-pass filter at 80 Hz** to cut rumble and handling noise.
2. **Compressor:** 3:1, threshold −20 dBFS, attack 10 ms, release 150 ms.
3. **Makeup gain** to bring the voice up.
4. **Limiter** with a −1.5 dBFS ceiling to stop clipping.

Add a clip indicator too. For loudness, AES TD1008 [recommends −18 LUFS for speech](https://productionadvice.co.uk/td1008/), but follow your station's level if it has one. Your dBFS meter doesn't measure LUFS, so check a recording with a loudness tool.

Leave noise suppression off at first, and treat noise at the source.

## 3. Fix reliability and bugs
- **Capture buffer:** at your default settings it's about 93 ms, unless the phone's minimum is larger. A longer stall can lose audio. Try 500 ms and set the capture thread to `THREAD_PRIORITY_URGENT_AUDIO`.
- **Network queue:** 64 chunks is roughly 1.5 seconds at 44.1 kHz. A longer mobile network stall can fill it and drop audio. Try about 10 seconds, but test how your server handles the catch-up burst and added delay. Change reconnect backlog clearing only deliberately.
- **Recorder gain:** `RecordService` doesn't keep your gain setting for a new recording, so it starts at 100%. Fix this, and make both services use the same source and processing.
- **Bluetooth:** the app lists Bluetooth mics, but I found no call to `setCommunicationDevice` or `startBluetoothSco`. It may use another mic or give call quality. Avoid Bluetooth for broadcasts, and show which mic is actually active (`routedDevice`).
- **MP3 encoder:** changing `lame_set_quality` from 5 to 2 uses more CPU for potentially slightly better sound. Don't expect it to fix unclear speech.

## 4. Use a good setup
- Use a **wired USB-C mic**, or a USB audio interface with a dynamic broadcast mic. Check that your phone detects and powers it.
- Start about **10–20 cm** from the mic, slightly off to one side, in a room with soft furnishings.
- Use **mono**, and 96–128 kbps MP3 if your connection and server allow it.
- Match the station's sample rate. In DJ mode, `sc_trans` or Liquidsoap may **re-encode** your audio, so its output settings can limit what listeners hear.
- Turn on Do Not Disturb, and check that calls can't interrupt you.

## Find where quality is lost
| What you hear | Check |
|---|---|
| Local recording sounds bad | Mic, room, source or processing |
| Recording is good, but the stream always sounds dull | Server re-encoding and output bitrate |
| Stream cuts or skips | Dropped-frame count, network and server |

Record what listeners receive too. A local recording won't show network drops.

## Order of work
1. **A/B test** the three sources, with the same mic as your laptop if it's compatible.
2. **Release 1:** the winning source, limiter, gain fix and capture buffer. Store a source selector with your mic preferences, because phones differ; this needs no database change.
3. **Release 2:** high-pass, compressor, clip meter and a "Raw / Speech" preset.
4. **Release 3:** network buffering and Bluetooth handling, followed by a one-hour test on mobile data.

Keep the protocol code unchanged for the audio work. Put the processing in pure Kotlin with unit tests, and add new UI text in English and Indonesian, as your `AGENTS.md` requires.

I haven't changed your code. I can **write the Release 1 changes** next, with the source selector so you can run the comparison on your phone. It would help to know your **phone model, mic, server mode and station output settings**, plus a short phone clip and laptop clip if you have them.

Sources:
- [Your Streamy repo](https://github.com/renggap/streamy)
- [Android audio recording requirements](https://android.googlesource.com/platform/compatibility/cdd/+/refs/tags/android-mainline-12.0.0_r98/5_multimedia/5_4_audio-recording.md)
- [Android preprocessing effects](https://source.android.com/docs/core/audio/implement-pre-processing)
- [Production Advice on AES TD1008](https://productionadvice.co.uk/td1008/)