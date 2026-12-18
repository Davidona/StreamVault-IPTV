package com.streamvault.data.provider

import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.JellyfinConfig
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.ProviderAccountRuntime
import com.streamvault.domain.model.ProviderConfiguration
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.StalkerDeviceIdentity
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.model.contentPolicy
import org.junit.Test

class ProviderContentSectionsPersistenceTest {
    private val gson = Gson()
    private val crypto = object : CredentialCrypto {
        override fun encryptIfNeeded(value: String) = value
        override fun decryptIfNeeded(value: String) = value
    }
    private val codec = ProviderConfigurationCodec(gson, crypto)
    private val revisionCodec = ProviderConfigRevisionCodec(gson, codec, crypto)

    private val disabled = setOf(ProviderContentSection.LIVE, ProviderContentSection.SERIES)

    private fun legacy(type: ProviderType, sections: Set<ProviderContentSection>?) = LegacyProvider(
        id = 5L,
        name = "Provider",
        type = type,
        serverUrl = "https://example.com",
        m3uUrl = if (type == ProviderType.M3U) "https://example.com/list.m3u" else "",
        username = "user",
        password = "pass",
        stalkerMacAddress = if (type == ProviderType.STALKER_PORTAL) "00:1A:79:12:34:56" else "",
        disabledContentSections = sections
    )

    private fun typed(type: ProviderType, sections: Set<ProviderContentSection>?): ProviderConfiguration = when (type) {
        ProviderType.XTREAM_CODES -> XtreamConfig("https://x.test", "u", "p", disabledContentSections = sections)
        ProviderType.M3U -> M3uConfig("https://m.test/list.m3u", disabledContentSections = sections)
        ProviderType.STALKER_PORTAL -> StalkerConfig(
            portalUrl = "https://s.test",
            device = StalkerDeviceIdentity("00:11:22:33:44:55"),
            disabledContentSections = sections
        )
        ProviderType.JELLYFIN -> JellyfinConfig("https://j.test", "u", "token", disabledContentSections = sections)
    }

    @Test
    fun `legacy provider to typed configuration to legacy provider keeps the sections for every type`() {
        ProviderType.entries.forEach { type ->
            val config = legacy(type, disabled).toTypedConfiguration()
            assertThat(config.disabledContentSections).isEqualTo(disabled)

            val identity = com.streamvault.domain.model.Provider(id = 5L, name = "Provider", type = type)
            val back = config.toLegacyProvider(identity, ProviderAccountRuntime(catalogLayout = CatalogLayout.SPLIT))
            assertThat(back.disabledContentSections).isEqualTo(disabled)
        }
    }

    @Test
    fun `everything on is carried as null through both mappers`() {
        ProviderType.entries.forEach { type ->
            val config = legacy(type, emptySet()).toTypedConfiguration()
            assertThat(config.disabledContentSections).isNull()
            val identity = com.streamvault.domain.model.Provider(id = 5L, name = "Provider", type = type)
            assertThat(typed(type, emptySet()).toLegacyProvider(identity, ProviderAccountRuntime()).disabledContentSections)
                .isNull()
        }
    }

    @Test
    fun `snapshot projection keeps the sections`() {
        ProviderType.entries.forEach { type ->
            val snapshot = legacy(type, disabled).toProviderSnapshot()
            assertThat(snapshot.configuration.disabledContentSections).isEqualTo(disabled)
            assertThat(snapshot.toLegacyProvider().disabledContentSections).isEqualTo(disabled)
        }
    }

    @Test
    fun `configuration codec round trips the sections for every type`() {
        ProviderType.entries.forEach { type ->
            val config = typed(type, disabled)
            val decoded = codec.decode(type, codec.encode(config))
            assertThat(decoded.disabledContentSections).isEqualTo(disabled)
            assertThat(decoded).isEqualTo(config)
        }
    }

    @Test
    fun `revision codec round trips the sections for every type`() {
        ProviderType.entries.forEach { type ->
            val candidate = legacy(type, disabled)
            val decoded = revisionCodec.decode(revisionCodec.encode(candidate, generation = 3L))
            assertThat(decoded.candidate.disabledContentSections).isEqualTo(disabled)
        }
    }

    @Test
    fun `stored configuration without the key decodes to null and reads as everything on`() {
        ProviderType.entries.forEach { type ->
            val payload = JsonObject().apply {
                gson.toJsonTree(typed(type, null)).asJsonObject.entrySet().forEach { (key, value) ->
                    if (key != "disabledContentSections") add(key, value)
                }
            }.toString()
            assertThat(payload).doesNotContain("disabledContentSections")

            val decoded = codec.decode(type, payload)

            assertThat(decoded.disabledContentSections).isNull()
            val policy = decoded.contentPolicy(CatalogLayout.UNKNOWN)
            assertThat(policy.disabled).isEmpty()
            assertThat(policy.hasAnyContentEnabled).isTrue()
            assertThat(policy.moviesEnabled).isTrue()
            assertThat(policy.liveEnabled).isEqualTo(type != ProviderType.JELLYFIN)
            assertThat(policy.seriesEnabled).isEqualTo(type != ProviderType.M3U)
        }
    }

    @Test
    fun `stored configuration with an unknown section name decodes and normalizes to the known ones`() {
        val payload = JsonObject().apply {
            gson.toJsonTree(typed(ProviderType.XTREAM_CODES, null)).asJsonObject.entrySet()
                .forEach { (key, value) -> add(key, value) }
            add("disabledContentSections", gson.toJsonTree(listOf("LIVE", "PODCASTS")))
        }.toString()

        val decoded = codec.decode(ProviderType.XTREAM_CODES, payload)

        assertThat(ProviderContentPolicy.normalize(decoded.disabledContentSections))
            .containsExactly(ProviderContentSection.LIVE)
        assertThat(decoded.contentPolicy(CatalogLayout.SPLIT).liveEnabled).isFalse()
        assertThat(decoded.contentPolicy(CatalogLayout.SPLIT).moviesEnabled).isTrue()
        // The mappers write the cleaned value back.
        val identity = com.streamvault.domain.model.Provider(id = 5L, name = "Provider", type = ProviderType.XTREAM_CODES)
        assertThat(decoded.toLegacyProvider(identity, ProviderAccountRuntime()).disabledContentSections)
            .containsExactly(ProviderContentSection.LIVE)
    }
}
