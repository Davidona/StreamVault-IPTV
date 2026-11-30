package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test

class VodTitleOrderingTest {
    @Test
    fun `accented titles sort with their base letter`() {
        val titles = listOf("Zorro", "Élite", "Ángel", "beta")

        assertThat(titles.sortedByVodTitle(Locale.forLanguageTag("es")) { it })
            .containsExactly("Ángel", "beta", "Élite", "Zorro").inOrder()
    }

    @Test
    fun `numbers compare by value`() {
        val titles = listOf("10 Things", "2 Guns", "Alien", "1 Day")

        assertThat(titles.sortedWith(vodTitleComparator(Locale.ENGLISH)))
            .containsExactly("1 Day", "2 Guns", "10 Things", "Alien").inOrder()
    }
}
