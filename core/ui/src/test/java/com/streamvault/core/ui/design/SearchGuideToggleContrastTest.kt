package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** The TV guide controls of Search: the "Include TV guide" row and the "On now" / "Next 24 h" switch below it. */
class SearchGuideToggleContrastTest {
    private val themes = listOf(
        "classic_blue", "m3_purple", "light", "forest", "sunset", "ocean", "rose", "amoled_black", "vintage"
    )

    @Test
    fun toggleRowIsReadableInEveryTheme() {
        themes.forEach { id ->
            val palette = AppPalette.forTheme(id).forBrowsing()
            expect(id, "TextPrimary/ControlContainer", palette.textPrimary, palette.controlContainer, 4.5f)
            expect(id, "TextSecondary/ControlContainer (empty box)", palette.textSecondary, palette.controlContainer, 3f)
            expect(id, "OnPrimary/Brand (check)", palette.onPrimary, palette.brand, 3f)
            expect(id, "Focus/ControlContainer", palette.focus, palette.controlContainer, 3f)
            expect(id, "OnSelectedContainer/SelectedContainer", palette.onSelectedContainer, palette.selectedContainer, 4.5f)
            // The focus ring is drawn outside each half with a gap, on the control's own container.
            expect(id, "SelectedContainer/ControlContainer", palette.selectedContainer, palette.controlContainer, 3f)
            // "Nothing matching is on now", and the button beside it.
            expect(id, "TextSecondary/Canvas", palette.textSecondary, palette.canvas, 4.5f)
            expect(id, "Focus/Canvas", palette.focus, palette.canvas, 3f)
        }
    }

    private fun expect(id: String, pair: String, ink: Color, fill: Color, floor: Float) {
        val lighter = maxOf(ink.luminance(), fill.luminance())
        val darker = minOf(ink.luminance(), fill.luminance())
        val ratio = (lighter + 0.05f) / (darker + 0.05f)
        println("GUIDE_TOGGLE $id $pair=$ratio")
        assertTrue("$id $pair $ratio", ratio >= floor)
    }
}
