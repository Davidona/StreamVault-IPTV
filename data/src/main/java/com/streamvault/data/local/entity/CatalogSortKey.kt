package com.streamvault.data.local.entity

import com.streamvault.domain.util.SearchTextNormalizer

/**
 * Normalized A-Z sort key stored in `movies.sort_name` / `series.sort_name` (and the matching
 * import stage tables): lowercased with diacritics folded, so "avatar" < "Élite" < "Zorro" instead of the
 * SQLite BINARY collation order (all capitals, then all lowercase, then accented letters last).
 * Non-Latin scripts are kept intact. Always sort on `sort_name, name, id`.
 */
fun catalogSortKey(name: String): String = SearchTextNormalizer.normalize(name).trim()
