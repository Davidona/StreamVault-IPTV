package com.streamvault.data.epg

import com.streamvault.domain.util.SearchTextNormalizer

/** Where a programme matched. A title says what is on, so it ranks above a mention in the description. */
internal enum class GuideTextMatch { TITLE, DETAILS }

/**
 * The words of a guide search. A programme matches when every word starts a word of its title, subtitle or
 * description, in any order ("arsenal chelsea" finds "Chelsea v Arsenal"), ignoring case and accents.
 *
 * SQLite only narrows the rows down, with the patterns of [filters]; [match] then applies the exact rule to the
 * few rows that are left.
 */
internal class GuideSearchTerms private constructor(private val words: List<String>) {

    val filters: List<WordFilter> = words.map { word ->
        WordFilter(like = word.takeIf(::isAscii)?.let { "%$it%" }, glob = globPattern(word))
    }

    /**
     * Patterns that find a word anywhere in a text.
     *
     * @property like for plain ASCII text, where LIKE already ignores case and is by far the fastest test. Null when
     * the word itself is not ASCII and so cannot be in such a text.
     * @property glob for any other text: a letter becomes the set of its spellings ("e" -> `[Eeè-ë...]`), which
     * covers accents and non-Latin case without calling a function on every row.
     */
    class WordFilter(val like: String?, val glob: String)

    fun match(title: String, subtitle: String?, description: String): GuideTextMatch? {
        val normalizedTitle = SearchTextNormalizer.normalize(title)
        val missing = words.filterNot(normalizedTitle::hasWordStartingWith)
        if (missing.isEmpty()) return GuideTextMatch.TITLE
        val details = SearchTextNormalizer.normalize(subtitle.orEmpty() + "\n" + description)
        return GuideTextMatch.DETAILS.takeIf { missing.all(details::hasWordStartingWith) }
    }

    companion object {
        private const val MAX_WORDS = 6
        private val SEPARATORS = Regex("[^\\p{L}\\p{M}\\p{N}]+")

        fun parse(query: String): GuideSearchTerms? =
            SearchTextNormalizer.normalize(query)
                .split(SEPARATORS)
                .filter(String::isNotEmpty)
                .distinct()
                // The longest words are the rarest, so they are tested first and kept when a query has too many.
                .sortedByDescending(String::length)
                .take(MAX_WORDS)
                .takeIf { it.isNotEmpty() }
                ?.let(::GuideSearchTerms)

        /** Latin, Greek, Cyrillic and Arabic letters by the letter [SearchTextNormalizer] folds them to. */
        private val spellings: Map<Int, String> by lazy {
            listOf(0x41..0x5A, 0x61..0x7A, 0xC0..0x17F, 0x370..0x3FF, 0x400..0x45F, 0x620..0x6D3)
                .flatten()
                .filter(Character::isLetter)
                .groupBy { SearchTextNormalizer.normalize(String(Character.toChars(it))) }
                .filterKeys { it.codePointCount(0, it.length) == 1 }
                .entries
                .associate { (folded, letters) ->
                    folded.codePointAt(0) to letters.asGlobSet()
                }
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

        private fun isAscii(word: String): Boolean = word.all { it.code < 0x80 }

        // Words hold only letters, marks and digits, so no GLOB metacharacter can come from the query.
        private fun globPattern(word: String): String = buildString {
            append('*')
            word.codePoints().forEach { codePoint ->
                val letters = spellings[codePoint]
                if (letters != null && letters.length > 1) {
                    append('[').append(letters).append(']')
                } else {
                    appendCodePoint(codePoint)
                }
            }
            append('*')
        }
    }
}

private fun String.hasWordStartingWith(word: String): Boolean {
    val anywhere = word.codePoints().anyMatch(::isWrittenWithoutSpaces)
    var index = indexOf(word)
    while (index >= 0) {
        if (anywhere || index == 0 || !isWordCharacter(codePointBefore(index))) return true
        index = indexOf(word, index + 1)
    }
    return false
}

private fun isWordCharacter(codePoint: Int): Boolean =
    Character.isLetterOrDigit(codePoint) || Character.getType(codePoint) == Character.NON_SPACING_MARK.toInt()

private fun isWrittenWithoutSpaces(codePoint: Int): Boolean = when (Character.UnicodeScript.of(codePoint)) {
    Character.UnicodeScript.HAN,
    Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA,
    Character.UnicodeScript.HANGUL,
    Character.UnicodeScript.THAI,
    Character.UnicodeScript.LAO,
    Character.UnicodeScript.KHMER,
    Character.UnicodeScript.MYANMAR -> true
    else -> false
}
