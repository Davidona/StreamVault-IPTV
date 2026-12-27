package com.streamvault.feature.catalog.presentation.dashboard

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardSourceTest {
    private val combinedM3uRepository: CombinedM3uRepository = mock()
    private val providerRepository: ProviderRepository = mock()

    private val provider = LegacyProvider(
        id = 7L, name = "P", type = ProviderType.XTREAM_CODES, serverUrl = "http://example.com",
        guideSourcePolicy = GuideSourcePolicy.AUTO
    )

    private fun profile(vararg providerIds: Long) = CombinedM3uProfile(
        id = 3L,
        name = "Combined",
        members = providerIds.mapIndexed { index, id ->
            CombinedM3uProfileMember(profileId = 3L, providerId = id, priority = index)
        }
    )

    @Test
    fun emitsAgainWhenContentSwitchesChangeButNotForOtherProviderChanges() = runTest {
        val providers = MutableStateFlow<LegacyProvider?>(provider)
        whenever(providerRepository.getActiveProvider()).thenReturn(providers)
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(MutableStateFlow<ActiveLiveSource?>(null))
        val seen = mutableListOf<DashboardSource>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            observeDashboardSource(combinedM3uRepository, providerRepository).toList(seen)
        }

        providers.value = provider.copy(lastSyncedAt = 100L)
        providers.value = provider.copy(disabledContentSections = setOf(ProviderContentSection.MOVIES))

        assertThat(seen.map { it.provider?.disabledContentSections.orEmpty() }).containsExactly(
            emptySet<ProviderContentSection>(),
            setOf(ProviderContentSection.MOVIES)
        ).inOrder()
    }

    @Test
    fun emitsAgainWhenTheCombinedSourceMembersChange() = runTest {
        val profiles = MutableStateFlow(listOf(profile(7L)))
        whenever(providerRepository.getActiveProvider()).thenReturn(MutableStateFlow<LegacyProvider?>(provider))
        whenever(combinedM3uRepository.getActiveLiveSource())
            .thenReturn(MutableStateFlow<ActiveLiveSource?>(ActiveLiveSource.CombinedM3uSource(3L)))
        whenever(combinedM3uRepository.getProfiles()).thenReturn(profiles)
        val seen = mutableListOf<DashboardSource>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            observeDashboardSource(combinedM3uRepository, providerRepository).toList(seen)
        }

        profiles.value = listOf(profile(7L, 8L))

        assertThat(seen.map { it.combinedMemberIds }).containsExactly(listOf(7L), listOf(7L, 8L)).inOrder()
    }
}
