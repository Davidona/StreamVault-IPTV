package com.streamvault.app.tvinput

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class TvInputSetupViewModelTest {

    private val providerRepository: ProviderRepository = mock()
    private val syncManager: TvInputChannelSyncManager = mock()

    @Before
    fun setUpMain() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDownMain() {
        Dispatchers.resetMain()
    }

    private fun provider(id: Long, name: String) = LegacyProvider(
        id = id,
        name = name,
        type = ProviderType.XTREAM_CODES,
        serverUrl = "https://example$id.com",
        username = "user",
        password = "pass"
    )

    @Test
    fun setupWithoutActiveProviderPinsTheTvInputProviderAndNeverSwitchesTheApp() = runTest {
        val first = provider(1, "First")
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(first, provider(2, "Second"))))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(null))
        whenever(syncManager.tvInputProviderId()).thenReturn(null)
        whenever(syncManager.refreshTvInputCatalogResult(any())).thenReturn(Result.success(Unit))

        val viewModel = TvInputSetupViewModel(providerRepository, syncManager)
        viewModel.startSetup("input")
        advanceUntilIdle()

        verify(providerRepository, never()).setActiveProvider(any())
        verify(syncManager).setTvInputProvider(1L)
        assertThat(viewModel.uiState.value.status).isEqualTo(TvInputSetupStatus.SUCCESS)
        assertThat(viewModel.uiState.value.providerName).isEqualTo("First")
    }

    @Test
    fun setupWithActiveProviderPublishesItWithoutPinningOrSwitching() = runTest {
        val active = provider(2, "Active")
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(provider(1, "First"), active)))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(active))
        whenever(syncManager.tvInputProviderId()).thenReturn(null)
        whenever(syncManager.refreshTvInputCatalogResult(any())).thenReturn(Result.success(Unit))

        val viewModel = TvInputSetupViewModel(providerRepository, syncManager)
        viewModel.startSetup("input")
        advanceUntilIdle()

        verify(providerRepository, never()).setActiveProvider(any())
        verify(syncManager, never()).setTvInputProvider(any())
        assertThat(viewModel.uiState.value.providerName).isEqualTo("Active")
    }
}
