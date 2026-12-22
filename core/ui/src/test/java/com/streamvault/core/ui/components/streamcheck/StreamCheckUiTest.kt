package com.streamvault.core.ui.components.streamcheck

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.components.NON_TEXT_CONTRAST
import com.streamvault.core.ui.components.TEXT_CONTRAST
import com.streamvault.core.ui.components.checkEveryBrowsePalette
import com.streamvault.core.ui.components.pageBackdrops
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
    fun `size keeps its order in right-to-left text and is left out when unknown`() {
        assertThat(streamSizeText(1920, 1080)).isEqualTo("\u20661920×1080\u2069")
        assertThat(streamSizeText(1920, 1080, 50)).isEqualTo("\u20661920×1080@50\u2069")
        assertThat(streamSizeText(0, 1080, 50)).isNull()
    }
}
