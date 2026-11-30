package com.streamvault.data.platform

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DataSyncTimeAllowanceTest {

    private val hour = 60L * 60_000L
    private val now = 10L * 24L * hour

    @Test
    fun `limit applies from Android 15 only`() {
        assertThat(DataSyncTimeAllowance.appliesTo(34)).isFalse()
        assertThat(DataSyncTimeAllowance.appliesTo(35)).isTrue()
        assertThat(DataSyncTimeAllowance.appliesTo(36)).isTrue()
    }

    @Test
    fun `single recording longer than six hours is warned`() {
        val target = interval(1, 8)

        assertThat(DataSyncTimeAllowance.wouldExceed(target, emptyList(), now)).isTrue()
    }

    @Test
    fun `recordings totalling exactly six hours fit`() {
        val target = interval(5, 8)

        assertThat(DataSyncTimeAllowance.wouldExceed(target, listOf(interval(1, 4)), now)).isFalse()
    }

    @Test
    fun `three back-to-back matches exceed the allowance on the third`() {
        val first = interval(1, 3) // 2 h
        val second = interval(4, 6) // 2 h
        val third = interval(7, 9, extraMinutes = 30) // 2.5 h

        assertThat(DataSyncTimeAllowance.wouldExceed(third, listOf(first, second), now)).isTrue()
        // The earlier recordings are not cut: the allowance runs out during the third one.
        assertThat(DataSyncTimeAllowance.wouldExceed(first, listOf(second, third), now)).isFalse()
    }

    @Test
    fun `overlapping recordings are charged once as one service`() {
        val target = interval(1, 5)
        val overlapping = interval(2, 6)

        // Union 1h..6h = 5 h, not 8 h.
        assertThat(DataSyncTimeAllowance.wouldExceed(target, listOf(overlapping), now)).isFalse()
    }

    @Test
    fun `recordings in a later 24 hour window get a fresh allowance`() {
        val today = interval(1, 6)
        val tomorrow = interval(26, 31)

        assertThat(DataSyncTimeAllowance.wouldExceed(tomorrow, listOf(today), now)).isFalse()
    }

    @Test
    fun `ledger consumption in the current window reduces the remaining allowance`() {
        val ledger = DataSyncQuotaSnapshot(
            windowStartedAtMs = now - hour,
            consumedMs = 5 * hour,
            remainingMs = hour,
            activeOwners = emptySet()
        )

        assertThat(DataSyncTimeAllowance.wouldExceed(interval(1, 3), emptyList(), now, ledger)).isTrue()
        assertThat(DataSyncTimeAllowance.wouldExceed(interval(1, 2), emptyList(), now, ledger)).isFalse()
    }

    @Test
    fun `elapsed part of a running recording is ignored`() {
        val running = DataSyncInterval(now - 5 * hour, now + 2 * hour)

        assertThat(DataSyncTimeAllowance.wouldExceed(running, emptyList(), now)).isFalse()
    }

    private fun interval(startHour: Int, endHour: Int, extraMinutes: Long = 0L) =
        DataSyncInterval(now + startHour * hour, now + endHour * hour + extraMinutes * 60_000L)
}
