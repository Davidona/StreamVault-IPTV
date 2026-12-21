package com.streamvault.app.navigation

import com.google.common.truth.Truth.assertThat
import com.streamvault.app.R
import com.streamvault.data.sync.ProviderSyncProgress
import com.streamvault.data.sync.SyncProgressAggregate
import com.streamvault.data.sync.SyncProgressSession
import com.streamvault.domain.sync.Section
import com.streamvault.domain.sync.SyncProgress
import org.junit.Test

class CatalogRefreshStatusTest {
    @Test
    fun `no refresh gives no status`() {
        assertThat((null as SyncProgressAggregate?).toCatalogRefreshStatus()).isNull()
    }

    @Test
    fun `status carries the representative section and provider count`() {
        val aggregate = aggregate(Section.VOD, activeProviderCount = 2)

        assertThat(aggregate.toCatalogRefreshStatus())
            .isEqualTo(CatalogRefreshStatus(Section.VOD, activeProviderCount = 2))
    }

    @Test
    fun `every section has its own label`() {
        assertThat(catalogRefreshLabelRes(Section.LIVE)).isEqualTo(R.string.refresh_status_channels)
        assertThat(catalogRefreshLabelRes(Section.VOD)).isEqualTo(R.string.refresh_status_movies)
        assertThat(catalogRefreshLabelRes(Section.SERIES)).isEqualTo(R.string.refresh_status_series)
    }

    @Test
    fun `player and multi-view are immersive so the notice is not shown there`() {
        assertThat(isImmersiveRoute(AppRoutePatterns.PLAYER)).isTrue()
        assertThat(isImmersiveRoute(AppRoutePatterns.MULTI_VIEW)).isTrue()
        assertThat(isImmersiveRoute(AppRoutePatterns.SETTINGS)).isFalse()
    }

    private fun aggregate(section: Section, activeProviderCount: Int) = SyncProgressAggregate(
        activeProviderCount = activeProviderCount,
        representative = ProviderSyncProgress(
            session = SyncProgressSession(providerId = 1L, epoch = 1L),
            progress = SyncProgress(section = section, current = 1, total = 10, currentLabel = "", itemsIndexed = 5)
        )
    )
}
