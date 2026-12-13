package com.streamvault.feature.catalog.presentation.components.phone

import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PhonePosterGridSpecTest {
    private val gap = 12.dp

    @Test
    fun `a 360dp phone inside its gutters shows three columns`() {
        val spec = phonePosterGridSpec(availableWidth = 328.dp, gap = gap)

        assertThat(spec.columns).isEqualTo(3)
        assertThat(spec.cardWidth.value).isWithin(0.01f).of(101.33f)
    }

    @Test
    fun `a 412dp phone still shows three columns, with wider posters`() {
        val spec = phonePosterGridSpec(availableWidth = 380.dp, gap = gap)

        assertThat(spec.columns).isEqualTo(3)
        assertThat(spec.cardWidth.value).isGreaterThan(110f)
    }

    @Test
    fun `a very narrow phone keeps three columns and narrows the posters`() {
        val spec = phonePosterGridSpec(availableWidth = 288.dp, gap = gap)

        assertThat(spec.columns).isEqualTo(3)
        assertThat(spec.cardWidth.value).isWithin(0.01f).of(88f)
    }

    @Test
    fun `an upright tablet shows six columns`() {
        val spec = phonePosterGridSpec(availableWidth = 768.dp, gap = gap)

        assertThat(spec.columns).isEqualTo(6)
    }

    @Test
    fun `the columns and their gaps never add up to more than the width`() {
        for (width in 280..900 step 7) {
            val spec = phonePosterGridSpec(availableWidth = width.dp, gap = gap)
            val used = spec.cardWidth.value * spec.columns + gap.value * (spec.columns - 1)

            assertThat(used).isAtMost(width + 0.01f)
            assertThat(spec.columns).isAtLeast(CatalogPhoneMetrics.PosterGridMinColumns)
        }
    }

    @Test
    fun `posters keep the two to three shape`() {
        val spec = phonePosterGridSpec(availableWidth = 328.dp, gap = gap)

        assertThat(spec.cardHeight.value).isWithin(0.01f).of(spec.cardWidth.value * 1.5f)
    }

    @Test
    fun `from four columns up no poster is narrower than the minimum cell`() {
        for (width in 440..900 step 5) {
            val spec = phonePosterGridSpec(availableWidth = width.dp, gap = gap)

            assertThat(spec.cardWidth.value).isAtLeast(PhonePosterGridMinCellCompact.value)
        }
    }

    @Test
    fun `an upright tablet with the tablet cell shows five larger posters`() {
        // 800dp wide inside 24dp gutters, 16dp between cards, 132dp minimum cell.
        val spec = phonePosterGridSpec(availableWidth = 752.dp, gap = 16.dp, minCell = 132.dp)
        assertThat(spec.columns).isEqualTo(5)
        assertThat(spec.cardWidth.value).isWithin(0.01f).of(137.6f)
    }
}
