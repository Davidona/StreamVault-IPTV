package com.streamvault.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProviderContentPolicyTest {
    private val allSubsets: List<Set<ProviderContentSection>> = (0 until 8).map { mask ->
        ProviderContentSection.entries.filterIndexed { index, _ -> mask and (1 shl index) != 0 }.toSet()
    }

    @Test
    fun `truth table across type layout disabled set and guide policy`() {
        var cases = 0
        for (type in ProviderType.entries) {
            for (layout in listOf(CatalogLayout.UNKNOWN, CatalogLayout.SPLIT, CatalogLayout.UNIFIED_VOD)) {
                for (disabled in allSubsets) {
                    for (guide in listOf(GuideSourcePolicy.AUTO, GuideSourcePolicy.DISABLED)) {
                        val policy = ProviderContentPolicy(type, layout, disabled, guide)
                        val label = "type=$type layout=$layout disabled=$disabled guide=$guide"
                        val switchable = type == ProviderType.XTREAM_CODES || type == ProviderType.STALKER_PORTAL
                        assertThat(policy.sectionsSwitchable).isEqualTo(switchable)
                        // M3U and Jellyfin ignore the stored set: every supported section is on.
                        val effective = if (switchable) disabled else emptySet()

                        val supportsLive = type != ProviderType.JELLYFIN
                        val supportsSeries = type != ProviderType.M3U
                        val liveOn = supportsLive && ProviderContentSection.LIVE !in effective
                        val moviesOn = ProviderContentSection.MOVIES !in effective
                        val seriesOn = supportsSeries && ProviderContentSection.SERIES !in effective
                        val vodOn = moviesOn || seriesOn
                        val unified = layout == CatalogLayout.UNIFIED_VOD

                        assertThat(policy.supports(ProviderContentSection.LIVE)).isEqualTo(supportsLive)
                        assertThat(policy.supports(ProviderContentSection.MOVIES)).isTrue()
                        assertThat(policy.supports(ProviderContentSection.SERIES)).isEqualTo(supportsSeries)

                        assertWithLabel(label, policy.liveEnabled, liveOn)
                        assertWithLabel(label, policy.vodEnabled, vodOn)
                        assertWithLabel(label, policy.moviesEnabled, if (unified) vodOn else moviesOn)
                        assertWithLabel(label, policy.seriesEnabled, !unified && seriesOn)
                        val guideOn = when (type) {
                            ProviderType.XTREAM_CODES, ProviderType.STALKER_PORTAL -> liveOn && guide != GuideSourcePolicy.DISABLED
                            // M3U: not gated by the policy (its own guide rules apply); Jellyfin has no guide.
                            ProviderType.M3U -> true
                            ProviderType.JELLYFIN -> false
                        }
                        assertWithLabel(label, policy.guideEnabled, guideOn)
                        assertWithLabel(label, policy.hasAnyContentEnabled, liveOn || moviesOn || seriesOn)

                        assertWithLabel(label, policy.isEnabled(ProviderContentSection.LIVE), liveOn)
                        assertWithLabel(label, policy.isEnabled(ProviderContentSection.MOVIES), if (unified) vodOn else moviesOn)
                        assertWithLabel(label, policy.isEnabled(ProviderContentSection.SERIES), if (unified) vodOn else seriesOn)

                        assertWithLabel(label, policy.allows(ContentType.LIVE), liveOn)
                        assertWithLabel(label, policy.allows(ContentType.VOD), vodOn)
                        assertWithLabel(label, policy.allows(ContentType.MOVIE), if (unified) vodOn else moviesOn)
                        assertWithLabel(label, policy.allows(ContentType.SERIES), if (unified) vodOn else seriesOn)
                        assertWithLabel(label, policy.allows(ContentType.SERIES_EPISODE), if (unified) vodOn else seriesOn)
                        cases++
                    }
                }
            }
        }
        assertThat(cases).isEqualTo(4 * 3 * 8 * 2)
    }

    private fun assertWithLabel(label: String, actual: Boolean, expected: Boolean) {
        com.google.common.truth.Truth.assertWithMessage(label).that(actual).isEqualTo(expected)
    }

    @Test
    fun `guide is kept in the stored policy but off while live is off`() {
        val policy = ProviderContentPolicy(
            ProviderType.XTREAM_CODES, CatalogLayout.SPLIT,
            setOf(ProviderContentSection.LIVE), GuideSourcePolicy.AUTO
        )
        assertThat(policy.guideSourcePolicy).isEqualTo(GuideSourcePolicy.AUTO)
        assertThat(policy.guideEnabled).isFalse()
    }

    @Test
    fun `jellyfin configuration never has live or a guide`() {
        val policy = JellyfinConfig("https://j.test", "u", "t").contentPolicy(CatalogLayout.UNKNOWN)
        assertThat(policy.liveEnabled).isFalse()
        assertThat(policy.guideEnabled).isFalse()
        assertThat(policy.hasAnyContentEnabled).isTrue()
    }

    @Test
    fun `m3u ignores a stored disabled set and its guide is never gated`() {
        val config = M3uConfig(
            "https://m.test/list.m3u",
            guideSourcePolicy = GuideSourcePolicy.DISABLED,
            disabledContentSections = ProviderContentSection.entries.toSet()
        )
        val policy = config.contentPolicy(CatalogLayout.UNKNOWN)
        assertThat(policy.sectionsSwitchable).isFalse()
        assertThat(policy.liveEnabled).isTrue()
        assertThat(policy.moviesEnabled).isTrue()
        assertThat(policy.hasAnyContentEnabled).isTrue()
        assertThat(policy.guideEnabled).isTrue()
    }

    @Test
    fun `jellyfin ignores a stored disabled set`() {
        val policy = JellyfinConfig("https://j.test", "u", "t", disabledContentSections = ProviderContentSection.entries.toSet())
            .contentPolicy(CatalogLayout.UNKNOWN)
        assertThat(policy.sectionsSwitchable).isFalse()
        assertThat(policy.moviesEnabled).isTrue()
        assertThat(policy.seriesEnabled).isTrue()
        assertThat(policy.hasAnyContentEnabled).isTrue()
    }

    @Test
    fun `xtream and stalker with every section off have nothing enabled`() {
        listOf(ProviderType.XTREAM_CODES, ProviderType.STALKER_PORTAL).forEach { type ->
            val policy = ProviderContentPolicy(type, CatalogLayout.SPLIT, ProviderContentSection.entries.toSet(), GuideSourcePolicy.AUTO)
            assertThat(policy.hasAnyContentEnabled).isFalse()
            assertThat(policy.guideEnabled).isFalse()
        }
    }

    @Test
    fun `legacy provider policy matches the typed configuration policy`() {
        val sections = setOf(ProviderContentSection.MOVIES)
        val legacy = LegacyProvider(
            name = "x", type = ProviderType.XTREAM_CODES, serverUrl = "https://x.test",
            guideSourcePolicy = GuideSourcePolicy.DISABLED, catalogLayout = CatalogLayout.SPLIT,
            disabledContentSections = sections
        )
        val typed = XtreamConfig(
            "https://x.test", "u", "p",
            guideSourcePolicy = GuideSourcePolicy.DISABLED, disabledContentSections = sections
        )
        assertThat(legacy.contentPolicy()).isEqualTo(typed.contentPolicy(CatalogLayout.SPLIT))
    }

    @Test
    fun `normalize drops null elements and treats null as everything on`() {
        assertThat(ProviderContentPolicy.normalize(null)).isEmpty()
        assertThat(ProviderContentPolicy.normalize(listOf(ProviderContentSection.LIVE, null)))
            .containsExactly(ProviderContentSection.LIVE)
        assertThat(ProviderContentPolicy.normalize(listOf<ProviderContentSection?>(null))).isEmpty()
    }

    @Test
    fun `toStored is null when nothing is disabled`() {
        assertThat(ProviderContentPolicy.toStored(emptySet())).isNull()
        assertThat(ProviderContentPolicy.toStored(null)).isNull()
        assertThat(ProviderContentPolicy.toStored(listOf<ProviderContentSection?>(null))).isNull()
        assertThat(ProviderContentPolicy.toStored(setOf(ProviderContentSection.SERIES)))
            .containsExactly(ProviderContentSection.SERIES)
    }
}
