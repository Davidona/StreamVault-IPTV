package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.settings.PlaybackConnectionType
import org.junit.Test

/** Boundary cases for the live recovery budget refill, the MPEG-TS end rearm and the quality network policy. */
class LiveRecoveryRearmBoundaryTest {

    // ---- LiveRecoveryBudgetRefill ----

    @Test
    fun `refill fires exactly at the stable interval and not one millisecond earlier`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 10_000L, maxTickGapMs = 2_000L)
        var now = 0L
        while (now < 9_000L) {
            assertThat(refill.onTick(now, budgetSpent = true, healthy = true)).isFalse()
            now += 1_000L
        }
        assertThat(refill.onTick(9_999L, budgetSpent = true, healthy = true)).isFalse()
        assertThat(refill.onTick(10_000L, budgetSpent = true, healthy = true)).isTrue()
    }

    @Test
    fun `a gap equal to the maximum tick gap continues but one millisecond more restarts`() {
        val equal = LiveRecoveryBudgetRefill(stableIntervalMs = 4_000L, maxTickGapMs = 3_000L)
        assertThat(equal.onTick(0L, budgetSpent = true, healthy = true)).isFalse()
        assertThat(equal.onTick(3_000L, budgetSpent = true, healthy = true)).isFalse()
        assertThat(equal.onTick(4_000L, budgetSpent = true, healthy = true)).isTrue()

        val over = LiveRecoveryBudgetRefill(stableIntervalMs = 4_000L, maxTickGapMs = 3_000L)
        assertThat(over.onTick(0L, budgetSpent = true, healthy = true)).isFalse()
        assertThat(over.onTick(3_001L, budgetSpent = true, healthy = true)).isFalse()
        // The gap restarted the wait at 3_001, so the original deadline no longer applies.
        assertThat(over.onTick(4_000L, budgetSpent = true, healthy = true)).isFalse()
    }

    @Test
    fun `a clock that moves backwards restarts the wait instead of refilling`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 5_000L, maxTickGapMs = 3_000L)
        assertThat(refill.onTick(100_000L, budgetSpent = true, healthy = true)).isFalse()
        assertThat(refill.onTick(102_000L, budgetSpent = true, healthy = true)).isFalse()
        // A monotonic clock should never regress, but a regression must not count as elapsed time.
        var now = 1_000L
        while (now <= 5_000L) {
            assertThat(refill.onTick(now, budgetSpent = true, healthy = true)).isFalse()
            now += 1_000L
        }
        assertThat(refill.onTick(6_000L, budgetSpent = true, healthy = true)).isTrue()
    }

    @Test
    fun `a tick without a spent budget discards accumulated healthy time`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 5_000L, maxTickGapMs = 3_000L)
        var now = 0L
        while (now <= 4_000L) {
            refill.onTick(now, budgetSpent = true, healthy = true)
            now += 1_000L
        }
        assertThat(refill.onTick(5_000L, budgetSpent = false, healthy = true)).isFalse()
        assertThat(refill.onTick(5_001L, budgetSpent = true, healthy = true)).isFalse()
        assertThat(refill.onTick(6_000L, budgetSpent = true, healthy = true)).isFalse()
    }

    @Test
    fun `zero stable interval refills on the first healthy tick with a spent budget`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 0L)
        assertThat(refill.onTick(42L, budgetSpent = true, healthy = true)).isTrue()
    }

    @Test
    fun `each refill needs its own full interval`() {
        val refill = LiveRecoveryBudgetRefill(stableIntervalMs = 3_000L, maxTickGapMs = 1_500L)
        val firedAt = (0..9).filter { refill.onTick(it * 1_000L, budgetSpent = true, healthy = true) }
        assertThat(firedAt).containsExactly(3, 7).inOrder()
    }

    @Test
    fun `defaults require ninety seconds of stable playback and tolerate a three second gap`() {
        assertThat(LiveRecoveryBudgetRefill.DEFAULT_STABLE_INTERVAL_MS).isEqualTo(90_000L)
        assertThat(LiveRecoveryBudgetRefill.DEFAULT_MAX_TICK_GAP_MS).isEqualTo(3_000L)
        val refill = LiveRecoveryBudgetRefill()
        var fired = -1L
        var now = 0L
        while (now <= 100_000L && fired < 0L) {
            if (refill.onTick(now, budgetSpent = true, healthy = true)) fired = now
            now += 1_000L
        }
        assertThat(fired).isEqualTo(90_000L)
    }

    // ---- LiveMpegTsEndRecovery rearm ----

    @Test
    fun `rearm is a no-op before any attempt and keeps the first end eligible`() {
        val recovery = LiveMpegTsEndRecovery()
        recovery.rearm()
        assertThat(recovery.hasAttempted).isFalse()
        assertThat(recovery.onEnded(0L, eligible = true)).isTrue()
    }

    @Test
    fun `second end is blocked until rearm and rearm allows exactly one more refresh`() {
        val recovery = LiveMpegTsEndRecovery()
        assertThat(recovery.onEnded(0L, eligible = true)).isTrue()
        assertThat(recovery.evaluate(0L, true, false)).isEqualTo(StartupRefreshGate.Action.WAIT)
        assertThat(recovery.evaluate(500L, true, false)).isEqualTo(StartupRefreshGate.Action.READY)
        assertThat(recovery.onEnded(1_000L, eligible = true)).isFalse()
        recovery.rearm()
        assertThat(recovery.onEnded(2_000L, eligible = true)).isTrue()
        assertThat(recovery.evaluate(2_000L, true, false)).isEqualTo(StartupRefreshGate.Action.WAIT)
        assertThat(recovery.evaluate(2_500L, true, false)).isEqualTo(StartupRefreshGate.Action.READY)
        assertThat(recovery.onEnded(3_000L, eligible = true)).isFalse()
    }

    @Test
    fun `reset clears an abandoned state so a later rearm works again`() {
        val recovery = LiveMpegTsEndRecovery()
        recovery.onEnded(0L, eligible = true)
        assertThat(recovery.evaluate(25_000L, true, true)).isEqualTo(StartupRefreshGate.Action.GIVE_UP)
        assertThat(recovery.abandoned).isTrue()
        recovery.reset(preserveAttempt = true)
        assertThat(recovery.abandoned).isFalse()
        assertThat(recovery.hasAttempted).isTrue()
        recovery.rearm()
        assertThat(recovery.hasAttempted).isFalse()
    }

    @Test
    fun `an evaluate with no refresh in flight keeps waiting and never abandons`() {
        val recovery = LiveMpegTsEndRecovery()
        assertThat(recovery.evaluate(1_000_000L, true, true)).isEqualTo(StartupRefreshGate.Action.WAIT)
        assertThat(recovery.abandoned).isFalse()
        assertThat(recovery.isPending).isFalse()
    }

    // ---- canRecoverLiveMpegTsEnd edge inputs ----

    private val live = StreamInfo("https://example.test/live.ts", playbackContentKind = PlaybackContentKind.LIVE)

    private fun eligible(info: StreamInfo?) = canRecoverLiveMpegTsEnd(
        info, ResolvedStreamType.MPEG_TS_LIVE,
        playbackStarted = true, playWhenReady = true, hasIndependentSourceOwner = false, retryPending = false
    )

    @Test
    fun `scheme matching is case insensitive`() {
        assertThat(eligible(live.copy(url = "HTTPS://example.test/live.ts"))).isTrue()
        assertThat(eligible(live.copy(url = "Http://example.test/live.ts"))).isTrue()
        assertThat(eligible(live.copy(url = "FTP://example.test/live.ts"))).isFalse()
    }

    @Test
    fun `a url without a scheme or with spaces is not eligible`() {
        assertThat(eligible(live.copy(url = "example.test/live.ts"))).isFalse()
        assertThat(eligible(live.copy(url = "http://example.test/my live.ts"))).isFalse()
    }

    // ---- isQualityConnectionTypeChange ----

    @Test
    fun `every pair of connection types is a change exactly when the types differ`() {
        for (previous in PlaybackConnectionType.entries) {
            for (current in PlaybackConnectionType.entries) {
                assertThat(isQualityConnectionTypeChange(previous, current)).isEqualTo(previous != current)
            }
        }
    }

    @Test
    fun `a null previous type is a change for every current type`() {
        for (current in PlaybackConnectionType.entries) {
            assertThat(isQualityConnectionTypeChange(null, current)).isTrue()
        }
    }
}
