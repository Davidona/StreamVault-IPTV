package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Text on the hero and poster scrims sits over artwork we do not control, so the worst case is
 * artwork of the opposite brightness to the text: black under dark ink, white under light ink.
 */
class HeroScrimContrastTest {
    private val allThemeIds = listOf(
        AppPalette.CLASSIC_BLUE_ID, AppPalette.M3_PURPLE_ID, AppPalette.LIGHT_ID,
        AppPalette.FOREST_ID, AppPalette.SUNSET_ID, AppPalette.OCEAN_ID,
        AppPalette.ROSE_ID, AppPalette.AMOLED_BLACK_ID, AppPalette.VINTAGE_ID,
    )

    private fun contrast(a: Color, b: Color): Float =
        (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

    private fun worstArtwork(palette: AppPalette): Color = if (palette.isLight) Color.Black else Color.White

    @Test
    fun posterCaptionScrimHoldsOverWorstArtwork() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id)
            val scrim = palette.heroBottom.compositeOver(worstArtwork(palette))
            mapOf("TextPrimary" to palette.textPrimary, "TextSecondary" to palette.textSecondary).forEach { (name, ink) ->
                val ratio = contrast(ink, scrim)
                println("POSTER_SCRIM $id $name=$ratio")
                assertTrue("$id $name over HeroBottom on worst artwork $ratio", ratio >= 4.5f)
            }
        }
    }

    @Test
    fun lightHeroStartHoldsDarkInkOverBlackArtwork() {
        allThemeIds.map { AppPalette.forTheme(it) }.filter { it.isLight }.forEach { palette ->
            val start = palette.heroTop.compositeOver(Color.Black)
            val primary = contrast(palette.textPrimary, start)
            val secondary = contrast(palette.textSecondary, start)
            println("HERO_START light TextPrimary=$primary TextSecondary=$secondary")
            assertTrue("title ink over hero start $primary", primary >= 3f)
            assertTrue("meta ink over hero start $secondary", secondary >= 4.5f)
        }
    }
}
