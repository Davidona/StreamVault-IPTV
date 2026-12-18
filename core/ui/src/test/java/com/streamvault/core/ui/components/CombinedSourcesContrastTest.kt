package com.streamvault.core.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.forBrowsing
import org.junit.Test

/**
 * Text added for combined sources, in every theme (rules 7, 8 and 11). The Live source switcher rows are covered by
 * LiveSourceRowContrastTest.
 */
class CombinedSourcesContrastTest {

    /** Same tint as `choiceOptionContainer` in the settings module: rest fill, and the selected (checked) fill. */
    private fun choiceRowFills(palette: AppPalette) = listOf(
        "SurfaceAccent" to palette.surfaceAccent,
        "SurfaceAccent tinted 14 percent Brand (selected)" to lerp(palette.surfaceAccent, palette.brand, 0.14f),
    )

    private fun report(id: String, pair: String, ink: Color, fill: Color) {
        println("COMBINED_CONTRAST $id | $pair | %.2f".format(contrastRatio(ink, fill)))
    }

    private fun everyBrowsePalette(checks: ContrastChecks.(String, AppPalette) -> Unit) {
        val failures = ALL_THEME_IDS.flatMap { id ->
            ContrastChecks(id).apply { checks(id, AppPalette.forTheme(id).forBrowsing()) }.failures
        }
        assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
    }

    @Test
    fun providerTypeLinesInSettingsRowsAreReadable() {
        // Provider picker rows in the create and add-provider dialogs, and member rows on the combined card:
        // OnSurface (= TextPrimary) title over a TextSecondary type line (TextPrimary when selected), both under 18sp.
        ALL_THEME_IDS.forEach { id ->
            val palette = AppPalette.forTheme(id)
            val failures = ContrastChecks(id).apply {
                val (restName, restFill) = choiceRowFills(palette)[0]
                val (selectedName, selectedFill) = choiceRowFills(palette)[1]
                report(id, "TextPrimary on $restName", palette.textPrimary, restFill)
                report(id, "TextSecondary on $restName", palette.textSecondary, restFill)
                report(id, "TextPrimary on $selectedName", palette.textPrimary, selectedFill)
                expect("TextPrimary on $restName", palette.textPrimary, restFill, TEXT_CONTRAST)
                expect("TextSecondary on $restName", palette.textSecondary, restFill, TEXT_CONTRAST)
                // Selected rows draw the type and status lines in TextPrimary too: TextSecondary is only 4.0:1 there
                // in forest.
                expect("TextPrimary on $selectedName", palette.textPrimary, selectedFill, TEXT_CONTRAST)
            }.failures
            assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
        }
    }

    @Test
    fun memberTypeLinesOnTheCombinedCardAreReadable() {
        // Member rows sit straight on the settings detail panel: a gradient from SurfaceElevated tinted 3.5% Brand
        // to Surface (settingsDetailPanel). Both ends are checked.
        ALL_THEME_IDS.forEach { id ->
            val palette = AppPalette.forTheme(id)
            val ends = listOf(
                "Panel start (SurfaceElevated tinted 3.5 percent Brand)" to lerp(palette.surfaceElevated, palette.brand, 0.035f),
                "Panel end (Surface)" to palette.surface,
            )
            val failures = ContrastChecks(id).apply {
                ends.forEach { (name, fill) ->
                    report(id, "TextPrimary on $name", palette.textPrimary, fill)
                    report(id, "TextSecondary on $name", palette.textSecondary, fill)
                    expect("TextPrimary on $name", palette.textPrimary, fill, TEXT_CONTRAST)
                    expect("TextSecondary on $name", palette.textSecondary, fill, TEXT_CONTRAST)
                }
            }.failures
            assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
        }
    }

    @Test
    fun searchProviderLabelIsReadableOnThePage() {
        // bodySmall TextSecondary label under each search result card.
        everyBrowsePalette { id, browse ->
            pageBackdrops(browse).forEach { (name, backdrop) ->
                report(id, "TextSecondary on $name", browse.textSecondary, backdrop)
                expect("TextSecondary on $name", browse.textSecondary, backdrop, TEXT_CONTRAST)
            }
        }
    }

    @Test
    fun alsoOnHeadingIsReadableOnThePage() {
        // titleMedium TextPrimary heading above the "Also on" chips on the movie and series detail screens.
        everyBrowsePalette { id, browse ->
            pageBackdrops(browse).forEach { (name, backdrop) ->
                report(id, "TextPrimary on $name", browse.textPrimary, backdrop)
                expect("TextPrimary on $name", browse.textPrimary, backdrop, TEXT_CONTRAST)
            }
        }
    }
}
