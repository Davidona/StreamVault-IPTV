package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.data.sync.ProviderSyncStateSource
import com.streamvault.domain.manager.ProviderSyncStateReader
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.repository.ProviderRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart

/** Why a Movies or Series library has nothing in it. */
enum class VodLibrarySync {
    /** A refresh or the background import is running. */
    IMPORTING,
    NEEDS_REFRESH,
    REFRESH_FAILED,
    /** The last refresh finished in full and brought nothing for this section. */
    NOTHING_IMPORTED
}

class VodLibrarySyncMonitor @Inject constructor(
    private val providerRepository: ProviderRepository,
    private val syncStates: ProviderSyncStateSource,
    private val syncStateReader: ProviderSyncStateReader
) {
    fun observe(providerIds: List<Long>): Flow<VodLibrarySync> {
        val members = providerIds.map { id ->
            combine(
                syncStates.syncStateForProvider(id).onStart { emit(syncStates.currentSyncState(id)) },
                syncStateReader.observeBackgroundIndexingActive(id)
            ) { state, indexing -> Triple(id, state, indexing) }
        }
        return combine(providerRepository.getProviders(), combine(members) { it.toList() }) { providers, states ->
            when {
                states.any { (_, state, indexing) -> indexing || state is SyncState.Syncing } -> VodLibrarySync.IMPORTING
                states.any { (_, state, _) -> state is SyncState.Error } -> VodLibrarySync.REFRESH_FAILED
                states.all { (id, _, _) ->
                    providers.any { it.id == id && it.status == ProviderStatus.ACTIVE && it.lastSyncedAt > 0L }
                } -> VodLibrarySync.NOTHING_IMPORTED
                else -> VodLibrarySync.NEEDS_REFRESH
            }
        }.distinctUntilChanged()
    }

    /** The outcome shows through [observe]. */
    suspend fun refresh(providerIds: List<Long>) {
        providerIds.forEach { providerRepository.refreshProviderData(providerId = it, force = true) }
    }
}
