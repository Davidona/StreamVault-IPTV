package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import org.junit.Test

class SectionsTurnedOffTest {
    private fun policy(
        vararg disabled: ProviderContentSection,
        layout: CatalogLayout = CatalogLayout.SPLIT,
        guide: GuideSourcePolicy = GuideSourcePolicy.AUTO,
        type: ProviderType = ProviderType.XTREAM_CODES
    ) = ProviderContentPolicy(type, layout, disabled.toSet(), guide)

    private val allOn = policy()

    @Test
    fun `a new provider has no previous policy and purges nothing`() {
        assertThat(sectionsTurnedOff(null, policy(ProviderContentSection.LIVE))).isEmpty()
    }

    @Test
    fun `nothing changed purges nothing`() {
        assertThat(sectionsTurnedOff(allOn, allOn)).isEmpty()
        val someOff = policy(ProviderContentSection.MOVIES)
        assertThat(sectionsTurnedOff(someOff, someOff)).isEmpty()
    }

    @Test
    fun `each section turned off is purged on its own`() {
        assertThat(sectionsTurnedOff(allOn, policy(ProviderContentSection.LIVE)))
            .containsExactly(PurgedSection.LIVE)
        assertThat(sectionsTurnedOff(allOn, policy(ProviderContentSection.MOVIES)))
            .containsExactly(PurgedSection.MOVIES)
        assertThat(sectionsTurnedOff(allOn, policy(ProviderContentSection.SERIES)))
            .containsExactly(PurgedSection.SERIES)
    }

    @Test
    fun `several sections turned off at once are all purged`() {
        assertThat(
            sectionsTurnedOff(allOn, policy(ProviderContentSection.MOVIES, ProviderContentSection.SERIES))
        ).containsExactly(PurgedSection.MOVIES, PurgedSection.SERIES)
    }

    @Test
    fun `a section that was already off is not purged again`() {
        val old = policy(ProviderContentSection.MOVIES)
        val new = policy(ProviderContentSection.MOVIES, ProviderContentSection.SERIES)
        assertThat(sectionsTurnedOff(old, new)).containsExactly(PurgedSection.SERIES)
    }

    @Test
    fun `a section turned back on purges nothing`() {
        val old = policy(ProviderContentSection.LIVE, ProviderContentSection.MOVIES)
        assertThat(sectionsTurnedOff(old, allOn)).isEmpty()
        // One back on, another off: only the one turned off is purged.
        assertThat(sectionsTurnedOff(old, policy(ProviderContentSection.LIVE, ProviderContentSection.SERIES)))
            .containsExactly(PurgedSection.SERIES)
    }

    @Test
    fun `guide turned off with Live still on purges the guide only`() {
        val new = policy(guide = GuideSourcePolicy.DISABLED)
        assertThat(sectionsTurnedOff(allOn, new)).containsExactly(PurgedSection.GUIDE)
    }

    @Test
    fun `guide turned off by turning Live off is covered by the Live purge`() {
        assertThat(sectionsTurnedOff(allOn, policy(ProviderContentSection.LIVE)))
            .containsExactly(PurgedSection.LIVE)
        // Guide switch and Live off in the same edit: still just Live.
        assertThat(
            sectionsTurnedOff(allOn, policy(ProviderContentSection.LIVE, guide = GuideSourcePolicy.DISABLED))
        ).containsExactly(PurgedSection.LIVE)
    }

    @Test
    fun `guide that was already off is not purged and turning it on purges nothing`() {
        val guideOff = policy(guide = GuideSourcePolicy.DISABLED)
        assertThat(sectionsTurnedOff(guideOff, guideOff)).isEmpty()
        assertThat(sectionsTurnedOff(guideOff, allOn)).isEmpty()
        // Live was off (so guide effectively off) and comes back: nothing to purge.
        assertThat(sectionsTurnedOff(policy(ProviderContentSection.LIVE), allOn)).isEmpty()
    }

    @Test
    fun `other guide policy changes do not purge`() {
        assertThat(sectionsTurnedOff(allOn, policy(guide = GuideSourcePolicy.EXTERNAL_ONLY))).isEmpty()
        assertThat(sectionsTurnedOff(allOn, policy(guide = GuideSourcePolicy.PROVIDER_ONLY))).isEmpty()
    }

    @Test
    fun `unified VOD is purged once when both Movies and Series are off`() {
        val unifiedOn = policy(layout = CatalogLayout.UNIFIED_VOD, type = ProviderType.STALKER_PORTAL)
        val onlyMoviesOff = policy(
            ProviderContentSection.MOVIES,
            layout = CatalogLayout.UNIFIED_VOD,
            type = ProviderType.STALKER_PORTAL
        )
        val bothOff = policy(
            ProviderContentSection.MOVIES,
            ProviderContentSection.SERIES,
            layout = CatalogLayout.UNIFIED_VOD,
            type = ProviderType.STALKER_PORTAL
        )
        // The single catalogue stays while either switch is on.
        assertThat(sectionsTurnedOff(unifiedOn, onlyMoviesOff)).isEmpty()
        assertThat(sectionsTurnedOff(unifiedOn, bothOff)).containsExactly(PurgedSection.UNIFIED_VOD)
        assertThat(sectionsTurnedOff(onlyMoviesOff, bothOff)).containsExactly(PurgedSection.UNIFIED_VOD)
        assertThat(sectionsTurnedOff(bothOff, unifiedOn)).isEmpty()
    }

    @Test
    fun `unified VOD never reports separate movies or series sections`() {
        val unifiedOn = policy(layout = CatalogLayout.UNIFIED_VOD, type = ProviderType.STALKER_PORTAL)
        val everythingOff = policy(
            ProviderContentSection.MOVIES,
            ProviderContentSection.SERIES,
            layout = CatalogLayout.UNIFIED_VOD,
            type = ProviderType.STALKER_PORTAL
        )
        assertThat(sectionsTurnedOff(unifiedOn, everythingOff)).containsExactly(PurgedSection.UNIFIED_VOD)
    }

    @Test
    fun `nothing is ever purged for M3U or Jellyfin whatever disabled set is stored`() {
        for (type in listOf(ProviderType.M3U, ProviderType.JELLYFIN)) {
            val on = policy(type = type)
            val everythingOff = policy(*ProviderContentSection.entries.toTypedArray(), type = type, guide = GuideSourcePolicy.DISABLED)
            assertThat(sectionsTurnedOff(on, everythingOff)).isEmpty()
            assertThat(sectionsTurnedOff(on, policy(ProviderContentSection.LIVE, type = type))).isEmpty()
        }
    }

    @Test
    fun `a section the provider type cannot have is never purged`() {
        // M3U has no separate Series catalogue, so switching it off changes nothing.
        val m3uOn = policy(type = ProviderType.M3U)
        assertThat(sectionsTurnedOff(m3uOn, policy(ProviderContentSection.SERIES, type = ProviderType.M3U))).isEmpty()
        // Jellyfin has no Live TV.
        val jellyfin = policy(type = ProviderType.JELLYFIN)
        assertThat(sectionsTurnedOff(jellyfin, policy(ProviderContentSection.LIVE, type = ProviderType.JELLYFIN)))
            .isEmpty()
    }
}
