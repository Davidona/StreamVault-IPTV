package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrast for a PremiumDialog drawn under [BrowseVisualStyle] with a TvPrimaryButton,
 * TvSecondaryButton and TvTertiaryButton footer, as used by the "unsaved category lock
 * changes" prompt. The dialog surface fades from surfaceElevated (with an 18% brandMuted tint
 * at the top) to surface, so text and buttons are checked against both ends.
 */
class BrowseDialogFooterContrastTest {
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
        println("BROWSE_DIALOG_FOOTER $id $name=$ratio")
        assertTrue("$id $name $ratio < $minimum", ratio >= minimum)
    }

    @Test
    fun dialogTextButtonsAndFocusRingMeetContrastInEveryTheme() {
        allThemeIds.forEach { id ->
            val p = AppPalette.forTheme(id).forBrowsing()
            val tintedTop = p.brandMuted.copy(alpha = 0.18f).compositeOver(p.surfaceElevated)
            listOf(
                "TintedTop" to tintedTop,
                "SurfaceElevated" to p.surfaceElevated,
                "Surface" to p.surface,
            ).forEach { (bgName, bg) ->
                // Title (textPrimary) and body (textSecondary).
                check(id, "TextPrimary/$bgName", contrast(p.textPrimary, bg), 4.5f)
                check(id, "TextSecondary/$bgName", contrast(p.textSecondary, bg), 4.5f)
                // Tertiary (Keep editing): textSecondary label straight on the dialog surface.
                // Focus ring on the dialog surface.
                check(id, "Focus/$bgName", contrast(p.focus, bg), 3f)
            }

            // Primary (Save): browse brand container with onPrimary, focused brandStrong.
            check(id, "OnPrimary/Brand", contrast(p.onPrimary, p.brand), 4.5f)
            check(id, "OnBrandStrong/BrandStrong", contrast(contentOnColor(p.brandStrong), p.brandStrong), 4.5f)

            // Secondary (Discard): surfaceElevated container, textPrimary label; focused surfaceAccent.
            check(id, "TextPrimary/SecondaryContainer", contrast(p.textPrimary, p.surfaceElevated), 4.5f)
            check(id, "TextPrimary/SurfaceAccent", contrast(p.textPrimary, p.surfaceAccent), 4.5f)

            // Focus ring against the focused containers it surrounds.
            check(id, "Focus/SurfaceAccent", contrast(p.focus, p.surfaceAccent), 3f)
        }
    }
}
