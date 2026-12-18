package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowsePaletteContrastTest {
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

    @Test
    fun pluginMessagesAreReadableAcrossThemes() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id).forBrowsing()
            val ambient = palette.brand.copy(alpha = if (palette.isLight) 0.07f else 0.10f)
            val surfaces = mapOf(
                "Canvas" to palette.canvas,
                "CanvasElevated" to palette.canvasElevated,
                "CanvasWithAmbient" to ambient.compositeOver(palette.canvas),
                "CanvasElevatedWithAmbient" to ambient.compositeOver(palette.canvasElevated),
                "Surface" to palette.surface,
                "SurfaceElevated" to palette.surfaceElevated,
            )
            surfaces.forEach { (name, surface) ->
                val ratio = contrast(palette.textPrimary, surface)
                println("PLUGINS $id TextPrimary/$name=$ratio")
                assertTrue("$id TextPrimary/$name $ratio", ratio >= 4.5f)
            }
            mapOf("Surface" to palette.surface, "SurfaceElevated" to palette.surfaceElevated)
                .forEach { (name, surface) ->
                    val ratio = contrast(palette.live, surface)
                    println("PLUGINS $id Live/$name=$ratio")
                    assertTrue("$id Live/$name $ratio", ratio >= 4.5f)
                }
        }
    }

    @Test
    fun featuredCardContrastAcrossThemes() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id).forBrowsing()
            mapOf("SurfaceElevated" to palette.surfaceElevated, "SurfaceAccent" to palette.surfaceAccent).forEach { (name, fill) ->
                mapOf("TextPrimary" to palette.textPrimary, "TextSecondary" to palette.textSecondary).forEach { (textName, ink) ->
                    val ratio = contrast(ink, fill)
                    println("FEATURED $id $textName/$name=$ratio")
                    assertTrue("$id $textName/$name $ratio", ratio >= 4.5f)
                }
                val ring = contrast(palette.focus, fill)
                println("FEATURED $id Focus/$name=$ring")
                assertTrue("$id focus/$name $ring", ring >= 3f)
            }
            val settings = AppPalette.forTheme(id)
            val selected = androidx.compose.ui.graphics.lerp(settings.surfaceElevated, settings.brand, 0.14f)
            val selectedText = contrast(settings.textPrimary, selected)
            val selectedRing = contrast(settings.focus, selected)
            println("FEATURED $id SettingsTextPrimary/Selected=$selectedText")
            println("FEATURED $id SettingsFocus/Selected=$selectedRing")
            assertTrue("$id selected settings text $selectedText", selectedText >= 4.5f)
            assertTrue("$id selected settings ring $selectedRing", selectedRing >= 3f)
            val cta = contrast(palette.onPrimary, palette.brand)
            println("FEATURED $id OnPrimary/Brand=$cta")
            assertTrue("$id CTA $cta", cta >= 4.5f)
        }
    }

    @Test
    fun vodVersionButtonTextAndFocusAcrossThemes() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id).forBrowsing()
            listOf(
                Triple("TextPrimary/ControlContainer", palette.textPrimary, palette.controlContainer),
                Triple("TextPrimary/SurfaceAccent", palette.textPrimary, palette.surfaceAccent),
                Triple("OnSelectedContainer/SelectedContainer", palette.onSelectedContainer, palette.selectedContainer)
            ).forEach { (pair, text, background) ->
                val ratio = contrast(text, background)
                println("VOD $id $pair=$ratio")
                assertTrue("$id $pair $ratio", ratio >= 4.5f)
            }
            // A focused selected version button uses the SurfaceAccent fill, so the ring is never drawn on
            // SelectedContainer here (see DetailVariantButton).
            listOf(
                "ControlContainer" to palette.controlContainer,
                "SurfaceAccent" to palette.surfaceAccent,
                "Canvas" to palette.canvas
            ).forEach { (token, background) ->
                val ratio = contrast(palette.focus, background)
                println("VOD $id Focus/$token=$ratio")
                assertTrue("$id Focus/$token $ratio", ratio >= 3f)
            }
        }
    }

    @Test
    fun allNineThemesResolveToDistinctPalettes() {
        assertEquals(9, allThemeIds.map { AppPalette.forTheme(it) }.toSet().size)
    }

    @Test
    fun focusRingIsVisibleOnEveryBrowseSurfaceInEveryTheme() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            mapOf(
                "canvas" to browse.canvas,
                "canvasElevated" to browse.canvasElevated,
                "surface" to browse.surface,
                "surfaceElevated" to browse.surfaceElevated,
                "surfaceAccent" to browse.surfaceAccent,
            ).forEach { (name, background) ->
                val ratio = contrast(browse.focus, background)
                assertTrue("$id focus ring on $name was $ratio", ratio >= 3f)
            }
        }
    }

    @Test
    fun selectedContainerKeepsLabelReadableAndSeparatesFromEveryBackground() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            val label = contrast(browse.onSelectedContainer, browse.selectedContainer)
            val floor = if (browse.isLight) 4.5f else 9f
            assertTrue("$id label on selectedContainer was $label", label >= floor)
            mapOf(
                "canvas" to browse.canvas,
                "surface" to browse.surface,
                "surfaceElevated" to browse.surfaceElevated,
            ).forEach { (name, background) ->
                val ratio = contrast(browse.selectedContainer, background)
                assertTrue("$id selectedContainer on $name was $ratio", ratio >= 3f)
            }
        }
    }

    // The selected fill is light enough in the dark themes to give its label 9:1, so the ring cannot also hold
    // 3:1 against the fill. The ring is judged against the surfaces around the chip and must still read apart
    // from the fill.
    @Test
    fun focusRingStandsOutAroundTheSelectedContainer() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            mapOf(
                "canvas" to browse.canvas,
                "surface" to browse.surface,
                "surfaceElevated" to browse.surfaceElevated,
                "controlContainer" to browse.controlContainer,
            ).forEach { (name, around) ->
                val ratio = contrast(browse.focus, around)
                assertTrue("$id focus ring on $name was $ratio", ratio >= 3f)
            }
            val onFill = contrast(browse.focus, browse.selectedContainer)
            assertTrue("$id focus ring on selectedContainer was $onFill", onFill >= 1.5f)
        }
    }

    // PremiumDialog paints a brandMuted tint at 18% over surfaceElevated that fades out over the first half of the
    // dialog. Option chips start about 20% down, so the backdrop there is 60% of that tint.
    @Test
    fun selectedChipSeparatesFromUnselectedChipsAndTheDialogBackdrop() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            val dialogTop = browse.brandMuted.copy(alpha = 0.18f).compositeOver(browse.surfaceElevated)
            val backdropAtChips = lerp(dialogTop, browse.surfaceElevated, 0.4f)
            val onBackdrop = contrast(browse.selectedContainer, backdropAtChips)
            assertTrue("$id selectedContainer on dialog backdrop was $onBackdrop", onBackdrop >= 3f)
            val onControl = contrast(browse.selectedContainer, browse.controlContainer)
            assertTrue("$id selectedContainer on controlContainer was $onControl", onControl >= 3f)
        }
    }

    // Setup screens: one filled-brand primary, every other action a surfaceAccent secondary (the shared
    // secondary fill) that changes fill on focus. Labels and the focus ring must hold on all three containers.
    @Test
    fun primaryAndSecondaryActionLabelsAndFocusRingAreReadable() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            val primary = contrast(browse.onPrimary, browse.brand)
            assertTrue("$id onPrimary on brand was $primary", primary >= 4.5f)
            val rest = contrast(browse.textPrimary, browse.controlContainer)
            assertTrue("$id textPrimary on controlContainer was $rest", rest >= 4.5f)
            val onAccent = contrast(browse.textPrimary, browse.surfaceAccent)
            assertTrue("$id textPrimary on surfaceAccent was $onAccent", onAccent >= 4.5f)
            val ringOnAccent = contrast(browse.focus, browse.surfaceAccent)
            assertTrue("$id focus ring on surfaceAccent was $ringOnAccent", ringOnAccent >= 3f)
            val focused = contrast(browse.textPrimary, browse.surfaceEmphasis)
            assertTrue("$id textPrimary on surfaceEmphasis was $focused", focused >= 4.5f)
            val ring = contrast(browse.focus, browse.surfaceEmphasis)
            assertTrue("$id focus ring on surfaceEmphasis was $ring", ring >= 3f)
        }
    }

    // Settings provider card: Sync/Connect primary, accent-tinted secondaries, red Delete that fills red on focus.
    @Test
    fun providerCardActionsAreReadableInEveryTheme() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            val secondary = contrast(browse.textPrimary, browse.surfaceAccent)
            assertTrue("$id textPrimary on surfaceAccent was $secondary", secondary >= 4.5f)
            val deleteRest = contrast(browse.live, browse.surfaceElevated)
            assertTrue("$id live on surfaceElevated was $deleteRest", deleteRest >= 4.5f)
            val deleteFocused = contrast(contentOnColor(browse.live), browse.live)
            assertTrue("$id label on live fill was $deleteFocused", deleteFocused >= 4.5f)
            val ring = contrast(browse.focus, browse.surfaceElevated)
            assertTrue("$id focus ring on surfaceElevated was $ring", ring >= 3f)
        }
    }

    @Test
    fun focusedUnselectedLabelIsReadableOnAccentFill() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            val ratio = contrast(browse.textPrimary, browse.surfaceAccent)
            assertTrue("$id textPrimary on surfaceAccent was $ratio", ratio >= 4.5f)
            val secondary = contrast(browse.textSecondary, browse.surfaceAccent)
            assertTrue("$id textSecondary on surfaceAccent was $secondary", secondary >= 4.5f)
        }
    }

    @Test
    fun controlContainerSeparatesFromItsBackgroundsInEveryTheme() {
        allThemeIds.forEach { id ->
            val raw = AppPalette.forTheme(id)
            val browse = raw.forBrowsing()
            // A light theme's fill would turn heavy grey at 1.5:1, so it is held to a lower bar.
            val minimum = if (raw.isLight) 1.3f else 1.5f
            listOf(raw, browse).forEach { palette ->
                mapOf(
                    "canvas" to (palette.canvas to minimum),
                    "surface" to (palette.surface to minimum),
                ).forEach { (name, backgroundAndFloor) ->
                    val (background, floor) = backgroundAndFloor
                    val ratio = contrast(raw.controlContainer, background)
                    assertTrue("$id controlContainer on $name was $ratio", ratio >= floor)
                }
            }
        }
    }

    @Test
    fun sheetGlyphsAndRingsAreVisibleOnTheirRowFillsInEveryTheme() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            // Radio ring and unchecked box (textSecondary), checked box (brand) sit on controlContainer rows;
            // the selected radio ring sits on selectedContainer. All are non-text UI, so 3:1.
            val unselectedGlyph = contrast(browse.textSecondary, browse.controlContainer)
            val checkedBox = contrast(browse.brand, browse.controlContainer)
            val selectedGlyph = contrast(browse.onSelectedContainer, browse.selectedContainer)
            val ringOnControl = contrast(browse.focus, browse.controlContainer)
            assertTrue("$id textSecondary on controlContainer was $unselectedGlyph", unselectedGlyph >= 3f)
            assertTrue("$id brand on controlContainer was $checkedBox", checkedBox >= 3f)
            assertTrue("$id onSelectedContainer on selectedContainer was $selectedGlyph", selectedGlyph >= 3f)
            assertTrue("$id focus ring on controlContainer was $ringOnControl", ringOnControl >= 3f)
        }
    }

    @Test
    fun restingTextIsReadableOnCanvasAndSurfaceInEveryTheme() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            listOf(
                "canvas" to browse.canvas,
                "surface" to browse.surface,
                "surfaceElevated" to browse.surfaceElevated,
            ).forEach { (name, background) ->
                val primary = contrast(browse.textPrimary, background)
                val secondary = contrast(browse.textSecondary, background)
                assertTrue("$id textPrimary on $name was $primary", primary >= 4.5f)
                assertTrue("$id textSecondary on $name was $secondary", secondary >= 4.5f)
            }
        }
    }

    @Test
    fun loadingSpinnerBrandIsVisibleOnCanvasInEveryTheme() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            val ratio = contrast(browse.brand, browse.canvas)
            assertTrue("$id brand on canvas was $ratio", ratio >= 3f)
        }
    }

    @Test
    fun browseFocusIsTheAppFocusToken() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id)
            assertEquals(id, palette.focus, palette.forBrowsing().focus)
        }
    }

    @Test
    fun metadataRemainsReadableOnFocusedSurfaces() {
        listOf(AppPalette.classicBlue(), AppPalette.m3Purple(), AppPalette.light()).forEach {
            val browse = it.forBrowsing()
            val background = browse.surfaceEmphasis.luminance()
            val foreground = browse.textTertiary.luminance()
            val contrast = (maxOf(background, foreground) + 0.05f) /
                (minOf(background, foreground) + 0.05f)
            assertTrue("Metadata contrast was $contrast", contrast >= 4.5f)
        }
    }

    @Test
    fun primaryActionsPreserveAccentAndReadableInkAcrossPalettes() {
        val palettes = listOf(
            AppPalette.classicBlue(), AppPalette.m3Purple(), AppPalette.light(),
            AppPalette.classicBlue().copy(brand = Color(0xFF8EDADC)),
            AppPalette.classicBlue().copy(brand = Color(0xFF103858)),
        )
        palettes.forEach { original ->
            val browse = original.forBrowsing()
            assertEquals(original.brand, browse.brand)
            val background = browse.brand.luminance()
            val foreground = browse.onPrimary.luminance()
            val contrast = (maxOf(background, foreground) + 0.05f) /
                (minOf(background, foreground) + 0.05f)
            assertTrue("Primary action contrast was $contrast", contrast >= 4.5f)
        }
    }
}
