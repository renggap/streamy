package com.streamy.app.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure DSP helpers for the VU meter: pre-encoder level tap. Codec-agnostic — operates on
 * the raw PCM ShortArray before it reaches [Encoder]; does not touch the MP3/AAC path.
 *
 *  - [rmsDb]: RMS level in dBFS, floored at -90 (silence).
 *  - [decimate]: signed-peak-per-bucket waveform decimation to [-1,1] floats so speech
 *    peaks inside a window are never missed by landing on a zero-crossing.
 */
object LevelTap {
    private const val FLOOR_DB = -90.0f

    fun rmsDb(pcm: ShortArray): Float {
        // Empty input would be 0/0 = NaN, and NaN.roundToInt() throws in the meter's composition.
        if (pcm.isEmpty()) return FLOOR_DB
        var sum = 0.0
        for (s in pcm) { val n = s.toDouble() / 32768.0; sum += n * n }
        val rms = sqrt(sum / pcm.size)
        val db = (20.0 * log10(max(rms, 1e-7))).toFloat()
        return if (db < FLOOR_DB) FLOOR_DB else db
    }

    fun decimate(pcm: ShortArray, points: Int): FloatArray {
        if (points <= 0) return FloatArray(0)
        val out = FloatArray(points)
        if (pcm.isEmpty()) return out
        val n = pcm.size
        for (i in 0 until points) {
            val start = (i * n) / points
            val end = max(((i + 1) * n) / points, start + 1).coerceAtMost(n)
            var peak = 0
            var peakAbs = -1
            for (j in start until end) {
                val v = pcm[j].toInt()
                val a = abs(v)
                if (a > peakAbs) {
                    peakAbs = a
                    peak = v
                }
            }
            out[i] = (peak.toFloat() / 32768.0f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }
}
