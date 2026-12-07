package com.streamvault.core.ui.components

import org.junit.Test

/**
 * Chips in the Live Guide Options dialog, drawn on its SurfaceElevated panel: label and hint at rest, focused and
 * selected. The check mark takes the label's ink, so it is covered by the label pair.
 */
class LiveGuideOptionsContrastTest {

    @Test
    fun `chip label and hint read at rest and focused`() = checkEveryBrowsePalette { browse ->
        mapOf("rest" to browse.controlContainer, "focused" to browse.surfaceAccent).forEach { (state, fill) ->
            expect("textPrimary on $state chip", browse.textPrimary, fill, TEXT_CONTRAST)
            expect("textSecondary hint on $state chip", browse.textSecondary, fill, TEXT_CONTRAST)
        }
    }

    @Test
    fun `selected chip label reads and the fill separates from the panel`() = checkEveryBrowsePalette { browse ->
        expect("onSelectedContainer on selectedContainer", browse.onSelectedContainer, browse.selectedContainer, TEXT_CONTRAST)
        expect("selectedContainer on the options panel (surfaceElevated)", browse.selectedContainer, browse.surfaceElevated, NON_TEXT_CONTRAST)
    }
}
