package com.streamvault.feature.system.presentation.plugins

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.StreamVaultPluginContract
import com.streamvault.feature.system.api.StreamVaultPluginManifest
import org.junit.Test

class PluginDeactivationTest {
    @Test
    fun `only a plugin that supplies a provider warns before deactivation`() {
        assertThat(deactivationDeletesData(plugin(StreamVaultPluginContract.CAPABILITY_PROVIDER_M3U))).isTrue()
        assertThat(deactivationDeletesData(plugin(StreamVaultPluginContract.CAPABILITY_PLAYBACK_PREPARE))).isFalse()
    }

    private fun plugin(capability: String) = InstalledStreamVaultPlugin(
        packageName = "com.example.plugin",
        serviceClassName = "com.example.PluginService",
        appLabel = "Example plugin",
        manifest = StreamVaultPluginManifest(id = "example", name = "Example plugin", capabilities = listOf(capability)),
        enabled = true,
    )
}
