package com.streamvault.core.ui.components.phone

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.forBrowsing
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneChromeContrastTest {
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

    /** The components read the browse-resolved palette; the raw one is checked too in case a screen skips it. */
    private fun palettes(id: String): Map<String, AppPalette> {
        val raw = AppPalette.forTheme(id)
        return mapOf("browse" to raw.forBrowsing(), "raw" to raw)
    }

    @Test
    fun barTextAndSectionActionKeepTextContrastOnBothBackdropEnds() {
        allThemeIds.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                val inks = mapOf(
                    "TopBarTitle" to phoneTopBarTitleInk(palette),
                    "TopBarSubtitle" to phoneTopBarSubtitleInk(palette),
                    "SectionAction" to phoneSectionActionInk(palette),
                    "SectionCount" to phoneSectionCountInk(palette),
                )
                mapOf("Canvas" to palette.canvas, "CanvasElevated" to palette.canvasElevated).forEach { (bgName, bg) ->
                    inks.forEach { (inkName, ink) ->
                        val ratio = contrast(ink, bg)
                        println("PHONE_CHROME $id/$variant $inkName/$bgName=$ratio")
                        assertTrue("$id/$variant $inkName/$bgName $ratio", ratio >= 4.5f)
                    }
                }
            }
        }
    }

    @Test
    fun sectionActionFocusedAndPressedInkHoldsOnSurfaceEmphasis() {
        allThemeIds.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                val ratio = contrast(palette.textPrimary, palette.surfaceEmphasis)
                println("PHONE_CHROME $id/$variant TextPrimary/SurfaceEmphasis=$ratio")
                assertTrue("$id/$variant focused action $ratio", ratio >= 4.5f)
            }
        }
    }

    @Test
    fun pullToRefreshIndicatorKeepsNonTextContrastAgainstItsContainer() {
        allThemeIds.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                val ratio = contrast(phoneRefreshIndicatorInk(palette), phoneRefreshIndicatorContainer(palette))
                println("PHONE_CHROME $id/$variant RefreshInk/RefreshContainer=$ratio")
                assertTrue("$id/$variant refresh indicator $ratio", ratio >= 3f)
            }
        }
    }
}
