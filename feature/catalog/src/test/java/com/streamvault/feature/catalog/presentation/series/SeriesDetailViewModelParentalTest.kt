package com.streamvault.feature.catalog.presentation.series

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.model.Category
import com.streamvault.domain.repository.VodCopyRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.ExternalRatingsRepository
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodCopy
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.feature.catalog.api.CatalogCastPort
import com.streamvault.feature.catalog.presentation.CatalogMainDispatcherRule
import com.streamvault.feature.catalog.presentation.NoopTraktFavorites
import com.streamvault.feature.catalog.presentation.NoopTraktRatings
import com.streamvault.feature.catalog.presentation.NoopTraktWatchlist
import com.streamvault.feature.catalog.presentation.vod.VodParentalAccess
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Other copies and versions on the series page. */
class SeriesDetailViewModelParentalTest {

    @get:Rule
    val dispatcherRule = CatalogMainDispatcherRule()

    private val preferences: PreferencesRepository = mock()
    private val categoryRepository: CategoryRepository = mock()
    private val seriesRepository: SeriesRepository = mock()
    private val parentalControlManager = ParentalControlManager(object : ParentalControlSessionStore {
        override fun readSessionState() = ParentalControlSessionState()
        override fun writeSessionState(state: ParentalControlSessionState) = Unit
    })
    private val viewModels = mutableListOf<SeriesDetailViewModel>()

    @After
    fun tearDown() {
        viewModels.forEach { it.viewModelScope.cancel() }
    }

    private fun series(id: Long, providerId: Long = 2L, categoryId: Long = 8L) =
        Series(id = id, name = "Show", providerId = providerId, categoryId = categoryId)

    private fun viewModel(level: Int, shown: Series? = null): SeriesDetailViewModel {
        val providerRepository: ProviderRepository = mock()
        val castPort: CatalogCastPort = mock()
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(shown?.let { LegacyProvider(id = 2L, name = "P", type = ProviderType.XTREAM_CODES, serverUrl = "") })
        )
        val history: PlaybackHistoryRepository = mock()
        val favorites: FavoriteRepository = mock()
        val ratings: ExternalRatingsRepository = mock()
        val copies: VodCopyRepository = mock()
        runBlocking {
            if (shown != null) {
                whenever(seriesRepository.getSeriesById(shown.id)).thenReturn(shown)
                whenever(seriesRepository.getSeriesDetails(eq(2L), eq(shown.id), anyOrNull()))
                    .thenReturn(Result.success(shown))
            }
            whenever(history.getUnwatchedCount(any(), any())).thenReturn(flowOf(0))
            whenever(history.getRecentlyWatchedByProvider(any(), any())).thenReturn(flowOf(emptyList()))
            whenever(favorites.isFavorite(any(), any(), any())).thenReturn(false)
            whenever(ratings.getRatings(any())).thenReturn(Result.success(ExternalRatings.unavailable()))
            whenever(copies.otherSeriesCopies(any())).thenReturn(emptyList())
        }
        whenever(castPort.playbackEvents).thenReturn(MutableSharedFlow())
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(level))
        whenever(categoryRepository.getCategories(2L)).thenReturn(
            flowOf(listOf(Category(id = 8L, name = "Locked", type = ContentType.SERIES, isUserProtected = true)))
        )
        whenever(preferences.isIncognitoMode).thenReturn(flowOf(false))
        return SeriesDetailViewModel(
            appContext = mock(),
            savedStateHandle = SavedStateHandle(mapOf("seriesId" to (shown?.id ?: 10L))),
            seriesRepository = seriesRepository,
            providerRepository = providerRepository,
            playbackHistoryRepository = history,
            externalRatingsRepository = ratings,
            favoriteRepository = favorites,
            preferencesRepository = preferences,
            streamPreparer = mock(),
            downloadManager = mock(),
            downloadStarter = mock(),
            castPort = castPort,
            traktWatchlist = NoopTraktWatchlist(),
            traktFavorites = NoopTraktFavorites(),
            traktRatings = NoopTraktRatings(),
            traktShowLookup = mock(),
            traktHistorySync = com.streamvault.feature.catalog.presentation.NoopTraktHistorySync(),
            vodCopyRepository = copies,
            vodParentalAccess = VodParentalAccess(
                preferences, categoryRepository, parentalControlManager, mock(), seriesRepository
            ),
            setWatchedState = com.streamvault.domain.usecase.SetWatchedState(history)
        ).also { viewModels += it }
    }

    @Test
    fun `a copy from another provider is checked with its stored category`() = runBlocking {
        whenever(seriesRepository.getSeriesById(20L)).thenReturn(series(20L))
        val copy = VodCopy(providerId = 2L, providerName = "Other", contentId = 20L)

        assertThat(viewModel(0).requiresPin(copy)).isFalse()
        assertThat(viewModel(1).requiresPin(copy)).isTrue()
        assertThat(viewModel(2).requiresPin(copy)).isTrue()
        assertThat(viewModel(3).requiresPin(copy)).isFalse()

        parentalControlManager.unlockCategory(2L, 8L)
        assertThat(viewModel(1).requiresPin(copy)).isFalse()
    }

    @Test
    fun `switching to a protected version asks for the PIN`() = runBlocking {
        whenever(seriesRepository.getSeriesById(20L)).thenReturn(series(20L))
        assertThat(viewModel(0).versionRequiresPin(20L)).isFalse()
        assertThat(viewModel(1).versionRequiresPin(20L)).isTrue()
        assertThat(viewModel(2).versionRequiresPin(20L)).isTrue()
        assertThat(viewModel(3).versionRequiresPin(20L)).isFalse()

        parentalControlManager.unlockCategory(2L, 8L)
        assertThat(viewModel(1).versionRequiresPin(20L)).isFalse()
    }

    @Test
    fun `an episode from a protected other version asks for the PIN`() = runBlocking {
        val shown = series(10L, categoryId = 5L)
        whenever(seriesRepository.getSeriesById(20L)).thenReturn(series(20L))
        fun episode(seriesId: Long) =
            Episode(id = 1L, title = "E", episodeNumber = 1, seasonNumber = 1, seriesId = seriesId, providerId = 2L)

        listOf(1, 2).forEach { level ->
            val viewModel = viewModel(level, shown)

            assertThat(viewModel.episodeRequiresPin(episode(20L))).isTrue()
            assertThat(viewModel.episodeRequiresPin(episode(10L))).isFalse()
        }
        listOf(0, 3).forEach { level ->
            assertThat(viewModel(level, shown).episodeRequiresPin(episode(20L))).isFalse()
        }
        // The series on screen is protected itself: the PIN was already asked for on the way in.
        assertThat(viewModel(1, series(30L)).episodeRequiresPin(episode(20L))).isFalse()

        parentalControlManager.unlockCategory(2L, 8L)
        assertThat(viewModel(1, shown).episodeRequiresPin(episode(20L))).isFalse()
    }
}
