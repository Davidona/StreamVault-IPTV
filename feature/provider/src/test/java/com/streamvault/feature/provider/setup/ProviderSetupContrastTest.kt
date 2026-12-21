package com.streamvault.feature.provider.setup

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AGENTS.md rules 7, 8, 11 and 14 for the provider setup screen: every text/surface and ring/surface
 * pair the screen renders must hold in all nine themes. Run with `-i` to see the printed ratios.
 */
class ProviderSetupContrastTest {
    private val allThemeIds = listOf(
        AppPalette.CLASSIC_BLUE_ID, AppPalette.M3_PURPLE_ID, AppPalette.LIGHT_ID,
        AppPalette.FOREST_ID, AppPalette.SUNSET_ID, AppPalette.OCEAN_ID,
        AppPalette.ROSE_ID, AppPalette.AMOLED_BLACK_ID, AppPalette.VINTAGE_ID,
    )

    private val originalPalette = AppColors.current

    @After
    fun restorePalette() {
        AppColors.current = originalPalette
    }

    /** The palette the screen actually reads: `BrowseColors` resolved from the active theme. */
    private fun browse(id: String): AppPalette {
        AppColors.current = AppPalette.forTheme(id)
        return BrowseColors.current
    }

    /** The pairing card's fill: canvas in dark themes, the panel surface in light ones. */
    private fun pairingCard(p: AppPalette): Color = if (p.isLight) p.surface else p.canvas

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    private fun check(id: String, pair: String, fg: Color, bg: Color, min: Float) {
        val ratio = contrast(fg, bg)
        println("SETUP $id $pair=$ratio")
        assertTrue("$id $pair $ratio < $min", ratio >= min)
    }

    @Test
    fun primaryAndSecondaryButtonLabels() {
        allThemeIds.forEach { id ->
            // The setup route runs under BrowseVisualStyle, so the shared buttons resolve BrowseColors.
            val b = browse(id)
            check(id, "OnPrimary/Brand (primary label)", b.onPrimary, b.brand, 4.5f)
            check(id, "TextPrimary/SurfaceElevated (secondary label)", b.textPrimary, b.surfaceElevated, 4.5f)
            check(id, "TextPrimary/SurfaceAccent (secondary label, focused)", b.textPrimary, b.surfaceAccent, 4.5f)
            // Informational only: the non-browse path of TvPrimaryButton (not used on this route).
            val a = AppPalette.forTheme(id)
            println("SETUP $id INFO non-browse OnPrimary/Brand=${contrast(a.onPrimary, a.brand)}")
            check(id, "browse OnPrimary/BrandStrong (primary label, focused)", b.onPrimary, b.brandStrong, 3f)
        }
    }

    @Test
    fun inputTextAndPlaceholder() {
        allThemeIds.forEach { id ->
            val p = browse(id)
            check(id, "TextPrimary/SurfaceElevated (input text)", p.textPrimary, p.surfaceElevated, 4.5f)
            check(id, "TextSecondary/SurfaceElevated (placeholder)", p.textSecondary, p.surfaceElevated, 4.5f)
            check(id, "TextPrimary/SurfaceAccent (input text, focused)", p.textPrimary, p.surfaceAccent, 4.5f)
            check(id, "TextSecondary/SurfaceAccent (placeholder, focused)", p.textSecondary, p.surfaceAccent, 4.5f)
        }
    }

    @Test
    fun panelTextAndHelperText() {
        allThemeIds.forEach { id ->
            val p = browse(id)
            check(id, "TextPrimary/Surface (panel)", p.textPrimary, p.surface, 4.5f)
            check(id, "TextSecondary/Surface (panel helper)", p.textSecondary, p.surface, 4.5f)
            check(id, "TextPrimary/PairingCard (pairing card title)", p.textPrimary, pairingCard(p), 4.5f)
            check(id, "TextSecondary/PairingCard (pairing card helper)", p.textSecondary, pairingCard(p), 4.5f)
            check(id, "OnSelectedContainer/SelectedContainer (selected card/tab/option)", p.onSelectedContainer, p.selectedContainer, 4.5f)
            check(id, "TextPrimary/SurfaceAccent (pairing status chip)", p.textPrimary, p.surfaceAccent, 4.5f)
        }
    }

    @Test
    fun contentSwitchRows() {
        // ProviderSwitchRow (Content block, M3U VOD row, proxy row): off rows sit on the panel, on rows add a
        // brand wash, focus a stronger wash plus the ring. The state is also printed as "On"/"Off" text.
        allThemeIds.forEach { id ->
            val p = browse(id)
            val onFill = p.brand.copy(alpha = 0.1f).compositeOver(p.surface)
            val focusedFill = p.brand.copy(alpha = 0.22f).compositeOver(p.surface)
            listOf("Surface (off row)" to p.surface, "on row" to onFill, "focused row" to focusedFill)
                .forEach { (name, bg) ->
                    check(id, "TextPrimary/$name (title, On/Off label)", p.textPrimary, bg, 4.5f)
                    check(id, "TextSecondary/$name (helper)", p.textSecondary, bg, 4.5f)
                }
            check(id, "Focus/Surface (row ring)", p.focus, p.surface, 3f)
            // The switch itself (rule 7, toggle state): track against the row, thumb against the track.
            listOf("off row" to p.surface, "on row" to onFill, "focused row" to focusedFill).forEach { (name, bg) ->
                check(id, "BrandStrong/$name (on track)", p.brandStrong, bg, 3f)
                check(id, "TextSecondary/$name (off track)", p.textSecondary, bg, 3f)
            }
            check(id, "Canvas/BrandStrong (on thumb)", p.canvas, p.brandStrong, 3f)
            check(id, "Canvas/TextSecondary (off thumb)", p.canvas, p.textSecondary, 3f)
        }
    }

    @Test
    fun advancedOptionRadioRows() {
        // PolicyOptionRow (live sync mode, Stalker auth mode, EPG sync mode, guide source, channel logos):
        // rest rows are transparent, selected rows add a brand wash, focus a stronger wash or SurfaceEmphasis
        // plus the ring. The panel is Surface on TV and Canvas on phone. Selection is also shown by the radio.
        allThemeIds.forEach { id ->
            val p = browse(id)
            listOf("Surface" to p.surface, "Canvas" to p.canvas).forEach { (panelName, panel) ->
                listOf(
                    "rest" to panel,
                    "selected" to p.brand.copy(alpha = 0.12f).compositeOver(panel),
                    "focused" to p.surfaceEmphasis.copy(alpha = 0.9f).compositeOver(panel),
                    "selected+focused" to p.brand.copy(alpha = 0.26f).compositeOver(panel),
                ).forEach { (state, bg) ->
                    check(id, "TextPrimary/$state on $panelName (option title)", p.textPrimary, bg, 4.5f)
                    check(id, "TextSecondary/$state on $panelName (option helper)", p.textSecondary, bg, 4.5f)
                }
            }
        }
    }

    @Test
    fun errorAndWarningText() {
        allThemeIds.forEach { id ->
            val p = browse(id)
            check(id, "Live/Surface (error text)", p.live, p.surface, 4.5f)
            check(id, "Live/PairingCard (pairing warning text)", p.live, pairingCard(p), 4.5f)
            check(id, "Warning/Surface (stalker rule warning)", p.warning, p.surface, 4.5f)
        }
    }

    @Test
    fun focusRingAgainstEverySurface() {
        // The ring is drawn outside the control, so a focused primary is measured against the panel
        // (`Surface`) it sits on; the fills below are what rings touch on secondary/selectable controls.
        allThemeIds.forEach { id ->
            val p = browse(id)
            listOf(
                "Surface" to p.surface,
                "Canvas" to p.canvas,
                "SurfaceElevated" to p.surfaceElevated,
                "SurfaceAccent" to p.surfaceAccent,
            ).forEach { (name, bg) -> check(id, "Focus/$name (ring)", p.focus, bg, 3f) }
            // Selected cards and tabs draw the ring outside the fill, so against the fill it only has to read apart.
            check(id, "Focus/SelectedContainer (outside ring)", p.focus, p.selectedContainer, 1.5f)
        }
    }

    @Test
    fun selectedStateIsDistinguishableFromRestFill() {
        // Selection is also shown by a check mark; this guards that the check mark itself is visible.
        allThemeIds.forEach { id ->
            val p = browse(id)
            check(id, "OnSelectedContainer/SelectedContainer (check icon)", p.onSelectedContainer, p.selectedContainer, 3f)
        }
    }

    @Test
    fun loadingSpinnerOnDisabledPrimary() {
        allThemeIds.forEach { id ->
            val p = browse(id)
            // Loading buttons are disabled: a faint textPrimary wash over the panel; the spinner is textPrimary.
            val disabledFill = p.textPrimary.copy(alpha = 0.12f).compositeOver(p.surface)
            check(id, "TextPrimary/disabled button fill (spinner)", p.textPrimary, disabledFill, 3f)
        }
    }
}
