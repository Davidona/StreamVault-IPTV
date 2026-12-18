package com.streamvault.data.remote.stalker

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneOffset

class StalkerExtensionAndTimesTest {
    @Test
    fun `ffmpeg command with query yields path extension`() {
        assertThat(extractStalkerContainerExtension("ffmpeg http://host/x.ts?token=1", null)).isEqualTo("ts")
        assertThat(extractStalkerContainerExtension("ffmpeg http://host/play/m.php?mac=1&stream=1.mkv&type=movie", null)).isNull()
        assertThat(extractStalkerContainerExtension("ffmpeg http://h/x.php?id=1", null)).isNull()
    }

    @Test
    fun `url without extension returns null`() {
        assertThat(extractStalkerContainerExtension("ffmpeg http://example.com/stream", null)).isNull()
        assertThat(extractStalkerContainerExtension(null, null)).isNull()
    }

    @Test
    fun `explicit container extension wins when sane`() {
        assertThat(extractStalkerContainerExtension("ffmpeg http://h/x.ts", ".MKV")).isEqualTo("mkv")
    }

    @Test
    fun `start timestamp zero is rejected or falls back to time text`() {
        assertThat(resolveStalkerProgramTimes("0", null, "100", null, null, ZoneOffset.UTC)).isNull()
        val times = resolveStalkerProgramTimes("0", "2024-01-01 10:00:00", null, null, "3600", ZoneOffset.UTC)
        assertThat(times).isNotNull()
        assertThat(times!!.first).isEqualTo(1704103200000L)
        assertThat(times.second).isEqualTo(1704103200000L + 3_600_000L)
    }

    @Test
    fun `end not after start is rejected`() {
        assertThat(resolveStalkerProgramTimes("1000", null, "1000", null, null, ZoneOffset.UTC)).isNull()
        assertThat(resolveStalkerProgramTimes("1000", null, "900", null, null, ZoneOffset.UTC)).isNull()
    }

    @Test
    fun `duration is interpreted as seconds with 30 minute default`() {
        assertThat(resolveStalkerProgramTimes("1000", null, null, null, "3600", ZoneOffset.UTC))
            .isEqualTo(1_000_000L to 1_000_000L + 3_600_000L)
        assertThat(resolveStalkerProgramTimes("1000", null, null, null, null, ZoneOffset.UTC))
            .isEqualTo(1_000_000L to 1_000_000L + 1_800_000L)
    }
}
