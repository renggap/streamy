// host_test.c — host test for app/src/main/cpp/denoise/streamy_denoise.c.
//
// Compiles the exact shipping DSP file against the vendored RNNoise sources and
// checks the properties the Kotlin side relies on. No Android, no JNI. Run:
//   ./run.sh            (from this directory)
//
//  1. sample-count conservation: process() accepts every capture rate, mono and
//     stereo, on random block sizes, and rejects bad arguments
//  2. resamplers alone (network bypassed): in-band tones survive the round trip
//     at every rate with the same gain, and an out-of-band tone is rejected
//  3. the network really runs at a non-48 kHz rate: broadband noise drops > 10 dB.
//     Floats must be at int16 scale, not normalised — normalised input is ~90 dB
//     under RNNoise's silence gate and comes back untouched, the "enabled but does
//     nothing" failure mode.
//  4. stereo keeps channels independent
//  5. latency: an impulse comes out at a fixed lag per rate, independent of block size,
//     equal to the FIFO prime plus the pipeline's content delay. Pins both: a prime that
//     over-counts shows up as extra silence, one that under-counts as an earlier impulse
//     (and section 1 under ASan catches the underflow).
//
// Synthetic signals only. RNNoise deletes steady tones, so with the network on it
// makes no sense to ask a sine to survive; real-speech SNR needs licensed audio.

#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "streamy_denoise.h"

static int failures = 0;
#define CHECK(cond, ...) do { if (!(cond)) { failures++; printf("FAIL: "); printf(__VA_ARGS__); printf("\n"); } } while (0)
#define SECTION(name) do { int f0 = failures;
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
static void run(StreamyDenoise *d, const short *in, short *out, long n, int ch, int block) {
    for (long i = 0; i < n; i += (long) block * ch) {
        int take = (int) ((n - i) < (long) block * ch ? n - i : (long) block * ch);
        if (out != in) memcpy(out + i, in + i, sizeof(short) * take);
        CHECK(streamy_denoise_process(d, out + i, take) == 0, "process returned error at %ld", i);
    }
}

static const int rates[] = {48000, 44100, 22050, 16000};

int main(void) {
    // ---- 1. sample-count conservation on random block sizes ----
    // Random content, network bypassed: this section is about counts and bounds, which the
    // framing + resamplers + FIFO own. (The network never changes a sample count.)
    SECTION("1. count conservation + argument checks: ");
    srand(7);
    for (size_t r = 0; r < sizeof(rates) / sizeof(rates[0]); r++) {
        for (int ch = 1; ch <= 2; ch++) {
            StreamyDenoise *d = streamy_denoise_create(rates[r], ch, FRAME, 1);
            CHECK(d != NULL, "create(%d, %d) failed", rates[r], ch);
            if (!d) continue;
            for (int i = 0; i < 20000; i++) {
                int frames = 1 + rand() % FRAME;       // per-channel count
                for (int k = 0; k < frames * ch; k++) buf[k] = (short) (rand() % 65536 - 32768);
                int rc = streamy_denoise_process(d, buf, frames * ch);
                CHECK(rc == 0, "process(%d Hz, %d ch, %d frames) -> %d", rates[r], ch, frames, rc);
            }
            CHECK(streamy_denoise_process(d, buf, 0) == -1, "n=0 must be rejected");
            CHECK(streamy_denoise_process(d, buf, (FRAME + 1) * ch) == -1, "oversized block must be rejected");
            streamy_denoise_destroy(d);
        }
    }
    ENDSECTION();

    // ---- 2. resamplers alone ----
    // 1 s of tone after 0.25 s of silence; measure the last 0.5 s (past warm-up and the
    // FIFO's latency prime). Reference gain is the 48 kHz passthrough's.
    SECTION("2. resampler response (network bypassed): ");
    {
        double ref[3] = {0, 0, 0};
        double hz[3] = {100.0, 1000.0, 7000.0};
        for (size_t r = 0; r < sizeof(rates) / sizeof(rates[0]); r++) {
            int rate = rates[r];
            long n = (long) rate * 5 / 4;
            short *in = malloc(sizeof(short) * n), *out = malloc(sizeof(short) * n);
            double g[3];
            for (int f = 0; f < 3; f++) {
                StreamyDenoise *d = streamy_denoise_create(rate, 1, FRAME, 1);
                memset(in, 0, sizeof(short) * n);
                sine(in + rate / 4, n - rate / 4, hz[f], rate, 0.5);
                run(d, in, out, n, 1, FRAME);
                g[f] = rms(out + n - rate / 2, rate / 2) / rms(in + n - rate / 2, rate / 2);
                streamy_denoise_destroy(d);
                if (rate == 48000) ref[f] = g[f];
            }
            CHECK(fabs(ref[0] - 1.0) < 0.01, "48 kHz passthrough gain %.4f != 1", ref[0]);
            // Measured at 96 taps: within 0.1 dB to 1 kHz, within 1.2 dB at 7 kHz on the
            // narrowest rate (16 kHz, where 7 kHz is 0.875 of Nyquist, inside the roll-off).
            const double tol[3] = {0.3, 0.3, 1.5};
            for (int f = 0; f < 3; f++) {
                double tilt = 20 * log10(g[f] / ref[f]);
                CHECK(fabs(tilt) < tol[f], "%d Hz: %5.0f Hz tone gain %.4f vs reference %.4f (%+.2f dB)",
                      rate, hz[f], g[f], ref[f], tilt);
            }
            printf("   %5d Hz: gain 100 Hz %.4f, 1 kHz %.4f, 7 kHz %.4f\n", rate, g[0], g[1], g[2]);
            free(in); free(out);
        }
        // Stopband: the cutoff is 0.965 of Nyquist, so just under Nyquist is past the
        // roll-off at every rate (measured: -35 dB or better). A tone there must not come
        // back: on the way up it would be an image, on the way down an alias.
        for (size_t r = 1; r < sizeof(rates) / sizeof(rates[0]); r++) {
            int rate = rates[r]; long n = (long) rate * 5 / 4;
            short *in = malloc(sizeof(short) * n), *out = malloc(sizeof(short) * n);
            memset(in, 0, sizeof(short) * n);
            sine(in + rate / 4, n - rate / 4, 0.995 * rate / 2, rate, 0.5);
            StreamyDenoise *d = streamy_denoise_create(rate, 1, FRAME, 1);
            run(d, in, out, n, 1, FRAME);
            double stop = 20 * log10(rms(out + n - rate / 2, rate / 2) / rms(in + n - rate / 2, rate / 2));
            CHECK(stop < -30.0, "%d Hz: tone at 0.995 Nyquist only %.1f dB down", rate, stop);
            printf("   %5d Hz: tone at 0.995 Nyquist %.1f dB\n", rate, stop);
            streamy_denoise_destroy(d);
            free(in); free(out);
        }
    }
    ENDSECTION();

    // ---- 3. network really runs at a non-48 kHz rate ----
    SECTION("3. network engaged at 44.1 kHz (noise dropped): ");
    {
        int rate = 44100; long n = (long) rate;
        short *in = malloc(sizeof(short) * n), *out = malloc(sizeof(short) * n);
        srand(3);
        for (long i = 0; i < n; i++) in[i] = (short) (rand() % 65536 - 32768);
        StreamyDenoise *d = streamy_denoise_create(rate, 1, FRAME, 0);
        run(d, in, out, n, 1, FRAME);
        double drop = 20 * log10(rms(in + rate / 2, rate / 2) / rms(out + rate / 2, rate / 2));
        CHECK(drop > 10.0, "white noise dropped only %.1f dB", drop);
        printf("%.1f dB\n", drop);
        streamy_denoise_destroy(d);
        free(in); free(out);
    }
    ENDSECTION();

    // ---- 4. stereo keeps channels independent ----
    SECTION("4. stereo isolation: ");
    {
        const int rate = 48000, frames = rate;
        short *pcm = calloc((size_t) frames * 2, sizeof(short));
        StreamyDenoise *d = streamy_denoise_create(rate, 2, FRAME, 1);   // bypass: keep the tone intact
        for (int i = 0; i < frames; i++) pcm[2 * i] = (short) lrintf(0.4 * 32767 * sin(2 * M_PI * 200.0 * i / rate));
        run(d, pcm, pcm, (long) frames * 2, 2, FRAME);
        double er = 0, el = 0;
        for (int i = 0; i < frames; i++) { er += (double) pcm[2 * i + 1] * pcm[2 * i + 1]; el += (double) pcm[2 * i] * pcm[2 * i]; }
        CHECK(sqrt(er / frames) < 1.0, "right channel picked up %.1f rms from the left", sqrt(er / frames));
        CHECK(sqrt(el / frames) > 100.0, "left channel vanished");
        printf("left rms %.0f, right rms %.2f: ", sqrt(el / frames), sqrt(er / frames));
        streamy_denoise_destroy(d);
        free(pcm);
    }
    ENDSECTION();

    // ---- 5. latency is fixed per rate and independent of block size ----
    // Network bypassed, so the lag is prime + resampler group delay + framing carry; the
    // network adds exactly its two frames (20 ms) on top, see the table in
    // cpp/denoise/streamy_denoise.c. Values measured with the 481*rate/48000+1 prime.
    SECTION("5. impulse latency (network bypassed): ");
    {
        const long expected[] = {482, 534, 291, 225};      // in-rate samples at 48k/44.1k/22.05k/16k
        const int blocks[] = {1, 257, FRAME};
        for (size_t r = 0; r < sizeof(rates) / sizeof(rates); r++) {
            int rate = rates[r];
            long n = 4 * FRAME;                            // samples: past the lag at every rate
            long at = FRAME;                               // impulse position, in samples
            for (size_t b = 0; b < sizeof(blocks) / sizeof(blocks[0]); b++) {
                int block = blocks[b];
                short *in = calloc((size_t) n, sizeof(short)), *out = malloc(sizeof(short) * n);
                in[at] = 20000;
                StreamyDenoise *d = streamy_denoise_create(rate, 1, FRAME, 1);
                run(d, in, out, n, 1, block);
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

    printf(failures ? "\n%d CHECK(s) FAILED\n" : "\nall checks passed\n", failures);
    return failures ? 1 : 0;
}
