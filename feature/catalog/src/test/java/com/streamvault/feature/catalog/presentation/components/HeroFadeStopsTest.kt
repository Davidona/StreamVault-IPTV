package com.streamvault.feature.catalog.presentation.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeroFadeStopsTest {
    @Test
    fun fadeIsOpaqueThenFallsMonotonicallyToTransparent() {
        val stops = heroFadeStops(opaqueUntil = 0.7f, mirrored = false)
        assertEquals(1f, stops.first().second.alpha, 0f)
        assertEquals(0f, stops.last().second.alpha, 0f)
        assertEquals(1f, stops.last().first, 0f)
        assertTrue(stops.toList().zipWithNext().all { (a, b) -> b.first >= a.first && b.second.alpha <= a.second.alpha })
    }

    @Test
    fun easeStartsAndEndsGentlyInsteadOfAtLinearSlope() {
        val stops = heroFadeStops(opaqueUntil = 0.5f, mirrored = false)
        val firstDrop = stops[1].second.alpha - stops[2].second.alpha
        val middleDrop = stops[5].second.alpha - stops[6].second.alpha
        assertTrue("first step $firstDrop should be much smaller than middle $middleDrop", firstDrop < middleDrop / 5f)
    }

    @Test
    fun mirroredStopsAreAscendingAndMatchTheForwardMaskReflected() {
        val forward = heroFadeStops(0.6f, mirrored = false)
        val mirrored = heroFadeStops(0.6f, mirrored = true)
        assertTrue(mirrored.toList().zipWithNext().all { (a, b) -> b.first >= a.first })
        assertEquals(forward.size, mirrored.size)
        forward.forEachIndexed { index, (position, color) ->
            val reflected = mirrored[mirrored.size - 1 - index]
            assertEquals(1f - position, reflected.first, 1e-6f)
            assertEquals(color.alpha, reflected.second.alpha, 0f)
        }
    }

    @Test
    fun edgeFadeRunsFromTransparentToCanvasAtTheBottomAndBackAtTheTop() {
        val canvas = androidx.compose.ui.graphics.Color(0xFF0A101F)
        val bottom = heroEdgeFadeStops(canvas, fadesIn = true)
        val top = heroEdgeFadeStops(canvas, fadesIn = false)
        assertEquals(0f, bottom.first().second.alpha, 0f)
        assertEquals(1f, bottom.last().second.alpha, 0f)
        assertEquals(1f, top.first().second.alpha, 0f)
        assertEquals(0f, top.last().second.alpha, 0f)
        assertTrue(bottom.toList().zipWithNext().all { (a, b) -> b.second.alpha >= a.second.alpha })
        assertTrue(bottom.all { it.second.red == canvas.red && it.second.green == canvas.green })
    }
}
