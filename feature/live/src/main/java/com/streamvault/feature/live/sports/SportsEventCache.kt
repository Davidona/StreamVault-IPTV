package com.streamvault.feature.live.sports

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.sports.provider.SportsEventSourcePreference
import com.streamvault.domain.sports.provider.SportsMetadataSourcePreference
import com.streamvault.domain.sports.provider.SportsProviderConfig
import com.streamvault.domain.sports.provider.SportsScoreSourcePreference
import java.time.LocalDate

/** Channel content that can change the resolved sports events for a provider. */
internal data class SportsProviderContentKey(
    val providerId: Long,
    val combinedProfileId: Long?,
    val channels: List<Channel>,
)

/**
 * Guide content revisions only include data that can change resolved programmes/events.
 * Provider sync timestamps and other metadata churn are intentionally excluded.
 */
internal data class ProviderGuideRevision(
    val providerId: Long,
    val lastEpgSuccess: Long,
    val guideSourcePolicy: GuideSourcePolicy,
    val assignments: List<ExternalAssignmentRevision>,
    val hiddenChannelIds: Set<Long>,
    val hiddenCategoryIds: Set<Long>,
)

internal data class ExternalAssignmentRevision(
    val sourceId: Long,
    val enabled: Boolean,
    val priority: Int,
)

internal data class ExternalGuideRevision(
    val sourceId: Long,
    val lastSuccessAt: Long,
    val updatedAt: Long,
)

internal data class CombinedProfileMemberRevision(
    val providerId: Long,
    val enabled: Boolean,
    val priority: Int,
)

internal data class CombinedProfileRevision(
    val profileId: Long,
    val enabled: Boolean,
    val members: List<CombinedProfileMemberRevision>,
)

internal data class SportsGuideRevision(
    val providers: List<ProviderGuideRevision>,
    val sources: List<ExternalGuideRevision>,
    val combinedProfiles: List<CombinedProfileRevision>,
)

internal fun SportsGuideRevision.scopedTo(providerIds: Set<Long>): SportsGuideRevision {
    val scopedProviders = providers.filter { it.providerId in providerIds }
    val sourceIds = scopedProviders.flatMapTo(mutableSetOf()) { provider ->
        provider.assignments.map(ExternalAssignmentRevision::sourceId)
    }
    return SportsGuideRevision(
        providers = scopedProviders,
        sources = sources.filter { it.sourceId in sourceIds },
        combinedProfiles = emptyList(),
    )
}

internal data class SportsIndexKey(
    val providers: List<SportsProviderContentKey>,
    val range: SportsTimeRange,
    val localDate: LocalDate,
    val eventSourcePreference: SportsEventSourcePreference,
    val scoreSourcePreference: SportsScoreSourcePreference,
    val metadataSourcePreference: SportsMetadataSourcePreference,
    val eventProviderScopes: List<SportsProviderConfig>,
    val guideRevision: SportsGuideRevision,
)

internal data class CachedSportsEvents(
    val events: List<SportsEvent>,
    val providerEvents: LoadedSportsProviderEvents,
    val cachedAtMillis: Long,
)

/** Bounded, thread-safe in-memory index of resolved sports events with per-range TTLs. */
internal class SportsEventIndexCache(
    private val maxEntries: Int = 8,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    private val entries = LinkedHashMap<SportsIndexKey, CachedSportsEvents>(16, 0.75f, true)

    @Synchronized
    fun get(key: SportsIndexKey, ttlMillis: Long): CachedSportsEvents? {
        val cached = entries[key] ?: return null
        if (clockMillis() - cached.cachedAtMillis > ttlMillis) {
            entries.remove(key)
            return null
        }
        return cached
    }

    @Synchronized
    fun put(
        key: SportsIndexKey,
        events: List<SportsEvent>,
        providerEvents: LoadedSportsProviderEvents,
    ) {
        entries[key] = CachedSportsEvents(events, providerEvents, clockMillis())
        while (entries.size > maxEntries) {
            entries.remove(entries.keys.first())
        }
    }

    /** Drops only entries built from the affected providers, keeping other ranges/providers warm. */
    @Synchronized
    fun invalidateProviders(providerIds: Set<Long>) {
        if (providerIds.isEmpty()) return
        entries.keys.removeAll { key ->
            key.providers.any { it.providerId in providerIds }
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size
}
