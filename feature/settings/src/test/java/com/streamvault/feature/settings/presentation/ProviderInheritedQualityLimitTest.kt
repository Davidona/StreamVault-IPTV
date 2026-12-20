package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.PlaybackConnectionType
import com.streamvault.domain.settings.PlaybackQualityLimit
import com.streamvault.domain.settings.PlaybackQualityPreferences
import com.streamvault.domain.settings.PlaybackQualityProfile
import org.junit.Test

class ProviderInheritedQualityLimitTest {
    private fun text(wifi: Int?, ethernet: Int?) =
        inheritedLimitText(wifi, ethernet, "Wi-Fi", "Ethernet") { it?.toString() ?: "none" }

    @Test
    fun `the inherited limit counts the connection limits too`() {
        val preferences = PlaybackQualityPreferences(
            profile = PlaybackQualityProfile.CUSTOM,
            customLimit = PlaybackQualityLimit(2160),
            wifiLimit = PlaybackQualityLimit(1080)
        )

        assertThat(preferences.effectiveLimit(PlaybackConnectionType.WIFI).maxVideoHeight).isEqualTo(1080)
        assertThat(preferences.effectiveLimit(PlaybackConnectionType.ETHERNET).maxVideoHeight).isEqualTo(2160)
    }

    @Test
    fun `connections are named only when they differ`() {
        assertThat(text(1080, 1080)).isEqualTo("1080")
        assertThat(text(null, null)).isEqualTo("none")
        assertThat(text(1080, null)).isEqualTo("Wi-Fi 1080 · Ethernet none")
    }
}
