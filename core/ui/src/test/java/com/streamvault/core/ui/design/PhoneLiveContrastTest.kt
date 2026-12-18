package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Text, badge and progress pairs used by the phone layouts of Live TV, the Guide and Sports, checked in every theme
 * (UI rules 7, 8 and 11). Those screens read the browsing palette.
 */
class PhoneLiveContrastTest {
    private val allThemeIds = listOf(
        AppPalette.CLASSIC_BLUE_ID, AppPalette.M3_PURPLE_ID, AppPalette.LIGHT_ID,
        AppPalette.FOREST_ID, AppPalette.SUNSET_ID, AppPalette.OCEAN_ID,
        AppPalette.ROSE_ID, AppPalette.AMOLED_BLACK_ID, AppPalette.VINTAGE_ID,
    )

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    private fun check(id: String, pair: String, ink: Color, fill: Color, minimum: Float) {
        val ratio = contrast(ink, fill)
        println("PHONE-LIVE $id $pair=$ratio")
        assertTrue("$id $pair $ratio < $minimum", ratio >= minimum)
    }

    /** Channel rows, guide cards, event cards and the sheets: primary and secondary text on every fill they sit on. */
    @Test
    fun textOnEverySurfaceAcrossThemes() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id).forBrowsing()
            val fills = mapOf(
                "Canvas" to palette.canvas,
                "Surface" to palette.surface,
                "SurfaceElevated" to palette.surfaceElevated,
                "SurfaceEmphasis" to palette.surfaceEmphasis,
                "SurfaceAccent" to palette.surfaceAccent,
                "ControlContainer" to palette.controlContainer,
            )
            fills.forEach { (name, fill) ->
                check(id, "TextPrimary/$name", palette.textPrimary, fill, 4.5f)
                check(id, "TextSecondary/$name", palette.textSecondary, fill, 4.5f)
            }
            check(id, "OnSelectedContainer/SelectedContainer", palette.onSelectedContainer, palette.selectedContainer, 4.5f)
            check(id, "OnPrimary/Brand", palette.onPrimary, palette.brand, 4.5f)
        }
    }

    /** "Live" and "Catch up" badges: a solid status fill with black or white ink, whichever reads. */
    @Test
    fun badgeInkOnStatusFillsAcrossThemes() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id).forBrowsing()
            check(id, "ContentOn/Live", contentOnColor(palette.live), palette.live, 4.5f)
            check(id, "ContentOn/Brand", contentOnColor(palette.brand), palette.brand, 4.5f)
        }
    }

    /** Programme progress bars and loading indicators against what they are drawn on (non-text: 3:1). */
    @Test
    fun progressAgainstTrackAcrossThemes() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id).forBrowsing()
            check(id, "Info/SurfaceEmphasis", palette.info, palette.surfaceEmphasis, 3f)
            check(id, "Brand/SurfaceEmphasis", palette.brand, palette.surfaceEmphasis, 3f)
            check(id, "Brand/Canvas", palette.brand, palette.canvas, 3f)
        }
    }
}
