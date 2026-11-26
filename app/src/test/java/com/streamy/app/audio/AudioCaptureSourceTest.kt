package com.streamy.app.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AudioCaptureSourceTest {
    @Test fun parses_each_stored_name() {
        assertThat(AudioCaptureSource.parse("VOICE_RECOGNITION")).isEqualTo(AudioCaptureSource.VOICE_RECOGNITION)
        assertThat(AudioCaptureSource.parse("MIC")).isEqualTo(AudioCaptureSource.MIC)
        assertThat(AudioCaptureSource.parse("UNPROCESSED")).isEqualTo(AudioCaptureSource.UNPROCESSED)
        assertThat(AudioCaptureSource.parse("VOICE_COMMUNICATION")).isEqualTo(AudioCaptureSource.VOICE_COMMUNICATION)
    }

    @Test fun case_and_whitespace_insensitive() =
        assertThat(AudioCaptureSource.parse(" mic ")).isEqualTo(AudioCaptureSource.MIC)

    @Test fun missing_blank_or_garbage_defaults_to_voice_recognition() {
        // The default IS the fix: call-style processing (VOICE_COMMUNICATION) is what made
        // speech thin, so an unreadable stored value must land on the clean source.
        assertThat(AudioCaptureSource.parse(null)).isEqualTo(AudioCaptureSource.VOICE_RECOGNITION)
        assertThat(AudioCaptureSource.parse("")).isEqualTo(AudioCaptureSource.VOICE_RECOGNITION)
        assertThat(AudioCaptureSource.parse("AUTO")).isEqualTo(AudioCaptureSource.VOICE_RECOGNITION)
    }

    @Test fun unprocessed_falls_back_to_mic_when_the_device_lacks_support() {
        assertThat(AudioCaptureSource.resolve(AudioCaptureSource.UNPROCESSED, unprocessedSupported = false))
            .isEqualTo(AudioCaptureSource.MIC)
        assertThat(AudioCaptureSource.resolve(AudioCaptureSource.UNPROCESSED, unprocessedSupported = true))
            .isEqualTo(AudioCaptureSource.UNPROCESSED)
    }

    @Test fun other_sources_ignore_the_support_flag() {
        for (s in listOf(AudioCaptureSource.VOICE_RECOGNITION, AudioCaptureSource.MIC, AudioCaptureSource.VOICE_COMMUNICATION)) {
            assertThat(AudioCaptureSource.resolve(s, unprocessedSupported = false)).isEqualTo(s)
            assertThat(AudioCaptureSource.resolve(s, unprocessedSupported = true)).isEqualTo(s)
        }
    }
}
