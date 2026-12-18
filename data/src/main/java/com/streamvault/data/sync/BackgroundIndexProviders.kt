package com.streamvault.data.sync

import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ProviderType

/**
 * Providers of [type] that an unscoped (periodic or launch) index run should refresh: the active
 * provider, plus every enabled member of the active combined source. Without the members, a
 * combined source would browse members whose indexes only refresh when someone opens them alone.
 */
internal suspend fun backgroundIndexProviders(
    providers: List<ProviderEntity>,
    type: ProviderType,
    activeLiveSource: ActiveLiveSource?,
    enabledCombinedMemberIds: suspend (profileId: Long) -> Set<Long>
): List<ProviderEntity> {
    val memberIds = (activeLiveSource as? ActiveLiveSource.CombinedM3uSource)
        ?.let { source -> enabledCombinedMemberIds(source.profileId) }
        .orEmpty()
    return providers.filter { provider ->
        provider.type == type && (provider.isActive || provider.id in memberIds)
    }
}
