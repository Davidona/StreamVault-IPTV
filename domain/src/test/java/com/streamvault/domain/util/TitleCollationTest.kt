package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test

class TitleCollationTest {
    private fun sort(vararg titles: String, locale: Locale = Locale.ENGLISH, descending: Boolean = false) =
        titles.toList().sortedByTitle(descending, locale) { it }

    @Test
    fun `natural numbers order numerically`() {
        assertThat(sort("Channel 10", "Channel 2", "Channel 1"))
            .containsExactly("Channel 1", "Channel 2", "Channel 10").inOrder()
    }

    @Test
    fun `accented first letter sorts with its base letter in French and Spanish`() {
        for (locale in listOf(Locale.FRENCH, Locale("es"))) {
            assertThat(sort("Zeta", "Éxito", "Alpha", "Fox", locale = locale))
                .containsExactly("Alpha", "Éxito", "Fox", "Zeta").inOrder()
        }
    }

    @Test
    fun `Turkish c-cedilla sorts after c and before d`() {
        assertThat(sort("Zeta", "Çocuk", "Dizi", "Cem", locale = Locale("tr", "TR")))
            .containsExactly("Cem", "Çocuk", "Dizi", "Zeta").inOrder()
    }

    @Test
    fun `case is ignored and equal titles keep input order`() {
        val items = listOf("bbc" to 1, "BBC" to 2, "Bbc" to 3, "abc" to 4)
        assertThat(items.sortedByTitle(locale = Locale.ENGLISH) { it.first }.map { it.second })
            .containsExactly(4, 1, 2, 3).inOrder()
        assertThat(items.sortedByTitle(descending = true, locale = Locale.ENGLISH) { it.first }.map { it.second })
            .containsExactly(1, 2, 3, 4).inOrder()
    }

    @Test
    fun `leading zeros compare equal numerically and large numbers do not overflow`() {
        assertThat(sort("Ch 007", "Ch 8", "Ch 99999999999999999999999", "Ch 9"))
            .containsExactly("Ch 007", "Ch 8", "Ch 9", "Ch 99999999999999999999999").inOrder()
    }

    @Test
    fun `descending reverses title order`() {
        assertThat(sort("Channel 2", "Channel 10", descending = true))
            .containsExactly("Channel 10", "Channel 2").inOrder()
    }
}

class TitleCollationSitesTest {
    @Test
    fun `channel and category title sorts use natural order`() {
        val channels = listOf("Channel 10", "Channel 2").mapIndexed { i, n ->
            com.streamvault.domain.model.Channel(id = i + 1L, name = n, providerId = 1L)
        }
        val ordered = com.streamvault.domain.policy.orderLiveChannels(
            channels, com.streamvault.domain.model.LiveChannelOrder(mode = com.streamvault.domain.model.LiveChannelOrderMode.TITLE_ASC),
            com.streamvault.domain.model.LiveChannelOrderMode.PROVIDER
        )
        assertThat(ordered.map { it.name }).containsExactly("Channel 2", "Channel 10").inOrder()

        val cats = listOf("Group 10", "Group 2").mapIndexed { i, n -> com.streamvault.domain.model.Category(id = i + 1L, name = n) }
        val sorted = com.streamvault.domain.policy.applyProviderCategoryDisplayPreferences(
            cats, emptySet(), com.streamvault.domain.model.CategorySortMode.TITLE_ASC
        )
        assertThat(sorted.map { it.name }).containsExactly("Group 2", "Group 10").inOrder()
    }
}
