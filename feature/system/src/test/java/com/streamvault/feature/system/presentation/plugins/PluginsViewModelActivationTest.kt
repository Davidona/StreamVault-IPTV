package com.streamvault.feature.system.presentation.plugins

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.PluginActionResult
import com.streamvault.feature.system.api.StreamVaultPluginContract
import com.streamvault.feature.system.api.StreamVaultPluginManifest
import com.streamvault.feature.system.api.SystemPluginManagementPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.wheneverBlocking

@OptIn(ExperimentalCoroutinesApi::class)
class PluginsViewModelActivationTest {
    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun port(): SystemPluginManagementPort {
        val port = mock<SystemPluginManagementPort>()
        wheneverBlocking { port.discoverPlugins() }.thenReturn(emptyList())
        wheneverBlocking { port.providerSources() }.thenReturn(emptyList())
        return port
    }

    @Test
    fun `enabling a plugin clears progress and owner and publishes the result message`() = runTest {
        val plugin = InstalledStreamVaultPlugin(
            packageName = "com.example.plugin",
            serviceClassName = "com.example.PluginService",
            appLabel = "Example plugin",
            manifest = StreamVaultPluginManifest(
                id = "example",
                name = "Example plugin",
                capabilities = listOf(StreamVaultPluginContract.CAPABILITY_CONFIGURATION_SCHEMA)
            ),
            enabled = false
        )
        val port = port()
        wheneverBlocking { port.setPluginEnabled(eq(plugin), eq(true), any()) }
            .thenReturn(PluginActionResult(true, "done"))
        val viewModel = PluginsViewModel(port, fakeSystemContext())
        advanceUntilIdle()

        viewModel.setPluginEnabled(plugin, true)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.syncProgress).isNull()
        assertThat(viewModel.uiState.value.activePluginOwner).isNull()
        assertThat(viewModel.uiState.value.userMessage).isEqualTo("done")
    }
}
