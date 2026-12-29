package com.streamvault.data.util

import com.streamvault.domain.util.SearchIndexText

/**
 * What a guide search looks for in the stored texts, which have no folded column.
 *
 * @property pattern finds everything that contains the search as typed, in any spelling of its letters.
 * @property foldedPattern finds the search without the characters that folding drops or rewrites (harakat, tatweel,
 * "№"), which a letter set cannot express. Null for most searches, so they cost one comparison per text.
 */
internal data class GuideTextPatterns(val pattern: String, val foldedPattern: String?)

/**
 * Marks inside the stored text (harakat, tatweel) are not skipped, and only the first word is also found without its
 * article ("الاهلي" finds "أهلي").
 */
internal fun guideTextPatterns(text: String): GuideTextPatterns {
    if (!text.requiresNormalizedSearch()) return GuideTextPatterns(caseInsensitiveContainsGlob(text), null)
    val folded = SearchIndexText.fold(text)
    val firstWord = SearchIndexText.tokens(folded).firstOrNull()
        ?: return GuideTextPatterns(caseInsensitiveContainsGlob(text), null)
    val articleLength = if (folded.startsWith(firstWord)) firstWord.length - SearchIndexText.queryTokens(firstWord).first().length else 0
    val foldsLetterByLetter = text.length == folded.length &&
        text.indices.all { SearchIndexText.fold(text[it].toString()).ifEmpty { text[it].toString() } == folded[it].toString() }
    return if (foldsLetterByLetter) {
        GuideTextPatterns(caseInsensitiveContainsGlob(text.drop(articleLength)), null)
    } else {
        GuideTextPatterns(caseInsensitiveContainsGlob(text), caseInsensitiveContainsGlob(folded.drop(articleLength)))
    }
}

/**
 * A GLOB pattern that finds [text] anywhere in a column, ignoring letter case and accents in any script.
 * SQLite's LOWER and LIKE fold ASCII letters only, so each letter lists its own spellings.
 */
internal fun caseInsensitiveContainsGlob(text: String): String = buildString {
    // A set is slower than a plain digit, so Latin searches keep the digits they are typed with.
    val variantDigits = text.requiresNormalizedSearch()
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
        val folded = SearchIndexText.fold(String(Character.toChars(codePoint)))
        val accented = folded.takeIf { (variantDigits || codePoint !in ASCII_DIGITS) && it.isNotEmpty() && it.codePointCount(0, it.length) == 1 }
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

/** Latin, Greek, Cyrillic and Arabic letters, and digits, by what [SearchIndexText] folds them to, as GLOB set content. */
internal val letterSpellings: Map<Int, String> by lazy {
    listOf(ASCII_DIGITS, 0x660..0x669, 0x6F0..0x6F9, 0x41..0x5A, 0x61..0x7A, 0xC0..0x17F, 0x370..0x3FF, 0x400..0x45F, 0x620..0x6D3)
        .flatten()
        .filter(Character::isLetterOrDigit)
        .groupBy { SearchIndexText.fold(String(Character.toChars(it))) }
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

internal val ASCII_DIGITS = 0x30..0x39
private const val GREEK_CAPITAL_SIGMA = 0x3A3
private const val GREEK_SMALL_SIGMA = 0x3C3
private const val GREEK_FINAL_SIGMA = 0x3C2
