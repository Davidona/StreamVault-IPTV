package com.streamvault.core.ui.components.dialogs

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.forBrowsing
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone sheet header: title, subtitle and drag handle on the tinted top of the panel, in every theme. */
class PhoneSheetContrastTest {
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

    private fun palettes(id: String): Map<String, AppPalette> {
        val raw = AppPalette.forTheme(id)
        return mapOf("browse" to raw.forBrowsing(), "raw" to raw)
    }

    @Test
    fun sheetHeaderTextHoldsTextContrast() {
        allThemeIds.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                phoneSheetHeaderBackdrops(palette).forEachIndexed { index, backdrop ->
                    mapOf("Title" to palette.textPrimary, "Subtitle" to palette.textSecondary).forEach { (name, ink) ->
                        val ratio = contrast(ink, backdrop)
                        println("PHONE_SHEET $id/$variant $name/backdrop$index=$ratio")
                        assertTrue("$id/$variant $name on backdrop $index: $ratio", ratio >= 4.5f)
                    }
                }
            }
        }
    }

    @Test
    fun dragHandleHoldsNonTextContrast() {
        allThemeIds.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                phoneSheetHeaderBackdrops(palette).forEachIndexed { index, backdrop ->
                    val ratio = contrast(phoneSheetHandleInk(palette), backdrop)
                    println("PHONE_SHEET $id/$variant Handle/backdrop$index=$ratio")
                    assertTrue("$id/$variant handle on backdrop $index: $ratio", ratio >= 3f)
                }
            }
        }
    }
}
