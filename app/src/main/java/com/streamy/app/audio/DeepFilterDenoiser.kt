package com.streamy.app.audio

import android.content.Context
import com.kaleyra.noise_filter.DefaultDeepFilterModelLoader
import com.kaleyra.noise_filter.dispatcher.DispatcherProvider
import com.kaleyra.noise_filter.model_loader.DeepFilterModelLoader
import com.rikorose.deepfilternet.NativeDeepFilterNet
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * DeepFilterNet3 (low-latency) noise suppression for one capture session, in place on the
 * capture buffer. Backed by `io.github.kaleyravideo:android-deepfilternet` (`libdf.so`,
 * Apache-2.0, notice in res/raw) through Streamy's C rate bridge
 * (`cpp/denoise/streamy_denoise.c`), which resamples each channel to DeepFilterNet's fixed
 * 48 kHz / 480-sample (10 ms) mono int16 frames and back, so every profile rate and
 * mono/stereo work.
 *
 * Uses [SyncDispatchers] (`Dispatchers.Unconfined`) with a preloaded model byte array so
 * [NativeDeepFilterNet]'s constructor finishes native initialization synchronously on the
 * caller's thread before returning, avoiding its async `nativePointer` visibility race.
 *
 * Everything happens on the audio thread after construction: [process] per frame and
 * [close] when the capture loop exits. The @Synchronized methods guard against any future
 * cross-thread close; they are uncontended, so they cost nothing.
 */
class DeepFilterDenoiser(
    context: Context,
    sampleRateHz: Int,
    channels: Int,
    maxSamplesPerChannel: Int,
    strength: DenoiseStrength = DenoiseStrength.BALANCED,
) : AutoCloseable {
    private val engines = mutableListOf<NativeDeepFilterNet>()
    private var ptr: Long = 0L
    private val frameBuf: ByteBuffer =
        ByteBuffer.allocateDirect(FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN)

    @Volatile private var closed = false

    init {
        require(channels == 1 || channels == 2) { "unsupported channels $channels" }
        val appContext = context.applicationContext
        try {
            val modelBytes = runBlocking {
                DefaultDeepFilterModelLoader(SyncDispatchers).load(appContext)
            } ?: error("DeepFilterNet model unavailable")
            val loader = PreloadedModelLoader(modelBytes)
            repeat(channels) {
                val df = NativeDeepFilterNet(
                    context = appContext,
                    attenuationLimit = strength.attenuationLimitDb,
                    dispatchers = SyncDispatchers,
                    modelLoader = loader,
                )
                engines.add(df)
                // Also proves synchronous init succeeded: NativeDeepFilterNet returns -1L
                // when nativePointer is still null.
                val len = df.frameLength
                check(len == FRAME_BYTES.toLong()) {
                    "DeepFilterNet frameLength $len != $FRAME_BYTES (init failed?)"
                }
            }
            ptr = nativeCreate(sampleRateHz, channels, maxSamplesPerChannel)
            check(ptr != 0L) { "deepfilter bridge init failed (rate $sampleRateHz, $channels ch)" }
        } catch (t: Throwable) {
            if (ptr != 0L) {
                nativeDestroy(ptr)
                ptr = 0L
            }
            engines.forEach { df -> runCatching { df.release() } }
            engines.clear()
            throw t
        }
    }

    /** In place on [pcm] (interleaved, `n` samples). Throws if the native side refuses: a
     *  partially processed frame would be a worse failure than a stopped capture. */
    @Synchronized fun process(pcm: ShortArray, n: Int) {
        check(!closed) { "process after close" }
        check(nativeProcess(ptr, pcm, n, frameBuf) == 0) { "deepfilter process failed" }
    }

    /** Invoked from JNI (`denoise_jni.cpp`) for each complete 480-sample 48 kHz frame.
     *  Returns 0 on success, -1 on error. */
    @Suppress("unused")
    private fun onFrame48(channel: Int): Int {
        if (channel < 0 || channel >= engines.size) return -1
        frameBuf.rewind()
        val lsnr = engines[channel].processFrame(frameBuf)
        return if (isDeepFilterFrameOk(lsnr)) 0 else -1
    }

    /** Update DeepFilterNet's attenuation limit live (safe between frames on the audio thread). */
    @Synchronized fun setStrength(strength: DenoiseStrength) {
        if (closed) return
        engines.forEach { it.setAttenuationLimit(strength.attenuationLimitDb) }
    }

    /** Reset rate-bridge histories and FIFO prime (used on live OFF->ON transitions). */
    @Synchronized fun reset() {
        if (closed || ptr == 0L) return
        nativeReset(ptr)
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        if (ptr != 0L) {
            nativeDestroy(ptr)
            ptr = 0L
        }
        engines.forEach { df -> runCatching { df.release() } }
        engines.clear()
    }

    private external fun nativeCreate(sampleRate: Int, channels: Int, frameSamples: Int): Long
    private external fun nativeProcess(ptr: Long, pcm: ShortArray, n: Int, frameBuf: ByteBuffer): Int
    private external fun nativeReset(ptr: Long)
    private external fun nativeDestroy(ptr: Long)

    private class PreloadedModelLoader(private val bytes: ByteArray) : DeepFilterModelLoader {
        override suspend fun load(context: Context): ByteArray = bytes
    }

    private object SyncDispatchers : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val mainImmediate: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
        override val default: CoroutineDispatcher = Dispatchers.Unconfined
    }

    companion object {
        const val FRAME_SAMPLES = 480
        const val FRAME_BYTES = FRAME_SAMPLES * 2

        init { System.loadLibrary("streamy_denoise") }
    }
}

/** `libDF/src/android.rs` returns LSNR in [-15, 35] dB on success and negative error
 *  codes -20..-70 on failure (-1 when nativePointer is null, -10 on null ptr).
 *  Top-level so JVM unit tests can call it without triggering `System.loadLibrary`. */
internal const val DEEPFILTER_ERROR_LSNR_THRESHOLD = -19.5f

internal fun isDeepFilterFrameOk(lsnr: Float): Boolean =
    !lsnr.isNaN() && lsnr > DEEPFILTER_ERROR_LSNR_THRESHOLD
