package com.streamvault.app.plugins

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.system.api.StreamVaultPluginComponent
import com.streamvault.feature.system.api.StreamVaultPluginManifest
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PluginManifestStoreTest {

    private val prefs = RuntimeEnvironment.getApplication()
        .getSharedPreferences("plugin_manifest_test", Context.MODE_PRIVATE)

    @Test
    fun `the playback addresses of a plugin survive a restart`() {
        val component = StreamVaultPluginComponent("com.example.plugin", "PluginService")
        val manifest = StreamVaultPluginManifest(
            id = "proxy",
            name = "Proxy",
            playbackUrlSchemes = listOf("https"),
            playbackUrlHosts = listOf("video.example")
        )

        PluginManifestStore(prefs, Json).save(component, manifest)

        val reopened = PluginManifestStore(prefs, Json)
        assertThat(reopened.load(component)).isEqualTo(manifest)
        assertThat(reopened.load(component.copy(packageName = "com.example.other"))).isNull()
    }
}
