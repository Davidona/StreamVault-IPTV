package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pairs used by the Live Source Switcher rows (LiveSourceSwitcher.kt), in every theme. Text is 14sp, so 4.5:1. */
class LiveSourceRowContrastTest {
    private val themes = listOf("classic_blue", "m3_purple", "light", "forest", "sunset", "ocean", "rose", "amoled_black", "vintage")

    private fun contrast(first: Color, second: Color): Float {
        val a = first.luminance()
        val b = second.luminance()
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }

    private fun assertAtLeast(minimum: Float, id: String, pair: String, ink: Color, fill: Color) {
        val ratio = contrast(ink, fill)
        println("SOURCE_ROW $id $pair=$ratio")
        assertTrue("$id $pair was $ratio", ratio >= minimum)
    }

    @Test
    fun selectedRowTextStaysReadableAtRestAndFocused() {
        themes.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            assertAtLeast(4.5f, id, "OnSelectedContainer on SelectedContainer", browse.onSelectedContainer, browse.selectedContainer)
        }
    }

    @Test
    fun unselectedRowTextStaysReadableAtRestAndFocused() {
        themes.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            assertAtLeast(4.5f, id, "TextPrimary on SurfaceElevated", browse.textPrimary, browse.surfaceElevated)
            assertAtLeast(4.5f, id, "TextTertiary on SurfaceElevated", browse.textTertiary, browse.surfaceElevated)
            assertAtLeast(4.5f, id, "TextPrimary on SurfaceAccent", browse.textPrimary, browse.surfaceAccent)
            assertAtLeast(4.5f, id, "TextSecondary on SurfaceAccent", browse.textSecondary, browse.surfaceAccent)
        }
    }
}
