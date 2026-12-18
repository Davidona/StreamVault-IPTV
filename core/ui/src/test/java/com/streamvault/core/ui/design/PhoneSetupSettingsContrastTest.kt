package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Text and surface pairs used by the phone layouts of Welcome, provider setup, Settings, Downloads, Plugins and
 * the Stremio screens, checked in every theme (UI rules 7, 8 and 11).
 */
class PhoneSetupSettingsContrastTest {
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

    private fun check(tag: String, id: String, pair: String, ink: Color, fill: Color, minimum: Float) {
        val ratio = contrast(ink, fill)
        println("$tag $id $pair=$ratio")
        assertTrue("$id $pair $ratio < $minimum", ratio >= minimum)
    }

    /** Welcome, provider setup, Downloads, Plugins and Stremio read the browsing palette. */
    @Test
    fun browseTextOnEverySurfaceAcrossThemes() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id).forBrowsing()
            val fills = mapOf(
                "Canvas" to palette.canvas,
                "Surface" to palette.surface,
                // The Welcome card: the surface at 90% over the page.
                "Surface90OverCanvas" to palette.surface.copy(alpha = 0.9f).compositeOver(palette.canvas),
                "SurfaceElevated" to palette.surfaceElevated,
                "ControlContainer" to palette.controlContainer,
            )
            fills.forEach { (name, fill) ->
                check("PHONE6", id, "TextPrimary/$name", palette.textPrimary, fill, 4.5f)
                check("PHONE6", id, "TextSecondary/$name", palette.textSecondary, fill, 4.5f)
            }
            // Provider-type chips at rest, and pills on the muted brand fill.
            check("PHONE6", id, "TextPrimary/SurfaceAccent", palette.textPrimary, palette.surfaceAccent, 4.5f)
            // brandMuted is translucent, so it is measured where it is drawn: over a card and over the page.
            check("PHONE6", id, "TextPrimary/BrandMutedOverSurface", palette.textPrimary, palette.brandMuted.compositeOver(palette.surface), 4.5f)
            check("PHONE6", id, "TextPrimary/BrandMutedOverCanvas", palette.textPrimary, palette.brandMuted.compositeOver(palette.canvas), 4.5f)
            // The chosen chip or tab (also marked by a check icon, rule 10).
            check("PHONE6", id, "OnSelectedContainer/SelectedContainer", palette.onSelectedContainer, palette.selectedContainer, 4.5f)
            // The one primary button of each screen.
            check("PHONE6", id, "OnPrimary/Brand", palette.onPrimary, palette.brand, 4.5f)
            // "Settings need attention" on a plugin card: small text in the live colour.
            check("PHONE6", id, "Live/Surface", palette.live, palette.surface, 4.5f)
        }
    }

    /** Settings reads the standard palette: rows on the group surface, the category list on the page. */
    @Test
    fun settingsTextAcrossThemes() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id)
            val fills = mapOf(
                "Canvas" to palette.canvas,
                "Surface" to palette.surface,
                "SurfaceElevated" to palette.surfaceElevated,
                // A focused or selected row.
                "SurfaceAccent" to palette.surfaceAccent,
            )
            fills.forEach { (name, fill) ->
                check("PHONE6-SETTINGS", id, "TextPrimary/$name", palette.textPrimary, fill, 4.5f)
            }
            check("PHONE6-SETTINGS", id, "TextSecondary/Canvas", palette.textSecondary, palette.canvas, 4.5f)
            check("PHONE6-SETTINGS", id, "TextSecondary/Surface", palette.textSecondary, palette.surface, 4.5f)
        }
    }

    /** Progress bars, spinners and focus rings are meaningful shapes: 3:1 against what they sit on (rule 7). */
    @Test
    fun progressAndFocusShapesAcrossThemes() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            // Download and watch progress: brand on the muted brand track, on a card and on the page.
            check("PHONE6-SHAPE", id, "Brand/BrandMutedOverCanvas", browse.brand, browse.brandMuted.compositeOver(browse.canvas), 3f)
            // First-sync progress on Welcome: brand on the muted brand track.
            check("PHONE6-SHAPE", id, "Brand/BrandMutedOverSurface", browse.brand, browse.brandMuted.compositeOver(browse.surface), 3f)
            check("PHONE6-SHAPE", id, "Brand/Surface", browse.brand, browse.surface, 3f)
            // The text-size slider's focus border on a phone.
            val standard = AppPalette.forTheme(id)
            check("PHONE6-SHAPE", id, "Focus/Surface", standard.focus, standard.surface, 3f)
        }
    }
}
