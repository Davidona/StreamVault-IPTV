package com.streamvault.feature.catalog.presentation.series

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.M3uClassificationRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktDiscovery
import com.streamvault.domain.trakt.TraktDiscoveryState
import com.streamvault.domain.usecase.GetContinueWatching
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.CatalogMainDispatcherRule
import com.streamvault.feature.catalog.presentation.NoopTraktFavorites
import com.streamvault.feature.catalog.presentation.NoopTraktWatchlist
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesViewModelTest {

    private val scheduler = TestCoroutineScheduler()

    @get:Rule
    val mainDispatcherRule = CatalogMainDispatcherRule(UnconfinedTestDispatcher(scheduler))

    private val context: Context = mock<Context>().also { ctx ->
        whenever(ctx.getString(any())).thenAnswer { "resource-${it.arguments[0]}" }
    }
    private val provider = LegacyProvider(
        id = 1L, name = "Provider", type = ProviderType.XTREAM_CODES, serverUrl = "https://provider.test"
    )
    private val category = Category(id = 5L, name = "Action", type = ContentType.SERIES)

    @Suppress("UNCHECKED_CAST")
    private val flowDefaults = org.mockito.stubbing.Answer<Any?> { invocation ->
        if (Flow::class.java.isAssignableFrom(invocation.method.returnType)) emptyFlow<Any?>()
        else Mockito.RETURNS_DEFAULTS.answer(invocation)
    } as org.mockito.stubbing.Answer<Any>

    private val providerRepository: ProviderRepository = mock(defaultAnswer = flowDefaults)
    private val repository: SeriesRepository = mock(defaultAnswer = flowDefaults)
    private val preferencesRepository: PreferencesRepository = mock(defaultAnswer = flowDefaults)
    private val playbackHistoryRepository: PlaybackHistoryRepository = mock(defaultAnswer = flowDefaults)
    private val favoriteRepository: FavoriteRepository = mock(defaultAnswer = flowDefaults)
    private val getContinueWatching: GetContinueWatching = mock(defaultAnswer = flowDefaults)
    private val getCustomCategories: GetCustomCategories = mock(defaultAnswer = flowDefaults)

    private fun stubCommon() {
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(provider)))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(favoriteRepository.getAllFavorites(any<Long>(), any<ContentType>())).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(any<Long>(), any())).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getPinnedCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(any(), any()))
            .thenReturn(flowOf(com.streamvault.domain.model.CategorySortMode.DEFAULT))
        whenever(repository.getLibraryCount(any())).thenReturn(flowOf(10))
    }

    private fun createViewModel(): SeriesViewModel {
        val account: TraktAccount = mock()
        whenever(account.state).thenReturn(MutableStateFlow(TraktAccountState()))
        val discovery: TraktDiscovery = mock()
        whenever(discovery.state).thenReturn(MutableStateFlow(TraktDiscoveryState()))
        return SeriesViewModel(
            appContext = context,
            providerRepository = providerRepository,
            seriesRepository = repository,
            preferencesRepository = preferencesRepository,
            playbackHistoryRepository = playbackHistoryRepository,
            favoriteRepository = favoriteRepository,
            getContinueWatching = getContinueWatching,
            removeContinueWatchingItem = mock(),
            markAsWatched = mock(),
            getCustomCategories = getCustomCategories,
            parentalControlManager = mock<ParentalControlManager>(defaultAnswer = flowDefaults),
            m3uClassificationRepository = mock<M3uClassificationRepository>(),
            traktFavorites = NoopTraktFavorites(),
            traktAccount = account,
            traktWatchlist = NoopTraktWatchlist(),
            traktDiscovery = discovery,
        )
    }

    @Test
    fun `categories and counts are subscribed once even though three pipelines consume them`() = runTest(scheduler) {
        stubCommon()
        var categorySubscriptions = 0
        var countSubscriptions = 0
        whenever(repository.getCategories(1L)).thenReturn(flow {
            categorySubscriptions++
            emit(listOf(category))
            awaitCancellation()
        })
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flow {
            countSubscriptions++
            emit(mapOf(5L to 3))
            awaitCancellation()
        })

        val viewModel = createViewModel()
        try {
            runCurrent()
            assertThat(categorySubscriptions).isEqualTo(1)
            assertThat(countSubscriptions).isEqualTo(1)
            assertThat(viewModel.uiState.value.categoryCounts.values).contains(3)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `counts keep updating during a sync, throttled to the latest value`() = runTest(scheduler) {
        stubCommon()
        val counts = MutableStateFlow(mapOf(5L to 1))
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(counts)

        val viewModel = createViewModel()
        try {
            runCurrent()
            assertThat(viewModel.uiState.value.categoryCounts.values).contains(1)
            counts.value = mapOf(5L to 40)
            counts.value = mapOf(5L to 80)
            advanceTimeBy(1_000)
            runCurrent()
            assertThat(viewModel.uiState.value.categoryCounts.values).contains(80)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a load failure shows the localized string, never the exception text`() = runTest(scheduler) {
        stubCommon()
        // Only the first subscriber (the main browse pipeline, which owns the error handler) fails.
        var favoriteSubscriptions = 0
        whenever(favoriteRepository.getAllFavorites(any<Long>(), any<ContentType>())).thenAnswer {
            if (favoriteSubscriptions++ == 0) {
                flow<List<com.streamvault.domain.model.Favorite>> { throw IllegalStateException("raw English failure text") }
            } else flowOf(emptyList<com.streamvault.domain.model.Favorite>())
        }
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))

        val viewModel = createViewModel()
        try {
            runCurrent()
            assertThat(viewModel.uiState.value.errorMessage).isEqualTo("resource-" + R.string.vod_error_load_series)
            assertThat(viewModel.uiState.value.errorMessage).doesNotContain("raw English")
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a cancelled load never writes error state`() = runTest(scheduler) {
        stubCommon()
        var favoriteSubscriptions = 0
        whenever(favoriteRepository.getAllFavorites(any<Long>(), any<ContentType>())).thenAnswer {
            if (favoriteSubscriptions++ == 0) {
                flow<List<com.streamvault.domain.model.Favorite>> {
                    throw kotlinx.coroutines.CancellationException("caller left the screen")
                }
            } else flowOf(emptyList<com.streamvault.domain.model.Favorite>())
        }
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))

        val viewModel = createViewModel()
        try {
            runCurrent()
            assertThat(viewModel.uiState.value.errorMessage).isNull()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }
}
