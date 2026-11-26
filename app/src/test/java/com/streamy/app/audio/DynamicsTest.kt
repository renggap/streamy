package com.streamy.app.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class DynamicsTest {
    private val sr = 44_100

    private fun sine(amp: Double, hz: Double = 220.0, n: Int = sr / 2): ShortArray =
        ShortArray(n) { (amp * 32767.0 * sin(2.0 * PI * hz * it / sr)).toInt().toShort() }

    private fun peak(pcm: ShortArray): Int = pcm.maxOf { abs(it.toInt()) }

    // ---- Limiter ----

    @Test fun clamp_short_rounds_to_nearest() {
        // Truncation turned a near-unity pass (x * 0.9999999) into x-1. Regression pin.
        assertThat(clampShort(512.9999999).toInt()).isEqualTo(513)
        assertThat(clampShort(-512.9999999).toInt()).isEqualTo(-513)
        assertThat(clampShort(513.4).toInt()).isEqualTo(513)
        assertThat(clampShort(40000.0).toInt()).isEqualTo(32767)
        assertThat(clampShort(-40000.0).toInt()).isEqualTo(-32768)
    }

    @Test fun limiter_is_transparent_below_the_ceiling() {
        // -6 dBFS peaks are under a -1.5 dBFS ceiling: the limiter must not touch a sample.
        val inPcm = sine(0.5)
        val out = inPcm.copyOf()
        val lim = Limiter(sampleRateHz = sr)
        val clipped = lim.process(out, out.size)
        assertThat(out).isEqualTo(inPcm)
        assertThat(clipped).isFalse()
    }

    @Test fun limiter_holds_an_overdriven_signal_at_the_ceiling() {
        // +6 dB over full scale (what gain = 2.0 used to hard-clip into a square wave).
        val out = sine(2.0)
        val clipped = Limiter(sampleRateHz = sr).process(out, out.size)
        // Steady-state (skip the first 50 ms of attack) must sit at/below the ceiling.
        val tail = out.copyOfRange(sr / 20, out.size)
        val tailDb = 20 * Math.log10(peak(tail).toDouble() / 32767.0)
        val ceilingDb = Limiter.DEFAULT_CEILING_DB.toDouble()
        // Steady state (skip the first 50 ms of attack) must sit under the nominal ceiling...
        assertThat(tailDb).isAtMost(ceilingDb)
        assertThat(clipped).isTrue()
        // ...and no further under it than the headroom the limiter deliberately aims for.
        assertThat(tailDb).isAtLeast(ceilingDb + Limiter.RIPPLE_HEADROOM_DB - 0.15)
    }

    @Test fun limiter_output_is_a_sine_not_a_square() {
        // Hard clipping turns a sine into a square (flat tops). A limiter keeps the shape:
        // check that the peak region still curves, i.e. the top 1% of samples are not all
        // pinned to the same value.
        val out = sine(2.0)
        Limiter(sampleRateHz = sr).process(out, out.size)
        val tail = out.copyOfRange(sr / 4, out.size)
        val top = tail.sortedDescending().take(tail.size / 100).distinct()
        assertThat(top.size).isGreaterThan(5)
    }

    @Test fun limiter_recovers_after_a_loud_burst() {
        val lim = Limiter(sampleRateHz = sr)
        val loud = sine(2.0, n = sr / 10)
        lim.process(loud, loud.size)
        // Then a quiet signal. A release approaches unity only asymptotically, so the limiter snaps
        // to exactly 1.0 within 0.001 dB (about 0.6 s). After a full second it is out of the
        // circuit: bit-exact passthrough.
        val quiet = sine(0.25, n = sr)
        val expected = quiet.copyOf()
        lim.process(quiet, quiet.size)
        assertThat(quiet.copyOfRange(sr * 3 / 4, sr)).isEqualTo(expected.copyOfRange(sr * 3 / 4, sr))
    }

    @Test fun limiter_silence_stays_silent_and_no_nan() {
        val out = ShortArray(1024)
        assertThat(Limiter(sampleRateHz = sr).process(out, out.size)).isFalse()
        assertThat(out.all { it == 0.toShort() }).isTrue()
    }

    @Test fun limiter_stereo_uses_one_gain_for_both_channels() {
        // Interleaved L,R: a loud left and a silent right must not make the right channel
        // non-zero (which would happen if gains were computed per channel and applied wrongly).
        val n = 4096
        val out = ShortArray(n) { if (it % 2 == 0) 32000.toShort() else 0.toShort() }
        assertThat(Limiter(sampleRateHz = sr, channels = 2).process(out, out.size)).isTrue()
        assertThat(out.filterIndexed { i, _ -> i % 2 == 1 }.all { it == 0.toShort() }).isTrue()
        // The gain follower starts at unity and ducks within its attack time: the tail is reduced.
        val leftTail = out.copyOfRange(n / 2, n).filterIndexed { i, _ -> i % 2 == 0 }
        assertThat(leftTail.all { it < 32000 }).isTrue()
    }

    @Test fun limiter_reset_clears_the_clipped_latch() {
        val lim = Limiter(sampleRateHz = sr)
        val loud = sine(2.0, n = 1024)
        assertThat(lim.process(loud, loud.size)).isTrue()
        lim.reset()
        val quiet = sine(0.1, n = 1024)
        assertThat(lim.process(quiet, quiet.size)).isFalse()
    }

    // ---- High-pass ----

    @Test fun highpass_removes_dc() {
        val hp = HighPass(sampleRateHz = sr)
        val out = ShortArray(sr / 2) { 20000.toShort() }
        hp.process(out, out.size)
        val tail = out.copyOfRange(sr / 4, out.size)
        assertThat(peak(tail)).isLessThan(2000)
    }

    @Test fun highpass_passes_speech_band() {
        val hp = HighPass(sampleRateHz = sr)
        val inPcm = sine(0.5, hz = 300.0)
        val out = inPcm.copyOf()
        hp.process(out, out.size)
        val tail = out.copyOfRange(sr / 10, out.size)
        val inTail = inPcm.copyOfRange(sr / 10, out.size)
        // 300 Hz is ~3.5 octaves above the 80 Hz corner: expect < 1 dB of attenuation.
        val ratio = peak(tail).toDouble() / peak(inTail).toDouble()
        assertThat(ratio).isGreaterThan(0.9)
        assertThat(ratio).isAtMost(1.05)
    }

    @Test fun highpass_60hz_is_down_about_6db_at_any_sample_rate() {
        // 60 Hz is a third of an octave under the 80 Hz corner: a 2nd-order Butterworth is
        // ~-7 dB there. That is the filter's real response, not a bug; assert it at two rates
        // so the coefficient maths is pinned for the 16 kHz ladder entry as well as 44.1 kHz.
        for (rate in listOf(44_100, 16_000)) {
            val hp = HighPass(sampleRateHz = rate)
            val input = ShortArray(rate) { (0.9 * 32767 * sin(2.0 * PI * 60.0 * it / rate)).toInt().toShort() }
            val out = input.copyOf()
            hp.process(out, out.size)
            val tail = out.copyOfRange(rate / 2, rate)
            val ratio = peak(tail).toDouble() / peak(input)
            assertThat(ratio).isLessThan(0.5)       // at least -6 dB
            assertThat(ratio).isGreaterThan(0.25)   // and not more than -12 dB (corner is 80, not 60)
        }
    }

    @Test fun highpass_30hz_is_deep_in_the_stopband() {
        val hp = HighPass(sampleRateHz = sr)
        val input = ShortArray(sr) { (0.9 * 32767 * sin(2.0 * PI * 30.0 * it / sr)).toInt().toShort() }
        val out = input.copyOf()
        hp.process(out, out.size)
        val ratio = peak(out.copyOfRange(sr / 2, sr)).toDouble() / peak(input)
        assertThat(ratio).isLessThan(0.2)          // < -14 dB: rumble is gone
    }

    // ---- Compressor ----

    @Test fun compressor_static_curve_is_flat_below_the_knee() {
        val c = Compressor(sampleRateHz = sr)
        // Below threshold - half knee (-23 dBFS) the curve applies no reduction at all.
        assertThat(c.reductionDb(-60.0)).isEqualTo(0.0)
        assertThat(c.reductionDb(-26.0)).isEqualTo(0.0)
        assertThat(c.reductionDb(-23.0)).isWithin(1e-9).of(0.0)
    }

    @Test fun compressor_static_curve_is_3_to1_above_the_knee() {
        val c = Compressor(sampleRateHz = sr)
        // 20 dB over threshold at 3:1 = 6.67 dB of reduction.
        assertThat(c.reductionDb(0.0)).isWithin(0.01).of(20.0 * 2.0 / 3.0)
        // Soft knee is continuous at its edges: at the top edge (over = halfKnee = 3 dB) the
        // quadratic equals the linear branch, slope * 3 dB = 2.0 dB.
        assertThat(c.reductionDb(-17.0)).isWithin(0.01).of(2.0)
        // ...and continuous ACROSS the edge (probing a 0.2 dB apart pair would only measure
        // the slope, 2/3 dB per dB, not continuity).
        val eps = 1e-3
        assertThat(Math.abs(c.reductionDb(-17.0 + eps) - c.reductionDb(-17.0 - eps))).isLessThan(0.01)
        assertThat(Math.abs(c.reductionDb(-23.0 + eps) - c.reductionDb(-23.0 - eps))).isLessThan(0.01)
    }

    @Test fun compressor_reduces_a_loud_signal_to_the_curve_plus_makeup() {
        val c = Compressor(sampleRateHz = sr)
        val loud = sine(0.9)     // ~-0.9 dBFS: 19.1 dB over threshold -> 12.7 dB reduction at 3:1, then +6 dB makeup
        val out = loud.copyOf()
        c.process(out, out.size)
        val tail = out.copyOfRange(sr / 5, out.size)
        val inTail = loud.copyOfRange(sr / 5, out.size)
        val outDb = 20 * Math.log10(peak(tail).toDouble() / 32767.0)
        // Expected -0.9 - 12.7 + 6.0 = about -7.6 dBFS. Allow the release-time ripple.
        assertThat(outDb).isAtLeast(-9.5)
        assertThat(outDb).isAtMost(-5.5)
        // And it is levelling: output is well under the input peak even though makeup alone
        // would be +6 dB (2x).
        assertThat(peak(tail).toDouble()).isLessThan(peak(inTail).toDouble())
    }

    @Test fun compressor_silence_is_silent() {
        val out = ShortArray(2048)
        Compressor(sampleRateHz = sr).process(out, out.size)
        assertThat(out.all { it == 0.toShort() }).isTrue()
    }

    // ---- VoiceChain (preset wiring) ----

    @Test fun voice_chain_raw_is_bit_exact_passthrough() {
        val inPcm = sine(0.6)
        val chain = VoiceChain(preset = ProcessingPreset.RAW, sampleRateHz = sr, channels = 1)
        val out = inPcm.copyOf()
        chain.process(out, out.size)
        assertThat(out).isEqualTo(inPcm)
    }

    @Test fun voice_chain_speech_keeps_overdrive_under_the_ceiling() {
        val chain = VoiceChain(preset = ProcessingPreset.SPEECH, sampleRateHz = sr, channels = 1)
        val out = sine(2.0)
        val clipped = chain.process(out, out.size)
        val ceiling = (Math.pow(10.0, Limiter.DEFAULT_CEILING_DB / 20.0) * 32767).toInt()
        assertThat(peak(out.copyOfRange(sr / 10, out.size))).isAtMost(ceiling + 1)
        assertThat(clipped).isTrue()
    }

    @Test fun voice_chain_speech_raises_a_quiet_voice_by_the_makeup() {
        // The point of the preset: a -30 dBFS voice is lifted by the compressor's +6 dB makeup
        // (the curve itself adds no reduction down there), so it comes out about 2x louder.
        val chain = VoiceChain(preset = ProcessingPreset.SPEECH, sampleRateHz = sr, channels = 1)
        val input = sine(0.03, hz = 200.0, n = sr)
        val out = input.copyOf()
        chain.process(out, out.size)
        val ratio = peak(out.copyOfRange(sr / 2, sr)).toDouble() / peak(input)
        assertThat(ratio).isGreaterThan(1.8)
        assertThat(ratio).isLessThan(2.2)
    }

    @Test fun processing_preset_parse_defaults_to_speech() {
        assertThat(ProcessingPreset.parse(null)).isEqualTo(ProcessingPreset.SPEECH)
        assertThat(ProcessingPreset.parse("raw")).isEqualTo(ProcessingPreset.RAW)
        assertThat(ProcessingPreset.parse("SPEECH")).isEqualTo(ProcessingPreset.SPEECH)
        assertThat(ProcessingPreset.parse("nope")).isEqualTo(ProcessingPreset.SPEECH)
    }
}
