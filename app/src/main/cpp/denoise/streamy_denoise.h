// streamy_denoise.h — DeepFilterNet rate bridge for Streamy's capture rates.
// See streamy_denoise.c. Pure C; the Kotlin side reaches it through denoise_jni.cpp.
#ifndef STREAMY_DENOISE_H
#define STREAMY_DENOISE_H

#ifdef __cplusplus
extern "C" {
#endif

typedef struct StreamyDenoise StreamyDenoise;

/** Callback invoked for each complete 480-sample (10 ms @ 48 kHz) mono int16 frame.
 *  Processes [frame480] in place for [channel] (0 or 1). Return 0 on success, non-zero
 *  to abort processing. */
typedef int (*StreamyDenoiseFrameFn)(void *ctx, int channel, short *frame480);

/** One session. [frame_samples] is the largest per-channel block process() will see
 *  (AudioCapture's frame size). Returns NULL on bad arguments or allocation failure. */
StreamyDenoise *streamy_denoise_create(int in_rate, int channels, int frame_samples);
void streamy_denoise_destroy(StreamyDenoise *d);

/** Clear resampler histories, framing carry, and re-prime the output FIFO with silence.
 *  Used when live noise suppression is toggled back ON mid-stream so stale audio is not
 *  replayed. Safe to call with NULL. */
void streamy_denoise_reset(StreamyDenoise *d);

/** In place on n interleaved 16-bit samples (n = samples_per_channel * channels).
 *  Always returns exactly n samples: output lags input by the path's fixed latency.
 *  When [frame_fn] is NULL, frames pass through unchanged (resamplers only, for host tests).
 *  Returns 0, or -1 on bad arguments / callback failure. Not thread-safe; one thread owns a session. */
int streamy_denoise_process(StreamyDenoise *d, short *pcm, int n, StreamyDenoiseFrameFn frame_fn, void *ctx);

#ifdef __cplusplus
}
#endif

#endif
