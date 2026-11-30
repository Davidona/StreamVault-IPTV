package com.streamvault.data.platform

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DataSyncQuotaOwnerTest {

    @Test
    fun `parallel recording and download sessions are charged once as wall-clock time`() {
        val ledger = DataSyncQuotaLedger(
            windowStartedAtMs = 1_000L,
            consumedMs = 0L,
            sessions = mutableMapOf(),
            maxQuotaMs = 10_000L,
            windowMs = 100_000L
        )

        val recording = ledger.acquire(DataSyncServiceOwner.RECORDING, 1_000L)
            as DataSyncQuotaAcquireResult.Granted
        val download = ledger.acquire(DataSyncServiceOwner.DOWNLOAD, 1_000L)
            as DataSyncQuotaAcquireResult.Granted

        ledger.snapshot(4_000L)

        // Android counts parallel dataSync services once: 3 s of wall-clock time, not 6 s.
        assertThat(ledger.snapshot(4_000L).consumedMs).isEqualTo(3_000L)
        assertThat(ledger.snapshot(4_000L).activeOwners)
            .containsExactly(DataSyncServiceOwner.RECORDING, DataSyncServiceOwner.DOWNLOAD)

        ledger.release(recording.lease, 5_000L)
        ledger.release(download.lease, 6_000L)
        assertThat(ledger.snapshot(6_000L).consumedMs).isEqualTo(5_000L)
    }

    @Test
    fun `bringing the app to the foreground resets the allowance but keeps charging running sessions`() {
        val ledger = DataSyncQuotaLedger(
            windowStartedAtMs = 1_000L,
            consumedMs = 0L,
            sessions = mutableMapOf(),
            maxQuotaMs = 10_000L,
            windowMs = 100_000L
        )
        val recording = ledger.acquire(DataSyncServiceOwner.RECORDING, 1_000L)
            as DataSyncQuotaAcquireResult.Granted

        assertThat(ledger.snapshot(9_000L).consumedMs).isEqualTo(8_000L)
        ledger.resetForForeground(9_000L)
        assertThat(ledger.snapshot(9_000L).consumedMs).isEqualTo(0L)
        assertThat(ledger.snapshot(9_000L).windowStartedAtMs).isEqualTo(9_000L)

        ledger.release(recording.lease, 12_000L)
        assertThat(ledger.snapshot(12_000L).consumedMs).isEqualTo(3_000L)
        assertThat(ledger.snapshot(12_000L).activeOwners).isEmpty()
    }

    @Test
    fun `platform timeout marks the window exhausted until it rolls over`() {
        val ledger = DataSyncQuotaLedger(
            windowStartedAtMs = 1_000L,
            consumedMs = 2_000L,
            sessions = mutableMapOf(),
            maxQuotaMs = 10_000L,
            windowMs = 100_000L
        )

        ledger.markExhausted(5_000L)

        assertThat(ledger.snapshot(5_000L).remainingMs).isEqualTo(0L)
        assertThat(ledger.acquire(DataSyncServiceOwner.RECORDING, 6_000L))
            .isInstanceOf(DataSyncQuotaAcquireResult.Exhausted::class.java)
        assertThat(ledger.acquire(DataSyncServiceOwner.RECORDING, 101_000L))
            .isInstanceOf(DataSyncQuotaAcquireResult.Granted::class.java)
    }

    @Test
    fun `window rollover keeps a running session and charges it in the new window`() {
        val ledger = DataSyncQuotaLedger(
            windowStartedAtMs = 1_000L,
            consumedMs = 0L,
            sessions = mutableMapOf(),
            maxQuotaMs = 10_000L,
            windowMs = 10_000L
        )
        ledger.acquire(DataSyncServiceOwner.RECORDING, 1_000L)

        ledger.snapshot(12_000L)
        assertThat(ledger.snapshot(12_000L).activeOwners).containsExactly(DataSyncServiceOwner.RECORDING)
        assertThat(ledger.snapshot(15_000L).consumedMs).isEqualTo(3_000L)
    }

    @Test
    fun `abandoned process session is charged on the next process operation`() {
        val firstProcess = DataSyncQuotaLedger(
            windowStartedAtMs = 1_000L,
            consumedMs = 0L,
            sessions = mutableMapOf(),
            maxQuotaMs = 10_000L,
            windowMs = 100_000L
        )
        firstProcess.acquire(DataSyncServiceOwner.RECORDING, 1_000L, processId = "process-a")

        val persisted = firstProcess.let {
            DataSyncQuotaLedger(it.windowStartedAtMs, it.consumedMs, it.sessions.toMutableMap(), 10_000L, 100_000L)
        }
        val restartedProcess = DataSyncQuotaLedger(
            persisted.windowStartedAtMs,
            persisted.consumedMs,
            persisted.sessions.toMutableMap(),
            10_000L,
            100_000L
        )

        assertThat(restartedProcess.snapshot(7_000L).consumedMs).isEqualTo(6_000L)
        restartedProcess.recoverAbandonedSessions("process-b", 7_000L)
        assertThat(restartedProcess.snapshot(7_000L).activeOwners).isEmpty()
    }

    @Test
    fun `quota exhaustion is shared and window rollover resets active sessions`() {
        val ledger = DataSyncQuotaLedger(
            windowStartedAtMs = 1_000L,
            consumedMs = 10_000L,
            sessions = mutableMapOf(),
            maxQuotaMs = 10_000L,
            windowMs = 10_000L
        )

        assertThat(ledger.acquire(DataSyncServiceOwner.DOWNLOAD, 2_000L))
            .isInstanceOf(DataSyncQuotaAcquireResult.Exhausted::class.java)

        val nextWindow = ledger.acquire(DataSyncServiceOwner.RECORDING, 11_000L)
        assertThat(nextWindow).isInstanceOf(DataSyncQuotaAcquireResult.Granted::class.java)
        assertThat(ledger.snapshot(11_000L).consumedMs).isEqualTo(0L)
    }
}
