package com.streamvault.domain.model

/** Titles to tick on posters. Ids of finished movies, and of series whose known episodes are all finished. */
data class WatchedTitles(
    val movieIds: Set<Long> = emptySet(),
    val seriesIds: Set<Long> = emptySet()
) {
    /** One watched version makes the movie watched. */
    operator fun contains(movie: Movie): Boolean =
        movie.id in movieIds || movie.variants.any { it.rawMovieId in movieIds }

    /** One version watched to the end makes the series watched. */
    operator fun contains(series: Series): Boolean =
        series.id in seriesIds || series.variants.any { it.rawSeriesId in seriesIds }
}
