package com.streamvault.data.util

import com.streamvault.domain.util.SearchTextNormalizer

/**
 * A GLOB pattern that finds [text] anywhere in a column, ignoring letter case and accents in any script.
 * SQLite's LOWER and LIKE fold ASCII letters only, so each letter lists its own spellings.
 */
internal fun caseInsensitiveContainsGlob(text: String): String = buildString {
    append('*')
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        index += Character.charCount(codePoint)
        val cases = linkedSetOf(
            codePoint,
            Character.toLowerCase(codePoint),
            Character.toUpperCase(codePoint),
            Character.toTitleCase(codePoint)
        )
        // Greek has a second small sigma for the end of a word.
        if (GREEK_CAPITAL_SIGMA in cases || GREEK_FINAL_SIGMA in cases) {
            cases += listOf(GREEK_CAPITAL_SIGMA, GREEK_SMALL_SIGMA, GREEK_FINAL_SIGMA)
        }
        val folded = SearchTextNormalizer.normalize(String(Character.toChars(codePoint)))
        val accented = folded.takeIf { it.isNotEmpty() && it.codePointCount(0, it.length) == 1 }
            ?.let { letterSpellings[it.codePointAt(0)] }
        val special = codePoint == '*'.code || codePoint == '?'.code || codePoint == '['.code
        if (special || cases.size > 1 || accented != null) {
            append('[')
            cases.forEach { appendCodePoint(it) }
            accented?.let { append(it) }
            append(']')
        } else {
            appendCodePoint(codePoint)
        }
    }
    append('*')
}

/** Latin, Greek, Cyrillic and Arabic letters by the letter [SearchTextNormalizer] folds them to, as GLOB set content. */
internal val letterSpellings: Map<Int, String> by lazy {
    listOf(0x41..0x5A, 0x61..0x7A, 0xC0..0x17F, 0x370..0x3FF, 0x400..0x45F, 0x620..0x6D3)
        .flatten()
        .filter(Character::isLetter)
        .groupBy { SearchTextNormalizer.normalize(String(Character.toChars(it))) }
        .filterKeys { it.codePointCount(0, it.length) == 1 }
        .entries
        .associate { (folded, letters) -> folded.codePointAt(0) to letters.asGlobSet() }
}

/** Neighbours become a range: SQLite reads the whole set again at every character of a text. */
private fun List<Int>.asGlobSet(): String = buildString {
    val letters = this@asGlobSet.sorted()
    var first = 0
    while (first < letters.size) {
        var last = first
        while (last + 1 < letters.size && letters[last + 1] == letters[last] + 1) last++
        appendCodePoint(letters[first])
        if (last > first + 1) append('-')
        if (last > first) appendCodePoint(letters[last])
        first = last + 1
    }
}

private const val GREEK_CAPITAL_SIGMA = 0x3A3
private const val GREEK_SMALL_SIGMA = 0x3C3
private const val GREEK_FINAL_SIGMA = 0x3C2
