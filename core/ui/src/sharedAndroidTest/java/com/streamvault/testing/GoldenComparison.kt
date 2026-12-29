package com.streamvault.testing

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import org.junit.Assert.assertEquals

/** Each emulator graphics driver rounds blended colours its own way, by a step or two of 255. Nobody can see that. */
private const val CHANNEL_TOLERANCE = 3

/** Pixels on the edge of a curve or a letter may round further. A real change moves many more than this. */
private const val STRAY_PIXELS = 150

/** Fails when [actual] differs from the reference picture by more than driver rounding, and says how much and where. */
fun assertMatchesGolden(name: String, expected: Bitmap, actual: Bitmap) {
    assertEquals("$name: a different size; reference pictures need a 1920x1080 TV image", expected.size(), actual.size())
    var different = 0
    var largest = 0
    var first = ""
    val expectedRow = IntArray(expected.width)
    val actualRow = IntArray(expected.width)
    for (y in 0 until expected.height) {
        expected.getPixels(expectedRow, 0, expected.width, 0, y, expected.width, 1)
        actual.getPixels(actualRow, 0, expected.width, 0, y, expected.width, 1)
        for (x in expectedRow.indices) {
            val distance = colorDistance(expectedRow[x], actualRow[x])
            if (distance > CHANNEL_TOLERANCE) {
                if (different == 0) first = "$x,$y"
                different++
                largest = max(largest, distance)
            }
        }
    }
    if (different > STRAY_PIXELS) {
        throw AssertionError("$name: $different pixels differ, by up to $largest of 255; the first is at $first")
    }
}

private fun Bitmap.size() = "${width}x$height"

private fun colorDistance(first: Int, second: Int): Int = maxOf(
    max(abs(Color.red(first) - Color.red(second)), abs(Color.green(first) - Color.green(second))),
    max(abs(Color.blue(first) - Color.blue(second)), abs(Color.alpha(first) - Color.alpha(second)))
)
