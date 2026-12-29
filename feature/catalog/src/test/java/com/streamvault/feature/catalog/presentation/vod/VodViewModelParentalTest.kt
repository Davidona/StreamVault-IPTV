package com.streamvault.feature.catalog.presentation.vod

import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.repository.VodRepository
import com.streamvault.domain.usecase.ContinueWatchingResult
import com.streamvault.domain.usecase.GetContinueWatching
import com.streamvault.feature.catalog.presentation.CatalogMainDispatcherRule
import com.streamvault.feature.catalog.presentation.NoopTraktFavorites
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** The combined VOD screen: what it asks the PIN for, and what its Continue Watching row lists. */
class VodViewModelParentalTest {

    @get:Rule
    val dispatcherRule = CatalogMainDispatcherRule()

    private val preferences: PreferencesRepository = mock()
    private val providerRepository: ProviderRepository = mock()
    private val categoryRepository: CategoryRepository = mock()
    private val movieRepository: MovieRepository = mock()
    private val seriesRepository: SeriesRepository = mock()
    private val vodRepository: VodRepository = mock()
    private val favoriteRepository: FavoriteRepository = mock()
    private val playbackHistoryRepository: PlaybackHistoryRepository = mock()
    private val getContinueWatching: GetContinueWatching = mock()
    private val parentalControlManager = ParentalControlManager(object : ParentalControlSessionStore {
        override fun readSessionState() = ParentalControlSessionState()
        override fun writeSessionState(state: ParentalControlSessionState) = Unit
    })
    private val viewModels = mutableListOf<VodViewModel>()

    private val openCategory = Category(id = 5L, name = "Open", type = ContentType.VOD)
    private val lockedCategory = Category(id = 6L, name = "Locked", type = ContentType.VOD, isUserProtected = true)
    private val adultCategory = Category(id = 7L, name = "Grown-ups", type = ContentType.VOD, isAdult = true)

    @Before
    fun setUp() {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(
                LegacyProvider(
                    id = 1L, name = "Portal", type = ProviderType.STALKER_PORTAL,
                    serverUrl = "http://example.com", catalogLayout = CatalogLayout.UNIFIED_VOD
                )
            )
        )
        whenever(categoryRepository.getCategories(1L))
            .thenReturn(flowOf(listOf(openCategory, lockedCategory, adultCategory)))
        whenever(vodRepository.getCategories(1L)).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(eq(1L), any())).thenReturn(flowOf(emptyList()))
        whenever(preferences.getHiddenCategoryIds(eq(1L), any())).thenReturn(flowOf(emptySet()))
        whenever(preferences.vodPortalSearch).thenReturn(flowOf(false))
        whenever(preferences.vodViewMode).thenReturn(flowOf(null))
        whenever(preferences.vodTypeBadgeAsIcon).thenReturn(flowOf(false))
        whenever(preferences.vodInfiniteScroll).thenReturn(flowOf(true))
    }

    @After
    fun tearDown() {
        viewModels.forEach { it.viewModelScope.cancel() }
    }

    private fun viewModel(level: Int): VodViewModel {
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(level))
        return VodViewModel(
            appContext = mock(),
            providerRepository = providerRepository,
            vodRepository = vodRepository,
            favoriteRepository = favoriteRepository,
            playbackHistoryRepository = playbackHistoryRepository,
            getContinueWatching = getContinueWatching,
            removeContinueWatchingItem = mock(),
            preferencesRepository = preferences,
            traktFavorites = NoopTraktFavorites(),
            vodParentalAccess = VodParentalAccess(
                preferences, categoryRepository, parentalControlManager, movieRepository, seriesRepository
            ),
            parentalControlManager = parentalControlManager
        ).also { viewModels += it }
    }

    private fun movie(id: Long, categoryId: Long = 5L, isAdult: Boolean = false) =
        Movie(id = id, name = "Movie $id", providerId = 1L, categoryId = categoryId, isAdult = isAdult)

    private fun series(categoryId: Long) =
        Series(id = 20L, name = "Show", providerId = 1L, categoryId = categoryId)

    private fun history(contentId: Long) = PlaybackHistory(
        id = contentId, contentId = contentId, contentType = ContentType.MOVIE, providerId = 1L,
        title = "Title $contentId", streamUrl = ""
    )

    /** Open, adult and locked-category movies, all in Continue Watching. */
    private suspend fun stubContinueWatching() {
        whenever(movieRepository.getMovie(1L)).thenReturn(movie(1L))
        whenever(movieRepository.getMovie(2L)).thenReturn(movie(2L, isAdult = true))
        whenever(movieRepository.getMovie(3L)).thenReturn(movie(3L, categoryId = 6L))
        whenever(getContinueWatching.invoke(eq(1L), any(), any(), any()))
            .thenReturn(flowOf(ContinueWatchingResult.Items((1L..3L).map(::history))))
    }

    @Test
    fun `categories, titles and resumes ask for the PIN at levels 1 and 2`() = runTest {
        stubContinueWatching()
        listOf(1, 2).forEach { level ->
            val viewModel = viewModel(level)

            assertThat(viewModel.requiresPin(lockedCategory)).isTrue()
            assertThat(viewModel.requiresPin(adultCategory)).isTrue()
            assertThat(viewModel.requiresPin(openCategory)).isFalse()
            assertThat(viewModel.requiresPin(movie(1L, isAdult = true))).isTrue()
            assertThat(viewModel.requiresPin(movie(1L, categoryId = 6L))).isTrue()
            assertThat(viewModel.requiresPin(series(categoryId = 7L))).isTrue()
            assertThat(viewModel.requiresPin(movie(1L))).isFalse()
            assertThat(viewModel.requiresPin(history(3L))).isTrue()
            assertThat(viewModel.requiresPin(history(1L))).isFalse()
        }
    }

    @Test
    fun `nothing asks for the PIN when protection is off or content is hidden`() = runTest {
        stubContinueWatching()
        listOf(0, 3).forEach { level ->
            val viewModel = viewModel(level)

            assertThat(viewModel.requiresPin(lockedCategory)).isFalse()
            assertThat(viewModel.requiresPin(movie(1L, isAdult = true))).isFalse()
            assertThat(viewModel.requiresPin(series(categoryId = 7L))).isFalse()
            assertThat(viewModel.requiresPin(history(3L))).isFalse()
        }
    }

    @Test
    fun `continue watching lists protected titles only up to level 1`() = runTest {
        stubContinueWatching()
        mapOf(0 to listOf(1L, 2L, 3L), 1 to listOf(1L, 2L, 3L), 2 to listOf(1L), 3 to listOf(1L))
            .forEach { (level, expected) ->
                val row = viewModel(level).continueWatching.first { it.isNotEmpty() }

                assertThat(row.map { it.contentId }).containsExactlyElementsIn(expected).inOrder()
            }
    }

    @Test
    fun `an opened category stays unlocked until another is chosen`() = runTest {
        stubContinueWatching()
        val viewModel = viewModel(1)

        viewModel.openCategory(lockedCategory)

        assertThat(viewModel.requiresPin(lockedCategory)).isFalse()
        assertThat(viewModel.requiresPin(movie(1L, categoryId = 6L))).isFalse()
        assertThat(viewModel.requiresPin(history(3L))).isFalse()
        assertThat(viewModel.requiresPin(adultCategory)).isTrue()

        viewModel.selectCategory(null)

        assertThat(viewModel.requiresPin(lockedCategory)).isTrue()
        assertThat(viewModel.requiresPin(movie(1L, categoryId = 6L))).isTrue()
    }
}
