package com.streamvault.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

@Suppress("DEPRECATION")
class LegacyEpgSkipTest {
    private val skip = ProviderEpgSyncMode.SKIP

    private val expected = mapOf(
        GuideSourcePolicy.AUTO to GuideSourcePolicy.EXTERNAL_ONLY,
        GuideSourcePolicy.EXTERNAL_ONLY to GuideSourcePolicy.EXTERNAL_ONLY,
        GuideSourcePolicy.PROVIDER_ONLY to GuideSourcePolicy.DISABLED,
        GuideSourcePolicy.DISABLED to GuideSourcePolicy.DISABLED
    )

    @Test fun `all four policy combinations convert as decision D4`() {
        expected.forEach { (before, after) ->
            assertThat(before.afterLegacyEpgSkip()).isEqualTo(after)
            val xtream = XtreamConfig("http://h", "u", "p", epgSyncMode = skip, guideSourcePolicy = before).normalizeLegacyEpgSkip() as XtreamConfig
            assertThat(xtream.epgSyncMode).isEqualTo(ProviderEpgSyncMode.BACKGROUND)
            assertThat(xtream.guideSourcePolicy).isEqualTo(after)
            val stalker = StalkerConfig("http://h", StalkerDeviceIdentity("00:11:22:33:44:55"), epgSyncMode = skip, guideSourcePolicy = before)
                .normalizeLegacyEpgSkip() as StalkerConfig
            assertThat(stalker.epgSyncMode).isEqualTo(ProviderEpgSyncMode.BACKGROUND)
            assertThat(stalker.guideSourcePolicy).isEqualTo(after)
            listOf(ProviderType.XTREAM_CODES, ProviderType.STALKER_PORTAL).forEach { type ->
                val legacy = LegacyProvider(name = "p", type = type, serverUrl = "http://h", epgSyncMode = skip, guideSourcePolicy = before)
                    .normalizeLegacyEpgSkip()
                assertThat(legacy.epgSyncMode).isEqualTo(ProviderEpgSyncMode.BACKGROUND)
                assertThat(legacy.guideSourcePolicy).isEqualTo(after)
            }
        }
    }

    @Test fun `M3U keeps SKIP and its policy exactly as stored`() {
        GuideSourcePolicy.entries.forEach { policy ->
            val m3u = M3uConfig("http://h/p.m3u", epgSyncMode = skip, guideSourcePolicy = policy)
            assertThat(m3u.normalizeLegacyEpgSkip()).isSameInstanceAs(m3u)
            val legacy = LegacyProvider(name = "p", type = ProviderType.M3U, serverUrl = "http://h", epgSyncMode = skip, guideSourcePolicy = policy)
            assertThat(legacy.normalizeLegacyEpgSkip()).isSameInstanceAs(legacy)
        }
    }

    @Test fun `a missing policy counts as AUTO`() {
        assertThat((null as GuideSourcePolicy?).afterLegacyEpgSkip()).isEqualTo(GuideSourcePolicy.EXTERNAL_ONLY)
    }

    @Test fun `other modes and their policies are untouched, and the same instance is returned`() {
        for (mode in listOf(ProviderEpgSyncMode.UPFRONT, ProviderEpgSyncMode.BACKGROUND)) for (policy in GuideSourcePolicy.entries) {
            val config = XtreamConfig("http://h", "u", "p", epgSyncMode = mode, guideSourcePolicy = policy)
            assertThat(config.normalizeLegacyEpgSkip()).isSameInstanceAs(config)
            val legacy = LegacyProvider(name = "p", type = ProviderType.XTREAM_CODES, serverUrl = "http://h", epgSyncMode = mode, guideSourcePolicy = policy)
            assertThat(legacy.normalizeLegacyEpgSkip()).isSameInstanceAs(legacy)
        }
        val stalker = StalkerConfig("http://h", StalkerDeviceIdentity("00:11:22:33:44:55"), epgSyncMode = ProviderEpgSyncMode.UPFRONT)
        assertThat(stalker.normalizeLegacyEpgSkip()).isSameInstanceAs(stalker)
        val jellyfin = JellyfinConfig("http://h", "u", "c")
        assertThat(jellyfin.normalizeLegacyEpgSkip()).isSameInstanceAs(jellyfin)
    }

    @Test fun `conversion keeps every other field`() {
        val before = XtreamConfig(
            "http://h", "u", "p", httpUserAgent = "ua", epgSyncMode = skip, guideSourcePolicy = GuideSourcePolicy.AUTO,
            disabledContentSections = setOf(ProviderContentSection.MOVIES)
        )
        assertThat(before.normalizeLegacyEpgSkip())
            .isEqualTo(before.copy(epgSyncMode = ProviderEpgSyncMode.BACKGROUND, guideSourcePolicy = GuideSourcePolicy.EXTERNAL_ONLY))
    }
}
