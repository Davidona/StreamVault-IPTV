package com.streamvault.feature.catalog.presentation.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothBlurTest {
    private fun gray(value: Int) = (0xFF shl 24) or (value shl 16) or (value shl 8) or value
    private fun channel(pixel: Int) = pixel and 0xFF

    @Test
    fun flatImageStaysFlatIncludingEdges() {
        val pixels = IntArray(20 * 12) { gray(90) }
        blurArgb(pixels, 20, 12, radius = 5)
        assertTrue(pixels.all { channel(it) == 90 })
    }

    @Test
    fun hardEdgeBecomesAMonotonicRampWithoutOvershoot() {
        val width = 40
        val pixels = IntArray(width) { if (it < width / 2) gray(0) else gray(255) }
        blurArgb(pixels, width, 1, radius = 4)
        val values = pixels.map(::channel)
        assertEquals(values.sorted(), values)
        assertTrue("no pixel stays at the old edge value next to the edge", values[width / 2 - 1] > 0 && values[width / 2] < 255)
        assertTrue(values.first() == 0 && values.last() == 255)
    }

    @Test
    fun blurKeepsTheAverageBrightnessWithinRounding() {
        val width = 32
        val height = 18
        val pixels = IntArray(width * height) { gray(if ((it % width + it / width) % 2 == 0) 20 else 220) }
        val before = pixels.sumOf { channel(it) } / pixels.size
        blurArgb(pixels, width, height, radius = 3)
        val after = pixels.sumOf { channel(it) } / pixels.size
        assertTrue("average moved from $before to $after", kotlin.math.abs(before - after) <= 6)
    }
}
