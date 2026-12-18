package com.streamvault.domain.usecase

import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.VodSectionMember
import com.streamvault.domain.model.VodSectionSource
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject

/**
 * The source a Movies or Series screen browses (decision 8 of the combined-sources plan):
 *
 * - The active Live source is a combined source that includes this section: the combined scope over its enabled
 *   members, highest priority first.
 * - It is a combined source that leaves this section out: its highest-priority enabled member.
 * - Otherwise: the active provider.
 *
 * Emits null when there is nothing to browse.
 */
class ObserveVodSectionSource @Inject constructor(
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository
) {
    operator fun invoke(section: ContentType): Flow<VodSectionSource?> {
        require(section == ContentType.MOVIE || section == ContentType.SERIES) { "Not a VOD section: $section" }
        return combine(
            combinedM3uRepository.getActiveLiveSource(),
            combinedM3uRepository.getProfiles(),
            providerRepository.getProviders(),
            providerRepository.getActiveProvider()
        ) { activeSource, profiles, providers, activeProvider ->
            resolve(section, activeSource, profiles, providers, activeProvider)
        }.distinctUntilChanged()
    }

    private fun resolve(
        section: ContentType,
        activeSource: ActiveLiveSource?,
        profiles: List<com.streamvault.domain.model.CombinedM3uProfile>,
        providers: List<LegacyProvider>,
        activeProvider: LegacyProvider?
    ): VodSectionSource? {
        val single = { provider: LegacyProvider ->
            VodSectionSource(
                scopeId = provider.id,
                provider = provider,
                members = listOf(VodSectionMember(provider.id, provider.name, provider.type))
            )
        }
        val combinedSource = activeSource as? ActiveLiveSource.CombinedM3uSource
            ?: return activeProvider?.let(single)
        val profile = profiles.firstOrNull { it.id == combinedSource.profileId && it.enabled }
            ?: return activeProvider?.let(single)
        val providersById = providers.associateBy(LegacyProvider::id)
        val members = profile.members
            .filter { it.enabled }
            .sortedBy { it.priority }
            .mapNotNull { member -> providersById[member.providerId] }
        if (members.isEmpty()) return activeProvider?.let(single)
        val includesSection = when (section) {
            ContentType.MOVIE -> profile.options.includeMovies
            else -> profile.options.includeSeries
        }
        if (!includesSection) return single(members.first())
        return VodSectionSource(
            scopeId = CombinedVodScope.scopeId(profile.id),
            provider = members.first(),
            members = members.map { VodSectionMember(it.id, it.name, it.type) },
            combinedProfile = profile
        )
    }
}
