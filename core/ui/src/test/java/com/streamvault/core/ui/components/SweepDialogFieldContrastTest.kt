package com.streamvault.core.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import org.junit.Test

/**
 * Rule 25 ratios for the pairs the rule 27 sweep added or changed: the outlined text fields built with
 * tvOutlinedFieldColors (rename group, Live order, Stremio service URL, plugin and webhook fields), the order
 * editor actions, and the catalog card scrim. Token names in the pair labels are the `AppPalette` roles of the
 * browse palette.
 */
class SweepDialogFieldContrastTest {
    @Test
    fun `outlined field fill holds its edge and its ink and ring read, at rest and focused`() = checkEveryBrowsePalette { browse ->
        val rest = inputFieldColors(browse, focused = false)
        val focused = inputFieldColors(browse, focused = true)
        expect("rest fill against surface", rest.container, browse.surface, NON_TEXT_CONTRAST)
        expect("rest fill against surfaceElevated", rest.container, browse.surfaceElevated, NON_TEXT_CONTRAST)
        expect("rest value on rest fill", rest.text, rest.container, TEXT_CONTRAST)
        expect("rest label on rest fill", rest.placeholder, rest.container, TEXT_CONTRAST)
        expect("focused value on focused fill", focused.text, focused.container, TEXT_CONTRAST)
        expect("focused label on focused fill", focused.placeholder, focused.container, TEXT_CONTRAST)
        expect("focus ring against rest fill", browse.focus, rest.container, NON_TEXT_CONTRAST)
        expect("focus ring against surface", browse.focus, browse.surface, NON_TEXT_CONTRAST)
    }

    @Test
    fun `Save Order label and fill read on the dialog panel`() = checkEveryBrowsePalette { browse ->
        expect("onPrimary on brand", browse.onPrimary, browse.brand, TEXT_CONTRAST)
        expect("brand against surface", browse.brand, browse.surface, NON_TEXT_CONTRAST)
        expect("textPrimary on surfaceAccent (focused Cancel)", browse.textPrimary, browse.surfaceAccent, TEXT_CONTRAST)
        expect("focus ring against surfaceAccent", browse.focus, browse.surfaceAccent, NON_TEXT_CONTRAST)
    }

    @Test
    fun `catalog card title reads on the 0_6 scrim over the brightest artwork`() {
        val scrim = Color.Black.copy(alpha = 0.6f).compositeOver(Color.White)
        val ratio = contrastRatio(Color.White, scrim)
        check(ratio >= TEXT_CONTRAST) { "White title on Black at 0.6 over White artwork: %.2f:1".format(ratio) }
    }
}
