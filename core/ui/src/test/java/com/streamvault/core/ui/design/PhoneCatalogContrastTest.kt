package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Text and surface pairs used by the phone layouts of Home, Movies, Series, the detail pages, Search and
 * Favourites, checked in every theme (UI rules 7, 8 and 11).
 */
class PhoneCatalogContrastTest {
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

    private fun check(tag: String, id: String, pair: String, ink: Color, fill: Color, minimum: Float) {
        val ratio = contrast(ink, fill)
        println("$tag $id $pair=$ratio")
        assertTrue("$id $pair $ratio < $minimum", ratio >= minimum)
    }

    /** Browse screens (Home, Movies, Series, Search, Favourites) read the browsing palette. */
    @Test
    fun browseTextOnEverySurfaceAcrossThemes() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id).forBrowsing()
            val fills = mapOf(
                "Canvas" to palette.canvas,
                "Surface" to palette.surface,
                "SurfaceElevated" to palette.surfaceElevated,
                "SurfaceEmphasis" to palette.surfaceEmphasis,
                "ControlContainer" to palette.controlContainer,
            )
            fills.forEach { (name, fill) ->
                check("PHONE", id, "TextPrimary/$name", palette.textPrimary, fill, 4.5f)
                check("PHONE", id, "TextSecondary/$name", palette.textSecondary, fill, 4.5f)
            }
            check("PHONE", id, "OnSelectedContainer/SelectedContainer", palette.onSelectedContainer, palette.selectedContainer, 4.5f)
            check("PHONE", id, "OnPrimary/Brand", palette.onPrimary, palette.brand, 4.5f)
            // The incomplete-catalogue notice on Search is small text in the warning colour, on the page.
            check("PHONE", id, "Warning/Canvas", palette.warning, palette.canvas, 4.5f)
        }
    }

    /** Detail pages read the standard palette. */
    @Test
    fun detailTextOnEverySurfaceAcrossThemes() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id)
            val fills = mapOf(
                "Canvas" to palette.canvas,
                "SurfaceElevated" to palette.surfaceElevated,
                "SurfaceEmphasis" to palette.surfaceEmphasis,
                "SurfaceAccent" to palette.surfaceAccent,
            )
            fills.forEach { (name, fill) ->
                check("PHONE-DETAIL", id, "TextPrimary/$name", palette.textPrimary, fill, 4.5f)
                check("PHONE-DETAIL", id, "TextSecondary/$name", palette.textSecondary, fill, 4.5f)
            }
            // The rating chip: amber fill with black or white ink, whichever reads.
            check("PHONE-DETAIL", id, "ContentOn/Warning", contentOnColor(palette.warning), palette.warning, 4.5f)
            // A failed load says so in the live colour, as text on the page.
            check("PHONE-DETAIL", id, "Live/Canvas", palette.live, palette.canvas, 4.5f)
        }
    }

    /** Spinners and watch-progress bars are meaningful shapes: 3:1 against what they sit on (rule 7). */
    @Test
    fun progressAndSpinnersAcrossThemes() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            check("PHONE-SHAPE", id, "Brand/Canvas", browse.brand, browse.canvas, 3f)
            check("PHONE-SHAPE", id, "Info/SurfaceEmphasis", browse.info, browse.surfaceEmphasis, 3f)
            val detail = AppPalette.forTheme(id)
            check("PHONE-SHAPE", id, "DetailBrand/SurfaceEmphasis", detail.brand, detail.surfaceEmphasis, 3f)
        }
    }

    /**
     * White ink over artwork sits on a black scrim. The worst artwork is pure white, so the scrim alone has to
     * carry the ratio (rule 9). 0.6 is the weakest scrim the phone screens use; the hero uses 0.75.
     */
    @Test
    fun whiteInkOnTheWeakestScrimOverWhiteArtwork() {
        listOf(0.6f, 0.75f).forEach { alpha ->
            val worst = Color.Black.copy(alpha = alpha).compositeOver(Color.White)
            val ratio = contrast(Color.White, worst)
            println("PHONE-SCRIM alpha=$alpha White/ScrimOverWhite=$ratio")
            assertTrue("scrim $alpha gives $ratio", ratio >= 4.5f)
        }
    }
}
