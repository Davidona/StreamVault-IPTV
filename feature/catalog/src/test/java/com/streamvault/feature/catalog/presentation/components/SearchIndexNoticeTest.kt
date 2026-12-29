package com.streamvault.feature.catalog.presentation.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.feature.catalog.presentation.vod.VodBrowseDefaults
import com.streamvault.feature.catalog.presentation.vod.VodCategoryKey
import java.util.Locale
import org.junit.Test

class SearchIndexNoticeTest {
    private val themeIds = listOf(
        AppPalette.CLASSIC_BLUE_ID, AppPalette.M3_PURPLE_ID, AppPalette.LIGHT_ID,
        AppPalette.FOREST_ID, AppPalette.SUNSET_ID, AppPalette.OCEAN_ID,
        AppPalette.ROSE_ID, AppPalette.AMOLED_BLACK_ID, AppPalette.VINTAGE_ID,
    )

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    /** The notice has no surface of its own: it sits on the page, which runs from CanvasElevated down to Canvas. */
    @Test
    fun textAndBarMeetContrastInEveryTheme() {
        val original = AppColors.current
        try {
            val lowest = linkedMapOf<String, Pair<Float, String>>()
            themeIds.forEach { id ->
                AppColors.current = AppPalette.forTheme(id)
                val p = BrowseColors.current
                listOf(
                    Triple("TextPrimary/CanvasElevated", contrast(p.textPrimary, p.canvasElevated), 4.5f),
                    Triple("TextPrimary/Canvas", contrast(p.textPrimary, p.canvas), 4.5f),
                    Triple("TextSecondary/CanvasElevated", contrast(p.textSecondary, p.canvasElevated), 4.5f),
                    Triple("TextSecondary/Canvas", contrast(p.textSecondary, p.canvas), 4.5f),
                    Triple("Warning/CanvasElevated", contrast(p.warning, p.canvasElevated), 4.5f),
                    Triple("Warning/Canvas", contrast(p.warning, p.canvas), 4.5f),
                    Triple("Brand/SurfaceEmphasis (bar/track)", contrast(p.brand, p.surfaceEmphasis), 3f),
                ).forEach { (name, ratio, minimum) ->
                    if (ratio < (lowest[name]?.first ?: Float.MAX_VALUE)) lowest[name] = ratio to id
                    assertWithMessage("$id $name").that(ratio).isAtLeast(minimum)
                }
            }
            lowest.forEach { (name, low) -> println("SEARCH_INDEX MIN $name=${low.first} (${low.second})") }
        } finally {
            AppColors.current = original
        }
    }

    @Test
    fun percentIsWrittenTheWayTheLocaleWritesIt() {
        assertThat(formatPercent(42, Locale.US)).isEqualTo("42%")
        assertThat(formatPercent(0, Locale.US)).isEqualTo("0%")
        assertThat(formatPercent(42, Locale.GERMANY)).isEqualTo("42\u00a0%")
        assertThat(formatPercent(42, Locale.forLanguageTag("tr"))).isEqualTo("%42")
    }

    @Test
    fun onlyLibrarySearchesThatUseTheIndexAreAffected() {
        fun affected(query: String, category: VodCategoryKey?) = librarySearchUsesIndex(query, 2, category)

        assertThat(affected("lupin", VodBrowseDefaults.FULL_LIBRARY_CATEGORY)).isTrue()
        assertThat(affected("lupin", VodCategoryKey.provider(5L))).isTrue()
        assertThat(affected("lupin", null)).isTrue()
        assertThat(affected(" l ", VodBrowseDefaults.FULL_LIBRARY_CATEGORY)).isFalse()
        assertThat(affected("", VodBrowseDefaults.FULL_LIBRARY_CATEGORY)).isFalse()
        assertThat(affected("lupin", VodBrowseDefaults.FAVORITES_CATEGORY)).isFalse()
        assertThat(affected("lupin", VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY)).isFalse()
        assertThat(affected("lupin", VodBrowseDefaults.traktListCategory(11L))).isFalse()
    }
}
