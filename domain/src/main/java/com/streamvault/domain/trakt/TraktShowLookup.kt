package com.streamvault.domain.trakt

import com.streamvault.domain.util.withoutTrailingProviderTags

/**
 * Finds the TMDb id of a show that the provider catalog did not tag with one, so the Trakt actions
 * (watchlist, rating, lists) still work. Returns null when there is no single confident match, and
 * throws when the search could not be completed. A title that Trakt does not know as it is, is
 * searched again without the provider's language and quality tags.
 */
interface TraktShowLookup {
    /** Prefers [imdbId] (exact); falls back to an exact normalised title match, checked against [year]. */
    suspend fun findShowTmdbId(imdbId: String?, title: String, year: Int?): Long?

    /**
     * The strict lookup behind automatic tracking: exact title and [year], and only one such show.
     * Null means there is no such single show. Throws when the search could not be completed, so
     * the caller can try again later instead of treating it as "no match".
     */
    suspend fun findShowForTracking(title: String, year: Int): Long?
}

data class TraktShowSearchTerm(val title: String, val year: Int?)

/**
 * Takes a trailing "(YYYY)" off a provider title, also when tags such as "4K" follow it; it supplies
 * the year when [releaseYear] is unknown.
 */
fun traktShowSearchTerm(title: String, releaseYear: Int?): TraktShowSearchTerm {
    val (dated, suffix) = sequenceOf(title, withoutTrailingProviderTags(title, dropCountry = true))
        .firstNotNullOfOrNull { name -> TITLE_YEAR_SUFFIX.find(name)?.let { name to it } }
        ?: return TraktShowSearchTerm(title, releaseYear)
    val stripped = dated.substring(0, suffix.range.first).trim()
    if (stripped.isEmpty()) return TraktShowSearchTerm(title, releaseYear)
    return TraktShowSearchTerm(stripped, releaseYear ?: suffix.groupValues[1].toInt())
}

private val TITLE_YEAR_SUFFIX = Regex("""\(((?:19|20)\d{2})\)\s*$""")
