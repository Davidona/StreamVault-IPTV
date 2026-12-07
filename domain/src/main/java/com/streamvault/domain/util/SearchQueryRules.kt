package com.streamvault.domain.util

/** Shared rules for whether a typed search query is long enough to run. */
object SearchQueryRules {
    /**
     * A query is searchable when it has at least [minLength] characters, or when it is shorter but
     * contains a Han, Hiragana, Katakana or Hangul character: a single such character is already a
     * whole word, so the usual two-character minimum would make those searches impossible.
     */
    fun isSearchable(query: String, minLength: Int = 2): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return false
        return trimmed.length >= minLength || containsCjk(trimmed)
    }

    fun containsCjk(text: String): Boolean = text.codePoints().anyMatch { codePoint ->
        when (Character.UnicodeScript.of(codePoint)) {
            Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA,
            Character.UnicodeScript.HANGUL -> true
            else -> false
        }
    }
}
