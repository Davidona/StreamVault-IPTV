package com.streamvault.core.ui.components.sheets

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.forBrowsing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppActionSheetContrastTest {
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

    // The sheet paints on BrowseColors.Surface (browse surface). Labels use textPrimary (title, label, destructive
    // label: destructive rows are marked by position, not by colour), subtitle and supporting text use textSecondary.
    @Test
    fun sheetInkIsReadableOnSurfaceInEveryTheme() {
        allThemeIds.forEach { id ->
            val browse = AppPalette.forTheme(id).forBrowsing()
            val primary = contrast(browse.textPrimary, browse.surface)
            val secondary = contrast(browse.textSecondary, browse.surface)
            assertTrue("$id textPrimary on surface was $primary", primary >= 4.5f)
            assertTrue("$id textSecondary on surface was $secondary", secondary >= 4.5f)
        }
    }

    private fun action(label: String, destructive: Boolean = false) =
        AppSheetAction(label = label, destructive = destructive, onClick = {})

    @Test
    fun destructiveActionsMoveToTheEndKeepingRelativeOrder() {
        val ordered = actionSheetOrder(
            listOf(
                action("a"), action("d1", destructive = true), action("b"),
                action("d2", destructive = true), action("c"),
            ),
        )
        assertEquals(listOf("a", "b", "c", "d1", "d2"), ordered.map { it.label })
    }

    @Test
    fun orderWithoutDestructiveActionsIsUnchanged() {
        val actions = listOf(action("x"), action("y"))
        assertEquals(actions, actionSheetOrder(actions))
    }
}
