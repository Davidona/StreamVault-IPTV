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
    fun setupWithoutActiveProviderUsesTheFirstProviderWithoutPinningOrSwitching() = runTest {
        val first = provider(1, "First")
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(first, provider(2, "Second"))))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(null))
        whenever(syncManager.tvInputProviderId()).thenReturn(null)
        whenever(syncManager.refreshTvInputCatalogResult(any())).thenReturn(Result.success(Unit))

        val viewModel = TvInputSetupViewModel(providerRepository, syncManager)
        viewModel.startSetup("input")
        advanceUntilIdle()

        verify(providerRepository, never()).setActiveProvider(any())
        verify(syncManager, never()).setTvInputProvider(any())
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

    private suspend fun stubProviders(active: LegacyProvider?, picked: Long?, vararg all: LegacyProvider) {
        whenever(providerRepository.getProviders()).thenReturn(flowOf(all.toList()))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(active))
        whenever(syncManager.tvInputProviderId()).thenReturn(picked)
        whenever(syncManager.refreshTvInputCatalogResult(any())).thenReturn(Result.success(Unit))
    }

    @Test
    fun aPickedProviderOverridesTheActiveOneAndIsReportedAsSelected() = runTest {
        val active = provider(1, "Active")
        val picked = provider(2, "Picked")
        stubProviders(active, 2L, active, picked)

        val viewModel = TvInputSetupViewModel(providerRepository, syncManager)
        viewModel.startSetup("input")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.providerName).isEqualTo("Picked")
        assertThat(state.selectedProviderId).isEqualTo(2L)
        assertThat(state.providers.map { it.name }).containsExactly("Active", "Picked").inOrder()
        assertThat(state.canChangeSource).isTrue()
        verify(providerRepository, never()).setActiveProvider(any())
    }

    @Test
    fun selectingASourceStoresItRescansAndNeverSwitchesTheActiveProvider() = runTest {
        val active = provider(1, "Active")
        val other = provider(2, "Other")
        stubProviders(active, null, active, other)

        val viewModel = TvInputSetupViewModel(providerRepository, syncManager)
        viewModel.startSetup("input")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.providerName).isEqualTo("Active")

        viewModel.openSourcePicker()
        assertThat(viewModel.uiState.value.pickerOpen).isTrue()

        // The stored pick is what the next scan reads back.
        whenever(syncManager.tvInputProviderId()).thenReturn(2L)
        viewModel.selectSource(2L)
        advanceUntilIdle()

        verify(syncManager).setTvInputProvider(2L)
        verify(providerRepository, never()).setActiveProvider(any())
        val state = viewModel.uiState.value
        assertThat(state.status).isEqualTo(TvInputSetupStatus.SUCCESS)
        assertThat(state.providerName).isEqualTo("Other")
        assertThat(state.selectedProviderId).isEqualTo(2L)
        assertThat(state.pickerOpen).isFalse()
    }

    @Test
    fun selectingTheCurrentSourceJustClosesThePicker() = runTest {
        val active = provider(1, "Active")
        stubProviders(active, null, active, provider(2, "Other"))

        val viewModel = TvInputSetupViewModel(providerRepository, syncManager)
        viewModel.startSetup("input")
        advanceUntilIdle()
        viewModel.openSourcePicker()
        viewModel.selectSource(1L)
        advanceUntilIdle()

        verify(syncManager, never()).setTvInputProvider(any())
        assertThat(viewModel.uiState.value.pickerOpen).isFalse()
        assertThat(viewModel.uiState.value.providerName).isEqualTo("Active")
    }

    @Test
    fun dismissingThePickerKeepsTheCurrentSource() = runTest {
        val active = provider(1, "Active")
        stubProviders(active, null, active, provider(2, "Other"))

        val viewModel = TvInputSetupViewModel(providerRepository, syncManager)
        viewModel.startSetup("input")
        advanceUntilIdle()
        viewModel.openSourcePicker()
        viewModel.dismissSourcePicker()

        verify(syncManager, never()).setTvInputProvider(any())
        assertThat(viewModel.uiState.value.pickerOpen).isFalse()
        assertThat(viewModel.uiState.value.selectedProviderId).isEqualTo(1L)
    }

    @Test
    fun withASingleProviderThereIsNothingToChange() = runTest {
        val only = provider(1, "Only")
        stubProviders(only, null, only)

        val viewModel = TvInputSetupViewModel(providerRepository, syncManager)
        viewModel.startSetup("input")
        advanceUntilIdle()
        viewModel.openSourcePicker()

        assertThat(viewModel.uiState.value.canChangeSource).isFalse()
        assertThat(viewModel.uiState.value.pickerOpen).isFalse()
        viewModel.selectSource(99L)
        verify(syncManager, never()).setTvInputProvider(any())
    }

    @Test
    fun aFailedSyncStillAllowsChangingTheSource() = runTest {
        val active = provider(1, "Active")
        stubProviders(active, null, active, provider(2, "Other"))
        whenever(syncManager.refreshTvInputCatalogResult(any())).thenReturn(Result.failure(IllegalStateException("x")))

        val viewModel = TvInputSetupViewModel(providerRepository, syncManager)
        viewModel.startSetup("input")
        advanceUntilIdle()
        viewModel.openSourcePicker()

        assertThat(viewModel.uiState.value.status).isEqualTo(TvInputSetupStatus.ERROR)
        assertThat(viewModel.uiState.value.pickerOpen).isTrue()
    }
}
