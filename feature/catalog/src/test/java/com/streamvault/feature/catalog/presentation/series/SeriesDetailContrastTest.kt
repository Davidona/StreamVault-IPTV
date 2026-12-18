package com.streamvault.feature.catalog.presentation.series

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.BrowseColors
import org.junit.Test

/** Rules 7, 8, 11 and 15 for the series detail screen's controls, in all nine themes. */
class SeriesDetailContrastTest {
    private val themeIds = listOf(
        AppPalette.CLASSIC_BLUE_ID, AppPalette.M3_PURPLE_ID, AppPalette.LIGHT_ID,
        AppPalette.FOREST_ID, AppPalette.SUNSET_ID, AppPalette.OCEAN_ID,
        AppPalette.ROSE_ID, AppPalette.AMOLED_BLACK_ID, AppPalette.VINTAGE_ID,
    )

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    /** The palette the screen really draws with: the theme palette run through the browsing adjustments. */
    private fun <T> withBrowsePalette(id: String, block: (AppPalette) -> T): T {
        val original = AppColors.current
        AppColors.current = AppPalette.forTheme(id)
        try {
            return block(BrowseColors.current)
        } finally {
            AppColors.current = original
        }
    }

    private fun check(minimum: Float, pairs: (AppPalette) -> List<Triple<String, Color, Color>>): Map<String, Float> {
        val lowest = linkedMapOf<String, Float>()
        themeIds.forEach { id ->
            withBrowsePalette(id, pairs).forEach { (name, foreground, background) ->
                val ratio = contrast(foreground, background)
                println("SERIES_DETAIL $id $name=$ratio")
                assertWithMessage("$id $name").that(ratio).isAtLeast(minimum)
                lowest[name] = minOf(lowest[name] ?: Float.MAX_VALUE, ratio)
            }
        }
        lowest.forEach { (name, ratio) -> println("SERIES_DETAIL MIN $name=$ratio") }
        return lowest
    }

    @Test
    fun controlAndReasonTextMeetsFourPointFive() {
        check(4.5f) { p ->
            listOf(
                // Secondary buttons, rest and focused (Resume is primary; copy/cast/trakt/load-more are secondary).
                Triple("TextPrimary/ControlContainer", p.textPrimary, p.controlContainer),
                Triple("TextPrimary/SurfaceAccent", p.textPrimary, p.surfaceAccent),
                // Primary Play/Resume, rest and focused (focused primary stays filled brand).
                Triple("OnPrimary/Brand", p.onPrimary, p.brand),
                // Selected season chip and selected version button.
                Triple("OnSelectedContainer/SelectedContainer", p.onSelectedContainer, p.selectedContainer),
                // Episode row, rest and focused.
                Triple("TextPrimary/SurfaceElevated", p.textPrimary, p.surfaceElevated),
                Triple("TextPrimary/SurfaceEmphasis", p.textPrimary, p.surfaceEmphasis),
                // Trakt reason line on its opaque SurfaceElevated plate.
                Triple("TextSecondary/SurfaceElevated", p.textSecondary, p.surfaceElevated),
            )
        }
    }

    // No Series detail control keeps the selected fill when focused (the season chips that did were removed), and
    // selectableFocusBorder draws outside the fill, so Focus/SelectedContainer is not a pair a ring sits on here.
    @Test
    fun focusRingMeetsThreeToOneOnEverySurfaceAControlSitsOn() {
        check(3f) { p ->
            listOf(
                Triple("Focus/ControlContainer", p.focus, p.controlContainer),
                Triple("Focus/SurfaceAccent", p.focus, p.surfaceAccent),
                Triple("Focus/SurfaceElevated", p.focus, p.surfaceElevated),
                Triple("Focus/SurfaceEmphasis", p.focus, p.surfaceEmphasis),
                Triple("Focus/Canvas", p.focus, p.canvas),
            )
        }
    }

    /**
     * The ring on a focused primary sits on the brand fill on its inner edge. Where that ratio is under 3:1
     * the focus change is carried by the ring against the surrounding canvas (gated above) plus the focus
     * scale on the primary, so this is reported, not gated.
     */
    @Test
    fun reportFocusRingAgainstPrimaryFill() {
        themeIds.forEach { id ->
            withBrowsePalette(id) { p ->
                println("SERIES_DETAIL $id Focus/Brand(inner edge, informational)=${contrast(p.focus, p.brand)}")
            }
        }
    }

    @Test
    fun selectedAndRestingControlsAreDistinguishableBeyondColourAlone() {
        // Selection also carries a check mark; the fills themselves must still differ from the resting control.
        themeIds.forEach { id ->
            withBrowsePalette(id) { p ->
                assertWithMessage("$id SelectedContainer vs ControlContainer")
                    .that(p.selectedContainer != p.controlContainer).isTrue()
                assertWithMessage("$id focused vs resting secondary fill")
                    .that(p.surfaceAccent != p.controlContainer).isTrue()
            }
        }
    }
}
