package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.catalogSortKey
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.repository.combined.CombinedVodGroupIndex
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodCopy
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.repository.CombinedM3uRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

private val MATRIX_KEY = catalogSortKey("The Matrix")
private val LOST_KEY = catalogSortKey("Lost")

class VodCopyRepositoryImplTest {
    private val combined: CombinedM3uRepository = mock()
    private val movieDao: MovieDao = mock()
    private val seriesDao: SeriesDao = mock()
    private val preferences: PreferencesRepository = mock()

    private val groupIndex: CombinedVodGroupIndex = mock()

    private val repository = VodCopyRepositoryImpl(combined, movieDao, seriesDao, preferences, groupIndex)

    private fun member(providerId: Long, priority: Int, enabled: Boolean = true) =
        CombinedM3uProfileMember(
            profileId = 1L, providerId = providerId, priority = priority,
            enabled = enabled, providerName = "P$providerId"
        )

    private suspend fun setup(
        vararg members: CombinedM3uProfileMember,
        active: ActiveLiveSource? = ActiveLiveSource.CombinedM3uSource(1L),
        parentalLevel: Int = 0
    ) {
        whenever(combined.getActiveLiveSource()).thenReturn(flowOf(active))
        whenever(combined.getProfile(1L)).thenReturn(CombinedM3uProfile(id = 1L, name = "Combo", members = members.toList()))
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(parentalLevel))
        whenever(preferences.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferences.vodDuplicateHandlingMode).thenReturn(flowOf(VodDuplicateHandlingMode.GROUPED))
        whenever(groupIndex.groupContentIds(any(), any(), any(), any())).thenReturn(emptyList())
        whenever(movieDao.getByProviderTmdbIdsSync(any(), any())).thenReturn(emptyList())
        whenever(movieDao.getByProviderSortNameSync(any(), any())).thenReturn(emptyList())
        whenever(seriesDao.getByProviderTmdbIdsSync(any(), any())).thenReturn(emptyList())
        whenever(seriesDao.getByProviderSortNameSync(any(), any())).thenReturn(emptyList())
    }

    private val source = Movie(id = 10L, name = "The Matrix", providerId = 1L, year = "1999")

    @Test
    fun `not combined returns empty`() = runTest {
        setup(member(1, 0), member(2, 1), active = ActiveLiveSource.ProviderSource(1L))
        assertThat(repository.otherMovieCopies(source)).isEmpty()
    }

    @Test
    fun `no active source returns empty`() = runTest {
        setup(member(1, 0), member(2, 1), active = null)
        assertThat(repository.otherMovieCopies(source)).isEmpty()
    }

    @Test
    fun `provider not a member returns empty`() = runTest {
        setup(member(2, 0), member(3, 1))
        assertThat(repository.otherMovieCopies(source)).isEmpty()
    }

    @Test
    fun `tmdb match on other member`() = runTest {
        setup(member(1, 0), member(2, 1))
        whenever(movieDao.getByProviderTmdbIdsSync(2L, listOf(603L)))
            .thenReturn(listOf(MovieEntity(id = 77L, name = "Matrix, The (HD)", providerId = 2L, tmdbId = 603L)))
        val copies = repository.otherMovieCopies(source.copy(tmdbId = 603L))
        assertThat(copies).containsExactly(VodCopy(2L, "P2", 77L))
    }

    @Test
    fun `title and year match when no tmdb`() = runTest {
        setup(member(1, 0), member(2, 1))
        whenever(movieDao.getByProviderSortNameSync(2L, MATRIX_KEY))
            .thenReturn(listOf(MovieEntity(id = 78L, name = "The Matrix", providerId = 2L, releaseDate = "1999-03-31")))
        assertThat(repository.otherMovieCopies(source)).containsExactly(VodCopy(2L, "P2", 78L))
    }

    @Test
    fun `a copy merged in All under another name is listed`() = runTest {
        setup(member(1, 0), member(2, 1))
        whenever(groupIndex.groupContentIds(1L, ContentType.MOVIE, 10L, true)).thenReturn(listOf(10L, 78L))
        whenever(movieDao.getByIdsSync(listOf(10L, 78L))).thenReturn(
            listOf(source.let { MovieEntity(id = it.id, name = it.name, providerId = 1L) },
                MovieEntity(id = 78L, name = "EN| The Matrix 4K", providerId = 2L))
        )
        assertThat(repository.otherMovieCopies(source)).containsExactly(VodCopy(2L, "P2", 78L))
    }

    @Test
    fun `year mismatch excluded`() = runTest {
        setup(member(1, 0), member(2, 1))
        whenever(movieDao.getByProviderSortNameSync(2L, MATRIX_KEY))
            .thenReturn(listOf(MovieEntity(id = 78L, name = "The Matrix", providerId = 2L, year = "2021")))
        assertThat(repository.otherMovieCopies(source)).isEmpty()
    }

    @Test
    fun `unknown year on candidate still matches by title`() = runTest {
        setup(member(1, 0), member(2, 1))
        whenever(movieDao.getByProviderSortNameSync(2L, MATRIX_KEY))
            .thenReturn(listOf(MovieEntity(id = 78L, name = "The Matrix", providerId = 2L)))
        assertThat(repository.otherMovieCopies(source)).hasSize(1)
    }

    @Test
    fun `disabled member skipped`() = runTest {
        setup(member(1, 0), member(2, 1, enabled = false))
        whenever(movieDao.getByProviderSortNameSync(2L, MATRIX_KEY))
            .thenReturn(listOf(MovieEntity(id = 78L, name = "The Matrix", providerId = 2L, year = "1999")))
        assertThat(repository.otherMovieCopies(source)).isEmpty()
    }

    @Test
    fun `hidden category skipped`() = runTest {
        setup(member(1, 0), member(2, 1))
        whenever(preferences.getHiddenCategoryIds(2L, ContentType.MOVIE)).thenReturn(flowOf(setOf(5L)))
        whenever(movieDao.getByProviderSortNameSync(2L, MATRIX_KEY)).thenReturn(
            listOf(
                MovieEntity(id = 78L, name = "The Matrix", providerId = 2L, categoryId = 5L, year = "1999"),
                MovieEntity(id = 79L, name = "The Matrix", providerId = 2L, categoryId = 6L, year = "1999")
            )
        )
        assertThat(repository.otherMovieCopies(source)).containsExactly(VodCopy(2L, "P2", 79L))
    }

    @Test
    fun `adult candidate skipped when parental level hides it`() = runTest {
        setup(member(1, 0), member(2, 1), parentalLevel = 2)
        whenever(movieDao.getByProviderSortNameSync(2L, MATRIX_KEY)).thenReturn(
            listOf(MovieEntity(id = 78L, name = "The Matrix", providerId = 2L, isAdult = true, year = "1999"))
        )
        assertThat(repository.otherMovieCopies(source)).isEmpty()
    }

    @Test
    fun `one copy per member in priority order`() = runTest {
        // Members listed out of priority order on purpose.
        setup(member(1, 0), member(3, 2), member(2, 1))
        whenever(movieDao.getByProviderSortNameSync(2L, MATRIX_KEY)).thenReturn(
            listOf(
                MovieEntity(id = 78L, name = "The Matrix", providerId = 2L, year = "1999"),
                MovieEntity(id = 79L, name = "The Matrix", providerId = 2L, year = "1999")
            )
        )
        whenever(movieDao.getByProviderSortNameSync(3L, MATRIX_KEY)).thenReturn(
            listOf(MovieEntity(id = 90L, name = "The Matrix", providerId = 3L, year = "1999"))
        )
        assertThat(repository.otherMovieCopies(source))
            .containsExactly(VodCopy(2L, "P2", 78L), VodCopy(3L, "P3", 90L)).inOrder()
    }

    @Test
    fun `series match by tmdb then title and year`() = runTest {
        setup(member(1, 0), member(2, 1), member(3, 2))
        val series = Series(id = 5L, name = "Lost", providerId = 1L, tmdbId = 4607L, releaseDate = "2004-09-22")
        whenever(seriesDao.getByProviderTmdbIdsSync(2L, listOf(4607L)))
            .thenReturn(listOf(SeriesEntity(id = 50L, name = "LOST", providerId = 2L, tmdbId = 4607L)))
        whenever(seriesDao.getByProviderSortNameSync(3L, LOST_KEY)).thenReturn(
            listOf(
                SeriesEntity(id = 60L, name = "Lost", providerId = 3L, releaseDate = "1990-01-01"),
                SeriesEntity(id = 61L, name = "Lost", providerId = 3L, releaseDate = "2004-09-22")
            )
        )
        assertThat(repository.otherSeriesCopies(series))
            .containsExactly(VodCopy(2L, "P2", 50L), VodCopy(3L, "P3", 61L)).inOrder()
    }
}
