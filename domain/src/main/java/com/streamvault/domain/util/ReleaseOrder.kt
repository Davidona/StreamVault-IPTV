package com.streamvault.domain.util

/**
 * "Sort by release date" for lists sorted in memory, the same order the database queries use: newest
 * release date first, then titles with only a year, then undated ones. [addedAt] only breaks ties, as
 * a timestamp is not comparable with a date.
 */
fun <T> releaseOrder(
    releaseDate: (T) -> String?,
    year: (T) -> String?,
    addedAt: (T) -> Long
): Comparator<T> =
    compareByDescending<T> { releaseDate(it).orEmpty() }
        .thenByDescending { year(it).orEmpty() }
        .thenByDescending { addedAt(it) }
