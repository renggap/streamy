// streamy_denoise.h — RNNoise noise suppression bridged to Streamy's capture rates.
// See streamy_denoise.c. Pure C; the Kotlin side reaches it through denoise_jni.cpp.
#ifndef STREAMY_DENOISE_H
#define STREAMY_DENOISE_H

#ifdef __cplusplus
extern "C" {
#endif

typedef struct StreamyDenoise StreamyDenoise;

/** One session. [frame_samples] is the largest per-channel block process() will see
 *  (AudioCapture's frame size). [bypass_rnn] skips the network and keeps only the
 *  resamplers: for the host test, pass 0 in the app. Returns NULL on bad arguments or
 *  allocation failure. */
StreamyDenoise *streamy_denoise_create(int in_rate, int channels, int frame_samples, int bypass_rnn);
void streamy_denoise_destroy(StreamyDenoise *d);

/** In place on n interleaved 16-bit samples (n = samples_per_channel * channels).
 *  Always returns exactly n samples: output lags input by the path's fixed latency.
 *  Returns 0, or -1 on bad arguments. Not thread-safe; one thread owns a session. */
int streamy_denoise_process(StreamyDenoise *d, short *pcm, int n);

#ifdef __cplusplus
}
#endif

#endif
