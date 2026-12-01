package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LiveRecoveryBudgetRefillTest {

    private fun LiveRecoveryBudgetRefill.healthyTicks(fromMs: Long, toMs: Long, stepMs: Long = 1_000L): Long? {
        var now = fromMs
        while (now <= toMs) {
            if (onTick(now, budgetSpent = true, healthy = true)) return now
            now += stepMs
        }
        return null
    }

    @Test fun `spent budget refills after sustained healthy playback`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 90_000L)
        assertThat(refill.healthyTicks(0L, 200_000L)).isEqualTo(90_000L)
    }

    @Test fun `unspent budget never reports a refill`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 90_000L)
        var now = 0L
        while (now <= 200_000L) {
            assertThat(refill.onTick(now, budgetSpent = false, healthy = true)).isFalse()
            now += 1_000L
        }
    }

    @Test fun `unhealthy tick restarts the stable interval`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 90_000L)
        assertThat(refill.healthyTicks(0L, 80_000L)).isNull()
        assertThat(refill.onTick(81_000L, budgetSpent = true, healthy = false)).isFalse()
        assertThat(refill.healthyTicks(82_000L, 171_000L)).isNull()
        assertThat(refill.onTick(172_000L, budgetSpent = true, healthy = true)).isTrue()
    }

    @Test fun `observation gap restarts the stable interval`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 90_000L, maxTickGapMs = 3_000L)
        assertThat(refill.healthyTicks(0L, 60_000L)).isNull()
        // Collector did not observe playback for 30 s (e.g. another recovery branch was active).
        assertThat(refill.healthyTicks(90_000L, 179_000L)).isNull()
        assertThat(refill.onTick(180_000L, budgetSpent = true, healthy = true)).isTrue()
    }

    @Test fun `refill fires once and then needs a new full interval`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 90_000L)
        assertThat(refill.healthyTicks(0L, 90_000L)).isEqualTo(90_000L)
        assertThat(refill.healthyTicks(91_000L, 180_000L)).isNull()
        assertThat(refill.onTick(181_000L, budgetSpent = true, healthy = true)).isTrue()
    }

    @Test fun `reset clears progress toward a refill`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 90_000L)
        assertThat(refill.healthyTicks(0L, 89_000L)).isNull()
        refill.reset()
        assertThat(refill.onTick(90_000L, budgetSpent = true, healthy = true)).isFalse()
    }
}
