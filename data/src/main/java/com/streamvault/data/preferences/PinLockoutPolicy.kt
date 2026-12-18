package com.streamvault.data.preferences

/**
 * A PIN lockout as persisted. [startWallMs] is a fallback only: the wall clock can be changed by
 * the user, so within one boot the monotonic [startElapsedMs] decides.
 */
internal data class PinLockoutRecord(
    val startWallMs: Long,
    val startElapsedMs: Long,
    /** Value of Settings.Global.BOOT_COUNT at lockout start, or [UNKNOWN_BOOT_COUNT]. */
    val bootCount: Int,
    val durationMs: Long
) {
    companion object {
        const val UNKNOWN_BOOT_COUNT = -1
    }
}

/**
 * Pure, clock-injectable lockout arithmetic.
 *
 * - Same boot: remaining = duration - (elapsedNow - startElapsed). Immune to wall-clock changes.
 * - After a reboot the monotonic clock is meaningless, so fall back to the wall clock. A wall clock
 *   that went backwards is treated as still locked for the full duration (never longer, so a
 *   clock jump cannot extend the lockout beyond the configured duration).
 */
internal object PinLockoutPolicy {

    fun isSameBoot(record: PinLockoutRecord, nowElapsedMs: Long, currentBootCount: Int): Boolean {
        if (nowElapsedMs < record.startElapsedMs) return false
        if (record.bootCount != PinLockoutRecord.UNKNOWN_BOOT_COUNT &&
            currentBootCount != PinLockoutRecord.UNKNOWN_BOOT_COUNT
        ) {
            return record.bootCount == currentBootCount
        }
        return true
    }

    fun remainingMs(
        record: PinLockoutRecord,
        nowWallMs: Long,
        nowElapsedMs: Long,
        currentBootCount: Int
    ): Long {
        val used = if (isSameBoot(record, nowElapsedMs, currentBootCount)) {
            nowElapsedMs - record.startElapsedMs
        } else {
            val wallDelta = nowWallMs - record.startWallMs
            if (wallDelta < 0L) 0L else wallDelta
        }
        return (record.durationMs - used).coerceIn(0L, record.durationMs)
    }
}
