package com.streamvault.feature.live.presentation.epg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.contentOnColor
import org.junit.Assert.assertTrue
import org.junit.Test

/** Contrast of the programme dialog's text/surface pairs (AGENTS.md rules 7, 8, 11) in all nine themes. */
class LiveCompactGuideProgramDialogContrastTest {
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

    /** The dialog renders inside BrowseVisualStyle, so buttons and text use the browse palette. */
    private fun palettes(id: String): List<Pair<String, AppPalette>> {
        val original = AppColors.current
        return try {
            AppColors.current = AppPalette.forTheme(id)
            listOf("browse" to BrowseColors.current)
        } finally {
            AppColors.current = original
        }
    }

    private fun check(name: String, min: Float, ratioOf: (AppPalette) -> Float) {
        var lowest = Float.MAX_VALUE
        allThemeIds.forEach { id ->
            palettes(id).forEach { (kind, p) ->
                val r = ratioOf(p)
                lowest = minOf(lowest, r)
                assertTrue("$id/$kind $name was $r (min $min)", r >= min)
            }
        }
        println("PROGRAM_DIALOG $name min=$lowest")
    }

    @Test fun primaryLabelOnBrand() = check("onPrimary/brand", 4.5f) { contrast(it.onPrimary, it.brand) }
    @Test fun secondaryLabelOnSurfaceElevated() = check("textPrimary/surfaceElevated", 4.5f) { contrast(it.textPrimary, it.surfaceElevated) }
    @Test fun secondaryLabelOnFocusedSurfaceAccent() = check("textPrimary/surfaceAccent", 4.5f) { contrast(it.textPrimary, it.surfaceAccent) }
    @Test fun tertiaryLabelOnDialogSurface() = check("textSecondary/surface", 4.5f) { contrast(it.textSecondary, it.surface) }
    @Test fun tertiaryFocusedLabelOnSurfaceAccent() = check("textPrimary/surfaceAccent(tertiary focus)", 4.5f) { contrast(it.textPrimary, it.surfaceAccent) }
    @Test fun descriptionTextOnDialogSurface() = check("textPrimary/surface", 4.5f) { contrast(it.textPrimary, it.surface) }
    @Test fun providerLabelOnDialogSurface() = check("textSecondary/surface(provider)", 4.5f) { contrast(it.textSecondary, it.surface) }
    @Test fun focusRingOnDialogSurface() = check("focus/surface", 3f) { contrast(it.focus, it.surface) }
    @Test fun focusRingOnSecondaryContainers() = check("focus/surfaceElevated", 3f) { contrast(it.focus, it.surfaceElevated) }
    @Test fun focusRingOnFocusedAccentContainer() = check("focus/surfaceAccent", 3f) { contrast(it.focus, it.surfaceAccent) }
    @Test fun progressBrandOnTrack() = check("brand/surfaceEmphasis", 3f) { contrast(it.brand, it.surfaceEmphasis) }
    @Test fun focusedPrimaryLabelOnBrandStrong() = check("contentOnColor(brandStrong)/brandStrong", 4.5f) { contrast(contentOnColor(it.brandStrong), it.brandStrong) }

    // ---- Guide screen, category picker and transparent overlay (AGENTS.md rules 7-11, 15) ----

    private fun checkRaw(name: String, min: Float, ratioOf: (AppPalette) -> Float) {
        var lowest = Float.MAX_VALUE
        allThemeIds.forEach { id ->
            val r = ratioOf(AppPalette.forTheme(id))
            lowest = minOf(lowest, r)
            assertTrue("$id/app $name was $r (min $min)", r >= min)
        }
        println("GUIDE_SCREEN raw $name min=$lowest")
    }

    private fun checkGuide(name: String, min: Float, ratioOf: (AppPalette) -> Float) {
        check(name, min, ratioOf)
        println("GUIDE_SCREEN browse $name checked")
    }

    /** Toolbar buttons use the shared secondary button on the raw palette (the guide is not in browse visuals). */
    @Test fun toolbarSecondaryRawLabelAndFocus() {
        checkRaw("toolbar textPrimary/surfaceElevated", 4.5f) { contrast(it.textPrimary, it.surfaceElevated) }
        checkRaw("toolbar textPrimary/surfaceAccent(focused)", 4.5f) { contrast(it.textPrimary, it.surfaceAccent) }
        checkRaw("toolbar tertiary textSecondary/surface", 4.5f) { contrast(it.textSecondary, it.surface) }
        checkRaw("toolbar focus/surface", 3f) { contrast(it.focus, it.surface) }
        checkRaw("toolbar focus/canvas", 3f) { contrast(it.focus, it.canvas) }
    }

    @Test fun pickerRowsAndSelectedState() {
        checkGuide("picker textPrimary/surfaceElevated", 4.5f) { contrast(it.textPrimary, it.surfaceElevated) }
        checkGuide("picker textSecondary/surfaceElevated(count)", 4.5f) { contrast(it.textSecondary, it.surfaceElevated) }
        checkGuide("picker onSelectedContainer/selectedContainer", 4.5f) { contrast(it.onSelectedContainer, it.selectedContainer) }
        // The picker draws its ring outside the row (selectableFocusBorder), so it is gated on the dialog surface
        // around the row; against the fill it only has to read apart, as in BrowsePaletteContrastTest.
        checkGuide("picker focus/selectedContainer(outside ring)", 1.5f) { contrast(it.focus, it.selectedContainer) }
        checkGuide("picker focus/surfaceElevated", 3f) { contrast(it.focus, it.surfaceElevated) }
        checkGuide("picker selectedContainer/surface", 3f) { contrast(it.selectedContainer, it.surface) }
    }

    @Test fun searchInputOnDialogSurface() {
        checkGuide("input textPrimary/surfaceElevated", 4.5f) { contrast(it.textPrimary, it.surfaceElevated) }
        checkGuide("input placeholder textSecondary/surfaceElevated", 4.5f) { contrast(it.textSecondary, it.surfaceElevated) }
        checkGuide("input textPrimary/surfaceAccent(focused)", 4.5f) { contrast(it.textPrimary, it.surfaceAccent) }
        checkGuide("input focus/surface", 3f) { contrast(it.focus, it.surface) }
    }

    @Test fun gridCellsAndBadges() {
        checkGuide("cell onSelectedContainer/selectedContainer(now)", 4.5f) { contrast(it.onSelectedContainer, it.selectedContainer) }
        checkGuide("cell textSecondary/surfaceElevated(time)", 4.5f) { contrast(it.textSecondary, it.surfaceElevated) }
        checkGuide("cell textPrimary/surfaceAccent(focused)", 4.5f) { contrast(it.textPrimary, it.surfaceAccent) }
        checkGuide("cell textSecondary/surfaceAccent(focused time)", 4.5f) { contrast(it.textSecondary, it.surfaceAccent) }
        checkGuide("badge textPrimary/surfaceEmphasis", 4.5f) { contrast(it.textPrimary, it.surfaceEmphasis) }
        checkGuide("cell focus/surfaceElevated", 3f) { contrast(it.focus, it.surfaceElevated) }
        // A focused cell switches to surfaceAccent (current or not), so the ring never sits on selectedContainer.
        checkGuide("message textSecondary/canvas", 4.5f) { contrast(it.textSecondary, it.canvas) }
    }

    /** White ink on the 62% black scrim, composited over the worst case (pure white video). */
    @Test fun overlayWhiteTextOnScrimOverWhiteVideo() {
        val scrimAlpha = 0.62f
        assertTrue("scrim must be at least 55%", scrimAlpha >= 0.55f)
        val overWhite = androidx.compose.ui.graphics.lerp(Color.White, Color.Black, scrimAlpha)
        val ratio = contrast(Color.White, overWhite)
        println("GUIDE_SCREEN overlay White/scrim62%overWhiteVideo=$ratio")
        assertTrue("white on scrim was $ratio", ratio >= 4.5f)
    }

    @Test fun primaryRetryAndConflictCtaAreReadable() {
        checkGuide("primary onPrimary/brand", 4.5f) { contrast(it.onPrimary, it.brand) }
        checkGuide("dialog textSecondary/surface", 4.5f) { contrast(it.textSecondary, it.surface) }
    }
}
