package com.streamvault.player.castbridge

import kotlin.math.roundToInt

/**
 * Downmixes interleaved 16-bit PCM to stereo (mono and stereo pass through). Channel orders are
 * the WAVE/Android ones Media3 decoders output: FL FR FC LFE BL BR (SL SR). LFE is dropped, centre
 * and surrounds are mixed in at -3 dB, and the sum is scaled and clipped to 16 bits.
 */
internal class StereoDownmixer(private val inputChannels: Int) {
    val outputChannels: Int = if (inputChannels <= 2) inputChannels.coerceAtLeast(1) else 2

    /** [left][input channel] and [right][input channel] gains. */
    private val matrix: Array<FloatArray>? = if (inputChannels <= 2) null else downmixMatrix(inputChannels)

    /** Returns the downmixed samples; [frames] = samples.size / inputChannels. */
    fun process(input: ShortArray): ShortArray {
        val gains = matrix ?: return input
        val frames = input.size / inputChannels
        val out = ShortArray(frames * 2)
        for (frame in 0 until frames) {
            val base = frame * inputChannels
            var left = 0f
            var right = 0f
            for (channel in 0 until inputChannels) {
                val sample = input[base + channel].toFloat()
                left += sample * gains[0][channel]
                right += sample * gains[1][channel]
            }
            out[frame * 2] = clip(left)
            out[frame * 2 + 1] = clip(right)
        }
        return out
    }

    private fun clip(value: Float): Short =
        value.coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat()).toInt().toShort()

    private companion object {
        const val SIDE = 0.7071f
        const val SCALE = 0.6f

        fun downmixMatrix(channels: Int): Array<FloatArray> {
            val left = FloatArray(channels)
            val right = FloatArray(channels)
            // Index roles for each layout: L, R, centre, LFE, left surrounds, right surrounds.
            val layout = when (channels) {
                3 -> Layout(c = 2)
                4 -> Layout(ls = intArrayOf(2), rs = intArrayOf(3))
                5 -> Layout(c = 2, ls = intArrayOf(3), rs = intArrayOf(4))
                6 -> Layout(c = 2, lfe = 3, ls = intArrayOf(4), rs = intArrayOf(5))
                7 -> Layout(c = 2, lfe = 3, ls = intArrayOf(5), rs = intArrayOf(6), back = 4)
                8 -> Layout(c = 2, lfe = 3, ls = intArrayOf(4, 6), rs = intArrayOf(5, 7))
                else -> null
            }
            if (layout == null) {
                // Unknown layout: even channels to the left, odd to the right.
                val perSide = (channels + 1) / 2
                for (channel in 0 until channels) {
                    if (channel % 2 == 0) left[channel] = SCALE * 2f / perSide else right[channel] = SCALE * 2f / perSide
                }
                return arrayOf(left, right)
            }
            left[0] = SCALE
            right[1] = SCALE
            layout.c?.let { left[it] = SIDE * SCALE; right[it] = SIDE * SCALE }
            layout.back?.let { left[it] = 0.5f * SCALE; right[it] = 0.5f * SCALE }
            val surroundGain = SIDE * SCALE / layout.ls.size.coerceAtLeast(1)
            layout.ls.forEach { left[it] = surroundGain }
            layout.rs.forEach { right[it] = surroundGain }
            return arrayOf(left, right)
        }
    }

    private class Layout(
        val c: Int? = null,
        @Suppress("unused") val lfe: Int? = null,
        val ls: IntArray = IntArray(0),
        val rs: IntArray = IntArray(0),
        val back: Int? = null
    )
}

/**
 * Lowers the sample rate of interleaved 16-bit PCM by a whole [factor]: a windowed-sinc low-pass,
 * then every [factor]th frame. Filter state and phase carry over between buffers.
 */
internal class PcmDecimator(private val channels: Int, private val factor: Int) {
    private val taps = FloatArray(TAPS_PER_FACTOR * factor + 1).also { kernel ->
        val middle = (kernel.size - 1) / 2
        val cutoff = CUTOFF / factor
        for (i in kernel.indices) {
            val x = 2.0 * Math.PI * cutoff * (i - middle)
            val sinc = if (i == middle) 1.0 else kotlin.math.sin(x) / x
            val window = 0.54 - 0.46 * kotlin.math.cos(2.0 * Math.PI * i / (kernel.size - 1))
            kernel[i] = (sinc * window).toFloat()
        }
        val sum = kernel.sum()
        for (i in kernel.indices) kernel[i] /= sum
    }

    /** The last frames of the input, newest at [position] - 1. */
    private val history = Array(channels) { FloatArray(taps.size) }
    private var position = 0

    /** How many input frames of the next buffer are dropped before the first one that is kept. */
    var framesUntilNext = 0
        private set

    fun process(input: ShortArray): ShortArray {
        val frames = input.size / channels
        val count = if (frames > framesUntilNext) (frames - framesUntilNext - 1) / factor + 1 else 0
        val out = ShortArray(count * channels)
        var written = 0
        for (frame in 0 until frames) {
            for (channel in 0 until channels) {
                history[channel][position] = input[frame * channels + channel].toFloat()
            }
            position = (position + 1) % taps.size
            if (framesUntilNext > 0) {
                framesUntilNext--
                continue
            }
            framesUntilNext = factor - 1
            for (channel in 0 until channels) {
                var sum = 0f
                for (i in taps.indices) sum += taps[i] * history[channel][(position + i) % taps.size]
                out[written++] = sum.coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat())
                    .roundToInt().toShort()
            }
        }
        return out
    }

    fun reset() {
        history.forEach { it.fill(0f) }
        position = 0
        framesUntilNext = 0
    }

    private companion object {
        const val TAPS_PER_FACTOR = 16
        /** Of the output rate: just under half of it. */
        const val CUTOFF = 0.45
    }
}

/**
 * Gives PCM frames continuous timestamps: each buffer follows the previous one by its frame
 * count, unless the decoder's timestamp jumps by more than [toleranceUs] (a seek or a gap in the
 * source), in which case the timeline re-anchors there.
 */
internal class PcmTimeline(private val toleranceUs: Long = 200_000L) {
    private var anchorUs = Long.MIN_VALUE
    private var framesSinceAnchor = 0L
    private var sampleRate = 0

    /** Returns the timestamp of a buffer of [frames] frames that the decoder stamped [timestampUs]. */
    fun place(timestampUs: Long, frames: Int, rate: Int): Long {
        if (rate != sampleRate || anchorUs == Long.MIN_VALUE) {
            anchor(timestampUs, rate)
        } else {
            val expected = anchorUs + framesSinceAnchor * 1_000_000L / sampleRate
            if (kotlin.math.abs(timestampUs - expected) > toleranceUs) anchor(timestampUs, rate)
        }
        val placed = anchorUs + framesSinceAnchor * 1_000_000L / sampleRate
        framesSinceAnchor += frames
        return placed
    }

    fun reset() {
        anchorUs = Long.MIN_VALUE
        framesSinceAnchor = 0L
    }

    private fun anchor(timestampUs: Long, rate: Int) {
        anchorUs = timestampUs
        framesSinceAnchor = 0L
        sampleRate = rate
    }
}
