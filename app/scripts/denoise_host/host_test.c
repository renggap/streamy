// host_test.c — host test for app/src/main/cpp/denoise/streamy_denoise.c.
//
// Compiles the exact shipping DSP file with a mock 480-sample frame callback and
// checks the properties the Kotlin side relies on. No Android, no JNI. Run:
//   ./run.sh            (from this directory)
//
//  1. sample-count conservation: process() accepts every capture rate, mono and
//     stereo, on random block sizes, and rejects bad arguments
//  2. resamplers alone (callback NULL): in-band tones survive the round trip
//     at every rate with the same gain, and an out-of-band tone is rejected
//  3. callback really runs at a non-48 kHz rate: mock attenuation drops broadband
//     noise > 10 dB with the exact expected frame count, and a non-zero callback
//     return aborts process() with -1
//  4. stereo keeps channels independent both in bypass mode and with callback
//     channel routing (0 vs 1)
//  5. latency: an impulse comes out at a fixed lag per rate, independent of block size,
//     equal to the FIFO prime plus the resampler group delay and framing carry.

#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "streamy_denoise.h"

static int failures = 0;
#define CHECK(cond, ...) do { if (!(cond)) { failures++; printf("FAIL: "); printf(__VA_ARGS__); printf("\n"); } } while (0)
#define SECTION(name) do { int f0 = failures; printf("%s", name);
#define ENDSECTION() printf("%s\n", failures == f0 ? "ok" : "FAIL"); } while (0)

#define FRAME 1024                  // AudioCapture's frame size (samples/channel)
static short buf[2 * FRAME];

static double rms(const short *x, long n) {
    double s = 0; for (long i = 0; i < n; i++) s += (double) x[i] * x[i]; return sqrt(s / n);
}

static void sine(short *x, long n, double hz, int rate, double amp) {
    for (long i = 0; i < n; i++) x[i] = (short) lrintf(amp * 32767.0 * sin(2 * M_PI * hz * i / rate));
}

// Run a stream through the session in blocks of `block` FRAMES (per channel). n is
// total shorts. out receives the delayed result (in place is fine when in == out).
static void run(StreamyDenoise *d, const short *in, short *out, long n, int ch, int block,
                StreamyDenoiseFrameFn fn, void *ctx) {
    for (long i = 0; i < n; i += (long) block * ch) {
        int take = (int) ((n - i) < (long) block * ch ? n - i : (long) block * ch);
        if (out != in) memcpy(out + i, in + i, sizeof(short) * take);
        CHECK(streamy_denoise_process(d, out + i, take, fn, ctx) == 0, "process returned error at %ld", i);
    }
}

typedef struct {
    int calls;
    int ch_calls[2];
    int fail_after; // -1 = never fail
    int div;        // attenuation divisor (e.g., 4 = -12 dB)
} MockCtx;

static int mock_attenuate(void *vctx, int channel, short *frame480) {
    MockCtx *m = (MockCtx *) vctx;
    CHECK(channel == 0 || channel == 1, "unexpected channel %d", channel);
    if (m->fail_after >= 0 && m->calls >= m->fail_after) return -1;
    m->calls++;
    if (channel >= 0 && channel < 2) m->ch_calls[channel]++;
    if (m->div > 1) {
        for (int i = 0; i < 480; i++) frame480[i] = (short) (frame480[i] / m->div);
    }
    return 0;
}

static int mock_mute_ch1(void *vctx, int channel, short *frame480) {
    MockCtx *m = (MockCtx *) vctx;
    m->calls++;
    if (channel >= 0 && channel < 2) m->ch_calls[channel]++;
    if (channel == 1) memset(frame480, 0, sizeof(short) * 480);
    return 0;
}

static const int rates[] = {48000, 44100, 22050, 16000};

int main(void) {
    // ---- 1. sample-count conservation on random block sizes ----
    SECTION("1. count conservation + argument checks: ");
    srand(7);
    for (size_t r = 0; r < sizeof(rates) / sizeof(rates[0]); r++) {
        for (int ch = 1; ch <= 2; ch++) {
            StreamyDenoise *d = streamy_denoise_create(rates[r], ch, FRAME);
            CHECK(d != NULL, "create(%d, %d) failed", rates[r], ch);
            if (!d) continue;
            for (int i = 0; i < 20000; i++) {
                int frames = 1 + rand() % FRAME;       // per-channel count
                for (int k = 0; k < frames * ch; k++) buf[k] = (short) (rand() % 65536 - 32768);
                int rc = streamy_denoise_process(d, buf, frames * ch, NULL, NULL);
                CHECK(rc == 0, "process(%d Hz, %d ch, %d frames) -> %d", rates[r], ch, frames, rc);
            }
            CHECK(streamy_denoise_process(d, buf, 0, NULL, NULL) == -1, "n=0 must be rejected");
            CHECK(streamy_denoise_process(d, buf, (FRAME + 1) * ch, NULL, NULL) == -1, "oversized block must be rejected");
            CHECK(streamy_denoise_process(NULL, buf, ch, NULL, NULL) == -1, "NULL session must be rejected");
            CHECK(streamy_denoise_process(d, NULL, ch, NULL, NULL) == -1, "NULL pcm must be rejected");
            streamy_denoise_destroy(d);
        }
    }
    ENDSECTION();

    // ---- 2. resamplers alone ----
    SECTION("2. resampler response (callback NULL): ");
    {
        double ref[3] = {0, 0, 0};
        double hz[3] = {100.0, 1000.0, 7000.0};
        for (size_t r = 0; r < sizeof(rates) / sizeof(rates[0]); r++) {
            int rate = rates[r];
            long n = (long) rate * 5 / 4;
            short *in = malloc(sizeof(short) * n), *out = malloc(sizeof(short) * n);
            double g[3];
            for (int f = 0; f < 3; f++) {
                StreamyDenoise *d = streamy_denoise_create(rate, 1, FRAME);
                memset(in, 0, sizeof(short) * n);
                sine(in + rate / 4, n - rate / 4, hz[f], rate, 0.5);
                run(d, in, out, n, 1, FRAME, NULL, NULL);
                g[f] = rms(out + n - rate / 2, rate / 2) / rms(in + n - rate / 2, rate / 2);
                streamy_denoise_destroy(d);
                if (rate == 48000) ref[f] = g[f];
            }
            CHECK(fabs(ref[0] - 1.0) < 0.01, "48 kHz passthrough gain %.4f != 1", ref[0]);
            const double tol[3] = {0.3, 0.3, 1.5};
            for (int f = 0; f < 3; f++) {
                double tilt = 20 * log10(g[f] / ref[f]);
                CHECK(fabs(tilt) < tol[f], "%d Hz: %5.0f Hz tone gain %.4f vs reference %.4f (%+.2f dB)",
                      rate, hz[f], g[f], ref[f], tilt);
            }
            printf("\n   %5d Hz: gain 100 Hz %.4f, 1 kHz %.4f, 7 kHz %.4f", rate, g[0], g[1], g[2]);
            free(in); free(out);
        }
        for (size_t r = 1; r < sizeof(rates) / sizeof(rates[0]); r++) {
            int rate = rates[r]; long n = (long) rate * 5 / 4;
            short *in = malloc(sizeof(short) * n), *out = malloc(sizeof(short) * n);
            memset(in, 0, sizeof(short) * n);
            sine(in + rate / 4, n - rate / 4, 0.995 * rate / 2, rate, 0.5);
            StreamyDenoise *d = streamy_denoise_create(rate, 1, FRAME);
            run(d, in, out, n, 1, FRAME, NULL, NULL);
            double stop = 20 * log10(rms(out + n - rate / 2, rate / 2) / rms(in + n - rate / 2, rate / 2));
            CHECK(stop < -30.0, "%d Hz: tone at 0.995 Nyquist only %.1f dB down", rate, stop);
            printf("\n   %5d Hz: tone at 0.995 Nyquist %.1f dB", rate, stop);
            streamy_denoise_destroy(d);
            free(in); free(out);
        }
        printf(" ");
    }
    ENDSECTION();

    // ---- 3. active callback at 44.1 kHz + error propagation ----
    SECTION("3. frame callback at 44.1 kHz (mock attenuation + error): ");
    {
        int rate = 44100; long n = (long) rate;
        short *in = malloc(sizeof(short) * n), *out = malloc(sizeof(short) * n);
        srand(3);
        for (long i = 0; i < n; i++) in[i] = (short) (rand() % 65536 - 32768);
        MockCtx m = {0, {0, 0}, -1, 4};
        StreamyDenoise *d = streamy_denoise_create(rate, 1, FRAME);
        run(d, in, out, n, 1, FRAME, mock_attenuate, &m);
        double drop = 20 * log10(rms(in + rate / 2, rate / 2) / rms(out + rate / 2, rate / 2));
        CHECK(drop > 10.0, "attenuated noise dropped only %.1f dB", drop);
        // 1 s at 44.1 kHz -> 48000 samples at 48 kHz (resampler emits immediately from zero-padded history) -> 100 frames of 480.
        int expected_frames = 100;
        CHECK(m.calls == expected_frames, "expected %d callback invocations, got %d", expected_frames, m.calls);
        CHECK(m.ch_calls[0] == expected_frames && m.ch_calls[1] == 0,
              "mono channel routing wrong: ch0=%d ch1=%d", m.ch_calls[0], m.ch_calls[1]);
        printf("%.1f dB, %d frames: ", drop, m.calls);
        streamy_denoise_destroy(d);

        // Callback returning non-zero must abort process() with -1.
        d = streamy_denoise_create(48000, 1, FRAME);
        MockCtx fail_m = {0, {0, 0}, 0, 1};
        short tmp[FRAME];
        memset(tmp, 0, sizeof(tmp));
        CHECK(streamy_denoise_process(d, tmp, FRAME, mock_attenuate, &fail_m) == -1,
              "non-zero callback return must fail process()");
        streamy_denoise_destroy(d);
        free(in); free(out);
    }
    ENDSECTION();

    // ---- 4. stereo keeps channels independent ----
    SECTION("4. stereo isolation (bypass + callback routing): ");
    {
        const int rate = 48000, frames = rate;
        short *pcm = calloc((size_t) frames * 2, sizeof(short));
        StreamyDenoise *d = streamy_denoise_create(rate, 2, FRAME);
        for (int i = 0; i < frames; i++) pcm[2 * i] = (short) lrintf(0.4 * 32767 * sin(2 * M_PI * 200.0 * i / rate));
        run(d, pcm, pcm, (long) frames * 2, 2, FRAME, NULL, NULL);
        double er = 0, el = 0;
        for (int i = 0; i < frames; i++) { er += (double) pcm[2 * i + 1] * pcm[2 * i + 1]; el += (double) pcm[2 * i] * pcm[2 * i]; }
        CHECK(sqrt(er / frames) < 1.0, "right channel picked up %.1f rms from the left", sqrt(er / frames));
        CHECK(sqrt(el / frames) > 100.0, "left channel vanished");
        streamy_denoise_destroy(d);

        // With callback: mute channel 1 only; channel 0 must remain intact.
        for (int i = 0; i < frames; i++) {
            short v = (short) lrintf(0.4 * 32767 * sin(2 * M_PI * 200.0 * i / rate));
            pcm[2 * i] = v;
            pcm[2 * i + 1] = v;
        }
        MockCtx m = {0, {0, 0}, -1, 1};
        d = streamy_denoise_create(rate, 2, FRAME);
        run(d, pcm, pcm, (long) frames * 2, 2, FRAME, mock_mute_ch1, &m);
        er = 0; el = 0;
        for (int i = 0; i < frames; i++) { er += (double) pcm[2 * i + 1] * pcm[2 * i + 1]; el += (double) pcm[2 * i] * pcm[2 * i]; }
        CHECK(sqrt(er / frames) < 1.0, "muted right channel had %.1f rms", sqrt(er / frames));
        CHECK(sqrt(el / frames) > 100.0, "unmuted left channel vanished");
        CHECK(m.ch_calls[0] == 100 && m.ch_calls[1] == 100,
              "stereo channel call counts wrong: ch0=%d ch1=%d", m.ch_calls[0], m.ch_calls[1]);
        printf("ch0=%d ch1=%d, left rms %.0f, right rms %.2f: ",
               m.ch_calls[0], m.ch_calls[1], sqrt(el / frames), sqrt(er / frames));
        streamy_denoise_destroy(d);
        free(pcm);
    }
    ENDSECTION();

    // ---- 5. latency is fixed per rate and independent of block size ----
    SECTION("5. impulse latency (callback NULL): ");
    {
        const long expected[] = {482, 534, 291, 225};      // in-rate samples at 48k/44.1k/22.05k/16k
        const int blocks[] = {1, 257, FRAME};
        for (size_t r = 0; r < sizeof(rates) / sizeof(rates[0]); r++) {
            int rate = rates[r];
            long n = 4 * FRAME;                            // samples: past the lag at every rate
            long at = FRAME;                               // impulse position, in samples
            for (size_t b = 0; b < sizeof(blocks) / sizeof(blocks[0]); b++) {
                int block = blocks[b];
                short *in = calloc((size_t) n, sizeof(short)), *out = malloc(sizeof(short) * n);
                in[at] = 20000;
                StreamyDenoise *d = streamy_denoise_create(rate, 1, FRAME);
                run(d, in, out, n, 1, block, NULL, NULL);
                long arg = 0; int best = 0;
                for (long i = 0; i < n; i++) if (abs(out[i]) > best) { best = abs(out[i]); arg = i; }
                CHECK(best > 0, "%d Hz, block %d: impulse never came out", rate, block);
                CHECK(arg - at == expected[r], "%d Hz, block %d: impulse lag %ld, expected %ld",
                      rate, block, arg - at, expected[r]);
                streamy_denoise_destroy(d);
                free(in); free(out);
            }
            printf("%d Hz lag %ld: ", rate, expected[r]);
        }
    }
    ENDSECTION();

    // ---- 6. reset clears residual audio and preserves exact impulse latency ----
    SECTION("6. reset clears state and preserves latency: ");
    {
        const long expected[] = {482, 534, 291, 225};
        for (size_t r = 0; r < sizeof(rates) / sizeof(rates[0]); r++) {
            int rate = rates[r];
            long n = 4 * FRAME;
            long at = FRAME;
            short *dirty = malloc(sizeof(short) * FRAME);
            short *in = calloc((size_t) n, sizeof(short));
            short *out = malloc(sizeof(short) * n);
            for (int i = 0; i < FRAME; i++) dirty[i] = 16000;
            StreamyDenoise *d = streamy_denoise_create(rate, 1, FRAME);
            // Push a non-480-aligned burst of loud samples to populate hist, acc, and fifo.
            CHECK(streamy_denoise_process(d, dirty, 731, NULL, NULL) == 0, "dirty push failed");
            streamy_denoise_reset(d);
            // Silence after reset must emit pure silence (no leaked residual audio).
            memset(in, 0, sizeof(short) * n);
            run(d, in, out, n, 1, FRAME, NULL, NULL);
            double leak = rms(out, n);
            CHECK(leak == 0.0, "%d Hz: residual audio after reset (rms %.2f)", rate, leak);
            // Impulse after a second reset must land at the exact same lag.
            streamy_denoise_reset(d);
            memset(in, 0, sizeof(short) * n);
            in[at] = 20000;
            run(d, in, out, n, 1, FRAME, NULL, NULL);
            long arg = 0; int best = 0;
            for (long i = 0; i < n; i++) if (abs(out[i]) > best) { best = abs(out[i]); arg = i; }
            CHECK(best > 0, "%d Hz: post-reset impulse never came out", rate);
            CHECK(arg - at == expected[r], "%d Hz: post-reset lag %ld, expected %ld",
                  rate, arg - at, expected[r]);
            streamy_denoise_destroy(d);
            free(dirty); free(in); free(out);
            printf("%d Hz ok: ", rate);
        }
        streamy_denoise_reset(NULL);
    }
    ENDSECTION();

    printf(failures ? "\n%d CHECK(s) FAILED\n" : "\nall checks passed\n", failures);
    return failures ? 1 : 0;
}
