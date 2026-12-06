package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrast for PinEntryDialog: BrowseColors.Surface panel, TextPrimary title, key buttons drawn with
 * secondaryButtonColors (ControlContainer / focused SurfaceAccent, TextPrimary label), Focus ring,
 * TextSecondary tertiary cancel, and filled (Brand disc) vs empty (TextSecondary ring) PIN dots.
 */
class PinEntryDialogContrastTest {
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
        println("PIN_DIALOG $id $name=$ratio")
        assertTrue("$id $name $ratio < $minimum", ratio >= minimum)
    }

    @Test
    fun pinDialogTextKeysDotsAndFocusMeetContrastInEveryTheme() {
        allThemeIds.forEach { id ->
            val p = AppPalette.forTheme(id).forBrowsing()
            // Title and error-free text on the panel.
            check(id, "TextPrimary/Surface", contrast(p.textPrimary, p.surface), 4.5f)
            // Key labels at rest (ControlContainer) and focused (SurfaceAccent).
            check(id, "TextPrimary/ControlContainer", contrast(p.textPrimary, p.controlContainer), 4.5f)
            check(id, "TextPrimary/SurfaceAccent", contrast(p.textPrimary, p.surfaceAccent), 4.5f)
            // Focus ring against the panel and the focused key fill.
            check(id, "Focus/Surface", contrast(p.focus, p.surface), 3f)
            check(id, "Focus/SurfaceAccent", contrast(p.focus, p.surfaceAccent), 3f)
            check(id, "Focus/ControlContainer", contrast(p.focus, p.controlContainer), 3f)
            // Tertiary cancel: TextSecondary at rest on the panel, TextPrimary focused on SurfaceAccent.
            check(id, "TextSecondary/Surface", contrast(p.textSecondary, p.surface), 4.5f)
            // PIN dots: filled Brand disc and hollow TextSecondary ring on the panel.
            check(id, "DotFilledBrand/Surface", contrast(p.brand, p.surface), 3f)
            check(id, "DotEmptyRing/Surface", contrast(p.textSecondary, p.surface), 3f)
            // "Incorrect PIN" / lockout message: ErrorColor (AppColors.Live) on the panel.
            check(id, "ErrorLive/Surface", contrast(AppPalette.forTheme(id).live, p.surface), 4.5f)
        }
    }
}
