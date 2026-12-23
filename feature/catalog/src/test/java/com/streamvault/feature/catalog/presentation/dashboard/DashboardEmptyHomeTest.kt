package com.streamvault.feature.catalog.presentation.dashboard

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.AppDestination
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DashboardEmptyHomeTest {
    private fun provider(disabled: Set<ProviderContentSection> = emptySet()) = LegacyProvider(
        id = 7L, name = "P", type = ProviderType.XTREAM_CODES, serverUrl = "http://example.com",
        disabledContentSections = disabled, guideSourcePolicy = GuideSourcePolicy.AUTO
    )

    private val loaded = DashboardUiState(provider = provider(), contentSettled = true, isLoading = false)

    @Test
    fun `a loaded provider without any shelf content has an empty Home`() {
        assertThat(loaded.isHomeEmpty()).isTrue()
    }

    @Test
    fun `Home is not called empty while shelves are still loading or when one has content`() {
        assertThat(loaded.copy(contentSettled = false).isHomeEmpty()).isFalse()
        assertThat(loaded.copy(favoriteChannels = listOf(Channel(id = 1L, name = "News"))).isHomeEmpty()).isFalse()
    }

    @Test
    fun `removing every shelf leaves Home empty`() {
        val state = loaded.copy(
            homeDashboardShelves = emptyList<AppHomeDashboardShelf>(),
            favoriteChannels = listOf(Channel(id = 1L, name = "News"))
        )

        assertThat(state.isHomeEmpty()).isTrue()
    }

    @Test
    fun `the empty Home leads to a section the provider has turned on`() {
        assertThat(loaded.emptyHomeDestination()).isEqualTo(AppDestination.LiveTv())
        assertThat(loaded.copy(provider = provider(setOf(ProviderContentSection.LIVE))).emptyHomeDestination())
            .isEqualTo(AppDestination.Movies)
    }

    @Test
    fun `shelves are settled only after each one delivered a real value`() = runTest {
        val loads = DashboardShelfLoads()
        val first = MutableSharedFlow<List<Int>>()
        val second = MutableSharedFlow<List<Int>>()
        val jobs = listOf(loads.track(first, emptyList()), loads.track(second, emptyList()))
            .map { flow -> launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect {} } }

        assertThat(loads.isSettled).isFalse()
        first.emit(emptyList())
        first.emit(listOf(1))
        assertThat(loads.isSettled).isFalse()
        second.emit(emptyList())
        assertThat(loads.isSettled).isTrue()

        jobs.forEach { it.cancel() }
    }
}
