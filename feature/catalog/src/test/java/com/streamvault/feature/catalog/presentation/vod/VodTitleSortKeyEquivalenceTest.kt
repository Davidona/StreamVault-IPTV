package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import java.text.Collator
import java.util.Locale
import org.junit.Test

class VodTitleSortKeyEquivalenceTest {
    private val titles = listOf(
        "10 Things I Hate", "2 Guns", "Alien", "1 Day", "01 Day", "001 Day", "Élite", "Elite", "elite", "ELITE",
        "Ángel", "angel", "Zorro", "zorro", "Über", "Uber", "Ñandú", "Nandu", "Oscar", "Øresund", "",
        "  Leading Space", "Spider-Man", "Spider Man", "Spiderman", "Spider-Man 2", "Spider-Man 10",
        "(500) Days of Summer", "500 Days", "!Bang", "#1 Fan", "A", "a", "A1", "A10", "A2", "A2B", "A02B",
        "Movie 99999999999999999999", "Movie 100000000000000000000", "Movie 9", "Movie 09", "Movie",
        "The Matrix", "Matrix Reloaded", "Matrix 2", "Fast & Furious 7", "Fast and Furious 10", "9", "٣ Arabic", "日本語", "Ωmega",
    )

    private fun legacyCompare(left: String, right: String, collator: Collator): Int {
        val l = legacyChunks(left)
        val r = legacyChunks(right)
        for (i in 0 until minOf(l.size, r.size)) {
            val a = l[i]
            val b = r[i]
            val result = if (a.first().isDigit() && b.first().isDigit()) {
                val ta = a.trimStart('0')
                val tb = b.trimStart('0')
                when {
                    ta.length != tb.length -> ta.length.compareTo(tb.length)
                    ta.compareTo(tb) != 0 -> ta.compareTo(tb)
                    else -> a.length.compareTo(b.length)
                }
            } else {
                collator.compare(a, b)
            }
            if (result != 0) return result
        }
        val size = l.size.compareTo(r.size)
        return if (size != 0) size else collator.compare(left, right)
    }

    private fun legacyChunks(value: String): List<String> {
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

    @Test
    fun `precomputed keys give the same order as the legacy comparator`() {
        for (locale in listOf(Locale.ENGLISH, Locale.FRENCH, Locale.forLanguageTag("es"), Locale.forLanguageTag("sv"))) {
            val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
            val expected = titles.sortedWith { a, b -> legacyCompare(a, b, collator) }
            assertThat(titles.sortedByVodTitle(locale) { it }).containsExactlyElementsIn(expected).inOrder()
            assertThat(titles.reversed().sortedByVodTitle(locale) { it })
                .containsExactlyElementsIn(titles.reversed().sortedWith { a, b -> legacyCompare(a, b, collator) })
                .inOrder()
            assertThat(titles.sortedWith(vodTitleComparator(locale))).containsExactlyElementsIn(expected).inOrder()
        }
    }
}
