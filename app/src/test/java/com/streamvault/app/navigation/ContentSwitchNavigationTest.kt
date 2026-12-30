package com.streamvault.app.navigation

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.AppDestination
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import org.junit.Test

class ContentSwitchNavigationTest {
    private fun policy(
        type: ProviderType = ProviderType.XTREAM_CODES,
        disabled: Set<ProviderContentSection> = emptySet(),
        guide: GuideSourcePolicy = GuideSourcePolicy.AUTO,
        layout: CatalogLayout = CatalogLayout.SPLIT,
    ) = ProviderContentPolicy(type, layout, disabled, guide)

    @Test
    fun allOn_hidesNothing() {
        assertThat(hiddenTopLevelDestinations(policy(), combinedLiveSource = false)).isEmpty()
        assertThat(hiddenTopLevelDestinations(null, combinedLiveSource = false)).isEmpty()
    }

    @Test
    fun liveOff_hidesLiveSportsAndGuide() {
        val hidden = hiddenTopLevelDestinations(policy(disabled = setOf(ProviderContentSection.LIVE)), false)
        assertThat(hidden).containsExactly(
            AppTopLevelDestination.LIVE_TV, AppTopLevelDestination.SPORTS, AppTopLevelDestination.GUIDE
        )
    }

    @Test
    fun combinedLiveSource_keepsLiveTabs() {
        val hidden = hiddenTopLevelDestinations(
            policy(disabled = setOf(ProviderContentSection.LIVE, ProviderContentSection.MOVIES)),
            combinedLiveSource = true
        )
        assertThat(hidden).containsExactly(AppTopLevelDestination.MOVIES)
    }

    @Test
    fun combinedMembers_decideTheMoviesAndSeriesTabs() {
        val active = policy(disabled = setOf(ProviderContentSection.MOVIES))
        val other = policy(disabled = setOf(ProviderContentSection.SERIES))

        assertThat(
            hiddenTopLevelDestinations(
                active, combinedLiveSource = true,
                movieSources = listOf(active, other), seriesSources = listOf(active, other)
            )
        ).isEmpty()
        assertThat(
            hiddenTopLevelDestinations(
                policy(), combinedLiveSource = true,
                movieSources = listOf(active), seriesSources = listOf(other)
            )
        ).containsExactly(AppTopLevelDestination.MOVIES, AppTopLevelDestination.SERIES)
    }

    @Test
    fun guideOff_hidesOnlyTheGuide() {
        assertThat(hiddenTopLevelDestinations(policy(guide = GuideSourcePolicy.DISABLED), false))
            .containsExactly(AppTopLevelDestination.GUIDE)
    }

    @Test
    fun unifiedCatalogue_hidesVodOnlyWhenItIsOff() {
        val on = hiddenTopLevelDestinations(policy(ProviderType.STALKER_PORTAL, layout = CatalogLayout.UNIFIED_VOD), false)
        assertThat(on).isEmpty()
        val off = hiddenTopLevelDestinations(
            policy(
                ProviderType.STALKER_PORTAL,
                disabled = setOf(ProviderContentSection.MOVIES, ProviderContentSection.SERIES),
                layout = CatalogLayout.UNIFIED_VOD
            ),
            false
        )
        assertThat(off).containsExactly(AppTopLevelDestination.MOVIES, AppTopLevelDestination.SERIES)
        assertThat(AppDestination.Vod.isHiddenBy(off)).isTrue()
    }

    @Test
    fun m3uAndJellyfin_neverHideTabs() {
        listOf(ProviderType.M3U, ProviderType.JELLYFIN).forEach { type ->
            assertThat(
                hiddenTopLevelDestinations(
                    policy(type, ProviderContentSection.entries.toSet(), GuideSourcePolicy.DISABLED), false
                )
            ).isEmpty()
        }
    }

    @Test
    fun screensOfHiddenTabsAreHidden() {
        val hidden = setOf(AppTopLevelDestination.LIVE_TV, AppTopLevelDestination.GUIDE, AppTopLevelDestination.MOVIES)
        assertThat(AppDestination.LiveTv(categoryId = 3L).isHiddenBy(hidden)).isTrue()
        assertThat(AppDestination.Guide().isHiddenBy(hidden)).isTrue()
        assertThat(AppDestination.Movies.isHiddenBy(hidden)).isTrue()
        assertThat(AppDestination.Vod.isHiddenBy(hidden)).isFalse()
        assertThat(AppDestination.Home.isHiddenBy(hidden)).isFalse()
        assertThat(AppDestination.Series.isHiddenBy(hidden)).isFalse()
    }
}
