package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Up Next prompt mixes raw palette tokens (AppColors: panel, text, brand, focus) with browsing-derived ones
 * (BrowseColors: OnPrimary, ControlContainer), so each pair is measured exactly as it renders.
 */
class NextEpisodePromptContrastTest {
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
    fun promptTextAndNonTextPairsMeetThresholdsInEveryTheme() {
        allThemeIds.forEach { id ->
            val app = AppPalette.forTheme(id)
            val browse = app.forBrowsing()
            val text = listOf(
                "TextPrimary/CanvasElevated" to contrast(app.textPrimary, app.canvasElevated),
                "TextSecondary/CanvasElevated" to contrast(app.textSecondary, app.canvasElevated),
                "OnPrimary(browse)/Brand" to contrast(browse.onPrimary, app.brand),
                "TextPrimary/ControlContainer(browse)" to contrast(app.textPrimary, browse.controlContainer),
            )
            val nonText = listOf(
                "Focus/CanvasElevated" to contrast(app.focus, app.canvasElevated),
                "Brand/CanvasElevated (arc)" to contrast(app.brand, app.canvasElevated),
            )
            text.forEach { (pair, ratio) ->
                println("UPNEXT $id $pair=$ratio")
                assertTrue("$id $pair $ratio", ratio >= 4.5f)
            }
            nonText.forEach { (pair, ratio) ->
                println("UPNEXT $id $pair=$ratio")
                assertTrue("$id $pair $ratio", ratio >= 3f)
            }
            println("UPNEXT $id (info) ControlContainer(browse)/CanvasElevated=${contrast(browse.controlContainer, app.canvasElevated)}")
        }
    }
}
