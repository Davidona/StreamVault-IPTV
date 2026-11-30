package com.streamvault.data.util

import java.util.Locale

/**
 * Builds a Room FTS MATCH query string from a raw user search term.
 *
 * Each whitespace-separated token is stripped of non-word characters and
 * turned into a prefix token (`token*`), joined with whitespace.
 * Tokens shorter than 2 characters are ignored.
 *
 * Do not decompose or strip accents here. The FTS index holds titles as the provider sent them,
 * and its `unicode61` tokenizer folds the query the same way it folds those titles. Decomposing
 * only the query (see `SearchTextNormalizer`) stops letters such as أ, й or 한 from matching.
 *
 * Example: "star wars" → "star* wars*"
 */
internal fun String.toFtsPrefixQuery(): String? {
    val tokens = trim()
        .lowercase(Locale.ROOT)
        .split(Regex("\\s+"))
        .map { token -> token.replace(Regex("[^\\p{L}\\p{M}\\p{N}_]"), "") }
        .filter { it.length >= 2 }

    if (tokens.isEmpty()) return null

    return tokens.joinToString(" ") { "$it*" }
}
