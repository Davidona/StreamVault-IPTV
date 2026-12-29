package com.streamvault.feature.system.api

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SystemPluginModelsTest {
    @Test
    fun pluginOwnerKeyIsBundleSafeAndUnambiguous() {
        val left = StreamVaultPluginOwner("ab", "c", "d").toBundleSafeKey()
        val right = StreamVaultPluginOwner("a", "bc", "d").toBundleSafeKey()

        assertThat(left).isNotEqualTo(right)
        assertThat(left).isEqualTo("2:ab1:c1:d")
    }

    @Test
    fun manifestConfigurationCapabilitiesPreserveCurrentRules() {
        val activityManifest = StreamVaultPluginManifest(
            id = "activity",
            name = "Activity",
            capabilities = listOf(StreamVaultPluginContract.CAPABILITY_CONFIGURATION_ACTIVITY),
            configurationActivityAction = "com.example.CONFIGURE",
            configurationMode = StreamVaultPluginContract.CONFIGURATION_MODE_ACTIVITY,
        )
        val hostManifest = StreamVaultPluginManifest(
            id = "host",
            name = "Host",
            capabilities = listOf(StreamVaultPluginContract.CAPABILITY_CONFIGURATION_SCHEMA),
        )

        assertThat(activityManifest.supportsConfigurationActivity).isTrue()
        assertThat(activityManifest.supportsHostRenderedConfiguration).isFalse()
        assertThat(activityManifest.canConfigure).isTrue()
        assertThat(hostManifest.supportsConfigurationActivity).isFalse()
        assertThat(hostManifest.supportsHostRenderedConfiguration).isTrue()
        assertThat(hostManifest.canConfigure).isTrue()
    }

    @Test
    fun manifestProviderCapabilitiesAreRecognized() {
        val manifest = kotlinx.serialization.json.Json.decodeFromString<StreamVaultPluginManifest>(
            """
            {
              "schemaVersion": 1,
              "id": "xtream",
              "name": "Xtream Companion",
              "capabilities": ["provider.xtream", "provider.m3u"]
            }
            """.trimIndent()
        )
        val m3uManifest = StreamVaultPluginManifest(
            id = "m3u",
            name = "M3U Companion",
            capabilities = listOf(StreamVaultPluginContract.CAPABILITY_PROVIDER_M3U)
        )

        assertThat(manifest.supportsXtreamProvider).isTrue()
        assertThat(manifest.supportsM3uProvider).isTrue()
        assertThat(manifest.supportsPluginProvider).isTrue()
        assertThat(m3uManifest.supportsXtreamProvider).isFalse()
        assertThat(m3uManifest.supportsM3uProvider).isTrue()
        assertThat(m3uManifest.supportsPluginProvider).isTrue()
    }
}
