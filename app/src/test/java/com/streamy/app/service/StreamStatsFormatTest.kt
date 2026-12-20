package com.streamy.app.service

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StreamStatsFormatTest {
    @Test
    fun `formatTransferSpeed handles zero, negative, KB and MB ranges`() {
        assertThat(formatTransferSpeed(-50L)).isEqualTo("0.0 KB/s")
        assertThat(formatTransferSpeed(0L)).isEqualTo("0.0 KB/s")
        assertThat(formatTransferSpeed(512L)).isEqualTo("0.5 KB/s")
        assertThat(formatTransferSpeed(16_384L)).isEqualTo("16.0 KB/s")
        assertThat(formatTransferSpeed(1024L * 1024L)).isEqualTo("1.00 MB/s")
        assertThat(formatTransferSpeed(1024L * 1024L * 5L / 2L)).isEqualTo("2.50 MB/s")
    }

    @Test
    fun `formatDataQuota handles negative, B, KB, MB and GB ranges`() {
        assertThat(formatDataQuota(-10L)).isEqualTo("0 B")
        assertThat(formatDataQuota(0L)).isEqualTo("0 B")
        assertThat(formatDataQuota(999L)).isEqualTo("999 B")
        assertThat(formatDataQuota(1024L)).isEqualTo("1.0 KB")
        assertThat(formatDataQuota(1536L)).isEqualTo("1.5 KB")
        assertThat(formatDataQuota(1024L * 1024L)).isEqualTo("1.00 MB")
        assertThat(formatDataQuota(1024L * 1024L * 1024L)).isEqualTo("1.00 GB")
        assertThat(formatDataQuota(1024L * 1024L * 1024L * 3L / 2L)).isEqualTo("1.50 GB")
    }
}
