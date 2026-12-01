package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test

class VodTitleOrderingEdgeCasesTest {
    private val english = vodTitleComparator(Locale.ENGLISH)

    private fun sort(vararg titles: String): List<String> = titles.toList().sortedWith(english)

    @Test
    fun `leading zeros compare by value and the shorter spelling comes first on a tie`() {
        assertThat(sort("Item 10", "Item 02", "Item 2", "Item 3"))
            .containsExactly("Item 2", "Item 02", "Item 3", "Item 10").inOrder()
    }

    @Test
    fun `digit runs longer than a long still compare by value`() {
        val huge = "99999999999999999999999"
        val bigger = "100000000000000000000000"

        assertThat(sort("Part $bigger", "Part $huge")).containsExactly("Part $huge", "Part $bigger").inOrder()
    }

    @Test
    fun `numbers inside a title compare by value at every position`() {
        assertThat(sort("Season 2 Episode 10", "Season 2 Episode 9", "Season 10 Episode 1"))
            .containsExactly("Season 2 Episode 9", "Season 2 Episode 10", "Season 10 Episode 1").inOrder()
    }

    @Test
    fun `empty title sorts first`() {
        assertThat(sort("Alien", "", "1 Day")).containsExactly("", "1 Day", "Alien").inOrder()
    }

    @Test
    fun `titles starting with digits sort before letters`() {
        assertThat(sort("Alien", "7 Days", "Zorro")).containsExactly("7 Days", "Alien", "Zorro").inOrder()
    }

    @Test
    fun `a title sorts before the same title with a number appended`() {
        assertThat(sort("Alien 3", "Alien", "Alien 2")).containsExactly("Alien", "Alien 2", "Alien 3").inOrder()
    }

    @Test
    fun `case is ignored`() {
        assertThat(sort("beta", "Alpha", "gamma", "Delta"))
            .containsExactly("Alpha", "beta", "Delta", "gamma").inOrder()
    }

    @Test
    fun `titles that differ only by accent or case keep their input order`() {
        val titles = listOf("Éclair", "Eclair", "ECLAIR")

        assertThat(titles.sortedByVodTitle(Locale.FRENCH) { it }).containsExactlyElementsIn(titles).inOrder()
        assertThat(titles.reversed().sortedByVodTitle(Locale.FRENCH) { it })
            .containsExactlyElementsIn(titles.reversed()).inOrder()
    }

    @Test
    fun `ordering follows the locale alphabet`() {
        val titles = listOf("Ärlig", "Zorro", "Alfa")

        assertThat(titles.sortedByVodTitle(Locale.ENGLISH) { it })
            .containsExactly("Alfa", "Ärlig", "Zorro").inOrder()
        assertThat(titles.sortedByVodTitle(Locale.forLanguageTag("sv")) { it })
            .containsExactly("Alfa", "Zorro", "Ärlig").inOrder()
    }

    @Test
    fun `sortedByVodTitle sorts items by their title selector`() {
        data class Item(val id: Int, val title: String)

        val items = listOf(Item(1, "10 Things"), Item(2, "2 Guns"), Item(3, "Alien"))

        assertThat(items.sortedByVodTitle(Locale.ENGLISH) { it.title }.map { it.id })
            .containsExactly(2, 1, 3).inOrder()
    }

    @Test
    fun `comparator is consistent in both directions`() {
        val titles = listOf("2 Guns", "02 Guns", "Alien", "alien", "", "10 Things")

        for (a in titles) {
            for (b in titles) {
                assertThat(Integer.signum(english.compare(a, b))).isEqualTo(-Integer.signum(english.compare(b, a)))
            }
        }
    }
}
