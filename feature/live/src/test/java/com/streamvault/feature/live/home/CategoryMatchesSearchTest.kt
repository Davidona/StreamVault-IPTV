package com.streamvault.feature.live.home

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CategoryMatchesSearchTest {

    @Test
    fun `empty query matches every category`() {
        assertThat(categoryMatchesSearch("", "Sports", "Sports")).isTrue()
    }

    @Test
    fun `matches the stored name ignoring case`() {
        assertThat(categoryMatchesSearch("spor", "Sports HD", "Sports HD")).isTrue()
    }

    @Test
    fun `matches the shown name when it differs from the stored one`() {
        assertThat(categoryMatchesSearch("favor", "__fav__", "Favorites")).isTrue()
        assertThat(categoryMatchesSearch("المفضلة", "Favorites", "المفضلة")).isTrue()
        assertThat(categoryMatchesSearch("Kategorie 5", "Category 5", "Kategorie 5")).isTrue()
    }

    @Test
    fun `does not match when neither name contains the query`() {
        assertThat(categoryMatchesSearch("news", "Sports HD", "Sports HD")).isFalse()
    }
}
