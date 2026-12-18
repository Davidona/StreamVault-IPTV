package com.streamvault.domain.trakt

/**
 * Finds the TMDb id of a show that the provider catalog did not tag with one, so the Trakt actions
 * (watchlist, rating, lists) still work. Returns null when there is no single confident match.
 */
interface TraktShowLookup {
    /** Prefers [imdbId] (exact); falls back to an exact normalised title match, checked against [year]. */
    suspend fun findShowTmdbId(imdbId: String?, title: String, year: Int?): Long?
}
