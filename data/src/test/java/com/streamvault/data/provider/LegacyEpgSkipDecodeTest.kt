package com.streamvault.data.provider

import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.ProviderAccountRuntime
import com.streamvault.domain.model.ProviderConfiguration
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.StalkerDeviceIdentity
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.model.Provider as StableProvider
import org.junit.Test

/** The retired SKIP mode must read back as decision D4 from every place it can still be stored. */
@Suppress("DEPRECATION")
class LegacyEpgSkipDecodeTest {
    private val gson = Gson()
    private val crypto = object : CredentialCrypto {
        override fun encryptIfNeeded(value: String) = value
        override fun decryptIfNeeded(value: String) = value
    }
    private val codec = ProviderConfigurationCodec(gson, crypto)
    private val revisionCodec = ProviderConfigRevisionCodec(gson, codec, crypto)

    private val d4 = mapOf(
        GuideSourcePolicy.AUTO to GuideSourcePolicy.EXTERNAL_ONLY,
        GuideSourcePolicy.PROVIDER_ONLY to GuideSourcePolicy.DISABLED,
        GuideSourcePolicy.EXTERNAL_ONLY to GuideSourcePolicy.EXTERNAL_ONLY,
        GuideSourcePolicy.DISABLED to GuideSourcePolicy.DISABLED
    )

    private fun m3uSkip(policy: GuideSourcePolicy) =
        M3uConfig("https://m.test/list.m3u", epgSyncMode = ProviderEpgSyncMode.SKIP, guideSourcePolicy = policy)

    /** The types the SKIP conversion applies to; M3U keeps SKIP and is covered separately. */
    private fun configs(policy: GuideSourcePolicy): List<ProviderConfiguration> = listOf(
        XtreamConfig("https://x.test", "u", "p", epgSyncMode = ProviderEpgSyncMode.SKIP, guideSourcePolicy = policy),
        StalkerConfig(
            "https://s.test", StalkerDeviceIdentity("00:11:22:33:44:55"),
            epgSyncMode = ProviderEpgSyncMode.SKIP, guideSourcePolicy = policy
        )
    )

    private fun ProviderConfiguration.modeAndPolicy(): Pair<ProviderEpgSyncMode, GuideSourcePolicy> = when (this) {
        is XtreamConfig -> epgSyncMode to guideSourcePolicy
        is M3uConfig -> epgSyncMode to guideSourcePolicy
        is StalkerConfig -> epgSyncMode to guideSourcePolicy
        else -> error("no guide settings")
    }

    @Test
    fun `stored config JSON with SKIP decodes as D4 for every type and policy`() {
        d4.forEach { (before, after) ->
            configs(before).forEach { config ->
                val payload = gson.toJson(config)
                assertThat(payload).contains("\"SKIP\"")
                listOf(codec.decode(config.type, payload), codec.decodeForPublicProjection(config.type, payload)).forEach {
                    assertThat(it.modeAndPolicy()).isEqualTo(ProviderEpgSyncMode.BACKGROUND to after)
                }
            }
        }
    }

    @Test
    fun `stored Xtream config JSON with SKIP and no policy key counts as AUTO`() {
        val full = gson.toJsonTree(XtreamConfig("https://x.test", "u", "p", epgSyncMode = ProviderEpgSyncMode.SKIP)).asJsonObject
        full.remove("guideSourcePolicy")
        val payload = full.toString()
        assertThat(payload).doesNotContain("guideSourcePolicy")
        val decoded = codec.decode(ProviderType.XTREAM_CODES, payload)
        assertThat(decoded.modeAndPolicy()).isEqualTo(ProviderEpgSyncMode.BACKGROUND to GuideSourcePolicy.EXTERNAL_ONLY)
    }

    @Test
    fun `M3U config JSON with SKIP decodes unchanged for every policy`() {
        GuideSourcePolicy.entries.forEach { policy ->
            val config = m3uSkip(policy)
            val payload = gson.toJson(config)
            listOf(codec.decode(config.type, payload), codec.decodeForPublicProjection(config.type, payload)).forEach {
                assertThat(it.modeAndPolicy()).isEqualTo(ProviderEpgSyncMode.SKIP to policy)
            }
        }
        val noPolicy = """{"playlistUrl":"https://m.test/list.m3u","epgSyncMode":"SKIP","schemaVersion":1,"type":"M3U"}"""
        assertThat(codec.decode(ProviderType.M3U, noPolicy).modeAndPolicy().first).isEqualTo(ProviderEpgSyncMode.SKIP)
    }

    @Test
    fun `config JSON without SKIP is returned unchanged`() {
        ProviderEpgSyncMode.entries.filter { it != ProviderEpgSyncMode.SKIP }.forEach { mode ->
            GuideSourcePolicy.entries.forEach { policy ->
                val config = XtreamConfig("https://x.test", "u", "p", epgSyncMode = mode, guideSourcePolicy = policy)
                assertThat(codec.decode(ProviderType.XTREAM_CODES, gson.toJson(config))).isEqualTo(config)
            }
        }
    }

    @Test
    fun `a pending revision envelope with SKIP decodes as D4`() {
        d4.forEach { (before, after) ->
            configs(before).forEach { config ->
                val provider = StableProvider(id = 5L, name = "P", type = config.type)
                val envelope = ProviderConfigRevisionEnvelope(
                    provider = provider,
                    configurationGeneration = 3L,
                    configurationType = config.type,
                    configurationSchemaVersion = config.schemaVersion,
                    identityKey = codec.identityKey(config),
                    encryptedConfigurationJson = gson.toJson(config),
                    accountRuntime = ProviderAccountRuntime()
                )
                val decoded = revisionCodec.decode(gson.toJson(envelope))
                assertThat(decoded.candidate.epgSyncMode).isEqualTo(ProviderEpgSyncMode.BACKGROUND)
                assertThat(decoded.candidate.guideSourcePolicy).isEqualTo(after)
                assertThat(decoded.wasLegacy).isFalse()
            }
        }
    }

    @Test
    fun `a pending M3U revision envelope with SKIP keeps SKIP`() {
        GuideSourcePolicy.entries.forEach { policy ->
            val config = m3uSkip(policy)
            val envelope = ProviderConfigRevisionEnvelope(
                provider = StableProvider(id = 5L, name = "P", type = config.type),
                configurationGeneration = 3L,
                configurationType = config.type,
                configurationSchemaVersion = config.schemaVersion,
                identityKey = codec.identityKey(config),
                encryptedConfigurationJson = gson.toJson(config),
                accountRuntime = ProviderAccountRuntime()
            )
            val decoded = revisionCodec.decode(gson.toJson(envelope))
            assertThat(decoded.candidate.epgSyncMode).isEqualTo(ProviderEpgSyncMode.SKIP)
            assertThat(decoded.candidate.guideSourcePolicy).isEqualTo(policy)
        }
    }

    @Test
    fun `a pre-envelope legacy revision with SKIP decodes as D4`() {
        d4.forEach { (before, after) ->
            val legacy = LegacyProvider(
                id = 5L, name = "P", type = ProviderType.XTREAM_CODES, serverUrl = "https://x.test",
                username = "u", password = "p", epgSyncMode = ProviderEpgSyncMode.SKIP, guideSourcePolicy = before
            )
            val decoded = revisionCodec.decode(gson.toJson(legacy))
            assertThat(decoded.wasLegacy).isTrue()
            assertThat(decoded.candidate.epgSyncMode).isEqualTo(ProviderEpgSyncMode.BACKGROUND)
            assertThat(decoded.candidate.guideSourcePolicy).isEqualTo(after)
        }
    }

    @Test
    fun `writing a legacy Xtream provider with SKIP never stores SKIP, an M3U one keeps it`() {
        d4.forEach { (before, after) ->
            val legacy = LegacyProvider(
                id = 5L, name = "P", type = ProviderType.XTREAM_CODES, serverUrl = "https://x.test", username = "u", password = "p",
                epgSyncMode = ProviderEpgSyncMode.SKIP, guideSourcePolicy = before
            )
            val typed = legacy.toTypedConfiguration()
            assertThat(typed.modeAndPolicy()).isEqualTo(ProviderEpgSyncMode.BACKGROUND to after)
            assertThat(typed.guidePolicy()).isEqualTo(after)
            assertThat(codec.encode(typed)).doesNotContain("SKIP")
        }
        GuideSourcePolicy.entries.forEach { policy ->
            val legacy = LegacyProvider(
                id = 5L, name = "P", type = ProviderType.M3U, serverUrl = "https://m.test/list.m3u", m3uUrl = "https://m.test/list.m3u",
                epgSyncMode = ProviderEpgSyncMode.SKIP, guideSourcePolicy = policy
            )
            val typed = legacy.toTypedConfiguration()
            assertThat(typed.modeAndPolicy()).isEqualTo(ProviderEpgSyncMode.SKIP to policy)
        }
    }
}
