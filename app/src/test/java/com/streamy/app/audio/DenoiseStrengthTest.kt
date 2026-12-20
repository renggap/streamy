package com.streamy.app.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DenoiseStrengthTest {
    @Test
    fun `parse handles valid values case-insensitively and defaults to balanced`() {
        assertThat(DenoiseStrength.parse("MILD")).isEqualTo(DenoiseStrength.MILD)
        assertThat(DenoiseStrength.parse("balanced")).isEqualTo(DenoiseStrength.BALANCED)
        assertThat(DenoiseStrength.parse(" Strong ")).isEqualTo(DenoiseStrength.STRONG)
        assertThat(DenoiseStrength.parse("maximum")).isEqualTo(DenoiseStrength.MAXIMUM)
        assertThat(DenoiseStrength.parse(null)).isEqualTo(DenoiseStrength.BALANCED)
        assertThat(DenoiseStrength.parse("")).isEqualTo(DenoiseStrength.BALANCED)
        assertThat(DenoiseStrength.parse("unknown")).isEqualTo(DenoiseStrength.BALANCED)
    }

    @Test
    fun `attenuation limit values match expected dB presets`() {
        assertThat(DenoiseStrength.MILD.attenuationLimitDb).isEqualTo(15f)
        assertThat(DenoiseStrength.BALANCED.attenuationLimitDb).isEqualTo(25f)
        assertThat(DenoiseStrength.STRONG.attenuationLimitDb).isEqualTo(40f)
        assertThat(DenoiseStrength.MAXIMUM.attenuationLimitDb).isEqualTo(100f)
    }

    @Test
    fun `isDeepFilterFrameOk accepts valid negative LSNR and rejects native error codes`() {
        assertThat(isDeepFilterFrameOk(-15f)).isTrue()
        assertThat(isDeepFilterFrameOk(-10f)).isTrue()
        assertThat(isDeepFilterFrameOk(0f)).isTrue()
        assertThat(isDeepFilterFrameOk(35f)).isTrue()

        assertThat(isDeepFilterFrameOk(-20f)).isFalse()
        assertThat(isDeepFilterFrameOk(-70f)).isFalse()
        assertThat(isDeepFilterFrameOk(Float.NaN)).isFalse()
    }
}
