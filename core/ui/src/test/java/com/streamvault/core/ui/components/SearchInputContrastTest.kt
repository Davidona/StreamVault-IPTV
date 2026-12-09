package com.streamvault.core.ui.components

import com.streamvault.core.ui.components.dialogs.premiumDialogFieldBackdrops
import org.junit.Test
import kotlin.math.pow
import kotlin.math.sqrt

/** Checks the inks [inputFieldColors] draws in every theme, at rest and focused (tonal selected fill plus ring, rule 15). */
class SearchInputContrastTest {

    // Rule 7 for a stroke-free input: the fill is the only mark of the field, so it holds 3:1 on its backdrops.
    @Test
    fun `rest fill holds 3 to 1 against the canvas and the surface`() = checkEveryBrowsePalette { browse ->
        val rest = inputFieldColors(browse, focused = false)
        expect("rest container against canvas", rest.container, browse.canvas, NON_TEXT_CONTRAST)
        expect("rest container against surface", rest.container, browse.surface, NON_TEXT_CONTRAST)
        expect("rest container against surfaceElevated", rest.container, browse.surfaceElevated, NON_TEXT_CONTRAST)
    }

    @Test
    fun `text placeholder and icon are readable at rest`() = checkEveryBrowsePalette { browse ->
        val rest = inputFieldColors(browse, focused = false)
        expect("value on rest container", rest.text, rest.container, TEXT_CONTRAST)
        expect("placeholder on rest container", rest.placeholder, rest.container, TEXT_CONTRAST)
        expect("icon on rest container", rest.icon, rest.container, NON_TEXT_CONTRAST)
        expect("cursor on rest container", rest.cursor, rest.container, NON_TEXT_CONTRAST)
    }

    @Test
    fun `text placeholder icon and cursor are readable when focused`() = checkEveryBrowsePalette { browse ->
        val focused = inputFieldColors(browse, focused = true)
        expect("value on focused container", focused.text, focused.container, TEXT_CONTRAST)
        expect("placeholder on focused container", focused.placeholder, focused.container, TEXT_CONTRAST)
        expect("icon on focused container", focused.icon, focused.container, NON_TEXT_CONTRAST)
        expect("cursor on focused container", focused.cursor, focused.container, NON_TEXT_CONTRAST)
    }

    // A hint in the value's own ink reads as typed text. Themes whose ink has no room above 4.5:1 are exempt.
    @Test
    fun `focused placeholder is dimmer than the value when the ink has room`() = checkEveryBrowsePalette { browse ->
        val focused = inputFieldColors(browse, focused = true)
        val valueContrast = contrastRatio(focused.text, focused.container)
        val placeholderContrast = contrastRatio(focused.placeholder, focused.container)
        if (valueContrast >= TEXT_CONTRAST + 1f) {
            expect("value against placeholder on focused container", focused.text, focused.placeholder, 1.3f)
        }
        expect("placeholder on focused container", focused.placeholder, focused.container, TEXT_CONTRAST)
        check(placeholderContrast <= valueContrast)
    }

    // Rule 15: nothing at rest may look focused, and the focus fill plus its ring must stand out from the page.
    @Test
    fun `focused field reads apart from rest and from the page`() = checkEveryBrowsePalette { browse ->
        val rest = inputFieldColors(browse, focused = false)
        val focused = inputFieldColors(browse, focused = true)
        // Light themes cannot separate two mid-tone fills further; the ring and scale carry the rest.
        expect("rest container against focused container", rest.container, focused.container, FILL_APART)
        pageBackdrops(browse).forEach { (where, backdrop) ->
            expect("focus ring against $where", browse.focus, backdrop, NON_TEXT_CONTRAST)
            expect("focused container against $where", focused.container, backdrop, NON_TEXT_CONTRAST)
        }
    }

    // The multiview picker draws its search field inside PremiumDialog, whose body is surfaceElevated with a
    // brandMuted tint fading out over the top: not a page backdrop, so it is checked here.
    @Test
    fun `field and focus ring hold 3 to 1 on the dialog backdrop`() = checkEveryBrowsePalette { browse ->
        val backdrops = premiumDialogFieldBackdrops(browse)
        val rest = inputFieldColors(browse, focused = false, backdrops)
        val focused = inputFieldColors(browse, focused = true, backdrops)
        expect("rest text on container", rest.text, rest.container, TEXT_CONTRAST)
        expect("rest placeholder on container", rest.placeholder, rest.container, TEXT_CONTRAST)
        backdrops.forEachIndexed { index, backdrop ->
            expect("rest container against dialog backdrop $index", rest.container, backdrop, NON_TEXT_CONTRAST)
            expect("focused container against dialog backdrop $index", focused.container, backdrop, NON_TEXT_CONTRAST)
            expect("focus ring against dialog backdrop $index", browse.focus, backdrop, NON_TEXT_CONTRAST)
        }
    }

    // O-A3-4: the tonal selected fill sat 9 to 69 RGB units from the primary fill; the focused input is now tint-free.
    @Test
    fun `focused fill is neutral and apart from the primary fill`() = checkEveryBrowsePalette { browse ->
        val fill = inputFieldColors(browse, focused = true).container
        val spread = (maxOf(fill.red, fill.green, fill.blue) - minOf(fill.red, fill.green, fill.blue)) * 255f
        check(spread < 1f) { "focused fill carries a tint of $spread" }
        val distance = sqrt(
            ((fill.red - browse.brand.red) * 255f).pow(2) +
                ((fill.green - browse.brand.green) * 255f).pow(2) +
                ((fill.blue - browse.brand.blue) * 255f).pow(2)
        )
        check(distance >= BRAND_APART) { "focused fill is only %.0f RGB units from brand".format(distance) }
    }

    private companion object {
        const val FILL_APART = 1.4f
        const val BRAND_APART = 30f
    }
}
