package com.streamvault.core.ui.components.dialogs

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.design.forBrowsing
import org.junit.Assert.assertTrue
import org.junit.Test

/** The dialog check row draws a textSecondary box outline, brand-filled when checked, on the secondary button fill. */
class PremiumDialogCheckRowContrastTest {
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

    private fun check(id: String, label: String, a: Color, b: Color, floor: Float) {
        val ratio = contrast(a, b)
        println("CHECKROW $id $label=$ratio")
        assertTrue("$id $label was $ratio, needs $floor", ratio >= floor)
    }

    @Test
    fun checkRowLabelBoxAndTickMeetThresholdsInEveryThemeAndState() {
        allThemeIds.forEach { id ->
            val app = AppPalette.forTheme(id)
            listOf(app to false, app.forBrowsing() to true).forEach { (palette, browse) ->
                val tag = if (browse) "$id/browse" else id
                val colors = premiumDialogButtonColors(palette, browse, destructive = false, emphasized = false, destructiveRestAlpha = 0.2f)
                check(tag, "label/rest", colors.content, colors.container, 4.5f)
                check(tag, "label/focused", colors.focusedContent, colors.focusedContainer, 4.5f)
                listOf("rest" to colors.container, "focused" to colors.focusedContainer).forEach { (state, fill) ->
                    check(tag, "outline/$state", palette.textSecondary, fill, 3f)
                }
                check(tag, "tick/box", contentOnColor(palette.brand), palette.brand, 3f)
            }
        }
    }
}
