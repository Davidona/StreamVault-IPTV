package com.streamvault.feature.catalog.presentation.components

import android.graphics.Bitmap
import coil3.size.Size
import coil3.transform.Transformation

/**
 * Gaussian-like blur for a small bitmap: [BLUR_PASSES] box passes per axis. It runs once per image in Coil's decode
 * pipeline (off the main thread, memory-cached with the result), so drawing costs the same as a plain bitmap and
 * the GPU runs no blur pass (P3). The bitmap must be small, so the cost stays a few milliseconds.
 */
internal class SmoothBlurTransformation(private val radius: Int) : Transformation() {
    override val cacheKey: String = "smooth_blur_$radius"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val output = input.copy(Bitmap.Config.ARGB_8888, true)
        val pixels = IntArray(output.width * output.height)
        output.getPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
        blurArgb(pixels, output.width, output.height, radius)
        output.setPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
        return output
    }
}

private const val BLUR_PASSES = 3

/** Blurs [pixels] (ARGB, row-major) in place. Edges repeat the border pixel, so no dark or transparent rim appears. */
internal fun blurArgb(pixels: IntArray, width: Int, height: Int, radius: Int) {
    if (radius <= 0 || width == 0 || height == 0) return
    val scratch = IntArray(pixels.size)
    repeat(BLUR_PASSES) {
        for (row in 0 until height) blurLine(pixels, scratch, row * width, 1, width, radius)
        for (column in 0 until width) blurLine(scratch, pixels, column, width, height, radius)
    }
}

private fun blurLine(source: IntArray, target: IntArray, start: Int, step: Int, length: Int, radius: Int) {
    val window = 2 * radius + 1
    var alpha = 0
    var red = 0
    var green = 0
    var blue = 0
    for (offset in -radius..radius) {
        val pixel = source[start + step * offset.coerceIn(0, length - 1)]
        alpha += pixel ushr 24
        red += (pixel shr 16) and 0xFF
        green += (pixel shr 8) and 0xFF
        blue += pixel and 0xFF
    }
    for (index in 0 until length) {
        target[start + step * index] =
            ((alpha / window) shl 24) or ((red / window) shl 16) or ((green / window) shl 8) or (blue / window)
        val entering = source[start + step * (index + radius + 1).coerceAtMost(length - 1)]
        val leaving = source[start + step * (index - radius).coerceAtLeast(0)]
        alpha += (entering ushr 24) - (leaving ushr 24)
        red += ((entering shr 16) and 0xFF) - ((leaving shr 16) and 0xFF)
        green += ((entering shr 8) and 0xFF) - ((leaving shr 8) and 0xFF)
        blue += (entering and 0xFF) - (leaving and 0xFF)
    }
}
