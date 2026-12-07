package com.streamy.app.audio

/**
 * RNNoise noise suppression for one capture session, in place on the capture buffer.
 * Backed by the vendored RNNoise v0.2 (cpp/rnnoise, BSD-3-Clause, notice in res/raw) through
 * Streamy's rate bridge (cpp/denoise/streamy_denoise.c), which resamples each channel to
 * RNNoise's fixed 48 kHz and back, so every profile rate works.
 *
 * Cost: about 1 ms per 1024-sample frame on a phone, ~2.5% of one core. Adds ~33 ms latency.
 *
 * Everything happens on the audio thread: [process] per frame and [close] when the capture
 * loop exits. The @Synchronized methods would keep a late frame from racing a close if that
 * ever changed; they are uncontended, so they cost nothing.
 */
class RnnoiseDenoiser(sampleRateHz: Int, channels: Int, maxSamplesPerChannel: Int) : AutoCloseable {
    private val ptr = nativeCreate(sampleRateHz, channels, maxSamplesPerChannel)

    init {
        check(ptr != 0L) { "rnnoise init failed (rate $sampleRateHz, $channels ch)" }
    }

    @Volatile private var closed = false

    /** In place on [pcm] (interleaved, `n` samples). Throws if the native side refuses: a
     *  partially processed frame would be a worse failure than a stopped capture. */
    @Synchronized fun process(pcm: ShortArray, n: Int) {
        check(!closed) { "process after close" }
        check(nativeProcess(ptr, pcm, n) == 0) { "rnnoise process failed" }
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        nativeDestroy(ptr)
    }

    private external fun nativeCreate(sampleRate: Int, channels: Int, frameSamples: Int): Long
    private external fun nativeProcess(ptr: Long, pcm: ShortArray, n: Int): Int
    private external fun nativeDestroy(ptr: Long)

    companion object {
        init { System.loadLibrary("streamy_denoise") }
    }
}
