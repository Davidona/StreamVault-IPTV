package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrast for the player notice banner (feature/playback PlayerNoticeBanner): an opaque
 * AppColors.Surface panel with an AppColors.TextPrimary message, and secondary action buttons
 * (secondaryButtonColors + focusRingButtonBorder, drawn from the browse palette).
 */
class PlayerNoticeBannerContrastTest {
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
        println("PLAYER_NOTICE_BANNER $id $name=$ratio")
        assertTrue("$id $name $ratio < $minimum", ratio >= minimum)
    }

    @Test
    fun bannerTextActionsAndFocusRingMeetContrastInEveryTheme() {
        allThemeIds.forEach { id ->
            val app = AppPalette.forTheme(id)
            val browse = app.forBrowsing()
            // Message text on the panel.
            check(id, "TextPrimary/Surface", contrast(app.textPrimary, app.surface), 4.5f)
            // Secondary action at rest and focused.
            check(id, "TextPrimary/ControlContainer", contrast(browse.textPrimary, browse.controlContainer), 4.5f)
            check(id, "TextPrimary/SurfaceAccent", contrast(browse.textPrimary, browse.surfaceAccent), 4.5f)
            // Focus ring against the panel and against the focused container it surrounds.
            check(id, "Focus/Surface", contrast(browse.focus, app.surface), 3f)
            check(id, "Focus/SurfaceAccent", contrast(browse.focus, browse.surfaceAccent), 3f)
        }
    }
}
