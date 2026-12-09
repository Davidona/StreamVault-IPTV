package com.streamvault.feature.catalog.presentation.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.streamvault.core.ui.design.AppPalette
import org.junit.Assert.assertTrue
import org.junit.Test

class VodHeroInkContrastTest {
    private val allThemeIds = listOf(
        AppPalette.CLASSIC_BLUE_ID, AppPalette.M3_PURPLE_ID, AppPalette.LIGHT_ID,
        AppPalette.FOREST_ID, AppPalette.SUNSET_ID, AppPalette.OCEAN_ID,
        AppPalette.ROSE_ID, AppPalette.AMOLED_BLACK_ID, AppPalette.VINTAGE_ID,
    )

    private fun contrast(first: Color, second: Color): Float =
        (maxOf(first.luminance(), second.luminance()) + 0.05f) / (minOf(first.luminance(), second.luminance()) + 0.05f)

    // Without a backdrop the copy follows the theme and sits on the elevated surface (with one it is white on the
    // darkened layer, see VodHeroScrimContrastTest). Canvas is checked too because the bottom fade lands on it.
    @Test
    fun heroCopyHoldsFourPointFiveOnItsSurfaceInEveryTheme() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id)
            mapOf("Canvas" to palette.canvas, "SurfaceElevated" to palette.surfaceElevated).forEach { (surface, fill) ->
                mapOf("TextPrimary" to palette.textPrimary, "TextSecondary" to palette.textSecondary).forEach { (ink, color) ->
                    val ratio = contrast(color, fill)
                    println("HERO $id $ink/$surface=$ratio")
                    assertTrue("$id $ink/$surface was $ratio", ratio >= 4.5f)
                }
            }
        }
    }
}
