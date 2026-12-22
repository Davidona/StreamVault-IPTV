package com.streamvault.player.streamcheck

import java.nio.ByteBuffer

/**
 * True only for a frame that is dark everywhere and has no structure: a night scene, a dim logo or a clock in a
 * corner all make it false. [rgba] holds [pixels] pixels of 4 bytes each.
 */
internal fun isUniformlyBlack(rgba: ByteBuffer, pixels: Int): Boolean {
    if (pixels <= 0) return false
    val histogram = IntArray(256)
    for (index in 0 until pixels) {
        val offset = index * 4
        val r = rgba.get(offset).toInt() and 0xFF
        val g = rgba.get(offset + 1).toInt() and 0xFF
        val b = rgba.get(offset + 2).toInt() and 0xFF
        // The brightest channel, not luma: saturated blue on black has almost no luma but is plainly visible.
        histogram[maxOf(r, g, b)]++
    }
    val ignored = pixels / IGNORED_PIXEL_SHARE
    val darkest = percentileEdge(histogram, ignored, 0..255)
    val brightest = percentileEdge(histogram, ignored, 255 downTo 0)
    return brightest <= MAX_BLACK_LEVEL && brightest - darkest <= MAX_BLACK_SPREAD
}

/** First level, walking [levels], after more than [ignored] pixels. A few stray pixels are compression noise. */
private fun percentileEdge(histogram: IntArray, ignored: Int, levels: IntProgression): Int {
    var seen = 0
    for (level in levels) {
        seen += histogram[level]
        if (seen > ignored) return level
    }
    return levels.last
}

/** Video black is 16 when a device does not expand it to 0, plus a little encoder noise. */
private const val MAX_BLACK_LEVEL = 28
private const val MAX_BLACK_SPREAD = 10
private const val IGNORED_PIXEL_SHARE = 5_000

/** Collects the judged frames of one stream. Written on the frame thread, read on the main thread. */
internal class BlackFrameDetector {
    @Volatile var visibleSamples = 0
        private set

    @Volatile var blackSamples = 0
        private set

    @Volatile var blackSpanMs = 0L
        private set

    private var firstBlackAtMs = 0L

    fun onFrame(black: Boolean, atMs: Long) {
        if (!black) {
            visibleSamples++
            return
        }
        if (blackSamples == 0) firstBlackAtMs = atMs
        blackSamples++
        blackSpanMs = atMs - firstBlackAtMs
    }
}
