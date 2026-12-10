package com.streamvault.feature.catalog.presentation.series

import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.SeriesRepository
import kotlinx.coroutines.delay

/**
 * The hero's view of a series: the full local row, plus one provider details call (saved by the repository) when the
 * plot or backdrop is missing and the hero title stays put. That call also loads every episode, so it runs for the
 * single hero title only, never per focused card.
 *
 * [resolve] is cancelled by its caller when the hero title changes, so a title replaced right away costs no provider
 * traffic.
 */
internal class HeroSeriesResolver(
    private val seriesRepository: SeriesRepository,
    private val dwellMs: Long = DEFAULT_DWELL_MS
) {
    // Titles whose details request succeeded this session, so a title the provider has no artwork for is not asked again.
    private val attempted = mutableSetOf<Long>()

    suspend fun resolve(series: Series): Series {
        val local = seriesRepository.getSeriesById(series.id) ?: return series
        val complete = !local.plot.isNullOrBlank() && !local.backdropUrl.isNullOrBlank()
        if (complete || local.providerId <= 0L) return local
        delay(dwellMs)
        if (series.id in attempted) return local
        val result = seriesRepository.getSeriesDetails(local.providerId, series.id)
        // Only a successful call is remembered: a network failure must be retried on the next visit.
        if (result.isSuccess) attempted.add(series.id)
        return result.getOrNull() ?: local
    }

    companion object {
        const val DEFAULT_DWELL_MS = 750L
    }
}
