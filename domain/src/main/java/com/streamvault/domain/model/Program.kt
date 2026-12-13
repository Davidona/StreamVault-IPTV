package com.streamvault.domain.model

data class Program(
    val id: Long = 0,
    val channelId: String,
    val title: String,
    val description: String = "",
    val startTime: Long = 0L,
    val endTime: Long = 0L,
    val lang: String = "",
    val rating: String? = null,
    val imageUrl: String? = null,
    val genre: String? = null,
    val category: String? = null,
    val hasArchive: Boolean = false,
    val isNowPlaying: Boolean = false,
    val providerId: Long = 0L
) {
    val durationMinutes: Int
        get() = ((endTime - startTime) / 60000).toInt()

    fun progressPercent(currentTimeMillis: Long = System.currentTimeMillis()): Float {
        if (endTime <= startTime || currentTimeMillis < startTime) return 0f
        if (currentTimeMillis >= endTime) return 1f
        return ((currentTimeMillis - startTime).toFloat() / (endTime - startTime).toFloat()).coerceIn(0f, 1f)
    }
}

private const val MILLIS_PER_MINUTE = 60_000L

/** Moves the programme by [minutes] (negative = earlier); returns `this` when there is nothing to shift. */
fun Program.shiftedByMinutes(minutes: Int): Program =
    if (minutes == 0) this
    else copy(
        startTime = startTime + minutes * MILLIS_PER_MINUTE,
        endTime = endTime + minutes * MILLIS_PER_MINUTE
    )

/** True when the programme overlaps `[windowStart, windowEnd)` using the same rule as the guide SQL queries. */
fun Program.overlapsWindow(windowStart: Long, windowEnd: Long): Boolean =
    endTime > windowStart && startTime < windowEnd

/**
 * Window in stored time that covers every programme landing in `[startTime, endTime)` once it is moved by
 * one of [shiftMinutes] (a programme stored at `t` shows at `t + shift`): `[startTime - maxShift, endTime - minShift]`.
 * With no shifts, or only zeros, this is the requested window unchanged.
 */
fun storedGuideWindow(startTime: Long, endTime: Long, shiftMinutes: Collection<Int>): Pair<Long, Long> {
    if (shiftMinutes.isEmpty()) return startTime to endTime
    return (startTime - shiftMinutes.max() * MILLIS_PER_MINUTE) to (endTime - shiftMinutes.min() * MILLIS_PER_MINUTE)
}
