package com.streamvault.data.preferences

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PinLockoutPolicyTest {
    private val duration = 15 * 60_000L
    private val record = PinLockoutRecord(
        startWallMs = 1_000_000L, startElapsedMs = 50_000L, bootCount = 7, durationMs = duration
    )

    private fun remaining(wall: Long, elapsed: Long, boot: Int = 7) =
        PinLockoutPolicy.remainingMs(record, wall, elapsed, boot)

    @Test
    fun `counts down on the monotonic clock within a boot`() {
        assertThat(remaining(1_000_000L + 60_000L, 50_000L + 60_000L)).isEqualTo(duration - 60_000L)
        assertThat(remaining(0L, 50_000L + duration)).isEqualTo(0L)
    }

    @Test
    fun `wall clock moved forward does not clear the lockout`() {
        assertThat(remaining(1_000_000L + 24 * 3_600_000L, 50_000L + 60_000L)).isEqualTo(duration - 60_000L)
    }

    @Test
    fun `wall clock moved back does not extend the lockout`() {
        assertThat(remaining(1_000_000L - 5 * 86_400_000L, 50_000L + duration - 1_000L)).isEqualTo(1_000L)
    }

    @Test
    fun `after reboot falls back to wall time`() {
        assertThat(remaining(1_000_000L + 60_000L, 5_000L, boot = 8)).isEqualTo(duration - 60_000L)
        assertThat(remaining(1_000_000L + duration, 5_000L, boot = 8)).isEqualTo(0L)
    }

    @Test
    fun `after reboot a clock that went backwards stays locked but capped at the duration`() {
        assertThat(remaining(1_000_000L - 10 * 86_400_000L, 5_000L, boot = 8)).isEqualTo(duration)
    }

    @Test
    fun `unknown boot count with smaller elapsed time is treated as a reboot`() {
        val r = record.copy(bootCount = PinLockoutRecord.UNKNOWN_BOOT_COUNT)
        assertThat(PinLockoutPolicy.remainingMs(r, 1_000_000L + 120_000L, 1_000L, PinLockoutRecord.UNKNOWN_BOOT_COUNT))
            .isEqualTo(duration - 120_000L)
    }

    @Test
    fun `legacy record with no elapsed time uses the wall clock`() {
        val legacy = PinLockoutRecord(2_000_000L - duration, Long.MAX_VALUE, PinLockoutRecord.UNKNOWN_BOOT_COUNT, duration)
        assertThat(PinLockoutPolicy.remainingMs(legacy, 2_000_000L - 1_000L, 10L, 3)).isEqualTo(1_000L)
    }
}
