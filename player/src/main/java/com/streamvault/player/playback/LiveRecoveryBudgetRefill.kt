package com.streamvault.player.playback

/**
 * Re-arms one-shot live recoveries after sustained healthy playback.
 *
 * A live tune can last hours, so a recovery budget of "one per tune" turns the second, unrelated
 * incident into a terminal stop. The budget is refilled only after [stableIntervalMs] of
 * uninterrupted healthy playback following the spent recovery, so a source that keeps failing is
 * still limited to one recovery per interval and can never loop rapidly. Use a monotonic clock.
 */
internal class LiveRecoveryBudgetRefill(
    private val stableIntervalMs: Long = DEFAULT_STABLE_INTERVAL_MS,
    private val maxTickGapMs: Long = DEFAULT_MAX_TICK_GAP_MS
) {
    private var healthySinceMs: Long? = null
    private var lastHealthyTickMs: Long? = null

    /**
     * Returns true exactly once when a spent budget has seen [stableIntervalMs] of continuous
     * healthy playback; the caller then re-arms its recoveries. Any unhealthy tick, or a gap in
     * observation longer than [maxTickGapMs], restarts the wait.
     */
    fun onTick(nowMs: Long, budgetSpent: Boolean, healthy: Boolean): Boolean {
        if (!budgetSpent || !healthy) {
            reset()
            return false
        }
        val lastTick = lastHealthyTickMs
        if (lastTick == null || nowMs - lastTick > maxTickGapMs || nowMs < lastTick) {
            healthySinceMs = nowMs
        }
        lastHealthyTickMs = nowMs
        val since = healthySinceMs ?: nowMs
        if (nowMs - since < stableIntervalMs) return false
        reset()
        return true
    }

    fun reset() {
        healthySinceMs = null
        lastHealthyTickMs = null
    }

    companion object {
        const val DEFAULT_STABLE_INTERVAL_MS = 90_000L
        const val DEFAULT_MAX_TICK_GAP_MS = 3_000L
    }
}
