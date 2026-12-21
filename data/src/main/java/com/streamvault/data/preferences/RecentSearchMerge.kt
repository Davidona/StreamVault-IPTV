package com.streamvault.data.preferences

/** Newest-first [queries] with case-insensitive repeats dropped (first occurrence wins), cut to [limit]. */
internal fun mergeRecentSearchQueries(queries: List<String>, limit: Int): List<String> {
    val seen = HashSet<String>()
    return queries.filter { seen.add(it.trim().lowercase()) }.take(limit)
}
