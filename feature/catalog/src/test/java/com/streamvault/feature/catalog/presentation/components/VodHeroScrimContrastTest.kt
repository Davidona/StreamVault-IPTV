package com.streamvault.feature.catalog.presentation.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class VodHeroScrimContrastTest {
    private fun contrast(first: Color, second: Color): Float =
        (maxOf(first.luminance(), second.luminance()) + 0.05f) / (minOf(first.luminance(), second.luminance()) + 0.05f)

    // White artwork is the worst case under white text, in every theme: the text is fixed white over the backdrop.
    @Test
    fun whiteTextHoldsFourPointFiveOverWhiteArtworkUnderTheScrim() {
        val scrim = Color.Black.copy(alpha = HeroScrimAlpha).compositeOver(Color.White)
        val ratio = contrast(Color.White, scrim)
        assertTrue("white text over scrim on white artwork was $ratio", ratio >= 4.5f)
    }
}
