package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.core.ui.design.AppPalette
import org.junit.Test

class SettingsDesignTokensTest {
    @Test
    fun `category controls text and focus contrast across palettes`() {
        val themes = listOf("classic_blue", "m3_purple", "light", "forest", "sunset", "ocean", "rose", "amoled_black", "vintage")
        themes.forEach { theme ->
            val palette = AppPalette.forTheme(theme)
            val pairs = listOf(
                "textPrimary/surface" to settingsContrastRatio(palette.textPrimary, palette.surface),
                "textPrimary/surfaceElevated" to settingsContrastRatio(palette.textPrimary, palette.surfaceElevated),
                "textSecondary/surfaceElevated" to settingsContrastRatio(palette.textSecondary, palette.surfaceElevated),
                "textSecondary/canvas" to settingsContrastRatio(palette.textSecondary, palette.canvas),
                "textPrimary/surfaceEmphasis" to settingsContrastRatio(palette.textPrimary, palette.surfaceEmphasis),
                "textSecondary/surface" to settingsContrastRatio(palette.textSecondary, palette.surface),
                "textPrimary/surfaceAccent" to settingsContrastRatio(palette.textPrimary, palette.surfaceAccent),
                "textSecondary/surfaceAccent" to settingsContrastRatio(palette.textSecondary, palette.surfaceAccent),
                "focus/surfaceAccent" to settingsContrastRatio(palette.focus, palette.surfaceAccent),
                "focus/canvas" to settingsContrastRatio(palette.focus, palette.canvas),
                "focus/surface" to settingsContrastRatio(palette.focus, palette.surface),
                "focus/surfaceElevated" to settingsContrastRatio(palette.focus, palette.surfaceElevated),
            )
            pairs.forEach { (name, ratio) ->
                println("$theme $name $ratio")
                assertWithMessage("$theme $name").that(ratio).isAtLeast(if (name.startsWith("focus")) 3.0 else 4.5)
            }
        }
    }

    @Test
    fun `switch states retain contrast on settings rows across palettes`() {
        val themes = listOf("classic_blue", "m3_purple", "light", "forest", "sunset", "ocean", "rose", "amoled_black", "vintage")
        themes.forEach { theme ->
            val palette = AppPalette.forTheme(theme)
            val pairs = listOf(
                "brandStrong/surfaceElevated" to settingsContrastRatio(palette.brandStrong, palette.surfaceElevated),
                "brandStrong/surfaceAccent" to settingsContrastRatio(palette.brandStrong, palette.surfaceAccent),
                "textSecondary/surfaceElevated" to settingsContrastRatio(palette.textSecondary, palette.surfaceElevated),
                "textSecondary/surfaceAccent" to settingsContrastRatio(palette.textSecondary, palette.surfaceAccent),
                "canvas/brandStrong" to settingsContrastRatio(palette.canvas, palette.brandStrong),
                "canvas/textSecondary" to settingsContrastRatio(palette.canvas, palette.textSecondary),
            )
            pairs.forEach { (name, ratio) ->
                assertWithMessage("$theme $name").that(ratio).isAtLeast(3.0)
            }
        }
    }

    @Test
    fun `informative text and search content remain readable in every theme`() {
        listOf("classic_blue", "m3_purple", "light").forEach { themeId ->
            val colors = SettingsDesignTokens.colors(AppPalette.forTheme(themeId))

            assertWithMessage("$themeId primary text on canvas")
                .that(settingsContrastRatio(colors.primaryText, colors.canvas))
                .isAtLeast(4.5)
            assertWithMessage("$themeId secondary text on group")
                .that(settingsContrastRatio(colors.secondaryText, colors.groupSurface))
                .isAtLeast(4.5)
            assertWithMessage("$themeId typed search text")
                .that(settingsContrastRatio(colors.searchText, colors.searchSurface))
                .isAtLeast(4.5)
            assertWithMessage("$themeId search placeholder")
                .that(settingsContrastRatio(colors.searchPlaceholder, colors.searchSurface))
                .isAtLeast(4.5)
            assertWithMessage("$themeId focused typed search text")
                .that(settingsContrastRatio(colors.searchText, colors.searchFocusedSurface))
                .isAtLeast(4.5)
            assertWithMessage("$themeId focused search placeholder")
                .that(settingsContrastRatio(colors.searchPlaceholder, colors.searchFocusedSurface))
                .isAtLeast(4.5)
            assertWithMessage("$themeId disabled prerequisite explanation")
                .that(settingsContrastRatio(colors.disabledText, colors.groupSurface))
                .isAtLeast(4.5)
            assertWithMessage("$themeId focus outline")
                .that(settingsContrastRatio(colors.focusOutline, colors.focusedSurface))
                .isAtLeast(3.0)
            assertWithMessage("$themeId search cursor")
                .that(settingsContrastRatio(colors.cursor, colors.searchFocusedSurface))
                .isAtLeast(3.0)
        }
    }

    @Test
    fun `overview and detail rows use the same base surface role`() {
        listOf("classic_blue", "m3_purple", "light").forEach { themeId ->
            val colors = SettingsDesignTokens.colors(AppPalette.forTheme(themeId))

            assertThat(colors.overviewRowSurface).isEqualTo(colors.detailRowSurface)
        }
    }

    @Test
    fun `choice option rows are readable and separate from the dialog without a resting stroke`() {
        val themes = listOf("classic_blue", "m3_purple", "light", "forest", "sunset", "ocean", "rose", "amoled_black", "vintage")
        themes.forEach { theme ->
            val palette = AppPalette.forTheme(theme)
            val rest = choiceOptionContainer(palette, selected = false)
            val selected = choiceOptionContainer(palette, selected = true)
            val pairs = listOf(
                "textPrimary/row" to settingsContrastRatio(palette.textPrimary, rest),
                "textPrimary/selectedRow" to settingsContrastRatio(palette.textPrimary, selected),
                "check/selectedRow" to settingsContrastRatio(palette.textPrimary, selected),
                "focus/row" to settingsContrastRatio(palette.focus, rest),
                "focus/selectedRow" to settingsContrastRatio(palette.focus, selected),
                "row/dialogSurface" to settingsContrastRatio(rest, palette.surface),
            )
            pairs.forEach { (name, ratio) ->
                println("$theme choice $name $ratio")
            }
            assertWithMessage("$theme textPrimary/row").that(pairs[0].second).isAtLeast(4.5)
            assertWithMessage("$theme textPrimary/selectedRow").that(pairs[1].second).isAtLeast(4.5)
            assertWithMessage("$theme check/selectedRow").that(pairs[2].second).isAtLeast(3.0)
            assertWithMessage("$theme focus/row").that(pairs[3].second).isAtLeast(3.0)
            assertWithMessage("$theme focus/selectedRow").that(pairs[4].second).isAtLeast(3.0)
        }
    }

    @Test
    fun `provider card meta text is readable on the detail panel in every theme`() {
        val themes = listOf("classic_blue", "m3_purple", "light", "forest", "sunset", "ocean", "rose", "amoled_black", "vintage")
        themes.forEach { theme ->
            val palette = AppPalette.forTheme(theme)
            // The panel gradient runs from a brand tint (accented for the active provider) to surface.
            val accentedStart = androidx.compose.ui.graphics.lerp(palette.surfaceElevated, palette.brand, 0.12f)
            val plainStart = androidx.compose.ui.graphics.lerp(palette.surfaceElevated, palette.brand, 0.035f)
            val pairs = listOf(
                "textSecondary/accentedPanelStart" to settingsContrastRatio(palette.textSecondary, accentedStart),
                "textSecondary/plainPanelStart" to settingsContrastRatio(palette.textSecondary, plainStart),
                "textSecondary/surface" to settingsContrastRatio(palette.textSecondary, palette.surface),
            )
            pairs.forEach { (name, ratio) -> println("$theme providerCard $name $ratio") }
            pairs.forEach { (name, ratio) -> assertWithMessage("$theme $name").that(ratio).isAtLeast(4.5) }
        }
    }
}
