package com.streamvault.feature.catalog.presentation.series

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.SeriesRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class HeroSeriesResolverTest {
    private val dwellMs = 750L
    private val repository = mock<SeriesRepository>()
    private val resolver = HeroSeriesResolver(repository, dwellMs)

    private fun series(plot: String? = null, providerId: Long = 7L, backdropUrl: String? = null) =
        Series(id = 1L, name = "Title", plot = plot, providerId = providerId, backdropUrl = backdropUrl)

    @Test
    fun localRowWithAPlotAndBackdropIsReturnedWithoutAProviderCall() = runTest {
        val local = series(plot = "Saved plot", backdropUrl = "https://img/b.jpg")
        whenever(repository.getSeriesById(1L)).thenReturn(local)

        assertThat(resolver.resolve(series())).isEqualTo(local)

        verify(repository, never()).getSeriesDetails(7L, 1L, null)
    }

    @Test
    fun missingBackdropIsFetchedEvenWhenThePlotIsSaved() = runTest {
        val enriched = series(plot = "Saved plot", backdropUrl = "https://img/b.jpg")
        whenever(repository.getSeriesById(1L)).thenReturn(series(plot = "Saved plot"))
        whenever(repository.getSeriesDetails(7L, 1L, null)).thenReturn(Result.Success(enriched))

        assertThat(resolver.resolve(series()).backdropUrl).isEqualTo("https://img/b.jpg")
    }

    @Test
    fun missingLocalRowReturnsTheListItemUntouched() = runTest {
        val listItem = series()
        whenever(repository.getSeriesById(1L)).thenReturn(null)

        assertThat(resolver.resolve(listItem)).isEqualTo(listItem)

        verify(repository, never()).getSeriesDetails(7L, 1L, null)
    }

    @Test
    fun missingPlotIsFetchedOnceFocusHasRested() = runTest {
        val enriched = series(plot = "From the provider")
        whenever(repository.getSeriesById(1L)).thenReturn(series())
        whenever(repository.getSeriesDetails(7L, 1L, null)).thenReturn(Result.Success(enriched))

        assertThat(resolver.resolve(series())).isEqualTo(enriched)
        verify(repository, times(1)).getSeriesDetails(7L, 1L, null)
    }

    @Test
    fun cancelledDuringTheWaitNeverReachesTheProviderAndIsNotRemembered() = runTest {
        whenever(repository.getSeriesById(1L)).thenReturn(series())
        whenever(repository.getSeriesDetails(7L, 1L, null)).thenReturn(Result.Success(series(plot = "Later")))

        val job = launch { resolver.resolve(series()) }
        runCurrent()
        advanceTimeBy(dwellMs - 1)
        job.cancel()
        runCurrent()
        verify(repository, never()).getSeriesDetails(7L, 1L, null)

        // Focus returns later: the title still gets its one request.
        assertThat(resolver.resolve(series()).plot).isEqualTo("Later")
        verify(repository, times(1)).getSeriesDetails(7L, 1L, null)
    }

    @Test
    fun aTitleIsAskedOnlyOncePerSessionEvenWhenTheProviderHasNoPlot() = runTest {
        val local = series()
        whenever(repository.getSeriesById(1L)).thenReturn(local)
        whenever(repository.getSeriesDetails(7L, 1L, null)).thenReturn(Result.Success(local))

        resolver.resolve(series())
        resolver.resolve(series())

        verify(repository, times(1)).getSeriesDetails(7L, 1L, null)
    }

    @Test
    fun providerErrorFallsBackToTheLocalRow() = runTest {
        val local = series()
        whenever(repository.getSeriesById(1L)).thenReturn(local)
        whenever(repository.getSeriesDetails(7L, 1L, null)).thenReturn(Result.Error("offline"))

        assertThat(resolver.resolve(series())).isEqualTo(local)
    }

    @Test
    fun rowWithoutAProviderIsNeverSentToTheProvider() = runTest {
        val local = series(providerId = 0L)
        whenever(repository.getSeriesById(1L)).thenReturn(local)

        assertThat(resolver.resolve(series())).isEqualTo(local)

        verify(repository, never()).getSeriesDetails(0L, 1L, null)
    }

    @Test
    fun aFailedProviderCallIsRetriedOnTheNextResolve() = runTest {
        val local = series()
        whenever(repository.getSeriesById(1L)).thenReturn(local)
        whenever(repository.getSeriesDetails(7L, 1L, null)).thenReturn(Result.Error("offline"))
        assertThat(resolver.resolve(series())).isEqualTo(local)

        val enriched = series(plot = "Recovered")
        whenever(repository.getSeriesDetails(7L, 1L, null)).thenReturn(Result.Success(enriched))

        assertThat(resolver.resolve(series())).isEqualTo(enriched)
        verify(repository, times(2)).getSeriesDetails(7L, 1L, null)
    }
}
