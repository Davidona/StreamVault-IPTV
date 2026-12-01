package com.streamvault.data.platform

import android.os.Build

/** A planned dataSync foreground-service interval, in epoch milliseconds. */
internal data class DataSyncInterval(val startMs: Long, val endMs: Long)

/**
 * Projects Android 15's dataSync limit (6 h per 24 h for apps targeting API 35+, shared by all
 * dataSync services, reset when the user brings the app to the foreground) over the recordings
 * that are already planned, assuming the app stays in the background from now on.
 *
 * The projection is deliberately simple and conservative:
 * - overlapping recordings share one service, so planned intervals are merged (union);
 * - a 24 h window starts at the first service start and is only rolled over at an interval start;
 * - once the allowance is used up, the rest of that interval is lost (Android calls onTimeout).
 * Downloads are not projected: on API 34+ they run as user-initiated jobs outside this budget.
 */
internal object DataSyncTimeAllowance {
    const val LIMIT_MS: Long = DataSyncQuotaLedger.DEFAULT_MAX_QUOTA_MS
    const val WINDOW_MS: Long = DataSyncQuotaLedger.DEFAULT_WINDOW_MS

    /** The limit only exists on Android 15+ (the app targets API 35+). */
    fun appliesTo(sdkInt: Int): Boolean = sdkInt >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    /**
     * True when part of [target] is projected to fall after the allowance runs out.
     *
     * @param others other planned or running recordings (their windows, not yet clipped).
     * @param ledger the persisted accumulator: consumption already charged in the current window.
     */
    fun wouldExceed(
        target: DataSyncInterval,
        others: List<DataSyncInterval>,
        nowMs: Long,
        ledger: DataSyncQuotaSnapshot? = null,
        limitMs: Long = LIMIT_MS,
        windowMs: Long = WINDOW_MS
    ): Boolean {
        val clippedTarget = target.clipTo(nowMs) ?: return false
        val merged = (others.mapNotNull { it.clipTo(nowMs) } + clippedTarget)
            .filter { it.startMs < clippedTarget.endMs }
            .sortedBy { it.startMs }
            .fold(mutableListOf<DataSyncInterval>()) { acc, interval ->
                val last = acc.lastOrNull()
                if (last != null && interval.startMs <= last.endMs) {
                    acc[acc.lastIndex] = DataSyncInterval(last.startMs, maxOf(last.endMs, interval.endMs))
                } else {
                    acc += interval
                }
                acc
            }

        var windowStartMs: Long? = ledger
            ?.windowStartedAtMs
            ?.takeIf { it > 0L && nowMs - it < windowMs }
        var usedMs = if (windowStartMs != null) ledger?.consumedMs?.coerceAtLeast(0L) ?: 0L else 0L

        for (interval in merged) {
            val currentWindowStart = windowStartMs
            if (currentWindowStart == null || interval.startMs - currentWindowStart >= windowMs) {
                windowStartMs = interval.startMs
                usedMs = 0L
            }
            val availableMs = (limitMs - usedMs).coerceAtLeast(0L)
            val durationMs = interval.endMs - interval.startMs
            if (durationMs > availableMs) {
                val cutAtMs = interval.startMs + availableMs
                if (clippedTarget.endMs > cutAtMs && clippedTarget.startMs < interval.endMs) return true
                usedMs = limitMs
            } else {
                usedMs += durationMs
            }
        }
        return false
    }

    private fun DataSyncInterval.clipTo(nowMs: Long): DataSyncInterval? {
        val start = maxOf(startMs, nowMs)
        return if (endMs > start) DataSyncInterval(start, endMs) else null
    }
}
