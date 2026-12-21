package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import com.streamvault.feature.settings.R
import org.junit.Test

class SettingsProviderContentSummaryTest {
    private fun policy(
        type: ProviderType = ProviderType.XTREAM_CODES,
        disabled: Set<ProviderContentSection> = emptySet(),
        guide: GuideSourcePolicy = GuideSourcePolicy.AUTO,
        layout: CatalogLayout = CatalogLayout.SPLIT,
    ) = ProviderContentPolicy(type, layout, disabled, guide)

    @Test
    fun allOn_hasNoSummaryAndShowsEveryTile() {
        val p = policy()
        assertThat(turnedOffSectionLabels(p)).isEmpty()
        assertThat(ContentTile.entries.all { p.showsTile(it) }).isTrue()
    }

    @Test
    fun moviesAndGuideOff_listsThemAndHidesTheirTiles() {
        val p = policy(disabled = setOf(ProviderContentSection.MOVIES), guide = GuideSourcePolicy.DISABLED)
        assertThat(turnedOffSectionLabels(p))
            .containsExactly(R.string.settings_diagnostic_movies, R.string.settings_diagnostic_epg).inOrder()
        assertThat(p.showsTile(ContentTile.MOVIES)).isFalse()
        assertThat(p.showsTile(ContentTile.GUIDE)).isFalse()
        assertThat(p.showsTile(ContentTile.LIVE)).isTrue()
    }

    @Test
    fun liveOff_doesNotListTheGuideSeparately() {
        val p = policy(type = ProviderType.STALKER_PORTAL, disabled = setOf(ProviderContentSection.LIVE))
        assertThat(turnedOffSectionLabels(p)).containsExactly(R.string.settings_diagnostic_live)
        assertThat(p.showsTile(ContentTile.GUIDE)).isFalse()
    }

    @Test
    fun unifiedVodOn_doesNotReportSeriesOff() {
        val p = policy(type = ProviderType.STALKER_PORTAL, layout = CatalogLayout.UNIFIED_VOD)
        assertThat(turnedOffSectionLabels(p)).isEmpty()
        assertThat(p.showsTile(ContentTile.SERIES)).isTrue()
    }

    @Test
    fun m3uAndJellyfin_ignoreStoredSwitches() {
        listOf(ProviderType.M3U, ProviderType.JELLYFIN).forEach { type ->
            val p = policy(
                type = type,
                disabled = ProviderContentSection.entries.toSet(),
                guide = GuideSourcePolicy.DISABLED,
            )
            assertThat(turnedOffSectionLabels(p)).isEmpty()
            assertThat(ContentTile.entries.all { p.showsTile(it) }).isTrue()
        }
    }
}
