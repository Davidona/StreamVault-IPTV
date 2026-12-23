package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TimeshiftSnapshotEndTest {

    private fun snapshot(durationMs: Long, capturedEndMs: Long) = LiveTimeshiftSnapshot(
        url = "file:///cache/timeshift/snapshot/index.m3u8",
        durationMs = durationMs,
        backend = LiveTimeshiftBackend.DISK,
        capturedEndMs = capturedEndMs
    )

    @Test
    fun `snapshot end continues in a fresh snapshot when media was captured while paused`() {
        val paused = snapshot(durationMs = 60_000L, capturedEndMs = 60_000L)

        val action = resolveTimeshiftSnapshotEnd(paused, capturedTotalMs = 90_000L)

        assertThat(action).isEqualTo(TimeshiftSnapshotEndAction.ContinueInFreshSnapshot(capturedPositionMs = 60_000L))
    }

    @Test
    fun `snapshot end returns to live when nothing new was captured`() {
        val paused = snapshot(durationMs = 60_000L, capturedEndMs = 60_000L)

        assertThat(resolveTimeshiftSnapshotEnd(paused, capturedTotalMs = 60_400L))
            .isEqualTo(TimeshiftSnapshotEndAction.ReturnToLive)
        assertThat(resolveTimeshiftSnapshotEnd(null, capturedTotalMs = 90_000L))
            .isEqualTo(TimeshiftSnapshotEndAction.ReturnToLive)
    }

    @Test
    fun `fresh snapshot resumes at the old end even after the buffer start was pruned`() {
        // Old snapshot covered captured media 0..60 s. While paused 30 s more arrived and the
        // 60 s depth pruned the first 30 s, so the fresh snapshot covers 30..90 s.
        val fresh = snapshot(durationMs = 60_000L, capturedEndMs = 90_000L)

        assertThat(fresh.snapshotPositionFor(60_000L)).isEqualTo(30_000L)
        assertThat(fresh.capturedPositionOf(30_000L)).isEqualTo(60_000L)
    }

    @Test
    fun `a little new media returns to live instead of one short snapshot after another`() {
        val paused = snapshot(durationMs = 60_000L, capturedEndMs = 60_000L)

        assertThat(resolveTimeshiftSnapshotEnd(paused, capturedTotalMs = 70_000L))
            .isEqualTo(TimeshiftSnapshotEndAction.ReturnToLive)
    }

    @Test
    fun `fast forward past the end lands that far into the newer media`() {
        val action = resolveTimeshiftSnapshotEnd(
            snapshot(durationMs = 60_000L, capturedEndMs = 60_000L),
            capturedTotalMs = 660_000L,
            overshootMs = 20_000L
        )

        assertThat(action).isEqualTo(TimeshiftSnapshotEndAction.ContinueInFreshSnapshot(80_000L))
    }

    @Test
    fun `fast forward past everything captured returns to live`() {
        val action = resolveTimeshiftSnapshotEnd(
            snapshot(durationMs = 60_000L, capturedEndMs = 60_000L),
            capturedTotalMs = 70_000L,
            overshootMs = 20_000L
        )

        assertThat(action).isEqualTo(TimeshiftSnapshotEndAction.ReturnToLive)
    }

    @Test
    fun `position mapping clamps to the snapshot bounds`() {
        val fresh = snapshot(durationMs = 60_000L, capturedEndMs = 90_000L)

        assertThat(fresh.snapshotPositionFor(10_000L)).isEqualTo(0L)
        assertThat(fresh.snapshotPositionFor(120_000L)).isEqualTo(60_000L)
    }
}
