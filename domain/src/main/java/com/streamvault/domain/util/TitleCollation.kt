package com.streamvault.domain.util

import java.text.CollationKey
import java.text.Collator
import java.util.Locale

/**
 * Locale-aware, natural-number title ordering shared by channel and category sorts.
 *
 * Sort keys are computed once per sort (one [CollationKey] per text run), so the comparator does
 * no normalization work and a 10k+ list stays O(n log n) in cheap comparisons. A [Collator] is not
 * thread-safe, so each call builds its own instance. Equal titles keep their input order.
 */
fun <T> List<T>.sortedByTitle(
    descending: Boolean = false,
    locale: Locale = Locale.getDefault(),
    title: (T) -> String
): List<T> = sortedByPrimaryThenTitle(null, descending, locale, title)

/**
 * Orders by [primary] first (when given) and breaks ties by title, then by input order.
 * [descending] applies to the title comparison only.
 */
fun <T> List<T>.sortedByPrimaryThenTitle(
    primary: Comparator<T>?,
    descending: Boolean = false,
    locale: Locale = Locale.getDefault(),
    title: (T) -> String
): List<T> {
    if (size < 2) return toList()
    val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
    val keys = map { TitleSortKey.of(title(it), collator) }
    val order = indices.sortedWith { a, b ->
        var result = primary?.compare(this[a], this[b]) ?: 0
        if (result == 0) {
            result = keys[a].compareTo(keys[b])
            if (descending) result = -result
        }
        if (result != 0) result else a.compareTo(b)
    }
    return order.map { this[it] }
}

private class TitleSortKey private constructor(
    private val parts: List<Any>
) : Comparable<TitleSortKey> {

    override fun compareTo(other: TitleSortKey): Int {
        val common = minOf(parts.size, other.parts.size)
        for (i in 0 until common) {
            val a = parts[i]
            val b = other.parts[i]
            val result = when {
                a is CollationKey && b is CollationKey -> a.compareTo(b)
                a is String && b is String -> compareDigits(a, b)
                a is String -> -1 // numbers sort before text
                else -> 1
            }
            if (result != 0) return result
        }
        return parts.size.compareTo(other.parts.size)
    }

    companion object {
        fun of(title: String, collator: Collator): TitleSortKey {
            val parts = ArrayList<Any>(4)
            val text = title.trim()
            var i = 0
            while (i < text.length) {
                val digit = text[i] in '0'..'9'
                var j = i + 1
                while (j < text.length && (text[j] in '0'..'9') == digit) j++
                val run = text.substring(i, j)
                parts += if (digit) run.trimStart('0') else collator.getCollationKey(run)
                i = j
            }
            return TitleSortKey(parts)
        }

        /** Digit runs are pre-stripped of leading zeros: longer means larger, then lexicographic. */
        private fun compareDigits(a: String, b: String): Int =
            if (a.length != b.length) a.length.compareTo(b.length) else a.compareTo(b)
    }
}
