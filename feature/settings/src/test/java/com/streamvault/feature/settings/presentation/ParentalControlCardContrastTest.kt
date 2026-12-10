package com.streamvault.feature.settings.presentation

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Privacy card's Change and Set PIN buttons draw the shared secondary fill (BrowseColors.ControlContainer) on the
 * settings detail panel. The panel gradient ends at 65% of the panel width, and the buttons sit at the right edge, so
 * the backdrop under them is the clamped end color, surface. The brand-tinted start corner never sits under a button.
 */
class ParentalControlCardContrastTest {
    private val themeIds = listOf(
        AppPalette.CLASSIC_BLUE_ID,
        AppPalette.M3_PURPLE_ID,
        AppPalette.LIGHT_ID,
        AppPalette.FOREST_ID,
        AppPalette.SUNSET_ID,
        AppPalette.OCEAN_ID,
        AppPalette.ROSE_ID,
        AppPalette.AMOLED_BLACK_ID,
        AppPalette.VINTAGE_ID,
    )
    private val originalPalette = AppColors.current

    @After
    fun restorePalette() {
        AppColors.current = originalPalette
    }

    @Test
    fun labelIsReadableOnTheSecondaryFillInEveryTheme() = checkEveryTheme { _, _ ->
        expect("TextPrimary on ControlContainer", BrowseColors.TextPrimary, BrowseColors.ControlContainer, 4.5f)
    }

    @Test
    fun secondaryFillStandsOutFromThePanelUnderTheButtonsInEveryTheme() = checkEveryTheme { palette, panelUnderButtons ->
        val floor = if (palette.isLight) 1.3f else 1.5f
        expect("ControlContainer against panel", BrowseColors.ControlContainer, panelUnderButtons, floor)
    }

    @Test
    fun focusRingStandsOutFromThePanelAndTheFillInEveryTheme() = checkEveryTheme { _, panelUnderButtons ->
        expect("Focus ring against panel", BrowseColors.Focus, panelUnderButtons, 3f)
        expect("Focus ring against ControlContainer", BrowseColors.Focus, BrowseColors.ControlContainer, 3f)
    }

    @Test
    fun statusLabelIsReadableOnThePanelStartCornerInEveryTheme() = checkEveryTheme { palette, _ ->
        val panelStart = lerp(palette.surfaceElevated, palette.brand, 0.035f)
        listOf(0, 1).forEach { level ->
            expect("status for level $level on panel start", protectionStatusColor(level), panelStart, 4.5f)
        }
    }

    private fun checkEveryTheme(checks: Checker.(AppPalette, Color) -> Unit) {
        val failures = themeIds.flatMap { themeId ->
            val palette = AppPalette.forTheme(themeId)
            AppColors.current = palette
            Checker(themeId).apply { checks(palette, palette.surface) }.failures
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private class Checker(private val themeId: String) {
        val failures = mutableListOf<String>()

        fun expect(pair: String, foreground: Color, background: Color, minimum: Float) {
            val ratio = (maxOf(foreground.luminance(), background.luminance()) + 0.05f) /
                (minOf(foreground.luminance(), background.luminance()) + 0.05f)
            if (ratio < minimum) failures += "$themeId $pair: %.2f:1, expected at least %.1f:1".format(ratio, minimum)
        }
    }
}
