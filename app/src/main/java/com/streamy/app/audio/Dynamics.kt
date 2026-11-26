package com.streamy.app.audio

import android.content.Context
import android.media.AudioManager
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** Mic capture source. Persisted by name in `streamy_mic` prefs; parsed with [parse]. */
enum class AudioCaptureSource {
    /** Clean speech: Android's CDD requires AGC and noise reduction OFF by default for it. App default. */
    VOICE_RECOGNITION,
    /** Generic mic; OEM processing varies. */
    MIC,
    /** Raw input where the device supports it (may be quiet); falls back to [MIC] otherwise. */
    UNPROCESSED,
    /** Call-voice source with echo cancelling / AGC / NS. Pre-1.15 default; kept selectable. */
    VOICE_COMMUNICATION;

    companion object {
        /** Parse a stored value; null/blank/unrecognized → [VOICE_RECOGNITION] (the default). */
        fun parse(s: String?): AudioCaptureSource =
            runCatching { valueOf(s.orEmpty().trim().uppercase()) }.getOrDefault(VOICE_RECOGNITION)

        /** [UNPROCESSED] is only honoured when the device reports
         *  `AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED`; otherwise it degrades to [MIC]. */
        fun resolve(s: AudioCaptureSource, unprocessedSupported: Boolean): AudioCaptureSource =
            if (s == UNPROCESSED && !unprocessedSupported) MIC else s

        /** [resolve] against the device. Both services go through here so neither can hand an
         *  unsupported source to AudioRecord, which would silently open some other source. */
        fun resolveFor(context: Context, s: AudioCaptureSource): AudioCaptureSource {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            return resolve(s, am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true")
        }
    }
}

/** Capture processing preset (Settings → Input). */
enum class ProcessingPreset {
    /** High-pass 80 Hz → compressor 3:1 → limiter −1.5 dBFS. Default. */
    SPEECH,
    /** No tone shaping (no high-pass, no compressor). The limiter still runs as the safety net. */
    RAW;

    companion object {
        fun parse(s: String?): ProcessingPreset =
            runCatching { valueOf(s.orEmpty().trim().uppercase()) }.getOrDefault(SPEECH)
    }
}

/** One-pole smoother with separate attack / release coefficients. */
private class EnvelopeFollower(sampleRateHz: Int, attackMs: Float, releaseMs: Float) {
    private val aAtt = coef(attackMs, sampleRateHz)
    private val aRel = coef(releaseMs, sampleRateHz)
    private var env = 0.0   // smoothed value, linear amplitude >= 0

    /** Move [env] one sample toward [target]: attack coefficient when rising, release when falling. */
    fun next(target: Double): Double {
        val a = if (target > env) aAtt else aRel
        env = a * env + (1.0 - a) * target
        return env
    }

    fun reset() { env = 0.0 }

    private fun coef(ms: Float, sr: Int): Double {
        val tau = ms / 1000.0 * sr
        return if (tau <= 0.0) 0.0 else exp(-1.0 / tau)
    }
}

/** Peak detector: follows a rise instantly, decays with one release coefficient. */
private class PeakDetector(sampleRateHz: Int, releaseMs: Float) {
    private val aRel = exp(-1.0 / (releaseMs / 1000.0 * sampleRateHz))
    private var peak = 0.0

    fun next(x: Double): Double {
        peak = if (x > peak) x else aRel * peak
        return peak
    }

    fun reset() { peak = 0.0 }
}

private const val FULL_SCALE = 32768.0

/** Round-to-nearest on the way back to 16-bit. toInt() truncates, which turned a near-unity
 *  pass (x * 0.9999999) into x-1 and broke bit-exact transparency. */
internal fun clampShort(x: Double): Short = Math.round(x).toInt().coerceIn(-32768, 32767).toShort()

/**
 * Broadcast peak limiter. Gain reduction follows a smoothed peak envelope, so a sine that would
 * hard-clip into a square wave is instead held under the ceiling with its shape intact.
 *
 * No look-ahead: the first few ms of a very fast attack can still cross the ceiling, so the
 * final sample is clamped to the short range. That clamp is the safety net, not the mechanism.
 * Stereo: one gain per frame (linked), so the image doesn't shift.
 *
 * ponytail: no look-ahead delay line (it would add latency). Add a 5 ms one if on-air
 *  transients still read as clipped.
 */
class Limiter(
    val ceilingDb: Float = DEFAULT_CEILING_DB,
    attackMs: Float = 5f,
    releaseMs: Float = 60f,
    sampleRateHz: Int,
    private val channels: Int = 1,
) {
    private val ceiling = 10.0.pow((ceilingDb + RIPPLE_HEADROOM_DB) / 20.0)
    // Fast detector, slower gain. The follower treats a RISING value as attack and a FALLING
    // one as release, so it is fed the ATTENUATION (1/gain): it rises on a loud hit (duck
    // quickly) and falls afterwards (recover slowly). Feeding the gain itself would swap the
    // two time constants: slow to duck, instant to recover.
    private val detector = PeakDetector(sampleRateHz, releaseMs)
    private val attenuationFollower = EnvelopeFollower(sampleRateHz, attackMs, releaseMs)
    private var attenuation = 1.0

    /** Latched once reduction exceeded [CLIP_REPORT_DB] since the last [reset]. */
    @Volatile var clipped: Boolean = false
        private set

    /** Clear the CLIP lamp and the detector (start of a session). */
    fun reset() { detector.reset(); attenuationFollower.reset(); attenuation = 1.0; clipped = false }

    /** In place. Returns true when the limiter reduced gain anywhere in this buffer. */
    fun process(buf: ShortArray, n: Int): Boolean {
        var engaged = false
        var i = 0
        while (i < n) {
            val f0 = buf[i].toInt()
            val stereo = channels == 2 && i + 1 < n
            val f1 = if (stereo) buf[i + 1].toInt() else f0
            val env = detector.next(max(abs(f0), abs(f1)) / FULL_SCALE)
            // Attenuation needed to hold the detected peak at the ceiling; the follower approaches
            // it with attack/release timing.
            attenuation = attenuationFollower.next(if (env > ceiling) env / ceiling else 1.0)
            // A release only approaches 1.0 asymptotically (1 + ~2e-4 after 0.5 s). Within 0.001 dB
            // of unity the limiter is out of the circuit again: snap so the passthrough is exact,
            // not merely transparent-sounding.
            if (attenuation < 1.0001) attenuation = 1.0
            if (attenuation > 1.0) {
                engaged = true
                val g = 1.0 / attenuation
                if (20.0 * log10(attenuation) > CLIP_REPORT_DB) clipped = true
                buf[i] = clampShort(f0 * g)
                if (stereo) buf[i + 1] = clampShort(f1 * g)
            }
            i += channels
        }
        return engaged
    }

    companion object {
        const val DEFAULT_CEILING_DB = -1.5f
        /** Reduction (dB) above which the UI lights the CLIP lamp: a loud transient, not gentle levelling. */
        const val CLIP_REPORT_DB = 6.0
        /** Aim this far under the ceiling so release ripple cannot cross it. */
        const val RIPPLE_HEADROOM_DB = -0.5
    }
}

/**
 * 2nd-order Butterworth high-pass (RBJ cookbook biquad), corner 80 Hz: cuts rumble and handling
 * noise while the speech band (150 Hz+) passes within ~0.5 dB.
 *
 * ponytail: one state pair, so mono only (the only live capture mode worth processing; stereo
 *  captures would need a second state pair per channel).
 */
class HighPass(sampleRateHz: Int, cornerHz: Double = CORNER_HZ) {
    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double
    // Direct form II transposed state.
    private var z1 = 0.0
    private var z2 = 0.0

    init {
        val w0 = 2.0 * PI * cornerHz / sampleRateHz
        val c = cos(w0)
        val alpha = sin(w0) / (2.0 * BUTTERWORTH_Q)
        val a0 = 1.0 + alpha
        b0 = ((1.0 + c) / 2.0) / a0
        b1 = -(1.0 + c) / a0
        b2 = ((1.0 + c) / 2.0) / a0
        a1 = (-2.0 * c) / a0
        a2 = (1.0 - alpha) / a0
    }

    /** In place, mono. */
    fun process(buf: ShortArray, n: Int) {
        for (i in 0 until n) {
            val x = buf[i].toInt() / FULL_SCALE
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            buf[i] = clampShort(y * FULL_SCALE)
        }
    }

    companion object { const val CORNER_HZ = 80.0 }
}

/** Butterworth Q for a 2nd-order section (1/sqrt(2), written out because const vals cannot call functions). */
private const val BUTTERWORTH_Q = 0.7071067811865476

/**
 * Feed-forward peak compressor with a 6 dB soft knee: the gain computer works in dB (static
 * curve), the gain reduction is then smoothed with a one-pole attack/release. Report's starting
 * points: 3:1, −20 dBFS threshold, 10 ms attack, 150 ms release. Makeup is fixed at +6 dB so a
 * quiet voice is lifted into the working range; the mic gain slider stays the user's control.
 *
 * ponytail: mono, same reason as [HighPass]. No auto-makeup, no programme-dependent release.
 */
class Compressor(
    thresholdDb: Double = -20.0,
    ratio: Double = 3.0,
    attackMs: Float = 10f,
    releaseMs: Float = 150f,
    makeupDb: Double = 6.0,
    sampleRateHz: Int,
) {
    private val threshold = thresholdDb
    private val slope = 1.0 - 1.0 / ratio          // dB of reduction per dB over threshold
    private val halfKnee = KNEE_DB / 2.0
    private val makeup = 10.0.pow(makeupDb / 20.0)
    private val follower = PeakDetector(sampleRateHz, releaseMs)
    // Gain reduction is smoothed as a RISING-on-loud factor (>= 1), so the follower's attack
    // branch is the duck and its release branch is the recovery. Same reasoning as [Limiter].
    private val grFollower = EnvelopeFollower(sampleRateHz, attackMs, releaseMs)

    /** Static curve: gain reduction in dB for an input level in dBFS (soft knee). */
    internal fun reductionDb(levelDb: Double): Double {
        val over = levelDb - threshold
        return when {
            over <= -halfKnee -> 0.0
            over >= halfKnee -> slope * over
            else -> slope * (over + halfKnee) * (over + halfKnee) / (4.0 * halfKnee)
        }
    }

    /** In place, mono. */
    fun process(buf: ShortArray, n: Int) {
        for (i in 0 until n) {
            val env = follower.next(abs(buf[i].toInt()) / FULL_SCALE)
            val reduction = 10.0.pow(reductionDb(20.0 * log10(max(env, 1e-10))) / 20.0)
            buf[i] = clampShort(buf[i] / grFollower.next(reduction) * makeup)
        }
    }

    companion object { const val KNEE_DB = 6.0 }
}

/** The preset → DSP mapping, one instance per capture session. */
class VoiceChain(preset: ProcessingPreset, sampleRateHz: Int, channels: Int = 1) {
    private val hp: HighPass? = if (preset == ProcessingPreset.SPEECH) HighPass(sampleRateHz) else null
    private val comp: Compressor? = if (preset == ProcessingPreset.SPEECH) Compressor(sampleRateHz = sampleRateHz) else null
    private val limiter = Limiter(sampleRateHz = sampleRateHz, channels = channels)

    /** Latched CLIP lamp (limiter reduction > [Limiter.CLIP_REPORT_DB]). */
    val clipped: Boolean get() = limiter.clipped

    /** In place; returns true when the limiter engaged in this buffer. */
    fun process(buf: ShortArray, n: Int): Boolean {
        hp?.process(buf, n)
        comp?.process(buf, n)
        return limiter.process(buf, n)
    }
}
