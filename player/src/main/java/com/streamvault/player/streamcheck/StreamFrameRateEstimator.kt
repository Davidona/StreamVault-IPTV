package com.streamvault.player.streamcheck

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Frame rate from the presentation times of the frames that were shown, not from what the stream header claims.
 *
 * A device that cannot keep up drops frames, which makes some gaps two or three times as long. The shorter gaps are
 * the real frame distance, so the rate comes from those and not from the number of frames per second of wall time.
 *
 * Written on the playback thread, read on the player's own thread.
 */
internal class StreamFrameRateEstimator {
    private val gapsUs = ArrayList<Long>()
    private var lastTimeUs: Long? = null

    /** Whole frames per second (29.97 is 30), or null until enough evenly spaced frames were seen. */
    val framesPerSecond: Int?
        @Synchronized get() {
            if (gapsUs.size < MIN_GAPS) return null
            val shortGap = gapsUs.sorted()[gapsUs.size / 4]
            // Broadcasters round frame times to a millisecond or so: the average of the similar gaps evens that out.
            val similar = gapsUs.filter { abs(it - shortGap) <= shortGap / 4 }
            if (similar.size < MIN_GAPS / 2) return null
            return (1_000_000.0 / similar.average()).roundToInt().takeIf { it in PLAUSIBLE_FPS }
        }

    @Synchronized
    fun onFrame(presentationTimeUs: Long) {
        val gap = lastTimeUs?.let { presentationTimeUs - it }
        lastTimeUs = presentationTimeUs
        // Zero, backwards or a long way forward is a jump in the stream's clock, not a frame distance.
        if (gap == null || gap !in 1L..MAX_GAP_US || gapsUs.size >= MAX_GAPS) return
        gapsUs += gap
    }

    internal companion object {
        const val MIN_GAPS = 12
        private const val MAX_GAPS = 600
        private const val MAX_GAP_US = 500_000L
        private val PLAUSIBLE_FPS = 5..130
    }
}
