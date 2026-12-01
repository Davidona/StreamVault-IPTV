package com.streamvault.feature.playback.player.overlay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.contentOnColor
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The playback error panel: text on an opaque `surface` panel, Retry as the primary
 * (`brand` / `contentOnColor(brand)`, `brandStrong` when focused), the other actions as
 * secondaries (`controlContainer` / `textPrimary`, `surfaceAccent` when focused) and a
 * `focus` ring against the panel.
 */
class PlayerErrorOverlayContrastTest {
    @Test
    fun errorPanelTextButtonsAndFocusRingMeetContrastAcrossPalettes() {
        val themeIds = listOf(
            AppPalette.CLASSIC_BLUE_ID,
            AppPalette.M3_PURPLE_ID,
            AppPalette.LIGHT_ID,
            AppPalette.FOREST_ID,
            AppPalette.SUNSET_ID,
            AppPalette.OCEAN_ID,
            AppPalette.ROSE_ID,
            AppPalette.AMOLED_BLACK_ID,
            AppPalette.VINTAGE_ID
        )

        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            val checks = listOf(
                Triple("textPrimary/surface", contrast(palette.textPrimary, palette.surface), 4.5f),
                Triple("textSecondary/surface", contrast(palette.textSecondary, palette.surface), 4.5f),
                Triple("onBrand/brand", contrast(contentOnColor(palette.brand), palette.brand), 4.5f),
                Triple(
                    "onBrandStrong/brandStrong",
                    contrast(contentOnColor(palette.brandStrong), palette.brandStrong),
                    4.5f
                ),
                Triple("brand/surface", contrast(palette.brand, palette.surface), 3f),
                Triple("textPrimary/controlContainer", contrast(palette.textPrimary, palette.controlContainer), 4.5f),
                Triple("textPrimary/surfaceAccent", contrast(palette.textPrimary, palette.surfaceAccent), 4.5f),
                Triple("focus/surface", contrast(palette.focus, palette.surface), 3f)
            )
            checks.forEach { (name, ratio, minimum) ->
                assertTrue("$themeId $name=$ratio", ratio >= minimum)
            }
            println("ERROR_PANEL_CONTRAST $themeId " + checks.joinToString(" ") { "${it.first}=${it.second}" })
        }
    }

    private fun contrast(foreground: Color, background: Color): Float {
        val foregroundLuminance = foreground.luminance()
        val backgroundLuminance = background.luminance()
        return (maxOf(foregroundLuminance, backgroundLuminance) + 0.05f) /
            (minOf(foregroundLuminance, backgroundLuminance) + 0.05f)
    }
}
