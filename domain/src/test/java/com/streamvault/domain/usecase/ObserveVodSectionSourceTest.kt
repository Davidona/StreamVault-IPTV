package com.streamvault.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.CombinedSourceOptions
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.lang.reflect.Proxy

class ObserveVodSectionSourceTest {
    private val xtream = LegacyProvider(id = 1, name = "Xtream A", type = ProviderType.XTREAM_CODES, serverUrl = "http://a")
    private val stalker = LegacyProvider(id = 2, name = "Portal", type = ProviderType.STALKER_PORTAL, serverUrl = "http://b")
    private val other = LegacyProvider(id = 3, name = "Other", type = ProviderType.M3U, serverUrl = "http://c")

    private fun profile(options: CombinedSourceOptions, stalkerEnabled: Boolean = true) = CombinedM3uProfile(
        id = 7,
        name = "Mix",
        options = options,
        members = listOf(
            // Priority decides the order, not the list order.
            CombinedM3uProfileMember(profileId = 7, providerId = 1, priority = 1),
            CombinedM3uProfileMember(profileId = 7, providerId = 2, priority = 0, enabled = stalkerEnabled),
        )
    )

    private fun useCase(active: ActiveLiveSource?, profile: CombinedM3uProfile, activeProvider: LegacyProvider? = other) =
        ObserveVodSectionSource(
            providerRepository = stub(ProviderRepository::class.java) { method ->
                when (method) {
                    "getProviders" -> flowOf(listOf(xtream, stalker, other))
                    "getActiveProvider" -> flowOf(activeProvider)
                    else -> error(method)
                }
            },
            combinedM3uRepository = stub(CombinedM3uRepository::class.java) { method ->
                when (method) {
                    "getActiveLiveSource" -> flowOf(active)
                    "getProfiles" -> flowOf(listOf(profile))
                    else -> error(method)
                }
            }
        )

    @Test
    fun combinedSourceThatIncludesTheSection_isTheScopeOverEnabledMembersByPriority() = runTest {
        val source = useCase(ActiveLiveSource.CombinedM3uSource(7), profile(CombinedSourceOptions(includeMovies = true)))(ContentType.MOVIE).first()!!

        assertThat(source.scopeId).isEqualTo(CombinedVodScope.scopeId(7))
        assertThat(source.isCombined).isTrue()
        assertThat(source.memberProviderIds).containsExactly(2L, 1L).inOrder()
        assertThat(source.provider).isEqualTo(stalker)
        assertThat(source.providerLabelFor(1)).isEqualTo("Xtream A")
    }

    @Test
    fun combinedSourceThatLeavesTheSectionOut_usesItsHighestPriorityEnabledMember() = runTest {
        // Movies included, Series not: Series falls back to the first enabled member (decision 8).
        val source = useCase(ActiveLiveSource.CombinedM3uSource(7), profile(CombinedSourceOptions(includeMovies = true), stalkerEnabled = false))(ContentType.SERIES).first()!!

        assertThat(source.scopeId).isEqualTo(1L)
        assertThat(source.isCombined).isFalse()
        assertThat(source.memberProviderIds).containsExactly(1L)
        assertThat(source.providerLabelFor(1)).isNull()
    }

    @Test
    fun providerSource_usesTheActiveProvider() = runTest {
        val source = useCase(ActiveLiveSource.ProviderSource(3), profile(CombinedSourceOptions(includeMovies = true)))(ContentType.MOVIE).first()!!

        assertThat(source.scopeId).isEqualTo(3L)
        assertThat(source.provider).isEqualTo(other)
    }

    @Test
    fun nothingActive_emitsNull() = runTest {
        assertThat(useCase(null, profile(CombinedSourceOptions()), activeProvider = null)(ContentType.MOVIE).first()).isNull()
    }

    @Test
    fun scopeAndCategoryIdsNeverLookLikeEachOtherOrRealIds() {
        val scope = CombinedVodScope.scopeId(7)
        assertThat(CombinedVodScope.profileIdOf(scope)).isEqualTo(7L)
        assertThat(CombinedVodScope.isScope(7)).isFalse()
        assertThat(CombinedVodScope.isScope(-999)).isFalse()
        val category = CombinedVodScope.categoryId(providerId = 1, categoryId = 42)
        assertThat(CombinedVodScope.isCategory(category)).isTrue()
        assertThat(CombinedVodScope.isScope(category)).isFalse()
        assertThat(CombinedVodScope.isCategory(scope)).isFalse()
        // Stable, and distinct for the same category id in two members.
        assertThat(CombinedVodScope.categoryId(1, 42)).isEqualTo(category)
        assertThat(CombinedVodScope.categoryId(2, 42)).isNotEqualTo(category)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> stub(type: Class<T>, invoke: (String) -> Any?): T =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> invoke(method.name) } as T
}
