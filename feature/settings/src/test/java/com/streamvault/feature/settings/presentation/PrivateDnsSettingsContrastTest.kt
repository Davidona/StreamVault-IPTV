package com.streamvault.feature.settings.presentation

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import com.streamvault.core.ui.components.dialogs.premiumDialogFieldBackdrops
import com.streamvault.core.ui.design.AppPalette
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Secure DNS page (PrivateDnsSettingsPage) and its address dialog: every text/surface pair in
 * resting, focused and disabled states, plus the focus ring, in all nine themes.
 */
class PrivateDnsSettingsContrastTest {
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

    private fun assertPairs(minimum: Double, pairs: (AppPalette) -> List<Pair<String, Pair<Color, Color>>>) {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            pairs(palette).forEach { (label, pair) ->
                val ratio = settingsContrastRatio(pair.first, pair.second)
                println("RATIO $themeId | $label | ${"%.2f".format(ratio)}")
                assertTrue("$themeId $label = $ratio, expected >= $minimum", ratio >= minimum)
            }
        }
    }

    @Test
    fun pageTextMeetsFourPointFiveInEveryTheme() = assertPairs(4.5) { palette ->
        val colors = SettingsDesignTokens.colors(palette)
        val disabledSurface = colors.groupSurface.copy(alpha = 0.58f).compositeOver(colors.canvas)
        buildList {
            panelStops(palette).forEachIndexed { index, stop ->
                // Help text and the device status label/value sit on the detail panel.
                add("TextSecondary on panel stop $index (help, status label)" to (colors.secondaryText to stop))
                add("TextPrimary on panel stop $index (status value)" to (colors.primaryText to stop))
            }
            // Choice rows, strict switch and test row: label, value/summary ("Selected · …"), resting and focused.
            add("TextPrimary on SurfaceElevated (row label resting)" to (colors.primaryText to palette.surfaceElevated))
            add("TextSecondary on SurfaceElevated (row value resting)" to (colors.secondaryText to palette.surfaceElevated))
            add("TextPrimary on focusedSurface (row label focused)" to (colors.primaryText to colors.focusedSurface))
            add("TextSecondary on focusedSurface (row value focused)" to (colors.secondaryText to colors.focusedSurface))
            // Strict switch before a server is chosen: disabled but still explains the prerequisite.
            add("disabledText on disabled row (strict unavailable)" to (colors.disabledText to disabledSurface))
        }
    }

    @Test
    fun dialogTextMeetsFourPointFiveInEveryTheme() = assertPairs(4.5) { palette ->
        val colors = SettingsDesignTokens.colors(palette)
        buildList {
            (premiumDialogFieldBackdrops(palette) + palette.surface).forEachIndexed { index, backdrop ->
                // Field label, invalid-address message and the device-server suggestion label.
                add("TextPrimary on dialog backdrop $index (label, error message)" to (colors.primaryText to backdrop))
            }
            add("Field value resting" to (colors.searchText to colors.searchSurface))
            add("Field value focused" to (colors.searchText to colors.searchFocusedSurface))
            add("Field placeholder resting" to (colors.searchPlaceholder to colors.searchSurface))
            add("Field placeholder focused" to (colors.searchPlaceholder to colors.searchFocusedSurface))
        }
    }

    @Test
    fun focusRingMeetsThreeToOneInEveryTheme() {
        assertTrue(SettingsDesignTokens.focusStroke.value >= 2f)
        assertPairs(3.0) { palette ->
            val colors = SettingsDesignTokens.colors(palette)
            (panelStops(palette) + palette.surfaceElevated + colors.focusedSurface + colors.searchFocusedSurface +
                premiumDialogFieldBackdrops(palette)).mapIndexed { index, background ->
                "Focus ring vs background $index" to (colors.focusOutline to background)
            }
        }
    }
}
