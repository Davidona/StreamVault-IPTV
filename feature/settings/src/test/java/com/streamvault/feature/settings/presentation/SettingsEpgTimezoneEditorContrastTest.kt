package com.streamvault.feature.settings.presentation

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.streamvault.core.ui.design.AppPalette
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Text and focus contrast for the per-provider guide timezone editor in the EPG time-shift card
 * (SYNC-21), measured against both ends of the `settingsDetailPanel` gradient in all nine themes.
 */
class SettingsEpgTimezoneEditorContrastTest {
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

    @Test
    fun editorTextMeetsFourPointFiveInEveryTheme() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            val colors = SettingsDesignTokens.colors(palette)
            val pairs = buildList {
                // Secondary Save / Timezone / shift buttons, resting and focused.
                add("TextPrimary on SurfaceElevated (secondary resting)" to (colors.primaryText to colors.searchSurface))
                add("TextPrimary on SurfaceAccent (focused)" to (colors.primaryText to colors.focusedSurface))
                // Timezone text field (EpgSourceTextField): value and placeholder, resting and focused.
                add("TextPrimary on SurfaceElevated (field value)" to (colors.searchText to colors.searchSurface))
                add("TextPrimary on SurfaceEmphasis (field value focused)" to (colors.searchText to colors.searchFocusedSurface))
                add("TextSecondary on SurfaceElevated (field placeholder)" to (colors.searchPlaceholder to colors.searchSurface))
                add("TextSecondary on SurfaceEmphasis (field placeholder focused)" to (colors.searchPlaceholder to colors.searchFocusedSurface))
                panelStops(palette).forEachIndexed { index, stop ->
                    // Tertiary Cancel at rest, timezone value, note and error text sit on the panel.
                    add("TextPrimary on panel stop $index (tertiary resting)" to (colors.primaryText to stop))
                    add("TextSecondary on panel stop $index (value, note)" to (colors.secondaryText to stop))
                }
            }
            pairs.forEach { (label, pair) ->
                val ratio = settingsContrastRatio(pair.first, pair.second)
                println("RATIO $themeId | $label | ${"%.2f".format(ratio)}")
                assertTrue("$themeId $label = $ratio, expected >= 4.5", ratio >= 4.5)
            }
        }
    }

    @Test
    fun invalidZoneIconMeetsThreeToOneInEveryTheme() {
        // The invalid-zone message text is TextPrimary (covered above); the live-tinted icon carries the state.
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            val colors = SettingsDesignTokens.colors(palette)
            panelStops(palette).forEachIndexed { index, stop ->
                val ratio = settingsContrastRatio(colors.error, stop)
                println("RATIO $themeId | Live icon on panel stop $index | ${"%.2f".format(ratio)}")
                assertTrue("$themeId Live icon on panel stop $index = $ratio, expected >= 3", ratio >= 3.0)
            }
        }
    }

    @Test
    fun focusRingMeetsThreeToOneInEveryTheme() {
        assertTrue(SettingsDesignTokens.focusStroke.value >= 2f)
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            val colors = SettingsDesignTokens.colors(palette)
            (panelStops(palette) + colors.focusedSurface + colors.searchFocusedSurface).forEachIndexed { index, background ->
                val ratio = settingsContrastRatio(colors.focusOutline, background)
                println("RATIO $themeId | Focus vs background $index | ${"%.2f".format(ratio)}")
                assertTrue("$themeId Focus vs background $index = $ratio, expected >= 3", ratio >= 3.0)
            }
        }
    }
}
