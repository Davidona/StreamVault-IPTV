package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.core.ui.components.shell.topNavPillColors
import org.junit.Test

/**
 * The "Refreshing" status pill and the loading states shown while a catalog refresh holds the database: Settings
 * providers, Welcome, Home. Text must reach 4.5:1 and the spinner 3:1 on the surface it is drawn on, in every theme.
 */
class TopBarStatusContrastTest {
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

    private fun check(themeId: String, checks: MutableList<String>.(AppPalette) -> Unit) {
        val failures = mutableListOf<String>()
        failures.checks(AppPalette.forTheme(themeId))
        assertWithMessage("$themeId\n" + failures.joinToString("\n")).that(failures).isEmpty()
    }

    private fun MutableList<String>.expect(themeId: String, pair: String, fg: Color, bg: Color, minimum: Float) {
        val ratio = contrast(fg, bg)
        println("STATUS $themeId $pair=$ratio")
        if (ratio < minimum) add("$themeId $pair: %.2f:1, expected at least %.1f:1".format(ratio, minimum))
    }

    // The glass fill is translucent, so it is composited over the backdrops the bar can sit on.
    private fun backdrops(palette: AppPalette) = listOf(
        "white" to Color.White,
        "black" to Color.Black,
        "Canvas" to palette.canvas,
        "browse Canvas" to palette.forBrowsing().canvas,
        "mid-tone" to Color(0xFFC98A4B),
    )

    @Test
    fun televisionPillInkAndSpinnerOnBothGlassTiers() = themeIds.forEach { id ->
        check(id) { palette ->
            val bar = topNavPillColors(palette, GlassTier.Bar)
            val overVideo = topNavPillColors(palette, GlassTier.OverVideo)
            backdrops(palette).forEach { (where, backdrop) ->
                val barFill = palette.glassBar.compositeOver(palette.glassBase.compositeOver(backdrop))
                expect(id, "bar label over $where", bar.restContent, barFill, 4.5f)
                expect(id, "bar spinner over $where", bar.restContent, barFill, 3f)
                val videoFill = palette.glassOverVideo.compositeOver(backdrop)
                expect(id, "over-video label over $where", overVideo.restContent, videoFill, 4.5f)
                expect(id, "over-video spinner over $where", overVideo.restContent, videoFill, 3f)
            }
            val reduced = glassLayersFor(palette, GlassTier.Bar, reducedEffects = true).fill
            expect(id, "bar label reduced effects", bar.restContent, reduced, 4.5f)
        }
    }

    @Test
    fun phonePillInkAndSpinnerOnFilledSurface() = themeIds.forEach { id ->
        check(id) { palette ->
            val browse = palette.forBrowsing()
            expect(id, "TextPrimary/SurfaceElevated label", browse.textPrimary, browse.surfaceElevated, 4.5f)
            expect(id, "TextPrimary/SurfaceElevated spinner", browse.textPrimary, browse.surfaceElevated, 3f)
        }
    }

    @Test
    fun loadingTextAndSpinnerOnTheirScreens() = themeIds.forEach { id ->
        check(id) { palette ->
            val browse = palette.forBrowsing()
            // Settings and Welcome draw TextSecondary on Surface or Canvas; Home draws the Brand spinner on Canvas.
            listOf(
                "Canvas" to palette.canvas,
                "Surface" to palette.surface,
                "browse Canvas" to browse.canvas,
                "browse Surface" to browse.surface,
            ).forEach { (where, background) ->
                expect(id, "TextSecondary/$where loading text", palette.textSecondary, background, 4.5f)
                expect(id, "Brand/$where loading spinner", palette.brand, background, 3f)
            }
        }
    }
}
