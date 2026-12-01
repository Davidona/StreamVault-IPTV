package com.streamvault.feature.catalog.presentation.vod

import java.text.Collator
import java.util.Locale

/**
 * Locale-aware A-Z ordering for titles: accents and case are ignored (Collator PRIMARY
 * strength, so "Élite" sorts with "E"), and runs of digits compare by value, so
 * "2 Guns" comes before "10 Things".
 */
fun vodTitleComparator(locale: Locale = Locale.getDefault()): Comparator<String> {
    val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
    return Comparator { left, right -> compareTitles(left, right, collator) }
}

fun <T> List<T>.sortedByVodTitle(locale: Locale = Locale.getDefault(), title: (T) -> String): List<T> {
    val comparator = vodTitleComparator(locale)
    return sortedWith { left, right -> comparator.compare(title(left), title(right)) }
}

private fun compareTitles(left: String, right: String, collator: Collator): Int {
    val leftChunks = titleChunks(left)
    val rightChunks = titleChunks(right)
    for (index in 0 until minOf(leftChunks.size, rightChunks.size)) {
        val a = leftChunks[index]
        val b = rightChunks[index]
        val aDigits = a.first().isDigit()
        val bDigits = b.first().isDigit()
        val result = if (aDigits && bDigits) {
            compareDigitRuns(a, b)
        } else {
            collator.compare(a, b)
        }
        if (result != 0) return result
    }
    val sizeResult = leftChunks.size.compareTo(rightChunks.size)
    return if (sizeResult != 0) sizeResult else collator.compare(left, right)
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
