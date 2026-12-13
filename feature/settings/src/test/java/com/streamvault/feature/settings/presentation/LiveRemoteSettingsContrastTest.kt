package com.streamvault.feature.settings.presentation

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.streamvault.core.ui.design.AppPalette
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live TV remote section (#373): card text against both ends of the `settingsDetailPanel` gradient,
 * the arrow keys on their canvas-filled key, the axis choices, the section heading and reset action
 * on the page canvas, the Press/Hold picker fields, and the focus ring of the controls inside the
 * cards, in all nine themes.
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
    fun cardTextMeetsFourPointFiveOnThePanel() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            panelStops(palette).forEachIndexed { index, stop ->
                check(themeId, "textPrimary card title/key action on panel stop $index", palette.textPrimary, stop, 4.5)
                check(themeId, "textSecondary hold hint/column header on panel stop $index", palette.textSecondary, stop, 4.5)
                check(themeId, "textPrimary no-channel-list notice on panel stop $index", palette.textPrimary, stop, 4.5)
            }
        }
    }

    @Test
    fun focusRingInsideCardsMeetsThreeAgainstThePanel() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            panelStops(palette).forEachIndexed { index, stop ->
                check(themeId, "focus ring vs panel stop $index", palette.focus, stop, 3.0)
            }
        }
    }

    @Test
    fun axisChoicesMeetTheirThresholds() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            listOf(false, true).forEach { selected ->
                val container = choiceOptionContainer(palette, selected)
                check(themeId, "textPrimary on axis choice selected=$selected", palette.textPrimary, container, 4.5)
                check(themeId, "focus ring vs axis choice selected=$selected", palette.focus, container, 3.0)
            }
        }
    }

    @Test
    fun pickerFieldsMeetTheirThresholds() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            val roles = SettingsDesignTokens.colors(palette)
            listOf("resting" to palette.surfaceElevated, "focused" to roles.focusedSurface).forEach { (state, container) ->
                check(themeId, "textPrimary picker value $state", palette.textPrimary, container, 4.5)
                check(themeId, "textSecondary picker chevron $state", palette.textSecondary, container, 3.0)
            }
        }
    }

    @Test
    fun arrowKeyIconMeetsThreeOnItsKey() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            check(themeId, "textPrimary arrow on canvas key", palette.textPrimary, palette.canvas, 3.0)
        }
    }

    @Test
    fun headingAndHintsMeetFourPointFiveOnTheCanvas() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            check(themeId, "textPrimary heading on canvas", palette.textPrimary, palette.canvas, 4.5)
            check(themeId, "textSecondary subtitle/reset at rest on canvas", palette.textSecondary, palette.canvas, 4.5)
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
