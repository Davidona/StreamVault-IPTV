package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrast for the database-startup and TV-input-setup screens: primary, secondary and
 * tertiary buttons (resting and focused) plus the text and focus ring on the screen surface.
 * Buttons render under [BrowseVisualStyle], so they use the browse palette.
 */
class ShellButtonContrastTest {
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

    private fun check(id: String, name: String, ratio: Float, minimum: Float) {
        println("SHELL_BUTTONS $id $name=$ratio")
        assertTrue("$id $name $ratio < $minimum", ratio >= minimum)
    }

    @Test
    fun screenTextAndButtonsMeetContrastInEveryTheme() {
        allThemeIds.forEach { id ->
            val base = AppPalette.forTheme(id)
            val browse = base.forBrowsing()

            // Text on the screen surface.
            check(id, "TextPrimary/Surface", contrast(base.textPrimary, base.surface), 4.5f)
            check(id, "TextSecondary/Surface", contrast(base.textSecondary, base.surface), 4.5f)

            // Primary: filled brand with onPrimary label, resting and focused.
            check(id, "OnPrimary/Brand", contrast(browse.onPrimary, browse.brand), 4.5f)
            check(
                id,
                "OnBrandStrong/BrandStrong",
                contrast(contentOnColor(browse.brandStrong), browse.brandStrong),
                4.5f
            )
            check(id, "Brand/Surface", contrast(browse.brand, base.surface), 3f)

            // Secondary: filled surfaceElevated, textPrimary label.
            check(id, "TextPrimary/SecondaryContainer", contrast(browse.textPrimary, browse.surfaceElevated), 4.5f)
            check(id, "TextPrimary/SurfaceAccent", contrast(browse.textPrimary, browse.surfaceAccent), 4.5f)

            // Tertiary: text only on the screen surface, focused container is surfaceAccent.
            check(id, "TertiaryTextSecondary/Surface", contrast(browse.textSecondary, base.surface), 4.5f)

            // Focus ring against every surface it can touch.
            check(id, "Focus/Surface", contrast(browse.focus, base.surface), 3f)
            check(id, "Focus/SecondaryContainer", contrast(browse.focus, browse.surfaceElevated), 3f)
            check(id, "Focus/SurfaceAccent", contrast(browse.focus, browse.surfaceAccent), 3f)
        }
    }
}
