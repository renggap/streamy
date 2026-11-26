package com.streamy.app.data

import com.google.common.truth.Truth.assertThat
import com.streamy.app.data.db.ProfileEntity
import org.junit.Test

class ProfileRepositoryTest {

    private fun profile(
        codec: String = "AAC",
        bitrateKbps: Int = 64,
        sampleRateHz: Int = 44100,
        mono: Boolean = false,
        name: String = "live",
    ) = ProfileEntity(
        id = 1,
        name = name,
        host = "example.com",
        port = 8000,
        sid = 1,
        password = "changeme",
        mount = "/stream",
        codec = codec,
        bitrateKbps = bitrateKbps,
        sampleRateHz = sampleRateHz,
        mono = mono,
    )

    @Test fun toAudioConfig_maps_aac_stereo_round_trip() {
        val cfg = ProfileRepository.toAudioConfig(profile(codec = "AAC", bitrateKbps = 64, mono = false))
        assertThat(cfg.codec).isEqualTo(Codec.AAC)
        assertThat(cfg.bitrateKbps).isEqualTo(64)
        assertThat(cfg.sampleRateHz).isEqualTo(44100)
        assertThat(cfg.mono).isFalse()
    }

    @Test fun toAudioConfig_maps_mp3_mono() {
        val cfg = ProfileRepository.toAudioConfig(profile(codec = "MP3", bitrateKbps = 48, mono = true))
        assertThat(cfg.codec).isEqualTo(Codec.MP3)
        assertThat(cfg.mono).isTrue()
    }

    @Test fun toAudioConfig_codec_is_case_insensitive() {
        val lower = ProfileRepository.toAudioConfig(profile(codec = "aac", bitrateKbps = 64))
        val mixed = ProfileRepository.toAudioConfig(profile(codec = "mP3", bitrateKbps = 48, mono = true))
        assertThat(lower.codec).isEqualTo(Codec.AAC)
        assertThat(mixed.codec).isEqualTo(Codec.MP3)
    }

    @Test fun toAudioConfig_trims_codec_whitespace() {
        val cfg = ProfileRepository.toAudioConfig(profile(codec = " aac ", bitrateKbps = 64))
        assertThat(cfg.codec).isEqualTo(Codec.AAC)
    }

    @Test fun toAudioConfig_rejects_invalid_bitrate() {
        assertThrows<IllegalArgumentException> {
            ProfileRepository.toAudioConfig(profile(codec = "MP3", bitrateKbps = 77, mono = true))
        }
    }

    @Test fun toAudioConfig_migrates_retired_mp3_192_to_128() {
        // 1.14 and earlier offered 192 kbps for MP3; 1.15 stops at 128 (LAME 4.1beta1 quality).
        // A profile saved at 192 must still start, at the nearest offered bitrate.
        val cfg = ProfileRepository.toAudioConfig(profile(codec = "MP3", bitrateKbps = 192, mono = false))
        assertThat(cfg.bitrateKbps).isEqualTo(128)
        assertThat(cfg.mono).isFalse()
    }

    @Test fun toAudioConfig_still_rejects_192_for_aac() {
        // 192 was never an AAC bitrate, so it is not "retired" for AAC and must not be migrated.
        assertThrows<IllegalArgumentException> {
            ProfileRepository.toAudioConfig(profile(codec = "AAC", bitrateKbps = 192, mono = false))
        }
    }

    @Test fun toAudioConfig_rejects_16k_stereo() {
        assertThrows<IllegalArgumentException> {
            ProfileRepository.toAudioConfig(profile(codec = "AAC", bitrateKbps = 16, mono = false))
        }
    }

    @Test fun toAudioConfig_rejects_unknown_codec() {
        assertThrows<IllegalArgumentException> {
            ProfileRepository.toAudioConfig(profile(codec = "OPUS", bitrateKbps = 64))
        }
    }
}
