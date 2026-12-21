package com.streamvault.feature.playback.player.overlay

import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test

class DiagnosticsSecondsFormattingTest {

    @Test
    fun `formats milliseconds as seconds with one decimal`() {
        assertThat(formatDiagnosticsSeconds(12_500L, Locale.US)).isEqualTo("12.5")
        assertThat(formatDiagnosticsSeconds(0L, Locale.US)).isEqualTo("0.0")
    }

    @Test
    fun `uses the locale decimal separator`() {
        assertThat(formatDiagnosticsSeconds(15_000L, Locale.GERMANY)).isEqualTo("15,0")
    }

    @Test
    fun `negative values clamp to zero`() {
        assertThat(formatDiagnosticsSeconds(-250L, Locale.US)).isEqualTo("0.0")
    }
}
