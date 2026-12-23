package com.streamvault.data.util

/**
 * A GLOB pattern that finds [text] anywhere in a column, in any letter case and any script.
 * SQLite's LOWER and LIKE fold ASCII letters only, so each letter lists its own cases.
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
        val special = codePoint == '*'.code || codePoint == '?'.code || codePoint == '['.code
        if (special || cases.size > 1) {
            append('[')
            cases.forEach { appendCodePoint(it) }
            append(']')
        } else {
            appendCodePoint(codePoint)
        }
    }
    append('*')
}

private const val GREEK_CAPITAL_SIGMA = 0x3A3
private const val GREEK_SMALL_SIGMA = 0x3C3
private const val GREEK_FINAL_SIGMA = 0x3C2
