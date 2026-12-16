package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrast of the text and non-text pairs the Single stream dialog and the playlist editor draw (AGENTS.md rules 7, 8
 * and 11), in all nine themes. Dialog pairs are measured against every stop of the PremiumDialog panel gradient: the
 * brand-tinted top, surfaceElevated and surface.
 */
class SingleStreamContrastTest {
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

    private fun dialogStops(palette: AppPalette): Map<String, Color> = mapOf(
        "DialogTintedTop" to palette.brandMuted.copy(alpha = 0.18f).compositeOver(palette.surfaceElevated),
        "SurfaceElevated" to palette.surfaceElevated,
        "Surface" to palette.surface,
    )

    private val failures = mutableListOf<String>()

    private fun check(label: String, id: String, ink: Color, inkName: String, fills: Map<String, Color>, min: Float) {
        fills.forEach { (fillName, fill) ->
            val ratio = contrast(ink, fill)
            println("$label $id $inkName/$fillName=${"%.2f".format(ratio)}")
            if (ratio < min) failures += "$label $id $inkName/$fillName ${"%.2f".format(ratio)} < $min"
        }
    }

    private fun assertNoFailures() = assertTrue(failures.joinToString("\n"), failures.isEmpty())

    private fun palettes(id: String) = listOf("base" to AppPalette.forTheme(id), "browse" to AppPalette.forTheme(id).forBrowsing())

    @Test
    fun dialogTextAtRestHoldsBodyTextContrast() {
        allThemeIds.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                val stops = dialogStops(palette)
                // Messages, row titles and error text (OnBackground), and captions, URLs and choice row subtitles
                // (TextSecondary): all body sizes, so 4.5:1.
                check("DIALOG-$variant", id, palette.textPrimary, "TextPrimary", stops, 4.5f)
                check("DIALOG-$variant", id, palette.textSecondary, "TextSecondary", stops, 4.5f)
            }
        }
        assertNoFailures()
    }

    @Test
    fun focusedChoiceRowTextAndRingHoldContrast() {
        allThemeIds.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                val focusedFill = mapOf("SurfaceAccent" to palette.surfaceAccent)
                check("ROW-$variant", id, palette.textPrimary, "TextPrimary", focusedFill, 4.5f)
                check("ROW-$variant", id, palette.textSecondary, "TextSecondary", focusedFill, 4.5f)
                // The focus ring sits on the row's fill and, outside it, on the dialog panel.
                check("ROW-$variant", id, palette.focus, "Focus", focusedFill + dialogStops(palette), 3f)
            }
        }
        assertNoFailures()
    }

    @Test
    fun errorIconIsVisibleOnTheDialog() {
        allThemeIds.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                // The error icon is non-text UI next to its message (rule 10), so 3:1.
                check("ERROR-$variant", id, palette.live, "Live", dialogStops(palette), 3f)
            }
        }
        assertNoFailures()
    }

    @Test
    fun editorScreenTextHoldsContrastOnTheCanvas() {
        allThemeIds.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                val screen = mapOf("Canvas" to palette.canvas)
                check("EDITOR-$variant", id, palette.textPrimary, "TextPrimary", screen, 4.5f)
                check("EDITOR-$variant", id, palette.textSecondary, "TextSecondary", screen, 4.5f)
                check("EDITOR-$variant", id, palette.focus, "Focus", screen, 3f)
            }
        }
        assertNoFailures()
    }
}
