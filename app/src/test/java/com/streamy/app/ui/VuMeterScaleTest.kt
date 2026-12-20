package com.streamy.app.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.pow

class VuMeterScaleTest {
    @Test
    fun `classifyBroadcastLevel maps dB ranges and clipping accurately`() {
        assertThat(classifyBroadcastLevel(null, false)).isEqualTo(BroadcastLevel.IDLE)
        assertThat(classifyBroadcastLevel(-65f, false)).isEqualTo(BroadcastLevel.SILENCE)
        assertThat(classifyBroadcastLevel(-38f, false)).isEqualTo(BroadcastLevel.QUIET)
        assertThat(classifyBroadcastLevel(-20f, false)).isEqualTo(BroadcastLevel.GOOD)
        assertThat(classifyBroadcastLevel(-6f, false)).isEqualTo(BroadcastLevel.LOUD)
        assertThat(classifyBroadcastLevel(-1f, false)).isEqualTo(BroadcastLevel.CLIP)
        assertThat(classifyBroadcastLevel(-18f, true)).isEqualTo(BroadcastLevel.CLIP)
    }

    @Test
    fun `dbToMeterFraction maps -60 to 0 dBFS linearly`() {
        assertThat(dbToMeterFraction(Float.NaN)).isEqualTo(0f)
        assertThat(dbToMeterFraction(-90f)).isEqualTo(0f)
        assertThat(dbToMeterFraction(-60f)).isEqualTo(0f)
        assertThat(dbToMeterFraction(-30f)).isWithin(0.001f).of(0.5f)
        assertThat(dbToMeterFraction(0f)).isEqualTo(1f)
        assertThat(dbToMeterFraction(6f)).isEqualTo(1f)
    }

    @Test
    fun `boostWaveSample lifts normal speech while keeping silence flat and bounds clamped`() {
        assertThat(boostWaveSample(0f)).isEqualTo(0f)
        assertThat(boostWaveSample(Float.NaN)).isEqualTo(0f)
        assertThat(boostWaveSample(1.5f)).isEqualTo(1f)
        assertThat(boostWaveSample(-1.5f)).isEqualTo(-1f)

        // -18 dBFS (~0.126 linear) should boost above 0.30 so speech is clearly visible.
        val speech = 10.0.pow(-18.0 / 20.0).toFloat()
        assertThat(boostWaveSample(speech)).isGreaterThan(0.30f)
        assertThat(boostWaveSample(-speech)).isEqualTo(-boostWaveSample(speech))
    }
}
