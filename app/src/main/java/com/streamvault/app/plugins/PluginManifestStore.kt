package com.streamvault.app.plugins

import android.content.SharedPreferences
import androidx.core.content.edit
import com.streamvault.feature.system.api.StreamVaultPluginComponent
import com.streamvault.feature.system.api.StreamVaultPluginManifest
import kotlinx.serialization.json.Json

/**
 * The last manifest each plugin service answered with. Its packaged metadata cannot say which
 * addresses the plugin plays, so a plugin that is slow to start would otherwise own none.
 */
internal class PluginManifestStore(
    private val prefs: SharedPreferences,
    private val json: Json
) {
    fun save(component: StreamVaultPluginComponent, manifest: StreamVaultPluginManifest) {
        val encoded = json.encodeToString(StreamVaultPluginManifest.serializer(), manifest)
        if (prefs.getString(key(component), null) != encoded) {
            prefs.edit { putString(key(component), encoded) }
        }
    }

    fun load(component: StreamVaultPluginComponent): StreamVaultPluginManifest? =
        prefs.getString(key(component), null)?.let { stored ->
            runCatching { json.decodeFromString(StreamVaultPluginManifest.serializer(), stored) }.getOrNull()
        }

    private fun key(component: StreamVaultPluginComponent): String =
        "manifest.${component.packageName}|${component.serviceClassName}"
}
