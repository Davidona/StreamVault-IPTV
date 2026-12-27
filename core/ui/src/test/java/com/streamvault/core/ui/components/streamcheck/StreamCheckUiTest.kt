package com.streamvault.core.ui.components.streamcheck

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.components.NON_TEXT_CONTRAST
import com.streamvault.core.ui.components.TEXT_CONTRAST
import com.streamvault.core.ui.components.checkEveryBrowsePalette
import com.streamvault.core.ui.components.pageBackdrops
import com.streamvault.core.ui.design.contentOnColor
import java.util.Locale
import org.junit.Test

class StreamCheckUiTest {
    @Test
    fun `every result pill is readable in every theme`() = checkEveryBrowsePalette { palette ->
        StreamCheckResult.entries.forEach { result ->
            expect("$result ink on its pill", streamCheckInk(result, palette), streamCheckContainer(result, palette), TEXT_CONTRAST)
        }
    }

    @Test
    fun `every level is readable on the badge in every theme`() = checkEveryBrowsePalette { palette ->
        val badge = streamCheckContainer(StreamCheckResult.WORKING, palette)
        StreamQualityLevel.entries.forEach { level ->
            expect("$level text, line or block on the badge", streamValueColor(level, palette), badge, TEXT_CONTRAST)
        }
        val block = streamValueColor(StreamQualityLevel.BEST, palette)
        expect("ink on the 4K block", contentOnColor(block), block, TEXT_CONTRAST)
    }

    @Test
    fun `without colors every level uses the text color and stays readable in every theme`() = checkEveryBrowsePalette { palette ->
        val badge = streamCheckContainer(StreamCheckResult.WORKING, palette)
        StreamQualityLevel.entries.forEach { level ->
            val color = streamValueColor(level, palette, colored = false)
            assertThat(color).isEqualTo(palette.textPrimary)
            expect("$level without color on the badge", color, badge, TEXT_CONTRAST)
        }
        expect("ink on the 4K block without color", contentOnColor(palette.textPrimary), palette.textPrimary, TEXT_CONTRAST)
    }

    @Test
    fun `the check button and its status text are readable in every theme`() = checkEveryBrowsePalette { palette ->
        expect("textPrimary on controlContainer", palette.textPrimary, palette.controlContainer, TEXT_CONTRAST)
        (pageBackdrops(palette) + ("SurfaceElevated" to palette.surfaceElevated)).forEach { (name, backdrop) ->
            expect("textSecondary on $name", palette.textSecondary, backdrop, TEXT_CONTRAST)
            expect("focus ring on $name", palette.focus, backdrop, NON_TEXT_CONTRAST)
        }
    }

    @Test
    fun `bitrate is shown with sensible precision`() {
        assertThat(bitrateAmount(850_400L, Locale.US)).isEqualTo("850")
        assertThat(bitrateAmount(6_240_000L, Locale.US)).isEqualTo("6.2")
        assertThat(bitrateAmount(6_240_000L, Locale.GERMANY)).isEqualTo("6,2")
        assertThat(bitrateAmount(17_600_000L, Locale.US)).isEqualTo("18")
    }

    @Test
    fun `channels that show the same bitrate are rated the same`() {
        listOf(14_600_000L, 15_400_000L).forEach { bps ->
            assertThat(bitrateAmount(bps, Locale.US)).isEqualTo("15")
            assertThat(shownBitrateBps(bps)).isEqualTo(15_000_000L)
        }
        assertThat(bitrateLevel(shownBitrateBps(14_960_000L), 3840, 2160, efficientCodec = true)).isEqualTo(StreamQualityLevel.OK)
        assertThat(shownBitrateBps(3_960_000L)).isEqualTo(4_000_000L)
        assertThat(shownBitrateBps(850_400L)).isEqualTo(850_000L)
    }
}
