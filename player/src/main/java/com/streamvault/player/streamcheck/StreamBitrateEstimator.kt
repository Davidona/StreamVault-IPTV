package com.streamvault.player.streamcheck

/**
 * Bitrate of the stream itself: bytes received divided by the media time they contain.
 *
 * Bytes per second of wall time would be wrong here, because players and servers send the first seconds as fast as
 * the network allows. Media time does not care how fast it arrived.
 *
 * Segmented streams (HLS, DASH) report exact bytes and durations per segment; those win. For a continuous stream
 * the estimate comes from how far the buffered position moved while a number of bytes arrived.
 */
internal class StreamBitrateEstimator {
    private var segmentBytes = 0L
    private var segmentMs = 0L

    // Media time starts at zero, so the burst before the first reading counts as well.
    private var lastBytes = 0L
    private var lastBufferedMs = 0L
    private var streamBytes = 0L
    private var streamMs = 0L

    /** Media time the current estimate is based on. */
    val measuredMs: Long get() = if (segmentMs > 0L) segmentMs else streamMs

    /** Bits per second, or null until enough media was seen or when the result is not plausible for video. */
    val bitrateBps: Long?
        get() {
            val bytes = if (segmentMs > 0L) segmentBytes else streamBytes
            if (measuredMs < MIN_MEDIA_MS) return null
            return (bytes * 8_000L / measuredMs).takeIf { it in PLAUSIBLE_BPS }
        }

    fun onSegment(bytes: Long, durationMs: Long) {
        if (bytes <= 0L || durationMs <= 0L) return
        segmentBytes += bytes
        segmentMs += durationMs
    }

    /** [totalBytes] is a running total from the start of the stream; [bufferedMs] the media position up to which data has arrived. */
    fun onBuffered(totalBytes: Long, bufferedMs: Long) {
        if (bufferedMs <= 0L) return
        val step = bufferedMs - lastBufferedMs
        // A jump in the stream's clock: measure again from here.
        if (step < 0L || step > MAX_STEP_MS) {
            lastBytes = totalBytes
            lastBufferedMs = bufferedMs
            return
        }
        // Bytes without progress belong to the next step.
        if (step == 0L) return
        streamBytes += totalBytes - lastBytes
        streamMs += step
        lastBytes = totalBytes
        lastBufferedMs = bufferedMs
    }

    internal companion object {
        const val MIN_MEDIA_MS = 2_000L
        private const val MAX_STEP_MS = 20_000L
        private val PLAUSIBLE_BPS = 50_000L..150_000_000L
    }
}
