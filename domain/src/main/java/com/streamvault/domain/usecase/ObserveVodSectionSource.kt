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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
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
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveVodSectionSource @Inject constructor(
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository
) {
    operator fun invoke(section: ContentType): Flow<VodSectionSource?> {
        require(section == ContentType.MOVIE || section == ContentType.SERIES) { "Not a VOD section: $section" }
        return combinedM3uRepository.getActiveLiveSource()
            .map { it as? ActiveLiveSource.CombinedM3uSource }
            .distinctUntilChanged()
            .flatMapLatest { combinedSource ->
                if (combinedSource == null) {
                    // The usual case: no combined source, the section follows the active provider.
                    providerRepository.getActiveProvider().map { provider -> provider?.let(::singleSource) }
                } else {
                    combine(
                        combinedM3uRepository.getProfiles(),
                        providerRepository.getProviders(),
                        providerRepository.getActiveProvider()
                    ) { profiles, providers, activeProvider ->
                        resolve(section, combinedSource, profiles, providers, activeProvider)
                    }
                }
            }
            .distinctUntilChanged()
    }

    private fun singleSource(provider: LegacyProvider) = VodSectionSource(
        scopeId = provider.id,
        provider = provider,
        members = listOf(VodSectionMember(provider.id, provider.name, provider.type))
    )

    private fun resolve(
        section: ContentType,
        combinedSource: ActiveLiveSource.CombinedM3uSource,
        profiles: List<com.streamvault.domain.model.CombinedM3uProfile>,
        providers: List<LegacyProvider>,
        activeProvider: LegacyProvider?
    ): VodSectionSource? {
        val single = ::singleSource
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
