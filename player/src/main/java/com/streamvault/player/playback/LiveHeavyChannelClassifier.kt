package com.streamvault.player.playback

/**
 * Decides, from what a live HLS session actually measured, whether a channel is "heavy"
 * (real UHD or very high bitrate) so Auto can use the larger live buffer next time.
 * Pure so the thresholds and the hysteresis are unit-testable.
 */
internal object LiveHeavyChannelClassifier {
    enum class Decision { NONE, MARK_HEAVY, CLEAR_HEAVY }

    const val MARK_AFTER_SECONDS = 20L
    const val CLEAR_AFTER_SECONDS = 60L
    const val HEAVY_MIN_HEIGHT = 2160
    const val MARK_MIN_BITRATE_BPS = 12_000_000L
    const val CLEAR_MAX_BITRATE_BPS = 8_000_000L

    /**
     * @param playbackSeconds seconds spent READY and playing in this session
     * @param heightPx decoded video height, 0 when unknown
     * @param measuredBitrateBps media bitrate of the whole stream (see [MediaBitrateAccumulator]),
     *   0 until enough media has been loaded
     * @param remembered whether the channel is currently remembered as heavy
     */
    fun decide(
        playbackSeconds: Long,
        heightPx: Int,
        measuredBitrateBps: Long,
        remembered: Boolean
    ): Decision {
        val looksHeavy = heightPx >= HEAVY_MIN_HEIGHT || measuredBitrateBps >= MARK_MIN_BITRATE_BPS
        if (!remembered) {
            return if (playbackSeconds >= MARK_AFTER_SECONDS && looksHeavy) Decision.MARK_HEAVY else Decision.NONE
        }
        val clearlyLight = heightPx in 1 until HEAVY_MIN_HEIGHT && measuredBitrateBps < CLEAR_MAX_BITRATE_BPS
        return if (playbackSeconds >= CLEAR_AFTER_SECONDS && clearlyLight) Decision.CLEAR_HEAVY else Decision.NONE
    }
}

/**
 * Media bitrate of what the player itself loaded: segment bytes over the media time they hold.
 *
 * Network throughput is the wrong measure here: catching up after a stall or filling the buffer
 * downloads at line speed, and neighbor preloads share the byte counter. Only the playing item's
 * media loads reach this. Bytes of every track count (muxed or separate audio), but only the
 * main/video timeline counts as duration, so separate audio renditions are not counted twice.
 */
internal class MediaBitrateAccumulator {
    private var bytes = 0L
    private var mediaMs = 0L

    fun reset() {
        bytes = 0L
        mediaMs = 0L
    }

    /** One completed media load. [countsDuration] is true for the main or video track. */
    fun add(bytesLoaded: Long, mediaStartMs: Long, mediaEndMs: Long, countsDuration: Boolean) {
        if (bytesLoaded <= 0L) return
        bytes += bytesLoaded
        if (countsDuration && mediaStartMs >= 0L && mediaEndMs > mediaStartMs) {
            mediaMs += mediaEndMs - mediaStartMs
        }
    }

    /** Bits per second, or 0 until at least [MIN_MEDIA_MS] of media has been loaded. */
    val bitrateBps: Long
        get() = if (mediaMs < MIN_MEDIA_MS) 0L else bytes * 8_000L / mediaMs

    companion object {
        const val MIN_MEDIA_MS = 10_000L
    }
}
