// streamy_denoise.c — rate-bridging frame adapter for DeepFilterNet.
//
// DeepFilterNet is fixed at 48 kHz, 480-sample (10 ms) frames, mono, 16-bit PCM.
// Streamy captures at the profile rate (16 / 22.05 / 44.1 / 48 kHz), mono or stereo,
// so this module resamples each channel to 48 kHz, hands each 480-sample int16 frame to
// a callback (the Kotlin/JNI bridge invokes DeepFilterNet's libdf.so), and resamples back.
//
// Pure C, no JNI and no Android headers, so a host test compiles this exact file.
//
// Signal path per channel:
//   in-rate shorts -> up-resample (rational windowed-sinc) -> 480-sample int16 frames
//   -> frame_fn (DeepFilterNet) -> down-resample -> out shorts (in place).
//
// Streaming contract: every call returns exactly as many samples as it is given.
// Output lags input by a fixed latency, independent of block size: the resamplers'
// group delay (~1 ms), the 480-sample framing carry and the FIFO prime (see create),
// plus DeepFilterNet's own internal lookahead/latency. The first calls emit the prime
// as silence. The tail is never flushed: live mic.

#include "streamy_denoise.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>

#define DF_RATE 48000
#define DF_FRAME 480
#define TAPS 96                // input samples in the window of each output sample
#define KAISER_BETA 6.0f        // ~ -60 dB stopband, enough for 16-bit speech

typedef struct {
    int up, down;               // out_rate/in_rate == up/down, coprime
    int stride;                 // common-grid spacing of consecutive inputs == up
                                // (there are `up` filter phases: one per output mod up)
    float *coef;                // [stride][TAPS]: phase p, tap k (k=0 nearest the output instant)
    float *hist;                // last TAPS inputs, newest last (hist[TAPS-1])
    long long m;                // output samples produced so far
    long long inputs;           // input samples pushed so far
} Resampler;

static int gcd(int a, int b) { while (b) { int t = a % b; a = b; b = t; } return a; }

static float bessel_i0(float x) {
    float sum = 1.0f, term = 1.0f;
    for (int k = 1; k < 40; k++) { term *= (x * x) / (4.0f * k * k); sum += term; }
    return sum;
}

// Polyphase Kaiser-windowed sinc on the common grid (in_rate*up == out_rate*down).
// Input i sits at common index i*up, output m at m*down, so output m uses the TAPS
// inputs ending at floor(m*down/up) and its phase is (m*down) mod up.
// Taps are one input apart = `up` grid units, so the prototype h[p + k*up] covers all
// phases; its length is TAPS*up and it is sampled on every grid point.
// Cutoff: just under half the LOWER rate. Upsampling, that removes images above
// the input Nyquist; downsampling, it removes aliases above the output Nyquist.
static void resampler_init(Resampler *r, int in_rate, int out_rate) {
    memset(r, 0, sizeof(*r));
    if (in_rate == out_rate) { r->up = r->down = r->stride = 1; return; }
    int g = gcd(in_rate, out_rate);
    r->up = out_rate / g;
    r->down = in_rate / g;
    r->stride = r->up;
    long long common = (long long) in_rate * r->up;
    int low = in_rate < out_rate ? in_rate : out_rate;
    double cutoff = 0.5 * 0.965 * low / (double) common;   // cycles per common-grid sample
    int len = TAPS * r->stride;
    float *h = (float *) malloc(sizeof(float) * len);
    float denom = bessel_i0(KAISER_BETA);
    double dc = 0.0;
    for (int i = 0; i < len; i++) {
        double t = i - (len - 1) / 2.0;                 // centred: linear phase
        double x = 2.0 * cutoff * t;
        double sinc = (fabs(x) < 1e-12) ? 1.0 : sin(M_PI * x) / (M_PI * x);
        double tt = 2.0 * i / (len - 1) - 1.0;
        h[i] = (float) (2.0 * cutoff * sinc * bessel_i0(KAISER_BETA * sqrtf(1.0f - (float) (tt * tt))) / denom);
        dc += h[i];
    }
    // ponytail: the whole polyphase table, up*TAPS floats (50*96 at 44.1 kHz, 19 KB per
    // resampler). Interpolate from one prototype at run time if memory ever matters.
    r->coef = (float *) malloc(sizeof(float) * TAPS * r->stride);
    // Unity DC gain PER PHASE. Each phase takes every `up`-th grid point, so the tap sums
    // over all phases add up to `dc`; scaling by up/dc makes each phase sum to 1. Missing
    // this `up` made every non-1:1 rate `up` times too quiet (44 dB at 44.1 kHz) while
    // sample counts stayed perfect, so nothing else caught it.
    for (int p = 0; p < r->stride; p++)
        for (int k = 0; k < TAPS; k++)
            r->coef[p * TAPS + k] = h[p + k * r->stride] * (float) r->up / (float) dc;
    free(h);
    r->hist = (float *) calloc(TAPS, sizeof(float));
}

static void resampler_free(Resampler *r) { free(r->coef); free(r->hist); memset(r, 0, sizeof(*r)); }

// Append n_in inputs, emit every output whose window is now complete. Returns the
// output count, or -1 if it would exceed out_cap.
static int resample(Resampler *r, const float *in, int n_in, float *out, int out_cap) {
    int produced = 0;
    for (int i = 0; i < n_in; i++) {
        if (r->up == 1 && r->down == 1) {        // 1:1 only. NOT stride == 1: an integer
            if (produced >= out_cap) return -1;   // downsampler (48k->16k) also has up == 1
            out[produced++] = in[i];
            r->m++;
            continue;
        }
        // ponytail: shift the whole history per sample (TAPS floats). A ring buffer saves
        // ~95 floats of memmove per sample; at 48 kHz that is under 1% of a core, so not yet.
        memmove(r->hist, r->hist + 1, sizeof(float) * (TAPS - 1));
        r->hist[TAPS - 1] = in[i];
        // Output m sits at grid index m*down, between the inputs at floor(m*down/up) and
        // the next one; its phase is how far past that input it falls, in grid units.
        // Tap k pairs h[p + k*stride] (k grid steps of `stride` = k input samples further
        // back from the centre) with the input k samples old, hence the reversed index.
        // Pairing c[k] with hist[k] instead applies each phase at the wrong instant, a
        // phase-dependent timing error that measured as a treble droop (-8 dB at 6 kHz
        // on the 16 kHz rate) while every coefficient set was flat on paper.
        long long pushed = r->inputs + 1;
        while (r->m * r->down < pushed * r->up) {
            if (produced >= out_cap) return -1;
            int phase = (int) ((r->m * r->down) % r->stride);
            const float *c = r->coef + phase * TAPS;
            float acc = 0.0f;
            for (int k = 0; k < TAPS; k++) acc += c[k] * r->hist[TAPS - 1 - k];
            out[produced++] = acc;
            r->m++;
        }
        r->inputs = pushed;
    }
    return produced;
}

typedef struct {
    Resampler up, down;
    float *pcm_f, *buf48, *out48;
    int acc_pos;
    float acc[DF_FRAME];
    // FIFO of finished output, primed with `latency` zeros so that every call finds
    // its `frames` samples. Frame processing hands output over in 480-sample bursts while
    // each call consumes `frames`; without the prime a call that came up short would have
    // to emit zeros, a periodic audible gap (32 samples every 15 calls at 48 kHz/1024).
    float *fifo;
    int fifo_len, latency;
} Channel;

struct StreamyDenoise {
    int channels, frame_samples, cap48, cap_out;
    Channel ch[2];
};

// int16 conversion clamps: filter/resampler output can exceed int16 range, and an
// out-of-range float->int conversion is undefined behaviour.
static short to_pcm(float x) {
    return (short) (x > 32767.f ? 32767 : x < -32768.f ? -32768 : lrintf(x));
}

StreamyDenoise *streamy_denoise_create(int in_rate, int channels, int frame_samples) {
    if (in_rate <= 0 || channels < 1 || channels > 2 || frame_samples <= 0) return NULL;
    StreamyDenoise *d = (StreamyDenoise *) calloc(1, sizeof(StreamyDenoise));
    if (!d) return NULL;
    d->channels = channels;
    d->frame_samples = frame_samples;
    // Per call at most ceil(frames*48000/rate)+1 samples reach the framing buffer and, with
    // the carry from the previous call, at most cap48 + DF_FRAME leave it. The
    // down-resampler never adds samples, so that is also the output bound.
    d->cap48 = (int) (((long long) frame_samples * DF_RATE + in_rate - 1) / in_rate) + 1;
    d->cap_out = d->cap48 + DF_FRAME;
    for (int c = 0; c < channels; c++) {
        Channel *k = &d->ch[c];
        resampler_init(&k->up, in_rate, DF_RATE);
        resampler_init(&k->down, DF_RATE, in_rate);
        k->pcm_f = (float *) calloc(frame_samples, sizeof(float));
        k->buf48 = (float *) calloc(d->cap48, sizeof(float));
        k->out48 = (float *) calloc(d->cap_out, sizeof(float));
        // FIFO prime, in in-rate samples. It has to cover only the SAMPLE-COUNT deficit, not
        // the content delay: a resampler releases output m as soon as its window is complete
        // and frame_fn is 480-in/480-out, so content lagging (the filters' group delay plus
        // the model's look-behind) never holds samples back.
        // After N calls with any mix of block sizes totalling S samples, the pipeline has
        // emitted floor(floor(floor(S*up/down)/480)*480*down/up): three floors, losing <1,
        // <480 and <1 samples at 48 kHz. So the fill never drops more than 481*in_rate/48000
        // in-rate samples below its prime, for ANY block sequence. Measured over every block
        // size 1..2048 at 48 kHz and 44.1 kHz: worst deficit 479 and 440, both at one-sample
        // blocks (16 kHz and 22.05 kHz by the same proof). (+1: integer margin.)
        k->latency = 481 * in_rate / DF_RATE + 1;
        k->fifo = (float *) calloc(k->latency + d->cap_out, sizeof(float));
        k->fifo_len = k->latency;
        if (!k->pcm_f || !k->buf48 || !k->out48 || !k->fifo) { streamy_denoise_destroy(d); return NULL; }
    }
    return d;
}

void streamy_denoise_destroy(StreamyDenoise *d) {
    if (!d) return;
    for (int c = 0; c < 2; c++) {
        resampler_free(&d->ch[c].up);
        resampler_free(&d->ch[c].down);
        free(d->ch[c].pcm_f); free(d->ch[c].buf48); free(d->ch[c].out48); free(d->ch[c].fifo);
    }
    free(d);
}

void streamy_denoise_reset(StreamyDenoise *d) {
    if (!d) return;
    for (int c = 0; c < d->channels; c++) {
        Channel *k = &d->ch[c];
        if (k->up.hist) memset(k->up.hist, 0, sizeof(float) * TAPS);
        k->up.m = 0;
        k->up.inputs = 0;
        if (k->down.hist) memset(k->down.hist, 0, sizeof(float) * TAPS);
        k->down.m = 0;
        k->down.inputs = 0;
        k->acc_pos = 0;
        memset(k->acc, 0, sizeof(k->acc));
        memset(k->fifo, 0, sizeof(float) * k->latency);
        k->fifo_len = k->latency;
    }
}

// In place on n interleaved shorts (n = samples_per_channel * channels). Returns 0,
// or -1 on bad arguments / callback error / buffer overrun.
int streamy_denoise_process(StreamyDenoise *d, short *pcm, int n, StreamyDenoiseFrameFn frame_fn, void *ctx) {
    if (!d || !pcm) return -1;
    const int chs = d->channels;
    if (n <= 0 || n % chs != 0 || n / chs > d->frame_samples) return -1;
    const int frames = n / chs;
    short frame_pcm[DF_FRAME];
    for (int c = 0; c < chs; c++) {
        Channel *k = &d->ch[c];
        for (int i = 0; i < frames; i++) k->pcm_f[i] = (float) pcm[i * chs + c];
        int n48 = resample(&k->up, k->pcm_f, frames, k->buf48, d->cap48);
        if (n48 < 0) return -1;
        // 480-sample framing with a carry across calls.
        int pos = 0, produced48 = 0;
        while (n48 - pos >= DF_FRAME - k->acc_pos) {
            memcpy(k->acc + k->acc_pos, k->buf48 + pos, sizeof(float) * (DF_FRAME - k->acc_pos));
            pos += DF_FRAME - k->acc_pos;
            k->acc_pos = 0;
            if (frame_fn) {
                for (int i = 0; i < DF_FRAME; i++) frame_pcm[i] = to_pcm(k->acc[i]);
                if (frame_fn(ctx, c, frame_pcm) != 0) return -1;
                for (int i = 0; i < DF_FRAME; i++) k->out48[produced48 + i] = (float) frame_pcm[i];
            } else {
                memcpy(k->out48 + produced48, k->acc, sizeof(float) * DF_FRAME);
            }
            produced48 += DF_FRAME;
        }
        memcpy(k->acc + k->acc_pos, k->buf48 + pos, sizeof(float) * (n48 - pos));
        k->acc_pos += n48 - pos;
        int n_out = resample(&k->down, k->out48, produced48, k->fifo + k->fifo_len, d->cap_out);
        if (n_out < 0) return -1;
        k->fifo_len += n_out;
        // fifo_len >= frames always: the prime covers the worst-case deficit.
        for (int i = 0; i < frames; i++) pcm[i * chs + c] = to_pcm(k->fifo[i]);
        k->fifo_len -= frames;
        memmove(k->fifo, k->fifo + frames, sizeof(float) * k->fifo_len);
    }
    return 0;
}
