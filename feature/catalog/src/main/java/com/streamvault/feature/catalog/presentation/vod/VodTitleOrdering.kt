package com.streamvault.feature.catalog.presentation.vod

import java.text.CollationKey
import java.text.Collator
import java.util.Locale

/**
 * Locale-aware A-Z ordering for titles: accents and case are ignored (Collator PRIMARY
 * strength, so "Élite" sorts with "E"), and runs of digits compare by value, so
 * "2 Guns" comes before "10 Things".
 */
fun vodTitleComparator(locale: Locale = Locale.getDefault()): Comparator<String> {
    val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
    return Comparator { left, right ->
        compareSortKeys(titleSortKey(left, collator), titleSortKey(right, collator))
    }
}

fun <T> List<T>.sortedByVodTitle(locale: Locale = Locale.getDefault(), title: (T) -> String): List<T> {
    if (size < 2) return toList()
    // Build each item's sort key once (chunks + CollationKeys) instead of re-chunking and
    // re-collating on every comparison.
    val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
    return map { item -> KeyedItem(item, titleSortKey(title(item), collator)) }
        .sortedWith { left, right -> compareSortKeys(left.key, right.key) }
        .map { it.item }
}

private class KeyedItem<T>(val item: T, val key: TitleSortKey)

private class TitleChunk(val text: String, val isDigits: Boolean, val collationKey: CollationKey)

private class TitleSortKey(val chunks: List<TitleChunk>, val full: CollationKey)

private fun titleSortKey(value: String, collator: Collator): TitleSortKey =
    TitleSortKey(
        chunks = titleChunks(value).map { chunk ->
            TitleChunk(chunk, chunk.first().isDigit(), collator.getCollationKey(chunk))
        },
        full = collator.getCollationKey(value),
    )

private fun compareSortKeys(left: TitleSortKey, right: TitleSortKey): Int {
    val leftChunks = left.chunks
    val rightChunks = right.chunks
    for (index in 0 until minOf(leftChunks.size, rightChunks.size)) {
        val a = leftChunks[index]
        val b = rightChunks[index]
        val result = if (a.isDigits && b.isDigits) {
            compareDigitRuns(a.text, b.text)
        } else {
            a.collationKey.compareTo(b.collationKey)
        }
        if (result != 0) return result
    }
    val sizeResult = leftChunks.size.compareTo(rightChunks.size)
    return if (sizeResult != 0) sizeResult else left.full.compareTo(right.full)
}

private fun compareDigitRuns(a: String, b: String): Int {
    val trimmedA = a.trimStart('0')
    val trimmedB = b.trimStart('0')
    if (trimmedA.length != trimmedB.length) return trimmedA.length.compareTo(trimmedB.length)
    val byValue = trimmedA.compareTo(trimmedB)
    return if (byValue != 0) byValue else a.length.compareTo(b.length)
}

private fun titleChunks(value: String): List<String> {
    if (value.isEmpty()) return emptyList()
    val chunks = mutableListOf<String>()
    var start = 0
    for (index in 1..value.length) {
        if (index == value.length || value[index].isDigit() != value[start].isDigit()) {
            chunks += value.substring(start, index)
            start = index
        }
    }
    return chunks
}
