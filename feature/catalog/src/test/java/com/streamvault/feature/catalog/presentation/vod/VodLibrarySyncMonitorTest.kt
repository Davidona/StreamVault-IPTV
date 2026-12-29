package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.sync.ProviderSyncStateSource
import com.streamvault.domain.manager.ProviderSyncStateReader
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class VodLibrarySyncMonitorTest {

    private val provider = Provider(
        id = 1L,
        name = "Provider",
        type = ProviderType.XTREAM_CODES,
        serverUrl = "https://provider.test",
        status = ProviderStatus.ACTIVE,
        lastSyncedAt = 1_000L,
    )

    private suspend fun observe(
        state: SyncState = SyncState.Idle,
        indexing: Boolean = false,
        stored: Provider = provider,
    ): VodLibrarySync {
        val providers: ProviderRepository = mock()
        val states: ProviderSyncStateSource = mock()
        val reader: ProviderSyncStateReader = mock()
        whenever(providers.getProviders()).thenReturn(flowOf(listOf(stored)))
        whenever(states.currentSyncState(1L)).thenReturn(state)
        whenever(states.syncStateForProvider(1L)).thenReturn(MutableStateFlow(state))
        whenever(reader.observeBackgroundIndexingActive(1L)).thenReturn(flowOf(indexing))
        return VodLibrarySyncMonitor(providers, states, reader).observe(listOf(1L)).first()
    }

    @Test
    fun `an empty library says importing while a sync or the background import runs`() = runTest {
        assertThat(observe(state = SyncState.Syncing())).isEqualTo(VodLibrarySync.IMPORTING)
        assertThat(observe(indexing = true)).isEqualTo(VodLibrarySync.IMPORTING)
    }

    @Test
    fun `an empty library tells a finished refresh from one that is still needed`() = runTest {
        assertThat(observe()).isEqualTo(VodLibrarySync.NOTHING_IMPORTED)
        assertThat(observe(stored = provider.copy(lastSyncedAt = 0L))).isEqualTo(VodLibrarySync.NEEDS_REFRESH)
        assertThat(observe(stored = provider.copy(status = ProviderStatus.PARTIAL))).isEqualTo(VodLibrarySync.NEEDS_REFRESH)
        assertThat(observe(state = SyncState.Error("offline"))).isEqualTo(VodLibrarySync.REFRESH_FAILED)
    }
}
