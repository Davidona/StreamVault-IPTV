package com.streamvault.feature.playback.multiview

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.design.AppPalette
import org.junit.Test

class MultiViewSlotContrastTest {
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
    fun focusRingIsVisibleOnSlotFillAndOnTheBlackGridInEveryTheme() {
        allThemeIds.forEach { id ->
            val ring = AppPalette.forTheme(id).focusOverVideo
            val onSlot = contrast(ring, MultiViewSlotFill)
            val onGrid = contrast(ring, Color.Black)
            println("MULTIVIEW $id FocusOverVideo/Slot=$onSlot FocusOverVideo/Grid=$onGrid")
            assertThat(onSlot).isAtLeast(3f)
            assertThat(onGrid).isAtLeast(3f)
        }
    }
}
