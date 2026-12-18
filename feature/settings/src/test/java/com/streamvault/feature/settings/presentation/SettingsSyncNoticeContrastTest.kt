package com.streamvault.feature.settings.presentation

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.streamvault.core.ui.design.AppPalette
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrast of the provider card sync lines (sync notice text and the "Warnings:" text, both textSecondary; the former green success token measured 4.42 in vintage) against both
 * ends of the `settingsDetailPanel` gradient in all nine themes.
 */
class SettingsSyncNoticeContrastTest {
    private val themeIds = listOf(
        AppPalette.CLASSIC_BLUE_ID,
        AppPalette.M3_PURPLE_ID,
        AppPalette.LIGHT_ID,
        AppPalette.FOREST_ID,
        AppPalette.SUNSET_ID,
        AppPalette.OCEAN_ID,
        AppPalette.ROSE_ID,
        AppPalette.AMOLED_BLACK_ID,
        AppPalette.VINTAGE_ID,
    )

    private fun panelStops(palette: AppPalette): List<Color> =
        listOf(lerp(palette.surfaceElevated, palette.brand, 0.035f), palette.surface)

    @Test
    fun noticeAndWarningsTextMeetFourPointFiveInEveryTheme() {
        themeIds.forEach { themeId ->
            val palette = AppPalette.forTheme(themeId)
            panelStops(palette).forEachIndexed { index, stop ->
                val ratio = settingsContrastRatio(palette.textSecondary, stop)
                println("RATIO $themeId | textSecondary notice on panel stop $index | ${"%.2f".format(ratio)}")
                assertTrue("$themeId notice on panel stop $index = $ratio, expected >= 4.5", ratio >= 4.5)
            }
        }
    }
}
