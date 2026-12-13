package com.streamvault.core.ui.components.shell

import com.streamvault.core.ui.components.ALL_THEME_IDS
import com.streamvault.core.ui.components.NON_TEXT_CONTRAST
import com.streamvault.core.ui.components.TEXT_CONTRAST
import com.streamvault.core.ui.components.contrastRatio
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.forBrowsing
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rule 11: the phone bottom bar, rail and More sheet in every theme, on the palette screens use and the raw one. */
class PhoneShellContrastTest {
    private fun palettes(id: String): Map<String, AppPalette> {
        val raw = AppPalette.forTheme(id)
        return mapOf("browse" to raw.forBrowsing(), "raw" to raw)
    }

    private fun check(label: String, ratio: Float, minimum: Float) {
        println("PHONE_SHELL $label=$ratio")
        assertTrue("$label $ratio, expected at least $minimum", ratio >= minimum)
    }

    @Test
    fun tabLabelsAndIconsKeepTextContrastOnTheBar() {
        ALL_THEME_IDS.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                val bar = phoneBarFill(palette)
                check("$id/$variant RestInk/Bar", contrastRatio(phoneNavRestInk(palette), bar), TEXT_CONTRAST)
                check("$id/$variant ActiveInk/Bar", contrastRatio(phoneNavActiveInk(palette), bar), TEXT_CONTRAST)
            }
        }
    }

    @Test
    fun currentTabPillStandsOutFromTheBarAndCarriesItsIcon() {
        ALL_THEME_IDS.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                val pill = phoneNavPill(palette)
                check("$id/$variant Pill/Bar", contrastRatio(pill, phoneBarFill(palette)), NON_TEXT_CONTRAST)
                check("$id/$variant PillInk/Pill", contrastRatio(phoneNavPillInk(palette), pill), NON_TEXT_CONTRAST)
            }
        }
    }

    @Test
    fun pressedTabKeepsTextContrast() {
        ALL_THEME_IDS.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                check(
                    "$id/$variant ActiveInk/Pressed",
                    contrastRatio(phoneNavActiveInk(palette), phoneNavPressedContainer(palette)),
                    TEXT_CONTRAST,
                )
            }
        }
    }

    @Test
    fun moreSheetRowsKeepTextContrastAtRestPressedAndSelected() {
        ALL_THEME_IDS.forEach { id ->
            palettes(id).forEach { (variant, palette) ->
                // The sheet body runs from surfaceElevated to surface; a pressed or key-focused row is surfaceEmphasis.
                listOf(
                    "SurfaceElevated" to palette.surfaceElevated,
                    "Surface" to palette.surface,
                    "SurfaceEmphasis" to palette.surfaceEmphasis,
                ).forEach { (name, background) ->
                    check("$id/$variant RowInk/$name", contrastRatio(palette.textPrimary, background), TEXT_CONTRAST)
                }
                check(
                    "$id/$variant SelectedRowInk/SelectedContainer",
                    contrastRatio(palette.onSelectedContainer, palette.selectedContainer),
                    TEXT_CONTRAST,
                )
            }
        }
    }
}
