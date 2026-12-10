package com.streamvault.feature.catalog.presentation.movies

import com.streamvault.domain.model.Movie
import com.streamvault.domain.repository.MovieRepository
import kotlinx.coroutines.delay

/**
 * The hero's view of a movie: the full local row, plus one provider details call (saved by the repository) when the
 * plot or backdrop is missing and the hero title stays put. The shelf rows load a slim projection without either.
 *
 * [resolve] is cancelled by its caller when the hero title changes, so a title replaced right away costs no provider
 * traffic.
 */
internal class HeroMovieResolver(
    private val movieRepository: MovieRepository,
    private val dwellMs: Long = DEFAULT_DWELL_MS
) {
    // Titles whose details request succeeded this session, so a title the provider has no plot for is not asked again on every focus.
    private val attempted = mutableSetOf<Long>()

    suspend fun resolve(movie: Movie): Movie {
        val local = movieRepository.getMovie(movie.id) ?: return movie
        val complete = !local.plot.isNullOrBlank() && !local.backdropUrl.isNullOrBlank()
        if (complete || local.providerId <= 0L) return local
        delay(dwellMs)
        if (movie.id in attempted) return local
        val result = movieRepository.getMovieDetails(local.providerId, movie.id)
        // Only a successful call is remembered: a network failure must be retried on the next visit.
        if (result.isSuccess) attempted.add(movie.id)
        return result.getOrNull() ?: local
    }

    companion object {
        const val DEFAULT_DWELL_MS = 750L
    }
}
