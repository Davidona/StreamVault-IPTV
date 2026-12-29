package com.streamvault.domain.util

/** Text stored in the search index and the matching query tokens. Both sides use the same folding. */
object SearchIndexText {
    private const val STEM_SEPARATOR = '|'
    private const val MIN_STEM_LENGTH = 3
    private const val ALEF = '\u0627'
    private const val WAW = '\u0648'
    private const val LAM = "\u0644"
    private const val ARTICLE = "\u0627\u0644"
    private const val LI_ARTICLE = "\u0644\u0644"

    /** wa, li, bi, fa, ka: written as part of the next word. */
    private const val ATTACHED_LETTERS = "\u0648\u0644\u0628\u0641\u0643"

    /** The article alone or after the attached letters it can follow. No entry starts another. */
    private val ARTICLE_PREFIXES =
        listOf("", "\u0648", "\u0641", "\u0628", "\u0643", "\u0648\u0628", "\u0641\u0628", "\u0648\u0643", "\u0641\u0643")
            .map { it + ARTICLE } + LI_ARTICLE + "\u0648$LI_ARTICLE" + "\u0641$LI_ARTICLE"
    private val SEPARATORS = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    fun fold(value: String): String {
        val normalized = SearchTextNormalizer.normalize(value)
        if (normalized.all { it.code < 0x80 }) return normalized.trim()
        val out = StringBuilder(normalized.length)
        normalized.codePoints().forEach { cp ->
            when {
                Character.getType(cp) == Character.FORMAT.toInt() -> Unit
                Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER.toInt() -> out.append(Character.digit(cp, 10))
                cp == 0x06A9 -> out.append('\u0643')
                cp == 0x06CC -> out.append('\u064A')
                else -> out.appendCodePoint(cp)
            }
        }
        return out.toString().trim()
    }

    fun tokens(value: String): List<String> = fold(value).split(SEPARATORS).filter { it.isNotEmpty() }

    /** True when every query word starts a word of [name] in the index, the same rule the index search applies. */
    fun matches(name: String, query: String): Boolean {
        val wanted = queryTokens(query).ifEmpty { return false }
        val words = indexKey(name).split(SEPARATORS)
        return wanted.all { token -> words.any { it.startsWith(token) } }
    }

    /**
     * Folded name, then the other forms its Arabic words are searched by: "بالعربي|عربي|العربي".
     * Stored in the database: a change here needs a new fill of the index on every device.
     */
    fun indexKey(name: String): String {
        val folded = fold(name)
        val forms = folded.split(SEPARATORS).flatMap(::attachedForms).distinct()
        return if (forms.isEmpty()) folded else forms.joinToString(STEM_SEPARATOR.toString(), folded + STEM_SEPARATOR)
    }

    /**
     * The word inside an Arabic [word] that starts with the article, attached letters (wa, fa, bi, ka, li) or both.
     * It is given without and with the article, because [queryTokens] keeps the article of a short or half-typed word.
     */
    private fun attachedForms(word: String): List<String> {
        if (word.isEmpty() || word[0] !in ATTACHED_LETTERS && word[0] != ALEF) return emptyList()
        val prefix = ARTICLE_PREFIXES.firstOrNull(word::startsWith)
        val stem = prefix?.let(word::removePrefix).orEmpty()
        return buildList {
            if (stem.length >= MIN_STEM_LENGTH) {
                add(stem)
                if (prefix != ARTICLE) add(ARTICLE + stem)
            }
            // li + article drops the alef, and one lam of a word that itself starts with lam ("للعبة" is li + "اللعبة"),
            // so a stem of two letters can be the rest of a longer word ("لليل").
            if (prefix != null && prefix.endsWith(LI_ARTICLE) && stem.length >= MIN_STEM_LENGTH - 1) {
                add(ARTICLE + stem)
                add(LAM + stem)
                add(ARTICLE + LAM + stem)
            }
            // One attached letter before a word that starts with alef: "لأحمد".
            if (word.length > MIN_STEM_LENGTH + 1 && word[0] != ALEF && word[1] == ALEF) add(word.drop(1))
            // Before other letters only wa ("توم وجيري") is common enough to accept that it may be the first letter of
            // the word itself ("وردة"). These matches rank last. The other letters stay attached ("لبنان").
            if (word.length > MIN_STEM_LENGTH && word[0] == WAW && word[1] != ALEF && stem.length < MIN_STEM_LENGTH) {
                add(word.drop(1))
            }
        }
    }

    /** The article is dropped from a query word when enough is left, so "الأهلي" also finds "أهلي". */
    fun queryTokens(query: String): List<String> =
        tokens(query).map { word -> word.removePrefix(ARTICLE).takeIf { it.length > MIN_STEM_LENGTH } ?: word }
}
