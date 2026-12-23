package com.streamvault.feature.catalog.presentation.dashboard

import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.contentPolicy
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** What Home is built from: the live source, the active provider and a combined source's enabled members. */
internal data class DashboardSource(
    val source: ActiveLiveSource?,
    val provider: LegacyProvider?,
    val combinedMemberIds: List<Long> = emptyList()
)

/**
 * Emits again when Home has to be rebuilt: another source or provider, other content switches, or other members.
 * Other provider changes, such as a sync time, leave Home as it is.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeDashboardSource(
    combinedM3uRepository: CombinedM3uRepository,
    providerRepository: ProviderRepository
): Flow<DashboardSource> =
    combine(
        combinedM3uRepository.getActiveLiveSource(),
        providerRepository.getActiveProvider()
    ) { activeSource, activeProvider ->
        DashboardSource(activeSource ?: activeProvider?.id?.let { ActiveLiveSource.ProviderSource(it) }, activeProvider)
    }
        .flatMapLatest { current ->
            val source = current.source as? ActiveLiveSource.CombinedM3uSource
                ?: return@flatMapLatest flowOf(current)
            combinedM3uRepository.getProfiles().map { profiles ->
                current.copy(
                    combinedMemberIds = profiles.firstOrNull { it.id == source.profileId }
                        ?.members
                        .orEmpty()
                        .filter { it.enabled }
                        .map { it.providerId }
                        .distinct()
                )
            }
        }
        .distinctUntilChanged { old, new ->
            old.source == new.source &&
                old.provider?.id == new.provider?.id &&
                old.provider?.contentPolicy() == new.provider?.contentPolicy() &&
                old.combinedMemberIds == new.combinedMemberIds
        }
