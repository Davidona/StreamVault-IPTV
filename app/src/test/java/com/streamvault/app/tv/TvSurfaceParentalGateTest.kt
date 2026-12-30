package com.streamvault.app.tv

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SeriesRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class TvSurfaceParentalGateTest {
    private val preferences: PreferencesRepository = mock()
    private val categories: CategoryRepository = mock()
    private val movies: MovieRepository = mock()
    private val series: SeriesRepository = mock()
    private val channels: com.streamvault.domain.repository.ChannelRepository = mock()
    private val gate = TvSurfaceParentalGate(preferences, categories, channels, movies, series)

    private fun givenProvider(
        level: Int,
        hiddenChannels: Set<Long> = emptySet(),
        categoryRows: List<Category> = emptyList()
    ) {
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(level))
        whenever(preferences.getHiddenChannelIds(PROVIDER)).thenReturn(flowOf(hiddenChannels))
        whenever(preferences.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(categories.getCategories(PROVIDER)).thenReturn(flowOf(categoryRows))
    }

    @Test
    fun channelVisibilityReEmitsWhenASingleChannelLockChanges() = runTest {
        givenProvider(level = 1)
        val protectedIds = kotlinx.coroutines.flow.MutableStateFlow(emptySet<Long>())
        whenever(channels.observeProtectedChannelIds(PROVIDER)).thenReturn(protectedIds)

        val seen = mutableListOf<TvSurfaceParentalGate.ChannelVisibility>()
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch {
            gate.channelVisibility(PROVIDER).toList(seen)
        }
        protectedIds.value = setOf(7L)
        protectedIds.value = setOf(7L) // identical set: no extra emission
        job.cancel()

        assertThat(seen.map { it.protectedChannelIds }).containsExactly(emptySet<Long>(), setOf(7L)).inOrder()
    }

    @Test
    fun lockedAndHiddenChannelsAreNotPublishedWhileProtectionIsOn() = runTest {
        givenProvider(level = 1, hiddenChannels = setOf(3L))
        val open = Channel(id = 1L, name = "News", providerId = PROVIDER)
        val locked = Channel(id = 2L, name = "Adult", providerId = PROVIDER, isUserProtected = true)
        val hidden = Channel(id = 3L, name = "Hidden", providerId = PROVIDER)

        assertThat(gate.filterChannels(PROVIDER, listOf(open, locked, hidden))).containsExactly(open)
    }

    @Test
    fun protectionOffStillKeepsHiddenAndAdultChannelsUnpublished() = runTest {
        givenProvider(level = 0, hiddenChannels = setOf(3L))
        val locked = Channel(id = 1L, name = "Locked", providerId = PROVIDER, isUserProtected = true)
        val adult = Channel(id = 2L, name = "Adult", providerId = PROVIDER, isAdult = true)
        val hidden = Channel(id = 3L, name = "Hidden", providerId = PROVIDER)

        assertThat(gate.filterChannels(PROVIDER, listOf(locked, adult, hidden))).containsExactly(locked)
    }

    @Test
    fun historyOfAMovieInALockedCategoryIsDropped() = runTest {
        givenProvider(
            level = 0,
            categoryRows = listOf(
                Category(id = 10L, name = "Kids", type = ContentType.MOVIE),
                Category(id = 11L, name = "Locked", type = ContentType.MOVIE, isUserProtected = true)
            )
        )
        whenever(movies.getMovie(1L)).thenReturn(Movie(id = 1L, name = "Open", providerId = PROVIDER, categoryId = 10L))
        whenever(movies.getMovie(2L)).thenReturn(Movie(id = 2L, name = "Locked", providerId = PROVIDER, categoryId = 11L))

        val allowed = gate.filterHistory(PROVIDER, listOf(movieHistory(1L), movieHistory(2L), movieHistory(3L)))

        assertThat(allowed.map { it.contentId }).containsExactly(1L)
    }

    private fun movieHistory(id: Long) = PlaybackHistory(
        contentId = id,
        contentType = ContentType.MOVIE,
        providerId = PROVIDER,
        title = "Movie $id",
        streamUrl = "https://example.com/$id.mp4",
        resumePositionMs = 1_000L,
        totalDurationMs = 10_000L
    )

    private companion object {
        const val PROVIDER = 5L
    }
}
