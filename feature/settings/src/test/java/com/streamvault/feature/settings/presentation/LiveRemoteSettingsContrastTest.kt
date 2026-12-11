package com.streamvault.feature.settings.presentation

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.streamvault.core.ui.design.AppPalette
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live TV remote section (#373): preview card text and arrow keys against both ends of the
 * `settingsDetailPanel` gradient, the section heading on the page canvas, and the settings row
 * focus ring the section's controls use, in all nine themes.
 */
class LiveRemoteSettingsContrastTest {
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

    private fun panelStops(palette: AppPalette): List<Color> =
        listOf(lerp(palette.surfaceElevated, palette.brand, 0.035f), palette.surface)

    private fun check(themeId: String, pair: String, foreground: Color, background: Color, minimum: Double) {
        val ratio = settingsContrastRatio(foreground, background)
        println("RATIO $themeId | $pair | ${"%.2f".format(ratio)}")
        assertTrue("$themeId $pair = $ratio, expected >= $minimum", ratio >= minimum)
    }

    @Test
    fun previewCardTextMeetsFourPointFiveOnThePanel() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            panelStops(palette).forEachIndexed { index, stop ->
                check(themeId, "textPrimary action on panel stop $index", palette.textPrimary, stop, 4.5)
                check(themeId, "textSecondary title/hold on panel stop $index", palette.textSecondary, stop, 4.5)
            }
        }
    }

    @Test
    fun arrowKeyIconMeetsThreeOnItsKey() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            check(themeId, "textPrimary arrow on surfaceElevated key", palette.textPrimary, palette.surfaceElevated, 3.0)
        }
    }

    @Test
    fun headingAndHintsMeetFourPointFiveOnTheCanvas() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            check(themeId, "textPrimary heading on canvas", palette.textPrimary, palette.canvas, 4.5)
            check(themeId, "textSecondary subtitle/hint on canvas", palette.textSecondary, palette.canvas, 4.5)
        }
    }

    @Test
    fun settingsRowFocusRingMeetsThree() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            val roles = SettingsDesignTokens.colors(palette)
            check(themeId, "focus ring vs canvas", roles.focusOutline, palette.canvas, 3.0)
            check(themeId, "focus ring vs focused row", roles.focusOutline, roles.focusedSurface, 3.0)
            check(themeId, "textPrimary on focused row", palette.textPrimary, roles.focusedSurface, 4.5)
            check(themeId, "textPrimary on resting row", palette.textPrimary, palette.surfaceElevated, 4.5)
            check(themeId, "textSecondary on resting row", palette.textSecondary, palette.surfaceElevated, 4.5)
        }
    }
}
