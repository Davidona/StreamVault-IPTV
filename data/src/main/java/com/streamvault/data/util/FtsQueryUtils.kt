package com.streamvault.data.util

import com.streamvault.domain.util.SearchIndexText
import java.util.Locale

/** Same separator set as SQLite's `unicode61` tokenizer: anything that is not a letter, mark or number. */
private val FTS_SEPARATOR_REGEX = Regex("[^\\p{L}\\p{M}\\p{N}]+")

/**
 * Builds a Room FTS MATCH query string from a raw user search term.
 *
 * The term is lowercased and split on every character the FTS `unicode61` tokenizer treats as a
 * separator (anything that is not a letter, mark or number, so `-`, `'`, `/`, `.` and `_` all split),
 * and each piece becomes a prefix token (`token*`). Splitting instead of stripping is what makes
 * "Spider-Man" (indexed as `spider` + `man`) match, rather than the never-indexed `spiderman`.
 *
 * Only letters, marks and digits survive, so no FTS operator or syntax character (`"`, `*`, `^`, `:`,
 * `-`, parentheses) can reach MATCH, and lowercasing defuses the upper-case-only `OR`/`AND`/`NOT`/`NEAR`
 * keywords.
 *
 * One-character tokens are kept when the query has several tokens ("Vitamin C", "Plan 9"). A lone
 * one-character query is rejected (too broad for a 100k-row provider), except for a single CJK
 * character, which is a whole word.
 *
 * Do not decompose or strip accents here. The FTS index holds titles as the provider sent them,
 * and its `unicode61` tokenizer folds the query the same way it folds those titles. Decomposing
 * only the query (see `SearchTextNormalizer`) stops letters such as أ, й or 한 from matching.
 *
 * Examples: "star wars" → "star* wars*", "Spider-Man" → "spider* man*", "S.W.A.T." → "s* w* a* t*"
 */
internal fun String.toFtsPrefixQuery(): String? {
    val tokens = lowercase(Locale.ROOT)
        .split(FTS_SEPARATOR_REGEX)
        .filter { it.isNotEmpty() }

    if (tokens.isEmpty()) return null
    if (tokens.size == 1 && tokens[0].codePointCount(0, tokens[0].length) < 2 && !tokens[0].isCjk()) return null

    return tokens.joinToString(" ") { "$it*" }
}

/** A LIKE pattern (with ESCAPE '\') for names that start with this text, taken literally. */
internal fun String.toSqlPrefixLikePattern(): String {
    val escaped = buildString(length) {
        this@toSqlPrefixLikePattern.forEach { char ->
            when (char) {
                '%', '_', '\\' -> append('\\')
            }
            append(char)
        }
    }
    return "$escaped%"
}

/** [toFtsPrefixQuery] for the folded indexes: the same folding as the stored text, and the same length rules. */
internal fun String.toFoldedFtsQuery(): String? {
    val tokens = SearchIndexText.queryTokens(this)
    if (tokens.isEmpty()) return null
    if (tokens.size == 1 && tokens[0].codePointCount(0, tokens[0].length) < 2 && !tokens[0].isCjk()) return null
    return tokens.joinToString(" ") { "$it*" }
}

private fun String.isCjk(): Boolean = isCjkCodePoint(codePointAt(0))

/**
 * True when the text has a Han, Hiragana, Katakana or Hangul character. `unicode61` indexes an unspaced
 * CJK run as one token, so a prefix MATCH cannot find a word in the middle of a title ("演义" inside
 * "三国演义"); callers use this to run the bounded substring fallback when FTS finds nothing.
 */
internal fun String.containsCjk(): Boolean = codePoints().anyMatch(::isCjkCodePoint)

/**
 * True when the query is written in a script whose variants SQLite's `unicode61` index cannot unify but
 * `SearchTextNormalizer` can: Arabic (harakat, alef/hamza forms, ى/ي, ة/ه), Greek (final sigma, tonos) and
 * Cyrillic (ё/е). FTS only matches the exact stored spelling there, so "احمد" would miss "أحمد" rows.
 * Such queries skip FTS and use the normalized keyset scan (no schema migration is needed).
 */
internal fun String.requiresNormalizedSearch(): Boolean = codePoints().anyMatch { codePoint ->
    when (Character.UnicodeScript.of(codePoint)) {
        Character.UnicodeScript.ARABIC,
        Character.UnicodeScript.GREEK,
        Character.UnicodeScript.CYRILLIC,
        Character.UnicodeScript.HEBREW -> true
        else -> false
    }
}

private fun isCjkCodePoint(codePoint: Int): Boolean {
    val script = Character.UnicodeScript.of(codePoint)
    return script == Character.UnicodeScript.HAN ||
        script == Character.UnicodeScript.HIRAGANA ||
        script == Character.UnicodeScript.KATAKANA ||
        script == Character.UnicodeScript.HANGUL
}

/**
 * Candidate cap for the raw FTS match of a query built by [toFtsPrefixQuery]. FTS4 cannot filter by
 * provider, so a lone token shorter than 3 characters ("tv*", "th*") collects most of every provider's
 * catalog. Those queries cap
 * the FTS candidate set before the provider join and ranking; longer queries stay unbounded.
 */
internal fun String.ftsCandidateCap(): Int {
    // Only a single short token is capped: that is the "first letters typed" case that matches most of
    // every catalog. Several tokens ("9-1-1", "vitamin c") are ANDed and already narrow, and capping them
    // in rowid order could drop the active provider's matches entirely.
    val tokens = split(' ').map { it.trimEnd('*') }.filter { it.isNotEmpty() }
    val single = tokens.singleOrNull()
    return if (single != null && single.codePointCount(0, single.length) < 3) {
        com.streamvault.data.local.dao.SearchDao.SHORT_QUERY_FTS_CANDIDATE_CAP
    } else {
        com.streamvault.data.local.dao.SearchDao.UNBOUNDED_FTS_CANDIDATES
    }
}
