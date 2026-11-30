package com.streamvault.data.platform

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

/** Boundary cases around [DataSyncTimeAllowance] and [DataSyncQuotaLedger] that the main tests skip. */
class DataSyncAllowanceEdgeCasesTest {

    private val hour = 60L * 60_000L
    private val now = 10L * 24L * hour

    private fun at(startHour: Long, endHour: Long) = DataSyncInterval(now + startHour * hour, now + endHour * hour)

    private fun ledger(
        windowStartedAtMs: Long = 1_000L,
        consumedMs: Long = 0L,
        maxQuotaMs: Long = 10_000L,
        windowMs: Long = 100_000L
    ) = DataSyncQuotaLedger(
        windowStartedAtMs = windowStartedAtMs,
        consumedMs = consumedMs,
        sessions = mutableMapOf(),
        maxQuotaMs = maxQuotaMs,
        windowMs = windowMs
    )

    // ---- DataSyncTimeAllowance ----

    @Test
    fun `recording that already ended never warns`() {
        val ended = DataSyncInterval(now - 10 * hour, now - hour)

        assertThat(DataSyncTimeAllowance.wouldExceed(ended, emptyList(), now)).isFalse()
    }

    @Test
    fun `zero length and inverted intervals never warn`() {
        assertThat(DataSyncTimeAllowance.wouldExceed(DataSyncInterval(now + hour, now + hour), emptyList(), now)).isFalse()
        assertThat(DataSyncTimeAllowance.wouldExceed(DataSyncInterval(now + 2 * hour, now + hour), emptyList(), now)).isFalse()
    }

    @Test
    fun `exactly six hours fits and one millisecond more does not`() {
        val exact = at(1, 7)
        val over = DataSyncInterval(exact.startMs, exact.endMs + 1L)

        assertThat(DataSyncTimeAllowance.wouldExceed(exact, emptyList(), now)).isFalse()
        assertThat(DataSyncTimeAllowance.wouldExceed(over, emptyList(), now)).isTrue()
    }

    @Test
    fun `recordings planned after the target do not count against it`() {
        val target = at(1, 3)
        val later = at(4, 12)

        assertThat(DataSyncTimeAllowance.wouldExceed(target, listOf(later), now)).isFalse()
    }

    @Test
    fun `others that already ended are ignored`() {
        val target = at(1, 6)
        val ended = DataSyncInterval(now - 20 * hour, now - hour)

        assertThat(DataSyncTimeAllowance.wouldExceed(target, listOf(ended), now)).isFalse()
    }

    @Test
    fun `an adjacent recording is merged into one service`() {
        // 1h..4h and 4h..8h touch, so they are one 7 h service and the second part is cut.
        val first = at(1, 4)
        val second = at(4, 8)

        assertThat(DataSyncTimeAllowance.wouldExceed(second, listOf(first), now)).isTrue()
    }

    @Test
    fun `an expired ledger window is ignored`() {
        val expired = DataSyncQuotaSnapshot(
            windowStartedAtMs = now - 25 * hour,
            consumedMs = 6 * hour,
            remainingMs = 0L,
            activeOwners = emptySet()
        )

        assertThat(DataSyncTimeAllowance.wouldExceed(at(1, 3), emptyList(), now, expired)).isFalse()
    }

    @Test
    fun `a ledger without a window start is ignored`() {
        val unset = DataSyncQuotaSnapshot(
            windowStartedAtMs = 0L,
            consumedMs = 6 * hour,
            remainingMs = 0L,
            activeOwners = emptySet()
        )

        assertThat(DataSyncTimeAllowance.wouldExceed(at(1, 3), emptyList(), now, unset)).isFalse()
    }

    @Test
    fun `a negative consumed value in the ledger is treated as zero`() {
        val negative = DataSyncQuotaSnapshot(
            windowStartedAtMs = now - hour,
            consumedMs = -5 * hour,
            remainingMs = 6 * hour,
            activeOwners = emptySet()
        )

        assertThat(DataSyncTimeAllowance.wouldExceed(at(1, 7), emptyList(), now, negative)).isFalse()
        assertThat(DataSyncTimeAllowance.wouldExceed(at(1, 8), emptyList(), now, negative)).isTrue()
    }

    @Test
    fun `a recording starting inside the ledger window but after it rolls over gets a fresh allowance`() {
        val ledger = DataSyncQuotaSnapshot(
            windowStartedAtMs = now - hour,
            consumedMs = 6 * hour,
            remainingMs = 0L,
            activeOwners = emptySet()
        )

        // Starts 24 h after the ledger window began, so the window has rolled over by then.
        assertThat(DataSyncTimeAllowance.wouldExceed(at(23, 28), emptyList(), now, ledger)).isFalse()
        // Starts inside the current window with no allowance left.
        assertThat(DataSyncTimeAllowance.wouldExceed(at(2, 3), emptyList(), now, ledger)).isTrue()
    }

    @Test
    fun `custom limit and window are honoured`() {
        val target = DataSyncInterval(now, now + 3_000L)

        assertThat(DataSyncTimeAllowance.wouldExceed(target, emptyList(), now, limitMs = 3_000L)).isFalse()
        assertThat(DataSyncTimeAllowance.wouldExceed(target, emptyList(), now, limitMs = 2_999L)).isTrue()
    }

    // ---- DataSyncQuotaLedger ----

    @Test
    fun `ledger rejects non-positive quota and window`() {
        assertThrows(IllegalArgumentException::class.java) { ledger(maxQuotaMs = 0L) }
        assertThrows(IllegalArgumentException::class.java) { ledger(windowMs = 0L) }
    }

    @Test
    fun `a never-started ledger opens its window on first use`() {
        val fresh = ledger(windowStartedAtMs = 0L)

        val snapshot = fresh.snapshot(5_000L)

        assertThat(snapshot.windowStartedAtMs).isEqualTo(5_000L)
        assertThat(snapshot.consumedMs).isEqualTo(0L)
        assertThat(snapshot.remainingMs).isEqualTo(10_000L)
    }

    @Test
    fun `consumption is clamped to the quota`() {
        val fresh = ledger()
        fresh.acquire(DataSyncServiceOwner.RECORDING, 1_000L)

        val snapshot = fresh.snapshot(50_000L)

        assertThat(snapshot.consumedMs).isEqualTo(10_000L)
        assertThat(snapshot.remainingMs).isEqualTo(0L)
    }

    @Test
    fun `acquire is refused exactly when the quota is used up`() {
        val fresh = ledger(consumedMs = 9_999L)

        assertThat(fresh.acquire(DataSyncServiceOwner.DOWNLOAD, 1_000L))
            .isInstanceOf(DataSyncQuotaAcquireResult.Granted::class.java)
        // The running download uses the last millisecond, then nothing is left.
        assertThat(fresh.acquire(DataSyncServiceOwner.RECORDING, 1_001L))
            .isInstanceOf(DataSyncQuotaAcquireResult.Exhausted::class.java)
    }

    @Test
    fun `an exhausted result carries the shared snapshot`() {
        val full = ledger(consumedMs = 10_000L)

        val result = full.acquire(DataSyncServiceOwner.RECORDING, 2_000L)

        assertThat(result).isInstanceOf(DataSyncQuotaAcquireResult.Exhausted::class.java)
        assertThat((result as DataSyncQuotaAcquireResult.Exhausted).snapshot.remainingMs).isEqualTo(0L)
    }

    @Test
    fun `recovery with a blank process id keeps every session`() {
        val fresh = ledger()
        fresh.acquire(DataSyncServiceOwner.RECORDING, 1_000L, processId = "old")

        fresh.recoverAbandonedSessions(processId = "", nowMs = 2_000L)

        assertThat(fresh.snapshot(2_000L).activeOwners).containsExactly(DataSyncServiceOwner.RECORDING)
    }

    @Test
    fun `recovery keeps sessions of the current process and sessions without a process id`() {
        val fresh = ledger()
        fresh.acquire(DataSyncServiceOwner.RECORDING, 1_000L, processId = "current")
        fresh.acquire(DataSyncServiceOwner.DOWNLOAD, 1_000L, processId = "")

        fresh.recoverAbandonedSessions(processId = "current", nowMs = 2_000L)

        assertThat(fresh.snapshot(2_000L).activeOwners)
            .containsExactly(DataSyncServiceOwner.RECORDING, DataSyncServiceOwner.DOWNLOAD)
    }

    @Test
    fun `recovery drops only sessions of other processes but charges them until recovery`() {
        val fresh = ledger()
        fresh.acquire(DataSyncServiceOwner.RECORDING, 1_000L, processId = "old")
        fresh.acquire(DataSyncServiceOwner.DOWNLOAD, 1_000L, processId = "current")

        fresh.recoverAbandonedSessions(processId = "current", nowMs = 4_000L)

        val snapshot = fresh.snapshot(4_000L)
        assertThat(snapshot.activeOwners).containsExactly(DataSyncServiceOwner.DOWNLOAD)
        assertThat(snapshot.consumedMs).isEqualTo(3_000L)
    }

    @Test
    fun `releasing an unknown lease changes nothing`() {
        val fresh = ledger()
        val granted = fresh.acquire(DataSyncServiceOwner.RECORDING, 1_000L) as DataSyncQuotaAcquireResult.Granted

        fresh.release(DataSyncQuotaLease("not-a-token", DataSyncServiceOwner.RECORDING), 2_000L)

        assertThat(fresh.snapshot(2_000L).activeOwners).containsExactly(DataSyncServiceOwner.RECORDING)
        fresh.release(granted.lease, 3_000L)
        assertThat(fresh.snapshot(3_000L).activeOwners).isEmpty()
    }

    @Test
    fun `releasing twice does not double charge`() {
        val fresh = ledger()
        val granted = fresh.acquire(DataSyncServiceOwner.RECORDING, 1_000L) as DataSyncQuotaAcquireResult.Granted

        fresh.release(granted.lease, 3_000L)
        fresh.release(granted.lease, 9_000L)

        assertThat(fresh.snapshot(9_000L).consumedMs).isEqualTo(2_000L)
    }

    @Test
    fun `a clock that moves backwards never reduces consumption`() {
        val fresh = ledger()
        fresh.acquire(DataSyncServiceOwner.RECORDING, 1_000L)
        assertThat(fresh.snapshot(5_000L).consumedMs).isEqualTo(4_000L)

        val rewound = fresh.snapshot(2_000L)

        assertThat(rewound.consumedMs).isAtLeast(4_000L)
    }

    @Test
    fun `foreground reset on an idle ledger starts a new window with no consumption`() {
        val used = ledger(consumedMs = 7_000L)

        used.resetForForeground(20_000L)

        val snapshot = used.snapshot(20_000L)
        assertThat(snapshot.windowStartedAtMs).isEqualTo(20_000L)
        assertThat(snapshot.consumedMs).isEqualTo(0L)
        assertThat(snapshot.remainingMs).isEqualTo(10_000L)
    }
}
