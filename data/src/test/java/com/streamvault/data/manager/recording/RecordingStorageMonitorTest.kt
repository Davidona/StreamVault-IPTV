package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RecordingStorageMonitorTest {

    private val mb = 1024L * 1024L

    @Test
    fun `reports low space only below the minimum`() {
        var now = 0L
        var free = 1_000L * mb
        val monitor = RecordingStorageMonitor(minFreeBytes = 256L * mb, checkIntervalMs = 30_000L, clock = { now }, probe = { free })

        assertThat(monitor.lowSpaceBytesOrNull()).isNull()
        now += 30_000L
        free = 256L * mb
        assertThat(monitor.lowSpaceBytesOrNull()).isNull()
        now += 30_000L
        free = 255L * mb
        assertThat(monitor.lowSpaceBytesOrNull()).isEqualTo(255L * mb)
    }

    @Test
    fun `probes at most once per interval`() {
        var now = 0L
        var probes = 0
        val monitor = RecordingStorageMonitor(minFreeBytes = 256L * mb, checkIntervalMs = 30_000L, clock = { now }, probe = { probes++; 10L * mb })

        assertThat(monitor.lowSpaceBytesOrNull()).isEqualTo(10L * mb)
        now += 29_999L
        assertThat(monitor.lowSpaceBytesOrNull()).isNull()
        assertThat(probes).isEqualTo(1)
        now += 1L
        assertThat(monitor.lowSpaceBytesOrNull()).isEqualTo(10L * mb)
        assertThat(probes).isEqualTo(2)
    }

    @Test
    fun `unknown free space and probe failures never stop a capture`() {
        var now = 0L
        val unknown = RecordingStorageMonitor(clock = { now }, probe = { null })
        assertThat(unknown.lowSpaceBytesOrNull()).isNull()

        val failing = RecordingStorageMonitor(clock = { now }, probe = { throw IllegalStateException("io") })
        assertThat(failing.lowSpaceBytesOrNull()).isNull()
    }

    @Test
    fun `SMB targets are not measurable`() {
        val smb = RecordingOutputTarget.SmbTarget(
            url = "smb://nas/share/a.ts",
            credentials = SmbRecordingCredentials("u", "p"),
            displayPath = null
        )
        assertThat(availableBytesFor(smb)).isNull()
    }
}
