package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.usecase.ContinueWatchingResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class VodParentalAccessTest {

    private val preferences: PreferencesRepository = mock()
    private val categoryRepository: CategoryRepository = mock()
    private val movieRepository: MovieRepository = mock()
    private val seriesRepository: SeriesRepository = mock()
    private val parentalControlManager = ParentalControlManager(object : ParentalControlSessionStore {
        override fun readSessionState() = ParentalControlSessionState()
        override fun writeSessionState(state: ParentalControlSessionState) = Unit
    })

    private fun access(level: Int): VodParentalAccess {
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(level))
        whenever(categoryRepository.getCategories(1L)).thenReturn(
            flowOf(
                listOf(
                    Category(id = 5L, name = "Open", type = ContentType.MOVIE),
                    Category(id = 6L, name = "Locked", type = ContentType.MOVIE, isUserProtected = true),
                    Category(id = 7L, name = "Grown-ups", type = ContentType.SERIES, isAdult = true)
                )
            )
        )
        whenever(preferences.getHiddenCategoryIds(1L, ContentType.MOVIE)).thenReturn(flowOf(setOf(8L)))
        whenever(preferences.getHiddenCategoryIds(1L, ContentType.SERIES)).thenReturn(flowOf(emptySet()))
        return VodParentalAccess(
            preferences, categoryRepository, parentalControlManager, movieRepository, seriesRepository
        )
    }

    private fun movie(categoryId: Long = 5L, isAdult: Boolean = false, isUserProtected: Boolean = false) = Movie(
        id = 10L, name = "Movie", providerId = 1L, categoryId = categoryId,
        isAdult = isAdult, isUserProtected = isUserProtected
    )

    @Test
    fun `protected titles need the pin at levels 1 and 2`() = runTest {
        listOf(1, 2).forEach { level ->
            val access = access(level)
            assertThat(access.requiresPin(movie(isAdult = true))).isTrue()
            assertThat(access.requiresPin(movie(isUserProtected = true))).isTrue()
            assertThat(access.requiresPin(movie(categoryId = 6L))).isTrue()
            assertThat(access.requiresPin(Series(id = 20L, name = "Show", providerId = 1L, categoryId = 7L))).isTrue()
            assertThat(access.requiresPin(movie())).isFalse()
        }
    }

    @Test
    fun `no pin when parental control is off`() = runTest {
        assertThat(access(0).requiresPin(movie(categoryId = 6L, isAdult = true))).isFalse()
    }

    @Test
    fun `no pin once the category has been unlocked`() = runTest {
        parentalControlManager.unlockCategory(1L, 6L)

        assertThat(access(1).requiresPin(movie(categoryId = 6L, isUserProtected = true))).isFalse()
    }

    private fun history(contentId: Long, type: ContentType = ContentType.MOVIE, seriesId: Long? = null) =
        PlaybackHistory(
            id = contentId, contentId = contentId, contentType = type, providerId = 1L, seriesId = seriesId,
            title = "Title $contentId", streamUrl = ""
        )

    /** Open, adult, user-locked, locked category, hidden category, and an episode of an adult series. */
    private suspend fun continueWatching(level: Int): List<Long> {
        val access = access(level)
        whenever(movieRepository.getMovie(1L)).thenReturn(movie())
        whenever(movieRepository.getMovie(2L)).thenReturn(movie(isAdult = true))
        whenever(movieRepository.getMovie(3L)).thenReturn(movie(isUserProtected = true))
        whenever(movieRepository.getMovie(4L)).thenReturn(movie(categoryId = 6L))
        whenever(movieRepository.getMovie(5L)).thenReturn(movie(categoryId = 8L))
        whenever(seriesRepository.getSeriesById(20L)).thenReturn(
            Series(id = 20L, name = "Show", providerId = 1L, categoryId = 9L, isAdult = true)
        )
        val items = (1L..5L).map { history(it) } + history(6L, ContentType.SERIES_EPISODE, seriesId = 20L)
        val result = access.filterContinueWatching(flowOf(ContinueWatchingResult.Items(items))).first()
        return (result as ContinueWatchingResult.Items).items.map { it.contentId }
    }

    @Test
    fun `continue watching drops hidden categories at every level`() = runTest {
        assertThat(continueWatching(0)).containsExactly(1L, 2L, 3L, 4L, 6L).inOrder()
        assertThat(continueWatching(1)).containsExactly(1L, 2L, 3L, 4L, 6L).inOrder()
    }

    @Test
    fun `continue watching drops protected titles from level 2`() = runTest {
        assertThat(continueWatching(2)).containsExactly(1L)
        assertThat(continueWatching(3)).containsExactly(1L)
    }

    @Test
    fun `resuming a protected title needs the pin`() = runTest {
        val access = access(1)
        whenever(movieRepository.getMovie(1L)).thenReturn(movie())
        whenever(movieRepository.getMovie(2L)).thenReturn(movie(isAdult = true))
        whenever(seriesRepository.getSeriesById(20L)).thenReturn(
            Series(id = 20L, name = "Show", providerId = 1L, categoryId = 7L)
        )

        assertThat(access.requiresPin(history(1L))).isFalse()
        assertThat(access.requiresPin(history(2L))).isTrue()
        assertThat(access.requiresPin(history(6L, ContentType.SERIES_EPISODE, seriesId = 20L))).isTrue()
    }

    private suspend fun VodParentalAccess.locks(vararg history: PlaybackHistory): CardLocks =
        withCardLocks(flowOf(history.toList())) { it }.first().second

    private fun watched(id: Long, movieId: Long) = PlaybackHistory(
        id = id, contentId = movieId, contentType = ContentType.MOVIE, providerId = 1L, title = "Movie", streamUrl = ""
    )

    @Test
    fun `protected cards are locked and ordinary ones are not`() = runTest {
        whenever(movieRepository.getMovie(10L)).thenReturn(movie(isAdult = true))
        whenever(movieRepository.getMovie(11L)).thenReturn(movie())
        val locks = access(1).locks(watched(1L, movieId = 10L), watched(2L, movieId = 11L))

        assertThat(locks.isLocked(movie(isAdult = true))).isTrue()
        assertThat(locks.isLocked(movie(isUserProtected = true))).isTrue()
        assertThat(locks.isLocked(movie())).isFalse()
        assertThat(locks.isLocked(Series(id = 20L, name = "Show", providerId = 1L, isAdult = true))).isTrue()
        assertThat(locks.isLocked(Channel(id = 30L, name = "Channel", providerId = 1L, isAdult = true))).isTrue()
        assertThat(locks.isLocked(Channel(id = 31L, name = "Channel", providerId = 1L))).isFalse()
        assertThat(locks.isLocked(watched(1L, movieId = 10L))).isTrue()
        assertThat(locks.isLocked(watched(2L, movieId = 11L))).isFalse()
    }

    @Test
    fun `a watched title in a locked category is locked`() = runTest {
        whenever(movieRepository.getMovie(10L)).thenReturn(movie(categoryId = 6L))

        assertThat(access(1).locks(watched(1L, movieId = 10L)).isLocked(watched(1L, movieId = 10L))).isTrue()
    }

    @Test
    fun `a watched title that cannot be read is locked instead of failing the screen`() = runTest {
        whenever(movieRepository.getMovie(10L)).thenThrow(IllegalStateException("database is full"))
        whenever(movieRepository.getMovie(11L)).thenReturn(movie())
        val locks = access(1).locks(watched(1L, movieId = 10L), watched(2L, movieId = 11L))

        assertThat(locks.isLocked(watched(1L, movieId = 10L))).isTrue()
        assertThat(locks.isLocked(watched(2L, movieId = 11L))).isFalse()
    }

    @Test
    fun `no card is locked when parental control is off`() = runTest {
        whenever(movieRepository.getMovie(10L)).thenReturn(movie(isAdult = true))
        val locks = access(0).locks(watched(1L, movieId = 10L))

        assertThat(locks.isLocked(movie(isAdult = true))).isFalse()
        assertThat(locks.isLocked(watched(1L, movieId = 10L))).isFalse()
    }

    @Test
    fun `cards of an unlocked category open up`() = runTest {
        whenever(movieRepository.getMovie(10L)).thenReturn(movie(categoryId = 6L, isAdult = true))
        parentalControlManager.unlockCategory(1L, 6L)
        val locks = access(1).locks(watched(1L, movieId = 10L))

        assertThat(locks.isLocked(movie(categoryId = 6L, isAdult = true))).isFalse()
        assertThat(locks.isLocked(movie(categoryId = 5L, isAdult = true))).isTrue()
        assertThat(locks.isLocked(watched(1L, movieId = 10L))).isFalse()
    }
}
