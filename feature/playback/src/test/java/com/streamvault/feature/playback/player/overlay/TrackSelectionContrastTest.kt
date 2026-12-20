package com.streamvault.feature.playback.player.overlay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.streamvault.core.ui.design.AppPalette
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text and focus ring of the Video Quality, audio and subtitle menus, which sit on SurfaceElevated. */
class TrackSelectionContrastTest {
    private val themeIds = listOf(
        AppPalette.CLASSIC_BLUE_ID, AppPalette.M3_PURPLE_ID, AppPalette.LIGHT_ID,
        AppPalette.FOREST_ID, AppPalette.SUNSET_ID, AppPalette.OCEAN_ID,
        AppPalette.ROSE_ID, AppPalette.AMOLED_BLACK_ID, AppPalette.VINTAGE_ID
    )

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    @Test
    fun menuRowsReadInEveryTheme() {
        val failures = mutableListOf<String>()
        themeIds.forEach { id ->
            val palette = AppPalette.forTheme(id)
            val selected = palette.brand.copy(alpha = 0.2f).compositeOver(palette.surfaceElevated)
            listOf(
                Triple("textPrimary/surfaceElevated", contrast(palette.textPrimary, palette.surfaceElevated), 4.5f),
                Triple("textSecondary/surfaceElevated", contrast(palette.textSecondary, palette.surfaceElevated), 4.5f),
                Triple("textPrimary/selected row", contrast(palette.textPrimary, selected), 4.5f),
                Triple("textPrimary/surfaceEmphasis (focused)", contrast(palette.textPrimary, palette.surfaceEmphasis), 4.5f),
                Triple("focus ring/surfaceElevated", contrast(palette.focus, palette.surfaceElevated), 3f),
                Triple("focus ring/surfaceEmphasis", contrast(palette.focus, palette.surfaceEmphasis), 3f)
            ).forEach { (pair, ratio, minimum) ->
                println("TRACK-MENU $id $pair=$ratio")
                if (ratio < minimum) failures += "$id $pair $ratio < $minimum"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
