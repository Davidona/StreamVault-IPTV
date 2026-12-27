package com.streamvault.domain.util

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A name for repeated matching. It is folded at most once, and only for a query that needs it: folding is slow. */
class SearchableText(internal val raw: String) {
    internal val isAscii = raw.isAscii()
    internal val hasArabic = !isAscii && raw.hasArabic()
    private var foldedOnce: String? = null

    /** Two threads may both fold the name, with the same result. */
    internal fun folded(): String = foldedOnce ?: SearchIndexText.fold(raw).also { foldedOnce = it }
}

/**
 * The "contains" rule of the in-app search boxes, blind to spelling variants. A text matches when it contains the
 * query as typed (ignoring case), or contains it once both are folded with [SearchIndexText.fold], or once Arabic words
 * are reduced to the bare forms of the search index as well. Word order counts, so "sky news" does not find "News Sky".
 *
 * A query that folds to nothing (only harakat or tatweel) is matched as typed. Callers decide what a blank query means.
 * Use one matcher per search: it is not safe to share between threads.
 */
class SearchTextMatcher(private val query: String) {
    private val queryIsAscii = query.isAscii()
    private val folded = if (queryIsAscii) query else SearchIndexText.fold(query)
    private val foldedIsAscii = folded.isAscii()
    private val foldedHasArabic = folded.hasArabic()
    private val bareWords = if (foldedHasArabic) SearchIndexText.queryTokens(folded) else emptyList()

    fun matches(text: String?): Boolean = text != null && matches(SearchableText(text))

    fun matches(text: SearchableText): Boolean {
        if (text.raw.contains(query, ignoreCase = true)) return true
        return when {
            folded.isEmpty() -> false
            text.isAscii -> !queryIsAscii && foldedIsAscii && text.raw.contains(folded, ignoreCase = true)
            foldedHasArabic && !text.hasArabic -> false
            text.folded().contains(folded, ignoreCase = true) -> true
            else -> bareWords.isNotEmpty() && matchesBareWords(text.folded())
        }
    }

    /**
     * Words lose their article and attached letters only at the front, so each bare query word must be in the folded
     * text already. Only a phrase needs the costly reduction, and only for the words it may cover.
     */
    private fun matchesBareWords(foldedText: String): Boolean {
        if (!bareWords.all { it in foldedText }) return false
        if (bareWords.size == 1) return true
        val phrase = bareWords.joinToString(" ")
        return SearchIndexText.tokens(foldedText).windowed(bareWords.size).any { words ->
            words.indices.all { bareWords[it] in words[it] } && phrase in words.joinToString(" ", transform = ::bareWord)
        }
    }

    /** Names of one list share most of their words. */
    private val bareForms = HashMap<String, String>()

    private fun bareWord(word: String): String =
        if (word in bareWords) word else bareForms.getOrPut(word) { shortestForm(word) }

    /** The shortest form the index knows for a word: the one without the article and attached letters. */
    private fun shortestForm(word: String): String = SearchIndexText.tokens(SearchIndexText.indexKey(word)).minBy(String::length)
}

/**
 * [items] with the text each can be found by, read and folded once per list. The first search of a long list is too
 * slow for the main thread, so call [filter] off it.
 */
class SearchableList<T> private constructor(private val names: (T) -> List<String?>, val items: List<T>) {
    constructor(items: List<T>, vararg texts: (T) -> String?) : this({ item -> texts.map { it(item) } }, items)

    private val searchable: List<List<SearchableText>> by lazy {
        items.map { item -> names(item).mapNotNull { it?.let(::SearchableText) } }
    }

    /** Stops soon after its coroutine is cancelled, so fast typing does not leave searches running side by side. */
    suspend fun filter(query: String): List<T> {
        val context = currentCoroutineContext()
        val matcher = SearchTextMatcher(query)
        return items.filterIndexed { index, _ ->
            if (index % ITEMS_PER_CANCELLATION_CHECK == 0) context.ensureActive()
            searchable[index].any(matcher::matches)
        }
    }

    companion object {
        private const val ITEMS_PER_CANCELLATION_CHECK = 200

        /** For items with several names each. A search has to match one of them, not words from two. */
        fun <T> ofNames(items: List<T>, names: (T) -> List<String?>): SearchableList<T> = SearchableList(names, items)
    }
}

private fun String.hasArabic(): Boolean = any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }

private fun String.isAscii(): Boolean = all { it.code < 0x80 }
