package com.streamvault.feature.catalog.presentation.movies

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.VodCopy
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.ExternalRatingsRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.VodCopyRepository
import com.streamvault.feature.catalog.api.CatalogCastPort
import com.streamvault.feature.catalog.presentation.CatalogMainDispatcherRule
import com.streamvault.feature.catalog.presentation.NoopTraktFavorites
import com.streamvault.feature.catalog.presentation.NoopTraktRatings
import com.streamvault.feature.catalog.presentation.NoopTraktWatchlist
import com.streamvault.feature.catalog.presentation.vod.VodParentalAccess
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** The Related row and the other providers' copies on the movie page. */
class MovieDetailViewModelParentalTest {

    @get:Rule
    val dispatcherRule = CatalogMainDispatcherRule()

    private val preferences: PreferencesRepository = mock()
    private val categoryRepository: CategoryRepository = mock()
    private val movieRepository: MovieRepository = mock()
    private val parentalControlManager = ParentalControlManager(object : ParentalControlSessionStore {
        override fun readSessionState() = ParentalControlSessionState()
        override fun writeSessionState(state: ParentalControlSessionState) = Unit
    })
    private val viewModels = mutableListOf<MovieDetailViewModel>()

    private val shown = movie(10L)
    private val adult = movie(11L, isAdult = true)
    private val inLockedCategory = movie(12L, categoryId = 6L)
    private val open = movie(13L)

    @After
    fun tearDown() {
        viewModels.forEach { it.viewModelScope.cancel() }
    }

    private fun movie(id: Long, providerId: Long = 1L, categoryId: Long = 5L, isAdult: Boolean = false) =
        Movie(id = id, name = "Movie $id", providerId = providerId, categoryId = categoryId, isAdult = isAdult)

    private suspend fun viewModel(level: Int): MovieDetailViewModel {
        val providerRepository: ProviderRepository = mock()
        val history: PlaybackHistoryRepository = mock()
        val favorites: FavoriteRepository = mock()
        val ratings: ExternalRatingsRepository = mock()
        val castPort: CatalogCastPort = mock()
        val copies: VodCopyRepository = mock()
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(level))
        whenever(categoryRepository.getCategories(1L)).thenReturn(
            flowOf(listOf(Category(id = 6L, name = "Locked", type = ContentType.MOVIE, isUserProtected = true)))
        )
        whenever(categoryRepository.getCategories(2L)).thenReturn(
            flowOf(listOf(Category(id = 8L, name = "Locked", type = ContentType.MOVIE, isUserProtected = true)))
        )
        whenever(movieRepository.getMovie(shown.id)).thenReturn(shown)
        whenever(movieRepository.getMovieDetails(eq(1L), eq(shown.id), anyOrNull())).thenReturn(Result.success(shown))
        whenever(movieRepository.getRelatedContent(eq(1L), eq(shown.id), any()))
            .thenReturn(flowOf(listOf(adult, inLockedCategory, open)))
        whenever(history.getRecentlyWatchedByProvider(any(), any())).thenReturn(flowOf(emptyList()))
        whenever(ratings.getRatings(any())).thenReturn(Result.success(ExternalRatings.unavailable()))
        whenever(castPort.playbackEvents).thenReturn(MutableSharedFlow())
        whenever(copies.otherMovieCopies(any())).thenReturn(emptyList())
        whenever(favorites.isFavorite(any(), any(), any())).thenReturn(false)
        whenever(preferences.isIncognitoMode).thenReturn(flowOf(false))
        return MovieDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("movieId" to shown.id)),
            movieRepository = movieRepository,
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
            vodCopyRepository = copies,
            vodParentalAccess = VodParentalAccess(
                preferences, categoryRepository, parentalControlManager, movieRepository, mock()
            ),
            setWatchedState = com.streamvault.domain.usecase.SetWatchedState(history)
        ).also { viewModels += it }
    }

    private fun relatedIds(viewModel: MovieDetailViewModel): List<Long> = runBlocking {
        withTimeout(5_000) {
            viewModel.uiState.first { it.relatedContent.isNotEmpty() }.relatedContent.map { it.id }
        }
    }

    @Test
    fun `related lists protected movies only up to level 1`(): Unit = runBlocking {
        assertThat(relatedIds(viewModel(0))).containsExactly(11L, 12L, 13L).inOrder()
        assertThat(relatedIds(viewModel(1))).containsExactly(11L, 12L, 13L).inOrder()
        assertThat(relatedIds(viewModel(2))).containsExactly(13L)
        assertThat(relatedIds(viewModel(3))).containsExactly(13L)

        // An unlock opens titles, it does not put them back into suggestions.
        parentalControlManager.unlockCategory(1L, 6L)
        assertThat(relatedIds(viewModel(2))).containsExactly(13L)
    }

    @Test
    fun `a related protected movie asks for the PIN until its category is unlocked`() = runBlocking {
        listOf(1, 2).forEach { level ->
            val viewModel = viewModel(level)

            assertThat(viewModel.requiresPin(adult)).isTrue()
            assertThat(viewModel.requiresPin(inLockedCategory)).isTrue()
            assertThat(viewModel.requiresPin(open)).isFalse()
        }
        listOf(0, 3).forEach { level ->
            assertThat(viewModel(level).requiresPin(adult)).isFalse()
        }

        parentalControlManager.unlockCategory(1L, 6L)
        assertThat(viewModel(1).requiresPin(inLockedCategory)).isFalse()
    }

    @Test
    fun `a copy from another provider is checked with its stored category`() = runBlocking {
        whenever(movieRepository.getMovie(20L)).thenReturn(movie(20L, providerId = 2L, categoryId = 8L))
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
        whenever(movieRepository.getMovie(20L)).thenReturn(movie(20L, providerId = 2L, categoryId = 8L))
        assertThat(viewModel(0).versionRequiresPin(20L)).isFalse()
        assertThat(viewModel(1).versionRequiresPin(20L)).isTrue()
        assertThat(viewModel(2).versionRequiresPin(20L)).isTrue()
        assertThat(viewModel(3).versionRequiresPin(20L)).isFalse()

        parentalControlManager.unlockCategory(2L, 8L)
        assertThat(viewModel(1).versionRequiresPin(20L)).isFalse()
    }
}
